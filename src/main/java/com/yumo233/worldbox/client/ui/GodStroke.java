package com.yumo233.worldbox.client.ui;

import com.yumo233.worldbox.god.GodActionKind;

/** 一次按住的释放节奏。只有笔刷能在这次按住期间重复释放。 */
final class GodStroke {
    private GodActionKind kind;
    private boolean applied;
    private long lastAt;
    private int lastX;
    private int lastZ;

    static boolean terrain(GodActionKind kind) {
        return kind == GodActionKind.SCULPT_RAISE || kind == GodActionKind.SCULPT_LOWER
                || kind == GodActionKind.SCULPT_FLATTEN;
    }

    static boolean usesPoint(GodActionKind kind) {
        return brush(kind) || kind == GodActionKind.SETTLE;
    }

    static boolean brush(GodActionKind kind) {
        return terrain(kind) || (kind != null && kind.group() == GodActionKind.Group.DISASTER);
    }

    void begin(GodActionKind kind) {
        this.kind = kind;
        applied = false;
    }

    void end() {
        kind = null;
    }

    boolean active() {
        return kind != null;
    }

    boolean ready(long now, int radius) {
        return active() && (!applied || (brush(kind) && now - lastAt >= intervalMs(radius)));
    }

    boolean applyAt(int x, int z, long now, int radius) {
        if (!ready(now, radius)) {
            return false;
        }
        if (applied) {
            int spacing = spacing(radius);
            long dx = (long) x - lastX;
            long dz = (long) z - lastZ;
            if (dx * dx + dz * dz < (long) spacing * spacing) {
                return false;
            }
        }
        applied = true;
        lastAt = now;
        lastX = x;
        lastZ = z;
        return true;
    }

    private long intervalMs(int radius) {
        if (terrain(kind)) {
            // 半径越大，每包修改的列越多，给服务端留出铺地形的时间。
            return 100L + (long) radius * radius / 32L;
        }
        return switch (kind) {
            case DISASTER_FIRE -> 250L;
            case DISASTER_PLAGUE, DISASTER_QUAKE -> 500L;
            default -> 0L;
        };
    }

    private int spacing(int radius) {
        if (terrain(kind)) {
            return Math.max(1, radius / 4);
        }
        return switch (kind) {
            case DISASTER_PLAGUE -> 24;
            case DISASTER_QUAKE -> 8;
            default -> 3;
        };
    }
}
