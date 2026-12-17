package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.regex.Pattern;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 成就提示（ach-toast）的淡出与配色来源（Item 304 立、Item 369 收口）：
 *
 * <p>Java 侧<b>一个颜色值都不许留</b> —— 底色 / 描边 / 文字色 / 左脊金线全部写在
 * {@code ending.css} 的 {@code --wb-color-*} token 上，Java 每 tick 只写 {@code opacity}。
 * 这条测试钉住三件事：①{@link EndingToastStyle} 只产出 opacity；②它报出来的 token 名真的
 * 被 {@code ending.css} 的提示规则引用；③HTML 里没有字面色值。谁再把配色抄回 Java，这里直接红。</p>
 */
class EndingToastStyleTest {

    private static final String ENDING_CSS = "worldbox/pages/hud/ending.css";

    private static final String TOAST_HTML = "worldbox/pages/hud/ach-toast.html";

    @Test
    @DisplayName("Java 只写 opacity：255 → 1.000，0 → 0.000，越界夹到两端")
    void opacityIsTheOnlyThingJavaWrites() {
        assertEquals("1.000", EndingToastStyle.opacity(255), "满不透明就是 1.000");
        assertEquals("0.000", EndingToastStyle.opacity(0), "淡到没了就是 0.000");
        assertEquals("0.502", EndingToastStyle.opacity(128), "128/255 ≈ 0.502");
        assertEquals("1.000", EndingToastStyle.opacity(9999), "越界往上夹到 255");
        assertEquals("0.000", EndingToastStyle.opacity(-7), "越界往下夹到 0");
        assertFalse(EndingToastStyle.opacity(200).contains(";"), "只产出数值，不夹带别的声明");
        assertEquals("opacity", EndingToastStyle.PROPERTY, "Java 写的样式属性只有这一个");
    }

    @Test
    @DisplayName("淡出单调：透明度越大，opacity 越大（不会忽明忽暗）")
    void opacityIsMonotonic() {
        double previous = -1.0d;
        for (int alpha = 0; alpha <= 255; alpha += 5) {
            double value = Double.parseDouble(EndingToastStyle.opacity(alpha));
            assertTrue(value >= previous, "opacity 必须随 alpha 单调不减，断在 alpha=" + alpha);
            previous = value;
        }
    }

    @Test
    @DisplayName("配色来源收敛：Java 里的字符串常量只有 token 名，没有一处 HEX / rgba")
    void javaHoldsTokenNamesNotColors() throws IllegalAccessException {
        Pattern literalColor = Pattern.compile("(?i).*(#[0-9a-f]{3,8}|rgba?\\()..*");
        for (Field field : EndingToastStyle.class.getDeclaredFields()) {
            if (!Modifier.isStatic(field.getModifiers()) || field.getType() != String.class) {
                continue;
            }
            field.setAccessible(true);
            String value = String.valueOf(field.get(null));
            assertFalse(literalColor.matcher(value).matches(),
                    "EndingToastStyle." + field.getName() + " 里还有字面色值：" + value);
        }
    }

    @Test
    @DisplayName("ending.css 的提示规则只走 var()，并带同套金色左脊")
    void toastCssRulesUseTokensOnly() {
        String css = resource(ENDING_CSS);
        int toastSection = css.indexOf(".wb-ach-toast {");
        assertTrue(toastSection > 0, "ending.css 里必须有 .wb-ach-toast 规则");
        String tail = css.substring(toastSection);
        assertFalse(tail.contains("#"), "提示那几条规则里不许出现字面 HEX（要写 var(--wb-color-*)）");
        assertTrue(tail.contains("background: var(" + EndingToastStyle.BG_TOKEN + ")"),
                "行底色必须引用 " + EndingToastStyle.BG_TOKEN);
        assertTrue(tail.contains("border: 1px solid var(" + EndingToastStyle.BORDER_TOKEN + ")"),
                "行边框必须引用 " + EndingToastStyle.BORDER_TOKEN);
        assertTrue(tail.contains("border-left: 4px solid var(" + EndingToastStyle.GOLD_TOKEN + ")"),
                "左脊金线必须引用 " + EndingToastStyle.GOLD_TOKEN + "（与终局纹章同一档金）");
        assertTrue(block(css, ".wb-ach-toast-text").contains("color: var(" + EndingToastStyle.TEXT_TOKEN + ")"),
                "正文文字色必须引用 " + EndingToastStyle.TEXT_TOKEN);
    }

    @Test
    @DisplayName("字号只由 ending.css 决定：提示正文 13px，Java 产物里不含 font")
    void fontSizeComesFromCss() {
        assertTrue(block(resource(ENDING_CSS), ".wb-ach-toast-text").contains("font-size: 13px"),
                "提示正文按规范 13px 档，写在 .wb-ach-toast-text 里");
        for (int alpha : new int[] {0, 128, 255}) {
            assertFalse(EndingToastStyle.opacity(alpha).toLowerCase(Locale.ROOT).contains("font"),
                    "Java 不碰字号");
        }
    }

    @Test
    @DisplayName("ach-toast.html 里没有字面色值：样式只有 ending.css 一处")
    void toastHtmlHasNoLiteralColors() {
        String html = resource(TOAST_HTML);
        assertFalse(html.matches("(?s).*#[0-9A-Fa-f]{6}.*"), "HTML 里不许写 HEX 颜色");
        assertFalse(html.contains("rgba("), "HTML 里不许写 rgba() 颜色");
        assertFalse(html.contains("font-size"), "HTML 里不许写字号");
    }

    // ---------------------------------------------------------------- 读 CSS / 工具

    /** 取某个选择器后面那一对花括号里的声明。 */
    private static String block(String css, String selector) {
        int at = css.indexOf(selector + " {");
        assertTrue(at >= 0, "ending.css 里找不到规则：" + selector);
        int open = css.indexOf('{', at);
        int close = css.indexOf('}', open);
        return css.substring(open + 1, close);
    }

    private static String resource(String path) {
        try (InputStream in = EndingToastStyleTest.class.getClassLoader().getResourceAsStream(path)) {
            assertTrue(in != null, "classpath 里缺资源：" + path);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("读不了资源：" + path, e);
        }
    }
}
