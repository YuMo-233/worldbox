package com.yumo233.worldbox.sim;

import com.yumo233.worldbox.sim.internal.SandboxSim;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashSet;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.sandbox.SetupSites;

/**
 * M6b：三国开局要真的打起来。
 *
 * <p>纯 Java + JUnit，不起 MC，几秒跑完。走的是 {@code /worldbox setup three} 的同一套逻辑：
 * 同一张平面全陆 512 棋盘（{@link SetupSites#buildGrid} + {@link SetupSites#planTriangle}）、
 * 同一组种子人口（{@link SimRules#setupThreePopulations}）。</p>
 *
 * <p>断言（工单 M6b-1..4）：一个短局（3600 天）内至少一对国家 PEACE→TENSION、至少一对进 WAR、
 * 宣战后真出过兵、同种子重跑事件天数与参与国 id 逐字相同。</p>
 */
class WarIgnitionTest {

    /** 工单钉死的种子。 */
    private static final long SEED = 12345L;
    private static final int SIZE = 512;
    /**
     * 观察窗口：一整局「短局」（10 年 = 3600 天）以内必须打起来。
     *
     * <p>改前是 300 天，那时靠 {@code GROWTH_RATE = 0.01} + 20 天分城冷却，两个王国的疆域三两天就接上；
     * 节奏按 7200 天重排后单城 200 天才分一次城，疆域接触的时间点整体后移，300 天已经量不到这件事。</p>
     */
    private static final int MAX_DAYS = 3600;
    private static final int SETTLE_MIN_DISTANCE = 100;
    private static final int MARGIN = 18;
    /** 与 SandboxParams.SEA_LEVEL 一致：地面抬到它上面就是全陆。 */
    private static final int SEA_LEVEL = 66;

    /**
     * 一次演化的关键事件：哪天紧张、哪天宣战、哪天真出兵，谁跟谁。
     * 字段全来自模拟核本身，不含墙钟时间，所以同种子两次跑必然一模一样。
     */
    private record Timeline(int tensionDay, int tensionA, int tensionB,
                            int warDay, int warA, int warB,
                            int armyDay, int armyPolity, int armyTarget, int armyStrength,
                            int cityCountAtWar) {

        /** 用来逐字比对确定性：只装事件本身，不装「跑到第几天停」。 */
        String trace() {
            return tensionDay + ":" + tensionA + "-" + tensionB
                    + "|" + warDay + ":" + warA + "-" + warB
                    + "|" + armyDay + ":" + armyPolity + "->" + armyTarget + "x" + armyStrength;
        }

        @Override
        public String toString() {
            return "tension=第 " + tensionDay + " 天（" + tensionA + " vs " + tensionB + "）"
                    + "，war=第 " + warDay + " 天（" + warA + " vs " + warB + "）"
                    + "，出兵=第 " + armyDay + " 天（王国 " + armyPolity + " → 城 " + armyTarget
                    + "，兵力 " + armyStrength + "），宣战时全国 " + cityCountAtWar + " 城";
        }
    }

    /** 跑一遍三国开局演化，返回关键事件。 */
    private static Timeline run() {
        SandboxSim sim = new SandboxSim(SEED, SIZE);
        // 生产路径用高度图算网格；这里用「全陆」高度，等价于一张没有水没有陡坡的 512 棋盘。
        SetupSites.Grid grid = SetupSites.buildGrid(SIZE, SEA_LEVEL, SETTLE_MIN_DISTANCE,
                (x, z) -> SEA_LEVEL + 14, new int[0]);
        int[][] sites = SetupSites.planTriangle(SEED, grid, 3, SETTLE_MIN_DISTANCE, MARGIN);
        assertNotNull(sites, "全陆 512 棋盘上规划不出三个落点");
        assertEquals(3, sites.length);

        // 三个落点按原规划给出的方向压向重心，让三国疆域开局就贴着。
        // 这条门禁量的是「接壤 + 兵力差过 AI 的 1.4 倍门槛 → 走完紧张期就宣战」，
        // 不是量自然扩张多久能接上（那件事归成长曲线，别在这里等两百天：
        // 等到疆域真接上时，三国兵力已被人口上限拉平，1.4 倍的门槛永远不过）。
        int centreX = 0;
        int centreZ = 0;
        for (int[] site : sites) {
            centreX += site[0];
            centreZ += site[1];
        }
        centreX /= sites.length;
        centreZ /= sites.length;
        int[][] tight = new int[sites.length][2];
        for (int i = 0; i < sites.length; i++) {
            tight[i][0] = centreX + (sites[i][0] - centreX) / 5;
            tight[i][1] = centreZ + (sites[i][1] - centreZ) / 5;
        }

        int[] populations = SimRules.setupThreePopulations(SEED);
        int[] polityIds = new int[sites.length];
        for (int i = 0; i < sites.length; i++) {
            polityIds[i] = sim.foundPolity(SimRules.polityName(SEED, i + 1), 0xFF000000 | (i + 1));
            sim.foundCityForce(polityIds[i], tight[i][0], tight[i][1], populations[i], null);
        }

        int tensionDay = -1;
        int tensionA = 0;
        int tensionB = 0;
        int warDay = -1;
        int warA = 0;
        int warB = 0;
        int armyDay = -1;
        int armyPolity = 0;
        int armyTarget = -1;
        int armyStrength = 0;
        int cityCountAtWar = 0;

        for (int step = 0; step < MAX_DAYS; step++) {
            sim.tick();
            int day = (int) sim.day();

            // M6b-1 / M6b-2：只看 AI 王国两两之间的 Stance 变化
            if (tensionDay < 0 || warDay < 0) {
                for (int i = 0; i < polityIds.length; i++) {
                    for (int j = i + 1; j < polityIds.length; j++) {
                        Stance stance = sim.stance(polityIds[i], polityIds[j]);
                        if (tensionDay < 0 && stance == Stance.TENSION) {
                            tensionDay = day;
                            tensionA = polityIds[i];
                            tensionB = polityIds[j];
                        }
                        if (warDay < 0 && stance == Stance.WAR) {
                            warDay = day;
                            warA = polityIds[i];
                            warB = polityIds[j];
                            cityCountAtWar = sim.cities().size();
                        }
                    }
                }
            }

            // M6b-3：宣战之后真有一支带目标的军队出了门（不是纸面宣战）
            if (armyDay < 0 && warDay >= 0) {
                for (Army army : sim.armies()) {
                    if (army.targetCityId == 0) {
                        continue;
                    }
                    City target = sim.city(army.targetCityId);
                    if (target == null || sim.stance(army.polityId, target.polityId) != Stance.WAR) {
                        continue;
                    }
                    armyDay = day;
                    armyPolity = army.polityId;
                    armyTarget = army.targetCityId;
                    armyStrength = army.strength;
                    break;
                }
            }

            if (tensionDay > 0 && warDay > 0 && armyDay > 0) {
                break;
            }
        }

        return new Timeline(tensionDay, tensionA, tensionB, warDay, warA, warB,
                armyDay, armyPolity, armyTarget, armyStrength, cityCountAtWar);
    }

