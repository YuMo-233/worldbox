package com.yumo233.worldbox.sandbox;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.levelgen.Heightmap;
import net.neoforged.neoforge.network.PacketDistributor;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.net.TreeSitesPayload;
import com.yumo233.worldbox.net.TreeSitesPayload.ChunkSites;

/**
 * 沙盘真实树位置表（Item 332）。
 *
 * <p>远景精灵层原来按调色板 + 哈希自己撒树（1024 盘约 7 万棵），和世界里真有的树完全对不上。
 * 这里改成<b>只认真方块</b>：区块加载后扫一遍树干列（原木 + 附近有树叶），把坐标记下来发给客户端；
 * 已扫描区块的远景精灵和玩法资源都由真实坐标决定。</p>
 *
 * <p>扫描放在 {@link net.neoforged.neoforge.event.tick.ServerTickEvent.Post} 里做：区块加载事件发得早，
 * 那时方块还没升到 FULL；跟镶边一样先排队、下一 tick 再读。</p>
 */
public final class SandboxTreeIndex {
    /** 每 tick 最多扫几个区块，避免一次进视野时卡主线程。 */
    public static final int SCAN_PER_TICK = 64;
    /** 树干只可能在地表往下这么多格内（树冠最高约 7 格，留足余量）。 */
    private static final int SCAN_DEPTH = 24;

    private static final Map<Long, long[]> BY_CHUNK = new LinkedHashMap<>();
    private static final Map<Long, List<SurfaceOre.Site>> ORES_BY_CHUNK = new LinkedHashMap<>();
    private static final LinkedHashSet<Long> PENDING = new LinkedHashSet<>();
    private static final Set<Long> ORE_ONLY_QUEUED = new LinkedHashSet<>();
    /**
     * 这批排队里哪些是「区块刚加载」触发的（区别于砍树等方块变动触发的）。
     *
     * <p>区块卸载时 {@link #BY_CHUNK} 的条目是留着的（重进视野不用重扫），
     * 所以重新加载时 {@code firstIndex} 是 false，光靠它判断会漏掉「重载」这种情形：
     * 邻区块当初扫描时这个区块不在内存里，它那片叶子没算上，邻居的树就被漏掉了。
     * 加载触发的扫描要单独记下来，扫完照样刷新已索引的邻区块。</p>
     */
    private static final Set<Long> LOAD_QUEUED = new LinkedHashSet<>();
    private static ServerLevel level;
    private static long boardId = 1;

    public static long boardId() {
        return boardId;
    }

    private SandboxTreeIndex() {}

    /** 区块加载时登记；真正扫描等区块 FULL 后的 server tick。 */
    public static void queueChunk(ServerLevel sandbox, ChunkPos pos) {
        queueChunk(sandbox, pos, false);
    }

    /** {@code fromLoad} 为 true 表示这次排队是区块加载触发的，扫完要刷新已索引的邻区块。 */
    public static void queueChunk(ServerLevel sandbox, ChunkPos pos, boolean fromLoad) {
        if (pos == null || !SandboxParams.get().containsChunk(pos.x, pos.z)) {
            return;
        }
        level = sandbox;
        long packed = pos.toLong();
        PENDING.add(packed);
        ORE_ONLY_QUEUED.remove(packed);
        if (fromLoad) {
            LOAD_QUEUED.add(packed);
        }
    }

    /** 高度图已更新，只处理本列地表矿石可能发生变化的方块写入。 */
    public static void surfaceChanged(LevelChunk chunk, BlockPos pos) {
        if (chunk.getLevel() != level || level == null || !level.getServer().isSameThread()) return;
        long packed = chunk.getPos().toLong();
        // 未索引区块等加载队列首次扫描。已在队列里的区块会读到最终状态。
        if (!BY_CHUNK.containsKey(packed) || PENDING.contains(packed)) return;
        int x = pos.getX();
        int z = pos.getZ();
        int y = SurfaceOre.topY(chunk, x, z);
        if (pos.getY() < y) return;

        var previous = ORES_BY_CHUNK.getOrDefault(packed, List.of());
        var ore = SurfaceOre.at(chunk, x, y, z, new BlockPos.MutableBlockPos());
        if (ore != null || previous.stream().anyMatch(site -> site.x() == x && site.z() == z)) {
            PENDING.add(packed);
            ORE_ONLY_QUEUED.add(packed);
        }
    }

