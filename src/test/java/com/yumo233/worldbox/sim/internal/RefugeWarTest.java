package com.yumo233.worldbox.sim.internal;

import com.yumo233.worldbox.sim.Army;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.CivicArea;
import com.yumo233.worldbox.sim.CivicFood;
import com.yumo233.worldbox.sim.CivicJob;
import com.yumo233.worldbox.sim.FieldOrder;
import com.yumo233.worldbox.sim.ResidentDuty;
import com.yumo233.worldbox.sim.SimEventKind;
import com.yumo233.worldbox.sim.SimRules;
import com.yumo233.worldbox.sim.Stance;
import com.yumo233.worldbox.sim.TrialLifeState.RefugeJourney;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RefugeWarTest {
    private final SandboxSim sim = new SandboxSim(481L, 256);
    private final City west = city("西国", 60);
    private final City east = city("东国", 180);

    private City city(String name, int x) {
        int polity = sim.foundPolity(name, 0xff008833);
        return sim.city(sim.foundCityForce(polity, x, 80, 120, name + "都城"));
    }

    private void startJourney(City city) {
        sim.life().setRefuge(new RefugeJourney(city.id, city.polityId, 0, city.x + 24, city.z, city.x + 4, city.z));
    }

    @Test void electionWaitsForLastAvailableCarriersToDeliver() {
        sim.setTrialFrontier(true);
        var citizens = sim.residentsOf(west.id);
        var courier = citizens.getFirst();
        var hunter = citizens.getLast();
        for (var person : citizens) person.duty = ResidentDuty.SOLDIER;
        courier.duty = hunter.duty = ResidentDuty.CITIZEN;
        var job = sim.civic().post(west, CivicJob.Kind.ORE, CivicArea.near(west), true, false);
        assertTrue(sim.civic().claim(job, courier.id));
        job.amount = 1;
        sim.civic().change(job, CivicJob.Stage.RETURNING, "");
        sim.civic().putHuntCargo(new CivicFood.HuntCargo(west.id, west.polityId, hunter.id, 12, false));

        RoyalSuccession.settle(sim);
        assertEquals(ResidentDuty.CITIZEN, courier.duty);
        assertEquals(ResidentDuty.CITIZEN, hunter.duty);
        assertEquals(1, job.amount);
        sim.civic().clearHuntCargo(west.id);
        RoyalSuccession.settle(sim);
        assertEquals(ResidentDuty.KING, hunter.duty);
        assertEquals(ResidentDuty.CITIZEN, courier.duty);
    }

    @Test void existingAssaultAndReinforcementCannotReachAnAbandonedCity() {
        sim.setTrialFrontier(true);
        sim.setStance(west.polityId, east.polityId, Stance.WAR);
        City reserve = sim.city(sim.foundCityForce(east.polityId, 215, 80, 120, "东国援城"));
        west.troops = 80;
        reserve.troops = 10;
        var ordered = sim.orderPolityAttack(west.polityId, east.polityId, east.id);
        assertTrue(ordered.success(), ordered.reason());
        Army attacker = sim.army(ordered.armyId());
        attacker.x = east.x;
        attacker.z = east.z;
        Army relief = sim.army(sim.spawnArmy(reserve.id, 5));
        sim.orderArmy(relief.id, east.id);
        int population = east.population;
        int food = east.food;
        int defenders = east.troops;
        int owner = east.polityId;

        startJourney(east);
        sim.resolveBattle(attacker, east);
        sim.updateArmies();

        assertEquals(0, attacker.targetCityId);
        assertFalse(sim.state.orderedEnemyByArmy.containsKey(attacker.id));
        assertEquals(0, relief.targetCityId);
        assertEquals(reserve.x, relief.x);
        assertEquals(owner, east.polityId);
        assertEquals(population, east.population);
        assertEquals(food, east.food);
        assertEquals(defenders, east.troops);
        assertTrue(sim.drainBattles().isEmpty());
    }

    @Test void dispatchRejectsBothEndsAndResumesFromSettledCity() {
        sim.setTrialFrontier(true);
        sim.setStance(west.polityId, east.polityId, Stance.WAR);
        west.troops = 80;
        east.troops = 80;
        City reserve = sim.city(sim.foundCityForce(east.polityId, 215, 80, 120, "东国援城"));
        reserve.troops = 5;
        Army existing = sim.army(sim.spawnArmy(reserve.id, 5));
        startJourney(west);
        sim.recomputePolityTroops();
        int westTroops = west.troops;
        int eastTroops = east.troops;

        assertFalse(sim.orderPolityAttack(west.polityId, east.polityId, east.id).success());
        assertFalse(sim.orderPolityAttack(east.polityId, west.polityId, west.id).success());
        assertFalse(sim.orderDetachment(west.polityId, west.id, east.id, 30).success());
        assertFalse(sim.orderDetachment(east.polityId, east.id, west.id, 30).success());
        assertThrows(IllegalArgumentException.class, () -> sim.orderAttack(west.id, east.id));
        assertThrows(IllegalArgumentException.class, () -> sim.orderAttack(east.id, west.id));
        assertThrows(IllegalArgumentException.class, () -> sim.orderArmy(existing.id, west.id));
        assertThrows(IllegalArgumentException.class, () -> sim.spawnArmy(west.id, 5));
        assertThrows(IllegalArgumentException.class,
                () -> sim.dispatchField(west.polityId, west.id, FieldOrder.Mode.SCOUT, west.x + 1, west.z, 3));
        sim.updateAiArmies();
        assertEquals(1, sim.armies().size());
        assertEquals(westTroops, west.troops);
        assertEquals(eastTroops, east.troops);

        west.x += 24;
        sim.life().removeRefuge(west.id);
        var ordered = sim.orderPolityAttack(west.polityId, east.polityId, east.id);
        assertTrue(ordered.success(), ordered.reason());
        assertEquals(west.x, sim.army(ordered.armyId()).x);
    }

    @Test void queuedAttackIsCancelledIfItsTargetLeavesDuringWarPreparation() {
        sim.setTrialFrontier(true);
        sim.polity(west.polityId).renown = SimRules.WAR_RENOWN_MIN;
        west.troops = 80;
        var refused = sim.orderPolityAttack(west.polityId, east.polityId, east.id);
        assertFalse(refused.success(), refused.reason());
        assertTrue(refused.reason().contains("请先确认宣战"), refused.reason());
        var declaration = sim.diplomacy().declareWar(sim, west.polityId, east.polityId);
        assertTrue(declaration.ok(), declaration.message());
        assertEquals(Stance.TENSION, sim.stance(west.polityId, east.polityId));
        var order = sim.orderPolityAttack(west.polityId, east.polityId, east.id);
        assertTrue(order.queued(), order.reason());
        assertEquals(sim.diplomacy().warStartDay(west.polityId, east.polityId), order.warStartDay());

        startJourney(east);
        sim.state.day = order.warStartDay();
        sim.diplomacy().dailyTick(sim);
        assertEquals(Stance.WAR, sim.stance(west.polityId, east.polityId));
        sim.army.dispatchPendingAttacks();

        assertFalse(sim.state.pendingAttacks.containsKey(west.polityId));
        assertTrue(sim.armies().isEmpty());
        assertEquals(80, west.troops);
    }

    @Test void warStartWithdrawsBothTrialPartiesAndLeavesNeutralExpeditionAlone() {
        sim.setTrialFrontier(true);
        City neutral = city("中立国", 120);
        Army westColony = expedition(west);
        Army eastColony = expedition(east);
        Army neutralColony = expedition(neutral);
        ColonyExpedition prior = sim.state.colonyExpeditions.get(westColony.id);
        var traveling = List.copyOf(prior.residents);
        assertFalse(traveling.isEmpty());

        assertTrue(sim.declareWar(west.polityId, east.polityId));
        sim.setStance(west.polityId, east.polityId, Stance.WAR);

        assertSame(prior, sim.state.colonyExpeditions.get(westColony.id));
        assertEquals(traveling, prior.residents);
        assertEquals(48, prior.food);
        assertTrue(prior.returning);
        assertTrue(sim.state.colonyExpeditions.get(eastColony.id).returning);
        assertFalse(sim.state.colonyExpeditions.get(neutralColony.id).returning);
        assertEquals(2, sim.drainFrontierNotices().size());
    }

    @Test void trialFieldDefeatAndEliminationRecordExpeditionLossesOnce() {
        sim.setTrialFrontier(true);
        Army fallen = expedition(west);
        var lost = sim.state.colonyExpeditions.get(fallen.id);
        Army attacker = new Army(1_000, east.polityId, east.id, fallen.x, fallen.z, 100, 0);

        sim.army.resolveFieldBattle(attacker, fallen, fallen.x, fallen.z);
        sim.updateArmies();
        assertNull(sim.army(fallen.id));
        assertNull(sim.state.colonyExpeditions.get(fallen.id));
        var battlefield = sim.drainFrontierNotices();
        assertEquals(1, battlefield.size());
        assertTrue(battlefield.getFirst().message().contains(lost.population + " 名队员及 " + lost.food + " 份随行粮"));
        assertTrue(sim.chronicle().stream().anyMatch(row -> row.kind() == SimEventKind.BATTLE.ordinal()
                && row.name().contains("开拓队 #" + fallen.id)));

        Army abroad = expedition(west);
        var lostOnElimination = sim.state.colonyExpeditions.get(abroad.id);
        sim.captureCity(west, attacker);
        sim.flushEliminations();
        assertNull(sim.polity(abroad.polityId));
        assertNull(sim.army(abroad.id));
        assertNull(sim.state.colonyExpeditions.get(abroad.id));
        var elimination = sim.drainFrontierNotices();
        assertEquals(1, elimination.size());
        assertTrue(elimination.getFirst().message().contains(lostOnElimination.population
                + " 名队员及 " + lostOnElimination.food + " 份随行粮"));
        assertTrue(sim.chronicle().stream().anyMatch(row -> row.kind() == SimEventKind.POLITY_DESTROYED.ordinal()
                && row.name().contains("开拓队 #" + abroad.id)));
        sim.flushEliminations();
        assertTrue(sim.drainFrontierNotices().isEmpty());
    }

    @Test void ordinarySandboxKeepsItsExpeditionOrderOnWarStart() {
        Army army = expedition(west);
        sim.setStance(west.polityId, east.polityId, Stance.WAR);
        assertFalse(sim.state.colonyExpeditions.get(army.id).returning);
        assertTrue(sim.drainFrontierNotices().isEmpty());
    }

    private Army expedition(City home) {
        home.troops = 5;
        var passengers = sim.roster.departExpedition(home.id, 12, 0);
        assertEquals(12, passengers.size());
        Army army = new Army(sim.state.nextArmyId++, home.polityId, home.id, home.x, home.z, 1, 0);
        army.settling = true;
        sim.state.armies.put(army.id, army);
        sim.state.colonyExpeditions.put(army.id, new ColonyExpedition(home.x, home.z, 60,
                home.x + 40, home.z, passengers.size(), 48, false, 40, null, passengers, true, ""));
        assertNotNull(sim.army(army.id));
        return army;
    }
}
