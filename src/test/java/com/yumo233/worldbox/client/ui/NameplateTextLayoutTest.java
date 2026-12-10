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

    /** 一块带装饰的牌（item 188）：首都 / 军牌戴头、同盟拼图、淡出 alpha 一起喂进去。 */
    private static Entry decorated(int kind, String name, int population, String target, boolean capital,
            int color, String playerUuid, java.util.List<String> allyUuids, float alpha) {
        FontMetrics metrics = new FontMetrics(name.length() * 9, digits(population) * 9, 0,
                target.isEmpty() ? 0 : target.length() * 9);
        int plateWidth = NameplateTextLayout.bannerWidth(metrics, kind, allyUuids.size());
        return new Entry(kind, name, population, target.isEmpty() ? 0 : 480, target, capital, color, plateWidth,
                0.0, 0.0,
                plateWidth * NameplateLayout.SCREEN_SCALE / 2,
                NameplateTextLayout.PLATE_H * NameplateLayout.SCREEN_SCALE / 2,
                playerUuid, allyUuids, alpha);
    }

    /** 把同盟成员凑成 n 个各不相同的假 UUID（拼图只数个数，不查皮肤，随便填）。 */
    private static java.util.List<String> uuids(int n) {
        java.util.List<String> list = new java.util.ArrayList<>();
        for (int i = 0; i < n; i++) {
            list.add(String.format("00000000-0000-0000-0000-%012d", i));
        }
        return java.util.List.copyOf(list);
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

    // ------------------------------------------------- 头像 / 皇冠 / 军旗（item 188 §一）

    /**
     * 首都：左端是玩家皮肤头，<b>不再画纹章圆盘图标</b>；皇冠是压在头像右上角内侧的小角标，
     * 尺寸约为头像的 1/3，且不越出牌面。
     */
    @Test
    void capitalWearsAvatarWithCrownBadge() {
        Entry entry = decorated(NameplateRenderer.KIND_CITY, "青石城", 285, "", true, KINGDOM,
                "069a79f4-44e9-4726-a5be-fca90e38aaf5", java.util.List.of(), 1.0F);
        Layout layout = NameplateTextLayout.layout(entry, 2, fm("青石城", 285));

        assertNotNull(layout);
        assertTrue(layout.avatar().present(), "首都左端必须是玩家皮肤头");
        assertEquals(0, layout.crestSize(), "戴头了就不再画纹章圆盘图标，免得糊在脸上");
        assertTrue(layout.crown().present(), "首都头顶要有皇冠角标");

        NameplateTextLayout.Rect avatar = layout.avatar();
        NameplateTextLayout.Rect crown = layout.crown();
        // 皇冠约 1/3 头像直径（6 牌面像素 vs 18），允许设备像素取整的 ±1
        assertTrue(Math.abs(crown.size() * 3 - avatar.size()) <= 3,
                "皇冠约为头像的 1/3，实际 头=" + avatar.size() + " 冠=" + crown.size());
        assertTrue(crown.x() >= avatar.x() && crown.x() + crown.size() <= avatar.x() + avatar.size(),
                "皇冠水平方向要落在头像内（贴右上角，不飘出去）");
        assertEquals(avatar.y(), crown.y(), "皇冠贴头像上沿");
        assertTrue(avatar.x() >= layout.left(), "头像不越出牌面左边界");
        assertTrue(avatar.y() >= layout.top() && avatar.y() + avatar.size() <= layout.bottom(),
                "头像不越出牌面上下边界");
        assertTrue(layout.nameX() > avatar.x() + avatar.size(), "文字在头像右边，不压在脸上");
    }

    /** 普通城：保留圆形纹章（城图标），不戴头也没有皇冠。 */
    @Test
    void ordinaryCityKeepsCrestWithoutAvatar() {
        Entry entry = decorated(NameplateRenderer.KIND_CITY, "白泉港", 120, "", false, KINGDOM,
                "069a79f4-44e9-4726-a5be-fca90e38aaf5", java.util.List.of(), 1.0F);
        Layout layout = NameplateTextLayout.layout(entry, 2, fm("白泉港", 120));

        assertNotNull(layout);
        assertFalse(layout.avatar().present(), "普通城不戴头（工单 §一.3）");
        assertFalse(layout.crown().present(), "皇冠只给首都");
        assertTrue(layout.crestSize() > 0, "普通城保留圆形纹章里的城图标");
        assertEquals(NameplateTextLayout.TEXT_START, NameplateTextLayout.textStart(NameplateRenderer.KIND_CITY),
                "城牌文字起点仍是纹章右边（24 牌面像素）");
    }

    /** 军牌：玩家头在左、军旗紧贴头右侧，文字再往右挪（38 牌面像素起）。 */
    @Test
    void armyWearsAvatarAndFlag() {
        Entry entry = decorated(NameplateRenderer.KIND_ARMY, "军队 3", 0, "白泉港", true, KINGDOM,
                "069a79f4-44e9-4726-a5be-fca90e38aaf5", java.util.List.of(), 1.0F);
        Layout layout = NameplateTextLayout.layout(entry, 2, new FontMetrics(36, 0, 0, 27));

        assertNotNull(layout);
        assertTrue(layout.avatar().present(), "军牌左边是玩家皮肤头");
        assertTrue(layout.flag().present(), "头像右边要有军旗");
        assertEquals(0, layout.crestSize(), "军牌不再画纹章圆盘");

        NameplateTextLayout.Rect avatar = layout.avatar();
        NameplateTextLayout.Rect flag = layout.flag();
        assertTrue(flag.x() >= avatar.x() + avatar.size(), "军旗在头的右边，不叠在一起");
        assertTrue(flag.x() < layout.nameX(), "军旗在文字左边");
        assertEquals(avatar.y() + avatar.size() / 2 - flag.size() / 2, flag.y(), "头与旗垂直居中对齐");
        assertEquals(NameplateLayout.ARMY_TEXT_START_PIXELS,
                NameplateTextLayout.textStart(NameplateRenderer.KIND_ARMY), "军牌文字从军旗右边起");
        assertTrue(layout.nameX() > layout.left()
                + NameplateTextLayout.px(NameplateLayout.ARMY_TEXT_START_PIXELS,
                        layout.width() / (double) entry.plateWidthPixels()) - 1,
                "军牌文字确实被推到军旗右侧");
    }

    /** 军牌不戴冠：军旗在头右侧，皇冠只属于首都城牌。 */
    @Test
    void armyHasNoCrown() {
        Entry entry = decorated(NameplateRenderer.KIND_ARMY, "军队 7", 0, "", false, KINGDOM, "", java.util.List.of(),
                1.0F);
        Layout layout = NameplateTextLayout.layout(entry, 2, new FontMetrics(36, 0, 0, 0));
        assertNotNull(layout);
        assertFalse(layout.crown().present(), "军队没有皇冠角标");
        assertTrue(layout.flag().present(), "没目的地也要画军旗");
    }

    /** 无 playerUuid（无主城 / 离线档）：仍然画头，贴图由 ResidentSkin 兜底默认皮肤。 */
    @Test
    void avatarStillDrawnWithoutPlayerUuid() {
        Entry entry = decorated(NameplateRenderer.KIND_CITY, "青石城", 285, "", true, KINGDOM, "",
                java.util.List.of(), 1.0F);
        Layout layout = NameplateTextLayout.layout(entry, 2, fm("青石城", 285));

        assertNotNull(layout);
        assertTrue(layout.avatar().present(), "没有属主也要有头像位（贴图兜底默认皮肤，不是不画）");
        assertEquals("", entry.playerUuid(), "空 UUID 原样保留，兜底交给 ResidentSkin");
        assertTrue(layout.crown().present(), "没 UUID 不影响它是首都");
    }

    /** 同盟拼图：一格 10 牌面像素、间距 11，最多 5 格；画在牌身内、右对齐。 */
    @Test
    void allyMosaicSitsInsideBannerRightAligned() {
        Entry entry = decorated(NameplateRenderer.KIND_CITY, "青石城", 285, "", true, KINGDOM, "", uuids(3), 1.0F);
        Layout layout = NameplateTextLayout.layout(entry, 2, fm("青石城", 285));

        assertNotNull(layout);
        NameplateTextLayout.AllyStrip allys = layout.allies();
        assertTrue(allys.present(), "3 个盟友要画拼图");
        assertEquals(3, allys.cells(), "3 个成员画 3 格");
        assertEquals(0, allys.overflow(), "装得下就没有「+N」");
        assertTrue(allys.y() >= layout.top(), "拼图上沿在牌身里（不挂到飘带外面）");
        assertTrue(allys.y() + allys.cellSize() <= layout.bottom(), "拼图下沿也在牌身里，一格不外溢");
        assertTrue(allys.x() >= layout.left(), "拼图左沿不越出牌面左沿");
        assertTrue(allys.x() + allys.cells() * allys.cellSize() <= layout.right() + 1,
                "拼图右端对齐牌面右边界（允许取整误差 1）");
        assertTrue(allys.cellSize() > 0 && allys.cellSize() <= allys.cells() * allys.cellSize());
    }

    /** 牌面按拼图带宽加宽：有盟友的牌比没盟友的宽整整几格（拼图才有地方落）。 */
    @Test
    void bannerWidthGrowsByAllyStrip() {
        FontMetrics metrics = fm("青石城", 285);
        int plain = NameplateTextLayout.bannerWidth(metrics, NameplateRenderer.KIND_CITY);
        int one = NameplateTextLayout.bannerWidth(metrics, NameplateRenderer.KIND_CITY, 1);
        int four = NameplateTextLayout.bannerWidth(metrics, NameplateRenderer.KIND_CITY, 4);
        assertEquals(plain + NameplateLayout.ALLY_CELL_PIXELS * 1, one, "1 个盟友加宽一格");
        assertEquals(plain + NameplateLayout.ALLY_CELL_PIXELS * 4, four, "4 个盟友加宽四格");
        assertEquals(plain, NameplateTextLayout.bannerWidth(metrics, NameplateRenderer.KIND_CITY, 0),
                "没有盟友时牌面宽与两参版完全一致");
    }

    /** 同盟拼图溢出：6 个成员 → 4 格头像 + 最后一格「+2」。 */
    @Test
    void allyMosaicOverflowShowsBadge() {
        Entry entry = decorated(NameplateRenderer.KIND_CITY, "青石城", 285, "", true, KINGDOM, "", uuids(6), 1.0F);
        Layout layout = NameplateTextLayout.layout(entry, 2, fm("青石城", 285));

        assertNotNull(layout);
        NameplateTextLayout.AllyStrip allys = layout.allies();
        assertEquals(4, allys.cells(), "最多 5 格，最后一格让给角标");
        assertEquals(2, allys.overflow(), "6 - 4 = 2 个没画");
        assertTrue(allys.badgeX() >= allys.x() + allys.cells() * allys.cellSize() - 1,
                "角标在头像格右边");
        assertTrue(allys.badgeX() < layout.right(), "角标不越出牌面右边界");
    }

    /** 同盟格数不超过 5（再多也是 4 + 角标）。 */
    @Test
    void allyMosaicNeverExceedsFiveSlots() {
        Entry entry = decorated(NameplateRenderer.KIND_CITY, "青石城", 285, "", true, KINGDOM, "", uuids(20), 1.0F);
        Layout layout = NameplateTextLayout.layout(entry, 2, fm("青石城", 285));
        assertNotNull(layout);
        assertEquals(NameplateLayout.MAX_ALLY_CELLS - 1, layout.allies().cells());
        assertEquals(16, layout.allies().overflow());
    }

    /** 没有玩家成员就不画拼图。 */
    @Test
    void noAllyMosaicWithoutPlayerMembers() {
        Entry entry = decorated(NameplateRenderer.KIND_CITY, "青石城", 285, "", true, KINGDOM, "",
                java.util.List.of(), 1.0F);
        Layout layout = NameplateTextLayout.layout(entry, 2, fm("青石城", 285));
        assertNotNull(layout);
        assertFalse(layout.allies().present(), "盟友都是 AI（没 playerUuid）时不画拼图");
    }

    // ------------------------------------------------- 整牌淡出（item 188 §二.4）

    /** 淡出：文字色的 alpha 跟着整块牌走，RGB 不变。 */
    @Test
    void textColorCarriesFadeAlpha() {
        assertEquals(KINGDOM, NameplateTextLayout.textColor(KINGDOM, 1.0F), "全实时不改一点颜色");
        assertEquals(0x4000FF00, NameplateTextLayout.textColor(KINGDOM, 0.25F),
                "淡到 25%：alpha 变 0x40，王国色不变");
        Entry faded = decorated(NameplateRenderer.KIND_CITY, "青石城", 285, "", false, KINGDOM, "",
                java.util.List.of(), 0.25F);
        Layout layout = NameplateTextLayout.layout(faded, 2, fm("青石城", 285));
        assertNotNull(layout);
        assertEquals(0x4000FF00, layout.textColor(), "版面算出来的文字色带淡出 alpha");
        assertEquals(0.25F, layout.alpha(), 1.0E-6, "alpha 原样带出去给图标层用");
    }

    /** 淡出夹在 [0,1]：喂 2 或 -1 都不会让颜色炸掉。 */
    @Test
    void entryAlphaIsClamped() {
        Entry tooBig = new Entry(NameplateRenderer.KIND_CITY, "城", 1, 0, "", false, KINGDOM, 64,
                0.0, 0.0, 64.0, 20.0, "", java.util.List.of(), 5.0F);
        assertEquals(1.0F, tooBig.alpha(), 1.0E-6);
        Entry tooSmall = new Entry(NameplateRenderer.KIND_CITY, "城", 1, 0, "", false, KINGDOM, 64,
                0.0, 0.0, 64.0, 20.0, "", java.util.List.of(), -2.0F);
        assertEquals(0.0F, tooSmall.alpha(), 1.0E-6);
    }

    /** 12 参兼容构造：老调用方（单测 / 其它渲染路径）不戴头、不淡出。 */
    @Test
    void legacyConstructorDefaultsToPlainPlate() {
        Entry plain = city(2, "青石城", 285, KINGDOM);
        assertEquals("", plain.playerUuid());
        assertTrue(plain.allyUuids().isEmpty());
        assertEquals(1.0F, plain.alpha(), 1.0E-6);
        Layout layout = NameplateTextLayout.layout(plain, 2, fm("青石城", 285));
        assertNotNull(layout);
        assertFalse(layout.avatar().present());
        assertEquals(KINGDOM, layout.textColor());
    }
}