    public static void reset() {
        boardId++;
        BY_CHUNK.clear();
        ORES_BY_CHUNK.clear();
        PENDING.clear();
        ORE_ONLY_QUEUED.clear();
        LOAD_QUEUED.clear();
        level = null;
    }

    /** 扫一批排队的区块；新树凑够一批就发给沙盘里的所有玩家。返回这 tick 扫了几个。 */
    public static int processPending() {
        if (level == null || PENDING.isEmpty()) {
            return 0;
        }
        // 每刻只处理入场时已有的队列项。重试排到队尾，避免反复复制整份积压。
        int limit = Math.min(SCAN_PER_TICK, PENDING.size());
        long start = System.nanoTime();
        int done = 0;
        while (done < limit && !PENDING.isEmpty()) {
            if (done > 0 && System.nanoTime() - start >= 2_000_000L) break;
            long packed = PENDING.removeFirst();
            done++;
            ChunkPos pos = new ChunkPos(ChunkPos.getX(packed), ChunkPos.getZ(packed));
            // 只扫已经在内存里的区块：getChunk 会同步生成+加载，方块变动时顺手排上四邻，
            // 一用 getChunk 就会把整片没加载的邻区块硬拉进来，主线程直接卡住。
            // 没加载的区块本来也没人看得见，等它真加载时会自己再排一次。
            // 用 getChunkNow 只拿已升到 FULL 的区块：hasChunk 对正在加载的区块也可能为真，
            // 这时 getChunk 会在主线程同步等待生成，反过来把服务器线程卡死。
            LevelChunk chunk = level.getChunkSource().getChunkNow(pos.x, pos.z);
            if (chunk == null) {
                if (level.hasChunk(pos.x, pos.z)) {
                    PENDING.add(packed);
                } else {
                    // 这次没扫成：加载标记也一并丢掉，等它真加载时会重新排（并重新打标记）
                    LOAD_QUEUED.remove(packed);
                    ORE_ONLY_QUEUED.remove(packed);
                }
                continue;
            }
            if (chunk.getPersistedStatus() != net.minecraft.world.level.chunk.status.ChunkStatus.FULL) {
                PENDING.add(packed);
                continue;
            }
            // 首次进表，或这次扫描是区块重新加载触发的：都要回头刷新已索引的邻区块
            boolean refreshNeighbors = !BY_CHUNK.containsKey(packed) || LOAD_QUEUED.contains(packed);
            LOAD_QUEUED.remove(packed);
            long[] previousSites = BY_CHUNK.get(packed);
            long[] sites = ORE_ONLY_QUEUED.remove(packed) ? previousSites : scanChunk(level, chunk, pos);
            List<SurfaceOre.Site> previousOres = ORES_BY_CHUNK.getOrDefault(packed, List.of());
            List<SurfaceOre.Site> ores = scanOres(chunk, pos);
            BY_CHUNK.put(packed, sites);
            if (ores.isEmpty()) ORES_BY_CHUNK.remove(packed);
            else ORES_BY_CHUNK.put(packed, ores);
            // 有变化就发送完整区块。空结果会清掉旧位置。
            if (!Arrays.equals(previousSites, sites) || !previousOres.equals(ores)) {
                sendChunk(pos, sites, ores);
            }
            if (refreshNeighbors) {
                // 这个区块刚进表 / 刚重新加载：它的叶子可能会补上邻区块树干缺的判定，
                // 所以把「已加载且已在表里」的邻区块重扫一遍。
                // 只碰这两个条件：碰未加载的会把它们硬拉进来，碰未索引的会让索引一圈圈往外扩。
                // 普通方块变动触发的重扫不走这里，避免刷新链回环。
                refreshIndexedNeighbors(pos);
            }
        }
        return done;
    }

