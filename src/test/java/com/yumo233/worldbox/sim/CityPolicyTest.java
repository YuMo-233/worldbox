package com.yumo233.worldbox.sim;

import com.yumo233.worldbox.sim.internal.SandboxSim;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;


/**
 * 城策（G140 批）的纯数据测试：枚举词表、系数表、三处生效点、存档兼容。
 *
 * <p>全部不碰 Minecraft —— 直接 {@code new SandboxSim(seed, 256)} 跑，跟 {@link SandboxSimTest} 一个姿势。</p>
 */
class CityPolicyTest {

    private static final int SIZE = 256;

    // ---------------------------------------------------------------- 词表

    @Test
    void policy_ids_are_three_english_words() {
        assertEquals("muster", CityPolicy.MUSTER.id());
        assertEquals("expand", CityPolicy.EXPAND.id());
        assertEquals("defend", CityPolicy.DEFEND.id());
        assertEquals(CityPolicy.EXPAND, CityPolicy.DEFAULT, "默认档必须是扩张（等于改造前的行为）");
        assertEquals("muster / expand / defend", CityPolicy.idList());
    }

    @Test
    void from_id_accepts_case_and_spaces() {
        assertEquals(CityPolicy.MUSTER, CityPolicy.fromId("muster"));
        assertEquals(CityPolicy.MUSTER, CityPolicy.fromId("  MUSTER "));
        assertEquals(CityPolicy.DEFEND, CityPolicy.fromId("Defend"));
        assertEquals(CityPolicy.EXPAND, CityPolicy.fromId("expand"));
    }

    @Test
    void unknown_policy_id_returns_null() {
        assertNull(CityPolicy.fromId("征兵"), "中文名不是合法词，只认三个英文 id");
        assertNull(CityPolicy.fromId(""));
        assertNull(CityPolicy.fromId(null));
        assertEquals(CityPolicy.EXPAND, CityPolicy.fromIdOrDefault("天知道"));
        assertEquals(CityPolicy.EXPAND, CityPolicy.fromIdOrDefault(null));
    }

    @Test
    void display_names_are_chinese() {
        assertEquals("征兵", CityPolicy.MUSTER.displayName());
        assertEquals("扩张", CityPolicy.EXPAND.displayName());
        assertEquals("守城", CityPolicy.DEFEND.displayName());
    }

    // ---------------------------------------------------------------- 系数表

    @Test
    void expand_multipliers_are_all_one() {
        assertEquals(1.0d, SimRules.garrisonMultiplier(CityPolicy.EXPAND));
        assertEquals(1.0d, SimRules.foodConsumptionMultiplier(CityPolicy.EXPAND));
        assertEquals(1.0d, SimRules.growthMultiplier(CityPolicy.EXPAND));
        assertEquals(1.0d, SimRules.defenseMultiplier(CityPolicy.EXPAND));
    }

    @Test
    void muster_and_defend_multipliers_match_the_table() {
        assertEquals(1.5d, SimRules.garrisonMultiplier(CityPolicy.MUSTER));
        assertEquals(1.10d, SimRules.foodConsumptionMultiplier(CityPolicy.MUSTER));
        assertEquals(0.90d, SimRules.growthMultiplier(CityPolicy.MUSTER));
        assertEquals(1.0d, SimRules.defenseMultiplier(CityPolicy.MUSTER));

        assertEquals(1.2d, SimRules.garrisonMultiplier(CityPolicy.DEFEND));
        assertEquals(0.95d, SimRules.foodConsumptionMultiplier(CityPolicy.DEFEND));
        assertEquals(0.95d, SimRules.growthMultiplier(CityPolicy.DEFEND));
        assertEquals(1.15d, SimRules.defenseMultiplier(CityPolicy.DEFEND));
    }

    @Test
    void null_policy_behaves_exactly_like_expand() {
        assertEquals(1.0d, SimRules.garrisonMultiplier(null));
        assertEquals(1.0d, SimRules.foodConsumptionMultiplier(null));
        assertEquals(1.0d, SimRules.growthMultiplier(null));
        assertEquals(1.0d, SimRules.defenseMultiplier(null));
        assertEquals(SimRules.garrisonForPopulation(65), SimRules.garrisonForPopulation(65, null));
        assertTrue(SimRules.allowsAutoExpand(null));
        assertTrue(SimRules.allowsAutoAttack(null));
        assertEquals(SimRules.EXPAND_COOLDOWN_DAYS, SimRules.expandCooldownDays(null));
    }

