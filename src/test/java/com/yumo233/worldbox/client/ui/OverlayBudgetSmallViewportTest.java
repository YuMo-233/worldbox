package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * item 257 小视口：四个已知落点、上下堆叠底边、城市面板行数（G264）。
 *
 * <p><b>硬要求</b>：档名由 {@link OverlayBudget#budget} 真实算出来，宽高再由
 * {@link OverlayBudget#forms} 里那个同名形态 {@code resolveWidth/resolveHeight} 现算 ——
 * 测试里一个 {@code 73} / {@code 106} / {@code 44} 都不许抄。抄常量正是 item 257 里
 * 算错 427×240 落点的原因。</p>
 */
class OverlayBudgetSmallViewportTest {

    private static OverlayBudget.Budget rail(int width, int height) {
        return OverlayBudget.budget(OverlayBudget.Kind.RAIL, width, height);
    }

    /** 从形态表里取出真实落点那一档，宽高由视口现算，不手抄。 */
    private static OverlayBudget.Form formOf(OverlayBudget.Budget budget) {
        return OverlayBudget.forms(budget.kind()).stream()
                .filter(form -> form.name().equals(budget.form()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("形态表里没有 " + budget.form()));
    }

    private static void assertLanding(int vw, int vh, String form) {
        OverlayBudget.Budget b = rail(vw, vh);
        String where = vw + "×" + vh;
        assertEquals(form, b.form(), where + " 选的档名变了");
        OverlayBudget.Form expected = formOf(b);
        assertEquals(expected.resolveWidth(vw), b.width(), where + " 选的档宽变了");
        assertEquals(expected.resolveHeight(vh), b.height(), where + " 选的档高变了");
    }

    // ===== G-WBOV-05 已知落点 / 堆叠底边 / 行数 =====

    @Test
    @DisplayName("四个已知落点：1537×864、513×288、427×241、320×240 各选哪一档（宽高从形态表现算）")
    void knownLandingPoints() {
        // 大视口走形态自带的占屏比上限，三档侧栏里最大那档装得下。
        assertLanding(1537, 864, "rail-full");
        // 512 以下算小视口，改用小视口表（宽 0.38 / 高 0.30）。
        assertLanding(513, 288, "rail-compact");
        // 默认 854×480 窗口 + GUI 档位 2：宽 0.38×427 = 162，176 宽的两档都装不下，
        // 但 rail-narrow 只画得出 2 行，所以落点在它上面那一档（标题 + 4 行）。
        assertLanding(427, 241, "rail-small");
        // 原版 GUI 地板：0.38×320 = 121.6，连最窄的 rail-narrow 也装不下，只能降级报 fits=false。
        assertLanding(320, 240, "rail-narrow");
        assertFalse(rail(320, 240).fits(), "320×240 是降级档，fits 必须是 false");
        assertTrue(rail(427, 241).fits(), "427×241 必须守住 fits=true");
    }

    @Test
    @DisplayName("上下堆叠的底边：左面板 + 事件日志两块不许越出视口底边")
    void stackedBottomEdgeStaysInsideViewport() {
        int[][] viewports = {{1537, 864}, {513, 288}, {427, 241}, {320, 240}};
        for (int[] vp : viewports) {
            OverlayBudget.Budget b = rail(vp[0], vp[1]);
            int logBottom = OverlayBudget.AUI_RAIL_TOP + OverlayBudget.AUI_GAP + b.height() + b.height();
            assertTrue(logBottom <= b.viewportHeight(),
                    vp[0] + "×" + vp[1] + " 选了 " + b.form() + " 高 " + b.height()
                            + "，日志底边 " + logBottom + " 已经越出视口 " + b.viewportHeight()
                            + "（若将来某档位高被调大导致越界，这条会红）");
        }
    }

    @Test
    @DisplayName("G264：427×240 选出的档位必须让城市面板露出至少 4 整行，且底边不出屏")
    void g264CityPanelShowsAtLeastFourRows() {
        int[][] viewports = {{1537, 864}, {513, 288}, {427, 241}, {427, 240}, {320, 240}};
        StringBuilder table = new StringBuilder("G264 落点表（视口 → 档名 宽×高 → 整行数）：");
        for (int[] vp : viewports) {
            OverlayBudget.Budget b = rail(vp[0], vp[1]);
            table.append('\n').append("  ").append(vp[0]).append('×').append(vp[1])
                    .append(" → ").append(b.form()).append(' ').append(b.width()).append('×').append(b.height())
                    .append(" → ").append(OverlayBudget.panelRows(b.height())).append(" 行")
                    .append("（fits=").append(b.fits()).append("）");
        }
        System.out.println(table);

        OverlayBudget.Budget b = rail(427, 240);
        int rows = OverlayBudget.panelRows(b.height());
        assertTrue(rows >= OverlayBudget.MIN_PANEL_ROWS,
                "427×240 选了 " + b.form() + " " + b.width() + "×" + b.height()
                        + "，城市面板只能露 " + rows + " 整行（要 ≥ " + OverlayBudget.MIN_PANEL_ROWS + "）");
        assertTrue(OverlayBudget.AUI_RAIL_TOP + b.height() <= b.viewportHeight(),
                "城市面板底边 " + (OverlayBudget.AUI_RAIL_TOP + b.height())
                        + " 越出视口 " + b.viewportHeight());
        // 另外两个常规窗口各钉一档，防止为了小视口把大视口改坏。
        assertEquals("rail-full", rail(640, 360).form(), "640×360 的档位变了");
        assertEquals("rail-full", rail(1280, 720).form(), "1280×720 的档位变了");
    }
}
