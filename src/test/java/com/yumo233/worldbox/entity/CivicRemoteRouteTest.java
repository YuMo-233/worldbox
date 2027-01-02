package com.yumo233.worldbox.entity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayDeque;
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
    void workerCanChooseAReachableFieldEdgeWhenThePreferredOneIsIsolated() {
        var start = new BlockPos(10, 64, 10);
        var preferred = start.east(3);
        var alternate = preferred.south(2).above();
        var approach = List.of(start.south(), start.south(2), start.south(2).east(),
                preferred.west().south(2).above(), alternate);
        var open = new java.util.HashSet<>(approach);
        open.add(start);
        open.add(preferred);
        var workFeet = Set.of(preferred, alternate);

        var path = CivicRemoteRoute.findPath(start, preferred, open::contains, p -> true, workFeet::contains);

        assertEquals(approach, List.copyOf(path));
        assertFalse(path.contains(preferred));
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
    void farmWaypointStopsBeforeAClimbOrTurn() {
        var start = new BlockPos(10, 64, 10);
        var corner = start.east(2);
        var rise = corner.south().above();
        var path = new ArrayDeque<>(List.of(start.east(), corner, rise, rise.south()));

        assertEquals(corner, CivicRemoteRoute.nextFarmWaypoint(start, path, (from, to) -> true));
        assertEquals(4, path.size());
        path.removeFirst();
        path.removeFirst();
        assertEquals(rise, CivicRemoteRoute.nextFarmWaypoint(corner, path, (from, to) -> true));
    }

    @Test
    void farmWaypointLimitsStraightLegAndSkipsNoBlockedFooting() {
        var start = new BlockPos(10, 64, 10);
        var path = new ArrayDeque<>(List.of(start.east(), start.east(2), start.east(3), start.east(4),
                start.east(5), start.east(6), start.east(7)));

        assertEquals(start.east(6), CivicRemoteRoute.nextFarmWaypoint(start, path, (from, to) -> true));
        assertEquals(start.east(2), CivicRemoteRoute.nextFarmWaypoint(start, path, (from, to) -> !to.equals(start.east(3))));
        assertNull(CivicRemoteRoute.nextFarmWaypoint(start, path, (from, to) -> false));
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
