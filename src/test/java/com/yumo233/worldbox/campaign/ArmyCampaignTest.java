package com.yumo233.worldbox.campaign;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import com.yumo233.worldbox.sim.Army;
import com.yumo233.worldbox.sim.Battle;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.CityPolicy;
import com.yumo233.worldbox.sim.SimRules;
import com.yumo233.worldbox.sim.SimStateRecord;
import com.yumo233.worldbox.sim.Stance;
import com.yumo233.worldbox.sim.internal.SandboxSim;
import org.junit.jupiter.api.Test;

class ArmyCampaignTest {
    @Test
    void oppositeStepsClashOnceAndStopForTheDay() {
        Scenario world = new Scenario();
        world.war();
        Army red = world.march(world.redCity, world.blueCity, 30, 50, 20);
        Army blue = world.march(world.blueCity, world.redCity, 31, 50, 5);

        world.sim.tick();

        Battle battle = onlyBattle(world.sim);
        assertEquals(30, battle.x());
        assertEquals(50, battle.z());
        assertEquals(world.red, battle.attackerPolityId());
        assertEquals(world.blue, battle.defenderPolityId());
        assertFalse(battle.cityCaptured());
        assertEquals(25 - battle.attackerLosses() - battle.defenderLosses(), red.strength);
        assertEquals(30, red.x);
        assertEquals(world.blueCity, red.targetCityId);
        assertNull(world.sim.army(blue.id));
        assertEquals(world.blue, world.sim.city(world.blueCity).polityId);

        world.sim.tick();
        assertEquals(34, red.x);
        assertTrue(world.sim.drainBattles().isEmpty());
    }

    @Test
    void diagonalStepsCrossAtHalfTile() {
        Scenario world = new Scenario();
        world.war();
        Army red = world.march(world.redCity, world.blueCity, 30, 40, 20);
        Army blue = world.march(world.blueCity, world.redCity, 31, 40, 5);

        world.sim.tick();

        Battle battle = onlyBattle(world.sim);
        assertEquals(30, battle.x());
        assertEquals(40, battle.z());
        assertEquals(30, red.x);
        assertEquals(40, red.z);
        assertNull(world.sim.army(blue.id));
    }

    @Test
    void stationaryGuardScreensCityAndHoldsOffAnotherArmyThatDay() {
        Scenario world = new Scenario();
        world.war();
        Army guard = world.armyAt(world.blueCity, 100, 50, 80);
        Army first = world.march(world.redCity, world.blueCity, 99, 50, 5);
        Army second = world.march(world.redCity, world.blueCity, 99, 50, 5);

        world.sim.tick();

        Battle battle = onlyBattle(world.sim);
        assertEquals(world.red, battle.attackerPolityId());
        assertEquals(world.blue, battle.defenderPolityId());
        assertEquals(5, battle.attackerLosses());
        assertEquals(80 - battle.defenderLosses(), guard.strength);
        assertFalse(battle.cityCaptured());
        assertNull(world.sim.army(first.id));
        assertEquals(5, second.strength);
        assertEquals(world.blue, world.sim.city(world.blueCity).polityId);

        world.sim.tick();
        assertEquals(5, onlyBattle(world.sim).attackerLosses());
        assertNull(world.sim.army(second.id));
    }

    @Test
    void neutralSiegeStopsAtTheGuardEvenWhenTheGuardHasAlreadyFought() {
        Scenario world = new Scenario();
        Army guard = world.armyAt(world.blueCity, 100, 50, 80);
        Army first = world.march(world.redCity, world.blueCity, 100, 50, 5);
        Army second = world.march(world.redCity, world.blueCity, 99, 50, 5);

        world.sim.tick();

        Battle battle = onlyBattle(world.sim);
        assertEquals(world.red, battle.attackerPolityId());
        assertEquals(world.blue, battle.defenderPolityId());
        assertEquals(5, battle.attackerLosses());
        assertEquals(80 - battle.defenderLosses(), guard.strength);
        assertFalse(battle.cityCaptured());
        assertNull(world.sim.army(first.id));
        assertEquals(100, second.x);
        assertEquals(5, second.strength);
        assertEquals(world.blueCity, second.targetCityId);
        assertEquals(world.blue, world.sim.city(world.blueCity).polityId);

        world.sim.tick();

        assertEquals(5, onlyBattle(world.sim).attackerLosses());
        assertNull(world.sim.army(second.id));
    }

    @Test
    void reinforcementArrivingWithTheEnemyScreensTheCityAndEndsItsMarch() {
        Scenario world = new Scenario();
        int destination = world.foundCity(world.blue, 60, 50, "蓝城前线");
        Army guard = world.march(world.blueCity, destination, 61, 50, 80);
        Army attacker = world.march(world.redCity, destination, 59, 50, 5);

        world.sim.tick();

        Battle battle = onlyBattle(world.sim);
        assertEquals(world.red, battle.attackerPolityId());
        assertEquals(world.blue, battle.defenderPolityId());
        assertEquals(5, battle.attackerLosses());
        assertEquals(80 - battle.defenderLosses(), guard.strength);
        assertEquals(60, guard.x);
        assertHolding(guard);
        assertNull(world.sim.army(attacker.id));
        City supported = world.sim.city(destination);
        assertEquals(world.blue, supported.polityId);
        assertEquals(garrison(supported, 0), supported.troops);
    }

