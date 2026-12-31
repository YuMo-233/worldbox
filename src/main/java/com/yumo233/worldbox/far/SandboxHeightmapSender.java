package com.yumo233.worldbox.far;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.sandbox.HeightmapOverlay;
import com.yumo233.worldbox.sandbox.SandboxHeightmap;
import com.yumo233.worldbox.sandbox.SandboxParams;
import com.yumo233.worldbox.sandbox.SandboxTreeIndex;
import com.yumo233.worldbox.sandbox.TerrainPalette;
import com.yumo233.worldbox.worldgen.SandboxChunkGenerator;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

/**
 * 服务端把沙盘高度图分片发给客户端，同一版地形共享整图压缩结果。
 * 基础地形按沙盘层、边长和海平面缓存，装饰层有变化时换一版。
 *
 * <p>M5 加了一层「地形改造补丁」：上帝工具（{@link com.yumo233.worldbox.god.SculptService}）
 * 捏过地形之后，往 {@link #setColumnOverride} 注册一个按列覆盖地表高度的回调，缓存里的
 * 生成器高度图就会在发送/查询时被覆盖成新地表。这样 {@code /worldbox enter}、捏完立即重发、
 * 以及城市建造器读高度图都不会退回旧地形。</p>
 */
public final class SandboxHeightmapSender {
    private static final AtomicInteger TRANSFER_IDS = new AtomicInteger();
    private static final Object CACHE_LOCK = new Object();
    private static final HeightmapCompression COMPRESSION = new HeightmapCompression();
    /** 每个玩家实例上次发送的地形。重登后是新实例，换棋盘时清空。 */
    private static final Map<ServerPlayer, HeightmapCompression.Encoded> LAST_SENT = new WeakHashMap<>();
    private static ServerLevel cachedLevel;
    private static long cacheEpoch;
    private static int cachedSize = -1;
    private static int cachedSeaLevel = -1;
    private static SandboxHeightmap cached;

    private static ColumnOverride columnOverride;
    private static ColumnPlate cityPlate;
    private static SandboxHeightmap decoratedBase;
    private static SandboxHeightmap decorated;
    /** 装饰层的工作数组：{@link #decorated} 与它们共用同一份数据，增量刷新就地改。 */
    private static short[] decoratedTops;
    private static byte[] decoratedColors;
    private static byte[] decoratedOverrides;

    /** 覆盖 id 缓存的边长（跟装饰层同一张图）。 */
    private static int overrideSize;
    /**
     * 覆盖 id 缓存：{@code overrideIds[i]} 是 id，{@code overrideComputed[i]} 是「这一列算过没有」。
     *
     * <p>命中判据只有一条：<b>这列算过没有</b>。不拿高度当判据：高度一样不代表方块没换（焦黑 / 病斑
     * 就是把地表那格换成 {@code coal_block} / {@code sculk}，高度一格都不动），反过来城市地坪抬高
     * 又会让整片矩形的高度全变，拿高度判就成了每次全读。谁真改了地表方块，由
     * {@link #invalidateSurfaceOverrides} 显式把那一片标成没算过。</p>
     */
    private static byte[] overrideIds;
    private static boolean[] overrideComputed;

    private SandboxHeightmapSender() {}

    /**
     * 按列覆盖地表高度（最高固体方块 y）。返回 {@code -1} 表示这一列不覆盖。
     *
     * <p>由 M5 的 {@code SculptService} 注册；服务端只有一个，所以是静态单例。</p>
     */
    @FunctionalInterface
    public interface ColumnOverride {
        int topSolid(ServerLevel level, int x, int z);
    }

    /**
     * 按列给出「相对生成器地表的抬高量」（城市整平过的地坪用它）。
     *
     * <p>和 {@link ColumnOverride} 是两条独立的链，顺序固定：<b>先问雕塑、再问城市</b>，
     * 雕塑给的绝对高度永远优先，城市只在生成器高度上做加减，绝不会把雕塑那一笔盖掉。</p>
     *
     * <p>返回值是「生成器 topSolid 之外再加多少」；{@link #NO_PLATE} 表示这一列不归城市管。</p>
     */
    @FunctionalInterface
    public interface ColumnPlate {
        /** 这一列不归城市管（和纯逻辑层 {@link HeightmapOverlay#NO_PLATE} 同一个值）。 */
        int NO_PLATE = HeightmapOverlay.NO_PLATE;

        int topDelta(ServerLevel level, int x, int z);
    }

    /** 注册/替换地形补丁。传 {@code null} 取消。 */
    public static void setColumnOverride(ColumnOverride override) {
        synchronized (CACHE_LOCK) {
            columnOverride = override;
            clearDecoration();
        }
    }

