package com.yumo233.worldbox.sim.internal;

import com.yumo233.worldbox.sim.SimStateRecord;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class FrontierJourneyTest {
    private final SandboxSim sim = new SandboxSim(481L, 512);
    private final int west = sim.foundPolity("西岸", 0xff008833);
    private final int east = sim.foundPolity("东岸", 0xff3344ff);

    private int contest() {
        sim.setTrialFrontier(true);
        sim.foundCityForce(west, 64, 200, 80, "西京");
        sim.foundCityForce(east, 320, 200, 80, "东京");
        sim.bindPlayerPolity("w", west);
        sim.bindPlayerPolity("e", east);
        sim.setMarchSpeed(8);
        sim.setSpeed(8);
        // 先下令的西岸路远，后下令的东岸先到。
        var far = sim.orderColony(west, 208, 200);
        var near = sim.orderColony(east, 208, 200);
        assertTrue(far.success(), far.reason());
        assertTrue(near.success(), near.reason());
        assertEquals(far.x(), near.x());
        for (int i = 0; i < 50 && sim.waitingArmy(west) == 0; i++) sim.army.updateArmies();
        assertEquals(3, sim.cities().size());
        assertEquals(2, sim.polity(east).cityIds.size());
        assertEquals(far.armyId(), sim.waitingArmy(west));
        assertTrue(sim.army(far.armyId()).x <= 108);
        assertNull(sim.frontierWait(east));
        assertEquals(20_000, sim.frontierWait(west).millis());
        return far.armyId();
    }

    @Test void waitSurvivesPauseSpeedChangeAndReloadThenReturnsOnce() {
        int id = contest();
        sim.advanceFrontier(7_500);
        sim.setSpeed(0);
        sim.advanceFrontier(60_000);
        assertEquals(12_500, sim.frontierWait(west).millis());
        SandboxSim restored = new SandboxSim(481L, 512);
        restored.restoreState(SimStateRecord.decode(sim.currentState().encode()));
        restored.setTrialFrontier(true);
        restored.setSpeed(1);
        restored.advanceFrontier(12_499);
        assertEquals(1, restored.frontierWait(west).millis());
        restored.advanceFrontier(1);
        assertNull(restored.frontierWait(west));
        assertTrue(restored.state.colonyExpeditions.get(id).returning);
        restored.advanceFrontier(30_000);
        assertEquals(1, restored.drainFrontierNotices().size());
        for (int i = 0; i < 50 && restored.army(id) != null; i++) restored.army.updateArmies();
        assertNull(restored.army(id));
        assertEquals(80, restored.city(1).population);
        assertEquals(400, restored.city(1).food);
        assertEquals(8, restored.city(1).troops);
    }

    @Test void onlyOwnerCanChooseAReachableAlternativeWithoutPayingAgain() {
        int id = contest();
        var site = sim.frontierWait(west).sites().getFirst();
        assertFalse(sim.redirectColony(east, id, site.x(), site.z()).isEmpty());
        assertFalse(sim.redirectColony(west, id, 500, 500).isEmpty());
        assertEquals("", sim.redirectColony(west, id, site.x(), site.z()));
        assertNull(sim.frontierWait(west));
        for (int i = 0; i < 80 && sim.army(id) != null; i++) sim.army.updateArmies();
        assertNull(sim.army(id));
        assertEquals(2, sim.polity(west).cityIds.size());
        assertEquals(68, sim.city(1).population);
        assertEquals(340, sim.city(1).food);
        assertEquals(3, sim.city(1).troops);
    }
}
