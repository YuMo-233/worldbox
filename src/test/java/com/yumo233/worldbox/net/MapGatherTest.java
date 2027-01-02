package com.yumo233.worldbox.net;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import com.yumo233.worldbox.entity.CivicHarvest;
import com.yumo233.worldbox.sim.CivicArea;
import com.yumo233.worldbox.sim.CivicBook;
import com.yumo233.worldbox.sim.CivicJob;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.SimTerrain;
import com.yumo233.worldbox.sim.internal.SandboxSim;
import org.junit.jupiter.api.Test;

class MapGatherTest {
    @Test
    void pointOverWaterOnlyOffersFishingAndPointOnLandNeverDoes() {
        var point = new CivicArea("POINT", 256, 256, 256, 256);
        assertEquals(List.of(GatherResource.FISH), MapGather.candidates(point, null, true));
        assertEquals(List.of(), MapGather.candidates(point, GatherResource.WOOD, true));
        assertEquals(List.of(), MapGather.candidates(point, GatherResource.FISH, false));
        assertFalse(MapGather.candidates(point, null, false).contains(GatherResource.FISH));
    }

    @Test
    void overlapRequiresWoodOrOreChoiceAndEachPreferenceSelectsOneType() {
        var area = new CivicArea("AREA", 250, 250, 265, 265);
        var wood = target(GatherResource.WOOD, "WOOD", 251);
        var ore = target(GatherResource.ORE, "IRON", 255);
        var stone = target(GatherResource.STONE, "STONE", 260);
        var resources = List.of(wood, ore, stone);
        assertNull(MapGather.select(resources));
        for (var preferred : List.of(GatherResource.WOOD, GatherResource.ORE)) {
            var filtered = resources.stream().filter(target -> MapGather.candidates(area, preferred, false)
                    .contains(target.resource())).toList();
            assertEquals(1, filtered.size());
            assertEquals(preferred, MapGather.select(filtered).resource());
        }
        assertEquals(ore, MapGather.select(List.of(ore, stone)));
    }

    @Test
    void findsTheClosestOwnedPopulatedCityAndKeepsStableOrdering() {
        var sim = new SandboxSim(20261206L, 512, SimTerrain.allLand());
        int owner = sim.foundPolity("甲国", 0xFFE03928);
        int other = sim.foundPolity("乙国", 0xFF3061A3);
        int far = sim.foundCityForce(owner, 180, 256, 70, "远城");
        int nearWest = sim.foundCityForce(owner, 225, 256, 70, "西城");
        int nearEast = sim.foundCityForce(owner, 287, 256, 70, "东城");
        int empty = sim.foundCityForce(owner, 256, 232, 70, "空城");
        sim.city(empty).population = 0;
        sim.foundCityForce(other, 256, 266, 70, "外国城");
        sim.foundCityForce(owner, 430, 256, 70, "过远城");
        var point = new CivicArea("POINT", 256, 256, 256, 256);

        assertEquals(List.of(nearWest, nearEast, far),
                MapGather.sourceCities(sim, owner, point).stream().map(city -> city.id).toList());
    }

    @Test
    void confirmedRectangleKeepsTheOriginalTargetAfterReloadAndRetry() {
        var area = new CivicArea("AREA", 250, 250, 265, 265);
        var city = new City(1, 2, 240, 240, "出发城", 20, 30, 80, 0, 0);
        var book = new CivicBook();
        var job = book.post(city, CivicJob.Kind.ORE, area.confirmed(), false, false);
        job.x = 255;
        job.y = 68;
        job.z = 256;
        job.item = "IRON";
        job.preferred = "IRON";
        job.locked = true;

        var restored = new CivicBook();
        restored.restore(book.encode());
        var recovered = restored.jobs().iterator().next();
        restored.retry(recovered, "等原地点可达");
        assertEquals(area.confirmed(), recovered.area);
        assertTrue(recovered.area.contains(job.x, job.z));
        assertFalse(recovered.area.contains(266, 256));
        assertTrue(recovered.locked);
        assertEquals(job.y, recovered.y);
        assertTrue(restored.reserved(job.x, job.z));
    }

    private static MapGather.Target target(GatherResource resource, String item, int x) {
        return new MapGather.Target(1, 240, 240, resource, new CivicHarvest.Target(x, 68, 256, item), null);
    }
}
