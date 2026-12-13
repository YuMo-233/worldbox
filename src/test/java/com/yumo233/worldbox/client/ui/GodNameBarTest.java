package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 3D 段「换能力 → 名字条 2 秒淡出」的计时（Item 245）。
 *
 * <p>主人定的口径是 2 秒淡出，实现上拆成「先全不透明 1500ms，再线性降到 0 用 500ms」。
 * 边界都用毫秒喂：0 / 1500 是全亮，1750 是一半，2000 归零。任何一次改动把总时长改成
 * 1.5 秒或 3 秒，这里的用例都会红。</p>
 */
class GodNameBarTest {

    @Test
    @DisplayName("还没显示过：看不见，也没有文字")
    void neverShownIsInvisible() {
        GodNameBar bar = new GodNameBar();
        assertEquals("", bar.text());
        assertEquals(0.0F, bar.alpha(0L), 0.0F);
        assertFalse(bar.visible(0L));
    }

    @Test
    @DisplayName("前 1500ms 完全不透明")
    void holdKeepsItOpaque() {
        GodNameBar bar = new GodNameBar();
        bar.show("抬高", 1000L);
        assertEquals("抬高", bar.text());
        assertEquals(1.0F, bar.alpha(1000L), 0.0F);
        assertEquals(1.0F, bar.alpha(1500L), 0.0F);
        assertEquals(1.0F, bar.alpha(GodNameBar.HOLD_MILLIS + 1000L), 0.0F);
        assertTrue(bar.visible(1500L));
    }

    @Test
    @DisplayName("后 500ms 线性淡出，中点正好一半")
    void fadeIsLinear() {
        GodNameBar bar = new GodNameBar();
        bar.show("抬高", 0L);
        assertEquals(0.5F, bar.alpha(1750L), 0.001F);
        assertEquals(0.25F, bar.alpha(1875L), 0.001F);
        assertEquals(0.75F, bar.alpha(1625L), 0.001F);
        assertTrue(bar.visible(1999L));
    }

    @Test
    @DisplayName("满 2 秒整归零，之后一直看不见")
    void goneAtTwoSeconds() {
        GodNameBar bar = new GodNameBar();
        bar.show("抬高", 0L);
        assertEquals(2000L, GodNameBar.TOTAL_MILLIS);
        assertEquals(GodNameBar.HOLD_MILLIS + GodNameBar.FADE_MILLIS, GodNameBar.TOTAL_MILLIS);
        assertEquals(0.0F, bar.alpha(2000L), 0.0F);
        assertFalse(bar.visible(2000L));
        assertEquals(0.0F, bar.alpha(60000L), 0.0F);
        // 到点了文字还留着（谁想再读一次不用重新 show），只是不画
        assertEquals("抬高", bar.text());
    }

    @Test
    @DisplayName("再按一次数字键就重新从头计时（连按不会闪）")
    void showResetsTheClock() {
        GodNameBar bar = new GodNameBar();
        bar.show("抬高", 0L);
        assertEquals(0.5F, bar.alpha(1750L), 0.001F);
        bar.show("压低", 1750L);
        assertEquals("压低", bar.text());
        assertEquals(1.0F, bar.alpha(1750L), 0.0F);
        assertEquals(1.0F, bar.alpha(3249L), 0.0F);
        assertFalse(bar.visible(3750L));
    }

    @Test
    @DisplayName("时钟被往回拨（now 早于显示时刻）按过期处理，不给出大于 1 的值")
    void clockGoingBackwardsReadsAsExpired() {
        GodNameBar bar = new GodNameBar();
        bar.show("抬高", 5000L);
        assertEquals(0.0F, bar.alpha(4999L), 0.0F);
        assertEquals(0.0F, bar.alpha(0L), 0.0F);
    }

    @Test
    @DisplayName("clear() 立刻收掉（离开沙盘 / 换视角段 / 面板被拆）")
    void clearHidesImmediately() {
        GodNameBar bar = new GodNameBar();
        bar.show("抬高", 0L);
        bar.clear();
        assertEquals("", bar.text());
        assertEquals(0.0F, bar.alpha(0L), 0.0F);
        assertFalse(bar.visible(0L));
    }

    @Test
    @DisplayName("show(null) 等于没文字（这次什么都没选上）")
    void showNullMeansEmptyText() {
        GodNameBar bar = new GodNameBar();
        bar.show(null, 0L);
        assertEquals("", bar.text());
    }

    @Test
    @DisplayName("两份互相不串味（状态在实例里，不是静态字段）")
    void instancesAreIndependent() {
        GodNameBar first = new GodNameBar();
        GodNameBar second = new GodNameBar();
        first.show("抬高", 0L);
        assertEquals("抬高", first.text());
        assertEquals("", second.text());
        assertFalse(second.visible(0L));
    }

    @Test
    @DisplayName("存活时长读数（门禁靠它跟 2 秒对账）")
    void elapsedReportsLifetime() {
        GodNameBar bar = new GodNameBar();
        assertEquals(-1L, bar.elapsed(1234L));
        bar.show("抬高", 1000L);
        assertEquals(0L, bar.elapsed(1000L));
        assertEquals(2000L, bar.elapsed(3000L));
    }
}
