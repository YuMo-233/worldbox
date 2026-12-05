package com.yumo233.worldbox.sandbox;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.net.SimStateRecord;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;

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
 * 版本不认就整份丢弃并记日志，不抛异常、不崩。
 */
public final class SimSavedData extends SavedData {

    public static final String NAME = "worldbox_sim";
    private static final String TAG_STATE = "state";

    /** 当前这份内存档（null = 还没存过 / 已经清掉）。 */
    private SimStateRecord state;

    public SimSavedData() {
    }

    public static SimSavedData get(MinecraftServer server) {
        return server.overworld().getDataStorage()
                .computeIfAbsent(new SavedData.Factory<>(SimSavedData::new, SimSavedData::load), NAME);
    }

    /** 内存档；没有就返回 null（调用方据此决定要不要走自动开局）。 */
    public SimStateRecord state() {
        return state;
    }

    public boolean hasState() {
        return state != null;
    }

    /** 写一份新档。{@code null} 等价于清空。 */
    public void setState(SimStateRecord record) {
        this.state = record;
        setDirty();
    }

    public void clear() {
        this.state = null;
        setDirty();
    }

    // ---------------------------------------------------------------- 落盘

    private static SimSavedData load(CompoundTag tag, HolderLookup.Provider registries) {
        SimSavedData data = new SimSavedData();
        if (!tag.contains(TAG_STATE)) {
            return data;
        }
        byte[] bytes = tag.getByteArray(TAG_STATE);
        try {
            data.state = SimStateRecord.decode(bytes);
        } catch (SimStateRecord.UnsupportedVersionException e) {
            // 版本不认识：整份丢弃，当没有存档，世界照常自动开局
            WorldBoxMod.LOGGER.warn("[worldbox] 模拟存档版本不认识，已丢弃：{}", e.getMessage());
            data.state = null;
        } catch (RuntimeException e) {
            WorldBoxMod.LOGGER.warn("[worldbox] 模拟存档解析失败（{} 字节），已丢弃", bytes.length, e);
            data.state = null;
        }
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
