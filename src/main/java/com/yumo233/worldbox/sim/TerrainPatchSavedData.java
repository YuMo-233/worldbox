package com.yumo233.worldbox.sim;

import java.util.HashMap;
import java.util.Map;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;

/** 保存沙盘维度中偏离生成器底图的地表列，坐标与当前模拟的棋盘边长无关。 */
public final class TerrainPatchSavedData extends SavedData {
    private static final String NAME = "worldbox_terrain_patches";
    private static final SavedData.Factory<TerrainPatchSavedData> FACTORY =
            new SavedData.Factory<>(TerrainPatchSavedData::new, TerrainPatchSavedData::load);

    private final Map<Long, TerrainColumnPatch> columns = new HashMap<>();

    public static TerrainPatchSavedData get(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(FACTORY, NAME);
    }

    /** 区块暂时不可读时，保留上次从世界读取的地表状态。 */
    public TerrainColumnPatch find(int x, int z) {
        return columns.get(TerrainColumnPatch.key(x, z));
    }

    HeightmapTerrain bind(SimHeightmap map) {
        return new HeightmapTerrain(map, columns, this::setDirty);
    }

    static TerrainPatchSavedData load(CompoundTag tag, HolderLookup.Provider registries) {
        TerrainPatchSavedData data = new TerrainPatchSavedData();
        ListTag entries = tag.getList("columns", Tag.TAG_COMPOUND);
        for (int i = 0; i < entries.size(); i++) {
            CompoundTag entry = entries.getCompound(i);
            data.columns.put(entry.getLong("column"), new TerrainColumnPatch(entry.getInt("top"),
                    entry.getInt("color"), entry.getBoolean("grass"), entry.getBoolean("damaged")));
        }
        return data;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        ListTag entries = new ListTag();
        columns.forEach((key, patch) -> {
            CompoundTag entry = new CompoundTag();
            entry.putLong("column", key);
            entry.putInt("top", patch.topSolid());
            entry.putInt("color", patch.color());
            entry.putBoolean("grass", patch.grass());
            entry.putBoolean("damaged", patch.damaged());
            entries.add(entry);
        });
        tag.put("columns", entries);
        return tag;
    }
}
