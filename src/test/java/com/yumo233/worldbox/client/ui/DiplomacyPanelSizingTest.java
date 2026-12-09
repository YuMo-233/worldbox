package com.yumo233.worldbox.client.ui;


import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sighs.apricityui.layout.CssLength;
import org.junit.jupiter.api.Test;

/**
 * 外交面板的宽度/高度自适应算式（item 177，G372）。
 *
 * <p>面板以前写死 460×320：云端 854×480 截图在 GUI 缩放 2 下只有 427×240 逻辑像素，
 * 居中后左右各出 16.5px、上下各出 88px（{@code 10-diplomacy-panel.png} 实测，
 * 左边只剩 {@code plomacy}、右边只剩 {@code Ne/t/su/ec}）。这两条测试把「CSS 表达式
 * 解析出来的数」和「Java 下发的竖直预算」钉死，<b>不起客户端</b>；真正的「面板在视口内」
 * 判据在 {@code ci/visual/scenario/worldbox/ui-gate.sh}（G371），它读 DOM.getBoxModel。</p>
 */
class DiplomacyPanelSizingTest {

    /** 设计宽度（两列 220 + 间隙 8 + 内边距 12）。 */
    private static final String WIDTH = "min(460px, calc(100vw - 16px))";

    /** 窄视口贴左边距 8px、宽视口保持 -230 的居中偏移（left:50% 的基准就是视口宽）。 */
    private static final String MARGIN = "max(-230px, calc(8px - 50vw))";

    /** 让 AUI 在测试里没有活动文档时按这两个数取 vw/vh（见 {@code Size.getWindowWidth}）。 */
    private static void fakeViewport(double vw, double vh) {
        System.setProperty("aui.test.viewport.width", String.valueOf(vw));
        System.setProperty("aui.test.viewport.height", String.valueOf(vh));
    }

    private static double resolve(String css) {
        CssLength length = CssLength.parse(css);
        assertNotNull(length, "AUI 解析不了 " + css + "（表达式写错就会静默变成 auto）");
        Double value = length.resolve(0, 12.0);
        assertNotNull(value, "AUI 求值返回 null：" + css + "（min()/calc() 不支持时会静默失败）");
        return value;
    }

    /** {@code left:50%} 的基准就是视口宽（fixed 的包含块是初始包含块），所以和 100vw 同基准。 */
    private static double leftEdge(double viewportWidth) {
        return viewportWidth / 2.0 + resolve(MARGIN);
    }

    @Test
    void shrinksToTheViewportWhenItIsNarrowerThanTheDesignWidth() {
        fakeViewport(427, 240);
        assertEquals(411.0, resolve(WIDTH), 1e-6, "427 宽视口里面板应该是 min(460, 427-16)");
        assertEquals(8.0, leftEdge(427), 1e-6, "窄视口贴左边距 8px，不能出视口");
    }

    @Test
    void keepsTheDesignWidthWhenThereIsRoom() {
        fakeViewport(480, 270);
        assertEquals(460.0, resolve(WIDTH), 1e-6);
        assertEquals(10.0, leftEdge(480), 1e-6, "480 宽视口里居中留 10px");
    }

    @Test
    void staysInsideEveryViewportTheGateRunsAt() {
        // 854×480 设备像素在 GUI 缩放 2 / 4 下的逻辑视口（240 是云端跑 ui-shots 的档）
        for (double[] size : new double[][] {{854, 480}, {480, 270}, {427, 240}, {400, 225}, {320, 180}}) {
            fakeViewport(size[0], size[1]);
            double width = resolve(WIDTH);
            double left = leftEdge(size[0]);
            assertTrue(left >= 0, "视口 " + size[0] + " 里 left=" + left + " < 0");
            assertTrue(left + width <= size[0], "视口 " + size[0] + " 里 right=" + (left + width));
        }
    }

    @Test
    void theOldFixedWidthReallyOverflowed() {
        // 防回退：写死 460 在任何小于 476 宽的视口里都出界。这条记录的是「为什么不能退回固定宽」。
        fakeViewport(427, 240);
        assertTrue(427 - 16 < 460, "427 宽的视口装不下 460（旧写死值必然被裁）");
    }

    @Test
    void verticalBudgetKeepsThePanelInsideShortViewports() {
        // top / maxHeight；bottom = top + maxHeight 必须 ≤ vh
        assertBudget(240, 8, 224); // 云端档：bottom=232
        assertBudget(270, 8, 254); // 1080p GUI 缩放 4：bottom=262
        assertBudget(480, 20, 320); // 高分辨率：留 20px 不顶状态条
        assertBudget(100, 8, 84); // 矮到极限也保底一行
        for (int vh = 120; vh <= 2160; vh += 30) {
            DiplomacyPanelBudget.Budget budget = DiplomacyPanelBudget.vertical(vh);
            assertTrue(budget.bottom() <= vh,
                    "vh=" + vh + " 时 bottom=" + budget.bottom() + " 出视口");
        }
    }

    private static void assertBudget(int viewportHeight, int top, int maxHeight) {
        DiplomacyPanelBudget.Budget budget = DiplomacyPanelBudget.vertical(viewportHeight);
        assertEquals(top, budget.top(), "vh=" + viewportHeight + " 的顶部间距");
        assertEquals(maxHeight, budget.maxHeight(), "vh=" + viewportHeight + " 的最大高度");
    }
}