    /**
     * 把已加载且已在索引表里的八邻排进重扫队列。
     *
     * <p>两个条件缺一不可：未加载的邻区块不能碰（{@code getChunk} 会把它同步生成加载，
     * 一次铺城就能把主线程卡死）；未索引的邻区块也不能碰（它自己刚进表时又会回头刷新它的邻，
     * 索引就一圈圈往外扩，每圈都拖着一次区块加载）。</p>
     *
     * <p>八个方向都要排：找叶子是在 x/z 上各搜 ±2 格，对角区块里的叶子同样能决定
     * 本区块某列算不算树，只排上下左右会漏掉对角那一批。</p>
     */
    private static void refreshIndexedNeighbors(ChunkPos pos) {
        if (level == null) {
            return;
        }
        int[][] deltas = {
                {-1, -1}, {0, -1}, {1, -1},
                {-1, 0}, {1, 0},
                {-1, 1}, {0, 1}, {1, 1}};
        for (int[] d : deltas) {
            int nx = pos.x + d[0];
            int nz = pos.z + d[1];
            if (level.getChunkSource().getChunkNow(nx, nz) == null) {
                continue;
            }
            long packed = ChunkPos.asLong(nx, nz);
            if (!BY_CHUNK.containsKey(packed)) {
                continue;
            }
            // 邻区块这次重扫是「被刷新」，不是「刚加载」，所以不往 LOAD_QUEUED 里加：
            // 加了就会一路传下去，刷新沿着链子跑遍全盘。
            PENDING.add(packed);
            ORE_ONLY_QUEUED.remove(packed);
        }
    }

    /** 首次进沙盘及高度图重发都同步每个已扫描区块，包括空区块。 */
    public static void sendAll(ServerPlayer player) {
        if (player == null || player.serverLevel() != level) return;

        List<ChunkSites> batch = new ArrayList<>(TreeSitesPayload.MAX_CHUNKS);
        int count = 0;
        for (var entry : BY_CHUNK.entrySet()) {
            long key = entry.getKey();
            long[] sites = entry.getValue();
            batch.add(ChunkSites.fromSites(ChunkPos.getX(key), ChunkPos.getZ(key), sites,
                    ORES_BY_CHUNK.getOrDefault(key, List.of())));
            count += sites.length;
            if (batch.size() == TreeSitesPayload.MAX_CHUNKS) {
                PacketDistributor.sendToPlayer(player, new TreeSitesPayload(boardId, batch));
                batch.clear();
            }
        }
        if (!batch.isEmpty()) {
            PacketDistributor.sendToPlayer(player, new TreeSitesPayload(boardId, batch));
        }
        WorldBoxMod.LOGGER.info("[worldbox] 树位置表发给 {}：{} 棵（已扫描 {} 个区块）",
                player.getGameProfile().getName(), count, BY_CHUNK.size());
    }


    public static int totalSites() {
        int n = 0;
        for (long[] sites : BY_CHUNK.values()) {
            n += sites.length;
        }
        return n;
    }

    public static int loadedChunks() {
        return BY_CHUNK.size();
    }

    /** 已加载区块里索引到的树干列，坐标编码与远景同步包一致。空数组表示暂无候选。 */
    public static long[] indexedColumns(ServerLevel sandbox, int chunkX, int chunkZ) {
        long[] columns = level == sandbox ? BY_CHUNK.get(ChunkPos.asLong(chunkX, chunkZ)) : null;
        if (columns == null || sandbox.getChunkSource().getChunkNow(chunkX, chunkZ) == null) {
            return new long[0];
        }
        return columns.clone();
    }

    private static void sendChunk(ChunkPos pos, long[] sites, List<SurfaceOre.Site> ores) {
        if (level.players().isEmpty()) return;
        TreeSitesPayload payload = new TreeSitesPayload(boardId, List.of(ChunkSites.fromSites(pos.x, pos.z, sites, ores)));
        for (ServerPlayer player : level.players()) {
            PacketDistributor.sendToPlayer(player, payload);
        }
    }


