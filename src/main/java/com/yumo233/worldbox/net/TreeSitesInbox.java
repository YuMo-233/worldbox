package com.yumo233.worldbox.net;

import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * 网络线程 → 客户端主循环的树位置表交接（同 {@code FarTerrainInbox} 的思路）。
 *
 * <p>区块一批批加载，树表也就一批批到；客户端每帧取空队列再合并，主线程不碰网络线程。</p>
 */
public final class TreeSitesInbox {
    private static final ConcurrentLinkedQueue<TreeSitesPayload> PENDING = new ConcurrentLinkedQueue<>();

    private TreeSitesInbox() {}

    public static void offer(TreeSitesPayload payload) {
        if (payload != null) {
            PENDING.add(payload);
        }
    }

    public static TreeSitesPayload poll() {
        return PENDING.poll();
    }

    public static void clear() {
        PENDING.clear();
    }
}
