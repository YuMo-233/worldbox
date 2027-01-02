package com.yumo233.worldbox.god;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.slf4j.Logger;

import com.mojang.logging.LogUtils;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.build.CityBuilder;
import com.yumo233.worldbox.build.CityLayout;
import com.yumo233.worldbox.far.SandboxHeightmapSender;
import com.yumo233.worldbox.game.GameService;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sandbox.SandboxHeightmap;
import com.yumo233.worldbox.sandbox.SandboxParams;
import com.yumo233.worldbox.sandbox.TerrainPalette;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.SimHost;
import com.yumo233.worldbox.sim.SimView;

/**
 * 上帝工具「捏地形」的服务端执行器：规划 → 分帧落方块 → 重发高度图 → 记账进撤销栈。
 *
 * <p>工单 §2.1 的硬指标：</p>
 * <ul>
 *   <li>单次最多 {@value #MAX_BLOCKS_PER_CALL} 列，超了按 {@code build.tickBudgetMillis}
 *       的时间预算分帧；</li>
 *   <li>改完重发高度图（压缩在后台线程做、下个服务端 tick 发出，含所有沙盘玩家），并把城市建造器的地形缓存作废；</li>
 *   <li>撤销栈深 {@value #UNDO_DEPTH}，丢最旧的写日志。</li>
 * </ul>
 *
 * <p>方块一律 {@code level.setBlock(pos, state, 2)}（工单原文），地表材质按
 * {@link TerrainPalette} 的色号选，看起来和远处网格一致。</p>
 */
@EventBusSubscriber(modid = WorldBoxMod.MODID)
public final class SculptService {

    /** 一次指令最多改多少格方块（超过就分帧）。 */
    public static final int MAX_BLOCKS_PER_CALL = SculptPlan.MAX_BLOCKS_PER_CALL;
    /** 撤销栈深度。 */
    public static final int UNDO_DEPTH = SculptUndoStack.MAX_DEPTH;
    /** 抓方块时的 flag：2 = 只发通知给客户端，不触发邻块更新（工单指定）。 */
    private static final int SET_FLAGS = 2;

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final Map<MinecraftServer, State> STATES = new IdentityHashMap<>();

    static {
        // 高度图补丁：捏过的列覆盖生成器高度，/worldbox enter 和重发都读得到。
        installHeightmapOverride();
    }

    /**
     * 把高度图补丁链接回本服务。
     *
     * <p>注册是全局单例：谁把它换成别的实现（例如某些用例只测取图、换成一个恒 -1 的空回调），
     * 之后再没人接回来，雕塑改过的地形就在高度图上读不到。这里给一个可重复调用、幂等的入口，
     * 静态初始化与测试前置都走它。</p>
     */
    public static void installHeightmapOverride() {
        SandboxHeightmapSender.setColumnOverride(SculptService::overrideAt);
    }

    private SculptService() {}

    // ---------------------------------------------------------------- 对外 API

    /** 一次捏地形的回执，指令层照着回话。 */
    public record Submission(boolean ok, String message, SculptPlan.Result plan,
                             int appliedColumns, boolean finished, long resendSeq) {}

