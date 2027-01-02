package com.yumo233.worldbox.sim.internal;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.sim.CivicFood;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.CityPolicy;
import com.yumo233.worldbox.sim.Resident;
import com.yumo233.worldbox.sim.ResidentDuty;
import com.yumo233.worldbox.sim.SimRules;
import com.yumo233.worldbox.sim.SimTerrain;
import com.yumo233.worldbox.sim.Stance;

class ResidentRationsTest {
    @Test
    void dayLedgerPaysOnceBeforeUnobservedResidentsEat() {
        var sim = new SandboxSim(41, 512, SimTerrain.allLand());
        int polity = sim.foundPolity("甲", 0xFF112233);
        int cityId = sim.foundCityForce(polity, 100, 100, 10, "一城");
        sim.setTrialFrontier(true);
        sim.state.day = 2;
        var city = sim.city(cityId);
        int need = CivicFood.dailyNeed(city);
        city.food = need;

        sim.dayLedger.updateCityDaily(city);

        assertEquals(0, city.food);
        assertEquals(need, sim.residentsOf(cityId).stream().filter(person -> !person.hungry(2)).count());
    }

    @Test
    void allocationOnlyCoversPaidPortionsAndRotatesBetweenResidents() {
        Resident first = resident(1);
        Resident second = resident(2);
        Resident third = resident(3);
        var roster = List.of(third, second, first);

        ResidentRations.distribute(roster, 2, 3, -2, id -> true);
        ResidentRations.distribute(roster, 2, 3, -2, id -> true);
        assertTrue(first.hasRation(2));
        assertFalse(second.hasRation(2));
        assertFalse(third.hasRation(2));

        ResidentRations.distribute(roster, 3, 3, -1, id -> true);
        assertEquals(2, first.lastRationDay());
        assertEquals(3, second.lastRationDay());
        assertEquals(3, third.lastRationDay());
    }

    @Test
    void stockedTownCanFundSameKingdomMealsWithoutTodaysHarvest() {
        var sim = new SandboxSim(41, 512, SimTerrain.allLand());
        int polity = sim.foundPolity("甲", 0xFF112233);
        int rival = sim.foundPolity("乙", 0xFF112244);
        var needy = sim.city(sim.foundCityForce(polity, 164, 100, 8, "缺粮城"));
        var donor = sim.city(sim.foundCityForce(polity, 100, 100, 12, "有粮城"));
        var foreign = sim.city(sim.foundCityForce(rival, 300, 100, 8, "外国城"));
        sim.setTrialFrontier(true);
        sim.setMarchSpeed(32);
        sim.setCityPolicy(needy.id, CityPolicy.DEFEND);
        sim.state.day = 2;
        int keep = donor.population * SimRules.START_FOOD_DAYS;
        int foreignStock = foreign.population * SimRules.START_FOOD_DAYS + 5;
        int cargo = 8;
        needy.food = 0;
        donor.food = keep + CivicFood.dailyNeed(donor) + cargo;
        foreign.food = foreignStock + CivicFood.dailyNeed(foreign);
        int need = CivicFood.dailyNeed(needy);

        sim.dayLedger.settleCities();

        assertEquals(keep, donor.food);
        assertEquals(foreignStock, foreign.food);
        assertEquals(-need, needy.food);
        assertEquals(0, issuedRations(sim, needy));
        var shipments = sim.diplomacy().grainShipments;
        var load = shipments.snapshot().getFirst();
        assertEquals(new GrainShipment(donor.id, polity, needy.id, polity, 100, 100, cargo, false, false), load);
        assertEquals(1, shipments.snapshot().size());

        sim.state.day = 3;
        int donorAfterTravel = donor.food - CivicFood.dailyNeed(donor);
        need = CivicFood.dailyNeed(needy);
        sim.dayLedger.settleCities();

        assertEquals(donorAfterTravel, donor.food);
        assertEquals(-need, needy.food);
        assertEquals(0, issuedRations(sim, needy));
        assertEquals(List.of(load.moveTo(new SiteSelector.Point(132, 100), cargo, false)), shipments.snapshot());

        sim.state.day = 4;
        int donorAfterArrival = donor.food - CivicFood.dailyNeed(donor);
        need = CivicFood.dailyNeed(needy);
        sim.dayLedger.settleCities();

        assertEquals(donorAfterArrival, donor.food);
        assertEquals(cargo - need, needy.food);
        assertTrue(shipments.snapshot().isEmpty());
        assertRationsIssuedOnce(sim, needy, need);
    }

