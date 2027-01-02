package com.yumo233.worldbox.sim;

import static com.yumo233.worldbox.sandbox.TerrainPalette.FOREST;
import static com.yumo233.worldbox.sandbox.TerrainPalette.GRASS;
import static com.yumo233.worldbox.sandbox.TerrainPalette.ROCK;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.function.IntBinaryOperator;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.sim.internal.SandboxSim;

class SiteResourcesTest {
    private static final int SIZE = 256;
    private static final int SEA = 66;
    private static final int LAND = SEA + 4;
    private static final int Z = 128;

    @Test
    void sharedSamplerFindsActualWaterAtEqualAltitude() {
        var map = new MapSample((x, z) -> x == 35 || x == 102 ? SEA - 1 : LAND, (x, z) -> GRASS);
        var terrain = new HeightmapTerrain(map);

        SiteResources near = SiteResources.sample(SIZE, SEA, 32, Z, map::topSolidAt, map::colorAt);
        assertEquals(near, terrain.siteResources(32, Z));
        assertEquals(3, near.waterDistance());
        assertEquals(1.20d, near.foodMultiplier());
        assertEquals(6, terrain.siteResources(96, Z).waterDistance());
        assertEquals(1.10d, terrain.siteResources(96, Z).foodMultiplier());
        assertEquals(SiteResources.NONE, terrain.siteResources(95, Z));
        assertEquals(SiteResources.NONE, terrain.siteResources(160, Z));
        assertEquals(terrain.foodYield(160, Z), terrain.foodYield(32, Z));

        var highBank = new MapSample((x, z) -> x == 35 ? SEA - 1 : SEA + 9, (x, z) -> GRASS);
        assertEquals(SiteResources.NONE, SiteResources.sample(highBank, 32, Z));
    }

    @Test
    void woodlandRequiresNeighborsAndRockRequiresReachableRelief() {
        var map = new MapSample((x, z) -> {
            if (x >= 144 && x < 176 && ((x + z) & 1) == 0) {
                return LAND + 3;
            }
            return x >= 200 && x != 224 ? LAND + 11 : LAND;
        }, (x, z) -> {
            if (x < 64 || (x >= 144 && x < 176) || (x < 128 && ((x + z) & 1) == 0)) {
                return FOREST;
            }
            return x >= 128 ? ROCK : GRASS;
        });

        assertEquals(100, SiteResources.sample(map, 32, Z).woodlandPercent());
        assertTrue(SiteResources.sample(map, 32, Z).hasAbundantWoodland());
        assertEquals(0, SiteResources.sample(map, 32, Z).wallBonus());
        assertEquals(0, SiteResources.sample(map, 96, Z).woodlandPercent());
        assertEquals(0, SiteResources.sample(map, 160, Z).woodlandPercent());
        assertEquals(100, SiteResources.sample(map, 192, Z).mineralPercent());
        assertEquals(16, SiteResources.sample(map, 192, Z).techIntervalDays(20));
        assertEquals(20, SiteResources.sample(map, 224, Z).techIntervalDays(20));
    }

    @Test
    void dryEdgeForcedWaterAndFallbackRemainNeutral() {
        var map = new MapSample((x, z) -> x == 1 ? SEA - 1 : LAND, (x, z) -> GRASS);
        var terrain = new HeightmapTerrain(map);
        assertEquals(SiteResources.NONE, terrain.siteResources(-1, Z));
        assertEquals(SiteResources.NONE, terrain.siteResources(1, Z));
        assertEquals(SiteResources.NONE, terrain.siteResources(SIZE - 1, Z));
        assertEquals(1.0d, terrain.foodYield(1, Z));
        assertEquals(0.0d, terrain.foodYield(SIZE, Z));
        assertEquals(SiteResources.NONE, SimTerrain.allLand().siteResources(1, Z));
    }

