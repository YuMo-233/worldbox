package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 成就提示（ach-toast）的配色必须只有一处来源：{@link EndingToastStyle} 顶部的常量块
 * ←→ {@code ending.css} {@code :root} 里的 {@code --wb-color-*} token。
 *
 * <p>这条测试是「钉住」用的，不是量观感：谁再在别处写死一个 RGB、或者只改 CSS 忘了改 Java
 * （反过来也一样），这里直接红。字号同理 —— 提示正文的字号只由 {@code .wb-ach-toast-text} 决定。</p>
 */
class EndingToastStyleTest {

    private static final String ENDING_CSS = "worldbox/pages/hud/ending.css";

    private static final String TOAST_HTML = "worldbox/pages/hud/ach-toast.html";

    @Test
    @DisplayName("配色来源收敛：Java 常量块与 ending.css 的 :root token 逐位相等")
    void paletteComesFromCssTokens() {
        Map<String, String> tokens = rootTokens();

        assertEquals(hex(tokens, EndingToastStyle.TEXT_TOKEN), rgb(EndingToastStyle.textRgb()),
                "文字色必须以 " + EndingToastStyle.TEXT_TOKEN + " 为准");
        assertEquals(hex(tokens, EndingToastStyle.BG_TOKEN), rgb(EndingToastStyle.bgRgb()),
                "底色必须以 " + EndingToastStyle.BG_TOKEN + " 为准");
        assertEquals(hex(tokens, EndingToastStyle.BORDER_TOKEN), rgb(EndingToastStyle.borderRgb()),
                "边框色必须以 " + EndingToastStyle.BORDER_TOKEN + " 为准");
    }

    @Test
    @DisplayName("满不透明那档就等于 CSS token：CSS 里改一个 HEX，Java 不改就跟不上")
    void fullOpacityEqualsCssToken() {
        Map<String, String> tokens = rootTokens();
        String text = hex(tokens, EndingToastStyle.TEXT_TOKEN);
        String bg = hex(tokens, EndingToastStyle.BG_TOKEN);
        String border = hex(tokens, EndingToastStyle.BORDER_TOKEN);

        assertEquals("#" + text, EndingToastStyle.textColor(255), "alpha=255 就是 token 原色");
        assertEquals(rgba(bg, EndingToastStyle.bgAlpha()), EndingToastStyle.background(255),
                "底色 = token 的三通道 + Java 侧的透明度基准");
        assertEquals(rgba(border, EndingToastStyle.borderAlpha()), EndingToastStyle.borderColor(255),
                "边框同理");
        assertEquals("#" + bg, EndingToastStyle.textColor(0), "完全淡出融进底色 token，视觉上消失");
        assertEquals(rgba(bg, 0.00d), EndingToastStyle.background(0), "透明度归零时底色也归零");
    }

    @Test
    @DisplayName("ending.css 的提示规则只走 var()，不允许再写字面色值")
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
        assertTrue(block(css, ".wb-ach-toast-text").contains("color: var(" + EndingToastStyle.TEXT_TOKEN + ")"),
                "正文文字色必须引用 " + EndingToastStyle.TEXT_TOKEN);
    }

    @Test
    @DisplayName("字号只由 ending.css 决定：提示正文 13px，Java 不写 font-size")
    void fontSizeComesFromCss() {
        assertTrue(block(resource(ENDING_CSS), ".wb-ach-toast-text").contains("font-size: 13px"),
                "提示正文按规范 13px 档，写在 .wb-ach-toast-text 里");
        for (int alpha : new int[] {0, 128, 255}) {
            assertFalse(EndingToastStyle.textColor(alpha).contains("font"), "Java 不碰字号");
            assertFalse(EndingToastStyle.background(alpha).contains("font"), "Java 不碰字号");
            assertFalse(EndingToastStyle.borderColor(alpha).contains("font"), "Java 不碰字号");
        }
    }

    @Test
    @DisplayName("ach-toast.html 里没有字面色值：样式只有 ending.css + EndingToastStyle 两处")
    void toastHtmlHasNoLiteralColors() {
        String html = resource(TOAST_HTML);
        assertFalse(html.matches("(?s).*#[0-9A-Fa-f]{6}.*"), "HTML 里不许写 HEX 颜色");
        assertFalse(html.contains("rgba("), "HTML 里不许写 rgba() 颜色");
        assertFalse(html.contains("font-size"), "HTML 里不许写字号");
    }

    // ---------------------------------------------------------------- 读 CSS / 工具

    /** {@code :root} 里的 {@code --wb-color-*} token（HEX 统一大写，方便比对）。 */
    private static Map<String, String> rootTokens() {
        String css = resource(ENDING_CSS);
        int root = css.indexOf(":root");
        assertTrue(root >= 0, "ending.css 必须有 :root token 块");
        int open = css.indexOf('{', root);
        int close = css.indexOf('}', open);
        assertTrue(open > 0 && close > open, "ending.css 的 :root 块要闭合");
        Map<String, String> tokens = new LinkedHashMap<>();
        Matcher m = Pattern.compile("(--wb-color-[a-z-]+)\\s*:\\s*#([0-9A-Fa-f]{6})")
                .matcher(css.substring(open + 1, close));
        while (m.find()) {
            tokens.put(m.group(1), m.group(2).toUpperCase(Locale.ROOT));
        }
        return tokens;
    }

    private static String hex(Map<String, String> tokens, String token) {
        String value = tokens.get(token);
        assertTrue(value != null, "ending.css 的 :root 里缺 token：" + token);
        return value;
    }

    private static String rgb(int value) {
        return String.format(Locale.ROOT, "%02X%02X%02X", (value >>> 16) & 0xFF, (value >>> 8) & 0xFF, value & 0xFF);
    }

    private static String rgba(String hex, double alpha) {
        int r = Integer.parseInt(hex.substring(0, 2), 16);
        int g = Integer.parseInt(hex.substring(2, 4), 16);
        int b = Integer.parseInt(hex.substring(4, 6), 16);
        return String.format(Locale.ROOT, "rgba(%d, %d, %d, %.2f)", r, g, b, alpha);
    }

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
