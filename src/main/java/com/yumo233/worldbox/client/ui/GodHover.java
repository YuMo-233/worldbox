package com.yumo233.worldbox.client.ui;

/**
 * 悬停名的摆放（Item 245）：给一个能力格，算出名字牌该贴在哪。
 *
 * <p>主人定的口径：俯瞰段鼠标压在能力格上要看见它的名字。名字牌默认贴在格子上方，
 * 越界时按下面的顺序退让，保证<b>永远整块都在视口里</b>：</p>
 *
 * <ol>
 *   <li>水平：牌心对齐格心；右边顶到视口就贴右边，左边顶到视口就贴左边。</li>
 *   <li>竖直：先试格子上方；上面放不下（贴顶的面板）就翻到格子下方。</li>
 * </ol>
 *
 * <p>纯数学，不碰 MC / AUI（{@link GodPanelLayout.Box} 也不碰），单测直接喂数字。</p>
 */
public final class GodHover {

    /** 名字牌与能力格之间的间隙（像素）。 */
    public static final double GAP = 2.0;

    /** 名字牌与视口边缘的最小距离（像素）。 */
    public static final double EDGE = 2.0;

    private GodHover() {
    }

    /**
     * 算名字牌的位置。
     *
     * @param cell 被悬停的能力格（视口坐标）
     * @param tipW 名字牌宽（读 AUI 排版结果；读不到时给 0 也安全 —— 只是水平居中会偏）
     * @param tipH 名字牌高
     * @param vw   视口宽
     * @param vh   视口高
     * @return 名字牌左上角为 {@code (x, y)} 的包围盒；参数不合法时返回 {@code null}
     */
    public static GodPanelLayout.Box tipBox(GodPanelLayout.Box cell, double tipW, double tipH,
                                            double vw, double vh) {
        if (cell == null || !(vw > 0.0) || !(vh > 0.0)) {
            return null;
        }
        double width = Math.max(0.0, tipW);
        double height = Math.max(0.0, tipH);

        double x = cell.centerX() - width * 0.5;
        double maxX = vw - width - EDGE;
        if (x > maxX) {
            x = maxX;
        }
        if (x < EDGE) {
            x = EDGE;
        }

        double y = cell.y() - height - GAP;
        if (y < EDGE) {
            y = cell.bottom() + GAP;
        }
        double maxY = vh - height - EDGE;
        if (y > maxY) {
            y = maxY;
        }
        if (y < EDGE) {
            y = EDGE;
        }
        return new GodPanelLayout.Box(x, y, width, height);
    }

    /** 在投影外圈之外摆放提示，先给顶部状态条和底部工具栏留位置。 */
    static GodPanelLayout.Box aimBox(GodPanelLayout.Box brush, double w, double h, double vw, double vh,
                                       double toolsTop) {
        GodPanelLayout.Box above = tipBox(brush, w, h, vw, vh);
        if (above == null) return null;
        double limit = Math.min(toolsTop, vh) - EDGE;
        if (!brush.overlaps(above) && above.y() >= 34 && above.bottom() <= limit) return above;
        double below = brush.bottom() + GAP;
        if (below + h <= limit) return new GodPanelLayout.Box(above.x(), below, w, h);
        double left = brush.x() - w - GAP;
        double right = brush.right() + GAP;
        if (left < EDGE && right + w > vw - EDGE) return above;
        // 顶部状态或底部工具挡住纵向空间时，贴在外圈侧面。
        double top = Math.min(34.0, Math.max(EDGE, limit - h));
        double y = Math.max(top, Math.min(brush.bottom() - h, limit - h));
        return new GodPanelLayout.Box(left >= EDGE ? left : right, y, w, h);
    }
}
