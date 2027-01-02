package com.yumo233.worldbox.sandbox;

import java.io.IOException;
import java.nio.file.Path;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.storage.LevelResource;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.sim.SimStateRecord;

/**
 * 模拟核心的存档载体：只负责「把一份 {@link SimStateRecord} 写下去 / 读上来」，
 * 不参与任何模拟计算，也不碰方块。
 *
 * <h2>挂在哪个世界，以及为什么</h2>
 * <p>挂 <b>overworld（主世界）</b>，name = {@value #NAME}。理由：
 * <ol>
 *   <li>模拟核心是「每服务器一份」的，不分维度 —— 沙盘里的城和主世界的区块没有从属关系，
 *       挂沙盘维度会在沙盘没加载时读不到档；挂主世界则只要服务器起来了就一定能拿到。</li>
 *   <li>主世界是所有存档里<b>必然存在</b>的那个维度，不用额外判断维度存活。</li>
 *   <li>和 {@code CityBuildSavedData}（方块施工台账）挂在同一个
 *       {@code overworld().getDataStorage()} 下，两份档同生共死，不会出现「模拟有档、方块没档」的错位。</li>
 * </ol>
 * <p>落盘格式：一个 {@code byte[]}（{@link SimStateRecord#encode()}），键 {@value #TAG_STATE}。
 *
 * <h2>读失败怎么办</h2>
 * <p>读取失败时先备份原档，格式兼容时尝试从原子副本恢复。
 * 无法恢复时暂停模拟，原档留在原位。
 */
public final class SimSavedData extends SavedData {

    public static final String NAME = "worldbox_sim";
    private static final String TAG_STATE = "state";

    /** 当前这份内存档（null = 还没存过 / 已经清掉 / 盘上那份读不出来）。 */
    private SimStateRecord state;

    /** 主存档无法读取。即使从副本救回，原始主档也曾读失败。 */
    private boolean corrupt;

    /** Minecraft 已经读出存档外层 NBT。清过的存档也能成功读取。 */
    private boolean loadedFromDisk;
    private boolean recoveryChecked;
    private boolean unsupportedVersion;

    /** 加载时没人在线，提示先攒着，等第一个人进来再发。 */
    private String pendingNotice;

    public SimSavedData() {
    }

    public static SimSavedData get(MinecraftServer server) {
        SimSavedData data = compute(server);
        data.recoverIfCorrupt(server);
        return data;
    }

    private static SimSavedData compute(MinecraftServer server) {
        return server.overworld().getDataStorage()
                .computeIfAbsent(new SavedData.Factory<>(SimSavedData::new, SimSavedData::load), NAME);
    }

    /** 内存档。尚无可用状态时返回 null。 */
    public SimStateRecord state() {
        return state;
    }

    public boolean hasState() {
        return state != null;
    }

    /** 盘上的主存档读不出来。是否已救回由 {@link #hasState()} 反映。 */
    public boolean corrupt() {
        return corrupt;
    }

    /** 写一份新档。{@code null} 等价于清空。 */
    public void setState(SimStateRecord record) {
        this.state = record;
        setDirty();
    }

    public void clear() {
        this.state = null;
        this.corrupt = false;
        this.unsupportedVersion = false;
        this.pendingNotice = null;
        setDirty();
    }

    // ---------------------------------------------------------------- 坏档救援

    /** 加载阶段读出坏档：立刻备份 + 攒一条提示（此时通常没人在线，发不出去）。 */
    private void recoverIfCorrupt(MinecraftServer server) {
        if (recoveryChecked) return;
        recoveryChecked = true;
        if (!loadedFromDisk) {
            // 外层 NBT 读失败时 Minecraft 会直接调用工厂的新建分支，跳过 load。
            corrupt = SimSaveRecovery.hasSavedFiles(server.getWorldPath(LevelResource.ROOT));
        }
        if (corrupt) salvage(server);
    }

