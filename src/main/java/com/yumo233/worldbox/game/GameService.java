package com.yumo233.worldbox.game;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.LongSupplier;

import org.slf4j.Logger;

import com.mojang.logging.LogUtils;
import com.yumo233.worldbox.sim.Polity;
import com.yumo233.worldbox.sim.SandboxSim;
import com.yumo233.worldbox.sim.SimEvent;
import com.yumo233.worldbox.sim.SimEventKind;
import com.yumo233.worldbox.sim.SimHost;

import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * 对局状态机的服务端权威实现：阶段流转、规则热生效、暂停/恢复、一次性公告。
 *
 * <p>阶段：{@code IDLE -> PLACING -> RUNNING -> ENDED -> (next) -> PLACING}。
 * PLACING / ENDED 强制把模拟速度压到 0，RUNNING 恢复成规则里的 {@code globalSpeed}。</p>
 *
 * <p>注册方式跟 {@link SimHost} 一样走 {@code NeoForge.EVENT_BUS.register(GameService.class)}。</p>
 */
public final class GameService {

    private static final Logger LOGGER = LogUtils.getLogger();

    /** 每台服务器一份状态。identity 语义跟 SimHost 保持一致。 */
    private static final Map<MinecraftServer, GameState> STATES = new IdentityHashMap<>();
    private static final Map<MinecraftServer, Integer> SURVIVOR_ANNOUNCEMENTS = new IdentityHashMap<>();
    private static final Map<MinecraftServer, Integer> TIME_LIMIT_PAUSES = new IdentityHashMap<>();
    private static final Map<MinecraftServer, Integer> TIME_LIMIT_ANNOUNCEMENTS = new IdentityHashMap<>();

