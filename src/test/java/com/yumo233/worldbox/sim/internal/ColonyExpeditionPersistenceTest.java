package com.yumo233.worldbox.sim.internal;

import com.yumo233.worldbox.sim.ColonyOrderResult;
import com.yumo233.worldbox.sim.SimStateRecord;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ColonyExpeditionPersistenceTest {
    private static final long SEED = 20261206L;
    private static final int SIZE = 512;
    private static final int Z = 128;
    private static final int SITE_X = 178;

    @Test
    void waitingAndWarnedPolitiesSurviveAnImmutableSnapshot() {
        World world = world();
        ColonyExpedition original = expedition(world.sim, world.armyId);
        int secondWarning = world.sim.foundPolity("北", 0xFF118833);
        original.waitMillis = 10_500L;
        original.warnedPolities.add(secondWarning);
        original.warnedPolities.add(world.enemy);
        original.warnedPolities.add(world.enemy);

        SimStateRecord saved = world.sim.currentState();
        original.warnedPolities.clear();
        original.waitMillis = 0L;

        SimStateRecord decoded = SimStateRecord.decode(saved.encode());
        assertEquals(List.of(world.enemy, secondWarning), decoded.colonyExpeditions.getFirst().warnedPolities());
        ColonyExpedition restored = expedition(reload(decoded), world.armyId);
        assertEquals(10_500L, restored.waitMillis);
        assertEquals(Set.of(world.enemy, secondWarning), restored.warnedPolities);
    }

    @Test
    void reroutedCoordinatesAndLongOutboundOrReturnBudgetSurviveReload() {
        World world = world();
        ColonyExpedition original = expedition(world.sim, world.armyId);
        original.siteX += 2;
        original.siteZ += 8;
        original.remainingSteps = original.radius + 12;

        for (boolean returning : new boolean[] {false, true}) {
            original.returning = returning;
            ColonyExpedition restored = expedition(reload(world.sim.currentState()), world.armyId);
            assertEquals(original.siteX, restored.siteX);
            assertEquals(original.siteZ, restored.siteZ);
            assertEquals(original.remainingSteps, restored.remainingSteps);
            assertEquals(returning, restored.returning);
            assertEquals(returning ? original.homeX : original.siteX, restored.destinationX());
            assertEquals(returning ? original.homeZ : original.siteZ, restored.destinationZ());
        }
    }

    @Test
    void previousVersionKeepsTheExpeditionButDefaultsNewFields() {
        World world = world();
        ColonyExpedition original = expedition(world.sim, world.armyId);
        original.waitMillis = 5_000L;
        original.warnedPolities.add(world.enemy);
        SimStateRecord saved = world.sim.currentState();
        saved.dataVersion = 21;
        saved.advisorOrders = new byte[] {1, 2, 3};

        SimStateRecord decoded = SimStateRecord.decode(saved.encode());
        assertArrayEquals(saved.advisorOrders, decoded.advisorOrders);
        assertEquals(0L, decoded.colonyExpeditions.getFirst().waitMillis());
        assertTrue(decoded.colonyExpeditions.getFirst().warnedPolities().isEmpty());
        ColonyExpedition restored = expedition(reload(decoded), world.armyId);
        assertEquals(original.remainingSteps, restored.remainingSteps);
        assertEquals(0L, restored.waitMillis);
        assertTrue(restored.warnedPolities.isEmpty());
    }

    @Test
    void restoresTargetsSharedWithAnotherExpeditionAndLaterOccupiedByACity() {
        World world = world();
        ColonyOrderResult rivalOrder = world.sim.orderColony(world.enemy, 294, Z + 110);
        assertTrue(rivalOrder.success(), rivalOrder.reason());
        ColonyExpedition rival = expedition(world.sim, rivalOrder.armyId());
        rival.siteX = SITE_X;
        rival.siteZ = Z;

        SandboxSim overlapping = reload(world.sim.currentState());
        assertEquals(SITE_X, expedition(overlapping, world.armyId).siteX);
        assertEquals(SITE_X, expedition(overlapping, rivalOrder.armyId()).siteX);

        int claimant = overlapping.foundPolity("南", 0xFF882233);
        int claimed = overlapping.foundCityForce(claimant, SITE_X, Z, 100, "新城");
        expedition(overlapping, world.armyId).waitMillis = 20_000L;
        expedition(overlapping, world.armyId).warnedPolities.add(claimant);
        SandboxSim occupied = reload(overlapping.currentState());
        assertEquals(claimant, occupied.city(claimed).polityId);
        assertEquals(SITE_X, expedition(occupied, world.armyId).siteX);
        assertEquals(SITE_X, expedition(occupied, rivalOrder.armyId()).siteX);
        assertEquals(20_000L, expedition(occupied, world.armyId).waitMillis);
        assertEquals(Set.of(claimant), expedition(occupied, world.armyId).warnedPolities);
        assertEquals(0L, expedition(occupied, rivalOrder.armyId()).waitMillis);
        assertTrue(occupied.army(world.armyId).settling);
        assertFalse(occupied.army(world.armyId).marching);
        assertTrue(occupied.army(rivalOrder.armyId()).settling);
        assertTrue(occupied.army(rivalOrder.armyId()).marching);
    }

    @Test
    void restoreClampsTheWaitAndPreservesWarningsWhenReturning() {
        World world = world();
        ColonyExpedition original = expedition(world.sim, world.armyId);
        original.warnedPolities.add(world.enemy);
        original.waitMillis = Long.MIN_VALUE;
        assertEquals(0L, expedition(reload(world.sim.currentState()), world.armyId).waitMillis);
        original.waitMillis = Long.MAX_VALUE;
        assertEquals(20_000L, expedition(reload(world.sim.currentState()), world.armyId).waitMillis);

        original.returning = true;
        ColonyExpedition restored = expedition(reload(world.sim.currentState()), world.armyId);
        assertEquals(0L, restored.waitMillis);
        assertEquals(Set.of(world.enemy), restored.warnedPolities);
    }

    @Test
    void restoreRetainsBoundsOnNewAndLegacyRouteBudgets() {
        World world = world();
        ColonyExpedition original = expedition(world.sim, world.armyId);
        original.remainingSteps = Integer.MAX_VALUE;
        assertNull(reload(world.sim.currentState()).state.colonyExpeditions.get(world.armyId));

        original.remainingSteps = original.radius + 1;
        SimStateRecord legacy = world.sim.currentState();
        legacy.dataVersion = 21;
        assertNull(reload(legacy).state.colonyExpeditions.get(world.armyId));
    }

    private static ColonyExpedition expedition(SandboxSim sim, int id) {
        ColonyExpedition expedition = sim.state.colonyExpeditions.get(id);
        assertNotNull(expedition);
        return expedition;
    }

    private static SandboxSim reload(SimStateRecord saved) {
        SandboxSim restored = new SandboxSim(SEED, SIZE);
        restored.restoreState(SimStateRecord.decode(saved.encode()));
        return restored;
    }

    private static World world() {
        SandboxSim sim = new SandboxSim(SEED, SIZE);
        int self = sim.foundPolity("东", 0xFF00FF00);
        int enemy = sim.foundPolity("西", 0xFF0000FF);
        sim.foundCityForce(self, 64, Z, 240, "母城");
        sim.foundCityForce(enemy, 294, Z, 400, "敌城");
        sim.bindPlayerPolity("player-east", self);
        sim.bindPlayerPolity("player-west", enemy);
        ColonyOrderResult order = sim.orderColony(self, SITE_X, Z);
        assertTrue(order.success(), order.reason());
        return new World(sim, enemy, order.armyId());
    }

    private record World(SandboxSim sim, int enemy, int armyId) {}
}
