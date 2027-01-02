package com.yumo233.worldbox.build;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.EnumMap;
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
import com.yumo233.worldbox.entity.ConstructionCrew;
import com.yumo233.worldbox.far.SandboxHeightmapFactory;
import com.yumo233.worldbox.far.SandboxHeightmapSender;
import com.yumo233.worldbox.far.OverlayRefreshQueue;
import com.yumo233.worldbox.game.GamePhase;
import com.yumo233.worldbox.game.GameService;
import com.yumo233.worldbox.god.GodTools;
import com.yumo233.worldbox.god.SculptService;
import com.yumo233.worldbox.net.BuildGrowthPayload;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sandbox.SandboxHeightmap;
import com.yumo233.worldbox.sandbox.SandboxParams;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.CivicArea;
import com.yumo233.worldbox.sim.CivicBook;
import com.yumo233.worldbox.sim.ResidentRoutine;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimHost;
import com.yumo233.worldbox.sim.SimView;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.minecraft.server.level.TicketType;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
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
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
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
    private static final int MAX_CHUNK_REQUESTS_PER_TICK = 4;
    /** 光传播会跨到上下左右四个邻块，写格子前这四个邻块也得已经在。 */
    private static final int[] NEIGHBOR_DX = {0, 0, -1, 1};
    private static final int[] NEIGHBOR_DZ = {-1, 1, 0, 0};
    /**
     * 城市建造用的预约票：2 tick 寿命，每次用到都会重挂（{@code addTicket} 会把已有的那张票
     * 的计时清零），所以只要还在铺就一直有效；铺完了没人重挂，过期自动回收，不会把区块永久钉住。
     */
    private static final TicketType<ChunkPos> BUILD_TICKET =
            TicketType.create("worldbox_city_build", Comparator.comparingLong(ChunkPos::toLong), 2);
    // 无人在场时也让邻块有足够的服务端刻完成异步生成。
    private static final TicketType<ChunkPos> TRIAL_BUILD_TICKET =
            TicketType.create("worldbox_trial_city_build", Comparator.comparingLong(ChunkPos::toLong), 40);
    private static final int TRIAL_HOUSE_WARMUP_TICKS = 2 * SimControl.TRIAL_DAY_TICKS;
    /** 每 tick 最多重新规划几座城（布局是纯计算，但高度采样可能读区块，限一下峰值）。 */
    public static final int MAX_REPLANS_PER_TICK = 2;
    private static final int MAX_QUEUE = 400_000;
    private static final int MAX_GROUNDWORK_PER_CITY_TICK = 768;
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
        SimView sim = SimHost.peek(server);
        boolean active = state.forcedActive || !sandbox.players().isEmpty() || runningTrial(server, sim);
        // 独立存档保留城建。重连前的空服帧不能先拆掉玩家脚下的路。
        if (!active && sandbox instanceof com.yumo233.worldbox.sandbox.SandboxLevels.SandboxServerLevel) {
            if (physicalTrial(sim)) MineWorks.pause((SimControl) sim);
            ConstructionCrew.finishTick(sandbox, false);
            state.growth.retain(player -> canReceiveGrowth(sandbox, player));
            return;
        }
        sim = active ? SimHost.get(server) : null;
        Stats stats = tick(server, sandbox, sim, state, true);
        pushGrowth(sandbox, state, stats.queued());
    }

    @SubscribeEvent
    public static void onPlayerLoggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            forgetGrowthView(player);
        }
    }

    @SubscribeEvent
    public static void onPlayerChangedDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer player
                && (SandboxDimension.KEY.equals(event.getFrom()) || SandboxDimension.KEY.equals(event.getTo()))) {
            forgetGrowthView(player);
        }
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        MinecraftServer server = event.getServer();
        ConstructionCrew.reset(server);
        CityPlateRefresher.reset();
        plateHooked = false;
        State state = STATES.remove(server);
        if (state != null && state.loaded && persistenceEnabled) {
            try {
                save(server, state);
            } catch (RuntimeException e) {
                LOGGER.warn("[worldbox] city build save failed on stop", e);
            }
        }
    }

    // ---------------------------------------------------------------- 对外 API

    /** 维度切换后丢弃旧层引用。只有本局原区块也恢复时，才沿用对应的原方块账本。 */
    public static void onLevelReplaced(MinecraftServer server, boolean restored) {
        ConstructionCrew.reset(server);
        CityPlateRefresher.reset();
        State old = STATES.remove(server);
        if (old != null && old.forcedActive) state(server).forcedActive = true;
        if (persistenceEnabled && !restored) CityBuildSavedData.get(server).clear();
    }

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

    /** 篝火的脚下地基先随篝火施工，之后继续平整全城。 */
    public enum Stage {
        PLATFORM(0, 0), CAMPFIRE(0, 0), HOUSE(6, 2), ROAD(2, 4),
        WALL(0, 0), // 只保留旧档位序，不再进入施工队列。
        FARM(1, 1), ANNEX(4, 3);

        public final int woodCost;
        public final int stoneCost;

        Stage(int woodCost, int stoneCost) {
            this.woodCost = woodCost;
            this.stoneCost = stoneCost;
        }
    }

    private static final Stage[] STAGES = {
            Stage.PLATFORM, Stage.CAMPFIRE, Stage.FARM, Stage.HOUSE, Stage.ROAD, Stage.ANNEX
    };
    private static final Stage[] TRIAL_STAGES = {
            Stage.CAMPFIRE, Stage.FARM, Stage.PLATFORM, Stage.HOUSE, Stage.ROAD, Stage.ANNEX
    };

    private enum BuildMode { TICK, MANUAL, PRESET }

    public record ConstructionTarget(BlockPos pos, BlockState blockState, Stage stage) {}

    public static Stage constructionStage(MinecraftServer server, int cityId) {
        State state = STATES.get(server);
        CityRecord rec = state == null ? null : state.cities.get(cityId);
        return rec == null ? null : rec.stage();
    }

    public record MaterialDemand(int wood, int stone) {}

    /** 当前施工阶段的未付预算。入库、扣料仍各走原有的工单和施工账本。 */
    public static MaterialDemand materialDemand(MinecraftServer server, int cityId) {
        CityRecord rec = liveSite(server, cityId);
        Stage stage = rec == null ? null : rec.materialStage();
        return stage == null ? (rec == null ? NO_COST : rec.upgradeDemand) : rec.required(stage);
    }

    /** 在首次自动保存前合并旧库存，即使没有玩家激活施工。 */
    public static void importLegacyMaterials(MinecraftServer server, SimView sim) {
        if (!persistenceEnabled) return;
        for (var snapshot : CityBuildSavedData.get(server).cities()) {
            City city = sim.city(snapshot.cityId());
            if (city != null && !city.hasSavedMaterials && snapshot.wood() >= 0 && snapshot.stone() >= 0) {
                city.wood = snapshot.wood();
                city.stone = snapshot.stone();
                city.hasSavedMaterials = true;
            }
        }
    }

    public static boolean ownsBlock(MinecraftServer server, BlockPos pos) {
        State state = STATES.get(server);
        return state != null && state.owner.containsKey(pos.asLong());
    }

    /** 主线程近景工人可查询当前阶段里排在最前面的可见方块。 */
    public static ConstructionTarget nextConstruction(MinecraftServer server, int cityId) {
        State state = STATES.get(server);
        CityRecord rec = state == null ? null : state.cities.get(cityId);
        Stage stage = rec == null ? null : rec.stage();
        if (stage == null || stage == Stage.PLATFORM) return null;
        for (var queue : List.of(rec.building.get(stage), rec.secondHome)) {
            for (Change change : queue) {
                if (change.groundwork) continue;
                if (rec.affords(rec.cost(change))) return new ConstructionTarget(BlockPos.of(change.pos), change.state, stage);
                break;
            }
        }
        return null;
    }

    /** 跑一帧对账 + 铺方块。测试直接调这个，不用等服务器 tick。 */
    public static Stats tick(MinecraftServer server, ServerLevel sandbox, SimView sim) {
        return tick(server, sandbox, sim, state(server), false);
    }

    /** 正常服务端施工帧，遵守居民准入和缺料采集。 */
    public static Stats tickProduction(MinecraftServer server, ServerLevel sandbox, SimView sim) {
        return tick(server, sandbox, sim, state(server), true);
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

    private static Stats tick(MinecraftServer server, ServerLevel sandbox, SimView sim, State state, boolean deferHouses) {
        ensurePlateHooked();
        Stats stats = tickCore(server, sandbox, sim, state, deferHouses);
        if (deferHouses && physicalTrial(sim)) {
            if (runningTrial(server, sim)) MineWorks.tick(sandbox, (SimControl) sim);
            else MineWorks.pause((SimControl) sim);
        }
        if (deferHouses) ConstructionCrew.finishTick(sandbox, sim != null && sim.speed() > 0);
        // 城市地坪改过就按节流把高度图重发一遍：重算只啃变化过的城占地（≤10 ms/次、
        // 两次广播 ≥5 秒），压缩在后台线程，见 CityPlateRefresher。
        CityPlateRefresher.tick(sandbox);
        return stats;
    }

    /** 城市地坪进远景高度图的那条链只挂一次（重复挂会一直搓补丁版本号、把装饰缓存搓没）。 */
    private static void ensurePlateHooked() {
        if (!plateHooked) {
            plateHooked = true;
            SandboxHeightmapSender.setCityPlate(CityPlateOverlay.get());
        }
    }

    private static Stats tickCore(MinecraftServer server, ServerLevel sandbox, SimView sim, State state, boolean deferHouses) {
        long start = System.nanoTime();
        long deadline = start + tickBudgetMillis() * 1_000_000L;
        if (!state.loaded) {
            loadSaved(server, sandbox, state);
        }
        state.replansThisTick = 0;
        boolean trial = runningTrial(server, sim);
        boolean active = state.forcedActive || !sandbox.players().isEmpty() || trial;
        if (!active && !physicalTrial(sim)) {
            if (!state.cities.isEmpty()) {
                enqueueClearAll(state);
            }
            int applied = drain(sandbox, state, MAX_BLOCKS_PER_TICK, deadline);
            return finishTick(state, applied, start);
        }
        if (sim == null) {
            return finishTick(state, drain(sandbox, state, MAX_BLOCKS_PER_TICK, deadline), start);
        }
        if (active) {
            reconcile(server, sandbox, sim, state, deadline, deferHouses, trial);
        } else {
            Set<Integer> alive = new HashSet<>();
            for (City city : sim.cities()) alive.add(city.id);
            retireMissingSites(server, state, alive, true);
        }
        int applied = !active || (deferHouses && sim.speed() == 0)
                ? drain(sandbox, state, MAX_BLOCKS_PER_TICK, deadline)
                : drainConstruction(sandbox, state, MAX_BLOCKS_PER_TICK, deadline,
                        deferHouses ? BuildMode.TICK : BuildMode.MANUAL);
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

    private static boolean runningTrial(MinecraftServer server, SimView sim) {
        return physicalTrial(sim)
                && sim.ending() == null && sim.speed() > 0 && GameService.phase(server) == GamePhase.RUNNING;
    }

    private static boolean physicalTrial(SimView sim) {
        return sim instanceof SimControl control && control.usesPhysicalFood();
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
        return new Stats(state.cities.size(), state.queued(), state.totalApplied, applied,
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
     * 地形被上帝工具改过了：把每座城的采样缓存作废，下一 tick 重新采样。
     *
     * <p>M5 捏地形之后必须调它，否则城还按旧地形铺，房屋会悬空 / 被埋。
     * 只清缓存，不动已铺的方块；城自己会在下一 tick 按新指纹重新规划。</p>
     */
    public static void invalidateTerrain(MinecraftServer server) {
        State state = STATES.get(server);
        if (state == null) {
            return;
        }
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
        return new Stats(state.cities.size(), state.queued(), state.totalApplied, state.lastApplied,
                state.maxApplied, state.lastTickNanos, state.maxNanos, state.maxReplanNanos, state.ticks, planned,
                state.slowest2, state.slowest3);
    }

    public static CityLayout.Plan planOf(MinecraftServer server, int cityId) {
        CityRecord rec = liveSite(server, cityId);
        return rec == null ? null : rec.plan;
    }

    private static CityRecord liveSite(MinecraftServer server, int cityId) {
        State state = STATES.get(server);
        CityRecord rec = state == null ? null : state.cities.get(cityId);
        if (rec == null || rec.retiring) return null;
        SimControl sim = SimHost.peek(server);
        if (sim != null && sim.usesPhysicalFood()) {
            City city = sim.city(cityId);
            if (city == null || sim.relocating(cityId) || rec.centerChanged(city)) return null;
        }
        return rec;
    }

    /** 已完整立起的住宅栋数。实际加载的方块优先于落地账本。 */
    public static int finishedHomes(MinecraftServer server, int cityId) {
        CityRecord rec = liveSite(server, cityId);
        ServerLevel level = server.getLevel(SandboxDimension.KEY);
        if (rec == null || rec.plan == null || level == null) return 0;
        var sim = SimHost.peek(server);
        City city = sim == null ? null : sim.city(cityId);
        if (city == null || !sim.usesPhysicalFood()) {
            return HousingSurvey.countFinishedHomes(rec.homeStructures, key -> finishedHomeBlock(level, rec, key));
        }
        Set<Integer> finishedStructures = new HashSet<>();
        for (long[] parts : rec.homeStructures) {
            if (Arrays.stream(parts).allMatch(key -> finishedHomeBlock(level, rec, key))) {
                finishedStructures.add(rec.plan.placements().get(parts[0]).structure());
            }
        }
        List<CityLayout.House> completed = new ArrayList<>();
        for (var house : rec.plan.houses()) {
            var door = new BlockPos(house.doorX(), house.floorY() + 1, house.doorZ());
            boolean open = rec.plan.openShelter(house);
            var placement = rec.plan.placements().get((open ? door.below() : door).asLong());
            if (placement != null && placement.stage() == Stage.HOUSE
                    && finishedStructures.contains(placement.structure())
                    && (open ? clearTentEntrance(level, door) : completeHomeDoor(level, rec, door))) {
                completed.add(house);
            }
        }
        ResidentRoutine.surveyHomes(sim, city, rec.plan, completed);
        return completed.size();
    }

    private static boolean finishedHomeBlock(ServerLevel level, CityRecord rec, long key) {
        BlockState wanted = rec.plan.blocks().get(key);
        BlockState built = rec.placed.get(key);
        if (built == null) return false;
        if (!built.is(wanted.getBlock())) {
            var project = HomeImprovement.get(level.getServer()).active(rec.cityId).orElse(null);
            if (project == null || project.changes().stream().noneMatch(change -> change.position().asLong() == key
                    && change.expected() == wanted && change.replacement() == built)) return false;
        }
        return isHomeBlockPresent(level, key, built);
    }

    private static boolean clearTentEntrance(ServerLevel level, BlockPos door) {
        var chunk = level.getChunkSource().getChunkNow(door.getX() >> 4, door.getZ() >> 4);
        return chunk == null || chunk.getBlockState(door).isAir() && chunk.getBlockState(door.above()).isAir();
    }

    private static boolean completeHomeDoor(ServerLevel level, CityRecord rec, BlockPos door) {
        var chunk = level.getChunkSource().getChunkNow(door.getX() >> 4, door.getZ() >> 4);
        BlockPos top = door.above();
        BlockState lower = chunk == null ? rec.placed.get(door.asLong()) : chunk.getBlockState(door);
        BlockState upper = chunk == null ? rec.placed.get(top.asLong()) : chunk.getBlockState(top);
        return lower != null && upper != null && lower.is(BlockTags.WOODEN_DOORS)
                && lower.getBlock() instanceof DoorBlock && upper.is(lower.getBlock())
                && lower.getValue(DoorBlock.HALF) == DoubleBlockHalf.LOWER
                && upper.getValue(DoorBlock.HALF) == DoubleBlockHalf.UPPER
                && lower.getValue(DoorBlock.FACING) == upper.getValue(DoorBlock.FACING);
    }

    private static boolean isHomeBlockPresent(ServerLevel level, long key, BlockState wanted) {
        var chunk = level.getChunkSource().getChunkNow(BlockPos.getX(key) >> 4, BlockPos.getZ(key) >> 4);
        return chunk == null || chunk.getBlockState(BlockPos.of(key)).is(wanted.getBlock());
    }

    /** 落脚阶段也能读取农田，住宅规划完成后沿用正式布局。 */
    public static List<CityLayout.FarmSlot> farmSlotsOf(MinecraftServer server, int cityId) {
        CityRecord rec = liveSite(server, cityId);
        return rec == null ? List.of() : rec.farmSlots;
    }

    public record FarmApproval(int cityId, int homeX, int homeZ, int approvedFields, CityLayout.Plan layout,
                               CityLayout.FarmSlot field, int woodCost, int stoneCost) {}

    public record FarmSurvey(FarmApproval approval, String message) {}

    public static FarmSurvey previewFarm(ServerLevel level, SimControl sim, int owner, CivicArea area) {
        if (!SandboxDimension.isSandbox(level) || !sim.usesPhysicalFood()) {
            return new FarmSurvey(null, "本局没有启用实体农田。");
        }
        State state = STATES.get(level.getServer());
        if (state == null) return new FarmSurvey(null, "施工布局尚未就绪，请稍后再勘察。");
        if (area == null || area.x0() < 0 || area.z0() < 0 || area.x1() >= sim.size() || area.z1() >= sim.size()) {
            return new FarmSurvey(null, "请在沙盘内选一个开田地点或范围。");
        }
        var candidates = sim.cities().stream().filter(city -> eligibleFarmCity(sim, owner, city))
                .filter(city -> reachesFarmSelection(city, area))
                .sorted(Comparator.comparingLong((City city) -> farmDistance(city, area)).thenComparingInt(city -> city.id))
                .toList();
        CityLayout.FarmSlot unloaded = null;
        for (City city : candidates) {
            CityRecord rec = liveSite(level.getServer(), city.id);
            int count = sim.civic().extraFields(city.id);
            if (farmExpansionProblem(city, rec, count) != null || rec.building.containsKey(Stage.FARM)) continue;
            var waiting = new ArrayList<CityLayout.FarmSlot>(1);
            var field = CityLayout.nextFarmSite(rec.plan, sim.size(), SandboxParams.get().seaLevel(), rec.terrain,
                    count + 1, area, site -> {
                        if (!outsideOtherTowns(sim, city, site) || overlapsOtherFarm(state, city.id, site)) return false;
                        if (!farmChunksReady(level, site, false)) {
                            if (waiting.isEmpty()) waiting.add(site);
                            return false;
                        }
                        return farmGroundProblem(level, state, rec, site) == null;
                    });
            if (field != null) {
                var approval = new FarmApproval(city.id, city.x, city.z, count, rec.plan, field,
                        Stage.FARM.woodCost, Stage.FARM.stoneCost);
                return new FarmSurvey(approval, "由「" + city.name + "」在（" + field.minX() + "，" + field.minZ()
                        + "）至（" + field.maxX() + "，" + field.maxZ() + "）开田，共 " + field.cropCapacity()
                        + " 个规划麦格。施工需木材 " + approval.woodCost() + " 份、石料 " + approval.stoneCost() + " 份。");
            }
            if (unloaded == null && !waiting.isEmpty()) unloaded = waiting.getFirst();
        }
        if (unloaded != null) {
            farmChunksReady(level, unloaded, true);
            return new FarmSurvey(null, "已预约载入选区内的候选田块和水源，请稍后重新勘察。");
        }
        return new FarmSurvey(null, "这里暂时无法开田。请在本国城边框选有天然水源的平缓肥土。");
    }

    public static FarmSurvey startFarm(ServerLevel level, SimControl sim, int owner, FarmApproval approval) {
        if (!SandboxDimension.isSandbox(level) || !sim.usesPhysicalFood()) {
            return new FarmSurvey(null, "本局没有启用实体农田。");
        }
        if (approval == null) return new FarmSurvey(null, "请先勘察并确认田块。");
        City city = sim.city(approval.cityId());
        if (!eligibleFarmCity(sim, owner, city) || city.x != approval.homeX() || city.z != approval.homeZ()) {
            return new FarmSurvey(null, "原定施工城市已改变，请重新勘察。");
        }
        CityRecord rec = liveSite(level.getServer(), city.id);
        int count = sim.civic().extraFields(city.id);
        String problem = farmExpansionProblem(city, rec, count);
        if (problem != null) return new FarmSurvey(null, problem);
        if (rec.building.containsKey(Stage.FARM)) return new FarmSurvey(null, "本城正在施工农田，请完工后重新勘察。");
        if (rec.plan != approval.layout() || count != approval.approvedFields()
                || approval.woodCost() != Stage.FARM.woodCost || approval.stoneCost() != Stage.FARM.stoneCost) {
            return new FarmSurvey(null, "城市布局、已批准田块或施工费用已变，请重新勘察。");
        }
        State state = STATES.get(level.getServer());
        var field = approval.field();
        if (!outsideOtherTowns(sim, city, field) || overlapsOtherFarm(state, city.id, field)) {
            return new FarmSurvey(null, "预览田块已被其他城市占用，请重新勘察。");
        }
        if (!farmChunksReady(level, field, true)) {
            return new FarmSurvey(null, "预览田块或水源尚未载入，请稍后重新勘察。");
        }
        problem = farmGroundProblem(level, state, rec, field);
        if (problem != null) return new FarmSurvey(null, problem);
        rec.fixedFarms.put(field.index(), field);
        approveFarm(sim, city, state, rec, count, field);
        return new FarmSurvey(approval, registeredFarm(field));
    }

    private static boolean eligibleFarmCity(SimControl sim, int owner, City city) {
        return city != null && owner > 0 && city.polityId == owner && city.population > 0 && !sim.relocating(city.id);
    }

    private static long farmDistance(City city, CivicArea area) {
        long dx = city.x - Math.clamp(city.x, area.x0(), area.x1());
        long dz = city.z - Math.clamp(city.z, area.z0(), area.z1());
        return dx * dx + dz * dz;
    }

    private static boolean reachesFarmSelection(City city, CivicArea area) {
        int reach = CityLayout.extraFarmReach(city.tier);
        return Math.abs(city.x - Math.clamp(city.x, area.x0(), area.x1())) <= reach
                && Math.abs(city.z - Math.clamp(city.z, area.z0(), area.z1())) <= reach;
    }

    private static boolean overlapsOtherFarm(State state, int cityId, CityLayout.FarmSlot field) {
        for (CityRecord other : state.cities.values()) {
            if (other.cityId == cityId) continue;
            if (other.farmSlots.stream().anyMatch(field::overlaps)
                    || other.fixedFarms.values().stream().anyMatch(field::overlaps)) return true;
        }
        return false;
    }

    /** 批准一块新田，只登记需求，由 FARM 队列按原流程施工。 */
    public static String requestFarmExpansion(ServerLevel level, SimControl sim, City city) {
        int count = sim.civic().extraFields(city.id);
        State state = STATES.get(level.getServer());
        CityRecord rec = liveSite(level.getServer(), city.id);
        String problem = farmExpansionProblem(city, rec, count);
        if (problem != null) return problem;
        // 每天跳过已验证有障碍的地点，单次只检查少量已加载地块。
        if (rec.rejectedDay != sim.day()) {
            rec.rejectedDay = sim.day();
            rec.rejectedFields.clear();
        }
        int[] inspected = {0};
        var field = CityLayout.nextFarmSite(rec.plan, sim.size(), SandboxParams.get().seaLevel(), rec.terrain,
                count + 1, site -> {
                    if (rec.rejectedFields.contains(site) || !outsideOtherTowns(sim, city, site)
                            || overlapsOtherFarm(state, city.id, site)) return false;
                    if (++inspected[0] > 8 || !farmChunksReady(level, site, false)) return true;
                    if (farmGroundProblem(level, state, rec, site) == null) return true;
                    rec.rejectedFields.add(site);
                    return false;
                });
        if (field == null) return "城外无合适空地。开田需要平缓肥土、附近天然水源并避开其他城市保护区。";
        if (inspected[0] > 8) return "前几块候选地有障碍，正在改选田址。";
        if (!farmChunksReady(level, field, true)) return "已预约载入候选田块和水源，请稍后再申请开田。";
        approveFarm(sim, city, state, rec, count, field);
        return registeredFarm(field);
    }

    private static String farmExpansionProblem(City city, CityRecord rec, int count) {
        if (count >= CivicBook.MAX_EXTRA_FIELDS) return "本城已达到扩田上限。";
        if (rec == null || rec.plan == null
                || rec.plan.fingerprint() != CityLayout.fingerprint(city.tier, rec.demandPopulation(city), count)) {
            return "本城正在更新布局或还有一块扩田未排进施工，请稍后再申请。";
        }
        if (rec.plan.farmSlots().stream().filter(field -> field.index() < 0).count() < count) {
            return "有已批准的扩田尚无合适地块，请先等规划处理。";
        }
        var queue = rec.building.get(Stage.FARM);
        if (count > 0 && queue != null && queue.stream().anyMatch(change -> isExpansion(rec, change))) {
            return "上一块扩田仍在施工，请完工后再开下一块。";
        }
        return null;
    }

    private static String farmGroundProblem(ServerLevel level, State state, CityRecord rec, CityLayout.FarmSlot field) {
        var source = level.getFluidState(field.waterSource());
        if (!source.isSource() || !source.is(FluidTags.WATER)) return "候选田块的天然供水已失效。";
        for (int x = field.minX(); x <= field.maxX(); x++) {
            for (int z = field.minZ(); z <= field.maxZ(); z++) {
                int ground = rec.terrain.groundY(x, z) - 1;
                if (!level.getBlockState(new BlockPos(x, ground, z)).is(BlockTags.DIRT)) return "拟开田地块的表土已改变。";
                for (int y = ground; y <= field.cropY() + 1; y++) {
                    var pos = new BlockPos(x, y, z);
                    if (state.owner.containsKey(pos.asLong()) || (y > ground && !level.getBlockState(pos).canBeReplaced())) {
                        return "拟开田地块已有施工、建筑或地面障碍。";
                    }
                }
            }
        }
        return null;
    }

    private static void approveFarm(SimControl sim, City city, State state, CityRecord rec,
                                    int count, CityLayout.FarmSlot field) {
        var approved = new ArrayList<>(rec.farmSlots);
        approved.add(field);
        rec.farmSlots = List.copyOf(approved);
        sim.civic().manage(city);
        sim.civic().extraFields(city.id, count + 1);
        state.dirty = true;
    }

    private static String registeredFarm(CityLayout.FarmSlot field) {
        return "已登记开田，位置（" + field.minX() + "，" + field.minZ() + "），共 " + field.cropCapacity()
                + " 个规划麦格，待居民施工和作物成熟。";
    }

    private static boolean isExpansion(CityRecord rec, Change change) {
        var field = rec.farmAt(BlockPos.getX(change.pos), BlockPos.getZ(change.pos));
        return field != null && field.index() < 0;
    }

    private static boolean outsideOtherTowns(SimView sim, City city, CityLayout.FarmSlot field) {
        for (City other : sim.cities()) {
            if (other.id == city.id) continue;
            int dx = Math.max(0, Math.max(field.minX() - other.x, other.x - field.maxX()));
            int dz = Math.max(0, Math.max(field.minZ() - other.z, other.z - field.maxZ()));
            long radius = other.territoryRadius();
            if ((long) dx * dx + (long) dz * dz <= radius * radius) return false;
        }
        return true;
    }

    private static boolean farmChunksReady(ServerLevel level, CityLayout.FarmSlot field, boolean request) {
        boolean ready = true;
        for (int cx = field.minX() >> 4; cx <= field.maxX() >> 4; cx++) {
            for (int cz = field.minZ() >> 4; cz <= field.maxZ() >> 4; cz++) {
                if (level.getChunkSource().getChunkNow(cx, cz) != null) continue;
                if (!request) return false;
                requestChunk(level, cx, cz);
                ready = false;
            }
        }
        var source = field.waterSource();
        if (level.getChunkSource().getChunkNow(source.getX() >> 4, source.getZ() >> 4) != null) return ready;
        if (request) requestChunk(level, source.getX() >> 4, source.getZ() >> 4);
        return false;
    }

    /** 只有本城铺过的麦苗和耕地才登记为本城可收的农田。 */
    public static boolean ownsFarmCrop(MinecraftServer server, int cityId, BlockPos crop) {
        State state = STATES.get(server);
        CityRecord rec = liveSite(server, cityId);
        if (rec == null) return false;
        long cropKey = crop.asLong();
        long soilKey = crop.below().asLong();
        BlockState seed = rec.placed.get(cropKey);
        BlockState soil = rec.placed.get(soilKey);
        return seed != null && seed.is(Blocks.WHEAT) && soil != null && soil.is(Blocks.FARMLAND)
                && Integer.valueOf(cityId).equals(state.owner.get(cropKey))
                && Integer.valueOf(cityId).equals(state.owner.get(soilKey));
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
        return new BuildGrowth.Report(state.growth.revision(), System.currentTimeMillis(), growthCities(state));
    }

    private static List<BuildGrowth.City> growthCities(State state) {
        List<BuildGrowth.City> cities = new ArrayList<>();
        List<Integer> ids = new ArrayList<>(state.cities.keySet());
        ids.sort(Integer::compare);
        for (int id : ids) {
            CityRecord rec = state.cities.get(id);
            CityLayout.Plan plan = rec.plan;
            if (plan == null) {
                if (rec.city != null && rec.terrain != null) {
                    int queued = rec.queued();
                    cities.add(new BuildGrowth.City(id, rec.centerX, rec.centerZ, rec.city.tier,
                            CityLayout.buildRadius(rec.city.tier), rec.placed.size() + queued,
                            rec.placed.size(), 0, 0, 0, 0, 0, 0, List.of(), List.of(), List.of(),
                            rec.phase(), rec.city.wood, rec.city.stone, queued));
                }
                continue;
            }
            GrowthGeometry geometry = rec.growth;
            if (geometry == null || geometry.plan != plan) {
                geometry = GrowthGeometry.build(rec, plan);
                rec.growth = geometry;
            }
            cities.add(geometry.snapshot(id, rec, plan));
        }
        return cities;
    }

    /** 观看请求由 play 通道在服务端主线程处理，基准跟着下一次生产同步发。 */
    public static void watchGrowth(MinecraftServer server, ServerPlayer player, long viewId) {
        boolean allowed = canReceiveGrowth(server.getLevel(SandboxDimension.KEY), player);
        State state = allowed && viewId > 0 ? state(server) : STATES.get(server);
        if (state != null) {
            state.growth.watch(player, viewId, allowed);
        }
    }

    private static void forgetGrowthView(ServerPlayer player) {
        State state = STATES.get(player.getServer());
        if (state != null) {
            state.growth.forget(player);
        }
    }

    private static boolean canReceiveGrowth(ServerLevel sandbox, ServerPlayer player) {
        return sandbox != null && player.level() == sandbox && player.connection != null
                && sandbox.getServer().getPlayerList().getPlayer(player.getUUID()) == player
                && player.connection.getConnection().isConnected()
                && player.connection.hasChannel(BuildGrowthPayload.TYPE);
    }

    private static void pushGrowth(ServerLevel sandbox, State state, int queued) {
        state.growth.retain(player -> canReceiveGrowth(sandbox, player));
        if (!state.growth.hasViewers()) {
            state.growthTimer = 0;
            return;
        }
        if (state.growthTimer > 0) {
            state.growthTimer--;
            return;
        }
        boolean busy = queued > 0 || state.growthDirty;
        if (!busy && !state.growthPending && !state.growth.needsBaseline()) {
            return;
        }
        state.growthTimer = 3;
        state.growthDirty = false;
        state.growth.publish(growthCities(state), sandbox.getServer().getTickCount() * 50L,
                (player, viewId, data) -> PacketDistributor.sendToPlayer(player, new BuildGrowthPayload(viewId, data)));
        // 最后一帧「铺完」快照不能被节流吃掉：忙时保持待推，闲下来的这一轮推完就清标。
        state.growthPending = busy;
    }

    /** 建城生长的只读几何缓存：plan 不变就一直用，重规划换了 plan 就重建。 */
    private static final class GrowthGeometry {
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
        List<BuildGrowth.RoadCell> roads;
        BuildGrowth.City previous;
        long placementRevision;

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
            for (Map.Entry<Long, BlockState> e : plan.blocks().entrySet()) {
                long key = e.getKey();
                Stage stage = plan.placements().get(key).stage();
                int x = BlockPos.getX(key);
                int y = BlockPos.getY(key);
                int z = BlockPos.getZ(key);
                int house = -1;
                for (int i = 0; stage == Stage.HOUSE && i < nh; i++) {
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
                for (int i = 0; stage == Stage.WALL && i < nr; i++) {
                    int d = Math.abs(cheb - g.ringRadius[i]);
                    if (ring < 0 || d < Math.abs(cheb - g.ringRadius[ring])) {
                        ring = i;
                    }
                }
                if (ring >= 0) {
                    ringLists[ring].add(key);
                    continue;
                }
                if (stage != Stage.ROAD) continue;
                // 道路按 2×2 格聚成一块显示，取该格最高的那块定高度。
                roadBlocks.add(key);
                long bucket = (((long) (x >> 1)) << 32) ^ ((z >> 1) & 0xffffffffL);
                Long prev = roadBuckets.get(bucket);
                if (prev == null || y > BlockPos.getY(prev)) {
                    roadBuckets.put(bucket, key);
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
            int showCells = Math.min(cells.size(), BuildGrowth.MAX_ROAD_CELLS);
            List<BuildGrowth.RoadCell> roads = new ArrayList<>(showCells);
            for (int i = 0; i < showCells; i++) {
                long pos = cells.get(i);
                roads.add(new BuildGrowth.RoadCell(BlockPos.getX(pos) & ~1, BlockPos.getZ(pos) & ~1, BlockPos.getY(pos)));
            }
            g.roads = List.copyOf(roads);
            return g;
        }

        BuildGrowth.City snapshot(int cityId, CityRecord rec, CityLayout.Plan plan) {
            int placed = rec.placed.size();
            int total = Math.max(1, Math.max(placed, plan.blockCount() - Math.max(0, rec.overlapped)));
            int wood = rec.city == null ? 0 : rec.city.wood;
            int stone = rec.city == null ? 0 : rec.city.stone;
            int queued = rec.queued();
            String phase = rec.phase();
            if (previous != null && placementRevision == rec.placementRevision && previous.total() == total
                    && previous.centerX() == rec.centerX && previous.centerZ() == rec.centerZ
                    && previous.wood() == wood && previous.stone() == stone && previous.queued() == queued
                    && previous.phase().equals(phase)) {
                return previous;
            }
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
            int showHouses = Math.min(nh, BuildGrowth.MAX_HOUSES);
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
            placementRevision = rec.placementRevision;
            previous = new BuildGrowth.City(cityId, rec.centerX, rec.centerZ, plan.tier(),
                    CityLayout.buildRadius(plan.tier()), total, placed, roadTotalAll, roadPlaced,
                    wallTotalAll, ringPlacedAll, houseTotalAll, housePlacedAll, houseList, ringList, roads,
                    phase, wood, stone, queued);
            return previous;
        }
    }

    /** 测试/调试用：某座城「建城前」这批格子的原始方块副本（清理后应逐格还原成它）。 */
    public static Map<Long, BlockState> originalOf(MinecraftServer server, int cityId) {
        CityRecord rec = state(server).cities.get(cityId);
        return rec == null ? Map.of() : new java.util.LinkedHashMap<>(rec.original);
    }

    /** 把当前所有城的方块按原始状态还原，并把账本从存档里删掉（{@code /worldbox leave} 用）。 */
    public static void clearAll(MinecraftServer server) {
        ConstructionCrew.reset(server);
        if (persistenceEnabled) HomeImprovement.get(server).clear();
        ServerLevel sandbox = server.getLevel(SandboxDimension.KEY);
        if (sandbox == null) {
            return;
        }
        State state = state(server);
        if (!state.loaded) {
            loadSaved(server, sandbox, state);
        }
        enqueueClearAll(state);
        drainUntilEmpty(sandbox, state, "clearAll", true, DRAIN_MAX_ROUNDS, DRAIN_BUDGET_MILLIS, true);
        // 同一沙盘重开时，新城可能在下次同步前复用旧编号。
        state.growth.resetBaseline();
        state.growthDirty = true;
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
                boolean wasPlaced = rec.placed.containsKey(packed);
                if (wasPlaced && planned != null && planned.is(Blocks.WHEAT)) {
                    // 麦苗交给居民补种，田基、沟渠和田埂照常安排修复。
                    // 农田的施工记录仍保留。日结读取实物，重新规划也不会补回这格。
                    state.dirty = true;
                    tracked++;
                    continue;
                }
                rec.removePlaced(packed);
                state.growthDirty = true;
                if (wasPlaced && planned != null && planned != now) {
                    enqueueAddition(rec, packed, planned, rec.plan.placements().get(packed));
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

    /** 管理员、场景预置和测试显式快铺，跳过居民工序和材料结算。 */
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
            enqueueClearAll(state);
            drainUntilEmpty(sandbox, state, "resetTracking", true, DRAIN_MAX_ROUNDS, DRAIN_BUDGET_MILLIS, true);
        }
        state.cities.clear();
        state.queue.clear();
        state.externalOriginal.clear();
        state.owner.clear();
        state.loaded = false;
        state.growth.resetBaseline();
        state.growthDirty = true;
    }

    // ---------------------------------------------------------------- 对账

    private static void reconcile(MinecraftServer server, ServerLevel sandbox, SimView sim, State state,
                                  long deadlineNanos, boolean deferHouses, boolean trial) {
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
            CityRecord rec = currentSite(server, state, city, sim instanceof SimControl control
                    && control.relocating(city.id));
            if (rec == null) continue;
            rec.attach(city);
            rec.trial = trial;
            Stage material = rec.materialStage();
            MaterialDemand bill = material == null ? rec.upgradeDemand : rec.required(material);
            boolean shortfall = !rec.affords(bill);
            if (deferHouses && sim.speed() > 0 && sim instanceof SimControl control
                    && (!control.usesPhysicalFood() || trial)
                    && ConstructionCrew.gather(sandbox, city, sim.day(),
                            shortfall ? bill.wood() : 0, shortfall ? bill.stone() : 0)) {
                state.dirty = true;
                state.growthDirty = true;
            }
        }
        for (int k = 0; k < window.length; k++) {
            // 预算用完就本轮收工，游标停在第一个还没看的城上，下一 tick 接着从它开始。
            if (state.replansThisTick >= MAX_REPLANS_PER_TICK || state.queued() > MAX_QUEUE) {
                break;
            }
            City city = cities.get(window[k]);
            considered++;
            CityRecord rec = state.cities.get(city.id);
            if (rec == null || rec.retiring) continue;
            long fp = CityLayout.fingerprint(city.tier, rec.demandPopulation(city), extraFields(sim, city));
            if (rec.plan == null || rec.terrain == null || rec.fingerprint != fp) {
                // 普通帧不能在 ONNX 冷启动时卡住区块发送。下一轮再认领此城。
                if (deferHouses) {
                    if (sim instanceof SimControl control && control.usesPhysicalFood()) {
                        if (!trialHousesReady(sandbox, control, state, rec, city)) continue;
                    } else if (!ArchigenxHouses.readyForTick(city.tier)) continue;
                }
                // 重新规划本身要采样地形，也要算进这一 tick 的时间预算；预算花完就留到下一 tick
                // （每 tick 至少放行一座城，免得排队永无止境）。
                if (state.replansThisTick > 0 && System.nanoTime() >= deadlineNanos) {
                    considered--;
                    break;
                }
                long replanStart = System.nanoTime();
                CityLayout.Plan plan = planCity(sandbox, sim, city, rec);
                applyPlan(sandbox, state, rec, persistenceEnabled ? HomeImprovement.get(server).preserve(plan) : plan);
                long replanNanos = System.nanoTime() - replanStart;
                if (replanNanos > state.maxReplanNanos) {
                    state.maxReplanNanos = replanNanos;
                }
                state.replansThisTick++;
                state.dirty = true;
            }
        }
        retireMissingSites(server, state, alive, physicalTrial(sim));
        // 游标落在「下一 tick 第一个该看的城」；考虑过的城数就是本 tick 扫过的个数，
        // 被预算打断时正好停在下一个候选上，不会重复也不会漏掉。
        state.nextCityIndex = ReplanRotation.advance(cursor, total, considered);
        if (total > 0 && (!deferHouses || sim.speed() > 0) && System.nanoTime() < deadlineNanos) {
            City city = cities.get(Math.floorMod(state.nextInspection++, total));
            CityRecord rec = state.cities.get(city.id);
            if (rec != null) inspectBuildings(sandbox, state, rec);
            if (trial && persistenceEnabled && System.nanoTime() < deadlineNanos) {
                improveHome(server, sandbox, sim, city.id);
            }
        }
    }

    /** 一次轮到一座城，最多替换一格；既有住宅始终保留，先处理缺口和正常扩建。 */
    public static boolean improveHome(MinecraftServer server, ServerLevel level, SimView sim, int cityId) {
        State state = STATES.get(server);
        CityRecord rec = state == null ? null : state.cities.get(cityId);
        if (rec == null || rec.retiring || rec.plan == null || rec.city == null || rec.stage() != null
                || rec.city.population == 0 || sim.city(cityId) != rec.city) return false;
        var data = HomeImprovement.get(server);
        var project = data.active(cityId).orElse(null);
        if (project == null) {
            City city = rec.city;
            if (sim.day() <= city.foundedDay || city.tier > 2 || rec.nextReview > level.getGameTime()) return false;
            rec.upgradeDemand = NO_COST;
            if (city.food < (long) city.population * com.yumo233.worldbox.sim.SimRules.EXPAND_MIN_FOOD_DAYS) return false;
            rec.nextReview = level.getGameTime() + 40;
            int households = Math.ceilDiv(city.population, com.yumo233.worldbox.sim.HousingCapacity.PER_HOME);
            project = data.next(rec.plan, sim.day(), households, Integer.MAX_VALUE, Integer.MAX_VALUE, key -> {
                BlockPos pos = BlockPos.of(key);
                BlockState wanted = rec.plan.blocks().get(key);
                return rec.placed.get(key) == wanted && Integer.valueOf(cityId).equals(state.owner.get(key))
                        && level.hasChunkAt(pos) && level.getBlockState(pos) == wanted && vacant(level, pos);
            }).orElse(null);
            if (project == null) return false;
            rec.upgradeDemand = new MaterialDemand(HomeImprovement.WOOD_RESERVE + project.woodCost(),
                    HomeImprovement.STONE_RESERVE + project.stoneCost());
            if (!rec.affords(rec.upgradeDemand) || !data.start(project, city::consumeConstructionResources)) return false;
            rec.upgradeDemand = NO_COST;
            state.dirty = true;
        }
        if (rec.plan.houses().contains(project.house())) {
            for (var change : project.changes()) {
                BlockPos pos = change.position();
                long key = pos.asLong();
                if (rec.plan.blocks().get(key) != change.expected() || rec.placed.get(key) != change.expected()
                        || !Integer.valueOf(cityId).equals(state.owner.get(key))) continue;
                if (!level.hasChunkAt(pos)) {
                    requestChunk(level, pos.getX() >> 4, pos.getZ() >> 4);
                    return false;
                }
                if (level.getBlockState(pos) != change.expected()) continue;
                if (!vacant(level, pos) || !ConstructionCrew.ready(level, cityId,
                        rec.plan.placements().get(key).structure(), pos, change.replacement())) return false;
                if (!level.setBlock(pos, change.replacement(), flagsFor(change.replacement()))) return false;
                rec.putPlaced(key, change.replacement());
                ConstructionCrew.placed(level, cityId, rec.plan.placements().get(key).structure(), pos, change.replacement());
                state.dirty = state.growthDirty = true;
                return true;
            }
        }
        data.finish(project, change -> rec.placed.get(change.position().asLong()) == change.replacement());
        rec.plan = data.preserve(rec.plan);
        state.dirty = state.growthDirty = true;
        return false;
    }

    private static boolean vacant(ServerLevel level, BlockPos pos) {
        var box = new net.minecraft.world.phys.AABB(pos);
        return level.players().stream().noneMatch(player -> player.getBoundingBox().intersects(box))
                && level.getEntitiesOfClass(net.minecraft.world.entity.LivingEntity.class, box).isEmpty();
    }

    private static void retireMissingSites(MinecraftServer server, State state, Set<Integer> alive, boolean trial) {
        List<Integer> gone = new ArrayList<>();
        for (Integer id : state.cities.keySet()) {
            if (!alive.contains(id)) {
                gone.add(id);
            }
        }
        gone.sort(Integer::compare);
        for (Integer id : gone) {
            if (!trial) {
                ConstructionCrew.releaseCity(server, id);
                removeCity(state, id, state.queue);
                continue;
            }
            CityRecord rec = state.cities.get(id);
            rec.city = null;
            rec.trial = true;
            // 重载只有余下的方块账本。按模拟里消失的城号重新排拆除。
            retireSite(server, state, rec);
            if (rec.original.isEmpty()) {
                state.cities.remove(id);
                state.dirty = true;
            }
        }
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

    /** 先建可站立的城心。完整布局留给普通帧，其他城市排着的工程不必抢在落子前完成。 */
    public static void placeCapital(MinecraftServer server, ServerLevel level, SimView sim, City city) {
        placeCapital(server, level, sim, city, physicalTrial(sim));
    }

    /** 选址确认时还没有开跑，不能根据尚未开启的实粮时钟推断首田模式。 */
    public static void placeTrialCapital(MinecraftServer server, ServerLevel level, SimView sim, City city) {
        placeCapital(server, level, sim, city, true);
    }

    private static void placeCapital(MinecraftServer server, ServerLevel level, SimView sim, City city, boolean trial) {
        State state = state(server);
        if (!state.loaded) loadSaved(server, level, state);
        CityRecord rec = currentSite(server, state, city, sim instanceof SimControl control
                && control.relocating(city.id));
        if (rec == null) return;
        rec.attach(city);
        if (rec.plan != null || rec.queued() > 0 || !rec.placed.isEmpty()) return;
        rec.trial = trial;
        if (trial) ArchigenxHouses.prewarmAsync(city.tier);
        prepareTerrain(level, sim, city, rec);
        var center = CityLayout.capitalCenter(sim.seed(), city.id, city.x, city.z, city.tier, city.population,
                sim.size(), SandboxParams.get().seaLevel(), rec.terrain, trial);
        int entrance = CityPlots.entranceZ(city.tier, city.z);
        List<Long> landing = new ArrayList<>();
        for (long key : center.blocks().keySet()) {
            CityLayout.Placement placement = center.placements().get(key);
            int x = BlockPos.getX(key);
            int z = BlockPos.getZ(key);
            // 正式首都要在生成居民之前铺完城心广场，避免居民落在仍要填高的低洼地里。
            boolean landingColumn = trial || x == city.x && (z == entrance || z == city.z);
            if (landingColumn && placement.groundwork()
                    && (placement.stage() == Stage.PLATFORM || placement.stage() == Stage.CAMPFIRE)) {
                landing.add(key);
            }
        }
        landing.sort(Comparator.comparingInt(BlockPos::getY));
        var changes = new ArrayDeque<Change>();
        for (long key : landing) {
            BlockState wanted = center.blocks().get(key);
            changes.addLast(new Change(key, wanted, flagsFor(wanted), rec.cityId, rec.version, true, null, true));
        }
        drainUntilEmpty(level, state, changes, "landing", true, DRAIN_MAX_ROUNDS, DRAIN_BUDGET_MILLIS, true);
        if (!center.farmSlots().isEmpty() && rec.canAfford(Stage.FARM)) {
            rec.farmSlots = center.farmSlots();
            var farms = new ArrayDeque<Change>();
            center.placements().entrySet().stream()
                    .filter(entry -> entry.getValue().stage() == Stage.FARM)
                    .sorted(Comparator.comparingInt(entry -> BlockPos.getY(entry.getKey())))
                    .forEach(entry -> {
                        long key = entry.getKey();
                        BlockState wanted = center.blocks().get(key);
                        farms.addLast(new Change(key, wanted, flagsFor(wanted), rec.cityId, rec.version, true,
                                Stage.FARM, entry.getValue().groundwork()));
                    });
            drainUntilEmpty(level, state, farms, "starter farm", true, DRAIN_MAX_ROUNDS,
                    DRAIN_BUDGET_MILLIS, true, BuildMode.MANUAL);
            if (!trial) {
                rec.paidStages &= ~(1 << Stage.FARM.ordinal());
            }
        }
        Map<Long, BlockState> centerBlocks = new LinkedHashMap<>(center.blocks());
        if (trial) {
            rec.starterPrepared = true;
            rec.farmSlots = center.farmSlots();
            centerBlocks.keySet().removeIf(key -> center.placements().get(key).stage() == Stage.ANNEX);
        } else {
            centerBlocks.keySet().removeIf(key -> center.placements().get(key).stage() == Stage.FARM);
        }
        enqueueAdditions(state, rec, centerBlocks, center.placements());
        state.dirty = true;
        state.growthDirty = true;
    }

    /** 仅撤回该玩家的城。保留其他玩家尚未完成的建造，不等待他们的住宅模型。 */
    public static void withdrawCapital(MinecraftServer server, ServerLevel level, int cityId) {
        State state = state(server);
        if (!state.loaded) loadSaved(server, level, state);
        ConstructionCrew.releaseCity(server, cityId);
        if (persistenceEnabled) HomeImprovement.get(server).clearCity(cityId);
        var changes = new ArrayDeque<Change>();
        state.queue.removeIf(change -> change.cityId == cityId);
        removeCity(state, cityId, changes);
        drainUntilEmpty(level, state, changes, "withdraw", true, DRAIN_MAX_ROUNDS, DRAIN_BUDGET_MILLIS, true);
        state.dirty = true;
        state.growthDirty = true;
    }

    private static CityRecord currentSite(MinecraftServer server, State state, City city, boolean travelling) {
        CityRecord old = state.cities.get(city.id);
        if (old != null && (travelling || old.centerChanged(city))) {
            retireSite(server, state, old);
        }
        if (travelling || (old != null && old.retiring && !old.original.isEmpty())) return null;
        if (old != null && old.retiring) state.cities.remove(city.id);
        return state.cities.computeIfAbsent(city.id, CityRecord::new);
    }

    private static void retireSite(MinecraftServer server, State state, CityRecord rec) {
        if (rec.retiring) return;
        rec.retiring = true;
        if (persistenceEnabled) HomeImprovement.get(server).clearCity(rec.cityId);
        rec.version++;
        rec.building.clear();
        rec.secondHome.clear();
        rec.plan = null;
        rec.farmSlots = List.of();
        ConstructionCrew.releaseCity(server, rec.cityId);
        CityPlateOverlay.remove(rec.cityId);
        CityPlateRefresher.markDirty();
        state.queue.removeIf(change -> change.cityId == rec.cityId);
        long[] positions = rec.original.keySet().stream().mapToLong(Long::longValue).toArray();
        orderRemovals(rec.original, positions, positions.length, rec.centerX, rec.centerZ);
        for (long pos : positions) {
            BlockState original = rec.original.get(pos);
            state.queue.addLast(new Change(pos, original, flagsFor(original), rec.cityId, rec.version, false));
        }
        // 地块还原成功前，保留原址账本和占地。
        state.dirty = true;
        state.growthDirty = true;
    }

    private static void prepareTerrain(ServerLevel level, SimView sim, City city, CityRecord rec) {
        if (!physicalTrial(sim)) ArchigenxHouses.prewarmAsync(city.tier);
        int half = CityLayout.wallRadius(city.tier) + 12;
        int seaLevel = SandboxParams.get().seaLevel();
        int size = sim.size();
        SandboxHeightmap map = heightmap(level, size, seaLevel);
        if (rec.terrain == null || (rec.terrain.boardSize > 0 && rec.terrain.map != map)) {
            rec.terrain = new CachedTerrain(level, map, city.x, city.z, size, seaLevel, half);
        } else {
            rec.terrain.ensureHalf(level, half);
        }
        rec.centerX = city.x;
        rec.centerZ = city.z;
    }

    private static CityLayout.Plan planCity(ServerLevel level, SimView sim, City city, CityRecord rec) {
        prepareTerrain(level, sim, city, rec);
        return CityLayout.plan(sim.seed(), city.id, city.x, city.z, city.tier, rec.demandPopulation(city),
                sim.size(), SandboxParams.get().seaLevel(), rec.terrain, extraFields(sim, city), rec.farmSlots,
                site -> outsideOtherTowns(sim, city, site), physicalTrial(sim), rec.compactHomes(city.tier), rec.fixedFarms);
    }

    private static boolean trialHousesReady(ServerLevel level, SimControl sim, State state, CityRecord rec, City city) {
        if (rec.compactHomes(city.tier)) return true;
        var warmup = ArchigenxHouses.warmupStatus(city.tier);
        if (warmup == ArchigenxHouses.WarmupStatus.READY) {
            if (!rec.generatedHomes(city.tier)) {
                rec.housingModes |= 1 << (city.tier - 1);
                state.dirty = true;
            }
            return true;
        }
        if (rec.trial && rec.plan == null && !rec.starterPrepared) {
            rec.starterPrepared = true;
            if (rec.queued() == 0 && rec.housingModes == 0) {
                prepareTerrain(level, sim, city, rec);
                var center = CityLayout.capitalCenter(sim.seed(), city.id, city.x, city.z, city.tier, city.population,
                        sim.size(), SandboxParams.get().seaLevel(), rec.terrain, true);
                rec.farmSlots = center.farmSlots();
                var blocks = new LinkedHashMap<>(center.blocks());
                blocks.keySet().removeIf(key -> center.placements().get(key).stage() == Stage.ANNEX);
                enqueueAdditions(state, rec, blocks, center.placements());
                state.dirty = true;
                state.growthDirty = true;
            }
        }
        if (!rec.trial || rec.generatedHomes(city.tier)) return false;
        long now = sim.day() * SimControl.TRIAL_DAY_TICKS + Math.max(0, sim.trialTime());
        if (rec.housingWaitTier != city.tier) {
            rec.housingWaitTier = city.tier;
            rec.housingWaitTick = now;
        }
        if (warmup == ArchigenxHouses.WarmupStatus.PENDING && now - rec.housingWaitTick < TRIAL_HOUSE_WARMUP_TICKS) {
            return false;
        }
        rec.housingModes |= 1 << (city.tier + 3);
        state.dirty = true;
        LOGGER.info("[worldbox] 试玩城#{} 住宅预热状态 {}，改用本档模板装配", city.id, warmup);
        return true;
    }

    private static int extraFields(SimView sim, City city) {
        return sim instanceof SimControl control && control.usesPhysicalFood()
                ? control.civic().extraFields(city.id) : 0;
    }

    /** 城市布局从共享的生成器地表取高，避免读到自己此前铺的方块。 */
    private static SandboxHeightmap heightmap(ServerLevel level, int size, int seaLevel) {
        try {
            return SandboxHeightmapFactory.baseMap(level, size, seaLevel);
        } catch (RuntimeException e) {
            LOGGER.warn("[worldbox] 城市建造高度图生成失败，退回逐列读世界高度", e);
            return null;
        }
    }

    // 分城轮转巡检已加载的结构。农田只修基础设施，收割后的空麦格由农民复种。
    private static void inspectBuildings(ServerLevel level, State state, CityRecord rec) {
        if (rec.plan == null || rec.inspectable.length == 0) return;
        int end = Math.min(rec.inspectable.length, rec.cursor + 256);
        for (; rec.cursor < end; rec.cursor++) {
            long key = rec.inspectable[rec.cursor];
            if (!rec.placed.containsKey(key)) continue;
            var chunk = level.getChunkSource().getChunkNow(BlockPos.getX(key) >> 4, BlockPos.getZ(key) >> 4);
            if (chunk == null) continue;
            var actual = chunk.getBlockState(BlockPos.of(key));
            if (repairable(actual, rec.plan.blocks().get(key))) rec.missing.add(key);
        }
        if (end < rec.inspectable.length) return;
        rec.cursor = 0;
        rec.missing.sort(Comparator.comparingInt(BlockPos::getY));
        for (long key : rec.missing) {
            if (!rec.placed.containsKey(key) || !Integer.valueOf(rec.cityId).equals(state.owner.get(key))) continue;
            var placement = rec.plan.placements().get(key);
            Stage stage = placement.stage();
            if (!rec.building.containsKey(stage)) rec.maintenance.add(stage);
            rec.removePlaced(key);
            enqueueAddition(rec, key, rec.plan.blocks().get(key), placement);
            state.dirty = true;
            state.growthDirty = true;
        }
        rec.missing.clear();
    }

    static boolean repairable(BlockState actual, BlockState planned) {
        return actual.isAir() || planned.is(Blocks.FARMLAND) && actual.is(Blocks.DIRT);
    }

    private static void applyPlan(ServerLevel level, State state, CityRecord rec, CityLayout.Plan plan) {
        rec.cursor = 0;
        rec.missing.clear();
        rec.maintenance.clear();
        rec.homeStructures = plan.homeStructures();
        rec.settledPopulation = plan.population();
        rec.inspectable = plan.blocks().entrySet().stream().filter(entry -> {
            var block = entry.getValue();
            var stage = plan.placements().get(entry.getKey()).stage();
            if (block.isAir() || block.is(Blocks.WHEAT)) return false;
            if (stage != Stage.PLATFORM) return true;
            // 广场铺面也属于步行路网。只巡查表面材料，地下垫土交给地形处理。
            var palette = CityMaterial.of(plan.tier());
            return block.is(palette.road().getBlock()) || block.is(palette.plazaAccent().getBlock());
        }).mapToLong(Map.Entry::getKey).sorted().toArray();
        rec.plan = plan;
        rec.indexHomes();
        rec.upgradeDemand = NO_COST;
        rec.fingerprint = plan.fingerprint();
        state.growthDirty = true;
        rec.version++;
        long version = rec.version;
        Map<Long, BlockState> target = plan.blocks();
        rec.farmSlots = plan.farmSlots();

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
                rec.removePlaced(pos);
                continue;
            }
            Integer owner = state.owner.get(pos);
            if (owner != null && owner != rec.cityId) {
                rec.removePlaced(pos);
                rec.original.remove(pos);
                continue;
            }
            state.queue.addLast(new Change(pos, original, flagsFor(original), rec.cityId, version, false));
        }

        rec.building.clear();
        rec.secondHome.clear();
        rec.splitHomes = false;
        int skippedOwner = enqueueAdditions(state, rec, target, plan.placements());
        for (Stage stage : STAGES) {
            if (!rec.building.containsKey(stage)) rec.paidStages &= ~(1 << stage.ordinal());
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

    private static int enqueueAdditions(State state, CityRecord rec, Map<Long, BlockState> target,
                                        Map<Long, CityLayout.Placement> placements) {
        long[] additions = new long[target.size()];
        int additionCount = 0;
        for (Map.Entry<Long, BlockState> entry : target.entrySet()) {
            BlockState old = rec.placed.get(entry.getKey());
            BlockState wanted = entry.getValue();
            if (old != wanted && (old == null || !old.is(Blocks.WHEAT) || !wanted.is(Blocks.WHEAT))) {
                additions[additionCount++] = entry.getKey();
            }
        }
        // 同层从城市中心往外长。建筑分组后仍以此顺序处理同一层。
        CityPlots.sortByRingBottomUp(additions, additionCount, rec.centerX, rec.centerZ);
        int skippedOwner = 0;
        EnumMap<Stage, List<Long>> stages = new EnumMap<>(Stage.class);
        for (int i = 0; i < additionCount; i++) {
            long pos = additions[i];
            Integer owner = state.owner.get(pos);
            if (owner != null && owner != rec.cityId) {
                skippedOwner++;
                continue;
            }
            Stage stage = placements.get(pos).stage();
            stages.computeIfAbsent(stage, ignored -> new ArrayList<>()).add(pos);
        }
        for (var entry : stages.entrySet()) {
            List<Long> positions = entry.getValue();
            if (entry.getKey() != Stage.PLATFORM) {
                // 稳定排序，单体内先打土方地基，再按高度一层层垒。
                positions.sort(Comparator.<Long>comparingInt(p -> placements.get(p).structure())
                        .thenComparing(p -> !placements.get(p).groundwork())
                        .thenComparingInt(p -> BlockPos.getY(p))
                        .thenComparing(p -> !(target.get(p).getBlock() instanceof DoorBlock)));
            }
            for (long pos : positions) {
                enqueueAddition(rec, pos, target.get(pos), placements.get(pos));
            }
        }
        return skippedOwner;
    }

    private static void enqueueAddition(CityRecord rec, long pos, BlockState wanted, CityLayout.Placement placement) {
        Stage stage = placement.stage();
        rec.building.computeIfAbsent(stage, ignored -> new ArrayDeque<>())
                .addLast(new Change(pos, wanted, flagsFor(wanted), rec.cityId, rec.version, true, stage,
                        placement.groundwork()));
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

    private static void removeCity(State state, int cityId, ArrayDeque<Change> changes) {
        CityRecord rec = state.cities.remove(cityId);
        if (rec == null) {
            return;
        }
        state.growthDirty = true;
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
            changes.addLast(new Change(pos, original, flagsFor(original), cityId, rec.version, false));
            state.owner.remove(pos);
        }
        LOGGER.info("[worldbox] 拆除城#{}：还原账本 {} 格（其中双格植物 {} 格），队列 {} 条", cityId, positionCount, plants, changes.size());
        rec.placed.clear();
        rec.original.clear();
    }

    private static void enqueueClearAll(State state) {
        List<Integer> ids = new ArrayList<>(state.cities.keySet());
        ids.sort(Integer::compare);
        for (Integer id : ids) {
            removeCity(state, id, state.queue);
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
        return drainUntilEmpty(level, state, null, tag, pumpChunks, maxRounds, budgetMillis, failIfNotEmpty);
    }

    private static int drainUntilEmpty(ServerLevel level, State state, ArrayDeque<Change> changes, String tag,
            boolean pumpChunks, int maxRounds, long budgetMillis, boolean failIfNotEmpty) {
        return drainUntilEmpty(level, state, changes, tag, pumpChunks, maxRounds, budgetMillis, failIfNotEmpty, BuildMode.PRESET);
    }

    private static int drainUntilEmpty(ServerLevel level, State state, ArrayDeque<Change> changes, String tag,
            boolean pumpChunks, int maxRounds, long budgetMillis, boolean failIfNotEmpty, BuildMode mode) {
        long deadline = System.nanoTime() + budgetMillis * 1_000_000L;
        int total = 0;
        int guard = 0;
        while ((changes == null ? state.queued() : changes.size()) > 0 && guard++ < maxRounds) {
            int before = changes == null ? state.queued() : changes.size();
            int appliedThisRound = changes == null
                    ? drainConstruction(level, state, MAX_BLOCKS_PER_TICK, deadline, BuildMode.PRESET)
                    : drain(level, state, changes, MAX_BLOCKS_PER_TICK, deadline, mode);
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
            if (appliedThisRound > 0 || (changes == null ? state.queued() : changes.size()) < before) {
                // 还在落笔：刷新心跳，让 tick 看门狗知道这里是「忙」不是「卡」。
                lastDrainProgressNanos = System.nanoTime();
                continue;
            }
            if (changes == null && state.queue.isEmpty() && !state.hasRunnableConstruction()) break;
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
        int remaining = changes == null ? state.queued() : changes.size();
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
        return drain(level, state, state.queue, budget, deadlineNanos, BuildMode.PRESET);
    }

    private static int drainConstruction(ServerLevel level, State state, int budget, long deadline, BuildMode mode) {
        int applied = drain(level, state, budget, deadline);
        if (applied == budget || state.cities.isEmpty()) return applied;
        List<CityRecord> cities = new ArrayList<>(state.cities.values());
        int start = Math.floorMod(state.nextConstructionCity++, cities.size());
        for (int offset = 0; offset < cities.size() && applied < budget; offset++) {
            CityRecord rec = cities.get((start + offset) % cities.size());
            Stage stage = rec.stage();
            if (stage == null || (rec.plan == null && stage != Stage.CAMPFIRE
                    && !(rec.trial && (stage == Stage.PLATFORM || stage == Stage.FARM)))) continue;
            if (mode == BuildMode.TICK && !(rec.trial && stage == Stage.HOUSE)
                    && !rec.canAfford(rec.trial ? stage : rec.materialStage())) continue;
            ArrayDeque<Change> changes = rec.building.get(stage);
            int limit = mode == BuildMode.TICK ? Math.min(budget - applied, MAX_GROUNDWORK_PER_CITY_TICK) : budget - applied;
            if (stage == Stage.HOUSE && mode == BuildMode.TICK && !rec.splitHomes) {
                // 两条队列共用全城每刻预算，试玩住宅按实际地基分别付费。
                rec.splitHomes = true;
                var byHouse = new LinkedHashMap<Integer, ArrayDeque<Change>>();
                for (var change : changes) {
                    int house = rec.plan.placements().get(change.pos).structure();
                    byHouse.computeIfAbsent(house, ignored -> new ArrayDeque<>()).add(change);
                }
                if (byHouse.size() > 1) {
                    changes.clear();
                    int lane = 0;
                    for (var house : byHouse.values()) {
                        ((lane++ & 1) == 0 ? changes : rec.secondHome).addAll(house);
                    }
                }
            }
            int used = drain(level, state, changes, limit, deadline, mode);
            applied += used;
            if (stage == Stage.HOUSE && !rec.secondHome.isEmpty()) {
                if (used < limit && System.nanoTime() < deadline) {
                    applied += drain(level, state, rec.secondHome, limit - used, deadline, mode);
                }
                if (changes.isEmpty()) {
                    changes.addAll(rec.secondHome);
                    rec.secondHome.clear();
                }
            }
            if (changes.isEmpty()) {
                if (stage == Stage.HOUSE) rec.splitHomes = false;
                rec.building.remove(stage);
                rec.maintenance.remove(stage);
                if (!rec.trial || rec.plan != null || stage != Stage.FARM) {
                    rec.paidStages &= ~(1 << stage.ordinal());
                }
                state.dirty = true;
                state.growthDirty = true;
            }
            if (System.nanoTime() >= deadline) break;
        }
        return applied;
    }

    private static int drain(ServerLevel level, State state, ArrayDeque<Change> changes, int budget, long deadlineNanos,
                             BuildMode mode) {
        int applied = 0;
        int inspected = 0;
        // 一个都没铺成时（多半是周围区块还没上来）连续空转没意义，扫完这么多次就收手，下一 tick 再来。
        int maxInspected = Math.max(64, budget * 4);
        List<Change> deferred = null;
        Set<Long> occupiedColumns = null;
        Set<Long> requested = null;
        int requests = 0;
        boolean noObservers = mode == BuildMode.TICK && level.players().isEmpty();
        SimControl civicSim = mode == BuildMode.TICK ? SimHost.peek(level.getServer()) : null;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        while (applied < budget && !changes.isEmpty()) {
            // 预算过点就收手。已经落笔过一格立刻停；一格都没落笔时最多再扫 64 条
            //（这些格子多半是「世界本来就是这个样子」，确认一下就跳过，不写方块但一样费时间）。
            if (System.nanoTime() > deadlineNanos && (applied > 0 || inspected > 64)) {
                break;
            }
            if (inspected++ > maxInspected) {
                break;
            }
            Change change = changes.pollFirst();
            CityRecord rec = state.cities.get(change.cityId);
            // 新增：城没了或版本翻篇就作废（新布局里多半已经另有安排）。
            // 拆除：只要这座城的账本还在就照样执行 —— 早先这里是「版本不符就丢」，
            // 于是 tier 变化重规划时上一版排的拆除任务被静默吃掉，旧墙旧房永远留在原地。
            if (CityPlots.dropFromQueue(change.addition, rec != null, rec == null ? 0L : rec.version, change.version)) {
                continue;
            }
            if (change.addition) {
                Integer owner = state.owner.get(change.pos);
                if (owner != null && owner != rec.cityId) {
                    rec.overlapped++;
                    state.growthDirty = true;
                    continue;
                }
                if (!(change.state.getBlock() instanceof DoorBlock) && mode != BuildMode.PRESET
                        && change.stage != null && !rec.affords(rec.cost(change))) {
                    changes.addFirst(change);
                    break;
                }
                if (rec.trial && civicSim != null
                        && civicSim.civic().reserved(BlockPos.getX(change.pos), BlockPos.getZ(change.pos))) {
                    if (deferred == null) deferred = new ArrayList<>();
                    if (occupiedColumns == null) occupiedColumns = new HashSet<>();
                    occupiedColumns.add(columnKeyOf(BlockPos.getX(change.pos), BlockPos.getZ(change.pos)));
                    deferred.add(change);
                    continue;
                }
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
            int x = BlockPos.getX(change.pos);
            int z = BlockPos.getZ(change.pos);
            long column = columnKeyOf(x, z);
            if (change.addition && occupiedColumns != null && occupiedColumns.contains(column)) {
                deferred.add(change);
                continue;
            }
            CityLayout.FarmSlot field = change.stage == Stage.FARM ? rec.farmAt(x, z) : null;
            BlockPos source = field == null ? null : field.waterSource();
            int writeCx = x >> 4, writeCz = z >> 4;
            boolean awaitingWaterChunk = source != null
                    && level.getChunkSource().getChunkNow(source.getX() >> 4, source.getZ() >> 4) == null;
            if (awaitingWaterChunk || !chunkReady(level, writeCx, writeCz)) {
                // 水源与地块须同时就绪。分开等待会使先到的一侧在异步生成另一侧时卸载。
                if (rec != null && rec.trial && mode == BuildMode.TICK) {
                    if (source != null) requestChunk(level, source.getX() >> 4, source.getZ() >> 4, true);
                    requestChunk(level, writeCx, writeCz, true);
                    if (++rec.chunkWait % SimControl.TRIAL_DAY_TICKS == 0) {
                        LOGGER.warn("城 #{} 施工待载 {} 刻，阶段 {}，目标 {}，中心 {}，四邻 {}，水源 {}，待水 {}",
                                rec.cityId, rec.chunkWait, change.stage, BlockPos.of(change.pos),
                                level.getChunkSource().getChunkNow(writeCx, writeCz) != null,
                                chunkReady(level, writeCx, writeCz), source, awaitingWaterChunk);
                    }
                    changes.addFirst(change);
                    break;
                }
                if (awaitingWaterChunk) {
                    writeCx = source.getX() >> 4;
                    writeCz = source.getZ() >> 4;
                }
                    if (deferred == null) {
                        deferred = new ArrayList<>();
                    }
                    if (requested == null) {
                        requested = new HashSet<>(MAX_CHUNK_REQUESTS_PER_TICK * 2);
                    }
                    long chunkKey = ChunkPos.asLong(writeCx, writeCz);
                    if (requested.add(chunkKey)) {
                        if (requests < MAX_CHUNK_REQUESTS_PER_TICK) {
                            requests++;
                            requestChunk(level, writeCx, writeCz, rec != null && rec.trial);
                        } else {
                            // 本 tick 的预约名额用完：这一格先挂着，等下一 tick 再预约。
                            requested.remove(chunkKey);
                        }
                    }
                    // 只跳过这一格、继续往下扫：已经上线的区块这一 tick 照样得落笔，
                    // 否则队首永远是没上线的区块，整个城会一直停在原地（实测会变成「8000 tick 只铺 1.6 万格」）。
                    deferred.add(change);
                    if (mode == BuildMode.TICK && change.stage != Stage.PLATFORM) break;
                    continue;
            }
            if (rec != null) rec.chunkWait = 0;
            if (change.addition) {
                pos.set(x, BlockPos.getY(change.pos), z);
                if (source != null) {
                    var fluid = level.getFluidState(source);
                    if (!fluid.isSource() || !fluid.is(FluidTags.WATER)) continue;
                    if (rec.terrain == null) {
                        changes.addFirst(change);
                        break;
                    }
                    int ground = rec.terrain.groundY(x, z) - 1;
                    var soil = level.getBlockState(new BlockPos(x, ground, z));
                    boolean repairing = rec.original.containsKey(change.pos) && !rec.placed.containsKey(change.pos);
                    if (!repairing && !soil.is(BlockTags.DIRT) && !soil.is(Blocks.FARMLAND) && !soil.is(Blocks.DIRT_PATH)) continue;
                    if (change.state.is(Blocks.WHEAT) && !level.getBlockState(pos.below()).is(Blocks.FARMLAND)) continue;
                }
                BlockState actual = level.getBlockState(pos);
                if (field != null && field.index() < 0 && actual != change.state
                        && !rec.placed.containsKey(change.pos) && !actual.canBeReplaced() && !repairable(actual, change.state)) continue;
                if (change.state.getBlock() instanceof DoorBlock) {
                    DoorPlacement door = DoorPlacement.read(level, state, rec, pos, change);
                    if (door == null) continue;
                    if (door.complete()) {
                        door.record(state, rec);
                        continue;
                    }
                    if (door.obstructed(rec)) {
                        // 玩家改过门洞。保留巡检前的账本，等门洞重新腾出后再修。
                        if (rec.original.containsKey(change.pos)) {
                            rec.putPlaced(change.pos, change.state);
                            state.dirty = state.growthDirty = true;
                        } else {
                            if (deferred == null) deferred = new ArrayList<>();
                            deferred.add(change);
                        }
                        continue;
                    }
                    var cost = mode == BuildMode.PRESET || change.stage == null ? NO_COST : rec.cost(change);
                    if (cost != NO_COST && !rec.affords(cost)) {
                        changes.addFirst(change);
                        break;
                    }
                    if (!door.lower.canSurvive(level, door.pos)) {
                        if (deferred == null) deferred = new ArrayList<>();
                        deferred.add(change);
                        continue;
                    }
                    int writes = door.writes();
                    if (writes > budget - applied) {
                        changes.addFirst(change);
                        break;
                    }
                    boolean visible = mode == BuildMode.TICK && !(rec.trial && noObservers);
                    int house = visible && change.stage == Stage.HOUSE
                            ? rec.plan.placements().get(change.pos).structure() : -1;
                    if (visible && !ConstructionCrew.ready(level, rec.cityId, house, door.pos, door.lower)) {
                        changes.addFirst(change);
                        break;
                    }
                    if (!door.clear(level)) {
                        if (occupiedColumns == null) occupiedColumns = new HashSet<>();
                        if (deferred == null) deferred = new ArrayList<>();
                        occupiedColumns.add(column);
                        deferred.add(change);
                        continue;
                    }
                    boolean charged = cost.wood() > 0 || cost.stone() > 0;
                    if (charged && !rec.city.consumeConstructionResources(cost.wood(), cost.stone())) {
                        changes.addFirst(change);
                        break;
                    }
                    if (!installDoor(level, door.pos, door.lower, door.upper)) {
                        if (charged) {
                            rec.city.wood += cost.wood();
                            rec.city.stone += cost.stone();
                        }
                        noteFailure(state, door.pos, door.lower, true);
                        if (deferred == null) deferred = new ArrayList<>();
                        deferred.add(change);
                        continue;
                    }
                    if (charged) rec.recordPayment(change);
                    door.record(state, rec);
                    applied += writes;
                    if (visible) {
                        ConstructionCrew.placed(level, rec.cityId, house, door.pos, door.lower);
                        break;
                    }
                    continue;
                }
                if (actual == change.state) {
                    rec.putPlaced(change.pos, change.state);
                    rec.original.putIfAbsent(change.pos, actual);
                    state.owner.putIfAbsent(change.pos, change.cityId);
                    state.dirty = true;
                    state.growthDirty = true;
                    continue;
                }
                // 巡检后玩家补过或改造过，保留其方块。
                if (rec.original.containsKey(change.pos) && !rec.placed.containsKey(change.pos)
                        && !repairable(actual, change.state)) {
                    rec.putPlaced(change.pos, change.state);
                    state.dirty = true;
                    state.growthDirty = true;
                    continue;
                }
                var clearance = CityResidentClearance.plan(level, pos, change.state, change.groundwork);
                if (clearance == null) {
                    // 只缓建占人的这一列。该列仍按原顺序铺，别先盖上面的方块。
                    if (occupiedColumns == null) occupiedColumns = new HashSet<>();
                    if (deferred == null) deferred = new ArrayList<>();
                    occupiedColumns.add(column);
                    deferred.add(change);
                    continue;
                }
                boolean visible = mode == BuildMode.TICK && !change.groundwork && !(rec.trial && noObservers);
                int house = visible && change.stage == Stage.HOUSE
                        ? rec.plan.placements().get(change.pos).structure() : -1;
                if (visible && !ConstructionCrew.ready(level, rec.cityId, house, pos.immutable(), change.state)) {
                    changes.addFirst(change);
                    break;
                }
                Stage stage = change.stage;
                var bill = mode == BuildMode.PRESET || stage == null ? NO_COST : rec.cost(change);
                boolean first = bill.wood() > 0 || bill.stone() > 0;
                if (first && !rec.city.consumeConstructionResources(bill.wood(), bill.stone())) {
                    changes.addFirst(change);
                    break;
                }
                rememberPlantPartner(level, state, rec, pos, actual);
                if (!level.setBlock(pos, change.state, change.flags)) {
                    if (first) {
                        rec.city.wood += bill.wood();
                        rec.city.stone += bill.stone();
                    }
                    noteFailure(state, pos, change.state, true);
                    if (deferred == null) deferred = new ArrayList<>();
                    deferred.add(change);
                    continue;
                }
                clearance.afterPlacement();
                if (first) rec.recordPayment(change);
                rec.original.putIfAbsent(change.pos, actual);
                rec.putPlaced(change.pos, change.state);
                state.owner.put(change.pos, change.cityId);
                applied++;
                state.dirty = true;
                state.growthDirty = true;
                if (visible) {
                    ConstructionCrew.placed(level, rec.cityId, house, pos.immutable(), change.state);
                    break;
                }
            } else {
                pos.set(BlockPos.getX(change.pos), BlockPos.getY(change.pos), BlockPos.getZ(change.pos));
                Integer owner = state.owner.get(change.pos);
                if (owner != null && owner != change.cityId) {
                    if (rec != null && rec.retiring) {
                        rec.removePlaced(change.pos);
                        rec.original.remove(change.pos);
                        state.dirty = true;
                    }
                    continue;
                }
                BlockState actual = level.getBlockState(pos);
                BlockState placed = rec == null ? null : rec.placed.get(change.pos);
                boolean playerEdit = placed != null && !actual.isAir() && !actual.is(placed.getBlock());
                if (!playerEdit && actual != change.state) {
                    if (!level.setBlock(pos, change.state, change.flags)) {
                        noteFailure(state, pos, change.state, false);
                        if (rec != null && rec.retiring) {
                            changes.addFirst(change);
                            break;
                        }
                        continue;
                    }
                    applied++;
                    state.dirty = true;
                }
                if (rec != null) {
                    rec.removePlaced(change.pos);
                    rec.original.remove(change.pos);
                    if (rec.retiring) state.dirty = true;
                    state.growthDirty = true;
                }
                state.owner.remove(change.pos);
            }
        }
        if (deferred != null) {
            // 按原顺序塞回队首：下一 tick 先试它们，保证被跳过的方块不会饿死。
            for (int i = deferred.size() - 1; i >= 0; i--) {
                changes.addFirst(deferred.get(i));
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
    public static boolean ensureWriteArea(ServerLevel level, int chunkX, int chunkZ) {
        if (chunkReady(level, chunkX, chunkZ)) return true;
        requestChunk(level, chunkX, chunkZ);
        return false;
    }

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
        requestChunk(level, chunkX, chunkZ, physicalTrial(SimHost.peek(level.getServer())));
    }

    private static void requestChunk(ServerLevel level, int chunkX, int chunkZ, boolean trial) {
        ChunkPos chunkPos = new ChunkPos(chunkX, chunkZ);
        level.getChunkSource().addRegionTicket(trial ? TRIAL_BUILD_TICKET : BUILD_TICKET, chunkPos, 1, chunkPos);
    }


    private record DoorPlacement(BlockPos pos, BlockState lower, BlockState upper,
                                 BlockState oldLower, BlockState oldUpper) {
        static DoorPlacement read(ServerLevel level, State state, CityRecord rec, BlockPos at, Change change) {
            if (rec.plan == null) return null;
            BlockPos lowerPos = change.state.getValue(DoorBlock.HALF) == DoubleBlockHalf.LOWER
                    ? at.immutable() : at.below();
            BlockPos upperPos = lowerPos.above();
            long lowerKey = lowerPos.asLong();
            long upperKey = upperPos.asLong();
            BlockState lower = rec.plan.blocks().get(lowerKey);
            BlockState upper = rec.plan.blocks().get(upperKey);
            if (lower == null || upper == null || !upper.is(lower.getBlock())
                    || !(lower.getBlock() instanceof DoorBlock)
                    || lower.getValue(DoorBlock.HALF) != DoubleBlockHalf.LOWER
                    || upper.getValue(DoorBlock.HALF) != DoubleBlockHalf.UPPER
                    || state.owner.getOrDefault(lowerKey, rec.cityId) != rec.cityId
                    || state.owner.getOrDefault(upperKey, rec.cityId) != rec.cityId) return null;
            BlockState oldLower = level.getBlockState(lowerPos);
            BlockState oldUpper = level.getBlockState(upperPos);
            // 修一半时沿用现存半扇的开合和供电状态。
            BlockState existing = lower;
            if (doorMatches(oldLower, lower)) existing = oldLower;
            else if (doorMatches(oldUpper, upper)) existing = oldUpper;
            return new DoorPlacement(lowerPos, doorPower(lower, existing), doorPower(upper, existing), oldLower, oldUpper);
        }

        boolean complete() {
            return writes() == 0;
        }

        int writes() {
            return (oldLower == lower ? 0 : 1) + (oldUpper == upper ? 0 : 1);
        }

        boolean obstructed(CityRecord rec) {
            return !doorWritable(oldLower, lower, rec, pos.asLong())
                    || !doorWritable(oldUpper, upper, rec, pos.above().asLong());
        }

        boolean clear(ServerLevel level) {
            return (oldLower == lower || CityResidentClearance.plan(level, pos, lower, false) != null)
                    && (oldUpper == upper || CityResidentClearance.plan(level, pos.above(), upper, false) != null);
        }

        void record(State state, CityRecord rec) {
            recordHalf(state, rec, pos.asLong(), oldLower);
            recordHalf(state, rec, pos.above().asLong(), oldUpper);
            state.dirty = state.growthDirty = true;
        }

        private static void recordHalf(State state, CityRecord rec, long key, BlockState previous) {
            rec.original.putIfAbsent(key, previous);
            rec.putPlaced(key, rec.plan.blocks().get(key));
            state.owner.put(key, rec.cityId);
        }
    }

    private static boolean doorMatches(BlockState actual, BlockState wanted) {
        return actual.is(wanted.getBlock()) && actual.getValue(DoorBlock.HALF) == wanted.getValue(DoorBlock.HALF)
                && actual.getValue(DoorBlock.FACING) == wanted.getValue(DoorBlock.FACING)
                && actual.getValue(DoorBlock.HINGE) == wanted.getValue(DoorBlock.HINGE);
    }

    private static BlockState doorPower(BlockState door, BlockState source) {
        return door.setValue(DoorBlock.OPEN, source.getValue(DoorBlock.OPEN))
                .setValue(DoorBlock.POWERED, source.getValue(DoorBlock.POWERED));
    }

    private static boolean doorWritable(BlockState actual, BlockState wanted, CityRecord rec, long key) {
        BlockState previous = rec.placed.get(key);
        return doorMatches(actual, wanted) || actual.canBeReplaced()
                || previous != null && previous.getBlock() instanceof DoorBlock && doorMatches(actual, previous);
    }

    private static boolean installDoor(ServerLevel level, BlockPos pos, BlockState lower, BlockState upper) {
        BlockPos above = pos.above();
        BlockState oldLower = level.getBlockState(pos);
        BlockState oldUpper = level.getBlockState(above);
        if (!lower.canSurvive(level, pos) || level.isOutsideBuildHeight(above)) return false;
        // 两格到位前延迟形状与红石更新，避免原版把施工中的半扇当成残门。
        int flags = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
        if (oldLower != lower && !level.setBlock(pos, lower, flags)) return false;
        if (oldUpper != upper && !level.setBlock(above, upper, flags)) {
            if (oldLower != lower) level.setBlock(pos, oldLower, flags);
            return false;
        }
        level.updateNeighborsAt(pos, lower.getBlock());
        level.updateNeighborsAt(above, upper.getBlock());
        return true;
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
        rec.putPlaced(key, Blocks.AIR.defaultBlockState());
        state.owner.putIfAbsent(key, rec.cityId);
        state.dirty = true;
        state.growthDirty = true;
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
                rec.centerX = rec.terrain.centerX;
                rec.centerZ = rec.terrain.centerZ;
                rec.savedWood = snap.wood();
                rec.savedStone = snap.stone();
                rec.savedCollectionDay = snap.collectionDay();
                rec.paidStages = snap.paidStages();
                for (long anchor : snap.paidHomes()) rec.paidHomes.add(anchor);
                rec.housingModes = snap.housingModes();
                rec.settledPopulation = snap.settledPopulation();
                rec.farmSlots = FarmPlots.decode(snap.plots());
                for (var field : snap.fixedFarms()) rec.fixedFarms.put(field.index(), field);
                boolean hasPlaced = snap.placed().length == snap.positions().length;
                for (int i = 0; i < snap.positions().length; i++) {
                    long pos = snap.positions()[i];
                    BlockState original = CityBuildSavedData.stateById(snap.originals()[i]);
                    rec.original.put(pos, original);
                    int placed = hasPlaced ? snap.placed()[i] : Block.getId(Blocks.AIR.defaultBlockState());
                    if (placed >= 0) rec.placed.put(pos, CityBuildSavedData.stateById(placed));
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
                int[] placed = new int[positions.length];
                int i = 0;
                for (Map.Entry<Long, BlockState> entry : rec.original.entrySet()) {
                    positions[i] = entry.getKey();
                    originals[i] = Block.getId(entry.getValue());
                    BlockState built = rec.placed.get(entry.getKey());
                    placed[i] = built == null ? -1 : Block.getId(built);
                    i++;
                }
                data.put(new CityBuildSavedData.CitySnapshot(rec.cityId, rec.terrain.getOriginX(), rec.terrain.getOriginZ(),
                        rec.terrain.half, rec.terrain.copyHeights(), positions, originals, placed,
                        rec.city == null ? rec.savedWood : rec.city.wood,
                        rec.city == null ? rec.savedStone : rec.city.stone,
                        rec.city == null ? rec.savedCollectionDay : rec.city.lastConstructionCollectionDay,
                        rec.paidStages, rec.housingModes, rec.settledPopulation, FarmPlots.encode(rec.farmSlots),
                        rec.paidHomes.stream().mapToLong(Long::longValue).sorted().toArray(),
                        List.copyOf(rec.fixedFarms.values())));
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
        boolean loaded;
        boolean forcedActive;
        boolean dirty;
        int saveTimer;
        int replansThisTick;
        /** 重规划轮转游标：下一 tick 从它开始挑脏城（见 {@link #reconcile}）。 */
        int nextCityIndex;
        int nextConstructionCity;
        int nextInspection;
        int ticks;
        int lastApplied;
        int maxApplied;
        long lastTickNanos;
        long maxNanos;
        long slowest2;
        long slowest3;
        long maxReplanNanos;
        long totalApplied;
        final BuildGrowthSync<ServerPlayer> growth = new BuildGrowthSync<>();
        boolean growthDirty;
        int growthTimer;
        boolean growthPending;

        int queued() {
            int total = queue.size();
            for (CityRecord rec : cities.values()) total += rec.queued();
            return total;
        }

        boolean hasRunnableConstruction() {
            for (CityRecord rec : cities.values()) {
                Stage stage = rec.stage();
                if (stage != null && (rec.plan != null || stage == Stage.CAMPFIRE)) return true;
            }
            return false;
        }
    }

    private static final MaterialDemand NO_COST = new MaterialDemand(0, 0);
    private static final MaterialDemand EXTRA_HOME = new MaterialDemand(2, 1);

    private static final class CityRecord {
        final int cityId;
        final Map<Long, BlockState> placed = new HashMap<>();
        final Map<Long, BlockState> original = new HashMap<>();
        final EnumMap<Stage, ArrayDeque<Change>> building = new EnumMap<>(Stage.class);
        City city;
        int savedWood = -1;
        int savedStone = -1;
        long savedCollectionDay = Long.MIN_VALUE;
        int paidStages;
        MaterialDemand upgradeDemand = NO_COST;
        final Map<Integer, Long> foundations = new HashMap<>();
        final Set<Long> paidHomes = new HashSet<>();
        long firstHome;
        // 每档分别记录首次选中的住宅几何，后续重规划和读档仍走相同路径。
        int housingModes;
        int housingWaitTier;
        long housingWaitTick;
        boolean starterPrepared;
        CachedTerrain terrain;
        CityLayout.Plan plan;
        int centerX;
        int centerZ;
        boolean retiring;
        boolean trial;
        long fingerprint = Long.MIN_VALUE;
        long version;
        int overlapped;
        GrowthGeometry growth;
        long placementRevision;
        final ArrayDeque<Change> secondHome = new ArrayDeque<>();
        boolean splitHomes;
        List<long[]> homeStructures = List.of();
        long[] inspectable = new long[0];
        int cursor;
        int settledPopulation;
        List<CityLayout.FarmSlot> farmSlots = List.of();
        final Map<Integer, CityLayout.FarmSlot> fixedFarms = new LinkedHashMap<>();
        final List<Long> missing = new ArrayList<>();
        final Set<Stage> maintenance = java.util.EnumSet.noneOf(Stage.class);
        final Set<CityLayout.FarmSlot> rejectedFields = new HashSet<>();
        long rejectedDay = Long.MIN_VALUE;
        long nextReview;
        int chunkWait;

        int demandPopulation(City city) {
            return trial ? Math.max(city.population, settledPopulation) : city.population;
        }

        int woodCost(Stage stage) {
            return maintenance.contains(stage) ? Math.min(1, stage.woodCost) : stage.woodCost;
        }

        int stoneCost(Stage stage) {
            return maintenance.contains(stage) ? Math.min(1, stage.stoneCost) : stage.stoneCost;
        }

        CityRecord(int cityId) {
            this.cityId = cityId;
        }

        // 生长几何只统计坐标是否已放置，方块本身换材质不需要重数。
        void putPlaced(long pos, BlockState block) {
            if (placed.put(pos, block) == null) placementRevision++;
        }

        void removePlaced(long pos) {
            if (placed.remove(pos) != null) placementRevision++;
        }

        void attach(City city) {
            this.city = city;
            if (savedWood >= 0 && savedStone >= 0) {
                if (!city.hasSavedMaterials) {
                    city.wood = savedWood;
                    city.stone = savedStone;
                }
                city.lastConstructionCollectionDay = savedCollectionDay;
                savedWood = -1;
                savedStone = -1;
            }
        }

        boolean centerChanged(City city) {
            return terrain != null && (centerX != city.x || centerZ != city.z);
        }

        CityLayout.FarmSlot farmAt(int x, int z) {
            for (CityLayout.FarmSlot field : farmSlots) {
                if (field.contains(x, z)) return field;
            }
            return null;
        }

        Stage stage() {
            for (Stage stage : trial ? TRIAL_STAGES : STAGES) {
                if (building.containsKey(stage)) return stage;
            }
            return null;
        }

        Stage materialStage() {
            Stage stage = stage();
            if (trial && plan == null && (stage == null || stage == Stage.CAMPFIRE || stage == Stage.PLATFORM)) {
                return Stage.HOUSE;
            }
            // 先点营火，让大城的居民趁外围树木还在攒齐首批住宅材料。
            if (stage == Stage.PLATFORM && city != null && (trial || city.tier >= 3)
                    && building.containsKey(Stage.HOUSE)) {
                return Stage.HOUSE;
            }
            return stage;
        }

        String phase() {
            Stage stage = stage();
            return stage == null ? "COMPLETE" : stage.name();
        }

        int queued() {
            int count = secondHome.size();
            for (ArrayDeque<Change> stage : building.values()) count += stage.size();
            return count;
        }

        // 用宅地角点归属付款，施工编号在重规划后可能重新分配。旧档已付的整批住宅沿用原账单。
        void indexHomes() {
            if (!trial) return;
            foundations.clear();
            for (var house : plan.houses()) {
                long anchor = BlockPos.asLong(house.minX(), house.floorY(), house.minZ());
                var placement = plan.placements().get(anchor);
                if (placement == null || placement.stage() != Stage.HOUSE) continue;
                if (foundations.isEmpty()) firstHome = anchor;
                foundations.put(placement.structure(), anchor);
            }
            paidHomes.retainAll(foundations.values());
            if (paid(Stage.HOUSE)) {
                paidHomes.addAll(foundations.values());
                paidStages &= ~(1 << Stage.HOUSE.ordinal());
            }
        }

        private Long home(Change change) {
            if (!trial || change.stage != Stage.HOUSE || maintenance.contains(Stage.HOUSE)) return null;
            return foundations.get(plan.placements().get(change.pos).structure());
        }

        MaterialDemand cost(Change change) {
            Long anchor = home(change);
            if (anchor == null) return stageCost(change.stage);
            if (paidHomes.contains(anchor)) return NO_COST;
            return anchor == firstHome ? stageCost(Stage.HOUSE) : EXTRA_HOME;
        }

        private MaterialDemand stageCost(Stage stage) {
            return paid(stage) ? NO_COST : new MaterialDemand(woodCost(stage), stoneCost(stage));
        }

        MaterialDemand required(Stage stage) {
            if (trial && stage == Stage.HOUSE && plan != null) {
                var first = building.get(stage).peek();
                var price = first == null ? NO_COST : cost(first);
                if (price == NO_COST && !secondHome.isEmpty()) return cost(secondHome.peek());
                return price;
            }
            return stageCost(stage);
        }

        boolean affords(MaterialDemand price) {
            return city != null && (price == NO_COST || city.wood >= price.wood() && city.stone >= price.stone());
        }

        void recordPayment(Change change) {
            Long anchor = home(change);
            if (anchor != null) paidHomes.add(anchor);
            else paidStages |= 1 << change.stage.ordinal();
        }

        boolean paid(Stage stage) {
            return (paidStages & (1 << stage.ordinal())) != 0;
        }

        boolean generatedHomes(int tier) {
            return (housingModes & (1 << (tier - 1))) != 0;
        }

        boolean compactHomes(int tier) {
            return (housingModes & (1 << (tier + 3))) != 0;
        }

        boolean canAfford(Stage stage) {
            return city != null && (paid(stage) || (city.wood >= woodCost(stage) && city.stone >= stoneCost(stage)));
        }
    }

    private record Change(long pos, BlockState state, int flags, int cityId, long version, boolean addition,
                          Stage stage, boolean groundwork) {
        Change(long pos, BlockState state, int flags, int cityId, long version, boolean addition) {
            this(pos, state, flags, cityId, version, addition, null, true);
        }
    }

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
            ensureHalf(level, wantedHalf);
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
            int size = SandboxParams.get().size();
            SandboxHeightmap map = heightmap(level, size, seaLevel);
            return new CachedTerrain(level, map, centerX, centerZ, size, seaLevel, snap.half(), snap.heights().clone());
        }

        void ensureHalf(ServerLevel level, int wanted) {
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
        public boolean farmSoil(int x, int z) {
            return map == null || CityLayout.soilColor(map.colorAt(x, z));
        }

        @Override
        public HouseFinish houseFinish(int x, int z) {
            int dx = x - centerX, dz = z - centerZ;
            if (level == null || dx < -half || dx > half || dz < -half || dz > half) return HouseFinish.WARM;
            int top = heights[(dz + half) * (2 * half + 1) + dx + half] - 1;
            return HouseFinish.sample(level, x, top, z);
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
