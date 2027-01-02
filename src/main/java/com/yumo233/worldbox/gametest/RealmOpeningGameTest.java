package com.yumo233.worldbox.gametest;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.mojang.authlib.GameProfile;
import com.yumo233.worldbox.build.CityBuilder;
import com.yumo233.worldbox.game.GamePhase;
import com.yumo233.worldbox.game.GameSavedData;
import com.yumo233.worldbox.game.GameService;
import com.yumo233.worldbox.game.RealmMapPreset;
import com.yumo233.worldbox.game.TrialLobby;
import com.yumo233.worldbox.game.TrialOpening;
import com.yumo233.worldbox.sandbox.AtomicSave;
import com.yumo233.worldbox.sandbox.SandboxLevels;
import com.yumo233.worldbox.sandbox.SandboxParams;
import com.yumo233.worldbox.sandbox.SimSaveRecovery;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.Polity;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimHost;
import com.yumo233.worldbox.sim.SimStateRecord;
import com.yumo233.worldbox.worldgen.SandboxChunkGenerator;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** 每个用例独占一个批次，使用正式选图流程创建自己的棋盘。 */
@GameTestHolder("realm_opening")
@PrefixGameTestTemplate(false)
public final class RealmOpeningGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("worldbox-gametest");
    private static final int RIVER_LAKES_SIZE = 1024;
    private static final long RIVER_LAKES_SEED = -3494143369340598645L;
    private static final UUID HOST = new UUID(0, 1);
    private static final UUID GUEST = new UUID(0, 2);
    private static final UUID SPECTATOR = new UUID(0, 3);

    @GameTest(template = "empty", batch = "realm_opening_default", timeoutTicks = 200)
    public static void river_lakes_default_and_stability(GameTestHelper helper) {
        run(helper, "river_lakes_default_and_stability", (server, opening) -> {
            int ai = RealmMapPreset.DEFAULT_AI_NEIGHBORS;
            check(ai == 1, "正式选图默认应带一个 AI 邻国");
            TrialLobby first = open(server, opening, ai);
            BlockPos water = checkRiverWater(SandboxLevels.level(server));
            chooseRole(first, HOST, TrialLobby.Role.PARTICIPANT);
            StartedRound original = start(server, opening, first, List.of(HOST), 1);
            ServerLevel originalLevel = SandboxLevels.level(server);
            checkOutcome(GameService.end(server));

            TrialLobby second = open(server, opening, ai);
            chooseRole(second, HOST, TrialLobby.Role.PARTICIPANT);
            StartedRound replay = start(server, opening, second, List.of(HOST), 1);
            check(SandboxLevels.level(server) != originalLevel && !original.folder().equals(replay.folder()),
                    "重选同一预制图应创建独立的沙盘维度与存档目录");
            check(original.simSeed() == replay.simSeed() && original.starts().equals(replay.starts())
                            && original.capitals().equals(replay.capitals()),
                    "相同预制图和报名选择的模拟种子、候选或落城结果不一致");
            logRound("river_lakes_default_and_stability", 1, 1, replay,
                    "water=" + water.toShortString() + " day=0 refreshStable=true replayStable=true isolatedBoards=true");
        });
    }

    @GameTest(template = "empty", batch = "realm_opening_multiple", timeoutTicks = 200)
    public static void multiple_ai_yield_to_humans(GameTestHelper helper) {
        run(helper, "multiple_ai_yield_to_humans", (server, opening) -> {
            TrialLobby lobby = open(server, opening, 3);
            check(lobby.upsertPlayer(GUEST, "RealmGuest"), "第二位真人未能报名");
            chooseRole(lobby, HOST, TrialLobby.Role.PARTICIPANT);
            chooseRole(lobby, GUEST, TrialLobby.Role.PARTICIPANT);
            int capacity = lobby.snapshot().participantLimit();
            List<UUID> extraHumans = new ArrayList<>();
            for (int seat = 2; seat < capacity; seat++) {
                UUID player = new UUID(1, seat);
                check(lobby.upsertPlayer(player, "Seat" + seat), "满员测试未能增加真人");
                chooseRole(lobby, player, TrialLobby.Role.PARTICIPANT);
                extraHumans.add(player);
            }
            check(lobby.snapshot().requestedAiNeighbors() == 3 && lobby.aiNeighbors() == 0,
                    "真人坐满时，AI 配额应让出全部席位");
            for (UUID player : extraHumans) {
                check(lobby.removePlayer(player), "满员测试未能释放席位");
            }
            check(lobby.aiNeighbors() == 3, "释放席位后应恢复三个 AI 配额");

            StartedRound round = start(server, opening, lobby, List.of(HOST, GUEST), 3);
            logRound("multiple_ai_yield_to_humans", 2, 3, round,
                    "humanCapacity=" + capacity + " aiAtCapacity=0 humanChoicesKept=true startingRulesEqual=true");
        });
    }

    @GameTest(template = "empty", batch = "realm_opening_zero", timeoutTicks = 200)
    public static void zero_ai_and_spectators(GameTestHelper helper) {
        run(helper, "zero_ai_and_spectators", (server, opening) -> {
            TrialLobby lobby = open(server, opening, 0);
            check(lobby.upsertPlayer(SPECTATOR, "RealmSpectator"), "旁观者未能加入大厅");
            chooseRole(lobby, HOST, TrialLobby.Role.SPECTATOR);
            chooseRole(lobby, SPECTATOR, TrialLobby.Role.SPECTATOR);
            opening.refreshStarts(server, lobby);
            check(lobby.snapshot().starts().isEmpty() && lobby.tick(1).isEmpty()
                            && lobby.tick(1 + TrialLobby.COUNTDOWN_MILLIS).isEmpty(),
                    "全员旁观时应无候选首都，也不能开始倒数或开局");
            chooseRole(lobby, HOST, TrialLobby.Role.PARTICIPANT);
            opening.refreshStarts(server, lobby);
            var start = lobby.snapshot().starts().getFirst();
            check(!lobby.chooseStart(SPECTATOR, start.id()) && !lobby.setReady(SPECTATOR, true),
                    "旁观者不能占用首都或确认参战");

            StartedRound round = start(server, opening, lobby, List.of(HOST), 0);
            SimControl sim = SimHost.control(server);
            check(sim.playerPolityId(SPECTATOR.toString()) == 0, "旁观者不应绑定王国");
            logRound("zero_ai_and_spectators", 1, 0, round,
                    "spectators=1 spectatorPolity=0 allSpectatorsBlocked=true");
        });
    }

    @GameTest(template = "empty", batch = "realm_opening_ai_only", timeoutTicks = 200)
    public static void all_spectators_with_ai(GameTestHelper helper) {
        run(helper, "all_spectators_with_ai", (server, opening) -> {
            TrialLobby lobby = open(server, opening, 2);
            check(lobby.upsertPlayer(SPECTATOR, "RealmSpectator"), "旁观者未能加入大厅");
            chooseRole(lobby, HOST, TrialLobby.Role.SPECTATOR);
            check(lobby.tick(1).isEmpty() && lobby.snapshot().phase() == TrialLobby.Phase.ROLES,
                    "仍有人未选身份时不能进入倒数");
            chooseRole(lobby, SPECTATOR, TrialLobby.Role.SPECTATOR);

            StartedRound round = start(server, opening, lobby, List.of(), 2);
            SimControl sim = SimHost.control(server);
            check(round.starts().isEmpty() && sim.currentState().players.isEmpty() && sim.playerPolityId() == 0,
                    "纯旁观局不应有真人候选点或归属王国");
            logRound("all_spectators_with_ai", 0, 2, round, "spectators=2 playerPolity=0");
        });
    }

    @GameTest(template = "empty", batch = "realm_opening_replacement", timeoutTicks = 400)
    public static void cancel_replacement_preserves_saved_round(GameTestHelper helper) {
        run(helper, "cancel_replacement_preserves_saved_round", (server, opening) -> {
            TrialLobby first = open(server, opening, 0);
            chooseRole(first, HOST, TrialLobby.Role.PARTICIPANT);
            StartedRound old = start(server, opening, first, List.of(HOST), 0);
            ServerLevel oldBoard = SandboxLevels.level(server);
            int capitalId = old.capitals().getFirst().cityId();
            int storedFood = 627;
            SimHost.control(server).city(capitalId).food = storedFood;
            BlockPos marker = new BlockPos(RIVER_LAKES_SIZE / 2 + 128, oldBoard.getMaxBuildHeight() - 8,
                    RIVER_LAKES_SIZE / 2);
            check(oldBoard.setBlockAndUpdate(marker, Blocks.GOLD_BLOCK.defaultBlockState()), "未能放下旧棋盘标记");
            checkOutcome(GameService.end(server));
            int oldRound = GameService.state(server).round();

            open(server, opening, 0);
            ServerLevel cancelledBoard = SandboxLevels.level(server);
            String cancelledFolder = SandboxLevels.boardFolder(server);
            check(cancelledBoard != oldBoard && !cancelledFolder.equals(old.folder()), "准备大厅重用了旧棋盘");
            check(!cancelledBoard.getBlockState(marker).is(Blocks.GOLD_BLOCK), "旧棋盘方块渗入预览地图");
            check(SimHost.control(server).cities().isEmpty(), "准备大厅出现了上局的城市");
            check(SimHost.saveNow(server) < 0, "手动落盘未拒绝保存准备大厅");
            SimHost.onServerStopping(new ServerStoppingEvent(server));
            checkSavedRound(server, old.folder(), oldRound, GamePhase.ENDED, storedFood);

            opening.close(server);
            check(!GameService.preparingReplacement(server) && SandboxLevels.level(server) == oldBoard
                            && SandboxLevels.boardFolder(server).equals(old.folder())
                            && SandboxParams.get().size() == RIVER_LAKES_SIZE,
                    "取消后未切回上一局的原棋盘和尺寸");
            check(oldBoard.getBlockState(marker).is(Blocks.GOLD_BLOCK)
                            && SimHost.control(server).city(capitalId).food == storedFood,
                    "取消后没有找回旧棋盘方块和粮仓");
            checkSavedRound(server, old.folder(), oldRound, GamePhase.ENDED, storedFood);

            TrialLobby retry = open(server, opening, 0);
            chooseRole(retry, HOST, TrialLobby.Role.PARTICIPANT);
            StartedRound running = start(server, opening, retry, List.of(HOST), 0);
            check(!running.folder().equals(old.folder()) && !running.folder().equals(cancelledFolder),
                    "确认新局时没有启用独立棋盘");
            checkSavedRound(server, running.folder(), oldRound + 1, GamePhase.RUNNING, 400);
            logRound("cancel_replacement_preserves_saved_round", 1, 0, running,
                    "cancelRestoredBoard=true gameFilePreserved=true simFilesPreserved=true replacementPublished=true");
        });
    }

    private static void checkSavedRound(MinecraftServer server, String folder, int round, GamePhase phase, int food) {
        server.overworld().getDataStorage().save();
        net.neoforged.neoforge.common.IOUtilities.waitUntilIOWorkerComplete();
        var root = server.getWorldPath(LevelResource.ROOT);
        var gameFile = root.resolve("data").resolve(GameSavedData.NAME + ".dat");
        try {
            var gameTag = NbtIo.readCompressed(gameFile, NbtAccounter.unlimitedHeap()).getCompound("data");
            var state = GameSavedData.load(gameTag, server.registryAccess()).state();
            check(state.phase() == phase && state.round() == round && state.boardFolder().equals(folder),
                    "重读对局主档时阶段、回合或棋盘目录不一致");
            var simTag = NbtIo.readCompressed(SimSaveRecovery.dataFile(root), NbtAccounter.unlimitedHeap())
                    .getCompound("data");
            var primary = SimStateRecord.decode(simTag.getByteArray("state"));
            var mirrorFile = AtomicSave.readChecked(SimSaveRecovery.mirrorFile(root));
            var mirror = SimStateRecord.decode(mirrorFile.data());
            check(primary.cities.size() == 1 && primary.cities.getFirst().food() == food
                            && !mirrorFile.rolledBack() && mirror.cities.size() == 1 && mirror.cities.getFirst().food() == food,
                    "重读模拟主档或原子副本时粮仓与已保存对局不一致");
        } catch (IOException io) {
            throw new IllegalStateException("无法读取测试存档", io);
        }
    }

    private static TrialLobby open(MinecraftServer server, TrialOpening opening, int aiCount) {
        // 刻意让首局选图前的尺寸不同，重开时保留上一局尺寸。
        if (GameService.state(server).phase() == GamePhase.IDLE) SandboxParams.set(new SandboxParams(512));
        var level = SandboxLevelFixture.get(server);
        check(level != null, "GameTest 未挂载沙盘维度");
        var profile = new GameProfile(HOST, "RealmHost");
        var cookie = CommonListenerCookie.createInitial(profile, false);
        var host = new ServerPlayer(server, level, profile, cookie.clientInformation());
        var preset = RealmMapPreset.find("river_lakes").orElseThrow();
        var lobby = new TrialLobby(HOST, preset, aiCount);
        check(lobby.upsertPlayer(HOST, profile.getName()), "房主未能报名");
        if (GameService.state(server).phase() == GamePhase.IDLE) {
            // 测试服务端可能已自动生成试玩夹具。首局选图前恢复成全新档的空盘。
            SimHost.clearSaved(server);
            SimHost.reset(server);
            check(SimHost.startEmpty(server) != null, "GameTest 未能准备选图前的空模拟");
        }
        checkOutcome(opening.open(host, lobby));

        var state = GameService.state(server);
        check(state.phase() == GamePhase.PLACING && GameService.isTrial(server), "应进入正式选点阶段");
        check(state.mapPreset().equals("river_lakes") && state.roundSeed() == RIVER_LAKES_SEED
                        && SandboxLevels.builtSeed(server) == RIVER_LAKES_SEED,
                "棋盘应使用正式河湖标识和固定种子");
        check(state.boardSize() == RIVER_LAKES_SIZE && SandboxParams.get().size() == RIVER_LAKES_SIZE,
                "河湖预制应打开 1024 格棋盘");
        check(!state.boardFolder().isBlank() && state.boardFolder().equals(SandboxLevels.boardFolder(server)),
                "本局应记录实际打开的独立棋盘目录");
        var generator = SandboxLevels.level(server).getChunkSource().getGenerator();
        check(generator instanceof SandboxChunkGenerator sandbox && sandbox.boardTerrain() != null
                        && sandbox.boardTerrain().seed() == RIVER_LAKES_SEED
                        && sandbox.boardTerrain().size() == RIVER_LAKES_SIZE,
                "实际区块生成器应使用对应的河湖地形");
        return lobby;
    }

    private static BlockPos checkRiverWater(ServerLevel level) {
        var terrain = ((SandboxChunkGenerator) level.getChunkSource().getGenerator()).boardTerrain();
        int waterY = SandboxParams.SEA_LEVEL - 1;
        for (int x = RIVER_LAKES_SIZE / 4; x < RIVER_LAKES_SIZE * 3 / 4; x += 16) {
            for (int z = RIVER_LAKES_SIZE / 4; z < RIVER_LAKES_SIZE * 3 / 4; z += 16) {
                if (terrain.topSolidAt(x, z) >= waterY) continue;
                var pos = new BlockPos(x, waterY, z);
                check(level.getBlockState(pos).is(Blocks.WATER), "河湖湿列缺少实际水方块 " + pos);
                return pos;
            }
        }
        throw new AssertionError("河湖地图内部没有生成水面");
    }

    private static StartedRound start(MinecraftServer server, TrialOpening opening, TrialLobby lobby,
                                      List<UUID> humans, int expectedAi) {
        opening.refreshStarts(server, lobby);
        var snapshot = lobby.snapshot();
        var starts = snapshot.starts();
        check(snapshot.aiNeighbors() == expectedAi && starts.size() >= humans.size(),
                "开局 AI 数量或真人候选首都不足");
        for (int index = 0; index < humans.size(); index++) {
            UUID player = humans.get(index);
            var selected = starts.get(humans.size() - 1 - index);
            check(lobby.updateProfile(player, "真人国" + index, "真人首都" + index, snapshot.flagColors().get(index)),
                    "真人资料更新失败 " + player);
            check(lobby.chooseStart(player, selected.id()), "真人选址失败 " + selected);
        }
        opening.refreshStarts(server, lobby);
        check(lobby.snapshot().starts().equals(starts), "同一局刷新改变了首都候选");
        check(!GameService.beginRunning(server).ok(), "试玩应通过准备大厅开局");
        if (!humans.isEmpty()) {
            check(lobby.tick(1).isEmpty() && lobby.snapshot().phase() == TrialLobby.Phase.CAPITALS,
                    "参战玩家未确认准备就进入了倒数");
        }
        for (UUID player : humans) check(lobby.setReady(player, true), "真人确认准备失败 " + player);
        check(lobby.tick(1).isEmpty() && lobby.tick(TrialLobby.COUNTDOWN_MILLIS).isEmpty(), "倒数提前交出了名单");
        opening.refreshStarts(server, lobby);
        var entrants = lobby.tick(1 + TrialLobby.COUNTDOWN_MILLIS).orElseThrow();
        check(entrants.stream().map(TrialLobby.Entrant::id).toList().equals(humans), "确认名单应只含按序报名的真人");
        for (int index = 0; index < humans.size(); index++) {
            check(entrants.get(index).start().equals(starts.get(humans.size() - 1 - index)), "刷新改变了真人已选首都");
        }
        SimControl before = SimHost.control(server);
        check(before.cities().isEmpty() && before.polities().isEmpty() && before.speed() == 0, "确认之前已经落城或推进时间");
        checkOutcome(opening.start(server, entrants));
        check(lobby.completeStart(), "大厅未确认开局成功");
        check(lobby.tick(1 + 2L * TrialLobby.COUNTDOWN_MILLIS).isEmpty(), "同一局重复交出开局名单");
        check(!opening.start(server, entrants).ok(), "同一局重复落城成功");

        var state = GameService.state(server);
        SimControl sim = SimHost.control(server);
        check(state.phase() == GamePhase.RUNNING && state.participants().equals(humans.stream().map(UUID::toString).toList()),
                "运行中的参战名单应只有真人");
        check(GameService.isCompetitiveRound(server) == (humans.size() > 1), "竞技局仍由真人参战人数决定");
        check(sim.size() == RIVER_LAKES_SIZE && sim.day() == 0 && sim.usesPhysicalFood() && sim.speed() == 1
                        && sim.marchSpeed() == 4 && sim.armies().isEmpty(),
                "正式开局应是第 0 天、默认 1 倍速、日行 4 格、使用实物粮，且没有在外军队");
        var nations = sim.polities().stream().sorted(Comparator.comparingInt(nation -> nation.id)).toList();
        check(nations.size() == humans.size() + expectedAi && sim.cities().size() == nations.size(), "真人、AI 王国或首都总数错误");
        check(nations.stream().map(nation -> nation.colorArgb).distinct().count() == nations.size(), "王国旗色重复");
        List<Capital> capitals = nations.stream().map(nation -> capital(sim, nation, entrants)).toList();
        check(capitals.stream().filter(capital -> !capital.player().isEmpty()).count() == humans.size(), "真人绑定数量错误");
        check(capitals.stream().map(Capital::rules).distinct().count() == 1, "真人与 AI 首都起始规则有差异 " + capitals);
        checkSpacing(capitals, sim.settleMinDistance());
        return new StartedRound(state.boardFolder(), sim.seed(), starts, capitals);
    }

    private static Capital capital(SimControl sim, Polity nation, List<TrialLobby.Entrant> entrants) {
        City city = sim.city(nation.capitalCityId);
        check(city != null && city.polityId == nation.id && nation.cityIds.size() == 1, "每个王国应拥有一座首都 " + nation.id);
        var rules = new StartingRules(city.population, city.food, city.troops, city.happiness, city.tech,
                city.tier, city.walls, city.foundedDay, city.policy.name(), city.developmentFocus.name(), nation.doctrine);
        check(rules.population() == 80 && rules.food() == 400 && rules.troops() == 8 && rules.foundedDay() == 0,
                "首都起始人口、库存、驻军或建城日错误 " + rules);
        if (!nation.playerUuid.isEmpty()) {
            var entrant = entrants.stream().filter(player -> player.id().toString().equals(nation.playerUuid))
                    .findFirst().orElseThrow();
            check(sim.playerPolityId(nation.playerUuid) == nation.id && nation.colorArgb == entrant.flagColor()
                            && nation.name.equals(entrant.nationName()) && city.name.equals(entrant.capitalName())
                            && city.x == entrant.start().x() && city.z == entrant.start().z(),
                    "真人首都未保留所选位置、旗色或国城名称 " + entrant.start());
        }
        return new Capital(nation.id, city.id, nation.playerUuid, nation.name, city.name, nation.colorArgb, city.x, city.z, rules);
    }

    private static void checkSpacing(List<Capital> capitals, int minDistance) {
        for (int index = 0; index < capitals.size(); index++) {
            var first = capitals.get(index);
            for (var second : capitals.subList(index + 1, capitals.size())) {
                long dx = (long) first.x() - second.x();
                long dz = (long) first.z() - second.z();
                check(dx * dx + dz * dz >= (long) minDistance * minDistance,
                        "首都之间不足最小间距 " + minDistance + " 格 " + first + " / " + second);
            }
        }
    }

    private static void logRound(String scenario, int humans, int ai, StartedRound round, String details) {
        LOGGER.info("[realm_opening] PASS {} preset=river_lakes size={} terrainSeed={} simSeed={} humans={} ai={} {} capitals={}",
                scenario, RIVER_LAKES_SIZE, RIVER_LAKES_SEED, round.simSeed(), humans, ai, details, round.capitals());
    }

    private static void chooseRole(TrialLobby lobby, UUID player, TrialLobby.Role role) {
        check(lobby.chooseRole(player, role), "身份选择失败 " + player + " " + role);
    }

    private static void run(GameTestHelper helper, String scenario, OpeningScenario exercise) {
        if (!(helper.getLevel().getServer() instanceof GameTestServer server)) {
            helper.fail("开局验收只允许在独立 GameTest 服务器运行");
            return;
        }
        SandboxParams previous = SandboxParams.get();
        var opening = new TrialOpening();
        try {
            GameService.resetForTesting(server);
            exercise.run(server, opening);
        } catch (RuntimeException | AssertionError failure) {
            LOGGER.error("[realm_opening] FAIL " + scenario, failure);
            helper.fail(scenario + "：" + failure.getMessage());
            return;
        } finally {
            try {
                opening.close(server);
                if (GameService.isTrial(server)) checkOutcome(GameService.end(server));
            } finally {
                GameService.resetForTesting(server);
                CityBuilder.forceActive(server, false);
                SimHost.clearSaved(server);
                SimHost.reset(server);
                SandboxParams.set(previous);
            }
        }
        helper.succeed();
    }

    private static void checkOutcome(GameService.Outcome outcome) {
        check(outcome.ok(), outcome.message());
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    @FunctionalInterface
    private interface OpeningScenario {
        void run(MinecraftServer server, TrialOpening opening);
    }

    private record StartingRules(int population, int food, int troops, int happiness, int tech, int tier,
                                 int walls, long foundedDay, String policy, String focus, String doctrine) {}

    private record Capital(int polityId, int cityId, String player, String nation, String city, int color,
                           int x, int z, StartingRules rules) {}

    private record StartedRound(String folder, long simSeed, List<TrialLobby.Start> starts, List<Capital> capitals) {}
}