    @Test
    void garrison_scales_with_policy_but_keeps_default_bit_identical() {
        // 默认档走的是原来的整数除，一位不差
        assertEquals(10, SimRules.garrisonForPopulation(100, CityPolicy.EXPAND));
        assertEquals(6, SimRules.garrisonForPopulation(65, CityPolicy.EXPAND));
        assertEquals(SimRules.garrisonForPopulation(65), SimRules.garrisonForPopulation(65, CityPolicy.EXPAND));
        // 另外两档就是字面意义的倍数
        assertEquals(15, SimRules.garrisonForPopulation(100, CityPolicy.MUSTER));
        assertEquals(12, SimRules.garrisonForPopulation(100, CityPolicy.DEFEND));
        assertEquals(9, SimRules.garrisonForPopulation(65, CityPolicy.MUSTER));
    }

    @Test
    void policy_gates_auto_expand_and_auto_attack() {
        assertTrue(SimRules.allowsAutoExpand(CityPolicy.EXPAND));
        assertTrue(SimRules.allowsAutoExpand(CityPolicy.MUSTER));
        assertFalse(SimRules.allowsAutoExpand(CityPolicy.DEFEND), "守城档不许自动分城");

        assertTrue(SimRules.allowsAutoAttack(CityPolicy.EXPAND));
        assertTrue(SimRules.allowsAutoAttack(CityPolicy.MUSTER));
        assertFalse(SimRules.allowsAutoAttack(CityPolicy.DEFEND), "守城档不许 AI 自动出兵");

        assertEquals(SimRules.EXPAND_COOLDOWN_DAYS * 2, SimRules.expandCooldownDays(CityPolicy.MUSTER));
        assertEquals(SimRules.EXPAND_COOLDOWN_DAYS, SimRules.expandCooldownDays(CityPolicy.EXPAND));
        assertEquals(SimRules.EXPAND_COOLDOWN_DAYS, SimRules.expandCooldownDays(CityPolicy.DEFEND));
    }

    // ---------------------------------------------------------------- 三处生效点

    @Test
    void new_cities_start_on_expand() {
        SandboxSim sim = new SandboxSim(11L, SIZE);
        int polity = sim.foundPolity("测", 0xFF00FF00);
        int cityId = sim.foundCityForce(polity, 100, 100, 120, "甲城");
        assertEquals(CityPolicy.EXPAND, sim.city(cityId).policy);
        assertTrue(sim.city(cityId).describe().contains("策扩张"), "城列表那一行要带上城策");
    }

    @Test
    void muster_raises_garrison_and_defend_also_lifts_it_a_bit() {
        SandboxSim sim = new SandboxSim(12L, SIZE);
        int polity = sim.foundPolity("测", 0xFF00FF00);
        int muster = sim.foundCityForce(polity, 60, 60, 100, "征兵城");
        int expand = sim.foundCityForce(polity, 140, 60, 100, "扩张城");
        int defend = sim.foundCityForce(polity, 60, 140, 100, "守城城");

        sim.setCityPolicy(muster, CityPolicy.MUSTER);
        sim.setCityPolicy(defend, CityPolicy.DEFEND);

        assertEquals(10, sim.city(expand).troops, "扩张档驻军 = 人口 / 10");
        assertEquals(15, sim.city(muster).troops, "征兵档驻军 = 10 × 1.5");
        assertEquals(12, sim.city(defend).troops, "守城档驻军 = 10 × 1.2");

        // 走一天，每日重算也不能把政策抹掉
        sim.tick();
        assertTrue(sim.city(muster).troops > sim.city(expand).troops, "征兵城驻军必须多于扩张城");
        assertTrue(sim.city(defend).troops > sim.city(expand).troops, "守城城驻军也要多一点");
        assertEquals(CityPolicy.MUSTER, sim.city(muster).policy);
    }

    @Test
    void defend_city_never_auto_expands_even_when_ordered() {
        // 同一 seed、同一坐标，一个守城一个扩张，都下分城令：扩张会长，守城一座不加。
        SandboxSim defendSim = new SandboxSim(20261206L, SIZE);
        SandboxSim expandSim = new SandboxSim(20261206L, SIZE);

        int p1 = defendSim.foundPolity("守", 0xFFFF5555);
        int c1 = defendSim.foundCityForce(p1, 128, 128, 200, "守城");
        defendSim.setSettleMinDistance(60);
        defendSim.setCityPolicy(c1, CityPolicy.DEFEND);
        defendSim.orderExpand(c1);

        int p2 = expandSim.foundPolity("扩", 0xFFFF5555);
        int c2 = expandSim.foundCityForce(p2, 128, 128, 200, "扩城");
        expandSim.setSettleMinDistance(60);
        expandSim.orderExpand(c2);

        for (int i = 0; i < 6; i++) {
            defendSim.tick();
            expandSim.tick();
        }

        assertEquals(1, defendSim.cities().size(), "守城档永远不许自动分城");
        assertTrue(expandSim.cities().size() > 1, "扩张档同条件下的分城令必须照样生效（对照）");
    }

