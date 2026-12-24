package com.yumo233.worldbox.build;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.slf4j.Logger;

import com.mojang.logging.LogUtils;
import com.yumo233.worldbox.Config;
import com.yumo233.worldbox.far.SandboxHeightmapFactory;
import com.yumo233.worldbox.far.SandboxHeightmapSender;
import com.yumo233.worldbox.far.OverlayRefreshQueue;
import com.yumo233.worldbox.god.GodTools;
import com.yumo233.worldbox.god.SculptService;
import com.yumo233.worldbox.net.BuildGrowthPayload;
import com.yumo233.worldbox.plan.CityPlan;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sandbox.SandboxHeightmap;
import com.yumo233.worldbox.sandbox.SandboxParams;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.SimHost;
import com.yumo233.worldbox.sim.SimView;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.chunk.LevelChunk;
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
    /** 诊断用：探针只打一次，避免日志撑爆（定位完删掉）。 */
    private static final java.util.HashSet<String> PROBE_DONE = new java.util.HashSet<>();
    private static boolean probeOnce(String tag) {
        return PROBE_DONE.add(tag);
    }
    private static final int SAVE_PERIOD_TICKS = 1200;

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final Map<MinecraftServer, State> STATES = new IdentityHashMap<>();
    private static boolean persistenceEnabled = true;

    /** 统一落盘钩子被调用次数（测试看；含「没脏所以没写」的空转）。 */
    private static long ledgerSyncCount;

    /** 账本真的写进存档的次数（测试看）。 */
    private static long ledgerSaveCount;
    /** 城市地坪覆盖层是否已经挂进高度图装饰链。 */
    private static boolean plateHooked;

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
        SimView sim = active ? SimHost.get(server) : null;
        tick(server, sandbox, sim, state);
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        MinecraftServer server = event.getServer();
        CityPlateRefresher.reset();
        plateHooked = false;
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
    public static Stats tick(MinecraftServer server, ServerLevel sandbox, SimView sim) {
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

    private static Stats tick(MinecraftServer server, ServerLevel sandbox, SimView sim, State state) {
        ensurePlateHooked();
        Stats stats = tickCore(server, sandbox, sim, state);
        // 城市地坪改过就按节流把高度图重发一遍：重算只啃变化过的城占地（≤10 ms/次、
        // 两次广播 ≥5 秒），压缩在后台线程，见 CityPlateRefresher。
        CityPlateRefresher.tick(sandbox);
        pushGrowth(server, state, stats.lastTickApplied());
        return stats;
    }

    /** 城市地坪进远景高度图的那条链只挂一次（重复挂会一直搓补丁版本号、把装饰缓存搓没）。 */
    private static void ensurePlateHooked() {
        if (!plateHooked) {
            plateHooked = true;
            SandboxHeightmapSender.setCityPlate(CityPlateOverlay.get());
        }
    }

    private static Stats tickCore(MinecraftServer server, ServerLevel sandbox, SimView sim, State state) {
        long start = System.nanoTime();
        long deadline = start + tickBudgetMillis() * 1_000_000L;
        if (!state.loaded) {
            loadSaved(server, sandbox, state);
        }
        state.replansThisTick = 0;
        boolean active = state.forcedActive || !sandbox.players().isEmpty();
        if (!active) {
            if (!state.cities.isEmpty()) {
                enqueueClearAll(sandbox, state);
            }
            int applied = drain(sandbox, state, MAX_BLOCKS_PER_TICK, deadline);
            return finishTick(state, applied, start);
        }
        if (sim == null) {
            return finishTick(state, drain(sandbox, state, MAX_BLOCKS_PER_TICK, deadline), start);
        }
        reconcile(server, sandbox, sim, state, deadline);
        int applied = drain(sandbox, state, MAX_BLOCKS_PER_TICK, deadline);
        state.saveTimer++;
        if (state.saveTimer >= SAVE_PERIOD_TICKS) {
            state.saveTimer = 0;
            if (state.dirty) {
                save(server, state);
                state.dirty = false;
                ledgerSaveCount++;
            }
            // Item 433 S7：账本周期到点，同一 tick 把模拟存档也对齐写下去（反过来模拟落盘会回调这里）。
            SimHost.saveNowIfLoaded(server);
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

    /**
     * Item 372 P2：把建造器账本压成一份「建城生长」快照。只读 {@code rec.plan} / {@code rec.placed}，
     * 不动队列、不动 tickBudgetMillis、不改铺块节奏。
     */
    public static BuildGrowth.Report growthReport(MinecraftServer server) {
        State state = state(server);
        List<BuildGrowth.City> cities = new ArrayList<>();
        if (state != null && !state.cities.isEmpty()) {
            List<Integer> ids = new ArrayList<>(state.cities.keySet());
            ids.sort(Integer::compare);
            for (int id : ids) {
                CityRecord rec = state.cities.get(id);
                CityLayout.Plan plan = rec.plan;
                if (plan == null) {
                    continue;
                }
                GrowthGeometry geometry = rec.growth;
                if (geometry == null || geometry.plan != plan) {
                    geometry = GrowthGeometry.build(rec, plan);
                    rec.growth = geometry;
                }
                cities.add(geometry.snapshot(id, rec, plan));
            }
        }
        return new BuildGrowth.Report(state == null ? 0L : state.growthRevision, System.currentTimeMillis(), cities);
    }

    /** 只在有活干（队列非空 / 这一 tick 铺过 / 计划变过）时按节流把生长快照推给在线玩家；内容没变不推。 */
    private static void pushGrowth(MinecraftServer server, State state, int applied) {
        if (state.growthTimer > 0) {
            state.growthTimer--;
            return;
        }
        boolean busy = applied > 0 || !state.queue.isEmpty() || state.growthDirty;
        if (busy) {
            state.growthPending = true;
        }
        if (!state.growthPending) {
            return;
        }
        List<ServerPlayer> players = server.getPlayerList().getPlayers();
        if (players.isEmpty()) {
            return;
        }
        state.growthTimer = 3;
        state.growthDirty = false;
        List<BuildGrowth.City> cities = growthReport(server).cities();
        if (state.growthLastCities != null && state.growthLastCities.equals(cities)) {
            state.growthPending = busy;
            return;
        }
        state.growthLastCities = cities;
        state.growthRevision++;
        byte[] encoded = BuildGrowth.encode(new BuildGrowth.Report(state.growthRevision, server.getTickCount() * 50L, cities));
        BuildGrowthPayload payload = new BuildGrowthPayload(encoded);
        for (ServerPlayer player : players) {
            PacketDistributor.sendToPlayer(player, payload);
        }
        // 最后一帧「铺完」快照不能被节流吃掉：忙时保持待推，闲下来的这一轮推完就清标。
        state.growthPending = busy;
    }

    /** 建城生长的只读几何缓存：plan 不变就一直用，重规划换了 plan 就重建。 */
    private static final class GrowthGeometry {
        private static final int MAX_HOUSES = 48;
        private static final int MAX_ROAD_CELLS = 360;

        CityLayout.Plan plan;
        int[] houseMinX;
        int[] houseMinZ;
        int[] houseSize;
        int[] houseFloorY;
        int[] houseHeight;
        long[] housePos;
        int[] houseStart;
        int[] ringRadius;
        int[] ringBaseY;
        int[] ringHeight;
        long[] ringPos;
        int[] ringStart;
        long[] roadPos;
        int[] roadX;
        int[] roadZ;
        int[] roadY;
        /** Item 527 续：对应道路桶的路段层级（与 CityPlan 同口径），供远视图沙盘道路图标。 */
        int[] roadKind;

        static GrowthGeometry build(CityRecord rec, CityLayout.Plan plan) {
            GrowthGeometry g = new GrowthGeometry();
            g.plan = plan;
            int cx = rec.centerX;
            int cz = rec.centerZ;
            List<CityLayout.House> houses = plan.houses();
            List<CityLayout.WallRing> rings = plan.rings();

            int nh = houses.size();
            g.houseMinX = new int[nh];
            g.houseMinZ = new int[nh];
            g.houseSize = new int[nh];
            g.houseFloorY = new int[nh];
            g.houseHeight = new int[nh];
            for (int i = 0; i < nh; i++) {
                CityLayout.House h = houses.get(i);
                g.houseMinX[i] = h.minX();
                g.houseMinZ[i] = h.minZ();
                g.houseSize[i] = h.size();
                g.houseFloorY[i] = h.floorY();
                g.houseHeight[i] = 1;
            }
            @SuppressWarnings("unchecked")
            List<Long>[] houseLists = new List[nh];
            for (int i = 0; i < nh; i++) {
                houseLists[i] = new ArrayList<>();
            }

            int nr = rings.size();
            g.ringRadius = new int[nr];
            g.ringBaseY = new int[nr];
            g.ringHeight = new int[nr];
            for (int i = 0; i < nr; i++) {
                CityLayout.WallRing r = rings.get(i);
                g.ringRadius[i] = r.radius();
                g.ringBaseY[i] = r.baseY();
                g.ringHeight[i] = Math.max(1, r.height());
            }
            @SuppressWarnings("unchecked")
            List<Long>[] ringLists = new List[nr];
            for (int i = 0; i < nr; i++) {
                ringLists[i] = new ArrayList<>();
            }

            List<Long> roadBlocks = new ArrayList<>();
            Map<Long, Long> roadBuckets = new LinkedHashMap<>();
            // Item 527 续：规划道路格（带层级）映射，用于给 2×2 道路桶定层级
            Map<Long, Integer> planRoadKind = new HashMap<>();
            for (CityPlan.RoadCell c : plan.cityPlan().roads()) {
                planRoadKind.put(((long) c.x() << 32) | (c.z() & 0xffffffffL), c.kind());
            }
            Map<Long, Integer> roadKindBuckets = new LinkedHashMap<>();
            for (Map.Entry<Long, BlockState> e : plan.blocks().entrySet()) {
                long key = e.getKey();
                int x = BlockPos.getX(key);
                int y = BlockPos.getY(key);
                int z = BlockPos.getZ(key);
                int house = -1;
                for (int i = 0; i < nh; i++) {
                    if (x >= g.houseMinX[i] && x < g.houseMinX[i] + g.houseSize[i]
                            && z >= g.houseMinZ[i] && z < g.houseMinZ[i] + g.houseSize[i]) {
                        house = i;
                        break;
                    }
                }
                if (house >= 0) {
                    houseLists[house].add(key);
                    int h = y - g.houseFloorY[house] + 1;
                    if (h > g.houseHeight[house]) {
                        g.houseHeight[house] = h;
                    }
                    continue;
                }
                int cheb = Math.max(Math.abs(x - cx), Math.abs(z - cz));
                int ring = -1;
                for (int i = 0; i < nr; i++) {
                    int d = Math.abs(cheb - g.ringRadius[i]);
                    if (d <= 3 && (ring < 0 || d < Math.abs(cheb - g.ringRadius[ring]))) {
                        ring = i;
                    }
                }
                if (ring >= 0) {
                    ringLists[ring].add(key);
                    continue;
                }
                // 其余（道路、地坪、广场）按 2×2 格聚成一块显示，取该格最高的那块定高度
                roadBlocks.add(key);
                long bucket = (((long) (x >> 1)) << 32) ^ ((z >> 1) & 0xffffffffL);
                Long prev = roadBuckets.get(bucket);
                if (prev == null || y > BlockPos.getY(prev)) {
                    roadBuckets.put(bucket, key);
                    roadKindBuckets.putIfAbsent(bucket, roadBucketKind(x >> 1, z >> 1, planRoadKind));
                }
            }

            g.houseStart = new int[nh + 1];
            int houseTotal = 0;
            for (int i = 0; i < nh; i++) {
                g.houseStart[i] = houseTotal;
                houseTotal += houseLists[i].size();
            }
            g.houseStart[nh] = houseTotal;
            g.housePos = new long[houseTotal];
            for (int i = 0; i < nh; i++) {
                int at = g.houseStart[i];
                for (long pos : houseLists[i]) {
                    g.housePos[at++] = pos;
                }
            }

            g.ringStart = new int[nr + 1];
            int ringTotal = 0;
            for (int i = 0; i < nr; i++) {
                g.ringStart[i] = ringTotal;
                ringTotal += ringLists[i].size();
            }
            g.ringStart[nr] = ringTotal;
            g.ringPos = new long[ringTotal];
            for (int i = 0; i < nr; i++) {
                int at = g.ringStart[i];
                for (long pos : ringLists[i]) {
                    g.ringPos[at++] = pos;
                }
            }

            g.roadPos = new long[roadBlocks.size()];
            for (int i = 0; i < roadBlocks.size(); i++) {
                g.roadPos[i] = roadBlocks.get(i);
            }
            List<Long> cells = new ArrayList<>(roadBuckets.values());
            cells.sort(Comparator
                    .<Long>comparingInt(p -> Math.max(Math.abs(BlockPos.getX(p) - cx), Math.abs(BlockPos.getZ(p) - cz)))
                    .thenComparingInt(BlockPos::getX)
                    .thenComparingInt(BlockPos::getZ));
            int showCells = Math.min(cells.size(), MAX_ROAD_CELLS);
            g.roadX = new int[showCells];
            g.roadZ = new int[showCells];
            g.roadY = new int[showCells];
            g.roadKind = new int[showCells];
            for (int i = 0; i < showCells; i++) {
                long pos = cells.get(i);
                g.roadX[i] = BlockPos.getX(pos) & ~1;
                g.roadZ[i] = BlockPos.getZ(pos) & ~1;
                g.roadY[i] = BlockPos.getY(pos);
                // 匹配不到规划道路的桶（房巷 / 广场 / 农场补块）记 -1，沙盒按巷色画
                g.roadKind[i] = roadKindBuckets.getOrDefault(
                        (((long) (BlockPos.getX(pos) >> 1)) << 32) ^ ((BlockPos.getZ(pos) >> 1) & 0xffffffffL),
                        -1);
            }
            return g;
        }

        /**
         * Item 527 续：2×2 道路桶的路段层级——桶内四格在规划道路里的层级取多数，
         * 无匹配（房巷/广场补块等）按街处理。与 CityLayout 铺面口径一致。
         */
        private static int roadBucketKind(int bx, int bz, Map<Long, Integer> planRoadKind) {
            int[] counts = new int[3];
            int best = CityPlan.ROAD_STREET;
            int bestCount = 0;
            long[] corners = {
                    (((long) bx) << 32) | (bz & 0xffffffffL),
                    (((long) (bx + 1)) << 32) | (bz & 0xffffffffL),
                    (((long) bx) << 32) | ((bz + 1) & 0xffffffffL),
                    (((long) (bx + 1)) << 32) | ((bz + 1) & 0xffffffffL),
            };
            for (long corner : corners) {
                Integer kind = planRoadKind.get(corner);
                if (kind == null || kind < 0 || kind >= counts.length) {
                    continue;
                }
                counts[kind]++;
                if (counts[kind] > bestCount) {
                    best = kind;
                    bestCount = counts[kind];
                }
            }
            return bestCount > 0 ? best : -1;
        }

        BuildGrowth.City snapshot(int cityId, CityRecord rec, CityLayout.Plan plan) {
            int nh = houseStart.length - 1;
            int nr = ringRadius.length;
            int houseTotalAll = houseStart[nh];
            int wallTotalAll = ringStart[nr];
            int roadTotalAll = roadPos.length;
            int[] housePlacedArr = new int[nh];
            int housePlacedAll = 0;
            for (int i = 0; i < nh; i++) {
                int c = 0;
                for (int k = houseStart[i]; k < houseStart[i + 1]; k++) {
                    if (rec.placed.containsKey(housePos[k])) {
                        c++;
                    }
                }
                housePlacedArr[i] = c;
                housePlacedAll += c;
            }
            int ringPlacedAll = 0;
            int[] ringPlacedArr = new int[nr];
            for (int i = 0; i < nr; i++) {
                int c = 0;
                for (int k = ringStart[i]; k < ringStart[i + 1]; k++) {
                    if (rec.placed.containsKey(ringPos[k])) {
                        c++;
                    }
                }
                ringPlacedArr[i] = c;
                ringPlacedAll += c;
            }
            int roadPlaced = 0;
            for (long pos : roadPos) {
                if (rec.placed.containsKey(pos)) {
                    roadPlaced++;
                }
            }
            int showHouses = Math.min(nh, MAX_HOUSES);
            List<BuildGrowth.House> houseList = new ArrayList<>(showHouses);
            for (int i = 0; i < showHouses; i++) {
                houseList.add(new BuildGrowth.House(houseMinX[i], houseMinZ[i], houseSize[i], houseFloorY[i],
                        Math.max(1, houseHeight[i]), houseStart[i + 1] - houseStart[i], housePlacedArr[i]));
            }
            List<BuildGrowth.Ring> ringList = new ArrayList<>(nr);
            for (int i = 0; i < nr; i++) {
                ringList.add(new BuildGrowth.Ring(ringRadius[i], ringBaseY[i], ringHeight[i],
                        ringStart[i + 1] - ringStart[i], ringPlacedArr[i]));
            }
            List<BuildGrowth.RoadCell> roads = new ArrayList<>(roadX.length);
            for (int i = 0; i < roadX.length; i++) {
                roads.add(new BuildGrowth.RoadCell(roadX[i], roadZ[i], roadY[i], roadKind[i]));
            }
            int placed = rec.placed.size();
            int total = plan.blockCount() - Math.max(0, rec.overlapped);
            if (total < placed) {
                total = placed;
            }
            if (total < 1) {
                total = 1;
            }
            return new BuildGrowth.City(cityId, rec.centerX, rec.centerZ, plan.tier(),
                    CityLayout.buildRadius(plan.tier()), total, placed, roadTotalAll, roadPlaced,
                    wallTotalAll, ringPlacedAll, houseTotalAll, housePlacedAll, houseList, ringList, roads);
        }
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
        enqueueClearAll(sandbox, state);
        drainUntilEmpty(sandbox, state, "clearAll", true, DRAIN_MAX_ROUNDS, DRAIN_BUDGET_MILLIS, true);
        if (persistenceEnabled) {
            try {
                CityBuildSavedData.get(server).clear();
            } catch (RuntimeException e) {
                LOGGER.warn("[worldbox] city build ledger clear failed", e);
            }
        }
    }

    /**
     * 立刻把账本写下去（Item 433 S7 的统一落盘点）。
     *
     * <p>由 {@code SimHost} 在模拟每次落盘后回调（构造里注入 {@code SimHost.setLedgerSaveHook}），
     * 也可以由命令 / 测试直接调。没读档 / 没改过 / 持久化关着时什么都不做。
     *
     * @return 这次是否真的写了
     */
    public static boolean saveLedgerNow(MinecraftServer server) {
        if (server == null) {
            return false;
        }
        ledgerSyncCount++;
        if (!persistenceEnabled) {
            return false;
        }
        State state = STATES.get(server);
        if (state == null || !state.loaded || !state.dirty) {
            return false;
        }
        try {
            save(server, state);
            state.dirty = false;
            state.saveTimer = 0;
            ledgerSaveCount++;
            return true;
        } catch (RuntimeException e) {
            LOGGER.warn("[worldbox] city build ledger save failed", e);
            return false;
        }
    }

    /** 测试用：统一落盘钩子被调用过几次（含空转的调用）。 */
    public static long ledgerSyncCount() {
        return ledgerSyncCount;
    }

    /** 测试用：账本真的落盘过几次。 */
    public static long ledgerSaveCount() {
        return ledgerSaveCount;
    }

    /** 测试/命令用：把队列里剩下的都铺完。 */
    public static long setBlockFailures(MinecraftServer server) {
        State state = state(server);
        return state.setBlockFailures;
    }

    /**
     * 爆炸对账（Item 434）：把爆炸前抓到、这一 tick 真的被炸掉的格子入账。
     *
     * <p>属于某座城的格子：从 {@code placed} 里摘掉并按当前 plan 排回重建，原始状态仍在
     * {@code original} 里，清理时照常还原；不属于任何城的格子（野外/地形）：记进外部账本，
     * {@link #clearAll} / {@link #resetTracking} 时逐格还原。</p>
     *
     * @param level  沙盘层
     * @param before 爆炸前快照（pos -> 旧状态）
     * @return 这次入账的格数
     */
    public static int recordExplosionChanges(ServerLevel level, Map<Long, BlockState> before) {
        if (level == null || before == null || before.isEmpty()) {
            return 0;
        }
        MinecraftServer server = level.getServer();
        if (server == null) {
            return 0;
        }
        State state = state(server);
        int tracked = 0;
        // Item 522：野外列的被炸痕迹要登记成高度图补丁，否则远景 LOD 还是生成器那座山。
        // 只收野生列（有城的列归城市地坪管，这里一律不碰，免得把城市地坪钉死）。
        // 按「真被改到的列」收，不按包围盒收：一批账本可能横跨大半张图，
        // 照包围盒逐列查高度图就是上百万次查询。
        Set<Long> wildColumns = null;
        int wildMinX = Integer.MAX_VALUE;
        int wildMinZ = Integer.MAX_VALUE;
        int wildMaxX = Integer.MIN_VALUE;
        int wildMaxZ = Integer.MIN_VALUE;
        for (Map.Entry<Long, BlockState> entry : before.entrySet()) {
            long packed = entry.getKey();
            BlockPos pos = BlockPos.of(packed);
            BlockState now = level.getBlockState(pos);
            BlockState prev = entry.getValue();
            if (now == prev) {
                continue;
            }
            Integer ownerId = state.owner.get(packed);
            CityRecord rec = ownerId == null ? null : state.cities.get(ownerId);
            if (rec != null) {
                BlockState planned = rec.plan == null ? null
                        : rec.plan.at(pos.getX(), pos.getY(), pos.getZ());
                rec.placed.remove(packed);
                if (planned != null && planned != now) {
                    state.queue.addLast(new Change(packed, planned, flagsFor(planned), rec.cityId,
                            rec.version, true));
                }
            } else {
                state.externalOriginal.putIfAbsent(packed, prev);
                if (wildColumns == null) {
                    wildColumns = new HashSet<>();
                }
                wildColumns.add(columnKeyOf(pos.getX(), pos.getZ()));
                wildMinX = Math.min(wildMinX, pos.getX());
                wildMaxX = Math.max(wildMaxX, pos.getX());
                wildMinZ = Math.min(wildMinZ, pos.getZ());
                wildMaxZ = Math.max(wildMaxZ, pos.getZ());
            }
            tracked++;
            state.dirty = true;
        }
        if (tracked > 0) {
            state.explosionTracked += tracked;
            LOGGER.info("[worldbox] 爆炸入账 {} 格（累计 {}）", tracked, state.explosionTracked);
        }
        if (wildColumns != null) {
            refreshFarViewAfterExplosion(server, level, wildColumns,
                    wildMinX, wildMinZ, wildMaxX, wildMaxZ);
        }
        return tracked;
    }

    /** 列键：和 {@code SculptService.columnKey} 同口径（x 高 32 位、z 低 32 位）。 */
    private static long columnKeyOf(int x, int z) {
        return ((long) x << 32) ^ (z & 0xFFFFFFFFL);
    }

    /**
     * 爆炸之后让远景跟着变：把这片矩形里的<b>每一列</b>按真实方块登记成高度图补丁，
     * 再登记一块待刷矩形，交给 {@link OverlayRefreshQueue} 按节拍重发。
     *
     * <p>为什么必须登记补丁：远景底图来自生成器密度场（{@code SandboxHeightmapFactory}），
     * 不读真实方块；{@code HeightmapOverlay.resolveTop} 的口径是「雕塑先答、答了就用」。
     * 所以不登记的话，TNT 炸掉一座山，远景还是那座山。</p>
     *
     * <p>列顶用原版高度图 {@code OCEAN_FLOOR} 减一（= 最高固体方块的 y，和城市建造里
     * {@code surfaceY} 的口径一致），是常数次查询，不逐格下扫。</p>
     */
    private static void refreshFarViewAfterExplosion(MinecraftServer server, ServerLevel level,
                                                     Set<Long> columns,
                                                     int minX, int minZ, int maxX, int maxZ) {
        try {
            int limit = SandboxParams.get().size();
            for (long key : columns) {
                int x = (int) (key >> 32);
                int z = (int) key;
                // 棋盘外没有沙盘高度图，查了只会读到别的区块甚至触发加载，直接跳过。
                if (x < 0 || z < 0 || x >= limit || z >= limit) {
                    continue;
                }
                // OCEAN_FLOOR 给的是「第一格空气」的 y，减一才是最高固体方块；
                // 整列空到底时取地形下限，别把列登记成负数（-1 在补丁口径里是「不答」）。
                int top = Math.max(GodTools.minSurfaceY(),
                        level.getHeight(Heightmap.Types.OCEAN_FLOOR, x, z) - 1);
                SculptService.recordColumnOverride(server, x, z, top);
            }
            OverlayRefreshQueue.markRect(Math.max(0, minX), Math.max(0, minZ),
                    Math.min(limit - 1, maxX), Math.min(limit - 1, maxZ));
        } catch (Throwable t) {
            // 远景刷新是附加效果，炸不掉爆炸入账本身
            LOGGER.warn("[worldbox] 爆炸后刷新远景失败：{}", t.toString());
        }
    }

    public static int flush(MinecraftServer server, int maxRounds) {
        ServerLevel sandbox = server.getLevel(SandboxDimension.KEY);
        if (sandbox == null) {
            return 0;
        }
        State state = state(server);
        // flush 是「显式要求一次做完」的场合（命令 / 测试）：允许顺手把区块管线泵几下，
        // 但只泵不可阻塞的 tick + pollTask，绝不 getChunk 等结果，所以同样必然返回。
        int total = drainUntilEmpty(sandbox, state, "flush", true, Math.max(1, maxRounds), FLUSH_BUDGET_MILLIS, false);
        if (persistenceEnabled && state.dirty) {
            save(server, state);
            state.dirty = false;
        }
        return total;
    }

    /** 测试/命令用：清掉内存账本；账本里还记着的方块先还原，别把上一个用例的城留在世界里。 */
    public static void resetTracking(MinecraftServer server) {
        State state = state(server);
        ServerLevel sandbox = server.getLevel(SandboxDimension.KEY);
        if (sandbox != null && (!state.queue.isEmpty() || !state.cities.isEmpty()
                || !state.externalOriginal.isEmpty())) {
            enqueueClearAll(sandbox, state);
            drainUntilEmpty(sandbox, state, "resetTracking", true, DRAIN_MAX_ROUNDS, DRAIN_BUDGET_MILLIS, true);
        }
        state.cities.clear();
        state.queue.clear();
        state.externalOriginal.clear();
        state.owner.clear();
        state.loaded = false;
    }

    // ---------------------------------------------------------------- 对账

    private static void reconcile(MinecraftServer server, ServerLevel sandbox, SimView sim, State state,
                                  long deadlineNanos) {
        List<City> cities = new ArrayList<>(sim.cities());
        cities.sort(Comparator.comparingInt(c -> c.id));
        // 轮转游标：每 tick 只重规划最多 MAX_REPLANS_PER_TICK 座脏城（预算是硬上限，见类注释），
        // 所以必须轮着来，否则第 3 座城会被后面的城永远挤掉、永远拿不到 plan。
        int total = cities.size();
        int cursor = total == 0 ? 0 : Math.floorMod(state.nextCityIndex, total);
        int considered = 0;
        int[] window = ReplanRotation.window(cursor, total, MAX_REPLANS_PER_TICK);
        // alive 必须按「模拟里现在有哪些城」一次算全：本 tick 因为时间预算没轮到的城
        // 只是「这帧没重规划」，不是城没了，绝不能让它落进下面的 removeCity 名单
        // （以前用 continue 跳过，这些城同样不会进 alive，是同一个坑）。
        Set<Integer> alive = new HashSet<>();
        for (City city : cities) {
            alive.add(city.id);
        }
        for (int k = 0; k < window.length; k++) {
            // 预算用完就本轮收工，游标停在第一个还没看的城上，下一 tick 接着从它开始。
            if (state.replansThisTick >= MAX_REPLANS_PER_TICK || state.queue.size() > MAX_QUEUE) {
                break;
            }
            City city = cities.get(window[k]);
            considered++;
            CityRecord rec = state.cities.get(city.id);
            if (rec == null) {
                rec = new CityRecord(city.id);
                state.cities.put(city.id, rec);
            }
            long fp = CityLayout.fingerprint(city.tier, city.population, city.food);
            if (rec.plan == null || rec.fingerprint != fp) {
                // 重新规划本身要采样地形，也要算进这一 tick 的时间预算；预算花完就留到下一 tick
                // （每 tick 至少放行一座城，免得排队永无止境）。
                if (state.replansThisTick > 0 && System.nanoTime() >= deadlineNanos) {
                    considered--;
                    break;
                }
                long replanStart = System.nanoTime();
                CityLayout.Plan plan = planCity(sandbox, sim, city, rec);
                applyPlan(sandbox, state, rec, plan);
                long replanNanos = System.nanoTime() - replanStart;
                if (replanNanos > state.maxReplanNanos) {
                    state.maxReplanNanos = replanNanos;
                }
                state.replansThisTick++;
                state.dirty = true;
            }
        }
        // 城内树清除：平台/建成区里的树必须整棵清掉并记账，否则平台一削它们就悬空。
        for (Integer id : alive) {
            CityRecord rec = state.cities.get(id);
            if (rec == null || rec.plan == null || rec.version == 0) {
                if (probeOnce("noscan:" + id)) {
                    LOGGER.info("[树探针] 城#{} 没进扫树：rec={} plan={} version={}", id, rec == null,
                            rec == null ? "-" : (rec.plan == null ? "null" : "ok"),
                            rec == null ? 0 : rec.version);
                }
                continue;
            }
            scanVegetation(sandbox, state, rec);
        }
        List<Integer> gone = new ArrayList<>();
        for (Integer id : state.cities.keySet()) {
            if (!alive.contains(id)) {
                gone.add(id);
            }
        }
        gone.sort(Integer::compare);
        for (Integer id : gone) {
            removeCity(sandbox, state, id);
        }
        // 游标落在「下一 tick 第一个该看的城」；考虑过的城数就是本 tick 扫过的个数，
        // 被预算打断时正好停在下一个候选上，不会重复也不会漏掉。
        state.nextCityIndex = ReplanRotation.advance(cursor, total, considered);
    }

    /**
     * 开局流程 / 测试用：模拟里的每座城是不是都已经拿到 plan 可以铺了。
     *
     * <p>{@link #reconcile} 每 tick 只重规划少数几座城，所以刚 founded 的城要过几 tick 才有 plan；
     * 开局命令要等它铺完才能算「就绪」。这里只看账本，不推进模拟。</p>
     */
    public static boolean allCitiesPlanned(MinecraftServer server) {
        State state = STATES.get(server);
        if (state == null) {
            return true;
        }
        SimView sim = SimHost.get(server);
        if (sim != null && state.cities.size() != sim.cities().size()) {
            return false;
        }
        for (CityRecord rec : state.cities.values()) {
            if (rec.plan == null) {
                return false;
            }
        }
        return true;
    }

    private static CityLayout.Plan planCity(ServerLevel level, SimView sim, City city, CityRecord rec) {
        int seaLevel = SandboxParams.get().seaLevel();
        // Item 530：按城市所在群系的标签挑风格桶、再定模板。群系是外层（定风格/材料/屋顶），
        // tier 是内层（定规模/蓝图种子池）。标签查询走 c: 命名空间，模组加 tag 自动纳入。
        Holder<Biome> cityBiome = level.getBiome(new BlockPos(city.x, seaLevel + 1, city.z));
        BiomeTagProfile profile = CityBiomeTags.of(cityBiome, level.registryAccess());
        String houseTemplate = profile.bucket().templateFor(city.tier);
        if (houseTemplate == null) {
            houseTemplate = ArchigenxHouses.defaultTemplateId(city.tier);
        }
        // Item 524：先把这一档的房屋几何丢到后台预热，趁下面采样地形的时间把 ONNX 推理跑掉；
        // buildHouses 收尾时再 join，主线程就不用在一 tick 里同步跑完整批推理。
        ArchigenxHouses.prewarmAsync(houseTemplate, city.id, city.tier);

        String tagLine = profile.tags().isEmpty() ? "<none>"
                : profile.tags().stream().map(BiomeTagProfile.Tag::name).collect(java.util.stream.Collectors.joining(","));
        // 保留 528 场景脚本可解析的「群系模板=X（tier N）」前缀，530 的分桶信息追加在后，不破坏既有读数链路。
        LOGGER.info("[worldbox] 城#{} 群系模板={}（tier {}）分桶={}（tags={}）",
                city.id, houseTemplate, city.tier, profile.bucket().id(), tagLine);
        int half = CityLayout.wallRadius(city.tier) + 12;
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
                size, seaLevel, rec.terrain, houseTemplate);
    }

    /**
     * 整块棋盘的高度图，每台服务器算一次（1024×1024 约 60ms）。
     *
     * <p>用生成器的高度图而不是逐列 {@code level.getHeight}：后者每列都要读区块，
     * 一座城 151×151 的采样能把一帧拖到 1.3 秒（实测过）。高度图是纯生成器结果，
     * 也天然不受「上一版自己铺的方块」影响，确定性更好。</p>
     */
    private static SandboxHeightmap heightmap(ServerLevel level, SimView sim, int seaLevel) {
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

    private static void applyPlan(ServerLevel level, State state, CityRecord rec, CityLayout.Plan plan) {
        rec.plan = plan;
        rec.fingerprint = plan.fingerprint();
        state.growthDirty = true;
        rec.version++;
        long version = rec.version;
        Map<Long, BlockState> target = plan.blocks();
        // 版本翻过号了：上一轮排过、还没落笔的清植被单子按新版本重排一遍，
        // 否则会被 drain 的「版本不匹配」丢掉，树就留在平台上。
        requeueVegetation(state, rec, version, target);

        // 用基本类型数组而不是 List<Long>：tier4 一次就是 6 万条，装箱 + 归并排序能占到
        // 重规划耗时的不小一块（实测 12 ms → 5 ms）。
        long[] removals = new long[rec.placed.size()];
        int removalCount = 0;
        for (long pos : rec.placed.keySet()) {
            if (!target.containsKey(pos)) {
                if (rec.vegetation.contains(pos)) {
                    // 这格是这座城自己清掉的树：重规划不许把它还回去，否则每改一次布局树就复活一次。
                    continue;
                }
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
        // 城占地内的地坪整平要进远景高度图（只进地形，建筑体积/屋顶颜色走像素精灵）。
        // 登记后打一个脏标，由 CityPlateRefresher 按 5 秒节流、按变化矩形增量重发。
        CityPlateOverlay.put(rec.cityId, rec.centerX, rec.centerZ, plan.platform());
        CityPlateRefresher.markDirty();
        rec.overlapped = skippedOwner;
        if (skippedOwner > 0) {
            LOGGER.info("[worldbox] 城#{} 的布局有 {} 格压在别的城头上（那些格子让给先铺的那座城），本次共规划 {} 格",
                    rec.cityId, skippedOwner, target.size());
        }
    }

    /** 每 tick 每座城最多扫几个区块的树：扫完一座城的外圈只要几个 tick。 */
    private static final int VEGETATION_CHUNKS_PER_TICK = 6;
    /** 树离地面往上最多扫这么多格：超过这个高度的方块当建筑，不当树。 */
    private static final int VEGETATION_SCAN_HEIGHT = 24;
    /** 平台/建成区往外再多扫几格：树冠是斜着长出去的，边界不能贴着建筑边缘。 */
    private static final int VEGETATION_MARGIN = 2;

    /**
     * 版本翻过号之后重排清植被的单子：上一版本排过、还没落笔的 AIR 会被 drain 按版本丢掉，
     * 不重排的话这些树就永远留在平台上。计划方块优先（那些格子按规划走，不清）。
     */
    private static void requeueVegetation(State state, CityRecord rec, long version,
                                          Map<Long, BlockState> target) {
        if (rec.vegetation.isEmpty()) {
            return;
        }
        BlockState air = Blocks.AIR.defaultBlockState();
        for (Long pos : rec.vegetation) {
            if (target.containsKey(pos) || rec.placed.get(pos) == air) {
                continue;
            }
            Integer owner = state.owner.get(pos);
            if (owner != null && owner != rec.cityId) {
                continue;
            }
            // 和扫树时一样插到队首：这一格是「城里已经清掉、还没落笔」的树，排在规划
            // 队列尾巴上会被积压的规划方块饿死（见 clearVegetationChunk 的注释）。
            state.queue.addFirst(new Change(pos, air, flagsFor(air), rec.cityId, version, true));
        }
    }

    /**
     * 扫掉城市范围里的树：树干、树叶一格一格清，按和计划方块同一个通道进账（original 记原方块、
     * placed 记空气），所以拆城时整棵树能原样长回来，重规划也不会让树复活。
     *
     * <p>每 tick 每座城只扫固定个数的区块，区块还没上线就跳过（不自己 getChunk 抢配额），
     * 下个 tick 接着扫，扫过的区块不再重复扫。</p>
     */
    private static void scanVegetation(ServerLevel level, State state, CityRecord rec) {
        CityLayout.Plan plan = rec.plan;
        // 扫描范围以城中心为基准：平台是围着城中心生成的方形（tier3/4），低阶城没有平台、按建成区半径算。
        int radius = CityPlots.platformRadius(plan.tier());
        if (plan.platform() == null) {
            radius = Math.max(radius, CityPlots.buildRadius(plan.tier()));
        }
        int x0 = rec.centerX - radius - VEGETATION_MARGIN;
        int z0 = rec.centerZ - radius - VEGETATION_MARGIN;
        int x1 = rec.centerX + radius + VEGETATION_MARGIN;
        int z1 = rec.centerZ + radius + VEGETATION_MARGIN;
        int cx0 = x0 >> 4;
        int cx1 = x1 >> 4;
        int cz0 = z0 >> 4;
        int cz1 = z1 >> 4;
        int budget = VEGETATION_CHUNKS_PER_TICK;
        if (probeOnce("firstSweep:" + rec.cityId)) {
            LOGGER.info("[树探针] 城#{} 第一次进扫块 窗口 x{}..{} z{}..{}", rec.cityId, x0, x1, z0, z1);
        }
        // 逐列从左上角按区块行序扫（与 main 同序）：扫到树就当场清（见 clearVegetationChunk），
        // 因此树的清除只取决于「被扫到」这一帧、不再排在规划队列里等排空。城心边的树在
        // 行序里大约排到半圈之后被扫到，仍在清树帧上限内；改回行序是为了和 main 已通过的
        // 口径一致，避免城心向外扫在 1024 大范围下反而多绕。
        for (int cx = cx0; cx <= cx1 && budget > 0; cx++) {
            for (int cz = cz0; cz <= cz1 && budget > 0; cz++) {
                long key = ChunkPos.asLong(cx, cz);
                if (rec.vegetationChunks.contains(key)) {
                    continue;
                }
                LevelChunk chunk = level.getChunkSource().getChunkNow(cx, cz);
                if (chunk == null) {
                    continue;   // 区块没上线：下个 tick 再扫，不自己造区块
                }
                budget--;
                rec.vegetationChunks.add(key);
                clearVegetationChunk(level, state, rec, chunk, x0, z0, x1, z1);
            }
        }
        int totalChunks = (cx1 - cx0 + 1) * (cz1 - cz0 + 1);
        if (rec.vegetationChunks.size() >= totalChunks && probeOnce("sweepDone:" + rec.cityId)) {
            LOGGER.info("[树探针] 城#{} 全窗口扫完 {} 块", rec.cityId, totalChunks);
        }
    }

    /** 扫一个已上线区块：逐列从顶往下找树，命中的一格一格清掉（计入植被清单）。 */
    private static void clearVegetationChunk(ServerLevel level, State state, CityRecord rec, LevelChunk chunk,
                                             int x0, int z0, int x1, int z1) {
        int baseX = chunk.getPos().getMinBlockX();
        int baseZ = chunk.getPos().getMinBlockZ();
        BlockState air = Blocks.AIR.defaultBlockState();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int lz = 0; lz < 16; lz++) {
            int wz = baseZ + lz;
            if (wz < z0 || wz > z1) {
                continue;
            }
            for (int lx = 0; lx < 16; lx++) {
                int wx = baseX + lx;
                if (wx < x0 || wx > x1) {
                    continue;
                }
                int ground = rec.terrain.groundY(wx, wz);
                // 缓存地形是烘焙地表，可能低于实时地表：树长在实时地表上，只按缓存地表起窗
                // 会漏掉高出窗口顶的树冠（1024 档实测树顶越界 1 格永远扫不到）。
                // 窗口取「缓存地表」与「实时地表」的并集，两种口径下的树都能覆盖。
                int surface = level.getHeight(Heightmap.Types.WORLD_SURFACE, wx, wz);
                // 上下各留 VEGETATION_SCAN_HEIGHT。上边盖树冠；下边盖「城把高地整平成平台、
                // 树长在削低后的地面上」：缓存地表是生成器原始地形，整平后比实时地面高，
                // 只拿它当窗口底会把树根整段挡在窗外。1024 档 (94,67,94) 就是这么漏的——
                // 缓存地表 68、树根 67，三格原木永远扫不到；512 档那块地没被整平，所以只在 1024 红。
                int bottom = Math.max(Math.min(ground, surface) - VEGETATION_SCAN_HEIGHT, CityLayout.MIN_Y);
                int top = Math.min(Math.max(ground, surface) + VEGETATION_SCAN_HEIGHT, CityLayout.MAX_Y - 1);
                for (int y = top; y >= bottom; y--) {
                    BlockState state0 = chunk.getBlockState(pos.set(lx, y, lz));
                    if (!state0.is(BlockTags.LOGS) && !state0.is(BlockTags.LEAVES)) {
                        continue;
                    }
                    long key = BlockPos.asLong(wx, y, wz);
                    if (probeOnce("find:" + rec.cityId + ":" + key)) {
                        LOGGER.info("[树探针] 城#{} 发现树 {} owner={} 队列{} 版本{}", rec.cityId, wx, y, wz,
                                state.owner.get(key), state.queue.size(), rec.version);
                    }
                    if (rec.plan != null && rec.plan.at(wx, y, wz) != null) {
                        // 这格本来就是规划方块（可能是长在平台上的建筑），不清。
                        if (probeOnce("skipplan:" + rec.cityId + ":" + key)) {
                            LOGGER.info("[树探针] 城#{} 树{} 是规划方块 跳过", rec.cityId, wx, y, wz);
                        }
                        continue;
                    }
                    if (!rec.vegetation.add(key)) {
                        if (probeOnce("seen:" + rec.cityId + ":" + key)) {
                            LOGGER.info("[树探针] 城#{} 树{} 已记过 跳过", rec.cityId, wx, y, wz);
                        }
                        continue;   // 已经清过了
                    }
                    Integer owner = state.owner.get(key);
                    if (owner != null && owner != rec.cityId) {
                        if (probeOnce("owner:" + rec.cityId + ":" + key)) {
                            LOGGER.info("[树探针] 城#{} 树{} 归别人 跳过", rec.cityId, wx, y, wz);
                        }
                        continue;   // 已经归别的城了
                    }
                    // 走队列统一落笔：drain 会用 chunkReady 检查本块和四邻块是否都生成到
                    // FULL，没就绪就挂票据预约、下 tick 再落笔，绝不自己 getChunk 同步等它。
                    // 插到队首而不是队尾：队列里压着整片待铺/待拆的规划方块（1024 档实测
                    // 14 万条、drain 每 tick 只消化一百多格），排到队尾要几千 tick 才轮到，
                    // 而这条用例只给 200 tick——512 档队列条目大多被版本判废（丢掉很便宜），
                    // 57 帧就轮到队尾的树；1024 档条目是真的要落笔，200 tick 只够走两万多条，
                    // 树根永远留在城里。清树是「已扫到、必须当场清」的活，给它队首优先级。
                    state.queue.addFirst(new Change(key, air, flagsFor(air), rec.cityId, rec.version, true));
                }
            }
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

    private static void removeCity(ServerLevel level, State state, int cityId) {
        CityRecord rec = state.cities.remove(cityId);
        if (rec == null) {
            return;
        }
        // 拆掉的城要把自己占的高度图那几列还给生成器地形，否则远景上会留一块「地坪幽灵」。
        CityPlateOverlay.remove(cityId);
        CityPlateRefresher.markDirty();
        rec.version++;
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

    private static void enqueueClearAll(ServerLevel level, State state) {        List<Integer> ids = new ArrayList<>(state.cities.keySet());
        ids.sort(Integer::compare);
        for (Integer id : ids) {
            removeCity(level, state, id);
        }
        if (!state.externalOriginal.isEmpty()) {
            int restored = state.externalOriginal.size();
            for (Map.Entry<Long, BlockState> entry : state.externalOriginal.entrySet()) {
                state.queue.addLast(new Change(entry.getKey(), entry.getValue(),
                        flagsFor(entry.getValue()), -1, 0L, false));
            }
            state.externalOriginal.clear();
            LOGGER.info("[worldbox] 外部账本（爆炸等）还原 {} 格", restored);
        }
    }

    private static void noteFailure(State state, BlockPos pos, BlockState target, boolean addition) {
        state.setBlockFailures++;
        if (state.failureLogLimit > 0 && state.failureLogLimit-- <= 8) {
            LOGGER.warn("[worldbox] 城市建造 setBlock 失败 pos={} target={} addition={}", pos, target, addition);
        }
    }

    /**
     * 排空队列，但<b>绝不同步生成区块</b>，且<b>必然终止</b>——clearAll / resetTracking / flush
     * 这类「清场」路径唯一该走的排空入口。
     *
     * <p>以前它们走的是「阻塞 drain」：队列里每一格只要所在区块（或它的四个邻块）还没生成，
     * 就在 server 线程上 {@code level.getChunk()} 把区块同步生成出来。队列一大（实测 6.5 万条
     * 拆除账本）、又碰上沙盘刚重建把区块整片丢弃的场合，这条路就再也回不来：server 线程被摁在
     * 单次 {@code getChunk} 里出不去，而 GameTest 的 {@code timeoutTicks} 靠 tick 计数前进，
     * 线程卡住 tick 就永不推进，600 tick 的超时永远触发不了，只能等 CI 的作业帽把整个 run 掐掉
     * （a09f7a9 的 512 档静默 26 分钟、1024 档静默 63 分钟就是这么来的）。</p>
     *
     * <p>队列大小本身不是病根：同样 6.5 万条，区块都在内存里时这条路 300 ms 就排完了。</p>
     *
     * <p>现在改成：区块没就绪就挂 region ticket 预约、把格子放回队首，并手动把区块管线泵一下
     * （{@code ServerChunkCache.tick} + {@code pollTask}，<b>绝不</b> {@code getChunk} 等结果），
     * 让区块由原版管线正常生成，下一轮再来落笔。全程非阻塞，所以 server 线程不会被摁死，
     * tick 计数照常前进。</p>
     *
     * <p><b>清场路径必须当场排空</b>（{@code failIfNotEmpty=true}）：GameTest 的测试体整段跑在
     * 同一个 server tick 内、跑完立刻判定，没有任何后续 tick 会替它消化残余队列；留着半清状态
     * 返回只会让后面某条断言莫名其妙地红。所以到点还没排空就直接抛，让这条 GameTest 明确失败、
     * 日志里说清楚剩了多少格。{@link #flush} 走 {@code failIfNotEmpty=false}，它本来就只是
     * 「尽量一次铺完」，剩余由调用方的测量循环继续 tick。</p>
     */
    private static int drainUntilEmpty(ServerLevel level, State state, String tag, boolean pumpChunks,
            int maxRounds, long budgetMillis, boolean failIfNotEmpty) {
        long deadline = System.nanoTime() + budgetMillis * 1_000_000L;
        int total = 0;
        int guard = 0;
        while (!state.queue.isEmpty() && guard++ < maxRounds) {
            int before = state.queue.size();
            int appliedThisRound = drain(level, state, MAX_BLOCKS_PER_TICK, deadline);
            total += appliedThisRound;
            // 唯一收口：墙钟到点。到点时队列还没空，由下面按 failIfNotEmpty 决定
            // 是抛异常（清场）还是把剩余留给调用方（flush）。
            if (System.nanoTime() >= deadline) {
                break;
            }
            // 喷一轮区块管线：区块没就绪时 drain 会把格子挂 ticket 放回队首，
            // 这里把 ticket 兑现、主线程任务排空，下一轮再来落笔。
            // 全程非阻塞（tick + pollTask，绝不 getChunk 等结果），所以可以放心循环。
            if (pumpChunks) {
                pumpChunkPipeline(level);
            }
            if (appliedThisRound > 0 || state.queue.size() < before) {
                // 还在落笔：刷新心跳，让 tick 看门狗知道这里是「忙」不是「卡」。
                lastDrainProgressNanos = System.nanoTime();
                continue;
            }
            // 这一轮一格都没落笔：剩下的格子全卡在「区块还没生成」。区块生成在后台
            // worker 线程跑，实测单块 60~174 ms，光靠空转烧 CPU 只会跟 worker 抢核、
            // 反而更慢。这里让出 1 ms，把时间片交给 worker，下一轮再来试。
            try {
                Thread.sleep(1L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        int remaining = state.queue.size();
        if (remaining == 0) {
            return total;
        }
        if (failIfNotEmpty) {
            // 清场路径必须当场排空：GameTest 的测试体整段跑在同一个 server tick 内、
            // 跑完立刻判定，没有任何后续 tick 会替它把残余队列消化掉。留着半清状态返回，
            // 只会变成后面某条断言莫名其妙地红。所以这里直接抛，让该条 GameTest 明确失败。
            throw new IllegalStateException("[worldbox] " + tag + "：排空 " + total + " 格后队列还剩 "
                    + remaining + " 格没能落笔（区块未就绪），清场未完成，拒绝返回半清状态");
        }
        LOGGER.info("[worldbox] {}：排空 {} 格后队列还剩 {} 格（区块未就绪）", tag, total, remaining);
        return total;
    }

    /**
     * 把区块管线泵一下：兑现我们自己挂的 region ticket，再把主线程任务队列里排着的活干完。
     *
     * <p><b>全程不阻塞</b>：{@code ServerChunkCache.tick} 只是把该做的区块任务排进队列，
     * {@code pollTask} 是一个个取出来执行，都不等结果、不 {@code getChunk}。真实游戏里这活由
     * {@code ServerLevel.tick} 每 tick 自己做，这里只是为了「一次调用内尽量铺完」而手动推一下。</p>
     *
     * @return 这一轮是否真的执行了主线程任务（只是信息量，调用方不再据此收手）
     */
    private static boolean pumpChunkPipeline(ServerLevel level) {
        boolean worked = false;
        level.getChunkSource().tick(() -> true, true);
        int guard = 0;
        while (level.getChunkSource().pollTask() && guard++ < PUMP_MAX_TASKS) {
            worked = true;
        }
        return worked;
    }

    /** 排空轮次的安全上限，纯粹防「队列只增不减」的兜底守卫，正常到不到。 */
    private static final int DRAIN_MAX_ROUNDS = 400_000;

    /**
     * 最近一次「排空有进展」的时刻（{@link System#nanoTime()}），给 GameTest 的 tick 看门狗做存活心跳。
     *
     * <p>看门狗按「server 线程多久没动静」判卡死，而清场是在<b>单个 tick 内</b>长时间干活：
     * 只要还在落笔就说明没卡，不该被杀。所以每轮排空有进展就刷新这个时间戳，看门狗取
     * {@code max(本 tick 开始时刻, 这个时间戳)} 当基准 —— 有进展就一直续命，真卡住才判失败。</p>
     */
    private static volatile long lastDrainProgressNanos;

    /** GameTest 看门狗用：最近一次排空有进展的时刻（{@link System#nanoTime()}）；0 = 还没跑过排空。 */
    public static long lastDrainProgressNanos() {
        return lastDrainProgressNanos;
    }

    /**
     * 清场路径（{@link #clearAll} / {@link #resetTracking}）的墙钟上限（毫秒）。
     *
     * <p>清场必须当场排空（GameTest 没有后续 tick 帮忙收尾），所以预算给得宽：区块是冷的、
     * 要靠管线现生成时，512 沙盘上千个区块也得留够时间（区块并行生成，实测远用不到这么多）。</p>
     *
     * <p><b>这个值必须小于 tick 看门狗阈值的 1/3</b>：{@code freshGame} 在同一个 server tick 里
     * 连调 {@code clearAll} + {@code resetTracking}（两个都走这条预算），若两者都跑满，总耗时
     * 就是 2 倍预算；看门狗按「单条 tick 卡多久」算，被两次预算叠加触发就会把正常慢启动误判成
     * 卡死、直接 halt。留三倍余量，保证「预算用尽抛异常」永远先于「看门狗 halt」。</p>
     */
    private static final long DRAIN_BUDGET_MILLIS = 60_000L;

    /** 泵区块管线时单轮最多执行多少个主线程任务，防任务队列自我增殖时停不下来。 */
    private static final int PUMP_MAX_TASKS = 100_000;

    /**
     * {@link #flush} 的墙钟预算（毫秒）：测试要求一次排完，给得比清场宽。
     * 十万格上下、按实测 50~90 µs/格要 5~10 秒，这里留足余量。
     */
    private static final long FLUSH_BUDGET_MILLIS = 30_000L;

    /**
     * <p>区块没就绪（本块或四邻）就挂 region ticket 预约、把格子放回队首，真正的区块生成
     * 交给原版任务队列在后台跑，下一轮 / 下一 tick 再来落笔 —— 这里<b>绝不</b>在 server 线程上
     * 同步 {@code getChunk}：那会卡帧，卡死时还会把 GameTest 的 tick 计数一起冻住，让超时
     * 永远触发不了。见 {@link #drainUntilEmpty}。</p>
     */
    private static int drain(ServerLevel level, State state, int budget, long deadlineNanos) {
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
                if (change.state.isAir()) {
                    if (probeOnce("airDefer:" + change.pos)) {
                        LOGGER.info("[树探针] 落笔 {},{},{} 区块{},{} 未就绪 挂起",
                                BlockPos.getX(change.pos), BlockPos.getY(change.pos), BlockPos.getZ(change.pos),
                                writeCx, writeCz);
                    }
                }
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
                if (change.state.isAir()) {
                    if (probeOnce("airApply:" + change.pos)) {
                        LOGGER.info("[树探针] 落笔 {} 置空气 OK", pos);
                    }
                }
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
        if (applied > 0) {
            // 这一批动过方块：整片铺完只打一个脏标（不逐块打），由 CityPlateRefresher 按 5 秒
            // 节流把城市地坪那次高度图重发安排上。
            CityPlateRefresher.markDirty();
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
        /** 爆炸等外部原因改掉、不属于任何城的格子（pos -> 改动前状态），清理时还原。 */
        final Map<Long, BlockState> externalOriginal = new LinkedHashMap<>();
        long explosionTracked;
        long setBlockFailures;
        int failureLogLimit;
        SandboxHeightmap heightmap;
        boolean loaded;
        boolean forcedActive;
        boolean dirty;
        int saveTimer;
        int replansThisTick;
        /** 重规划轮转游标：下一 tick 从它开始挑脏城（见 {@link #reconcile}）。 */
        int nextCityIndex;
        int ticks;
        int lastApplied;
        int maxApplied;
        long lastTickNanos;
        long maxNanos;
        long slowest2;
        long slowest3;
        long maxReplanNanos;
        long totalApplied;
        /** 建城生长快照：脏标记 / 节流计数 / 修订号 / 上次推送内容（只读账本用）。 */
        boolean growthDirty;
        int growthTimer;
        boolean growthPending;
        long growthRevision;
        List<BuildGrowth.City> growthLastCities;
    }

    private static final class CityRecord {
        final int cityId;
        final Map<Long, BlockState> placed = new HashMap<>();
        final Map<Long, BlockState> original = new HashMap<>();
        CachedTerrain terrain;
        CityLayout.Plan plan;
        /** 这座城自己清掉的植被格：重规划不许把这些格子还回去（否则树会复活），拆城时照这个名单还原。 */
        final Set<Long> vegetation = new LinkedHashSet<>();
        /** 已经扫过的区块（清过的树不会再扫一遍）。 */
        final Set<Long> vegetationChunks = new LinkedHashSet<>();
        int centerX;
        int centerZ;
        long fingerprint = Long.MIN_VALUE;
        long version;
        int overlapped;
        GrowthGeometry growth;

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
