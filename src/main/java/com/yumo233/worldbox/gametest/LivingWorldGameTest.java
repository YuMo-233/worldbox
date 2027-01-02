package com.yumo233.worldbox.gametest;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import com.mojang.authlib.GameProfile;
import com.yumo233.worldbox.ConfigSimSettings;
import com.yumo233.worldbox.build.CityBuilder;
import com.yumo233.worldbox.entity.RiverFish;
import com.yumo233.worldbox.game.GamePhase;
import com.yumo233.worldbox.game.GameService;
import com.yumo233.worldbox.game.RealmMapPreset;
import com.yumo233.worldbox.game.TrialLobby;
import com.yumo233.worldbox.game.TrialOpening;
import com.yumo233.worldbox.sandbox.SandboxLevels;
import com.yumo233.worldbox.sandbox.SandboxParams;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimHost;
import net.minecraft.gametest.framework.GameTestGenerator;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.gametest.framework.TestFunction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.gametest.GameTestHolder;

/** 每次注册一局。由正式服务器 tick 推进，测试只读日结结果。 */
@GameTestHolder("living_world")
public final class LivingWorldGameTest {
    private static final int DAYS = 360;
    private static final int SPEED = 1;
    private static final int TIMEOUT_TICKS = (DAYS + 2) * SimControl.TRIAL_DAY_TICKS;
    private static final int SPECTATOR_AI_NEIGHBORS = 3;
    private static final RealmMapPreset PRESET = RealmMapPreset.RIVER_LAKES;
    private static final UUID HOST = new UUID(0, 1024);

    @GameTestGenerator
    public static List<TestFunction> selectedTest() {
        String group = System.getProperty("worldbox.living.case", "default");
        String testName = switch (group) {
            case "default" -> "default_rules_360_days";
            case "disasters" -> "enabled_disasters_360_days";
            case "spectator" -> "spectator_three_ai_360_days";
            default -> throw new IllegalArgumentException("worldbox.living.case 只接受 default、disasters、spectator，收到 " + group);
        };
        return List.of(new TestFunction("living_world_" + group, "livingworldgametest." + testName,
                "living_world:empty", TIMEOUT_TICKS, 0L, true, helper -> run(helper, group)));
    }

    private static void run(GameTestHelper helper, String group) {
        if (!(helper.getLevel().getServer() instanceof GameTestServer server)) {
            helper.fail("整盘长测只允许在独立 GameTest 服务端运行");
            return;
        }
        long startNanos = System.nanoTime();
        SandboxParams previous = SandboxParams.get();
        var opening = new TrialOpening();
        var ecology = new RiverObservation();
        LivingWorldEvidence evidence = null;
        try {
            SimControl sim = open(server, opening, group);
            var settings = new ConfigSimSettings();
            check(settings.creatureRosterCap() > 0 && settings.creatureRespawnPerDay() > 0 && settings.banditRaidEnabled(),
                    "正式配置关闭了野兽补种或自动袭城，无法开始生态长测");
            sim.creatures().configure(settings.creatureRosterCap(), settings.creatureAiPeriodTicks(),
                    settings.creatureRespawnPerDay(), settings.banditRaidEnabled(),
                    settings.banditRaidMinDay(), settings.banditRaidIntervalDays());
            ecology.open(server);
            evidence = new LivingWorldEvidence(server, sim, group, settings);
            evidence.sampleDay(server, sim, 0);
            observe(helper, server, opening, ecology, previous, sim, evidence, group, startNanos);
        } catch (RuntimeException | AssertionError failure) {
            finish(helper, server, opening, ecology, previous, evidence, group, failure);
        }
    }