    private static long[] toArray(List<Long> values) {
        long[] out = new long[values.size()];
        for (int i = 0; i < out.length; i++) {
            out[i] = values.get(i);
        }
        return out;
    }

    // ---------------------------------------------------------------- 扫区块 / 数树

    private static List<SurfaceOre.Site> scanOres(LevelChunk chunk, ChunkPos pos) {
        List<SurfaceOre.Site> found = new ArrayList<>();
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        for (int x = pos.getMinBlockX(); x <= pos.getMaxBlockX(); x++) {
            for (int z = pos.getMinBlockZ(); z <= pos.getMaxBlockZ(); z++) {
                int y = SurfaceOre.topY(chunk, x, z);
                SurfaceOre ore = SurfaceOre.at(chunk, x, y, z, cursor);
                if (ore != null) found.add(new SurfaceOre.Site(x, y, z, ore));
            }
        }
        return found;
    }

    private static long[] scanChunk(ServerLevel level, LevelChunk chunk, ChunkPos pos) {
        // 调色板可能还保留已移除的原木，但只要确定没有原木，就可以跳过整段。
        LevelChunkSection[] sections = chunk.getSections();
        int[] logSectionAtOrBelow = new int[sections.length];
        int lastLogSection = -1;
        // 调试世界合成方块，全空气段也可能由 getBlockState 直接返回普通空气。
        boolean readEverySection = level.isDebug() || Blocks.AIR.defaultBlockState().is(BlockTags.LOGS);
        for (int i = 0; i < sections.length; i++) {
            LevelChunkSection section = sections[i];
            if (readEverySection || (!section.hasOnlyAir() && section.maybeHas(state -> state.is(BlockTags.LOGS)))) {
                lastLogSection = i;
            }
            logSectionAtOrBelow[i] = lastLogSection;
        }
        if (lastLogSection < 0) {
            return new long[0];
        }

        List<Long> found = new ArrayList<>();
        int minY = level.getMinBuildHeight();
        int maxY = level.getMaxBuildHeight();
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        int minX = pos.getMinBlockX();
        int minZ = pos.getMinBlockZ();
        for (int dx = 0; dx < 16; dx++) {
            for (int dz = 0; dz < 16; dz++) {
                int x = minX + dx;
                int z = minZ + dz;
                if (columnHasTree(level, chunk, pos.x, pos.z, x, z, minY, maxY, cursor, logSectionAtOrBelow)) {
                    found.add(pack(x, z));
                }
            }
        }
        return toArray(found);
    }

    /** 一列是不是树：最高的一段原木，且原木附近有树叶（把城里的木构件排除掉）。 */
    private static boolean columnHasTree(ServerLevel level, LevelChunk chunk, int selfChunkX, int selfChunkZ,
                                         int x, int z, int minY, int maxY, BlockPos.MutableBlockPos cursor,
                                         int[] logSectionAtOrBelow) {
        int top = chunk.getHeight(Heightmap.Types.WORLD_SURFACE, x & 15, z & 15);
        int floor = Math.max(minY, top - SCAN_DEPTH);
        int ceiling = Math.min(top, maxY - 1);
        if (ceiling < floor) {
            return false;
        }
        int floorSection = chunk.getSectionIndex(floor);
        int section = logSectionAtOrBelow[chunk.getSectionIndex(ceiling)];
        while (section >= floorSection) {
            int bottom = SectionPos.sectionToBlockCoord(chunk.getSectionYFromSectionIndex(section));
            int firstY = Math.min(ceiling, bottom + 15);
            int lastY = Math.max(floor, bottom);
            for (int y = firstY; y >= lastY; y--) {
                if (chunk.getBlockState(cursor.set(x & 15, y, z & 15)).is(BlockTags.LOGS)) {
                    return leavesNear(level, chunk, selfChunkX, selfChunkZ, x, y, z, minY, maxY, cursor);
                }
            }
            if (section == floorSection) break;
            section = logSectionAtOrBelow[section - 1];
        }
        return false;
    }

