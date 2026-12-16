package com.yumo233.worldbox.client.ui;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.god.GodActionKind;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 破坏类能力的二次确认状态机（Item 261，{@link GodConfirm}）。
 *
 * <p>要钉死的三条：① 第一次只挂确认、不返回要执行的能力（调用方据此不发包）；
 * ② 8 秒不动就作废；③ 点「确认」那一次才把能力交出去，点「取消」什么都不给。</p>
 */
@DisplayName("上帝能力二次确认：第一次只弹条、点确认才执行、8 秒作废")
class GodConfirmTest {

    @Test
    @DisplayName("破坏类要确认，捏地形 / 视角不要")
    void needsConfirmSet() {
        assertTrue(GodConfirm.needsConfirm(GodActionKind.DISASTER_FIRE));
        assertTrue(GodConfirm.needsConfirm(GodActionKind.DISASTER_PLAGUE));
        assertTrue(GodConfirm.needsConfirm(GodActionKind.DISASTER_QUAKE));
        assertTrue(GodConfirm.needsConfirm(GodActionKind.SETTLE));
        assertTrue(GodConfirm.needsConfirm(GodActionKind.ORDER_ATTACK));
        assertFalse(GodConfirm.needsConfirm(GodActionKind.SCULPT_RAISE));
        assertFalse(GodConfirm.needsConfirm(GodActionKind.SCULPT_UNDO));
        assertFalse(GodConfirm.needsConfirm(GodActionKind.VIEW_GOD_ON));
        assertFalse(GodConfirm.needsConfirm(null));
    }

    @Test
    @DisplayName("挂起后没有拿到可执行能力，确认那一次才交出去")
    void requestHoldsUntilConfirm() {
        GodConfirm.cancel();
        GodConfirm.request(GodActionKind.DISASTER_FIRE, 12, 34, 1000L);
        assertTrue(GodConfirm.pending());
        assertEquals("disaster.fire", GodConfirm.actionId());
        assertEquals(12, GodConfirm.cellX());
        assertEquals(34, GodConfirm.cellZ());
        // 挂起期间「确认」只有被点那一次才有返回值
        String fired = GodConfirm.confirm(2000L);
        assertEquals("disaster.fire", fired);
        assertFalse(GodConfirm.pending());
        assertNull(GodConfirm.confirm(3000L), "已经确认过，再来一次什么都不给");
    }

    @Test
    @DisplayName("8 秒不动就作废：超时后确认拿不到能力（世界不会被改）")
    void expiresAfterTtl() {
        GodConfirm.cancel();
        GodConfirm.request(GodActionKind.SETTLE, 5, 6, 0L);
        // 差一点没到 8 秒：还活着
        assertFalse(GodConfirm.tick(GodConfirm.TTL_MS - 1L));
        assertTrue(GodConfirm.pending());
        // 到点：作废
        assertTrue(GodConfirm.tick(GodConfirm.TTL_MS));
        assertFalse(GodConfirm.pending());
        assertNull(GodConfirm.confirm(GodConfirm.TTL_MS + 10L));
    }

    @Test
    @DisplayName("点取消：丢掉这一次，拿不到能力")
    void cancelDrops() {
        GodConfirm.request(GodActionKind.DISASTER_QUAKE, 1, 2, 0L);
        GodConfirm.cancel();
        assertFalse(GodConfirm.pending());
        assertNull(GodConfirm.confirm(1L));
    }

    @Test
    @DisplayName("版面：确认键与取消键都在条内，点中判定与画的位置同源")
    void layoutHitTest() {
        GodConfirm.Layout layout = GodConfirm.layout(427, 240);
        assertNotNull(layout);
        // 两个键都落在条里（画在条里，才可能点得中）
        assertTrue(layout.bar().has(layout.ok().centerX(), layout.ok().centerY()));
        assertTrue(layout.bar().has(layout.cancel().centerX(), layout.cancel().centerY()));
        assertEquals(GodConfirm.HIT_OK, GodConfirm.hit(layout, layout.ok().centerX(), layout.ok().centerY()));
        assertEquals(GodConfirm.HIT_CANCEL,
                GodConfirm.hit(layout, layout.cancel().centerX(), layout.cancel().centerY()));
        // 屏幕正中不是确认键（世界点击不会误触确认）
        assertEquals(GodConfirm.HIT_NONE, GodConfirm.hit(layout, 213.5D, 120.0D));
        // 小视口不许越界
        GodConfirm.Layout small = GodConfirm.layout(160, 90);
        assertTrue(small.bar().x() >= 0.0D && small.bar().y() >= 0.0D);
        assertTrue(small.ok().x() + small.ok().w() <= small.bar().x() + small.bar().w());
    }
}