    @Test
    void alliedEmergencyFoodIsPaidAndIssuedBeforeFamineOnlyOnce() {
        var sim = new SandboxSim(41, 512, SimTerrain.allLand());
        sim.setSettleMinDistance(40);
        int player = sim.foundPolity("甲", 0xFF112233);
        int recipient = sim.foundPolity("乙", 0xFF112244);
        int secondDonor = sim.foundPolity("丙", 0xFF112255);
        var donor = sim.city(sim.foundCityForce(player, 100, 100, 12, "玩家粮仓"));
        var needy = sim.city(sim.foundCityForce(recipient, 164, 100, 8, "缺粮城"));
        var backup = sim.city(sim.foundCityForce(secondDonor, 300, 100, 12, "友军粮仓"));
        sim.bindPlayerPolity("00000000-0000-0000-0000-000000000001", player);
        sim.setStance(player, recipient, Stance.ALLIANCE);
        sim.setStance(secondDonor, recipient, Stance.ALLIANCE);
        sim.setTrialFrontier(true);
        sim.setMarchSpeed(32);
        sim.setCityPolicy(needy.id, CityPolicy.DEFEND);
        sim.state.day = 2;
        int keep = donor.population * 2 * SimRules.START_FOOD_DAYS;
        int cargo = donor.population;
        int need = CivicFood.dailyNeed(needy);
        donor.food = keep + CivicFood.dailyNeed(donor) + cargo;
        backup.food = keep + 3 * CivicFood.dailyNeed(backup) + cargo;
        needy.food = 0;
        var shipments = sim.diplomacy().grainShipments;
        assertTrue(shipments.canDispatch(sim, backup, needy));

        int backupAfterDispatch = backup.food - CivicFood.dailyNeed(backup);
        sim.dayLedger.settleCities();
        sim.updateAiDiplomacy();

        assertEquals(keep, donor.food);
        assertEquals(backupAfterDispatch, backup.food);
        assertEquals(-need, needy.food);
        assertEquals(0, issuedRations(sim, needy));
        var load = new GrainShipment(donor.id, player, needy.id, recipient, 100, 100, cargo, false, false);
        assertEquals(List.of(load), shipments.snapshot());
        assertEquals(-1, sim.diplomacy().memory().between(player, recipient).aidSent().day());

        sim.state.day = 3;
        int donorAfterTravel = donor.food - CivicFood.dailyNeed(donor);
        int backupAfterTravel = backup.food - CivicFood.dailyNeed(backup);
        need = CivicFood.dailyNeed(needy);
        sim.dayLedger.settleCities();
        sim.updateAiDiplomacy();

        assertEquals(donorAfterTravel, donor.food);
        assertEquals(backupAfterTravel, backup.food);
        assertEquals(-need, needy.food);
        assertEquals(0, issuedRations(sim, needy));
        assertEquals(List.of(load.moveTo(new SiteSelector.Point(132, 100), cargo, false)), shipments.snapshot());
        assertEquals(-1, sim.diplomacy().memory().between(player, recipient).aidSent().day());

        sim.state.day = 4;
        int beforeArrival = needy.population;
        int donorAfterArrival = donor.food - CivicFood.dailyNeed(donor);
        int backupAfterArrival = backup.food - CivicFood.dailyNeed(backup);
        need = CivicFood.dailyNeed(needy);
        sim.dayLedger.settleCities();
        sim.updateAiDiplomacy();

        assertEquals(donorAfterArrival, donor.food);
        assertEquals(backupAfterArrival, backup.food);
        assertEquals(cargo - need, needy.food);
        assertEquals(beforeArrival, needy.population);
        assertTrue(shipments.snapshot().isEmpty());
        assertEquals(new DiplomaticMemory.Aid(4, cargo),
                sim.diplomacy().memory().between(player, recipient).aidSent());
        assertEquals(-1, sim.diplomacy().memory().between(secondDonor, recipient).aidSent().day());
        assertEquals(1, sim.recentEvents(20).stream()
                .filter(event -> DiplomaticMemory.KEY_RELIEF.equals(event.messageKey())).count());
        assertRationsIssuedOnce(sim, needy, need);
    }

