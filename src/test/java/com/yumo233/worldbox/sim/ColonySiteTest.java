package com.yumo233.worldbox.sim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.yumo233.worldbox.net.SimStateRecord;
import org.junit.jupiter.api.Test;

/**
 * 殖民落点（item 210，A 落点式）的单元测试：落点合法就长在落点、非法就退回自动选点、
 * 用掉之后清空、存档往返不丢。
 *
 * <p>全部是定死 seed + 定死坐标的断言：改判据或改顺序都会红。</p>
 */
class ColonySiteTest {

    private static final long SEED = 20261206L;
    private static final int SIZE = 256;

    /**
     * 母城位置：人口 200 → 3 级城（疆域 90），分城搜索半径 = 90 × 3 = 270。
     * （3 级的下限正好是 200，写 199 就掉回 2 级、半径变 180 —— 落点用例别踩这个边界。）
     */
    private static final int HOME_X = 128;
    private static final int HOME_Z = 128;
    private static final int HOME_POPULATION = 200;
    private static final int MIN_DISTANCE = 60;

    /** 合法落点：距母城 80 格（≥ 间距 60）、在 180 格半径内、地形可建。 */
    private static final int SITE_X = 208;
    private static final int SITE_Z = 128;

    // ---------------------------------------------------------------- 合法落点

    @Test
    void colony_target_founds_the_city_exactly_there() {
        SandboxSim sim = oneCityWorld(SIZE, SimTerrain.allLand());
        int polity = firstPolity(sim);
        int home = homeCity(sim);
        sim.orderExpand(home);

        sim.setColonyTarget(polity, SITE_X, SITE_Z);
        assertNotNull(sim.colonyTarget(), "落点应该记下来了");
        assertEquals(polity, sim.colonyTarget().polityId());

        sim.tick();

        assertEquals(2, sim.cities().size(), "落点合法时应当照常分出一座新城");
        City founded = cityAt(sim, SITE_X, SITE_Z);
        assertNotNull(founded, "新城必须正好长在玩家指定的落点上，实际城：" + describeAll(sim));
        assertEquals(polity, founded.polityId, "新城归属母城所在王国");
        assertEquals(SandboxSim.ColonyChoice.COLONY, sim.lastExpansionChoice(), "上次分城的来源应记为「按落点」");
        assertEquals("", sim.lastColonyReject(), "合法落点不该留拒绝原因");
        assertNull(sim.colonyTarget(), "落点是一次性的，用掉后必须清空");
    }

    @Test
    void later_expansion_after_target_used_goes_back_to_auto() {
        SandboxSim sim = oneCityWorld(SIZE, SimTerrain.allLand());
        int polity = firstPolity(sim);
        int home = homeCity(sim);

        sim.orderExpand(home);
        sim.setColonyTarget(polity, SITE_X, SITE_Z);
        sim.tick();
        assertNotNull(cityAt(sim, SITE_X, SITE_Z), "第一次分城应当落在落点上");
        assertNull(sim.colonyTarget(), "落点用掉即清空");

        // 冷却期内不再分城；把冷却推过去，下一次分城必须回到自动选点
        int before = sim.cities().size();
        sim.orderExpand(home);
        for (int i = 0; i < SimRules.EXPAND_COOLDOWN_DAYS + 2; i++) {
            sim.tick();
        }
        assertTrue(sim.cities().size() > before, "落点清空之后自动分城照旧要能继续");
        assertEquals(SandboxSim.ColonyChoice.AUTO, sim.lastExpansionChoice(), "没有落点时来源应记为「自动」");
    }

    // ---------------------------------------------------------------- 非法落点 → 退回自动

    @Test
    void illegal_target_too_close_falls_back_to_auto() {
        SandboxSim sim = oneCityWorld(SIZE, SimTerrain.allLand());
        int polity = firstPolity(sim);
        int home = homeCity(sim);
        sim.orderExpand(home);

        // 距母城只有 10 格 < 间距 60：落点非法
        int badX = HOME_X + 10;
        sim.setColonyTarget(polity, badX, HOME_Z);
        sim.tick();

        assertEquals(2, sim.cities().size(), "落点非法也不许卡住分城，自动选点该照样分出一座");
        assertNull(cityAt(sim, badX, HOME_Z), "城不该建在被拒绝的落点上");
        assertEquals(SandboxSim.ColonyChoice.AUTO, sim.lastExpansionChoice(), "退回自动选点时来源应记为「自动」");
        assertTrue(sim.lastColonyReject().contains("太近"),
                "拒绝原因应写清「太近」，实际：" + sim.lastColonyReject());
        assertEquals(1L, sim.lastColonyRejectDay(), "拒绝发生在第 1 天");
        assertNotNull(sim.colonyTarget(), "被拒的落点不算用掉，仍留着等下次机会");
    }

