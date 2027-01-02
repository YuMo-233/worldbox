package com.yumo233.worldbox.client.ui;

/**
 * 上帝面板「底部收纳条」纯逻辑（Item 409）—— 全显式常量、无 Minecraft 依赖，单测直接钉死口径。
 *
 * <p>交互：默认面板贴底收起，只露一条 {@link #STRIP_WIDTH}×{@link #STRIP_HEIGHT} 的小条；
 * 指针悬停小条或底部感应区 → 面板弹出。感应区高度 = 小条高度 × {@link #HOT_ZONE_MULT}（3 倍）。
 * 额外做速度/方向预测：指针在更宽的底部走廊里朝小条快速靠近时，临时把感应区放大到
 * {@link #APPROACH_ZONE_HEIGHT}（6 倍小条高），让面板在指针到达小条之前开始弹出。
 * 静止、移开（向上）、横向路过都不得触发预测。</p>
 *
 * <p>动效（docs/ui/design-language.md §5）：弹出 {@link #OPEN_MS} ms、收回 {@link #CLOSE_MS} ms，
 * 均在 80–150 ms 内，硬上限 {@link #HARD_CAP_MS} ms；ease-out、不回弹；
 * 减少动效（{@link #progressAt} 的 motion=false）时直接到位，不插值。</p>
 */
public final class GodDock {

    /** 收纳小条宽（GUI 逻辑像素）。 */
    public static final double STRIP_WIDTH = 128.0;
    /** 收纳小条高；也是点击/悬停目标的基线（≥24px，§8）。 */
    public static final double STRIP_HEIGHT = 24.0;
    /** 普通感应区高度 = 小条高 × 3（验收要求 2–3 倍）。 */
    public static final double HOT_ZONE_MULT = 3.0;
    /** 普通感应区高度（72 px）：从小条底边往上整块底部区域。 */
    public static final double HOT_ZONE_HEIGHT = STRIP_HEIGHT * HOT_ZONE_MULT;
    /** 普通感应区左右比小条多出来的余量。 */
    public static final double HOT_ZONE_SIDE_PAD = 24.0;

    /** 速度预判时临时放大的感应区高度 = 小条高 × 6。 */
    public static final double APPROACH_ZONE_MULT = 6.0;
    /** 临时放大感应区高度（144 px）。 */
    public static final double APPROACH_ZONE_HEIGHT = STRIP_HEIGHT * APPROACH_ZONE_MULT;
    /** 速度预判走廊左右余量。 */
    public static final double APPROACH_LANE_PAD = 24.0;
    /** 触发「接近预测」的最小向下速度（GUI px/s，y 向下为正）。 */
    public static final double APPROACH_MIN_VY = 180.0;
    /** 允许的斜度上限：|vx| ≤ vy × 1.0，横着路过不触发。 */
    public static final double APPROACH_MAX_SLOPE = 1.0;
    /** 预测到达小条的时间视窗（毫秒）：超过这个时间还不算「正在靠近」。 */
    public static final double APPROACH_HORIZON_MS = 350.0;
    /** 预测命中后临时放大区保持多久（毫秒），避免指针继续移动时闪烁。 */
    public static final long APPROACH_LATCH_MS = 400L;

    /** 弹出耗时（80–150 ms 区间内，§5）。 */
    public static final int OPEN_MS = 130;
    /** 收回耗时（80–150 ms 区间内，§5）。 */
    public static final int CLOSE_MS = 125;
    /** 动效硬上限（§5）。 */
    public static final int HARD_CAP_MS = 200;

    /** 回执跟随动画隐藏，底板只需退出视口，额外预留描边与阴影。 */
    public static final double HIDE_CLEARANCE = 4.0;

    private GodDock() {}

    /** 小条矩形：水平对齐面板中心，夹在视口左右留白内，贴底（底边距同面板 BOTTOM_INSET）。 */
    public static GodPanelLayout.Box stripBox(GodPanelLayout.Box placed, int viewportWidth, int viewportHeight) {
        double x = placed.centerX() - STRIP_WIDTH / 2.0;
        double min = GodPanelLayout.EDGE;
        double max = viewportWidth - GodPanelLayout.EDGE - STRIP_WIDTH;
        if (max < min) {
            x = min;
        } else {
            x = Math.max(min, Math.min(max, x));
        }
        double y = viewportHeight - GodPanelLayout.BOTTOM_INSET - STRIP_HEIGHT;
        return new GodPanelLayout.Box(x, y, STRIP_WIDTH, STRIP_HEIGHT);
    }

    static GodPanelLayout.Box avoidCard(GodPanelLayout.Box strip, GodPanelLayout.Box card, int width) {
        if (card == null || !strip.overlaps(card)) return strip;
        double left = card.x() - GodPanelLayout.GAP - strip.w();
        double right = card.right() + GodPanelLayout.GAP;
        if (left >= GodPanelLayout.EDGE && (right + strip.w() > width - GodPanelLayout.EDGE
                || strip.x() - left <= right - strip.x())) {
            return new GodPanelLayout.Box(left, strip.y(), strip.w(), strip.h());
        }
        if (right + strip.w() <= width - GodPanelLayout.EDGE) {
            return new GodPanelLayout.Box(right, strip.y(), strip.w(), strip.h());
        }
        return strip;
    }

    /** 普通感应区：高度 3× 小条高，覆盖整个底部带并向左右各多 {@link #HOT_ZONE_SIDE_PAD}。 */
    public static GodPanelLayout.Box hotZone(GodPanelLayout.Box strip, int viewportHeight) {
        return new GodPanelLayout.Box(strip.x() - HOT_ZONE_SIDE_PAD,
                viewportHeight - HOT_ZONE_HEIGHT,
                strip.w() + 2.0 * HOT_ZONE_SIDE_PAD,
                HOT_ZONE_HEIGHT);
    }

