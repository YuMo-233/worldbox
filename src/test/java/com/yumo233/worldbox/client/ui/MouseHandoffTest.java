package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.yumo233.worldbox.client.ViewState;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * {@link MouseHandoff} 的单测：把所有「哪一帧该碰光标」的口径钉成硬事实。
 *
 * <p>核心承诺（Item 146）：连续同段帧一帧一个动作都没有；两个方向的切换各只在切换帧
 * 产出一次动作；开界面 / 不在沙盘时一个动作都没有。</p>
 */
class MouseHandoffTest {

    private static final ViewState.Phase NEAR = ViewState.Phase.NEAR;
    private static final ViewState.Phase OVERVIEW = ViewState.Phase.OVERVIEW;

    @Test
    @DisplayName("连续 100 帧同段（OVERVIEW）：全部 NONE")
    void hundredOverviewFramesAllNone() {
        for (int i = 0; i < 100; i++) {
            assertEquals(MouseHandoff.Action.NONE,
                    MouseHandoff.onPhaseChange(OVERVIEW, OVERVIEW, true, false, false),
                    "第 " + i + " 帧不该碰光标");
        }
    }

    @Test
    @DisplayName("连续 100 帧同段（NEAR，鼠标自由）：全部 NONE，不重试 grab")
    void hundredNearFramesAllNone() {
        for (int i = 0; i < 100; i++) {
            assertEquals(MouseHandoff.Action.NONE,
                    MouseHandoff.onPhaseChange(NEAR, NEAR, true, false, false),
                    "第 " + i + " 帧不该碰光标");
        }
    }

    @Test
    @DisplayName("连续 100 帧同段（NEAR，鼠标已抓）：全部 NONE")
    void hundredNearFramesGrabbedAllNone() {
        for (int i = 0; i < 100; i++) {
            assertEquals(MouseHandoff.Action.NONE,
                    MouseHandoff.onPhaseChange(NEAR, NEAR, true, false, true));
        }
    }

    @Test
    @DisplayName("NEAR→OVERVIEW 且鼠标被抓：切换帧恰好一次 RELEASE_ONCE")
    void nearToOverviewReleasesOnce() {
        assertEquals(MouseHandoff.Action.RELEASE_ONCE,
                MouseHandoff.onPhaseChange(NEAR, OVERVIEW, true, false, true));
        // 切换之后的同段帧不再放
        assertEquals(MouseHandoff.Action.NONE,
                MouseHandoff.onPhaseChange(OVERVIEW, OVERVIEW, true, false, false));
    }

    @Test
    @DisplayName("NEAR→OVERVIEW 但鼠标已经自由：NONE（不重复放）")
    void nearToOverviewAlreadyFree() {
        assertEquals(MouseHandoff.Action.NONE,
                MouseHandoff.onPhaseChange(NEAR, OVERVIEW, true, false, false));
    }

    @Test
    @DisplayName("OVERVIEW→NEAR 且鼠标自由：切换帧恰好一次 GRAB_ONCE（交还原版）")
    void overviewToNearGrabsOnce() {
        assertEquals(MouseHandoff.Action.GRAB_ONCE,
                MouseHandoff.onPhaseChange(OVERVIEW, NEAR, true, false, false));
        // 切换之后的同段帧不再抓（原版自己管）
        assertEquals(MouseHandoff.Action.NONE,
                MouseHandoff.onPhaseChange(NEAR, NEAR, true, false, true));
    }

    @Test
    @DisplayName("OVERVIEW→NEAR 但鼠标已抓：NONE（不重复抓）")
    void overviewToNearAlreadyGrabbed() {
        assertEquals(MouseHandoff.Action.NONE,
                MouseHandoff.onPhaseChange(OVERVIEW, NEAR, true, false, true));
    }

    @Test
    @DisplayName("开界面时切换帧：NONE")
    void screenOpenIsNone() {
        assertEquals(MouseHandoff.Action.NONE,
                MouseHandoff.onPhaseChange(NEAR, OVERVIEW, true, true, true));
        assertEquals(MouseHandoff.Action.NONE,
                MouseHandoff.onPhaseChange(OVERVIEW, NEAR, true, true, false));
    }

    @Test
    @DisplayName("不在沙盘：切换帧也 NONE")
    void outsideSandboxIsNone() {
        assertEquals(MouseHandoff.Action.NONE,
                MouseHandoff.onPhaseChange(NEAR, OVERVIEW, false, false, true));
        assertEquals(MouseHandoff.Action.NONE,
                MouseHandoff.onPhaseChange(OVERVIEW, NEAR, false, false, false));
    }

    @Test
    @DisplayName("第一帧（prev == null）：NONE，进沙盘不抢光标")
    void firstFrameIsNone() {
        assertEquals(MouseHandoff.Action.NONE,
                MouseHandoff.onPhaseChange(null, OVERVIEW, true, false, true));
        assertEquals(MouseHandoff.Action.NONE,
                MouseHandoff.onPhaseChange(null, NEAR, true, false, false));
    }

    @Test
    @DisplayName("now == null（离开沙盘）：NONE")
    void nullNowIsNone() {
        assertEquals(MouseHandoff.Action.NONE,
                MouseHandoff.onPhaseChange(NEAR, null, true, false, true));
    }

    @Test
    @DisplayName("一轮完整流程：100 帧俯瞰 + 切近景 + 100 帧近景 = 全程恰好 1 次动作")
    void fullRoundTrip() {
        int actions = 0;
        ViewState.Phase prev = null;
        ViewState.Phase now = OVERVIEW;
        boolean grabbed = false;
        for (int i = 0; i < 100; i++) {
            actions += count(MouseHandoff.onPhaseChange(prev, now, true, false, grabbed));
            prev = now;
        }
        assertEquals(0, actions, "首帧 + 同段俯瞰不该有动作");

        // 切到近景：恰好一次 grab，之后原版自己管
        int atSwitch = count(MouseHandoff.onPhaseChange(prev, NEAR, true, false, grabbed));
        assertEquals(1, atSwitch, "切近景那帧恰好一次动作");
        actions += atSwitch;
        grabbed = true;
        prev = NEAR;
        now = NEAR;
        for (int i = 0; i < 100; i++) {
            actions += count(MouseHandoff.onPhaseChange(prev, now, true, false, grabbed));
        }
        assertEquals(1, actions, "整轮只该有切段那一次");
    }

    private static int count(MouseHandoff.Action action) {
        return action == MouseHandoff.Action.NONE ? 0 : 1;
    }

    @Test
    @DisplayName("抖动：一秒内来回切 5 次，每次都只在切换帧各一次")
    void flipFlopOnlyAtChange() {
        int actions = 0;
        ViewState.Phase prev = OVERVIEW;
        boolean grabbed = false;
        for (int i = 0; i < 5; i++) {
            ViewState.Phase now = NEAR;
            MouseHandoff.Action a = MouseHandoff.onPhaseChange(prev, now, true, false, grabbed);
            assertEquals(MouseHandoff.Action.GRAB_ONCE, a, "OVERVIEW→NEAR 补一次交还原版");
            actions++;
            grabbed = true;
            // 近景段同段帧不再动作
            assertEquals(MouseHandoff.Action.NONE,
                    MouseHandoff.onPhaseChange(now, now, true, false, grabbed));
            prev = now;

            now = OVERVIEW;
            a = MouseHandoff.onPhaseChange(prev, now, true, false, grabbed);
            assertEquals(MouseHandoff.Action.RELEASE_ONCE, a);
            actions++;
            grabbed = false;
            prev = now;
        }
        assertEquals(10, actions, "5 次来回 = 5 放 + 5 抓");
    }
}