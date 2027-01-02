package com.yumo233.worldbox.sim.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.CityPolicy;
import com.yumo233.worldbox.sim.SimTerrain;
import com.yumo233.worldbox.sim.SiteResources;

/** 直接推进单城日结，排除分城、战斗、灾害、动物和实体工作对粮食与人口的影响。 */
class EconomyFoodCollapseTest {

    @Test
    void lastResidentPaysPhysicalRationsAndKeepsTheLegacyFormulaOutsideTrial() {
        SandboxSim sim = isolatedSim(0.60d, SiteResources.NONE);
        int polity = sim.foundPolity("测试国", 0xFF552211);
        City city = sim.city(sim.foundCityForce(polity, 128, 128, 1, "测试城"));
        int resident = sim.residentsOf(city.id).getFirst().id;
        city.food = 1;

        sim.updateCityDaily(city);
        assertEquals(1, city.food);

        sim.setTrialFrontier(true);
        sim.updateCityDaily(city);
        assertEquals(0, city.food);
        sim.updateCityDaily(city);
        assertEquals(-1, city.food);
        assertEquals(1, city.population);
        assertEquals(resident, sim.residentsOf(city.id).getFirst().id);
    }

    @Test
    void dryMountainDeclinesEvenWithDefendAndFoodTechnology() {
        SandboxSim sim = isolatedSim(0.60d, SiteResources.NONE);
        City city = town(sim, 128, CityPolicy.DEFEND, 15);
        city.tech = sim.techFoodThreshold();

        sim.updateCityDaily(city);
        assertEquals(5, city.food); // 100 人产 66，吃 76。
        assertEquals(100, city.population);

        sim.updateCityDaily(city);
        assertEquals(-5, city.food);
        assertEquals(98, city.population);

        for (int day = 0; day < 100; day++) {
            sim.updateCityDaily(city);
        }
        assertEquals(5, city.population);
        assertEquals(5, sim.residentsOf(city.id).size());
        assertEquals(0, city.food, "粮食按整数结算，5 人时产耗同为 3");
    }

    @Test
    void emptyStoreDoesNotCauseFamineWhenTodaysHarvestCoversConsumption() {
        SandboxSim sim = isolatedSim(0.80d, SiteResources.NONE);
        City city = town(sim, 128, CityPolicy.EXPAND, 1);

        sim.updateCityDaily(city);
        assertEquals(1, city.food);
        assertEquals(100, city.population);

        city.food = 0;
        int happiness = city.happiness;
        for (int day = 0; day < 100; day++) {
            sim.updateCityDaily(city);
        }
        assertEquals(0, city.food);
        assertEquals(100, city.population);
        assertEquals(happiness, city.happiness);
        assertTrue(sim.drainGrowth().isEmpty());
    }

    @Test
    void defendingAnUplandTownBeforeDebtPreventsFamine() {
        SandboxSim sim = isolatedSim(0.80d, SiteResources.NONE);
        City defending = town(sim, 128, CityPolicy.DEFEND, 8);
        City mustering = town(sim, 256, CityPolicy.MUSTER, 8);
        City indebted = town(sim, 384, CityPolicy.DEFEND, -10);
        City shortfall = town(sim, 416, CityPolicy.MUSTER, 7);

        sim.updateCityDaily(defending);
        sim.updateCityDaily(mustering);
        sim.updateCityDaily(indebted);
        sim.updateCityDaily(shortfall);

        assertEquals(12, defending.food);
        assertEquals(100, defending.population);
        assertEquals(0, mustering.food);
        assertEquals(100, mustering.population); // 正好吃完存粮。
        assertEquals(4, indebted.food); // 旧存档的负粮不计入当天收支。
        assertEquals(100, indebted.population);
        assertEquals(-1, shortfall.food);
        assertEquals(98, shortfall.population);

        sim.setCityPolicy(shortfall.id, CityPolicy.DEFEND);
        sim.updateCityDaily(shortfall);
        assertEquals(4, shortfall.food);
        assertEquals(98, shortfall.population);
    }

    @Test
    void closeIrrigationAndFoodTechnologyMakeMountainDefenseSustainable() {
        SandboxSim sim = isolatedSim(0.60d, new SiteResources(3, 0, 0));
        City city = town(sim, 128, CityPolicy.DEFEND, 1);
        city.tech = sim.techFoodThreshold();

        sim.updateCityDaily(city);

        assertEquals(4, city.food); // 人均产 0.60 × 1.20 × 1.10，人均耗 0.76。
        assertEquals(100, city.population);
    }

    private static SandboxSim isolatedSim(double yield, SiteResources resources) {
        return new SandboxSim(913L, 512, new SimTerrain() {
            @Override
            public boolean isSettleable(int x, int z) { return x >= 0 && x < 512 && z >= 0 && z < 512; }

            @Override
            public double foodYield(int x, int z) { return yield; }

            @Override
            public SiteResources siteResources(int x, int z) { return resources; }
        });
    }

    private static City town(SandboxSim sim, int x, CityPolicy policy, int food) {
        int polity = sim.foundPolity("测试国", 0xFF552211);
        City city = sim.city(sim.foundCityForce(polity, x, 128, 100, "测试城"));
        sim.setCityPolicy(city.id, policy);
        city.food = food;
        return city;
    }
}
