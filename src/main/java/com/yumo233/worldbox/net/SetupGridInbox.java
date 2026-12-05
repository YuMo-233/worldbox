package com.yumo233.worldbox.net;

import java.util.concurrent.atomic.AtomicReference;

/**
 * 收包的线程 → 渲染帧的桥：网络线程把最新一份选点栅格丢进 {@link #PENDING}，
 * 客户端每帧 {@link #poll()} 一次取走。只留最新一份，不排队。
 */
public final class SetupGridInbox {

    private static final AtomicReference<SetupGridPayload> PENDING = new AtomicReference<>();

    private SetupGridInbox() {}

    public static void offer(SetupGridPayload payload) {
        if (payload != null) {
            PENDING.set(payload);
        }
    }

    /** 取走最新一份，没有返回 {@code null}。 */
    public static SetupGridPayload poll() {
        return PENDING.getAndSet(null);
    }

    public static void clear() {
        PENDING.set(null);
    }
}
