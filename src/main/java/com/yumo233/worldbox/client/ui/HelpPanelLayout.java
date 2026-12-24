package com.yumo233.worldbox.client.ui;

import java.util.List;

/**
 * 帮助面板（Item 651）的纯布局状态：行拆分、内容高度、滚动偏移夹紧。
 *
 * <p>为什么单独一类（跟 {@link CommandReceiptLines} / {@link CommandReceipts} 同一做法）：
 * 滚动越界、负偏移这类账目错了，表现是「最后一行永远看不到」或「滚出内容」——
 * 正是 Item 651 要修的「读不完」的镜像。这些账不碰任何 {@code net.minecraft} 类型，
 * 单测源集里直接喂数字断言；面板本体只管画。</p>
 */
public final class HelpPanelLayout {

    /** 行高：与 hud.css 的行池口径同源（11px 一行）。 */
    public static final int LINE_HEIGHT = 11;

    /** 面板最大宽度（px）：再宽就要横向滚动了，阅读面板只走纵向滚动。 */
    public static final int MAX_PANEL_WIDTH = 560;

    private HelpPanelLayout() {}

    /** 把整段正文拆成行：空行保留（分段标题之间靠它撑开），末尾空行不丢。 */
    public static List<String> linesOf(String text) {
        if (text == null || text.isEmpty()) {
            return List.of();
        }
        return List.of(text.split("\n", -1));
    }

    /** 一行不折的情况下，正文总高度（像素）。 */
    public static int contentHeight(int rowCount, int lineHeight) {
        return Math.max(0, rowCount) * Math.max(0, lineHeight);
    }

    /** 最大可滚偏移：内容不够一屏就是 0，viewport 非法也按 0 算。 */
    public static int maxScroll(int rowCount, int lineHeight, int viewportHeight) {
        return Math.max(0, contentHeight(rowCount, lineHeight) - Math.max(0, viewportHeight));
    }

    /** 滚动偏移换算成首行可见行号（像素取整，面板逐行绘制用）。 */
    public static int firstVisibleLine(int scrollOffset, int lineHeight) {
        if (lineHeight <= 0) {
            return 0;
        }
        return Math.max(0, scrollOffset) / lineHeight;
    }

    /** 滚动偏移夹紧到 {@code [0, maxOffset]}：负偏移、越界偏移都落回边界。 */
    public static int clampScroll(int offset, int maxOffset) {
        return Math.max(0, Math.min(offset, Math.max(0, maxOffset)));
    }
}
