package com.yumo233.worldbox.game;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

import org.slf4j.Logger;

import com.mojang.logging.LogUtils;
import com.yumo233.worldbox.build.CityBuildSavedData;
import com.yumo233.worldbox.build.CityBuilder;
import com.yumo233.worldbox.build.CityPlots;
import com.yumo233.worldbox.god.DisasterService;
import com.yumo233.worldbox.god.SculptService;
import com.yumo233.worldbox.host.HostGate;
import com.yumo233.worldbox.sandbox.OnboardHintService;
import com.yumo233.worldbox.sandbox.SandboxLevels;
import com.yumo233.worldbox.sandbox.SandboxParams;
import com.yumo233.worldbox.sandbox.SimSavedData;
import com.yumo233.worldbox.sandbox.SetupService;
import com.yumo233.worldbox.sandbox.SetupSession;
import com.yumo233.worldbox.sandbox.SetupSyncService;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.Polity;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimEnding;
import com.yumo233.worldbox.sim.SimEvent;
import com.yumo233.worldbox.sim.SimEventKind;
import com.yumo233.worldbox.sim.SimHost;
import com.yumo233.worldbox.sim.SimRules;
import com.yumo233.worldbox.sim.SimStateRecord;
import com.yumo233.worldbox.sim.SimView;
import com.yumo233.worldbox.net.SimSyncService;
import com.yumo233.worldbox.net.TrialServer;

