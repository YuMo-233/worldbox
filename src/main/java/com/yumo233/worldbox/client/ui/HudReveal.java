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

    private boolean open;
    private boolean animating;
    private double progress;
    private double from;
    private long startMs;

    /** Advance toward {@code wantOpen}; returns the current progress in [0, 1]. */
    public double update(boolean wantOpen, long nowMs, boolean motion) {
        if (!motion) {
            snap(wantOpen);
            return progress;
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
        progress = shouldOpen ? 1.0d : 0.0d;
    }

    public double progress() {
        return progress;
    }

    public boolean open() {
        return open;
    }
}
