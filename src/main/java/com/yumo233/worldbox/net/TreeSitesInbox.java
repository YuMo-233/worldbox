package com.yumo233.worldbox.net;

import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;

import com.yumo233.worldbox.net.TreeSitesPayload.ChunkSites;

/** 客户端主线程按收包顺序缓冲当局的区块树表。 */
public final class TreeSitesInbox {
    private static final Long2ObjectLinkedOpenHashMap<ChunkSites> PENDING = new Long2ObjectLinkedOpenHashMap<>();
    private static long boardId;

    private TreeSitesInbox() {}

    public static long boardId() {
        return boardId;
    }

    public static boolean acceptBoard(long board) {
        if (board <= 0 || board < boardId) return false;
        if (board > boardId) {
            boardId = board;
            PENDING.clear();
        }
        return true;
    }

    public static void offer(TreeSitesPayload payload) {
        if (payload != null && acceptBoard(payload.boardId())) {
            for (ChunkSites chunk : payload.chunks()) {
                long key = ((long) chunk.x() << 32) | (chunk.z() & 0xFFFFFFFFL);
                PENDING.put(key, chunk);
            }
        }
    }

    public static ChunkSites poll() {
        return PENDING.isEmpty() ? null : PENDING.removeFirst();
    }

    public static void clear() {
        boardId = 0;
        PENDING.clear();
    }
}
