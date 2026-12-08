package com.yumo233.worldbox.client.ui;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
}