    /**
     * 备份盘上的模拟存档并返回给操作者的那句话；备份失败也不抛异常（提示里会明说）。
     *
     * <p>路径不自己拼：{@code getWorldPath(ROOT)} 就是存档根目录，{@code data/} 是
     * {@code DimensionDataStorage} 放 {@code worldbox_sim.dat} 的地方（读档期间原档还在盘上，
     * 覆盖发生在之后的保存，所以这一秒复制是安全的）。
     */
    public static String salvage(MinecraftServer server) {
        SimSavedData data = compute(server);
        Path file = SimSaveRecovery.dataFile(server.getWorldPath(LevelResource.ROOT));
        SimSaveRecovery.Recovery recovery =
                SimSaveRecovery.recover(file, SimSaveRecovery.stamp(System.currentTimeMillis()));
        String notice = recovery.notice();
        // 遇到当前版本无法读取的主档时保留该版本，避免用较旧副本覆盖。
        boolean originalPreserved = recovery.copied() || SimSaveRecovery.isMissing(file);
        SimStateRecord restored = originalPreserved && !data.unsupportedVersion ? readMirror(server) : null;
        if (restored != null) {
            // 模拟完整恢复并走正常保存前，原始主档仍留在原位。
            data.state = restored;
            notice = notice + "\n[worldbox] 已从最后一份完整副本 data/" + SimSaveRecovery.MIRROR_FILE_NAME
                    + " 回滚（CRC 校验通过）";
        } else if (data.unsupportedVersion) {
            notice += "\n[worldbox] 当前版本无法读取原档，模拟已暂停。请使用与该存档兼容的版本。";
        } else if (!originalPreserved) {
            notice += "\n[worldbox] 无法备份原档，模拟已暂停。";
        } else {
            notice += "\n[worldbox] 没有可用的副本，模拟已暂停。";
        }
        WorldBoxMod.LOGGER.warn("[worldbox] 坏档救援：{}", recovery.detail());
        announce(server, notice);
        return notice;
    }

    /** 读原子副本（校验不过 / 解不出来都返回 null，不抛）。 */
    private static SimStateRecord readMirror(MinecraftServer server) {
        Path mirror = SimSaveRecovery.mirrorFile(server.getWorldPath(LevelResource.ROOT));
        try {
            return decodeOrNull(AtomicSave.read(mirror));
        } catch (IOException | RuntimeException e) {
            WorldBoxMod.LOGGER.warn("[worldbox] 模拟状态原子副本读不出来：{}", e.getMessage());
            return null;
        }
    }

    /** 有在线玩家就直接广播，启动阶段的提示在首位玩家登录时发出。 */
    public static void announce(MinecraftServer server, String notice) {
        WorldBoxMod.LOGGER.warn("[worldbox] {}", notice);
        if (server.getPlayerList() != null && !server.getPlayerList().getPlayers().isEmpty()) {
            server.getPlayerList().broadcastSystemMessage(Component.literal(notice), false);
            return;
        }
        compute(server).pendingNotice = notice;
    }

    /** 有人进来时把攒着的那句说一遍（说完就清，不会每次登录都念）。 */
    public static void flushPendingNotice(MinecraftServer server) {
        SimSavedData data = compute(server);
        String notice = data.pendingNotice;
        if (notice == null) {
            return;
        }
        data.pendingNotice = null;
        server.getPlayerList().broadcastSystemMessage(Component.literal(notice), false);
    }

    // ---------------------------------------------------------------- 落盘

    /** 解一段存档字节，解不出来返回 null。 */
    public static SimStateRecord decodeOrNull(byte[] bytes) {
        return decodeOrNull(bytes, null);
    }

    private static SimStateRecord decodeOrNull(byte[] bytes, SimSavedData main) {
        try {
            return SimStateRecord.decode(bytes);
        } catch (SimStateRecord.UnsupportedVersionException e) {
            if (main != null) main.unsupportedVersion = true;
            WorldBoxMod.LOGGER.warn("[worldbox] 模拟存档版本不兼容：{}", e.getMessage());
            return null;
        } catch (RuntimeException e) {
            WorldBoxMod.LOGGER.warn("[worldbox] 模拟存档解析失败（{} 字节）", bytes.length, e);
            return null;
        }
    }

    /** 包内可见：同包 JUnit 直接喂坏 NBT 断言 {@link #corrupt()}。 */
    static SimSavedData load(CompoundTag tag, HolderLookup.Provider registries) {
        SimSavedData data = new SimSavedData();
        data.loadedFromDisk = true;
        if (!tag.contains(TAG_STATE)) {
            return data;
        }
        byte[] bytes = tag.getByteArray(TAG_STATE);
        data.state = decodeOrNull(bytes, data);
        data.corrupt = data.state == null;
        return data;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        if (state != null) {
            tag.putByteArray(TAG_STATE, state.encode());
        }
        return tag;
    }
}
