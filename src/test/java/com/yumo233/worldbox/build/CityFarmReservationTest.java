package com.yumo233.worldbox.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class CityFarmReservationTest {
    private static final int CENTER = 256;
    private static final int SEA = CityPlots.WATER_LEVEL;
    private static final int FIELD_Y = SEA + 9;
    private static final BlockPos WATER = new BlockPos(CENTER + 24, SEA - 1, CENTER + 26);
    private static final CityLayout.TerrainHeight TERRAIN = (x, z) -> {
        if (x == WATER.getX() && z == WATER.getZ()) return SEA - 1;
        if (x >= CENTER + 26 && x <= CENTER + 38 && z >= CENTER + 23 && z <= CENTER + 29) return FIELD_Y - 1;
        return SEA + 3;
    };

    @BeforeAll
    static void bootstrapMinecraft() {
        CityLayoutCapacityTest.bootstrapMinecraft();
    }

    @Test
    void keepsApprovedFieldWhileHousingAndPlatformGrow() {
        var field = new CityLayout.FarmSlot(-1, CENTER + 26, CENTER + 23, 13, 7, FIELD_Y, WATER);
        for (int tier = 2; tier <= 4; tier++) {
            var plan = CityLayout.plan(19, 1, CENTER, CENTER, tier, 2_000, 513, SEA, TERRAIN,
                    1, List.of(field), candidate -> false, true, true);

            assertEquals(List.of(field), plan.farmSlots().stream().filter(slot -> slot.index() < 0).toList());
            assertNotNull(plan.at(field.minX() + 1, field.cropY(), field.minZ() + 1));
            assertTrue(plan.at(field.minX() + 1, field.cropY(), field.minZ() + 1).is(Blocks.WHEAT));
            assertFalse(plan.houses().isEmpty());
            assertFalse(plan.cityPlan().roads().stream().anyMatch(road -> field.contains(road.x(), road.z())));
            assertFalse(plan.cityPlan().buildings().stream().anyMatch(home ->
                    home.minX() <= field.maxX() && home.maxX() >= field.minX()
                            && home.minZ() <= field.maxZ() && home.maxZ() >= field.minZ()));
            assertFalse(plan.blocks().keySet().stream().anyMatch(pos ->
                    BlockPos.getX(pos) == WATER.getX() && BlockPos.getZ(pos) == WATER.getZ()));
            if (plan.platform() != null) {
                int[][] delta = plan.platform().columnDelta();
                int half = delta.length / 2;
                assertTrue(half >= Math.max(field.minX() - CENTER, field.minZ() - CENTER));
                assertEquals(0, delta[field.minZ() - CENTER + half][field.minX() - CENTER + half]);
            }
        }
    }
}