    @Test
    void assaultMeetsTheCityOwnersGuardBeforeAnUnrelatedEnemy() {
        Scenario world = new Scenario();
        world.war();
        int gold = world.sim.foundPolity("金", 0xFFFFCC00);
        int goldCity = world.foundCity(gold, 60, 50, "金城");
        world.sim.setStance(world.red, gold, Stance.WAR);
        Army thirdParty = world.armyAt(goldCity, 100, 50, 80);
        Army guard = world.armyAt(world.blueCity, 100, 50, 5);
        Army attacker = world.march(world.redCity, world.blueCity, 99, 50, 40);

        world.sim.tick();

        Battle battle = onlyBattle(world.sim);
        assertEquals(world.red, battle.attackerPolityId());
        assertEquals(world.blue, battle.defenderPolityId());
        assertEquals(5, battle.defenderLosses());
        assertFalse(battle.cityCaptured());
        assertNull(world.sim.army(guard.id));
        assertEquals(80, thirdParty.strength);
        assertEquals(40 - battle.attackerLosses(), attacker.strength);
        assertEquals(world.blue, world.sim.city(world.blueCity).polityId);
    }

    @Test
    void displacedArmyDoesNotReserveTheVictorsOnlyMarchSlot() {
        Scenario world = new Scenario();
        int rear = world.foundCity(world.red, 20, 90, "赤城后方");
        Army displaced = world.armyAt(world.redCity, 30, 50, 7);
        world.march(world.blueCity, world.redCity, 20, 50, 300);
        world.sim.tick();
        assertTrue(onlyBattle(world.sim).cityCaptured());
        assertEquals(world.red, world.sim.army(displaced.id).polityId);
        City captured = world.sim.city(world.redCity);
        assertEquals(world.blue, captured.polityId);
        captured.troops = SimRules.ATTACK_MIN_STRENGTH;
        world.sim.orderAttack(captured.id, rear);
        assertEquals(0, captured.troops);
        captured.troops = SimRules.ATTACK_MIN_STRENGTH;
        assertThrows(IllegalArgumentException.class, () -> world.sim.orderAttack(captured.id, rear));
    }

    @Test
    void fieldLossesAfterHomeFallsDoNotChargeTheNewOwner() {
        Scenario world = new Scenario();
        world.foundCity(world.red, 20, 90, "赤城后方");
        Army displaced = world.armyAt(world.redCity, 30, 50, 7);
        world.march(world.blueCity, world.redCity, 20, 50, 300);

        world.sim.tick();

        Battle conquest = onlyBattle(world.sim);
        City formerHome = world.sim.city(world.redCity);
        assertTrue(conquest.cityCaptured());
        assertEquals(world.blue, formerHome.polityId);
        int debtAfterConquest = world.sim.manpowerDebtOf(formerHome.id);
        assertEquals(conquest.defenderLosses(), debtAfterConquest);
        assertTrue(debtAfterConquest > 0);

        world.war();
        world.armyAt(world.blueCity, 31, 50, 80);
        world.sim.orderArmy(displaced.id, world.blueCity);
        world.sim.tick();

        Battle battle = onlyBattle(world.sim);
        assertEquals(7, battle.attackerLosses());
        assertNull(world.sim.army(displaced.id));
        int recovered = Math.max(1, garrison(formerHome, 0) * SimRules.MANPOWER_RECOVERY_PERCENT / 100);
        assertEquals(Math.max(0, debtAfterConquest - recovered), world.sim.manpowerDebtOf(formerHome.id));
    }

    @Test
    void defeatingTheGuardLeavesTheSiegeForTheNextDay() {
        Scenario world = new Scenario();
        world.war();
        Army guard = world.armyAt(world.blueCity, 100, 50, 5);
        Army attacker = world.march(world.redCity, world.blueCity, 99, 50, 300);

        world.sim.tick();

        Battle fieldBattle = onlyBattle(world.sim);
        City city = world.sim.city(world.blueCity);
        assertFalse(fieldBattle.cityCaptured());
        assertNull(world.sim.army(guard.id));
        assertEquals(world.blue, city.polityId);
        assertEquals(300 - fieldBattle.attackerLosses(), attacker.strength);
        assertEquals(100, attacker.x);
        assertEquals(garrison(city, 5), city.troops);

        world.sim.tick();
        assertTrue(onlyBattle(world.sim).cityCaptured());
        assertEquals(world.red, city.polityId);
    }

