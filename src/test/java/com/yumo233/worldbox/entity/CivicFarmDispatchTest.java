package com.yumo233.worldbox.entity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.sim.CivicJob;

import net.minecraft.core.BlockPos;

class CivicFarmDispatchTest {
    @Test
    void farmSearchCanUseTheOuterToolReach() {
        var crop = new BlockPos(10, 64, 10);
        boolean outerEdge = false;
        for (BlockPos feet : CivicFarms.workFeet(crop)) {
            if (feet.equals(crop.east(4))) outerEdge = true;
        }
        assertTrue(outerEdge);
    }

    @Test
    void afterAnIsolatedFarmerTheNextCanTakeTheReachableFieldEdge() {
        var start = new BlockPos(0, 64, 0);
        var isolated = start.north(3);
        var preferred = start.east(3);
        var reachable = start.south(2);
        var crop = reachable.east();
        var sites = new CivicFarms.Worksites(Map.of(
                preferred, new CivicFarms.Stand(crop, preferred, 20),
                reachable, new CivicFarms.Stand(crop, reachable, 10)), Map.of(), Map.of());
        var open = Set.of(isolated, start, start.south(), preferred, reachable);
        var attempts = new CivicWork.FarmAttempts();

        var first = sites.find(isolated, feet -> true, (focus, candidates) ->
                CivicRemoteRoute.findPath(isolated, focus, open::contains, feet -> true, candidates::contains).peekLast());
        assertNull(first);
        attempts.failedWorker(11);
        assertTrue(attempts.workers.contains(11));
        assertFalse(attempts.workers.contains(12));

        var second = sites.find(start, feet -> true, (focus, candidates) ->
                CivicRemoteRoute.findPath(start, focus, open::contains, feet -> true, candidates::contains).peekLast());
        assertEquals(reachable, second.feet());
        var job = new CivicJob();
        second.select(job);
        assertEquals(crop, new BlockPos(job.x, job.y, job.z));
        assertEquals(reachable, new BlockPos(job.footX, job.footY, job.footZ));
    }

    @Test
    void fallbackSearchChangesFocusAndExcludesAnAlreadyFailedFoot() {
        var start = new BlockPos(0, 64, 0);
        var preferred = start.east(8);
        var failed = start.east(2);
        var alternate = start.south(3);
        var crop = start.east(4);
        var sites = new CivicFarms.Worksites(Map.of(
                preferred, new CivicFarms.Stand(crop, preferred, 30),
                failed, new CivicFarms.Stand(crop, failed, 20),
                alternate, new CivicFarms.Stand(crop, alternate, 10)), Map.of(), Map.of());

        var result = sites.find(start, feet -> !feet.equals(failed), (focus, candidates) -> {
            assertFalse(candidates.contains(failed));
            return focus.equals(preferred) ? null : focus;
        });

        assertEquals(alternate, result.feet());
    }
}
