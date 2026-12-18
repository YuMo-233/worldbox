package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * HUD 控制条：格子 → 指令的映射，以及「按坐标点中的是哪一格」。
 *
 * <p>为什么要单测这一层：没有界面开着的时候脚手架注入的点击直落世界（{@code /api/input/tap} 返回 mode=world），
 * HUD 收不到 {@code InputEvent.MouseButton.Pre}；云端虽然挂了注入桥能点到，但「点 8× 会不会点成 4×」
 * 这种事必须在纯几何 + 纯映射上钉死，不能只靠一次人工点击。</p>
 */
class ControlBarTest {

    /** 云端实测的格子排法：一格 30 宽、间隔 4、行高 20（量自 RECT 读数的真实布局，够真人瞄）。 */
    private static List<SetupHitTest.Box> row() {
        List<String> ids = List.of(ControlBar.CHIP_SPEED, "ctl-speed-0", "ctl-speed-1", "ctl-speed-2",
                "ctl-speed-4", "ctl-speed-8", ControlBar.YEAR, "ctl-dur");
        List<SetupHitTest.Box> boxes = new ArrayList<>();
        for (int i = 0; i < ids.size(); i++) {
            boxes.add(new SetupHitTest.Box(ids.get(i), 8 + i * 34, 40, 30, 20));
        }
        return boxes;
    }

    private static double centerX(List<SetupHitTest.Box> boxes, String id) {
        for (SetupHitTest.Box box : boxes) {
            if (box.id().equals(id)) {
                return box.x() + box.width() / 2.0d;
            }
        }
        throw new IllegalStateException("没有这一格：" + id);
    }

    @Test
    void click_on_center_of_each_cell_hits_that_cell_only() {
        List<SetupHitTest.Box> boxes = row();
        for (SetupHitTest.Box box : boxes) {
            assertEquals(box.id(), SetupHitTest.hit(boxes, box.x() + box.width() / 2.0d,
                    box.y() + box.height() / 2.0d), "点 " + box.id() + " 的中心却命中了别的格子");
        }
        // 格子边界左闭右开：8× 的右边沿那一像素已经不算 8×（落在格子缝里 → 不命中，交还原版），
        // 再往右一格才是「+1 年」。点错格这种事就是这么发生的（差一个格子宽）。
        double eightRight = centerX(boxes, "ctl-speed-8") + 15;
        assertNotEquals("ctl-speed-8", SetupHitTest.hit(boxes, eightRight, 50));
        assertNull(SetupHitTest.hit(boxes, eightRight, 50));
        assertEquals(ControlBar.YEAR, SetupHitTest.hit(boxes, eightRight + 5, 50));
    }

    @Test
    void click_outside_row_falls_through_to_nothing() {
        List<SetupHitTest.Box> boxes = row();
        // 控制条上方是世界：那儿的点击必须交还原版（选城/放置），不能被 HUD 吃掉。
        assertNull(SetupHitTest.hit(boxes, centerX(boxes, "ctl-speed-8"), 39));
        assertNull(SetupHitTest.hit(boxes, centerX(boxes, "ctl-speed-8"), 61));
        assertNull(SetupHitTest.hit(boxes, 2, 50));
    }

    @Test
    void speed_cells_send_their_own_number() {
        for (int speed : new int[] {0, 1, 2, 4, 8}) {
            assertEquals("worldbox speed " + speed, ControlBar.command("ctl-speed-" + speed, 4));
            assertEquals(speed, ControlBar.speedOf("ctl-speed-" + speed));
        }
    }

    @Test
    void chip_cycles_and_year_uses_hud_year_length() {
        assertEquals("worldbox speed 1", ControlBar.command(ControlBar.CHIP_SPEED, 0));
        assertEquals("worldbox speed 2", ControlBar.command(ControlBar.CHIP_SPEED, 1));
        assertEquals("worldbox speed 8", ControlBar.command(ControlBar.CHIP_SPEED, 4));
        assertEquals("worldbox speed 1", ControlBar.command(ControlBar.CHIP_SPEED, 8));
        // 界面口径一年 360 天，不是老指令的 365：发天数，别让同一屏出现两种「一年」。
        assertEquals("worldbox time jump " + GameDuration.DAYS_PER_YEAR, ControlBar.command(ControlBar.YEAR, 4));
        assertEquals(360, GameDuration.DAYS_PER_YEAR);
    }

    @Test
    void speed_menu_toggle_has_no_command() {
        // Item 412：「速度 ▾」只做本地展开 / 收起，不发指令；展开后的 5 档仍各发自己的速度。
        assertNull(ControlBar.command(ControlBar.MENU_TOGGLE, 4));
        assertEquals(-1, ControlBar.speedOf(ControlBar.MENU_TOGGLE));
        for (int speed : new int[] {0, 1, 2, 4, 8}) {
            assertEquals("worldbox speed " + speed, ControlBar.command("ctl-speed-" + speed, 1));
        }
    }

    @Test
    void unknown_cell_has_no_command() {
        assertNull(ControlBar.command("ctl-dur", 4));
        assertNull(ControlBar.command("ctl-speed-x", 4));
        assertNull(ControlBar.command(null, 4));
        assertEquals(-1, ControlBar.speedOf("ctl-year"));
    }
}
