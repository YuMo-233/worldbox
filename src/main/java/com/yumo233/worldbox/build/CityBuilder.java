package com.yumo233.worldbox.build;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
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
import com.yumo233.worldbox.far.SandboxHeightmapFactory;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sandbox.SandboxHeightmap;
import com.yumo233.worldbox.sandbox.SandboxParams;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.SandboxSim;
import com.yumo233.worldbox.sim.SimHost;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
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
 * 分帧铺/拆（单 tick 最多 {@link #MAX_BLOCKS_PER_TICK} 格）。
 *
 * <p><b>只动 {@code worldbox:sandbox} 维度</b>；主世界一行不碰。</p>
 *
 * <p><b>清理</b>：M1 的 {@code SandboxChunkManager} 没有方块登记/清理（只有镶边和 {@code reset()}），
 * 工单 §5 说的「复用 M1 已有机制」在本仓库不成立。因此这里自带账本：
 * 记录每座城改过的坐标和原始方块，离开沙盘时按原样还原，并写入 {@link CityBuildSavedData} 存档，
 * 重载后继续对账。</p>
 */
public final class CityBuilder {

    /** 工单 §4 定案：单 tick 最多改 6000 个方块，超出排队。 */
    public static final int MAX_BLOCKS_PER_TICK = 6000;
    /**
     * 单 tick 最多主动「点亮」几个还没生成的区块。6000 格如果摊在几十个没生成的区块里，
     * 同步生成区块才是慢帧的主因（实测一次 tier4 城能卡 1.7 s）；限住新块数，把生成摊到后续 tick。
     */
    private static final int MAX_NEW_CHUNKS_PER_TICK = 2;
    /** 每 tick 最多重新规划几座城（布局是纯计算，但高度采样可能读区块，限一下峰值）。 */
    public static final int MAX_REPLANS_PER_TICK = 2;
    private static final int MAX_QUEUE = 400_000;
    private static final int SAVE_PERIOD_TICKS = 1200;

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final Map<MinecraftServer, State> STATES = new IdentityHashMap<>();
    private static boolean persistenceEnabled = true;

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

    public record Stats(int trackedCities, int queued, long totalApplied, int lastTickApplied,
                        int maxTickApplied, long lastTickNanos, long maxTickNanos, int ticks, int plannedBlocks) {}

    /** 跑一帧对账 + 铺方块。测试直接调这个，不用等服务器 tick。 */
    public static Stats tick(MinecraftServer server, ServerLevel sandbox, SandboxSim sim) {
        return tick(server, sandbox, sim, state(server));
    }

    private static Stats tick(MinecraftServer server, ServerLevel sandbox, SandboxSim sim, State state) {
        long start = System.nanoTime();
        if (!state.loaded) {
            loadSaved(server, sandbox, state);
        }
        state.replansThisTick = 0;
        boolean active = state.forcedActive || !sandbox.players().isEmpty();
        if (!active) {
            if (!state.cities.isEmpty()) {
                enqueueClearAll(state);
            }
            int applied = drain(sandbox, state, MAX_BLOCKS_PER_TICK);
            return finishTick(state, applied, start);
        }
        if (sim == null) {
            return finishTick(state, drain(sandbox, state, MAX_BLOCKS_PER_TICK), start);
        }
        reconcile(server, sandbox, sim, state);
        int applied = drain(sandbox, state, MAX_BLOCKS_PER_TICK);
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
            state.maxNanos = nanos;
        }
        int planned = 0;
        for (CityRecord rec : state.cities.values()) {
            if (rec.plan != null) {
                planned += rec.plan.blockCount();
            }
        }
        return new Stats(state.cities.size(), state.queue.size(), state.totalApplied, applied,
                state.maxApplied, nanos, state.maxNanos, state.ticks, planned);
    }

    public static void forceActive(MinecraftServer server, boolean value) {
        state(server).forcedActive = value;
    }

    public static void setPersistenceEnabled(boolean value) {
        persistenceEnabled = value;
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
                state.maxApplied, state.lastTickNanos, state.maxNanos, state.ticks, planned);
    }

    public static CityLayout.Plan planOf(MinecraftServer server, int cityId) {
        CityRecord rec = state(server).cities.get(cityId);
        return rec == null ? null : rec.plan;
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
        state.loaded = false;
    }

    // ---------------------------------------------------------------- 对账

    private static void reconcile(MinecraftServer server, ServerLevel sandbox, SandboxSim sim, State state) {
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
                CityLayout.Plan plan = planCity(sandbox, sim, city, rec);
                applyPlan(state, rec, plan);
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
        long version = rec.version;
        Map<Long, BlockState> target = plan.blocks();

        List<Long> removals = new ArrayList<>();
        for (Map.Entry<Long, BlockState> entry : rec.placed.entrySet()) {
            if (!target.containsKey(entry.getKey())) {
                removals.add(entry.getKey());
            }
        }
        Collections.sort(removals);
        for (long pos : removals) {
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

        List<Long> additions = new ArrayList<>();
        for (Map.Entry<Long, BlockState> entry : target.entrySet()) {
            BlockState old = rec.placed.get(entry.getKey());
            if (old != entry.getValue()) {
                additions.add(entry.getKey());
            }
        }
        Collections.sort(additions);
        for (long pos : additions) {
            Integer owner = state.owner.get(pos);
            if (owner != null && owner != rec.cityId) {
                continue;
            }
            BlockState wanted = target.get(pos);
            state.queue.addLast(new Change(pos, wanted, flagsFor(wanted), rec.cityId, version, true));
        }
    }

    private static void removeCity(State state, int cityId) {
        CityRecord rec = state.cities.remove(cityId);
        if (rec == null) {
            return;
        }
        rec.version++;
        List<Long> positions = new ArrayList<>(rec.original.keySet());
        Collections.sort(positions);
        int plants = 0;
        for (long pos : positions) {
            BlockState original = rec.original.get(pos);
            if (original.getBlock() instanceof net.minecraft.world.level.block.DoublePlantBlock) {
                plants++;
            }
            state.queue.addLast(new Change(pos, original, flagsFor(original), cityId, rec.version, false));
            state.owner.remove(pos);
        }
        LOGGER.info("[worldbox] 拆除城#{}：还原账本 {} 格（其中双格植物 {} 格），队列 {} 条", cityId, positions.size(), plants, state.queue.size());
        rec.placed.clear();
        rec.original.clear();
    }

    private static void enqueueClearAll(State state) {
        List<Integer> ids = new ArrayList<>(state.cities.keySet());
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
        int applied = 0;
        int freshChunks = 0;
        List<Change> deferred = null;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        while (applied < budget && !state.queue.isEmpty()) {
            Change change = state.queue.pollFirst();
            CityRecord rec = state.cities.get(change.cityId);
            boolean stale = change.addition ? (rec == null || rec.version != change.version)
                    : (rec != null && rec.version != change.version);
            if (stale) {
                continue;
            }
            // 这一格所在的区块还没生成？生成区块才是慢帧的大头，一 tick 只点亮有限几个，剩下的排队。
            if (level.getChunkSource().getChunkNow(BlockPos.getX(change.pos) >> 4, BlockPos.getZ(change.pos) >> 4) == null) {
                if (freshChunks >= MAX_NEW_CHUNKS_PER_TICK) {
                    if (deferred == null) {
                        deferred = new ArrayList<>();
                    }
                    deferred.add(change);
                    continue;
                }
                freshChunks++;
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
        long totalApplied;
    }

    private static final class CityRecord {
        final int cityId;
        final Map<Long, BlockState> placed = new HashMap<>();
        final Map<Long, BlockState> original = new HashMap<>();
        CachedTerrain terrain;
        CityLayout.Plan plan;
        long fingerprint = Long.MIN_VALUE;
        long version;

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
