package com.yumo233.worldbox.sim;

import com.yumo233.worldbox.sim.internal.SandboxSim;
import com.yumo233.worldbox.sim.internal.WarCounsel;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EmperorOrdersTest {
    private static final long SEED = 20261206L;
    private static final int SIZE = 512;
    private static final int HOME_X = 64;
    private static final int ENEMY_X = 420;
    private static final int Z = 128;
    private static final int SITE_X = 178;

    @Test
    void colonyPaysAtDispatchAndOnlyFoundsAfterTravellingAndReloading() {
        World world = world(SimTerrain.allLand());
        City mother = world.sim.city(world.home);
        int foodBefore = mother.food;
        int populationBefore = mother.population;
        int troopsBefore = mother.troops;
        ColonyOrderResult order = world.sim.orderColony(world.self, SITE_X, Z);
        assertTrue(order.success(), order.reason());
        assertEquals(world.home, order.sourceCityId());
        assertEquals(SITE_X - HOME_X, order.distance());
        assertEquals(foodBefore - order.food(), mother.food);
        assertEquals(populationBefore - order.population(), mother.population);
        assertEquals(troopsBefore - order.escortStrength(), mother.troops);
        assertNull(cityAt(world.sim, SITE_X, Z));
        assertTrue(world.sim.army(order.armyId()).settling);
        assertFalse(world.sim.orderColony(world.self, SITE_X, Z + 100).success());

        world.sim.tick();
        assertTrue(world.sim.army(order.armyId()).x > HOME_X);
        assertNull(cityAt(world.sim, SITE_X, Z));
        SandboxSim revived = reload(world.sim, SimTerrain.allLand());
        assertTrue(revived.army(order.armyId()).marching);
        tickUntilArmyFinishes(revived, order.armyId());

        City founded = cityAt(revived, SITE_X, Z);
        assertNotNull(founded);
        assertEquals(world.self, founded.polityId);
        assertEquals(order.food(), founded.food);
        assertEquals(order.population(), founded.population);
        SimEvent arrived = revived.recentEvents(25).stream()
                .filter(event -> event.kind() == SimEventKind.CITY_FOUNDED).findFirst().orElseThrow();
        assertArrayEquals(new Object[]{founded.name, revived.polity(world.self).name, order.armyId(), founded.id},
                arrived.params());
    }

    @Test
    void rejectsCrossMapOrdersBeforeNearbyFallbackAndKeepsPlayerStateIsolated() {
        World world = world(SimTerrain.allLand());
        byte[] before = world.sim.currentState().encode();
        ColonyOrderResult remote = world.sim.orderColony(world.self, ENEMY_X - 110, Z);
        assertFalse(remote.success());
        assertTrue(remote.reason().contains("供给范围"), remote.reason());
        ColonyOrderResult close = world.sim.orderColony(world.self, HOME_X, Z);
        assertFalse(close.success());
        assertTrue(close.reason().contains("城间至少相隔"), close.reason());
        assertArrayEquals(before, world.sim.currentState().encode());

        ColonyOrderResult first = world.sim.orderColony(world.self, SITE_X, Z);
        ColonyOrderResult second = world.sim.orderColony(world.enemy, ENEMY_X, Z + 110);
        assertTrue(first.success(), first.reason());
        assertTrue(second.success(), second.reason());
        assertEquals(world.self, world.sim.army(first.armyId()).polityId);
        assertEquals(world.enemy, world.sim.army(second.armyId()).polityId);
    }

    @Test
    void rejectsWaterBarrierAndEnemyProtection() {
        World flooded = world((x, z) -> x < 112 || x > 117);
        ColonyOrderResult lake = flooded.sim.orderColony(flooded.self, SITE_X, Z);
        assertFalse(lake.success());
        assertTrue(lake.reason().contains("陆路"), lake.reason());
        assertTrue(flooded.sim.armies().isEmpty());

        World protectedWorld = world(SimTerrain.allLand());
        protectedWorld.sim.foundCityForce(protectedWorld.enemy, SITE_X + 25, Z, 100, "外方前哨");
        ColonyOrderResult flank = protectedWorld.sim.orderColony(protectedWorld.self, SITE_X, Z);
        assertFalse(flank.success());
        assertTrue(flank.reason().contains("保护范围"), flank.reason());
        assertTrue(protectedWorld.sim.armies().isEmpty());
    }

    @Test
    void picksLegalNearbyPointAndCanFollowNarrowLandDetour() {
        SimTerrain terrain = (x, z) -> (x != 112 || z == Z + 3) && !(x == SITE_X && z == Z);
        World world = world(terrain);
        ColonyOrderResult ordered = world.sim.orderColony(world.self, SITE_X, Z);
        assertTrue(ordered.success(), ordered.reason());
        assertTrue(terrain.isSettleable(ordered.x(), ordered.z()));
        assertTrue(Math.abs(ordered.x() - SITE_X) + Math.abs(ordered.z() - Z) <= 2);
        assertTrue(ordered.distance() > SITE_X - HOME_X);
        tickUntilArmyFinishes(world.sim, ordered.armyId());
        assertNotNull(cityAt(world.sim, ordered.x(), ordered.z()));
        assertNull(cityAt(world.sim, SITE_X, Z));
    }

    @Test
    void enemyFieldArmyCanInterceptColonistsBeforeTheyFound() {
        World world = world(SimTerrain.allLand());
        world.sim.setStance(world.self, world.enemy, Stance.WAR);
        int interception = world.sim.spawnArmy(world.target, 30);
        Army guard = world.sim.army(interception);
        guard.x = HOME_X + 6;
        guard.z = Z;
        ColonyOrderResult ordered = world.sim.orderColony(world.self, SITE_X, Z);
        assertTrue(ordered.success(), ordered.reason());
        world.sim.setMarchSpeed(10);
        world.sim.tick();
        assertFalse(world.sim.drainBattles().isEmpty());
        assertNull(world.sim.army(ordered.armyId()));
        assertNull(cityAt(world.sim, SITE_X, Z));
    }

    @Test
    void occupiedDestinationTurnsConvoyBackAndLeavesTheOtherCityAlone() {
        World world = world(SimTerrain.allLand());
        ColonyOrderResult ordered = world.sim.orderColony(world.self, SITE_X, Z);
        assertTrue(ordered.success(), ordered.reason());
        world.sim.tick();
        int claimant = world.sim.foundCityForce(world.enemy, SITE_X, Z, 100, "新前哨");
        tickUntilArmyFinishes(world.sim, ordered.armyId());
        assertEquals(claimant, cityAt(world.sim, SITE_X, Z).id);
        assertEquals(world.enemy, world.sim.city(claimant).polityId);
        assertTrue(world.sim.currentState().colonyExpeditions.isEmpty());
    }

    @Test
    void wildRealmCannotBypassSupplyOnAPlayerBoard() {
        World world = world(SimTerrain.allLand());
        var sim = world.sim;
        int wild = sim.foundPolity("林", 0xFF086333);
        int outpost = sim.foundCityForce(wild, 250, 385, 220, "林城");
        sim.orderExpand(outpost);
        sim.tick();
        assertEquals(3, sim.cities().size());
        assertTrue(sim.armies().stream().anyMatch(a -> a.homeCityId == outpost && a.settling && a.marching));
    }

    @Test
    void boundPlayerAutomaticExpansionAlsoDispatchesAndReservesItsLocation() {
        World world = world(SimTerrain.allLand());
        world.sim.orderExpand(world.home);
        world.sim.tick();
        assertEquals(2, world.sim.cities().size());
        Army expedition = world.sim.armies().stream().filter(army -> army.polityId == world.self).findFirst().orElseThrow();
        assertTrue(expedition.settling);
        assertFalse(world.sim.orderCityExpansion(world.home).success());
    }

    @Test
    void choosesStrongOwnAvailableCityAndLeavesHomeGuard() {
        World world = world(SimTerrain.allLand());
        int strongest = world.sim.foundCityForce(world.self, 90, 300, 450, "强城");
        world.sim.spawnArmy(strongest, 5);
        int defensive = world.sim.foundCityForce(world.self, 64, 470, 500, "留守城");
        world.sim.setCityPolicy(defensive, CityPolicy.DEFEND);
        world.sim.setStance(world.self, world.enemy, Stance.WAR);
        int garrison = world.sim.city(world.home).troops;
        AttackOrderResult order = world.sim.orderPolityAttack(world.self, world.enemy, 0);
        assertTrue(order.success(), order.reason());
        assertFalse(order.queued());
        assertEquals(world.home, order.sourceCityId());
        assertEquals(world.target, order.targetCityId());
        assertEquals(world.self, world.sim.army(order.armyId()).polityId);
        assertEquals(garrison - order.strength(), world.sim.city(world.home).troops);
        assertTrue(world.sim.city(world.home).troops >= 3);
    }

    @Test
    void warOrderWaitsForLegalPreparationAndSurvivesReload() {
        World world = world(SimTerrain.allLand());
        world.sim.polity(world.self).renown = SimRules.WAR_RENOWN_MIN;
        assertFalse(world.sim.orderPolityAttack(world.self, world.enemy, world.target).success());
        assertEquals(Stance.PEACE, world.sim.stance(world.self, world.enemy));
        assertTrue(WarCounsel.executeApprovedOrder(world.sim, world.self, world.enemy, MailType.DECLARE_WAR).ok());
        AttackOrderResult ordered = world.sim.orderPolityAttack(world.self, world.enemy, world.target);
        assertTrue(ordered.success(), ordered.reason());
        assertFalse(ordered.declaredWar());
        assertTrue(ordered.queued());
        assertEquals(Stance.TENSION, world.sim.stance(world.self, world.enemy));
        assertTrue(world.sim.armies().isEmpty());
        SandboxSim revived = reload(world.sim, SimTerrain.allLand());
        while (revived.day() < ordered.warStartDay() - 1) {
            revived.tick();
            assertTrue(revived.armies().isEmpty());
        }
        revived.tick();
        assertEquals(Stance.WAR, revived.stance(world.self, world.enemy));
        Army attacker = revived.armies().stream().filter(army -> army.polityId == world.self).findFirst().orElseThrow();
        assertEquals(world.target, attacker.targetCityId);
        assertTrue(revived.currentState().pendingAttacks.isEmpty());
    }

    @Test
    void laterFoundedAttackerKeepsCreditAfterReloadDuringPreparation() {
        World world = world(SimTerrain.allLand());
        world.sim.polity(world.enemy).renown = SimRules.WAR_RENOWN_MIN;
        assertTrue(WarCounsel.executeApprovedOrder(world.sim, world.enemy, world.self, MailType.DECLARE_WAR).ok());
        var order = world.sim.orderPolityAttack(world.enemy, world.self, world.home);
        assertTrue(order.queued(), order.reason());
        for (int version : new int[] {14, SimStateRecord.DATA_VERSION}) {
            var data = world.sim.currentState();
            data.dataVersion = version;
            if (version > 14) data.mails.clear(); // 新档即使没信件也保留方向
            var revived = new SandboxSim(SEED, SIZE, SimTerrain.allLand());
            revived.restoreState(SimStateRecord.decode(data.encode()));
            while (revived.day() < order.warStartDay()) revived.tick();
            var declaration = revived.currentState().chronicle.stream()
                    .filter(row -> row.kind() == SimEventKind.WAR_DECLARED.ordinal()).findFirst().orElseThrow();
            assertEquals(world.enemy, declaration.polityId());
            assertEquals("西", declaration.name());
        }
    }

    @Test
    void vassalJoiningWarKeepsItsDirectionAfterReload() {
        World world = world(SimTerrain.allLand());
        int ally = world.sim.foundPolity("南", 0xFFFF9900);
        world.sim.foundCityForce(ally, 256, 380, 200, "南城");
        world.sim.polity(ally).vassalOf = world.enemy;
        world.sim.polity(world.enemy).renown = SimRules.WAR_RENOWN_MIN;
        assertTrue(WarCounsel.executeApprovedOrder(world.sim, world.enemy, world.self, MailType.DECLARE_WAR).ok());
        var order = world.sim.orderPolityAttack(world.enemy, world.self, world.home);
        assertTrue(order.queued(), order.reason());
        var revived = reload(world.sim, SimTerrain.allLand());
        assertEquals(Stance.TENSION, revived.stance(ally, world.self));
        while (revived.day() < order.warStartDay()) revived.tick();
        assertEquals(Stance.WAR, revived.stance(ally, world.self));
        var attackers = revived.currentState().chronicle.stream()
                .filter(row -> row.kind() == SimEventKind.WAR_DECLARED.ordinal())
                .map(SimStateRecord.ChronicleRowRecord::polityId).toList();
        assertTrue(attackers.contains(ally) && attackers.contains(world.enemy));
        assertFalse(attackers.contains(world.self));
    }

    @Test
    void newlyFoundedColonyCannotImmediatelyLaunchAnotherAttack() {
        World world = world(SimTerrain.allLand());
        ColonyOrderResult expedition = world.sim.orderColony(world.self, SITE_X, Z);
        assertTrue(expedition.success(), expedition.reason());
        tickUntilArmyFinishes(world.sim, expedition.armyId());
        City colony = cityAt(world.sim, SITE_X, Z);
        assertNotNull(colony);
        colony.troops = 20;
        world.sim.city(world.home).troops = 0;
        world.sim.setStance(world.self, world.enemy, Stance.WAR);
        assertFalse(world.sim.orderPolityAttack(world.self, world.enemy, world.target).success());
        assertThrows(IllegalArgumentException.class, () -> world.sim.orderAttack(colony.id, world.target));
    }

    @Test
    void armyStopsWhenItsTargetConvertsToAnotherKingdomAfterDeparture() {
        World world = world(SimTerrain.allLand());
        world.sim.setStance(world.self, world.enemy, Stance.WAR);
        AttackOrderResult attack = world.sim.orderPolityAttack(world.self, world.enemy, world.target);
        assertTrue(attack.success(), attack.reason());
        int successor = world.sim.foundPolity("第三国", 0xFFFF0000);
        world.sim.foundCityForce(world.enemy, ENEMY_X, Z + 135, 130, "敌国后方");
        world.sim.polity(world.enemy).cityIds.remove(Integer.valueOf(world.target));
        world.sim.polity(successor).cityIds.add(world.target);
        world.sim.city(world.target).polityId = successor;
        world.sim.setStance(world.self, successor, Stance.WAR);
        SandboxSim revived = reload(world.sim, SimTerrain.allLand());
        revived.tick();
        Army army = revived.army(attack.armyId());
        assertNotNull(army);
        assertEquals(HOME_X, army.x);
        assertEquals(0, army.targetCityId);
        assertFalse(army.marching);
    }

    @Test
    void attackRefusalsDoNotDeclareWarOrSpendTroops() {
        World world = world(SimTerrain.allLand());
        world.sim.polity(world.self).renown = SimRules.WAR_RENOWN_MIN;
        byte[] before = world.sim.currentState().encode();
        assertFalse(world.sim.orderPolityAttack(world.self, world.enemy, world.home).success());
        assertArrayEquals(before, world.sim.currentState().encode());

        world.sim.setStance(world.self, world.enemy, Stance.ALLIANCE);
        assertFalse(world.sim.orderPolityAttack(world.self, world.enemy, world.target).success());
        world.sim.setStance(world.self, world.enemy, Stance.TRUCE);
        assertFalse(world.sim.orderPolityAttack(world.self, world.enemy, world.target).success());
        world.sim.setStance(world.self, world.enemy, Stance.PEACE);
        world.sim.polity(world.self).vassalOf = world.enemy;
        assertFalse(world.sim.orderPolityAttack(world.self, world.enemy, world.target).success());
        assertTrue(world.sim.armies().isEmpty());
        assertTrue(world.sim.diplomacy().outbox(world.self).isEmpty());
    }

    @Test
    void oldVersionRetainsResidentCursorAndImportsItsSingleColonyTarget() {
        World world = world(SimTerrain.allLand());
        world.sim.setColonyTarget(world.self, SITE_X, Z);
        world.sim.setColonyTarget(world.enemy, ENEMY_X, Z + 110);
        SimStateRecord current = world.sim.currentState();
        current.dataVersion = SimStateRecord.RESIDENT_CURSOR_VERSION;
        current.nextResidentId += 100;
        SandboxSim revived = new SandboxSim(SEED, SIZE);
        revived.restoreState(SimStateRecord.decode(current.encode()));
        assertEquals(current.nextResidentId, revived.nextResidentId());
        assertNull(revived.colonyTarget(world.self));
        assertEquals(world.enemy, revived.colonyTarget(world.enemy).polityId());
        assertTrue(revived.currentState().pendingAttacks.isEmpty());
    }

    private static void tickUntilArmyFinishes(SandboxSim sim, int armyId) {
        for (int i = 0; i < 80 && sim.army(armyId) != null; i++) {
            sim.tick();
        }
        assertNull(sim.army(armyId));
    }

    private static SandboxSim reload(SandboxSim sim, SimTerrain terrain) {
        SandboxSim revived = new SandboxSim(SEED, SIZE, terrain);
        revived.restoreState(SimStateRecord.decode(sim.currentState().encode()));
        return revived;
    }

    private static City cityAt(SandboxSim sim, int x, int z) {
        return sim.cities().stream().filter(city -> city.x == x && city.z == z).findFirst().orElse(null);
    }

    @Test void surveyIsReadOnlyAndUsesReachableWoodland() {
        World w = world(new SimTerrain() {
            public boolean isSettleable(int x, int z) { return x != 180; }
            public SiteResources siteResources(int x, int z) {
                return new SiteResources(-1, x >= SITE_X || x == 164 && z == Z ? 55 : 0, 0);
            }
        });
        City home = w.sim.city(w.home);
        int food = home.food, people = home.population;
        var site = w.sim.nearestWoodland(w.self);
        assertEquals(164, site.x());
        assertEquals(Z, site.z());
        assertEquals(100, site.steps());
        assertEquals(food, home.food);
        assertEquals(people, home.population);
        assertEquals(site, WoodlandSite.decode(site.encode()));
        assertTrue(w.sim.orderColony(w.self, site.x(), site.z()).success());
        assertTrue(home.population < people);
        assertThrows(IllegalArgumentException.class, () -> w.sim.nearestWoodland(w.self));
    }

    @Test void noForestNeverFallsBackToAnArbitraryPoint() {
        World w = world(SimTerrain.allLand());
        assertThrows(IllegalArgumentException.class, () -> w.sim.nearestWoodland(w.self));
    }

    private static World world(SimTerrain terrain) {
        SandboxSim sim = new SandboxSim(SEED, SIZE, terrain);
        int self = sim.foundPolity("东", 0xFF00FF00);
        int enemy = sim.foundPolity("西", 0xFF0000FF);
        int home = sim.foundCityForce(self, HOME_X, Z, 240, "母城");
        int target = sim.foundCityForce(enemy, ENEMY_X, Z, 400, "敌城");
        sim.bindPlayerPolity("player-east", self);
        sim.bindPlayerPolity("player-west", enemy);
        sim.setMarchSpeed(8);
        return new World(sim, self, enemy, home, target);
    }

    private record World(SandboxSim sim, int self, int enemy, int home, int target) {}
}
