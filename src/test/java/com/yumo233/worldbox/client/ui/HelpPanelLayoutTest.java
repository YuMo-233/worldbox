package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * Item 651：帮助面板的滚动账目（{@link HelpPanelLayout}）。
 *
 * <p>为什么不测面板本体：{@code HelpPanel} 继承 vanilla {@code Screen}，单测源集看不到
 * {@code net.minecraft}（见 build.gradle 注释），所以几何 / 滚动这些「算错了就让玩家读不完」
 * 的逻辑单独放在纯类里，这里直接喂数字断言。</p>
 */
class HelpPanelLayoutTest {

    private static final int LINE = HelpPanelLayout.LINE_HEIGHT;

    @Test
    void linesOfKeepsBlankLinesAndTrailingNewline() {
        List<String> lines = HelpPanelLayout.linesOf("a\n\nb\n");
        // 分段标题之间的空行是排版的一部分，末尾的空行也必须保留：
        // 少了它，最后一行会顶到面板底边，看起来像被截断。
        assertEquals(List.of("a", "", "b", ""), lines);
    }

    @Test
    void linesOfHandlesNullAndEmpty() {
        assertTrue(HelpPanelLayout.linesOf(null).isEmpty());
        assertTrue(HelpPanelLayout.linesOf("").isEmpty());
    }

    @Test
    void contentHeightAddsUp() {
        assertEquals(0, HelpPanelLayout.contentHeight(0, LINE));
        assertEquals(39 * LINE, HelpPanelLayout.contentHeight(39, LINE));
        assertEquals(0, HelpPanelLayout.contentHeight(-1, LINE));
    }

    @Test
    void maxScrollIsZeroWhenContentFits() {
        // 39 行 × 11px = 429px，一屏 200px：能滚 229px
        assertEquals(229, HelpPanelLayout.maxScroll(39, LINE, 200));
        // 内容比一屏矮：不许出现「能滚但滚不动」的假超限
        assertEquals(0, HelpPanelLayout.maxScroll(5, LINE, 200));
    }

    @Test
    void clampScrollPinsToBounds() {
        assertEquals(0, HelpPanelLayout.clampScroll(-50, 100));
        assertEquals(0, HelpPanelLayout.clampScroll(0, 100));
        assertEquals(40, HelpPanelLayout.clampScroll(40, 100));
        assertEquals(100, HelpPanelLayout.clampScroll(400, 100));
        // 内容比一屏矮（max=0）时，任何偏移都压回 0 —— 否则最后一行会画到面板外
        assertEquals(0, HelpPanelLayout.clampScroll(30, 0));
    }

    @Test
    void firstVisibleLineFloorsPixelOffset() {
        assertEquals(0, HelpPanelLayout.firstVisibleLine(0, LINE));
        assertEquals(0, HelpPanelLayout.firstVisibleLine(LINE - 1, LINE));
        assertEquals(1, HelpPanelLayout.firstVisibleLine(LINE, LINE));
        assertEquals(3, HelpPanelLayout.firstVisibleLine(3 * LINE + 5, LINE));
        assertEquals(0, HelpPanelLayout.firstVisibleLine(-20, LINE));
        // 行高非法时不许除零，按第 0 行算
        assertEquals(0, HelpPanelLayout.firstVisibleLine(20, 0));
    }
}