    @Test
    void illegal_target_on_water_falls_back_to_auto() {
        // 除了 (SITE_X, SITE_Z) 是水，别处都是陆地：落点被地形挡下，自动选点仍找得到地方。
        SandboxSim sim = oneCityWorld(SIZE, (x, z) -> !(x == SITE_X && z == SITE_Z));
        int polity = firstPolity(sim);
        int home = homeCity(sim);
        sim.orderExpand(home);

        sim.setColonyTarget(polity, SITE_X, SITE_Z);
        sim.tick();

        assertEquals(2, sim.cities().size(), "落点在水里也要照常分城（退回自动选点）");
        assertNull(cityAt(sim, SITE_X, SITE_Z), "水里不能建城");
        assertEquals(SandboxSim.ColonyChoice.AUTO, sim.lastExpansionChoice());
        assertTrue(sim.lastColonyReject().contains("地形不可建城"),
                "拒绝原因应写清地形不可建，实际：" + sim.lastColonyReject());
    }

    @Test
    void target_outside_expansion_radius_falls_back_to_auto() {
        // 512 的盘才放得下「200 格外」这个落点（母城在正中 256,256）。
        // 人口 150 → 2 级城（疆域 60），分城半径 60 × 3 = 180，所以 200 格处去不了。
        SandboxSim sim = oneCityWorld(512, SimTerrain.allLand(), 256, 256, 150);
        int polity = firstPolity(sim);
        int home = homeCity(sim);
        sim.orderExpand(home);

        sim.setColonyTarget(polity, 256 + 200, 256);
        sim.tick();

        assertEquals(2, sim.cities().size(), "落点太远也要照常分城（退回自动选点）");
        assertEquals(SandboxSim.ColonyChoice.AUTO, sim.lastExpansionChoice());
        assertTrue(sim.lastColonyReject().contains("分城半径外"),
                "拒绝原因应写清半径，实际：" + sim.lastColonyReject());
    }

    // ---------------------------------------------------------------- 准入与边界

    @Test
    void target_for_another_polity_is_ignored() {
        SandboxSim sim = oneCityWorld(SIZE, SimTerrain.allLand());
        int mine = firstPolity(sim);
        int other = sim.foundPolity("他", 0xFF0000FF);
        int home = homeCity(sim);
        sim.orderExpand(home);

        // 落点挂在别的王国名下：本国的城分城时不该去那儿
        sim.setColonyTarget(other, SITE_X, SITE_Z);
        sim.tick();

        assertEquals(2, sim.cities().size(), "别的王国的落点不影响本国分城");
        assertNull(cityAt(sim, SITE_X, SITE_Z), "本国的分城不该去别人名下的落点");
        assertEquals(SandboxSim.ColonyChoice.AUTO, sim.lastExpansionChoice());
        assertNotNull(sim.colonyTarget(), "别人的落点还留着");
    }

    @Test
    void set_target_rejects_out_of_board_and_unknown_polity() {
        SandboxSim sim = oneCityWorld(SIZE, SimTerrain.allLand());
        int polity = firstPolity(sim);

        assertThrows(IllegalArgumentException.class, () -> sim.setColonyTarget(polity, -1, 10),
                "落点出界应当报错");
        assertThrows(IllegalArgumentException.class, () -> sim.setColonyTarget(polity, 10, SIZE),
                "落点出界应当报错");
        assertThrows(IllegalArgumentException.class, () -> sim.setColonyTarget(999, 10, 10),
                "王国不存在应当报错");
        assertNull(sim.colonyTarget(), "报错之后不该记下落点");
    }

    @Test
    void clear_target_restores_pure_auto_expansion() {
        SandboxSim sim = oneCityWorld(SIZE, SimTerrain.allLand());
        int polity = firstPolity(sim);
        int home = homeCity(sim);
        sim.setColonyTarget(polity, SITE_X, SITE_Z);
        sim.clearColonyTarget();
        assertNull(sim.colonyTarget());

        sim.orderExpand(home);
        sim.tick();
        assertEquals(2, sim.cities().size(), "清掉落点之后自动分城照旧");
        assertEquals(SandboxSim.ColonyChoice.AUTO, sim.lastExpansionChoice());
        assertNull(cityAt(sim, SITE_X, SITE_Z), "清掉落点就不该再往那儿长");
    }

    @Test
    void fresh_sim_has_no_target_and_no_expansion_history() {
        SandboxSim sim = new SandboxSim(SEED, SIZE);
        assertNull(sim.colonyTarget());
        assertEquals(SandboxSim.ColonyChoice.NONE, sim.lastExpansionChoice());
        assertEquals("", sim.lastColonyReject());
        assertEquals(0L, sim.lastColonyRejectDay());
    }

