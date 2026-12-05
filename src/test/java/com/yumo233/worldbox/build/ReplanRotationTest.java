package com.yumo233.worldbox.build;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * M6-4 的根因测试：开局要连铺好几座城，而每 tick 的重规划预算只有 {@code MAX_REPLANS_PER_TICK}。
 *
 * <p>早先版本每 tick 都从第 0 座城开始数、排到预算用完就停 —— 第 3 座城这一 tick 被跳过后，
 * 下一 tick 又从头数，于是它永远拿不到 plan、城里一格方块都不铺。这里用纯函数把轮转游标钉死：
 * 城数大于预算时，连着跑几个 tick 必须每座城都轮到。</p>
 */
class ReplanRotationTest {

    /** 三座城同时标脏，跑三个 tick（每 tick 只放行 2 座），三座都该排过。 */
    @Test
    void three_dirty_cities_all_planned_within_three_ticks() {
        int total = 3;
        int budget = 2; // 与 CityBuilder.MAX_REPLANS_PER_TICK 同值，纯逻辑测试不加载 MC 类
        int cursor = 0;
        Set<Integer> visited = new HashSet<>();
        for (int tick = 0; tick < 3; tick++) {
            int[] window = ReplanRotation.window(cursor, total, budget);
            for (int index : window) {
                visited.add(index);
            }
            cursor = ReplanRotation.advance(cursor, total, Math.min(budget, total));
        }
        assertEquals(3, visited.size(), "三座城都该轮到，visited=" + visited);
        assertEquals(new HashSet<>(Arrays.asList(0, 1, 2)), visited);
    }

    /** 游标必须绕圈而不是停死：第二 tick 从第 2 座城看起。 */
    @Test
    void cursor_wraps_around_the_list() {
        assertArrayEquals(new int[]{2, 0}, ReplanRotation.window(2, 3, 2));
        assertArrayEquals(new int[]{1, 2}, ReplanRotation.window(1, 3, 2));
        assertArrayEquals(new int[]{0, 1}, ReplanRotation.window(0, 3, 2));
        assertEquals(1, ReplanRotation.advance(2, 3, 2)); // 看过 {2,0}，下一座是 1
        assertEquals(0, ReplanRotation.advance(1, 3, 2)); // 看过 {1,2}，下一座是 0
    }

    /** 预算比城多的时候一轮就看完全部，游标回到起点。 */
    @Test
    void full_pass_when_budget_exceeds_cities() {
        assertArrayEquals(new int[]{0, 1, 2}, ReplanRotation.window(0, 3, 8));
        assertEquals(0, ReplanRotation.advance(0, 3, 3));
    }

    /** 越界/负数游标按模归位，别 ArrayIndexOutOfBounds。 */
    @Test
    void out_of_range_cursor_is_normalized() {
        assertArrayEquals(new int[]{1, 2}, ReplanRotation.window(-5, 3, 2)); // -5 mod 3 = 1
        assertArrayEquals(new int[]{0, 1}, ReplanRotation.window(99, 3, 2)); // 99 mod 3 = 0
        assertTrue(ReplanRotation.window(0, 0, 2).length == 0);
        assertEquals(0, ReplanRotation.advance(7, 0, 3));
    }

    /** 预算为 0（不该发生，但别炸）时窗口为空。 */
    @Test
    void zero_budget_gives_empty_window() {
        assertEquals(0, ReplanRotation.window(0, 3, 0).length);
    }
}
