package com.yumo233.worldbox.far;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.sandbox.SandboxHeightmap;
import com.yumo233.worldbox.sandbox.SandboxParams;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

/**
 * 服务端把沙盘高度图发给客户端：{@code /worldbox enter} 时算一次、压缩一次、分片发一次。
 *
 * <p>高度图是确定性算出来的（同一个世界每次进同一个结果），所以按 {@code (size, seaLevel)}
 * 缓存，玩家反复进出沙盘只算一次；世界重启时清缓存。</p>
 */
public final class SandboxHeightmapSender {
    private static final AtomicInteger TRANSFER_IDS = new AtomicInteger();
    private static final Object CACHE_LOCK = new Object();
    private static int cachedSize = -1;
    private static int cachedSeaLevel = -1;
    private static SandboxHeightmap cached;

    private SandboxHeightmapSender() {}

    /**
     * 把整张高度图发给一个玩家。玩家不在沙盘里就直接不发。
     *
     * @return 这次实际发送的信息（给日志和调试用），没发返回 {@code null}
     */
    public static SendReport send(ServerLevel sandbox, ServerPlayer player) {
        if (sandbox == null || player == null) {
            return null;
        }
        int size = SandboxParams.get().size();
        int seaLevel = SandboxParams.get().seaLevel();

        long generateStart = System.nanoTime();
        SandboxHeightmap map = cacheGet(size, seaLevel, () -> SandboxHeightmapFactory.build(sandbox, size, seaLevel));
        long generateNanos = System.nanoTime() - generateStart;

        long encodeStart = System.nanoTime();
        byte[] compressed = map.encode();
        long encodeNanos = System.nanoTime() - encodeStart;

        int rawBytes = map.rawByteSize();
        int partCount = Math.max(1, (compressed.length + SandboxHeightmapPayload.MAX_PART_BYTES - 1)
                / SandboxHeightmapPayload.MAX_PART_BYTES);
        int transferId = TRANSFER_IDS.incrementAndGet();
        for (int i = 0; i < partCount; i++) {
            int start = i * SandboxHeightmapPayload.MAX_PART_BYTES;
            int end = Math.min(compressed.length, start + SandboxHeightmapPayload.MAX_PART_BYTES);
            byte[] part = new byte[end - start];
            System.arraycopy(compressed, start, part, 0, part.length);
            PacketDistributor.sendToPlayer(player,
                    new SandboxHeightmapPayload(transferId, i, partCount, compressed.length, part));
        }

        WorldBoxMod.LOGGER.info("[worldbox] 高度图发给 {}：{}×{}，原始 {} 字节 → 压缩 {} 字节（{}%，{} 片），生成 {} ms，打包 {} ms",
                player.getGameProfile().getName(), size, size, rawBytes, compressed.length,
                rawBytes == 0 ? "0.0" : String.format(java.util.Locale.ROOT, "%.1f",
                        compressed.length * 100.0d / rawBytes), partCount,
                generateNanos / 1_000_000L, encodeNanos / 1_000_000L);
        return new SendReport(size, seaLevel, rawBytes, compressed.length, partCount,
                generateNanos, encodeNanos);
    }

    /** 世界重启时清缓存（尺寸可能跟着配置变）。 */
    public static void invalidateCache() {
        synchronized (CACHE_LOCK) {
            cached = null;
            cachedSize = -1;
            cachedSeaLevel = -1;
        }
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
            return map;
        }
    }

    /** 一次发送的信息，日志和调试用。 */
    public record SendReport(int size, int seaLevel, int rawBytes, int compressedBytes, int partCount,
                             long generateNanos, long encodeNanos) {}
}
