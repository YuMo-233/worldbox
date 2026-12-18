package com.yumo233.worldbox.gametest;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.sim.Army;
import com.yumo233.worldbox.sim.Battle;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimHost;
import com.yumo233.worldbox.sim.Stance;
import com.yumo233.worldbox.sim.internal.WarState;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;

/**
 * item 310：战争不再「一仗定胜负 + 次日免费回满」，改为多回合按结束条件收场、
 * 阵亡记成兵力欠账慢慢补、败方赔款。
 *
 * <p>两条语义 GameTest：一条钉「一仗没打出结果仍是 WAR，且次日驻军回不满」；
 * 一条钉「破城 = 征服，战争才结束、进停战，败方其余城吃赔款欠账」。</p>
 */
@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public class Item310WarRoundsGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("worldbox-gametest");
    private static final long SEED = 20261206L;

    /**
     * item310a：100 兵打 1000 人城（100 兵 + 城墙），攻方全灭但破不了城。
     * 改造前这里会立刻进停战；现在必须继续挂在 WAR，且守方阵亡记欠账、次日驻军回不满。
     */
    @GameTest(template = "empty", timeoutTicks = 600, batch = "g310a")
    public static void war_continues_after_one_battle(GameTestHelper helper) {
        SimControl sim = SimHost.detachedSandbox(SEED, 256);
        sim.setSettleMinDistance(16);
        int defender = sim.foundPolity("守方", 0xFFFF0000);
        int attacker = sim.foundPolity("攻方", 0xFF0000FF);
        int defenderCity = sim.foundCityForce(defender, 100, 100, 1000, "守城");
        int attackerCity = sim.foundCityForce(attacker, 20, 20, 1000, "攻方城");
        check(defenderCity > 0 && attackerCity > 0, "两座城都要建起来");

        sim.setStance(attacker, defender, Stance.WAR);
        int armyId = sim.spawnArmy(attackerCity, 100);
        Army army = sim.army(armyId);
        army.x = 100;
        army.z = 100;
        army.targetCityId = defenderCity;
        army.marching = true;

        int troopsBefore = sim.city(defenderCity).troops;
        sim.tick();

        List<Battle> battles = sim.drainBattles();
        check(battles.size() == 1, "这一 tick 只该发生一场战斗，实际 " + battles.size());
        Battle battle = battles.get(0);
        check(battle.attackerLosses() == 100, "100 兵打 100 兵带墙的城，攻方应全灭，实际 " + battle.attackerLosses());
        check(!battle.cityCaptured(), "攻方兵力不足，不该破城");

        Stance stance = sim.stance(attacker, defender);
        check(stance == Stance.WAR,
                "一仗没分出胜负必须继续打（不再无条件停战），实际关系 " + stance);
        WarState war = sim.warState(attacker, defender);
        check(war != null, "打过一仗就该有战争进程账");
        check(war.ongoing() && war.battles == 1,
                "第一仗后应还在打且仗数为 1：" + war.describe());
        check(sim.manpowerDebtOf(defenderCity) > 0,
                "守方阵亡要记成兵力欠账，否则次日按人口免费回满");

        // 再过一天：驻军按人口重算，但欠账一天只补 8%，绝不许回到战前满编
        sim.tick();
        int troopsNextDay = sim.city(defenderCity).troops;
        check(troopsNextDay < troopsBefore,
                "次日驻军不能回满：战前 " + troopsBefore + "，次日 " + troopsNextDay);
        check(sim.manpowerDebtOf(defenderCity) > 0,
                "一天只补一小截，欠账应仍有剩余，实际 " + sim.manpowerDebtOf(defenderCity));

        done(helper, "war_continues_after_one_battle");
    }

    /**
     * item310b：1000 兵打 1000 人城 → 破城 = 征服目标达成，战争这才结束。
     * 断言：结局 CONQUEST、胜方是攻方、进停战、败方剩下的城吃赔款兵力欠账。
     */
    @GameTest(template = "empty", timeoutTicks = 600, batch = "g310b")
    public static void conquest_ends_war_and_loser_pays(GameTestHelper helper) {
        SimControl sim = SimHost.detachedSandbox(SEED, 512);
        sim.setSettleMinDistance(16);
        int defender = sim.foundPolity("守方", 0xFFFF0000);
        int attacker = sim.foundPolity("攻方", 0xFF0000FF);
        int target = sim.foundCityForce(defender, 100, 100, 100, "守城");
        int spare = sim.foundCityForce(defender, 300, 300, 500, "后城");
        int attackerCity = sim.foundCityForce(attacker, 20, 20, 1000, "攻方城");
        check(target > 0 && spare > 0 && attackerCity > 0, "三座城都要建起来");

        sim.setStance(attacker, defender, Stance.WAR);
        int armyId = sim.spawnArmy(attackerCity, 100);
        Army army = sim.army(armyId);
        army.x = 100;
        army.z = 100;
        army.targetCityId = target;
        army.marching = true;
        sim.tick();

        List<Battle> battles = sim.drainBattles();
        check(battles.size() == 1, "这一 tick 只该发生一场战斗，实际 " + battles.size());
        check(battles.get(0).cityCaptured(), "100 兵打 10 兵的城应当破城");

        WarState war = sim.warState(attacker, defender);
        check(war != null, "战争进程账应在");
        check(war.outcome == WarState.Outcome.CONQUEST,
                "破城就该按征服收场，实际 " + war.outcome);
        check(war.winnerPolityId == attacker, "胜方应是攻方，实际 " + war.winnerPolityId);
        check(!war.ongoing() && war.endDay == sim.day(),
                "战争应在当天结束，结束日 " + war.endDay + " / 今天 " + sim.day());
        check(sim.stance(attacker, defender) == Stance.TRUCE,
                "战争真结束才该进停战，实际 " + sim.stance(attacker, defender));
        check(war.reparationsTroops > 0,
                "败方要赔兵（记欠账），实际 " + war.reparationsTroops);
        check(sim.manpowerDebtOf(spare) == war.reparationsTroops,
                "赔款兵力欠账应落在败方剩下的城上：城欠账 " + sim.manpowerDebtOf(spare)
                        + " vs 战争账 " + war.reparationsTroops);

        done(helper, "conquest_ends_war_and_loser_pays");
    }

    // ------------------------------------------------------------ 工具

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
