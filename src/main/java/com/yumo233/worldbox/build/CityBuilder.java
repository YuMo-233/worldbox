package com.yumo233.worldbox.build;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.slf4j.Logger;

import com.mojang.logging.LogUtils;
import com.yumo233.worldbox.Config;
import com.yumo233.worldbox.far.SandboxHeightmapFactory;
import com.yumo233.worldbox.far.SandboxHeightmapSender;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sandbox.SandboxHeightmap;
import com.yumo233.worldbox.sandbox.SandboxParams;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.SandboxSim;
import com.yumo233.worldbox.sim.SimHost;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.levelgen.Heightmap;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * M3 城市建造执行器：每 tick 读一遍模拟核心的城，把「目标布局」和「已经铺过的方块」做 diff，
 * 分帧铺/拆（单 tick 先卡 6000 格硬上限，再卡 {@link #tickBudgetMillis()} 毫秒的时间预算）。
 *
 * <p><b>只动 {@code worldbox:sandbox} 维度</b>；主世界一行不碰。</p>
 *
 * <p><b>清理</b>：M1 的 {@code SandboxChunkManager} 没有方块登记/清理（只有镶边和 {@code reset()}），
 * 工单 §5 说的「复用 M1 已有机制」在本仓库不成立。因此这里自带账本：
 * 记录每座城改过的坐标和原始方块，离开沙盘时按原样还原，并写入 {@link CityBuildSavedData} 存档，
 * 重载后继续对账。</p>
 */
public final class CityBuilder {

    /**
     * 工单 §4 定案：单 tick 最多改 6000 个方块，超出排队。
     *
     * <p>这是<b>硬上限</b>，真正的闸是时间预算 {@link #tickBudgetMillis()}：实测原版逐格
     * {@code setBlock} 要维护光照和高度图，约 50~90 µs/格，按 6000 格铺满一帧要 780 ms，
     * 玩家能明显感觉到卡顿。所以每 tick 铺到预算用完就停，剩下的排队到下一 tick。</p>
     */
    public static final int MAX_BLOCKS_PER_TICK = 6000;
    /** 时间预算的默认值（毫秒）；配置项 {@code build.tickBudgetMillis} 没加载时用它。 */
    public static final int DEFAULT_TICK_BUDGET_MILLIS = 8;
    /** 测试 / 调试用：非 null 时覆盖配置里的时间预算。 */
    private static volatile Integer budgetOverrideMillis;
    /**
     * 单 tick 最多挂几张 region ticket（每张覆盖一个 3×3 区块的区域）。
     * 城市要么铺在玩家附近（区块本来就加载着），要么铺在无人区（需要先把区块拉起来）。
     * 后者如果在本 tick 里同步生成，实测一次 60~174 ms，一帧就废了；所以改成挂票预约，
     * 让原版自己的区块管线在后续 tick 里慢慢把区块送上来，我们只负责「没就排队」。
     */
    private static final int MAX_CHUNK_REQUESTS_PER_TICK = 24;
    /** 光传播会跨到上下左右四个邻块，写格子前这四个邻块也得已经在。 */
    private static final int[] NEIGHBOR_DX = {0, 0, -1, 1};
    private static final int[] NEIGHBOR_DZ = {-1, 1, 0, 0};
    /**
     * 城市建造用的预约票：2 tick 寿命，每次用到都会重挂（{@code addTicket} 会把已有的那张票
     * 的计时清零），所以只要还在铺就一直有效；铺完了没人重挂，过期自动回收，不会把区块永久钉住。
     */
    private static final TicketType<ChunkPos> BUILD_TICKET =
            TicketType.create("worldbox_city_build", Comparator.comparingLong(ChunkPos::toLong), 2);
    /** 每 tick 最多重新规划几座城（布局是纯计算，但高度采样可能读区块，限一下峰值）。 */
    public static final int MAX_REPLANS_PER_TICK = 2;
    private static final int MAX_QUEUE = 400_000;
    private static final int SAVE_PERIOD_TICKS = 1200;

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final Map<MinecraftServer, State> STATES = new IdentityHashMap<>();
    private static boolean persistenceEnabled = true;

    /**
     * 两次「城市地坪」重发之间至少隔这么久（工单 §6）。
     *
     * <p>城市是分帧慢慢铺的，一铺就是几百帧；每铺一批就重发一次 1024×1024 高度图（1M 列 + 压缩）
     * 比铺方块本身还贵。所以攒脏标、按 5 秒节流。</p>
     */
    public static final long FLOOR_BROADCAST_MIN_MILLIS = 5_000L;

    /**
     * 重建高度图的活（装饰 1M 列 + 序列化 + deflate）放后台线程，主线程只负责
     * 「换栅格 → 发网络包」。实测 1024 全盘一次要几十毫秒，直接在主线程做会卡帧。
     */
    private static final java.util.concurrent.ExecutorService FLOOR_WORKER =
            java.util.concurrent.Executors.newSingleThreadExecutor(runnable -> {
                Thread thread = new Thread(runnable, "worldbox-city-floor");
                thread.setDaemon(true);
                return thread;
            });

    static {
        // 城市地坪接进高度图：雕塑（priority 0）先问，没管的列才看城市（priority 10）。
        SandboxHeightmapSender.setColumnOverride("city", SandboxHeightmapSender.PRIORITY_CITY,
                CityBuilder::plazaTopAt);
    }

    private CityBuilder() {}

    // ---------------------------------------------------------------- 事件入口

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        MinecraftServer server = event.getServer();
        ServerLevel sandbox = server.getLevel(SandboxDimension.KEY);
        if (sandbox == null) {
            return;
        }
        State state = state(server);
        boolean active = state.forcedActive || !sandbox.players().isEmpty();
        SandboxSim sim = active ? SimHost.get(server) : null;
        tick(server, sandbox, sim, state);
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        MinecraftServer server = event.getServer();
        State state = STATES.remove(server);
        if (state != null && persistenceEnabled) {
            try {
                save(server, state);
            } catch (RuntimeException e) {
                LOGGER.warn("[worldbox] city build save failed on stop", e);
            }
        }
    }

    // ---------------------------------------------------------------- 对外 API

    /**
     * 运行统计。{@code maxTickNanos} 是最慢的一帧，{@code secondTickNanos}/{@code thirdTickNanos}
     * 是第二、第三慢的帧（M3b-10 要的「最长三帧」），单位都是纳秒。
     */
    public record Stats(int trackedCities, int queued, long totalApplied, int lastTickApplied,
                        int maxTickApplied, long lastTickNanos, long maxTickNanos, long maxReplanNanos,
                        int ticks, int plannedBlocks, long secondTickNanos, long thirdTickNanos) {
        /** 最长三帧（毫秒），降序，不足三帧时补 0。 */
        public double[] slowestThreeMillis() {
            return new double[] {maxTickNanos / 1_000_000.0, secondTickNanos / 1_000_000.0,
                    thirdTickNanos / 1_000_000.0};
        }
    }

    /** 跑一帧对账 + 铺方块。测试直接调这个，不用等服务器 tick。 */
    public static Stats tick(MinecraftServer server, ServerLevel sandbox, SandboxSim sim) {
        return tick(server, sandbox, sim, state(server));
    }

    /** 单 tick 的时间预算（毫秒）：优先测试覆盖值，其次配置项，最后默认值。 */
    public static int tickBudgetMillis() {
        Integer override = budgetOverrideMillis;
        if (override != null) {
            return override;
        }
        try {
            return Config.BUILD_TICK_BUDGET_MILLIS.get();
        } catch (RuntimeException e) {
            // 配置还没加载（单测 / 早期启动）时退回默认值。
            return DEFAULT_TICK_BUDGET_MILLIS;
        }
    }

    /** 测试用：把时间预算钉成固定值（传 null 恢复读配置）。 */
    public static void setTickBudgetMillisOverride(Integer millis) {
        budgetOverrideMillis = millis;
    }

    private static Stats tick(MinecraftServer server, ServerLevel sandbox, SandboxSim sim, State state) {
        long start = System.nanoTime();
        long deadline = start + tickBudgetMillis() * 1_000_000L;
        if (!state.loaded) {
            loadSaved(server, sandbox, state);
        }
        state.replansThisTick = 0;
        boolean active = state.forcedActive || !sandbox.players().isEmpty();
        if (!active) {
            if (!state.cities.isEmpty()) {
                enqueueClearAll(state);
            }
            int applied = drain(sandbox, state, MAX_BLOCKS_PER_TICK, deadline);
            return finishTick(state, applied, start);
        }
        if (sim == null) {
            return finishTick(state, drain(sandbox, state, MAX_BLOCKS_PER_TICK, deadline), start);
        }
        reconcile(server, sandbox, sim, state, deadline);
        int applied = drain(sandbox, state, MAX_BLOCKS_PER_TICK, deadline);
        scheduleFloorBroadcast(server, sandbox, state);
        state.saveTimer++;
        if (state.saveTimer >= SAVE_PERIOD_TICKS) {
            state.saveTimer = 0;
            if (state.dirty) {
                save(server, state);
                state.dirty = false;
            }
        }
        return finishTick(state, applied, start);
    }

    private static Stats finishTick(State state, int applied, long start) {
        long nanos = System.nanoTime() - start;
        state.ticks++;
        state.lastApplied = applied;
        state.lastTickNanos = nanos;
        state.totalApplied += applied;
        if (applied > state.maxApplied) {
            state.maxApplied = applied;
        }
        if (nanos > state.maxNanos) {
            state.slowest3 = state.slowest2;
            state.slowest2 = state.maxNanos;
            state.maxNanos = nanos;
        } else if (nanos > state.slowest2) {
            state.slowest3 = state.slowest2;
            state.slowest2 = nanos;
        } else if (nanos > state.slowest3) {
            state.slowest3 = nanos;
        }
        int planned = 0;
        for (CityRecord rec : state.cities.values()) {
            if (rec.plan != null) {
                planned += rec.plan.blockCount();
            }
        }
        return new Stats(state.cities.size(), state.queue.size(), state.totalApplied, applied,
                state.maxApplied, nanos, state.maxNanos, state.maxReplanNanos, state.ticks, planned,
                state.slowest2, state.slowest3);
    }

    public static void forceActive(MinecraftServer server, boolean value) {
        state(server).forcedActive = value;
    }

    public static void setPersistenceEnabled(boolean value) {
        persistenceEnabled = value;
    }

    /**
     * 地形被上帝工具改过了：把整盘高度图和每座城的采样缓存都作废，下一 tick 重新算。
     *
     * <p>M5 捏地形之后必须调它，否则城还按旧地形铺，房屋会悬空 / 被埋。
     * 只清缓存，不动已铺的方块；城自己会在下一 tick 按新指纹重新规划。</p>
     */
    public static void invalidateTerrain(MinecraftServer server) {
        State state = STATES.get(server);
        if (state == null) {
            return;
        }
        state.heightmap = null;
        for (CityRecord rec : state.cities.values()) {
            rec.terrain = null;
        }
    }

    public static int trackedCities(MinecraftServer server) {
        return state(server).cities.size();
    }

    /** 调试用：最近一 tick 的账（不推进模拟）。 */
    public static Stats stats(MinecraftServer server) {
        State state = state(server);
        int planned = 0;
        for (CityRecord rec : state.cities.values()) {
            if (rec.plan != null) {
                planned += rec.plan.blockCount();
            }
        }
        return new Stats(state.cities.size(), state.queue.size(), state.totalApplied, state.lastApplied,
                state.maxApplied, state.lastTickNanos, state.maxNanos, state.maxReplanNanos, state.ticks, planned,
                state.slowest2, state.slowest3);
    }

    public static CityLayout.Plan planOf(MinecraftServer server, int cityId) {
        CityRecord rec = state(server).cities.get(cityId);
        return rec == null ? null : rec.plan;
    }

    /**
     * 这座城的布局里，有多少格因为被先规划的那座城占着而主动让出去了。
     * 两座城的地皮重叠时才会出现；测试世界里城挨得近就会撞上。
     */
    public static int overlappedOf(MinecraftServer server, int cityId) {
        CityRecord rec = state(server).cities.get(cityId);
        return rec == null ? 0 : rec.overlapped;
    }

    /** 某座城目前已经落到世界里（或确认本来就对）的格子数，用来判断这座城铺完了没有。 */
    public static int placedOf(MinecraftServer server, int cityId) {
        CityRecord rec = state(server).cities.get(cityId);
        return rec == null ? 0 : rec.placed.size();
    }

    /** 测试/调试用：某座城「建城前」这批格子的原始方块副本（清理后应逐格还原成它）。 */
    public static Map<Long, BlockState> originalOf(MinecraftServer server, int cityId) {
        CityRecord rec = state(server).cities.get(cityId);
        return rec == null ? Map.of() : new java.util.LinkedHashMap<>(rec.original);
    }

    /** 把当前所有城的方块按原始状态还原，并把账本从存档里删掉（{@code /worldbox leave} 用）。 */
    public static void clearAll(MinecraftServer server) {
        ServerLevel sandbox = server.getLevel(SandboxDimension.KEY);
        if (sandbox == null) {
            return;
        }
        State state = state(server);
        if (!state.loaded) {
            loadSaved(server, sandbox, state);
        }
        enqueueClearAll(state);
        int guard = 0;
        while (!state.queue.isEmpty() && guard++ < 20_000) {
            drain(sandbox, state, MAX_BLOCKS_PER_TICK);
        }
        if (persistenceEnabled) {
            try {
                CityBuildSavedData.get(server).clear();
            } catch (RuntimeException e) {
                LOGGER.warn("[worldbox] city build ledger clear failed", e);
            }
        }
    }

    /** 测试/命令用：把队列里剩下的都铺完。 */
    public static long setBlockFailures(MinecraftServer server) {
        State state = state(server);
        return state.setBlockFailures;
    }

    public static int flush(MinecraftServer server, int maxRounds) {
        ServerLevel sandbox = server.getLevel(SandboxDimension.KEY);
        if (sandbox == null) {
            return 0;
        }
        State state = state(server);
        int total = 0;
        for (int i = 0; i < maxRounds && !state.queue.isEmpty(); i++) {
            total += drain(sandbox, state, MAX_BLOCKS_PER_TICK);
        }
        if (persistenceEnabled && state.dirty) {
            save(server, state);
            state.dirty = false;
        }
        return total;
    }

    /** 测试/命令用：清掉内存账本，不还方块（方块由世界本身保留）。 */
    public static void resetTracking(MinecraftServer server) {
        State state = state(server);
        state.cities.clear();
        state.queue.clear();
        state.owner.clear();
        state.floors = CityFloorOverlay.empty();
        state.floorsDirty = false;
        state.lastFloorBroadcastMillis = Long.MIN_VALUE / 2;
        state.floorRebuildInFlight = false;
        state.loaded = false;
    }

    // ---------------------------------------------------------------- 城市地坪（远景高度图）

    /**
     * 城市地坪高度图的一页账（调试 / 门禁用）。
     *
     * @param broadcasts      一共重发过几次
     * @param coveredColumns  最近一次栅格盖住了多少列
     * @param rebuildNanos    最近一次后台重建（装饰 + 序列化 + 压缩）花了多久
     * @param mainThreadNanos 最近一次主线程这半边（重建栅格 + 标版本号）花了多久
     * @param inFlight        后台重建是不是还在跑
     */
    public record FloorStats(int broadcasts, int coveredColumns, long rebuildNanos, long mainThreadNanos,
                             boolean inFlight) {}

    public static FloorStats floorStats(MinecraftServer server) {
        State state = state(server);
        return new FloorStats(state.floorBroadcasts, state.lastFloorCovered, state.lastFloorRebuildNanos,
                state.lastFloorMainThreadNanos, state.floorRebuildInFlight);
    }

    /** 当前城地坪栅格（测试 / 调试用；不可变快照）。 */
    public static CityFloorOverlay floors(MinecraftServer server) {
        return state(server).floors;
    }

    /**
     * 立刻重建一次城地坪栅格并标高度图版本号（<b>不等</b> {@link #FLOOR_BROADCAST_MIN_MILLIS} 节流、
     * 也不发包）。
     *
     * <p>游戏里这活由 {@link #tick} 里的 {@link #scheduleFloorBroadcast} 按节流自动排；
     * 这个入口给测试与调试用（门禁 G50/G51 要在同一帧里核「城铺完 + 高度图跟上」，等不了 5 秒）。
     * 它只碰主线程的东西：栅格 + 版本号，不读区块。</p>
     */
    public static FloorStats rebuildFloorsNow(MinecraftServer server, ServerLevel sandbox) {
        State state = state(server);
        long start = System.nanoTime();
        rebuildFloors(state, SandboxParams.get().size());
        SandboxHeightmapSender.bumpOverlayVersion();
        state.lastFloorMainThreadNanos = System.nanoTime() - start;
        state.lastFloorBroadcastMillis = System.currentTimeMillis();
        state.floorsDirty = false;
        return floorStats(server);
    }

    /**
     * 这一列的城市地坪高度（{@code -1} = 不归城市管）。接给
     * {@link SandboxHeightmapSender#setColumnOverride(String, int, SandboxHeightmapSender.ColumnOverride)}。
     */
    private static int plazaTopAt(ServerLevel level, int x, int z) {
        State state = level == null ? null : STATES.get(level.getServer());
        if (state == null) {
            return CityFloorOverlay.NONE;
        }
        return state.floors.topAt(x, z);
    }

    /**
     * 用当前所有城的 plan 重建地坪栅格（主线程，只在 {@code floorsDirty} 时调）。
     *
     * <p>栅格整张重建而不是增量改：一块 1024² 的 int 表 4 MB，重建约 1~2 ms，
     * 而每 5 秒才做一次，比维护「拆掉一座城时要把它压住的那部分还给邻居」的增量逻辑划算得多。</p>
     */
    private static void rebuildFloors(State state, int boardSize) {
        List<CityFloorOverlay.Rect> rects = new ArrayList<>(state.cities.size());
        List<Integer> ids = new ArrayList<>(state.cities.keySet());
        ids.sort(Integer::compare);
        for (Integer id : ids) {
            CityRecord rec = state.cities.get(id);
            if (rec == null || rec.plan == null) {
                continue;
            }
            CityLayout.Plan plan = rec.plan;
            int half = CityPlots.floorHalf(plan.tier(), plan.platform() != null);
            rects.add(new CityFloorOverlay.Rect(id, rec.centerX, rec.centerZ, half, plan.plazaFloor()));
        }
        CityFloorOverlay overlay = CityFloorOverlay.of(boardSize, rects);
        state.floors = overlay;
        state.lastFloorCovered = overlay.coveredColumns();
        state.floorsDirty = false;
    }

    /**
     * 城市布局变过就排一次地坪重发：两次至少隔 {@link #FLOOR_BROADCAST_MIN_MILLIS}，
     * 主线程只做「重建栅格 + 标版本号 + 起后台任务」，剩下的在 {@link #FLOOR_WORKER} 上做。
     */
    private static void scheduleFloorBroadcast(MinecraftServer server, ServerLevel sandbox, State state) {
        if (!state.floorsDirty || state.floorRebuildInFlight) {
            return;
        }
        long now = System.currentTimeMillis();
        if (now - state.lastFloorBroadcastMillis < FLOOR_BROADCAST_MIN_MILLIS) {
            return;
        }
        // 基础高度图还没在主线程算过时不能扔给后台：那会从后台线程读区块。
        // 等下一 tick（玩家 /worldbox enter 之后基础图就有缓存了）。
        if (!SandboxHeightmapSender.isBaseCached()) {
            return;
        }
        state.lastFloorBroadcastMillis = now;
        state.floorRebuildInFlight = true;
        long start = System.nanoTime();
        rebuildFloors(state, SandboxParams.get().size());
        SandboxHeightmapSender.bumpOverlayVersion();
        long mainNanos = System.nanoTime() - start;
        state.lastFloorMainThreadNanos = mainNanos;
        if (mainNanos > 10_000_000L) {
            LOGGER.warn("[worldbox] 城市地坪主线程这半边花了 {} ms（工单要求 ≤ 10 ms），看看是不是城太多",
                    mainNanos / 1_000_000.0d);
        }
        try {
            FLOOR_WORKER.execute(() -> rebuildFloorsOffThread(server, sandbox, state));
        } catch (RuntimeException e) {
            state.floorRebuildInFlight = false;
            LOGGER.warn("[worldbox] 城市地坪重建任务没排上队", e);
        }
    }

    /** 后台线程：整张高度图装饰 + 序列化 + 压缩；算完回主线程发包。 */
    private static void rebuildFloorsOffThread(MinecraftServer server, ServerLevel sandbox, State state) {
        long start = System.nanoTime();
        SandboxHeightmap map;
        byte[] compressed;
        try {
            map = SandboxHeightmapSender.map(sandbox);
            compressed = map.encode();
        } catch (Throwable t) {
            LOGGER.warn("[worldbox] 城市地坪高度图重建失败（下一轮再试）", t);
            state.floorRebuildInFlight = false;
            return;
        }
        long nanos = System.nanoTime() - start;
        try {
            server.execute(() -> {
                try {
                    if (!server.isRunning()) {
                        return;
                    }
                    SandboxHeightmapSender.SendReport report =
                            SandboxHeightmapSender.broadcastEncoded(sandbox, map, compressed, nanos);
                    state.floorBroadcasts++;
                    state.lastFloorRebuildNanos = nanos;
                    LOGGER.info("[worldbox] 城市地坪重发高度图 #{}：{} 列地坪，后台 {} ms（含压缩），发给 {} 人",
                            state.floorBroadcasts, state.lastFloorCovered, nanos / 1_000_000.0d,
                            report == null ? 0 : report.players());
                } finally {
                    state.floorRebuildInFlight = false;
                }
            });
        } catch (RuntimeException e) {
            // 服务端队列已经不收了（比如正在关服）：直接收尾，别把 inFlight 卡成 true。
            state.floorRebuildInFlight = false;
        }
    }

    // ---------------------------------------------------------------- 对账

    private static void reconcile(MinecraftServer server, ServerLevel sandbox, SandboxSim sim, State state,
                                  long deadlineNanos) {
        List<City> cities = new ArrayList<>(sim.cities());
        cities.sort(Comparator.comparingInt(c -> c.id));
        Set<Integer> alive = new HashSet<>();
        for (City city : cities) {
            alive.add(city.id);
            CityRecord rec = state.cities.get(city.id);
            if (rec == null) {
                rec = new CityRecord(city.id);
                state.cities.put(city.id, rec);
            }
            long fp = CityLayout.fingerprint(city.tier, city.population, city.food);
            if (rec.plan == null || rec.fingerprint != fp) {
                if (state.replansThisTick >= MAX_REPLANS_PER_TICK || state.queue.size() > MAX_QUEUE) {
                    continue;
                }
                // 重新规划本身要采样地形，也要算进这一 tick 的时间预算；预算花完就留到下一 tick
                // （每 tick 至少放行一座城，免得排队永无止境）。
                if (state.replansThisTick > 0 && System.nanoTime() >= deadlineNanos) {
                    continue;
                }
                long replanStart = System.nanoTime();
                CityLayout.Plan plan = planCity(sandbox, sim, city, rec);
                applyPlan(state, rec, plan);
                long replanNanos = System.nanoTime() - replanStart;
                if (replanNanos > state.maxReplanNanos) {
                    state.maxReplanNanos = replanNanos;
                }
                state.replansThisTick++;
                state.dirty = true;
            }
        }
        List<Integer> gone = new ArrayList<>();
        for (Integer id : state.cities.keySet()) {
            if (!alive.contains(id)) {
                gone.add(id);
            }
        }
        gone.sort(Integer::compare);
        for (Integer id : gone) {
            removeCity(state, id);
        }
    }

    private static CityLayout.Plan planCity(ServerLevel level, SandboxSim sim, City city, CityRecord rec) {
        int half = CityLayout.wallRadius(city.tier) + 12;
        int seaLevel = SandboxParams.get().seaLevel();
        int size = sim.size();
        SandboxHeightmap map = heightmap(level, sim, seaLevel);
        if (rec.terrain == null) {
            rec.terrain = new CachedTerrain(level, map, city.x, city.z, size, seaLevel, half);
        } else {
            rec.terrain.ensureHalf(level, map, half);
        }
        rec.centerX = city.x;
        rec.centerZ = city.z;
        return CityLayout.plan(sim.seed(), city.id, city.x, city.z, city.tier, city.population, city.food,
                size, seaLevel, rec.terrain);
    }

    /**
     * 整块棋盘的高度图，每台服务器算一次（1024×1024 约 60ms）。
     *
     * <p>用生成器的高度图而不是逐列 {@code level.getHeight}：后者每列都要读区块，
     * 一座城 151×151 的采样能把一帧拖到 1.3 秒（实测过）。高度图是纯生成器结果，
     * 也天然不受「上一版自己铺的方块」影响，确定性更好。</p>
     */
    private static SandboxHeightmap heightmap(ServerLevel level, SandboxSim sim, int seaLevel) {
        State state = state(level.getServer());
        if (state.heightmap != null) {
            return state.heightmap;
        }
        try {
            long start = System.nanoTime();
            state.heightmap = SandboxHeightmapFactory.build(level, sim.size(), seaLevel);
            LOGGER.info("[worldbox] 城市建造高度图就绪：{}×{}，耗时 {} ms", sim.size(), sim.size(),
                    (System.nanoTime() - start) / 1_000_000L);
        } catch (RuntimeException e) {
            LOGGER.warn("[worldbox] 城市建造高度图生成失败，退回逐列读世界高度", e);
        }
        return state.heightmap;
    }

    private static void applyPlan(State state, CityRecord rec, CityLayout.Plan plan) {
        rec.plan = plan;
        rec.fingerprint = plan.fingerprint();
        rec.version++;
        // 城地坪（广场/平台）变了：远景高度图要跟着重算。只打脏标，真正重建走 5 秒节流的后台线程。
        state.floorsDirty = true;
        long version = rec.version;
        Map<Long, BlockState> target = plan.blocks();

        // 用基本类型数组而不是 List<Long>：tier4 一次就是 6 万条，装箱 + 归并排序能占到
        // 重规划耗时的不小一块（实测 12 ms → 5 ms）。
        long[] removals = new long[rec.placed.size()];
        int removalCount = 0;
        for (long pos : rec.placed.keySet()) {
            if (!target.containsKey(pos)) {
                removals[removalCount++] = pos;
            }
        }
        // 拆除自上而下：从城市中心往外一圈圈拆，同一环内 y 降序（屋顶 → 墙 → 地基）。
        // 双格植物例外：下半先立、上半后立（见 orderRemovals）。
        orderRemovals(rec.original, removals, removalCount, rec.centerX, rec.centerZ);
        for (int i = 0; i < removalCount; i++) {
            long pos = removals[i];
            BlockState original = rec.original.get(pos);
            if (original == null) {
                rec.placed.remove(pos);
                continue;
            }
            Integer owner = state.owner.get(pos);
            if (owner != null && owner != rec.cityId) {
                rec.placed.remove(pos);
                rec.original.remove(pos);
                continue;
            }
            state.queue.addLast(new Change(pos, original, flagsFor(original), rec.cityId, version, false));
        }

        long[] additions = new long[target.size()];
        int additionCount = 0;
        for (Map.Entry<Long, BlockState> entry : target.entrySet()) {
            BlockState old = rec.placed.get(entry.getKey());
            if (old != entry.getValue()) {
                additions[additionCount++] = entry.getKey();
            }
        }
        // 新增自下而上：从城市中心往外长（切比雪夫距离升序），同一环内 y 升序（地基 → 墙 → 屋顶）。
        // 按 x 横扫在实机里看着像「水平打印」，M3b-look 换成按环推进。
        CityPlots.sortByRingBottomUp(additions, additionCount, rec.centerX, rec.centerZ);
        int skippedOwner = 0;
        for (int i = 0; i < additionCount; i++) {
            long pos = additions[i];
            Integer owner = state.owner.get(pos);
            if (owner != null && owner != rec.cityId) {
                skippedOwner++;
                continue;
            }
            BlockState wanted = target.get(pos);
            state.queue.addLast(new Change(pos, wanted, flagsFor(wanted), rec.cityId, version, true));
        }
        rec.overlapped = skippedOwner;
        if (skippedOwner > 0) {
            LOGGER.info("[worldbox] 城#{} 的布局有 {} 格压在别的城头上（那些格子让给先铺的那座城），本次共规划 {} 格",
                    rec.cityId, skippedOwner, target.size());
        }
    }

    /**
     * 拆除顺序：整体自上而下（屋顶 → 墙 → 地基），同一层按坐标定序，保证两遍完全一样。
     * 唯一的例外是双格植物：Minecraft 的 tall_grass 上半格要求脚下已经站好下半格，
     * 任何一次邻居通知都会把它判成空气（见 {@code DoublePlantBlock.updateShape}）。
     * 所以同一株里把下半格挪到上半格前面去落地。
     */
    private static void orderRemovals(Map<Long, BlockState> originals, long[] positions, int count,
                                      int centerX, int centerZ) {
        CityPlots.sortByRingTopDown(positions, count, centerX, centerZ);
        boolean hasUpper = false;
        for (int i = 0; i < count; i++) {
            BlockState state = originals.get(positions[i]);
            if (state != null && isPlantHalf(state, DoubleBlockHalf.UPPER)) {
                hasUpper = true;
                break;
            }
        }
        if (!hasUpper) {
            return;
        }
        Map<Long, Integer> index = new HashMap<>(Math.max(16, count * 2));
        for (int i = 0; i < count; i++) {
            index.put(positions[i], i);
        }
        for (int i = 0; i < count; i++) {
            long upperPos = positions[i];
            BlockState state = originals.get(upperPos);
            if (state == null || !isPlantHalf(state, DoubleBlockHalf.UPPER)) {
                continue;
            }
            Integer lowerIndex = index.get(BlockPos.asLong(BlockPos.getX(upperPos), BlockPos.getY(upperPos) - 1, BlockPos.getZ(upperPos)));
            if (lowerIndex == null || lowerIndex <= i) {
                continue;
            }
            int j = lowerIndex;
            long lowerPos = positions[j];
            positions[i] = lowerPos;
            positions[j] = upperPos;
            index.put(lowerPos, i);
            index.put(upperPos, j);
        }
    }

    private static boolean isPlantHalf(BlockState state, DoubleBlockHalf half) {
        return state.getBlock() instanceof DoublePlantBlock && state.getValue(DoublePlantBlock.HALF) == half;
    }

    private static void removeCity(State state, int cityId) {
        CityRecord rec = state.cities.remove(cityId);
        if (rec == null) {
            return;
        }
        rec.version++;
        state.floorsDirty = true;
        // 拆城同样先从中心往外、同环内自上而下（屋顶 → 墙 → 地基），两遍顺序一致。
        long[] positions = new long[rec.original.size()];
        int positionCount = 0;
        for (long pos : rec.original.keySet()) {
            positions[positionCount++] = pos;
        }
        orderRemovals(rec.original, positions, positionCount, rec.centerX, rec.centerZ);
        int plants = 0;
        for (int i = 0; i < positionCount; i++) {
            long pos = positions[i];
            BlockState original = rec.original.get(pos);
            if (original.getBlock() instanceof net.minecraft.world.level.block.DoublePlantBlock) {
                plants++;
            }
            state.queue.addLast(new Change(pos, original, flagsFor(original), cityId, rec.version, false));
            state.owner.remove(pos);
        }
        LOGGER.info("[worldbox] 拆除城#{}：还原账本 {} 格（其中双格植物 {} 格），队列 {} 条", cityId, positionCount, plants, state.queue.size());
        rec.placed.clear();
        rec.original.clear();
    }

    private static void enqueueClearAll(State state) {        List<Integer> ids = new ArrayList<>(state.cities.keySet());
        ids.sort(Integer::compare);
        for (Integer id : ids) {
            removeCity(state, id);
        }
    }

    private static void noteFailure(State state, BlockPos pos, BlockState target, boolean addition) {
        state.setBlockFailures++;
        if (state.failureLogLimit > 0 && state.failureLogLimit-- <= 8) {
            LOGGER.warn("[worldbox] 城市建造 setBlock 失败 pos={} target={} addition={}", pos, target, addition);
        }
    }

    private static int drain(ServerLevel level, State state, int budget) {
        return drain(level, state, budget, Long.MAX_VALUE, true);
    }

    /**
     * @param deadlineNanos 每铺一格都看一眼表：过了这个时刻就收手，剩下的留给下一 tick
     *                      （{@code Long.MAX_VALUE} = 不限时，给 flush / clearAll 这种要一次做完的场合用）。
     *                      哪怕预算已经过点也至少放行一格，保证队列不会卡死。
     */
    private static int drain(ServerLevel level, State state, int budget, long deadlineNanos) {
        return drain(level, state, budget, deadlineNanos, false);
    }

    /**
     * @param blockingOnChunk true 时（flush / clearAll 这种要一把梭的场合）区块没生成就同步生成，
     *                       false 时只挂票排队。tick 路径必须用 false，否则会卡帧。
     */
    private static int drain(ServerLevel level, State state, int budget, long deadlineNanos, boolean blockingOnChunk) {
        int applied = 0;
        int inspected = 0;
        // 一个都没铺成时（多半是周围区块还没上来）连续空转没意义，扫完这么多次就收手，下一 tick 再来。
        int maxInspected = Math.max(64, budget * 4);
        List<Change> deferred = null;
        Set<Long> requested = null;
        int requests = 0;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        while (applied < budget && !state.queue.isEmpty()) {
            // 预算过点就收手。已经落笔过一格立刻停；一格都没落笔时最多再扫 64 条
            //（这些格子多半是「世界本来就是这个样子」，确认一下就跳过，不写方块但一样费时间）。
            if (System.nanoTime() > deadlineNanos && (applied > 0 || inspected > 64)) {
                break;
            }
            if (inspected++ > maxInspected) {
                break;
            }
            Change change = state.queue.pollFirst();
            CityRecord rec = state.cities.get(change.cityId);
            // 新增：城没了或版本翻篇就作废（新布局里多半已经另有安排）。
            // 拆除：只要这座城的账本还在就照样执行 —— 早先这里是「版本不符就丢」，
            // 于是 tier 变化重规划时上一版排的拆除任务被静默吃掉，旧墙旧房永远留在原地。
            if (CityPlots.dropFromQueue(change.addition, rec != null, rec == null ? 0L : rec.version, change.version)) {
                continue;
            }
            // 版本翻篇的拆除再看一眼当前账本：这一格在新布局里还要、而且要的就是现在这个样子，
            // 那就跳过。不然拆完会把账本条目抹掉，而新布局因为「本来就在」不会再排一次新增，
            // 结果这一格凭空消失。
            if (!change.addition && rec != null && rec.version != change.version && rec.plan != null) {
                int px = BlockPos.getX(change.pos);
                int py = BlockPos.getY(change.pos);
                int pz = BlockPos.getZ(change.pos);
                BlockState current = rec.placed.get(change.pos);
                if (current != null && current == rec.plan.at(px, py, pz)) {
                    continue;
                }
            }
            // 这一格所在的区块（以及上下左右四个邻块）还没生成就排队。
            // 生成区块 + 首次光照是慢帧的大头（实测 GameTest 里一次同步生成要 60~174 ms），
            // 所以这里绝不自己 getChunk 去等它，只挂一张 region ticket 把这块地预约下来，
            // 真正的生成交给原版的任务队列在后台跑，下一 tick 再来落笔。
            // 光更新也会顺着边界往邻块传播，邻块没生成同样会在 setBlock 里同步生成，所以邻块要一起看。
            int writeCx = BlockPos.getX(change.pos) >> 4;
            int writeCz = BlockPos.getZ(change.pos) >> 4;
            if (!chunkReady(level, writeCx, writeCz)) {
                if (blockingOnChunk) {
                    forceChunks(level, writeCx, writeCz);
                } else {
                    if (deferred == null) {
                        deferred = new ArrayList<>();
                        requested = new HashSet<>(MAX_CHUNK_REQUESTS_PER_TICK * 2);
                    }
                    long chunkKey = ChunkPos.asLong(writeCx, writeCz);
                    if (requested.add(chunkKey)) {
                        if (requests < MAX_CHUNK_REQUESTS_PER_TICK) {
                            requests++;
                            requestChunk(level, writeCx, writeCz);
                        } else {
                            // 本 tick 的预约名额用完：这一格先挂着，等下一 tick 再预约。
                            requested.remove(chunkKey);
                        }
                    }
                    // 只跳过这一格、继续往下扫：已经上线的区块这一 tick 照样得落笔，
                    // 否则队首永远是没上线的区块，整个城会一直停在原地（实测会变成「8000 tick 只铺 1.6 万格」）。
                    deferred.add(change);
                    continue;
                }
            }
            if (change.addition) {
                pos.set(BlockPos.getX(change.pos), BlockPos.getY(change.pos), BlockPos.getZ(change.pos));
                BlockState actual = level.getBlockState(pos);
                if (actual == change.state) {
                    rec.placed.put(change.pos, change.state);
                    rec.original.putIfAbsent(change.pos, actual);
                    state.owner.putIfAbsent(change.pos, change.cityId);
                    continue;
                }
                rememberPlantPartner(level, state, rec, pos, actual);
                if (!level.setBlock(pos, change.state, change.flags)) {
                    noteFailure(state, pos, change.state, true);
                    continue;
                }
                rec.original.putIfAbsent(change.pos, actual);
                rec.placed.put(change.pos, change.state);
                state.owner.put(change.pos, change.cityId);
                applied++;
                state.dirty = true;
            } else {
                pos.set(BlockPos.getX(change.pos), BlockPos.getY(change.pos), BlockPos.getZ(change.pos));
                BlockState actual = level.getBlockState(pos);
                if (actual != change.state) {
                    if (!level.setBlock(pos, change.state, change.flags)) {
                        noteFailure(state, pos, change.state, false);
                        continue;
                    }
                    applied++;
                    state.dirty = true;
                }
                if (rec != null) {
                    rec.placed.remove(change.pos);
                    rec.original.remove(change.pos);
                }
                state.owner.remove(change.pos);
            }
        }
        if (deferred != null) {
            // 按原顺序塞回队首：下一 tick 先试它们，保证被跳过的方块不会饿死。
            for (int i = deferred.size() - 1; i >= 0; i--) {
                state.queue.addFirst(deferred.get(i));
            }
        }
        return applied;
    }

    /**
     * 这一格能不能安全落笔：区块本身和上下左右四个邻块都得是已经生成好的 FULL 区块。
     * 邻块不看的话，{@code LightEngine.checkBlock} 顺着边界往邻块传播时会摸到一个还没生成的区块，
     * 原版为了拿到它就在 tick 线程里同步生成——实测单块 60~174 ms，一帧就废了。
     */
    private static boolean chunkReady(ServerLevel level, int chunkX, int chunkZ) {
        if (level.getChunkSource().getChunkNow(chunkX, chunkZ) == null) {
            return false;
        }
        for (int i = 0; i < NEIGHBOR_DX.length; i++) {
            if (level.getChunkSource().getChunkNow(chunkX + NEIGHBOR_DX[i], chunkZ + NEIGHBOR_DZ[i]) == null) {
                return false;
            }
        }
        return true;
    }

    /**
     * 给这一片区块挂预约票，让原版区块管线自己去生成，**本 tick 绝不阻塞等它**。
     * distance=1 → 中心块票据等级 32（BLOCK_TICKING），一圈邻块等级 33（FULL），正好满足 {@link #chunkReady}。
     */
    private static void requestChunk(ServerLevel level, int chunkX, int chunkZ) {
        ChunkPos chunkPos = new ChunkPos(chunkX, chunkZ);
        level.getChunkSource().addRegionTicket(BUILD_TICKET, chunkPos, 1, chunkPos);
    }

    /** 只有 flush / clearAll 这种「一次做完」的场合才用：同步把中心块和四个邻块生成出来。 */
    private static void forceChunks(ServerLevel level, int chunkX, int chunkZ) {
        level.getChunk(chunkX, chunkZ);
        for (int i = 0; i < NEIGHBOR_DX.length; i++) {
            level.getChunk(chunkX + NEIGHBOR_DX[i], chunkZ + NEIGHBOR_DZ[i]);
        }
    }

    private static int flagsFor(BlockState state) {
        if (state.getBlock() instanceof DoorBlock || state.getBlock() instanceof BedBlock) {
            return 3;
        }
        if (state.getBlock() instanceof DoublePlantBlock) {
            // 双格植物上下两半分别写：不触发邻居形状更新，否则先写的下半会被判成「上面没接上」自毁。
            return 2 | 16;
        }
        return 2;
    }

    /**
     * 双格植物（高草、大花）是两格一株。我们把其中一格换成城市方块时，另一格会被原版的形状校验连带清掉，
     * 所以先把搭档那一格也记进账本（原样），还原时先下半后上半，整株才立得住。
     */
    private static void rememberPlantPartner(ServerLevel level, State state, CityRecord rec, BlockPos pos, BlockState actual) {
        if (!(actual.getBlock() instanceof DoublePlantBlock)) {
            return;
        }
        boolean lower = actual.getValue(DoublePlantBlock.HALF) == DoubleBlockHalf.LOWER;
        BlockPos partnerPos = lower ? pos.above() : pos.below();
        BlockState partner = level.getBlockState(partnerPos);
        if (partner.getBlock() != actual.getBlock() || partner.getValue(DoublePlantBlock.HALF) == actual.getValue(DoublePlantBlock.HALF)) {
            return;
        }
        long key = partnerPos.asLong();
        if (rec.original.containsKey(key) || rec.placed.containsKey(key)) {
            return;
        }
        rec.original.put(key, partner);
        rec.placed.put(key, Blocks.AIR.defaultBlockState());
        state.owner.putIfAbsent(key, rec.cityId);
        state.dirty = true;
    }

    // ---------------------------------------------------------------- 存档

    private static void loadSaved(MinecraftServer server, ServerLevel sandbox, State state) {
        state.loaded = true;
        if (!persistenceEnabled) {
            return;
        }
        try {
            CityBuildSavedData data = CityBuildSavedData.get(server);
            for (CityBuildSavedData.CitySnapshot snap : data.cities()) {
                CityRecord rec = new CityRecord(snap.cityId());
                rec.terrain = CachedTerrain.fromSnapshot(sandbox, snap, SandboxParams.get().seaLevel());
                for (int i = 0; i < snap.positions().length; i++) {
                    long pos = snap.positions()[i];
                    BlockState original = CityBuildSavedData.stateById(snap.originals()[i]);
                    rec.original.put(pos, original);
                    rec.placed.put(pos, Blocks.AIR.defaultBlockState());
                    state.owner.put(pos, snap.cityId());
                }
                state.cities.put(rec.cityId, rec);
            }
        } catch (RuntimeException e) {
            LOGGER.warn("[worldbox] city build ledger load failed", e);
        }
    }

    private static void save(MinecraftServer server, State state) {
        if (!persistenceEnabled) {
            return;
        }
        try {
            CityBuildSavedData data = CityBuildSavedData.get(server);
            Set<Integer> live = new HashSet<>();
            for (CityRecord rec : state.cities.values()) {
                if (rec.terrain == null) {
                    continue;
                }
                live.add(rec.cityId);
                long[] positions = new long[rec.original.size()];
                int[] originals = new int[positions.length];
                int i = 0;
                for (Map.Entry<Long, BlockState> entry : rec.original.entrySet()) {
                    positions[i] = entry.getKey();
                    originals[i] = Block.getId(entry.getValue());
                    i++;
                }
                data.put(new CityBuildSavedData.CitySnapshot(rec.cityId, rec.terrain.getOriginX(), rec.terrain.getOriginZ(),
                        rec.terrain.half, rec.terrain.copyHeights(), positions, originals));
            }
            for (CityBuildSavedData.CitySnapshot snap : new ArrayList<>(data.cities())) {
                if (!live.contains(snap.cityId())) {
                    data.remove(snap.cityId());
                }
            }
        } catch (RuntimeException e) {
            LOGGER.warn("[worldbox] city build ledger save failed", e);
        }
    }

    // ---------------------------------------------------------------- 内部结构

    private static State state(MinecraftServer server) {
        return STATES.computeIfAbsent(server, s -> new State());
    }

    private static final class State {
        final Map<Integer, CityRecord> cities = new LinkedHashMap<>();
        final ArrayDeque<Change> queue = new ArrayDeque<>();
        final Map<Long, Integer> owner = new HashMap<>();
        long setBlockFailures;
        int failureLogLimit;
        SandboxHeightmap heightmap;
        /** 城市地坪栅格（远景高度图用）；布局一变就重建换引用，后台线程读的是不可变快照。 */
        volatile CityFloorOverlay floors = CityFloorOverlay.empty();
        volatile boolean floorsDirty;
        volatile boolean floorRebuildInFlight;
        long lastFloorBroadcastMillis = Long.MIN_VALUE / 2;
        int floorBroadcasts;
        long lastFloorRebuildNanos;
        long lastFloorMainThreadNanos;
        int lastFloorCovered;
        boolean loaded;
        boolean forcedActive;
        boolean dirty;
        int saveTimer;
        int replansThisTick;
        int ticks;
        int lastApplied;
        int maxApplied;
        long lastTickNanos;
        long maxNanos;
        long slowest2;
        long slowest3;
        long maxReplanNanos;
        long totalApplied;
    }

    private static final class CityRecord {
        final int cityId;
        final Map<Long, BlockState> placed = new HashMap<>();
        final Map<Long, BlockState> original = new HashMap<>();
        CachedTerrain terrain;
        CityLayout.Plan plan;
        int centerX;
        int centerZ;
        long fingerprint = Long.MIN_VALUE;
        long version;
        int overlapped;

        CityRecord(int cityId) {
            this.cityId = cityId;
        }
    }

    private record Change(long pos, BlockState state, int flags, int cityId, long version, boolean addition) {}

    /**
     * 城市建造用的地表高度：优先整块高度图（纯生成器结果，快且不受已铺方块影响）；
     * 高度图生成失败时退回逐列读世界的正方形缓存。
     */
    private static final class CachedTerrain implements CityLayout.TerrainHeight {
        private ServerLevel level;
        private final SandboxHeightmap map;
        private final int centerX;
        private final int centerZ;
        private final int boardSize;
        private final int seaLevel;
        private final Map<Long, Integer> extra = new HashMap<>();
        private int half;
        private int[] heights;

        CachedTerrain(ServerLevel level, SandboxHeightmap map, int centerX, int centerZ, int boardSize,
                      int seaLevel, int wantedHalf) {
            this.level = level;
            this.map = map;
            this.centerX = centerX;
            this.centerZ = centerZ;
            this.boardSize = boardSize;
            this.seaLevel = seaLevel;
            ensureHalf(level, map, wantedHalf);
        }

        private CachedTerrain(ServerLevel level, SandboxHeightmap map, int centerX, int centerZ, int boardSize,
                              int seaLevel, int half, int[] heights) {
            this.level = level;
            this.map = map;
            this.centerX = centerX;
            this.centerZ = centerZ;
            this.boardSize = boardSize;
            this.seaLevel = seaLevel;
            this.half = half;
            this.heights = heights;
        }

        static CachedTerrain fromSnapshot(ServerLevel level, CityBuildSavedData.CitySnapshot snap, int seaLevel) {
            int centerX = snap.originX() + snap.half();
            int centerZ = snap.originZ() + snap.half();
            return new CachedTerrain(level, null, centerX, centerZ, 0, seaLevel, snap.half(), snap.heights().clone());
        }

        void ensureHalf(ServerLevel level, SandboxHeightmap map, int wanted) {
            this.level = level;
            if (this.heights != null && wanted <= half) {
                return;
            }
            int oldHalf = heights == null ? -1 : half;
            int newHalf = Math.max(wanted, half);
            int width = newHalf * 2 + 1;
            int[] next = new int[width * width];
            if (heights != null) {
                int oldWidth = oldHalf * 2 + 1;
                int shift = newHalf - oldHalf;
                for (int z = 0; z < oldWidth; z++) {
                    System.arraycopy(heights, z * oldWidth, next, (z + shift) * width + shift, oldWidth);
                }
            }
            for (int z = -newHalf; z <= newHalf; z++) {
                for (int x = -newHalf; x <= newHalf; x++) {
                    if (oldHalf >= 0 && Math.abs(x) <= oldHalf && Math.abs(z) <= oldHalf) {
                        continue;
                    }
                    next[(z + newHalf) * width + (x + newHalf)] = sample(centerX + x, centerZ + z);
                }
            }
            this.half = newHalf;
            this.heights = next;
        }

        private int sample(int worldX, int worldZ) {
            if (boardSize > 0 && (worldX < 0 || worldZ < 0 || worldX >= boardSize || worldZ >= boardSize)) {
                return seaLevel;
            }
            if (map != null) {
                // surfaceY = 最高固体方块 + 1，和 Heightmap 的口径（第一个空气格的 y）一致。
                return clamp(map.surfaceY(worldX, worldZ));
            }
            if (level == null) {
                return seaLevel;
            }
            return clamp(level.getHeight(Heightmap.Types.OCEAN_FLOOR, worldX, worldZ));
        }

        private static int clamp(int y) {
            return Math.max(CityLayout.MIN_Y, Math.min(CityLayout.MAX_Y - 1, y));
        }

        @Override
        public int groundY(int x, int z) {
            int lx = x - centerX;
            int lz = z - centerZ;
            if (lx >= -half && lx <= half && lz >= -half && lz <= half) {
                return heights[(lz + half) * (half * 2 + 1) + (lx + half)];
            }
            long key = BlockPos.asLong(x, 0, z);
            Integer cached = extra.get(key);
            if (cached != null) {
                return cached;
            }
            int value = sample(x, z);
            extra.put(key, value);
            return value;
        }

        int[] copyHeights() {
            return heights.clone();
        }

        int getOriginX() {
            return centerX - half;
        }

        int getOriginZ() {
            return centerZ - half;
        }
    }
}
