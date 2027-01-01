package com.yumo233.worldbox.entity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

class CivicRemoteRouteTest {
    @Test
    void routeDetoursAroundAnUnavailableColumnAndCanResumeFromASavedFooting() {
        BlockPos start = new BlockPos(10, 64, 10);
        BlockPos gap = start.east();
        BlockPos target = gap.east();
        Set<BlockPos> loadedGround = Set.of(start, start.south(), gap.south(), target.south(), target);

        var path = CivicRemoteRoute.findPath(start, target, loadedGround::contains, ignored -> true);
        assertEquals(List.of(start.south(), gap.south(), target.south(), target), List.copyOf(path));
        assertFalse(path.contains(gap));
        var resumed = CivicRemoteRoute.findPath(gap.south(), target, loadedGround::contains, ignored -> true);
        assertEquals(List.of(target.south(), target), List.copyOf(resumed));
        var returned = CivicRemoteRoute.findPath(target, start, loadedGround::contains, ignored -> true);
        assertEquals(List.of(target.south(), gap.south(), start.south(), start), List.copyOf(returned));
    }

    @Test
    void carryingWorkerCanReachTheOpenSideOfTheSquare() {
        var start = new BlockPos(10, 64, 10);
        var center = start.east(4);
        var square = Set.of(center, center.west(2));
        var open = Set.of(start, start.east(), center.west(2), center);
        var path = CivicRemoteRoute.findPath(start, center, open::contains, p -> true, square::contains);
        assertEquals(List.of(start.east(), center.west(2)), List.copyOf(path));
        assertTrue(CivicRemoteRoute.findPath(start, center, open::contains, p -> true).isEmpty());
    }

    @Test
    void blocksVerticalJumpsAndChecksHeadroomBeforeClimbing() {
        BlockPos start = new BlockPos(10, 64, 10);
        BlockPos step = start.east().above();
        BlockPos ledge = start.east().above(2);
        assertTrue(CivicRemoteRoute.findPath(start, ledge, Set.of(start, ledge)::contains, ignored -> true).isEmpty());
        assertTrue(CivicRemoteRoute.findPath(start, step, Set.of(start, step)::contains, ignored -> false).isEmpty());
        assertEquals(List.of(step), List.copyOf(CivicRemoteRoute.findPath(start, step,
                Set.of(start, step)::contains, ignored -> true)));
    }

    @Test
    void pausedAndAcceleratedTimeCountTheSameStepsAcrossMidnight() {
        assertEquals(0, CivicRemoteRoute.walkSteps(10, 0));
        assertEquals(0, CivicRemoteRoute.walkSteps(11, 1));
        assertEquals(1, CivicRemoteRoute.walkSteps(12, 1));
        int normal = CivicRemoteRoute.walkSteps(479, 1) + CivicRemoteRoute.walkSteps(0, 1)
                + CivicRemoteRoute.walkSteps(1, 1) + CivicRemoteRoute.walkSteps(2, 1);
        assertEquals(2, normal);
        assertEquals(normal, CivicRemoteRoute.walkSteps(2, 4));
    }
}