    @Test
    void sameAltitudeCitiesDevelopAccordingToLocalResources() {
        var terrain = new HeightmapTerrain(new MapSample((x, z) -> x == 35 ? SEA - 1 : LAND, (x, z) -> {
            if (x >= 124 && x < 164) {
                return FOREST;
            }
            return x >= 176 && x < 212 ? ROCK : GRASS;
        }));
        var sim = new SandboxSim(7L, SIZE, terrain);
        sim.setTechFoodThreshold(1);
        int polity = sim.foundPolity("同高台地", 0xFF335588);
        City wet = foundCity(sim, polity, 32, 100, "水岸");
        City plain = foundCity(sim, polity, 80, 100, "平原");
        City forest = foundCity(sim, polity, 144, 100, "林镇");
        City mine = foundCity(sim, polity, 192, 100, "矿镇");
        City fortress = foundCity(sim, polity, 156, 800, "林城");
        for (City city : sim.cities()) {
            city.happiness = SimRules.HAPPINESS_MAX;
        }

        sim.tick();
        int ordinaryHarvest = (int) Math.floor(100 * (SimRules.FOOD_PER_CAPITA * terrain.foodYield(80, Z)));
        int irrigatedHarvest = (int) Math.floor(100 * (SimRules.FOOD_PER_CAPITA * terrain.foodYield(32, Z) * 1.20d));
        assertTrue(irrigatedHarvest > ordinaryHarvest);
        assertEquals(plain.food + irrigatedHarvest - ordinaryHarvest, wet.food);
        assertEquals(plain.population, wet.population);
        assertTrue(terrain.siteResources(forest.x, forest.z).hasAbundantWoodland());
        assertEquals(0, forest.walls);
        assertEquals(0, fortress.walls);
        assertEquals(0, SimRules.wallsForTier(fortress.tier));
        while (sim.day() < 16) {
            sim.tick();
        }
        assertEquals(0, plain.tech);
        assertEquals(1, mine.tech);
        while (sim.day() < 32) {
            sim.tick();
        }
        assertEquals(1, plain.tech);
        assertEquals(1, mine.tech);
    }

    @Test
    void capturingCityConveysWaterAndWoodlandAtNextSettlement() {
        var terrain = new HeightmapTerrain(new MapSample((x, z) -> x >= 124 && z == Z + 3 ? SEA - 1 : LAND,
                (x, z) -> x >= 124 ? FOREST : GRASS));
        var sim = new SandboxSim(42L, SIZE, terrain);
        int attacker = sim.foundPolity("攻方", 0xFFD04444);
        int defender = sim.foundPolity("守方", 0xFF4488DD);
        City home = foundCity(sim, attacker, 112, 800, "平原城");
        City target = foundCity(sim, defender, 128, 30, "水边林镇");
        sim.tick();
        assertTrue(terrain.siteResources(target.x, target.z).hasAbundantWoodland());
        assertEquals(0, target.walls);
        assertEquals(SiteResources.NONE, terrain.siteResources(home.x, home.z));

        sim.setStance(attacker, defender, Stance.WAR);
        sim.orderAttack(home.id, target.id);
        for (int day = 0; day < 8 && target.polityId == defender; day++) {
            sim.tick();
        }
        assertEquals(attacker, target.polityId);
        assertTrue(sim.polity(attacker).cityIds.contains(target.id));

        int foodBefore = target.food;
        int population = target.population;
        double perCapita = SimRules.FOOD_PER_CAPITA * terrain.foodYield(target.x, target.z) * 1.20d;
        int consumption = (int) Math.floor(population * SimRules.FOOD_CONSUMPTION_PER_CAPITA);
        sim.tick();
        assertEquals(foodBefore + (int) Math.floor(population * perCapita) - consumption, target.food);
        assertEquals(0, target.walls);
    }

    private static City foundCity(SandboxSim sim, int polity, int x, int population, String name) {
        return sim.city(sim.foundCityForce(polity, x, Z, population, name));
    }

    private record MapSample(IntBinaryOperator heights, IntBinaryOperator colors) implements SimHeightmap {
        @Override public int size() { return SIZE; }
        @Override public int seaLevel() { return SEA; }
        @Override public int cellCount() { return SIZE * SIZE; }
        @Override public int topSolidAt(int x, int z) { return checked(heights, x, z); }
        @Override public int surfaceY(int x, int z) { return topSolidAt(x, z) + 1; }
        @Override public int colorAt(int x, int z) { return checked(colors, x, z); }
        @Override public int overrideAt(int x, int z) { return 0; }
        @Override public boolean hasSurfaceOverride() { return false; }

        private static int checked(IntBinaryOperator read, int x, int z) {
            if (x < 0 || z < 0 || x >= SIZE || z >= SIZE) {
                throw new AssertionError("采样超出棋盘");
            }
            return read.applyAsInt(x, z);
        }
    }
}
