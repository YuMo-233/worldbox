package com.yumo233.worldbox.gametest;

import java.util.UUID;

import com.mojang.authlib.GameProfile;
import com.yumo233.worldbox.build.CityBuilder;
import com.yumo233.worldbox.game.GamePhase;
import com.yumo233.worldbox.game.GameService;
import com.yumo233.worldbox.game.TrialLobby;
import com.yumo233.worldbox.game.TrialOpening;
import com.yumo233.worldbox.sandbox.SandboxParams;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimHost;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** 单独使用 trial_life 测试命名空间。每张地图独占一个批次和整张棋盘。 */
@GameTestHolder("trial_life")
@PrefixGameTestTemplate(false)
public class TrialLifeGameTest {
    private static final int BOARD_SIZE = 512;
    private static final long RIVER_LAKES = -3494143369340598645L;
    private static final int POPULATION = 80;
    private static final int INITIAL_FOOD = 400;
    private static final int MARCH_SPEED = 4;
    private static final int DEFAULT_SPEED = 1;
    private static final int SPLIT_DEADLINE = 120;
    private static final int FOLLOWUP_DAYS = 30;
    private static final int MAX_TICKS = (SPLIT_DEADLINE + FOLLOWUP_DAYS + 2) * SimControl.TRIAL_DAY_TICKS;

    @GameTest(template = "empty", timeoutTicks = MAX_TICKS, batch = "trial_life_44620261210")
    public static void trial_life_44620261210(GameTestHelper helper) {
        run(helper, 44620261210L);
    }

    @GameTest(template = "empty", timeoutTicks = MAX_TICKS, batch = "trial_life_20261206")
    public static void trial_life_20261206(GameTestHelper helper) {
        run(helper, 20261206L);
    }

    @GameTest(template = "empty", timeoutTicks = MAX_TICKS, batch = "trial_life_20261231")
    public static void trial_life_20261231(GameTestHelper helper) {
        run(helper, 20261231L);
    }

    @GameTest(template = "empty", timeoutTicks = MAX_TICKS, batch = "trial_life_river_lakes")
    public static void trial_life_river_lakes(GameTestHelper helper) {
        run(helper, RIVER_LAKES);
    }

    private static void run(GameTestHelper helper, long seed) {
        String selected = System.getProperty("worldbox.trialLife.seed");
        if (selected != null) {
            check(selected.equals(Long.toString(RIVER_LAKES)) || selected.equals("44620261210") || selected.equals("20261206") || selected.equals("20261231"),
                    "未知预登记种子 " + selected);
            if (!selected.equals(Long.toString(seed))) {
                TrialLifeEvidence.skipped(seed);
                helper.succeed();
                return;
            }
        }
        String baseline = System.getProperty("worldbox.trialLife.baselineDays");
        int baselineDays = baseline == null ? 0 : Integer.parseInt(baseline);
        check(baseline == null || baselineDays >= 1 && baselineDays <= SPLIT_DEADLINE,
                "短基线应为 1 至 " + SPLIT_DEADLINE + " 天");
        boolean observeCapital = baselineDays > 0 && Boolean.getBoolean("worldbox.trialLife.observer");

        MinecraftServer server = helper.getLevel().getServer();
        var previous = SandboxParams.get();
        var opening = new TrialOpening();
        TrialLifeEvidence evidence = null;
        TrialLifeObserver observer = null;
        int boardSize = seed == RIVER_LAKES ? 1024 : BOARD_SIZE;
        SandboxParams.set(new SandboxParams(boardSize));
        try {
            GameService.resetForTesting(server);
            ServerLevel sandbox = SandboxLevelFixture.get(server);
            check(sandbox != null, "沙盘维度未就绪");
            SimHost.clearSaved(server);
            SimHost.reset(server);
            checkOutcome(GameService.setRule(server, "worldSeed", Long.toString(seed)));
            checkOutcome(GameService.setRule(server, "startPopulation", Integer.toString(POPULATION)));
            checkOutcome(GameService.setRule(server, "marchSpeedBlocksPerDay", Integer.toString(MARCH_SPEED)));

            GameProfile profile = new GameProfile(new UUID(0L, seed), "TrialLife");
            var cookie = CommonListenerCookie.createInitial(profile, false);
            var host = new ServerPlayer(server, sandbox, profile, cookie.clientInformation());
            UUID id = host.getUUID();
            var lobby = new TrialLobby(id);
            check(lobby.upsertPlayer(id, profile.getName()), "房主未能报名");
            checkOutcome(opening.open(host, lobby));
            check(lobby.chooseRole(id, TrialLobby.Role.PARTICIPANT), "房主未能参战");
            opening.refreshStarts(server, lobby);
            if (seed == RIVER_LAKES && baseline != null) {
                // 保留曾因收割道路中断而断粮的旧首都，优选点改变也要原地复测。
                check(lobby.setStarts(java.util.List.of(new TrialLobby.Start("capital-old", 477, 500))),
                        "无法复测河湖旧起点");
            }
            var recommended = lobby.snapshot().starts().stream().filter(start -> start.id().startsWith("capital-"))
                    .findFirst().orElseThrow(() -> new AssertionError("种子 " + seed + " 没有可达二城的推荐首都"));
            check(lobby.updateProfile(id, "试玩王国", "试玩首都", lobby.snapshot().flagColors().getFirst()),
                    "无法设置试玩王国资料");
            check(lobby.chooseStart(id, recommended.id()), "无法选择推荐首都 " + recommended.id());
            check(lobby.setReady(id, true), "无法确认准备");
            check(lobby.tick(1L).isEmpty(), "试玩倒数尚未结束");
            var entrants = lobby.tick(1L + TrialLobby.COUNTDOWN_MILLIS).orElseThrow();
            checkOutcome(opening.start(server, entrants));
            check(lobby.completeStart(), "试玩大厅未确认开跑");

            SimControl sim = SimHost.control(server);
            var state = GameService.state(server);
            check(GameService.isTrial(server) && state.phase() == GamePhase.RUNNING,
                    "生产试玩未进入 RUNNING");
            check(state.roundSeed() == seed, "地图种子应为 " + seed + "，实际为 " + state.roundSeed());
            check(sim != null && sim.size() == boardSize && sim.day() == 0, "开局棋盘尺寸或日期有误");
            long expectedSimSeed = SimHost.seedOf(server);
            check(sim.seed() == expectedSimSeed, "模拟种子应为 " + expectedSimSeed + "，实际为 " + sim.seed());
            check(sim.speed() == DEFAULT_SPEED && sim.marchSpeed() == MARCH_SPEED && sim.usesPhysicalFood(),
                    "试玩应使用默认倍速、每日行军 4 格和实物粮食");
            int polity = sim.playerPolityId(id.toString());
            check(polity > 0 && sim.polities().size() == 1 && sim.cities().size() == 1, "应从一个王国的一座首都开局");
            var capital = sim.cities().iterator().next();
            check(capital.polityId == polity && capital.x == recommended.x() && capital.z == recommended.z(),
                    "首都没有落在推荐起点");
            check(capital.population == POPULATION && capital.food == INITIAL_FOOD,
                    "开局应为 80 人 400 粮，实际人口 " + capital.population + " 粮 " + capital.food);

            evidence = new TrialLifeEvidence(seed, sim.seed(), polity, capital.id, baselineDays, recommended);
            evidence.logEnvironment(server, sim);
            if (observeCapital) {
                var liveSandbox = SandboxLevelFixture.get(server);
                check(liveSandbox != null, "观察者未找到开局后的沙盘维度");
                observer = new TrialLifeObserver(liveSandbox, seed, capital);
                observer.start();
            }
            evidence.sample(server, sim);
            observe(helper, server, sim, evidence, observer, opening, previous);
        } catch (RuntimeException | AssertionError failure) {
            finish(helper, server, opening, previous, seed, evidence, observer, failure);
        }
    }