    /** 注册/替换城市地坪那一条。传 {@code null} 取消。 */
    public static void setCityPlate(ColumnPlate plate) {
        synchronized (CACHE_LOCK) {
            cityPlate = plate;
            clearDecoration();
        }
    }

    /** 城市地坪补丁的版本号搓一下（内容改了但不想重建整图时用增量刷新，见 {@link #refreshColumns}）。 */
    public static void bumpCityPlateVersion() {
        bumpOverlayVersion();
    }

    /** 地形补丁变了：下次取图时重算装饰层。 */
    public static void bumpOverlayVersion() {
        synchronized (CACHE_LOCK) {
            clearDecoration();
        }
    }

    private static void clearDecoration() {
        COMPRESSION.clear();
        decorated = null;
        decoratedBase = null;
        decoratedTops = null;
        decoratedColors = null;
        decoratedOverrides = null;
    }

    /**
     * 把整张高度图发给一个玩家。玩家不在沙盘里就直接不发。
     *
     * @return 这次实际发送的信息（给日志和调试用），没发返回 {@code null}
     */
    public static SendReport send(ServerLevel sandbox, ServerPlayer player) {
        if (sandbox == null || player == null || player.level() != sandbox) {
            return null;
        }
        // 正式开局和重进存档都会走这里。地表覆盖仅读缓存，避免为了第一帧同步生成整张棋盘。
        return send(sandbox, mapWithoutWorldReads(sandbox), player);
    }

    /** 把一张<b>已经算好的</b>高度图发给一个玩家（不重新取图，走哪条取图路径由调用方定）。 */
    public static SendReport send(ServerLevel sandbox, SandboxHeightmap map, ServerPlayer player) {
        if (sandbox == null || map == null || player == null || player.level() != sandbox) {
            return null;
        }
        return sendMap(sandbox, map, List.of(player));
    }

    /**
     * 把当前高度图（含地形改造补丁）广播给沙盘里的所有玩家。没人也照常编号/打包，
     * 这样无头 GameTest 也能断言「重发确实发生了一次」。
     */
    public static SendReport broadcast(ServerLevel sandbox) {
        if (sandbox == null) {
            return null;
        }
        return sendMap(sandbox, map(sandbox), List.copyOf(sandbox.players()));
    }

    /** 当前整块棋盘的高度图（生成器结果 + 地形改造补丁）。 */
    public static SandboxHeightmap map(ServerLevel sandbox) {
        synchronized (CACHE_LOCK) {
            SandboxHeightmap base = baseMap(sandbox);
            if (!base.hasBiomeTint() && SandboxBiomeTints.canSample(sandbox)) {
                SandboxBiomeTints.Sample sample = SandboxBiomeTints.sample(sandbox, base);
                if (sample != null) {
                    base = base.withBiomeTint(sample.index(), sample.grass(), sample.foliage());
                    cached = base;
                    clearDecoration();
                }
            }
            return decorate(sandbox, base);
        }
    }

    /**
     * 给「第一次进沙盘」用的取图：地形高度（含雕塑 / 城市地坪的加减）照旧算全，
     * <b>只有覆盖色那一项不读世界</b> —— 直接抄覆盖色缓存里的旧值，缓存没算过就是
     * {@link VoxelSurfaceOverride#NONE}。
     *
     * <p>首帧和后台重发都只取缓存。后续主线程刷新可以补读已经加载的地表，
     * 但取色本身不能触发区块生成。</p>
     *
     * <p>高度与色号跟 {@link #map} 是同一份生成器结果、同一个缓存，逐列完全相同，差别只有覆盖色。
     * 装饰层照旧由 {@code DisasterService} 在灾害发生时报的 markRect / markColumns 增量补。</p>
     */
    public static SandboxHeightmap mapWithoutWorldReads(ServerLevel sandbox) {
        synchronized (CACHE_LOCK) {
            return decorate(sandbox, baseMap(sandbox), false);
        }
    }

    /** 世界重启时清缓存（尺寸可能跟着配置变）。 */
    public static void invalidateCache() {
        synchronized (CACHE_LOCK) {
            resetCache();
        }
    }

    private static void resetCache() {
        cacheEpoch++;
        cachedLevel = null;
        cached = null;
        cachedSize = -1;
        cachedSeaLevel = -1;
        clearDecoration();
        clearOverrideCache();
        COMPRESSION.reset();
        LAST_SENT.clear();
        resendReady = null;
    }

