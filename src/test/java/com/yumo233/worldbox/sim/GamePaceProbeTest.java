package com.yumo233.worldbox.sim;

import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * 单局节奏探针（Item 300）：同种子 1024 沙盘开局 3 城，跑到单局默认长度
 * {@link SimRules#GAME_DAYS_DEFAULT} 天，把成长曲线打出来。
 *
 * <p>这条测试有两个用处：① 报告里「改前 / 改后成长对照」那五个读数的唯一来源（不许手算、不许抄别处）；
 * ② 把「成长铺满整局」这条口径钉成门禁 —— 科技要到第 2000 天上下才到顶、人口要到第 5000 天之后
 * 才贴住承载，第 3000 天时明显还没长满。</p>
 *
 * <p>场景跟 {@code PopulationCapTest#longRunStaysBounded} 同一套（同种子、同棋盘、同三城、同默认地形），
 * 这样改常量前后两次跑的是同一个世界，五个读数可以直接比。</p>
 */
class GamePaceProbeTest {

    private static final long SEED = 13579L;
    private static final int BOARD = 1024;

    /** 报告里要的五个采样日。 */
    private static final int[] MARK_DAYS = {50, 500, 1500, 3000, 5000};

    @Test
    void growthFillsTheWholeMatch() {
        SandboxSim sim = new SandboxSim(SEED, BOARD);
        int a = sim.foundPolity("甲国", 0xFFDD8844);
        int b = sim.foundPolity("乙国", 0xFF4488DD);
        int c = sim.foundPolity("丙国", 0xFF44DD88);
        sim.foundCity(a, 200, 200, 60, "甲城");
        sim.foundCity(b, 800, 200, 60, "乙城");
        sim.foundCity(c, 500, 800, 60, "丙城");

        long techFullDay = -1L;
        long popAt5000 = 0L;
        for (int day = 1; day <= SimRules.GAME_DAYS_DEFAULT; day++) {
            sim.tick();
            long pop = totalPopulation(sim);
            if (techFullDay < 0L && techAtCap(sim)) {
                techFullDay = day;
            }
            if (isMark(day)) {
                System.out.printf("[pace] 第 %5d 天：城 %3d，总人口 %7d，平均幸福 %5.1f，平均科技 %6.2f%n",
                        day, sim.cities().size(), pop, averageHappiness(sim), averageTech(sim));
                if (day == 5000) {
                    popAt5000 = pop;
                }
            }
        }
        long finalPop = totalPopulation(sim);
        System.out.printf("[pace] 科技到顶（首城 tech >= %d）第 %d 天；第 5000 天总人口 %d；第 %d 天总人口 %d%n",
                sim.techFoodThreshold(), techFullDay, popAt5000, SimRules.GAME_DAYS_DEFAULT, finalPop);

        // 口径①：科技到顶落在第 2000 天上下（一局 7200 天，科技线占三成左右）。
        assertTrue(techFullDay >= 1800L && techFullDay <= 2200L,
                "科技到顶应该在 1800~2200 天之间，实际第 " + techFullDay + " 天");
        // 口径②：第 5000 天人口已经贴住承载（离终局只差 < 2%）。
        assertTrue(finalPop - popAt5000 <= Math.max(1L, finalPop / 50L),
                "第 5000 天到第 " + SimRules.GAME_DAYS_DEFAULT + " 天的人口增幅必须 < 2%（成长已铺满），实际 "
                        + popAt5000 + " → " + finalPop);
    }

    private static boolean isMark(int day) {
        for (int mark : MARK_DAYS) {
            if (mark == day) {
                return true;
            }
        }
        return false;
    }

    private static long totalPopulation(SandboxSim sim) {
        long total = 0L;
        for (City city : sim.cities()) {
            total += city.population;
        }
        return total;
    }

    private static double averageHappiness(SandboxSim sim) {
        if (sim.cities().isEmpty()) {
            return 0.0d;
        }
        long sum = 0L;
        for (City city : sim.cities()) {
            sum += city.happiness;
        }
        return (double) sum / sim.cities().size();
    }

    private static double averageTech(SandboxSim sim) {
        if (sim.cities().isEmpty()) {
            return 0.0d;
        }
        long sum = 0L;
        for (City city : sim.cities()) {
            sum += city.tech;
        }
        return (double) sum / sim.cities().size();
    }

    private static boolean techAtCap(SandboxSim sim) {
        int cap = sim.techFoodThreshold();
        for (City city : sim.cities()) {
            if (city.tech >= cap) {
                return true;
            }
        }
        return false;
    }
}