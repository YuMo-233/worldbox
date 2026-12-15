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
        String lastStance = "";
        for (int step = 1; step <= MAX_DAYS; step++) {
            sim.tick();
            long day = sim.day();
            if (contactDay < 0 && closestGap(sim) <= 0) {
                contactDay = (int) day;
                System.out.println("[warprobe] 第 " + day + " 天首次疆域接触");
                for (int i = 0; i < palaces.length; i++) {
                    Polity p = sim.polity(palaces[i]);
                    System.out.println("[warprobe]   国" + i + " 城" + p.cityIds.size()
                            + " 兵" + p.totalTroops());
                }
            }
            StringBuilder stances = new StringBuilder();
            for (int i = 0; i < palaces.length; i++) {
                for (int j = i + 1; j < palaces.length; j++) {
                    stances.append(i).append("-").append(j).append("=")
                            .append(sim.stance(palaces[i], palaces[j])).append(" ");
                }
            }
            if (!stances.toString().equals(lastStance)) {
                lastStance = stances.toString();
                StringBuilder who = new StringBuilder();
                for (int i = 0; i < palaces.length; i++) {
                    Polity p = sim.polity(palaces[i]);
                    who.append(" | 国").append(i).append(" 城").append(p.cityIds.size())
                            .append(" 兵").append(p.totalTroops());
                }
                System.out.println("[warprobe] 第 " + day + " 天 关系 " + lastStance.trim() + who);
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
            if (isMarkDay(step)) {
                System.out.println(markLine(sim, palaces, step));
            }
        }
        System.out.println("[warprobe] 结束：第 " + sim.day() + " 天，接触日 " + contactDay);
        StringBuilder founded = new StringBuilder("[warprobe] 建城日分布：");
        int shown = 0;
        for (City c : sim.cities()) {
            if (shown++ >= 24) {
                break;
            }
            founded.append("城").append(c.id).append("@第").append(c.foundedDay).append("天").append(" ");
        }
        System.out.println(founded + "（共 " + sim.cities().size() + " 城）");
    }

    /** 所有不同王国的城对里，最小 (距离 - 疆域半径之和)；小于等于 0 就是接上了。 */
    private static boolean isMarkDay(int day) {
        return day == 50 || day == 152 || day == 200 || day == 500 || day == 1500;
    }

    /** 采样日：三国各自的人口、兵力、城数，以及最大/最小兵力比。 */
    private static String markLine(SandboxSim sim, int[] palaces, int day) {
        StringBuilder sb = new StringBuilder("[warprobe] 曲线 第 " + day + " 天：");
        long[] pops = new long[palaces.length];
        long[] troops = new long[palaces.length];
        for (int i = 0; i < palaces.length; i++) {
            Polity p = sim.polity(palaces[i]);
            long pop = 0L;
            for (int cityId : p.cityIds) {
                pop += sim.city(cityId).population;
            }
            pops[i] = pop;
            troops[i] = p.totalTroops();
            sb.append(i == 0 ? "" : "，").append("国").append(i)
                    .append(" 城").append(p.cityIds.size())
                    .append(" 人口").append(pop).append(" 兵").append(p.totalTroops());
        }
        sb.append(" | 兵力比 ").append(ratio(troops)).append(" 人口比 ").append(ratio(pops));
        return sb.toString();
    }

    private static String ratio(long[] values) {
        long min = Long.MAX_VALUE;
        long max = 0L;
        for (long v : values) {
            min = Math.min(min, v);
            max = Math.max(max, v);
        }
        return String.format("%.2f", min <= 0 ? 0.0d : (double) max / min);
    }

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