    @Test
    void scarceGrainGoesToHungryResidentsWithoutAnExistingClaimFirst() {
        Resident alreadyServed = resident(1);
        alreadyServed.ateFood(2);
        Resident alreadyReserved = resident(2);
        alreadyReserved.reserveRation(2);
        Resident withoutFood = resident(3);

        ResidentRations.distribute(List.of(alreadyServed, alreadyReserved, withoutFood), 3, 3, -2, id -> true);

        assertFalse(alreadyServed.hasRation(3));
        assertTrue(withoutFood.hasRation(3));
        assertEquals(2, alreadyReserved.lastRationDay());
        assertTrue(alreadyReserved.hasRation(3));
    }

    @Test
    void anEmptyStoreCannotEndHunger() {
        Resident person = resident(1);
        ResidentRations.distribute(List.of(person), 2, 1, -1, id -> false);
        assertFalse(person.hasRation(2));
        assertFalse(person.eatRation(2));
        assertTrue(person.hungry(2));
        person.ateFood(2);
        assertFalse(person.hungry(2));
        assertTrue(person.hungry(4));
    }

    @Test
    void nearAndFarShareASingleClaimThatSurvivesBodyChanges() {
        Resident near = resident(1);
        Resident far = resident(2);
        var roster = List.of(near, far);
        ResidentRations.distribute(roster, 2, 2, 0, id -> id == near.id);
        assertTrue(near.hungry(2));
        assertTrue(near.hasRation(2));
        assertFalse(far.hungry(2));
        assertFalse(far.eatRation(2));

        ResidentRations.distribute(roster, 2, 2, 0, id -> false);
        assertFalse(near.hungry(2));
        assertFalse(near.eatRation(2));
        assertEquals(far.mealState(), near.moveTo(2).mealState());
    }

    @Test
    void saveRoundTripPreservesPaidButUnclaimedRations() {
        var sim = new SandboxSim(41, 512, SimTerrain.allLand());
        int polity = sim.foundPolity("甲", 0xFF112233);
        int city = sim.foundCityForce(polity, 100, 100, 3, "一城");
        assertArrayEquals(new byte[0], ResidentMealCodec.capture(sim));
        ResidentMealCodec.restore(sim, new byte[0]);
        Resident person = sim.residentsOf(city).getFirst();
        person.reserveRation(sim.day());
        var bytes = ResidentMealCodec.capture(sim);
        assertTrue(person.eatRation(sim.day()));
        ResidentMealCodec.restore(sim, bytes);
        assertTrue(person.eatRation(sim.day()));
        assertFalse(person.eatRation(sim.day()));
    }

    private static long issuedRations(SandboxSim sim, City city) {
        return sim.residentsOf(city.id).stream().filter(person -> person.lastRationDay() == sim.day()).count();
    }

    private static void assertRationsIssuedOnce(SandboxSim sim, City city, int need) {
        var roster = sim.residentsOf(city.id);
        assertEquals(need, issuedRations(sim, city));
        assertEquals(need, roster.stream().filter(person -> person.mealState().lastMealDay() == sim.day()).count());
        var meals = roster.stream().map(Resident::mealState).toList();
        ResidentRations.distribute(roster, sim.day(), need, city.food, id -> false);
        assertEquals(meals, roster.stream().map(Resident::mealState).toList());
    }

    private static Resident resident(int id) {
        return new Resident(id, 1, "居民", ResidentDuty.CITIZEN, 0);
    }
}
