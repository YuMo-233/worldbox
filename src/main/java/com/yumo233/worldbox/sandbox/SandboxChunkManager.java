package com.yumo233.worldbox.sandbox;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;

import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.server.ServerAboutToStartEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import com.yumo233.worldbox.Config;
import com.yumo233.worldbox.far.SandboxHeightmapSender;

/**
 * 沙盘的区块管理员：读配置、给棋盘边缘铺一圈石砖镶边、关服时收尾。
 *
 * <p><b>沙盘不做整块强制加载</b>（见 {@code docs/adr/0002-one-world-two-look.md}）：
 * 远景那张全局俯视图将来是 M4 用 AUI 从模拟数据画出来的，不依赖区块；只有相机进到近景
 * 附近的区块才由原版流式按需加载。所以这里不碰 {@code setChunkForced}，也不预热。</p>
 *
 * <p>镶边因此也只能「谁被加载就给谁画」：区块加载时登记，主线程 tick 里落笔
 * （{@link ChunkEvent.Load} 是在区块还没升到 FULL 时发的，在事件里直接改方块会死锁）。
 * 登记过的区块在同一 tick 里全部铺完 —— 镶边同时是把棋盘封死的墙，晚几个 tick 边缘的
 * 水/岩浆就可能顺着棋盘外流出去（见 {@code SandboxHygiene} 的说明）。</p>
 */
public final class SandboxChunkManager {
    private static final Logger LOGGER = LoggerFactory.getLogger("worldbox");
    /** 调试用系统属性名：临时压过配置文件的沙盘边长（平时不带）。 */
    private static final String SIZE_PROPERTY = "sandbox.size";

    /** 等主线程落笔的镶边区块（{@link ChunkPos#toLong()}）。 */
    private static final Set<Long> pendingRimChunks = new LinkedHashSet<>();
    /** 树方块变动过的列（打包成 x + z * COLUMN_SPREAD），主线程 tick 里统一转成区块重扫。 */
    private static final Set<Long> dirtyChunkColumns = new LinkedHashSet<>();
    private static final long COLUMN_SPREAD = 1L << 21;
    private static final long OFFSET = 1L << 20;
    /** 已经铺完的镶边区块数，铺完时打一行日志。 */
    private static int rimPlacedChunks;
    /** 排队时见到的沙盘层；按需加载下第一次有沙盘区块加载就是它。 */
    private static ServerLevel sandboxLevel;

    private SandboxChunkManager() {}

    // ---------------------------------------------------------------- 生命周期

    @SubscribeEvent
    public static void onServerAboutToStart(ServerAboutToStartEvent event) {
        SandboxParams.set(new SandboxParams(readConfiguredSize()));
        // 换世界了，上一份高度图作废（噪声随存档种子变）。
        SandboxHeightmapSender.invalidateCache();
        reset();
    }

    @SubscribeEvent
    public static void onServerStopping(ServerStoppingEvent event) {
        reset();
    }

    @SubscribeEvent
    public static void onLevelUnload(LevelEvent.Unload event) {
        if (event.getLevel() == sandboxLevel) {
            reset();
        }
    }

    /**
     * 沙盘层被整个换掉时（对局重建维度）由 {@link SandboxLevels} 调用。
     *
     * <p>手动 close 掉的层不会走 {@link LevelEvent.Unload}，不主动清就等于抱着一个已关闭的层，
     * 下一 tick 往它里面 setBlock 会触发区块加载，C2ME 那边存储线程已经随旧层关掉，
     * 只能抛 CancellationException（实测能把服务器打崩）。</p>
     */
    public static void onLevelReplaced() {
        reset();
    }

    private static void reset() {
        sandboxLevel = null;
        pendingRimChunks.clear();
        rimPlacedChunks = 0;
        SandboxTreeIndex.reset();
    }

