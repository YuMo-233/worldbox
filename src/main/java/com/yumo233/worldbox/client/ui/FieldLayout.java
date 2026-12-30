package com.yumo233.worldbox.client.ui;

import java.util.ArrayList;
import java.util.List;
import com.yumo233.worldbox.client.ui.GodPanelLayout.Box;

/** 以原版 GUI 坐标分配横向空间。状态、时间和左右侧栏共享同一个可视区域。 */
record FieldLayout(int width, int height, int ledgerWidth, int controlsWidth, int railTop,
                   int railLimit, boolean compact, boolean stacked, boolean inlineClock) {
    static FieldLayout measure(int guiWidth, int guiHeight) {
        int w = Math.max(1, guiWidth);
        int h = Math.max(1, guiHeight);
        boolean compact = w < 610;
        boolean stacked = w < 392;
        int controls = compact ? 102 : 144;
        int ledger = Math.min(compact ? 270 : 374, w - 12 - (stacked ? 0 : controls + 8));
        boolean inlineClock = !stacked && w >= ledger + controls + 226;
        int top = inlineClock ? 38 : 64;
        return new FieldLayout(w, h, Math.max(1, ledger), controls, top,
                Math.max(24, h - top - 82), compact, stacked, inlineClock);
    }

    int reportWidth() {
        return Math.clamp((int) Math.round(width * 0.23), 140, 228);
    }

    int selectionWidth() {
        return Math.clamp((int) Math.round(width * 0.25), 154, 236);
    }

    // 两排工具占 68，加上贴底边距和面板之间的空隙。
    private static final int TOOL_BAND = 73;

    int selectionLimit(boolean expanded) {
        boolean besideTools = width / 2 - selectionWidth() - 6 >= 156;
        int bottom = expanded && besideTools ? 8 : TOOL_BAND;
        return Math.max(24, height - railTop - bottom);
    }

    /** 完整工具箱可能被聊天栏推到右侧，选中信息只在水平方向相交时让位。 */
    int selectionLimit(boolean expanded, Box tools) {
        int limit = selectionLimit(expanded);
        if (tools == null || tools.right() + GodPanelLayout.GAP <= width - selectionWidth() - 6) return limit;
        return Math.clamp((int) Math.floor(tools.y()) - GodPanelLayout.GAP - railTop, 0, limit);
    }

    /** 选中标题加一行数据都放不下时，工具箱上方优先保留一行军情。 */
    boolean singleRow(Box tools) {
        return tools != null && (tools.y() < railTop + 55 + GodPanelLayout.GAP
                || narrowCenter() && tools.y() < noticeTop() + 50 + GodPanelLayout.GAP);
    }

    int singleRowTop() {
        return 35;
    }

    /** 常态五行连同标题共 134 像素。留不下时只收紧行距和内边距，保留所有核心行。 */
    boolean compactSelection(int limit) {
        return limit < 35 + 5 * 19 + 4 || OverlayBudget.isSmallViewport(width, height);
    }

    /** 标题固定 24，外框两边各 1，窄窗上下各留 2，其余档各留 4 和一行间距。 */
    int detailLimit(int limit) {
        int chrome = compactSelection(limit) ? 30 : 35;
        return Math.max(1, limit - chrome);
    }

    /** 两个侧栏之间放不下王座时，改放在左侧战报下方，给右边选中目标留足空间。 */
    int noticeWidth() {
        return Math.clamp(width - selectionWidth() - 18, 1, 272);
    }

    boolean narrowCenter() {
        return width < noticeWidth() + 2 * Math.max(reportWidth(), selectionWidth()) + 32;
    }

    int noticeTop() {
        return narrowCenter() ? height - TOOL_BAND - 55 : Math.max(railTop() + 54, height / 4);
    }

    int noticeLeft() {
        return narrowCenter() ? 6 : (width - noticeWidth()) / 2;
    }

    int throneRight(boolean selected) {
        return selected ? selectionWidth() + 12 : 6;
    }

    int throneTop(boolean selected) {
        return narrowCenter() && (selected || stacked) ? noticeTop() : railTop();
    }

    int throneWidth(boolean selected) {
        int left = throneTop(selected) == railTop ? reportWidth() + 12 : 6;
        return Math.clamp(width - left - throneRight(selected), 1, 296);
    }

    /** 优先贴底，其次贴边。每次从默认位置开始，以便选择和提示消失后自动归位。 */
    Box legend(double w, double h, List<Box> obstacles) {
        // CSS 按整数 right / bottom 定位，向外取整后再做碰撞检测，避免小数宽高舍入回障碍内。
        w = Math.ceil(w);
        h = Math.ceil(h);
        double right = width - 6 - w;
        double low = height - 38 - h;
        Box best = new Box(right, low, w, h);
        double penalty = Double.POSITIVE_INFINITY;
        for (int row = -1; row < obstacles.size(); row++) {
            double y = row < 0 ? low : Math.floor(obstacles.get(row).y() - 4 - h);
            if (row >= 0 && (y < reportTop() || y > low)) continue;
            for (int col = -2; col < obstacles.size(); col++) {
                double x = col == -2 ? right : col == -1 ? 6 : Math.floor(obstacles.get(col).x() - 4 - w);
                if (x < 4 || x > right) continue;
                Box candidate = new Box(x, y, w, h);
                double cost = (low - y) * width + right - x;
                for (Box other : obstacles) {
                    if (!candidate.claims(other, 2)) continue;
                    Box shared = Box.intersection(candidate, other);
                    cost += (shared == null ? 1 : 2 + shared.w() * shared.h()) * width * height;
                }
                if (cost == 0) return candidate;
                if (cost < penalty) {
                    penalty = cost;
                    best = candidate;
                }
            }
        }
        return best;
    }

    int reportTop() {
        return stacked ? railTop : 38;
    }

    record LegendAndTools(Box legend, Box tools) {}

    LegendAndTools strategicLegend(double w, double h, Box tools, List<Box> obstacles) {
        var occupied = new ArrayList<>(obstacles);
        occupied.add(tools);
        Box slot = legend(w, h, occupied);
        if (slot.claims(tools, 2)) {
            var pair = legendWithNearTools(w, h, tools, obstacles);
            if (pair != null) return pair;
        }
        return new LegendAndTools(slot, tools);
    }

    /** 底带放不下两块时，将图例贴到沙盘底边，九格栏向上让出整行。 */
    private LegendAndTools legendWithNearTools(double w, double h, Box tools, List<Box> obstacles) {
        w = Math.ceil(w);
        h = Math.ceil(h);
        int gap = GodPanelLayout.GAP;
        double bottom = height - gap - h;
        double toolRight = width - gap - tools.w();
        for (double legendX : new double[]{width - 6 - w, 6}) {
            Box legend = new Box(legendX, bottom, w, h);
            if (legendX < gap || legend.right() > width - gap || bottom < reportTop()
                    || obstacles.stream().anyMatch(box -> legend.claims(box, gap))) continue;
            for (double toolX : new double[]{tools.x(), toolRight, gap}) {
                if (toolX < gap || toolX > toolRight) continue;
                double y = Math.min(tools.y(), Math.floor(legend.y() - gap - tools.h()));
                Box candidate = new Box(toolX, y, tools.w(), tools.h());
                // 向上找最近的无碰撞位置，每轮至少越过一块障碍。
                for (int i = 0; i < obstacles.size(); i++) {
                    double next = candidate.y();
                    for (Box box : obstacles) {
                        if (candidate.claims(box, gap)) next = Math.min(next, box.y() - gap - tools.h());
                    }
                    if (next == candidate.y()) break;
                    candidate = new Box(toolX, Math.floor(next), tools.w(), tools.h());
                }
                if (candidate.y() >= railTop) return new LegendAndTools(legend, candidate);
            }
        }
        return null;
    }
}
