package com.yumo233.worldbox.client.ui;

import java.util.List;
import java.util.function.ToIntFunction;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 通用换行工具 {@link TextFit} 的边界用例。
 *
 * <p>每个边界一条：中文无空格、英文超长词、中英混排、极窄宽、空串 / null。尺子用假的等宽
 * {@code 6px/字}，纯算术，不起客户端。</p>
 */
@DisplayName("通用文本换行：边界用例（中文/英文长词/混排/极窄/空）")
class TextFitTest {

    /** 假字体：每个字符 6px（ASCII 与 CJK 同宽，够测折行边界）。 */
    private static final ToIntFunction<String> SIX_PX_PER_CHAR = s -> s.length() * 6;

    @Test
    @DisplayName("中文无空格：按字硬断，每行不超宽、不丢字")
    void chineseWithoutSpacesBreaksByChar() {
        String text = "落点在这里建部落";
        List<String> lines = TextFit.wrap(text, 30, SIX_PX_PER_CHAR); // 30px = 5 字/行
        assertEquals(2, lines.size(), "9 个字装 5 字一行，应折 2 行：" + lines);
        assertEquals("落点在这里", lines.get(0));
        assertEquals("建部落", lines.get(1));
        for (String line : lines) {
            assertTrue(SIX_PX_PER_CHAR.applyAsInt(line) <= 30, "这一行超宽：" + line);
        }
        assertEquals(text, String.join("", lines), "折行不该丢字");
    }

    @Test
    @DisplayName("英文超长词（无空格）：装不下就按字符硬断，不死循环、不溢出")
    void englishLongWordBreaksByChar() {
        String word = "Supercalifragilistic";
        List<String> lines = TextFit.wrap(word, 36, SIX_PX_PER_CHAR); // 36px = 6 字/行
        assertTrue(lines.size() > 1, "20 个字母装 6 个一行，必须折行");
        for (String line : lines) {
            assertTrue(SIX_PX_PER_CHAR.applyAsInt(line) <= 36, "这一行超宽：" + line);
        }
        assertEquals(word, String.join("", lines), "硬断不该丢字");
    }

    @Test
    @DisplayName("中英混排：优先在空格处断，不劈开英文词")
    void mixedChineseEnglishBreaksAtSpace() {
        String text = "Right-click 在这里建部落";
        List<String> lines = TextFit.wrap(text, 66, SIX_PX_PER_CHAR); // 66px = 11 字/行
        assertTrue(lines.size() > 1, "整句装不下，必须折行");
        // 第一行在空格处断，英文词完整留在第一行，不被劈成 Right-c / lick
        assertEquals("Right-click", lines.get(0), "应在空格处断，别劈开英文词：" + lines);
        for (String line : lines) {
            assertTrue(SIX_PX_PER_CHAR.applyAsInt(line) <= 66, "这一行超宽：" + line);
        }
        assertEquals(text.replace(" ", ""), String.join("", lines).replace(" ", ""), "折行不该丢字");
    }

    @Test
    @DisplayName("极窄宽（< 一个字）：每行硬塞一个字，绝不空转、绝不丢字")
    void extremelyNarrowWidthStillTerminates() {
        String text = "建部落";
        List<String> lines = TextFit.wrap(text, 1, SIX_PX_PER_CHAR); // 1px 连一个字都装不下
        assertEquals(3, lines.size(), "极窄宽下每行一个字：" + lines);
        assertEquals(text, String.join("", lines));
        // 宽度 <= 0 也不许死循环 / 返回空
        List<String> zero = TextFit.wrap(text, 0, SIX_PX_PER_CHAR);
        assertEquals(3, zero.size());
        List<String> negative = TextFit.wrap(text, -5, SIX_PX_PER_CHAR);
        assertEquals(3, negative.size());
    }

    @Test
    @DisplayName("空串 / null / 空尺子：给空表，不 NPE")
    void emptyAndNullGiveEmptyList() {
        assertTrue(TextFit.wrap("", 100, SIX_PX_PER_CHAR).isEmpty());
        assertTrue(TextFit.wrap(null, 100, SIX_PX_PER_CHAR).isEmpty());
        assertTrue(TextFit.wrap("有字", 100, null).isEmpty());
        assertEquals(0, TextFit.lineCount("", 100, SIX_PX_PER_CHAR));
        assertEquals(0, TextFit.lineCount(null, 100, SIX_PX_PER_CHAR));
    }

    @Test
    @DisplayName("fits：单行装得下为真，装不下为假；空串恒真")
    void fitsTellsSingleLineFit() {
        assertTrue(TextFit.fits("建部落", 18, SIX_PX_PER_CHAR));   // 3 字 = 18px，正好装下
        assertTrue(TextFit.fits("建部落", 100, SIX_PX_PER_CHAR));
        assertFalse(TextFit.fits("建部落", 17, SIX_PX_PER_CHAR));  // 差 1px 就不算装下
        assertFalse(TextFit.fits("建部落", 12, SIX_PX_PER_CHAR));
        assertTrue(TextFit.fits("", 0, SIX_PX_PER_CHAR), "空串恒装得下");
        assertTrue(TextFit.fits(null, 0, SIX_PX_PER_CHAR));
    }

    @Test
    @DisplayName("needsWrap / lineCount / widestLine 与 wrap 口径一致")
    void lineCountAndWidestAgreeWithWrap() {
        String text = "落点在这里建部落";
        assertEquals(2, TextFit.lineCount(text, 30, SIX_PX_PER_CHAR));
        assertTrue(TextFit.needsWrap(text, 30, SIX_PX_PER_CHAR));
        assertFalse(TextFit.needsWrap(text, 1000, SIX_PX_PER_CHAR));
        // 折完最宽行 = 5 字 = 30px，正好等于允许宽
        assertEquals(30, TextFit.widestLine(text, 30, SIX_PX_PER_CHAR));
        assertEquals(0, TextFit.widestLine("", 30, SIX_PX_PER_CHAR));
        assertEquals(0, TextFit.widestLine(null, 30, SIX_PX_PER_CHAR));
    }
}
