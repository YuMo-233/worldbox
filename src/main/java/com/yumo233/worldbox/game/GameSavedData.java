package com.yumo233.worldbox.game;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.saveddata.SavedData;
import org.slf4j.Logger;

import com.mojang.logging.LogUtils;

import com.yumo233.worldbox.god.DisasterState;
import com.yumo233.worldbox.god.GodRecents;

/**
 * 对局状态存档。挂在主世界的 {@code DataStorage} 上，跟 {@code SimSavedData} 同一套持久化方式，
 * 服务端重启后阶段和规则都还在。
 *
 * <p>上帝工具三灾的可存档部分（{@link DisasterState}：烧着的格子、瘟疫感染名单）也挂这份存档，
 * 不另开 SavedData —— 三灾的生命周期就是「这一局」，跟阶段 / 规则同进同出。</p>
 *
 * <p>3D 快捷栏的「最近使用 9 格」顺序（{@link GodRecents}）也挂这份存档：这是<b>这一世界</b>的
 * 一条记录（不是「这一局」的开局标记），所以单独立一段、自带版本号，阶段 / 规则重开都不清它。</p>
 */
public final class GameSavedData extends SavedData {

    public static final String NAME = "worldbox_game";

    private static final String TAG_STATE = "state";
    private static final String TAG_DISASTERS = "disasters";
    /** 3D 快捷栏「最近使用」顺序这一段（自带版本，跟名册同一版追加的口径）。 */
    private static final String TAG_GOD_RECENTS = "godRecents";
    private static final String TAG_GOD_RECENTS_VERSION = "godRecentsVersion";
    /** 选点期间被切成旁观者前的游戏模式（Item 433 S4）：按玩家 UUID 记，崩服重开后据此还原。 */
    private static final String TAG_PREVIOUS_MODES = "previousModes";
    /** 已经收过开局引导的玩家（Item 486 后续）：按玩家 UUID 记，随存档保存，重载世界不再重复广播。 */
    private static final String TAG_ONBOARDED = "onboarded";
    /** 这一段落的格式版本：改了字段含义 +1。 */
    private static final int GOD_RECENTS_VERSION = 1;
    private static final Logger LOGGER = LogUtils.getLogger();

    private GameState state;
    private DisasterState disasters;
    private List<String> godRecents = List.of();
    /** 选点前原游戏模式，按 UUID 落盘：崩溃重开后内存里的 PREVIOUS_MODES 没了，靠这一段还原。 */
    private final Map<UUID, GameType> previousModes = new LinkedHashMap<>();

    /** 已经收过开局引导的玩家 UUID。跟 godRecents 一样是「这个世界」的记录，不是「这一局」的临时状态。 */
    private final Set<UUID> onboarded = new LinkedHashSet<>();

    public GameSavedData() {
    }

