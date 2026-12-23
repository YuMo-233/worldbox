package com.yumo233.worldbox.sim;

import com.yumo233.worldbox.sim.internal.SandboxSim;
import java.util.List;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Item 538 政令级四件套的纯数据测试：改名三件套 + 弃城。
 *
 * <p>全部不碰 Minecraft —— 直接 {@code new SandboxSim(seed, 256)} 跑，跟 {@link CityPolicyTest} 一个姿势。</p>
 */
class CityEdictsTest {

    private static final int SIZE = 256;
    private static final int COLOR = 0xFF00FF00;

    /** 一个有两座城、有玩家的王国，四件套都拿它开局。 */
    private static SandboxSim twoCitySim(long seed) {
        SandboxSim sim = new SandboxSim(seed, SIZE);
        int polity = sim.foundPolity("郁酱国", COLOR);
        sim.foundCityForce(polity, 60, 60, 120, "甲城");
        sim.foundCityForce(polity, 160, 60, 120, "乙城");
        return sim;
    }

    private static int polityOf(SandboxSim sim) {
        return sim.polities().iterator().next().id;
    }

    private static int cityIdNamed(SandboxSim sim, String name) {
        for (City city : sim.cities()) {
            if (name.equals(city.name)) {
                return city.id;
            }
        }
        return 0;
    }

    // ---------------------------------------------------------------- 改名三件套

    @Test
    void rename_city_changes_the_name_everyone_reads() {
        SandboxSim sim = twoCitySim(538001L);
        int polity = polityOf(sim);
        int city = cityIdNamed(sim, "甲城");

        assertTrue(sim.renameCity(polity, city, "郁酱城").ok(), "自己的城改名必须成");
        assertEquals("郁酱城", sim.city(city).name, "城名要真的换掉");
        assertEquals(SimEventKind.CITY_RENAMED, lastKind(sim), "要记一条改名事件（史官 / 事件日志用）");
        assertTrue(sim.diplomacy().announcements().stream().anyMatch(s -> s.contains("郁酱城")),
                "改名要往公告里写一句，玩家当场看得见");
    }

    @Test
    void rename_polity_changes_the_country_name() {
        SandboxSim sim = twoCitySim(538002L);
        int polity = polityOf(sim);

        assertTrue(sim.renamePolity(polity, "郁酱王朝").ok(), "改国号必须成");
        assertEquals("郁酱王朝", sim.polity(polity).name, "国号要真的换掉");
        assertEquals(SimEventKind.POLITY_RENAMED, lastKind(sim), "要记一条改国号事件");
    }

    @Test
    void set_capital_moves_the_capital_to_the_new_city() {
        SandboxSim sim = twoCitySim(538003L);
        int polity = polityOf(sim);
        int a = cityIdNamed(sim, "甲城");
        int b = cityIdNamed(sim, "乙城");
        sim.setCapital(polity, a);
        assertEquals(a, sim.polity(polity).capitalCityId);

        assertTrue(sim.setCapital(polity, b).ok(), "迁都到自己的另一座城必须成");
        assertEquals(b, sim.polity(polity).capitalCityId, "迁都之后都城就得是新那座城");
        assertEquals(SimEventKind.CAPITAL_MOVED, lastKind(sim), "要记一条迁都事件");
        assertFalse(sim.setCapital(polity, b).ok(), "都城本来就在那座城，再迁一次要说清楚");
    }

    @Test
    void capital_moves_are_only_for_our_own_cities() {
        SandboxSim sim = twoCitySim(538004L);
        int polity = polityOf(sim);
        int other = sim.foundPolity("别人国", 0xFFFF5555);
        int enemyCity = sim.foundCityForce(other, 120, 180, 100, "敌城");

        SimControl.MailResult result = sim.setCapital(polity, enemyCity);
        assertFalse(result.ok(), "迁都到别人的城必须被拒");
        assertTrue(result.message().contains("不是你的城"), "拒绝要说明原因，不能闷着：" + result.message());
        assertEquals(polityOf(sim), polity, "王国还是那个王国");
    }

    // ---------------------------------------------------------------- 弃城

    @Test
    void abandon_city_removes_the_city_and_every_reference_to_it() {
        SandboxSim sim = twoCitySim(538005L);
        int polity = polityOf(sim);
        int a = cityIdNamed(sim, "甲城");
        int b = cityIdNamed(sim, "乙城");
        sim.setCapital(polity, a);
        int army = sim.spawnArmy(a, 50);
        int beforeCities = sim.cities().size();

        assertTrue(sim.abandonCity(polity, a).ok(), "两座城里弃一座必须成");
        assertNull(sim.city(a), "城要从城表里消失");
        assertEquals(beforeCities - 1, sim.cities().size(), "城数要少一座");
        assertEquals(1, sim.polity(polity).cityIds.size(), "王国名下的城清单要跟着清");
        assertEquals(b, sim.polity(polity).capitalCityId, "都城原来在那座城上，得挪到剩下那座");
        assertEquals(SimEventKind.CITY_ABANDONED, lastKind(sim), "要记一条弃城事件");
        assertNull(sim.army(army), "从这座城派出去的军队要随城解散，不留悬空引用");
        assertTrue(sim.residentsOf(a).isEmpty(), "这座城的居民名册也要一起清掉");
    }

