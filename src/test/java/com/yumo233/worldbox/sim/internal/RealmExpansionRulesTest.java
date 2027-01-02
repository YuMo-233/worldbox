package com.yumo233.worldbox.sim.internal;

import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.CityPolicy;
import com.yumo233.worldbox.sim.CivicArea;
import com.yumo233.worldbox.sim.CivicFood;
import com.yumo233.worldbox.sim.CivicJob;
import com.yumo233.worldbox.sim.ColonySurvey;
import com.yumo233.worldbox.sim.ResidentDuty;
import com.yumo233.worldbox.sim.SimHazardRules.Kind;
import com.yumo233.worldbox.sim.SimTerrain;
import com.yumo233.worldbox.sim.SimWorldProbe;
import com.yumo233.worldbox.sim.SiteResources;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class RealmExpansionRulesTest {
    private static final int HOME = 64;
    private static final int POPULATION = 80;

    private static class Terrain implements SimTerrain {
        boolean barrier;
        boolean occupied;

        @Override
        public boolean isSettleable(int x, int z) {
            return !(barrier && x == 72) && !(occupied && x == 80 && z == HOME);
        }

        @Override
        public SiteResources siteResources(int x, int z) {
            return new SiteResources(3, 60, 0);
        }
    }

    private record Fixture(SandboxSim sim, City city) {}

    private static Fixture realm(SimTerrain terrain) {
        return realm(terrain, SimWorldProbe.SAFE);
    }

    private static Fixture realm(SimTerrain terrain, SimWorldProbe probe) {
        SandboxSim sim = new SandboxSim(481L, 128, terrain, probe);
        sim.setTrialFrontier(true);
        sim.setSettleMinDistance(16);
        sim.setSpeed(1);
        int nation = sim.foundPolity("西岸", 0xff008833);
        City city = sim.city(sim.foundCityForce(nation, HOME, HOME, POPULATION, "西京"));
        sim.state.day = 17;
        sim.syncResidentDuties();
        city.wood = 0;
        city.stone = 10;
        return new Fixture(sim, city);
    }

    @Test
    void reversedAreaUsesReachableTilesAndExactConfirmationDoesNotDrift() {
        Terrain land = new Terrain();
        var fixture = realm(land);
        var sim = fixture.sim();
        var city = fixture.city();
        var survey = sim.expansion.surveyArea(city.polityId, city.id, 84, 68, 80, HOME);
        assertEquals(ColonySurvey.CANDIDATE_LIMIT, survey.candidates().size(), survey.reason());
        var first = survey.candidates().getFirst();
        assertEquals(new ColonySurvey.Point(80, HOME), first.landing());
        assertEquals(first.landing(), first.route().getLast());
        assertEquals(16, first.steps());
        for (var candidate : survey.candidates()) {
            assertTrue(candidate.landing().x() >= 80 && candidate.landing().x() <= 84);
            assertTrue(candidate.landing().z() >= HOME && candidate.landing().z() <= 68);
        }
        int food = city.food;
        land.occupied = true;
        var refused = sim.expansion.orderExactColony(city.polityId, city.id, 80, HOME);
        assertFalse(refused.success());
        assertTrue(sim.armies().isEmpty());
        assertEquals(POPULATION, city.population);
        assertEquals(food, city.food);

        var next = sim.expansion.surveyArea(city.polityId, city.id, 80, HOME, 84, 68).candidates().getFirst();
        var order = sim.expansion.orderExactColony(city.polityId, city.id, next.landing().x(), next.landing().z());
        assertTrue(order.success(), order.reason());
        assertEquals(next.landing(), new ColonySurvey.Point(order.x(), order.z()));
        assertEquals(food - next.food(), city.food);
    }

    @Test
    void unreachableAreaNeverLooksAcrossWaterOrFallsBackOutsideItsBounds() {
        Terrain land = new Terrain();
        land.barrier = true;
        var fixture = realm(land);
        var sim = fixture.sim();
        var city = fixture.city();
        assertTrue(sim.expansion.surveyArea(city.polityId, city.id, 80, 60, 84, 68).candidates().isEmpty());
        assertTrue(sim.expansion.surveyArea(city.polityId, city.id, 65, 65, 65, 65).candidates().isEmpty());
    }

    @Test
    void automaticSurveyAndExactConfirmationShareSafeLandRoutes() {
        var fixture = realm(new Terrain(), (x, z) -> x == HOME + 1 ? Kind.FIRE : Kind.SAFE);
        var sim = fixture.sim();
        var city = fixture.city();
        assertTrue(sim.expansion.surveyCandidates(city.polityId, city.id, ColonySurvey.Preference.EAST)
                .candidates().isEmpty());
        var survey = sim.expansion.surveyCandidates(city.polityId, city.id, ColonySurvey.Preference.ANY);
        assertFalse(survey.candidates().isEmpty(), survey.reason());
        for (var candidate : survey.candidates()) {
            var landing = candidate.landing();
            assertTrue(candidate.route().stream().allMatch(step -> step.x() <= HOME));
            var exact = sim.expansion.surveyArea(city.polityId, city.id, landing.x(), landing.z(), landing.x(), landing.z());
            assertEquals(List.of(candidate), exact.candidates());
        }
    }

    @Test
    void bindingAPlayerDoesNotChangeAutonomousExpansion() {
        var player = realm(new Terrain());
        var computer = realm(new Terrain());
        player.sim().bindPlayerPolity("player", player.city().polityId);
        for (Fixture fixture : List.of(player, computer)) {
            fixture.sim().setHomesteadCheck((x, z, population) -> true);
            fixture.sim().updateExpansion();
            assertEquals(1, fixture.sim().state.colonyExpeditions.size());
        }
        var playerTeam = player.sim().state.colonyExpeditions.values().iterator().next();
        var computerTeam = computer.sim().state.colonyExpeditions.values().iterator().next();
        assertTrue(playerTeam.autonomous && computerTeam.autonomous);
        assertEquals(playerTeam.siteX, computerTeam.siteX);
        assertEquals(playerTeam.siteZ, computerTeam.siteZ);
        assertEquals(playerTeam.food, computerTeam.food);
        assertEquals(playerTeam.residents.stream().map(person -> person.id).toList(),
                computerTeam.residents.stream().map(person -> person.id).toList());
    }

    @Test
    void activeReliefAndCargoSurviveConscriptionAndFamineRemoval() {
        var fixture = realm(new Terrain());
        var sim = fixture.sim();
        var city = fixture.city();
        var farmer = sim.residentsOf(city.id).stream().filter(person -> person.duty == ResidentDuty.SOLDIER)
                .findFirst().orElseThrow();
        var carrier = sim.residentsOf(city.id).getLast();
        var farm = sim.civic().post(city, CivicJob.Kind.FARM, CivicArea.near(city), true, true);
        var wood = sim.civic().post(city, CivicJob.Kind.WOOD, CivicArea.near(city), true, false);
        assertTrue(sim.civic().claim(farm, farmer.id));
        assertTrue(sim.civic().claim(wood, carrier.id));
        wood.amount = 1;
        sim.roster.syncDuties(city);
        assertEquals(ResidentDuty.CITIZEN, farmer.duty);
        assertFalse(sim.roster.availableForExpedition(farmer));
        assertFalse(sim.roster.availableForExpedition(carrier));
        sim.removeResidents(city.id, 1, "饥荒");
        assertSame(carrier, sim.resident(carrier.id));
        assertSame(wood, sim.civic().worker(carrier.id));
        assertEquals(POPULATION - 1, city.population);
    }

    @Test
    void organizedReliefBuysTimeOnlyWhileCityHasADayOfFood() {
        var fixture = realm(new Terrain() {
            @Override public double foodYield(int x, int z) { return x < 80 ? 0.15 : 1.4; }
        });
        var sim = fixture.sim();
        var city = fixture.city();
        int refugeX = 80;
        sim.setMarchSpeed(refugeX - HOME);
        var refuge = sim.city(sim.foundCityForce(city.polityId, refugeX, HOME, 25, "东城"));
        refuge.food = Math.toIntExact(CityGrowth.seedReserve(city.population + refuge.population));
        var job = sim.civic().post(city, CivicJob.Kind.FARM, CivicArea.near(city), true, true);
        int worker = sim.residentsOf(city.id).getLast().id;
        assertTrue(sim.civic().claim(job, worker));
        city.food = CivicFood.dailyNeed(city);
        var hunger = new DayLedger.Harvest(city, 0.15, false, CityGrowth.FoodState.RATIONED, city.food,
                -CivicFood.dailyNeed(city), city.population, SiteResources.NONE);
        RefugeMigration.depart(sim, List.of(hunger));
        assertFalse(sim.relocating(city.id));
        assertSame(job, sim.civic().worker(worker));
        city.food = 0;
        RefugeMigration.depart(sim, List.of(hunger));
        assertEquals(refuge.id, sim.life().refuge(city.id).targetCityId());
        assertEquals(0, city.food);
    }

    @Test
    void switchingPolicyDoesNotRefillBattleLossesOrSpendRecoveryDays() {
        var fixture = realm(new Terrain());
        var sim = fixture.sim();
        var city = fixture.city();
        city.troops = 4;
        sim.state.manpowerDebt.put(city.id, 4);
        sim.setCityPolicy(city.id, CityPolicy.DEFEND);
        assertEquals(4, city.troops);
        sim.setCityPolicy(city.id, CityPolicy.EXPAND);
        assertEquals(4, city.troops);
        assertEquals(4, sim.manpowerDebtOf(city.id));
    }
}
