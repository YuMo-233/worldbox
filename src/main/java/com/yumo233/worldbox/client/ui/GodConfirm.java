package com.yumo233.worldbox.client.ui;

import java.util.Locale;

import com.yumo233.worldbox.god.GodActionKind;

/**
 * 破坏类能力的<b>二次确认</b>状态机（Item 261）：第一次点世界只弹确认条，点「确认」才执行。
 *
 * <p><b>为什么破坏类要确认</b>：放火 / 瘟疫 / 地震 / 建城 / 进攻按下去就落，没有回滚
 * （{@code SculptUndoStack} 只记捏地形），误点一次就是永久损失。捏地形仍是一点就动手
 * （有撤销兜底）。</p>
 *
 * <p><b>状态机</b>（照 {@code client.setup.PlacementConfirm} 的结构抄一遍，那边是放置确认）：</p>
 * <pre>
 *   IDLE --左键落点(破坏类)--> PENDING（记下能力与落点，什么都不执行）
 *   PENDING --点「确认」-----> IDLE + 返回 actionId（调用方发一次动作包）
 *   PENDING --点「取消」-----> IDLE（什么都不发）
 *   PENDING --8 秒无操作---> IDLE（什么都不发）
 * </pre>
 *
 * <p><b>纯 Java</b>：不 import 任何 {@code net.minecraft} / AUI 类型，JUnit 直接驱动；
 * 画条与点中判定在 {@link GodAim}（它本来就负责瞄准态的绘制与输入），几何由 {@link #layout}
 * 按视口算好，判据与实现读同一份。</p>
 */
public final class GodConfirm {

    /** 确认窗口：8 秒不动就作废（主人定的口径，别改小 —— 手慢一点就白点两下）。 */
    public static final long TTL_MS = 8000L;

    /** 确认条的点中结果。 */
    public static final int HIT_NONE = 0;
    /** 点在「确认」上。 */
    public static final int HIT_OK = 1;
    /** 点在「取消」上。 */
    public static final int HIT_CANCEL = 2;

    private static boolean pending;
    private static String actionId = "";
    private static int cellX;
    private static int cellZ;
    private static long requestedAt;

    private GodConfirm() {}

    /** 该能力要不要先确认：破坏类（放火 / 瘟疫 / 地震 / 建城 / 进攻）要，捏地形与视角不要。 */
    public static boolean needsConfirm(GodActionKind kind) {
        if (kind == null) {
            return false;
        }
        return switch (kind) {
            case DISASTER_FIRE, DISASTER_PLAGUE, DISASTER_QUAKE, SETTLE, ORDER_ATTACK -> true;
            default -> false;
        };
    }

    /** 挂起一次确认：记下「哪个能力、打哪一格、什么时候点的」，<b>不执行</b>。 */
    public static void request(GodActionKind kind, int x, int z, long now) {
        pending = true;
        actionId = kind == null ? "" : kind.id();
        cellX = x;
        cellZ = z;
        requestedAt = now;
    }

    public static boolean pending() {
        return pending;
    }

    public static String actionId() {
        return pending ? actionId : "";
    }

    public static int cellX() {
        return cellX;
    }

    public static int cellZ() {
        return cellZ;
    }

    /** 还剩多少毫秒（挂起中才有意义；已过期返回 0）。 */
    public static long remainingMs(long now) {
        if (!pending) {
            return 0L;
        }
        long left = TTL_MS - (now - requestedAt);
        return Math.max(0L, left);
    }

    /**
     * 超时检查（每帧调一次）。
     *
     * @return {@code true} = 这一次真的因超时被丢弃（调用方据此打一行日志）
     */
    public static boolean tick(long now) {
        if (!pending || remainingMs(now) > 0L) {
            return false;
        }
        pending = false;
        actionId = "";
        return true;
    }

    /**
     * 点「确认」。
     *
     * @return 要执行的能力协议值；没有挂起（或已过期）返回 {@code null}，调用方什么都不发
     */
    public static String confirm(long now) {
        if (!pending || remainingMs(now) <= 0L) {
            pending = false;
            actionId = "";
            return null;
        }
        String fired = actionId;
        pending = false;
        actionId = "";
        return fired;
    }

    /** 点「取消」/ 离开沙盘：丢掉这一次，什么都不发。 */
    public static void cancel() {
        pending = false;
        actionId = "";
    }

    // ---------------------------------------------------------------- 版面（纯几何）

    /** 一个 GUI 矩形（逻辑像素，左上原点的宽高）。 */
    public record Rect(double x, double y, double w, double h) {

        /** 点在矩形里没。 */
        public boolean has(double guiX, double guiY) {
            return guiX >= x && guiX <= x + w && guiY >= y && guiY <= y + h;
        }

        /** 中心横坐标（判据对账用）。 */
        public double centerX() {
            return x + w / 2.0D;
        }

        /** 中心纵坐标。 */
        public double centerY() {
            return y + h / 2.0D;
        }

        /** 一行读数 {@code (x,y,w,h)}，日志与门禁读它。 */
        public String text() {
            return String.format(Locale.ROOT, "(%.0f,%.0f,%.0f,%.0f)", x, y, w, h);
        }
    }

    /** 确认条的三个矩形：整条、确认键、取消键。 */
    public record Layout(Rect bar, Rect ok, Rect cancel) {}

    /**
     * 按视口算版面：条贴在屏幕<b>上方的空白带</b>居中（上帝面板贴左下角、状态条贴顶，
     * 中间那条带没有 HUD —— 条压在左下会跟面板按钮抢点击），确认键在右、取消键在左。
     *
     * <p>尺寸取整到像素，任何视口都不会越界（宽取 {@code min(240, 视口宽 - 16)}）。</p>
     */
    public static Layout layout(int viewportWidth, int viewportHeight) {
        double width = Math.min(240.0D, Math.max(120.0D, viewportWidth - 16.0D));
        double height = 30.0D;
        double x = Math.max(8.0D, (viewportWidth - width) / 2.0D);
        double y = viewportHeight >= 120.0D ? 52.0D : Math.max(8.0D, viewportHeight - height - 8.0D);
        Rect bar = new Rect(x, y, width, height);
        double buttonWidth = 54.0D;
        double buttonHeight = 14.0D;
        double buttonY = y + height - buttonHeight - 4.0D;
        Rect cancel = new Rect(x + 8.0D, buttonY, buttonWidth, buttonHeight);
        Rect ok = new Rect(x + width - buttonWidth - 8.0D, buttonY, buttonWidth, buttonHeight);
        return new Layout(bar, ok, cancel);
    }

    /** 点中了条上的哪个键（先判两个键，再判整条 = 吃掉但不办事，避免点穿到世界）。 */
    public static int hit(Layout layout, double guiX, double guiY) {
        if (layout == null) {
            return HIT_NONE;
        }
        if (layout.ok().has(guiX, guiY)) {
            return HIT_OK;
        }
        if (layout.cancel().has(guiX, guiY)) {
            return HIT_CANCEL;
        }
        return HIT_NONE;
    }

    /** 一行读数（日志 / 状态命令读它）。 */
    public static String status() {
        if (!pending) {
            return "待确认=off";
        }
        return String.format(Locale.ROOT, "待确认=on 能力=%s 落点=(%d,%d)", actionId, cellX, cellZ);
    }
}