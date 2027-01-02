package com.yumo233.worldbox.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.Shapes;

class CityResidentClearanceTest {
    private static final BlockPos FLOOR = new BlockPos(475, 81, 501);

    @Test
    void fillAtResidentFeetNeedsClearanceButSupportAlreadyBelowDoesNot() {
        assertTrue(CityResidentClearance.intersects(Shapes.block(), FLOOR,
                new AABB(475.2, 81.0, 501.2, 475.8, 82.8, 501.8)));
        assertFalse(CityResidentClearance.intersects(Shapes.block(), FLOOR,
                new AABB(475.2, 82.0, 501.2, 475.8, 83.8, 501.8)));
    }

    @Test
    void detectsRealShapeAboveTheBlockAndIgnoresEmptySpaceBesideIt() {
        var fence = Shapes.box(0.375, 0.0, 0.375, 0.625, 1.5, 0.625);
        assertTrue(CityResidentClearance.intersects(fence, FLOOR,
                new AABB(475.4, 82.0, 501.4, 475.6, 83.8, 501.6)));
        assertFalse(CityResidentClearance.intersects(fence, FLOOR,
                new AABB(475.7, 81.0, 501.2, 476.3, 82.8, 501.8)));
    }

    @Test
    void liftOnlyRaisesFeetInTheSameColumnByAtMostOneBlock() {
        assertEquals(1.0, CityResidentClearance.floorLift(FLOOR, 475.5, 81.0, 501.5));
        assertEquals(0.25, CityResidentClearance.floorLift(FLOOR, 475.9, 81.75, 501.1));
        assertEquals(0.0, CityResidentClearance.floorLift(FLOOR, 474.9, 81.0, 501.5));
        assertEquals(0.0, CityResidentClearance.floorLift(FLOOR, 475.5, 80.0, 501.5));
        assertEquals(0.0, CityResidentClearance.floorLift(FLOOR, 475.5, 82.0, 501.5));
    }
}
