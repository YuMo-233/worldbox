package com.yumo233.worldbox.net;

import java.util.concurrent.atomic.AtomicReference;

/**
 * 收包的线程 → 渲染帧的桥：网络线程把最新一份外交面板状态丢进来，客户端每帧取一次。
 * 只留最新一份，不排队（信箱是全量重画，旧包没有价值）。
 */
public final class DiplomacyInbox {

    private static final AtomicReference<DiplomacyViewPayload> PENDING = new AtomicReference<>();

    private DiplomacyInbox() {}

    public static void offer(DiplomacyViewPayload payload) {
        if (payload != null) {
            PENDING.set(payload);
        }
    }

    /** 取走最新一份，没有返回 {@code null}。 */
    public static DiplomacyViewPayload poll() {
        return PENDING.getAndSet(null);
    }

    public static void clear() {
        PENDING.set(null);
    }
}
