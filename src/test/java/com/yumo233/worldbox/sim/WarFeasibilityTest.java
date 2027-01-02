package com.yumo233.worldbox.sim;

import com.yumo233.worldbox.sim.internal.SandboxSim;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * item 311：AI 宣战判定改成「能派出去的兵 vs 目标城实际防御」后的纯 Java 语义测试。
 *
 * <p>不占 GameTest 名额；同场景的云端版本在 {@code WarFeasibilityGameTest}。</p>
 */
class WarFeasibilityTest {

    private static final long SEED = 20261206L;
    private static final int SIZE = 512;

    /** 三座各 50 人的小城（各 5 兵）打一座 60 人的城（6 兵）：总兵力 15 比 6 过旧 1.4 倍线，但单城派不出能打的兵。 */
    @Test
    void dispersedTroopsDoNotCountAsAttackForce() {
        SandboxSim sim = world();
        int mid = SIZE / 2;
        int attacker = sim.foundPolity("甲国", 0xFFFF0000);
        sim.polity(attacker).renown = SimRules.WAR_RENOWN_MIN;
        int defender = sim.foundPolity("乙国", 0xFF0000FF);
        assertTrue(sim.foundCityForce(attacker, mid - 60, mid, 50, "甲城一") > 0);
        assertTrue(sim.foundCityForce(attacker, mid - 180, mid - 110, 50, "甲城二") > 0);
        assertTrue(sim.foundCityForce(attacker, mid - 180, mid + 110, 50, "甲城三") > 0);
        assertTrue(sim.foundCityForce(defender, mid + 30, mid, 60, "乙城") > 0);

        for (int i = 0; i < 25; i++) {
            sim.tick();
            Stance stance = sim.stance(attacker, defender);
            assertEquals(Stance.PEACE, stance,
                    "第 " + sim.day() + " 天不该紧张/宣战：单城最多派 5 兵，打不动 6 兵 1 墙的城（防御 7.8）");
        }
        // 旧判据的纸面兵力差确实成立，证明这条测的是新判据而不是兵力没拉开
        int totalA = liveTroops(sim, attacker);
        int totalB = liveTroops(sim, defender);
        assertTrue(totalA * 10 >= totalB * 14,
                "造场要满足旧总兵力比 ≥ 1.4：甲 " + totalA + " 兵 vs 乙 " + totalB + " 兵");
        assertTrue(sim.armies().isEmpty(), "没宣战就不该有军队出门");
    }

    /** 一座 150 人的城（15 兵）打一座 50 人的城（5 兵 1 墙 = 防御 6.5）：打得动 → TENSION → WAR。 */
    @Test
    void concentratedForceDeclaresWarWhenItBeatsDefense() {
        SandboxSim sim = world();
        int mid = SIZE / 2;
        int attacker = sim.foundPolity("甲国", 0xFFFF0000);
        sim.polity(attacker).renown = SimRules.WAR_RENOWN_MIN;
        int defender = sim.foundPolity("乙国", 0xFF0000FF);
        assertTrue(sim.foundCityForce(attacker, mid - 60, mid, 150, "甲城") > 0);
        assertTrue(sim.foundCityForce(defender, mid + 30, mid, 50, "乙城") > 0);

        boolean sawTension = false;
        boolean sawWar = false;
        for (int i = 0; i < 30; i++) {
            sim.tick();
            Stance stance = sim.stance(attacker, defender);
            if (stance == Stance.TENSION) {
                sawTension = true;
            }
            if (stance == Stance.WAR) {
                sawWar = true;
                break;
            }
        }
        assertTrue(sawTension, "15 兵压得住防御 6.5 的城，应当先进 TENSION");
        assertTrue(sawWar, "显式宣战且备战期满应当正式开战");
    }

    /** 290 人的城（29 兵）对 205 人的城（20 兵，2 道墙 → 防御 32）：总兵力比 1.45 过旧线，但城墙加成后打不动。 */
    @Test
    void wallsBlockWarEvenWithTotalTroopEdge() {
        SandboxSim sim = world();
        int mid = SIZE / 2;
        int attacker = sim.foundPolity("甲国", 0xFFFF0000);
        sim.polity(attacker).renown = SimRules.WAR_RENOWN_MIN;
        int defender = sim.foundPolity("乙国", 0xFF0000FF);
        assertTrue(sim.foundCityForce(attacker, mid - 60, mid, 290, "甲城") > 0);
        assertTrue(sim.foundCityForce(defender, mid + 30, mid, 205, "乙城") > 0);

        for (int i = 0; i < 25; i++) {
            sim.tick();
            assertEquals(Stance.PEACE, sim.stance(attacker, defender),
                    "第 " + sim.day() + " 天不该宣战：目标城 2 道墙把 20 兵抬到 32 防御，29 兵打不动");
        }
        int totalA = liveTroops(sim, attacker);
        int totalB = liveTroops(sim, defender);
        assertTrue(totalA * 10 >= totalB * 14,
                "造场要满足旧总兵力比 ≥ 1.4：甲 " + totalA + " 兵 vs 乙 " + totalB + " 兵");
    }

    private static int liveTroops(SandboxSim sim, int polityId) {
        int sum = 0;
        for (City city : sim.cities()) {
            if (city.polityId == polityId) {
                sum += city.troops;
            }
        }
        return sum;
    }

    private static SandboxSim world() {
        SandboxSim sim = new SandboxSim(SEED, SIZE, SimTerrain.allLand());
        sim.setSettleMinDistance(100);
        return sim;
    }
}
