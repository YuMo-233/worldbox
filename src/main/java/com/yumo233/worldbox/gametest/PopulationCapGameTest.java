package com.yumo233.worldbox.gametest;

import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;

import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimRules;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.yumo233.worldbox.sim.SimHost;

/**
 * G-POP-2 长跑门禁：1024 沙盘开局 3 城，直接调 {@code tick()} 跑 1500 天，
 * 断言所有城人口不超承载、全图合计有界、粮库不超 30 天口粮。
 *
 * <p>纯 {@link SimControl}，不碰真实世界方块，所以放在自己的批次里跑、也不会影响别的用例的棋盘。
 * 用 GameTest 框架是为了在真实服务端 JVM（默认堆）里验证长跑不 OOM、不抛异常。</p>
 */
@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public class PopulationCapGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("worldbox-gametest");

    private static final long SEED = 13579L;
    private static final int BOARD_SIZE = 1024;
    private static final int DAYS = 1500;

    @GameTest(template = "empty", timeoutTicks = 2400, batch = "popcap")
    public static void population_cap_long_run(GameTestHelper helper) {
        SimControl sim = SimHost.detachedSandbox(SEED, BOARD_SIZE);
        int a = sim.foundPolity("甲国", 0xFFDD8844);
        int b = sim.foundPolity("乙国", 0xFF4488DD);
        int c = sim.foundPolity("丙国", 0xFF44DD88);
        sim.foundCity(a, 200, 200, 60, "甲城");
        sim.foundCity(b, 800, 200, 60, "乙城");
        sim.foundCity(c, 500, 800, 60, "丙城");

        int maxCities = sim.maxCities();
        long capTotal = (long) maxCities * SimRules.CAPACITY_BASE;
        for (int day = 1; day <= DAYS; day++) {
            sim.tick();
            if (day % 250 == 0 || day == DAYS) {
                assertBounded(sim, day, capTotal);
            }
        }

        long total = 0L;
        int maxCityPop = 0;
        int maxFood = Integer.MIN_VALUE;
        for (City city : sim.cities()) {
            total += city.population;
            maxCityPop = Math.max(maxCityPop, city.population);
            maxFood = Math.max(maxFood, city.food);
        }
        LOGGER.info("[worldbox-gametest] G-POP-2 1024 沙盘 {} 天：{} 城（上限 {}），总人口 {}（理论上限 {}），"
                        + "最大单城 {}，最大粮库 {}", DAYS, sim.cities().size(), maxCities,
                total, capTotal, maxCityPop, maxFood);
        if (sim.cities().size() > maxCities) {
            throw new AssertionError("G-POP-2 城数 " + sim.cities().size() + " 超上限 " + maxCities);
        }
        if (maxCityPop > SimRules.CAPACITY_BASE) {
            throw new AssertionError("G-POP-2 最大单城人口 " + maxCityPop
                    + " 超承载 " + SimRules.CAPACITY_BASE);
        }
        if (total >= capTotal) {
            throw new AssertionError("G-POP-2 全图总人口 " + total + " 必须 < " + capTotal);
        }
        helper.succeed();
    }

    private static void assertBounded(SimControl sim, int day, long capTotal) {
        long total = 0L;
        for (City city : sim.cities()) {
            // 按每座城自己那一格的肥力算承载（肥力 0.6 的城按 720 卡，超了照样红）。
            int capacity = SimRules.capacityFor(sim.foodYieldAt(city.x, city.z));
            if (city.population > capacity) {
                throw new AssertionError("G-POP-2 第 " + day + " 天城 #" + city.id + " 人口 "
                        + city.population + " 超承载 " + capacity);
            }
            long foodLimit = (long) city.population * SimRules.FOOD_STORE_MAX_DAYS;
            if (city.food > foodLimit) {
                throw new AssertionError("G-POP-2 第 " + day + " 天城 #" + city.id + " 粮库 "
                        + city.food + " 超上限 " + foodLimit);
            }
            total += city.population;
        }
        if (total >= capTotal) {
            throw new AssertionError("G-POP-2 第 " + day + " 天全图总人口 " + total + " 必须 < " + capTotal);
        }
    }
}
