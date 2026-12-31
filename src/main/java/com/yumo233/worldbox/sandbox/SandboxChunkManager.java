package com.yumo233.worldbox.sandbox;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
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
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.level.ExplosionEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.server.ServerAboutToStartEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import com.yumo233.worldbox.Config;
import com.yumo233.worldbox.build.CityBuilder;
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
    /** 树方块变动过的区块（{@link ChunkPos#toLong()}），主线程 tick 里连同四邻排队重扫。 */
    private static final Set<Long> dirtyTreeChunks = new LinkedHashSet<>();
    /** 爆炸前抓到的方块快照（pos -> 旧状态），下一 tick 主线程里对账入账。 */
    private static final Map<Long, BlockState> pendingExplosionBefore = new LinkedHashMap<>();
    /** 单 tick 最多对账多少格（超量保护：TNT 乱炸也不会把一帧吃满）。 */
    private static final int MAX_EXPLOSION_LEDGER_PER_TICK = 4096;
    /** 已经铺完的镶边区块数，铺完时打一行日志。 */
    private static int rimPlacedChunks;
    /** 周期修补镶边列：每 tick 最多补多少列（墙里渗进来的流体/空气重新填成石砖）。 */
    private static final int BORDER_REPAIR_COLUMNS_PER_TICK = 16;
    /** 周期修补镶边列的游标。 */
    private static int borderRepairCursor;
    /** 累计修补的镶边格数。 */
    private static long borderRepairedTotal;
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
        SandboxHeightmapSender.invalidateCache();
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
        pendingExplosionBefore.clear();
        dirtyTreeChunks.clear();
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
        SandboxTreeIndex.queueChunk(level, pos, true);
        if (!isEdgeChunk(params, pos.x, pos.z)) {
            return;
        }
        // 这个区块可能已经排过队了（集合自动去重），升到 FULL 后由 tick 落笔。
        pendingRimChunks.add(pos.toLong());
    }

    @SubscribeEvent
    public static void onChunkUnload(ChunkEvent.Unload event) {
        // 下次加载会重新登记。不要为补墙反复检查已离开视距的区块。
        if (event.getLevel() == sandboxLevel) pendingRimChunks.remove(event.getChunk().getPos().toLong());
    }

    /**
     * 玩家或实体拆掉木头/树叶时，让所在区块马上重扫：不重扫的话客户端会一直画着已经没了的树。
     *
     * <p>只登记区块，真正的重扫留给主线程 tick —— 这个事件发在方块真正消失之前，
     * 此刻扫到的还是旧样子。</p>
     */
    @SubscribeEvent
    public static void onBlockBreak(BlockEvent.BreakEvent event) {
        if (!(event.getLevel() instanceof ServerLevel serverLevel) || !SandboxDimension.isSandbox(serverLevel)) {
            return;
        }
        BlockState state = event.getState();
        if (!state.is(BlockTags.LOGS) && !state.is(BlockTags.LEAVES)) {
            return;
        }
        BlockPos pos = event.getPos();
        markTreesDirty(new ChunkPos(pos.getX() >> 4, pos.getZ() >> 4));
    }

    /**
     * 树方块被改（砍树 / 火焰烧掉 / 建造拆木构件）时让该区块的树索引失效。
     *
     * <p>只登记区块，重扫留给主线程 tick：事件里方块可能还没落定，那时扫到的还是旧样子。</p>
     */
    public static void markTreesDirty(ChunkPos pos) {
        if (pos == null) {
            return;
        }
        dirtyTreeChunks.add(pos.toLong());
    }

    /**
     * TNT 等爆炸在沙盘里的处理（Item 434）：
     *
     * <ol>
     *   <li>棋盘镶边是封死棋盘的墙，爆炸一律不许动 —— 从受影响列表里剔掉，并把所在边区块排回重铺（双保险）；</li>
     *   <li>其余会被炸到的格子先记下爆炸前状态，下一 tick 对账：真被炸掉的格子进
     *       {@link CityBuilder} 账本（城里的格子排回重建，城外的地形记进外部账本、清理时还原）。</li>
     * </ol>
     */
    @SubscribeEvent
    public static void onExplosionDetonate(ExplosionEvent.Detonate event) {
        if (!(event.getLevel() instanceof ServerLevel level) || !SandboxDimension.isSandbox(level)) {
            return;
        }
        List<BlockPos> affected = event.getAffectedBlocks();
        if (affected.isEmpty()) {
            return;
        }
        sandboxLevel = level;
        SandboxParams params = SandboxParams.get();
        int size = params.size();
        List<BlockPos> kept = new ArrayList<>(affected.size());
        for (BlockPos pos : affected) {
            int x = pos.getX();
            int z = pos.getZ();
            if (x == 0 || x == size - 1 || z == 0 || z == size - 1) {
                // 镶边：拦下来，所在边区块排回重铺，炸不穿。
                ChunkPos chunkPos = new ChunkPos(x >> 4, z >> 4);
                if (params.containsChunk(chunkPos.x, chunkPos.z)) {
                    pendingRimChunks.add(chunkPos.toLong());
                }
                continue;
            }
            if (x < 0 || x >= size || z < 0 || z >= size) {
                continue;
            }
            BlockState before = level.getBlockState(pos);
            if (before.isAir()) {
                continue;
            }
            if (before.is(BlockTags.LOGS) || before.is(BlockTags.LEAVES)) {
                markTreesDirty(new ChunkPos(x >> 4, z >> 4));
            }
            pendingExplosionBefore.putIfAbsent(pos.asLong(), before);
            kept.add(pos);
        }
        affected.clear();
        affected.addAll(kept);
    }

    /** 爆炸快照对账：每 tick 限量处理，剩下的留到下一 tick（超量保护）。 */
    private static void flushExplosionLedger(ServerLevel level) {
        if (pendingExplosionBefore.isEmpty()) {
            return;
        }
        Map<Long, BlockState> batch = new LinkedHashMap<>();
        Iterator<Map.Entry<Long, BlockState>> it = pendingExplosionBefore.entrySet().iterator();
        while (it.hasNext() && batch.size() < MAX_EXPLOSION_LEDGER_PER_TICK) {
            Map.Entry<Long, BlockState> entry = it.next();
            batch.put(entry.getKey(), entry.getValue());
            it.remove();
        }
        CityBuilder.recordExplosionChanges(level, batch);
    }

    /** 把攒下的脏区块连同四邻排进重扫队列。主线程 tick 里调。 */
    private static void flushDirtyTreeChunks() {
        if (dirtyTreeChunks.isEmpty() || sandboxLevel == null) {
            return;
        }
        List<Long> chunks = new ArrayList<>(dirtyTreeChunks);
        dirtyTreeChunks.clear();
        SandboxParams params = SandboxParams.get();
        // 树干列往上 ±2 格找树叶，树叶可以长在邻区块里（x/z 各搜 ±2，对角也算）：
        // 只扫自己那一块会漏掉跨界的树，只排上下左右会漏掉对角那一批。
        // 只排已加载的区块：未加载的邻区块不该为了刷新一次树表被 getChunk 硬拉进内存。
        int[][] deltas = {
                {0, 0},
                {-1, -1}, {0, -1}, {1, -1},
                {-1, 0}, {1, 0},
                {-1, 1}, {0, 1}, {1, 1}};
        for (long packed : chunks) {
            int cx = ChunkPos.getX(packed);
            int cz = ChunkPos.getZ(packed);
            for (int[] d : deltas) {
                if (!params.containsChunk(cx + d[0], cz + d[1])) {
                    continue;
                }
                if (!sandboxLevel.hasChunk(cx + d[0], cz + d[1])) {
                    continue;
                }
                SandboxTreeIndex.queueChunk(sandboxLevel, new ChunkPos(cx + d[0], cz + d[1]));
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
        flushExplosionLedger(sandboxLevel);
        flushDirtyTreeChunks();
        SandboxTreeIndex.processPending();
        // 周期修补棋盘边缘（Item 434）：爆炸拦下的只有那一轮，之后岩浆/水还能从侧面渗进边列，
        // 每个 tick 顺游标补一小段，整圈扫完再从头来。
        repairBorderStep(sandboxLevel);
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
        // 补墙引起的方块更新可能登记新任务，先摘下这一批。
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
            LevelChunk chunk = sandboxLevel.getChunkSource().getChunkNow(pos.x, pos.z);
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
        for (int y0 = level.getMinBuildHeight(); y0 < y; y0++) {
            pos.set(x, y0, z);
            BlockState state = level.getBlockState(pos);
            if (state.isAir() || !state.getFluidState().isEmpty()) {
                level.setBlock(pos, Blocks.STONE_BRICKS.defaultBlockState(), 3);
            }
        }
        pos.set(x, y, z);
        if (!level.getBlockState(pos).is(Blocks.STONE_BRICKS)) {
            level.setBlock(pos, Blocks.STONE_BRICKS.defaultBlockState(), 3);
        }
    }

    /** 周期修补一小段棋盘边缘列（Item 434）：爆炸/施工只会拦下本轮，之后岩浆/水从侧面渗进
     *  镶边列没人管。每 tick 顺游标走一小段，把边列里的空气/流体重新填成石砖，一圈扫完从头再来。
     *  用 {@link #repairBorderColumn}：与铺边同一套高度口径，从上往下跳过石砖，重复调用不会把墙往上堆，幂等。 */
    public static int repairBorderStep(ServerLevel level) {
        SandboxParams params = SandboxParams.get();
        int size = params.size();
        int total = borderColumnCount(size);
        if (total <= 0) {
            return 0;
        }
        int repaired = 0;
        for (int i = 0; i < BORDER_REPAIR_COLUMNS_PER_TICK; i++) {
            if (borderRepairCursor >= total) {
                borderRepairCursor = 0;
            }
            int[] column = borderColumn(size, borderRepairCursor);
            borderRepairCursor++;
            // 没加载的边区块不动：getBlockState 会把按需加载的区块硬拉进内存，白占内存。
            if (level.getChunkSource().getChunkNow(column[0] >> 4, column[1] >> 4) == null) {
                continue;
            }
            repaired += repairBorderColumn(level, column[0], column[1]);
        }
        borderRepairedTotal += repaired;
        return repaired;
    }

    /** 棋盘四边一共多少列（每边 size 列，四个角各算一次，数量与铺边时一致）。 */
    static int borderColumnCount(int size) {
        return 4 * size;
    }

    /** 第 {@code index} 列是哪条边哪一格：先西/东两条竖边，再南/北两条横边。 */
    static int[] borderColumn(int size, int index) {
        if (index < size) {
            return new int[] { 0, index };
        }
        index -= size;
        if (index < size) {
            return new int[] { size - 1, index };
        }
        index -= size;
        if (index < size) {
            return new int[] { index, 0 };
        }
        return new int[] { index, size - 1 };
    }

    /**
     * 把一列镶边重新封死：从下往上，空气/流体一律填成石砖（实心方块保留），并保证墙顶那一格是石砖。
     * 和铺边用的 {@link #placeBorderColumn} 同一套高度口径，重复调用不会把墙往上堆，幂等。
     *
     * @return 本列实际填掉的格数
     */
    static int repairBorderColumn(ServerLevel level, int x, int z) {
        // 从上往下找这一列最高的石砖：那是墙顶。墙里被炸出的空/流体要填到墙顶为止，
        // 不能按 findGroundY 重算的铺边高度填 —— 那会填到墙的底部，留个洞在上面。
        // 墙顶那一格砖本身也可能被炸掉，那就退而用这一列最高的流体顶，把它也填掉。
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        int top = -1;
        int fluidTop = -1;
        int y = Math.min(level.getMaxBuildHeight() - 1, SandboxParams.SEA_LEVEL + 64);
        for (; y >= level.getMinBuildHeight(); y--) {
            pos.set(x, y, z);
            BlockState state = level.getBlockState(pos);
            if (state.is(Blocks.STONE_BRICKS)) {
                top = y;
                break;
            }
            if (!state.getFluidState().isEmpty()) {
                fluidTop = y;
            }
        }
        if (top < level.getMinBuildHeight() && fluidTop < level.getMinBuildHeight()) {
            // 这一列还没铺过镶边：走正常铺边（找地面、立墙顶），下次再扫时它已有墙顶。
            placeBorderColumn(level, x, z);
            return 0;
        }
        int ceiling = Math.max(top, fluidTop);
        int filled = 0;
        for (int y0 = level.getMinBuildHeight(); y0 <= ceiling; y0++) {
            pos.set(x, y0, z);
            BlockState state = level.getBlockState(pos);
            if (state.isAir() || !state.getFluidState().isEmpty()) {
                level.setBlock(pos, Blocks.STONE_BRICKS.defaultBlockState(), 3);
                filled++;
            }
        }
        return filled;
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
