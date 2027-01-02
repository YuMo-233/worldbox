package com.yumo233.worldbox.gametest;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.build.CityBuilder;
import com.yumo233.worldbox.game.GameService;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimHost;
import com.yumo233.worldbox.sim.SimRules;
import com.yumo233.worldbox.sim.Stance;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * item 311：AI 宣战判定改成「能派出去的兵 vs 目标城实际防御」后的语义 GameTest。
 *
 * <p>两条：分散在多城的纸面兵力再高，单城派不出打得动目标城的兵就不宣战；
 * 单城能压过目标城实际防御（驻军 × 城墙 × 城策）时，正常走 TENSION → WAR。</p>
 */
@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public class WarFeasibilityGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("worldbox-gametest");
    private static final long SEED = 20261206L;

    /** item311a：三座 50 人小城（各 5 兵，总 15 兵）对一座 60 人城（6 兵 1 墙 = 防御 7.8），总兵力比 2.5 但打不动 → 不紧张、不宣战。 */
    @GameTest(template = "empty", timeoutTicks = 600, batch = "g311a")
    public static void war_ignition_requires_dispatchable_force(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        sandboxLevel(helper);
        SimControl sim = freshGame(server);
        int mid = sim.size() / 2;
        int attacker = sim.foundPolity("甲国", 0xFFFF0000);
        sim.polity(attacker).renown = SimRules.WAR_RENOWN_MIN;
        int defender = sim.foundPolity("乙国", 0xFF0000FF);
        check(sim.foundCityForce(attacker, mid - 60, mid, 50, "甲城一") > 0, "甲城一没建起来");
        check(sim.foundCityForce(attacker, mid - 180, mid - 110, 50, "甲城二") > 0, "甲城二没建起来");
        check(sim.foundCityForce(attacker, mid - 180, mid + 110, 50, "甲城三") > 0, "甲城三没建起来");
        check(sim.foundCityForce(defender, mid + 30, mid, 60, "乙城") > 0, "乙城没建起来");

        for (int i = 0; i < 25; i++) {
            sim.tick();
            Stance stance = sim.stance(attacker, defender);
            check(stance == Stance.PEACE,
                    "第 " + sim.day() + " 天不该紧张/宣战：单城最多派 5 兵，打不动 6 兵 1 墙（防御 7.8）的城，实际 " + stance);
        }
        int totalA = 0;
        int totalB = 0;
        for (var city : sim.cities()) {
            if (city.polityId == attacker) {
                totalA += city.troops;
            } else if (city.polityId == defender) {
                totalB += city.troops;
            }
        }
        check(totalA * 10 >= totalB * 14,
                "造场要满足旧总兵力比 ≥ 1.4：甲 " + totalA + " 兵 vs 乙 " + totalB + " 兵");
        check(sim.armies().isEmpty(), "没宣战就不该有军队出门");

        cleanup(server);
        helper.succeed();
        LOGGER.info("[worldbox-gametest] PASS {}", "war_ignition_requires_dispatchable_force");
    }

    /** item311b：一座 150 人城（15 兵）对一座 50 人城（5 兵 1 墙 = 防御 6.5），打得动 → TENSION → WAR。 */
    @GameTest(template = "empty", timeoutTicks = 600, batch = "g311b")
    public static void war_ignition_uses_force_vs_city_defense(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        sandboxLevel(helper);
        SimControl sim = freshGame(server);
        int mid = sim.size() / 2;
        int attacker = sim.foundPolity("甲国", 0xFFFF0000);
        sim.polity(attacker).renown = SimRules.WAR_RENOWN_MIN;
        int defender = sim.foundPolity("乙国", 0xFF0000FF);
        check(sim.foundCityForce(attacker, mid - 60, mid, 150, "甲城") > 0, "甲城没建起来");
        check(sim.foundCityForce(defender, mid + 30, mid, 50, "乙城") > 0, "乙城没建起来");

        boolean sawTension = false;
        boolean sawWar = false;
        for (int i = 0; i < 30; i++) {
            sim.tick();
            Stance stance = sim.stance(attacker, defender);
            if (stance == Stance.TENSION) {
                sawTension = true;
            }
            if (stance == Stance.WAR) {
                sawWar = true;
                break;
            }
        }
        check(sawTension, "15 兵压得住防御 6.5 的城，应当先进 TENSION");
        check(sawWar, "宣战后的备战期满应当正式开战");

        cleanup(server);
        helper.succeed();
        LOGGER.info("[worldbox-gametest] PASS {}", "war_ignition_uses_force_vs_city_defense");
    }

    // ------------------------------------------------------------ 辅助

    private static SimControl freshGame(MinecraftServer server) {
        GameService.resetForTesting(server);
        SimHost.clearSaved(server);
        SimHost.startEmpty(server);
        CityBuilder.setPersistenceEnabled(false);
        CityBuilder.clearAll(server);
        CityBuilder.resetTracking(server);
        CityBuilder.forceActive(server, true);
        SimControl sim = SimHost.control(server);
        if (sim == null) {
            throw new AssertionError("沙盘维度没准备好，SimHost.control 返回 null");
        }
        return sim;
    }

    private static void cleanup(MinecraftServer server) {
        CityBuilder.clearAll(server);
        GameService.resetForTesting(server);
        GameService.resetClockForTesting();
        SimHost.clearSaved(server);
        SimHost.reset(server);
        SimHost.control(server);
    }

    private static ServerLevel sandboxLevel(GameTestHelper helper) {
        ServerLevel level = SandboxLevelFixture.get(helper.getLevel().getServer());
        if (level == null) {
            throw new AssertionError("沙盘维度 " + SandboxDimension.ID + " 没注册出来");
        }
        return level;
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