    private static boolean isCacheContext(ServerLevel sandbox, SandboxParams params) {
        return cachedLevel == sandbox && cachedSize == params.size() && cachedSeaLevel == params.seaLevel();
    }

    private static void ensureCacheContext(ServerLevel sandbox) {
        SandboxParams params = SandboxParams.get();
        if (!isCacheContext(sandbox, params)) {
            resetCache();
            cachedLevel = sandbox;
            cachedSize = params.size();
            cachedSeaLevel = params.seaLevel();
        }
    }

    private static SandboxHeightmap baseMap(ServerLevel sandbox) {
        ensureCacheContext(sandbox);
        if (cached == null) {
            cached = SandboxHeightmapFactory.build(sandbox, cachedSize, cachedSeaLevel);
        }
        return cached;
    }

    /**
     * 把生成器图与装饰层都换成新的群系 tint（用 {@code /fillbiome} 改过群系之后调用），
     * 然后广播新高度图。只有服务端主线程能调；采样失败返回 {@code null} 且不改任何状态。
     */
    public static SendReport resampleBiomes(ServerLevel sandbox) {
        if (sandbox == null || !SandboxBiomeTints.canSample(sandbox)) {
            return null;
        }
        synchronized (CACHE_LOCK) {
            SandboxHeightmap base = baseMap(sandbox);
            SandboxBiomeTints.Sample sample = SandboxBiomeTints.sample(sandbox, base);
            if (sample == null) {
                return null;
            }
            cached = base.withBiomeTint(sample.index(), sample.grass(), sample.foliage());
            clearDecoration();
            StringBuilder log = new StringBuilder();
            for (int i = 0; i < sample.grass().length && i < 8; i++) {
                if (i > 0) {
                    log.append(' ');
                }
                log.append(String.format("#%06X/#%06X", sample.grass()[i], sample.foliage()[i]));
            }
            WorldBoxMod.LOGGER.info("[worldbox] [far-tint] 群系 tint 已重采：调色板 {} 条：{}",
                    sample.grass().length, log);
        }
        return broadcast(sandbox);
    }

    private static SendReport sendMap(ServerLevel sandbox, SandboxHeightmap map, List<ServerPlayer> players) {
        long encodeStart = System.nanoTime();
        HeightmapCompression.Version version = null;
        synchronized (CACHE_LOCK) {
            if (isCacheContext(sandbox, SandboxParams.get()) && map == (decorated == null ? cached : decorated)) {
                version = COMPRESSION.select(map);
            }
        }
        HeightmapCompression.Encoded encoded = version == null
                ? HeightmapCompression.encodeMap(map) : version.encode();
        long encodeNanos = System.nanoTime() - encodeStart;
        return sendEncoded(sandbox, encoded, players, true, false, encodeNanos);
    }

    private static SendReport sendEncoded(ServerLevel sandbox, HeightmapCompression.Encoded encoded,
                                          List<ServerPlayer> players, boolean sendTrees,
                                          boolean skipUnchanged, long encodeNanos) {
        int rawBytes = encoded.rawBytes();
        int compressedBytes = encoded.bytes().length;
        int maxPartBytes = SandboxHeightmapPayload.MAX_PART_BYTES;
        int partCount = encoded.partCount(maxPartBytes);
        int transferId = TRANSFER_IDS.incrementAndGet();
        long boardId = SandboxTreeIndex.boardId();
        int sent = 0;
        for (ServerPlayer player : players) {
            HeightmapCompression.Encoded previous;
            synchronized (CACHE_LOCK) {
                previous = cachedLevel == sandbox ? LAST_SENT.get(player) : null;
            }
            if (!skipUnchanged || !encoded.samePayload(previous)) {
                for (int i = 0; i < partCount; i++) {
                    PacketDistributor.sendToPlayer(player,
                            new SandboxHeightmapPayload(boardId, transferId, i, partCount, compressedBytes,
                                    encoded.part(i, maxPartBytes)));
                }
                synchronized (CACHE_LOCK) {
                    if (cachedLevel == sandbox) {
                        LAST_SENT.put(player, encoded);
                    }
                }
                sent++;
                WorldBoxMod.LOGGER.info("[worldbox] 高度图发给 {}：{}×{}，原始 {} 字节 → 压缩 {} 字节（{}%，{} 片），传输号 {}",
                        player.getGameProfile().getName(), encoded.size(), encoded.size(), rawBytes, compressedBytes,
                        rawBytes == 0 ? "0.0" : String.format(Locale.ROOT, "%.1f",
                                compressedBytes * 100.0d / rawBytes), partCount, transferId);
            }
            // 首图附上整张树表；雕塑要求重发树表时，即使地形没变也照发。
            if (sendTrees || previous == null) {
                SandboxTreeIndex.sendAll(player);
            }
        }
        if (sent == 0 && !players.isEmpty() && !sendTrees) {
            return null;
        }
        return new SendReport(encoded.size(), encoded.seaLevel(), rawBytes, compressedBytes, partCount,
                transferId, sent, 0L, encodeNanos);
    }

