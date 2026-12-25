package com.yumo233.worldbox.client.ui;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.client.ui.GodPanelLayout.Box;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 上帝面板落位（2026-12-11 主人定的两条硬约束）：落在<b>原版快捷栏那条底带</b>，
 * 且<b>与 yumoai 的 LLM 聊天面板不相交</b>。
 *
 * <p>云端视口 427×240 下的真读数：面板排出来 184×57；yumoai 1.1.10 的覆盖层预算把小视口
 * 聊天 HUD 压成 {@code persistent-micro} 176×22，钉在 {@code left:10px; bottom:26px}` →
 * 矩形 (10,192,176,22)。水平居中于快捷栏的落点 (121.5,181,184,57) 会压到它，
 * 所以 {@code place()} 要顺移到 (190,181,184,57)。</p>
 */
@DisplayName("上帝面板：快捷栏底带 + 不与 LLM 面板相交")
class GodPanelLayoutTest {

    /** 云端档的真实尺寸：427×240 逻辑屏、面板 184×57。 */
    private static final int VW = 427;
    private static final int VH = 240;
    private static final double PW = 184.0;
    private static final double PH = 57.0;
    /** yumoai 1.1.10 在 427×240 下聊天 HUD 面板的真矩形（云端 RECT 探针读数同此）。 */
    private static final Box LLM_MICRO = new Box(10.0, 192.0, 176.0, 22.0);

    @Test
    @DisplayName("没有聊天面板时：居中于原版快捷栏并贴底")
    void centersOnHotbarWhenNoChatPanel() {
        Box placed = GodPanelLayout.place(VW, VH, PW, PH, null);
        assertEquals(VW / 2.0, placed.centerX(), 0.51, "面板中心应当就是快捷栏中心");
        assertEquals(VH - GodPanelLayout.BOTTOM_INSET, placed.bottom(), 0.001, "底边贴底");
        assertEquals(PW, placed.w(), 0.001, "宽度是 CSS 铺出来那一档，不在这里改");
        assertEquals(PH, placed.h(), 0.001);
    }

    @Test
    @DisplayName("云端 427×240 + 聊天 HUD 176×22：顺移到它右侧，两者矩形不相交")
    void avoidsChatPanelOnCloudViewport() {
        Box placed = GodPanelLayout.place(VW, VH, PW, PH, LLM_MICRO);
        assertEquals(190.0, placed.x(), 0.001, "左边 = 聊天面板右缘 186 + 缝 4");
        assertEquals(181.0, placed.y(), 0.001);
        assertNull(Box.intersection(placed, LLM_MICRO), "面板与聊天面板的交集必须为空");
        assertTrue(placed.right() <= VW - GodPanelLayout.EDGE, "右缘 " + placed.right() + " 越出视口留白");
    }

    @Test
    @DisplayName("落点仍在快捷栏那条底带上（底边越过快捷栏顶边、且贴视口底）")
    void staysInHotbarBand() {
        Box band = GodPanelLayout.hotbar(VW, VH);
        assertEquals(122.5, band.x(), 0.001);
        assertEquals(218.0, band.y(), 0.001);
        Box placed = GodPanelLayout.place(VW, VH, PW, PH, LLM_MICRO);
        assertTrue(placed.bottom() >= band.y(), "面板底边 " + placed.bottom() + " 没进快捷栏带 " + band.y());
        assertTrue(placed.bottom() <= VH, "面板底边越出视口");
    }

    @Test
    @DisplayName("宽视口（960×540）聊天面板只占左边，面板照旧居中于快捷栏")
    void keepsCenteredWhenChatPanelIsAway() {
        Box llm = new Box(6.0, 410.0, 320.0, 104.0);
        Box placed = GodPanelLayout.place(960, 540, PW, PH, llm);
        assertEquals(480.0, placed.centerX(), 0.001);
        assertNull(Box.intersection(placed, llm));
    }

    @Test
    @DisplayName("聊天面板横贯整宽（左右都塞不下）时：改从它上方过，仍不相交")
    void fallsBackAboveWhenBothSidesAreFull() {
        Box llm = new Box(6.0, 192.0, 415.0, 22.0);
        Box placed = GodPanelLayout.place(VW, VH, PW, PH, llm);
        assertNull(Box.intersection(placed, llm), "上移之后仍与聊天面板相交：" + placed);
        assertEquals(188.0, placed.bottom(), 0.001, "底边 = 聊天面板顶 192 − 缝 4");
    }

    @Test
    @DisplayName("常见视口扫一遍：与聊天面板恒不相交，且恒不越视口")
    void neverOverlapsAndNeverLeavesViewport() {
        int[][] sizes = {{427, 240}, {480, 270}, {512, 288}, {640, 360}, {854, 480}, {960, 540}, {1280, 720}};
        for (int[] size : sizes) {
            int vw = size[0];
            int vh = size[1];
            // 聊天 HUD：宽 min(320, 视口宽 − 8)，底边离视口底 26，高按 micro 22（小视口）与 full 104 两档都试
            double w = Math.min(320.0, vw - 8.0);
            for (double h : new double[] {22.0, 104.0}) {
                Box llm = new Box(6.0, vh - 26.0 - h, w, h);
                Box placed = GodPanelLayout.place(vw, vh, PW, PH, llm);
                String where = vw + "×" + vh + "（聊天面板高 " + h + "）";
                assertNull(Box.intersection(placed, llm), where + "：面板 " + placed + " 压住了聊天面板 " + llm);
                assertTrue(placed.x() >= 0 && placed.right() <= vw, where + "：面板横向越界 " + placed);
                assertTrue(placed.y() >= 0 && placed.bottom() <= vh, where + "：面板纵向越界 " + placed);
            }
        }
    }

    @Test
    @DisplayName("判相交是严格几何：贴边不算相交，重叠 0.1 px 就算")
    void intersectionIsStrict() {
        Box a = new Box(10, 10, 20, 10);
        assertNull(Box.intersection(a, new Box(30, 10, 10, 10)), "右缘贴边不该算相交");
        Box thin = Box.intersection(a, new Box(29.9, 10, 10, 10));
        assertNotNull(thin, "重叠 0.1 px 必须算相交");
        assertEquals(0.1, thin.w(), 0.0001);
    }

    @Test
    @DisplayName("Item 363：960×540 下背包面板贴在背包右侧，不压住背包格子")
    void inventoryPanelSitsBesideInventory() {
        int vw = 960;
        int vh = 540;
        Box inv = GodPanelLayout.inventory(vw, vh);
        assertEquals(GodPanelLayout.INVENTORY_WIDTH, inv.w(), 0.001);
        assertEquals(GodPanelLayout.INVENTORY_HEIGHT, inv.h(), 0.001);
        Box placed = GodPanelLayout.placeBeside(vw, vh, PW, PH, inv);
        assertNull(Box.intersection(placed, inv), "背包面板不能压住背包：" + placed + " vs " + inv);
        assertEquals(inv.right() + GodPanelLayout.GAP, placed.x(), 0.001, "优先贴在背包右侧");
        assertTrue(placed.right() <= vw - GodPanelLayout.EDGE, "右侧留白");
    }

    @Test
    @DisplayName("Item 363：右侧放不下往左、再不行往下 / 往上，始终不压背包且不越界")
    void inventoryPanelMovesAround() {
        Box inv = new Box(200, 100, 176, 166);
        // 右侧空间不够（视口宽 450）→ 落到左侧
        Box left = GodPanelLayout.placeBeside(450, 400, 160, 80, inv);
        assertNull(Box.intersection(left, inv));
        assertEquals(inv.x() - GodPanelLayout.GAP, left.right(), 0.001, "左侧贴背包");
        assertTrue(left.x() >= GodPanelLayout.EDGE);
        // 左右都不够（视口宽 400，背包居中）→ 落到下方
        Box inv2 = new Box(112, 60, 176, 166);
        Box below = GodPanelLayout.placeBeside(400, 400, 160, 80, inv2);
        assertNull(Box.intersection(below, inv2));
        assertEquals(inv2.bottom() + GodPanelLayout.GAP, below.y(), 0.001);
        // 下方也不够 → 落到上方
        Box inv3 = new Box(112, 200, 176, 166);
        Box above = GodPanelLayout.placeBeside(400, 400, 160, 80, inv3);
        assertNull(Box.intersection(above, inv3));
        assertEquals(inv3.y() - GodPanelLayout.GAP, above.bottom(), 0.001);
    }

    @Test
    @DisplayName("Item 363：视口小到四面都放不下时回落到视口内底锚定（与主面板同一条底带），但不越界")
    void inventoryPanelFallsBackInsideViewport() {
        Box inv = GodPanelLayout.inventory(VW, VH);
        Box placed = GodPanelLayout.placeBeside(VW, VH, PW, PH, inv);
        assertTrue(placed.x() >= 0 && placed.right() <= VW, "横向越界 " + placed);
        assertTrue(placed.y() >= 0 && placed.bottom() <= VH, "纵向越界 " + placed);
    }
}
