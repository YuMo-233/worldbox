package com.yumo233.worldbox.client.ui;

/**
 * 上帝能力在世界里的「单击 / 长按」判定（Item 708）。
 *
 * <p><b>主人要的手感</b>：能力格选中的能力按一下世界就<b>落一次</b>；按住不放就一直落，
 * 像拿笔在地图上画。所以不能「等松开再决定是单击还是长按」—— 那样每次点一下都要等 400ms
 * 才有反应，明明想单击也会觉得黏手。这里的第一下在<b>按下那一刻</b>就发出去，之后按住的每一帧
 * 再看要不要重复：只有真的按够了 {@link #HOLD_MS} 才原地连发，鼠标挪到别的格子则按格落笔。
 *
 * <p><b>为什么单击不会被判成长按</b>：
 * <ul>
 *   <li>第一下在按下时立刻发，不等阈值；</li>
 *   <li>原地连发要同时满足「按住 ≥ {@link #HOLD_MS}」与「距上一次 ≥ {@link #REPEAT_MS}」两条，
 *       所以正常时长（&lt; 400ms）的一下只会落一次；</li>
 *   <li>挪格连发有 {@link #REPEAT_MS} 节流，手抖在同一格来回抖不会刷出一串包；</li>
 *   <li>位移超过 {@link #MOVE_TOLERANCE} 才算「在拖」，只用来分辨「点」与「按住拖」，
 *       不参与发不发。</li>
 * </ul>
 *
 * <p><b>纯数据、不碰 Minecraft 类型</b>：时间由调用方给（{@code Util.getMillis()}），单测直接钉死。
 */
public final class GodHold {

    /** 按住多久之后算「长按」，开始原地连发。 */
    public static final long HOLD_MS = 400L;

    /** 长按期间的重复间隔：约 6.7 次/秒，够连续，又不至于一秒几十包。 */
    public static final long REPEAT_MS = 150L;

    /** 挪多远才算「在拖」（GUI 逻辑像素）；小于这个数仍算按着没动。 */
    public static final double MOVE_TOLERANCE = 3.0D;

    private boolean pressed;
    private long pressedAt;
    private long lastFireAt;
    private double pressX;
    private double pressY;
    private boolean hasCell;
    private int cellX;
    private int cellZ;
    private int fires;
    private boolean moved;

    /**
     * 按下：记一笔，并回答「这一下现在就落吗」。
     *
     * <p>落点已经算出来（{@code hasCell}）就落第一下；射线没打到地面（指天 / 没高度图）先不落，
     * 但按住态照常开始 —— 按着不放再把光标移到地上，第一格就该落笔。</p>
     */
    public boolean press(double guiX, double guiY, int cellX, int cellZ, boolean hasCell, long now) {
        pressed = true;
        pressedAt = now;
        lastFireAt = now;
        pressX = guiX;
        pressY = guiY;
        this.cellX = cellX;
        this.cellZ = cellZ;
        this.hasCell = hasCell;
        fires = 0;
        moved = false;
        if (!hasCell) {
            return false;
        }
        fires = 1;
        return true;
    }

    /**
     * 按住期间的每一帧：回答「这一帧要不要再落一次」。
     *
     * <p>两种落法：挪到新格（画一条线）与原地按住够久（在一个点上连发）。两者共用
     * {@link #REPEAT_MS} 节流，所以一秒最多约 7 次。</p>
     */
    public boolean frame(double guiX, double guiY, int cellX, int cellZ, boolean hasCell, long now) {
        if (!pressed) {
            return false;
        }
        if (!moved
                && (Math.abs(guiX - pressX) > MOVE_TOLERANCE || Math.abs(guiY - pressY) > MOVE_TOLERANCE)) {
            moved = true;
        }
        if (!hasCell) {
            return false;
        }
        boolean newCell = !this.hasCell || cellX != this.cellX || cellZ != this.cellZ;
        if (newCell) {
            // 挪到新格就落（画线 / 扫格子）：这一发不受节流限制，否则快速拖动会整段漏画。
            // 同格的连续发才靠 REPEAT_MS 节流，跟「想单击的一下还是一下」不冲突。
            record(cellX, cellZ, now);
            return true;
        }
        if (now - lastFireAt < REPEAT_MS) {
            return false;
        }
        if (now - pressedAt >= HOLD_MS) {
            record(cellX, cellZ, now);
            return true;
        }
        return false;
    }

    /** 松开：按住态结束，返回按了多久（毫秒），调用方据此打「单击 / 长按」的日志。 */
    public long release(long now) {
        if (!pressed) {
            return 0L;
        }
        long held = Math.max(0L, now - pressedAt);
        pressed = false;
        return held;
    }

    /** 丢掉按住态（离开沙盘 / 界面盖上来 / 取消瞄准）：不落最后一下，也不打日志。 */
    public void drop() {
        pressed = false;
        fires = 0;
    }

    private void record(int cellX, int cellZ, long now) {
        this.cellX = cellX;
        this.cellZ = cellZ;
        this.hasCell = true;
        this.lastFireAt = now;
        this.fires++;
    }

    public boolean pressed() {
        return pressed;
    }

    /** 这一轮按下已经落了几次（日志与判据用）。 */
    public int fires() {
        return fires;
    }

    /** 这一轮按下期间有没有挪过（分辨「点」与「按住拖」）。 */
    public boolean moved() {
        return moved;
    }

    /** 这一轮按下到 {@code now} 是否已经算长按。 */
    public boolean longPress(long now) {
        return pressed && now - pressedAt >= HOLD_MS;
    }
}