    private static boolean leavesNear(ServerLevel level, LevelChunk chunk, int selfChunkX, int selfChunkZ,
                                      int x, int y, int z, int minY, int maxY,
                                      BlockPos.MutableBlockPos cursor) {
        for (int dy = -2; dy <= 5; dy++) {
            int wy = y + dy;
            if (wy < minY || wy >= maxY) {
                continue;
            }
            for (int dx = -2; dx <= 2; dx++) {
                for (int dz = -2; dz <= 2; dz++) {
                    if (isLeafAt(level, chunk, selfChunkX, selfChunkZ, x + dx, wy, z + dz, cursor)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /**
     * 读某世界坐标是不是树叶：先定位到<b>拥有它</b>的区块，再按局部坐标读。
     *
     * <p>LevelChunk.getBlockState 会把越界坐标绕回本区块，跨区块的叶子会读错；
     * 所以这里先按 x&gt;&gt;4 / z&gt;&gt;4 找区块。邻区块没加载时算「没有树叶」：
     * 宁可漏判一棵贴边的真树，也不拿未加载区块瞎猜、更不触发同步生成。</p>
     */
    private static boolean isLeafAt(ServerLevel level, LevelChunk self, int selfChunkX, int selfChunkZ,
                                    int x, int y, int z, BlockPos.MutableBlockPos cursor) {
        int cx = x >> 4;
        int cz = z >> 4;
        LevelChunk chunk;
        if (cx == selfChunkX && cz == selfChunkZ) {
            chunk = self;
        } else {
            chunk = level.getChunkSource().getChunkNow(cx, cz);
            if (chunk == null) {
                return false;
            }
        }
        return chunk.getBlockState(cursor.set(x & 15, y, z & 15)).is(BlockTags.LEAVES);
    }

    /** 真实树读数：树干列（一棵树一个）/ 原木方块 / 树叶方块。命令和门禁共用。 */
    public record Counts(int trunks, int logs, int leaves) {}

    public static Counts countIn(ServerLevel level, int x0, int z0, int x1, int z1) {
        int minX = Math.min(x0, x1);
        int maxX = Math.max(x0, x1);
        int minZ = Math.min(z0, z1);
        int maxZ = Math.max(z0, z1);
        int minY = level.getMinBuildHeight();
        int maxY = level.getMaxBuildHeight();
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        int trunks = 0;
        int logs = 0;
        int leaves = 0;
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                int top = level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z);
                int floor = Math.max(minY, top - SCAN_DEPTH);
                int topLog = Integer.MIN_VALUE;
                for (int y = Math.min(top, maxY - 1); y >= floor; y--) {
                    BlockState state = level.getBlockState(cursor.set(x, y, z));
                    if (state.is(BlockTags.LOGS)) {
                        logs++;
                        // 自上往下扫，第一根原木就是最高树干；索引那边用的也是最高树干，两处锚点必须一致
                        if (topLog == Integer.MIN_VALUE) {
                            topLog = y;
                        }
                    } else if (state.is(BlockTags.LEAVES)) {
                        leaves++;
                    }
                }
                if (topLog != Integer.MIN_VALUE
                        && leavesNearAt(level, x, topLog, z, minY, maxY, cursor)) {
                    trunks++;
                }
            }
        }
        return new Counts(trunks, logs, leaves);
    }

    private static boolean leavesNearAt(ServerLevel level, int x, int y, int z, int minY, int maxY,
                                        BlockPos.MutableBlockPos cursor) {
        for (int dy = -2; dy <= 5; dy++) {
            int wy = y + dy;
            if (wy < minY || wy >= maxY) {
                continue;
            }
            for (int dx = -2; dx <= 2; dx++) {
                for (int dz = -2; dz <= 2; dz++) {
                    if (level.getBlockState(cursor.set(x + dx, wy, z + dz)).is(BlockTags.LEAVES)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private static long pack(int x, int z) {
        return ((long) x << 32) | (z & 0xFFFFFFFFL);
    }
}
