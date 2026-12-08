package com.yumo233.worldbox.client.ui;

/**
 * AUI HUD 的界面缩放补偿（item 117）。这里只放纯算术，不碰 Minecraft / AUI 类，
 * 这样在普通 JUnit 里就能直接测（门禁 G181），也方便别的地方复用同一套公式。
 *
 * <p>口径（2026-12-06 主人定）：1 个 CSS px 永远等于 1 个 GUI px，HUD 的大小靠 CSS 里的
 * 原版控件尺寸锚定（字号 9px、状态条 22px、面板 176px），<b>不自己乘倍率</b>。
 * 只有一处必须补偿：AUI 1.3.2 的 gui 模式把文档档位夹在 5（{@code ApricityViewport.gui()}
 * 里的 {@code min(actualGuiScale, 5)}），N &gt; 5 档时 HUD 只有原版 GUI 的 5/N 大，
 * 所以要按 N/5 放大回来：</p>
 *
 * <pre>
 *   layout      = (screen / 5) / (N / 5) = screen / N   ← 正好等于原版 GUI 视口
 *   renderScale = (5 / N) * (N / 5)      = 1
 * </pre>
 *
 * <p>N ≤ 5 时原版自己就够用，返回 1.0（顺手把上次大屏跑下来的残留 zoom 拨回去）。
 * {@code max-zoom=4} 只覆盖到 20 档，20 档以上在这里夹住。</p>
 */
public final class AuiHudScale {

    /** AUI 1.3.2 的 gui 模式最多按 5 档排版（{@code ApricityViewport#MAX_DOCUMENT_GUI_SCALE}）。 */
    public static final int AUI_MAX_DOCUMENT_GUI_SCALE = 5;

    /** 页面 meta 里写的 {@code max-zoom=4}：补偿倍数超过它会被 AUI 夹回去，所以这里也夹住。 */
    public static final double MAX_COMPENSATING_ZOOM = 4.0d;

    /** 未选中时用的占位形态名：不进形态表，只让 CSS 挂上 {@code form-hidden} 把整块收掉。 */
    public static final String HIDDEN_FORM = "hidden";

    private AuiHudScale() {}

    /**
     * GUI 缩放 N 档时，HUD 文档要放大多少倍，才能让 1 个 CSS px 仍然等于 1 个 GUI px。
     *
     * @param guiScale 原版界面缩放档位（0 / 负数按 1 档算）
     */
    public static double compensatingZoom(int guiScale) {
        int scale = Math.max(1, guiScale);
        double wanted = Math.max(1.0d, scale / (double) AUI_MAX_DOCUMENT_GUI_SCALE);
        return Math.min(MAX_COMPENSATING_ZOOM, wanted);
    }

    /**
     * 需要按预算定尺寸的三块浮层（item 160）。status 条是横贯顶部的一条，不参与预算；
     * 摆放确认框走 {@code PlacementConfirmHud}，也不在这里。
     */
    public enum OverlayPage {
        /** {@code worldbox/hud/selection.html} 的 {@code #panel}：左侧信息面板。 */
        SELECTION,
        /** {@code worldbox/hud/eventlog.html} 的 {@code #eventlog}：事件日志。 */
        EVENTLOG,
        /** {@code worldbox/hud/panel.html} 的 {@code #selpanel}：右侧选中面板。 */
        PANEL
    }

    /**
     * 一块浮层的落点：形态名 + 裸 px 尺寸。
     *
     * <p>{@code width == 0 || height == 0} 就是「不占位」（{@link #hidden()}），
     * {@link #HIDDEN_FORM} 形态下 CSS 直接 {@code display:none}。</p>
     */
    public record OverlaySlot(String form, int width, int height) {

        /** 不占位（宽或高为 0）。 */
        public boolean hidden() {
            return width <= 0 || height <= 0;
        }

        /** 竖直居中的偏移量（负的半宽），给 {@code .wb-log} 的 {@code margin-left} 用。 */
        public int centerOffset() {
            return -(width / 2);
        }
    }

    /**
     * 按 GUI 视口算某块浮层的落点。三块都按侧栏（{@link OverlayBudget.Kind#RAIL}）算：
     * 它们的 CSS 是同一套 {@code .wb-panel / .wb-sel / .wb-log}，宽 176（= 背包）、贴视口左侧
     * 或右侧竖排，属于侧栏而不是底部常驻条。常驻条（PERSISTENT）的形态是 320×104，
     * 套到左栏会在 1537×864 把 176 撑到 320，在小视口又压成 176×22 只剩标题，两头都更糟。
     *
     * <p>{@code #selpanel} 只有存在选中目标时才占位（{@code SelectionPanel} 在没选中时
     * 整份文档都拆掉了，这里再兜一层：真活着也下发 0×0）。</p>
     *
     * @param page         哪一块
     * @param viewportWidth  GUI 视口宽（窗口像素 / GUI 档位）
     * @param viewportHeight GUI 视口高
     * @param hasSelection  当前有没有选中城市/军队
     */
    public static OverlaySlot overlaySlot(OverlayPage page, int viewportWidth, int viewportHeight,
                                          boolean hasSelection) {
        if (page == OverlayPage.PANEL && !hasSelection) {
            return new OverlaySlot(HIDDEN_FORM, 0, 0);
        }
        OverlayBudget.Budget budget = OverlayBudget.budget(OverlayBudget.Kind.RAIL,
                Math.max(1, viewportWidth), Math.max(1, viewportHeight));
        return new OverlaySlot(budget.form(), budget.width(), budget.height());
    }
}
