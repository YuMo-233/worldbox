package com.yumo233.worldbox.plan;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.build.CityPlots;
import com.yumo233.worldbox.sim.SimRules;

class CityPlannerTest {
    private static final long RIVER_LAKES_SEED = -3494143369340598645L;
    private static final int CITY_ID = 1;
    private static final int CITY_X = 477;
    private static final int CITY_Z = 500;
    private static final int START_POPULATION = 80;
    private static final int GROWN_POPULATION = 1200;
    private static final CityPlan.FarmZone ONLY_FIELD = new CityPlan.FarmZone(0, 444, 447, 9, 7);

    @Test
    void cellByCellSearchFindsTheOnlyFieldAtTheOldCapital() {
        CityPlan plan = plan(START_POPULATION);

        assertEquals(80, plan.population());
        assertEquals(11, plan.buildings().size());
        assertEquals(11, plan.lots().size());
        assertEquals(List.of(ONLY_FIELD), plan.farms());
    }

    @Test
    void roadsAvoidTheFieldAndConnectEveryHomeToTheCenter() {
        for (int population : new int[] {START_POPULATION, GROWN_POPULATION}) {
            CityPlan plan = plan(population);
            assertEquals(List.of(ONLY_FIELD), plan.farms());
            assertTrue(plan.roads().stream().anyMatch(road -> road.kind() == CityPlan.ROAD_STREET),
                    "没有规划支路，无法检查支路避田");
            var roads = new HashSet<Cell>();
            for (CityPlan.RoadCell road : plan.roads()) {
                assertFalse(road.x() >= ONLY_FIELD.minX() && road.x() <= ONLY_FIELD.maxX()
                                && road.z() >= ONLY_FIELD.minZ() && road.z() <= ONLY_FIELD.maxZ(),
                        () -> "人口 " + population + " 时道路穿入田块：" + road);
                roads.add(new Cell(road.x(), road.z()));
            }

            var center = new Cell(CITY_X, CITY_Z);
            assertTrue(roads.contains(center), "首都中心缺少道路");
            var reachable = new HashSet<Cell>();
            var pending = new ArrayDeque<Cell>();
            reachable.add(center);
            pending.add(center);
            while (!pending.isEmpty()) {
                Cell cell = pending.removeFirst();
                for (Cell neighbor : cell.neighbors()) {
                    if (roads.contains(neighbor) && reachable.add(neighbor)) {
                        pending.addLast(neighbor);
                    }
                }
            }
            assertEquals(roads.size(), reachable.size(), "人口 " + population + " 时存在断开的道路格");
            for (CityPlan.Lot lot : plan.lots()) {
                assertTrue(reachable.contains(new Cell(lot.roadX(), lot.roadZ())),
                        () -> "宅地门前无法沿路到达中心：" + lot);
            }
        }
    }

    @Test
    void populationGrowthAppendsHomesAndKeepsExistingLots() {
        CityPlan start = plan(START_POPULATION);
        CityPlan grown = plan(GROWN_POPULATION);

        assertTrue(grown.buildings().size() > start.buildings().size(), "人口增长后没有新增住宅");
        assertTrue(grown.lots().size() > start.lots().size(), "人口增长后没有新增宅地");
        assertEquals(start.buildings(), grown.buildings().subList(0, start.buildings().size()));
        assertEquals(start.lots(), grown.lots().subList(0, start.lots().size()));
        assertEquals(start.farms(), grown.farms());
    }

    @Test
    void replanningWithTheSameSeedAndInputsIsByteIdentical() {
        CityPlan initial = plan(START_POPULATION);
        CityPlan expanded = plan(GROWN_POPULATION);

        assertArrayEquals(initial.encode(), plan(START_POPULATION).encode());
        assertArrayEquals(expanded.encode(), plan(GROWN_POPULATION).encode());
    }

    private static CityPlan plan(int population) {
        int tier = SimRules.tierForPopulation(population);
        return CityPlanner.plan(RIVER_LAKES_SEED, CITY_ID, CITY_X, CITY_Z, tier, population,
                CityPlots.filledPlots(tier, population), CityPlots.plannerSpec(tier), (x, z) -> 100,
                field -> field.minX() == ONLY_FIELD.minX() && field.minZ() == ONLY_FIELD.minZ()
                        && field.width() == ONLY_FIELD.width() && field.depth() == ONLY_FIELD.depth());
    }

    private record Cell(int x, int z) {
        private List<Cell> neighbors() {
            return List.of(new Cell(x - 1, z), new Cell(x + 1, z), new Cell(x, z - 1), new Cell(x, z + 1));
        }
    }
}
