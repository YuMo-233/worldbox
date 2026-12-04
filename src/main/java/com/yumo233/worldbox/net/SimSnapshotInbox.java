package com.yumo233.worldbox.net;

import java.util.concurrent.atomic.AtomicReference;

/**
 * 收包的线程 → 渲染帧的桥：网络线程把最新快照丢进 {@link #PENDING}，
 * 客户端每帧 {@link #poll()} 一次取走。
 *
 * <p>和 M1 高度图的 {@code FarTerrainInbox} 一个套路：只留最新一份，
 * 渲染线程读到的永远是新的，也不会因为收得快而排队卡帧。</p>
 */
public final class SimSnapshotInbox {

    private static final AtomicReference<SimSnapshot> PENDING = new AtomicReference<>();

    private SimSnapshotInbox() {}

    public static void offer(SimSnapshot snapshot) {
        if (snapshot != null) {
            PENDING.set(snapshot);
        }
    }

    /** 取走最新一份，没有返回 {@code null}。 */
    public static SimSnapshot poll() {
        return PENDING.getAndSet(null);
    }

    public static void clear() {
        PENDING.set(null);
    }
}