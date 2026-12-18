package com.yumo233.worldbox.sim;

import com.yumo233.worldbox.sim.internal.SandboxSim;
import com.yumo233.worldbox.sim.internal.SimSnapshot;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.net.SimSnapshot;

/**
 * G-POP-1 ~ G-POP-5 的纯数据测试：人口承载、logistic 增长手感、饥荒、确定性。
 *
 * <p>全部不碰 Minecraft，直接 new {@link SandboxSim} 跑；地形用 {@link SimTerrain} 假实现，
 * 想测「只有一格能建城」就把其它格子全禁掉，人口曲线不会被自动分城打断。</p>
 */
class PopulationCapTest {

    private static final int SIZE = 256;

    /** 只有 (128,128) 能建城：堵死自动分城，专看单城人口曲线。 */
    private static final SimTerrain ONE_CELL = (x, z) -> x == 128 && z == 128;

    // ---------------------------------------------------------------- G-POP-1

    /** G-POP-1：capacityFor 按肥力缩放、四舍五入、夹在 200..2400。 */
    @Test
    void capacityForScalesWithYieldAndClamps() {
        assertEquals(1200, SimRules.capacityFor(1.0d), "yield 1.0 → 1200");
        assertEquals(600, SimRules.capacityFor(0.5d), "yield 0.5 → 600");
        assertEquals(1000, SimRules.capacityFor(0.8333d), "0.8333 × 1200 四舍五入 → 1000");
        assertEquals(200, SimRules.capacityFor(0.01d), "低于下限的按 200 算");
        assertEquals(200, SimRules.capacityFor(0.0d), "不产粮的地按 200 算");
        assertEquals(200, SimRules.capacityFor(-3.0d), "负肥力按 200 算");
        assertEquals(200, SimRules.capacityFor(Double.NaN), "NaN 按 200 算");
        assertEquals(2400, SimRules.capacityFor(3.0d), "yield 3.0 → 3600 但封顶 2400");
        assertEquals(2400, SimRules.capacityFor(100.0d), "再高也封顶 2400");
        assertEquals(SimRules.CAPACITY_BASE * 2, SimRules.capacityFor(Double.POSITIVE_INFINITY),
                "无穷大也封顶 2400");
    }

    /** G-POP-1：人口远超承载时，一天之内必须被压回（每天回落超载部分的 2%）。 */
    @Test
    void overCapacityPopulationShrinksDaily() {
        SandboxSim sim = new SandboxSim(7L, SIZE, ONE_CELL);
        int polity = sim.foundPolity("超载国", 0xFFAA3333);
        int cityId = sim.foundCity(polity, 128, 128, 5000, "超载城");
        int capacity = SimRules.capacityFor(1.0d);
        assertEquals(1200, capacity);
        assertTrue(sim.city(cityId).population > capacity, "构造的城必须远超承载");

        sim.tick();
        int afterOneDay = sim.city(cityId).population;
        int expected = 5000 - Math.max(1, (int) Math.ceil((5000 - capacity) * SimRules.OVERCAPACITY_SHRINK));
        assertEquals(expected, afterOneDay, "超载部分按 OVERCAPACITY_SHRINK 回落");
        assertTrue(afterOneDay < 5000, "跑一天人口必须被压回：" + afterOneDay);

        // 最多约 420 天（每天至少回落 2% 的超载量）就该回到承载线以内
        for (int day = 0; day < 600 && sim.city(cityId).population > capacity; day++) {
            sim.tick();
        }
        assertTrue(sim.city(cityId).population <= capacity,
                "持续超载必须回到承载线以内，实际 " + sim.city(cityId).population);
    }

    // ---------------------------------------------------------------- G-POP-3