    private static SimControl open(MinecraftServer server, TrialOpening opening, String group) {
        boolean spectator = group.equals("spectator");
        boolean disasters = group.equals("disasters");
        GameService.resetForTesting(server);
        SandboxParams.set(new SandboxParams(512));
        var sandbox = SandboxLevelFixture.get(server);
        check(sandbox != null, "缺少沙盘维度");
        SimHost.clearSaved(server);
        SimHost.reset(server);
        check(SimHost.startEmpty(server) != null, "无法准备选图前的空棋盘");

        var profile = new GameProfile(HOST, "LivingWorld");
        var cookie = CommonListenerCookie.createInitial(profile, false);
        var host = new ServerPlayer(server, sandbox, profile, cookie.clientInformation());
        int expectedAi = spectator ? SPECTATOR_AI_NEIGHBORS : RealmMapPreset.DEFAULT_AI_NEIGHBORS;
        check(expectedAi > 0, "正式默认预设缺少 AI 邻国");
        var lobby = new TrialLobby(HOST, PRESET, expectedAi);
        check(lobby.upsertPlayer(HOST, profile.getName()), "房主未能报名");
        checkOutcome(opening.open(host, lobby));
        var role = spectator ? TrialLobby.Role.SPECTATOR : TrialLobby.Role.PARTICIPANT;
        check(lobby.chooseRole(HOST, role), "房主未能选择 " + role);
        opening.refreshStarts(server, lobby);
        var snapshot = lobby.snapshot();
        check(snapshot.aiNeighbors() == expectedAi, "AI 席位不足，期望 " + expectedAi + "，实际 " + snapshot.aiNeighbors());
        TrialLobby.Start capital = null;
        if (!spectator) {
            check(!snapshot.starts().isEmpty(), "缺少可选的真人首都");
            capital = snapshot.starts().getFirst();
            check(lobby.updateProfile(HOST, "长测王国", "长测首都", snapshot.flagColors().getFirst()), "无法确认王国资料");
            check(lobby.chooseStart(HOST, capital.id()), "无法选择推荐首都");
            check(lobby.setReady(HOST, true), "无法确认准备");
        }
        check(lobby.tick(1L).isEmpty(), "正式开局倒数提前结束");
        var entrants = lobby.tick(1L + TrialLobby.COUNTDOWN_MILLIS).orElseThrow();
        var participants = spectator ? List.<String>of() : List.of(HOST.toString());
        check(entrants.stream().map(entrant -> entrant.id().toString()).toList().equals(participants), "开局倒数交出的真人名单不符");
        checkOutcome(opening.start(server, entrants));
        check(lobby.completeStart(), "大厅未确认开局");
        if (disasters) checkOutcome(GameService.setRule(server, "autoDisasters", "true"));

        SimControl sim = SimHost.control(server);
        var state = GameService.state(server);
        check(GameService.isTrial(server) && state.phase() == GamePhase.RUNNING, "正式试玩未进入 RUNNING");
        check(PRESET.id().equals(state.mapPreset()) && state.roundSeed() == PRESET.seed()
                        && state.boardSize() == PRESET.size() && sim.size() == PRESET.size(), "正式河湖预设没有生效");
        check(sim.day() == 0 && sim.speed() == SPEED && sim.usesPhysicalFood(), "应从第 0 日以 1 倍速启用实物粮");
        check(state.participants().equals(participants), "正式试玩的真人名单不符");
        int player = sim.playerPolityId(HOST.toString());
        check(sim.polities().size() == participants.size() + expectedAi && sim.cities().size() == sim.polities().size()
                        && sim.polities().stream().filter(polity -> polity.playerUuid.isEmpty()).count() == expectedAi,
                "开局王国、城市或 AI 首都数量不符");
        if (capital == null) {
            check(player <= 0, "全旁观组出现房主王国");
        } else {
            check(player > 0, "缺少真人王国");
            var playerCapital = sim.city(sim.polity(player).capitalCityId);
            check(playerCapital != null && playerCapital.x == capital.x() && playerCapital.z == capital.z(), "真人首都坐标不符");
        }
        check(SimHost.autoDisastersEnabled(server) == disasters, "自然灾害实际开关与分组不一致");
        return sim;
    }

    private static void observe(GameTestHelper helper, MinecraftServer server, TrialOpening opening,
                                RiverObservation ecology, SandboxParams previous, SimControl sim,
                                LivingWorldEvidence evidence, String group, long startNanos) {
        // 三 AI 同时经营。原 10 分钟要求持续 288 刻/秒，早于 360 日就截断了观测。
        int timeoutSeconds = group.equals("spectator") ? 1_200 : 600;
        long timeoutNanos = TimeUnit.SECONDS.toNanos(timeoutSeconds);
        helper.startSequence().thenExecuteFor(TIMEOUT_TICKS - 1, () -> {
            boolean complete;
            try {
                if (System.nanoTime() - startNanos >= timeoutNanos) {
                    throw new AssertionError("单组超过 " + timeoutSeconds + " 秒，最后观察到第 " + evidence.day() + " 天");
                }
                check(SimHost.peek(server) == sim && GameService.isTrial(server)
                                && GameService.state(server).phase() == GamePhase.RUNNING, "观察中的试玩已被替换或结束");
                check(sim.speed() == SPEED && sim.pendingJumpDays() == 0, "观察中变速或出现跳日");
                check(SimHost.autoDisastersEnabled(server) == group.equals("disasters"), "观察中自然灾害开关变化");
                check(!group.equals("spectator") || GameService.state(server).participants().isEmpty(), "全旁观组出现真人参战");
                evidence.observeTick(server, sim);
                complete = evidence.day() == DAYS && sim.autoDisasterPending() == 0;
                if (complete) {
                    evidence.verify(DAYS);
                    check(System.nanoTime() - startNanos < timeoutNanos, "单组用时超过 " + timeoutSeconds + " 秒");
                }
            } catch (RuntimeException | AssertionError failure) {
                finish(helper, server, opening, ecology, previous, evidence, group, failure);
                return;
            }
            if (complete) finish(helper, server, opening, ecology, previous, evidence, group, null);
        }).thenExecute(() -> finish(helper, server, opening, ecology, previous, evidence, group,
                new AssertionError("等待正式日结超时，最后观察到第 " + evidence.day() + " 天")));
    }

