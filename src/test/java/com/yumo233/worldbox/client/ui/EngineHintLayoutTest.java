package com.yumo233.worldbox.client.ui;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.client.setup.PlacementHudLayout.Box;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * yumoai 引擎提示行的宽度口径（工单 {@code worldbox-place-confirm-fix} C 条）：
 * 宽 = {@code min(320, 视口宽 − 16)}，任何视口下都不许超「视口宽 − 16」，也不许超过 yumoai 面板的 320。
 */
@DisplayName("yumoai 引擎提示行：宽度上限")
class EngineHintLayoutTest {

    @Test
    @DisplayName("宽视口封顶 320（跟 yumoai 的 --ya-hud-w 对齐）")
    void capsAtYumoaiPanelWidth() {
        assertEquals(320, EngineHintLayout.hintWidth(960));
        assertEquals(320, EngineHintLayout.hintWidth(427));
        assertEquals(320, EngineHintLayout.hintWidth(336)); // 336 − 16 = 320，正好贴上限
    }

    @Test
    @DisplayName("窄视口跟着视口收：宽 = 视口宽 − 16")
    void shrinksWithViewport() {
        assertEquals(304, EngineHintLayout.hintWidth(320));
        assertEquals(284, EngineHintLayout.hintWidth(300));
        assertEquals(184, EngineHintLayout.hintWidth(200));
        assertEquals(84, EngineHintLayout.hintWidth(100));
        assertEquals(1, EngineHintLayout.hintWidth(10)); // 极窄视口别算出负数 / 零
    }

    @Test
    @DisplayName("任何视口宽下都满足「≤ 视口宽 − 16」且 ≥ 1")
    void neverExceedsViewportMinus16() {
        for (int guiWidth = 17; guiWidth <= 2000; guiWidth++) {
            int width = EngineHintLayout.hintWidth(guiWidth);
            assertTrue(width <= guiWidth - EngineHintLayout.VIEWPORT_INSET,
                    "视口 " + guiWidth + " 下提示宽 " + width + " 超过 视口宽 − 16");
            assertTrue(width <= EngineHintLayout.HINT_WIDTH_CAP);
            assertTrue(width >= 1);
        }
    }

    /** hud.css 的两块常驻面板：左上 `#panel`、右上 `#selpanel`（各 176 宽、离边 6；矮视口左上改到 top 103）。 */
    private static Box leftPanel(int guiWidth, int guiHeight) {
        int top = guiHeight <= 400 ? 103 : 26;
        int height = (int) Math.min(Math.round(guiHeight * 0.4), Math.max(1, guiHeight - top - 4));
        return new Box(6, top, 176, height);
    }

    private static Box rightPanel(int guiWidth, int guiHeight) {
        int top = 26;
        int height = (int) Math.min(Math.round(guiHeight * 0.4), Math.max(1, guiHeight - top - 4));
        return new Box(guiWidth - 6 - 176, top, 176, height);
    }

    @Test
    @DisplayName("云端机位 427×240：提示框既不碰 #panel/#selpanel，也不越出视口")
    void keepsClearOfSidePanelsOnCloudViewport() {
        int guiWidth = 427;
        int guiHeight = 240;
        Box hint = EngineHintLayout.hintBox(guiWidth, guiHeight);
        Box left = leftPanel(guiWidth, guiHeight);
        Box right = rightPanel(guiWidth, guiHeight);
        assertFalse(hint.overlaps(left), "提示框 " + hint + " 压住了 #panel " + left);
        assertFalse(hint.overlaps(right), "提示框 " + hint + " 压住了 #selpanel " + right);
        assertTrue(hint.right() <= guiWidth, "提示框右缘 " + hint.right() + " 越过视口 " + guiWidth);
        assertTrue(hint.y() >= 0 && hint.bottom() <= guiHeight, "提示框超出视口高度");
        assertTrue(hint.width() <= guiWidth - EngineHintLayout.VIEWPORT_INSET);
    }

    @Test
    @DisplayName("常见视口尺寸扫一遍：提示框恒在视口内、恒不碰两块侧板")
    void staysClearAcrossTypicalViewports() {
        int[][] sizes = {{427, 240}, {480, 270}, {640, 360}, {854, 480}, {960, 540}, {1280, 720}, {1920, 1080}};
        for (int[] size : sizes) {
            int guiWidth = size[0];
            int guiHeight = size[1];
            Box hint = EngineHintLayout.hintBox(guiWidth, guiHeight);
            String where = guiWidth + "×" + guiHeight;
            assertFalse(hint.overlaps(leftPanel(guiWidth, guiHeight)), where + "：提示框压住 #panel");
            assertFalse(hint.overlaps(rightPanel(guiWidth, guiHeight)), where + "：提示框压住 #selpanel");
            assertTrue(hint.x() >= 0 && hint.right() <= guiWidth, where + "：提示框横向越界 " + hint);
            assertTrue(hint.y() >= 0 && hint.bottom() <= guiHeight, where + "：提示框纵向越界 " + hint);
        }
    }
}