    @Test
    void abandoning_the_last_city_is_refused() {
        SandboxSim sim = new SandboxSim(538006L, SIZE);
        int polity = sim.foundPolity("只剩一座", COLOR);
        int only = sim.foundCityForce(polity, 80, 80, 100, "孤城");

        SimControl.MailResult result = sim.abandonCity(polity, only);
        assertFalse(result.ok(), "最后一座城弃掉等于灭国，必须拒");
        assertTrue(result.message().contains("仅剩"), "拒绝要说清楚是只剩一座了：" + result.message());
        assertNotNull(sim.city(only), "城必须还在");
    }

    @Test
    void other_polity_cities_cannot_be_abandoned_or_renamed() {
        SandboxSim sim = twoCitySim(538007L);
        int polity = polityOf(sim);
        int other = sim.foundPolity("别人国", 0xFF5555FF);
        int enemyCity = sim.foundCityForce(other, 120, 180, 100, "敌城");

        assertFalse(sim.renameCity(polity, enemyCity, "抢来的城").ok(), "别人的城改不了名");
        assertFalse(sim.abandonCity(polity, enemyCity).ok(), "别人的城弃不了");
        assertEquals("敌城", sim.city(enemyCity).name, "别人的城名不许被动过");
        assertNotNull(sim.city(enemyCity), "别人的城不许被弃掉");
    }

    // ---------------------------------------------------------------- 非法名字

    @Test
    void illegal_names_are_rejected_with_a_reason() {
        SandboxSim sim = twoCitySim(538008L);
        int polity = polityOf(sim);
        int city = cityIdNamed(sim, "甲城");

        assertFalse(sim.renameCity(polity, city, "").ok(), "空城名要拒");
        assertFalse(sim.renameCity(polity, city, "   ").ok(), "只有空白的城名要拒");
        assertFalse(sim.renameCity(polity, city, "郁".repeat(17)).ok(), "超过 16 字的城名要拒");
        assertTrue(sim.renameCity(polity, city, "郁".repeat(16)).ok(), "正好 16 字要收");
        assertFalse(sim.renameCity(polity, city, "郁酱\u0007城").ok(), "带控制字符的城名要拒");
        assertEquals("郁" + "郁".repeat(15), sim.city(city).name, "被拒的那几次都不许把名字改坏");

        assertFalse(sim.renamePolity(polity, "").ok(), "空国号要拒");
        assertFalse(sim.renamePolity(polity, "郁".repeat(17)).ok(), "超过 16 字的国号要拒");
        assertFalse(sim.renamePolity(polity, "郁酱\u0007国").ok(), "带控制字符的国号要拒");
        assertEquals("郁酱国", sim.polity(polity).name, "被拒的那几次不许把国号改坏");
    }

    // ---------------------------------------------------------------- 存档兼容

    @Test
    void renamed_names_and_moved_capital_survive_save_and_restore() {
        SandboxSim sim = twoCitySim(538009L);
        int polity = polityOf(sim);
        int city = cityIdNamed(sim, "甲城");
        int other = cityIdNamed(sim, "乙城");
        sim.renameCity(polity, city, "郁酱城");
        sim.renamePolity(polity, "郁酱王朝");
        sim.setCapital(polity, other);

        SimStateRecord back = SimStateRecord.decode(sim.currentState().encode());
        SandboxSim revived = new SandboxSim(538009L, SIZE);
        revived.restoreState(back);
        assertEquals("郁酱王朝", revived.polity(polity).name, "国号存回来要原样");
        assertEquals("郁酱城", revived.city(city).name, "城名存回来要原样");
        assertEquals(other, revived.polity(polity).capitalCityId, "迁都存回来要原样");
    }

    @Test
    void old_save_without_any_of_these_still_loads() {
        // 没改过名的老档：四件套一个都不用，读档路径不许因此变严。
        SandboxSim sim = new SandboxSim(538010L, SIZE);
        int polity = sim.foundPolity("老档国", COLOR);
        sim.foundCityForce(polity, 70, 70, 100, "老甲城");
        SimStateRecord back = SimStateRecord.decode(sim.currentState().encode());
        SandboxSim revived = new SandboxSim(538010L, SIZE);
        revived.restoreState(back);
        assertEquals("老档国", revived.polity(polity).name);
        assertEquals("老甲城", revived.city(cityIdNamed(sim, "老甲城")).name);
    }

    // ---------------------------------------------------------------- 小工具

    private static SimEventKind lastKind(SandboxSim sim) {
        List<SimEvent> events = sim.recentEvents(8);
        assertTrue(!events.isEmpty(), "改名 / 迁都 / 弃城都要往事件日志里写一条");
        return events.get(events.size() - 1).kind();
    }
}