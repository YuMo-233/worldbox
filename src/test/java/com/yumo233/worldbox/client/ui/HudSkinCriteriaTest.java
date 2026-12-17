package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

/**
 * Item 372 静态判据：HUD 皮肤的马卡龙色板、日志气泡/淡入淡出、拖动把手这三件事必须落在文件里。
 *
 * <p>只看源文件文本，不起界面（云端 GameTest 与视觉场景另有像素/行为证据）。</p>
 */
class HudSkinCriteriaTest {
    private static final Path HUD = Path.of("src/main/resources/worldbox/pages/hud");

    private static String read(String name) throws IOException {
        return Files.readString(HUD.resolve(name), StandardCharsets.UTF_8);
    }

    private static String rule(String css, String selector) {
        int at = css.lastIndexOf(selector + " {");
        assertTrue(at >= 0, "hud.css 里找不到规则 " + selector);
        return css.substring(at, css.indexOf('}', at));
    }

    @Test
    void 马卡龙六色与墨色令牌都在hud_css里() throws IOException {
        String css = read("hud.css");
        for (String name : new String[] {"mint", "peach", "sakura", "sky", "lemon", "lavender"}) {
            assertTrue(css.contains("--wb-color-accent-" + name + ":"), name + " 面色令牌缺");
            assertTrue(css.contains("--wb-color-accent-" + name + "-ink:"), name + " 墨色令牌缺");
        }
        assertTrue(css.contains("--wb-paper-fiber:"), "纸纹变量缺");
    }

    @Test
    void 事件日志是气泡加_mask渐隐加高斯模糊() throws IOException {
        String css = read("hud.css");
        String log = rule(css, ".wb-log");
        assertTrue(log.contains("mask-image:"), ".wb-log 没有 mask-image 渐隐");
        assertTrue(log.contains("backdrop-filter:"), ".wb-log 没有 backdrop-filter 高斯模糊");
        assertTrue(log.contains("border: none"), ".wb-log 还留着外框");
        assertTrue(log.contains("background-color: transparent"), ".wb-log 还留着底板");
        String row = rule(css, ".wb-log-row");
        int at = row.indexOf("border-radius:");
        assertTrue(at >= 0, ".wb-log-row 没有圆角");
        double radius = Double.parseDouble(row.substring(at + "border-radius:".length(), row.indexOf("px", at)).trim());
        assertTrue(radius >= 10.0, "气泡圆角 " + radius + " 小于 10px");
        assertTrue(row.contains("border: none"), ".wb-log-row 不许有描边");
        assertFalse(row.contains("border-left"), ".wb-log-row 不许有左边条");
    }

    @Test
    void 事件日志有拖动把手且是独立元素() throws IOException {
        String html = read("eventlog.html");
        assertTrue(html.contains("id=\"log-handle\""), "eventlog.html 缺 #log-handle 把手");
        assertTrue(html.contains("wb-log-handle"), "eventlog.html 缺 wb-log-handle 类");
        assertTrue(html.contains("wb-log-grip"), "eventlog.html 缺 wb-log-grip 抓手");
        String css = read("hud.css");
        assertTrue(rule(css, ".wb-log-handle").contains("cursor:"), "把手没有手型光标");
    }
}
