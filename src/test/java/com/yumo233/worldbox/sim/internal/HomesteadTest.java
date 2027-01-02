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
        home.stone = 10;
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

    @Test void autonomousExpansionRespectsTheRealmPauseAndShortensTheCooldown() {
        sim.setAutonomousRealm(true);
        home.wood = 20;
        sim.state.lastExpandDay.put(home.id, sim.day());
        sim.updateExpansion();
        assertTrue(sim.armies().isEmpty());

        sim.state.day += 30;
        sim.polity(nation).expansionPaused = true;
        sim.updateExpansion();
        assertTrue(sim.armies().isEmpty());

        sim.polity(nation).expansionPaused = false;
        sim.updateExpansion();
        var team = sim.state.colonyExpeditions.values().iterator().next();
        assertTrue(team.autonomous);
        assertTrue(team.reason.contains("开垦新的田地"), team.reason);
    }

    @Test void autonomousExpeditionReroutesWhenItsFarmlandBecomesUnsuitable() {
        sim.setAutonomousRealm(true);
        sim.updateExpansion();
        var entry = sim.state.colonyExpeditions.entrySet().iterator().next();
        int armyId = entry.getKey();
        var team = entry.getValue();
        int oldX = team.siteX, oldZ = team.siteZ;
        var members = team.residents.stream().map(resident -> resident.id).toList();
        sim.setHomesteadCheck((x, z, n) -> x != oldX || z != oldZ);

        for (int i = 0; i < 100 && sim.army(armyId) != null; i++) sim.updateArmies();

        assertNull(sim.army(armyId));
        assertEquals(2, sim.cities().size());
        City colony = sim.cities().stream().filter(city -> city.id != home.id).findFirst().orElseThrow();
        assertTrue(colony.x != oldX || colony.z != oldZ);
        assertEquals(team.food, colony.food);
        for (int id : members) assertEquals(colony.id, sim.resident(id).cityId);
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
        assertTrue(sim.armies().isEmpty());
        home.policy = CityPolicy.EXPAND;
        int migrants = ExpansionScheduler.migrantsFrom(home);
        home.food = (home.population - migrants) * SimRules.EXPAND_MIN_FOOD_DAYS
                + migrants * SimRules.START_FOOD_DAYS - 1;
        sim.updateExpansion();
        assertTrue(sim.armies().isEmpty());
        home.food = 400;
        sim.setHomesteadCheck((x,z,n) -> false);
        sim.updateExpansion();
        assertTrue(sim.armies().isEmpty());
        sim.setHomesteadCheck((x,z,n) -> true);
        sim.createMission(nation, Mission.Type.POPULATION_REVIEW, home.id, -1, -1, 81);
        sim.updateExpansion();
        assertTrue(sim.armies().isEmpty());
        assertEquals(80, home.population);
    }

    @Test void housingPressureWorksWithoutPreferredJobsDespiteAnotherCitysMission() {
        home.wood = 12;
        sim.updateExpansion();
        assertTrue(sim.armies().isEmpty());
        sim.life().setHousingShortageDays(home.id, 4);
        for (Resident resident : sim.residentsOf(home.id)) resident.job = ResidentJob.NONE;
        int other = sim.foundCityForce(nation, 32, 32, 30, "北城");
        sim.createMission(nation, Mission.Type.POPULATION_REVIEW, other, -1, -1, 81);

        sim.updateExpansion();

        var team = sim.state.colonyExpeditions.values().iterator().next();
        assertEquals(ResidentJob.NONE, team.residents.getFirst().job);
        assertTrue(team.reason.contains("住房紧张"));
    }

    @Test void availableAdultsCanLeadForTimberWithoutWoodcutters() {
        for (Resident resident : sim.residentsOf(home.id)) {
            if (resident.job == ResidentJob.WOODCUTTER) resident.job = ResidentJob.BUILDER;
        }

        sim.updateExpansion();

        var team = sim.state.colonyExpeditions.values().iterator().next();
        assertNotEquals(ResidentJob.WOODCUTTER, team.residents.getFirst().job);
        assertTrue(team.reason.contains("家乡缺木料"));
    }
}
