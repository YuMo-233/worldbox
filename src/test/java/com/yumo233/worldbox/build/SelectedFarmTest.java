package com.yumo233.worldbox.build;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

import com.yumo233.worldbox.sim.CivicArea;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.fml.loading.LoadingModList;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SelectedFarmTest {
    private static final int SIZE = 256;
    private static final int SEA = 64;
    private static final int CITY_X = -16;
    private static final int CITY_Z = 128;
    private static final CityLayout.TerrainHeight DRY = (x, z) -> SEA + 3;
    private static final CityLayout.TerrainHeight SHORE = (x, z) -> x >= 34 ? SEA - 2 : SEA + 3;

    @BeforeAll
    static void bootstrapBlocks() {
        if (LoadingModList.get() == null) {
            LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
        }
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void pointMeansTheExactCenterAndCannotMoveToAnotherPlot() {
        var layout = initialPlan();
        var point = new CivicArea("POINT", 22, 112, 22, 112);
        var field = survey(layout, point, site -> true);
        assertNotNull(field);
        assertEquals(22, field.minX() + field.width() / 2);
        assertEquals(112, field.minZ() + field.depth() / 2);
        assertNull(survey(layout, point, site -> site.minZ() != field.minZ()));
    }

    @Test
    void boxKeepsEntirePlotInsideAndSkipsUnavailableCandidates() {
        var layout = initialPlan();
        var box = new CivicArea("AREA", 16, 106, 29, 119);
        var field = survey(layout, box, site -> site.minZ() > box.z0());
        assertNotNull(field);
        assertTrue(box.contains(field.minX(), field.minZ()));
        assertTrue(box.contains(field.maxX(), field.maxZ()));
        assertNull(survey(layout, new CivicArea("AREA", 16, 106, 27, 119), site -> true));
    }

    @Test
    void overlappingCandidatesReuseTerrainAndKeepWaterTieOrder() {
        var heightsRead = new HashMap<Long, Integer>();
        var soilsRead = new HashMap<Long, Integer>();
        var terrain = new CityLayout.TerrainHeight() {
            @Override
            public int groundY(int x, int z) {
                heightsRead.merge(BlockPos.asLong(x, 0, z), 1, Integer::sum);
                if ((x == 20 && z == 116) || (x == 21 && z == 108)) return SEA - 2;
                return x == 29 && z == 112 ? SEA + 6 : SEA + 3;
            }

            @Override
            public boolean farmSoil(int x, int z) {
                soilsRead.merge(BlockPos.asLong(x, 0, z), 1, Integer::sum);
                return true;
            }
        };
        var box = new CivicArea("AREA", 16, 109, 29, 115);
        var visited = new ArrayList<Integer>();
        var field = CityLayout.nextFarmSite(initialPlan(), SIZE, SEA, terrain, 1, box, site -> {
            visited.add(site.minX());
            return site.minX() == 17;
        });

        assertEquals(List.of(16, 17), visited);
        assertEquals(new CityLayout.FarmSlot(-1, 17, 109, 13, 7, SEA + 7, new BlockPos(20, SEA - 1, 116)), field);
        assertTrue(heightsRead.values().stream().allMatch(count -> count == 1));
        assertTrue(soilsRead.values().stream().allMatch(count -> count == 1));
    }

    @Test
    void waterSearchIncludesItsOuterRing() {
        var layout = initialPlan();
        var point = new CivicArea("POINT", 22, 112, 22, 112);
        CityLayout.TerrainHeight terrain = (x, z) -> x == 22 && z == 128 ? SEA - 1 : SEA + 3;
        var field = CityLayout.nextFarmSite(layout, SIZE, SEA, terrain, 1, point, site -> true);
        assertNotNull(field);
        assertEquals(new BlockPos(22, SEA - 1, 128), field.waterSource());
        CityLayout.TerrainHeight outside = (x, z) -> x == 22 && z == 129 ? SEA - 1 : SEA + 3;
        assertNull(CityLayout.nextFarmSite(layout, SIZE, SEA, outside, 1, point, site -> true));
    }

    @Test
    void readingLedgerRebuildsConfirmedCoordinatesAndKeepsOldSavesReadable() {
        var point = new CivicArea("POINT", 22, 112, 22, 112);
        var field = survey(initialPlan(), point, site -> true);
        assertNotNull(field);
        var ledger = new CityBuildSavedData();
        ledger.put(new CityBuildSavedData.CitySnapshot(1, 128, 128, 0, new int[]{67},
                new long[0], new int[0], new int[0], 7, 8, 9, 3, 4, List.of(field)));
        ledger.put(new CityBuildSavedData.CitySnapshot(2, 128, 128, 0, new int[]{67}, new long[0], new int[0]));
        var saves = CityBuildSavedData.load(ledger.save(new CompoundTag(), null), null).cities().stream().toList();
        var restored = saves.getFirst();
        assertEquals(7, restored.wood());
        assertEquals(8, restored.stone());
        assertEquals(3, restored.paidStages());
        assertEquals(List.of(field), restored.fixedFarms());
        assertTrue(saves.get(1).fixedFarms().isEmpty());

        var fixed = restored.fixedFarms().getFirst();
        var rebuilt = CityLayout.plan(21, 1, CITY_X, CITY_Z, 1, 8, SIZE, SEA, SHORE, 1, List.of(), site -> false,
                true, true, Map.of(fixed.index(), fixed));
        assertEquals(List.of(field), rebuilt.farmSlots().stream().filter(site -> site.index() < 0).toList());
        assertTrue(rebuilt.at(field.minX() + 1, field.cropY(), field.minZ() + 1).is(Blocks.WHEAT));
    }

    private static CityLayout.FarmSlot survey(CityLayout.Plan layout, CivicArea area,
                                             Predicate<CityLayout.FarmSlot> allowed) {
        return CityLayout.nextFarmSite(layout, SIZE, SEA, SHORE, 1, area, allowed);
    }

    private static CityLayout.Plan initialPlan() {
        // 测试城的宅基地全部在棋盘外，棋盘内只规划选区的农田。
        return CityLayout.plan(21, 1, CITY_X, CITY_Z, 1, 8, SIZE, SEA, DRY, 0, List.of(), field -> true, true, true);
    }
}
