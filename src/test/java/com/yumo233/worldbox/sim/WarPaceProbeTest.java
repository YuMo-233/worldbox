package com.yumo233.worldbox.sim;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.sandbox.SetupSites;

/** 临时诊断：三国开局在 7200 天节奏下，疆域什么时候接上、接不上卡在哪一步。 */
class WarPaceProbeTest {

    private static final long SEED = 12345L;
    private static final int SIZE = 512;
    private static final int MAX_DAYS = 3600;
    private static final int SETTLE_MIN_DISTANCE = 100;
    private static final int MARGIN = 18;
    private static final int SEA_LEVEL = 66;

    @Test
    void probe() {
        SandboxSim sim = new SandboxSim(SEED, SIZE);
        SetupSites.Grid grid = SetupSites.buildGrid(SIZE, SEA_LEVEL, SETTLE_MIN_DISTANCE,
                (x, z) -> SEA_LEVEL + 14, new int[0]);
        int[][] sites = SetupSites.planTriangle(SEED, grid, 3, SETTLE_MIN_DISTANCE, MARGIN);
        int[] populations = SimRules.setupThreePopulations(SEED);
        int[] palaces = new int[sites.length];
        for (int i = 0; i < sites.length; i++) {
            palaces[i] = sim.foundPolity(SimRules.polityName(SEED, i + 1), 0xFF000000 | (i + 1));
            sim.foundCityForce(palaces[i], sites[i][0], sites[i][1], populations[i], null);
        }
        for (int i = 0; i < sites.length; i++) {
            System.out.println("[warprobe] 落点 " + i + " = (" + sites[i][0] + "," + sites[i][1]
                    + ") 人口 " + populations[i] + " 兵 " + SimRules.garrisonForPopulation(populations[i]));
        }
        int contactDay = -1;
        for (int step = 1; step <= MAX_DAYS; step++) {
            sim.tick();
            long day = sim.day();
            if (contactDay < 0 && closestGap(sim) <= 0) {
                contactDay = (int) day;
                System.out.println("[warprobe] 第 " + day + " 天首次疆域接触");
            }
            if (step % 200 == 0) {
                StringBuilder line = new StringBuilder("[warprobe] 第 " + day + " 天");
                for (int i = 0; i < palaces.length; i++) {
                    Polity p = sim.polity(palaces[i]);
                    line.append(" | 国").append(i).append(" 城").append(p.cityIds.size())
                            .append(" 兵").append(p.totalTroops())
                            .append(" 声望").append(p.renown);
                }
                line.append(" | 最小间距余量 ").append(Math.round(closestGap(sim)));
                line.append(" | 关系");
                for (int i = 0; i < palaces.length; i++) {
                    for (int j = i + 1; j < palaces.length; j++) {
                        line.append(" ").append(i).append("-").append(j).append("=")
                                .append(sim.stance(palaces[i], palaces[j]));
                    }
                }
                System.out.println(line);
            }
        }
        System.out.println("[warprobe] 结束：第 " + sim.day() + " 天，接触日 " + contactDay);
    }

    /** 所有不同王国的城对里，最小 (距离 - 疆域半径之和)；小于等于 0 就是接上了。 */
    private static long closestGap(SandboxSim sim) {
        long best = Long.MAX_VALUE;
        for (City a : sim.cities()) {
            for (City b : sim.cities()) {
                if (a.polityId >= b.polityId) {
                    continue;
                }
                long dx = a.x - b.x;
                long dz = a.z - b.z;
                long dist = Math.round(Math.sqrt((double) (dx * dx + dz * dz)));
                long gap = dist - a.territoryRadius() - b.territoryRadius();
                if (gap < best) {
                    best = gap;
                }
            }
        }
        return best == Long.MAX_VALUE ? 9999L : best;
    }
}