    /**
     * 捏一次地形。权限不够、沙盘没加载、范围内没列可改都返回 {@code ok=false}。
     */
    public static Submission submit(CommandSourceStack source, int centerX, int centerZ,
                                    int radius, SculptPlan.Mode mode, int amount) {
        if (!GodPermissions.allowed(source, GodActionKind.sculptKind(mode))) {
            return fail(GodPermissions.denyMessage(source, GodActionKind.sculptKind(mode)));
        }
        if (source == null) {
            return fail("指令来源丢了");
        }
        MinecraftServer server = source.getServer();
        ServerLevel sandbox = server.getLevel(SandboxDimension.KEY);
        if (sandbox == null) {
            return fail("沙盘维度没加载，动不了地形（服务端还没准备好，稍后重试）");
        }
        SimView sim = SimHost.get(server);
        if (sim == null) {
            return fail("模拟核心没起来，动不了地形（服务端还没准备好，稍后重试）");
        }
        int size = SandboxParams.get().size();
        if (centerX < 0 || centerZ < 0 || centerX >= size || centerZ >= size) {
            return fail(String.format(Locale.ROOT,
                    "圆心 (%d,%d) 不在沙盘 %d×%d 里，挪一下再捏", centerX, centerZ, size, size));
        }

        State state = state(server);
        if (!state.queue.isEmpty()) {
            return fail("上一次捏地形还剩 " + state.queue.size() + " 列，铺完再继续");
        }
        SandboxHeightmap map = SandboxHeightmapSender.map(sandbox);
        SculptPlan.Result plan = SculptPlan.plan(size, centerX, centerZ, radius, mode, amount,
                GodTools.minSurfaceY(), GodTools.maxSurfaceY(), map::topSolidAt, cityGuard(sim));
        if (plan.columns().isEmpty()) {
            return fail(String.format(Locale.ROOT,
                    "圆心 (%d,%d) 半径 %d 里全是有城的列或棋盘外，捏不了", centerX, centerZ, radius));
        }

        UndoEntry entry = new UndoEntry(plan, new ArrayList<>(plan.columns().size()));
        for (SculptPlan.Column column : plan.columns()) {
            Change change = new Change(column.x(), column.z(), column.oldTop(), column.newTop());
            entry.changes().add(change);
            state.queue.add(new Queued(change, false, entry));
        }
        state.lastPlan = plan;
        state.batchApplied = 0;
        DrainResult drained = drain(state, sandbox, true);
        if (drained.finished) {
            finishForward(server, sandbox, state, entry, plan);
            return new Submission(true, forwardMessage(plan, state.lastResendSeq),
                    plan, plan.columns().size(), true, state.lastResendSeq);
        }
        String text = String.format(Locale.ROOT,
                "地形排上队了：%s 圆心(%d,%d) 半径%d → 本 tick 改了 %d 列，还剩 %d 列，分帧继续",
                mode.id(), centerX, centerZ, radius, drained.columns, drained.remaining);
        LOGGER.info("[worldbox] sculpt queued: {}", text);
        return new Submission(true, text, plan, drained.columns, false, 0L);
    }

    /**
     * 撤销最近一次捏地形。没有记录时 {@code ok=false}。
     */
    public static Submission undo(CommandSourceStack source) {
        if (!GodPermissions.allowed(source, GodActionKind.SCULPT_UNDO)) {
            return fail(GodPermissions.denyMessage(source, GodActionKind.SCULPT_UNDO));
        }
        if (source == null) {
            return fail("指令来源丢了");
        }
        MinecraftServer server = source.getServer();
        ServerLevel sandbox = server.getLevel(SandboxDimension.KEY);
        if (sandbox == null) {
            return fail("沙盘维度没加载，动不了地形（服务端还没准备好，稍后重试）");
        }
        State state = state(server);
        if (!state.queue.isEmpty()) {
            return fail("上一次捏地形还在铺（还剩 " + state.queue.size() + " 列），等它铺完再撤销");
        }
        SculptPlan.Result popped = state.undo.pop();
        UndoEntry entry = popped == null ? null : state.entries.remove(popped);
        if (entry == null) {
            return fail("没有可以撤销的捏地形记录（栈深 " + state.undo.depth() + "/" + UNDO_DEPTH + "）");
        }
        for (Change change : entry.changes()) {
            state.queue.add(new Queued(change, true, entry));
        }
        DrainResult drained = drain(state, sandbox, true);
        if (drained.finished) {
            finishUndo(server, sandbox, state, entry);
            String text = String.format(Locale.ROOT,
                    "撤销完成：还原 %d 列，重发高度图 seq=%d（栈里还剩 %d 次）",
                    entry.plan().columns().size(), state.lastResendSeq, state.undo.depth());
            LOGGER.info("[worldbox] sculpt undo: {}", text);
            return new Submission(true, text, entry.plan(), entry.plan().columns().size(), true,
                    state.lastResendSeq);
        }
        String text = String.format(Locale.ROOT,
                "撤销排上队了：本 tick 还原 %d 列，还剩 %d 列，分帧继续",
                drained.columns, drained.remaining);
        LOGGER.info("[worldbox] sculpt undo queued: {}", text);
        return new Submission(true, text, entry.plan(), drained.columns, false, 0L);
    }

