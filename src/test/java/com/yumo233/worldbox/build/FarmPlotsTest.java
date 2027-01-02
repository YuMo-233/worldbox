package com.yumo233.worldbox.build;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.yumo233.worldbox.sim.CivicBook;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.neoforged.fml.loading.LoadingModList;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class FarmPlotsTest {
    private static final int SEA_LEVEL = 66;
    private static final CityLayout.TerrainHeight RIVER = (x, z) -> z <= 80 ? 63 : 76;

    @BeforeAll
    static void bootstrapMinecraft() {
        if (LoadingModList.get() == null) {
            LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
        }
        net.neoforged.fml.loading.FMLPaths.loadAbsolutePaths(java.nio.file.Path.of("build", "tmp", "test-world").toAbsolutePath());
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void roundTripsOnlyExpansionPlotsIncludingTheLastAllowedIndex() {
        var base = new CityLayout.FarmSlot(0, 18, 27, 13, 7, 71, new BlockPos(24, 65, 35));
        var first = new CityLayout.FarmSlot(-1, -43, 92, 13, 7, 77, new BlockPos(-36, 65, 84));
        var last = new CityLayout.FarmSlot(-CivicBook.MAX_EXTRA_FIELDS, 75, -93, 13, 7, 74,
                new BlockPos(81, 65, -97));

        long[] encoded = FarmPlots.encode(List.of(base, first, last));

        assertArrayEquals(new long[] {
                -1, BlockPos.asLong(-43, 77, 92), first.waterSource().asLong(),
                -CivicBook.MAX_EXTRA_FIELDS, BlockPos.asLong(75, 74, -93), last.waterSource().asLong()
        }, encoded);
        assertEquals(List.of(first, last), FarmPlots.decode(encoded));
    }

    @Test
    void rejectsInvalidLengthOrIndexWithoutKeepingAPartialPlotList() {
        long corner = BlockPos.asLong(82, 77, 91);
        long water = BlockPos.asLong(88, 65, 80);
        assertEquals(List.of(), FarmPlots.decode(new long[] {-1, corner}));
        assertEquals(List.of(), FarmPlots.decode(new long[(CivicBook.MAX_EXTRA_FIELDS + 1) * 3]));
        for (long index : new long[] {0, 1, -CivicBook.MAX_EXTRA_FIELDS - 1L, Long.MIN_VALUE}) {
            assertTrue(FarmPlots.decode(new long[] {-1, corner, water, index, corner, water}).isEmpty(),
                    "accepted invalid plot index " + index);
        }
    }

    @Test
    void replanningReusesAValidPlotAndRejectsAnOutsidePlotOrForgedWater() {
        var original = expansionPlots(List.of(), field -> true);
        assertEquals(1, original.size());
        var alternate = expansionPlots(List.of(), candidate -> !candidate.equals(original.getFirst()));
        assertEquals(1, alternate.size());
        var field = alternate.getFirst();
        assertEquals(-1, field.index());
        assertEquals(SEA_LEVEL - 1, field.waterSource().getY());
        assertTrue(RIVER.groundY(field.waterSource().getX(), field.waterSource().getZ()) < SEA_LEVEL);
        var savedAlternate = FarmPlots.decode(FarmPlots.encode(alternate));
        assertEquals(alternate, expansionPlots(savedAlternate, candidate -> true));

        long corner = BlockPos.asLong(field.minX(), field.cropY(), field.minZ());
        long drySource = BlockPos.asLong(field.minX(), SEA_LEVEL - 1, field.minZ());
        var forgedWater = FarmPlots.decode(new long[] {-1, corner, drySource});
        assertEquals(original, expansionPlots(forgedWater, candidate -> true));

        long outsideBoard = BlockPos.asLong(-1, field.cropY(), field.minZ());
        var movedPlot = FarmPlots.decode(new long[] {-1, outsideBoard, field.waterSource().asLong()});
        assertEquals(original, expansionPlots(movedPlot, candidate -> true));
    }

    private static List<CityLayout.FarmSlot> expansionPlots(List<CityLayout.FarmSlot> previous,
                                                           Predicate<CityLayout.FarmSlot> allowed) {
        return CityLayout.plan(0x51EDL, 5, 128, 128, 1, 8, 256, SEA_LEVEL, RIVER,
                1, previous, allowed, true, true).farmSlots().stream().filter(field -> field.index() < 0).toList();
    }
}