    /** 读配置项 {@code sandbox.size}；读不到就退回默认值，别让世界起不来。 */
    public static int readConfiguredSize() {
        // 调试/门禁可以用 -Dsandbox.size=N 临时压过配置文件（runGameTestServer 抽查不同边长时用），
        // 平时不带这个参数，一切以 config/worldbox-common.toml 为准。
        String override = System.getProperty(SIZE_PROPERTY);
        if (override != null) {
            try {
                int size = SandboxParams.clamp(Integer.parseInt(override.trim()));
                LOGGER.info("[worldbox] 沙盘边长由系统属性 -D{}={} 指定，压过配置文件", SIZE_PROPERTY, size);
                return size;
            } catch (NumberFormatException e) {
                LOGGER.warn("[worldbox] -D{}={} 不是整数，忽略", SIZE_PROPERTY, override);
            }
        }
        try {
            return SandboxParams.clamp(Config.SANDBOX_SIZE.getAsInt());
        } catch (RuntimeException e) {
            LOGGER.warn("[worldbox] 读不到配置项 sandbox.size（{}），退回默认 {}", e.toString(), SandboxParams.DEFAULT_SIZE);
            return SandboxParams.DEFAULT_SIZE;
        }
    }

    // ---------------------------------------------------------------- 边界镶边

    @SubscribeEvent
    public static void onChunkLoad(ChunkEvent.Load event) {
        if (!(event.getLevel() instanceof ServerLevel level) || !SandboxDimension.isSandbox(level)) {
            return;
        }
        ChunkPos pos = event.getChunk().getPos();
        SandboxParams params = SandboxParams.get();
        if (!params.containsChunk(pos.x, pos.z)) {
            return;
        }
        sandboxLevel = level;
        // Item 332：所有棋盘内区块都登记扫真实树；边缘区块另外排镶边。
        SandboxTreeIndex.queueChunk(level, pos);
        if (!isEdgeChunk(params, pos.x, pos.z)) {
            return;
        }
        // 这个区块可能已经排过队了（集合自动去重），升到 FULL 后由 tick 落笔。
        pendingRimChunks.add(pos.toLong());
    }

    /** 记一个变脏的列（沙盘外直接丢）。 */
    private static void markColumnDirty(ServerLevel level, BlockPos pos) {
        SandboxParams params = SandboxParams.get();
        int cx = pos.getX() >> 4;
        int cz = pos.getZ() >> 4;
        if (!params.containsChunk(cx, cz)) {
            return;
        }
        dirtyChunkColumns.add(((long) pos.getX() + OFFSET) * COLUMN_SPREAD * COLUMN_SPREAD
                + ((long) pos.getZ() + OFFSET));
    }

    /**
     * 树方块被改（砍树 / 火焰烧掉 / 建造拆木构件）时让已索引的区块失效。
     *
     * <p>扫描只扫<b>树干列往上 ±2 格找树叶</b>，所以一棵树在不在取决于它自己和四个邻区块里的
     * 树叶，任一方块变动都可能让这一列多出或丢掉一棵树。这里先按列记「谁变脏了」，
     * 到主线程 tick 里统一转成区块重扫——方块改动落地后再扫，避免读到改到一半的状态。</p>
     */
    public static void markTreesDirty(ChunkPos pos) {
        if (sandboxLevel == null || pos == null) {
            return;
        }
        // 记区块的两个对角列就够：重扫粒度是区块，flush 时两侧都会转成同一批区块
        markColumnDirty(sandboxLevel, new BlockPos(pos.getMinBlockX(), sandboxLevel.getMinBuildHeight(),
                pos.getMinBlockZ()));
        markColumnDirty(sandboxLevel, new BlockPos(pos.getMaxBlockX(), sandboxLevel.getMinBuildHeight(),
                pos.getMaxBlockZ()));
    }

