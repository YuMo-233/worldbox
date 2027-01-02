package com.yumo233.worldbox.gametest;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.sim.Army;
import com.yumo233.worldbox.sim.Battle;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.CityPolicy;
import com.yumo233.worldbox.sim.Polity;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimEvent;
import com.yumo233.worldbox.sim.SimEventKind;
import com.yumo233.worldbox.sim.SimHost;
import com.yumo233.worldbox.sim.Stance;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;

/**
 * Item 402 玩法第四阶段：隘口攻防、都城陷落级联、三档难度、国策人格。
 *
 * <p>每条用例都跑在独立 detached 沙盘里，种子 / 天数 / 坐标固定，
 * 断言里的损失、幸福、开战日、分城日全是字面量，不拿 SimRules 常量自证。</p>
 */
@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public class Phase4DepthGameTest {

    private static final Logger LOGGER = LoggerFactory.getLogger("worldbox-gametest");
    private static final long SEED = 20261206L;
    private static final int SIZE = 256;

    // ------------------------------------------------------------ 隘口

    /** 隘口守关：同样的 100 兵攻城，平地守军损 18，隘口只损 13（守备 +50%）。 */
    @GameTest(template = "empty", timeoutTicks = 600, batch = "g402a")
    public static void pass_defense_cuts_defender_losses(GameTestHelper helper) {
        Battle open = fightAcrossPass(false);
        Battle pass = fightAcrossPass(true);
        check(!open.cityCaptured(), "平地 100 兵不该破 1000 人城");
        check(open.attackerLosses() == 100, "平地攻方应全灭 100，实际 " + open.attackerLosses());
        check(open.defenderLosses() == 18, "平地守方损失应钉在 18，实际 " + open.defenderLosses());
        check(!pass.cityCaptured(), "隘口 100 兵也不该破城");
        check(pass.attackerLosses() == 100, "隘口攻方应全灭 100，实际 " + pass.attackerLosses());
        check(pass.defenderLosses() == 13, "隘口守方损失应降到 13，实际 " + pass.defenderLosses());
        done(helper, "pass_defense_cuts_defender_losses");
    }

    private static Battle fightAcrossPass(boolean pass) {
        SimControl sim = pass
                ? SimHost.detachedSandbox(SEED, SIZE,
                        (x, z) -> !(z == 100 && (x == 99 || x == 101)))
                : SimHost.detachedSandbox(SEED, SIZE);
        sim.setSettleMinDistance(16);
        int defender = sim.foundPolity("守方", 0xFFFF0000);
        int attacker = sim.foundPolity("攻方", 0xFF0000FF);
        int defenderCity = sim.foundCityForce(defender, 100, 100, 1000, "关城");
        int attackerCity = sim.foundCityForce(attacker, 20, 20, 1000, "攻方城");
        check(sim.city(defenderCity).pass == pass,
                "守城隘口标记应为 " + pass + "，实际 " + sim.city(defenderCity).pass);
        check(!sim.city(attackerCity).pass, "攻方城不该被认成隘口");
        sim.setStance(attacker, defender, Stance.WAR);
        int armyId = sim.spawnArmy(attackerCity, 100);
        Army army = sim.army(armyId);
        army.x = 100;
        army.z = 100;
        army.targetCityId = defenderCity;
        army.marching = true;
        sim.tick();
        List<Battle> battles = sim.drainBattles();
        check(battles.size() == 1, "这一 tick 应只有一场战斗，实际 " + battles.size());
        return battles.get(0);
    }

    // ------------------------------------------------------------ 都城陷落

    /** 都城陷落：剩余每座城 -15 幸福 + 发一条 CAPITAL_FALL；非都城陷落只吃赔款 -10，不发事件。 */
    @GameTest(template = "empty", timeoutTicks = 600, batch = "g402b")
    public static void capital_fall_cascades_happiness_and_event(GameTestHelper helper) {
        checkCapitalCapture(true);
        checkCapitalCapture(false);
        done(helper, "capital_fall_cascades_happiness_and_event");
    }

    private static void checkCapitalCapture(boolean targetCapital) {
        SimControl sim = SimHost.detachedSandbox(SEED, SIZE);
        sim.setSettleMinDistance(16);
        int defender = sim.foundPolity("旧国", 0xFFFF0000);
        int attacker = sim.foundPolity("新国", 0xFF0000FF);
        int capital = sim.foundCityForce(defender, 100, 100, 100, "都城");
        int second = sim.foundCityForce(defender, 140, 100, 100, "陪都");
        int attackerCity = sim.foundCityForce(attacker, 20, 20, 1000, "攻方城");
        check(sim.polity(defender).capitalCityId == capital, "首座城应自动当都城");
        sim.setStance(attacker, defender, Stance.WAR);
        int armyId = sim.spawnArmy(attackerCity, 100);
        Army army = sim.army(armyId);
        int target = targetCapital ? capital : second;
        City targetCity = sim.city(target);
        army.x = targetCity.x;
        army.z = targetCity.z;
        army.targetCityId = target;
        army.marching = true;
        sim.tick();
        List<Battle> battles = sim.drainBattles();
        check(battles.size() == 1, "这一 tick 应只有一场战斗，实际 " + battles.size());
        check(battles.get(0).cityCaptured(), "100 兵打 100 人小城应破城");
        int rest = targetCapital ? second : capital;
        List<SimEvent> falls = new ArrayList<>();
        for (SimEvent event : sim.recentEvents(400)) {
            if (event.kind() == SimEventKind.CAPITAL_FALL) {
                falls.add(event);
            }
        }
        if (targetCapital) {
            check(sim.city(rest).happiness == 25,
                    "都城陷落后陪都幸福应落到 25（50 - 15 级联 - 10 赔款），实际 "
                            + sim.city(rest).happiness);
            check(falls.size() == 1, "都城陷落应发 1 条 CAPITAL_FALL，实际 " + falls.size());
            if (!falls.isEmpty()) {
                Object[] params = falls.get(0).params();
                check(params.length == 3, "CAPITAL_FALL 应带 3 个参数，实际 " + params.length);
                check("都城".equals(params[0]) && "旧国".equals(params[1]) && "新国".equals(params[2]),
                        "CAPITAL_FALL 参数应为 都城/旧国/新国，实际 " + params[0] + "/" + params[1] + "/" + params[2]);
            }
            check(sim.polity(defender).capitalCityId == rest,
                    "旧国都城应迁到陪都 #" + rest + "，实际 #" + sim.polity(defender).capitalCityId);
        } else {
            check(sim.city(rest).happiness == 40,
                    "非都城陷落只吃赔款 -10，都城幸福应是 40，实际 " + sim.city(rest).happiness);
            check(falls.isEmpty(), "非都城陷落不该发 CAPITAL_FALL，实际 " + falls.size());
            check(sim.polity(defender).capitalCityId == capital, "非都城陷落后都城应保持不变");
        }
    }

    // ------------------------------------------------------------ 三档难度：备战 + AI 侵略性

    /** 三档难度：太平 / 争雄 / 乱世 的备战日 5/4/3，且 AI 对同一布局的宣战倾向不同。 */
    @GameTest(template = "empty", timeoutTicks = 600, batch = "g402c")
    public static void difficulty_tiers_shift_prep_and_ai(GameTestHelper helper) {
        checkPrepDays(0, 5);
        checkPrepDays(1, 4);
        checkPrepDays(2, 3);
        check(aiStanceAfterFiveDays(0) == Stance.PEACE,
                "太平档 160 人扣除守军后不该对 100 人城发起备战：" + aiStanceAfterFiveDays(0));
        check(aiStanceAfterFiveDays(1) == Stance.TENSION,
                "争雄档同样布局应进 TENSION：" + aiStanceAfterFiveDays(1));
        check(aiStanceAfterFiveDays(2) == Stance.TENSION,
                "乱世档同样布局应进 TENSION：" + aiStanceAfterFiveDays(2));
        done(helper, "difficulty_tiers_shift_prep_and_ai");
    }

    private static void checkPrepDays(int difficulty, int expectedStartDay) {
        SimControl sim = SimHost.detachedSandbox(SEED, SIZE);
        sim.diplomacy().difficulty = difficulty;
        int a = sim.foundPolity("甲国", 0xFFFF0000);
        int b = sim.foundPolity("乙国", 0xFF0000FF);
        sim.foundCityForce(a, 60, 60, 20, "甲城");
        sim.foundCityForce(b, 180, 60, 20, "乙城");
        sim.polity(a).renown = 100;
        var result = sim.diplomacy().declareWar(sim, a, b);
        check(result.ok(), "难度 " + difficulty + " 下宣战应成功：" + result.message());
        check(sim.diplomacy().warStartDay(a, b) == expectedStartDay,
                "难度 " + difficulty + " 的开战日应为 " + expectedStartDay
                        + "，实际 " + sim.diplomacy().warStartDay(a, b));
        check(sim.diplomacy().countAnnouncementsContaining("第 " + expectedStartDay + " 天）开战") == 1L,
                "公告应写明第 " + expectedStartDay + " 天开战，实际：" + sim.diplomacy().announcements());
    }

    private static Stance aiStanceAfterFiveDays(int difficulty) {
        SimControl sim = SimHost.detachedSandbox(SEED, SIZE);
        sim.diplomacy().difficulty = difficulty;
        int a = sim.foundPolity("甲国", 0xFFFF0000);
        int b = sim.foundPolity("乙国", 0xFF0000FF);
        sim.polity(a).renown = 60;
        sim.polity(b).renown = 60;
        sim.foundCityForce(a, 60, 60, 160, "甲城");
        sim.foundCityForce(b, 80, 60, 100, "乙城");
        sim.setSettleMinDistance(16);
        for (int i = 0; i < 5; i++) {
            sim.tick();
        }
        return sim.stance(a, b);
    }

    // ------------------------------------------------------------ 三档难度：分城冷却

    /** 三档难度：自动分城冷却 200/150/100 天（第 1 天首分后，第 201/151/101 天第二次分城）。 */
    @GameTest(template = "empty", timeoutTicks = 600, batch = "g402d")
    public static void difficulty_tiers_shift_expansion_cooldown(GameTestHelper helper) {
        check(secondExpansionDay(0) == 201, "太平档分城冷却应为 200 天：" + secondExpansionDay(0));
        check(secondExpansionDay(1) == 151, "争雄档分城冷却应为 150 天：" + secondExpansionDay(1));
        check(secondExpansionDay(2) == 101, "乱世档分城冷却应为 100 天：" + secondExpansionDay(2));
        done(helper, "difficulty_tiers_shift_expansion_cooldown");
    }

    private static int secondExpansionDay(int difficulty) {
        SimControl sim = SimHost.detachedSandbox(SEED, SIZE);
        sim.diplomacy().difficulty = difficulty;
        sim.setSettleMinDistance(40);
        int polity = sim.foundPolity("测", 0xFF00FF00);
        int home = sim.foundCityForce(polity, 128, 128, 1000, "母城");
        sim.orderExpand(home);
        sim.tick();
        check(sim.cities().size() == 2, "难度 " + difficulty + " 第 1 天应分出第一座新城，实际 "
                + sim.cities().size() + " 座");
        for (City city : sim.cities()) {
            if (city.id != home) {
                city.policy = CityPolicy.DEFEND;
            }
        }
        sim.orderExpand(home);
        for (int i = 0; i < 260; i++) {
            sim.tick();
            if (sim.cities().size() >= 3) {
                return (int) sim.day();
            }
        }
        check(false, "难度 " + difficulty + " 260 天内没等到第二次分城，实际 " + sim.cities().size() + " 座");
        return -1;
    }

    // ------------------------------------------------------------ 国策人格

    /** 国策人格：霸主 / 守成 / 外交家 的宣战措辞、宣战门槛差异、外交家结盟门槛差异。 */
    @GameTest(template = "empty", timeoutTicks = 600, batch = "g402e")
    public static void doctrine_shapes_ai_and_war_words(GameTestHelper helper) {
        checkWarCry(Polity.DOCTRINE_BENEVOLENT, "📜 甲国 向 乙国 宣战，5 天后（第 5 天）开战");
        checkWarCry(Polity.DOCTRINE_HEGEMON, "📜 【霸主】顺我者昌；甲国 向 乙国 宣战");
        checkWarCry(Polity.DOCTRINE_GUARDIAN, "📜 【守成】守土而已；甲国 向 乙国 宣战");
        checkWarCry(Polity.DOCTRINE_DIPLOMAT, "📜 【外交家】兵者不得已；甲国 向 乙国 宣战");
        check(doctrineStance(170, Polity.DOCTRINE_BENEVOLENT) == Stance.PEACE,
                "仁君 170 人打不动 100 人城，应保持 PEACE");
        check(doctrineStance(170, Polity.DOCTRINE_HEGEMON) == Stance.TENSION,
                "霸主 170 人应敢对 100 人城进 TENSION");
        check(doctrineStance(170, Polity.DOCTRINE_DIPLOMAT) == Stance.ALLIANCE,
                "外交家双方声望 60 就应自动结盟");
        check(doctrineStance(200, Polity.DOCTRINE_BENEVOLENT) == Stance.TENSION,
                "仁君 200 人该打得动 100 人城");
        check(doctrineStance(200, Polity.DOCTRINE_GUARDIAN) == Stance.PEACE,
                "守成 200 人门槛更高，应保持 PEACE");
        done(helper, "doctrine_shapes_ai_and_war_words");
    }

    private static void checkWarCry(String doctrine, String expectedAnnouncement) {
        SimControl sim = SimHost.detachedSandbox(SEED, SIZE);
        int a = sim.foundPolity("甲国", 0xFFFF0000);
        int b = sim.foundPolity("乙国", 0xFF0000FF);
        sim.foundCityForce(a, 60, 60, 20, "甲城");
        sim.foundCityForce(b, 180, 60, 20, "乙城");
        sim.polity(a).renown = 100;
        sim.polity(b).renown = 100;
        sim.polity(a).doctrine = doctrine;
        var result = sim.diplomacy().declareWar(sim, a, b);
        check(result.ok(), "国策 " + doctrine + " 下宣战应成功：" + result.message());
        check(sim.diplomacy().countAnnouncementsContaining(expectedAnnouncement) == 1L,
                "国策 " + doctrine + " 的宣战公告不对，期望含【" + expectedAnnouncement
                        + "】，实际：" + sim.diplomacy().announcements());
    }

    private static Stance doctrineStance(int attackerPop, String doctrine) {
        SimControl sim = SimHost.detachedSandbox(SEED, SIZE);
        int a = sim.foundPolity("甲国", 0xFFFF0000);
        int b = sim.foundPolity("乙国", 0xFF0000FF);
        sim.polity(a).doctrine = doctrine;
        sim.polity(b).doctrine = doctrine;
        sim.polity(a).renown = 60;
        sim.polity(b).renown = 60;
        sim.foundCityForce(a, 60, 60, attackerPop, "甲城");
        sim.foundCityForce(b, 80, 60, 100, "乙城");
        sim.setSettleMinDistance(16);
        for (int i = 0; i < 5; i++) {
            sim.tick();
        }
        return sim.stance(a, b);
    }

    // ------------------------------------------------------------ 工具

    private static void check(boolean ok, String message) {
        if (!ok) {
            throw new AssertionError(message);
        }
    }

    private static void done(GameTestHelper helper, String name) {
        helper.succeed();
        LOGGER.info("[worldbox-gametest] PASS {}", name);
    }
}