    /** 速度预判时临时放大的走廊：高度 6× 小条高、左右各多 {@link #APPROACH_LANE_PAD}。 */
    public static GodPanelLayout.Box approachZone(GodPanelLayout.Box strip, int viewportHeight) {
        return new GodPanelLayout.Box(strip.x() - APPROACH_LANE_PAD,
                viewportHeight - APPROACH_ZONE_HEIGHT,
                strip.w() + 2.0 * APPROACH_LANE_PAD,
                APPROACH_ZONE_HEIGHT);
    }

    /** 点是否在矩形内（边界算在内）。 */
    public static boolean inside(GodPanelLayout.Box box, double px, double py) {
        return px >= box.x() && px <= box.right() && py >= box.y() && py <= box.bottom();
    }

    /** 指针在普通感应区里（悬停即弹出）。 */
    public static boolean inHotZone(double px, double py, GodPanelLayout.Box strip, int viewportHeight) {
        return inside(hotZone(strip, viewportHeight), px, py);
    }

    /** 只在面板露出时接管指针，包括工具间的空白。向下收起后必须让地图重新可点。 */
    public static boolean overPanel(double px, double py, GodPanelLayout.Box placed, double progress) {
        if (placed == null || progress <= 0) return false;
        return overPanel(px, py, placed, progress, GodPanelLayout.BOTTOM_INSET);
    }

    static boolean overPanel(double px, double py, GodPanelLayout.Box placed, double progress, double bottom) {
        return placed != null && progress > 0 && inside(placed, px, py - dockShift(progress, placed.h(), bottom));
    }

    /** 指针在临时放大的走廊里。 */
    public static boolean inApproachZone(double px, double py, GodPanelLayout.Box strip, int viewportHeight) {
        return inside(approachZone(strip, viewportHeight), px, py);
    }

    /**
     * 速度/方向预测：指针在普通感应区<b>上方</b>的临时走廊内，正朝小条快速靠近，
     * 且按当前速度/方向能在 {@link #APPROACH_HORIZON_MS} 内到达小条、落点在走廊内。
     *
     * <p>静止（vy≈0）、移开（vy<0）、横向路过（|vx| 相对 vy 太大或 vy 不够）一律返回 false。</p>
     *
     * @param vx 水平速度（GUI px/s，向右为正）
     * @param vy 垂直速度（GUI px/s，向下为正）
     */
    public static boolean predictsApproach(double px, double py, double vx, double vy,
                                          GodPanelLayout.Box strip, int viewportHeight) {
        // 已经在普通感应区里就交给普通悬停，不再重复预测
        if (py >= viewportHeight - HOT_ZONE_HEIGHT) {
            return false;
        }
        if (!inApproachZone(px, py, strip, viewportHeight)) {
            return false;
        }
        if (!(vy >= APPROACH_MIN_VY)) {
            return false;
        }
        if (Math.abs(vx) > vy * APPROACH_MAX_SLOPE) {
            return false;
        }
        double timeToStrip = (strip.y() - py) / vy;
        if (timeToStrip < 0 || timeToStrip * 1000.0 > APPROACH_HORIZON_MS) {
            return false;
        }
        double landingX = px + vx * timeToStrip;
        double laneLeft = strip.x() - APPROACH_LANE_PAD;
        double laneRight = strip.right() + APPROACH_LANE_PAD;
        return landingX >= laneLeft && landingX <= laneRight;
    }

    /** 标准 ease-out（三次）：t∈[0,1] 单调递增到 1，不超调、不回弹。 */
    public static double easeOutCubic(double t) {
        double c = Math.max(0.0, Math.min(1.0, t));
        double inv = 1.0 - c;
        return 1.0 - inv * inv * inv;
    }

    /**
     * 当前进度：motion=false 时直接返回目标值（减少动效 → 瞬切）；
     * 否则按 duration 做 ease-out 插值，到点精确落在 target。
     */
    public static double progressAt(double from, double to, double elapsedMs, double durationMs, boolean motion) {
        if (!motion || durationMs <= 0) {
            return to;
        }
        if (elapsedMs <= 0) {
            return from;
        }
        if (elapsedMs >= durationMs) {
            return to;
        }
        return from + (to - from) * easeOutCubic(elapsedMs / durationMs);
    }

    /** 动效是否已结束（减少动效时永远算立即结束）。 */
    public static boolean motionComplete(double elapsedMs, double durationMs, boolean motion) {
        return !motion || durationMs <= 0 || elapsedMs >= durationMs;
    }

    /** 为聊天框让位时，收起位移也要包含面板额外抬高的距离。 */
    public static double dockShift(double progress, double panelHeight, double baseBottom) {
        double p = Math.max(0.0, Math.min(1.0, progress));
        return (1.0 - p) * (panelHeight + HIDE_CLEARANCE + Math.max(0, baseBottom - GodPanelLayout.BOTTOM_INSET));
    }

    /** 面板 inline bottom：正常落点 bottom 再减去收起位移（CSS bottom 向下为负）。 */
    public static double bottomOffset(double baseBottom, double progress, double panelHeight) {
        return baseBottom - dockShift(progress, panelHeight, baseBottom);
    }

    /** 动画末端底板不足半条把手高时，直接交给收纳条，避免底缘空一帧。 */
    public static boolean stripVisible(boolean dockEnabled, double progress) {
        return dockEnabled && progress <= 0.20;
    }
}