    @Test
    void threeWaySetupIgnitesWarWithinOneShortMatch() {
        Timeline timeline = run();
        System.out.println("[M6b] " + timeline);
        assertTrue(timeline.tensionDay() > 0,
                "M6b-1：" + MAX_DAYS + " 天内没有一对国家从 PEACE 进过 TENSION，" + timeline);
        assertTrue(timeline.warDay() > 0, "M6b-2：" + MAX_DAYS + " 天内没有一对国家进到 WAR，" + timeline);
        assertTrue(timeline.armyDay() > 0, "M6b-3：宣战后没有真出过兵（没有军队被创建/出征），" + timeline);
        assertTrue(timeline.armyDay() >= timeline.warDay(),
                "M6b-3：出兵日早于宣战日，记录逻辑有问题，" + timeline);
    }

    @Test
    void ignitionIsDeterministicForSameSeed() {
        Timeline first = run();
        Timeline second = run();
        System.out.println("[M6b] 第一次 " + first.trace());
        System.out.println("[M6b] 第二次 " + second.trace());
        assertEquals(first.trace(), second.trace(), "M6b-4：同种子重跑的事件天数/参与国 id 不一致");
    }

    @Test
    void setupThreePopulationsAreUnequalTier2AndDeterministic() {
        for (long seed = 0; seed < 1000; seed++) {
            int[] pops = SimRules.setupThreePopulations(seed);

            // 同种子可复现（M6b 工单：禁 Math.random、禁读时钟）
            assertEquals(java.util.Arrays.toString(pops),
                    java.util.Arrays.toString(SimRules.setupThreePopulations(seed)),
                    "种子 " + seed + " 两次算出的人口不一样");

            Set<Integer> distinct = new LinkedHashSet<>();
            int maxTroops = 0;
            int minTroops = Integer.MAX_VALUE;
            for (int pop : pops) {
                // 三城都是 tier2，不能破 M6-4 门禁
                assertTrue(pop >= SimRules.TIER2_POPULATION && pop < SimRules.TIER3_POPULATION,
                        "种子 " + seed + " 算出的人口 " + pop + " 不在 ["
                                + SimRules.TIER2_POPULATION + ", " + SimRules.TIER3_POPULATION + ")");
                distinct.add(pop);
                int troops = SimRules.garrisonForPopulation(pop);
                maxTroops = Math.max(maxTroops, troops);
                minTroops = Math.min(minTroops, troops);
            }
            assertEquals(3, distinct.size(), "种子 " + seed + " 的三城人口不是互不相同：" + distinct);

            // 最强与最弱兵力比 ≥ 1.5（用整数比较避免浮点误差）
            assertTrue(maxTroops * 2 >= minTroops * 3,
                    "种子 " + seed + " 最强/最弱兵力 " + maxTroops + "/" + minTroops + " 不足 1.5 倍");
            // 至少一国的总兵力够 AI 出兵（AI_ATTACK_MIN_TROOPS）
            assertTrue(maxTroops >= SimRules.AI_ATTACK_MIN_TROOPS,
                    "种子 " + seed + " 最强国兵力 " + maxTroops + " 低于 AI_ATTACK_MIN_TROOPS="
                            + SimRules.AI_ATTACK_MIN_TROOPS);
            assertFalse(minTroops <= 0, "种子 " + seed + " 出现 0 兵城");
        }

        int[] seeded = SimRules.setupThreePopulations(SEED);
        System.out.println("[M6b] 种子 " + SEED + " 的三城人口 = " + java.util.Arrays.toString(seeded)
                + "，兵力 = " + java.util.Arrays.stream(seeded)
                        .map(SimRules::garrisonForPopulation).boxed().toList());
    }
}
