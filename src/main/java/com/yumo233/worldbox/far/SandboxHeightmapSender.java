package com.yumo233.worldbox.far;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.sandbox.HeightmapOverlay;
import com.yumo233.worldbox.sandbox.SandboxHeightmap;
import com.yumo233.worldbox.sandbox.SandboxParams;
import com.yumo233.worldbox.sandbox.SandboxTreeIndex;
import com.yumo233.worldbox.sandbox.TerrainPalette;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

/**
 * 服务端把沙盘高度图发给客户端：{@code /worldbox enter} 时算一次、压缩一次、分片发一次。
 *
 * <p>高度图是确定性算出来的（同一个世界每次进同一个结果），所以按 {@code (size, seaLevel)}
 * 缓存，玩家反复进出沙盘只算一次；世界重启时清缓存。</p>
 *
 * <p>M5 加了一层「地形改造补丁」：上帝工具（{@link com.yumo233.worldbox.god.SculptService}）
 * 捏过地形之后，往 {@link #setColumnOverride} 注册一个按列覆盖地表高度的回调，缓存里的
 * 生成器高度图就会在发送/查询时被覆盖成新地表。这样 {@code /worldbox enter}、捏完立即重发、
 * 以及城市建造器读高度图都不会退回旧地形。</p>
 */
public final class SandboxHeightmapSender {
    private static final AtomicInteger TRANSFER_IDS = new AtomicInteger();
    /** 补丁版本号：地形每改一次就 +1，装饰过的地图按它失效重算。 */
    private static final AtomicLong OVERLAY_VERSION = new AtomicLong();
    private static final Object CACHE_LOCK = new Object();
    private static int cachedSize = -1;
    private static int cachedSeaLevel = -1;
    private static SandboxHeightmap cached;

