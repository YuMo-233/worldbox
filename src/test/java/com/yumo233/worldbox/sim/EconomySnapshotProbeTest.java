package com.yumo233.worldbox.sim;

import com.yumo233.worldbox.sim.internal.SandboxSim;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * 经济读数快照（诊断用，不做断言）：同种子跑同一剧本，把「肥力 / 承载 / 幸福 / 科技 / 粮食」
 * 在第 50 / 200 / 400 天打出来，供改前改后对照。
 *
 * <p>跑法：{@code ./gradlew test --tests "*EconomySnapshotProbeTest*"}；CI 的 build job 也会跑到，
 * 日志里搜 {@code [economy-probe]} 即可。只打印，不改任何状态。</p>
 */
class EconomySnapshotProbeTest {

    private static final int SIZE = 256;
    private static final long SEED = 301301L;
    private static final int[] REPORT_DAYS = {50, 200, 400};

    /** 「高出海平面几格」按 x 分带的台地：带内完全平坦，台面之间留宽度。 */
    private static int bandHeight(int x) {
        if (x < 56) {
            return 2;   // 低地 → 1.4
        }
        if (x < 112) {
            return 8;   // 缓坡 → 1.15
        }
        if (x < 168) {
            return 18;  // 基准平原 → 1.0
        }
        if (x < 224) {
            return 32;  // 高地 → 0.8
        }
        return 50;      // 高山 → 0.6
    }

    /** 剧本 A 的肥力：和 SimHost 的高度图地形同一套分档公式。 */
    private static double probeYield(int x) {
        return SimRules.terrainFoodYield(bandHeight(x));
    }

    private static void dump(SandboxSim sim, String label, boolean allLand) {
        List<City> cities = new ArrayList<>(sim.cities());
        cities.sort((a, b) -> a.id - b.id);
        System.out.printf("[economy-probe] %s day=%d cities=%d%n", label, sim.day(), cities.size());
        for (City c : cities) {
            double yield = allLand ? 1.0d : probeYield(c.x);
            System.out.printf(
                    "[economy-probe]   x=%d z=%d polity=%d pop=%d food=%d troops=%d "
                            + "happiness=%d tech=%d tier=%d walls=%d | yield=%.2f capacity=%d%n",
                    c.x, c.z, c.polityId, c.population, c.food, c.troops,
                    c.happiness, c.tech, c.tier, c.walls, yield, SimRules.capacityFor(yield));
        }
    }

    /** 剧本 A：五座城各占一档肥力，同种子跑 400 天。 */
    @Test
    void tieredTerrainSnapshot() {
        final int[] cityX = {32, 88, 144, 200, 244};
        final int cityZ = 128;
        SimTerrain onlyTheseCities = new SimTerrain() {
            @Override
            public boolean isSettleable(int x, int z) {
                if (z != cityZ) {
                    return false;
                }
                for (int cx : cityX) {
                    if (cx == x) {
                        return true;
                    }
                }
                return false;
            }

            @Override
            public double foodYield(int x, int z) {
                return probeYield(x);
            }
        };
        SandboxSim sim = new SandboxSim(SEED, SIZE, onlyTheseCities);
        int polity = sim.foundPolity("台地国", 0xFF4488CC);
        for (int i = 0; i < cityX.length; i++) {
            sim.foundCityForce(polity, cityX[i], cityZ, 200, "城" + i);
        }
        int next = 0;
        for (int day = 1; day <= REPORT_DAYS[REPORT_DAYS.length - 1]; day++) {
            sim.tick();
            while (next < REPORT_DAYS.length && day == REPORT_DAYS[next]) {
                dump(sim, "terrain", false);
                next++;
            }
        }
    }

    /** 剧本 B：G150 和平世界基线剧本（全陆），用来复核逐城读数。 */
    @Test
    void warBaselineSnapshot() {
        SandboxSim sim = new SandboxSim(20261206L, SIZE, SimTerrain.allLand());
        sim.setSettleMinDistance(100);
        int red = sim.foundPolity("赤", 0xFFFF5555);
        int blue = sim.foundPolity("蓝", 0xFF5555FF);
        sim.foundCity(red, 60, 60, 120, "赤城");
        sim.foundCity(blue, 196, 196, 120, "蓝城");
        for (int i = 0; i < 200; i++) {
            sim.tick();
        }
        System.out.printf("[economy-probe] war-baseline battles=%d redTroops=%d blueTroops=%d%n",
                sim.battleTotal(), sim.polity(red).totalTroops(), sim.polity(blue).totalTroops());
        dump(sim, "war-baseline", true);
    }
}
