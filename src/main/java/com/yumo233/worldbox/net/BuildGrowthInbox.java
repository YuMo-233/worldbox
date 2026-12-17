package com.yumo233.worldbox.net;

import java.util.concurrent.atomic.AtomicReference;

/** 建城生长快照的收件箱：网络线程放最新一份，客户端渲染层在沙盘里取走。 */
public final class BuildGrowthInbox {
    private static final AtomicReference<byte[]> PENDING = new AtomicReference<>();

    private BuildGrowthInbox() {
    }

    public static void offer(byte[] data) {
        if (data != null && data.length > 0) {
            PENDING.set(data);
        }
    }

    /** 有新的就拿走，没有返回 null。 */
    public static byte[] poll() {
        return PENDING.getAndSet(null);
    }

    public static void clear() {
        PENDING.set(null);
    }
}
