package com.yumo233.worldbox.sim;

import com.yumo233.worldbox.sim.internal.SandboxSim;
import com.yumo233.worldbox.sim.internal.WarCounsel;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PolityAttackPreviewTest {
    private final SandboxSim sim = new SandboxSim(20261206L, 512, SimTerrain.allLand());
    private final int self = sim.foundPolity("东", 0xFF00FF00);
    private final int enemy = sim.foundPolity("西", 0xFF0000FF);
    private final int home = sim.foundCityForce(self, 64, 128, 240, "东城");
    private final int target = sim.foundCityForce(enemy, 420, 128, 240, "西城");

    PolityAttackPreviewTest() {
        sim.bindPlayerPolity("player-east", self);
        sim.bindPlayerPolity("player-west", enemy);
        sim.city(home).troops = 30;
    }

    @Test
    void wartimePreviewMatchesDispatchAndDoesNotConsumeState() {
        int defend = sim.foundCityForce(self, 90, 300, 240, "守城");
        int weakTarget = sim.foundCityForce(enemy, 420, 300, 240, "西关");
        sim.setCityPolicy(defend, CityPolicy.DEFEND);
        sim.city(defend).troops = 60;
        sim.city(target).troops = 25;
        sim.city(weakTarget).troops = 0;
        sim.setStance(self, enemy, Stance.WAR);
        var before = sim.currentState();
        byte[] saved = before.encode();

        AttackOrderResult automatic = sim.previewPolityAttack(self, enemy, 0);
        assertTrue(automatic.success(), automatic.reason());
        assertEquals(home, automatic.sourceCityId());
        assertEquals(weakTarget, automatic.targetCityId());
        assertEquals(20, automatic.strength());

        AttackOrderResult preview = sim.previewPolityAttack(self, enemy, target);
        assertTrue(preview.success(), preview.reason());
        assertEquals(defend, preview.sourceCityId());
        assertEquals(target, preview.targetCityId());
        assertEquals(40, preview.strength());
        assertEquals(330, preview.distance());
        assertEquals(0, preview.armyId());
        assertEquals(-1L, preview.warStartDay());
        assertFalse(preview.queued());
        assertFalse(preview.declaredWar());
        assertEquals(preview, sim.previewPolityAttack(self, enemy, target));
        assertArrayEquals(saved, sim.currentState().encode());

        AttackOrderResult order = sim.orderPolityAttack(self, enemy, target);
        assertTrue(order.success(), order.reason());
        assertEquals(preview.sourceCityId(), order.sourceCityId());
        assertEquals(preview.sourceCityName(), order.sourceCityName());
        assertEquals(preview.targetCityId(), order.targetCityId());
        assertEquals(preview.targetCityName(), order.targetCityName());
        assertEquals(preview.strength(), order.strength());
        assertEquals(preview.distance(), order.distance());
        assertEquals(before.nextArmyId, order.armyId());
        assertEquals(order.strength(), sim.army(order.armyId()).strength);
        assertEquals(20, sim.city(defend).troops);
    }

    @Test
    void designatedCitySuppliesTheArmyEvenWhenAnotherCityHasMoreTroops() {
        int reserve = sim.foundCityForce(self, 90, 300, 240, "北城");
        sim.city(reserve).troops = 60;
        sim.setStance(self, enemy, Stance.WAR);
        byte[] before = sim.currentState().encode();

        assertEquals(reserve, sim.previewPolityAttack(self, enemy, target, 0).sourceCityId());
        AttackOrderResult preview = sim.previewPolityAttack(self, enemy, target, home);
        assertTrue(preview.success(), preview.reason());
        assertEquals(home, preview.sourceCityId());
        assertEquals(target, preview.targetCityId());
        assertEquals(20, preview.strength());
        assertArrayEquals(before, sim.currentState().encode());

        AttackOrderResult order = sim.orderPolityAttack(self, enemy, target, home);
        assertTrue(order.success(), order.reason());
        assertEquals(home, order.sourceCityId());
        assertEquals(preview.strength(), order.strength());
        assertEquals(preview.distance(), order.distance());
        assertEquals(home, sim.army(order.armyId()).homeCityId);
        assertEquals(10, sim.city(home).troops);
        assertEquals(60, sim.city(reserve).troops);
    }

    @Test
    void designatedCityLosingTroopsOrOwnershipRejectsWithoutSubstitutingAnotherCity() {
        int reserve = sim.foundCityForce(self, 90, 300, 240, "北城");
        sim.city(reserve).troops = 60;
        sim.setStance(self, enemy, Stance.WAR);
        assertTrue(sim.previewPolityAttack(self, enemy, target, home).success());

        sim.city(home).troops = 0;
        byte[] noTroops = sim.currentState().encode();
        AttackOrderResult shortOfTroops = sim.previewPolityAttack(self, enemy, target, home);
        assertFalse(shortOfTroops.success());
        assertTrue(shortOfTroops.reason().contains("指定出兵城"), shortOfTroops.reason());
        assertEquals(shortOfTroops, sim.orderPolityAttack(self, enemy, target, home));
        assertArrayEquals(noTroops, sim.currentState().encode());

        sim.city(home).troops = 30;
        sim.polity(self).cityIds.remove(home);
        sim.polity(self).capitalCityId = reserve;
        sim.polity(enemy).cityIds.add(home);
        sim.city(home).polityId = enemy;
        byte[] lostCity = sim.currentState().encode();
        AttackOrderResult lostSource = sim.previewPolityAttack(self, enemy, target, home);
        assertFalse(lostSource.success());
        assertTrue(lostSource.reason().contains("已易主"), lostSource.reason());
        assertEquals(lostSource, sim.orderPolityAttack(self, enemy, target, home));
        assertArrayEquals(lostCity, sim.currentState().encode());
        assertEquals(reserve, sim.previewPolityAttack(self, enemy, target).sourceCityId());
    }

    @Test
    void peaceAndPreparationRefusePreviewWhileApprovedWarCanStillQueueAnOrder() {
        sim.polity(self).renown = SimRules.WAR_RENOWN_MIN;
        byte[] peace = sim.currentState().encode();
        assertEquals(Stance.PEACE, sim.stance(self, enemy));
        assertFalse(sim.previewPolityAttack(self, enemy, target).success());
        assertArrayEquals(peace, sim.currentState().encode());

        var declaration = WarCounsel.executeApprovedOrder(sim, self, enemy, MailType.DECLARE_WAR);
        assertTrue(declaration.ok(), declaration.message());
        assertEquals(Stance.TENSION, sim.stance(self, enemy));
        byte[] preparation = sim.currentState().encode();
        AttackOrderResult preview = sim.previewPolityAttack(self, enemy, target);
        assertFalse(preview.success());
        assertTrue(preview.reason().contains("备战"), preview.reason());
        assertEquals(preview, sim.orderPolityAttack(self, enemy, target, home));
        assertArrayEquals(preparation, sim.currentState().encode());

        AttackOrderResult queued = sim.orderPolityAttack(self, enemy, target);
        assertTrue(queued.queued(), queued.reason());
        assertEquals(1, sim.currentState().pendingAttacks.size());
        assertTrue(sim.armies().isEmpty());
    }

    @Test
    void previewAndOrderShareWartimeRefusals() {
        sim.setStance(self, enemy, Stance.WAR);
        sim.city(home).troops = SimRules.ATTACK_MIN_STRENGTH;
        byte[] before = sim.currentState().encode();

        AttackOrderResult wrongTarget = sim.previewPolityAttack(self, enemy, home);
        assertFalse(wrongTarget.success());
        assertTrue(wrongTarget.reason().contains("已易主"), wrongTarget.reason());
        assertEquals(sim.orderPolityAttack(self, enemy, home), wrongTarget);

        AttackOrderResult shortOfTroops = sim.previewPolityAttack(self, enemy, target);
        assertFalse(shortOfTroops.success());
        assertTrue(shortOfTroops.reason().contains("留下守军"), shortOfTroops.reason());
        assertEquals(sim.orderPolityAttack(self, enemy, target), shortOfTroops);
        assertArrayEquals(before, sim.currentState().encode());
    }
}
