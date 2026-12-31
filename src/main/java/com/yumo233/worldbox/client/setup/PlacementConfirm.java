package com.yumo233.worldbox.client.setup;

/**
 * 放营地的二次确认状态机（ADR 0021）：自由鼠标点确定，准星模式再点同一方块确认。
 *
 * <p>纯状态，不引用任何 {@code net.minecraft} 类，JUnit 直接驱动。真正的发包在
 * {@link PlacementInput#confirmPending()}：只有 {@link #confirm()} 返回 {@code true}
 * 那一次才会发 {@code PlaceTribePayload}，重新选点不会发包。</p>
 *
 * <pre>
 *   IDLE --单击(任何悬停格)--> PREVIEW（落点=单击格，合法性随行）
 *   PREVIEW --单击别的格-----> PREVIEW（预览框挪过去，仍然不建）
 *   PREVIEW --确定且合法-----> IDLE + 返回 true（调用方发一次包）
 *   PREVIEW --确定但不合法---> PREVIEW + 返回 false（什么都不发）
 *   PREVIEW --ESC / 右键短按-> IDLE（什么都不建）
 * </pre>
 */
public final class PlacementConfirm {

    public enum Stage { IDLE, PREVIEW }

    private static Stage stage = Stage.IDLE;
    private static int x;
    private static int z;
    private static boolean legal;
    /** 每次预览变化 +1，给预览框的重建签名用。 */
    private static long revision;

    private PlacementConfirm() {}

    /** 当前阶段（{@code IDLE} = 还没点选落点）。 */
    public static Stage stage() {
        return stage;
    }

    /** 有没有一个等着确认的落点。 */
    public static boolean previewing() {
        return stage == Stage.PREVIEW;
    }

    /** 预览落点 X（未预览时是上一次的残留值，调用方先判 {@link #previewing()}）。 */
    public static int x() {
        return x;
    }

    /** 预览落点 Z。 */
    public static int z() {
        return z;
    }

    /** 预览落点当前合不合法（非法也能预览，但不能确定）。 */
    public static boolean legal() {
        return legal;
    }

    /** 比较实际方块坐标，同一可建栅格内的相邻方块仍是不同落点。 */
    static boolean repeatConfirms(boolean grabbed, int hitX, int hitZ, boolean stillLegal) {
        return grabbed && previewing() && legal && stillLegal && x == hitX && z == hitZ;
    }

    public static long revision() {
        return revision;
    }

    /**
     * 左键单击：把预览框挪到 ({@code x}, {@code z})，<b>不建任何东西</b>。
     *
     * @param legal 这一格当前的合法性（来自服务端下发的栅格）
     */
    public static void click(int x, int z, boolean legal) {
        stage = Stage.PREVIEW;
        PlacementConfirm.x = x;
        PlacementConfirm.z = z;
        PlacementConfirm.legal = legal;
        revision++;
    }

    /**
     * 点「确定」：只有「在预览 + 落点合法」才成立。
     *
     * @return {@code true} = 这一次确认有效，调用方负责发一次放置包；状态随即回到 IDLE
     */
    public static boolean confirm() {
        if (stage != Stage.PREVIEW || !legal) {
            return false;
        }
        reset();
        return true;
    }

    /** ESC / 右键短按：丢掉预览，什么都不建。 */
    public static void cancel() {
        reset();
    }

    /** 退出选点模式 / 离开世界时清干净。 */
    public static void reset() {
        stage = Stage.IDLE;
        legal = false;
        revision++;
    }
}
