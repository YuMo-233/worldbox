package com.yumo233.worldbox.gametest;

import java.util.UUID;

import com.mojang.authlib.GameProfile;
import com.yumo233.worldbox.build.CityBuilder;
import com.yumo233.worldbox.game.GamePhase;
import com.yumo233.worldbox.game.GameService;
import com.yumo233.worldbox.game.RealmMapPreset;
import com.yumo233.worldbox.game.TrialLobby;
import com.yumo233.worldbox.game.TrialOpening;
import com.yumo233.worldbox.sandbox.SandboxLevels;
import com.yumo233.worldbox.sandbox.SandboxParams;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimHost;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@GameTestHolder("living_family")
@PrefixGameTestTemplate(false)
public final class HouseholdWatchGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("worldbox-gametest");
    private static final int TIMEOUT_TICKS = 46 * SimControl.TRIAL_DAY_TICKS;
    private static final RealmMapPreset PRESET = RealmMapPreset.RIVER_LAKES;
    private static final UUID HOST = new UUID(0, 80400);

    @GameTest(template = "empty", batch = "living_family_three_nights", timeoutTicks = TIMEOUT_TICKS)
    public static void same_household_three_nights(GameTestHelper helper) {
        if (!(helper.getLevel().getServer() instanceof GameTestServer server)) {
            helper.fail("家庭观察需独立 GameTest 服务端");
            return;
        }
        var previous = SandboxParams.get();
        var opening = new TrialOpening();
        var watch = new HouseholdWatchEvidence();
        try {
            SimControl sim = open(server, opening);
            int polity = sim.playerPolityId(HOST.toString());
            check(polity > 0, "真人王国未生成");
            City capital = sim.city(sim.polity(polity).capitalCityId);
            check(capital != null && capital.population == 80 && capital.food == 400,
                    "真人首都应从 80 人和 400 粮开局，实际 "
                            + (capital == null ? "无首都" : capital.population + " 人 " + capital.food + " 粮"));
            var level = SandboxLevels.level(server);
            check(level != null, "正式开局后的沙盘维度缺失");
            watch.open(level, capital);
            observe(helper, server, opening, previous, sim, watch);
        } catch (RuntimeException | AssertionError failure) {
            finish(helper, server, opening, previous, watch, failure);
        }
    }

    private static SimControl open(MinecraftServer server, TrialOpening opening) {
        GameService.resetForTesting(server);
        SandboxParams.set(new SandboxParams(512));
        var level = SandboxLevelFixture.get(server);
        check(level != null, "沙盘维度未就绪");
        SimHost.clearSaved(server);
        SimHost.reset(server);
        check(SimHost.startEmpty(server) != null, "无法准备选图前的空棋盘");
        var profile = new GameProfile(HOST, "FamilyWatch");
        var cookie = CommonListenerCookie.createInitial(profile, false);
        var host = new ServerPlayer(server, level, profile, cookie.clientInformation());
        var lobby = new TrialLobby(HOST, PRESET, RealmMapPreset.DEFAULT_AI_NEIGHBORS);
        check(lobby.upsertPlayer(HOST, profile.getName()), "房主未能报名");
        checkOutcome(opening.open(host, lobby));
        check(lobby.chooseRole(HOST, TrialLobby.Role.PARTICIPANT), "房主未能参战");
        opening.refreshStarts(server, lobby);
        var snapshot = lobby.snapshot();
        check(!snapshot.starts().isEmpty(), "首都候选为空");
        var start = snapshot.starts().getFirst();
        check(lobby.updateProfile(HOST, "家庭观察国", "家庭观察城", snapshot.flagColors().getFirst()), "王国资料设置失败");
        check(lobby.chooseStart(HOST, start.id()) && lobby.setReady(HOST, true), "房主未能选择首都并准备");
        check(lobby.tick(1L).isEmpty(), "正式倒数提前结束");
        checkOutcome(opening.start(server, lobby.tick(1L + TrialLobby.COUNTDOWN_MILLIS).orElseThrow()));
        check(lobby.completeStart(), "正式大厅未确认开局");

        SimControl sim = SimHost.control(server);
        var state = GameService.state(server);
        check(GameService.isTrial(server) && state.phase() == GamePhase.RUNNING && PRESET.id().equals(state.mapPreset())
                        && PRESET.seed() == state.roundSeed() && sim.size() == PRESET.size(), "正式河湖试玩未启动");
        check(sim.day() == 0 && sim.speed() == 1 && sim.usesPhysicalFood(), "试玩必须从第零天以 1 倍速启用实物粮");
        return sim;
    }

    private static void observe(GameTestHelper helper, MinecraftServer server, TrialOpening opening,
                                SandboxParams previous, SimControl sim, HouseholdWatchEvidence watch) {
        helper.startSequence().thenExecuteFor(TIMEOUT_TICKS - 1, () -> {
            boolean complete;
            try {
                check(SimHost.peek(server) == sim && GameService.isTrial(server)
                        && GameService.state(server).phase() == GamePhase.RUNNING, "观察期间正式试玩被替换或结束");
                check(sim.speed() == 1 && sim.pendingJumpDays() == 0, "家庭观察期间变速或跳日");
                complete = watch.sample(sim);
            } catch (RuntimeException | AssertionError failure) {
                finish(helper, server, opening, previous, watch, failure);
                return;
            }
            if (complete) finish(helper, server, opening, previous, watch, null);
        }).thenExecute(() -> finish(helper, server, opening, previous, watch, new AssertionError("家庭观察超时")));
    }

    private static void finish(GameTestHelper helper, MinecraftServer server, TrialOpening opening,
                               SandboxParams previous, HouseholdWatchEvidence watch, Throwable failure) {
        try {
            try {
                watch.close();
            } finally {
                try {
                    opening.close(server);
                    if (GameService.isTrial(server) && GameService.state(server).phase() == GamePhase.RUNNING) {
                        checkOutcome(GameService.end(server));
                    }
                } finally {
                    GameService.resetForTesting(server);
                    CityBuilder.forceActive(server, false);
                    SimHost.clearSaved(server);
                    SimHost.reset(server);
                }
            }
        } catch (RuntimeException | AssertionError cleanupFailure) {
            if (failure == null) failure = cleanupFailure;
            else failure.addSuppressed(cleanupFailure);
        } finally {
            SandboxParams.set(previous);
        }
        if (failure == null) helper.succeed();
        else {
            LOGGER.error("[living-family] {}", watch.summary(), failure);
            helper.fail(failure.getMessage() + "，" + watch.summary());
        }
    }

    private static void checkOutcome(GameService.Outcome outcome) {
        check(outcome.ok(), outcome.message());
    }

    static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