    private static void finish(GameTestHelper helper, MinecraftServer server, TrialOpening opening,
                               RiverObservation ecology, SandboxParams previous, LivingWorldEvidence evidence,
                               String group, Throwable failure) {
        try {
            try {
                try {
                    try {
                        if (evidence != null) evidence.close();
                    } finally {
                        ecology.close();
                    }
                } finally {
                    opening.close(server);
                    if (GameService.isTrial(server) && GameService.state(server).phase() == GamePhase.RUNNING) {
                        checkOutcome(GameService.end(server));
                    }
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
        if (failure == null) {
            evidence.logSuccess();
            helper.succeed();
        } else {
            LivingWorldEvidence.logFailure(group, evidence, failure);
            helper.fail("长测 case=" + group + "：" + failure.getMessage());
        }
    }

    private static void checkOutcome(GameService.Outcome outcome) {
        check(outcome.ok(), outcome.message());
    }

    static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    /** 河湖固定鱼巢需要区块加载与玩家范围内的实体 tick。观察者没有网络客户端。 */
    private static final class RiverObservation {
        private static final int X = 379;
        private static final int Z = 501;
        private static final ChunkPos HOME = new ChunkPos(X >> 4, Z >> 4);
        private static final TicketType<ChunkPos> TICKET =
                TicketType.create("living_world_river", Comparator.comparingLong(ChunkPos::toLong));

        private final List<ChunkPos> forcedChunks = new ArrayList<>();
        private ServerLevel level;
        private FakePlayer observer;
        private boolean previousMobSpawning;

        void open(MinecraftServer server) {
            level = SandboxLevels.level(server);
            check(level != null, "河鱼观察缺少已开放的棋盘");
            var mobSpawning = level.getGameRules().getRule(GameRules.RULE_DOMOBSPAWNING);
            previousMobSpawning = mobSpawning.get();
            mobSpawning.set(true, server);
            RiverFish.enableGameTestReplenishment(level, true);
            level.getChunkSource().addRegionTicket(TICKET, HOME, 3, HOME);
            for (int z = HOME.z - 1; z <= HOME.z + 1; z++) {
                for (int x = HOME.x - 1; x <= HOME.x + 1; x++) {
                    if (level.setChunkForced(x, z, true)) forcedChunks.add(new ChunkPos(x, z));
                    level.getChunk(x, z);
                }
            }
            observer = new FakePlayer(level, new GameProfile(new UUID(1, 1024), "LivingRiverWatch"));
            observer.setGameMode(GameType.CREATIVE);
            observer.setNoGravity(true);
            observer.moveTo(X + 0.5, SandboxParams.SEA_LEVEL + 11, Z + 0.5, 0, 0);
            level.addNewPlayer(observer);
            check(level.players().contains(observer), "河鱼观察者未能加入沙盘");
        }

        void close() {
            if (level == null) return;
            try {
                if (observer != null && level.players().contains(observer)) {
                    level.removePlayerImmediately(observer, Entity.RemovalReason.DISCARDED);
                }
                level.getChunkSource().removeRegionTicket(TICKET, HOME, 3, HOME);
                forcedChunks.forEach(chunk -> level.setChunkForced(chunk.x, chunk.z, false));
            } finally {
                RiverFish.enableGameTestReplenishment(level, false);
                level.getGameRules().getRule(GameRules.RULE_DOMOBSPAWNING).set(previousMobSpawning, level.getServer());
            }
        }
    }
}
