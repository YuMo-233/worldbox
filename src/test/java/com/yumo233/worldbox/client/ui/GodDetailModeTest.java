package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * E 详情面板的开关状态机（Item 245）。
 *
 * <p>主人定的口径一句话：3D 下按 E 开、再按 E 关，<b>点选能力不关面板</b>，全程不暂停。
 * 这里的用例就是这三句：开的前提、切换是纯切换、点选不参与状态、前提没了强制关。</p>
 */
class GodDetailModeTest {

    @Test
    @DisplayName("一开始是关的")
    void startsClosed() {
        GodDetailMode mode = new GodDetailMode();
        assertFalse(mode.open());
        assertFalse(mode.consumesInput());
        assertEquals("关", mode.stateLabel());
    }

    @Test
    @DisplayName("前提不满足时按 E 什么也不发生")
    void toggleWithoutEligibilityIsNoop() {
        GodDetailMode mode = new GodDetailMode();
        assertSame(GodDetailMode.Change.NONE, mode.toggle(false));
        assertFalse(mode.open());
    }

    @Test
    @DisplayName("前提满足时按 E 打开，并且开始吃掉输入")
    void toggleOpensWhenEligible() {
        GodDetailMode mode = new GodDetailMode();
        assertSame(GodDetailMode.Change.OPENED, mode.toggle(true));
        assertTrue(mode.open());
        assertTrue(mode.consumesInput());
        assertEquals("开", mode.stateLabel());
    }

    @Test
    @DisplayName("开着的时候再按 E 一定关（不看前提：E 必须能关掉自己开的门）")
    void toggleClosesEvenWhenNotEligible() {
        GodDetailMode mode = new GodDetailMode();
        mode.toggle(true);
        assertSame(GodDetailMode.Change.CLOSED, mode.toggle(false));
        assertFalse(mode.open());
        assertFalse(mode.consumesInput());
    }

    @Test
    @DisplayName("点选能力不会关面板（连续试几个能力不用反复按 E）")
    void selectingKeepsThePanelOpen() {
        GodDetailMode mode = new GodDetailMode();
        mode.toggle(true);
        // 点选能力走的是 GodPanel.activate，全程不碰这个状态机 —— 这里就是「没被任何人关掉」。
        assertSame(GodDetailMode.Change.NONE, mode.dismiss(true));
        assertTrue(mode.open());
        assertSame(GodDetailMode.Change.NONE, mode.dismiss(true));
        assertTrue(mode.open());
    }

    @Test
    @DisplayName("前提没了（切回俯瞰 / 丢了权限 / 开了别的界面）就强制关")
    void dismissClosesWhenInvalid() {
        GodDetailMode mode = new GodDetailMode();
        mode.toggle(true);
        assertSame(GodDetailMode.Change.CLOSED, mode.dismiss(false));
        assertFalse(mode.open());
        // 已经关了就不再有变化，别再刷一次日志
        assertSame(GodDetailMode.Change.NONE, mode.dismiss(false));
    }

    @Test
    @DisplayName("close() 是静默关（面板被整体拆下时用）")
    void closeIsSilent() {
        GodDetailMode mode = new GodDetailMode();
        mode.toggle(true);
        mode.close();
        assertFalse(mode.open());
        assertSame(GodDetailMode.Change.NONE, mode.dismiss(false));
    }

    @Test
    @DisplayName("读数用的标签")
    void describeIsLowercaseName() {
        assertEquals("opened", GodDetailMode.describe(GodDetailMode.Change.OPENED));
        assertEquals("closed", GodDetailMode.describe(GodDetailMode.Change.CLOSED));
        assertEquals("none", GodDetailMode.describe(GodDetailMode.Change.NONE));
    }
}
