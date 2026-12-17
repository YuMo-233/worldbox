package com.yumo233.worldbox.gametest;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.sim.Battle;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimEvent;
import com.yumo233.worldbox.sim.SimEventKind;
import com.yumo233.worldbox.sim.SimHost;
import com.yumo233.worldbox.sim.Stance;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;

/**
 * Item 373 战略急报的 GameTest。
 *
 * <p>全部走 {@code SimHost.detachedSandbox}：急报是纯模拟逻辑，不需要世界状态，
 * 也就能把 seed / 天 / 坐标钉死，每个数字都是字面量（不拿 SimRules 常量自证）。</p>
 *
 * <p>场景常量：seed 20261206、守方弱城在 (100,100) 人口 100（2 档 / 1 道墙 / 驻军 10）、
 * 攻方城在 (20,20) 人口 1000（驻军 100，不进急报候选）、攻军 10 人。</p>
 */
@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public class StrategicAlertGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("worldbox-gametest");

    private static final long SEED = 20261206L;
    private static final int DEF_X = 100;
    private static final int DEF_Z = 100;
    private static final int ATK_X = 20;
    private static final int ATK_Z = 20;
    /** 弱城人口：100 → tier2 / walls1 / 驻军 10，战略价值 50。 */
    private static final int WEAK_POP = 100;
    /** 攻方城人口：1000 → 驻军 100，不进急报候选。 */
    private static final int STRONG_POP = 1000;
    /** 攻军规模：10 人，正好卡在「窗口内破城 / 窗口外全灭」之间。 */
    private static final int ARMY = 10;

    // ------------------------------------------------------------ 急报发出

    /** G179a：弱城当天就发急报，params 是城名 / 价值 50 / 窗口 5。 */
    @GameTest(template = "empty", timeoutTicks = 600, batch = "g373a")
    public static void strategic_alert_fires_for_weak_city(GameTestHelper helper) {
        SimControl sim = world();
        int polity = sim.foundPolity("守方", 0xFFFF0000);
        sim.foundCityForce(polity, DEF_X, DEF_Z, WEAK_POP, "弱城");
        sim.tick();

        List<SimEvent> alerts = alertsOf(sim);
        check(alerts.size() == 1, "弱城首日该恰好发出 1 条急报，实际 " + alerts.size());
        SimEvent alert = alerts.get(0);
        check(alert.day() == 1L, "急报该在第 1 天发出，实际第 " + alert.day() + " 天");
        check(alert.x() == DEF_X && alert.z() == DEF_Z,
                "急报该落在弱城那一格，实际 " + alert.x() + "," + alert.z());
        check("弱城".equals(alert.params()[0]), "params[0] 该是城名，实际 " + alert.params()[0]);
        check(intOf(alert.params()[1]) == 50, "params[1] 该是战略价值 50，实际 " + alert.params()[1]);
        check(intOf(alert.params()[2]) == 5, "params[2] 该是窗口 5 天，实际 " + alert.params()[2]);

        done(helper, "strategic_alert_fires_for_weak_city");
    }

    // ------------------------------------------------------------ 窗口内

    /** G179b：窗口内打弱城 —— 攻方只折 2 人、守军全灭 10 人、破城。 */
    @GameTest(template = "empty", timeoutTicks = 600, batch = "g373b")
    public static void strategic_alert_weakens_defense_inside_window(GameTestHelper helper) {
        Battle battle = fightInWindow();
        check(battle.attackerLosses() == 2, "窗口内攻方损失该钉在 2，实际 " + battle.attackerLosses());
        check(battle.defenderLosses() == 10, "窗口内守军该全灭 10 人，实际 " + battle.defenderLosses());
        check(battle.cityCaptured(), "窗口内这一仗该破城");
        done(helper, "strategic_alert_weakens_defense_inside_window");
    }

    // ------------------------------------------------------------ 窗口过期

    /** G179c：急报过期（第 7 天，窗口只到第 6 天）—— 攻方全灭 10 人、守方折 2 人、不破城。 */
    @GameTest(template = "empty", timeoutTicks = 600, batch = "g373c")
    public static void strategic_alert_expires_after_window(GameTestHelper helper) {
        SimControl sim = world();
        int defender = sim.foundPolity("守方", 0xFFFF0000);
        int defenderCity = sim.foundCityForce(defender, DEF_X, DEF_Z, WEAK_POP, "弱城");
        // 第 1 天发急报（窗口到第 6 天），之后空转 5 天把窗口耗掉。
        for (int i = 0; i < 6; i++) {
            sim.tick();
        }
        check(alertsOf(sim).size() == 1, "空转 6 天里该只有第 1 天那 1 条急报，实际 " + alertsOf(sim).size());

        int attacker = sim.foundPolity("攻方", 0xFF0000FF);
        // 急报先机只给玩家：攻方必须是玩家政体，否则城防不打折。
        sim.setPlayerPolity(attacker);
        int attackerCity = sim.foundCityForce(attacker, ATK_X, ATK_Z, STRONG_POP, "攻方城");
        sim.setStance(attacker, defender, Stance.WAR);
        int armyId = sim.spawnArmy(attackerCity, ARMY);
        var army = sim.army(armyId);
        army.x = DEF_X;
        army.z = DEF_Z;
        army.targetCityId = defenderCity;
        army.marching = true;
        sim.tick();

        List<Battle> battles = sim.drainBattles();
        check(battles.size() == 1, "这一 tick 只该发生一场战斗，实际 " + battles.size());
        Battle battle = battles.get(0);
        check(battle.attackerLosses() == 10, "窗口外攻方该全灭 10 人，实际 " + battle.attackerLosses());
        check(battle.defenderLosses() == 2, "窗口外守方该只折 2 人，实际 " + battle.defenderLosses());
        check(!battle.cityCaptured(), "窗口外这一仗不该破城");
        done(helper, "strategic_alert_expires_after_window");
    }

    // ------------------------------------------------------------ 冷却

    /** G179d：同一世界两封急报至少隔 7 天 —— 第 1 天一封、第 8 天才第二封。 */
    @GameTest(template = "empty", timeoutTicks = 600, batch = "g373d")
    public static void strategic_alert_cooldown_is_seven_days(GameTestHelper helper) {
        SimControl sim = world();
        int polity = sim.foundPolity("守方", 0xFFFF0000);
        sim.foundCityForce(polity, DEF_X, DEF_Z, WEAK_POP, "弱城");
        for (int i = 0; i < 10; i++) {
            sim.tick();
        }

        List<SimEvent> alerts = alertsOf(sim);
        int inFirstWeek = 0;
        List<Long> days = new ArrayList<>();
        for (SimEvent alert : alerts) {
            days.add(alert.day());
            if (alert.day() >= 1L && alert.day() <= 7L) {
                inFirstWeek++;
            }
        }
        check(inFirstWeek == 1, "头 7 天最多 1 条急报，实际 " + inFirstWeek);
        check(alerts.size() == 2, "10 天里该恰好 2 条急报（第 1 天、第 8 天），实际 " + alerts.size() + " 天表 " + days);
        check(alerts.get(0).day() == 1L, "第一封急报该在第 1 天，实际第 " + alerts.get(0).day() + " 天");
        check(alerts.get(1).day() == 8L, "第二封急报该在第 8 天，实际第 " + alerts.get(1).day() + " 天");
        done(helper, "strategic_alert_cooldown_is_seven_days");
    }

    // ------------------------------------------------------------ 回执

    /** G179e：急报文案与战略图层标签都能从语言表取到（不是把 key 原样吐回来）。 */
    @GameTest(template = "empty", timeoutTicks = 600, batch = "g373e")
    public static void strategic_alert_text_keys_resolve(GameTestHelper helper) {
        String alert = Component.translatable(SimEvent.KEY_STRATEGIC_ALERT, "弱城", 50, 5).getString();
        check(!SimEvent.KEY_STRATEGIC_ALERT.equals(alert) && !alert.isBlank(),
                "急报文案 key 该能在语言表里取到，实际 " + alert);
        String label = Component.translatable("worldbox.layer.strategic").getString();
        check(!"worldbox.layer.strategic".equals(label) && !label.isBlank(),
                "战略图层标签 key 该能在语言表里取到，实际 " + label);
        done(helper, "strategic_alert_text_keys_resolve");
    }

    // ------------------------------------------------------------ 场景

    /** 只有守方一座弱城的世界（seed / 落点都钉死）。 */
    private static SimControl world() {
        SimControl sim = SimHost.detachedSandbox(SEED, 256);
        sim.setSettleMinDistance(16);
        return sim;
    }

    /** 第 1 天、窗口内打弱城：守方一只弱城，攻方一只强国城（不进候选）。 */
    private static Battle fightInWindow() {
        SimControl sim = world();
        int defender = sim.foundPolity("守方", 0xFFFF0000);
        int attacker = sim.foundPolity("攻方", 0xFF0000FF);
        // 急报先机只给玩家：攻方必须是玩家政体，否则城防不打折。
        sim.setPlayerPolity(attacker);
        int defenderCity = sim.foundCityForce(defender, DEF_X, DEF_Z, WEAK_POP, "弱城");
        int attackerCity = sim.foundCityForce(attacker, ATK_X, ATK_Z, STRONG_POP, "攻方城");
        sim.setStance(attacker, defender, Stance.WAR);
        int armyId = sim.spawnArmy(attackerCity, ARMY);
        var army = sim.army(armyId);
        army.x = DEF_X;
        army.z = DEF_Z;
        army.targetCityId = defenderCity;
        army.marching = true;
        sim.tick();
        List<Battle> battles = sim.drainBattles();
        check(battles.size() == 1, "这一 tick 只该发生一场战斗，实际 " + battles.size());
        check(alertsOf(sim).size() == 1, "开打当天该有且只有 1 条急报，实际 " + alertsOf(sim).size());
        return battles.get(0);
    }

    /** 事件日志里全部 STRATEGIC_ALERT。 */
    private static List<SimEvent> alertsOf(SimControl sim) {
        List<SimEvent> out = new ArrayList<>();
        for (SimEvent event : sim.recentEvents(400)) {
            if (event.kind() == SimEventKind.STRATEGIC_ALERT) {
                out.add(event);
            }
        }
        return out;
    }

    private static int intOf(Object value) {
        return ((Number) value).intValue();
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