    private static volatile ColumnOverride columnOverride;
    private static volatile ColumnPlate cityPlate;
    private static long decoratedVersion = -1;
    private static SandboxHeightmap decoratedBase;
    private static SandboxHeightmap decorated;
    /** 装饰层的工作数组：{@link #decorated} 与它们共用同一份数据，增量刷新就地改。 */
    private static short[] decoratedTops;
    private static byte[] decoratedColors;
    private static byte[] decoratedOverrides;
    /** 装饰层沿用的群系 tint 工作数组（和生成器图同一份，重采时整组换掉）。 */
    private static byte[] decoratedBiomeIndex;
    private static int[] decoratedBiomeGrass;
    private static int[] decoratedBiomeFoliage;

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
        columnOverride = override;
        bumpOverlayVersion();
    }

    /** 注册/替换城市地坪那一条。传 {@code null} 取消。 */
    public static void setCityPlate(ColumnPlate plate) {
        cityPlate = plate;
        bumpOverlayVersion();
    }

    /** 城市地坪补丁的版本号搓一下（内容改了但不想重建整图时用增量刷新，见 {@link #refreshColumns}）。 */
    public static void bumpCityPlateVersion() {
        bumpOverlayVersion();
    }

    /** 地形补丁变了：下次取图时重算装饰层。 */
    public static void bumpOverlayVersion() {
        OVERLAY_VERSION.incrementAndGet();
        synchronized (CACHE_LOCK) {
            decorated = null;
            decoratedBase = null;
            decoratedVersion = -1L;
            decoratedTops = null;
            decoratedColors = null;
            decoratedOverrides = null;
            decoratedBiomeIndex = null;
            decoratedBiomeGrass = null;
            decoratedBiomeFoliage = null;
        }
    }

    /**
     * 把整张高度图发给一个玩家。玩家不在沙盘里就直接不发。
     *
     * @return 这次实际发送的信息（给日志和调试用），没发返回 {@code null}
     */
    public static SendReport send(ServerLevel sandbox, ServerPlayer player) {
        if (sandbox == null || player == null) {
            return null;
        }
        List<ServerPlayer> players = new ArrayList<>(1);
        players.add(player);
        return sendMap(sandbox, map(sandbox), players);
    }

    /** 把一张<b>已经算好的</b>高度图发给一个玩家（不重新取图，走哪条取图路径由调用方定）。 */
    public static SendReport send(ServerLevel sandbox, SandboxHeightmap map, ServerPlayer player) {
        if (sandbox == null || map == null || player == null) {
            return null;
        }
        List<ServerPlayer> players = new ArrayList<>(1);
        players.add(player);
        return sendMap(sandbox, map, players);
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
        int size = SandboxParams.get().size();
        int seaLevel = SandboxParams.get().seaLevel();
        SandboxHeightmap base = cacheGet(size, seaLevel,
                () -> SandboxHeightmapFactory.build(sandbox, size, seaLevel));
        if (!base.hasBiomeTint() && SandboxBiomeTints.canSample(sandbox)) {
            SandboxBiomeTints.Sample sample = SandboxBiomeTints.sample(sandbox, base);
            if (sample != null) {
                base = base.withBiomeTint(sample.index(), sample.grass(), sample.foliage());
                synchronized (CACHE_LOCK) {
                    cached = base;
                }
            }
        }
        return decorate(sandbox, base);
    }

    /**
     * 给「第一次进沙盘」用的取图：地形高度（含雕塑 / 城市地坪的加减）照旧算全，
     * <b>只有覆盖色那一项不读世界</b> —— 直接抄覆盖色缓存里的旧值，缓存没算过就是
     * {@link VoxelSurfaceOverride#NONE}。
     *
     * <p>为什么要一条单独的路径：{@link #decorate} 里「要不要真读」原本是靠线程身份推出来的
     * （{@code isSameThread()}），为的是让后台重发线程不去读方块（那条链会死锁，见 decorate 的注释）。
     * 可 {@code /worldbox enter} 跑在服务端主线程上，线程身份恰好允许它真读 —— 而首次进入沙盘时
     * 这些列对应的区块一个都没生成，真读就是在主线程上当场生成整块棋盘的区块（1024 的棋盘 4096 个），
     * 超过 60 秒被看门狗判 crash。所以这里把「要不要真读」提成显式开关，不看线程身份。</p>
     *
     * <p>高度与色号跟 {@link #map} 是同一份生成器结果、同一个缓存，逐列完全相同，差别只有覆盖色。
     * 装饰层照旧由 {@code DisasterService} 在灾害发生时报的 markRect / markColumns 增量补。</p>
     */
    public static SandboxHeightmap mapWithoutWorldReads(ServerLevel sandbox) {
        int size = SandboxParams.get().size();
        int seaLevel = SandboxParams.get().seaLevel();
        SandboxHeightmap base = cacheGet(size, seaLevel,
                () -> SandboxHeightmapFactory.build(sandbox, size, seaLevel));
        return decorate(sandbox, base, false);
    }

    /** 世界重启时清缓存（尺寸可能跟着配置变）。 */
    public static void invalidateCache() {
        synchronized (CACHE_LOCK) {
            cached = null;
            cachedSize = -1;
            cachedSeaLevel = -1;
            decorated = null;
            decoratedBase = null;
            decoratedVersion = -1L;
            decoratedTops = null;
            decoratedColors = null;
            decoratedOverrides = null;
            decoratedBiomeIndex = null;
            decoratedBiomeGrass = null;
            decoratedBiomeFoliage = null;
            clearOverrideCache();
        }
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
            int size = SandboxParams.get().size();
            int seaLevel = SandboxParams.get().seaLevel();
            SandboxHeightmap base = cacheGet(size, seaLevel,
                    () -> SandboxHeightmapFactory.build(sandbox, size, seaLevel));
            SandboxBiomeTints.Sample sample = SandboxBiomeTints.sample(sandbox, base);
            if (sample == null) {
                return null;
            }
            cached = base.withBiomeTint(sample.index(), sample.grass(), sample.foliage());
            decorated = null;
            decoratedBase = null;
            decoratedVersion = -1L;
            decoratedTops = null;
            decoratedColors = null;
            decoratedOverrides = null;
            decoratedBiomeIndex = sample.index();
            decoratedBiomeGrass = sample.grass();
            decoratedBiomeFoliage = sample.foliage();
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
        byte[] compressed = map.encode();
        long encodeNanos = System.nanoTime() - encodeStart;

        int rawBytes = map.rawByteSize();
        int partCount = Math.max(1, (compressed.length + SandboxHeightmapPayload.MAX_PART_BYTES - 1)
                / SandboxHeightmapPayload.MAX_PART_BYTES);
        int transferId = TRANSFER_IDS.incrementAndGet();
        for (ServerPlayer player : players) {
            for (int i = 0; i < partCount; i++) {
                int start = i * SandboxHeightmapPayload.MAX_PART_BYTES;
                int end = Math.min(compressed.length, start + SandboxHeightmapPayload.MAX_PART_BYTES);
                byte[] part = new byte[end - start];
                System.arraycopy(compressed, start, part, 0, part.length);
                PacketDistributor.sendToPlayer(player,
                        new SandboxHeightmapPayload(transferId, i, partCount, compressed.length, part));
            }
            WorldBoxMod.LOGGER.info("[worldbox] 高度图发给 {}：{}×{}，原始 {} 字节 → 压缩 {} 字节（{}%，{} 片），传输号 {}",
                    player.getGameProfile().getName(), map.size(), map.size(), rawBytes, compressed.length,
                    rawBytes == 0 ? "0.0" : String.format(Locale.ROOT, "%.1f",
                            compressed.length * 100.0d / rawBytes), partCount, transferId);
            // Item 332：高度图之后紧跟着整张真实树位置表；客户端收到把精灵层对齐到同一批坐标。
            SandboxTreeIndex.sendAll(player);
        }
        return new SendReport(map.size(), map.seaLevel(), rawBytes, compressed.length, partCount,
                transferId, players.size(), 0L, encodeNanos);
    }

    private static SandboxHeightmap cacheGet(int size, int seaLevel, Supplier<SandboxHeightmap> factory) {
        synchronized (CACHE_LOCK) {
            if (cached != null && cachedSize == size && cachedSeaLevel == seaLevel) {
                return cached;
            }
            SandboxHeightmap map = factory.get();
            cached = map;
            cachedSize = size;
            cachedSeaLevel = seaLevel;
            return cached;
        }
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
     * 取图口径：能不能真读方块由线程身份决定（历史语义，{@link #map} 走这条）。
     *
     * <p>读方块会同步等区块加载（{@code ServerChunkCache.getChunk → join}），区块加载又得靠服务端
     * 线程推进。后台重发线程（{@link #prepare}）拿着 {@link #CACHE_LOCK} 去读就是死锁：服务端线程在
     * {@code OverlayRefreshQueue} / {@code CityPlateRefresher} 那边等这把锁，谁也别想走。</p>
     */
    private static boolean mayReadWorld(ServerLevel sandbox) {
        return sandbox.getServer() != null && sandbox.getServer().isSameThread();
    }

    /**
     * 装饰层的唯一实现。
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
        long version = OVERLAY_VERSION.get();
        synchronized (CACHE_LOCK) {
            if (decorated != null && decoratedBase == base && decoratedVersion == version) {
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
                        colors[index] = (byte) TerrainPalette.colorIndex(top + 1, seaLevel,
                                TerrainPalette.patchNoise(x, z));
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
            decoratedVersion = version;
            return decorated;
        }
    }

    /**
     * 这一列地表方块状态 → 远景覆盖 id（{@link VoxelSurfaceOverride}）。
     *
     * <p>Item 217 在方块层把受灾地表换成了 {@code coal_block}（焦黑）/ {@code sculk}（病斑）；
     * 远景调色板不看方块，所以这里读一眼地表那一格的真方块，折成覆盖 id 随高度图下发，
     * 远景取色时就能画出焦黑 / 病斑（Item 225）。其它方块（草 / 土 / 沙 / 石 / 雪 / 水）一律
     * {@link VoxelSurfaceOverride#NONE}，走原调色板。</p>
     */
    static int surfaceOverrideId(ServerLevel sandbox, int x, int topSolidY, int z) {
        if (topSolidY < -64 || topSolidY > 320) {
            return VoxelSurfaceOverride.NONE;
        }
        BlockState state = sandbox.getBlockState(new net.minecraft.core.BlockPos(x, topSolidY, z));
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

    /**
     * 真读一格方块，顺手记进缓存。<b>只许服务端线程调</b>（非服务端线程读区块会把两边一起堵死，理由见 {@code decorate}）。
     *
     * <p><b>绝不阻塞</b>：这一列所在的区块还没生成时，这里连一格方块都不读。理由是
     * {@code getBlockState} 会在服务端线程上同步等区块生成（{@code ServerChunkCache.getChunk →
     * managedBlock}），而「整盘取图」一跑就是整块棋盘的列：1024 档 4096 个区块，沙盘刚重建时
     * 一个都没上来，一条 tick 就能把服务端线程堵到看门狗判死（CI run 51006477486 的原文栈：
     * {@code M5GameTest.m5_sculpt_resends_heightmap → SculptService.resend → SandboxHeightmapSender.map →
     * decorate → surfaceOverrideId → Level.getBlockState → ServerChunkCache.getChunk}）。
     * 所以这里只认 {@code getChunkNow} 已经拿得到的区块（跟 {@code SimHost.hazardAt}、
     * {@code SandboxTreeIndex}、{@code SandboxBiomeTints} 同一套非阻塞口径）：区块没上来就这一列
     * 照记「没算过」、抄缓存旧值（没算过就是 NONE），等区块加载后下一次取图 / 增量刷新再补。</p>
     */
    private static byte readOverrideId(ServerLevel sandbox, int index, int x, int topY, int z) {
        if (sandbox.getChunkSource().getChunkNow(x >> 4, z >> 4) == null) {
            return cachedOverrideValue(index);
        }
        byte id = (byte) surfaceOverrideId(sandbox, x, topY, z);
        if (overrideComputed != null && index >= 0 && index < overrideComputed.length) {
            overrideIds[index] = id;
            overrideComputed[index] = true;
        }
        return id;
    }

    /** 缓存里这一列的旧值（没算过就是 {@link VoxelSurfaceOverride#NONE}）。区块没生成时的兜底读数。 */
    private static byte cachedOverrideValue(int index) {
        return overrideIds != null && index >= 0 && index < overrideIds.length
                ? overrideIds[index] : VoxelSurfaceOverride.NONE;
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

    /**
     * 只重算给定矩形里的列（城市地坪刷新走这条路，绝不做整图 1024×1024 重算）。
     *
     * <p>就地改装饰层数组，超时（{@code deadlineNanos}）就收手，下一 tick 从上次停的地方接着算；
     * 全部算完才把 {@link #decorated} 换成新的包装对象（数组是同一份，换壳不费时）。</p>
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
        ColumnOverride sculpt = columnOverride;
        ColumnPlate city = cityPlate;
        synchronized (CACHE_LOCK) {
            SandboxHeightmap base = decoratedBase;
            short[] tops = decoratedTops;
            byte[] colors = decoratedColors;
            byte[] overrides = decoratedOverrides;
            if (base == null || tops == null || colors == null || overrides == null) {
                // 还没有装饰层（没人取过图）：直接走整图那一遍，反正只发生一次。
                SandboxHeightmap star = cacheGet(SandboxParams.get().size(), SandboxParams.get().seaLevel(),
                        () -> SandboxHeightmapFactory.build(sandbox, SandboxParams.get().size(),
                                SandboxParams.get().seaLevel()));
                decorate(sandbox, star);
                return new Refresh(true, star.cellCount(), 0, 0);
            }
            int size = base.size();
            int seaLevel = base.seaLevel();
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
                        if (top < 0) {
                            tops[index] = (short) base.topSolidAt(x, z);
                            colors[index] = (byte) base.colorAt(x, z);
                            overrides[index] = cachedOverrideId(sandbox, index, x, base.topSolidAt(x, z), z);
                        } else {
                            tops[index] = (short) top;
                            colors[index] = (byte) TerrainPalette.colorIndex(top + 1, seaLevel,
                                    TerrainPalette.patchNoise(x, z));
                            overrides[index] = cachedOverrideId(sandbox, index, x, top, z);
                        }
                    }
                    if (System.nanoTime() > deadlineNanos) {
                        decorated = tinted(base, new SandboxHeightmap(size, seaLevel, tops, colors, overrides));
                        return new Refresh(false, 0, 0, 0);
                    }
                }
            }
            int[] counted = countOverrides(overrides, rects, size);
            decorated = tinted(base, new SandboxHeightmap(size, seaLevel, tops, colors, overrides));
            return new Refresh(true, counted[0], counted[1], counted[2]);
        }
    }

    /**
     * 后台线程用：把当前装饰层快照出来并压成字节（压缩在 worker 上做，服务端线程只换结果）。
     *
     * <p>此方法不碰世界，只读缓存数组，所以可以离开服务端线程调用；
     * 用 {@code synchronized(CACHE_LOCK)} 保证拿到的是同一刻的一致快照。</p>
     */
    public static Prepared prepare(ServerLevel sandbox) {
        int size;
        int seaLevel;
        short[] tops;
        byte[] colors;
        byte[] overrides;
        byte[] biomeIndex;
        int[] biomeGrass;
        int[] biomeFoliage;
        synchronized (CACHE_LOCK) {
            SandboxHeightmap map = map(sandbox);
            size = map.size();
            seaLevel = map.seaLevel();
            tops = decoratedTops != null ? decoratedTops.clone() : null;
            colors = decoratedColors != null ? decoratedColors.clone() : null;
            overrides = decoratedOverrides != null ? decoratedOverrides.clone() : null;
            biomeIndex = map.copyBiomeIndex();
            biomeGrass = map.copyBiomeGrass();
            biomeFoliage = map.copyBiomeFoliage();
            if (tops == null || colors == null || overrides == null) {
                // 没有任何补丁（decorate 直接返回生成器图）：照样复制一份再压。
                tops = new short[map.cellCount()];
                colors = new byte[map.cellCount()];
                overrides = new byte[map.cellCount()];
                for (int z = 0; z < size; z++) {
                    for (int x = 0; x < size; x++) {
                        tops[z * size + x] = (short) map.topSolidAt(x, z);
                        colors[z * size + x] = (byte) map.colorAt(x, z);
                        overrides[z * size + x] = (byte) map.overrideAt(x, z);
                    }
                }
            }
        }
        SandboxHeightmap snapshot = new SandboxHeightmap(size, seaLevel, tops, colors, overrides,
                biomeIndex, biomeGrass, biomeFoliage);
        long encodeStart = System.nanoTime();
        byte[] compressed = snapshot.encode();
        long encodeNanos = System.nanoTime() - encodeStart;
        int partCount = Math.max(1, (compressed.length + SandboxHeightmapPayload.MAX_PART_BYTES - 1)
                / SandboxHeightmapPayload.MAX_PART_BYTES);
        return new Prepared(size, seaLevel, snapshot.rawByteSize(), compressed, partCount,
                TRANSFER_IDS.incrementAndGet(), encodeNanos);
    }

    /** 服务端线程用：把 {@link #prepare} 压好的字节分片发给沙盘里的所有玩家。 */
    public static SendReport sendPrepared(ServerLevel sandbox, Prepared prepared) {
        if (sandbox == null || prepared == null) {
            return null;
        }
        List<ServerPlayer> players = List.copyOf(sandbox.players());
        for (ServerPlayer player : players) {
            for (int i = 0; i < prepared.partCount(); i++) {
                int start = i * SandboxHeightmapPayload.MAX_PART_BYTES;
                int end = Math.min(prepared.compressed().length, start + SandboxHeightmapPayload.MAX_PART_BYTES);
                byte[] part = new byte[end - start];
                System.arraycopy(prepared.compressed(), start, part, 0, part.length);
                PacketDistributor.sendToPlayer(player,
                        new SandboxHeightmapPayload(prepared.transferId(), i, prepared.partCount(),
                                prepared.compressed().length, part));
            }
            WorldBoxMod.LOGGER.info("[worldbox] 高度图发给 {}：{}×{}，原始 {} 字节 → 压缩 {} 字节（{}%，{} 片），传输号 {}",
                    player.getGameProfile().getName(), prepared.size(), prepared.size(), prepared.rawBytes(),
                    prepared.compressed().length,
                    prepared.rawBytes() == 0 ? "0.0" : String.format(Locale.ROOT, "%.1f",
                            prepared.compressed().length * 100.0d / prepared.rawBytes()),
                    prepared.partCount(), prepared.transferId());
        }
        return new SendReport(prepared.size(), prepared.seaLevel(), prepared.rawBytes(),
                prepared.compressed().length, prepared.partCount(), prepared.transferId(),
                players.size(), 0L, prepared.encodeNanos());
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
    /** 有重发在等压缩：服务端线程置位，压缩任务排进队列后清掉。 */
    private static final AtomicBoolean RESEND_PENDING = new AtomicBoolean();
    /** 压缩任务在跑：单线程 worker 一次只干一件。 */
    private static final AtomicBoolean RESEND_IN_FLIGHT = new AtomicBoolean();
    /** 压好的最新结果，等服务端线程取走发送。 */
    private static final AtomicReference<Prepared> RESEND_READY = new AtomicReference<>();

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
        RESEND_PENDING.set(true);
    }

    private static void pumpResend(ServerLevel sandbox) {
        if (!RESEND_PENDING.get() || !RESEND_IN_FLIGHT.compareAndSet(false, true)) {
            return;
        }
        RESEND_PENDING.set(false);
        RESEND_WORKER.execute(() -> {
            try {
                Prepared prepared = prepare(sandbox);
                if (prepared != null) {
                    RESEND_READY.set(prepared);
                }
            } catch (RuntimeException error) {
                // 压缩失败只记日志、不原地重试（持久失败会变成每个 tick 刷屏）；下一次捏地形会再触发重发。
                WorldBoxMod.LOGGER.warn("[worldbox] 高度图后台压缩失败，下个 tick 重试：{}", error.toString());
            } finally {
                RESEND_IN_FLIGHT.set(false);
                if (RESEND_PENDING.get()) {
                    pumpResend(sandbox);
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
        Prepared prepared = RESEND_READY.getAndSet(null);
        if (prepared != null) {
            sendPrepared(sandbox, prepared);
            for (ServerPlayer player : sandbox.players()) {
                SandboxTreeIndex.sendAll(player);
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
    public record Prepared(int size, int seaLevel, int rawBytes, byte[] compressed, int partCount,
                           int transferId, long encodeNanos) {}

    /**
     * 一次发送的信息，日志和调试用。
     *
     * @param transferId 本次传输号（客户端靠它分片；M5 的「重发高度图 seq」另算）
     * @param players    实际发给了几个人（无头测试是 0）
     */
    public record SendReport(int size, int seaLevel, int rawBytes, int compressedBytes, int partCount,
                             int transferId, int players, long generateNanos, long encodeNanos) {}
}
