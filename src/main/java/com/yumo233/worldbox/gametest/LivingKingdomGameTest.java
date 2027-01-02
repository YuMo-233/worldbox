package com.yumo233.worldbox.gametest;

import com.mojang.authlib.GameProfile;
import com.yumo233.worldbox.build.CityBuilder;
import com.yumo233.worldbox.game.GamePhase;
import com.yumo233.worldbox.game.GameService;
import com.yumo233.worldbox.game.RealmMapPreset;
import com.yumo233.worldbox.game.TrialLobby;
import com.yumo233.worldbox.game.TrialOpening;
import com.yumo233.worldbox.sandbox.SandboxLevels;
import com.yumo233.worldbox.sandbox.SandboxParams;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimHost;
import com.yumo233.worldbox.sim.internal.SandboxSim;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.UUID;

@GameTestHolder("living_kingdom")
@PrefixGameTestTemplate(false)
public final class LivingKingdomGameTest {
    private static final UUID HOST = new UUID(0, 1033);
    private static final RealmMapPreset PRESET = RealmMapPreset.RIVER_LAKES;
    private static final int TIMEOUT = (KingdomDayEvidence.RESETTLE_DAY + 2) * SimControl.TRIAL_DAY_TICKS;

    @GameTest(template = "empty", batch = "living_kingdom", timeoutTicks = TIMEOUT)
    public static void physical_round_splits_and_resettles(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        require(server instanceof GameTestServer, "仅在专用 GameTest 服务端布置受控局面");
        var previous = SandboxParams.get();
        var opening = new TrialOpening();
        try {
            var sim = open(server, opening);
            var evidence = new KingdomDayEvidence(sim, SandboxLevels.level(server), HOST);
            helper.startSequence().thenExecuteFor(TIMEOUT - 1, () -> {
                try {
                    require(SimHost.peek(server) == sim && GameService.isTrial(server)
                                    && GameService.phase(server) == GamePhase.RUNNING, "正式试玩已被换掉或结束");
                    require(sim.speed() == 1 && sim.pendingJumpDays() == 0 && sim.usesPhysicalFood(),
                            "正式服务器须以一倍速持续结算实物粮");
                    if (!evidence.observe()) return;
                } catch (RuntimeException | AssertionError failure) {
                    finish(helper, server, opening, previous, failure);
                    return;
                }
                finish(helper, server, opening, previous, null);
            }).thenExecute(() -> finish(helper, server, opening, previous,
                    new AssertionError("等待正式日结超时，停在第 " + sim.day() + " 日")));
        } catch (RuntimeException | AssertionError failure) {
            finish(helper, server, opening, previous, failure);
        }
    }

    private static SandboxSim open(MinecraftServer server, TrialOpening opening) {
        GameService.resetForTesting(server);
        SandboxParams.set(new SandboxParams(512));
        var level = SandboxLevelFixture.get(server);
        require(level != null, "缺少沙盘维度");
        SimHost.clearSaved(server);
        SimHost.reset(server);
        require(SimHost.startEmpty(server) != null, "无法准备选图前的空棋盘");

        var profile = new GameProfile(HOST, "LivingKingdom");
        var cookie = CommonListenerCookie.createInitial(profile, false);
        var host = new ServerPlayer(server, level, profile, cookie.clientInformation());
        var lobby = new TrialLobby(HOST, PRESET, 0);
        require(lobby.upsertPlayer(HOST, profile.getName()), "房主未能报名");
        checkOutcome(opening.open(host, lobby));
        require(lobby.chooseRole(HOST, TrialLobby.Role.PARTICIPANT), "房主未能参战");
        opening.refreshStarts(server, lobby);
        var snapshot = lobby.snapshot();
        require(!snapshot.starts().isEmpty(), "河湖预设缺少可选首都");
        require(lobby.updateProfile(HOST, "母国", "母国首都", snapshot.flagColors().getFirst()), "无法确认王国资料");
        require(lobby.chooseStart(HOST, snapshot.starts().getFirst().id()), "无法选定首都");
        require(lobby.setReady(HOST, true), "无法确认准备");
        require(lobby.tick(1L).isEmpty(), "倒数提前结束");
        var entrants = lobby.tick(1L + TrialLobby.COUNTDOWN_MILLIS).orElseThrow();
        checkOutcome(opening.start(server, entrants));
        require(lobby.completeStart(), "大厅未确认开局");
        checkOutcome(GameService.setRule(server, "autoDisasters", "false"));
        checkOutcome(GameService.setRule(server, "settleMinDistance", Integer.toString(KingdomDayEvidence.SPACING)));

        var sim = SimHost.peek(server);
        require(sim != null && sim.day() == 0 && sim.speed() == 1 && sim.autonomousRealm()
                        && sim.usesPhysicalFood() && sim.size() == PRESET.size() && sim.polities().size() == 1,
                "需要从第 0 日开始的正式单人河湖试玩");
        return sim;
    }

    private static void finish(GameTestHelper helper, MinecraftServer server, TrialOpening opening,
                               SandboxParams previous, Throwable failure) {
        try {
            try {
                opening.close(server);
                if (GameService.isTrial(server) && GameService.phase(server) == GamePhase.RUNNING) {
                    checkOutcome(GameService.end(server));
                }
            } finally {
                try {
                    GameService.resetForTesting(server);
                    CityBuilder.forceActive(server, false);
                    SimHost.clearSaved(server);
                    SimHost.reset(server);
                } finally {
                    SandboxParams.set(previous);
                }
            }
        } catch (RuntimeException | AssertionError cleanupFailure) {
            if (failure == null) failure = cleanupFailure;
            else failure.addSuppressed(cleanupFailure);
        }
        if (failure == null) helper.succeed();
        else helper.fail("王国兴衰实物日结：" + failure);
    }

    private static void checkOutcome(GameService.Outcome outcome) {
        require(outcome.ok(), outcome.message());
    }

    static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
