package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 门禁 G-WBOV-04 / 05 / 06（item 160：三块浮层接 OverlayBudget）。
 *
 * <p>期望值全部写死，<b>不调被测函数再断言被测函数</b>——数字来自 yumoai main 的
 * {@link OverlayBudget} 与真机审计（{@code docs/reports/wb-overlay-audit.md}）的实测口径：
 * GUI 视口 = 窗口像素 ÷ GUI 档位。</p>
 *
 * <p>三块面板都按 {@link OverlayBudget.Kind#RAIL} 算，分类依据见 {@link AuiHudScale#overlaySlot}
 * 与报告「分类依据」一节。</p>
 */
class OverlayBudgetMappingTest {

    // ===== G-WBOV-04：四档映射 =====

    @Test
    @DisplayName("1537×864@1（全屏 1536×864 档一）：侧栏 rail-full 176×106，常驻条 persistent-full 320×104")
    void largeViewportUsesFullForms() {
        OverlayBudget.Budget rail = OverlayBudget.budget(OverlayBudget.Kind.RAIL, 1537, 864);
        assertEquals("rail-full", rail.form());
        assertEquals(176, rail.width());
        assertEquals(106, rail.height());
        assertFalse(rail.smallViewport());
        assertTrue(rail.fits());

        // 对照：如果误按 PERSISTENT（底部常驻条）分类，左栏会从 176 被撑到 320 ——
        // 这正是三块不按 PERSISTENT 算的理由，写死在这里当回归锚。
        OverlayBudget.Budget persistent = OverlayBudget.budget(OverlayBudget.Kind.PERSISTENT, 1537, 864);
        assertEquals("persistent-full", persistent.form());
        assertEquals(320, persistent.width());
        assertEquals(104, persistent.height());
    }

    @Test
    @DisplayName("513×288@3（1536×864 档三，小视口）：侧栏落到 rail-compact 176×73，上限换成 0.38/0.30")
    void smallViewportByHeightUsesRailCompact() {
        assertTrue(OverlayBudget.isSmallViewport(513, 288));
        assertTrue(OverlayBudget.isSmallViewport(512, 288));
        assertFalse(OverlayBudget.isSmallViewport(513, 289 + 11));

        OverlayBudget.Budget rail = OverlayBudget.budget(OverlayBudget.Kind.RAIL, 513, 288);
        assertEquals("rail-compact", rail.form());
        assertEquals(176, rail.width());
        assertEquals(73, rail.height());
        assertTrue(rail.smallViewport());
        assertTrue(rail.fits());
        // 小视口下形态自带的 cap（rail-compact 是 0.55/0.40）必须被收窄表覆盖。
        assertEquals(0.38d, rail.capWidth(), 1.0e-9);
        assertEquals(0.30d, rail.capHeight(), 1.0e-9);
        assertEquals(0.42d, OverlayBudget.smallCapWidth(OverlayBudget.Kind.PERSISTENT), 1.0e-9);
    }

    @Test
    @DisplayName("427×241@2（854×480 档二，主人报「左半屏被糊住」那一档）：侧栏 rail-small 152×63（标题 19 + 4 行）")
    void smallViewportByWidthUsesRailSmall() {
        OverlayBudget.Budget rail = OverlayBudget.budget(OverlayBudget.Kind.RAIL, 427, 241);
        assertEquals("rail-small", rail.form());
        assertEquals(152, rail.width());
        assertEquals(OverlayBudget.panelHeight(OverlayBudget.MIN_PANEL_ROWS), rail.height());
        assertTrue(rail.smallViewport());
        assertTrue(rail.fits());
        assertEquals(0.38d, rail.capWidth(), 1.0e-9);
        assertEquals(0.30d, rail.capHeight(), 1.0e-9);
        assertEquals(OverlayBudget.MIN_PANEL_ROWS, OverlayBudget.panelRows(rail.height()),
                "城市面板在小视口下至少要露 " + OverlayBudget.MIN_PANEL_ROWS + " 整行");
        // 427×0.38 = 162.3 ≥ 152 且 241×0.30 = 72.3 ≥ 63 —— 上一档 rail-compact 的 176 宽装不下。
        assertTrue(152 <= 0.38d * 427);
        assertTrue(rail.height() <= 0.30d * 241);
        assertFalse(176 <= 0.38d * 427, "176 宽在 427 视口下本来就装不下小视口上限");
    }

    @Test
    @DisplayName("320×240@1（原版地板）：三块都掉到最小形态且 fits=false，与实际一致")
    void vanillaFloorDegradesToSmallestForms() {
        OverlayBudget.Budget rail = OverlayBudget.budget(OverlayBudget.Kind.RAIL, 320, 240);
        assertEquals("rail-narrow", rail.form());
        assertEquals(140, rail.width());
        assertEquals(44, rail.height());
        assertFalse(rail.fits(), "320×0.38=121.6 < 140，地板档就是装不下");
        assertTrue(rail.smallViewport());

        OverlayBudget.Budget persistent = OverlayBudget.budget(OverlayBudget.Kind.PERSISTENT, 320, 240);
        assertEquals("persistent-micro", persistent.form());
        assertEquals(176, persistent.width());
        assertEquals(22, persistent.height());
        assertFalse(persistent.fits());
    }

    @Test
    @DisplayName("窗口像素 → GUI 视口的换算：854×480@2=427×240、1536×864@3=512×288")
    void viewportConversionMatchesAudit() {
        assertEquals(427, OverlayBudget.guiViewportWidth(854, 2));
        assertEquals(240, OverlayBudget.guiViewportHeight(480, 2));
        assertEquals(512, OverlayBudget.guiViewportWidth(1536, 3));
        assertEquals(288, OverlayBudget.guiViewportHeight(864, 3));
        assertEquals(1537, OverlayBudget.guiViewportWidth(1537, 1));
    }

    // ===== G-WBOV-05：无选中不占位 =====

    @Test
    @DisplayName("无选中目标时 #selpanel 下发 0×0 且 hidden，有选中时恢复 rail 预算尺寸")
    void selpanelIsHiddenWithoutSelection() {
        AuiHudScale.OverlaySlot hidden = AuiHudScale.overlaySlot(AuiHudScale.OverlayPage.PANEL, 427, 241, false);
        assertEquals(AuiHudScale.HIDDEN_FORM, hidden.form());
        assertEquals(0, hidden.width());
        assertEquals(0, hidden.height());
        assertTrue(hidden.hidden());

        AuiHudScale.OverlaySlot shown = AuiHudScale.overlaySlot(AuiHudScale.OverlayPage.PANEL, 427, 241, true);
        assertEquals("rail-small", shown.form());
        assertEquals(OverlayBudget.budget(OverlayBudget.Kind.RAIL, 427, 241).width(), shown.width());
        assertEquals(OverlayBudget.budget(OverlayBudget.Kind.RAIL, 427, 241).height(), shown.height());
        assertFalse(shown.hidden());
    }

    @Test
    @DisplayName("#panel 与 #eventlog 不看选中态：无选中也照常下发（前者显示「未选中」提示，后者是日志）")
    void otherPagesIgnoreSelectionState() {
        for (int[] viewport : new int[][] { {1537, 864}, {513, 288}, {427, 241} }) {
            int vw = viewport[0];
            int vh = viewport[1];
            String form = OverlayBudget.budget(OverlayBudget.Kind.RAIL, vw, vh).form();
            assertEquals(form, AuiHudScale.overlaySlot(AuiHudScale.OverlayPage.SELECTION, vw, vh, false).form());
            assertEquals(form, AuiHudScale.overlaySlot(AuiHudScale.OverlayPage.EVENTLOG, vw, vh, false).form());
            assertEquals(form, AuiHudScale.overlaySlot(AuiHudScale.OverlayPage.SELECTION, vw, vh, true).form());
            assertEquals(form, AuiHudScale.overlaySlot(AuiHudScale.OverlayPage.EVENTLOG, vw, vh, true).form());
        }
    }

    @Test
    @DisplayName("三块面板的宽占屏比在两档门禁视口下都 ≤ 50%（G-WBOV-07 的纯函数版判据）")
    void everyRailFitsHalfViewport() {
        for (int[] viewport : new int[][] { {427, 241}, {512, 288}, {1537, 864} }) {
            for (AuiHudScale.OverlayPage page : AuiHudScale.OverlayPage.values()) {
                AuiHudScale.OverlaySlot slot =
                        AuiHudScale.overlaySlot(page, viewport[0], viewport[1], true);
                assertTrue(slot.hidden() || slot.width() <= 0.5d * viewport[0],
                        page + " 在 " + viewport[0] + "×" + viewport[1] + " 下宽 " + slot.width() + " 超半屏");
            }
        }
    }

    // ===== G-WBOV-06：与 yumoai 同源 =====

    @Test
    @DisplayName("小视口阈值与收窄上限跟 yumoai main 一致：512 / 300 / 0.42 / 0.50 / 0.38 / 0.10 / 0.55 / 0.30")
    void thresholdsMatchYumoai() {
        assertEquals(512, OverlayBudget.SMALL_VIEWPORT_WIDTH);
        assertEquals(300, OverlayBudget.SMALL_VIEWPORT_HEIGHT);
        assertEquals(0.42d, OverlayBudget.smallCapWidth(OverlayBudget.Kind.PERSISTENT), 1.0e-9);
        assertEquals(0.50d, OverlayBudget.smallCapWidth(OverlayBudget.Kind.MODAL), 1.0e-9);
        assertEquals(0.38d, OverlayBudget.smallCapWidth(OverlayBudget.Kind.RAIL), 1.0e-9);
        assertEquals(0.10d, OverlayBudget.smallCapHeight(OverlayBudget.Kind.PERSISTENT), 1.0e-9);
        assertEquals(0.55d, OverlayBudget.smallCapHeight(OverlayBudget.Kind.MODAL), 1.0e-9);
        assertEquals(0.30d, OverlayBudget.smallCapHeight(OverlayBudget.Kind.RAIL), 1.0e-9);
    }

    @Test
    @DisplayName("形态表跟 yumoai main 一致：modal-tiny 200×128、rail 三档 176×106 / 176×73 / 140×44")
    void formTablesMatchYumoai() {
        OverlayBudget.Form tiny = OverlayBudget.forms(OverlayBudget.Kind.MODAL).stream()
                .filter(form -> "modal-tiny".equals(form.name()))
                .findFirst()
                .orElseThrow();
        assertEquals(200, tiny.width());
        assertEquals(128, tiny.height());
        assertEquals(0.50d, tiny.capWidth(), 1.0e-9);
        assertEquals(0.55d, tiny.capHeight(), 1.0e-9);

        assertEquals(java.util.List.of("rail-full", "rail-compact", "rail-small", "rail-narrow"),
                OverlayBudget.forms(OverlayBudget.Kind.RAIL).stream().map(OverlayBudget.Form::name).toList());
        assertEquals(java.util.List.of("persistent-full", "persistent-compact", "persistent-micro"),
                OverlayBudget.forms(OverlayBudget.Kind.PERSISTENT).stream().map(OverlayBudget.Form::name).toList());
    }

    @Test
    @DisplayName("源码里只改了 package 行：关键常量与形态字面量原样保留（yumoai 是唯一事实源）")
    void sourceKeepsYumoaiLiterals() throws Exception {
        java.nio.file.Path source = java.nio.file.Path
                .of("src", "main", "java", "com", "yumo233", "worldbox", "client", "ui", "OverlayBudget.java");
        assertTrue(java.nio.file.Files.exists(source), "找不到 " + source.toAbsolutePath());
        String text = java.nio.file.Files.readString(source);
        assertEquals("package com.yumo233.worldbox.client.ui;", text.lines().findFirst().orElse("").trim(),
                "首行必须是本仓库的 package");
        for (String literal : new String[] {
                "SMALL_VIEWPORT_WIDTH = 512", "SMALL_VIEWPORT_HEIGHT = 300",
                "case PERSISTENT -> 0.42d", "case MODAL -> 0.50d", "case RAIL -> 0.38d",
                "case PERSISTENT -> 0.10d", "case MODAL -> 0.55d", "case RAIL -> 0.30d",
                "Form.fixed(\"modal-tiny\", 200, 128, 0.50d, 0.55d)",
                "Form.fixed(\"rail-full\", 176, 106, 0.45d, 0.45d)",
                "Form.fixed(\"rail-compact\", 176, 73, 0.55d, 0.40d)",
                "Form.fixed(\"rail-narrow\", 140, 44, 0.75d, 0.45d)",
                "Form.fixed(\"rail-small\", 152, PANEL_CHROME + MIN_PANEL_ROWS * ROW_HEIGHT, 0.38d, 0.30d)",
                "public static final int MIN_GUI_VIEWPORT_WIDTH = 320",
                "public static final int MIN_GUI_VIEWPORT_HEIGHT = 240" }) {
            assertTrue(text.contains(literal), "yumoai 原文里的这一句被改掉了：" + literal);
        }
        // 形态表是 private，别把它变成 public 去「方便测试」——那就不再是同源拷贝了。
        assertFalse(text.contains("public static final List<Form>"), "形态表必须保持 private");
    }
}