    @Test
    void defend_city_is_not_an_ai_attack_source() {
        // 同一套局面、同一 seed：唯一的一座城挂守城 → 一声不出；挂扩张 → 照常出兵。
        // （要跑 3 天：tick 里的王国兵力汇总排在 AI 出兵之后，第一天的总数还是旧值。）
        assertEquals(0, singleCityAiAttack(CityPolicy.DEFEND), "守城档的城市不该出兵");
        assertTrue(singleCityAiAttack(CityPolicy.EXPAND) > 0, "扩张档同条件下应当出兵（对照）");
    }

    /** 建一座城的 AI 王国跟另一国开战，跑 3 天，返回这座城最后还派在外的军队数。 */
    private static int singleCityAiAttack(CityPolicy policy) {
        SandboxSim sim = new SandboxSim(20261207L, SIZE);
        int red = sim.foundPolity("赤", 0xFFFF5555);
        int blue = sim.foundPolity("蓝", 0xFF5555FF);
        int home = sim.foundCityForce(red, 60, 60, 300, "城");
        sim.foundCityForce(blue, 200, 100, 60, "敌城");
        sim.setCityPolicy(home, policy);
        sim.setStance(red, blue, Stance.WAR);
        for (int i = 1; i <= 3; i++) {
            sim.tick();
        }
        int sent = 0;
        for (Army army : sim.armies()) {
            if (army.homeCityId == home) {
                sent++;
            }
        }
        return sent;
    }

    @Test
    void defend_policy_holds_the_city_that_expand_loses() {
        // 同一支攻击部队抵达同一座城，比较驻军与防御倍率的综合效果。
        assertTrue(cityFalls(CityPolicy.EXPAND), "扩张档同一场仗应当城破（对照）");
        assertFalse(cityFalls(CityPolicy.DEFEND), "守城档应当守住");
    }

    /** 让红国一支大军去打蓝国的千人大城，前 40 天里第一场仗是不是把城打下来了。 */
    private static boolean cityFalls(CityPolicy policy) {
        SandboxSim sim = new SandboxSim(20261208L, SIZE);
        int red = sim.foundPolity("赤", 0xFFFF5555);
        int blue = sim.foundPolity("蓝", 0xFF5555FF);
        int attacker = sim.foundCityForce(red, 60, 60, 1000, "攻方城");
        int defender = sim.foundCityForce(blue, 100, 100, 1000, "守城");
        sim.setCityPolicy(defender, policy);
        // 双方都由玩家控制，避免半路交锋被当成攻城。另有独立用例验证守城档不自动出兵。
        sim.bindPlayerPolity("red", red);
        sim.bindPlayerPolity("blue", blue);
        // 第 10 日抵达。计入该格的战斗补正，兵力仍介于两档城策的有效防御之间。
        sim.city(attacker).troops = 150;
        sim.setStance(red, blue, Stance.WAR);
        sim.orderAttack(attacker, defender);
        for (int i = 0; i < 40; i++) {
            sim.tick();
            for (Battle battle : sim.drainBattles()) {
                if (battle.defenderPolityId() == blue && battle.x() == 100 && battle.z() == 100) {
                    return battle.cityCaptured();
                }
            }
        }
        throw new AssertionError("未发生城址攻防战，无法比较城策");
    }

    // ---------------------------------------------------------------- 存档

    @Test
    void policy_survives_current_state_and_restore() {
        SandboxSim sim = new SandboxSim(13L, SIZE);
        int polity = sim.foundPolity("测", 0xFF00FF00);
        int city = sim.foundCityForce(polity, 100, 100, 120, "甲城");
        sim.setCityPolicy(city, CityPolicy.MUSTER);

        SimStateRecord state = sim.currentState();
        assertEquals(SimStateRecord.SANDBOX_VERSION, state.dataVersion);
        assertEquals("muster", state.cities.get(0).policyId(), "存出去的政策词要是 muster");

        SimStateRecord back = SimStateRecord.decode(state.encode());
        SandboxSim revived = new SandboxSim(13L, SIZE);
        revived.restoreState(back);
        assertEquals(CityPolicy.MUSTER, revived.city(city).policy, "读回来政策必须原样");
        assertEquals(18, revived.city(city).troops, "读回来的驻军也该是征兵档的数（120 人 → 12 × 1.5）");
    }

