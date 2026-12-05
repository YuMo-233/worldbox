package com.yumo233.worldbox.game;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;
import org.slf4j.Logger;

import com.mojang.logging.LogUtils;

/**
 * 对局状态存档。挂在主世界的 {@code DataStorage} 上，跟 {@code SimSavedData} 同一套持久化方式，
 * 服务端重启后阶段和规则都还在。
 */
public final class GameSavedData extends SavedData {

    public static final String NAME = "worldbox_game";

    private static final String TAG_STATE = "state";
    private static final Logger LOGGER = LogUtils.getLogger();

    private GameState state;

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

    public void clear() {
        this.state = null;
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
        return data;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        if (state != null) {
            tag.put(TAG_STATE, state.save(new CompoundTag()));
        }
        return tag;
    }
}
