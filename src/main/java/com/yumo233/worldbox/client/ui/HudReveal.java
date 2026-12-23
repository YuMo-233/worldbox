package com.yumo233.worldbox.client.ui;

/**
 * HUD hover/focus reveal progress (Item 408): one 140ms ease-out ramp, no bounce.
 *
 * <p>The animation is driven from Java every client tick because AUI's CSS transitions
 * do not animate on this client. Reduced motion snaps straight to 0 or 1.</p>
 */
public final class HudReveal {
    /** 140ms is inside the design language's 80-150ms feedback band and below the 200ms cap. */
    public static final long DURATION_MS = 140L;

    /** Item 415 视觉证据探针：把进度钉死在 [0,1] 的指定值，方便云端拍「展开中/收起中」中间帧。
     *  只在动效开启时生效（减少动效下 update() 先走 snap，探针被忽略，正好证明 0ms 回退）；
     *  负值 = 不冻结。正常游玩恒为负，行为不变。 */
    private static double probeHold = -1.0d;

    private boolean open;
    private boolean animating;
    private boolean frozen;
    private double progress;
    private double from;
    private long startMs;

    /** Advance toward {@code wantOpen}; returns the current progress in [0, 1]. */
    public double update(boolean wantOpen, long nowMs, boolean motion) {
        if (!motion) {
            snap(wantOpen);
            return progress;
        }
        if (probeHold >= 0.0d && wantOpen) {
            // 探针冻结：只在试图展开（wantOpen）时把进度钉死，拍中间帧用；不推进 ramp。
            open = true;
            from = probeHold;
            startMs = nowMs;
            animating = false;
            frozen = true;
            progress = probeHold;
            return progress;
        }
        // 解除冻结：以冻结时的进度为起点续跑，避免还停在中间值（如 0.5）时卡死不动。
        if (frozen) {
            frozen = false;
            from = progress;
            startMs = nowMs;
            animating = true;
        }
        if (wantOpen != open) {
            open = wantOpen;
            from = progress;
            startMs = nowMs;
            animating = true;
        }
        if (!animating) {
            return progress;
        }
        long elapsed = Math.max(0L, nowMs - startMs);
        double t = Math.min(1.0d, (double) elapsed / (double) DURATION_MS);
        double eased = 1.0d - Math.pow(1.0d - t, 3.0d);
        progress = from + ((open ? 1.0d : 0.0d) - from) * eased;
        if (t >= 1.0d) {
            progress = open ? 1.0d : 0.0d;
            animating = false;
        }
        return progress;
    }

    /** Jump to the end state with no animation (reduced motion / document rebuild). */
    public void snap(boolean shouldOpen) {
        open = shouldOpen;
        animating = false;
        frozen = false;
        progress = shouldOpen ? 1.0d : 0.0d;
    }

    /** Item 415 视觉证据探针：设置 / 解除进度冻结（负值解除）。静态、跨实例共享——
     *  云端拍图只 hover 一个目标，其余目标 wantOpen=false，不受影响。 */
    public static void holdProbe(double progress) {
        probeHold = progress;
    }

    public double progress() {
        return progress;
    }

    public boolean open() {
        return open;
    }
}
