package com.yumo233.worldbox.sim.internal;

import com.yumo233.worldbox.sim.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class HomesteadTest {
    private final SandboxSim sim = new SandboxSim(481L, 512, new SimTerrain() {
        public boolean isSettleable(int x, int z) { return true; }
        public SiteResources siteResources(int x, int z) { return new SiteResources(3, 60, 0); }
    });
    private final int nation = sim.foundPolity("西岸", 0xff008833);
    private final City home = sim.city(sim.foundCityForce(nation, 256, 256, 80, "西京"));

    HomesteadTest() {
        sim.setTrialFrontier(true);
        sim.bindPlayerPolity("player", nation);
        sim.setHomesteadCheck((x,z,n) -> true);
        sim.setMarchSpeed(8);
        sim.state.day = 17;
        sim.syncResidentDuties();
        home.wood = 0;
    }

    @Test void noOrderNeededAndNoTownBeforeArrival() {
        int next = sim.nextResidentId();
        sim.updateExpansion();
        assertEquals(1, sim.armies().size());
        assertEquals(1, sim.cities().size());
        var team = sim.state.colonyExpeditions.values().iterator().next();
        assertEquals(80, home.population + team.population);
        assertEquals(400, home.food + team.food);
        assertTrue(team.autonomous);
        var leader = team.residents.getFirst();
        assertEquals(ResidentJob.WOODCUTTER, leader.job);
        assertTrue(sim.drainFrontierNotices().getFirst().message().contains(leader.name));
        for (int i=0; i<80 && !sim.armies().isEmpty(); i++) sim.army.updateArmies();
        assertEquals(2, sim.cities().size());
        assertEquals(2, sim.resident(leader.id).cityId);
        assertEquals(next, sim.nextResidentId());
        assertTrue(sim.drainFrontierNotices().getFirst().message().contains("林边"));
    }

    @Test void parentLooksForWaterAndLeavesWithChild() {
        home.wood = 10;
        sim.updateExpansion();
        assertTrue(sim.armies().isEmpty());
        var farmer = sim.residentsOf(home.id).stream().filter(r -> r.job == ResidentJob.FARMER).findFirst().orElseThrow();
        farmer.lastBirthDay = sim.day();
        var child = sim.residentsOf(home.id).getLast();
        child.parentA = farmer.id;
        sim.updateExpansion();
        var team = sim.state.colonyExpeditions.values().iterator().next();
        assertEquals(farmer.id, team.residents.getFirst().id);
        assertTrue(team.residents.contains(child));
        assertTrue(team.reason.contains("水边"));
    }

    @Test void garrisonInstructionsPreventDeparture() {
        sim.createMission(nation, Mission.Type.GARRISON_FLOOR, home.id, -1, -1, 6);
        sim.updateExpansion();
        assertTrue(sim.armies().isEmpty());
        assertEquals(8, home.troops);
    }

    @Test void stayWhenUnsafeOrPlayerHasPlans() {
        home.policy = CityPolicy.DEFEND;
        sim.updateExpansion();
        home.policy = CityPolicy.EXPAND;
        home.food = 399;
        sim.updateExpansion();
        home.food = 400;
        sim.setHomesteadCheck((x,z,n) -> false);
        sim.updateExpansion();
        sim.setHomesteadCheck((x,z,n) -> true);
        sim.createMission(nation, Mission.Type.POPULATION_REVIEW, home.id, -1, -1, 81);
        sim.updateExpansion();
        assertTrue(sim.armies().isEmpty());
        assertEquals(80, home.population);
    }
}