    /** 把攒下的脏列转成区块重扫（含四邻）。主线程 tick 里调。 */
    private static void flushDirtyColumns() {
        if (dirtyChunkColumns.isEmpty() || sandboxLevel == null) {
            return;
        }
        List<Long> columns = new ArrayList<>(dirtyChunkColumns);
        dirtyChunkColumns.clear();
        SandboxParams params = SandboxParams.get();
        for (long column : columns) {
            int x = (int) (column / (COLUMN_SPREAD * COLUMN_SPREAD) - OFFSET);
            int z = (int) (column % (COLUMN_SPREAD * COLUMN_SPREAD) - OFFSET);
            int cx = x >> 4;
            int cz = z >> 4;
            int[][] deltas = {{0, 0}, {1, 0}, {-1, 0}, {0, 1}, {0, -1}};
            for (int[] d : deltas) {
                if (params.containsChunk(cx + d[0], cz + d[1])) {
                    SandboxTreeIndex.queueChunk(sandboxLevel, new ChunkPos(cx + d[0], cz + d[1]));
                }
            }
        }
    }

    private static boolean isEdgeChunk(SandboxParams params, int chunkX, int chunkZ) {
        int last = params.chunksPerSide() - 1;
        return chunkX == 0 || chunkX == last || chunkZ == 0 || chunkZ == last;
    }

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        if (sandboxLevel == null) {
            return;
        }
        flushDirtyColumns();
        SandboxTreeIndex.processPending();
        if (pendingRimChunks.isEmpty()) {
            return;
        }
        // 整批处理：镶边不只是「好看」，它还是把棋盘封成盒子的墙 —— 边缘那一列里的水/岩浆
        // 会顺着棋盘外的空气流出去（贴边城市一施工就扰动它们），M3 的 city_border 门禁就会红。
        // 区块一升到 FULL 就得赶紧封，晚几个 tick 就可能已经漏了，所以这里不再按 4 个一批摊。
        int done = placePendingRim(Integer.MAX_VALUE);
        rimPlacedChunks += done;
        if (done > 0 && pendingRimChunks.isEmpty()) {
            LOGGER.info("[worldbox] 棋盘镶边铺完：{} 个区块", rimPlacedChunks);
        }
    }

    /**
     * 处理待铺的镶边区块。
     *
     * @param quota 这一轮最多铺几个区块
     * @return 这一轮实际铺了几个
     */
    public static int placePendingRim(int quota) {
        if (pendingRimChunks.isEmpty() || sandboxLevel == null || quota <= 0) {
            return 0;
        }
        // 手里这层已经不是服务器上那层了（被换掉/关掉了）：别再往里面塞方块，直接丢队列。
        MinecraftServer server = sandboxLevel.getServer();
        if (server == null || server.getLevel(SandboxDimension.KEY) != sandboxLevel) {
            reset();
            return 0;
        }
        // 先把队列整个摘出来再处理：getChunk 会同步加载区块，加载过程中 ChunkEvent.Load
        // 又往 pendingRimChunks 里塞新条目 —— 直接边遍历边改就是 ConcurrentModificationException。
        List<Long> batch = new ArrayList<>(pendingRimChunks);
        pendingRimChunks.clear();
        int done = 0;
        for (long packed : batch) {
            if (done >= quota) {
                // 这一轮的额度用完了，剩下的留到下一次。
                pendingRimChunks.add(packed);
                continue;
            }
            ChunkPos pos = new ChunkPos(ChunkPos.getX(packed), ChunkPos.getZ(packed));
            LevelChunk chunk = sandboxLevel.getChunk(pos.x, pos.z);
            if (chunk == null || chunk.getPersistedStatus() != net.minecraft.world.level.chunk.status.ChunkStatus.FULL) {
                // 还没生成完，留到下一次。
                pendingRimChunks.add(packed);
                continue;
            }
            placeBorder(chunk, pos);
            done++;
        }
        return done;
    }

    /** 把当前还排着队的镶边一次性铺完（测试和调试用，绕开每 tick 的额度）。 */
    public static int flushPendingRim() {
        int placed = 0;
        // 铺的过程中可能又有新区块被加载进来排队，多跑几轮；一趟铺不动就停，防止死循环。
        for (int round = 0; round < 8 && !pendingRimChunks.isEmpty(); round++) {
            int done = placePendingRim(Integer.MAX_VALUE);
            placed += done;
            if (done == 0) {
                break;
            }
        }
        rimPlacedChunks += placed;
        return placed;
    }

    /** 给一个边界区块画棋盘最外圈的 1 格高石砖镶边。 */
    private static void placeBorder(LevelChunk chunk, ChunkPos chunkPos) {
        SandboxParams params = SandboxParams.get();
        if (!params.containsChunk(chunkPos.x, chunkPos.z)) {
            return;
        }

        boolean west = chunkPos.x == 0;
        boolean east = chunkPos.x == params.chunksPerSide() - 1;
        boolean north = chunkPos.z == 0;
        boolean south = chunkPos.z == params.chunksPerSide() - 1;
        if (!west && !east && !north && !south) {
            return;
        }

        ServerLevel level = (ServerLevel) chunk.getLevel();
        int minX = chunkPos.getMinBlockX();
        int minZ = chunkPos.getMinBlockZ();
        for (int offset = 0; offset < SandboxParams.CHUNK_SIZE; offset++) {
            if (west) {
                placeBorderColumn(level, 0, minZ + offset);
            }
            if (east) {
                placeBorderColumn(level, params.size() - 1, minZ + offset);
            }
            if (north) {
                placeBorderColumn(level, minX + offset, 0);
            }
            if (south) {
                placeBorderColumn(level, minX + offset, params.size() - 1);
            }
        }
    }

    private static void placeBorderColumn(ServerLevel level, int x, int z) {
        int groundY = findGroundY(level, x, z);
        if (groundY < level.getMinBuildHeight()) {
            return;
        }
        // 立在地面上一格高（而不是替换地面），水下的列抬到水面 —— 上帝视角一眼能看出边界。
        int y = Math.max(groundY + 1, SandboxParams.SEA_LEVEL);
        // 光在顶上放一格砖挡不住流体：边界列里的水/岩浆（往上到海面，往下到棋盘底部）会把
        // 棋盘外的空气当出口，贴边城市一施工，边缘的海水/岩浆就顺着缝流到棋盘外，
        // M3 的 city_border 门禁（扫棋盘外有没有方块）就会红。所以整列从底到墙顶的
        // 非实心格（空气/水/岩浆）一并填成石砖，让棋盘是个封死的盒子。
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int y0 = level.getMinBuildHeight(); y0 <= y; y0++) {
            pos.set(x, y0, z);
            BlockState state = level.getBlockState(pos);
            if (state.isAir() || !state.getFluidState().isEmpty()) {
                level.setBlock(pos, Blocks.STONE_BRICKS.defaultBlockState(), 3);
            }
        }
        level.setBlock(new BlockPos(x, y, z), Blocks.STONE_BRICKS.defaultBlockState(), 3);
    }

    /** 从上往下找这一列第一块「实心地面」（跳过空气、水、树叶、原木）。 */
    private static int findGroundY(ServerLevel level, int x, int z) {
        int top = Math.min(level.getMaxBuildHeight() - 1, SandboxParams.SEA_LEVEL + 64);
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int y = top; y >= level.getMinBuildHeight(); y--) {
            pos.set(x, y, z);
            BlockState state = level.getBlockState(pos);
            if (state.isAir() || !state.getFluidState().isEmpty()) {
                continue;
            }
            if (state.is(BlockTags.LEAVES) || state.is(BlockTags.LOGS)) {
                continue;
            }
            // 镶边砖自己也是实心的：区块重新生成时这一列会被再镶一遍，
            // 不跳过就会把上一遍的砖当地面，边界一截截往上长（实测每跑一遍 +1~2 格）。
            if (state.is(Blocks.STONE_BRICKS)) {
                continue;
            }
            return y;
        }
        return level.getMinBuildHeight() - 1;
    }
}