    public static GameSavedData get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(
                new SavedData.Factory<>(GameSavedData::new, GameSavedData::load), NAME);
    }

    public GameState state() {
        if (state == null) {
            state = new GameState();
            setDirty();
        }
        return state;
    }

    public boolean hasState() {
        return state != null;
    }

    public void setState(GameState state) {
        this.state = state;
        setDirty();
    }

    /** 分离准备阶段的规则、席位和棋盘信息，磁盘仍读取上一局。 */
    GameState previewState() {
        return GameState.load(state().save(new CompoundTag()));
    }

    /** 报名实际开跑后才写新局，并清除只属于旧盘的灾害。 */
    void publishReplacement(GameState state) {
        disasters = null;
        setState(state);
    }

    /**
     * 三灾状态：懒建。拿到手的对象就是唯一实例，改完由 {@link #markDisastersDirty()} 标脏落盘。
     */
    public DisasterState disasters() {
        if (disasters == null) {
            disasters = new DisasterState();
            setDirty();
        }
        return disasters;
    }

    /** 灾害状态被外部改了（火格 / 感染名单），标脏让下一轮存档带上。 */
    public void markDisastersDirty() {
        setDirty();
    }

    public boolean hasDisasters() {
        return disasters != null;
    }

    // ---------------------------------------------------------------- 3D 快捷栏：最近使用 9 格

    /** 存档里记的顺序（第 0 位最新）。老档读出来是空表，调用方用 {@link #ensureGodRecents} 初填。 */
    public List<String> godRecents() {
        return godRecents;
    }

    /**
     * 拿一排可用的顺序：存档里有就照存档，没有（老档 / 新世界）就按世界种子<b>确定性初填</b>并落盘。
     *
     * <p>初填只做一次：填完就非空，后面每 tick 只是一次 {@code isEmpty} 判断，不做任何重算。</p>
     *
     * @param worldSeed {@code server.overworld().getSeed()}，同一存档恒定
     */
    public List<String> ensureGodRecents(long worldSeed) {
        if (!godRecents.isEmpty()) {
            return godRecents;
        }
        List<String> filled = GodRecents.initialFill(worldSeed);
        godRecents = filled;
        setDirty();
        LOGGER.info("[worldbox] 3D 快捷栏初填（世界种子 {}）：{} 槽位映射={}", worldSeed, GodRecents.describe(filled),
                GodRecents.slots(filled));
        return godRecents;
    }

    /**
     * 记一次使用：位置固定，已在排里就不动，排里还有空位才追加到末尾（Item 261）。
     *
     * @return 变没变（没变就不标脏，省一次落盘）
     */
    public boolean touchGodRecent(String id) {
        List<String> next = GodRecents.touch(godRecents, id);
        if (next.equals(godRecents)) {
            return false;
        }
        godRecents = next;
        setDirty();
        return true;
    }

    // ---------------------------------------------------------------- 选点前的游戏模式（Item 433 S4）

    /** 记下某玩家被切成旁观者前的原模式，标脏落盘。 */
    public void putPreviousMode(UUID playerId, GameType mode) {
        if (playerId == null || mode == null) {
            return;
        }
        previousModes.put(playerId, mode);
        setDirty();
    }

    GameType previousMode(UUID id) {
        return previousModes.get(id);
    }

    /** 取走并删掉某玩家的原模式（读出即消费）；没有返回 null。 */
    public GameType takePreviousMode(UUID playerId) {
        if (playerId == null) {
            return null;
        }
        GameType mode = previousModes.remove(playerId);
        if (mode != null) {
            setDirty();
        }
        return mode;
    }

    /** 这一批记录已全部消费（对局开跑后），清空并标脏。 */
    public void clearPreviousModes() {
        if (previousModes.isEmpty()) {
            return;
        }
        previousModes.clear();
        setDirty();
    }

    /** 这个玩家收过开局引导没有。 */
    public boolean hasOnboarded(UUID playerId) {
        return playerId != null && onboarded.contains(playerId);
    }

    /** 记下「已广播过开局引导」并标脏落盘。 */
    public void markOnboarded(UUID playerId) {
        if (playerId == null || !onboarded.add(playerId)) {
            return;
        }
        setDirty();
    }

    /**
     * 清掉某玩家的已广播标记（设置里的「重看教程」），让引导能再触发一次。
     *
     * @return {@code true} 表示档上确实有他的标记、这次清掉了。
     */
    public boolean clearOnboarded(UUID playerId) {
        if (playerId == null || !onboarded.remove(playerId)) {
            return false;
        }
        setDirty();
        return true;
    }

    public void clear() {
        this.state = null;
        this.disasters = null;
        // 快捷栏顺序、开局引导名单都不清：它们是「这个世界里发生过什么」，不是这一局的临时状态
        setDirty();
    }

    /**
     * 反序列化入口。公开是为了 GameTest（G87）能在同一局里 new 一份 SavedData 读回同一份存档，
     * 证明阶段与规则真的落盘了，而不是只活在内存里。
     */
    public static GameSavedData load(CompoundTag tag, HolderLookup.Provider registries) {
        GameSavedData data = new GameSavedData();
        if (tag.contains(TAG_STATE)) {
            try {
                CompoundTag saved = tag.getCompound(TAG_STATE);
                data.state = GameState.load(saved);
                if (!saved.hasUUID("memoryId")) data.setDirty();
            } catch (RuntimeException e) {
                LOGGER.warn("[worldbox] 对局存档读不出来，丢弃整份状态", e);
                data.state = null;
            }
        }
        // 灾害状态读不出来只丢这一份，不连累阶段 / 规则。
        if (tag.contains(TAG_DISASTERS)) {
            try {
                data.disasters = DisasterState.load(tag.getCompound(TAG_DISASTERS));
            } catch (RuntimeException e) {
                LOGGER.warn("[worldbox] 灾害存档读不出来，丢弃三灾状态（火 / 瘟疫）", e);
                data.disasters = null;
            }
        }
        // 3D 快捷栏顺序：版本对不上 / 读不出来就当空表（调用方会按确定性初填补一排）
        if (tag.contains(TAG_GOD_RECENTS) && tag.getInt(TAG_GOD_RECENTS_VERSION) == GOD_RECENTS_VERSION) {
            ListTag list = tag.getList(TAG_GOD_RECENTS, Tag.TAG_STRING);
            List<String> recents = new ArrayList<>(list.size());
            for (int i = 0; i < list.size(); i++) {
                recents.add(list.getString(i));
            }
            data.godRecents = GodRecents.sanitize(recents);
        }
        // 选点前的游戏模式：逐条读，坏一条只丢那一条
        if (tag.contains(TAG_PREVIOUS_MODES)) {
            ListTag list = tag.getList(TAG_PREVIOUS_MODES, Tag.TAG_COMPOUND);
            for (int i = 0; i < list.size(); i++) {
                CompoundTag entry = list.getCompound(i);
                try {
                    UUID id = UUID.fromString(entry.getString("id"));
                    GameType mode = GameType.valueOf(entry.getString("mode"));
                    data.previousModes.put(id, mode);
                } catch (RuntimeException e) {
                    LOGGER.warn("[worldbox] 选点前的游戏模式有一条读不出来，跳过", e);
                }
            }
        }
        // 已经收过开局引导的玩家：逐条读，坏一条只丢那一条（UUID 写坏不该连累整份存档）
        if (tag.contains(TAG_ONBOARDED)) {
            ListTag list = tag.getList(TAG_ONBOARDED, Tag.TAG_STRING);
            for (int i = 0; i < list.size(); i++) {
                try {
                    data.onboarded.add(UUID.fromString(list.getString(i)));
                } catch (RuntimeException e) {
                    LOGGER.warn("[worldbox] 开局引导名单有一条读不出来，跳过", e);
                }
            }
        }
        return data;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        if (state != null) {
            tag.put(TAG_STATE, state.save(new CompoundTag()));
        }
        if (disasters != null) {
            tag.put(TAG_DISASTERS, disasters.save());
        }
        tag.putInt(TAG_GOD_RECENTS_VERSION, GOD_RECENTS_VERSION);
        ListTag recents = new ListTag();
        for (String id : godRecents) {
            recents.add(StringTag.valueOf(id));
        }
        tag.put(TAG_GOD_RECENTS, recents);
        ListTag modes = new ListTag();
        for (Map.Entry<UUID, GameType> entry : previousModes.entrySet()) {
            CompoundTag c = new CompoundTag();
            c.putString("id", entry.getKey().toString());
            c.putString("mode", entry.getValue().name());
            modes.add(c);
        }
        tag.put(TAG_PREVIOUS_MODES, modes);
        ListTag onboardedTags = new ListTag();
        for (UUID id : onboarded) {
            onboardedTags.add(StringTag.valueOf(id.toString()));
        }
        tag.put(TAG_ONBOARDED, onboardedTags);
        return tag;
    }
}
