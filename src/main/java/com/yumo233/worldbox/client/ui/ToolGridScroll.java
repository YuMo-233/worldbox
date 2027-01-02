package com.yumo233.worldbox.client.ui;

import java.util.ArrayList;
import java.util.List;

/** 双行工具格以整列移动，工具顺序为上行从左到右，再下行从左到右。 */
final class ToolGridScroll {
    static final int WIDE_COLUMNS = 4;
    static final int NARROW_COLUMNS = 3;

    private ToolGridScroll() {
    }

    static int columnCount(int itemCount) {
        return Math.ceilDiv(itemCount, 2);
    }

    static int clampOffset(int itemCount, int viewportColumns, int offset) {
        int lastOffset = Math.max(0, columnCount(itemCount) - viewportColumns);
        return Math.clamp(offset, 0, lastOffset);
    }

    /** 滚轮向下露出右侧一列，向上回到左侧一列。 */
    static int scroll(int itemCount, int viewportColumns, int offset, double delta) {
        int current = clampOffset(itemCount, viewportColumns, offset);
        if (!Double.isFinite(delta) || delta == 0.0D) {
            return current;
        }
        return clampOffset(itemCount, viewportColumns, current + (delta < 0.0D ? 1 : -1));
    }

    /** 返回视口内的原始工具索引，保持上下行各自的顺序。 */
    static List<Integer> visibleIndices(int itemCount, int viewportColumns, int offset) {
        int columns = columnCount(itemCount);
        int first = clampOffset(itemCount, viewportColumns, offset);
        int end = first + Math.min(viewportColumns, columns - first);
        List<Integer> visible = new ArrayList<>();
        for (int column = first; column < end; column++) {
            visible.add(column);
        }
        for (int column = first; column < end && column < itemCount - columns; column++) {
            visible.add(columns + column);
        }
        return visible;
    }
}
