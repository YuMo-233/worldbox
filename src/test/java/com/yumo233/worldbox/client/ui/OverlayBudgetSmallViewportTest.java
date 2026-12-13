package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * item 257 小视口：四个已知落点、上下堆叠底边、城市面板行数（G264）、
 * 日志整行（G265）与「+N」（G266）。
 *
 * <p><b>硬要求</b>：档位高宽一律从 {@link OverlayBudget#budget} 的真实选择里取
 * （{@code budget(...).height()} / {@code .form()}），测试里不抄 73 / 106 / 44 这类常量 ——
 * 抄常量正是 item 257 里算错 427×240 落点的原因。
 * 只有「面板几何」（行高、固定开销）是 hud.css 的事实，在这里写唯一一份。</p>
 */
class OverlayBudgetSmallViewportTest {

    /** 一行文字高：hud.css 的 {@code .wb-row { height: 11px }} / {@code .wb-log-row}。 */
    private static final int ROW = 11;
    /** 面板固定开销：标题 11 + 上内边距 3 + 下内边距 3 + 上边框 1 + 下边框 1。 */
    private static final int PANEL_CHROME = 19;
    /** 日志顶边 = 左上信息面板底边 + 4（hud.css 档位锚点）。 */
    private static final int LOG_GAP = 4;

    /** 面板高能画出几整行，半行不算（画半行就是 item 257 要修的那个溢出）。 */
    private static int rowsIn(int panelHeight) {
        return Math.max(0, (panelHeight - PANEL_CHROME) / ROW);
    }

    private static OverlayBudget.Budget rail(int width, int height) {
        return OverlayBudget.budget(OverlayBudget.Kind.RAIL, width, height);
    }

    private static void assertLanding(int vw, int vh, String form, int width, int height) {
        OverlayBudget.Budget b = rail(vw, vh);
        String where = vw + "×" + vh;
        assertEquals(form, b.form(), where + " 选的档名变了");
        assertEquals(width, b.width(), where + " 选的档宽变了");
        assertEquals(height, b.height(), where + " 选的档高变了");
    }

    // ===== G-WBOV-05 已知落点 / 堆叠底边 / 行数 =====

    @Test
    @DisplayName("四个已知落点：1537×864、513×288、427×241、320×240 各选哪一档、宽高各多少")
    void knownLandingPoints() {
        // 大视口走形态自带的占屏比上限，三档侧栏里最大那档装得下。
        assertLanding(1537, 864, "rail-full", 176, 106);
        // 512 以下算小视口，改用小视口表（宽 0.38 / 高 0.30）。
        assertLanding(513, 288, "rail-compact", 176, 73);
        // 默认 854×480 窗口 + GUI 档位 2：宽 0.38×427 = 162，176 宽的两档都装不下。
        assertLanding(427, 241, "rail-narrow", 140, 44);
        // 原版 GUI 地板：0.38×320 = 121.6，连 140 宽也装不下，只能降级报 fits=false。
        assertLanding(320, 240, "rail-narrow", 140, 44);
        assertFalse(rail(320, 240).fits(), "320×240 是降级档，fits 必须是 false");
        assertTrue(rail(427, 241).fits(), "427×241 必须守住 fits=true");
    }

    @Test
    @DisplayName("上下堆叠的底边：左面板 + 事件日志两块不许越出视口底边")
    void stackedBottomEdgeStaysInsideViewport() {
        int[][] viewports = {{1537, 864}, {513, 288}, {427, 241}, {320, 240}};
        for (int[] vp : viewports) {
            OverlayBudget.Budget b = rail(vp[0], vp[1]);
            int logBottom = OverlayBudget.AUI_RAIL_TOP + LOG_GAP + b.height() + b.height();
            assertTrue(logBottom <= b.viewportHeight(),
                    vp[0] + "×" + vp[1] + " 选了 " + b.form() + " 高 " + b.height()
                            + "，日志底边 " + logBottom + " 已经越出视口 " + b.viewportHeight()
                            + "（若将来某档位高被调大导致越界，这条会红）");
        }
    }

    @Test
    @DisplayName("G264：427×240 选出的档位必须让城市面板露出至少 4 整行，且底边不出屏")
    void g264CityPanelShowsAtLeastFourRows() {
        OverlayBudget.Budget b = rail(427, 240);
        int rows = rowsIn(b.height());
        assertTrue(rows >= 4,
                "427×240 选了 " + b.form() + " " + b.width() + "×" + b.height()
                        + "，城市面板只能露 " + rows + " 整行（要 ≥ 4）");
        assertTrue(OverlayBudget.AUI_RAIL_TOP + b.height() <= b.viewportHeight(),
                "城市面板底边 " + (OverlayBudget.AUI_RAIL_TOP + b.height())
                        + " 越出视口 " + b.viewportHeight());
        // 另外两个常规窗口各钉一档，防止为了小视口把大视口改坏。
        assertEquals("rail-full", rail(640, 360).form(), "640×360 的档位变了");
        assertEquals("rail-full", rail(1280, 720).form(), "1280×720 的档位变了");
    }
}