    /** 把排队的捏地形一次跑完（最多 {@code maxRounds} 轮），返回处理了多少列。测试用。 */
    public static int flush(MinecraftServer server, int maxRounds) {
        State state = STATES.get(server);
        if (state == null) {
            return 0;
        }
        ServerLevel sandbox = server.getLevel(SandboxDimension.KEY);
        if (sandbox == null) {
            return 0;
        }
        int columns = 0;
        for (int round = 0; round < maxRounds && !state.queue.isEmpty(); round++) {
            DrainResult result = drain(state, sandbox, false);
            columns += result.columns;
            if (result.finished && state.lastBatch != null) {
                if (state.lastBatch.undo()) {
                    finishUndo(server, sandbox, state, state.lastBatch.entry());
                } else {
                    finishForward(server, sandbox, state, state.lastBatch.entry(), state.lastBatch.plan());
                }
                state.lastBatch = null;
            }
        }
        return columns;
    }

    /** 当前这台服务器撤销栈里还有几次。 */
    public static int undoDepth(MinecraftServer server) {
        State state = STATES.get(server);
        return state == null ? 0 : state.undo.depth();
    }

    /** 最近一次捏地形的规划（没捏过返回 null）。 */
    public static SculptPlan.Result lastPlan(MinecraftServer server) {
        State state = STATES.get(server);
        return state == null ? null : state.lastPlan;
    }

    /** 最近一次重发高度图的序号（没重发过是 0）。 */
    public static long resendSeq(MinecraftServer server) {
        State state = STATES.get(server);
        return state == null ? 0L : state.lastResendSeq;
    }

    /**
     * 记一次「远景装饰层该刷了」。
     *
     * <p>灾害这类改动不走捏地形队列（队列一秒才排一次、送包还是异步的），但 {@link #resendSeq} 要跟捏地形
     * 共用一个序号：调用方改完地表，当场就该查到新序号，不能等队列按节拍排到下一轮。</p>
     *
     * <p>一场改动记一次，<b>不按列记</b>：一个矩形几百列会把序号顶飞，捏地形那条「精确 +1」的断言也会破。</p>
     */
    public static void noteFarViewRefresh(MinecraftServer server) {
        state(server).lastResendSeq++;
    }

    /** 最近一次重发出去的高度图（M5-7 断言中心列与真方块一致用）。 */
    public static SandboxHeightmap lastHeightmap(MinecraftServer server) {
        State state = STATES.get(server);
        return state == null ? null : state.lastMap;
    }

    /** 排队里还剩多少列。 */
    public static int pending(MinecraftServer server) {
        State state = STATES.get(server);
        return state == null ? 0 : state.queue.size();
    }

    /** 清掉一台服务器的全部捏地形状态（测试用；不还原方块）。 */
    public static void reset(MinecraftServer server) {
        STATES.remove(server);
        SandboxHeightmapSender.bumpOverlayVersion();
    }

