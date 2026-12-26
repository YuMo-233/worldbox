package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * 单击 / 长按判定（Item 708，{@link GodHold}）。
 *
 * <p>为什么单测这一层：主人要的是「点一下落一次、按住连续落、别让单击变成长按」，这三条全靠
 * 时间与位移两个数，真机手点验不出来（云端拍图只能看结果，看不出是不是多落了一发）。所以把
 * 判据钉在纯数据上：时间由测试自己给，一毫秒都不含糊。</p>
 */
class GodHoldTest {

    /** 一次干脆的单击：按下 80ms 就松手 → 只落一次，不算长按。 */
    @Test
    void quick_click_fires_once_and_is_not_a_long_press() {
        GodHold hold = new GodHold();
        assertTrue(hold.press(100, 100, 5, 5, true, 1000L), "按下那一刻就该落第一下");
        assertEquals(1, hold.fires());
        assertFalse(hold.longPress(1080L), "80ms 的按不算长按");
        long held = hold.release(1080L);
        assertEquals(80L, held);
        assertEquals(1, hold.fires(), "单击只该落一次");
    }

    /** 按得慢一点的单击（200ms，光标没动）→ 仍然只落一次。 */
    @Test
    void slow_click_without_moving_still_fires_once() {
        GodHold hold = new GodHold();
        hold.press(100, 100, 5, 5, true, 1000L);
        assertFalse(hold.frame(100, 100, 5, 5, true, 1200L), "没到 400ms，原地不该连发");
        hold.release(1200L);
        assertEquals(1, hold.fires());
    }

    /** 按住不放：过 400ms 开始原地连发，松手停。 */
    @Test
    void hold_in_place_repeats_after_threshold() {
        GodHold hold = new GodHold();
        hold.press(100, 100, 5, 5, true, 0L);
        assertEquals(1, hold.fires());
        assertFalse(hold.frame(100, 100, 5, 5, true, 200L));
        assertTrue(hold.frame(100, 100, 5, 5, true, 400L), "够 400ms 该原地再落一次");
        assertTrue(hold.frame(100, 100, 5, 5, true, 560L), "之后按 150ms 节流连发");
        assertFalse(hold.frame(100, 100, 5, 5, true, 600L), "节流窗口内不重复发");
        assertEquals(3, hold.fires());
        hold.release(700L);
        assertEquals(3, hold.fires(), "松手之后不再落");
    }

    /** 按住拖着画：光标挪到新格就落；停在同一格够久才原地连发。 */
    @Test
    void drag_paints_cell_by_cell() {
        GodHold hold = new GodHold();
        hold.press(100, 100, 5, 5, true, 0L);
        assertTrue(hold.frame(130, 100, 6, 5, true, 160L));
        assertTrue(hold.frame(160, 100, 7, 5, true, 320L));
        assertFalse(hold.frame(160, 101, 7, 5, true, 340L), "同格、节流窗口内不重复发");
        assertTrue(hold.frame(160, 101, 7, 5, true, 500L), "停在同一格按住够 400ms 就原地连发");
        assertEquals(4, hold.fires());
        assertTrue(hold.moved());
        hold.release(560L);
    }

    /** 快速拖动：新格不受 150ms 节流限制，否则手快一点整段画不出来。 */
    @Test
    void fast_drag_does_not_skip_cells() {
        GodHold hold = new GodHold();
        hold.press(100, 100, 5, 5, true, 0L);
        assertTrue(hold.frame(104, 100, 6, 5, true, 16L), "16ms 就换格：这一格也得落");
        assertTrue(hold.frame(108, 100, 7, 5, true, 32L));
        assertEquals(3, hold.fires());
        hold.release(48L);
    }

    /** 手抖（位移小于容差）不算在拖。 */
    @Test
    void jitter_inside_tolerance_is_not_a_drag() {
        GodHold hold = new GodHold();
        hold.press(100, 100, 5, 5, true, 0L);
        hold.frame(102, 98, 5, 5, true, 100L);
        assertFalse(hold.moved());
        hold.release(120L);
    }

    /** 按下时射线没打到地面：先不落，但按住态照常开始，之后挪到地上第一格就落。 */
    @Test
    void press_on_sky_starts_hold_without_firing() {
        GodHold hold = new GodHold();
        assertFalse(hold.press(100, 20, 0, 0, false, 0L));
        assertEquals(0, hold.fires());
        assertTrue(hold.pressed());
        assertTrue(hold.frame(100, 90, 8, 8, true, 160L), "按住后移到地上，第一格要落");
        assertEquals(1, hold.fires());
        hold.release(200L);
    }

    /** 丢掉按住态：不再发，也不留下残余计数。 */
    @Test
    void drop_ends_hold_silently() {
        GodHold hold = new GodHold();
        hold.press(100, 100, 5, 5, true, 0L);
        hold.drop();
        assertFalse(hold.pressed());
        assertFalse(hold.frame(100, 100, 6, 6, true, 500L));
        assertEquals(0, hold.fires());
    }
}