    /**
     * 把地形补丁套到生成器高度图上。补丁没有变化时直接复用上次的结果（1M 列的拷贝不必每次做）。
     *
     * <p>两条链的顺序是硬规矩：先问雕塑（{@link ColumnOverride}），雕塑答了就用它的绝对高度，
     * 只有它不答（{@code -1}）才轮到城市地坪（{@link ColumnPlate}）在生成器高度上做加减。</p>
     */
    private static SandboxHeightmap decorate(ServerLevel sandbox, SandboxHeightmap base) {
        return decorate(sandbox, base, mayReadWorld(sandbox));
    }

    /** 把生成器图上的群系 tint 段原样带到装饰层结果上。 */
    private static SandboxHeightmap tinted(SandboxHeightmap base, SandboxHeightmap built) {
        if (base == null || built == null || !base.hasBiomeTint()) {
            return built;
        }
        return built.withBiomeTint(base.copyBiomeIndex(), base.copyBiomeGrass(), base.copyBiomeFoliage());
    }

    /**
     * 取色只在主线程读取已经就绪的区块。后台线程持有缓存锁时不能等待主线程处理区块请求。
     */
    private static boolean mayReadWorld(ServerLevel sandbox) {
        return sandbox.getServer() != null && sandbox.getServer().isSameThread();
    }

    /**
     * 装饰层的唯一实现，由调用方持有 {@link #CACHE_LOCK}。
     *
     * @param readWorld 覆盖色要不要按列真读地表方块：{@code true} 读最新的；{@code false} 只抄
     *                  {@link #overrideIds} 里的旧值（一格方块都不读，缓存没算过就是 NONE）。
     *                  高度与色号两种口径完全一样。
     */
    private static SandboxHeightmap decorate(ServerLevel sandbox, SandboxHeightmap base, boolean readWorld) {
        ColumnOverride sculpt = columnOverride;
        ColumnPlate city = cityPlate;
        if (sculpt == null && city == null) {
            WorldBoxMod.LOGGER.info("[worldbox] [far-override] 跳过装饰层：sculpt/city 均为 null，覆盖色一律 NONE");
            return base;
        }
        if (decorated != null && decoratedBase == base) {
            return decorated;
        }
        short[] topSolid = new short[base.cellCount()];
        byte[] colors = new byte[base.cellCount()];
        int size = base.size();
        int seaLevel = base.seaLevel();
        int width = size;
        ensureOverrideCache(size);
        byte[] overrides = new byte[base.cellCount()];
        // 覆盖 id 这一项是唯一会读方块的：readWorld 为 false 时一律抄缓存旧值，一格方块都不碰。
        // （缓存被 invalidateSurfaceOverrides 作废时只清「算过没」，旧值仍在；没算过的就是 0 = NONE。）
        int coalCount = 0;
        int blightCount = 0;
        for (int z = 0; z < size; z++) {
            int row = z * width;
            for (int x = 0; x < size; x++) {
                int index = row + x;
                int sculptTop = sculpt == null ? -1 : sculpt.topSolid(sandbox, x, z);
                int plateDelta = city == null ? ColumnPlate.NO_PLATE : city.topDelta(sandbox, x, z);
                int top = resolveTop(base.topSolidAt(x, z), sculptTop, plateDelta);
                if (top < 0) {
                    topSolid[index] = (short) base.topSolidAt(x, z);
                    colors[index] = (byte) base.colorAt(x, z);
                    overrides[index] = readWorld
                            ? cachedOverrideId(sandbox, index, x, base.topSolidAt(x, z), z)
                            : overrideIds[index];
                } else {
                    topSolid[index] = (short) top;
                    colors[index] = overlayColor(sandbox, base, x, z, top);
                    overrides[index] = readWorld
                            ? cachedOverrideId(sandbox, index, x, top, z)
                            : overrideIds[index];
                }
                if (overrides[index] == VoxelSurfaceOverride.COAL) {
                    coalCount++;
                } else if (overrides[index] == VoxelSurfaceOverride.BLIGHT) {
                    blightCount++;
                }
            }
        }
        if (coalCount > 0 || blightCount > 0) {
            WorldBoxMod.LOGGER.info("[worldbox] [far-override] 装饰层重算：COAL={} 列，BLIGHT={} 列（共 {} 列）",
                    coalCount, blightCount, base.cellCount());
        }
        decoratedTops = topSolid;
        decoratedColors = colors;
        decoratedOverrides = overrides;
        decorated = tinted(base, new SandboxHeightmap(size, seaLevel, topSolid, colors, overrides));
        decoratedBase = base;
        return decorated;
    }

