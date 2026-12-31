package com.yumo233.worldbox.client.ui;

import java.util.List;
import java.util.function.Consumer;

/** 速度菜单的可见矩形遮住底层 HUD，档位矩形决定具体指令。 */
record SpeedMenuHitTest(SetupHitTest.Box bounds, List<SetupHitTest.Box> buttons) {
    static final SpeedMenuHitTest CLOSED = new SpeedMenuHitTest(null, List.of());

    SpeedMenuHitTest {
        buttons = List.copyOf(buttons);
    }

    boolean covers(double x, double y) {
        return bounds != null && bounds.contains(x, y);
    }

    String hit(double x, double y) {
        return covers(x, y) ? SetupHitTest.hit(buttons, x, y) : null;
    }

    boolean tap(double x, double y, Consumer<String> selectSpeed) {
        if (!covers(x, y)) return false;
        String id = SetupHitTest.hit(buttons, x, y);
        if (id != null) selectSpeed.accept(id);
        return true;
    }
}
