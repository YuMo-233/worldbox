package com.yumo233.worldbox.net;

/**
 * 客户端主线程在包处理任务与刻末之间只保留一份完整快照。
 * 连接和世界使用对象身份区分。独立回执走各自的收件箱。
 */
public final class SimSnapshotInbox {

    private record Pending(Object connection, Object world, SimSnapshot snapshot) {}

    private static Pending pending;

    private SimSnapshotInbox() {}

    public static void offer(Object source, Object connection, Object world, SimSnapshot snapshot) {
        if (source != null && source == connection && world != null && snapshot != null) {
            pending = new Pending(connection, world, snapshot);
        }
    }

    /** 取走最新一份，没有返回 {@code null}。 */
    public static SimSnapshot poll(Object connection, Object world) {
        Pending next = pending;
        pending = null;
        return next != null && next.connection() == connection && next.world() == world
                ? next.snapshot() : null;
    }

    public static void clear() {
        pending = null;
    }
}