    /**
     * 这一列地表方块状态 → 远景覆盖 id（{@link VoxelSurfaceOverride}）。
     *
     * <p>Item 217 在方块层把受灾地表换成了 {@code coal_block}（焦黑）/ {@code sculk}（病斑）；
     * 远景调色板不看方块，所以这里读一眼地表那一格的真方块，折成覆盖 id 随高度图下发，
     * 远景取色时就能画出焦黑 / 病斑（Item 225）。其它方块（草 / 土 / 沙 / 石 / 雪 / 水）一律
     * {@link VoxelSurfaceOverride#NONE}，走原调色板。</p>
     */
    private static int surfaceOverrideId(LevelChunk chunk, int x, int topSolidY, int z) {
        if (topSolidY < -64 || topSolidY > 320) {
            return VoxelSurfaceOverride.NONE;
        }
        BlockState state = chunk.getBlockState(new net.minecraft.core.BlockPos(x, topSolidY, z));
        if (state.is(Blocks.COAL_BLOCK)) {
            return VoxelSurfaceOverride.COAL;
        }
        if (state.is(Blocks.SCULK)) {
            return VoxelSurfaceOverride.BLIGHT;
        }
        return VoxelSurfaceOverride.NONE;
    }

    /**
     * 覆盖 id 的缓存要跟图一样大。
     *
     * <p>远景取图会整图重算装饰层（捏一次地形就 bump 一次版本），而<b>按列读方块很贵</b>：
     * 1024 的棋盘一百万列读一遍就是几百毫秒，捏地形一轮几百次重发能把它拖成几分钟，比生成器那一遍还贵。
     * 所以地表方块只在「没算过 / 有人登记过这一片变了」时才真读一格，其余抄缓存。</p>
     */
    private static void ensureOverrideCache(int size) {
        int cells = size * size;
        if (overrideIds != null && overrideIds.length == cells) {
            return;
        }
        overrideIds = new byte[cells];
        overrideComputed = new boolean[cells];
        overrideSize = size;
    }

    /** 整图重算用：这列算过就抄缓存，没算过才真读一格方块。 */
    private static byte cachedOverrideId(ServerLevel sandbox, int index, int x, int topY, int z) {
        if (overrideComputed != null && index >= 0 && index < overrideComputed.length
                && overrideComputed[index]) {
            return overrideIds[index];
        }
        return readOverrideId(sandbox, index, x, topY, z);
    }

    /** 真读一格方块，顺手记进缓存。<b>只许服务端线程调</b>（非服务端线程读区块会把两边一起堵死，理由见 {@code decorate}）。 */
    private static byte readOverrideId(ServerLevel sandbox, int index, int x, int topY, int z) {
        // 城市地坪变更也会触发整图刷新。远处区块没到 FULL 时先沿用旧色，
        // 不把它标成已采样，等区块加载后下一次刷新再读。
        LevelChunk chunk = sandbox.getChunkSource().getChunkNow(x >> 4, z >> 4);
        if (chunk == null) return overrideIds[index];
        byte id = (byte) surfaceOverrideId(chunk, x, topY, z);
        if (overrideComputed != null && index >= 0 && index < overrideComputed.length) {
            overrideIds[index] = id;
            overrideComputed[index] = true;
        }
        return id;
    }

    /**
     * 一片矩形里的地表方块换了（灾害画焦黑 / 病斑、被挖掉一格之类）：把缓存那一片作废。
     *
     * <p>作废必须由「知道哪片变了」的人做：缓存只记「这列算没算过」，一旦算过就抄回去，
     * 它没法自己发现方块换了——焦黑就是把地表那一格换成 {@code coal_block}，高度都不变。</p>
     */
    public static void invalidateSurfaceOverrides(int minX, int minZ, int maxX, int maxZ) {
        synchronized (CACHE_LOCK) {
            if (overrideComputed == null) {
                return;
            }
            int size = overrideSize;
            int x0 = Math.max(0, Math.min(minX, maxX));
            int x1 = Math.min(size - 1, Math.max(minX, maxX));
            int z0 = Math.max(0, Math.min(minZ, maxZ));
            int z1 = Math.min(size - 1, Math.max(minZ, maxZ));
            for (int z = z0; z <= z1; z++) {
                int row = z * size;
                java.util.Arrays.fill(overrideComputed, row + x0, row + x1 + 1, false);
            }
        }
    }