    /**
     * G-POP-3：新开一局 60 人长到 800（tier4）要 900~950 天，tier3→tier4 至少 550 天。
     *
     * <p>判据直接钉住实测曲线：日增量不再每天向上取整之后（见 {@code City#growthResidue}），
     * 低人口段一天涨不到 1 人、按人口比例走，60 → 200 实测第 349 天、60 → 800 第 925 天、
     * tier3→tier4 576 天。改常量就得连这条一起重出 —— 见 {@code GamePaceProbeTest} 里
     * 同一套地形的整局曲线。</p>
     */
    @Test
    void sixtyGrowsToTier4InReasonableTime() {
        SandboxSim sim = new SandboxSim(20261205L, SIZE, ONE_CELL);
        int polity = sim.foundPolity("生长国", 0xFF3366AA);
        int cityId = sim.foundCity(polity, 128, 128, 60, "生长城");
        assertEquals(60, sim.city(cityId).population);

        int dayAt200 = -1;
        int dayAt800 = -1;
        for (int day = 1; day <= 1200; day++) {
            sim.tick();
            int pop = sim.city(cityId).population;
            if (dayAt200 < 0 && pop >= SimRules.TIER3_POPULATION) {
                dayAt200 = day;
            }
            if (dayAt800 < 0 && pop >= SimRules.TIER4_POPULATION) {
                dayAt800 = day;
                break;
            }
        }
        System.out.printf("[pop-cap] 60 → 200：%d 天；60 → 800：%d 天（tier3→tier4 %d 天）%n",
                dayAt200, dayAt800, dayAt800 - dayAt200);
        assertEquals(349, dayAt200, "实测 60 → 200 落在第 349 天");
        assertEquals(925, dayAt800, "实测 60 → 800 落在第 925 天");
        assertEquals(576, dayAt800 - dayAt200, "实测 tier3→tier4 用了 576 天");
    }

    // ---------------------------------------------------------------- G-POP-4

    /** G-POP-4：粮库见底后照旧按 FAMINE_DIVISOR 掉人，绝不涨。 */
    @Test
    void famineStillKills() {
        SimTerrain barren = new SimTerrain() {
            @Override
            public boolean isSettleable(int x, int z) {
                return true;
            }

            @Override
            public double foodYield(int x, int z) {
                return 0.0d;
            }
        };
        SandboxSim sim = new SandboxSim(11L, SIZE, barren);
        int polity = sim.foundPolity("旱地国", 0xFFAA8844);
        int cityId = sim.foundCity(polity, 128, 128, 500, "旱城");
        int startPop = sim.city(cityId).population;

        boolean sawFamineDrop = false;
        for (int day = 0; day < 100; day++) {
            City city = sim.city(cityId);
            int before = city.population;
            boolean starving = city.food <= 0;
            sim.tick();
            int after = sim.city(cityId).population;
            assertTrue(after >= 1, "第 " + day + " 天人口不能 < 1，实际 " + after);
            if (starving) {
                // 判据：food≤0 时人口按 max(1, pop/FAMINE_DIVISOR) 下降，且不低于 1。
                // 同一 tick 里还可能有超承载回流（这里 yield=0 → capacity=200，开局 500 人一直超载），
                // 所以总降幅只要求 ≥ 饥荒那一份，不要求恰好相等。
                int famineLoss = Math.max(1, before / SimRules.FAMINE_DIVISOR);
                assertTrue(after <= before,
                        "饥荒日人口绝不能涨：" + before + " → " + after);
                assertTrue(before - after >= famineLoss,
                        "饥荒日至少掉 max(1, pop/FAMINE_DIVISOR)=" + famineLoss + "，实际 "
                                + before + " → " + after);
                sawFamineDrop = true;
            }
        }
        assertTrue(sawFamineDrop, "100 天内必须出现饥荒掉人");
        assertTrue(sim.city(cityId).population < startPop,
                "饿 100 天人口必须变少：" + startPop + " → " + sim.city(cityId).population);
        assertEquals(0, sim.city(cityId).happiness, "一直挨饿幸福跌到 0");
    }

    // ---------------------------------------------------------------- G-POP-5

    /** G-POP-5：同 seed 同指令跑 2000 tick，SimSnapshot 编码逐字节相同。 */
    @Test
    void determinismOver2000Ticks() {
        byte[] first = runScriptedSnapshot(20261205L, 2000);
        byte[] second = runScriptedSnapshot(20261205L, 2000);
        assertArrayEquals(first, second, "同 seed 同指令跑 2000 tick，SimSnapshot 必须逐字节相同");

        byte[] other = runScriptedSnapshot(20261206L, 2000);
        assertTrue(!java.util.Arrays.equals(first, other), "换个 seed 快照应该不同（对照）");
    }

