package com.yumo233.worldbox.gametest;

import java.util.List;
import java.util.UUID;

import com.mojang.authlib.GameProfile;
import com.yumo233.worldbox.advisor.AiActionService;
import com.yumo233.worldbox.build.CityBuilder;
import com.yumo233.worldbox.entity.ResidentEntityService;
import com.yumo233.worldbox.game.GamePhase;
import com.yumo233.worldbox.game.GameService;
import com.yumo233.worldbox.game.RealmMapPreset;
import com.yumo233.worldbox.game.TrialLobby;
import com.yumo233.worldbox.game.TrialOpening;
import com.yumo233.worldbox.net.AiActionPayload;
import com.yumo233.worldbox.sandbox.SandboxLevels;
import com.yumo233.worldbox.sandbox.SandboxParams;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.CivicJob;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimHost;
import net.minecraft.gametest.framework.GameTestGenerator;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.gametest.framework.TestFunction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.GameType;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** 用独立棋盘重放同一个正式开局，检验停伐如何传到实际工地。 */
@GameTestHolder("living_choice")
public final class LivingChoiceGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("worldbox-gametest");
    private static final RealmMapPreset MAP = RealmMapPreset.RIVER_LAKES;
    private static final int POPULATION = 80;
    private static final int FOOD = 400;
    private static final int WAIT_DAYS = 36;
    private static final int FOLLOW_UP_TICKS = 14 * SimControl.TRIAL_DAY_TICKS;
    private static final int ROUND_TICKS = (WAIT_DAYS + 16) * SimControl.TRIAL_DAY_TICKS;
    private static final GameProfile HOST = new GameProfile(new UUID(0, 2148), "LivingChoice");

    @GameTestGenerator
    public static List<TestFunction> selectedTest() {
        String group = System.getProperty("worldbox.living.choice", "paired");
        List<Boolean> runs = switch (group) {
            case "paired" -> List.of(false, true);
            case "control" -> List.of(false);
            case "pause" -> List.of(true);
            default -> throw new IllegalArgumentException("living_choice 分组为 paired、control 或 pause，收到 " + group);
        };
        int timeout = ROUND_TICKS * runs.size();
        return List.of(new TestFunction("living_choice_" + group, "livingchoicegametest." + group,
                "living_choice:empty", timeout, 0L, true, helper -> run(helper, runs, timeout)));
    }

    private static void run(GameTestHelper helper, List<Boolean> runs, int timeout) {
        require(helper.getLevel().getServer() instanceof GameTestServer, "需要独立 GameTest 服务端");
        var experiment = new Experiment(helper, runs);
        helper.startSequence().thenExecuteFor(timeout - 1, experiment::tick)
                .thenExecute(() -> experiment.finish(new AssertionError("停伐观察超时")));
    }

    private static final class Experiment {
        private final GameTestHelper helper;
        private final MinecraftServer server;
        private final List<Boolean> runs;
        private final SandboxParams previous = SandboxParams.get();
        private final TrialOpening opening = new TrialOpening();
        private Round round;
        private LivingChoiceEvidence.Result control;
        private Opening priorOpening;
        private int nextRun;

        Experiment(GameTestHelper helper, List<Boolean> runs) {
            this.helper = helper;
            this.server = helper.getLevel().getServer();
            this.runs = runs;
        }

        void tick() {
            try {
                if (round == null) {
                    round = open(runs.get(nextRun));
                    return;
                }
                if (!round.tick()) return;
                var result = round.evidence.result();
                if (!round.pause) control = result;
                if (round.pause && control != null) LivingChoiceEvidence.compare(control, result);
                closeRound();
                if (++nextRun == runs.size()) finish(null);
            } catch (RuntimeException | AssertionError failure) {
                finish(failure);
            }
        }

        private Round open(boolean pause) {
            GameService.resetForTesting(server);
            SandboxParams.set(new SandboxParams(MAP.size()));
            ServerLevel previousLevel = SandboxLevelFixture.get(server);
            require(previousLevel != null, "缺少沙盘维度");
            SimHost.clearSaved(server);
            SimHost.reset(server);
            require(SimHost.startEmpty(server) != null, "选图前空棋盘未就绪");
            check(GameService.setRule(server, "startPopulation", Integer.toString(POPULATION)));
            var lobby = new TrialLobby(HOST.getId(), MAP, RealmMapPreset.DEFAULT_AI_NEIGHBORS);
            require(lobby.upsertPlayer(HOST.getId(), HOST.getName()), "房主未能报名");
            check(opening.open(player(server, previousLevel), lobby));
            var level = SandboxLevels.level(server);
            require(level != null && level != previousLevel, "正式预设没有新建棋盘");
            require(lobby.chooseRole(HOST.getId(), TrialLobby.Role.PARTICIPANT), "房主未能参战");
            opening.refreshStarts(server, lobby);
            var snapshot = lobby.snapshot();
            var start = snapshot.starts().stream().filter(site -> site.id().startsWith("capital-")).findFirst()
                    .orElseThrow(() -> new AssertionError("缺少正式推荐首都"));
            require(lobby.updateProfile(HOST.getId(), "观测试玩", "观测首都", snapshot.flagColors().getFirst()),
                    "无法设置王国资料");
            require(lobby.chooseStart(HOST.getId(), start.id()) && lobby.setReady(HOST.getId(), true), "无法选择推荐点");
            require(lobby.tick(1L).isEmpty(), "报名倒数提前结束");
            check(opening.start(server, lobby.tick(1L + TrialLobby.COUNTDOWN_MILLIS).orElseThrow()));
            require(lobby.completeStart(), "报名未完成开局");

            var sim = SimHost.control(server);
            var state = GameService.state(server);
            require(GameService.isTrial(server) && state.phase() == GamePhase.RUNNING, "试玩未进入进行中");
            require(sim != null && sim.size() == MAP.size() && state.roundSeed() == MAP.seed()
                            && MAP.id().equals(state.mapPreset()), "正式河湖棋盘未生效");
            require(sim.day() == 0 && sim.speed() == 1 && sim.usesPhysicalFood(), "应从第 0 日以 1 倍速开启实物生产");
            int owner = sim.playerPolityId(HOST.getId().toString());
            require(owner > 0 && sim.polity(owner) != null, "缺少真人王国");
            var city = sim.city(sim.polity(owner).capitalCityId);
            require(city != null && city.x == start.x() && city.z == start.z(), "首都未落在推荐点");
            require(city.population == POPULATION && city.food == FOOD, "开局应为 80 人和 400 粮");
            var signature = new Opening(sim.seed(), state.roundSeed(), sim.size(), start.id(), city.x, city.z,
                    city.population, city.food, city.wood, city.stone, SandboxLevels.boardFolder(server),
                    sim.polities().size());
            if (priorOpening != null) {
                require(!priorOpening.folder().equals(signature.folder())
                                && priorOpening.withFolder(signature.folder()).equals(signature),
                        "两组棋盘未独立或开局参数不一致：" + priorOpening + " / " + signature);
            }
            priorOpening = signature;
            LOGGER.info("[living-choice] group={} opening={}", pause ? "pause" : "control", signature);
            round = new Round(server, level, sim, city, pause);
            round.startObserver();
            return round;
        }

        private void closeRound() {
            if (round != null) round.closeObserver();
            round = null;
            opening.close(server);
            if (GameService.isTrial(server) && GameService.state(server).phase() == GamePhase.RUNNING) {
                check(GameService.end(server));
            }
        }

        void finish(Throwable failure) {
            try {
                try {
                    closeRound();
                } finally {
                    GameService.resetForTesting(server);
                    SimHost.clearSaved(server);
                    SimHost.reset(server);
                    SandboxParams.set(previous);
                }
            } catch (RuntimeException | AssertionError cleanup) {
                if (failure == null) failure = cleanup;
                else failure.addSuppressed(cleanup);
            }
            if (failure == null) {
                helper.succeed();
            } else {
                LOGGER.error("[living-choice] experiment failed", failure);
                helper.fail("停伐观察失败：" + failure.getMessage());
            }
        }
    }

    private record Opening(long simSeed, long terrainSeed, int size, String start, int x, int z,
                           int population, int food, int wood, int stone, String folder, int polities) {
        Opening withFolder(String replacement) {
            return new Opening(simSeed, terrainSeed, size, start, x, z, population, food, wood, stone, replacement, polities);
        }
    }

    private static final class Round {
        private final MinecraftServer server;
        private final ServerLevel level;
        private final SimControl sim;
        private final City city;
        private final int owner;
        private final boolean pause;
        private final LivingChoiceEvidence evidence;
        private final int startedAt;
        private FakePlayer observer;
        private int decisionAt = -1;

        Round(MinecraftServer server, ServerLevel level, SimControl sim, City city, boolean pause) {
            this.server = server;
            this.level = level;
            this.sim = sim;
            this.city = city;
            this.owner = city.polityId;
            this.pause = pause;
            this.startedAt = server.getTickCount();
            this.evidence = new LivingChoiceEvidence(level, city, pause ? "pause" : "control");
        }

        void startObserver() {
            observer = new FakePlayer(level, new GameProfile(new UUID(1, 2148), "ChoiceWatch"));
            observer.setGameMode(GameType.SPECTATOR);
            observer.moveTo(city.x + 0.5, SandboxParams.get().seaLevel() + 32.0, city.z + 0.5, 0.0f, 60.0f);
            level.addNewPlayer(observer);
            require(level.players().contains(observer) && observer.isSpectator()
                            && SandboxParams.get().nearEntities(observer.getEyeY()), "固定近景旁观者未就绪");
        }

        void closeObserver() {
            if (observer != null && !observer.isRemoved()) level.removePlayerImmediately(observer, Entity.RemovalReason.DISCARDED);
        }

        boolean tick() {
            require(SimHost.peek(server) == sim && GameService.state(server).phase() == GamePhase.RUNNING
                            && sim.speed() == 1 && sim.pendingJumpDays() == 0, "试玩中断、变速或被替换");
            require(sim.city(city.id) == city && city.polityId == owner && city.population > 0, "被观察首都已易主或消失");
            int elapsed = server.getTickCount() - startedAt;
            evidence.trackWood(sim);
            if (decisionAt < 0 && "paired".equals(System.getProperty("worldbox.living.choice", "paired"))) {
                // 固定到首个真实服务端刻，避免两盘因寻路耗时相差数日。单独组仍测工作中撤单。
                decisionAt = elapsed;
                evidence.decision(sim, elapsed, null);
                if (pause) pauseWood();
            } else if (decisionAt < 0) {
                require(sim.day() < WAIT_DAYS, "第 " + sim.day() + " 日仍未观察到为工地备料的自动伐木");
                var job = evidence.workingJob(sim);
                // 营火建成后已有住宅备料需求，此时第一批伐木可能早于住宅图纸。
                if (job != null && CityBuilder.materialDemand(server, city.id).wood() > city.wood
                        && CityBuilder.placedOf(server, city.id) > 0
                        && ResidentEntityService.residentsIn(level).stream().anyMatch(resident ->
                            resident.isAlive() && resident.getCityId() == city.id)) {
                    decisionAt = elapsed;
                    evidence.decision(sim, elapsed, job);
                    if (pause) pauseWood();
                }
            }
            if (elapsed % SimControl.TRIAL_HOUR_TICKS == 0) evidence.observe(sim, elapsed);
            if (decisionAt < 0) return false;
            var town = sim.civic().town(city.id);
            require((town != null && town.stopWood) == pause, "停伐状态与分组不一致");
            if (elapsed - decisionAt < FOLLOW_UP_TICKS) return false;
            evidence.complete(sim, elapsed, pause);
            return true;
        }

        private void pauseWood() {
            String round = Integer.toString(GameService.state(server).round());
            // TrialCouncil 发出的结构化命令。GameTest 提供执行中的模拟，复用服务端权限、解析和回执。
            var payload = new AiActionPayload(1, "civic_structured_v1", List.of(round, Integer.toString(owner),
                    "stop_wood", Integer.toString(city.id), "请暂停伐木"));
            var reply = AiActionService.handle(server, player(server, level), sim, payload);
            LOGGER.info("[living-choice] group=pause city={} day={} accepted={} receipt={}",
                    city.id, sim.day(), reply.ok(), reply.message());
            require(reply.ok(), "玩家停止伐木命令被拒：" + reply.message());
        }
    }

    private static ServerPlayer player(MinecraftServer server, ServerLevel level) {
        var cookie = CommonListenerCookie.createInitial(HOST, false);
        return new ServerPlayer(server, level, HOST, cookie.clientInformation());
    }

    private static void check(GameService.Outcome outcome) {
        require(outcome.ok(), outcome.message());
    }

    static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
