package com.yumo233.worldbox.sandbox;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import net.neoforged.neoforge.network.PacketDistributor;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.net.TreeSitesPayload;

/**
 * 沙盘真实树位置表（Item 332）。
 *
 * <p>远景精灵层原来按调色板 + 哈希自己撒树（1024 盘约 7 万棵），和世界里真有的树完全对不上。
 * 这里改成<b>只认真方块</b>：区块加载后扫一遍树干列（原木 + 附近有树叶），把坐标记下来发给客户端；
 * 客户端精灵层只画表里的树。于是「远景一棵树 = 世界里一棵树」是同一份数据，不是两套算法。</p>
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
    private static final Set<Long> PENDING = new LinkedHashSet<>();
    private static ServerLevel level;

    private SandboxTreeIndex() {}

    /** 区块加载时登记；真正扫描等区块 FULL 后的 server tick。 */
    public static void queueChunk(ServerLevel sandbox, ChunkPos pos) {
        if (pos == null) {
            return;
        }
        level = sandbox;
        PENDING.add(pos.toLong());
    }

    public static void reset() {
        BY_CHUNK.clear();
        PENDING.clear();
        level = null;
    }

    /** 扫一批排队的区块；新树凑够一批就发给沙盘里的所有玩家。返回这 tick 扫了几个。 */
    public static int processPending() {
        if (level == null || PENDING.isEmpty()) {
            return 0;
        }
        // 先摘队列再处理：getChunk 可能触发加载事件，ChunkEvent.Load 又会往 PENDING 里加。
        List<Long> batch = new ArrayList<>(PENDING);
        PENDING.clear();
        int done = 0;
        for (long packed : batch) {
            if (done >= SCAN_PER_TICK) {
                PENDING.add(packed);
                continue;
            }
            ChunkPos pos = new ChunkPos(ChunkPos.getX(packed), ChunkPos.getZ(packed));
            LevelChunk chunk = level.getChunk(pos.x, pos.z);
            if (chunk == null
                    || chunk.getPersistedStatus() != net.minecraft.world.level.chunk.status.ChunkStatus.FULL) {
                PENDING.add(packed);
                continue;
            }
            long[] sites = scanChunk(level, chunk, pos);
            // 区块整替：扫完就发该区块的完整结果（空结果也发），树被砍掉时客户端能同步删掉旧站点。
            // 但方块必须先改落地：现在扫到的是「还没改」的样子，扫完立刻发出会让客户端把旧树
            // 又刷一遍、版本号还前进一格，紧接着的改动就被当成重复跳过了。
            boolean changed = !java.util.Arrays.equals(BY_CHUNK.get(packed), sites);
            BY_CHUNK.put(packed, sites);
            if (changed) {
                // 主线程 tick 里再补扫一次（那时方块已落地）；不等这一 tick，避免和下面的发送抢时序
                SandboxChunkManager.markTreesDirty(pos);
            }
            sendChunk(pos, sites);
            done++;
        }
        return done;
    }

    /** 首次进沙盘 / 重发高度图时发整表（reset=true 让客户端先清掉旧世界的树）。 */
    public static void sendAll(ServerPlayer player) {
        if (player == null) {
            return;
        }
        List<Long> all = new ArrayList<>();
        for (long[] sites : BY_CHUNK.values()) {
            for (long site : sites) {
                all.add(site);
            }
        }
        send(true, 0, 0, toArray(all), List.of(player));
        WorldBoxMod.LOGGER.info("[worldbox] 树位置表发给 {}：{} 棵（已加载 {} 个区块）",
                player.getGameProfile().getName(), all.size(), BY_CHUNK.size());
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

    private static void sendChunk(ChunkPos pos, long[] sites) {
        send(false, pos.x, pos.z, sites, List.copyOf(level.players()));
    }

    private static void send(boolean reset, int chunkX, int chunkZ, long[] sites, List<ServerPlayer> players) {
        if (players.isEmpty()) {
            return;
        }
        TreeSitesPayload payload = new TreeSitesPayload(reset, chunkX, chunkZ, sites);
        for (ServerPlayer player : players) {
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

    private static long[] scanChunk(ServerLevel level, LevelChunk chunk, ChunkPos pos) {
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
                if (columnHasTree(level, chunk, pos.x, pos.z, x, z, minY, maxY, cursor)) {
                    found.add(pack(x, z));
                }
            }
        }
        return toArray(found);
    }

    /** 一列是不是树：最高的一段原木，且原木附近有树叶（把城里的木构件排除掉）。 */
    private static boolean columnHasTree(ServerLevel level, LevelChunk chunk, int selfChunkX, int selfChunkZ,
                                         int x, int z, int minY, int maxY, BlockPos.MutableBlockPos cursor) {
        int top = chunk.getHeight(Heightmap.Types.WORLD_SURFACE, x & 15, z & 15);
        int floor = Math.max(minY, top - SCAN_DEPTH);
        int logY = Integer.MIN_VALUE;
        for (int y = Math.min(top, maxY - 1); y >= floor; y--) {
            BlockState state = chunk.getBlockState(cursor.set(x & 15, y, z & 15));
            if (state.is(BlockTags.LOGS)) {
                logY = y;
                break;
            }
        }
        if (logY == Integer.MIN_VALUE) {
            return false;
        }
        return leavesNear(level, chunk, selfChunkX, selfChunkZ, x, logY, z, minY, maxY, cursor);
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
        } else if (level.hasChunk(cx, cz)) {
            chunk = level.getChunk(cx, cz);
        } else {
            return false;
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
