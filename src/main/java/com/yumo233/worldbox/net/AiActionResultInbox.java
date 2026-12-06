package com.yumo233.worldbox.net;

import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * 服务端回执 → 渲染帧的桥：网络线程把每条 {@link AiActionResultPayload} 丢进 {@link #PENDING}，
 * 客户端每 tick {@link #poll()} 取走。
 *
 * <p>跟 {@link SimSnapshotInbox} 一个套路，但这里<b>排队</b>不丢：一次对话模型最多连调四个工具，
 * 每条都要对上号（actionId），丢一条那个工具就等到超时。队列长度有上限，防恶意刷。</p>
 */
public final class AiActionResultInbox {

    /** 队列里最多存多少条回执（超出丢掉最旧的，并记日志）。 */
    public static final int MAX_PENDING = 32;

    private static final Queue<AiActionResultPayload> PENDING = new ConcurrentLinkedQueue<>();

    private AiActionResultInbox() {}

    public static void offer(AiActionResultPayload result) {
        if (result == null) {
            return;
        }
        PENDING.add(result);
        while (PENDING.size() > MAX_PENDING) {
            PENDING.poll();
        }
    }

    /** 取走最早一条，没有返回 {@code null}。 */
    public static AiActionResultPayload poll() {
        return PENDING.poll();
    }

    public static int size() {
        return PENDING.size();
    }

    public static void clear() {
        PENDING.clear();
    }
}
