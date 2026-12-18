package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Item 414：左侧重复选择面板 `#panel`（selection.html）已退役，全屏只剩右侧 `#selpanel` 一套选择面板。
 *
 * <p>语义锚：资源清单里不再有 selection.html、hud.css 里不再有 #panel / .wb-panel 选择器、
 * 覆盖层预算只给 EVENTLOG / PANEL 两块、右侧选中面板仍是 panel.html 的 #selpanel。</p>
 */
class PanelRetirementTest {

    private static String read(String path) {
        try (InputStream in = PanelRetirementTest.class.getResourceAsStream("/" + path)) {
            return in == null ? null : new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new AssertionError("读不到资源 " + path, e);
        }
    }

    @Test
    @DisplayName("selection.html 已从资源清单里删掉，classpath 里也读不到")
    void selectionPageIsGone() {
        assertNull(read("worldbox/pages/hud/selection.html"), "selection.html 不应再打进 jar");
        assertFalse(HudResources.UI_FILES.contains("selection.html"), "UI_FILES 不应再释放 selection.html");
    }

    @Test
    @DisplayName("hud.css 里不再有 #panel / .wb-panel 选择器")
    void cssHasNoLeftPanelSelectors() {
        String css = read("worldbox/pages/hud/hud.css");
        assertNotNull(css, "hud.css 读不到");
        assertFalse(css.contains("#panel"), "hud.css 不应再有 #panel");
        assertFalse(css.contains(".wb-panel"), "hud.css 不应再有 .wb-panel");
    }

    @Test
    @DisplayName("右侧 #selpanel 是唯一选择面板，预算只剩 EVENTLOG / PANEL 两块")
    void selpanelIsTheOnlySelectionPanel() {
        String panel = read("worldbox/pages/hud/panel.html");
        assertNotNull(panel, "panel.html 读不到");
        assertTrue(panel.contains("id=\"selpanel\""), "panel.html 仍应有 #selpanel");
        AuiHudScale.OverlayPage[] pages = AuiHudScale.OverlayPage.values();
        assertTrue(Arrays.asList(pages).contains(AuiHudScale.OverlayPage.PANEL), " PANEL 要还在");
        assertTrue(Arrays.asList(pages).contains(AuiHudScale.OverlayPage.EVENTLOG), "EVENTLOG 要还在");
        assertTrue(pages.length == 2, "浮层只剩 EVENTLOG / PANEL 两块（实际 " + pages.length + "）");
    }
}
