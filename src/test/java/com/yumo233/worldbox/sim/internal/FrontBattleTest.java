package com.yumo233.worldbox.sim.internal;

import com.yumo233.worldbox.sim.Battle;
import com.yumo233.worldbox.sim.FieldOrder;
import com.yumo233.worldbox.sim.SimStateRecord;
import com.yumo233.worldbox.sim.Stance;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FrontBattleTest {
    private static final long SEED = 20261206L;
    private static final int SIZE = 256;
    private static final int HOME_X = 64;
    private static final int TARGET_X = 96;
    private static final int Z = 64;
    private static final int ATTACKERS = 16;
    private static final int FIELD_DEFENDERS = 11;

    @Test
    void fieldBattleAppliesEachSurvivorReportOnce() {
        Scene scene = march(ATTACKERS, FIELD_DEFENDERS);
        var sim = scene.sim();
        var front = enterNearBattle(scene);
        var attacker = sim.army(scene.attackingArmy());
        var defender = sim.army(scene.defendingArmy());
        assertFalse(front.siege());
        assertEquals((HOME_X + TARGET_X) / 2, front.x());
        assertEquals(Z, front.z());
        assertEquals(ATTACKERS, front.attackers());
        assertEquals(FIELD_DEFENDERS, front.defenders());
        assertFalse(attacker.marching);
        assertFalse(defender.marching);

        assertTrue(FrontBattle.report(sim, front.id(), 14, 8));
        assertFalse(FrontBattle.report(sim, front.id(), 14, 8));
        assertFalse(FrontBattle.report(sim, front.id(), 13, 9));
        assertFalse(FrontBattle.report(sim, front.id(), -1, 8));
        assertTrue(FrontBattle.report(sim, front.id(), 12, 6));
        assertFalse(FrontBattle.report(sim, front.id(), 14, 8));
        sim.updateArmies();

        var ongoing = onlyFront(sim);
        assertEquals(front.id(), ongoing.id());
        assertEquals(12, attacker.strength);
        assertEquals(6, defender.strength);
        assertEquals(front.x(), attacker.x);
        assertEquals(front.x(), defender.x);
        assertEquals(4, sim.manpowerDebtOf(scene.home()));
        assertEquals(5, sim.manpowerDebtOf(scene.target()));
        assertTrue(sim.drainBattles().isEmpty());

        assertTrue(FrontBattle.report(sim, front.id(), 10, 0));
        assertFalse(FrontBattle.report(sim, front.id(), 10, 0));
        assertEquals(10, attacker.strength);
        assertNull(sim.army(scene.defendingArmy()));
        assertEquals(6, sim.manpowerDebtOf(scene.home()));
        assertEquals(FIELD_DEFENDERS, sim.manpowerDebtOf(scene.target()));
        assertTrue(FrontBattle.active(sim).isEmpty());
        assertEquals(List.of(battle(scene, front, 6, FIELD_DEFENDERS, false)), sim.drainBattles());
        assertEquals(1, sim.battleTotal());
    }

    @Test
    void siegeCaptureTransfersOnlySurvivingAttackers() {
        Scene scene = march(ATTACKERS, 0);
        var sim = scene.sim();
        var city = sim.city(scene.target());
        var front = enterNearBattle(scene);
        int originalPopulation = city.population;
        assertTrue(front.siege());
        assertEquals(city.x, front.x());
        assertEquals(city.z, front.z());
        assertEquals(city.troops, front.defenders());

        int survivingDefenders = front.defenders() - 3;
        assertTrue(FrontBattle.report(sim, front.id(), 13, survivingDefenders));
        assertEquals(survivingDefenders, city.troops);
        assertEquals(survivingDefenders, sim.replenishTroops(city.id, front.defenders()));
        assertEquals(scene.defender(), city.polityId);
        assertEquals(3, sim.manpowerDebtOf(scene.home()));
        assertEquals(3, sim.manpowerDebtOf(city.id));
        assertEquals(originalPopulation - 3, city.population);
        assertTrue(sim.drainBattles().isEmpty());

        assertTrue(FrontBattle.report(sim, front.id(), 11, 0));
        assertFalse(FrontBattle.report(sim, front.id(), 11, 0));
        assertEquals(scene.attacker(), city.polityId);
        assertEquals(11, city.troops);
        assertNull(sim.army(scene.attackingArmy()));
        assertEquals(5, sim.manpowerDebtOf(scene.home()));
        assertEquals(front.defenders(), sim.manpowerDebtOf(city.id));
        assertEquals(originalPopulation - front.defenders(), city.population);
        assertEquals(city.population, sim.residentsOf(city.id).size());
        assertTrue(FrontBattle.active(sim).isEmpty());
        assertEquals(List.of(battle(scene, front, 5, front.defenders(), true)), sim.drainBattles());
        assertEquals(1, sim.battleTotal());
    }

    @Test
    void siegeResumesFromEncodedSurvivorsAndOriginalStrengths() {
        Scene scene = march(ATTACKERS, 0);
        var original = scene.sim();
        var front = enterNearBattle(scene);
        int survivingDefenders = front.defenders() - 4;
        assertTrue(FrontBattle.report(original, front.id(), 12, survivingDefenders));

        var loaded = new SandboxSim(SEED, SIZE);
        loaded.restoreState(SimStateRecord.decode(original.currentState().encode()));
        FrontBattle.attach(loaded, (x, z) -> true);
        loaded.updateArmies();
        FrontBattle.reconcile(loaded, id -> false);
        var resumed = onlyFront(loaded);
        assertTrue(resumed.siege());
        assertEquals(front.x(), resumed.x());
        assertEquals(front.z(), resumed.z());
        assertEquals(12, resumed.attackers());
        assertEquals(survivingDefenders, resumed.defenders());
        assertEquals(original.city(scene.target()).population, loaded.city(scene.target()).population);
        assertEquals(4, loaded.manpowerDebtOf(scene.home()));
        assertEquals(4, loaded.manpowerDebtOf(scene.target()));
        assertEquals(0, loaded.battleTotal());
        assertFalse(FrontBattle.report(loaded, resumed.id(), 12, survivingDefenders));

        assertTrue(FrontBattle.report(loaded, resumed.id(), 0, survivingDefenders - 1));
        assertNull(loaded.army(scene.attackingArmy()));
        assertEquals(scene.defender(), loaded.city(scene.target()).polityId);
        assertEquals(survivingDefenders - 1, loaded.city(scene.target()).troops);
        assertEquals(ATTACKERS, loaded.manpowerDebtOf(scene.home()));
        assertEquals(5, loaded.manpowerDebtOf(scene.target()));
        assertTrue(FrontBattle.active(loaded).isEmpty());
        assertEquals(List.of(battle(scene, front, ATTACKERS, 5, false)), loaded.drainBattles());
    }

    @Test
    void trucePreventsInFlightReportFromCapturingCity() {
        Scene scene = march(ATTACKERS, 0);
        var sim = scene.sim();
        var front = enterNearBattle(scene);
        int survivingDefenders = front.defenders() - 2;
        assertTrue(FrontBattle.report(sim, front.id(), 14, survivingDefenders));
        int survivingPopulation = sim.city(scene.target()).population;

        sim.startTruceBetween(scene.attacker(), scene.defender());
        assertFalse(FrontBattle.report(sim, front.id(), 13, 0));
        FrontBattle.reconcile(sim, id -> false);
        sim.updateArmies();

        assertTrue(sim.isInTruce(scene.attacker(), scene.defender()));
        assertTrue(FrontBattle.active(sim).isEmpty());
        assertEquals(14, sim.army(scene.attackingArmy()).strength);
        assertEquals(0, sim.army(scene.attackingArmy()).targetCityId);
        assertEquals(scene.defender(), sim.city(scene.target()).polityId);
        assertEquals(survivingDefenders, sim.city(scene.target()).troops);
        assertEquals(survivingPopulation, sim.city(scene.target()).population);
        assertEquals(2, sim.manpowerDebtOf(scene.home()));
        assertEquals(2, sim.manpowerDebtOf(scene.target()));
        assertEquals(List.of(battle(scene, front, 2, 2, false)), sim.drainBattles());
    }

    @Test
    void troopTransfersReplaceStaleContactAndSurviveEncoding() {
        Scene scene = march(ATTACKERS, 0);
        var sim = scene.sim();
        var front = enterNearBattle(scene);
        int survivingDefenders = front.defenders() - 2;
        assertTrue(FrontBattle.report(sim, front.id(), 14, survivingDefenders));

        sim.spawnArmy(scene.target(), 2);
        assertFalse(FrontBattle.report(sim, front.id(), 13, 0));
        FrontBattle.reconcile(sim, id -> false);
        var changed = onlyFront(sim);
        assertTrue(front.id() != changed.id());
        assertEquals(survivingDefenders - 2, changed.defenders());
        assertFalse(FrontBattle.report(sim, front.id(), 13, 0));

        // 来援改变守军兵数，存档可早于下一次近景刷新。
        var city = sim.city(scene.target());
        city.troops += 5;
        assertFalse(FrontBattle.report(sim, changed.id(), 13, 0));
        var loaded = new SandboxSim(SEED, SIZE);
        loaded.restoreState(SimStateRecord.decode(sim.currentState().encode()));
        var resumed = onlyFront(loaded);
        assertEquals(city.troops, resumed.defenders());
        assertTrue(FrontBattle.report(loaded, resumed.id(), 0, resumed.defenders() - 1));
        assertEquals(List.of(battle(scene, front, ATTACKERS, 3, false)), loaded.drainBattles());
        assertEquals(3, loaded.manpowerDebtOf(city.id));
    }

    @Test
    void withdrawWithHeavyLossesKeepsWarOngoing() {
        Scene scene = march(ATTACKERS, 0);
        var sim = scene.sim();
        var front = enterNearBattle(scene);
        assertTrue(FrontBattle.report(sim, front.id(), 1, 1));

        sim.orderArmy(scene.attackingArmy(), 0);
        FrontBattle.reconcile(sim, id -> false);
        assertTrue(FrontBattle.active(sim).isEmpty());
        assertFalse(FrontBattle.report(sim, front.id(), 1, 0));
        assertEquals(Stance.WAR, sim.stance(scene.attacker(), scene.defender()));
        assertEquals(0, sim.warState(scene.attacker(), scene.defender()).battles);
        assertEquals(List.of(battle(scene, front, ATTACKERS - 1, front.defenders() - 1, false)), sim.drainBattles());
        assertEquals(scene.defender(), sim.city(scene.target()).polityId);
    }

    @Test
    void stalledSiegeKeepsWarOngoingAndCancelsMarch() {
        Scene scene = march(ATTACKERS, 0);
        var sim = scene.sim();
        var front = enterNearBattle(scene);
        assertTrue(FrontBattle.report(sim, front.id(), 1, 1));

        FrontBattle.reconcile(sim, id -> id == front.id());
        assertTrue(FrontBattle.active(sim).isEmpty());
        assertEquals(0, sim.army(scene.attackingArmy()).targetCityId);
        assertEquals(Stance.WAR, sim.stance(scene.attacker(), scene.defender()));
        assertEquals(0, sim.warState(scene.attacker(), scene.defender()).battles);
        assertEquals(List.of(battle(scene, front, ATTACKERS - 1, front.defenders() - 1, false)), sim.drainBattles());
    }

    @Test
    void missingGarrisonEndsContactWithOnlyConfirmedCasualties() {
        Scene scene = march(ATTACKERS, 0);
        var sim = scene.sim();
        var front = enterNearBattle(scene);
        assertTrue(FrontBattle.report(sim, front.id(), 15, front.defenders() - 1));

        sim.city(scene.target()).troops = 0;
        FrontBattle.reconcile(sim, id -> false);
        FrontBattle.reconcile(sim, id -> false);
        assertEquals(List.of(battle(scene, front, 1, 1, false)), sim.drainBattles());
        assertEquals(scene.defender(), sim.city(scene.target()).polityId);
        assertEquals(Stance.WAR, sim.stance(scene.attacker(), scene.defender()));
        assertTrue(FrontBattle.active(sim).isEmpty());
    }

    @Test
    void validFieldRecallClosesContactBeforeRejoiningGarrison() {
        // 在敌方领土保护范围外派出驻军，随后模拟敌方军队抵达城门。
        var sim = new SandboxSim(SEED, SIZE);
        int first = sim.foundPolity("甲", 0xFFFF0000);
        int second = sim.foundPolity("乙", 0xFF0000FF);
        int home = sim.foundCityForce(first, 224, 224, 400, "甲城");
        int target = sim.foundCityForce(second, TARGET_X, Z, 120, "乙城");
        sim.setStance(first, second, Stance.WAR);
        var scene = new Scene(sim, first, second, home, target, sim.spawnArmy(home, ATTACKERS), 0);
        var field = sim.dispatchField(second, target, FieldOrder.Mode.GARRISON, TARGET_X + 4, Z, 3);
        var attacker = sim.army(scene.attackingArmy());
        attacker.x = TARGET_X;
        attacker.z = Z;
        FrontBattle.attach(sim, (x, z) -> true);
        sim.army.resolveFieldBattle(attacker, sim.army(field.armyId()), TARGET_X, Z);
        var front = onlyFront(sim);
        assertTrue(FrontBattle.report(sim, front.id(), ATTACKERS - 1, 2));
        int garrison = sim.city(scene.target()).troops;

        assertEquals(FieldOrder.State.RETURNED, sim.recallField(scene.defender(), field.armyId()).order().state());
        assertNull(sim.army(field.armyId()));
        assertEquals(garrison + 2, sim.city(scene.target()).troops);
        assertFalse(FrontBattle.report(sim, front.id(), ATTACKERS - 1, 0));
        assertEquals(List.of(battle(scene, front, 1, 1, false)), sim.drainBattles());
    }

    @Test
    void leavingNearFieldResolvesOnlyRemainingForces() {
        Scene scene = march(ATTACKERS, FIELD_DEFENDERS);
        var sim = scene.sim();
        var nearby = new AtomicBoolean(true);
        FrontBattle.attach(sim, (x, z) -> nearby.get());
        advanceArmies(sim, () -> !FrontBattle.active(sim).isEmpty());
        var front = onlyFront(sim);
        assertTrue(FrontBattle.report(sim, front.id(), 13, 7));
        FrontBattle.reconcile(sim, id -> false);
        assertEquals(front.id(), onlyFront(sim).id());
        assertTrue(sim.drainBattles().isEmpty());

        Scene far = march(13, 7);
        advanceArmies(far.sim(), () -> far.sim().battleTotal() > 0);
        assertTrue(FrontBattle.active(far.sim()).isEmpty());
        assertEquals(1, far.sim().battleTotal());
        Battle remaining = far.sim().drainBattles().getFirst();
        assertEquals(front.x(), remaining.x());
        assertEquals(front.z(), remaining.z());

        nearby.set(false);
        FrontBattle.reconcile(sim, id -> false);
        FrontBattle.reconcile(sim, id -> false);
        assertFalse(FrontBattle.report(sim, front.id(), 0, 0));
        assertTrue(FrontBattle.active(sim).isEmpty());
        assertEquals(survivors(far.sim(), far.attackingArmy()), survivors(sim, scene.attackingArmy()));
        assertEquals(survivors(far.sim(), far.defendingArmy()), survivors(sim, scene.defendingArmy()));
        int attackerLosses = 3 + remaining.attackerLosses();
        int defenderLosses = 4 + remaining.defenderLosses();
        assertEquals(List.of(battle(scene, front, attackerLosses, defenderLosses, false)), sim.drainBattles());
        assertEquals(attackerLosses, sim.manpowerDebtOf(scene.home()));
        assertEquals(defenderLosses, sim.manpowerDebtOf(scene.target()));
        assertEquals(1, sim.battleTotal());
    }

    private static Scene march(int attackers, int fieldDefenders) {
        var sim = new SandboxSim(SEED, SIZE);
        sim.setMarchSpeed(8);
        int attacker = sim.foundPolity("甲国", 0xFFFF0000);
        int defender = sim.foundPolity("乙国", 0xFF0000FF);
        int home = sim.foundCityForce(attacker, HOME_X, Z, 400, "甲城");
        sim.foundCityForce(defender, 180, 180, 120, "乙国都城");
        int target = sim.foundCityForce(defender, TARGET_X, Z, 120, "乙国边城");
        sim.syncResidentDuties();
        sim.setStance(attacker, defender, Stance.WAR);
        int attackingArmy = sim.spawnArmy(home, attackers);
        sim.orderArmy(attackingArmy, target);
        int defendingArmy = 0;
        if (fieldDefenders > 0) {
            defendingArmy = sim.spawnArmy(target, fieldDefenders);
            sim.orderArmy(defendingArmy, home);
        }
        return new Scene(sim, attacker, defender, home, target, attackingArmy, defendingArmy);
    }

    private static FrontBattle.View enterNearBattle(Scene scene) {
        var sim = scene.sim();
        FrontBattle.attach(sim, (x, z) -> true);
        advanceArmies(sim, () -> !FrontBattle.active(sim).isEmpty());
        assertEquals(0, sim.battleTotal());
        return onlyFront(sim);
    }

    private static void advanceArmies(SandboxSim sim, BooleanSupplier arrived) {
        for (int pass = 0; pass < 8 && !arrived.getAsBoolean(); pass++) {
            sim.updateArmies();
        }
        assertTrue(arrived.getAsBoolean(), "军令应当让军队在规定的行军步数内接敌");
    }

    private static FrontBattle.View onlyFront(SandboxSim sim) {
        var fronts = FrontBattle.active(sim);
        assertEquals(1, fronts.size());
        return fronts.getFirst();
    }

    private static Battle battle(Scene scene, FrontBattle.View front, int lostA, int lostB, boolean captured) {
        return new Battle(scene.attacker(), scene.defender(), front.x(), front.z(), lostA, lostB, captured);
    }

    private static int survivors(SandboxSim sim, int armyId) {
        var army = sim.army(armyId);
        return army == null ? 0 : army.strength;
    }

    private record Scene(SandboxSim sim, int attacker, int defender, int home, int target, int attackingArmy,
                         int defendingArmy) {}
}
