package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.god.GodActionKind;

/**
 * Item 245 的资产侧：能力格画的是高清 Twemoji 图标，不再是中文短标签（原来只有「抬高」「压低」
 * 「抹平」三个字，40×18 的格子里 9px 字号挤成一片）。
 *
 * <p>钉四件事，任何一件被打回都会变红：</p>
 * <ol>
 *   <li>每个 {@link GodActionKind} 都有同名 PNG，且带 {@code .mcmeta} 的线性过滤（不然 72×72
 *       的图在 14px 格子里会被块状缩小）；</li>
 *   <li>{@code god.html} 里每格是 {@code <img id="<htmlId>-ico" src="/worldbox/icons/<iconName>.png">}，
 *       页面路径与 {@link GodActionKind#iconName()} 一个字母都不能差（{@code HudResources} 按这张表
 *       解包，写错了就是一片空白格）；</li>
 *   <li>格子里<b>没有中文</b>——这就是「不再用文字」这条口径的回归钉子；</li>
 *   <li>图标样式里不许出现 {@code image-rendering: pixelated}（像素化只属于地图精灵，见 G242）。</li>
 * </ol>
 */
class GodIconAssetTest {

    private static final String ICON_ROOT = "assets/worldbox/textures/gui/icons/";

    private static ClassLoader loader() {
        return GodIconAssetTest.class.getClassLoader();
    }

    private static String text(String classpath) throws IOException {
        try (InputStream in = loader().getResourceAsStream(classpath)) {
            assertNotNull(in, "找不到资源：" + classpath);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static String page() throws IOException {
        return text("worldbox/pages/hud/god.html");
    }

    /** 取 {@code id="<cellId>"} 起到它自己的 {@code </div>} 为止（格子是单层 div + 一张 img）。 */
    private static String cellBlock(String html, String cellId) {
        int start = html.indexOf("id=\"" + cellId + "\"");
        assertTrue(start >= 0, "god.html 里没有 " + cellId);
        int end = html.indexOf("</div>", start);
        assertTrue(end > start, cellId + " 没有闭合的 </div>");
        return html.substring(start, end);
    }

    /** 取某条 CSS 规则的声明块（从选择器到第一处 {@code }}）。 */
    private static String cssBlock(String css, String selector) {
        int start = css.indexOf(selector + " {");
        assertTrue(start >= 0, "hud.css 里没有 " + selector + " 规则");
        int end = css.indexOf('}', start);
        assertTrue(end > start, selector + " 规则没有闭合");
        return css.substring(start, end);
    }

    @Test
    @DisplayName("每个能力都有图标文件，且带打开线性过滤的 mcmeta")
    void everyKindHasAnIconFile() throws IOException {
        for (GodActionKind kind : GodActionKind.values()) {
            String png = ICON_ROOT + kind.iconName() + ".png";
            assertNotNull(loader().getResource(png), "缺图标：" + png);
            String mcmeta = text(png + ".mcmeta");
            assertTrue(mcmeta.contains("\"blur\"") && mcmeta.contains("true"),
                    png + ".mcmeta 没打开 blur：" + mcmeta);
        }
    }

    @Test
    @DisplayName("god.html 的能力格是 img，src 指着自己的 iconName()")
    void cellsPointAtTheirOwnIcons() throws IOException {
        String html = page();
        for (GodActionKind kind : GodActionKind.values()) {
            String block = cellBlock(html, kind.htmlId());
            String expectedId = "id=\"" + kind.htmlId() + "-ico\"";
            String expectedSrc = "src=\"/worldbox/icons/" + kind.iconName() + ".png\"";
            assertTrue(block.contains(expectedId), kind.htmlId() + " 里没有 " + expectedId + "：" + block);
            assertTrue(block.contains(expectedSrc), kind.htmlId() + " 里没有 " + expectedSrc + "：" + block);
            assertTrue(block.contains("wb-god-ico"), kind.htmlId() + " 的 img 没挂 .wb-god-ico：" + block);
            assertTrue(block.contains("alt=\"\""), kind.htmlId() + " 的 img 缺空 alt：" + block);
        }
    }

    @Test
    @DisplayName("能力格里不再有中文标签")
    void cellsCarryNoText() throws IOException {
        String html = page();
        for (GodActionKind kind : GodActionKind.values()) {
            String block = cellBlock(html, kind.htmlId());
            for (int i = 0; i < block.length(); i++) {
                char c = block.charAt(i);
                assertFalse(c >= '\u4e00' && c <= '\u9fff',
                        kind.htmlId() + " 格子里还有中文（图标已经取代文字）：" + block);
            }
        }
    }

    /**
     * Item 684：能力格用的每个图标都必须列进 {@link HudResources#ICON_NAMES}，不然资源不会解包到
     * {@code apricity/worldbox/icons/}，AUI 侧就报「未找到图片资源」，格子里是空白。
     */
    @Test
    @DisplayName("每个能力图标都进了 HudResources 的解包清单")
    void everyIconIsInExtractionList() {
        for (GodActionKind kind : GodActionKind.values()) {
            String name = kind.iconName();
            assertTrue(HudResources.ICON_NAMES.contains(name),
                    kind + " 的图标 " + name + " 不在 HudResources.ICON_NAMES 里，白格子不会解包");
        }
    }

    @Test
    @DisplayName("图标样式不许像素化（像素化只属于地图精灵）")
    void iconCssIsNeverPixelated() throws IOException {
        String css = text("worldbox/pages/hud/hud.css");
        String rule = cssBlock(css, ".wb-god-ico");
        assertFalse(rule.contains("pixelated"),
                ".wb-god-ico 不能开 image-rendering: pixelated（72×72 高清图会被块状放大）");
    }
}
