package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.client.ui.NameplateTextLayout.Entry;
import com.yumo233.worldbox.client.ui.NameplateTextLayout.FontMetrics;
import com.yumo233.worldbox.client.ui.NameplateTextLayout.Layout;

/**
 * G240 / G241 的纯数学部分：1 个字体像素必须是整数个设备像素，四段文字不许出格、不许互相压。
 *
 * <p>「常规机位」= 牌面宽 148 牌面像素 × 1.25 × guiScale 设备像素（{@code NameplateLayout.SCREEN_SCALE}），
 * 也就是正交段和 32～256 格透视段的实际尺寸。</p>
 */
class NameplateTextLayoutTest {

    /** 城名「青石城」3 个汉字 = 27 字体像素；人口「60」；兵力「1200」；目标城「白泉港」27。 */
    private static final FontMetrics WIDE = new FontMetrics(27, 12, 24, 27);

    private static Entry city(double left, double top, double width, double height, int allies) {
        return new Entry(NameplateRenderer.KIND_CITY, "青石城", 60, 1200, "白泉港", false, allies,
                left, top, width, height);
    }

    /** 常规机位的一块城牌（GUI 像素）。 */
    private static Entry baseCity(int guiScale, int allies) {
        double w = NameplateTextLayout.CITY_PLATE_W * 1.25;
        double h = NameplateTextLayout.CITY_PLATE_H * 1.25;
        return city(120.0, 80.0, w, h, allies);
    }

    private static Layout layoutOf(Entry entry, int guiScale, FontMetrics metrics) {
        Layout layout = NameplateTextLayout.layout(entry, NameplateTextLayout.CITY_PLATE_W,
                NameplateTextLayout.CITY_PLATE_H, guiScale, metrics);
        assertNotNull(layout, "常规机位的牌子必须能排版");
        return layout;
    }

    @Test
    void fontPixelsAreWholeDevicePixelsAtEveryGuiScale() {
        for (int guiScale = 1; guiScale <= 5; guiScale++) {
            Layout layout = layoutOf(baseCity(guiScale, 0), guiScale, WIDE);
            // 常规机位：城名 1.5 牌面像素、正文 1.0 牌面像素 → 2 / 1 个 GUI 像素
            assertEquals(2, layout.nameScale(), "guiScale=" + guiScale + " 城名字号不变");
            assertEquals(1, layout.rowScale(), "guiScale=" + guiScale + " 正文字号不变");
            assertEquals(0, layout.nameDevicePerFontPixel() % guiScale, "城名必须是整数个设备像素");
            assertEquals(0, layout.rowDevicePerFontPixel() % guiScale, "正文必须是整数个设备像素");
            assertTrue(layout.nameDevicePerFontPixel() > 0);
            assertTrue(layout.rowDevicePerFontPixel() > 0);
        }
        // GUI 缩放 2（最常见）：正文 1 字体像素 = 2 设备像素，与「视角被强制…」提示行同款
        assertEquals(2, layoutOf(baseCity(2, 0), 2, WIDE).rowDevicePerFontPixel());
    }

    @Test
    void textScaleFollowsPlateSizeButStaysInteger() {
        // 透视远端牌面被放大 8 倍：字号跟着长，但仍是整数倍
        for (double factor = 0.25; factor <= 8.0; factor *= 2.0) {
            double w = NameplateTextLayout.CITY_PLATE_W * 1.25 * 2 * factor;
            double h = NameplateTextLayout.CITY_PLATE_H * 1.25 * 2 * factor;
            Entry entry = city(10.0, 10.0, w, h, 0);
            Layout layout = NameplateTextLayout.layout(entry, NameplateTextLayout.CITY_PLATE_W,
                    NameplateTextLayout.CITY_PLATE_H, 2, WIDE);
            assertNotNull(layout, "factor=" + factor);
            assertEquals(0, layout.nameDevicePerFontPixel() % 2, "factor=" + factor);
            assertEquals(0, layout.rowDevicePerFontPixel() % 2, "factor=" + factor);
            assertTrue(layout.nameScale() >= layout.rowScale(), "城名不该比正文小（factor=" + factor + "）");
        }
    }

