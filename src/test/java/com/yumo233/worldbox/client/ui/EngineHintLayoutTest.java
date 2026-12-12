package com.yumo233.worldbox.client.ui;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.client.setup.PlacementHudLayout.Box;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * yumoai 引擎提示的宽度口径（工单 {@code worldbox-place-confirm-fix} C 条）：
 * 提示留在 yumoai 面板正常流里换行，宽度上限 = 面板内容宽 = {@code min(320, 视口宽 − 8) − 14}，
 * 任何视口下都满足「≤ 视口宽 − 16」，且整套落在面板矩形内（不脱离文档流、不被父 mask 裁掉）。
 */
@DisplayName("yumoai 引擎提示：面板内容宽与正常流")
class EngineHintLayoutTest {

    @Test
    @DisplayName("宽视口封顶：面板 320 减左右 14px 装饰 = 306")
    void capsAtYumoaiPanelContentWidth() {
        assertEquals(306, EngineHintLayout.hintWidth(960));
        assertEquals(306, EngineHintLayout.hintWidth(427));
        assertEquals(306, EngineHintLayout.hintWidth(336));
        assertEquals(306, EngineHintLayout.hintWidth(328)); // 328 − 8 = 320，正好贴面板上限
    }

    @Test
    @DisplayName("窄视口跟着视口收：宽 = 视口宽 − 8 − 14")
    void shrinksWithViewport() {
        assertEquals(305, EngineHintLayout.hintWidth(327));
        assertEquals(298, EngineHintLayout.hintWidth(320));
        assertEquals(278, EngineHintLayout.hintWidth(300));
        assertEquals(178, EngineHintLayout.hintWidth(200));
        assertEquals(78, EngineHintLayout.hintWidth(100));
        assertEquals(1, EngineHintLayout.hintWidth(20)); // 极窄视口别算出负数 / 零
        assertEquals(1, EngineHintLayout.hintWidth(10));
    }

    @Test
    @DisplayName("任何视口宽下都满足「≤ 视口宽 − 16」，且不超过 306")
    void neverExceedsViewportMinus16() {
        for (int guiWidth = 17; guiWidth <= 2000; guiWidth++) {
            int width = EngineHintLayout.hintWidth(guiWidth);
            assertTrue(width <= guiWidth - EngineHintLayout.VIEWPORT_INSET,
                    "视口 " + guiWidth + " 下提示宽 " + width + " 超过 视口宽 − 16");
            assertTrue(width <= 306, "提示宽 " + width + " 超过面板内容宽 306");
            assertTrue(width >= 1, "提示宽 " + width + " 小于 1");
        }
    }

    @Test
    @DisplayName("云端机位 427×240：提示矩形整套落在 yumoai 面板内，不越视口")
    void hintStaysInsidePanelOnCloudViewport() {
        int guiWidth = 427;
        int guiHeight = 240;
        // 面板高度按「日志 24 + 提示 3 行 + 上下 padding/border」估：24 + 40 + 10 ≈ 74
        Box panel = EngineHintLayout.panelBox(guiWidth, guiHeight, 74);
        // 提示在面板内容区底部：左 = 面板左 6 + 边框 2 + padding 5 = 13
        Box hint = new Box(13, panel.y() + 2 + 3 + 24, EngineHintLayout.hintWidth(guiWidth), 40);
        assertTrue(EngineHintLayout.staysInsidePanel(hint, panel), "提示 " + hint + " 跑出了面板 " + panel);
        assertTrue(hint.right() <= guiWidth, "提示框右缘 " + hint.right() + " 越过视口 " + guiWidth);
        assertTrue(hint.y() >= 0 && hint.bottom() <= guiHeight, "提示框超出视口高度");
        assertTrue(hint.width() <= guiWidth - EngineHintLayout.VIEWPORT_INSET);
    }

