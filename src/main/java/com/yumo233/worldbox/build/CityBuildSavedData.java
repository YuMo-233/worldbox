package com.yumo233.worldbox.build;

import java.util.ArrayList;
import java.util.Collection;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.saveddata.SavedData;

/**
 * M3 的原始方块账本：每座城在沙盘里改过哪些坐标、原来是什么方块。
 *
 * <p>M1 的 {@code SandboxChunkManager} 只有镶边，没有「登记/清理」机制（工单 §5 的前提在仓库里不成立），
 * 所以 M3 自己把清理账本写进存档；{@code /worldbox leave} 调 {@link CityBuilder#clearAll} 还原。</p>
 */
public final class CityBuildSavedData extends SavedData {

    public static final String NAME = "worldbox_citybuild";

    /** 一座城的快照：地形高度网格 + 被改坐标及原方块。 */
    public record CitySnapshot(int cityId, int originX, int originZ, int half, int[] heights,
                               long[] positions, int[] originals, int[] placed,
                               int wood, int stone, long collectionDay, int paidStages, int housingModes,
                               int settledPopulation, long[] plots, long[] paidHomes) {
        public CitySnapshot(int cityId, int originX, int originZ, int half, int[] heights,
                            long[] positions, int[] originals, int[] placed,
                            int wood, int stone, long collectionDay, int paidStages, int housingModes,
                            int settledPopulation, long[] plots) {
            this(cityId, originX, originZ, half, heights, positions, originals, placed, wood, stone,
                    collectionDay, paidStages, housingModes, settledPopulation, plots, new long[0]);
        }

        public CitySnapshot(int cityId, int originX, int originZ, int half, int[] heights,
                            long[] positions, int[] originals, int[] placed,
                            int wood, int stone, long collectionDay, int paidStages, int housingModes) {
            this(cityId, originX, originZ, half, heights, positions, originals, placed, wood, stone,
                    collectionDay, paidStages, housingModes, 0, new long[0]);
        }

        public CitySnapshot(int cityId, int originX, int originZ, int half, int[] heights,
                            long[] positions, int[] originals) {
            this(cityId, originX, originZ, half, heights, positions, originals, new int[0],
                    -1, -1, Long.MIN_VALUE, 0, 0);
        }
    }

    private static final Map<MinecraftServer, CityBuildSavedData> PREVIEWS = new IdentityHashMap<>();

    private final Map<Integer, CitySnapshot> cities = new LinkedHashMap<>();

    public static CityBuildSavedData get(MinecraftServer server) {
        CityBuildSavedData preview = PREVIEWS.get(server);
        return preview == null ? stored(server) : preview;
    }

    private static CityBuildSavedData stored(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(
                new SavedData.Factory<>(CityBuildSavedData::new, CityBuildSavedData::load), NAME);
    }

    public static void beginPreview(MinecraftServer server) {
        PREVIEWS.put(server, new CityBuildSavedData());
    }

    public static void discardPreview(MinecraftServer server) {
        PREVIEWS.remove(server);
    }

    public static void publishPreview(MinecraftServer server) {
        CityBuildSavedData preview = PREVIEWS.remove(server);
        if (preview == null) return;
        CityBuildSavedData stored = stored(server);
        stored.cities.clear();
        stored.cities.putAll(preview.cities);
        stored.setDirty();
    }

    private static CityBuildSavedData load(CompoundTag tag, HolderLookup.Provider registries) {
        CityBuildSavedData data = new CityBuildSavedData();
        ListTag list = tag.getList("cities", Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size(); i++) {
            CompoundTag c = list.getCompound(i);
            int cityId = c.getInt("id");
            int originX = c.getInt("ox");
            int originZ = c.getInt("oz");
            int half = c.getInt("half");
            int[] heights = c.getIntArray("h");
            long[] positions = c.getLongArray("p");
            int[] originals = c.getIntArray("o");
            long width = 2L * half + 1;
            if (positions.length != originals.length || half < 0 || width > heights.length
                    || width * width != heights.length) {
                continue;
            }
            int[] placed = c.getIntArray("b");
            int wood = c.contains("wood", Tag.TAG_INT) ? Math.max(0, c.getInt("wood")) : -1;
            int stone = c.contains("stone", Tag.TAG_INT) ? Math.max(0, c.getInt("stone")) : -1;
            long day = c.contains("collectionDay", Tag.TAG_LONG) ? c.getLong("collectionDay") : Long.MIN_VALUE;
            data.cities.put(cityId, new CitySnapshot(cityId, originX, originZ, half, heights, positions, originals,
                    placed, wood, stone, day, c.getInt("paidStages"), c.getInt("housingModes"),
                    Math.max(0, c.getInt("settledPopulation")), c.getLongArray("plots"), c.getLongArray("paidHomes")));
        }
        return data;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        ListTag list = new ListTag();
        for (CitySnapshot snap : cities.values()) {
            CompoundTag c = new CompoundTag();
            c.putInt("id", snap.cityId());
            c.putInt("ox", snap.originX());
            c.putInt("oz", snap.originZ());
            c.putInt("half", snap.half());
            c.putIntArray("h", snap.heights());
            c.putLongArray("p", snap.positions());
            c.putIntArray("o", snap.originals());
            c.putIntArray("b", snap.placed());
            c.putInt("housingModes", snap.housingModes());
            c.putInt("settledPopulation", snap.settledPopulation());
            c.putLongArray("plots", snap.plots());
            if (snap.paidHomes().length > 0) c.putLongArray("paidHomes", snap.paidHomes());
            if (snap.wood() >= 0 && snap.stone() >= 0) {
                c.putInt("wood", snap.wood());
                c.putInt("stone", snap.stone());
                c.putLong("collectionDay", snap.collectionDay());
                c.putInt("paidStages", snap.paidStages());
            }
            list.add(c);
        }
        tag.put("cities", list);
        return tag;
    }

    public Collection<CitySnapshot> cities() {
        return new ArrayList<>(cities.values());
    }

    public void put(CitySnapshot snapshot) {
        cities.put(snapshot.cityId(), snapshot);
        setDirty();
    }

    public void remove(int cityId) {
        if (cities.remove(cityId) != null) {
            setDirty();
        }
    }

    public void clear() {
        if (!cities.isEmpty()) {
            cities.clear();
            setDirty();
        }
    }

    /** 解码存档里的方块状态；坏数据一律当空气，不让它把存档搞崩。 */
    public static BlockState stateById(int id) {
        try {
            return Block.stateById(id);
        } catch (RuntimeException e) {
            return net.minecraft.world.level.block.Blocks.AIR.defaultBlockState();
        }
    }
}
