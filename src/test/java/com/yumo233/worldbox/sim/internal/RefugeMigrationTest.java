package com.yumo233.worldbox.sim.internal;

import com.yumo233.worldbox.sim.Army;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.CityPolicy;
import com.yumo233.worldbox.sim.CivicFood;
import com.yumo233.worldbox.sim.HousingCapacity;
import com.yumo233.worldbox.sim.Mission;
import com.yumo233.worldbox.sim.Resident;
import com.yumo233.worldbox.sim.ResidentDuty;
import com.yumo233.worldbox.sim.SimStateRecord;
import com.yumo233.worldbox.sim.SimTerrain;
import com.yumo233.worldbox.sim.SiteResources;
import com.yumo233.worldbox.sim.internal.SiteSelector.Point;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RefugeMigrationTest {
    private static final int HOME_X = 48;
    private static final int FARM_X = 72;
    private static final int CENTER_Z = 64;
    private static final int MARCH_SPEED = 4;
    private static final int TRAVEL_DAYS = Math.ceilDiv(FARM_X - HOME_X, MARCH_SPEED);

    private static final class Terrain implements SimTerrain {
        boolean blocked;

        @Override public boolean isSettleable(int x, int z) { return !blocked || x != 60; }
        @Override public double foodYield(int x, int z) { return x >= FARM_X ? 1.4 : 0.3; }
    }

    private static SandboxSim trial(SimTerrain terrain) {
        SandboxSim sim = new SandboxSim(481L, 128, terrain);
        sim.setTrialFrontier(true);
        sim.setSettleMinDistance(16);
        sim.setSpeed(1);
        sim.setMarchSpeed(MARCH_SPEED);
        return sim;
    }

    private static City capital(SandboxSim sim) {
        int owner = sim.foundPolity("西岸", 0xff008833);
        int id = sim.foundCityForce(owner, HOME_X, CENTER_Z, 80, "西京");
        City city = sim.city(id);
        city.food = (TRAVEL_DAYS + 1) * CivicFood.dailyNeed(city)
                + Math.toIntExact(CityGrowth.seedReserve(city.population));
        city.wood = 17;
        city.stone = 21;
        city.coal = 5;
        city.iron = 6;
        city.diamond = 7;
        RoyalSuccession.settle(sim);
        return city;
    }

    private static void famine(SandboxSim sim, City city) {
        RefugeMigration.depart(sim, List.of(new DayLedger.Harvest(city, sim.foodYieldAt(city.x, city.z),
                false, CityGrowth.FoodState.RATIONED, city.food, -64, city.population, SiteResources.NONE)));
    }

    private static int king(SandboxSim sim, int cityId) {
        return sim.residentsOf(cityId).stream().filter(person -> person.duty == ResidentDuty.KING)
                .findFirst().orElseThrow().id;
    }

    @Test void wholeCapitalContinuesAfterSaveAndLandfallPreservesPeopleAndStocks() {
        Terrain terrain = new Terrain();
        SandboxSim sim = trial(terrain);
        City city = capital(sim);
        int king = king(sim, city.id);
        int nextPersonId = sim.nextResidentId();
        List<Resident> people = sim.residentsOf(city.id);
        Resident child = people.getLast();
        child.parentA = people.getFirst().id;
        child.parentB = people.get(1).id;
        sim.life().setCompletedHomes(city.id, 5);
        sim.civic().extraFields(city.id, 2);

        sim.tick();
        assertTrue(sim.relocating(city.id));
        assertEquals(80, city.population);
        int food = city.food;
        RefugeMigration.advance(sim);
        Point position = RefugeMigration.position(sim, city.id);
        assertEquals(new Point(HOME_X + 4, CENTER_Z), position);
        assertEquals(HOME_X, city.x);
        assertEquals(city.id, sim.polity(city.polityId).capitalCityId);

        SandboxSim restored = trial(terrain);
        restored.restoreState(SimStateRecord.decode(sim.currentState().encode()));
        restored.setTrialFrontier(true);
        restored.setSpeed(0);
        RefugeMigration.advance(restored);
        assertEquals(position, RefugeMigration.position(restored, city.id));
        restored.setSpeed(1);
        for (int i = 0; i < 10; i++) RefugeMigration.advance(restored);

        City moved = restored.city(city.id);
        assertEquals(FARM_X, moved.x);
        assertEquals(CENTER_Z, moved.z);
        assertEquals(city.polityId, moved.polityId);
        assertEquals(city.id, restored.polity(city.polityId).capitalCityId);
        assertEquals(List.of(city.id), List.copyOf(restored.polity(city.polityId).cityIds));
        assertEquals(80, moved.population);
        assertEquals(food, moved.food);
        assertEquals(List.of(17, 21, 5, 6, 7), List.of(moved.wood, moved.stone, moved.coal, moved.iron, moved.diamond));
        assertEquals(king, king(restored, city.id));
        assertEquals(nextPersonId, restored.nextResidentId());
        assertEquals(people.stream().map(person -> person.id).toList(),
                restored.residentsOf(city.id).stream().map(person -> person.id).toList());
        assertEquals(child.parentA, restored.resident(child.id).parentA);
        assertEquals(child.parentB, restored.resident(child.id).parentB);
        assertFalse(restored.life().hasHousingSurvey(city.id));
        assertEquals(0, restored.civic().extraFields(city.id));
        assertEquals(restored.day(), restored.life().lastRelocationDay(city.id));
        assertFalse(restored.relocating(city.id));
    }

    @Test void travelPaysExactDailyRationsAndLeavesSeedGrainAfterArrival() {
        SandboxSim sim = trial(new Terrain());
        City city = capital(sim);
        int daily = CivicFood.dailyNeed(city);
        int initialFood = city.food;
        long seedGrain = CityGrowth.seedReserve(city.population);
        var residents = sim.residentsOf(city.id).stream().map(person -> person.id).toList();

        sim.tick();
        assertTrue(sim.relocating(city.id));
        assertEquals(initialFood - daily, city.food);
        for (int day = 1; day < TRAVEL_DAYS; day++) {
            sim.tick();
            assertTrue(sim.relocating(city.id));
            assertEquals(initialFood - (day + 1) * daily, city.food);
        }

        sim.tick();
        assertFalse(sim.relocating(city.id));
        assertEquals(FARM_X, city.x);
        assertEquals(seedGrain, city.food);
        assertEquals(residents, sim.residentsOf(city.id).stream().map(person -> person.id).toList());
        assertFalse(sim.chronicle().stream().anyMatch(row -> row.name().contains("迁居途中饥荒")));
    }

    @Test void cityNeedsEnoughFoodForTheRoadAndSeedGrainToSettleBareLand() {
        SandboxSim sim = trial(new Terrain());
        City city = capital(sim);
        int needed = city.food - CivicFood.dailyNeed(city);

        for (int stock : List.of(-1, 0, needed - 1)) {
            city.food = stock;
            famine(sim, city);
            assertFalse(sim.relocating(city.id));
            assertEquals(stock, city.food);
        }

        city.food = needed;
        famine(sim, city);
        assertTrue(sim.relocating(city.id));
        assertEquals(needed, city.food);
    }

    @Test void aDetourNeedsTheFoodForItsActualLength() {
        SimTerrain terrain = new SimTerrain() {
            @Override public boolean isSettleable(int x, int z) { return x != 60 || z == CENTER_Z + 4; }
            @Override public double foodYield(int x, int z) { return x >= FARM_X && z == CENTER_Z ? 1.4 : 0.3; }
        };
        SandboxSim sim = trial(terrain);
        City city = capital(sim);
        int daily = CivicFood.dailyNeed(city);
        city.food -= daily;
        famine(sim, city);
        assertFalse(sim.relocating(city.id));

        // 过河再回到原纬度，多走八格。
        city.food += 2 * daily;
        famine(sim, city);
        assertEquals(FARM_X, sim.life().refuge(city.id).targetX());
        assertEquals(CENTER_Z, sim.life().refuge(city.id).targetZ());
    }

    @Test void starvingCityCanReachSupportedTownInOneDayButCannotAffordAnOvernightStop() {
        SandboxSim sim = trial(new Terrain());
        City from = capital(sim);
        City to = sim.city(sim.foundCityForce(from.polityId, FARM_X, CENTER_Z, 25, "东城"));
        to.food = 500;
        sim.life().setCompletedHomes(to.id, Math.ceilDiv(from.population + to.population, HousingCapacity.PER_HOME));
        var refugees = sim.residentsOf(from.id).stream().map(person -> person.id).toList();
        int fundedStock = to.food;
        from.food = -CivicFood.dailyNeed(from);

        sim.setMarchSpeed(FARM_X - HOME_X - 1);
        famine(sim, from);
        assertFalse(sim.relocating(from.id));
        assertEquals(fundedStock, to.food);

        sim.setMarchSpeed(FARM_X - HOME_X);
        famine(sim, from);
        assertEquals(to.id, sim.life().refuge(from.id).targetCityId());
        sim.tick();
        assertNull(sim.city(from.id));
        assertEquals(105, to.population);
        assertEquals(fundedStock - CivicFood.dailyNeed(to), to.food);
        for (int resident : refugees) assertEquals(to.id, sim.resident(resident).cityId);
    }

    @Test void aConvoyShortOfFoodChoosesACloserTownThatCanFeedIt() {
        SandboxSim sim = trial(new Terrain());
        City from = capital(sim);
        famine(sim, from);
        RefugeMigration.advance(sim);
        assertEquals(new Point(HOME_X + MARCH_SPEED, CENTER_Z), RefugeMigration.position(sim, from.id));

        City to = sim.city(sim.foundCityForce(from.polityId, HOME_X + 2 * MARCH_SPEED, CENTER_Z, 25, "东城"));
        int arrivalStock = 500;
        to.food = arrivalStock;
        var refugees = sim.residentsOf(from.id).stream().map(person -> person.id).toList();
        from.food = 0;
        RefugeMigration.advance(sim);
        assertNull(sim.city(from.id));
        assertEquals(arrivalStock, to.food);
        for (int resident : refugees) assertEquals(to.id, sim.resident(resident).cityId);
    }

    @Test void farmCityNeedsConsecutiveFamineEvenWhenItsReliefCanFundTheMove() {
        SandboxSim sim = trial(new Terrain());
        City city = capital(sim);
        sim.setRefugeCheck((cityId, x, z, population) -> true);
        int daily = CivicFood.dailyNeed(city);
        int fundedStock = city.food - daily;
        sim.state.day = 1;
        city.food = -daily;
        sim.state.cityTrends.closeDay(sim.day(), sim.cities());
        sim.state.day++;
        city.food = fundedStock;
        famine(sim, city);
        assertFalse(sim.relocating(city.id));

        city.food = -daily;
        sim.state.cityTrends.closeDay(sim.day(), sim.cities());
        sim.state.day++;
        city.food = fundedStock;
        famine(sim, city);
        assertEquals(FARM_X, sim.life().refuge(city.id).targetX());
    }

    @Test void onlyOneSurvivorCannotStaffASettlementOnBareLand() {
        SandboxSim sim = trial(new Terrain());
        int owner = sim.foundPolity("西岸", 0xff008833);
        City city = sim.city(sim.foundCityForce(owner, HOME_X, CENTER_Z, 1, "西京"));
        city.food = 100;
        famine(sim, city);
        assertFalse(sim.relocating(city.id));
        assertEquals(1, sim.rosterSize(city.id));
        assertEquals(100, city.food);
    }

    @Test void aNewSiteGetsTimeToRecoverBeforeAnotherMove() {
        SandboxSim sim = trial(new Terrain());
        City city = capital(sim);
        famine(sim, city);
        for (int i = 0; i < TRAVEL_DAYS; i++) RefugeMigration.advance(sim);
        assertEquals(FARM_X, city.x);
        assertFalse(sim.relocating(city.id));

        sim.setRefugeCheck((cityId, x, z, population) -> x != FARM_X || z != CENTER_Z);
        sim.state.day++;
        famine(sim, city);
        assertFalse(sim.relocating(city.id));
        assertEquals(FARM_X, city.x);

        sim.state.day += 12;
        famine(sim, city);
        assertTrue(sim.relocating(city.id));
    }

    @Test void aStarvedConvoyRetainsItsKingGarrisonAndARealCivilianRoster() {
        Terrain terrain = new Terrain();
        SandboxSim sim = trial(terrain);
        City city = capital(sim);
        int king = king(sim, city.id);
        List<Integer> guards = sim.residentsOf(city.id).stream()
                .filter(resident -> resident.duty == ResidentDuty.SOLDIER).map(resident -> resident.id).toList();
        famine(sim, city);
        assertTrue(sim.relocating(city.id));
        terrain.blocked = true;
        for (int i = 0; i < 100; i++) {
            sim.state.day++;
            RefugeMigration.settleInTransit(sim);
        }
        assertTrue(sim.relocating(city.id));
        assertEquals(king, king(sim, city.id));
        assertTrue(guards.stream().allMatch(id -> sim.resident(id) != null));
        assertTrue(sim.residentsOf(city.id).stream().anyMatch(resident -> resident.duty == ResidentDuty.CITIZEN));
        assertTrue(city.population < 80);
        assertEquals(city.population, sim.residentsOf(city.id).size());
        assertTrue(sim.chronicle().stream().anyMatch(row -> row.name().contains("迁居途中饥荒")));
    }

    @Test void defenseAndActiveGarrisonFloorKeepTheCityHome() {
        SandboxSim defending = trial(new Terrain());
        City fortress = capital(defending);
        fortress.policy = CityPolicy.DEFEND;
        famine(defending, fortress);
        assertFalse(defending.relocating(fortress.id));

        SandboxSim sim = trial(new Terrain());
        City city = capital(sim);
        sim.createMission(city.polityId, Mission.Type.GARRISON_FLOOR, city.id, city.x, city.z, 3);
        famine(sim, city);
        assertFalse(sim.relocating(city.id));
    }

    @Test void newSitesWaitWhileExpansionIsPausedAndArmiesMustBeHomeBeforeLeaving() {
        SandboxSim sim = trial(new Terrain());
        City city = capital(sim);
        var polity = sim.polity(city.polityId);
        polity.expansionPaused = true;
        famine(sim, city);
        assertFalse(sim.relocating(city.id));
        polity.expansionPaused = false;

        Army army = new Army(1, city.polityId, city.id, city.x + 4, city.z, 4, 0);
        sim.state.armies.put(army.id, army);
        famine(sim, city);
        assertFalse(sim.relocating(city.id));
        sim.state.armies.remove(army.id);
        famine(sim, city);
        Point position = RefugeMigration.position(sim, city.id);
        assertNotNull(position);
        polity.expansionPaused = true;
        RefugeMigration.advance(sim);
        assertEquals(position, RefugeMigration.position(sim, city.id));
        polity.expansionPaused = false;
        RefugeMigration.advance(sim);
        assertNotEquals(position, RefugeMigration.position(sim, city.id));
    }

    @Test void disconnectedFarmlandAndBlockedRouteWaitForAnActualLandPath() {
        Terrain terrain = new Terrain();
        SandboxSim sim = trial(terrain);
        City city = capital(sim);
        terrain.blocked = true;
        famine(sim, city);
        assertFalse(sim.relocating(city.id));
        assertEquals(HOME_X, city.x);
        assertEquals(80, sim.residentsOf(city.id).size());

        terrain.blocked = false;
        famine(sim, city);
        RefugeMigration.advance(sim);
        Point position = RefugeMigration.position(sim, city.id);
        terrain.blocked = true;
        RefugeMigration.advance(sim);
        assertEquals(position, RefugeMigration.position(sim, city.id));
        assertEquals(1, sim.cities().size());
        assertEquals(HOME_X, city.x);

        terrain.blocked = false;
        for (int i = 0; i < 10; i++) RefugeMigration.advance(sim);
        assertEquals(FARM_X, city.x);
        assertFalse(sim.relocating(city.id));
    }

    @Test void capitalCanJoinAnExistingTownWithTheSameKingAndWithoutFreshResidents() {
        SandboxSim sim = trial(new Terrain());
        City from = capital(sim);
        City to = sim.city(sim.foundCityForce(from.polityId, 86, CENTER_Z, 25, "东城"));
        to.food = 500;
        sim.life().setCompletedHomes(to.id, Math.ceilDiv(from.population + to.population, HousingCapacity.PER_HOME));
        List<Integer> refugees = sim.residentsOf(from.id).stream().map(resident -> resident.id).toList();
        int king = king(sim, from.id);
        int nextPersonId = sim.nextResidentId();
        int stock = from.food + to.food;
        int wood = from.wood + to.wood;
        famine(sim, from);
        assertEquals(to.id, sim.life().refuge(from.id).targetCityId());
        for (int i = 0; i < 12; i++) RefugeMigration.advance(sim);
        assertNull(sim.city(from.id));
        assertEquals(List.of(to.id), List.copyOf(sim.polity(from.polityId).cityIds));
        assertEquals(to.id, sim.polity(from.polityId).capitalCityId);
        assertEquals(king, king(sim, to.id));
        assertEquals(to.id, sim.resident(king).cityId);
        assertEquals(105, sim.residentsOf(to.id).size());
        for (int personId : refugees) assertEquals(to.id, sim.resident(personId).cityId);
        assertEquals(nextPersonId, sim.nextResidentId());
        assertEquals(stock, to.food);
        assertEquals(wood, to.wood);
    }

    @Test void aForeignCityCanCloseTheOnlyRouteToFarmland() {
        SimTerrain corridor = new SimTerrain() {
            @Override public boolean isSettleable(int x, int z) { return z == CENTER_Z; }
            @Override public double foodYield(int x, int z) { return x >= FARM_X ? 1.4 : 0.3; }
        };
        SandboxSim sim = trial(corridor);
        City city = capital(sim);
        int neighbor = sim.foundPolity("北岸", 0xff3344ff);
        sim.foundCityForce(neighbor, 95, CENTER_Z, 25, "关城");
        famine(sim, city);
        assertFalse(sim.relocating(city.id));
        assertEquals(HOME_X, city.x);
        assertEquals(80, sim.residentsOf(city.id).size());
    }

    @Test void laterDaysCheckFarmlandBeyondTheFirstLayoutBatch() {
        SimTerrain corridor = new SimTerrain() {
            @Override public boolean isSettleable(int x, int z) { return z == CENTER_Z; }
            @Override public double foodYield(int x, int z) { return x >= FARM_X ? 1.4 : 0.3; }
        };
        SandboxSim sim = trial(corridor);
        City city = capital(sim);
        int distantSite = 124;
        city.food = Math.ceilDiv(distantSite - HOME_X, MARCH_SPEED) * CivicFood.dailyNeed(city)
                + Math.toIntExact(CityGrowth.seedReserve(city.population));
        sim.setRefugeCheck((cityId, x, z, population) -> x == distantSite && z == CENTER_Z);
        famine(sim, city);
        assertFalse(sim.relocating(city.id));

        sim.state.day++;
        famine(sim, city);
        assertEquals(distantSite, sim.life().refuge(city.id).targetX());
    }

    @Test void wholeCityWaitsForItsHuntCargoBeforeDeparting() {
        SandboxSim sim = trial(new Terrain());
        City city = capital(sim);
        var hunter = sim.residentsOf(city.id).getLast();
        sim.civic().putHuntCargo(new CivicFood.HuntCargo(city.id, city.polityId, hunter.id, 12, false));
        famine(sim, city);
        assertFalse(sim.relocating(city.id));
        assertEquals(12, sim.civic().huntCargo(city.id).amount());
        sim.civic().clearHuntCargo(city.id);
        famine(sim, city);
        assertTrue(sim.relocating(city.id));
    }
}
