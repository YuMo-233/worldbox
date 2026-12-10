package com.yumo233.worldbox.game;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;
import org.slf4j.Logger;

import com.mojang.logging.LogUtils;

import com.yumo233.worldbox.god.DisasterState;

/**
 * 对局状态存档。挂在主世界的 {@code DataStorage} 上，跟 {@code SimSavedData} 同一套持久化方式，
 * 服务端重启后阶段和规则都还在。
 *
 * <p>上帝工具三灾的可存档部分（{@link DisasterState}：烧着的格子、瘟疫感染名单）也挂这份存档，
 * 不另开 SavedData —— 三灾的生命周期就是「这一局」，跟阶段 / 规则同进同出。</p>
 */
public final class GameSavedData extends SavedData {

    public static final String NAME = "worldbox_game";

    private static final String TAG_STATE = "state";
    private static final String TAG_DISASTERS = "disasters";
    private static final Logger LOGGER = LogUtils.getLogger();

    private GameState state;
    private DisasterState disasters;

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

    public void clear() {
        this.state = null;
        this.disasters = null;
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
                data.state = GameState.load(tag.getCompound(TAG_STATE));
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
        return tag;
    }
}
