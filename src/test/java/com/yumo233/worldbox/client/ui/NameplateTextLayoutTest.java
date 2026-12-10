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

    /**
     * 盟友头像块：紧跟锚点头像、文字整体右移、块竖直居中于牌中心（上下对称凸出）。
     *
     * <p>n=3 → 2 列 × 2 行、格边长 18 牌面像素 ⇒ 36×36，比牌高 20 高，必然上下各凸出 8。</p>
     */
    @Test
    void allyBlockSitsAfterAnchorAndCentersOnPlateAxis() {
        Entry entry = decorated(NameplateRenderer.KIND_CITY, "青石城", 285, "", true, KINGDOM,
                "069a79f4-44e9-4726-a5be-fca90e38aaf5", uuids(3), 1.0F);
        Layout layout = NameplateTextLayout.layout(entry, 2, fm("青石城", 285));

        assertNotNull(layout);
        NameplateTextLayout.AllyBlockRects block = layout.allies();
        assertTrue(block.present(), "3 个盟友要画一块拼图");
        assertEquals(3, block.cells(), "3 个成员画 3 格");
        assertEquals(0, block.overflow(), "装得下就没有「+N」");
        assertEquals(2, block.rows(), "n=3 → 2 行");
        assertEquals(2, block.cols(), "n=3 → 2 列");
        assertEquals(3, block.slots().size(), "3 个盟友 = 3 格（顶行只填 1 个）");

        // 每格都是等大方形
        for (NameplateTextLayout.Rect slot : block.slots()) {
            assertEquals(block.cellSize(), slot.size(), "每格边长必须相同（等大方形）");
        }

        // 锚点固定在左：块起点在头像右边，不压脸
        NameplateTextLayout.Rect avatar = layout.avatar();
        assertTrue(block.x() >= avatar.x() + avatar.size() - 1, "块排在锚点头像右边");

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
            for (NameplateTextLayout.Rect slot : block.slots()) {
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

    /** n=3 的顶行只有 1 个格，它必须居中；底行 2 个格填满。 */
    @Test
    void allyBlockTopRowIsCentered() {
        Entry entry = decorated(NameplateRenderer.KIND_CITY, "青石城", 285, "", true, KINGDOM, "", uuids(3), 1.0F);
        Layout layout = NameplateTextLayout.layout(entry, 2, fm("青石城", 285));
        assertNotNull(layout);
        NameplateTextLayout.AllyBlockRects block = layout.allies();

        int cell = block.cellSize();
        // 填格顺序从底行开始：slot0/slot1 在底行，slot2 在顶行
        assertEquals(block.y() + cell, block.slot(0).y(), "slot 0 在底行");
        assertEquals(block.slot(0).y(), block.slot(1).y(), "底行两格同一行");
        assertEquals(block.slot(0).x(), block.x(), "底行填满，从块左沿起");
        assertEquals(block.slot(1).x(), block.x() + cell, "底行紧贴无缝（间距正好一格）");
        assertEquals(block.y(), block.slot(2).y(), "slot 2 在顶行");
        assertTrue(Math.abs(block.slot(2).x() - (block.x() + cell / 2)) <= 1,
                "顶行那 1 格水平居中（半格偏移），实际 x=" + block.slot(2).x());
    }

    /** 牌面宽按「块宽 + 块后空档」加宽：n=1 → +31、n=3 → +40、n=5/6 → +40。 */
    @Test
    void bannerWidthGrowsByBlockPlusGap() {
        FontMetrics metrics = fm("青石城", 285);
        int plain = NameplateTextLayout.bannerWidth(metrics, NameplateRenderer.KIND_CITY);
        int gap = NameplateLayout.ALLY_BLOCK_TEXT_GAP;

        int one = NameplateTextLayout.bannerWidth(metrics, NameplateRenderer.KIND_CITY, 1);
        assertEquals(plain + NameplateLayout.ALLY_CELL_MAX_PIXELS + gap, one, "1 个盟友：加一块 27 宽的块 + 空档");

        int three = NameplateTextLayout.bannerWidth(metrics, NameplateRenderer.KIND_CITY, 3);
        assertEquals(plain + 2 * NameplateLayout.AVATAR_SIZE_PIXELS + gap, three, "3 个盟友：36 宽的块 + 空档");

        int five = NameplateTextLayout.bannerWidth(metrics, NameplateRenderer.KIND_CITY, 5);
        assertEquals(plain + 3 * 12 + gap, five, "5 个盟友：3 列 × 12 = 36 宽的块 + 空档");

        int six = NameplateTextLayout.bannerWidth(metrics, NameplateRenderer.KIND_CITY, 6);
        assertEquals(five, six, "再多也只是多一格角标，块宽封顶在 36");

        assertEquals(plain, NameplateTextLayout.bannerWidth(metrics, NameplateRenderer.KIND_CITY, 0),
                "没有盟友时牌面宽与两参版完全一致");
        assertEquals(NameplateLayout.ALLY_CELL_MAX_PIXELS, NameplateTextLayout.allyBlockPixels(1));
        assertEquals(2 * NameplateLayout.AVATAR_SIZE_PIXELS, NameplateTextLayout.allyBlockPixels(3));
    }

    /** 文字起点随块宽右移：{@code textStart + 块宽 + 空档}，没有盟友时 == textStart。 */
    @Test
    void textStartShiftsByBlockWidth() {
        float base = NameplateTextLayout.textStart(NameplateRenderer.KIND_CITY);
        assertEquals(base, NameplateTextLayout.textStartAfterBlock(NameplateRenderer.KIND_CITY, 0), 1.0E-6,
                "没有盟友时文字仍在左端装饰之后");
        assertEquals(base + 27 + NameplateLayout.ALLY_BLOCK_TEXT_GAP,
                NameplateTextLayout.textStartAfterBlock(NameplateRenderer.KIND_CITY, 1), 1.0E-6);
        assertEquals(base + 36 + NameplateLayout.ALLY_BLOCK_TEXT_GAP,
                NameplateTextLayout.textStartAfterBlock(NameplateRenderer.KIND_CITY, 3), 1.0E-6);
        float armyBase = NameplateTextLayout.textStart(NameplateRenderer.KIND_ARMY);
        assertEquals(armyBase + 36 + NameplateLayout.ALLY_BLOCK_TEXT_GAP,
                NameplateTextLayout.textStartAfterBlock(NameplateRenderer.KIND_ARMY, 4), 1.0E-6,
                "军牌的块从军旗右边（38）起");

        // 版面里 nameX 真的跟着右移：同一块牌有盟友时比没盟友时靠右
        Entry plain = decorated(NameplateRenderer.KIND_CITY, "青石城", 285, "", true, KINGDOM, "", uuids(0), 1.0F);
        Entry ally = decorated(NameplateRenderer.KIND_CITY, "青石城", 285, "", true, KINGDOM, "", uuids(3), 1.0F);
        Layout a = NameplateTextLayout.layout(plain, 2, fm("青石城", 285));
        Layout b = NameplateTextLayout.layout(ally, 2, fm("青石城", 285));
        assertNotNull(a);
        assertNotNull(b);
        assertTrue(b.nameX() > a.nameX(), "有盟友的牌文字必须右移（" + a.nameX() + " → " + b.nameX() + "）");
    }

    /** 锚点固定：城主/军牌自己的头恒 18、固定最左，不随盟友块缩放。 */
    @Test
    void avatarAnchorStaysFixedSize() {
        Layout plain = NameplateTextLayout.layout(decorated(NameplateRenderer.KIND_CITY, "青石城", 285, "",
                true, KINGDOM, "", uuids(0), 1.0F), 2, fm("青石城", 285));
        Layout one = NameplateTextLayout.layout(decorated(NameplateRenderer.KIND_CITY, "青石城", 285, "",
                true, KINGDOM, "", uuids(1), 1.0F), 2, fm("青石城", 285));
        Layout four = NameplateTextLayout.layout(decorated(NameplateRenderer.KIND_CITY, "青石城", 285, "",
                true, KINGDOM, "", uuids(4), 1.0F), 2, fm("青石城", 285));
        assertNotNull(plain);
        assertNotNull(one);
        assertNotNull(four);
        assertEquals(plain.avatar().size(), one.avatar().size(), "1 个盟友时锚点不变");
        assertEquals(plain.avatar().size(), four.avatar().size(), "4 个盟友时锚点也不变（锚点不参与缩放）");
        assertEquals(plain.avatar().x(), one.avatar().x(), "锚点固定最左");
        assertEquals(plain.avatar().y(), four.avatar().y());
        assertTrue(one.allies().slot(0).size() > plain.avatar().size(),
                "n=1 的盟友格（27）比锚点头像（18）大，这是「可放大到 1.5 倍」的口径");
    }

    /** 溢出：6 个成员 → 5 个头 + 一格「+N」，角标格与头像格同高、接在块尾。 */
    @Test
    void allyBlockOverflowBadgeIsLastCell() {
        Entry entry = decorated(NameplateRenderer.KIND_CITY, "青石城", 285, "", true, KINGDOM, "", uuids(6), 1.0F);
        Layout layout = NameplateTextLayout.layout(entry, 2, fm("青石城", 285));

        assertNotNull(layout);
        NameplateTextLayout.AllyBlockRects block = layout.allies();
        assertEquals(5, block.cells(), "最多画 5 个头");
        assertEquals(1, block.overflow(), "6 - 5 = 1 个没画");
        assertEquals(6, block.slots().size(), "5 个头 + 1 个角标格");

        NameplateTextLayout.Rect badge = block.badge();
        assertTrue(badge.present(), "有溢出就必须有角标格");
        assertEquals(block.cellSize(), badge.size(), "角标格与头像格同高同宽");
        assertEquals(block.slot(block.slots().size() - 1), badge, "角标就是最后填的那一格（块尾）");
        assertTrue(badge.x() + badge.size() <= block.x() + block.blockWidth() + 1, "角标不出块");
        assertTrue(badge.y() >= block.y(), "角标在块内");
    }

    /** 没有玩家成员就不画块，文字起点回到左端装饰之后。 */
    @Test
    void noAllyBlockWithoutPlayerMembers() {
        Entry entry = decorated(NameplateRenderer.KIND_CITY, "青石城", 285, "", true, KINGDOM, "",
                java.util.List.of(), 1.0F);
        Layout layout = NameplateTextLayout.layout(entry, 2, fm("青石城", 285));
        assertNotNull(layout);
        assertFalse(layout.allies().present(), "盟友都是 AI（没 playerUuid）时不画块");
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
        assertTrue(plain.allyUuids().isEmpty());
        assertEquals(1.0F, plain.alpha(), 1.0E-6);
        Layout layout = NameplateTextLayout.layout(plain, 2, fm("青石城", 285));
        assertNotNull(layout);
        assertFalse(layout.avatar().present());
        assertEquals(KINGDOM, layout.textColor());
    }
}