    @Test
    void fourTextRunsStayInsideThePlate() {
        for (int guiScale = 1; guiScale <= 3; guiScale++) {
            Layout layout = layoutOf(baseCity(guiScale, 2), guiScale, WIDE);
            // 城名：不压人口图标
            assertTrue(layout.nameRight(WIDE.name()) <= layout.popIconX(),
                    "城名右边界 " + layout.nameRight(WIDE.name()) + " 压到人口图标 " + layout.popIconX());
            // 城名一行不许压到第二行
            assertTrue(layout.nameBottom() <= layout.row2Y(), "城名压到第二行了");
            // 人口：不越右边距
            assertTrue(layout.popX() + WIDE.population() * layout.rowDevicePerFontPixel() <= layout.right(),
                    "人口越出右边界");
            // 第二行：兵力不压目标图标
            assertTrue(layout.troopsX() + WIDE.troops() * layout.rowDevicePerFontPixel() <= layout.targetIconX(),
                    "兵力压到目标图标");
            // 目标城名：不压同盟拼图
            assertTrue(layout.targetX() + layout.targetMaxFontPx() * layout.rowDevicePerFontPixel()
                    <= layout.mosaicLeft(), "目标城名压到同盟拼图");
            // 整行还在牌里
            assertTrue(layout.rowBottom() <= layout.bottom(), "第二行超出牌底");
            // 左上角也不许出牌
            assertTrue(layout.nameX() >= layout.left());
            assertTrue(layout.nameY() >= layout.top());
        }
    }

    @Test
    void layoutPixelsAreDevicePixelsAnchoredToThePlate() {
        Layout at1 = layoutOf(baseCity(1, 3), 1, WIDE);
        Layout at2 = layoutOf(baseCity(2, 3), 2, WIDE);
        // 设备像素口径：GUI 缩放 2 的所有坐标正好是缩放 1 的两倍（同一块牌、同一个位置）。
        // 容差 2 个设备像素：缩放 1 那一侧要把 26 × 1.25 = 32.5 这类半像素四舍五入，
        // 缩放 2 那一侧是 26 × 2.5 = 65 正好整数，两边差 1 是取整差、不是量纲混用。
        assertCloseToDouble(at1.left(), at2.left());
        assertCloseToDouble(at1.top(), at2.top());
        assertCloseToDouble(at1.width(), at2.width());
        assertCloseToDouble(at1.height(), at2.height());
        assertCloseToDouble(at1.nameX(), at2.nameX());
        assertCloseToDouble(at1.popIconSize(), at2.popIconSize());
    }

    /** 断言 {@code big == small × 2}，允许 ±2 个设备像素的取整差。 */
    private static void assertCloseToDouble(int small, int big) {
        assertTrue(Math.abs(small * 2 - big) <= 2, "guiScale=2 的读数 " + big + " 应约等于 guiScale=1 的 " + small + " × 2");
    }

    @Test
    void tinyPlateDrawsNothing() {
        Entry tiny = city(0.0, 0.0, 5.0, 3.0, 0);
        assertEquals(null, NameplateTextLayout.layout(tiny, NameplateTextLayout.CITY_PLATE_W,
                NameplateTextLayout.CITY_PLATE_H, 2, WIDE));
    }

    @Test
    void longTargetNameIsTruncatedInsteadOfOverlapping() {
        FontMetrics longTarget = new FontMetrics(27, 12, 24, 400);
        Layout layout = layoutOf(baseCity(2, 5), 2, longTarget);
        assertTrue(layout.drawTarget(), "目标城名该画");
        assertTrue(layout.targetMaxFontPx() * layout.rowDevicePerFontPixel()
                <= layout.mosaicLeft() - layout.targetX(), "长目标城名越界");
        assertFalse(layout.targetMaxFontPx() > longTarget.target(), "截断量不能比原文还长");
    }

    @Test
    void armyPlateHasItsOwnSize() {
        Entry army = new Entry(NameplateRenderer.KIND_ARMY, "北伐军", 0, 480, "青石城", true, 0,
                100.0, 50.0, NameplateTextLayout.ARMY_PLATE_W * 1.25, NameplateTextLayout.ARMY_PLATE_H * 1.25);
        Layout layout = NameplateTextLayout.layout(army, NameplateTextLayout.ARMY_PLATE_W,
                NameplateTextLayout.ARMY_PLATE_H, 2, new FontMetrics(27, 0, 24, 27));
        assertNotNull(layout);
        assertEquals(0, layout.rowDevicePerFontPixel() % 2);
        assertTrue(layout.rowBottom() <= layout.bottom());
    }
}