    /** 与 SandboxSimTest 同款的固定剧本，跑完把 SimSnapshot 编码成字节。 */
    private static byte[] runScriptedSnapshot(long seed, int ticks) {
        SandboxSim sim = new SandboxSim(seed, SIZE);
        sim.setSettleMinDistance(60);
        int red = sim.foundPolity("赤", 0xFFFF5555);
        int blue = sim.foundPolity("蓝", 0xFF5555FF);
        int redCity = sim.foundCity(red, 90, 90, 200, "赤城");
        sim.foundCity(red, 90, 150, 80, "赤二城");
        int blueCity = sim.foundCity(blue, 150, 90, 200, "蓝城");
        sim.setStance(red, blue, Stance.WAR);
        sim.orderAttack(redCity, blueCity);
        for (int i = 0; i < ticks; i++) {
            sim.tick();
            sim.drainGrowth();
            sim.drainBattles();
        }
        // speed 默认 0（暂停），nextTickInMillis = Long.MAX_VALUE，快照字节里不含墙钟差异
        return SimSnapshot.from(sim.snapshot(), 0, 0, true, true, true, true).encode();
    }

    // ---------------------------------------------------------------- G-POP-2

    /** G-POP-2（纯数据版）：1024 沙盘开局 3 城跑 1500 天，人口有界、粮库有界。 */
    @Test
    void longRunStaysBounded() {
        final int boardSize = 1024;
        SandboxSim sim = new SandboxSim(13579L, boardSize);
        int a = sim.foundPolity("甲国", 0xFFDD8844);
        int b = sim.foundPolity("乙国", 0xFF4488DD);
        int c = sim.foundPolity("丙国", 0xFF44DD88);
        sim.foundCity(a, 200, 200, 60, "甲城");
        sim.foundCity(b, 800, 200, 60, "乙城");
        sim.foundCity(c, 500, 800, 60, "丙城");

        int maxCities = sim.maxCities();
        for (int day = 1; day <= 1500; day++) {
            sim.tick();
            if (day % 250 == 0) {
                assertPopulationBounded(sim, day);
            }
        }
        assertPopulationBounded(sim, 1500);

        long total = 0;
        int maxCity = 0;
        for (City city : sim.cities()) {
            total += city.population;
            maxCity = Math.max(maxCity, city.population);
        }
        System.out.printf("[pop-cap] 1024 沙盘 1500 天：%d 城，总人口 %d，最大单城 %d，上限 %d%n",
                sim.cities().size(), total, maxCity, (long) maxCities * SimRules.CAPACITY_BASE);
        assertTrue(total < (long) maxCities * SimRules.CAPACITY_BASE,
                "全图总人口必须 < " + ((long) maxCities * SimRules.CAPACITY_BASE) + "，实际 " + total);
        assertTrue(maxCity <= SimRules.CAPACITY_BASE, "最大单城不能超 1200，实际 " + maxCity);
        assertEquals(maxCities, sim.maxCities(), "1024 棋盘城数上限 128");
    }

    private static void assertPopulationBounded(SandboxSim sim, int day) {
        long total = 0;
        for (City city : sim.cities()) {
            int capacity = SimRules.capacityFor(1.0d);
            assertTrue(city.population <= capacity,
                    "第 " + day + " 天城 #" + city.id + " 人口 " + city.population + " 超承载 " + capacity);
            assertTrue((long) city.food <= (long) city.population * SimRules.FOOD_STORE_MAX_DAYS,
                    "第 " + day + " 天城 #" + city.id + " 粮库 " + city.food + " 超上限 "
                            + ((long) city.population * SimRules.FOOD_STORE_MAX_DAYS));
            total += city.population;
        }
        assertTrue(total < (long) sim.maxCities() * SimRules.CAPACITY_BASE,
                "第 " + day + " 天全图总人口 " + total + " 超理论上限");
    }
}