    @Test
    @DisplayName("脱离正常流的老做法会被判出去：钉到视口底部 bottom:4 的矩形不算在面板内")
    void fixedPositionHintIsOutsidePanel() {
        int guiWidth = 427;
        int guiHeight = 240;
        Box panel = EngineHintLayout.panelBox(guiWidth, guiHeight, 74);
        // 老方案：position:fixed; left:4; bottom:4; height 24 → y = 212
        Box oldHint = new Box(4, guiHeight - 4 - 24, EngineHintLayout.hintWidth(guiWidth), 24);
        assertFalse(EngineHintLayout.staysInsidePanel(oldHint, panel),
                "钉在视口底部的提示 " + oldHint + " 不该被当成面板内");
    }

    @Test
    @DisplayName("面板高度夹在 max-height 100 与视口内，换算出的矩形不越界")
    void panelBoxClampsToYumoaiMaxHeight() {
        Box tall = EngineHintLayout.panelBox(427, 240, 500);
        assertEquals(100, (int) tall.height(), "矮视口下面板 max-height 是 100");
        assertEquals(214, (int) tall.bottom(), "面板底边 = 视口高 − 26");
        assertEquals(114, (int) tall.y());
        Box normal = EngineHintLayout.panelBox(960, 540, 74);
        assertEquals(74, (int) normal.height());
        assertEquals(514, (int) normal.bottom());
        assertEquals(6, (int) normal.x());
        assertEquals(320, (int) normal.width());
    }

    @Test
    @DisplayName("常见视口尺寸扫一遍：提示矩形恒在面板内、恒不越视口")
    void staysInFlowAcrossTypicalViewports() {
        int[][] sizes = {{427, 240}, {480, 270}, {640, 360}, {854, 480}, {960, 540}, {1280, 720}, {1920, 1080}};
        for (int[] size : sizes) {
            int guiWidth = size[0];
            int guiHeight = size[1];
            Box panel = EngineHintLayout.panelBox(guiWidth, guiHeight, 74);
            Box hint = new Box(13, panel.y() + 29, EngineHintLayout.hintWidth(guiWidth), 40);
            String where = guiWidth + "×" + guiHeight;
            assertTrue(EngineHintLayout.staysInsidePanel(hint, panel), where + "：提示跑出面板 " + hint + " / " + panel);
            assertTrue(hint.right() <= guiWidth, where + "：提示框横向越界 " + hint);
            assertTrue(hint.y() >= 0 && hint.bottom() <= guiHeight, where + "：提示框纵向越界 " + hint);
        }
    }

    /** 假字体：每个字符 6px（ASCII 与 CJK 同宽，够测折行边界）。 */
    private static final java.util.function.ToIntFunction<String> SIX_PX_PER_CHAR = s -> s.length() * 6;

    @Test
    @DisplayName("提示折行走 yumoai 的 TextWrap：宽度口径 = 面板内容宽，超宽才折、装得下不折")
    void hintLinesUseSharedTextWrap() {
        // 427 视口 → 提示宽 306px = 51 字/行（6px/字）
        assertEquals(306, EngineHintLayout.hintWidth(427));
        String shortText = "按 F 确认落点";
        assertEquals(1, EngineHintLayout.hintLines(shortText, 427, SIX_PX_PER_CHAR).size(),
                "短提示装得下，不该折行");
        assertFalse(EngineHintLayout.hintNeedsWrap(shortText, 427, SIX_PX_PER_CHAR));

        String longText = "落点 (444, 444)：点「确定」在这里建部落，点「取消」换个地方，按住 Shift 可以微调，滚轮缩放地图看清周围地形";
        assertTrue(EngineHintLayout.hintNeedsWrap(longText, 427, SIX_PX_PER_CHAR), "长提示必须折行");
        java.util.List<String> lines = EngineHintLayout.hintLines(longText, 427, SIX_PX_PER_CHAR);
        assertTrue(lines.size() > 1);
        for (String line : lines) {
            assertTrue(SIX_PX_PER_CHAR.applyAsInt(line) <= EngineHintLayout.hintWidth(427),
                    "折出来的行超面板内容宽：" + line);
        }
        assertEquals(longText.replace(" ", ""),
                String.join("", lines).replace(" ", ""), "折行不该丢字");
    }
}
