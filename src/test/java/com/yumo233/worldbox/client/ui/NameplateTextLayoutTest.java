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
 * G240 / G241 的纯文字部分：单行、王国色、宽度自适应、低缩放剔牌。
 *
 * <p>这里不碰 MC：{@link FontMetrics} 的宽度是喂进去的假设值，判据只看版面算出来的
 * 坐标关系（字号 ≥ 1、文字不溢出牌底、城牌没有第二行、军牌才画箭头）。
 */
class NameplateTextLayoutTest {

    /** 王国色：绿。 */
    private static final int KINGDOM = 0xFF00FF00;

    private static int digits(int number) {
        return Integer.toString(number).length();
    }

    /** 汉字按 9 像素宽、数字按 9 像素宽，和旧版测试同一口径。 */
    private static FontMetrics fm(String name, int population) {
        return new FontMetrics(name.length() * 9, digits(population) * 9, 0, 0);
    }

    /**
     * 一块城牌（GUI 像素口径）：宽度用 {@link NameplateTextLayout#bannerWidth}，
     * 高度固定 {@link NameplateTextLayout#PLATE_H}，和渲染器喂 Entry 的方式一致。
     */
    private static Entry city(int guiScale, String name, int population, int color) {
        int plateWidth = NameplateTextLayout.bannerWidth(fm(name, population), NameplateRenderer.KIND_CITY);
        return new Entry(NameplateRenderer.KIND_CITY, name, population, 0, "", false, color, plateWidth,
                0.0, 0.0,
                plateWidth * NameplateLayout.SCREEN_SCALE / guiScale,
                NameplateTextLayout.PLATE_H * NameplateLayout.SCREEN_SCALE / guiScale);
    }

    private static Entry army(int guiScale, String name, String target) {
        FontMetrics metrics = new FontMetrics(name.length() * 9, 0, 0, target.length() * 9);
        int plateWidth = NameplateTextLayout.bannerWidth(metrics, NameplateRenderer.KIND_ARMY);
        return new Entry(NameplateRenderer.KIND_ARMY, name, 0, 480, target, true, KINGDOM, plateWidth,
                0.0, 0.0,
                plateWidth * NameplateLayout.SCREEN_SCALE / guiScale,
                NameplateTextLayout.PLATE_H * NameplateLayout.SCREEN_SCALE / guiScale);
    }

    @Test
    void cityPlateIsOneLineAndKingdomColored() {
        Entry entry = city(2, "青石城", 285, KINGDOM);
        Layout layout = NameplateTextLayout.layout(entry, 2, fm("青石城", 285));

        assertNotNull(layout, "3 个汉字 + 3 位人口应该摆得下");
        assertFalse(layout.drawTarget(), "城牌只有一行，不该画目标箭头");
        assertEquals(KINGDOM, layout.textColor(), "文字色必须取该城王国的颜色");
        assertTrue(layout.nameMaxFontPx() >= 1, "字号至少 1 像素");
        assertTrue(layout.rowBottom() <= layout.bottom(), "文字不许溢出牌底");
    }

    @Test
    void longNameStillFitsOneLine() {
        // 长城名：6 个汉字，牌宽按文字自适应
        Entry entry = city(2, "长望坡青石关隘", 120, KINGDOM);
        Layout layout = NameplateTextLayout.layout(entry, 2, fm("长望坡青石关隘", 120));

        assertNotNull(layout, "牌宽随文字变宽，长名字也摆得下");
        assertFalse(layout.drawTarget());
        assertEquals(KINGDOM, layout.textColor());
        assertTrue(layout.rowBottom() <= layout.bottom());
    }

    @Test
    void shortNameAndFourDigitPopulationStillFit() {
        Entry entry = city(2, "城", 1234, KINGDOM);
        Layout layout = NameplateTextLayout.layout(entry, 2, fm("城", 1234));

        assertNotNull(layout, "2 字名 + 4 位人口仍是单行");
        assertFalse(layout.drawTarget());
        assertTrue(layout.nameMaxFontPx() >= 1);
    }

    @Test
    void armyPlateDrawsArrowAndTarget() {
        Entry entry = army(2, "军队 3", "白泉港");
        Layout layout = NameplateTextLayout.layout(entry, 2, new FontMetrics(36, 0, 0, 27));

        assertNotNull(layout);
        assertTrue(layout.drawTarget(), "军牌要画「→ 目的地」");
        assertTrue(layout.arrowX() > 0, "箭头在文字右边界之前");
        assertTrue(layout.arrowX() < layout.targetX(), "箭头在目的地左边");
        assertTrue(layout.targetX() > 0);
        assertTrue(layout.rowBottom() <= layout.bottom());
    }

    @Test
    void readableFloorFollowsPlateWidthAndHeight() {
        // 可读门槛：40×10 设备像素（MIN_PLATE_W/H_DEVICE_PIXELS），差 1 像素就糊
        assertTrue(NameplateTextLayout.isReadable(40.0, 10.0, 1));
        assertFalse(NameplateTextLayout.isReadable(39.0, 10.0, 1), "差 1 设备像素宽就糊了");
        assertFalse(NameplateTextLayout.isReadable(40.0, 9.0, 1), "牌高不够摆不下");
        assertTrue(NameplateTextLayout.isReadable(20.0, 5.0, 2), "GUI 缩放 2 时口径翻倍");
        assertEquals(40, NameplateTextLayout.MIN_PLATE_W_DEVICE_PIXELS);
        assertEquals(10, NameplateTextLayout.MIN_PLATE_H_DEVICE_PIXELS);
    }

    @Test
    void lowGuiScaleRejectsBeforeDrawing() {
        // 低 GUI 缩放 + 牌面窄到 40 像素：字会糊成 1 个设备像素，整块牌该被剔
        int tiny = NameplateTextLayout.nameFontDevicePixels(40.0, NameplateLayout.BANNER_MIN_WIDTH_PIXELS, 1);
        assertTrue(tiny < NameplateTextLayout.MIN_TEXT_DEVICE_PIXELS,
                "40 像素宽时字号应低于可读阈值，实际 " + tiny);
        int big = NameplateTextLayout.nameFontDevicePixels(320.0, NameplateLayout.BANNER_MIN_WIDTH_PIXELS, 2);
        assertTrue(big >= NameplateTextLayout.MIN_TEXT_DEVICE_PIXELS,
                "320 像素宽时字号应达阈值，实际 " + big);
    }
}