    @Test
    void independentDevelopmentFocusSurvivesLoadAndOldSavesDefaultToBalanced() {
        SandboxSim sim = new SandboxSim(13L, SIZE);
        int polity = sim.foundPolity("测", 0xFF00FF00);
        int city = sim.foundCityForce(polity, 100, 100, 120, "甲城");
        sim.setCityPolicy(city, CityPolicy.MUSTER);
        sim.setDevelopmentFocus(city, DevelopmentFocus.RESEARCH);

        SimStateRecord state = sim.currentState();
        SandboxSim revived = new SandboxSim(13L, SIZE);
        revived.restoreState(SimStateRecord.decode(state.encode()));
        assertEquals(DevelopmentFocus.RESEARCH, revived.city(city).developmentFocus);
        assertEquals(CityPolicy.MUSTER, revived.city(city).policy);

        state.dataVersion = 16;
        revived.restoreState(SimStateRecord.decode(state.encode()));
        assertEquals(DevelopmentFocus.BALANCED, revived.city(city).developmentFocus);
        assertEquals(CityPolicy.MUSTER, revived.city(city).policy);
    }

    @Test
    void developmentInvestsSurplusGrainInResearchAndBirths() {
        SandboxSim normal = developmentFixture(DevelopmentFocus.BALANCED);
        SandboxSim research = developmentFixture(DevelopmentFocus.RESEARCH);
        SandboxSim population = developmentFixture(DevelopmentFocus.POPULATION);
        normal.tick();
        research.tick();
        population.tick();

        City base = normal.cities().iterator().next();
        City researching = research.cities().iterator().next();
        City growing = population.cities().iterator().next();
        assertEquals(base.tech + 1, researching.tech);
        assertEquals(base.food - researching.population, researching.food);
        assertEquals(base.population + 1, growing.population);
        assertEquals(base.food - 1, growing.food);
    }

    private static SandboxSim developmentFixture(DevelopmentFocus focus) {
        SandboxSim sim = new SandboxSim(13L, SIZE);
        int polity = sim.foundPolity("测", 0xFF00FF00);
        City city = sim.city(sim.foundCityForce(polity, 100, 100, 100, "甲城"));
        sim.setCityPolicy(city.id, CityPolicy.DEFEND);
        sim.setDevelopmentFocus(city.id, focus);
        double fertility = sim.foodYieldAt(city.x, city.z);
        city.food = city.population * 10;
        city.happiness = SimRules.happinessCapFor(fertility);
        double baseRate = city.population * SimRules.GROWTH_RATE * city.happiness / 100.0d
                * (1.0d - (double) city.population / SimRules.capacityFor(fertility))
                * SimRules.growthMultiplier(city.policy);
        city.growthResidue = 1.0d - 1.125d * baseRate;
        int techInterval = sim.siteResourcesAt(city.x, city.z).techIntervalDays(SimRules.techDaysPerPoint(city.happiness));
        city.foundedDay = 1L - techInterval / 2;
        return sim;
    }

    @Test
    void v2_save_restores_every_city_as_expand() {
        SandboxSim sim = new SandboxSim(14L, SIZE);
        int polity = sim.foundPolity("测", 0xFF00FF00);
        int city = sim.foundCityForce(polity, 100, 100, 120, "甲城");
        sim.setCityPolicy(city, CityPolicy.DEFEND);

        SimStateRecord state = sim.currentState();
        state.dataVersion = 2; // 伪装成外交第一批的老档：城块里不写政策词
        byte[] oldBytes = state.encode();

        SimStateRecord back = SimStateRecord.decode(oldBytes);
        assertEquals(2, back.dataVersion, "v2 存档必须还能读（不能整份作废）");
        assertEquals("expand", back.cities.get(0).policyId(), "v2 老档没有政策字段，一律补 expand");

        SandboxSim restored = new SandboxSim(14L, SIZE);
        restored.restoreState(back);
        assertEquals(CityPolicy.EXPAND, restored.city(city).policy, "v2 老档灌回来每座城都是扩张");
        // 老档里存的驻军原样回来，restore 不改它；挂上扩张档后过一天才按新档重算
        assertEquals(14, restored.city(city).troops, "老档里的驻军数字照旧（120 人 × 1.2 = 14）");
        restored.tick();
        assertEquals(12, restored.city(city).troops, "换成扩张档过一天，重算回 12");
    }

    @Test
    void v1_save_is_still_rejected() {
        SimStateRecord state = new SandboxSim(15L, SIZE).currentState();
        state.dataVersion = 1;
        SimStateRecord.UnsupportedVersionException ex =
                org.junit.jupiter.api.Assertions.assertThrows(SimStateRecord.UnsupportedVersionException.class,
                        () -> SimStateRecord.decode(state.encode()));
        assertTrue(ex.getMessage().contains("1"));
    }

    @Test
    void unknown_city_policy_is_an_illegal_argument_not_a_crash() {
        SandboxSim sim = new SandboxSim(16L, SIZE);
        int polity = sim.foundPolity("测", 0xFF00FF00);
        int city = sim.foundCityForce(polity, 100, 100, 60, "甲城");
        assertNotNull(sim.city(city));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> sim.setCityPolicy(999, CityPolicy.MUSTER));
        assertEquals(CityPolicy.EXPAND, sim.city(city).policy);
    }
}
