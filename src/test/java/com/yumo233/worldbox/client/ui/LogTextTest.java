package com.yumo233.worldbox.client.ui;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 事件日志颜色码解析器（item 175 阶段二）。
 *
 * <p>语言模板里 § 直接写进 JSON，AUI 不认，所以要自己切段；切错的后果是「§6宣战」原样画出来
 * 或金色段丢字。用例覆盖：无码整段、码包住一段、码在句首、§r 之后跟普通字、连续两个码，
 * 再加中英各一条真实模板的写法（模板改了用例会跟着红）。
 */
class LogTextTest {

    /** U+00A7。用转义写，免得源码编码一变就成了别的字符。 */
    private static final char S = '§';

    @Test
    void plainLineIsOneSegment() {
        List<LogText.Segment> segments = LogText.parse("攻方损失 12");
        assertEquals(1, segments.size());
        LogText.Segment segment = segments.get(0);
        assertEquals("攻方损失 12", segment.text());
        assertFalse(segment.bold());
        assertNull(segment.colorName());
        assertFalse(LogText.isStyled("攻方损失 12"));
    }

    @Test
    void colorCodeWrapsOneSegmentThenResets() {
        String raw = "A城" + S + "6宣战" + S + "rB城";
        List<LogText.Segment> segments = LogText.parse(raw);
        assertEquals(3, segments.size(), raw);
        assertEquals(new LogText.Segment("A城", null, false), segments.get(0));
        assertEquals(new LogText.Segment("宣战", "gold", false), segments.get(1));
        assertEquals(new LogText.Segment("B城", null, false), segments.get(2));
        assertTrue(LogText.isStyled(raw));
    }

    @Test
    void codeAtStartOfLine() {
        List<LogText.Segment> segments = LogText.parse(S + "6亡国了");
        assertEquals(1, segments.size());
        assertEquals(new LogText.Segment("亡国了", "gold", false), segments.get(0));
    }

    @Test
    void plainTextAfterResetKeepsDefaultStyle() {
        List<LogText.Segment> segments = LogText.parse(S + "6" + S + "l" + "宣战" + S + "r停战");
        assertEquals(2, segments.size());
        assertEquals(new LogText.Segment("宣战", "gold", true), segments.get(0));
        assertEquals(new LogText.Segment("停战", null, false), segments.get(1));
    }

    @Test
    void twoCodesInARow() {
        List<LogText.Segment> segments = LogText.parse("X" + S + "l" + S + "6" + "Y" + S + "rZ");
        assertEquals(3, segments.size());
        assertEquals(new LogText.Segment("X", null, false), segments.get(0));
        assertEquals(new LogText.Segment("Y", "gold", true), segments.get(1));
        assertEquals(new LogText.Segment("Z", null, false), segments.get(2));
    }

    @Test
    void zhWarDeclaredTemplate() {
        // 语言文件里是 "%s 向 %s §6宣战§r"，这里填上名字后的样子
        String line = "青云 向 赤水 " + S + "6宣战" + S + "r";
        assertEquals("青云 向 赤水 宣战", LogText.plain(line));
        List<LogText.Segment> segments = LogText.parse(line);
        assertEquals(2, segments.size());
        assertEquals(new LogText.Segment("青云 向 赤水 ", null, false), segments.get(0));
        assertEquals(new LogText.Segment("宣战", "gold", false), segments.get(1));
    }

    @Test
    void enWarDeclaredTemplate() {
        String line = "A " + S + "6declared war on" + S + "r B";
        assertEquals("A declared war on B", LogText.plain(line));
        List<LogText.Segment> segments = LogText.parse(line);
        assertEquals(3, segments.size());
        assertEquals(new LogText.Segment("A ", null, false), segments.get(0));
        assertEquals(new LogText.Segment("declared war on", "gold", false), segments.get(1));
        assertEquals(new LogText.Segment(" B", null, false), segments.get(2));
    }

    @Test
    void unknownCodesAreSwallowed() {
        String raw = "a" + S + "k" + "b" + S + "m" + "c";
        List<LogText.Segment> segments = LogText.parse(raw);
        assertEquals(1, segments.size());
        assertEquals(new LogText.Segment("abc", null, false), segments.get(0));
        assertFalse(LogText.isStyled(raw));
    }

    @Test
    void trailingMarkIsDropped() {
        List<LogText.Segment> segments = LogText.parse("尾" + S);
        assertEquals(1, segments.size());
        assertEquals("尾", segments.get(0).text());
    }

    @Test
    void emptyAndNullGiveEmptyList() {
        assertTrue(LogText.parse("").isEmpty());
        assertTrue(LogText.parse(null).isEmpty());
        assertEquals("", LogText.plain(null));
    }

    @Test
    void colorNameMapping() {
        assertEquals("#ffd24a", LogText.cssColor("gold"));
        assertEquals("#000000", LogText.cssColor("black"));
        assertEquals("#ffffff", LogText.cssColor("white"));
        assertEquals("", LogText.cssColor(null));
        assertEquals("", LogText.cssColor("不存在的颜色"));
    }

    @Test
    void upperAndLowerCaseCodesAreEquivalent() {
        // §A 与 §a 都是 aqua（大写只影响写法，不影响含义）
        List<LogText.Segment> upper = LogText.parse("a" + S + "A" + "b");
        List<LogText.Segment> lower = LogText.parse("a" + S + "ab");
        assertEquals(lower, upper);
    }

    @Test
    void allSixteenColorsMapToCss() {
        for (int i = 0; i < 16; i++) {
            String code = Integer.toHexString(i);
            List<LogText.Segment> segments = LogText.parse(S + code + "x");
            assertEquals(1, segments.size(), "码 " + code);
            String color = LogText.cssColor(segments.get(0).colorName());
            assertTrue(color.startsWith("#") && color.length() == 7, "码 " + code + " → " + color);
        }
    }
}