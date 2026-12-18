package com.yumo233.worldbox.client.ui;

/**
 * 事件日志折叠口径（Item 413）：默认最多 4 行；点标题行右侧 “+N” 展开到最多 12 行。
 *
 * <p>纯算术，不碰 DOM / AUI：可见行数先由 {@link EventLogRows#visible} 按剩余高度
 * 算出能放下的整行数，再套这里的折叠上限。展开后的高度按实测行高求和，
 * 不能拿 11px 基准行高估算（大窗口正文 13px，实际单行约 16px）。</p>
 */
public final class EventLogFold {

    /** 默认收起时最多显示的行数。 */
    public static final int DEFAULT_ROWS = 4;

    /** 展开后最多显示的行数（和面板固定池一致）。 */
    public static final int EXPANDED_ROWS = 12;

    private EventLogFold() {}

    /**
     * 折叠上限：收起最多 {@link #DEFAULT_ROWS} 行，展开最多 {@link #EXPANDED_ROWS} 行。
     * 实际装得下更少时仍以高度能放下的整行数为准，绝不超框。
     */
    public static int visible(int fit, boolean expanded) {
        int cap = expanded ? EXPANDED_ROWS : DEFAULT_ROWS;
        return Math.max(0, Math.min(Math.max(0, fit), cap));
    }

    /**
     * 展开到 {@code rows} 行所需的框高：固定占位（chrome）+ 每行高度之和。
     * 某行还没量到高度（{@code <= 0} 或超出数组）时按 {@code fallback} 兜底。
     */
    public static double heightForRows(double[] rowHeights, int rows, double fallback, double chrome) {
        int count = Math.max(0, rows);
        double sum = 0;
        for (int i = 0; i < count; i++) {
            double h = rowHeights != null && i < rowHeights.length ? rowHeights[i] : 0;
            sum += h > 0.5 ? h : Math.max(1.0, fallback);
        }
        return Math.max(0, chrome) + sum;
    }
}
