package com.yumo233.worldbox.sim.internal;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.sim.CivicFood;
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
        var needy = sim.city(sim.foundCityForce(polity, 100, 100, 3, "缺粮城"));
        var donor = sim.city(sim.foundCityForce(polity, 200, 100, 8, "有粮城"));
        var foreign = sim.city(sim.foundCityForce(rival, 300, 100, 8, "外国城"));
        sim.setTrialFrontier(true);
        sim.state.day = 2;
        int keep = donor.population * SimRules.START_FOOD_DAYS;
        needy.food = 0;
        donor.food = keep + CivicFood.dailyNeed(donor) + 5;
        foreign.food = keep + CivicFood.dailyNeed(foreign) + 5;

        sim.dayLedger.settleCities();

        assertEquals(keep, donor.food);
        assertEquals(keep + 5, foreign.food);
        assertEquals(5 - CivicFood.dailyNeed(needy), needy.food);
        assertEquals(CivicFood.dailyNeed(needy), sim.residentsOf(needy.id).stream()
                .filter(person -> !person.hungry(2)).count());
    }

    @Test
    void alliedEmergencyFoodIsPaidAndIssuedBeforeFamineOnlyOnce() {
        var sim = new SandboxSim(41, 512, SimTerrain.allLand());
        int player = sim.foundPolity("甲", 0xFF112233);
        int recipient = sim.foundPolity("乙", 0xFF112244);
        int secondDonor = sim.foundPolity("丙", 0xFF112255);
        var donor = sim.city(sim.foundCityForce(player, 100, 100, 8, "玩家粮仓"));
        var needy = sim.city(sim.foundCityForce(recipient, 200, 100, 3, "缺粮城"));
        var backup = sim.city(sim.foundCityForce(secondDonor, 300, 100, 8, "友军粮仓"));
        sim.bindPlayerPolity("00000000-0000-0000-0000-000000000001", player);
        sim.setStance(player, recipient, Stance.ALLIANCE);
        sim.setStance(secondDonor, recipient, Stance.ALLIANCE);
        sim.setTrialFrontier(true);
        sim.state.day = 2;
        int keep = donor.population * 2 * SimRules.START_FOOD_DAYS;
        int need = CivicFood.dailyNeed(needy);
        donor.food = keep + CivicFood.dailyNeed(donor) + need;
        backup.food = keep + CivicFood.dailyNeed(backup) + need;
        needy.food = 0;

        sim.dayLedger.settleCities();
        sim.updateAiDiplomacy();

        assertEquals(keep, donor.food);
        assertEquals(keep + need, backup.food);
        assertEquals(0, needy.food);
        assertEquals(3, needy.population);
        assertEquals(need, sim.residentsOf(needy.id).stream().filter(person -> !person.hungry(2)).count());
        assertEquals(need, sim.diplomacy().memory().between(player, recipient).aidSent().food());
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

    private static Resident resident(int id) {
        return new Resident(id, 1, "居民", ResidentDuty.CITIZEN, 0);
    }
}
