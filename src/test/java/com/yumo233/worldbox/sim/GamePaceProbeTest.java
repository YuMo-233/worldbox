package com.yumo233.worldbox.sim;

import com.yumo233.worldbox.sim.internal.SandboxSim;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.Map;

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

    /**
     * 五个采样日的定点期望：{天, 城数, 总人口, 平均幸福, 平均科技}。
     *
     * <p>人口改用小数累加器（{@link City#growthResidue}）+ {@code GROWTH_RATE = 0.004} 之后重测
     * 的一组数。整局曲线是这五条判据钉住的：改任何节奏常量都会在这里红。</p>
     *
     * <p>item 311 起 AI 宣战改按「能派出去的兵 vs 目标城实际防御」判（旧口径是两国总兵力比 1.4）。
     * 本场景里有一国强城能压过弱邻的实际城防，宣战因此从旧口径下「第 500 天仍无战、平均幸福 94.3」
     * 提前到第 255 天，500 天后的定点读数整体被战争拖低（人口 / 幸福 / 科技都降），第 5000 天仍贴住承载。
     * 这里只重测同一世界的五个定点快照，断言强度不变（城数与总人口写死、幸福 ±0.05、科技 ±0.005），
     * 不是放宽判据。</p>
     *
     * <p>item 310 起战争不再是「一仗进 10 天停战」：要打到破城 / 投降 / 攻方打不动 / 僵持才收场，
     * 且战损要按兵力欠账一天天补。本场景里三国长期相互消耗，1500 天与 5000 天的读数因此明显下移
     * （人口 78431 → 61628、131855 → 131316，平均幸福 99.4 → 85.3、100.0 → 83.5），
     * 科技到顶也从第 2000 天挪到第 2174 天（仍在 1800~2200 窗口内），第 5000 天之后仍贴住承载。
     * 同样只重测同一世界的五个定点快照，城数与总人口写死整数、幸福 ±0.05、科技 ±0.005，断言强度不变。</p>
     *
     * <p>item 402 起都城陷落会令旧国其余城一次掉 15 幸福并触发全国事件，本场景里战争后的
     * 恢复被进一步拖慢，五个定点读数因此再次下移（500 天人口 5505 → 5457、1500 天
     * 61628 → 47889、5000 天 131316 → 130986）。同样只重测同一世界的五个定点快照，
     * 城数与总人口写死、幸福 ±0.05、科技 ±0.005，断言强度不变。</p>
     *
     * <p>真实家庭的双亲有再育间隔，首批拓荒城未能在第一次分城检查前达到 50 人。
     * 后期寿终照常离册，只有粮食、住宅和双亲都满足时才会有新生儿补位。
     * 按同一种子重测五个采样日，保留科技、人口窗口和各字段精度。</p>
     */
    private static final double[][] EXPECTED = {
            {50, 6, 210, 76.0, 1.00},
            {500, 44, 3520, 90.6, 8.61},
            {1500, 110, 59769, 80.8, 40.07},
            {3000, 110, 124715, 78.4, 90.35},
            {5000, 110, 131669, 83.8, 100.00},
    };

    @Test
    void growthFillsTheWholeMatch() {
        SandboxSim sim = new SandboxSim(SEED, BOARD);
        int a = sim.foundPolity("甲国", 0xFFDD8844);
        int b = sim.foundPolity("乙国", 0xFF4488DD);
        int c = sim.foundPolity("丙国", 0xFF44DD88);
        sim.foundCity(a, 200, 200, 60, "甲城");
        sim.foundCity(b, 800, 200, 60, "乙城");
        sim.foundCity(c, 500, 800, 60, "丙城");

        java.util.List<double[]> marks = new java.util.ArrayList<>();
        long techFullDay = -1L;
        long popAt5000 = 0L;

        // 关系时间线（Item 300 补测）：只记录、只打印，不改任何断言、不改任何常量、不改窗口。
        Timeline line = new Timeline();
        for (int day = 1; day <= SimRules.GAME_DAYS_DEFAULT; day++) {
            sim.tick();
            line.observe(sim, day);
            if (day % 500 == 0) {
                System.out.printf("[pace] 第 %5d 天兵力比：%s（三国总驻军 %s）%n",
                        day, troopRatio(sim), troopTriplet(sim));
            }
            long pop = totalPopulation(sim);
            if (techFullDay < 0L && techAtCap(sim)) {
                techFullDay = day;
            }
            if (isMark(day)) {
                System.out.printf("[pace] 第 %5d 天：城 %3d，总人口 %7d，平均幸福 %5.1f，平均科技 %6.2f%n",
                        day, sim.cities().size(), pop, averageHappiness(sim), averageTech(sim));
                marks.add(new double[] {day, sim.cities().size(), pop, averageHappiness(sim), averageTech(sim)});
                if (day == 5000) {
                    popAt5000 = pop;
                }
            }
        }
        System.out.printf("[pace] 关系时间线：首次接壤 第 %d 天（%s），首次 TENSION 第 %d 天（%s），"
                + "首次 WAR 第 %d 天（%s），首次出兵 第 %d 天（王国 %d，%d 城收尾）%n",
                line.borderDay, line.borderPair, line.tensionDay, line.tensionPair,
                line.warDay, line.warPair, line.armyDay, line.armyPolity, sim.cities().size());
        long finalPop = totalPopulation(sim);
        System.out.printf("[pace] 科技到顶（首城 tech >= %d）第 %d 天；第 5000 天总人口 %d；第 %d 天总人口 %d%n",
                sim.techFoodThreshold(), techFullDay, popAt5000, SimRules.GAME_DAYS_DEFAULT, finalPop);

        for (double[] mark : marks) {
            assertMarkRow(mark);
        }

        // 口径①：科技到顶落在第 2000 天上下（一局 7200 天，科技线占三成左右）。
        assertTrue(techFullDay >= 1800L && techFullDay <= 2200L,
                "科技到顶应该在 1800~2200 天之间，实际第 " + techFullDay + " 天");
        // 口径②：第 5000 天人口已经贴住承载（离终局只差 < 2%）。
        assertTrue(Math.abs(finalPop - popAt5000) <= Math.max(1L, finalPop / 50L),
                "第 5000 天到第 " + SimRules.GAME_DAYS_DEFAULT + " 天的人口增幅必须 < 2%（成长已铺满），实际 "
                        + popAt5000 + " → " + finalPop);
    }

    private static boolean isMark(int day) {
        return markIndex(day) >= 0;
    }

    private static int markIndex(int day) {
        for (int i = 0; i < MARK_DAYS.length; i++) {
            if (MARK_DAYS[i] == day) {
                return i;
            }
        }
        return -1;
    }

    /** 跟 {@link #EXPECTED} 里同一行逐项对：城数、总人口写死整数，幸福/科技按打印精度容差比。 */
    private static void assertMarkRow(double[] mark) {
        int day = (int) mark[0];
        double[] want = EXPECTED[markIndex(day)];
        assertEquals((int) want[1], (int) mark[1], "第 " + day + " 天城数");
        assertEquals((long) want[2], (long) mark[2], "第 " + day + " 天总人口");
        assertEquals(want[3], mark[3], 0.05d, "第 " + day + " 天平均幸福");
        assertEquals(want[4], mark[4], 0.005d, "第 " + day + " 天平均科技");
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

    /**
     * 关系时间线记录器（Item 300 补测）：只在 {@link #observe} 里读状态，不碰模拟、不改口径。
     *
     * <p>接壤判定与 {@code SandboxSim#bordersEachOther} 同一口径：两城距离 <= 两城领地半径之和
     * （{@code AI_BORDER_MARGIN} 现为 0），命中即记首次接壤的王国对。</p>
     */
    private static final class Timeline {
        long borderDay = -1L;
        String borderPair = "";
        long tensionDay = -1L;
        String tensionPair = "";
        long warDay = -1L;
        String warPair = "";
        long armyDay = -1L;
        int armyPolity = 0;

        void observe(SandboxSim sim, long day) {
            for (Polity pa : sim.polities()) {
                for (Polity pb : sim.polities()) {
                    if (pa.id >= pb.id) {
                        continue;
                    }
                    Stance stance = sim.stance(pa.id, pb.id);
                    if (tensionDay < 0L && stance == Stance.TENSION) {
                        tensionDay = day;
                        tensionPair = pa.id + "-" + pb.id;
                    }
                    if (warDay < 0L && stance == Stance.WAR) {
                        warDay = day;
                        warPair = pa.id + "-" + pb.id;
                    }
                    if (borderDay < 0L && borders(sim, pa, pb)) {
                        borderDay = day;
                        borderPair = pa.id + "-" + pb.id;
                    }
                }
            }
            if (armyDay < 0L) {
                for (Army army : sim.armies()) {
                    if (army.targetCityId == 0) {
                        continue;
                    }
                    armyDay = day;
                    armyPolity = army.polityId;
                    break;
                }
            }
        }
    }

    /** 与 {@code SandboxSim#bordersEachOther} 同口径：任一城对距离 <= 两城领地半径之和。 */
    private static boolean borders(SandboxSim sim, Polity a, Polity b) {
        Map<Integer, City> byId = new HashMap<>();
        for (City city : sim.cities()) {
            byId.put(city.id, city);
        }
        for (int cityA : a.cityIds) {
            for (int cityB : b.cityIds) {
                City ca = byId.get(cityA);
                City cb = byId.get(cityB);
                if (ca == null || cb == null) {
                    continue;
                }
                long reach = (long) ca.territoryRadius() + cb.territoryRadius();
                long dx = (long) ca.x - cb.x;
                long dz = (long) ca.z - cb.z;
                if (dx * dx + dz * dz <= reach * reach) {
                    return true;
                }
            }
        }
        return false;
    }

    /** 三国总驻军里 max/min 的比（分母为 0 时记 ∞）。 */
    private static String troopRatio(SandboxSim sim) {
        int max = Integer.MIN_VALUE;
        int min = Integer.MAX_VALUE;
        for (Polity polity : sim.polities()) {
            int troops = polity.totalTroops();
            max = Math.max(max, troops);
            min = Math.min(min, troops);
        }
        if (max == Integer.MIN_VALUE || min == Integer.MAX_VALUE) {
            return "-";
        }
        if (min <= 0) {
            return String.format("%.2f(∞)", (double) max);
        }
        return String.format("%.2f", (double) max / min);
    }

    /** 三国总驻军三元组，按 polity id 顺序，便于直接看出谁强谁弱。 */
    private static String troopTriplet(SandboxSim sim) {
        int[] troops = new int[8];
        int n = 0;
        for (Polity polity : sim.polities()) {
            if (polity.id >= 0 && polity.id < troops.length) {
                troops[polity.id] = polity.totalTroops();
            }
            n = Math.max(n, polity.id + 1);
        }
        StringBuilder out = new StringBuilder("[");
        for (int i = 1; i < n; i++) {
            if (i > 1) {
                out.append(", ");
            }
            out.append(troops[i]);
        }
        return out.append(']').toString();
    }
}
