package com.yumo233.worldbox.sim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * G150：不打仗的世界逐位不变。
 *
 * <p>item 99（停战 / 灭国）改的是「打过仗之后」的路径。没有战争的世界里，这些新分支一次都不该走到，
 * 所以 200 天跑下来的人口、粮食、驻军、科技、城数必须跟改动前一模一样。下面的数字是改动前用同一套剧本
 * 量出来的基线（{@code BaselineProbeTest} 的 A 场景），跑完核对不上就说明改动漏进了和平路径。</p>
 *
 * <p>剧本：全陆地形 256×256、城距下限 100、两个王国各投一座 120 人的城、相距 190 格，一条命令都不下。</p>
 */
class WarBaselineUnchangedTest {

    private static final int SIZE = 256;
    private static final int DAYS = 200;
    private static final long SEED = 20261206L;

    @Test
    void noWarWorldMatchesBaseline() {
        SandboxSim sim = new SandboxSim(SEED, SIZE, SimTerrain.allLand());
        sim.setSettleMinDistance(100);
        int red = sim.foundPolity("赤", 0xFFFF5555);
        int blue = sim.foundPolity("蓝", 0xFF5555FF);
        int redCity = sim.foundCity(red, 60, 60, 120, "赤城");
        int blueCity = sim.foundCity(blue, 196, 196, 120, "蓝城");
        assertTrue(redCity > 0 && blueCity > 0, "两个初始城要建得起来");

        boolean anyWarLike = false;
        for (int i = 0; i < DAYS; i++) {
            sim.tick();
            for (Polity a : sim.polities()) {
                for (Polity b : sim.polities()) {
                    if (a.id >= b.id) {
                        continue;
                    }
                    Stance stance = sim.stance(a.id, b.id);
                    if (stance == Stance.WAR || stance == Stance.TENSION || stance == Stance.TRUCE) {
                        anyWarLike = true;
                    }
                }
            }
        }

        assertFalse(anyWarLike, "这个世界按基线不该出现战争/紧张/停战关系");
        assertEquals(0, sim.battleTotal(), "基线里一场仗都没打");
        assertEquals(DAYS, sim.day(), "200 tick 应该就是第 200 天");
        assertEquals(4, sim.cities().size(), "基线：两座初始城各分出一座，共 4 座");
        assertEquals(0, sim.armies().size(), "基线：没有军队在外");
        assertEquals(2, sim.polities().size(), "基线：两个王国都还活着");

        assertEquals(2, sim.polity(red).cityIds.size(), "赤国应该 2 座城");
        assertEquals(91, sim.polity(red).totalTroops(), "赤国总驻军基线是 91");
        assertEquals(2, sim.polity(blue).cityIds.size(), "蓝国应该 2 座城");
        assertEquals(92, sim.polity(blue).totalTroops(), "蓝国总驻军基线是 92");

        // 逐城核对：人口 / 粮库 / 驻军 / 幸福 / 科技 / 档次 / 墙，一个数都不许飘
        // 科技那一列被「攒到粮食 +10% 阈值（默认 100）就封顶」改了：4 座城到第 200 天都顶在 100。
        // 其余 6 列（人口 / 粮食 / 驻军 / 幸福 / 档次 / 墙）逐位不变 —— 肥力封顶 100 落在 1.0 档，全陆地形还是 1.0。
        assertCity(sim, 60, 60, red, 575, 17250, 57, 100, 100, 3, 2);
        assertCity(sim, 196, 196, blue, 575, 17250, 57, 100, 100, 3, 2);
        assertCity(sim, 96, 196, blue, 351, 8580, 35, 100, 100, 3, 2);
        assertCity(sim, 160, 60, red, 348, 8476, 34, 100, 100, 3, 2);

        // 事件也不能凭空多出战争/占领/灭国那几类（建城与人情里程碑可以有）
        for (SimEvent event : sim.recentEvents(EventLog.MAX_EVENTS)) {
            assertNotEquals(SimEventKind.WAR_DECLARED, event.kind(), "和平世界不该有宣战事件");
            assertNotEquals(SimEventKind.WAR_ENDED, event.kind(), "和平世界不该有停战事件");
            assertNotEquals(SimEventKind.CITY_CAPTURED, event.kind(), "和平世界不该有攻城事件");
            assertNotEquals(SimEventKind.POLITY_DESTROYED, event.kind(), "和平世界不该有灭国事件");
        }
    }

    private static void assertCity(SandboxSim sim, int x, int z, int polityId, int population, int food,
                                   int troops, int happiness, int tech, int tier, int walls) {
        City city = null;
        for (City candidate : sim.cities()) {
            if (candidate.x == x && candidate.z == z) {
                city = candidate;
                break;
            }
        }
        assertTrue(city != null, "基线里 (" + x + "," + z + ") 应该有一座城");
        String where = " (" + x + "," + z + ") ";
        assertEquals(polityId, city.polityId, where + "所属王国");
        assertEquals(population, city.population, where + "人口");
        assertEquals(food, city.food, where + "粮食");
        assertEquals(troops, city.troops, where + "驻军");
        assertEquals(happiness, city.happiness, where + "幸福度");
        assertEquals(tech, city.tech, where + "科技");
        assertEquals(tier, city.tier, where + "档次");
        assertEquals(walls, city.walls, where + "城墙数");
    }
}
