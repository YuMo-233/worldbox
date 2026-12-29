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
    public static final int ROW_PITCH = 22;

    /** 顶上离结算面板下沿留的缝。 */
    public static final int TOP_SAFE = 6;

    /** 工具条高于原版快捷栏，提示在它上方再留出安全间隔。 */
    public static final int BOTTOM_SAFE = 16;
    public static final int TOAST_BOTTOM = OverlayBudget.VANILLA_HOTBAR_HEIGHT + BOTTOM_SAFE;
    public static final int PANEL_TOP = 38;
    public static final int PANEL_CEILING = 256;
    public static final int PANEL_FLOOR = 120;

    private EndingToastBand() {
    }
    /** 先容纳完整的四行排名，再用剩余高度安排一到三条提示。 */
    public static int panelMaxHeight(int viewportHeight) {
        int room = viewportHeight - PANEL_TOP - TOP_SAFE - TOAST_BOTTOM;
        int notices = Math.clamp((room - 132) / ROW_PITCH, 1, CommandReceiptLines.MAX_VISIBLE);
        return Math.clamp(room - notices * ROW_PITCH, PANEL_FLOOR, PANEL_CEILING);
    }

    public static int rows(int viewportHeight, int panelTop, int panelMaxHeight) {
        int band = Math.max(0, viewportHeight - TOAST_BOTTOM - panelTop - panelMaxHeight - TOP_SAFE);
        return Math.max(0, Math.min(CommandReceiptLines.MAX_VISIBLE, band / ROW_PITCH));
    }
}
