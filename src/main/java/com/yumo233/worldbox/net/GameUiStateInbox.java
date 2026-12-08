package com.yumo233.worldbox.net;

import java.util.concurrent.atomic.AtomicReference;

/**
 * 收包的线程 → 渲染帧的桥：网络线程把最新一份对局界面状态丢进 {@link #PENDING}，
 * 客户端每帧 {@link #poll()} 一次取走。只留最新一份，不排队。
 */
public final class GameUiStateInbox {

    private static final AtomicReference<GameUiStatePayload> PENDING = new AtomicReference<>();

    private GameUiStateInbox() {}

    public static void offer(GameUiStatePayload payload) {
        if (payload != null) {
            PENDING.set(payload);
        }
    }

    /** 取走最新一份，没有返回 {@code null}。 */
    public static GameUiStatePayload poll() {
        return PENDING.getAndSet(null);
    }

    public static void clear() {
        PENDING.set(null);
    }
}