    /**
     * 灭国公告的水位线（item 99）：这个服务器已经播报到第几条事件（{@link SandboxSim#eventCount()}）。
     * 灭国即胜只公告、不停局，所以这里只负责「每人看到一条全服日志」。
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
        return loaded;
    }

    /** 只给 GameTest 用：重置成 IDLE + 默认规则，并清掉计数器/假时钟。 */
    public static void resetForTesting(MinecraftServer server) {
        GameState fresh = new GameState();
        GameSavedData.get(server).setState(fresh);
        STATES.put(server, fresh);
        SURVIVOR_ANNOUNCEMENTS.remove(server);
        TIME_LIMIT_PAUSES.remove(server);
        TIME_LIMIT_ANNOUNCEMENTS.remove(server);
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

    // ---------------------------------------------------------------- 阶段流转

    public static Outcome start(MinecraftServer server) {
        GameState state = state(server);
        GamePhase phase = state.phase();
        if (phase == GamePhase.PLACING || phase == GamePhase.RUNNING) {
            return Outcome.fail("已经在局中（" + phase.describe() + "）");
        }
        state.setPhase(GamePhase.PLACING);
        state.resetRunFlags();
        pauseTime(server);
        persist(server, state);
        LOGGER.info("[worldbox] 对局阶段 -> PLACING（时间已暂停）");
        return Outcome.ok("进入选点阶段（时间已暂停）。选完点后开始对局。");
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
        state.setPhase(GamePhase.ENDED);
        pauseTime(server);
        persist(server, state);
        LOGGER.info("[worldbox] 对局阶段 -> ENDED（时间已暂停）");
        return Outcome.ok("对局结束（时间已暂停）");
    }

    public static Outcome next(MinecraftServer server) {
        GameState state = state(server);
        if (state.phase() != GamePhase.ENDED) {
            return Outcome.fail("只有已结束的对局才能开下一局（当前 " + state.phase().describe() + "）");
        }
        SandboxSim sim = SimHost.get(server);
        if (sim != null) {
            sim.resetToEmpty();
        }
        state.setPhase(GamePhase.PLACING);
        state.resetRunFlags();
        pauseTime(server);
        persist(server, state);
        LOGGER.info("[worldbox] 对局阶段 -> PLACING（下一局，天数/王国已重置）");
        return Outcome.ok("已重置天数和王国，进入选点阶段（时间已暂停）。");
    }

    /**
     * PLACING -> RUNNING。第一批没有选点界面，这条边留给下一批的选点完成按钮和 GameTest 调用，
     * 不挂指令。
     */
    public static Outcome beginRunning(MinecraftServer server) {
        GameState state = state(server);
        if (state.phase() != GamePhase.PLACING) {
            return Outcome.fail("只有选点阶段才能开始对局（当前 " + state.phase().describe() + "）");
        }
        state.setPhase(GamePhase.RUNNING);
        state.setRunStartedAtMillis(clock.getAsLong());
        state.setTimeLimitPauseApplied(false);
        state.setTimeLimitPausedAtMillis(0L);
        SandboxSim sim = SimHost.get(server);
        if (sim != null) {
            sim.setSpeed(state.rules().globalSpeed());
        }
        persist(server, state);
        LOGGER.info("[worldbox] 对局阶段 -> RUNNING（速度 {}×）", state.rules().globalSpeed());
        return Outcome.ok("对局开始（" + state.rules().globalSpeed() + "× 速度）");
    }

    // ---------------------------------------------------------------- 规则

    public static Outcome setRule(MinecraftServer server, String key, String value) {
        GameState state = state(server);
        GameRules.Field field = GameRules.Field.byKey(key);
        if (field == null) {
            return Outcome.fail("没有这个规则字段：" + key + "。可用字段：" + GameRules.Field.keys());
        }
        if (field.mapLocked && state.phase().mapLocked()) {
            return Outcome.fail("地图已锁定，要改就重建世界");
        }
        GameRules.Result result = state.rules().set(field, value);
        if (!result.ok()) {
            return Outcome.fail(result.message());
        }
        applyHotRule(server, state, field);
        persist(server, state);
        LOGGER.info("[worldbox] 规则变更：{}", result.message());
        return Outcome.ok(result.message());
    }

    private static void applyHotRule(MinecraftServer server, GameState state, GameRules.Field field) {
        SandboxSim sim = SimHost.peek(server);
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
                default -> {
                    // startPopulation / wildAiPolities / godToolsEnabled 等留给各自批次接线。
                }
            }
        } catch (IllegalArgumentException e) {
            LOGGER.warn("[worldbox] 规则热生效失败：{}", e.getMessage());
        }
    }

    // ---------------------------------------------------------------- tick

    /** 服务端权威节拍：暂停阶段压速度，RUNNING 检查时长上限和王国存活。 */
    public static void tick(MinecraftServer server) {
        GameState state = state(server);
        SandboxSim sim = SimHost.get(server);
        if (sim == null) {
            return;
        }
        if (state.phase().pausesTime()) {
            if (sim.speed() != 0) {
                sim.setSpeed(0);
            }
            return;
        }
        if (state.phase() == GamePhase.RUNNING) {
            checkTimeLimit(server, state, sim);
            checkSurvivors(server);
            announceDestructions(server, sim);
        }
    }

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Pre event) {
        tick(event.getServer());
    }

    private static void checkTimeLimit(MinecraftServer server, GameState state, SandboxSim sim) {
        if (state.timeLimitPauseApplied()) {
            return;
        }
        int minutes = state.rules().maxGameMinutes();
        if (minutes <= 0) {
            return;
        }
        long elapsed = clock.getAsLong() - state.runStartedAtMillis();
        if (elapsed < minutes * 60_000L) {
            return;
        }
        state.setTimeLimitPauseApplied(true);
        state.setTimeLimitPausedAtMillis(clock.getAsLong());
        sim.setSpeed(0);
        TIME_LIMIT_PAUSES.merge(server, 1, Integer::sum);
        TIME_LIMIT_ANNOUNCEMENTS.merge(server, 1, Integer::sum);
        broadcast(server, "对局时长上限（" + minutes + " 分钟）已到，时间暂停；房主或上帝可以手动恢复。");
        persist(server, state);
        LOGGER.info("[worldbox] 对局时长上限触发：{} 分钟，时间已暂停", minutes);
    }

    /**
     * 只剩一国时全服公告一次。不强制停局，状态仍是 RUNNING，时间照跑。
     * 只在「本来不止一国」时才公告，避免开局就只有一国的空局误报。
     */
    public static void checkSurvivors(MinecraftServer server) {
        GameState state = state(server);
        if (state.phase() != GamePhase.RUNNING || state.survivorAnnounced()) {
            return;
        }
        SandboxSim sim = SimHost.peek(server);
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
        if (alive == 1 && total > 1 && last != null) {
            state.setSurvivorAnnounced(true);
            SURVIVOR_ANNOUNCEMENTS.merge(server, 1, Integer::sum);
            broadcast(server, "只剩「" + last.name + "」一国，天下大势已定！");
            persist(server, state);
            LOGGER.info("[worldbox] 只剩一国公告：{}", last.name);
        }
    }

    /**
     * 灭国公告（item 99）：把模拟核心新产生的 {@link SimEventKind#POLITY_DESTROYED} 转成
     * 一条全服聊天。规则已定「灭国即胜只公告、不停局」，所以只播报、不改状态。
     *
     * <p>水位线用的是 {@code eventCount()}（累计产生条数）：新事件一定是最近那几条，
     * 所以拿 {@code total - seen} 当窗口，逐条过滤灭国事件即可，不用扫全量。</p>
     */
    private static void announceDestructions(MinecraftServer server, SandboxSim sim) {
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
        return "对局 " + state.phase().describe() + " · 第 " + dayOf(server) + " 天 · " + speedOf(server) + "×";
    }

    /** {@code /worldbox game status} 的详细状态。 */
    public static String status(MinecraftServer server) {
        GameState state = state(server);
        List<String> lines = new ArrayList<>();
        lines.add("阶段：" + state.phase().describe());
        lines.add("第 " + dayOf(server) + " 天 · 模拟速度 " + speedOf(server) + "×（规则全局速度 "
                + state.rules().globalSpeed() + "×）");
        SandboxSim sim = SimHost.peek(server);
        if (sim == null) {
            lines.add("王国：模拟核心还没起来，0 个");
        } else {
            lines.add("王国：" + sim.polities().size() + " 个");
            for (Polity polity : sim.polities()) {
                lines.add("  - " + polity.name + "（玩家：" + playerName(server, polity.playerUuid)
                        + "）城 " + polity.cityIds.size() + " / 兵 " + polity.totalTroops());
            }
        }
        lines.add("规则：" + state.rules().summary());
        return String.join("\n", lines);
    }

    /** {@code /worldbox game rules}。 */
    public static String rulesText(MinecraftServer server) {
        return state(server).rules().describeLines();
    }

    private static long dayOf(MinecraftServer server) {
        SandboxSim sim = SimHost.peek(server);
        return sim == null ? 0L : sim.day();
    }

    private static int speedOf(MinecraftServer server) {
        SandboxSim sim = SimHost.peek(server);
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
        SandboxSim sim = SimHost.get(server);
        if (sim != null && sim.speed() != 0) {
            sim.setSpeed(0);
        }
    }

    private static void persist(MinecraftServer server, GameState state) {
        GameSavedData.get(server).setState(state);
    }

    private static void broadcast(MinecraftServer server, String message) {
        server.getPlayerList().broadcastSystemMessage(Component.literal(message), false);
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        MinecraftServer server = event.getServer();
        STATES.remove(server);
        SURVIVOR_ANNOUNCEMENTS.remove(server);
        TIME_LIMIT_PAUSES.remove(server);
        TIME_LIMIT_ANNOUNCEMENTS.remove(server);
    }
}
