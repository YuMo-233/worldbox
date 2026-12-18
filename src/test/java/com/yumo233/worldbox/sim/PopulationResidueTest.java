package com.yumo233.worldbox.sim;

import com.yumo233.worldbox.sim.internal.SandboxSim;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * 人口增长的小数余量（{@link City#growthResidue}）的两条钉子。
 *
 * <p>① 日增量不再向上取整成「每天 +1 人」：低人口段的城一天算出来往往不足 1 人，攒够才 +1。
 * ② 余量必须跟着存档走：同一种子的两个世界，一个一路跑到第 200 天，另一个第 60 天存一次档、
 * 读进新世界再跑 —— 余量不落盘的话，读档那一格零头就丢了，两条人口曲线立刻分叉。</p>
 */
class PopulationResidueTest {

    private static final int SIZE = 128;
    private static final long SEED = 20261206L;
    private static final int START_POPULATION = 120;
    private static final int SAVE_DAY = 60;
    private static final int RUN_DAYS = 200;

    private static SandboxSim scenario() {
        SandboxSim sim = new SandboxSim(SEED, SIZE);
        int polity = sim.foundPolity("甲国", 0xFF66AA66);
        sim.foundCity(polity, 64, 64, START_POPULATION, "都城");
        return sim;
    }

    private static int firstCityId(SandboxSim sim) {
        return sim.cities().iterator().next().id;
    }

    @Test
    void growth_keeps_the_fraction_instead_of_rounding_up_every_day() {
        SandboxSim sim = scenario();
        int cityId = firstCityId(sim);
        for (int d = 1; d <= 40; d++) {
            sim.tick();
        }
        int grown = sim.city(cityId).population - START_POPULATION;
        // 120 人、幸福还没满、承载还剩大半：一天的连续增量是零点几个人。
        // 还按旧写法 ceil 的话，40 天至少涨 40 人。
        assertTrue(grown > 0, "40 天一个人都没涨，人口曲线断了，实际涨 " + grown);
        assertTrue(grown <= 20, "40 天涨了 " + grown + " 人，看着还是每天 +1（取整没换掉）");
    }

    @Test
    void restored_world_keeps_the_same_population_curve() {
        SandboxSim continuous = scenario();
        SandboxSim saved = scenario();
        int cityId = firstCityId(saved);
        for (int d = 1; d <= SAVE_DAY; d++) {
            continuous.tick();
            saved.tick();
        }

        double residueAtSave = saved.city(cityId).growthResidue;
        assertTrue(residueAtSave > 0.0d && residueAtSave < 1.0d,
                "存档那一刻必须正好带着零头，否则这条测试什么都证明不了，实际 " + residueAtSave);

        SimStateRecord state = saved.currentState();
        SandboxSim restored = new SandboxSim(SEED, SIZE);
        restored.restoreState(SimStateRecord.decode(state.encode()));
        City revived = restored.city(cityId);
        assertNotNull(revived, "读档后的世界少了城 #" + cityId);
        assertEquals(residueAtSave, revived.growthResidue, 1e-12d, "读档后零头要原样接上");

        for (int d = SAVE_DAY + 1; d <= RUN_DAYS; d++) {
            continuous.tick();
            restored.tick();
            for (City city : continuous.cities()) {
                City other = restored.city(city.id);
                assertNotNull(other, "第 " + d + " 天读档世界少了城 #" + city.id);
                assertEquals(city.population, other.population,
                        "第 " + d + " 天城 #" + city.id + " 人口分叉：连续跑到 " + city.population
                                + "，存读档跑到 " + other.population);
            }
        }
    }
}