    /** 换世界 / 换尺寸：缓存整个作废。 */
    private static void clearOverrideCache() {
        overrideIds = null;
        overrideComputed = null;
        overrideSize = 0;
    }

    /**
     * 一条链的最终高度：<b>雕塑先答</b>（它给绝对高度，答了就用），雕塑不答才轮到城市地坪
     * 在生成器高度上加抬高量，两个都不管就返回 {@code -1}（保持生成器原值）。
     *
     * <p>顺序是死规矩：城市永远盖不掉雕塑捏过的列。判定本身在纯逻辑层 {@link HeightmapOverlay#resolveTop}，
     * 单测走那里；这里只是装饰链内调用。</p>
     */
    public static int resolveTop(int generatorTop, int sculptTop, int plateDelta) {
        return HeightmapOverlay.resolveTop(generatorTop, sculptTop, plateDelta);
    }

    /** 城市地坪和雕塑只改高度，仍按当前棋盘的群系着色。 */
    private static byte overlayColor(ServerLevel sandbox, SandboxHeightmap base, int x, int z, int top) {
        if (top == base.topSolidAt(x, z)) return (byte) base.colorAt(x, z);
        if (sandbox != null && sandbox.getChunkSource().getGenerator() instanceof SandboxChunkGenerator generator
                && generator.boardTerrain() != null) {
            return (byte) generator.boardTerrain().colorAt(x, z, top);
        }
        return (byte) TerrainPalette.colorIndex(top + 1, base.seaLevel(), TerrainPalette.patchNoise(x, z));
    }

    /**
     * 只重算给定矩形里的列（城市地坪刷新走这条路，绝不做整图 1024×1024 重算）。
     *
     * <p>数组就地改，每次有变化就发布新的包装对象。超时（{@code deadlineNanos}）时，
     * 这一步已经更新的列也属于新版本。</p>
     *
     * @return true = 这一批矩形都算完了
     */
    public static boolean refreshColumns(ServerLevel sandbox, List<int[]> rects, long deadlineNanos) {
        return refreshColumnsReported(sandbox, rects, deadlineNanos).done();
    }

    /**
     * 同 {@link #refreshColumns}，多回一份读数：本批碰了多少列、其中焦黑 / 病斑各多少列。
     *
     * <p>读数只统计本批矩形里的列（不是全图），所以它同时是一条「这次只刷了一小块」的证据。</p>
     */
    public static Refresh refreshColumnsReported(ServerLevel sandbox, List<int[]> rects, long deadlineNanos) {
        if (rects == null || rects.isEmpty()) {
            return Refresh.NONE;
        }
        synchronized (CACHE_LOCK) {
            ensureCacheContext(sandbox);
            ColumnOverride sculpt = columnOverride;
            ColumnPlate city = cityPlate;
            SandboxHeightmap base = decoratedBase;
            short[] tops = decoratedTops;
            byte[] colors = decoratedColors;
            byte[] overrides = decoratedOverrides;
            if (base == null || tops == null || colors == null || overrides == null) {
                // 还没有装饰层（没人取过图）：直接走整图那一遍，反正只发生一次。
                SandboxHeightmap star = baseMap(sandbox);
                decorate(sandbox, star);
                return new Refresh(true, star.cellCount(), 0, 0);
            }
            int size = base.size();
            boolean changed = false;
            for (int[] rect : rects) {
                int minX = Math.max(0, rect[0]);
                int minZ = Math.max(0, rect[1]);
                int maxX = Math.min(size - 1, rect[2]);
                int maxZ = Math.min(size - 1, rect[3]);
                for (int z = minZ; z <= maxZ; z++) {
                    int row = z * size;
                    for (int x = minX; x <= maxX; x++) {
                        int index = row + x;
                        int sculptTop = sculpt == null ? -1 : sculpt.topSolid(sandbox, x, z);
                        int plateDelta = city == null ? ColumnPlate.NO_PLATE : city.topDelta(sandbox, x, z);
                        int top = resolveTop(base.topSolidAt(x, z), sculptTop, plateDelta);
                        int nextTop = top < 0 ? base.topSolidAt(x, z) : top;
                        byte nextColor = top < 0 ? (byte) base.colorAt(x, z) : overlayColor(sandbox, base, x, z, top);
                        byte nextOverride = cachedOverrideId(sandbox, index, x, nextTop, z);
                        if (tops[index] != (short) nextTop || colors[index] != nextColor
                                || overrides[index] != nextOverride) {
                            if (!changed) {
                                COMPRESSION.clear();
                                changed = true;
                            }
                            tops[index] = (short) nextTop;
                            colors[index] = nextColor;
                            overrides[index] = nextOverride;
                        }
                    }
                    if (System.nanoTime() > deadlineNanos) {
                        if (changed) {
                            decorated = tinted(base, new SandboxHeightmap(size, base.seaLevel(), tops, colors, overrides));
                        }
                        return new Refresh(false, 0, 0, 0);
                    }
                }
            }
            if (changed) {
                decorated = tinted(base, new SandboxHeightmap(size, base.seaLevel(), tops, colors, overrides));
            }
            int[] counted = countOverrides(overrides, rects, size);
            return new Refresh(true, counted[0], counted[1], counted[2]);
        }
    }