    @Test
    void samePolityReinforcementStaysAsASeparateGarrisonAfterReload() {
        Scenario world = new Scenario();
        int destination = world.foundCity(world.red, 22, 50, "支援点");
        Army unit = world.march(world.redCity, destination, 20, 50, 15);
        assertTrue(unit.marching);
        assertTrue(unit.reinforcing);
        SandboxSim restored = reload(world.sim);
        assertEquals(destination, restored.army(unit.id).targetCityId);

        restored.tick();
        restored.tick();

        Army guard = restored.army(unit.id);
        assertEquals(22, guard.x);
        assertHolding(guard);
        assertEquals(15, guard.strength);
        City home = restored.city(world.redCity);
        City supported = restored.city(destination);
        assertEquals(garrison(home, 15), home.troops);
        assertEquals(garrison(supported, 0), supported.troops);
        assertTrue(restored.drainBattles().isEmpty());
    }

    @Test
    void reinforcementOrderNeverAttacksTakenDestinationAfterReload() {
        Scenario world = new Scenario();
        world.war();
        int destination = world.foundCity(world.red, 22, 50, "失守点");
        Army unit = world.march(world.redCity, destination, 20, 50, 15);
        SandboxSim restored = reload(world.sim);
        restored.city(destination).polityId = world.blue;

        restored.tick();

        Army guard = restored.army(unit.id);
        assertHolding(guard);
        assertEquals(20, guard.x);
        assertEquals(15, guard.strength);
        assertEquals(world.blue, restored.city(destination).polityId);
        assertTrue(restored.drainBattles().isEmpty());
    }

    @Test
    void truceAndAllianceCancelAttackOrdersBeforeTheyCanMove() {
        for (Stance protectedRelation : List.of(Stance.TRUCE, Stance.ALLIANCE)) {
            Scenario world = new Scenario();
            world.war();
            Army red = world.march(world.redCity, world.blueCity, 30, 50, 20);
            Army blue = world.march(world.blueCity, world.redCity, 31, 50, 5);
            world.sim.setStance(world.red, world.blue, protectedRelation);
            assertThrows(IllegalArgumentException.class, () -> world.sim.orderArmy(red.id, world.blueCity));

            world.sim.tick();

            assertHolding(red);
            assertHolding(blue);
            assertEquals(30, red.x);
            assertEquals(31, blue.x);
            assertEquals(20, red.strength);
            assertEquals(5, blue.strength);
            assertTrue(world.sim.drainBattles().isEmpty());
        }
    }

    @Test
    void peacefulRoutesCanCrossAndMissingTargetsStopWithoutDeletingArmies() {
        Scenario world = new Scenario();
        Army red = world.march(world.redCity, world.blueCity, 30, 50, 20);
        Army blue = world.march(world.blueCity, world.redCity, 31, 50, 5);

        world.sim.tick();

        assertEquals(34, red.x);
        assertEquals(27, blue.x);
        assertTrue(world.sim.drainBattles().isEmpty());

        red.targetCityId = Integer.MAX_VALUE;
        world.sim.tick();

        assertHolding(red);
        assertEquals(34, red.x);
        assertEquals(20, red.strength);
        assertTrue(world.sim.drainBattles().isEmpty());
    }

    private static void assertHolding(Army army) {
        assertEquals(0, army.targetCityId);
        assertFalse(army.marching);
        assertFalse(army.reinforcing);
    }

    private static int garrison(City city, int away) {
        int full = SimRules.garrisonForPopulation(city.population, city.policy);
        return SimRules.garrisonWithTribute(full, city.tributeDelta, away);
    }

    private static SandboxSim reload(SandboxSim sim) {
        SandboxSim restored = new SandboxSim(42L, 256);
        restored.restoreState(SimStateRecord.decode(sim.currentState().encode()));
        return restored;
    }

    private static Battle onlyBattle(SandboxSim sim) {
        List<Battle> battles = sim.drainBattles();
        assertEquals(1, battles.size());
        return battles.getFirst();
    }

    private static final class Scenario {
        final SandboxSim sim = new SandboxSim(42L, 256);
        final int red = this.sim.foundPolity("赤", 0xFFFF0000);
        final int blue = this.sim.foundPolity("蓝", 0xFF0000FF);
        final int redCity = foundCity(this.red, 20, 50, "赤城");
        final int blueCity = foundCity(this.blue, 100, 50, "蓝城");

        Scenario() {
            this.sim.setMarchSpeed(4);
        }

        void war() {
            this.sim.setStance(this.red, this.blue, Stance.WAR);
        }

        int foundCity(int owner, int x, int z, String name) {
            int cityId = this.sim.foundCityForce(owner, x, z, 500, name);
            this.sim.setCityPolicy(cityId, CityPolicy.DEFEND);
            return cityId;
        }

        Army armyAt(int from, int x, int z, int strength) {
            City city = this.sim.city(from);
            city.troops = Math.max(city.troops, strength);
            Army army = this.sim.army(this.sim.spawnArmy(from, strength));
            army.x = x;
            army.z = z;
            return army;
        }

        Army march(int from, int target, int x, int z, int strength) {
            Army army = armyAt(from, x, z, strength);
            this.sim.orderArmy(army.id, target);
            return army;
        }
    }
}
