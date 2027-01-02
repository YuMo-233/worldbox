package com.yumo233.worldbox.sim.internal;

import java.util.UUID;

import com.yumo233.worldbox.sim.CivicArea;
import com.yumo233.worldbox.sim.CivicJob;
import com.yumo233.worldbox.sim.FishingOrder;
import com.yumo233.worldbox.sim.ResidentDuty;
import com.yumo233.worldbox.sim.SimTerrain;
import com.yumo233.worldbox.sim.SimWorldProbe;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FishingWorkerRosterTest {
    @Test
    void fishingWorkerStaysCivilianAndCannotTakeAnotherJob() {
        SandboxSim sim = new SandboxSim(481L, 128, SimTerrain.allLand(), SimWorldProbe.SAFE);
        sim.setTrialFrontier(true);
        int nation = sim.foundPolity("西岸", 0xff008833);
        var city = sim.city(sim.foundCityForce(nation, 64, 64, 80, "西京"));
        sim.state.day = 17;
        city.troops = 0;
        sim.roster.syncDuties(city);
        var worker = sim.residentsOf(city.id).getLast();
        int initialFood = city.food;
        var order = new FishingOrder(city.id, nation, worker.id, new UUID(0L, 1L),
                66, 70, 64, 67, 70, 64, 800L, false, 67.5, 70.0, 64.5, 0);
        sim.civic().putFishingOrder(order);

        city.troops = city.population;
        sim.roster.syncDuties(city);
        assertEquals(ResidentDuty.CITIZEN, worker.duty);
        assertFalse(sim.roster.availableForExpedition(worker));
        var farm = sim.civic().post(city, CivicJob.Kind.FARM, CivicArea.near(city), true, true);
        assertFalse(sim.civic().claim(farm, worker.id));
        sim.removeResidents(city.id, 1, "饥荒");
        assertSame(worker, sim.resident(worker.id));
        assertSame(order, sim.civic().fishingOrder(city.id));
        assertEquals(79, city.population);
        assertEquals(initialFood, city.food);

        sim.civic().clearFishingOrder(city.id);
        assertTrue(sim.roster.availableForExpedition(worker));
        assertTrue(sim.civic().claim(farm, worker.id));
    }
}
