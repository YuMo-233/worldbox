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
 * <p>「常规机位」= 牌面宽 148 牌面像素 × 1.25 = 185 <b>设备</b>像素（{@code NameplateLayout.SCREEN_SCALE}
 * 按帧缓冲物理像素算），跟 GUI 缩放无关；喂给版面的 {@code ScreenBox} 是 GUI 像素口径，
 * 所以 GUI 宽要写成 {@code 185 / guiScale}。于是「设备像素 / 牌面像素」{@code u} 恒为 1.25，
 * 字号 {@code k = round(牌面字号 × 1.25 / guiScale)}。</p>
 */
class NameplateTextLayoutTest {

    /** 城名「青石城」3 个汉字 = 27 字体像素；人口「60」；兵力「1200」；目标城「白泉港」27。 */
    private static final FontMetrics WIDE = new FontMetrics(27, 12, 24, 27);

    private static Entry city(double left, double top, double width, double height, int allies) {
        return new Entry(NameplateRenderer.KIND_CITY, "青石城", 60, 1200, "白泉港", false, allies,
                left, top, width, height);
    }

    /**
     * 常规机位的一块城牌（GUI 像素）。
     *
     * <p>牌面是<b>世界空间</b>的 billboard：打底尺寸按帧缓冲物理像素算
     * （{@code NameplateLayout.baseWorldPerPixel(framebufferHeight)} × {@code SCREEN_SCALE}），
     * 所以牌面在屏幕上恒是 {@code 148 × 1.25 = 185} 物理像素宽，跟 GUI 缩放无关；
     * 而 {@code ScreenBox} 用 {@code getGuiScaledWidth()} 投影，喂给版面的口径是 GUI 像素，
     * 必须除掉 guiScale。喂错了量出来的字号就不对应真机（旧版注释按 185 GUI 像素喂，
     * 等于把牌放大 guiScale 倍，量出的城名字号比真机大）。</p>
     */
    private static Entry baseCity(int guiScale, int allies) {
        double w = NameplateTextLayout.CITY_PLATE_W * NameplateLayout.SCREEN_SCALE / guiScale;
        double h = NameplateTextLayout.CITY_PLATE_H * NameplateLayout.SCREEN_SCALE / guiScale;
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
            int name = layout.nameDevicePerFontPixel();
            int row = layout.rowDevicePerFontPixel();
            assertTrue(name >= 1 && row >= 1, "guiScale=" + guiScale + " 字号至少 1 个设备像素");
            assertTrue(name >= row, "城名不该比正文小（guiScale=" + guiScale + "）");
            // pose 的缩放倍数乘回 GUI 缩放，正好等于设备像素/字体像素这个整数
            assertTrue(Math.abs(layout.nameScaleFactor() * guiScale - name) < 1e-4, "城名缩放倍数对不上");
            assertTrue(Math.abs(layout.rowScaleFactor() * guiScale - row) < 1e-4, "正文缩放倍数对不上");
        }
        // GUI 缩放 1：城名 2 设备像素、正文 1 设备像素
        Layout at1 = layoutOf(baseCity(1, 0), 1, WIDE);
        assertEquals(2, at1.nameDevicePerFontPixel());
        assertEquals(1, at1.rowDevicePerFontPixel());
        // GUI 缩放 2（最常见）：城名与正文都是 1 个 GUI 像素 = 2 设备像素，
        // 与「视角被强制…」提示行同款（提示行由 drawString 画，1 字体像素 = guiScale 设备像素）
        Layout at2 = layoutOf(baseCity(2, 0), 2, WIDE);
        assertEquals(2, at2.nameDevicePerFontPixel());
        assertEquals(2, at2.rowDevicePerFontPixel());
    }

    @Test
    void highGuiScaleShrinksTextToStayInsideThePlate() {
        // GUI 缩放 ≥3：牌面在屏幕上仍只有 50 设备像素高，两行「至少 1 个 GUI 像素」的字
        // 要 9 + 9 个字体像素 × guiScale ≥ 54 设备像素，塞不下 —— 按剩下的高度收字号，
        // 仍是整数个设备像素（不糊），只是比提示行小一档。
        for (int guiScale = 3; guiScale <= 5; guiScale++) {
            Layout layout = layoutOf(baseCity(guiScale, 0), guiScale, WIDE);
            assertTrue(layout.rowDevicePerFontPixel() < guiScale,
                    "guiScale=" + guiScale + " 应已按牌高收字号");
            assertTrue(layout.row2Y() + (NameplateTextLayout.GLYPH_LINE_PX - 1) * layout.rowDevicePerFontPixel()
                    <= layout.bottom(), "guiScale=" + guiScale + " 第二行压出牌底");
            assertTrue(layout.nameY() + NameplateTextLayout.GLYPH_LINE_PX * layout.nameDevicePerFontPixel()
                    <= layout.row2Y(), "guiScale=" + guiScale + " 城名压到第二行");
        }
        assertEquals(2, layoutOf(baseCity(3, 0), 3, WIDE).rowDevicePerFontPixel());
    }

    @Test
    void textScaleFollowsPlateSizeButStaysInteger() {
        // 透视近处牌面被放大 8 倍：字号跟着长，但仍是整数个设备像素；城名不小于正文
        int lastRow = 0;
        for (double factor = 0.25; factor <= 8.0; factor *= 2.0) {
            double w = NameplateTextLayout.CITY_PLATE_W * 1.25 * 2 * factor;
            double h = NameplateTextLayout.CITY_PLATE_H * 1.25 * 2 * factor;
            Entry entry = city(10.0, 10.0, w, h, 0);
            Layout layout = NameplateTextLayout.layout(entry, NameplateTextLayout.CITY_PLATE_W,
                    NameplateTextLayout.CITY_PLATE_H, 2, WIDE);
            assertNotNull(layout, "factor=" + factor);
            assertTrue(layout.nameDevicePerFontPixel() >= layout.rowDevicePerFontPixel(), "factor=" + factor);
            assertTrue(layout.rowDevicePerFontPixel() >= lastRow, "牌面越大字号不该越小（factor=" + factor + "）");
            lastRow = layout.rowDevicePerFontPixel();
            assertTrue(layout.rowDevicePerFontPixel() <= NameplateTextLayout.MAX_TEXT_SCALE * 2, "字号封顶");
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
            // 字形本身（8 字体像素 = 行盒 9 减去 1 像素行距）不许出牌底
            assertTrue(layout.row2Y() + (NameplateTextLayout.GLYPH_LINE_PX - 1) * layout.rowDevicePerFontPixel()
                    <= layout.bottom(), "第二行超出牌底");
            // 左上角也不许出牌
            assertTrue(layout.nameX() >= layout.left());
            assertTrue(layout.nameY() >= layout.top());
        }
    }

    @Test
    void layoutPixelsAreDevicePixelsAnchoredToThePlate() {
        Layout at1 = layoutOf(baseCity(1, 3), 1, WIDE);
        Layout at2 = layoutOf(baseCity(2, 3), 2, WIDE);
        // 牌面按物理像素打底：两种 GUI 缩放下牌面在屏幕上都是 185 × 50 设备像素（观感大小不变）
        assertEquals(at1.width(), at2.width());
        assertEquals(at1.height(), at2.height());
        // 牌子左上是 GUI 像素乘 guiScale：缩放 2 的设备坐标正好是缩放 1 的两倍
        assertCloseToDouble(at1.left(), at2.left());
        assertCloseToDouble(at1.top(), at2.top());
        // 牌内偏移按「牌面像素 × u」算，两边设备像素上是同一个值（u 恒 1.25）
        assertNear(at1.nameX() - at1.left(), at2.nameX() - at2.left(), "城名牌内横向偏移");
        assertNear(at1.popIconSize(), at2.popIconSize(), "人口图标边长");
        // 所有坐标都落在 GUI 像素网格上，字形的每条边才落在整数设备像素上
        for (int v : new int[] {at2.left(), at2.top(), at2.nameX(), at2.nameY(), at2.popIconX(), at2.row2Y()}) {
            assertEquals(0, Math.floorMod(v, 2), "guiScale=2 的坐标必须落在偶数设备像素上：" + v);
        }
    }

    /** 断言两个设备像素读数相差不超过 {@code tol}。 */
    private static void assertNear(int a, int b, String what) {
        assertTrue(Math.abs(a - b) <= 2, what + "：" + a + " 与 " + b + " 相差超过 2 设备像素");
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
        // 渲染器剔除与版面 null 必须是同一根线：isReadable 说不行，layout 就必须返回 null
        assertFalse(NameplateTextLayout.isReadable(5.0, 3.0, 2));
    }

    @Test
    void readableLineMatchesLayoutNullExactly() {
        double[][] sizes = {{11.6, 5.0}, {12.0, 5.0}, {12.0, 4.6}, {30.0, 20.0},
                {79.0, 43.0}, {80.0, 43.0}, {160.0, 43.0}};
        for (int guiScale = 1; guiScale <= 4; guiScale++) {
            for (double[] size : sizes) {
                Entry entry = city(0.0, 0.0, size[0], size[1], 0);
                boolean readable = NameplateTextLayout.isReadable(size[0], size[1], guiScale);
                Layout layout = NameplateTextLayout.layout(entry, NameplateTextLayout.CITY_PLATE_W,
                        NameplateTextLayout.CITY_PLATE_H, guiScale, WIDE);
                assertEquals(readable, layout != null,
                        "GUI缩放 " + guiScale + " 尺寸 " + size[0] + "×" + size[1]);
            }
        }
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
        // 军牌同样按物理像素打底：162 × 1.25 = 202.5 设备像素宽，GUI 宽要除掉缩放
        Entry army = new Entry(NameplateRenderer.KIND_ARMY, "北伐军", 0, 480, "青石城", true, 0,
                100.0, 50.0, NameplateTextLayout.ARMY_PLATE_W * NameplateLayout.SCREEN_SCALE / 2,
                NameplateTextLayout.ARMY_PLATE_H * NameplateLayout.SCREEN_SCALE / 2);
        Layout layout = NameplateTextLayout.layout(army, NameplateTextLayout.ARMY_PLATE_W,
                NameplateTextLayout.ARMY_PLATE_H, 2, new FontMetrics(27, 0, 24, 27));
        assertNotNull(layout);
        assertEquals(0, layout.rowDevicePerFontPixel() % 2);
        assertTrue(layout.rowBottom() <= layout.bottom());
    }

    @Test
    void tiny_font_on_low_gui_scale_is_rejected_before_drawing() {
        // 低 GUI 缩放 + 牌面在屏幕上只摆得下一两个牌面像素：字会画成 1 个设备像素的糊点。
        // 判据与 layout() 同一套算法，渲染器用它在画空板子之前就把整块牌剔掉（2026-12-08）。
        int tiny = NameplateTextLayout.nameFontDevicePixels(40.0, NameplateTextLayout.CITY_PLATE_W, 1);
        assertTrue(tiny < NameplateTextLayout.MIN_TEXT_DEVICE_PIXELS,
                "GUI 缩放 1、牌面只剩 40 像素宽时字号应低于可读阈值，实际 " + tiny);
        int big = NameplateTextLayout.nameFontDevicePixels(320.0, NameplateTextLayout.CITY_PLATE_W, 2);
        assertTrue(big >= NameplateTextLayout.MIN_TEXT_DEVICE_PIXELS,
                "GUI 缩放 2、牌面 320 像素宽时字号应达阈值，实际 " + big);
        assertEquals(NameplateTextLayout.MIN_TEXT_DEVICE_PIXELS, 2, "可读阈值就是 2 个设备像素");
    }
}