    /** 在提交后台任务时记下当前沙盘。换局后，排队中的旧任务直接结束。 */
    public static Supplier<Prepared> prepareLater(ServerLevel sandbox) {
        synchronized (CACHE_LOCK) {
            ensureCacheContext(sandbox);
            long epoch = cacheEpoch;
            return () -> prepare(sandbox, epoch);
        }
    }

    /** 供同步刷新调用，和后台任务复用同一版压缩结果。 */
    public static Prepared prepare(ServerLevel sandbox) {
        return prepareLater(sandbox).get();
    }

    private static Prepared prepare(ServerLevel sandbox, long epoch) {
        long encodeStart;
        HeightmapCompression.Version version;
        synchronized (CACHE_LOCK) {
            if (cacheEpoch != epoch || !isCacheContext(sandbox, SandboxParams.get())) {
                return null;
            }
            SandboxHeightmap current = map(sandbox);
            encodeStart = System.nanoTime();
            version = COMPRESSION.select(current);
        }
        HeightmapCompression.Encoded encoded = version.encode();
        long encodeNanos = System.nanoTime() - encodeStart;
        synchronized (CACHE_LOCK) {
            return COMPRESSION.isCurrent(version) ? new Prepared(version, encoded, encodeNanos) : null;
        }
    }

    /** 服务端线程用：只发送当前版本，跳过已发过相同高度图的玩家。 */
    public static SendReport sendPrepared(ServerLevel sandbox, Prepared prepared) {
        return sendPrepared(sandbox, prepared, false);
    }

    private static SendReport sendPrepared(ServerLevel sandbox, Prepared prepared, boolean sculptResend) {
        if (sandbox == null || prepared == null) {
            return null;
        }
        boolean sendTrees;
        synchronized (CACHE_LOCK) {
            if (!isCacheContext(sandbox, SandboxParams.get()) || !COMPRESSION.isCurrent(prepared.version)) {
                return null;
            }
            // 城市或灾害已压好的新版也能完成本局的雕塑重发。
            sendTrees = COMPRESSION.takeResend(prepared.version);
            if (sculptResend && !sendTrees) {
                return null;
            }
        }
        return sendEncoded(sandbox, prepared.encoded, List.copyOf(sandbox.players()), sendTrees, true,
                prepared.encodeNanos);
    }

    // ---------------------------------------------------------------- 后台重发

