package com.yumo233.worldbox.client.ui;

/**
 * 成就提示能挂几条：从结算面板下沿到快捷栏上沿，那条带子按行高切。
 *
 * <p><b>为什么单独一个类而不是塞在 {@link AchievementToast} 里</b>：提示那一层带 Minecraft
 * 类型（静态字段一碰就 {@code NoClassDefFoundError}），算式放那儿就没法用普通 JUnit 测；
 * 而这条算式错了只有小视口拍图才看得出来（提示会压到快捷栏上）。这里只碰常量与纯算术。</p>
 *
 * <p>带子的上界是结算面板底（{@code 面板 top + max-height}）加安全缝，下界是视口底减快捷栏高
 * 再减安全缝 —— 上下都留缝，是因为 AUI 报的矩形带小数，贴着边判相交容易翻来覆去。</p>
 */
public final class EndingToastBand {

    /** 一行提示占的高度（含行间距），跟 {@code ending.css} 里 {@code .wb-ach-toast-row} 对齐。 */
    public static final int ROW_PITCH = 21;

    /** 顶上离结算面板下沿留的缝。 */
    public static final int TOP_SAFE = 6;

    /** 底下离快捷栏上沿留的缝。 */
    public static final int BOTTOM_SAFE = 6;

    /** 结算面板在 CSS 里的上沿 / 高度上限 / 最小高度（与 {@code ending.css} 的 top、max-height 对齐）。 */
    public static final int PANEL_TOP = 48;
    public static final int PANEL_CEILING = 256;
    public static final int PANEL_FLOOR = 120;

    private EndingToastBand() {
    }

    /**
     * 这条带子塞得下几行。挤不下就返回 0 —— 宁可不画提示，也不压面板或快捷栏。
     *
     * @param viewportHeight GUI 逻辑视口高
     * @param panelTop       结算面板上沿
     * @param panelMaxHeight 结算面板最大高
     */
    /**
     * 结算面板在这一档视口下最多能有多高。
     *
     * <p>面板下沿到快捷栏上沿之间是提示的地盘：按 256 摆完，640×360 只剩 22 px，三条提示只
     * 挂得下一条（硬画就压快捷栏）。所以小视口把面板收矮一点，反过来给提示留满三条的位置。
     * 854×480 算出来 335 > 256，老口径不变。算在这里而不是 {@code EndingPanel} 上，是因为那边
     * 一碰 Minecraft 类型就没法用普通 JUnit 测。</p>
     */
    public static int panelMaxHeight(int viewportHeight) {
        int reserved = PANEL_TOP + OverlayBudget.VANILLA_HOTBAR_HEIGHT + TOP_SAFE + BOTTOM_SAFE
                + CommandReceiptLines.MAX_VISIBLE * ROW_PITCH;
        return Math.max(PANEL_FLOOR, Math.min(PANEL_CEILING, viewportHeight - reserved));
    }

    public static int rows(int viewportHeight, int panelTop, int panelMaxHeight) {
        int bandTop = panelTop + panelMaxHeight + TOP_SAFE;
        int bandBottom = viewportHeight - OverlayBudget.VANILLA_HOTBAR_HEIGHT - BOTTOM_SAFE;
        int band = Math.max(0, bandBottom - bandTop);
        return Math.max(0, Math.min(CommandReceiptLines.MAX_VISIBLE, band / ROW_PITCH));
    }
}
