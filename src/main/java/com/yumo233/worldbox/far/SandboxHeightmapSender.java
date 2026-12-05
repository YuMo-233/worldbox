package com.yumo233.worldbox.far;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.sandbox.SandboxHeightmap;
import com.yumo233.worldbox.sandbox.SandboxParams;
import com.yumo233.worldbox.sandbox.TerrainPalette;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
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

    /**
     * 按列覆盖地表高度的来源表，按 {@code priority} 升序问：第一个给出非 {@code -1} 的赢。
     *
     * <p>目前两条：{@code sculpt}（0，上帝工具捏过的列）和 {@code city}（10，城市地坪）。
     * 用有序链而不是单例，是为了两边各管各的、谁也不把谁顶掉（工单 §6「先问雕塑、再问城市」）。</p>
     */
    private static final List<Source> SOURCES = new CopyOnWriteArrayList<>();

    private static long decoratedVersion = -1;
    private static SandboxHeightmap decoratedBase;
    private static SandboxHeightmap decorated;

    private SandboxHeightmapSender() {}

    /**
     * 按列覆盖地表高度（最高固体方块 y）。返回 {@code -1} 表示这一列不覆盖。
     *
     * <p>注册时要带一个 {@code id} 和 {@code priority}：同 id 再注册就是替换，priority 小的先问。</p>
     */
    @FunctionalInterface
    public interface ColumnOverride {
        int topSolid(ServerLevel level, int x, int z);
    }

    /** 一条覆盖来源；{@code id} 唯一，{@code priority} 小的先问。 */
    public record Source(String id, int priority, ColumnOverride override) {}

    /** 雕塑服务的优先级：最先问，捏过的列以它为准。 */
    public static final int PRIORITY_SCULPT = 0;
    /** 城市地坪的优先级：雕塑没管的列才轮到城市。 */
    public static final int PRIORITY_CITY = 10;

    /**
     * 注册/替换地形补丁（不带 id 的老接口，等价于雕塑那条）。
     * 传 {@code null} 等于把雕塑那条注销。
     */
    public static void setColumnOverride(ColumnOverride override) {
        if (override == null) {
            clearColumnOverride("sculpt");
            return;
        }
        setColumnOverride("sculpt", PRIORITY_SCULPT, override);
    }

    /** 按 id 注册/替换一条覆盖来源。同 id 覆盖旧的，{@code override == null} 等于注销。 */
    public static void setColumnOverride(String id, int priority, ColumnOverride override) {
        if (id == null) {
            return;
        }
        SOURCES.removeIf(source -> source.id().equals(id));
        if (override != null) {
            SOURCES.add(new Source(id, priority, override));
            SOURCES.sort(Comparator.comparingInt(Source::priority));
        }
        bumpOverlayVersion();
    }

    /** 注销一条覆盖来源（例如城市全拆了）。 */
    public static void clearColumnOverride(String id) {
        setColumnOverride(id, 0, null);
    }

    /** 当前注册了几条覆盖来源（调试 / 测试用）。 */
    public static List<String> sourceIds() {
        List<String> ids = new ArrayList<>(SOURCES.size());
        for (Source source : SOURCES) {
            ids.add(source.id());
        }
        return ids;
    }

    /** 按优先级问所有来源，第一个给出非负高度的胜出；全都没有返回 {@code -1}。 */
    private static int overrideTop(ServerLevel level, int x, int z) {
        for (Source source : SOURCES) {
            int top = source.override().topSolid(level, x, z);
            if (top >= 0) {
                return top;
            }
        }
        return -1;
    }

    /** 地形补丁变了：下次取图时重算装饰层。 */
    public static void bumpOverlayVersion() {
        OVERLAY_VERSION.incrementAndGet();
        synchronized (CACHE_LOCK) {
            decorated = null;
            decoratedBase = null;
            decoratedVersion = -1L;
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
        return decorate(sandbox, base);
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
        }
    }

    private static SendReport sendMap(ServerLevel sandbox, SandboxHeightmap map, List<ServerPlayer> players) {
        long encodeStart = System.nanoTime();
        byte[] compressed = map.encode();
        long encodeNanos = System.nanoTime() - encodeStart;
        return sendParts(map, compressed, players, encodeNanos);
    }

    /**
     * 把「已经算好、已经压好」的高度图发出去（城市地坪那条路会在后台线程先把 map + encode 做完，
     * 主线程只做这一步：分片 + 塞进网络队列，实测 &lt; 1 ms）。
     *
     * @param compressed  {@link SandboxHeightmap#encode()} 的结果
     * @param encodeNanos 那次 encode 花了多少纳秒（只用来填回执）
     */
    public static SendReport broadcastEncoded(ServerLevel sandbox, SandboxHeightmap map,
                                              byte[] compressed, long encodeNanos) {
        if (sandbox == null || map == null || compressed == null) {
            return null;
        }
        return sendParts(map, compressed, List.copyOf(sandbox.players()), encodeNanos);
    }

    /** 基础（未装饰）高度图已经算过了吗：后台线程只许在算过之后干活，免得在后台读区块。 */
    public static boolean isBaseCached() {
        int size = SandboxParams.get().size();
        int seaLevel = SandboxParams.get().seaLevel();
        synchronized (CACHE_LOCK) {
            return cached != null && cachedSize == size && cachedSeaLevel == seaLevel;
        }
    }

    private static SendReport sendParts(SandboxHeightmap map, byte[] compressed,
                                        List<ServerPlayer> players, long encodeNanos) {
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
     */
    private static SandboxHeightmap decorate(ServerLevel sandbox, SandboxHeightmap base) {
        if (SOURCES.isEmpty()) {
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
            for (int z = 0; z < size; z++) {
                int row = z * width;
                for (int x = 0; x < size; x++) {
                    int index = row + x;
                    int top = overrideTop(sandbox, x, z);
                    if (top < 0) {
                        topSolid[index] = (short) base.topSolidAt(x, z);
                        colors[index] = (byte) base.colorAt(x, z);
                    } else {
                        topSolid[index] = (short) top;
                        colors[index] = (byte) TerrainPalette.colorIndex(top + 1, seaLevel,
                                TerrainPalette.patchNoise(x, z));
                    }
                }
            }
            decorated = new SandboxHeightmap(size, seaLevel, topSolid, colors);
            decoratedBase = base;
            decoratedVersion = version;
            return decorated;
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