    // ---------------------------------------------------------------- 事件

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        MinecraftServer server = event.getServer();
        ServerLevel sandbox = server.getLevel(SandboxDimension.KEY);
        if (sandbox != null) {
            // 先把后台压好的高度图发出去；重发不再在服务端主线程上压缩。
            SandboxHeightmapSender.flushResend(sandbox);
        }
        State state = STATES.get(server);
        if (state == null || state.queue.isEmpty() || sandbox == null) {
            return;
        }
        DrainResult result = drain(state, sandbox, true);
        if (result.finished && state.lastBatch != null) {
            if (state.lastBatch.undo()) {
                finishUndo(server, sandbox, state, state.lastBatch.entry());
            } else {
                finishForward(server, sandbox, state, state.lastBatch.entry(), state.lastBatch.plan());
            }
            state.lastBatch = null;
        }
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        STATES.remove(event.getServer());
    }

    // ---------------------------------------------------------------- 执行

    private record DrainResult(int columns, int remaining, boolean finished) {}

    /** 按时间预算落方块；返回本 tick 改了多少列、还剩多少列、是不是全干完了。 */
    private static DrainResult drain(State state, ServerLevel sandbox, boolean budgeted) {
        long deadline = budgeted
                ? System.nanoTime() + CityBuilder.tickBudgetMillis() * 1_000_000L
                : Long.MAX_VALUE;
        int blocksThisCall = 0;
        int columnsThisCall = 0;
        int seaLevel = SandboxParams.get().seaLevel();

        // 时间预算覆盖不了随后排队的光照与客户端重建，另限每批方块数。整列提交以便撤销。
        int limit = budgeted ? 512 : MAX_BLOCKS_PER_CALL;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        while (!state.queue.isEmpty() && blocksThisCall < limit) {
            if (budgeted && columnsThisCall > 0 && System.nanoTime() > deadline) {
                return new DrainResult(columnsThisCall, state.queue.size(), state.queue.isEmpty());
            }
            Queued queued = state.queue.peek();
            Change change = queued.change();
            int count = Math.abs(change.newTop - change.oldTop);
            if (budgeted && blocksThisCall > 0 && blocksThisCall + count > limit) break;
            // 必须在读撤销快照之前检查，否则 getBlockState 本身就会同步拉区块。
            if (budgeted && count > 0 && !CityBuilder.ensureWriteArea(sandbox, change.x >> 4, change.z >> 4)) break;
            boolean changed = false;
            if (!queued.undo()) {
                // 正着改：升就往上填，降就把上面挖掉（挖掉的方块状态存下来给撤销还原）。
                if (change.newTop > change.oldTop) {
                    BlockState material = surfaceState(change.x, change.z, change.newTop, seaLevel);
                    BlockState[] removed = new BlockState[change.newTop - change.oldTop];
                    // 先把整列原方块读下来再动手：flag=2 会触发邻接更新，边读边写的话
                    // 上面那格的小草可能在轮到它之前就被支撑更新弹掉了，撤销就还原不回来。
                    for (int y = change.oldTop + 1; y <= change.newTop; y++) {
                        removed[y - change.oldTop - 1] = sandbox.getBlockState(pos.set(change.x, y, change.z));
                    }
                    for (int y = change.oldTop + 1; y <= change.newTop; y++) {
                        changed |= set(sandbox, pos, change.x, y, change.z, material);
                        blocksThisCall++;
                    }
                    change.removed = removed;
                } else if (change.newTop < change.oldTop) {
                    BlockState[] removed = new BlockState[change.oldTop - change.newTop];
                    for (int y = change.newTop + 1; y <= change.oldTop; y++) {
                        removed[y - change.newTop - 1] = sandbox.getBlockState(pos.set(change.x, y, change.z));
                    }
                    for (int y = change.newTop + 1; y <= change.oldTop; y++) {
                        changed |= set(sandbox, pos, change.x, y, change.z, Blocks.AIR.defaultBlockState());
                        blocksThisCall++;
                    }
                    change.removed = removed;
                }
            } else {
                // 撤销：升过的清掉，降过的把当时挖掉的状态放回去。
                if (change.newTop > change.oldTop) {
                    BlockState[] removed = change.removed;
                    for (int y = change.oldTop + 1; y <= change.newTop; y++) {
                        BlockState restore = removed == null ? null : removed[y - change.oldTop - 1];
                        changed |= set(sandbox, pos, change.x, y, change.z,
                                restore == null ? Blocks.AIR.defaultBlockState() : restore);
                        blocksThisCall++;
                    }
                } else if (change.newTop < change.oldTop) {
                    BlockState[] removed = change.removed;
                    for (int y = change.newTop + 1; y <= change.oldTop; y++) {
                        BlockState restore = removed == null ? null : removed[y - change.newTop - 1];
                        if (restore == null) {
                            restore = surfaceState(change.x, change.z, change.oldTop, seaLevel);
                        }
                        changed |= set(sandbox, pos, change.x, y, change.z, restore);
                        blocksThisCall++;
                    }
                }
            }
            if (changed) {
                int actualTop = topSolidBelow(sandbox, change.x, change.z, Math.max(change.oldTop, change.newTop));
                putOverride(state, change.x, change.z, actualTop);
                SimHost.refreshTerrainColumn(sandbox, change.x, change.z, actualTop);
            }
            state.queue.poll();
            columnsThisCall++;
            state.batchApplied++;
            state.lastBatch = queued;
        }
        return new DrainResult(columnsThisCall, state.queue.size(), state.queue.isEmpty());
    }

    /** 正着捏完：压撤销栈、作废城市地形缓存、重发高度图。 */
    private static void finishForward(MinecraftServer server, ServerLevel sandbox, State state,
                                      UndoEntry entry, SculptPlan.Result plan) {
        SculptPlan.Result dropped = state.undo.push(plan);
        state.entries.put(plan, entry);
        if (dropped != null) {
            state.entries.remove(dropped);
            LOGGER.info("[worldbox] 撤销栈满 {} 次，丢掉最旧的一次：{}", UNDO_DEPTH,
                    String.format(Locale.ROOT, "%s@%d,%d r=%d",
                            dropped.mode().id(), dropped.centerX(), dropped.centerZ(), dropped.radius()));
        }
        resend(server, sandbox, state, plan, false);
    }

    /** 撤销完：作废城市地形缓存、重发高度图。 */
    private static void finishUndo(MinecraftServer server, ServerLevel sandbox, State state,
                                   UndoEntry entry) {
        resend(server, sandbox, state, entry.plan(), true);
    }

    private static void resend(MinecraftServer server, ServerLevel sandbox, State state,
                               SculptPlan.Result plan, boolean afterUndo) {
        CityBuilder.invalidateTerrain(server);
        SandboxHeightmapSender.bumpOverlayVersion();
        SandboxHeightmap map = SandboxHeightmapSender.map(sandbox);
        state.lastMap = map;
        state.lastResendSeq++;
        // 压缩交给后台线程、下个服务端 tick 再发：1024 的图一遍 Deflater 要几百毫秒，
        // 一次指令改几百列时重发会在同一个 tick 里堆成看门狗阈值（见 requestResend 的注释）。
        SandboxHeightmapSender.requestResend(sandbox);
        String action = afterUndo ? "撤销后重发高度图" : "重发高度图";
        String text = String.format(Locale.ROOT,
                "%s seq=%d（%s@%d,%d r=%d cols=%d clamped=%d skipped=%d），压缩交后台、下个 tick 发出",
                action, state.lastResendSeq, plan.mode().id(), plan.centerX(), plan.centerZ(),
                plan.radius(), plan.columns().size(), plan.clamped(), plan.skipped());
        LOGGER.info("[worldbox] {}", text);
    }

    /**
     * 灾害改了地形之后，把这一列的高度图补丁登记上（免得远处网格又把原始高度画回去）。
     */
    public static void recordColumnOverride(MinecraftServer server, int x, int z, int top) {
        putOverride(state(server), x, z, top);
    }

    private static boolean set(ServerLevel sandbox, BlockPos.MutableBlockPos pos,
                            int x, int y, int z, BlockState state) {
        pos.set(x, y, z);
        if (sandbox.getBlockState(pos) == state) return false;
        if (sandbox.setBlock(pos, state, SET_FLAGS)) return true;
        WorldBoxMod.LOGGER.debug("[worldbox] sculpt setBlock 没生效：{},{},{}", x, y, z);
        return false;
    }

    /** 从已改写段找实际地面，忽略上方未参与地形改写的屋顶和树冠。 */
    static int topSolidBelow(ServerLevel sandbox, int x, int z, int from) {
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int y = from; y >= GodTools.minSurfaceY() - 8; y--) {
            BlockState state = sandbox.getBlockState(pos.set(x, y, z));
            if (!state.isAir() && !state.liquid() && !state.canBeReplaced()) {
                return y;
            }
        }
        return -1;
    }

    /** 地表材质：按高度图色号挑，和远处网格一个颜色口径。 */
    private static BlockState surfaceState(int x, int z, int top, int seaLevel) {
        int color = TerrainPalette.colorIndex(top + 1, seaLevel, TerrainPalette.patchNoise(x, z));
        return switch (color) {
            case TerrainPalette.SAND -> Blocks.SAND.defaultBlockState();
            case TerrainPalette.GRASS, TerrainPalette.FOREST -> Blocks.GRASS_BLOCK.defaultBlockState();
            case TerrainPalette.ROCK -> Blocks.STONE.defaultBlockState();
            case TerrainPalette.SNOW -> Blocks.SNOW_BLOCK.defaultBlockState();
            default -> Blocks.SAND.defaultBlockState();
        };
    }

    /**
     * 「有城的列」判定：城的建筑足迹（{@link CityLayout#wallRadius} 再加 2 格余量）一律不动，
     * 免得把房子埋了或悬空。
     */
    private static SculptPlan.Forbidden cityGuard(SimView sim) {
        List<int[]> boxes = new ArrayList<>();
        for (City city : sim.cities()) {
            int radius = CityLayout.wallRadius(city.tier) + 2;
            boxes.add(new int[]{city.x - radius, city.x + radius, city.z - radius, city.z + radius});
        }
        return (x, z) -> {
            for (int[] box : boxes) {
                if (x >= box[0] && x <= box[1] && z >= box[2] && z <= box[3]) {
                    return true;
                }
            }
            return false;
        };
    }

    private static long columnKey(int x, int z) {
        return ((long) x << 32) ^ (z & 0xFFFFFFFFL);
    }

    /** 稠密覆盖表里「这一列没打过补丁」的记号：真实高度不可能取到这个值。 */
    private static final int NO_OVERRIDE = Integer.MIN_VALUE;

    /**
     * 登记一列的高度图补丁：Map 与稠密表双写。
     *
     * <p>装饰层每列都要查一次覆盖，一次捏地形能在同一个 tick 里改几百列、叠出几十万条记录，
     * HashMap 越查越慢（1024 档实测把每格处理从 ~64 ms 拖到 150 ms 以上）。稠密表按
     * {@code x * size + z} 直取，O(1)；Map 保留兜底：棋盘尺寸换了、或稠密表还没建起来的场合
     * 走 Map。建表时把 Map 里已有的记录全量灌进稠密表，保证稠密表是 Map 的超集——
     * 之后写入都双写，查稠密表说「没有」就是真没有。</p>
     */
    private static void putOverride(State state, int x, int z, int top) {
        state.overrides.put(columnKey(x, z), top);
        int size = SandboxParams.get().size();
        int[] dense = state.denseOverrides;
        if (dense == null || dense.length != size * size) {
            dense = new int[size * size];
            java.util.Arrays.fill(dense, NO_OVERRIDE);
            for (Map.Entry<Long, Integer> e : state.overrides.entrySet()) {
                long key = e.getKey();
                int dx = (int) (key >> 32);
                int dz = (int) (key & 0xFFFFFFFFL);
                if (dx >= 0 && dz >= 0 && dx < size && dz < size) {
                    dense[dx * size + dz] = e.getValue();
                }
            }
            state.denseOverrides = dense;
        }
        if (x >= 0 && z >= 0 && x < size && z < size) {
            dense[x * size + z] = top;
        }
    }

    private static int overrideAt(ServerLevel level, int x, int z) {
        if (level == null || GameService.preparingReplacement(level.getServer())) return -1;
        State state = STATES.get(level.getServer());
        if (state == null) {
            return -1;
        }
        int size = SandboxParams.get().size();
        int[] dense = state.denseOverrides;
        if (dense != null && dense.length == size * size
                && x >= 0 && z >= 0 && x < size && z < size) {
            int top = dense[x * size + z];
            return top == NO_OVERRIDE ? -1 : top;
        }
        Integer top = state.overrides.get(columnKey(x, z));
        return top == null ? -1 : top;
    }

    private static String forwardMessage(SculptPlan.Result plan, long seq) {
        return String.format(Locale.ROOT,
                "地形捏好了：%s 圆心(%d,%d) 半径%d → 改了 %d 列（夹紧 %d，跳过 %d），重发高度图 seq=%d",
                plan.mode().id(), plan.centerX(), plan.centerZ(), plan.radius(),
                plan.columns().size(), plan.clamped(), plan.skipped(), seq);
    }

    private static Submission fail(String message) {
        return new Submission(false, message, null, 0, false, 0L);
    }

    private static State state(MinecraftServer server) {
        return STATES.computeIfAbsent(server, s -> new State());
    }

    // ---------------------------------------------------------------- 内部结构

    private static final class State {
        final SculptUndoStack undo = new SculptUndoStack();
        /** 规划对象 -> 撤销所需的逐列明细（SculptUndoStack 只存纯规划，明细按身份查）。 */
        final Map<SculptPlan.Result, UndoEntry> entries = new IdentityHashMap<>();
        final ArrayDeque<Queued> queue = new ArrayDeque<>();
        final Map<Long, Integer> overrides = new HashMap<>();
        /** overrides 的稠密加速表：{@code x * size + z} -> 高度，没登记是 {@link SculptService#NO_OVERRIDE}。见 {@link SculptService#putOverride}。 */
        int[] denseOverrides;
        SculptPlan.Result lastPlan;
        SandboxHeightmap lastMap;
        long lastResendSeq;
        int batchApplied;
        Queued lastBatch;
    }

    private record UndoEntry(SculptPlan.Result plan, List<Change> changes) {}

    private record Queued(Change change, boolean undo, UndoEntry entry) {
        SculptPlan.Result plan() {
            return this.entry.plan();
        }
    }

    private static final class Change {
        final int x;
        final int z;
        final int oldTop;
        final int newTop;
        /** 往下挖时保存的原始方块（从上到下：y = newTop+1 .. oldTop），撤销时原样放回。 */
        BlockState[] removed;

        Change(int x, int z, int oldTop, int newTop) {
            this.x = x;
            this.z = z;
            this.oldTop = oldTop;
            this.newTop = newTop;
        }
    }
}