    // ---------------------------------------------------------------- 存档

    @Test
    void target_survives_save_and_load() {
        SandboxSim sim = oneCityWorld(SIZE, SimTerrain.allLand());
        int polity = firstPolity(sim);
        sim.tick();
        sim.setColonyTarget(polity, SITE_X, SITE_Z);

        SimStateRecord state = sim.currentState();
        // 落点块从 v5 起就在（COLONY_VERSION）；v6 是外交侧加的附庸上缴扣减，跟落点无关
        assertEquals(6, SimStateRecord.DATA_VERSION, "落点块自 v5 起就在，当前存档格式是第 6 版");
        assertEquals(SimStateRecord.COLONY_VERSION, 5, "落点块本身的版本门槛不许动");
        assertEquals(polity, state.colonyPolityId, "落点归属王国要进存档");
        assertEquals(SITE_X, state.colonyX);
        assertEquals(SITE_Z, state.colonyZ);
        assertEquals(1L, state.colonySetDay, "设定日要进存档");

        SandboxSim revived = new SandboxSim(SEED, SIZE);
        revived.restoreState(SimStateRecord.decode(state.encode()));
        assertNotNull(revived.colonyTarget(), "读档之后落点必须在");
        assertEquals(SITE_X, revived.colonyTarget().x());
        assertEquals(SITE_Z, revived.colonyTarget().z());
        assertEquals(polity, revived.colonyTarget().polityId());
    }

    @Test
    void old_save_without_colony_block_restores_as_no_target() {
        SandboxSim sim = oneCityWorld(SIZE, SimTerrain.allLand());
        int polity = firstPolity(sim);
        sim.setColonyTarget(polity, SITE_X, SITE_Z);

        // 伪装成 v4 老档：编码时不会写落点块
        SimStateRecord v4 = sim.currentState();
        v4.dataVersion = 4;
        SimStateRecord back = SimStateRecord.decode(v4.encode());
        assertEquals(4, back.dataVersion, "v4 老档必须还能读");
        assertEquals(0, back.colonyPolityId, "v4 老档没有落点块，读出来是「没有落点」");

        SandboxSim restored = new SandboxSim(SEED, SIZE);
        restored.restoreState(back);
        assertNull(restored.colonyTarget(), "老档读进来应当维持自动选点");
        assertEquals(SandboxSim.ColonyChoice.NONE, restored.lastExpansionChoice(), "诊断读数不落在存档里");
    }

    @Test
    void reset_clears_target() {
        SandboxSim sim = oneCityWorld(SIZE, SimTerrain.allLand());
        int polity = firstPolity(sim);
        int home = homeCity(sim);
        sim.orderExpand(home);
        sim.setColonyTarget(polity, SITE_X, SITE_Z);
        sim.tick();
        assertNotNull(cityAt(sim, SITE_X, SITE_Z));

        sim.resetToEmpty();
        assertNull(sim.colonyTarget());
        assertEquals(SandboxSim.ColonyChoice.NONE, sim.lastExpansionChoice(), "诊断读数也要复位");
        assertEquals("", sim.lastColonyReject());
    }

    // ---------------------------------------------------------------- 工具

    /** 一个王国 + 一座母城（人口 200、间距 60），分城令还没下。 */
    private static SandboxSim oneCityWorld(int size, SimTerrain terrain) {
        return oneCityWorld(size, terrain, HOME_X, HOME_Z, HOME_POPULATION);
    }

    private static SandboxSim oneCityWorld(int size, SimTerrain terrain, int homeX, int homeZ) {
        return oneCityWorld(size, terrain, homeX, homeZ, HOME_POPULATION);
    }

    private static SandboxSim oneCityWorld(int size, SimTerrain terrain, int homeX, int homeZ, int population) {
        SandboxSim sim = new SandboxSim(SEED, size, terrain);
        int polity = sim.foundPolity("测", 0xFF00FF00);
        sim.foundCityForce(polity, homeX, homeZ, population, "母城");
        sim.setSettleMinDistance(MIN_DISTANCE);
        return sim;
    }

    private static int firstPolity(SandboxSim sim) {
        return sim.polities().iterator().next().id;
    }

    private static int homeCity(SandboxSim sim) {
        return sim.cities().iterator().next().id;
    }

    private static City cityAt(SandboxSim sim, int x, int z) {
        for (City city : sim.cities()) {
            if (city.x == x && city.z == z) {
                return city;
            }
        }
        return null;
    }

    private static String describeAll(SandboxSim sim) {
        StringBuilder text = new StringBuilder();
        for (City city : sim.cities()) {
            text.append('[').append(city.describe()).append(']');
        }
        return text.toString();
    }
}