import net.minecraft.network.chat.Component;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket;
import net.minecraft.network.protocol.game.ClientboundSetChunkCacheCenterPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.levelgen.Heightmap;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * 对局状态机的服务端权威实现：阶段流转、规则热生效、暂停/恢复、一次性公告。
 *
 * <p>阶段：{@code IDLE -> PLACING -> RUNNING -> ENDED -> (next) -> PLACING}。
 * PLACING / ENDED 强制把模拟速度压到 0，RUNNING 恢复成规则里的 {@code globalSpeed}。</p>
 *
 * <p>一局真正跑起来要走四件事，本类负责串起来：</p>
 * <ol>
 *   <li>{@code start}：空局 + 暂停 + 进选点（{@link SetupService#startRound}），再把在线玩家
 *       送进沙盘高空俯瞰位；</li>
 *   <li>选点：{@link #placePlayer} 是**唯一**入口，指令 {@code /worldbox game place} 和客户端
 *       左键点击（{@code PlaceTribePayload}）都走它；</li>
 *   <li>全员选完：自动切 RUNNING，按规则补野生 AI 王国，恢复速度与游戏模式；</li>
 *   <li>{@code next}：按本局种子把沙盘那一层整个拆了重建（{@link SandboxLevels#rebuild}），
 *       回到选点。</li>
 * </ol>
 *
 * <p>注册方式跟 {@link SimHost} 一样走 {@code NeoForge.EVENT_BUS.register(GameService.class)}。</p>
 */
public final class GameService {

    private static final Logger LOGGER = LogUtils.getLogger();

    /** 每台服务器一份状态。identity 语义跟 SimHost 保持一致。 */
    private static final Map<MinecraftServer, GameState> STATES = new IdentityHashMap<>();

    private record PreviousRound(GameState state, SandboxParams params) {}

    // 远景压缩也会查是否处于准备阶段。
    private static final Map<MinecraftServer, PreviousRound> REPLACEMENTS = new ConcurrentHashMap<>();

    /** 已有局时，准备阶段只在临时棋盘和模拟上操作。 */
    public static boolean preparingReplacement(MinecraftServer server) {
        return server != null && REPLACEMENTS.containsKey(server);
    }
    private static final Map<MinecraftServer, Integer> SURVIVOR_ANNOUNCEMENTS = new IdentityHashMap<>();
    private static final Map<MinecraftServer, Integer> TIME_LIMIT_PAUSES = new IdentityHashMap<>();
    private static final Map<MinecraftServer, Integer> TIME_LIMIT_ANNOUNCEMENTS = new IdentityHashMap<>();

    /**
     * 选点参与者（要落子的玩家）。
     *
     * <p>平时是「在线且不是旁观者」；填了就是用注入的这份 —— GameTest 里的假玩家不在
     * {@code PlayerList} 里，靠它顶替。</p>
     */
    private static final Map<MinecraftServer, List<ServerPlayer>> PARTICIPANTS = new IdentityHashMap<>();

    /** 玩家进俯瞰视角之前是什么模式，开跑/离开时还回去。按 UUID 记，跨维度传送不受影响。 */
    private static final Map<UUID, GameType> PREVIOUS_MODES = new HashMap<>();

    /**
     * 灭国公告的水位线（item 99）：这个服务器已经播报到第几条事件（{@link SimView#eventCount()}）。
     * 灭国单独播报，结算读取模拟核心已经确定的赢家。
     */
    private static final Map<MinecraftServer, Long> DESTROYED_WATERMARK = new IdentityHashMap<>();

    /** 一次 tick 最多扫这么多条新事件，防止极端情况下扫全量（环形缓冲也就 200 条）。 */
    private static final int EventLogWindow = 200;

    /** 可注入的墙钟，G91 用假时钟把 60 分钟一秒跑完。 */
    private static LongSupplier clock = System::currentTimeMillis;

    private GameService() {
    }

    /** 指令回执；成功/失败决定发 sendSuccess 还是 sendFailure。 */
    public record Outcome(boolean ok, String message) {
        public static Outcome ok(String message) {
            return new Outcome(true, message);
        }

        public static Outcome fail(String message) {
            return new Outcome(false, message);
        }
    }

    // ---------------------------------------------------------------- 状态入口

    public static GameState state(MinecraftServer server) {
        GameState cached = STATES.get(server);
        if (cached != null) {
            return cached;
        }
        GameState loaded = GameSavedData.get(server).state();
        STATES.put(server, loaded);
        SetupSession.get(server).setCompetitiveRound(isCompetitive(loaded));
        return loaded;
    }

    /** 只给 GameTest 用：重置成 IDLE + 默认规则，并清掉计数器/假时钟。 */
    public static void resetForTesting(MinecraftServer server) {
        GameState fresh = new GameState();
        GameSavedData.get(server).setState(fresh);
        GameSavedData.get(server).clearPreviousModes();
        STATES.put(server, fresh);
        SetupSession.get(server).setCompetitiveRound(false);
        SURVIVOR_ANNOUNCEMENTS.remove(server);
        TIME_LIMIT_PAUSES.remove(server);
        TIME_LIMIT_ANNOUNCEMENTS.remove(server);
        PARTICIPANTS.remove(server);
        PREVIOUS_MODES.clear();
        DESTROYED_WATERMARK.remove(server);
        clock = System::currentTimeMillis;
    }

    public static void setClockForTesting(LongSupplier supplier) {
        clock = supplier == null ? System::currentTimeMillis : supplier;
    }

    public static void resetClockForTesting() {
        clock = System::currentTimeMillis;
    }

    public static int survivorAnnouncementCount(MinecraftServer server) {
        return SURVIVOR_ANNOUNCEMENTS.getOrDefault(server, 0);
    }

    public static int timeLimitPauseCount(MinecraftServer server) {
        return TIME_LIMIT_PAUSES.getOrDefault(server, 0);
    }

    public static int timeLimitAnnouncementCount(MinecraftServer server) {
        return TIME_LIMIT_ANNOUNCEMENTS.getOrDefault(server, 0);
    }

    // ---------------------------------------------------------------- 参与者

    /**
     * 注入参与者名单（GameTest 用）。传 {@code null} 恢复成「在线非旁观玩家」。
     */
    public static void setParticipantsForTesting(MinecraftServer server, List<ServerPlayer> players) {
        if (server == null) {
            return;
        }
        if (players == null) {
            PARTICIPANTS.remove(server);
        } else {
            PARTICIPANTS.put(server, List.copyOf(players));
        }
    }

    public static void clearParticipantsForTesting(MinecraftServer server) {
        setParticipantsForTesting(server, null);
    }

    /**
     * 这一局要落子的玩家。
     *
     * <p>名单在开局那一刻（{@code game start} / {@code game next}）拍成 UUID 快照存进
     * {@link GameState}，之后只按快照认人。不能再拿「现在是不是旁观者」当身份：选点阶段本来就把
     * 人切成旁观者去看棋盘，玩家自己也能随手 {@code /gamemode} 改模式 —— 按模式现算的话开局永远
     * 凑不齐人，落完子也进不了 RUNNING。</p>
     *
     * <p>还没拍过快照（从没开过局、或老存档）时退回「在线且不是旁观者」。快照里有、但人不在线的
     * 直接跳过，不挡这一局开跑。</p>
     */
    public static List<ServerPlayer> participants(MinecraftServer server) {
        if (server == null) {
            return List.of();
        }
        List<String> roster = state(server).participants();
        if (roster.isEmpty() && isTrial(server)) return List.of();
        List<ServerPlayer> out = new ArrayList<>();
        for (ServerPlayer player : online(server)) {
            boolean keep = roster.isEmpty()
                    ? player.gameMode.getGameModeForPlayer() != GameType.SPECTATOR
                    : roster.contains(player.getUUID().toString());
            if (keep) {
                out.add(player);
            }
        }
        return out;
    }

    /** 当前在场的人：GameTest 注入过就用注入的，否则是服务端玩家列表（含旁观者）。 */
    private static List<ServerPlayer> online(MinecraftServer server) {
        List<ServerPlayer> injected = PARTICIPANTS.get(server);
        return injected != null ? injected : server.getPlayerList().getPlayers();
    }

    /**
     * 把这一刻在场的人拍成本局参与者快照。
     *
     * <p>不看 gamemode：开局时谁在线谁就进这一局，之后随他怎么改模式都不影响名单。</p>
     */
    private static void snapshotParticipants(MinecraftServer server, GameState state) {
        List<UUID> ids = new ArrayList<>();
        for (ServerPlayer player : online(server)) {
            ids.add(player.getUUID());
        }
        state.setParticipants(ids);
        SetupSession.get(server).setCompetitiveRound(isCompetitive(state));
        // 房主也在开局那一刻定死：口径同 HostCheck.isFirstOp（玩家列表里第一个 op）。
        // 一个 op 都没有就留空串，GodAccess 到时候再按「第一个 op」现算。
        String host = "";
        for (ServerPlayer player : online(server)) {
            if (player.hasPermissions(HostGate.OP_LEVEL)) {
                host = player.getUUID().toString();
                break;
            }
        }
        state.setHostUuid(host);
        LOGGER.info("[worldbox] 本局参与者 {} 人：{}；房主 {}",
                ids.size(), ids, host.isBlank() ? "(没有 op，按现场算)" : host);
    }

    /** 本局要落子的参与者数量（给状态条「剩余人数」用）。 */
    public static int participantCount(MinecraftServer server) {
        return participants(server).size();
    }

    /** 已经落子的参与者数量。 */
    public static int placedCount(MinecraftServer server) {
        SetupSession session = SetupSession.get(server);
        int placed = 0;
        for (ServerPlayer player : participants(server)) {
            if (session.hasPlaced(player.getUUID())) {
                placed++;
            }
        }
        return placed;
    }

    private static boolean allPlaced(MinecraftServer server) {
        List<ServerPlayer> players = participants(server);
        if (players.isEmpty()) {
            return false;
        }
        SetupSession session = SetupSession.get(server);
        // 对手断线前还没建国，保留选点阶段等他回来，避免出现永远不会灭国的单方对局。
        if (isCompetitive(state(server)) && session.placedCount() < 2) return false;
        for (ServerPlayer player : players) {
            if (!session.hasPlaced(player.getUUID())) {
                return false;
            }
        }
        return true;
    }

    public static boolean isTrial(MinecraftServer server) {
        return server != null && state(server).trial();
    }

    public static boolean trialHost(ServerPlayer player) {
        return player != null && isTrial(player.getServer())
                && player.getUUID().toString().equals(state(player.getServer()).hostUuid());
    }

    public static boolean trialCommander(ServerPlayer player) {
        if (player == null || !isTrial(player.getServer())) return false;
        GameState state = state(player.getServer());
        String id = player.getUUID().toString();
        if (state.phase() != GamePhase.RUNNING || !state.participants().contains(id)) return false;
        SimControl sim = SimHost.get(player.getServer());
        Polity nation = sim == null ? null : sim.polity(sim.playerPolityId(id));
        return nation != null && !nation.cityIds.isEmpty();
    }

    private static boolean isCompetitive(GameState state) {
        return state.participants().size() > 1;
    }

    public static boolean isCompetitiveRound(MinecraftServer server) {
        return isCompetitive(state(server));
    }

    /** 选点界面沿用服务端名单，自由沙盘仍按 SetupSession 判断。 */
    public static boolean canShowPlacement(ServerPlayer player) {
        GameState state = state(player.getServer());
        if (state.phase() != GamePhase.PLACING) {
            return developmentOpening(player.getServer()) && !isCompetitive(state);
        }
        return !state.trial() && state.participants().contains(player.getUUID().toString());
    }

    /** 恢复选点时，从模拟存档里的 UUID 绑定取回已落点名单。 */
    private static void preparePlacement(MinecraftServer server, GameState state, SimControl sim) {
        if (state.participants().isEmpty() && !online(server).isEmpty()) {
            snapshotParticipants(server, state);
            persist(server, state);
        }
        SetupSession session = SetupSession.get(server);
        if (session.placementPrepared() && session.selecting()) {
            return;
        }
        session.reset(SetupSession.Mode.MANUAL, SimHost.seedOf(server));
        for (String uuid : state.participants()) {
            Polity polity = sim.polity(sim.playerPolityId(uuid));
            if (polity != null && !polity.cityIds.isEmpty()) {
                session.markPlaced(UUID.fromString(uuid));
            }
        }
        if (developmentOpening(server) && session.placedCount() == 0 && !sim.polities().isEmpty()) {
            // 只有开发环境在缺少空局存档时会自动摆初始王国。
            setupRoundBoard(server, state);
        }
        SetupSyncService.pushGrid(server);
    }

    // ---------------------------------------------------------------- 阶段流转

    public static final String SELECT_PRESET = "请打开对局设置，选择预制地图后进入准备大厅";

    public static boolean developmentOpening(MinecraftServer server) {
        return server instanceof net.minecraft.gametest.framework.GameTestServer
                || (Boolean.getBoolean("worldbox.development.opening")
                    && !net.neoforged.fml.loading.FMLLoader.isProduction());
    }

    public static Outcome start(MinecraftServer server) {
        if (!developmentOpening(server)) return Outcome.fail(SELECT_PRESET);
        return startRound(server, null, null);
    }

    static Outcome startTrial(MinecraftServer server, UUID trialHost, RealmMapPreset preset) {
        if (preset == null && !developmentOpening(server)) return Outcome.fail(SELECT_PRESET);
        return startRound(server, trialHost, preset);
    }

    private static boolean hasPreviousGame(MinecraftServer server, GameState state) {
        SimSavedData saved = SimSavedData.get(server);
        if (state.round() > 0 || !state.boardFolder().isEmpty() || saved.corrupt()
                || hasPreviousProgress(saved.state())) {
            return true;
        }
        SimControl active = SimHost.peek(server);
        return active != null && hasPreviousProgress(active.currentState());
    }

    private static boolean hasUnrecoverableSimulation(MinecraftServer server) {
        if (SimHost.hasRestoreFailure(server)) return true;
        SimSavedData saved = SimSavedData.get(server);
        return saved.corrupt() && !saved.hasState();
    }

    /** 未开局时落盘的空模拟可以继续选图，已有发展记录的存档必须保留。 */
    public static boolean hasPreviousProgress(SimStateRecord saved) {
        return saved != null && (saved.day > 0 || saved.playerPolityId > 0
                || saved.nextCityId > 1 || saved.nextArmyId > 1 || saved.nextPolityId > 1
                || !saved.cities.isEmpty() || !saved.polities.isEmpty() || !saved.armies.isEmpty()
                || !saved.players.isEmpty() || saved.endingKind >= 0 || !saved.chronicle.isEmpty());
    }

    private static Outcome startRound(MinecraftServer server, UUID trialHost, RealmMapPreset preset) {
        GameState state = state(server);
        GamePhase phase = state.phase();
        if (phase == GamePhase.PLACING || phase == GamePhase.RUNNING) {
            return Outcome.fail("已经在局中（" + phase.describe() + "）");
        }
        if (hasUnrecoverableSimulation(server)) {
            return Outcome.fail("旧局模拟存档无法恢复。原档已保留，请恢复存档或在新建的 Minecraft 世界选地图");
        }
        if (preset != null && phase == GamePhase.IDLE && hasPreviousGame(server, state)) {
            return Outcome.fail("这份存档已有沙盘进度，请继续旧局，或新建 Minecraft 世界后再选地图");
        }
        if (SandboxLevels.level(server) == null) {
            return Outcome.fail("沙盘维度 worldbox:sandbox 没加载出来，服务端还没准备好，稍后重试");
        }

        boolean random = preset == null && (state.rules().worldSeed() == 0L
                || state.randomSeed() && state.rules().worldSeed() == state.roundSeed());
        long seed = preset != null ? preset.seed() : random ? freshSeed() : state.rules().worldSeed();
        boolean replacement = trialHost != null && preset != null && phase == GamePhase.ENDED
                && hasPreviousGame(server, state);
        if (replacement) {
            if (SculptService.pending(server) > 0) {
                return Outcome.fail("上一局还有地形修改正在落地，完成后再换图");
            }
            if (SimHost.get(server) == null || SimHost.saveNowIfLoaded(server) < 0) {
                return Outcome.fail("上一局尚无法保存，暂时不能更换棋盘");
            }
        }
        // 每次确认新局都打开独立棋盘，固定地图也不继承上局的方块。
        if (preset != null || seed != SandboxLevels.builtSeed(server) || !SandboxLevels.hasRiverBoard(server)) {
            if (recallFromOverview(server) < 0) {
                return Outcome.fail("还有玩家未离开旧沙盘，换图已取消，请稍后重试");
            }
            SandboxParams previous = SandboxParams.get();
            if (replacement) {
                REPLACEMENTS.put(server, new PreviousRound(state, previous));
                CityBuildSavedData.beginPreview(server);
            }
            if (preset != null) SandboxParams.set(new SandboxParams(preset.size()));
            SandboxLevels.Result rebuilt = replacement
                    ? SandboxLevels.previewBoard(server, seed, previous.chunksPerSide())
                    : SandboxLevels.rebuild(server, seed);
            if (!rebuilt.ok()) {
                SandboxParams.set(previous);
                if (replacement) {
                    REPLACEMENTS.remove(server);
                    CityBuildSavedData.discardPreview(server);
                }
                return Outcome.fail(rebuilt.message());
            }
            if (replacement) {
                state = GameSavedData.get(server).previewState();
                STATES.put(server, state);
            }
            // 仅比较种子和尺寸不能识别旧生成器。旧模拟的地形和危险探测仍指向已关闭的层。
            SimHost.reset(server);
        }
        // 准备空盘后，再写本局的实际地图参数。
        SetupService.Outcome setup = setupRoundBoard(server, state, trialHost != null);
        if (!setup.ok()) {
            restorePreviousRound(server);
            return Outcome.fail(setup.message());
        }

        state.setRandomSeed(random);
        if (random) state.rules().set(GameRules.Field.WORLD_SEED, Long.toString(seed));
        state.setRoundSeed(seed);
        state.setMapPreset(preset);
        state.setRound(state.round() + 1);
        state.setBoardSize(SandboxParams.get().size());
        state.setBoardFolder(SandboxLevels.boardFolder(server));
        state.setPhase(GamePhase.PLACING);
        state.resetRunFlags();
        // 试赛在报名完成后写入名单，普通局沿用现有快照。
        state.setTrial(trialHost != null);
        if (state.trial()) {
            state.clearParticipants();
            state.setHostUuid(trialHost.toString());
            SetupSession.get(server).setCompetitiveRound(false);
        } else {
            snapshotParticipants(server, state);
        }
        pauseTime(server);
        if (state.trial() || isCompetitive(state)) {
            SimHost.saveNowIfLoaded(server);
        }
        persist(server, state);

        // 3) 所有人送进沙盘高空俯瞰位 + 选点提示
        int teleported = sendToOverview(server);
        if (state.trial()) {
            if (teleported != online(server).size()) {
                cancelTrial(server);
                return Outcome.fail("有人未能进入沙盘，报名已取消");
            }
            SetupSyncService.pushGrid(server);
            GameUiSyncService.pushNow(server);
            return Outcome.ok("请选择参战或旁观");
        }
        int total = participants(server).size();
        broadcast(server, "第 " + state.round() + " 局开始：世界暂停，进选点阶段。"
                + (total == 0
                        ? "还没有玩家在线，等人进来再选。"
                        : "每人点一格地图立国，投完自动开跑；点错可 /worldbox game withdraw 撤回重选。"));
        SetupSyncService.pushGrid(server);
        GameUiSyncService.pushNow(server);

        LOGGER.info("[worldbox] 对局阶段 -> PLACING（第 {} 局，种子 {}，传送 {} 人）",
                state.round(), seed, teleported);
        return Outcome.ok("第 " + state.round() + " 局开始（时间已暂停），进入选点阶段。已把 " + teleported
                + " 名玩家送到沙盘俯瞰位，点地图选落点；点错可用 /worldbox game withdraw 撤回重选。");
    }

    static void cancelTrial(MinecraftServer server) {
        if (preparingReplacement(server)) {
            if (restorePreviousRound(server)) {
                broadcast(server, "报名已取消，已恢复上一局棋盘。");
                SetupSyncService.pushGrid(server);
                GameUiSyncService.pushNow(server);
            }
            return;
        }
        finishRound(server, state(server), SimHost.get(server), "报名已取消。");
    }

    private static boolean restorePreviousRound(MinecraftServer server) {
        PreviousRound previous = REPLACEMENTS.get(server);
        if (previous == null || recallFromOverview(server) < 0) return false;
        SandboxLevels.restorePreview(server);
        SandboxParams.set(previous.params());
        CityBuildSavedData.discardPreview(server);
        STATES.put(server, previous.state());
        REPLACEMENTS.remove(server);
        SimHost.reset(server);
        SimHost.get(server);
        SetupSession.get(server).setCompetitiveRound(isCompetitive(previous.state()));
        SetupSession.get(server).closePlacement();
        return true;
    }

    public static Outcome end(MinecraftServer server) {
        GameState state = state(server);
        GamePhase phase = state.phase();
        if (phase == GamePhase.IDLE) {
            return Outcome.fail("没有进行中的局");
        }
        if (phase == GamePhase.ENDED) {
            return Outcome.fail("对局已经结束了");
        }
        if (state.trial() && phase == GamePhase.PLACING) {
            if (TrialServer.active(server)) TrialServer.close(server);
            else cancelTrial(server);
            return Outcome.ok("报名已取消");
        }
        finishRound(server, state, SimHost.get(server), "第 " + state.round() + " 局结束（时间已暂停）。");
        return Outcome.ok("对局结束（时间已暂停）");
    }

    private static void finishRound(MinecraftServer server, GameState state, SimControl sim, String result) {
        if (state.trial()) {
            state.frontier.close(SimHost.peek(server));
            recallFromOverview(server);
            state.setTrial(false);
        } else if (state.phase() == GamePhase.PLACING) {
            restoreModes(server, sim);
        }
        if (!isCompetitive(state)) {
            state.clearParticipants();
        }
        state.setPhase(GamePhase.ENDED);
        SetupSession.get(server).closePlacement();
        if (sim != null) {
            sim.setSpeed(0);
            if (isCompetitive(state)) {
                sim.takeJumpDays(Integer.MAX_VALUE);
                SimHost.saveNowIfLoaded(server);
            }
        }
        persist(server, state);
        // ENDED 不把玩家传送走：留在沙盘里看结果（工单 §2.4）。
        broadcast(server, result + " 回主世界用 /worldbox leave，开下一局用 /worldbox game next。");
        SetupSyncService.pushGrid(server);
        GameUiSyncService.pushNow(server);
        LOGGER.info("[worldbox] 对局阶段 -> ENDED（时间已暂停）");
    }

    /**
     * 开下一局：按规则里的种子重建沙盘地形，清空王国，回到选点。
     */
    public static Outcome next(MinecraftServer server) {
        if (!developmentOpening(server)) return Outcome.fail(SELECT_PRESET);
        GameState state = state(server);
        GamePhase phase = state.phase();
        if (phase == GamePhase.PLACING || phase == GamePhase.RUNNING) {
            return Outcome.fail("只有已结束的对局才能开下一局（当前 " + phase.describe() + "）");
        }
        if (hasUnrecoverableSimulation(server)) {
            return Outcome.fail("旧局模拟存档无法恢复。原档已保留，请恢复存档或在新建的 Minecraft 世界选地图");
        }
        if (SandboxLevels.level(server) == null) {
            return Outcome.fail("沙盘维度 worldbox:sandbox 没加载出来，服务端还没准备好，稍后重试");
        }

        // 先把人从沙盘里请出去：这一层马上要被 close 掉，玩家还站在里面会掉进已关闭的层。
        int recalled = recallFromOverview(server);
        if (recalled < 0) {
            return Outcome.fail("还有玩家未离开旧沙盘，换图已取消，请稍后重试");
        }
        long seed = resolveRoundSeed(server, state, true);
        SandboxLevels.Result rebuilt = SandboxLevels.rebuild(server, seed);
        if (!rebuilt.ok()) {
            LOGGER.warn("[worldbox] 下一局重建沙盘失败：{}", rebuilt.message());
            return Outcome.fail(rebuilt.message());
        }

        // 重建之后模拟核心的壳也得按新地形重做；CityBuilder 铺过的方块随旧层一起没了。
        SimHost.reset(server);
        SetupService.Outcome setup = setupRoundBoard(server, state);
        if (!setup.ok()) {
            return Outcome.fail(setup.message());
        }

        state.setMapPreset(null);
        state.setRound(state.round() + 1);
        state.setBoardSize(SandboxParams.get().size());
        state.setBoardFolder(SandboxLevels.boardFolder(server));
        state.setPhase(GamePhase.PLACING);
        state.resetRunFlags();
        state.setTrial(false);
        snapshotParticipants(server, state);
        pauseTime(server);
        if (isCompetitive(state)) {
            SimHost.saveNowIfLoaded(server);
        }
        persist(server, state);

        int teleported = sendToOverview(server);
        broadcast(server, "第 " + state.round() + " 局开始（种子 " + seed + "）：沙盘已重建，"
                + "每人点一格地图立国，投完自动开跑；点错可 /worldbox game withdraw 撤回重选。");
        SetupSyncService.pushGrid(server);
        GameUiSyncService.pushNow(server);
        LOGGER.info("[worldbox] 对局阶段 -> PLACING（第 {} 局，重建沙盘种子 {}，请出 {} 人，传送 {} 人）",
                state.round(), seed, recalled, teleported);
        return Outcome.ok("已重置天数和王国，按种子 " + seed + " 重建沙盘，进入选点阶段（时间已暂停）。");
    }

    private static SetupService.Outcome setupRoundBoard(MinecraftServer server, GameState state) {
        return setupRoundBoard(server, state, false);
    }

    private static SetupService.Outcome setupRoundBoard(MinecraftServer server, GameState state, boolean trial) {
        SetupService.Outcome setup = SetupService.startRound(server);
        if (setup.ok()) {
            int population = state.rules().startPopulation();
            SetupService.prewarmCapital(trial ? Math.max(population, SetupService.TRIAL_MIN_POPULATION) : population);
            SimControl sim = SimHost.get(server);
            sim.setSettleMinDistance(state.rules().settleMinDistance());
            sim.setMarchSpeed(state.rules().marchSpeedBlocksPerDay());
        }
        return setup;
    }

    /** 全员选完后开跑，测试也可以直接调用。 */
    public static Outcome beginRunning(MinecraftServer server) {
        if (isTrial(server)) return Outcome.fail("请在试玩报名中确认准备");
        return runRound(server);
    }

    static Outcome launchTrial(MinecraftServer server, List<TrialLobby.Entrant> entrants,
                               int aiNeighbors, List<TrialStarts.Start> aiSites) {
        GameState state = state(server);
        if (!state.trial() || state.phase() != GamePhase.PLACING) return Outcome.fail("报名已结束");
        String error = SetupService.placeTrial(server, entrants, aiNeighbors, aiSites);
        if (!error.isEmpty()) return Outcome.fail(error);
        state.setParticipants(entrants.stream().map(TrialLobby.Entrant::id).toList());
        SetupSession.get(server).setCompetitiveRound(isCompetitive(state));
        return runRound(server);
    }

    private static Outcome runRound(MinecraftServer server) {
        GameState state = state(server);
        if (state.phase() != GamePhase.PLACING) {
            return Outcome.fail("只有选点阶段才能开始对局（当前 " + state.phase().describe() + "）");
        }
        SimControl sim = SimHost.get(server);
        if (sim == null) {
            return Outcome.fail("模拟核心还没起来，稍等一下再试");
        }
        if (isCompetitive(state) && SetupSession.get(server).placedCount() < 2) {
            return Outcome.fail("多人局需要两个王国，请等对手回来选址");
        }
        state.setPhase(GamePhase.RUNNING);
        state.setRunStartedAtMillis(clock.getAsLong());
        state.setTimeLimitPauseApplied(false);
        state.setTimeLimitPausedAtMillis(0L);

        int wild = 0;
        int wantedWild = state.trial() ? 0 : state.rules().wildAiPolities();
        if (wantedWild > 0) {
            // 玩家城都落定之后再撒野生王国：它们要离所有已有城至少 settleMinDistance。
            wild = SimHost.spawnWildPolities(sim, SimHost.seedOf(server), wantedWild,
                    state.rules().startPopulation());
            if (wild < wantedWild) {
                LOGGER.warn("[worldbox] 野生 AI 王国只放下了 {} 个（规则要求 {}），棋盘可能太小或水太多",
                        wild, wantedWild);
            }
        }
        if (isCompetitive(state)) {
            sim.setPlayerPolity(0);
        }
        sim.setSpeed(state.rules().globalSpeed());
        DESTROYED_WATERMARK.put(server, sim.eventCount());
        SetupSession.get(server).markRunning();
        if (preparingReplacement(server)) {
            CityBuilder.saveLedgerNow(server);
            if (!SimHost.publishReplacement(server)) {
                sim.setSpeed(0);
                if (TrialServer.active(server)) TrialServer.close(server);
                else cancelTrial(server);
                return Outcome.fail("新局未能保存，已取消开局");
            }
            CityBuildSavedData.publishPreview(server);
            GameSavedData.get(server).publishReplacement(state);
            DisasterService.finishReplacement(server);
            SculptService.reset(server);
            REPLACEMENTS.remove(server);
            SandboxLevels.acceptPreview(server);
        } else if (state.trial() || isCompetitive(state)) {
            SimHost.saveNowIfLoaded(server);
        }
        // 选点时的旁观/创造飞行的模式还回去，玩家落地正常开打。
        if (state.trial()) {
            for (ServerPlayer player : online(server)) applyTrialMode(player);
        } else {
            restoreModes(server, sim);
        }
        persist(server, state);
        broadcast(server, "选点完成，第 " + state.round() + " 局开始（" + state.rules().globalSpeed()
                + "× 速度）" + (wild > 0 ? "；野生 AI 王国 " + wild + " 个" : ""));
        if (state.trial()) state.frontier.open(server, SimHost.get(server));
        else broadcast(server, "俯瞰时移动鼠标查看资源，左键点选目标，按 V 问参谋。说“在这里建城”就能查看开拓计划。");
        SetupSyncService.pushGrid(server);
        GameUiSyncService.pushNow(server);
        LOGGER.info("[worldbox] 对局阶段 -> RUNNING（速度 {}×，野生 AI {} 个）",
                state.rules().globalSpeed(), wild);
        return Outcome.ok("对局开始（" + state.rules().globalSpeed() + "× 速度）");
    }

    // ---------------------------------------------------------------- 选点

    /**
     * 玩家落子：校验走 {@link SetupService#placeTribe}（水/陡坡/离已有城太近都拦），
     * 成功后记下来；所有人都选完就自动 {@link #beginRunning}。
     *
     * <p>指令、客户端点击都从这一个口子进来，保证两条通道行为一致。</p>
     */
    public static Outcome placePlayer(ServerPlayer player, int x, int z) {
        if (player == null) {
            return Outcome.fail("这条指令要玩家来执行");
        }
        MinecraftServer server = player.getServer();
        if (server == null) {
            return Outcome.fail("服务端没就绪");
        }
        GameState state = state(server);
        if (state.trial()) return Outcome.fail("请在试玩报名中选择首都");
        if (state.phase() != GamePhase.PLACING) {
            return Outcome.fail("现在不是选点阶段（" + state.phase().describe() + "）");
        }
        SimControl sim = SimHost.get(server);
        if (sim == null) {
            return Outcome.fail("模拟核心还没起来，稍等一下再试");
        }
        preparePlacement(server, state, sim);
        if (!state.participants().contains(player.getUUID().toString())) {
            return Outcome.fail("你没有加入这一局，可以观战并等下一局");
        }
        SetupSession session = SetupSession.get(server);
        if (session.hasPlaced(player.getUUID())) {
            return Outcome.fail("你已经选过落点了；想换点先用 /worldbox game withdraw 撤回再选"
                    + "（房主也可以用 /worldbox game next 重开一局）");
        }
        SetupService.Outcome placed = SetupService.placeTribe(player, x, z,
                player.getGameProfile().getName(), state.rules().startPopulation());
        if (!placed.ok()) {
            // SetupService 给的是原文提示（水/陡坡/离已有城太近……），原样透传。
            return Outcome.fail(placed.message());
        }
        if (isCompetitive(state)) {
            SimHost.saveNowIfLoaded(server);
        }

        int total = participants(server).size();
        int done = placedCount(server);
        if (allPlaced(server)) {
            Outcome running = beginRunning(server);
            return running.ok() ? Outcome.ok(placed.message() + "\n" + running.message()) : running;
        }
        int remaining = Math.max(0, total - done);
        if (remaining == 0 && isCompetitive(state) && session.placedCount() < 2) {
            return Outcome.ok(placed.message() + "\n已保留你的首都，请等第二位玩家回来选址。");
        }
        return Outcome.ok(placed.message() + "\n已落子 @" + x + "," + z + "（已选 " + done + "/" + total
                + "，还剩 " + remaining + " 人）。全员落定后自动开跑；点错可用 /worldbox game withdraw 撤回重选。");
    }

    /**
     * 撤回自己选的落点（Item 325）：只在对局选点阶段（PLACING）允许。
     *
     * <p>撤回后自己的王国/城、铺出去的方块、连同一人一票的已投记录一起收回，
     * 栅格重新下发，本人可以再点一次；别的玩家已落定的城不受影响。
     * 全员到齐会自动开跑，所以开跑后（RUNNING / ENDED / IDLE）一律拒绝。</p>
     */
    public static Outcome withdrawPlayer(ServerPlayer player) {
        if (player == null) {
            return Outcome.fail("这条指令要玩家来执行");
        }
        MinecraftServer server = player.getServer();
        if (server == null) {
            return Outcome.fail("服务端没就绪");
        }
        GameState state = state(server);
        if (state.trial()) return Outcome.fail("请在试玩报名中选择首都");
        if (state.phase() != GamePhase.PLACING) {
            return Outcome.fail("对局已经开始（" + state.phase().describe()
                    + "），不能撤回落点了；只有开跑前的选点阶段可以撤回");
        }
        SimControl sim = SimHost.get(server);
        if (sim == null) {
            return Outcome.fail("模拟核心还没起来，稍等一下再试");
        }
        preparePlacement(server, state, sim);
        if (!state.participants().contains(player.getUUID().toString())) {
            return Outcome.fail("你没有加入这一局，可以观战并等下一局");
        }
        SetupService.Outcome withdrawn = SetupService.withdrawTribe(player);
        if (!withdrawn.ok()) {
            return Outcome.fail(withdrawn.message());
        }
        if (isCompetitive(state)) {
            SimHost.saveNowIfLoaded(server);
        }
        int total = participants(server).size();
        int done = placedCount(server);
        GameUiSyncService.pushNow(server);
        LOGGER.info("[worldbox] game withdraw：{} 撤回自己的落点（已选 {}/{}）",
                player.getGameProfile().getName(), done, total);
        return Outcome.ok(withdrawn.message() + "\n已选 " + done + "/" + total
                + "，你可以重新选点了；全员落定后自动开跑。");
    }

    /**
     * 客户端「左键点地」包的服务端入口。
     *
     * <p>正式对局与指令走同一个入口。自由沙盘沿用 {@code /worldbox setup} 选点。</p>
     */
    public static Outcome placeFromClient(ServerPlayer player, int x, int z, String name) {
        MinecraftServer server = player == null ? null : player.getServer();
        if (server == null) {
            return Outcome.fail("服务端没就绪");
        }
        GameState state = state(server);
        if (state.trial()) return Outcome.fail("请在试玩报名中选择首都");
        PlacementChannels.Channel channel = PlacementChannels.channelFor(state.phase(), isCompetitive(state));
        if (channel == PlacementChannels.Channel.GAME) {
            return placePlayer(player, x, z);
        }
        if (!developmentOpening(server)) return Outcome.fail(SELECT_PRESET);
        SetupService.Outcome legacy = SetupService.placeTribe(player, x, z, name, state.rules().startPopulation());
        return new Outcome(legacy.ok(), legacy.message());
    }

    // ---------------------------------------------------------------- 种子

    private static long freshSeed() {
        long seed;
        Random random = new Random();
        do {
            seed = random.nextLong();
        } while (seed == 0L);
        return seed;
    }

    /**
     * 定下这一局的种子。
     *
     * <p>规则里 {@code worldSeed} 非 0 就用它（可复现）；为 0 表示「每局随机」，
     * 这时掷一个新的并写回规则，{@code /worldbox game status} 里能看到本局种子。</p>
     *
     * @param fresh {@code true} 表示要开新的一局（{@code next} / 首次 {@code start}），
     *              {@code false} 表示沿用本局已经定下的种子
     */
    private static long resolveRoundSeed(MinecraftServer server, GameState state, boolean fresh) {
        long wanted = state.rules().worldSeed();
        if (!fresh && state.roundSeed() != 0L) {
            return state.roundSeed();
        }
        // 玩家在 ENDED 里把 worldSeed 改成了别的数 → 那是明确指定，照它来。
        boolean userPicked = wanted != 0L && wanted != state.roundSeed();
        if (wanted != 0L && !state.randomSeed()) {
            state.setRoundSeed(wanted);
            return wanted;
        }
        if (userPicked) {
            state.setRandomSeed(false);
            state.setRoundSeed(wanted);
            persist(server, state);
            return wanted;
        }
        long seed = freshSeed();
        state.setRandomSeed(true);
        state.setRoundSeed(seed);
        GameRules.Result written = state.rules().set(GameRules.Field.WORLD_SEED, Long.toString(seed));
        if (!written.ok()) {
            LOGGER.warn("[worldbox] 本局种子写回规则失败：{}", written.message());
        }
        persist(server, state);
        return seed;
    }

    // ---------------------------------------------------------------- 传送

    /** 把参与者全送进沙盘高空俯瞰位（旁观者模式，掉不进虚空，也拆不了方块）。 */
    private static int sendToOverview(MinecraftServer server) {
        ServerLevel sandbox = SandboxLevels.level(server);
        if (sandbox == null) {
            return 0;
        }
        SandboxParams params = SandboxParams.get();
        // 棋盘是正方形，站在棋盘中心上方把整张图收进视野；最高不超过建造上限。
        double y = params.overviewY(sandbox.getMaxBuildHeight());
        int teleported = 0;
        for (ServerPlayer player : isTrial(server) ? online(server) : participants(server)) {
            try {
                enterOverview(sandbox, player, params.centerX(), y, params.centerZ());
                teleported++;
            } catch (Throwable t) {
                LOGGER.warn("[worldbox] 传送玩家 {} 进沙盘失败", player.getGameProfile().getName(), t);
            }
        }
        return teleported;
    }

    private static void enterOverview(ServerLevel sandbox, ServerPlayer player, double x, double y, double z) {
        GameType current = player.gameMode.getGameModeForPlayer();
        // 创造模式也要记：选点期间一律切成旁观者看棋盘，开跑时得把创造还回去，
        // 否则进来是创造的玩家会一直挂在旁观里，落地动不了。
        if (isTrial(sandbox.getServer())
                ? GameSavedData.get(sandbox.getServer()).previousMode(player.getUUID()) == null
                : current != GameType.SPECTATOR) {
            PREVIOUS_MODES.put(player.getUUID(), current);
            // Item 433 S4：同一步落盘。选点期间崩服/重开时内存里的 PREVIOUS_MODES 跟着没了，
            // 玩家存档里留着的是旁观者；没有这份记录，重开进对局时玩家永远挂在旁观里。
            try {
                GameSavedData.get(sandbox.getServer()).putPreviousMode(player.getUUID(), current);
            } catch (RuntimeException e) {
                LOGGER.warn("[worldbox] 选点前的游戏模式落盘失败（内存仍记着）", e);
            }
        }
        // 旁观者：无碰撞无摔伤，可以从高空看整张棋盘，还拆不了方块。
        player.setGameMode(GameType.SPECTATOR);
        player.teleportTo(sandbox, x, y, z, player.getYRot(), player.getXRot());
        player.setDeltaMovement(0.0, 0.0, 0.0);
        player.fallDistance = 0.0F;
        player.getAbilities().flying = true;
        player.onUpdateAbilities();

        sendTerrain(sandbox, player);
        if (isTrial(sandbox.getServer())) return;
        player.sendSystemMessage(Component.literal(
                "现在是选点阶段：左键点一下地面（或 /worldbox game place <x> <z>）立国，"
                        + "全员选完自动开跑。"));
        // Item 486：首次进世界时主动广播一次操作引导（J/G/B 等按键），记过标记就不重复。
        OnboardHintService.hintOnce(player);
    }

    private static void sendTerrain(ServerLevel sandbox, ServerPlayer player) {
        // 客户端拿高度图建远景网格，选点高亮要靠它。
        try {
            com.yumo233.worldbox.far.SandboxHeightmapSender.send(sandbox, player);
        } catch (Throwable t) {
            LOGGER.warn("[worldbox] 给 {} 推远景高度图失败",
                    player.getGameProfile().getName(), t);
        }
    }

    /** 重建沙盘之前把人请出这一层（回主世界出生点），顺便把游戏模式还原。 */
    private static int recallFromOverview(MinecraftServer server) {
        ServerLevel home = server.overworld();
        ServerLevel sandbox = SandboxLevels.level(server);
        int moved = 0;
        for (ServerPlayer player : online(server)) {
            if (player.level() != sandbox) {
                continue;
            }
            try {
                restoreMode(server, player);
                net.minecraft.core.BlockPos spawn = home.getSharedSpawnPos();
                home.getChunk(spawn.getX() >> 4, spawn.getZ() >> 4);
                int surface = home.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                        spawn.getX(), spawn.getZ());
                player.teleportTo(home, spawn.getX() + 0.5, Math.max(surface, home.getMinBuildHeight() + 1),
                        spawn.getZ() + 0.5, player.getYRot(), player.getXRot());
                player.setDeltaMovement(0.0, 0.0, 0.0);
                player.fallDistance = 0.0F;
                moved++;
            } catch (Throwable t) {
                LOGGER.warn("[worldbox] 请出沙盘失败：{}", player.getGameProfile().getName(), t);
            }
        }
        // 传送也可能被别的模组取消。只要还有人留在旧层，就不能关掉它。
        for (ServerPlayer player : online(server)) {
            if (player.level() == sandbox) return -1;
        }
        return moved;
    }

    /** 把选点期间的旁观者模式还回去。 */
    private static void restoreModes(MinecraftServer server, SimControl sim) {
        for (ServerPlayer player : participants(server)) {
            restoreMode(server, player, sim);
        }
    }

    private static void restoreMode(MinecraftServer server, ServerPlayer player) {
        restoreMode(server, player, null);
    }

    private static void restoreMode(MinecraftServer server, ServerPlayer player, SimControl landingBoard) {
        GameType previous = PREVIOUS_MODES.remove(player.getUUID());
        // 内存里没有（崩服重开后）就回落盘上那份；取走即删，免得下一局又翻出来。
        GameType persisted = GameSavedData.get(server).takePreviousMode(player.getUUID());
        if (previous == null) {
            previous = persisted;
        }
        if (previous == null) {
            return;
        }
        ServerLevel sandbox = SandboxLevels.level(server);
        if (landingBoard != null && player.level() == sandbox) {
            landFromOverview(sandbox, player, landingBoard);
        }
        if (player.gameMode.getGameModeForPlayer() != previous) {
            player.setGameMode(previous);
        }
        player.getAbilities().flying = false;
        player.onUpdateAbilities();
        if (landingBoard != null && player.level() == sandbox) sendGround(sandbox, player);
    }

    private static void landFromOverview(ServerLevel sandbox, ServerPlayer player, SimControl sim) {
        Polity polity = sim.polity(sim.playerPolityId(player.getUUID().toString()));
        City capital = polity == null ? null : sim.city(polity.capitalCityId);
        int x = capital == null ? sim.size() / 2 : capital.x;
        int z = capital == null ? sim.size() / 2 : CityPlots.entranceZ(capital.tier, capital.z);
        // 远处首都的区块可能尚未到 FULL。Level.getHeight 在未加载列上可能返回世界底。
        for (int radius = 0; radius <= 8; radius++) {
            for (int dz = -radius; dz <= radius; dz++) {
                for (int dx = -radius; dx <= radius; dx++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != radius) continue;
                    int bx = x + dx, bz = z + dz;
                    if (!SandboxParams.get().containsBlock(bx, bz)) continue;
                    var chunk = sandbox.getChunk(bx >> 4, bz >> 4);
                    int floor = chunk.getHeight(Heightmap.Types.MOTION_BLOCKING, bx, bz);
                    if (floor < sandbox.getMinBuildHeight() || floor + 2 >= sandbox.getMaxBuildHeight()) continue;
                    BlockPos support = new BlockPos(bx, floor, bz);
                    if (!chunk.getBlockState(support).isFaceSturdy(sandbox, support, Direction.UP)
                            || !chunk.getBlockState(support.above()).getCollisionShape(sandbox, support.above()).isEmpty()
                            || !chunk.getBlockState(support.above(2)).getCollisionShape(sandbox, support.above(2)).isEmpty()) {
                        continue;
                    }
                    player.teleportTo(sandbox, bx + 0.5, floor + 1.0, bz + 0.5, player.getYRot(), player.getXRot());
                    player.setDeltaMovement(0.0, 0.0, 0.0);
                    player.fallDistance = 0.0F;
                    return;
                }
            }
        }
        // 取消选点时中心可能是湖面，至少落在已加载的水面上方。
        int top = sandbox.getChunk(x >> 4, z >> 4).getHeight(Heightmap.Types.MOTION_BLOCKING, x, z);
        player.teleportTo(sandbox, x + 0.5, Math.max(top + 1, SandboxParams.SEA_LEVEL), z + 0.5,
                player.getYRot(), player.getXRot());
        player.setDeltaMovement(0.0, 0.0, 0.0);
        player.fallDistance = 0.0F;
    }

    /** 先恢复棋盘，再让模拟读城、玩家收高度图。下一局种子不能改变这局的河道。 */
    @SubscribeEvent
    public static void onServerStarted(ServerStartedEvent event) {
        MinecraftServer server = event.getServer();
        if (server instanceof net.minecraft.gametest.framework.GameTestServer) return;
        GameSavedData data = GameSavedData.get(server);
        if (!data.hasState()) return;
        GameState saved = data.state();
        int size = saved.boardSize();
        // 早期存档的区块仍在数据包挂载的共享维度中。
        if (saved.boardFolder().isEmpty()) {
            if (saved.round() > 0 && size == SandboxParams.clamp(size)) {
                SandboxParams.set(new SandboxParams(size));
            }
            if (saved.round() > 0 && saved.roundSeed() != 0L) {
                SandboxLevels.syncGeneratorSeed(server, saved.roundSeed());
            }
            return;
        }
        if (saved.round() <= 0 || size != SandboxParams.clamp(size) || SandboxLevels.level(server) == null) {
            throw new IllegalStateException("本局沙盘的回合、尺寸或维度无法恢复，已停止加载");
        }
        SandboxParams.set(new SandboxParams(size));
        SandboxLevels.Result result = SandboxLevels.resumeBoard(server, saved.roundSeed(), saved.boardFolder());
        if (!result.ok()) {
            throw new IllegalStateException("无法恢复本局沙盘，停止加载以免覆盖旧局。" + result.message());
        }
        LOGGER.info("[worldbox] 已恢复第 {} 局河湖，种子 {}，边长 {}", saved.round(), saved.roundSeed(), size);
    }

    /** 玩家能行动前先送脚下的区块。其余区块仍由原版按视距发送。 */
    private static void sendGround(ServerLevel level, ServerPlayer player) {
        if (player.isSpectator() || level.getServer().getPlayerList().getPlayer(player.getUUID()) != player) return;
        var pos = player.chunkPosition();
        var chunk = level.getChunk(pos.x, pos.z);
        player.connection.send(new ClientboundSetChunkCacheCenterPacket(pos.x, pos.z));
        player.connection.send(new ClientboundLevelChunkWithLightPacket(chunk,
                level.getChunkSource().getLightEngine(), null, null));
    }

    public static void applyTrialMode(ServerPlayer player) {
        GameType mode = trialCommander(player) ? GameType.CREATIVE : GameType.SPECTATOR;
        if (player.gameMode.getGameModeForPlayer() == mode) return;
        player.setGameMode(mode);
        player.getAbilities().flying = true;
        player.onUpdateAbilities();
    }

    @SubscribeEvent
    public static void onPlayerLoggedIn(PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || player.getServer() == null) {
            return;
        }
        MinecraftServer server = player.getServer();
        GameState state = state(server);
        if (state.trial()) {
            ServerLevel board = SandboxLevels.level(server);
            if (board == null) return;
            SandboxParams params = SandboxParams.get();
            enterOverview(board, player, params.centerX(), params.overviewY(board.getMaxBuildHeight()), params.centerZ());
            if (state.phase() == GamePhase.RUNNING) applyTrialMode(player);
            GameUiSyncService.pushTo(player, "");
            return;
        }
        if (state.phase() != GamePhase.PLACING) {
            ServerLevel sandbox = SandboxLevels.level(server);
            boolean inBoard = player.level() == sandbox;
            boolean wasSpectator = player.isSpectator();
            restoreMode(server, player, inBoard ? SimHost.get(server) : null);
            if (inBoard) {
                if (!wasSpectator) sendGround(sandbox, player);
                sendTerrain(sandbox, player);
            }
            GameUiSyncService.pushTo(player, "");
            return;
        }
        SimControl sim = SimHost.get(server);
        ServerLevel sandbox = SandboxLevels.level(server);
        if (sim == null || sandbox == null) {
            return;
        }
        preparePlacement(server, state, sim);
        if (state.participants().contains(player.getUUID().toString())) {
            SandboxParams params = SandboxParams.get();
            enterOverview(sandbox, player, params.centerX(), params.overviewY(sandbox.getMaxBuildHeight()),
                    params.centerZ());
            SetupSyncService.pushGridTo(player);
        } else if (player.level() == sandbox) {
            // 旁观者也可能在选点时留在沙盘里，重登后需要重新收地形。
            sendTerrain(sandbox, player);
        }
        GameUiSyncService.pushTo(player, "");
    }

    // ---------------------------------------------------------------- 规则

    public static Outcome setRule(MinecraftServer server, String key, String value) {
        GameState state = state(server);
        GameRules.Field field = GameRules.Field.byKey(key);
        if (field == null) {
            return Outcome.fail("没有这个规则字段：" + key + "。可用字段：" + GameRules.Field.keys());
        }
        if (field.developmentOpeningOnly() && !developmentOpening(server)) {
            return Outcome.fail(SELECT_PRESET);
        }
        if (state.trial() && state.phase() == GamePhase.PLACING
                && (field == GameRules.Field.START_POPULATION || field == GameRules.Field.SETTLE_MIN_DISTANCE)) {
            return Outcome.fail("准备大厅已生成起点，请取消报名后再修改开局人口或建城距离");
        }
        boolean nextSeed = field == GameRules.Field.WORLD_SEED && state.phase() == GamePhase.ENDED;
        if (field.mapLocked && state.phase().mapLocked() && !nextSeed) {
            return Outcome.fail("地图已锁定，要改就重建世界");
        }
        GameRules.Result result = state.rules().set(field, value);
        if (!result.ok()) {
            return Outcome.fail(result.message());
        }
        if (field == GameRules.Field.WORLD_SEED) {
            // 即便重填上一局掷出的数字，也按房主明确指定的种子开下一局。
            state.setRandomSeed(state.rules().worldSeed() == 0L);
        }
        applyHotRule(server, state, field);
        persist(server, state);
        // 界面上「当前规则」那一段要立刻变，不用等下一次轮询。
        GameUiSyncService.pushNow(server);
        LOGGER.info("[worldbox] 规则变更：{}", result.message());
        return Outcome.ok(result.message());
    }

    private static void applyHotRule(MinecraftServer server, GameState state, GameRules.Field field) {
        if (field == GameRules.Field.GOD_TOOLS_ENABLED) {
            // 规则卡一开一关，客户端的上帝面板要立刻出现 / 消失：直接把带新权限位的快照推一遍，
            // 不等下一次 tick 的签名比较。跟 sim 在不在没关系，所以放在最前面。
            SimSyncService.pushNow(server);
            LOGGER.info("[worldbox] 上帝工具规则：{}（本局房主 {}）",
                    state.rules().godToolsEnabled() ? "开" : "关",
                    state.hostUuid().isBlank() ? "(没快照，按现场算)" : state.hostUuid());
            return;
        }
        SimControl sim = SimHost.peek(server);
        if (sim == null) {
            return;
        }
        GameRules rules = state.rules();
        try {
            switch (field) {
                case SETTLE_MIN_DISTANCE -> sim.setSettleMinDistance(rules.settleMinDistance());
                case MARCH_SPEED_BLOCKS_PER_DAY -> sim.setMarchSpeed(rules.marchSpeedBlocksPerDay());
                case GLOBAL_SPEED -> {
                    // 只有 RUNNING 才碰速度；PLACING/ENDED 的暂停不能被一条规则改回来。
                    if (state.phase() == GamePhase.RUNNING) {
                        sim.setSpeed(rules.globalSpeed());
                    }
                }
                case AI_CAN_DECLARE_WAR_ON_PLAYER -> {
                    // 开关是热项：界面点完立刻下发给模拟核心，不必等下一次 tick。
                    sim.setAiCanDeclareWarOnPlayer(rules.aiCanDeclareWarOnPlayer());
                    LOGGER.info("[worldbox] AI 向玩家宣战开关：{}",
                            rules.aiCanDeclareWarOnPlayer() ? "开" : "关");
                }
                case AUTO_DISASTERS -> sim.setAutoDisasterEnabled(rules.autoDisasters(false));
                default -> {
                    // startPopulation / wildAiPolities 等留给各自批次接线。
                }
            }
        } catch (IllegalArgumentException e) {
            LOGGER.warn("[worldbox] 规则热生效失败：{}", e.getMessage());
        }
    }

    // ---------------------------------------------------------------- tick

    /** 推进选点阶段，结算多人对局，检查旧模式的暂停与公告。 */
    public static void tick(MinecraftServer server) {
        if (preparingReplacement(server) && !TrialServer.active(server)) {
            cancelTrial(server);
            return;
        }
        GameState state = state(server);
        SimControl sim = SimHost.get(server);
        if (sim == null) {
            return;
        }
        if (state.trial() && state.phase() == GamePhase.PLACING) {
            if (sim.speed() != 0) sim.setSpeed(0);
            if (TrialServer.active(server)) TrialServer.tick(server);
            else end(server);
            return;
        }
        if (state.trial() && state.phase() == GamePhase.RUNNING) {
            state.frontier.tick(server, SimHost.get(server));
            for (ServerPlayer player : online(server)) {
                if (player.level() == SandboxLevels.level(server) && !player.isSpectator()
                        && !trialCommander(player)) applyTrialMode(player);
            }
        }
        if (state.phase().pausesTime()) {
            if (sim.speed() != 0) {
                sim.setSpeed(0);
            }
            if (state.phase() == GamePhase.PLACING) {
                preparePlacement(server, state, sim);
                if (allPlaced(server)) {
                    beginRunning(server);
                }
            } else if (isCompetitive(state)) {
                SetupSession.get(server).closePlacement();
                sim.takeJumpDays(Integer.MAX_VALUE);
            }
            return;
        }
        if (state.phase() == GamePhase.RUNNING) {
            announceDestructions(server, sim);
            if (isCompetitive(state)) {
                checkCompetitiveEnding(server, state, sim);
            } else {
                pauseAtTimeLimit(server, sim);
                checkSurvivors(server);
            }
        }
    }

    private static void checkCompetitiveEnding(MinecraftServer server, GameState state, SimControl sim) {
        // 已有多人存档可能还留着最后落点者的全局默认王国。
        if (sim.playerPolityId() != 0) {
            sim.setPlayerPolity(0);
        }
        SimEnding ending = sim.ending();
        if (ending == null && !sim.polities().isEmpty()) {
            return;
        }
        String result;
        if (ending == null || ending.victorPolityId() == 0) {
            result = "所有王国均已灭亡，本局没有胜者。";
        } else if (ending.kind() == SimEnding.Kind.LAST_POLITY) {
            result = "「" + ending.victorName() + "」成为最后存活的王国，赢得本局！";
        } else {
            result = "对局时限已到，「" + ending.victorName() + "」以 " + ending.topScore() + " 分赢得本局！";
        }
        finishRound(server, state, sim, "第 " + state.round() + " 局结束。" + result);
    }

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Pre event) {
        tick(event.getServer());
    }

    /** Called before and after a batch advances so jumps also stop at the first day limit. */
    public static boolean pauseAtTimeLimit(MinecraftServer server, SimControl sim) {
        GameState state = state(server);
        if (state.phase() != GamePhase.RUNNING || isCompetitive(state) || state.timeLimitPauseApplied()) {
            return false;
        }
        int days = state.rules().maxGameDays();
        if (days <= 0 || sim.day() < days) {
            return false;
        }
        state.setTimeLimitPauseApplied(true);
        state.setTimeLimitPausedAtMillis(clock.getAsLong());
        sim.setSpeed(0);
        sim.takeJumpDays(Integer.MAX_VALUE);
        TIME_LIMIT_PAUSES.merge(server, 1, Integer::sum);
        TIME_LIMIT_ANNOUNCEMENTS.merge(server, 1, Integer::sum);
        broadcast(server, "对局时长上限（" + days + " 天 / " + SimRules.yearsForDays(days)
                + " 年）已到，时间暂停；房主或上帝可以手动恢复。");
        SimHost.saveNowIfLoaded(server);
        persist(server, state);
        LOGGER.info("[worldbox] 对局时长上限触发：{} 天，时间已暂停", days);
        return true;
    }

    /**
     * 只剩一国时全服公告一次。不强制停局，状态仍是 RUNNING，时间照跑。
     * 只在「本来不止一国」时才公告，避免开局就只有一国的空局误报。
     */
    public static void checkSurvivors(MinecraftServer server) {
        GameState state = state(server);
        if (state.phase() != GamePhase.RUNNING || isCompetitive(state) || state.survivorAnnounced()) {
            return;
        }
        SimView sim = SimHost.peek(server);
        if (sim == null) {
            return;
        }
        int total = sim.polities().size();
        int alive = 0;
        Polity last = null;
        for (Polity polity : sim.polities()) {
            if (!polity.cityIds.isEmpty()) {
                alive++;
                last = polity;
            }
        }
        if (alive != 1 || last == null) return;
        boolean rivalDestroyed = total == 1 && sim.recentEvents(EventLogWindow).stream()
                .anyMatch(event -> event.kind() == SimEventKind.POLITY_DESTROYED
                        && sim.polity(event.polityId()) == null);
        if (total > 1 || rivalDestroyed) {
            state.setSurvivorAnnounced(true);
            SURVIVOR_ANNOUNCEMENTS.merge(server, 1, Integer::sum);
            broadcast(server, "只剩「" + last.name + "」一国，天下大势已定！");
            persist(server, state);
            LOGGER.info("[worldbox] 只剩一国公告：{}", last.name);
        }
    }

    /**
     * 灭国公告（item 99）：把模拟核心新产生的 {@link SimEventKind#POLITY_DESTROYED} 转成
     * 一条全服聊天。对局结算由 {@link #checkCompetitiveEnding} 统一处理。
     *
     * <p>水位线用的是 {@code eventCount()}（累计产生条数）：新事件一定是最近那几条，
     * 所以拿 {@code total - seen} 当窗口，逐条过滤灭国事件即可，不用扫全量。</p>
     */
    private static void announceDestructions(MinecraftServer server, SimView sim) {
        long total = sim.eventCount();
        long seen = DESTROYED_WATERMARK.getOrDefault(server, total);
        if (total < seen) {
            seen = total; // 模拟被重置过（新开一局），从头再看一遍
        }
        DESTROYED_WATERMARK.put(server, total);
        if (total == seen) {
            return;
        }
        int fresh = (int) Math.min(total - seen, EventLogWindow);
        for (SimEvent event : sim.recentEvents(fresh)) {
            if (event.kind() != SimEventKind.POLITY_DESTROYED) {
                continue;
            }
            Object[] params = event.params();
            String victim = params.length > 0 ? String.valueOf(params[0]) : "";
            String killer = params.length > 1 && !String.valueOf(params[1]).isEmpty()
                    ? String.valueOf(params[1]) : null;
            broadcast(server, killer == null
                    ? "「" + victim + "」亡国了，天下再无此国！"
                    : "「" + victim + "」亡国了，最后一城被「" + killer + "」拿下！");
            LOGGER.info("[worldbox] 灭国公告：{}", victim);
        }
    }

    // ---------------------------------------------------------------- 只读文本


    /** {@code /worldbox game} 的简短状态。 */
    public static String brief(MinecraftServer server) {
        GameState state = state(server);
        return "对局 " + state.phase().describe() + " · 第 " + state.round() + " 局 · 第 " + dayOf(server)
                + " 天 · " + speedOf(server) + "×";
    }

    /** {@code /worldbox game status} 的详细状态。 */
    public static String status(MinecraftServer server) {
        GameState state = state(server);
        GameRules rules = state.rules();
        List<String> lines = new ArrayList<>();
        lines.add("阶段：" + state.phase().describe());
        lines.add("第 " + state.round() + " 局 · 第 " + dayOf(server) + " 天 · 模拟速度 " + speedOf(server)
                + "×（规则全局速度 " + rules.globalSpeed() + "×）");
        lines.add("本局种子：" + (state.roundSeed() == 0L ? "未定（还没开局）"
                : state.roundSeed() + (state.randomSeed() ? "（随机）" : "（规则指定）")));
        lines.add("世界尺寸：" + rules.worldSize() + "×" + rules.worldSize() + "（沙盘实际 "
                + SandboxParams.get().size() + "×" + SandboxParams.get().size() + "）");
        int total = participants(server).size();
        int done = placedCount(server);
        lines.add("选点进度：已选 " + done + "/" + total + "（还剩 " + Math.max(0, total - done) + " 人）");
        SimView sim = SimHost.peek(server);
        if (sim == null) {
            lines.add("王国：模拟核心还没起来，0 个");
            lines.add("野生 AI 王国：0 个");
        } else {
            int wild = 0;
            for (Polity polity : sim.polities()) {
                if (polity.playerUuid == null || polity.playerUuid.isBlank()) {
                    wild++;
                }
            }
            lines.add("王国：" + sim.polities().size() + " 个（野生 AI " + wild + " 个）");
            for (Polity polity : sim.polities()) {
                lines.add("  - " + polity.name + "（玩家：" + playerName(server, polity.playerUuid)
                        + "）城 " + polity.cityIds.size() + " / 兵 " + polity.totalTroops());
            }
        }
        lines.add("规则：" + rules.summary());
        return String.join("\n", lines);
    }

    /** {@code /worldbox game rules}。 */
    public static String rulesText(MinecraftServer server) {
        return state(server).rules().describeLines();
    }

    // ---------------------------------------------------------------- 暂停 / 恢复 / 存活计数

    /**
     * 手动暂停：只对 RUNNING 有意义。PLACING / ENDED 本来就被 {@link #tick} 强制 0 速。
     */
    public static Outcome pause(MinecraftServer server) {
        GameState state = state(server);
        if (state.phase() != GamePhase.RUNNING) {
            return Outcome.fail("只有进行中的对局才能暂停（当前 " + state.phase().describe() + "）");
        }
        SimControl sim = SimHost.peek(server);
        if (sim == null) {
            return Outcome.fail("模拟核心还没起来，稍等一下再试");
        }
        if (sim.speed() == 0) {
            return Outcome.ok("时间本来就是暂停的");
        }
        sim.setSpeed(0);
        persist(server, state);
        broadcast(server, "房主暂停了时间。");
        LOGGER.info("[worldbox] 手动暂停（第 {} 局 · 第 {} 天）", state.round(), sim.day());
        return Outcome.ok("时间已暂停");
    }

    /**
     * 手动恢复：把模拟速度调回规则里的全局速度。
     */
    public static Outcome resume(MinecraftServer server) {
        GameState state = state(server);
        if (state.phase() != GamePhase.RUNNING) {
            return Outcome.fail("只有进行中的对局才能恢复（当前 " + state.phase().describe() + "）");
        }
        SimControl sim = SimHost.peek(server);
        if (sim == null) {
            return Outcome.fail("模拟核心还没起来，稍等一下再试");
        }
        int speed = state.rules().globalSpeed();
        if (sim.speed() == speed) {
            return Outcome.ok("时间本来就在走（" + speed + "×）");
        }
        sim.setSpeed(speed);
        SimHost.saveNowIfLoaded(server);
        persist(server, state);
        broadcast(server, "房主恢复了时间（" + speed + "×）。");
        LOGGER.info("[worldbox] 手动恢复（第 {} 局 · 第 {} 天 · {}×）", state.round(), sim.day(), speed);
        return Outcome.ok("时间已恢复（" + speed + "×）");
    }

    /**
     * 还剩几个王国（还有城的才算活着）。没起模拟核心时按 0 算。
     */
    public static int survivors(MinecraftServer server) {
        SimView sim = SimHost.peek(server);
        if (sim == null) {
            return 0;
        }
        int alive = 0;
        for (Polity polity : sim.polities()) {
            if (!polity.cityIds.isEmpty()) {
                alive++;
            }
        }
        return alive;
    }

    /** 当前阶段（给 UI 发包用）。 */
    public static GamePhase phase(MinecraftServer server) {
        return state(server).phase();
    }

    /** 当前天数（给 UI 发包用）。 */
    public static long day(MinecraftServer server) {
        return dayOf(server);
    }

    /** 当前模拟速度（给 UI 发包用）。 */
    public static int speed(MinecraftServer server) {
        return speedOf(server);
    }

    /** 当前局号。 */
    public static int round(MinecraftServer server) {
        return state(server).round();
    }

    private static long dayOf(MinecraftServer server) {
        SimView sim = SimHost.peek(server);
        return sim == null ? 0L : sim.day();
    }

    private static int speedOf(MinecraftServer server) {
        SimView sim = SimHost.peek(server);
        return sim == null ? 0 : sim.speed();
    }

    private static String playerName(MinecraftServer server, String uuid) {
        if (uuid == null || uuid.isBlank()) {
            return "—";
        }
        try {
            ServerPlayer player = server.getPlayerList().getPlayer(UUID.fromString(uuid));
            return player == null ? uuid : player.getGameProfile().getName();
        } catch (IllegalArgumentException e) {
            return uuid;
        }
    }

    // ---------------------------------------------------------------- 内部

    private static void pauseTime(MinecraftServer server) {
        SimControl sim = SimHost.get(server);
        if (sim != null && sim.speed() != 0) {
            sim.setSpeed(0);
        }
    }

    private static void persist(MinecraftServer server, GameState state) {
        if (!preparingReplacement(server)) GameSavedData.get(server).setState(state);
    }

    private static void broadcast(MinecraftServer server, String message) {
        server.getPlayerList().broadcastSystemMessage(Component.literal(message), false);
    }

    @SubscribeEvent
    public static void onStopping(net.neoforged.neoforge.event.server.ServerStoppingEvent event) {
        MinecraftServer server = event.getServer();
        TrialServer.close(server);
        if (preparingReplacement(server)) restorePreviousRound(server);
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        MinecraftServer server = event.getServer();
        STATES.remove(server);
        if (REPLACEMENTS.remove(server) != null) {
            CityBuilder.onLevelReplaced(server, true);
            CityBuildSavedData.discardPreview(server);
        }
        SURVIVOR_ANNOUNCEMENTS.remove(server);
        TIME_LIMIT_PAUSES.remove(server);
        TIME_LIMIT_ANNOUNCEMENTS.remove(server);
        PARTICIPANTS.remove(server);
        DESTROYED_WATERMARK.remove(server);
        // 只清内存缓存；盘上那份 previousModes 要留给重开后的 restoreMode 用
        PREVIOUS_MODES.clear();
        SandboxLevels.clear(server);
    }
}