    /**
     * 重发压缩用的后台线程：单线程、守护线程，跟城市地坪那条重发通道一个做法。
     *
     * <p>为什么要这条通道：捏地形后的重发原来在服务端线程上直接压缩（{@link #broadcast}），
     * 1024 的图一遍 Deflater 就要几百毫秒；一条指令改几百列地形时（比如 GameTest 全盘扫描
     * 找平地），重发会在同一个 tick 里堆几百次，服务端线程直接卡到看门狗判超时。</p>
     */
    private static final ExecutorService RESEND_WORKER = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "worldbox-sculpt-resend");
        thread.setDaemon(true);
        return thread;
    });
    // 排队和取件共用 CACHE_LOCK。换局保留在途标志，旧任务退场后才允许再次提交。
    private static boolean resendInFlight;
    private static ResendResult resendReady;

    private record ResendResult(long epoch, Prepared prepared) {}

    /**
     * 仅服务端线程：把一次高度图重发交给后台，只压缩、不发送。
     *
     * <p>压缩结果等服务端线程在下一个 tick 用 {@link #flushResend} 取走发出。同一时刻最多
     * 一个压缩任务在排队，压的始终是排队之后的最新装饰层：一个 tick 里堆多少次重发，客户端
     * 最终拿到的都是最后一版的图，与逐个同步压缩的结果一致。</p>
     */
    public static void requestResend(ServerLevel sandbox) {
        // 只置脏标：压缩由服务端 tick 的 flushResend 排进后台，不在指令路径上直接排任务——
        // 一次指令能在同一个 tick 里堆几百次重发（1024 档 GameTest 实测 800+），直接排任务
        // 会让后台线程跟服务端线程抢 CACHE_LOCK（整图重装饰都在锁里），每格处理反而慢一倍。
        synchronized (CACHE_LOCK) {
            ensureCacheContext(sandbox);
            COMPRESSION.requestResend();
        }
    }

    private static void pumpResend(ServerLevel sandbox) {
        long epoch;
        synchronized (CACHE_LOCK) {
            if (resendInFlight || resendReady != null || !isCacheContext(sandbox, SandboxParams.get())
                    || !COMPRESSION.takePreparation()) {
                return;
            }
            resendInFlight = true;
            epoch = cacheEpoch;
        }
        RESEND_WORKER.execute(() -> {
            ResendResult result = null;
            try {
                result = new ResendResult(epoch, prepare(sandbox, epoch));
            } catch (RuntimeException error) {
                // 持续失败时由下一次雕塑请求重新排队，已压好的其他广播仍可完成这次重发。
                WorldBoxMod.LOGGER.warn("[worldbox] 高度图后台压缩失败：{}", error.toString());
            } finally {
                synchronized (CACHE_LOCK) {
                    if (cacheEpoch == epoch) {
                        resendReady = result;
                    }
                    resendInFlight = false;
                }
            }
        });
    }

    /**
     * 仅服务端线程：把后台压好的高度图发出去，还有重发在等就再排一次压缩。
     *
     * <p>服务端 tick 钩子调；没有压好的结果时什么都不做。发送内容与 {@link #broadcast}
     * 一致：先高度图分片，再整张树位置表（Item 332 的顺序）。</p>
     */
    public static void flushResend(ServerLevel sandbox) {
        if (sandbox == null) {
            return;
        }
        ResendResult result;
        synchronized (CACHE_LOCK) {
            result = resendReady;
            resendReady = null;
        }
        if (result != null && sendPrepared(sandbox, result.prepared(), true) == null) {
            synchronized (CACHE_LOCK) {
                if (cacheEpoch == result.epoch() && isCacheContext(sandbox, SandboxParams.get())) {
                    COMPRESSION.retryPreparation();
                }
            }
        }
        pumpResend(sandbox);
    }

    /**
     * 数一遍本批矩形里的覆盖色：{列数, 焦黑列, 病斑列}。
     *
     * <p>只读数组，不碰世界，代价是矩形面积次数组访问。</p>
     */
    private static int[] countOverrides(byte[] overrides, List<int[]> rects, int size) {
        int columns = 0;
        int coal = 0;
        int blight = 0;
        for (int[] rect : rects) {
            int minX = Math.max(0, rect[0]);
            int minZ = Math.max(0, rect[1]);
            int maxX = Math.min(size - 1, rect[2]);
            int maxZ = Math.min(size - 1, rect[3]);
            for (int z = minZ; z <= maxZ; z++) {
                int row = z * size;
                for (int x = minX; x <= maxX; x++) {
                    columns++;
                    byte id = overrides[row + x];
                    if (id == VoxelSurfaceOverride.COAL) {
                        coal++;
                    } else if (id == VoxelSurfaceOverride.BLIGHT) {
                        blight++;
                    }
                }
            }
        }
        return new int[] {columns, coal, blight};
    }

    /** 一次增量刷新的读数：算完没有、本批碰了多少列、其中焦黑 / 病斑各多少列。 */
    public record Refresh(boolean done, int columns, int coal, int blight) {
        /** 没活干（矩形为空）。 */
        public static final Refresh NONE = new Refresh(true, 0, 0, 0);
    }

    /** 后台压好的高度图（{@link #prepare} 的产物）。 */
    public static final class Prepared {
        private final HeightmapCompression.Version version;
        private final HeightmapCompression.Encoded encoded;
        private final long encodeNanos;

        private Prepared(HeightmapCompression.Version version, HeightmapCompression.Encoded encoded, long encodeNanos) {
            this.version = version;
            this.encoded = encoded;
            this.encodeNanos = encodeNanos;
        }
    }

    /**
     * 一次发送的信息，日志和调试用。
     *
     * @param transferId 本次传输号（客户端靠它分片；M5 的「重发高度图 seq」另算）
     * @param players    实际发给了几个人（无头测试是 0）
     */
    public record SendReport(int size, int seaLevel, int rawBytes, int compressedBytes, int partCount,
                             int transferId, int players, long generateNanos, long encodeNanos) {}
}
