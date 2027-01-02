package com.yumo233.worldbox.sim;

import com.yumo233.worldbox.sim.internal.EventLog;
import com.yumo233.worldbox.sim.internal.SandboxSim;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * G150：不打仗的世界逐位不变。
 *
 * <p>item 99（停战 / 灭国）改的是「打过仗之后」的路径。没有战争的世界里，这些新分支一次都不该走到，
 * 所以 200 天跑下来的人口、粮食、驻军、科技、城数必须跟基线一模一样。基线用同一套剧本跑出来钉在这里，
 * 跑完核对不上就说明改动漏进了和平路径。</p>
 *
 * <p>剧本：全陆地形 256×256、城距下限 100、两个王国各投一座 120 人的城、相距 190 格，一条命令都不下。</p>
 *
 * <p>基线是一整份逐城快照而不是十几个断言：数字要整体换（节奏参数一调就全变），换的时候看一处 diff
 * 就够，也不会出现「头一条数字先红、后面几条压根没跑到」的半截读法。</p>
 */
class WarBaselineUnchangedTest {

    private static final int SIZE = 256;
    private static final int DAYS = 200;
    private static final long SEED = 20261206L;

    /**
     * 逐日按全陆粮产（人口）、粮耗（floor(人口 × 0.8)）与生育名额复算。
     * 蓝、赤分别在第 48、49 天迁出 20 人建城；按家族性格的再育间隔配对，
     * 蓝城第 59 天、赤城第 62 天各有一个生育名额因无合格双亲而落空。
     * 当日出生后的存粮以人口 × 30 封顶，城墙按现行日结规则归零。
     */
    private static final String EXPECTED = """
            城(60,60) 王国=赤 人口=196 粮=5880 驻军=19 幸福=100 科技=10 档=2 墙=0
            城(160,60) 王国=赤 人口=77 粮=1866 驻军=7 幸福=100 科技=7 档=2 墙=0
            城(96,196) 王国=蓝 人口=78 粮=1881 驻军=7 幸福=100 科技=7 档=2 墙=0
            城(196,196) 王国=蓝 人口=196 粮=5880 驻军=19 幸福=100 科技=10 档=2 墙=0
            赤 城数=2 总驻军=26
            蓝 城数=2 总驻军=26
            """;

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
        assertEquals(0, sim.armies().size(), "基线：没有军队在外");
        assertEquals(2, sim.polities().size(), "基线：两个王国都还活着");

        assertEquals(EXPECTED, snapshot(sim), "和平世界应与基线逐位相同");

        // 事件也不能凭空多出战争/占领/灭国那几类（建城与人情里程碑可以有）
        for (SimEvent event : sim.recentEvents(EventLog.MAX_EVENTS)) {
            assertNotEquals(SimEventKind.WAR_DECLARED, event.kind(), "和平世界不该有宣战事件");
            assertNotEquals(SimEventKind.WAR_ENDED, event.kind(), "和平世界不该有停战事件");
            assertNotEquals(SimEventKind.CITY_CAPTURED, event.kind(), "和平世界不该有攻城事件");
            assertNotEquals(SimEventKind.POLITY_DESTROYED, event.kind(), "和平世界不该有灭国事件");
        }
    }

    /** 逐城一行（按 z、x 排序，不吃 map 迭代顺序），末尾两行是两国合计。 */
    private static String snapshot(SandboxSim sim) {
        List<City> cities = new ArrayList<>(sim.cities());
        cities.sort(Comparator.comparingInt((City c) -> c.z).thenComparingInt(c -> c.x));
        StringBuilder out = new StringBuilder();
        for (City city : cities) {
            out.append(String.format("城(%d,%d) 王国=%s 人口=%d 粮=%d 驻军=%d 幸福=%d 科技=%d 档=%d 墙=%d\n",
                    city.x, city.z, nameOf(sim, city.polityId), city.population, city.food, city.troops,
                    city.happiness, city.tech, city.tier, city.walls));
        }
        for (String name : new String[] {"赤", "蓝"}) {
            Polity polity = byName(sim, name);
            out.append(String.format("%s 城数=%d 总驻军=%d\n",
                    name, polity.cityIds.size(), polity.totalTroops()));
        }
        return out.toString();
    }

    private static String nameOf(SandboxSim sim, int polityId) {
        Polity polity = sim.polity(polityId);
        return polity == null ? "?" : polity.name;
    }

    private static Polity byName(SandboxSim sim, String name) {
        for (Polity polity : sim.polities()) {
            if (polity.name.equals(name)) {
                return polity;
            }
        }
        throw new AssertionError("基线里该有王国 " + name);
    }
}
