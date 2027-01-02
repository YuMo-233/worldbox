package com.yumo233.worldbox.sim.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.yumo233.worldbox.sim.SimStateRecord;
import com.yumo233.worldbox.sim.SimTerrain;
import org.junit.jupiter.api.Test;

class MaritimeReturnSaveTest {
    private static final int LATITUDE = 64;

    @Test
    void binarySaveResumesAReturningVoyageWithoutLosingPassengersOrChargingForWaterTwice() {
        var strait = new Strait();
        var sim = sandbox(strait);
        int polity = sim.foundPolity("西岸", 0xff008833);
        var home = sim.city(sim.foundCityForce(polity, 48, LATITUDE, 80, "西港"));
        sim.bindPlayerPolity("player", polity);
        sim.syncResidentDuties();
        home.wood = 100;
        home.food = 1_000;

        var order = sim.orderExactColony(polity, home.id, 66, LATITUDE);
        assertTrue(order.success(), order.reason());
        int armyId = order.armyId();
        var expedition = sim.state.colonyExpeditions.get(armyId);
        var passenger = expedition.residents.getFirst();
        passenger.hazardHealth = 14.25f;

        for (int step = 0; step < 11; step++) sim.army.updateArmies();
        assertEquals(59, sim.army(armyId).x);
        strait.blockedLanding = true;
        sim.army.updateArmies();
        assertTrue(expedition.returning);
        assertEquals(58, sim.army(armyId).x);
        assertEquals(order.food() - 6, expedition.food);

        var save = SimStateRecord.decode(sim.currentState().encode());
        assertEquals(SimStateRecord.WORLD_PROGRESS_VERSION, save.dataVersion);
        var resumed = sandbox(strait);
        resumed.restoreState(save);
        for (int step = 0; step < 20 && resumed.army(armyId) != null; step++) {
            resumed.army.updateArmies();
        }

        var resumedHome = resumed.city(home.id);
        assertNull(resumed.army(armyId));
        assertEquals(1, resumed.cities().size());
        assertEquals(80, resumedHome.population);
        // 去程走过五格水，调头后再走四格。
        assertEquals(1_000 - 9, resumedHome.food);
        assertEquals(home.id, resumed.resident(passenger.id).cityId);
        assertEquals(14.25f, resumed.resident(passenger.id).hazardHealth);
    }

    private static SandboxSim sandbox(Strait strait) {
        var sim = new SandboxSim(481L, 128, strait);
        sim.setTrialFrontier(true);
        sim.setSettleMinDistance(16);
        sim.setMarchSpeed(1);
        sim.setHarborCheck((id, x, z, waterX, waterZ) -> x == 54 && z == LATITUDE
                && waterX == 55 && waterZ == LATITUDE);
        return sim;
    }

    private static final class Strait implements SimTerrain {
        boolean blockedLanding;

        @Override
        public boolean isSettleable(int x, int z) {
            return x < 55 || x >= 60 && !blockedLanding;
        }

        @Override
        public boolean isNavigableWater(int x, int z) {
            return x >= 55 && x < 60;
        }
    }
}
