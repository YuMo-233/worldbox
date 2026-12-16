package com.yumo233.worldbox.gametest;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.sim.Battle;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimEvent;
import com.yumo233.worldbox.sim.SimEventKind;
import com.yumo233.worldbox.sim.SimRules;
import com.yumo233.worldbox.sim.Stance;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import com.yumo233.worldbox.sim.SimHost;

/**
 * 「能玩」第一批（item 97/99）的 GameTest：G145~G149。
 *
 * <p>全部是纯 sim 用例：直接 {@code SimHost.detachedSandbox}，不碰沙盘世界。
 * 每场仗的攻守双方、坐标、兵力都写死，保证确定性。</p>
 */
@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public class PlayabilityBatch1GameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("worldbox-gametest");

    private static final long SEED = 20261206L;
    private static final int SIZE = 256;
    private static final int DEFENDER_X = 100;
    private static final int DEFENDER_Z = 100;
    private static final int ATTACKER_X = 20;
    private static final int ATTACKER_Z = 20;
    private static final int ATTACKER_POP = 1000;
    private static final int DEFENDER_POP = 200;
    private static final int ATTACKER_STRENGTH = 100;

    // ------------------------------------------------------------ G145

    /** G145：触发一次宣战 + 攻城，日志里能找到 WAR_DECLARED 与 CITY_CAPTURED。 */
    @GameTest(template = "empty", timeoutTicks = 600, batch = "g145")
    public static void event_log_records_war_and_capture(GameTestHelper helper) {
        SimControl sim = warScene();
        sim.tick();
        List<Battle> battles = sim.drainBattles();
        check(battles.size() == 1, "这一 tick 只该发生一场战斗，实际 " + battles.size());
        check(battles.get(0).cityCaptured(), "攻方兵力优势却没打下来：" + battles.get(0));

        boolean warDeclared = false;
        boolean cityCaptured = false;
        SimEvent capturedEvent = null;
        for (SimEvent event : sim.recentEvents(200)) {
            if (event.kind() == SimEventKind.WAR_DECLARED) {
                warDeclared = true;
            }
            if (event.kind() == SimEventKind.CITY_CAPTURED) {
                cityCaptured = true;
                capturedEvent = event;
            }
        }
        check(warDeclared, "日志里没有 WAR_DECLARED：" + sim.recentEvents(200));
        check(cityCaptured, "日志里没有 CITY_CAPTURED：" + sim.recentEvents(200));
        check(capturedEvent != null && capturedEvent.polityId() == ATTACKER
                && capturedEvent.otherPolityId() == DEFENDER,
                "CITY_CAPTURED 的攻守 id 不对：" + capturedEvent);

        done(helper, "event_log_records_war_and_capture");
    }

    // ------------------------------------------------------------ G146

    /** G146：攻城后双方进入 TRUCE，期间再宣战被拒、出兵也被拒。 */
    @GameTest(template = "empty", timeoutTicks = 600, batch = "g146")
    public static void war_truce_blocks_redeclare(GameTestHelper helper) {
        SimControl sim = warScene();
        sim.tick();
        List<Battle> battles = sim.drainBattles();
        check(battles.size() == 1, "这一 tick 只该发生一场战斗，实际 " + battles.size());

        check(sim.stance(ATTACKER, DEFENDER) == Stance.TRUCE,
                "攻城结束后不是 TRUCE：" + sim.stance(ATTACKER, DEFENDER));
        check(sim.isInTruce(ATTACKER, DEFENDER), "isInTruce 应返回 true");
        check(!sim.canDeclareWar(ATTACKER, DEFENDER), "TRUCE 期间 canDeclareWar 不该放行");
        check(!sim.declareWar(ATTACKER, DEFENDER), "TRUCE 期间 declareWar 不该成功");

        boolean orderBlocked = false;
        try {
            sim.orderAttack(ATTACKER_CITY, DEFENDER_CITY_2);
        } catch (IllegalArgumentException expected) {
            orderBlocked = expected.getMessage().contains("停战");
        }
        check(orderBlocked, "TRUCE 期间 orderAttack 没有被拦下");

        var denied = sim.diplomacy().declareWar(sim, ATTACKER, DEFENDER);
        check(!denied.ok(), "外交层 TRUCE 期间宣战居然成功了");
        check(denied.message().contains("停战"), "拒绝原因里没有「停战」：" + denied.message());

        done(helper, "war_truce_blocks_redeclare");
    }

    // ------------------------------------------------------------ G147

    /** G147：跳 10 天以上后 TRUCE 回 PEACE，且可以再宣战。 */
    @GameTest(template = "empty", timeoutTicks = 600, batch = "g147")
    public static void war_truce_expires_to_peace(GameTestHelper helper) {
        SimControl sim = warScene();
        sim.tick();
        List<Battle> battles = sim.drainBattles();
        check(battles.size() == 1, "这一 tick 只该发生一场战斗，实际 " + battles.size());
        check(sim.stance(ATTACKER, DEFENDER) == Stance.TRUCE, "前置条件不成立：没进 TRUCE");

        long truceUntil = sim.diplomacy().truceUntilDay(ATTACKER, DEFENDER);
        check(truceUntil == sim.day() + SimRules.PEACE_COOLDOWN_DAYS,
                "停战结束日不对：" + truceUntil + "，当天 " + sim.day());

        // 冷却结束日当天还拦，过一天才回 PEACE（end day 含当天）
        for (int i = 0; i < SimRules.PEACE_COOLDOWN_DAYS; i++) {
            sim.tick();
        }
        check(sim.stance(ATTACKER, DEFENDER) == Stance.TRUCE, "冷却还没到期就回 PEACE 了");
        sim.tick();
        check(sim.stance(ATTACKER, DEFENDER) == Stance.PEACE,
                "到期后没回 PEACE：" + sim.stance(ATTACKER, DEFENDER));
        check(sim.canDeclareWar(ATTACKER, DEFENDER), "到期后 canDeclareWar 仍然拦着");
        check(sim.declareWar(ATTACKER, DEFENDER), "到期后再宣战失败");
        check(sim.stance(ATTACKER, DEFENDER) == Stance.WAR, "再宣战后不是 WAR");

        done(helper, "war_truce_expires_to_peace");
    }

    // ------------------------------------------------------------ G148

    /** G148：把某政体最后一座城占掉，政体消失、联盟里没有它、无 NPE。 */
    @GameTest(template = "empty", timeoutTicks = 600, batch = "g148")
    public static void polity_destroyed_removes_entity_and_alliance(GameTestHelper helper) {
        SimControl sim = SimHost.detachedSandbox(SEED, SIZE);
        sim.setSettleMinDistance(16);
        int attacker = sim.foundPolity("攻方", 0xFFFF0000);
        int victim = sim.foundPolity("亡国", 0xFF0000FF);
        int friend = sim.foundPolity("友邦", 0xFF00FF00);
        int attackerCity = sim.foundCityForce(attacker, ATTACKER_X, ATTACKER_Z, ATTACKER_POP, "攻方城");
        int victimCity = sim.foundCityForce(victim, DEFENDER_X, DEFENDER_Z, DEFENDER_POP, "亡国城");
        sim.foundCityForce(friend, 200, 200, 200, "友邦城");

        int allianceId = sim.formAlliance(victim, friend);
        check(sim.diplomacy().allianceOf(victim) != null, "前置条件不成立：亡国没进联盟");

        sim.setStance(attacker, victim, Stance.WAR);
        // item 104：宣战后快照必须导出一对交战王国（polityA < polityB）
        check(sim.wars().size() == 1, "wars() 应有一对交战王国，实际 " + sim.wars());
        check(sim.wars().get(0).polityA() == Math.min(attacker, victim)
                        && sim.wars().get(0).polityB() == Math.max(attacker, victim),
                "wars() 排序不对：" + sim.wars());
        int armyId = sim.spawnArmy(attackerCity, ATTACKER_STRENGTH);
        var army = sim.army(armyId);
        army.x = DEFENDER_X;
        army.z = DEFENDER_Z;
        army.targetCityId = victimCity;
        army.marching = true;
        sim.tick();
        List<Battle> battles = sim.drainBattles();
        check(battles.size() == 1, "这一 tick 只该发生一场战斗，实际 " + battles.size());
        check(battles.get(0).cityCaptured(), "攻方没打下来");
        // item 104：战斗结算必须发一条 BATTLE（坐标 = 战场格，双方 = 攻守，第三参 = 破城标记）
        SimEvent battleEvent = sim.recentEvents(200).stream()
                .filter(e -> e.kind() == SimEventKind.BATTLE).findFirst().orElse(null);
        check(battleEvent != null, "日志里没有 BATTLE：" + sim.recentEvents(200));
        check(battleEvent.polityId() == attacker && battleEvent.otherPolityId() == victim,
                "BATTLE 攻守双方不对：" + battleEvent);
        check(battleEvent.x() == DEFENDER_X && battleEvent.z() == DEFENDER_Z,
                "BATTLE 战场坐标不对：" + battleEvent);
        check(battleEvent.params().length == 3, "BATTLE 应有 3 个参数：" + battleEvent);
        check("1".equals(battleEvent.params()[2]), "破城的 BATTLE 第三参应为 \"1\"：" + battleEvent);

        check(sim.polity(victim) == null, "亡国还在 polities 里");
        check(sim.polities().stream().noneMatch(p -> p.id == victim), "polities() 里还看得到亡国");
        check(sim.cities().stream().noneMatch(c -> c.polityId == victim), "还有城属于亡国");
        check(sim.armies().stream().noneMatch(a -> a.polityId == victim), "还有军队属于亡国");
        check(sim.diplomacy().allianceOf(victim) == null, "亡国还在某个联盟里");
        check(sim.diplomacy().alliance(allianceId) == null, "亡国解散后联盟应该整个消失");
        check(sim.diplomacy().allianceOf(friend) == null, "友邦的联盟条目没清干净");

        // 各类遍历都不能 NPE
        sim.snapshot();
        for (SimEvent event : sim.recentEvents(200)) {
            if (event.kind() == SimEventKind.POLITY_DESTROYED) {
                check(event.polityId() == victim, "POLITY_DESTROYED 的 id 不对：" + event);
            }
        }
        check(sim.recentEvents(200).stream().anyMatch(e -> e.kind() == SimEventKind.POLITY_DESTROYED),
                "日志里没有 POLITY_DESTROYED");

        done(helper, "polity_destroyed_removes_entity_and_alliance");
    }

    // ------------------------------------------------------------ G149

    /** G149：灭国后 nextPolityId / nextCityId 不回退。 */
    @GameTest(template = "empty", timeoutTicks = 600, batch = "g149")
    public static void polity_destroyed_keeps_id_monotonic(GameTestHelper helper) {
        SimControl sim = SimHost.detachedSandbox(SEED, SIZE);
        sim.setSettleMinDistance(16);
        int attacker = sim.foundPolity("攻方", 0xFFFF0000);
        int victim = sim.foundPolity("亡国", 0xFF0000FF);
        int attackerCity = sim.foundCityForce(attacker, ATTACKER_X, ATTACKER_Z, ATTACKER_POP, "攻方城");
        int victimCity = sim.foundCityForce(victim, DEFENDER_X, DEFENDER_Z, DEFENDER_POP, "亡国城");

        int nextPolityBefore = sim.nextPolityId();
        int nextCityBefore = sim.nextCityId();

        sim.setStance(attacker, victim, Stance.WAR);
        int armyId = sim.spawnArmy(attackerCity, ATTACKER_STRENGTH);
        var army = sim.army(armyId);
        army.x = DEFENDER_X;
        army.z = DEFENDER_Z;
        army.targetCityId = victimCity;
        army.marching = true;
        sim.tick();
        List<Battle> battles = sim.drainBattles();
        check(battles.size() == 1, "这一 tick 只该发生一场战斗，实际 " + battles.size());
        check(sim.polity(victim) == null, "前置条件不成立：亡国没被灭");

        check(sim.nextPolityId() >= nextPolityBefore,
                "灭国后 nextPolityId 回退了：" + sim.nextPolityId() + " < " + nextPolityBefore);
        check(sim.nextPolityId() > victim, "nextPolityId 不大于被灭的 id：" + sim.nextPolityId() + " vs " + victim);
        check(sim.nextCityId() >= nextCityBefore,
                "灭国后 nextCityId 回退了：" + sim.nextCityId() + " < " + nextCityBefore);
        check(sim.nextCityId() > victimCity,
                "nextCityId 不大于被占的城 id：" + sim.nextCityId() + " vs " + victimCity);

        // 新国 / 新城必须拿更大的号
        int newPolity = sim.foundPolity("新国", 0xFF00FF00);
        check(newPolity > victim, "新国 id 没往后发：" + newPolity + " vs " + victim);
        int newCity = sim.foundCity(newPolity, 200, 200, 100, "新都城");
        check(newCity > victimCity, "新城 id 没往后发：" + newCity + " vs " + victimCity);

        done(helper, "polity_destroyed_keeps_id_monotonic");
    }

    // ------------------------------------------------------------ 场景

    private static final int ATTACKER = 1;
    private static final int DEFENDER = 2;
    private static final int ATTACKER_CITY = 1;
    private static final int DEFENDER_CITY = 2;
    private static final int DEFENDER_CITY_2 = 3;

    /**
     * 标准攻城局：攻方 1000 人口、守方两座 200 人口城，攻方 100 兵贴着第一座城。
     *
     * <p>守方留第二座城，攻城后它才不会灭国 —— 灭国会清掉 TRUCE，
     * 那样 G146/G147 就看不到停战状态了。</p>
     */
    private static SimControl warScene() {
        SimControl sim = SimHost.detachedSandbox(SEED, SIZE);
        sim.setSettleMinDistance(16);
        int attacker = sim.foundPolity("攻方", 0xFFFF0000);
        int defender = sim.foundPolity("守方", 0xFF0000FF);
        check(attacker == ATTACKER, "攻方 id 不是 1：" + attacker);
        check(defender == DEFENDER, "守方 id 不是 2：" + defender);
        int attackerCity = sim.foundCityForce(attacker, ATTACKER_X, ATTACKER_Z, ATTACKER_POP, "攻方城");
        int defenderCity = sim.foundCityForce(defender, DEFENDER_X, DEFENDER_Z, DEFENDER_POP, "守城");
        int defenderCity2 = sim.foundCityForce(defender, 200, 200, DEFENDER_POP, "守方二城");
        check(attackerCity == ATTACKER_CITY, "攻方城 id 不是 1：" + attackerCity);
        check(defenderCity == DEFENDER_CITY, "守城 id 不是 2：" + defenderCity);
        check(defenderCity2 == DEFENDER_CITY_2, "守方二城 id 不是 3：" + defenderCity2);
        sim.polity(attacker).renown = SimRules.WAR_RENOWN_MIN;
        sim.polity(defender).renown = SimRules.WAR_RENOWN_MIN;

        sim.setStance(attacker, defender, Stance.WAR);
        int armyId = sim.spawnArmy(attackerCity, ATTACKER_STRENGTH);
        var army = sim.army(armyId);
        army.x = DEFENDER_X;
        army.z = DEFENDER_Z;
        army.targetCityId = defenderCity;
        army.marching = true;
        return sim;
    }

    private static void done(GameTestHelper helper, String name) {
        helper.succeed();
        LOGGER.info("[worldbox-gametest] PASS {}", name);
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