    private static void observe(GameTestHelper helper, MinecraftServer server, SimControl sim,
                                TrialLifeEvidence evidence, TrialLifeObserver observer,
                                TrialOpening opening, SandboxParams previous) {
        helper.startSequence().thenExecuteFor(MAX_TICKS - 1, () -> {
            boolean complete;
            try {
                check(SimHost.peek(server) == sim && GameService.isTrial(server)
                                && GameService.state(server).phase() == GamePhase.RUNNING,
                        "观察中试玩或模拟实例发生变化");
                check(sim.speed() == DEFAULT_SPEED && sim.pendingJumpDays() == 0, "观察中速度改变或出现跳日");
                check(sim.usesPhysicalFood(), "观察中关闭了实物粮食");
                boolean dayChanged = evidence.day() != sim.day();
                if (observer != null) observer.sample(sim, dayChanged);
                if (!dayChanged) {
                    evidence.sampleTick(server, sim);
                    return;
                }
                evidence.sample(server, sim);
                complete = evidence.complete(SPLIT_DEADLINE, FOLLOWUP_DAYS, POPULATION);
                if (complete && observer != null) {
                    observer.checkMaterialized();
                    if (evidence.seed() == RIVER_LAKES) evidence.checkObservedCapital();
                }
            } catch (RuntimeException | AssertionError failure) {
                finish(helper, server, opening, previous, evidence.seed(), evidence, observer, failure);
                return;
            }
            if (complete) finish(helper, server, opening, previous, evidence.seed(), evidence, observer, null);
        }).thenExecute(() -> finish(helper, server, opening, previous, evidence.seed(), evidence, observer,
                new AssertionError("试玩到第 " + evidence.day() + " 天仍未完成观察")));
    }

    private static void finish(GameTestHelper helper, MinecraftServer server, TrialOpening opening,
                               SandboxParams previous, long seed, TrialLifeEvidence evidence,
                               TrialLifeObserver observer, Throwable failure) {
        if (evidence != null) evidence.logPeaks();
        try {
            if (observer != null) observer.close();
        } catch (RuntimeException cleanupFailure) {
            if (failure == null) failure = cleanupFailure;
            else failure.addSuppressed(cleanupFailure);
        }
        try {
            opening.close(server);
            if (GameService.isTrial(server)) GameService.end(server);
        } catch (RuntimeException cleanupFailure) {
            if (failure == null) failure = cleanupFailure;
            else failure.addSuppressed(cleanupFailure);
        } finally {
            GameService.resetForTesting(server);
            CityBuilder.forceActive(server, false);
            SimHost.clearSaved(server);
            SimHost.reset(server);
            SandboxParams.set(previous);
        }
        if (failure == null) helper.succeed();
        else {
            TrialLifeEvidence.failure(seed, failure);
            helper.fail("试玩种子 " + seed + "：" + failure.getMessage());
        }
    }

    private static void checkOutcome(GameService.Outcome outcome) {
        check(outcome.ok(), outcome.message());
    }

    static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
