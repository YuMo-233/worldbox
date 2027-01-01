package com.yumo233.worldbox.sim.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.yumo233.worldbox.sim.CivicArea;
import com.yumo233.worldbox.sim.CivicFood;
import com.yumo233.worldbox.sim.CivicJob;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.SimControl;
import org.junit.jupiter.api.Test;

class StrategicAlertScannerTest {
    @Test
    void onlyPhysicalManagedCitiesReceiveDailyFoodNotices() {
        var ordinary = new SandboxSim(20261206L, 256);
        var managed = foundPlayerCity(ordinary);
        ordinary.civic().manage(managed);
        managed.food = -10;
        ordinary.tick();
        assertTrue(ordinary.drainFrontierNotices().isEmpty());

        var trial = new SandboxSim(20261206L, 256);
        trial.setTrialFrontier(true);
        var unmanaged = foundPlayerCity(trial);
        unmanaged.food = 0;
        advanceTrialDay(trial);
        assertTrue(trial.drainFrontierNotices().isEmpty());
    }

    @Test
    void settledShortageWarnsAgainOnlyWhenWorseOrAfterRecovery() {
        var sim = new SandboxSim(20261206L, 256);
        sim.setTrialFrontier(true);
        var city = foundPlayerCity(sim);
        var town = sim.civic().manage(city);
        var farms = sim.civic();
        var blocked = farms.post(city, CivicJob.Kind.FARM, CivicArea.near(city), true, false);
        farms.retry(blocked, "田里没有熟麦。");
        var returning = farms.post(city, CivicJob.Kind.FARM, CivicArea.near(city), true, false);
        int worker = sim.residentsOf(city.id).getFirst().id;
        assertTrue(farms.claim(returning, worker));
        returning.amount = 6;
        farms.change(returning, CivicJob.Stage.RETURNING, "");
        int hunter = sim.residentsOf(city.id).get(1).id;
        farms.putHuntCargo(new CivicFood.HuntCargo(city.id, city.polityId, hunter, 8, false));

        city.food = 1;
        assertTrue(sim.deliverFood(city.id, CivicFood.dailyNeed(city), false));
        town.grain = CivicFood.dailyNeed(city);
        advanceTrialDay(sim);
        var notices = sim.drainFrontierNotices();
        assertEquals(1, notices.size());
        assertEquals(city.polityId, notices.getFirst().polityId());
        String text = notices.getFirst().message();
        assertTrue(text.contains("余粮不足两天") && text.contains("累计已交回田粮 " + town.grain));
        assertTrue(text.contains("6 份田粮待入库") && text.contains("田里没有熟麦"));
        assertTrue(text.contains("已猎获 8 份，仍待猎人回城入库"));
        assertFalse(text.contains("收熟粮") || text.contains("派人打猎"));

        city.food = CivicFood.dailyNeed(city) + 1;
        advanceTrialDay(sim);
        assertTrue(sim.drainFrontierNotices().isEmpty());
        city.food = 0;
        advanceTrialDay(sim);
        assertTrue(sim.drainFrontierNotices().getFirst().message().contains("份口粮"));
        advanceTrialDay(sim);
        assertTrue(sim.drainFrontierNotices().isEmpty());

        city.food = 6 * CivicFood.dailyNeed(city);
        advanceTrialDay(sim);
        assertTrue(sim.drainFrontierNotices().isEmpty());
        city.food = 0;
        advanceTrialDay(sim);
        assertEquals(1, sim.drainFrontierNotices().size());
    }

    private static City foundPlayerCity(SandboxSim sim) {
        int polity = sim.foundPolity("海国", 0xff223344);
        sim.setPlayerPolity(polity);
        return sim.city(sim.foundCityForce(polity, 128, 128, 12, "云港"));
    }

    private static void advanceTrialDay(SandboxSim sim) {
        sim.setSpeed(1);
        long previous = sim.day();
        for (int tick = 1; tick < SimControl.TRIAL_DAY_TICKS; tick++) assertFalse(sim.pollAdvance());
        assertTrue(sim.pollAdvance());
        sim.tick();
        assertEquals(previous + 1, sim.day());
    }
}
