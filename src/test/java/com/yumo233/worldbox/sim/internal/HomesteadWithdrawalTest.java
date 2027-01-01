package com.yumo233.worldbox.sim.internal;

import com.yumo233.worldbox.sim.Army;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.SimStateRecord;
import com.yumo233.worldbox.sim.SimTerrain;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

class HomesteadWithdrawalTest {
    @Test void motherCityLostBeforeReloadSettlesTheSamePeopleAndSuppliesInAnotherCity() {
        var sim = new SandboxSim(481L, 512);
        int nation = sim.foundPolity("西岸", 0xff008833);
        int opponent = sim.foundPolity("东岸", 0xff554433);
        City home = sim.city(sim.foundCityForce(nation, 64, 200, 80, "西京"));
        City shelter = sim.city(sim.foundCityForce(nation, 165, 200, 30, "河口"));
        sim.setTrialFrontier(true);
        sim.setSettleMinDistance(40);
        sim.setMarchSpeed(8);
        var order = sim.orderColony(nation, 116, 200);
        assertTrue(order.success(), order.reason());
        for (int i = 0; i < 6; i++) sim.updateArmies();
        var team = sim.state.colonyExpeditions.get(order.armyId());
        var ids = team.residents.stream().map(resident -> resident.id).toList();
        int food = shelter.food + team.food;
        int population = shelter.population + team.population;
        int nextId = sim.nextResidentId();
        home.polityId = opponent;
        sim.polity(nation).cityIds.remove(Integer.valueOf(home.id));
        sim.polity(opponent).cityIds.add(home.id);

        var restored = new SandboxSim(481L, 512);
        restored.restoreState(SimStateRecord.decode(sim.currentState().encode()));
        assertNotNull(restored.army(order.armyId()));
        for (int i = 0; i < 100 && restored.army(order.armyId()) != null; i++) restored.updateArmies();

        assertNull(restored.army(order.armyId()));
        assertEquals(2, restored.cities().size());
        assertEquals(population, restored.city(shelter.id).population);
        assertEquals(food, restored.city(shelter.id).food);
        assertEquals(nextId, restored.nextResidentId());
        for (int id : ids) assertEquals(shelter.id, restored.resident(id).cityId);
        assertTrue(restored.drainFrontierNotices().stream().anyMatch(notice -> notice.message().contains("河口")));
    }

    @Test void delayedRetreatKeepsTheWholePartyUntilThePathReopens() {
        var blocked = new AtomicBoolean();
        SimTerrain terrain = (x, z) -> z == 200 && !(blocked.get() && x == 84);
        var sim = new SandboxSim(481L, 512, terrain);
        int nation = sim.foundPolity("西岸", 0xff008833);
        City home = sim.city(sim.foundCityForce(nation, 64, 200, 80, "西京"));
        sim.setTrialFrontier(true);
        sim.setSettleMinDistance(40);
        sim.setMarchSpeed(8);
        var order = sim.orderColony(nation, 116, 200);
        assertTrue(order.success(), order.reason());
        for (int i = 0; i < 4; i++) sim.updateArmies();
        Army army = sim.army(order.armyId());
        assertTrue(army.x > 84);
        sim.expansion.withdrawMissionExpedition(army.id);
        var team = sim.state.colonyExpeditions.get(army.id);
        assertTrue(team.returning);
        var ids = team.residents.stream().map(resident -> resident.id).toList();
        int nextId = sim.nextResidentId();
        blocked.set(true);

        for (int i = 0; i < 10; i++) sim.updateArmies();

        assertSame(army, sim.army(army.id));
        assertSame(team, sim.state.colonyExpeditions.get(army.id));
        assertFalse(army.marching);
        assertEquals(80, home.population + team.population);
        assertEquals(400, home.food + team.food);
        blocked.set(false);
        sim.state.day++;
        for (int i = 0; i < 10 && sim.army(army.id) != null; i++) sim.updateArmies();

        assertNull(sim.army(army.id));
        assertEquals(80, home.population);
        assertEquals(400, home.food);
        assertEquals(nextId, sim.nextResidentId());
        for (int id : ids) assertEquals(home.id, sim.resident(id).cityId);
    }
}
