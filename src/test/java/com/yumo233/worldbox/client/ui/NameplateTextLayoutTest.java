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
    /** 一块带装饰的牌（item 188）：城主格按 capital / 军牌自动加在队首，其余格按传入顺序排。 */
    private static Entry decorated(int kind, String name, int population, String target, boolean capital,
            int color, String playerUuid, java.util.List<NameplateLayout.AllyCell> allyCells, float alpha) {
        boolean leader = capital || kind == NameplateRenderer.KIND_ARMY;
        java.util.List<NameplateLayout.AllyCell> cells = new java.util.ArrayList<>(allyCells.size() + 1);
        if (leader) {
            cells.add(NameplateLayout.AllyCell.leader(playerUuid, KINGDOM));
        }
        cells.addAll(allyCells);
        FontMetrics metrics = new FontMetrics(name.length() * 9, digits(population) * 9, 0,
                target.isEmpty() ? 0 : target.length() * 9);
        int plateWidth = NameplateTextLayout.bannerWidth(metrics, kind, cells);
        return new Entry(kind, name, population, target.isEmpty() ? 0 : 480, target, capital, color, plateWidth,
                0.0, 0.0,
                plateWidth * NameplateLayout.SCREEN_SCALE / 2,
                NameplateTextLayout.PLATE_H * NameplateLayout.SCREEN_SCALE / 2,
                playerUuid, cells, alpha);
    }

    /**
     * 一块带装饰的牌（item 188 v5）：城主格按 capital / 军牌自动加在队首，
     * 盟友格与附庸格<b>分两档</b>（附庸不进盟友块）。
     */
    private static Entry decoratedVassal(int kind, String name, int population, String target,
            boolean capital, int color, String playerUuid,
            java.util.List<NameplateLayout.AllyCell> allyCells,
            java.util.List<NameplateLayout.AllyCell> vassalCells, float alpha) {
        boolean leader = capital || kind == NameplateRenderer.KIND_ARMY;
        java.util.List<NameplateLayout.AllyCell> cells = new java.util.ArrayList<>(allyCells.size() + 1);
        if (leader) {
            cells.add(NameplateLayout.AllyCell.leader(playerUuid, KINGDOM));
        }
        cells.addAll(allyCells);
        FontMetrics metrics = new FontMetrics(name.length() * 9, digits(population) * 9, 0,
                target.isEmpty() ? 0 : target.length() * 9);
        int plateWidth = NameplateTextLayout.bannerWidth(metrics, kind, cells);
        return new Entry(kind, name, population, target.isEmpty() ? 0 : 480, target, capital, color, plateWidth,
                0.0, 0.0,
                plateWidth * NameplateLayout.SCREEN_SCALE / 2,
                NameplateTextLayout.PLATE_H * NameplateLayout.SCREEN_SCALE / 2,
                playerUuid, cells, vassalCells, alpha);
    }

    /** 把同盟成员凑成 n 个各不相同的假玩家盟友格（拼图只数个数，不查皮肤，随便填）。 */
    private static java.util.List<NameplateLayout.AllyCell> uuids(int n) {
        java.util.List<NameplateLayout.AllyCell> list = new java.util.ArrayList<>();
        for (int i = 0; i < n; i++) {
            list.add(NameplateLayout.AllyCell.ally(
                    String.format("00000000-0000-0000-0000-%012d", i), KINGDOM));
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

    /**
     * 头像是块里的一格（v4）：块从头像原位（4）起排、文字让位、块竖直居中于飘带中轴。
     *
     * <p>首都 + 3 盟友 = 4 格 → 2×2 四方、格边长 18、块 36×36，比牌高 20 高，必然上下各凸出 8。</p>
     */
    @Test
    void allyBlockSitsOnAvatarAndCentersOnPlateAxis() {
        Entry entry = decorated(NameplateRenderer.KIND_CITY, "青石城", 285, "", true, KINGDOM,
                "069a79f4-44e9-4726-a5be-fca90e38aaf5", uuids(3), 1.0F);
        Layout layout = NameplateTextLayout.layout(entry, 2, fm("青石城", 285));

        assertNotNull(layout);
        NameplateTextLayout.AllyBlockRects block = layout.allies();
        assertTrue(block.present(), "3 个盟友 + 城主要画一块拼图");
        assertEquals(2, block.rows(), "4 格 → 2 行");
        assertEquals(2, block.cols(), "4 格 → 2 列");
        assertEquals(4, block.slots().size(), "城主格 + 3 个盟友格");

        // 每格都是等大方形（王冠、盟友头、城主头同一边长）
        for (NameplateTextLayout.SlotRect slot : block.slots()) {
            assertEquals(block.cellSize(), slot.size(), "每格边长必须相同（等大方形）");
        }

        // 块从头像原位（4）起排，城主格就是块左下的第一格
        NameplateTextLayout.Rect avatar = layout.avatar();
        assertEquals(block.cellSize(), avatar.size(), "城主格与盟友格等大");
        assertEquals(block.x(), avatar.x(), "城主格就是块的第 0 格");
        double u = layout.width() / (double) layout.plateWidthPixels();
        assertEquals(layout.left() + NameplateTextLayout.px(NameplateLayout.AVATAR_X_PIXELS, u), block.x(),
                "块起点 = 头像原位 4（A2）");

        // 文字让位：城名在块右沿之后
        assertTrue(layout.nameX() >= block.x() + block.blockWidth() - 1,
                "文字起点在块右沿之后（块=" + block.blockWidth() + "，nameX=" + layout.nameX() + "）");

        // 竖直：块以牌中心为中轴，上下对称地凸出飘带
        int plateCenterY = layout.top() + layout.height() / 2;
        int blockCenterY = block.y() + block.blockHeight() / 2;
        assertTrue(Math.abs(blockCenterY - plateCenterY) <= 1,
                "块竖直中心 = 飘带中心，实际块心 " + blockCenterY + " 牌心 " + plateCenterY);
        assertTrue(block.blockHeight() > layout.height(), "36 高的块必然高过 20 高的飘带（上下凸出）");
        assertTrue(block.y() < layout.top(), "块顶凸出飘带上沿");
        assertTrue(block.y() + block.blockHeight() > layout.bottom(), "块底凸出飘带下沿");

        // 左右对称：逐行"最左 + 最右"关于块中心镜像
        int blockCenterX = block.x() + block.blockWidth() / 2;
        for (int row = 0; row < block.rows(); row++) {
            int minX = Integer.MAX_VALUE;
            int maxX = Integer.MIN_VALUE;
            for (NameplateTextLayout.SlotRect slot : block.slots()) {
                if (slot.y() != block.y() + row * block.cellSize()) {
                    continue;
                }
                minX = Math.min(minX, slot.x());
                maxX = Math.max(maxX, slot.x() + slot.size());
            }
            if (minX == Integer.MAX_VALUE) {
                continue;
            }
            assertTrue(Math.abs((minX + maxX) - 2 * blockCenterX) <= 1,
                    "第 " + row + " 行左右留白不等（" + minX + ".." + maxX + "，块心 " + blockCenterX + "）");
        }
    }

    /** 首都 + 1 盟友 = 2 格 1×2：底行两格、块高 18 不凸出飘带。 */
    @Test
    void allyBlockOfTwoSitsInPlateWithoutProtruding() {
        Entry entry = decorated(NameplateRenderer.KIND_CITY, "青石城", 285, "", true, KINGDOM,
                "069a79f4-44e9-4726-a5be-fca90e38aaf5", uuids(1), 1.0F);
        Layout layout = NameplateTextLayout.layout(entry, 2, fm("青石城", 285));
        assertNotNull(layout);
        NameplateTextLayout.AllyBlockRects block = layout.allies();
        double u = layout.width() / (double) layout.plateWidthPixels();
        assertEquals(1, block.rows(), "2 格是 1×2");
        assertEquals(2, block.cols());
        assertEquals(NameplateTextLayout.px(18, u), block.cellSize(), "格边长 18 牌面像素");
        assertEquals(block.cols() * block.cellSize(), block.blockWidth(), "块宽 = 列数 × 格边长（2 格 36）");
        assertEquals(block.rows() * block.cellSize(), block.blockHeight(), "块高 = 行数 × 格边长（1 行 18）");
        assertTrue(block.blockHeight() <= layout.height(), "1 行块高 18 ≤ 飘带高 20，不凸出");
        assertTrue(block.y() >= layout.top() - 1 && block.y() + block.blockHeight() <= layout.bottom() + 1,
                "1 行的块整体嵌在飘带里");
    }

    /** v4 新增：任意 m 所有格等大 —— 1..6 格的每一格矩形边长都等于格边长。 */
    @Test
    void everyCellInLayoutIsEqualSized() {
        for (int allies = 0; allies <= 5; allies++) {
            Entry entry = decorated(NameplateRenderer.KIND_CITY, "青石城", 285, "", true, KINGDOM,
                    "069a79f4-44e9-4726-a5be-fca90e38aaf5", uuids(allies), 1.0F);
            Layout layout = NameplateTextLayout.layout(entry, 2, fm("青石城", 285));
            assertNotNull(layout);
            NameplateTextLayout.AllyBlockRects block = layout.allies();
            assertTrue(block.present(), "城主格恒在，块必画");
            double u = layout.width() / (double) layout.plateWidthPixels();
            assertEquals(NameplateTextLayout.px(NameplateLayout.allyBlock(NameplateTextLayout.cellsOf(allies, true)).cellSize(), u),
                    block.cellSize(), allies + " 个盟友时格边长 = 口径算出的值");
            for (NameplateTextLayout.SlotRect slot : block.slots()) {
                assertEquals(block.cellSize(), slot.size(), allies + " 个盟友时每格等大");
            }
            // 城主格边长也等于队友格边长（同一格）
            assertEquals(block.cellSize(), layout.avatar().size(), "城主格 = 队友格");
            // 块宽 = 列数 × 格边长（紧贴无缝）
            assertEquals(block.cols() * block.cellSize(), block.blockWidth());
        }
    }

    /** v4 新增：王冠角标落在城主格右上角范围内（不飘到盟友格上）。 */
    @Test
    void crownStaysOnLeaderCellTopRight() {
        // 2×2（4 格）时城主格在底行最左，王冠必须压在它的右上角内侧
        Entry entry = decorated(NameplateRenderer.KIND_CITY, "青石城", 285, "", true, KINGDOM,
                "069a79f4-44e9-4726-a5be-fca90e38aaf5", uuids(3), 1.0F);
        Layout layout = NameplateTextLayout.layout(entry, 2, fm("青石城", 285));
        assertNotNull(layout);
        NameplateTextLayout.AllyBlockRects block = layout.allies();
        NameplateTextLayout.Rect leader = layout.avatar();
        NameplateTextLayout.Rect crown = layout.crown();

        assertEquals(block.cellSize(), leader.size(), "城主格边长 = 格边长");
        assertEquals(block.x(), leader.x(), "城主格在块起点");
        assertTrue(crown.present(), "首都必有皇冠角标");
        assertTrue(crown.size() > 0 && crown.size() <= leader.size(),
                "皇冠不超过格边长，不会飘到盟友格上");
        // 右上角：皇冠右沿 ≈ 城主格右沿，皇冠下沿 = 城主格上沿
        assertTrue(Math.abs((crown.x() + crown.size()) - (leader.x() + leader.size())) <= 1,
                "皇冠贴城主格右上角（x）");
        assertTrue(Math.abs(crown.y() - leader.y()) <= 1, "皇冠贴在城主格上沿（y）");

        // 普通城（没有城主格）不戴皇冠
        Entry plain = decorated(NameplateRenderer.KIND_CITY, "青石城", 285, "", false, KINGDOM, "",
                uuids(3), 1.0F);
        Layout plainLayout = NameplateTextLayout.layout(plain, 2, fm("青石城", 285));
        assertNotNull(plainLayout);
        assertFalse(plainLayout.crown().present(), "普通城不戴皇冠");
    }

    /** v4 新增：0 盟友时跟 v3 之前逐像素一致 —— 一块 18 的城主头 + 文字起点 24。 */
    @Test
    void zeroAlliesPlateMatchesLegacyPixelForPixel() {
        FontMetrics metrics = fm("青石城", 285);
        Layout capital = NameplateTextLayout.layout(decorated(NameplateRenderer.KIND_CITY, "青石城", 285, "",
                true, KINGDOM, "069a79f4-44e9-4726-a5be-fca90e38aaf5", uuids(0), 1.0F), 2, metrics);
        Layout army = NameplateTextLayout.layout(decorated(NameplateRenderer.KIND_ARMY, "军队 7", 0,
                "青石城", false, KINGDOM, "", uuids(0), 1.0F), 2,
                new FontMetrics("军队 7".length() * 9, 0, 0, "青石城".length() * 9));
        Layout plainCity = NameplateTextLayout.layout(decorated(NameplateRenderer.KIND_CITY, "青石城", 285, "",
                false, KINGDOM, "", uuids(0), 1.0F), 2, metrics);
        assertNotNull(capital);
        assertNotNull(army);
        assertNotNull(plainCity);

        // 城主头：一格 18、左上角离牌面上沿 1、左边沿 4
        double devPerPlate = capital.width() / (double) capital.plateWidthPixels();
        assertEquals(NameplateTextLayout.px(NameplateLayout.AVATAR_SIZE_PIXELS, devPerPlate),
                capital.avatar().size(), "0 盟友时城主头就是一格 18");
        assertEquals(capital.left() + NameplateTextLayout.px(NameplateLayout.AVATAR_X_PIXELS, devPerPlate),
                capital.avatar().x(), "头像左沿 4");
        assertEquals(capital.top() + NameplateTextLayout.px(
                (NameplateLayout.PLATE_HEIGHT_PIXELS - NameplateLayout.AVATAR_SIZE_PIXELS) / 2F, devPerPlate),
                capital.avatar().y(), "头像垂直居中（牌高 20 − 18 → 上留 1）");

        // 文字起点：城 24、军 38 —— 与无块版完全一致
        assertEquals(capital.left() + NameplateTextLayout.px(NameplateTextLayout.TEXT_START, devPerPlate),
                capital.nameX(), "城牌文字起点 24（与无块版一致）");
        assertEquals(army.left() + NameplateTextLayout.px(NameplateLayout.ARMY_TEXT_START_PIXELS,
                army.width() / (double) army.plateWidthPixels()), army.nameX(),
                "军牌文字起点 38（与无块版一致）");
        // 军牌 0 盟友时军旗仍在 24，宽 12
        double armyU = army.width() / (double) army.plateWidthPixels();
        assertEquals(army.left() + NameplateTextLayout.px(NameplateLayout.ARMY_FLAG_X_PIXELS, armyU),
                army.flag().x(), "军旗左沿 24");
        assertEquals(NameplateTextLayout.px(NameplateLayout.ARMY_FLAG_PIXELS, armyU), army.flag().size(),
                "军旗宽 12 牌面像素");

        // 牌面宽与无块版一字不差
        FontMetrics armyMetrics = new FontMetrics("军队 7".length() * 9, 0, 0, "青石城".length() * 9);
        assertEquals(NameplateTextLayout.bannerWidth(metrics, NameplateRenderer.KIND_CITY),
                capital.plateWidthPixels(), "0 盟友时城牌牌面宽 == 无块版");
        assertEquals(NameplateTextLayout.bannerWidth(armyMetrics, NameplateRenderer.KIND_ARMY),
                army.plateWidthPixels(), "0 盟友时军牌牌面宽 == 无块版");
        assertEquals(NameplateTextLayout.bannerWidth(metrics, NameplateRenderer.KIND_CITY),
                plainCity.plateWidthPixels(), "普通城牌面宽不变");
    }

    /** 块顶行不满时居中：城主 + 2 盟友 = 3 格 → 底行 2 格、顶行 1 格居中。 */
    @Test
    void allyBlockTopRowIsCentered() {
        Entry entry = decorated(NameplateRenderer.KIND_CITY, "青石城", 285, "", true, KINGDOM, "", uuids(2), 1.0F);
        Layout layout = NameplateTextLayout.layout(entry, 2, fm("青石城", 285));
        assertNotNull(layout);
        NameplateTextLayout.AllyBlockRects block = layout.allies();
        assertEquals(2, block.rows(), "3 格 → 2 行");
        assertEquals(2, block.cols(), "3 格 → 2 列");

        int cell = block.cellSize();
        // 填格顺序从底行开始：slot 0/1 在底行（slot 0 是城主格），slot 2 在顶行
        assertEquals(block.y() + cell, block.slot(0).y(), "slot 0 在底行");
        assertEquals(block.slot(0).y(), block.slot(1).y(), "底行两格同一行");
        assertEquals(block.x(), block.slot(0).x(), "底行填满，从块左沿起");
        assertEquals(block.x() + cell, block.slot(1).x(), "底行紧贴无缝（间距正好一格）");
        assertEquals(block.y(), block.slot(2).y(), "slot 2 在顶行");
        assertTrue(Math.abs(block.slot(2).x() - (block.x() + cell / 2)) <= 1,
                "顶行那 1 格水平居中（半格偏移），实际 x=" + block.slot(2).x());
    }

    /**
     * 牌面宽按块宽加宽（A2：块原地顶替头像，所以带城主格时增量 = 块宽 − 18；
     * 普通城没有城主格，块排在纹章圆盘之后，增量 = 块宽 + 空档 4）。
     */
    @Test
    void bannerWidthGrowsWithBlock() {
        FontMetrics metrics = fm("青石城", 285);
        int plain = NameplateTextLayout.bannerWidth(metrics, NameplateRenderer.KIND_CITY);
        int gap = NameplateLayout.ALLY_BLOCK_TEXT_GAP;

        // 带城主格（首都）：1 格 18 时块正好顶替头像，牌面宽一点不动
        assertEquals(plain, NameplateTextLayout.bannerWidth(metrics, NameplateRenderer.KIND_CITY, NameplateTextLayout.cellsOf(0, true)),
                "0 盟友时一格 18 顶替头像，牌面宽与无块版完全一致");
        // 1 盟友 = 2 格 36：块比头像宽 18，文字整体右移 18
        assertEquals(plain + 36 - NameplateLayout.AVATAR_SIZE_PIXELS,
                NameplateTextLayout.bannerWidth(metrics, NameplateRenderer.KIND_CITY, NameplateTextLayout.cellsOf(1, true)),
                "1 盟友 + 城主 = 2 格 36：增量 = 块宽 − 18");
        // 3 盟友 = 4 格 36：同样宽
        assertEquals(plain + 36 - NameplateLayout.AVATAR_SIZE_PIXELS,
                NameplateTextLayout.bannerWidth(metrics, NameplateRenderer.KIND_CITY, NameplateTextLayout.cellsOf(3, true)),
                "3 盟友 + 城主 = 4 格 36：增量不变");

        // 普通城（没有城主格）：块排在 24 之后，增量 = 块宽 + 空档 4（v3 口径不变）
        assertEquals(plain, NameplateTextLayout.bannerWidth(metrics, NameplateRenderer.KIND_CITY, NameplateTextLayout.cellsOf(0, false)),
                "普通城 0 盟友不加宽");
        assertEquals(plain + 18 + gap, NameplateTextLayout.bannerWidth(metrics, NameplateRenderer.KIND_CITY, NameplateTextLayout.cellsOf(1, false)),
                "普通城 1 个盟友：18 宽的块 + 空档 4");
        assertEquals(plain + 36 + gap, NameplateTextLayout.bannerWidth(metrics, NameplateRenderer.KIND_CITY, NameplateTextLayout.cellsOf(3, false)),
                "普通城 3 个盟友：36 宽的块 + 空档 4");
        assertEquals(plain + 36 + gap, NameplateTextLayout.bannerWidth(metrics, NameplateRenderer.KIND_CITY, NameplateTextLayout.cellsOf(6, false)),
                "再多也只是多一格角标，块宽封顶在 36");

        assertEquals(18, NameplateTextLayout.allyBlockPixels(NameplateTextLayout.cellsOf(0, true)), "0 盟友时块就是一格 18");
        assertEquals(36, NameplateTextLayout.allyBlockPixels(NameplateTextLayout.cellsOf(1, true)), "1 盟友 + 城主 = 36 宽");
        assertEquals(18, NameplateTextLayout.allyBlockPixels(NameplateTextLayout.cellsOf(1, false)), "普通城 1 个盟友只有一格 18");
        assertEquals(36, NameplateTextLayout.allyBlockPixels(NameplateTextLayout.cellsOf(3, false)));
    }

    /** 文字起点随块右移；没有盟友时仍 == textStart（逐像素一致）。 */
    @Test
    void textStartShiftsByBlockWidth() {
        float base = NameplateTextLayout.textStart(NameplateRenderer.KIND_CITY);
        float armyBase = NameplateTextLayout.textStart(NameplateRenderer.KIND_ARMY);
        assertEquals(base, NameplateTextLayout.textStartAfterBlock(NameplateRenderer.KIND_CITY, NameplateTextLayout.cellsOf(0, true)), 1.0E-6,
                "0 盟友时文字仍在左端装饰之后（24）");
        assertEquals(base, NameplateTextLayout.textStartAfterBlock(NameplateRenderer.KIND_CITY, NameplateTextLayout.cellsOf(0, false)), 1.0E-6,
                "普通城 0 盟友文字在 24");
        // 带城主格：文字 = 块起点 4 + 块宽 + 空档 2
        assertEquals(4F + 36F + 2F,
                NameplateTextLayout.textStartAfterBlock(NameplateRenderer.KIND_CITY, NameplateTextLayout.cellsOf(1, true)), 1.0E-6);
        assertEquals(4F + 18F + 2F,
                NameplateTextLayout.textStartAfterBlock(NameplateRenderer.KIND_CITY, NameplateTextLayout.cellsOf(0, true)), 1.0E-6);
        // 普通城：文字 = 24 + 块宽 + 空档 4
        assertEquals(base + 18 + NameplateLayout.ALLY_BLOCK_TEXT_GAP,
                NameplateTextLayout.textStartAfterBlock(NameplateRenderer.KIND_CITY, NameplateTextLayout.cellsOf(1, false)), 1.0E-6);
        // 军牌：块（顶替头像，从 4 起）→ 军旗 → 文字；0 盟友时整条链回到 38
        assertEquals(armyBase, NameplateTextLayout.textStartAfterBlock(NameplateRenderer.KIND_ARMY, NameplateTextLayout.cellsOf(0, true)), 1.0E-6,
                "军牌 0 盟友时文字仍在 38（与无块版一致）");
        assertEquals(4F + 18F + 2F, NameplateTextLayout.armyFlagX(0, true), 1.0E-6,
                "军旗仍在 24（头像右沿 + 2）");
        assertEquals(4F + 36F + 2F, NameplateTextLayout.armyFlagX(1, true), 1.0E-6,
                "有盟友时军旗跟着块走（块右沿 + 2）");

        // 版面里 nameX 真的跟着右移：同一块牌有盟友时比没盟友时靠右
        Entry plain = decorated(NameplateRenderer.KIND_CITY, "青石城", 285, "", true, KINGDOM, "", uuids(0), 1.0F);
        Entry ally = decorated(NameplateRenderer.KIND_CITY, "青石城", 285, "", true, KINGDOM, "", uuids(3), 1.0F);
        Layout a = NameplateTextLayout.layout(plain, 2, fm("青石城", 285));
        Layout b = NameplateTextLayout.layout(ally, 2, fm("青石城", 285));
        assertNotNull(a);
        assertNotNull(b);
        assertTrue(b.nameX() > a.nameX(), "有盟友的牌文字必须右移（" + a.nameX() + " → " + b.nameX() + "）");
    }

    /** 城主格跟着块一起缩：≤4 格时 18，5 格起缩到 12 —— 城主与盟友永远等大。 */
    @Test
    void leaderCellShrinksWithBlock() {
        Layout plain = NameplateTextLayout.layout(decorated(NameplateRenderer.KIND_CITY, "青石城", 285, "",
                true, KINGDOM, "", uuids(0), 1.0F), 2, fm("青石城", 285));
        Layout one = NameplateTextLayout.layout(decorated(NameplateRenderer.KIND_CITY, "青石城", 285, "",
                true, KINGDOM, "", uuids(1), 1.0F), 2, fm("青石城", 285));
        Layout four = NameplateTextLayout.layout(decorated(NameplateRenderer.KIND_CITY, "青石城", 285, "",
                true, KINGDOM, "", uuids(3), 1.0F), 2, fm("青石城", 285));
        Layout five = NameplateTextLayout.layout(decorated(NameplateRenderer.KIND_CITY, "青石城", 285, "",
                true, KINGDOM, "", uuids(4), 1.0F), 2, fm("青石城", 285));
        assertNotNull(plain);
        assertNotNull(one);
        assertNotNull(four);
        assertNotNull(five);

        assertEquals(plain.avatar().size(), one.avatar().size(), "1 个盟友时城主格仍 18");
        assertEquals(plain.avatar().size(), four.avatar().size(), "3 个盟友（共 4 格）时城主格仍 18");
        assertEquals(plain.avatar().x(), one.avatar().x(), "城主格恒在块起点（4）");
        assertEquals(plain.avatar().x(), four.avatar().x());
        assertTrue(five.avatar().size() < plain.avatar().size(),
                "5 格起块缩到 12，城主格跟着缩（城主格 " + five.avatar().size()
                        + " < 18）—— 城主与盟友永远等大");
        assertEquals(five.allies().cellSize(), five.avatar().size(), "缩小后城主格 = 盟友格");
    }

    /** 溢出：城主 + 6 个成员 → 1 格城主 + 5 个头 + 一格「+N」，角标格与头像格同高、接在块尾。 */
    @Test
    void allyBlockOverflowBadgeIsLastCell() {
        Entry entry = decorated(NameplateRenderer.KIND_CITY, "青石城", 285, "", true, KINGDOM, "", uuids(6), 1.0F);
        Layout layout = NameplateTextLayout.layout(entry, 2, fm("青石城", 285));

        assertNotNull(layout);
        NameplateTextLayout.AllyBlockRects block = layout.allies();
        assertEquals(1, block.leader(), "城主占一格");
        assertEquals(5, block.cells(), "最多画 5 个头");
        assertEquals(1, block.overflow(), "6 - 5 = 1 个没画");
        assertEquals(7, block.slots().size(), "1 格城主 + 5 个头 + 1 个角标格");

        NameplateTextLayout.SlotRect badge = block.badge();
        assertTrue(badge.size() > 0, "有溢出就必须有角标格");
        assertEquals(block.cellSize(), badge.size(), "角标格与头像格同高同宽");
        assertEquals(block.slot(block.slots().size() - 1), badge, "角标就是最后填的那一格（块尾）");
        assertTrue(badge.x() + badge.size() <= block.x() + block.blockWidth() + 1, "角标不出块");
        assertTrue(badge.y() >= block.y(), "角标在块内");
    }

    /** 没有玩家成员且没有城主格（普通城）就不画块，文字起点回到左端装饰之后。 */
    @Test
    void noAllyBlockWithoutPlayerMembers() {
        Entry entry = decorated(NameplateRenderer.KIND_CITY, "青石城", 285, "", false, KINGDOM, "",
                java.util.List.of(), 1.0F);
        Layout layout = NameplateTextLayout.layout(entry, 2, fm("青石城", 285));
        assertNotNull(layout);
        assertFalse(layout.allies().present(), "普通城又没有盟友时不画块");
        assertEquals(NameplateTextLayout.px(NameplateTextLayout.TEXT_START,
                layout.width() / (double) entry.plateWidthPixels()), layout.nameX() - layout.left(),
                "没有块时文字仍在 24 牌面像素处");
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
        assertTrue(plain.allyCells().isEmpty());
        assertEquals(1.0F, plain.alpha(), 1.0E-6);
        Layout layout = NameplateTextLayout.layout(plain, 2, fm("青石城", 285));
        assertNotNull(layout);
        assertFalse(layout.avatar().present());
        assertEquals(KINGDOM, layout.textColor());
    }

    // ------------------------------------------------- AI 盟友纹章格 / 附庸格（主人 2026-12-11）

    /** AI 盟友格在落地结果里带它自己的王国色，判据才能拿这个颜色去对账。 */
    @Test
    void aiAllyCellCarriesKingdomColor() {
        int aiColor = 0xFF20C040;
        Entry entry = decorated(NameplateRenderer.KIND_CITY, "青石城", 285, "", true, KINGDOM, "", java.util.List.of(
                NameplateLayout.AllyCell.ally("", aiColor)), 1.0F);
        Layout layout = NameplateTextLayout.layout(entry, 2, fm("青石城", 285));
        assertNotNull(layout);
        NameplateTextLayout.AllyBlockRects block = layout.allies();
        assertEquals(2, block.slots().size(), "城主格 + AI 盟友格 = 2 格");
        NameplateLayout.AllyCell aiSpec = block.slot(1).cell();
        assertNotNull(aiSpec);
        assertEquals(NameplateLayout.AllyCell.AI, aiSpec.kind(), "AI 盟友是纹章格");
        assertEquals(aiColor, aiSpec.color(), "格上带着它的王国色");
        assertTrue(aiSpec.crest());
        assertEquals(block.slot(0).size(), block.slot(1).size(), "AI 格与城主格等大");
    }

    /** 附庸档（v5）：单独一档、边长 2/3、挂在盟友块下方、左沿对齐城主格左沿，还带那条「└」连线。 */
    @Test
    void vassalTierLandsBelowAllyBlockAndSmaller() {
        int vassalColor = 0xFF4060FF;
        Entry entry = decoratedVassal(NameplateRenderer.KIND_CITY, "青石城", 285, "", true, KINGDOM, "",
                java.util.List.of(NameplateLayout.AllyCell.ally(
                        "00000000-0000-0000-0000-000000000001", 0xFF20C040)),
                java.util.List.of(NameplateLayout.AllyCell.vassal(vassalColor)), 1.0F);
        Layout layout = NameplateTextLayout.layout(entry, 2, fm("青石城", 285));
        assertNotNull(layout);

        // 盟友块只有「城主格 + 1 个盟友格」= 2 格（附庸不进这一块）
        NameplateTextLayout.AllyBlockRects block = layout.allies();
        assertEquals(2, block.slots().size(), "盟友块 = 城主格 + 1 盟友格，附庸不在里面");
        assertEquals(1, block.rows(), "2 格 → 1 行");

        NameplateTextLayout.VassalTierRects tier = layout.vassals();
        assertTrue(tier.present(), "有附庸就要画附庸档");
        assertEquals(1, tier.slots().size(), "1 个附庸");
        assertEquals(0, tier.overflow(), "没溢出");

        // ① 边长 = 盟友格的 2/3（±1 设备像素）
        int allyCell = block.cellSize();
        int wantVassal = Math.max(1, (int) Math.round(allyCell * 2 / 3.0));
        assertTrue(Math.abs(tier.cellSize() - wantVassal) <= 1,
                "附庸格边长 " + tier.cellSize() + " 应 ≈ 2/3 × 盟友格 " + allyCell + " = " + wantVassal);
        assertTrue(tier.cellSize() < allyCell, "附庸格必须比盟友格小");

        // ② 附庸档在盟友块下沿之下
        int allyBottom = block.y() + block.blockHeight();
        assertTrue(tier.y() > allyBottom,
                "附庸档上沿 " + tier.y() + " 必须在盟友块下沿 " + allyBottom + " 之下");

        // ③ 左沿对齐城主格左沿（±2 牌面像素）
        NameplateTextLayout.SlotRect leaderCell = block.slot(0);
        double u = entry.width() / (double) entry.plateWidthPixels();
        double tol = Math.max(2.0, Math.round(2 * u));
        assertTrue(Math.abs(tier.x() - leaderCell.x()) <= tol,
                "附庸档左沿 " + tier.x() + " 要对齐城主格左沿 " + leaderCell.x() + "（±" + tol + " 设备像素）");

        // ④ 连线「└」存在：一段竖 + 一段横，都是 1 个设备像素级别的细条
        assertEquals(2, tier.link().size(), "连线是「└」：竖笔 + 横笔两段");
        for (NameplateTextLayout.Box box : tier.link()) {
            assertTrue(box.width() >= 1 && box.height() >= 1, "连线段要有实际像素");
        }

        NameplateLayout.AllyCell spec = tier.slot(0).cell();
        assertNotNull(spec);
        assertEquals(NameplateLayout.AllyCell.VASSAL, spec.kind(), "附庸是独立类型");
        assertTrue(spec.vassalCell(), "这一格是附庸");
        assertTrue(spec.crest(), "附庸格画纹章，不画皮肤头");
        assertEquals(vassalColor, spec.color());
    }

    /** 附庸超过 3 个：末格是等大的「+N」角标格，不画纹章。 */
    @Test
    void vassalTierFoldsOverflowIntoBadge() {
        java.util.List<NameplateLayout.AllyCell> vassals = new java.util.ArrayList<>();
        for (int i = 0; i < 5; i++) {
            vassals.add(NameplateLayout.AllyCell.vassal(0xFF4060FF + i));
        }
        Entry entry = decoratedVassal(NameplateRenderer.KIND_CITY, "青石城", 285, "", true, KINGDOM, "",
                java.util.List.of(), vassals, 1.0F);
        Layout layout = NameplateTextLayout.layout(entry, 2, fm("青石城", 285));
        assertNotNull(layout);
        NameplateTextLayout.VassalTierRects tier = layout.vassals();
        assertEquals(NameplateLayout.VASSAL_TIER_MAX_CELLS + 1, tier.slots().size(),
                "最多 3 格 + 1 个「+N」角标格");
        assertEquals(2, tier.overflow(), "5 个附庸折掉 2 个");
        assertTrue(tier.isBadge(tier.slots().size() - 1), "末格是角标格");
        assertEquals(tier.cellSize(), tier.slot(tier.slots().size() - 1).size(), "角标格与附庸格等大");
    }

    /** 城主 + 3 个盟友 = 4 格 → 2×2，四种格类型都在（附庸另档，不占盟友块）。 */
    @Test
    void mixedCellsKeepFourfoldSymmetry() {
        java.util.List<NameplateLayout.AllyCell> cells = java.util.List.of(
                NameplateLayout.AllyCell.leader("00000000-0000-0000-0000-000000000009", 0),
                NameplateLayout.AllyCell.ally("00000000-0000-0000-0000-000000000001", 0),
                NameplateLayout.AllyCell.ally("", 0xFF20C040),
                NameplateLayout.AllyCell.ally("00000000-0000-0000-0000-000000000003", 0));
        Entry entry = new Entry(NameplateRenderer.KIND_CITY, "青石城", 285, 0, "", true, KINGDOM,
                NameplateTextLayout.bannerWidth(new FontMetrics("青石城".length() * 9, 27, 0, 0),
                        NameplateRenderer.KIND_CITY, cells),
                0.0, 0.0, 200.0, 25.0, "00000000-0000-0000-0000-000000000009", cells, 1.0F);
        Layout layout = NameplateTextLayout.layout(entry, 2, fm("青石城", 285));
        assertNotNull(layout);
        NameplateTextLayout.AllyBlockRects block = layout.allies();
        assertEquals(2, block.rows());
        assertEquals(2, block.cols());
        assertEquals(4, block.slots().size());
        assertEquals(block.cellSize(), block.slot(0).size(), "任意格都等大");
        for (int i = 0; i < block.slots().size(); i++) {
            assertNotNull(block.slot(i).cell(), "每格都带着自己的类型");
        }
        assertFalse(layout.vassals().present(), "没有附庸就不画附庸档");
    }
}
