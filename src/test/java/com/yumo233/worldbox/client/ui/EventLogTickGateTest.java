package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * {@link EventLogTickGate#shouldTick(boolean, boolean)} 的单测（item 144）。
 *
 * <p>病根：{@code /worldbox ui hud off} 之后 {@link AuiHud#tick()} 把事件日志文档拆掉了，
 * 而面板自己的 tick() 只认 {@code snapshot.log()} 位，于是每 tick 重建裸文档盖屏
 * （云端 01-clean nonblack 0.8679）。修法是加这道纯闸门：hud 关、或文档没挂上，一律不写 DOM。</p>
 *
 * <p>只测纯函数，不碰 Minecraft / AUI（照 {@link AuiHudCompensatingZoomTest} 的做法）。</p>
 */
class EventLogTickGateTest {

    @Test
    @DisplayName("hud 关 + 未挂载：不 tick，一个 DOM 操作都不做")
    void offAndDetachedSkips() {
        assertFalse(EventLogTickGate.shouldTick(false, false), "hud 关着还 tick 会把裸文档盖回屏幕");
    }

    @Test
    @DisplayName("hud 开 + 未挂载：不 tick，等挂载回来（这一 tick 只挂载）")
    void onButNotAttachedWaits() {
        assertFalse(EventLogTickGate.shouldTick(true, false), "没挂上就写 body/CSS 会盖住画面");
    }

    @Test
    @DisplayName("hud 开 + 已挂载：tick，正常刷新内容")
    void onAndAttachedTicks() {
        assertTrue(EventLogTickGate.shouldTick(true, true), "hud 开着且已挂载时必须刷新");
    }

    @Test
    @DisplayName("hud 关 + 已挂载：仍然不 tick（拆掉之后不许重建）")
    void offNeverTicksEvenIfAttached() {
        assertFalse(EventLogTickGate.shouldTick(false, true), "hud 关着时不能因为文档还活着就 tick");
    }

    @Test
    @DisplayName("单调性：挂载之后才放宽条件，关掉只会更保守")
    void onlyWidensOnAttach() {
        assertFalse(EventLogTickGate.shouldTick(true, false));
        assertTrue(EventLogTickGate.shouldTick(true, true));
        assertFalse(EventLogTickGate.shouldTick(false, true));
        assertFalse(EventLogTickGate.shouldTick(false, false));
    }
}
