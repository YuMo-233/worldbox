package com.yumo233.worldbox.far;

import java.util.concurrent.atomic.AtomicReference;

/**
 * 网络线程 → 客户端主循环的一次性交接。
 *
 * <p>网络包里拼好的压缩高度图先丢在这儿，客户端渲染循环每帧取一次：
 * 取到就交给后台线程解包建网格，主线程不干重活。</p>
 *
 * <p>故意做成最简单的「最新一张覆盖旧的」：重进沙盘时旧的没用了，没必要排队。</p>
 */
public final class FarTerrainInbox {
    private static final AtomicReference<byte[]> PENDING = new AtomicReference<>();

    private FarTerrainInbox() {}

    /** 放一张压缩高度图进来（新图顶掉还没被取走的旧图）。 */
    public static void offer(byte[] compressed) {
        if (compressed != null && compressed.length > 0) {
            PENDING.set(compressed);
        }
    }

    /** 取走当前待处理的压缩高度图，没有就 null。 */
    public static byte[] poll() {
        return PENDING.getAndSet(null);
    }

    /** 丢掉还没处理的。 */
    public static void clear() {
        PENDING.set(null);
    }
}
