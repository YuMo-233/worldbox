package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * {@link ViewPhaseKeys} 的单测（Item 315；2026-12-17 返工）：把「哪些键归模组」钉成一张真值表。
 *
 * <p>核心承诺：上帝快捷栏（数字键 1~9）与相机滚轮在<b>沙盘内且没开界面</b>时一律接管，
 * 不分视角段（近景段同样接管，3D 快捷栏与滚轮调高照常）；开界面、以及出了沙盘的任何情况交还原版。</p>
 */
class ViewPhaseKeysTest {

    @Test
    @DisplayName("沙盘里 + 没开界面：近景段与俯瞰段一样，数字键与滚轮都归模组")
    void inSandboxTakesOverRegardlessOfPhase() {
        assertTrue(ViewPhaseKeys.godHotbar(true, false), "沙盘内数字键该归上帝快捷栏（不分视角段）");
        assertTrue(ViewPhaseKeys.cameraWheel(true, false), "沙盘内滚轮该归相机高度（不分视角段）");
    }

    @Test
    @DisplayName("界面开着：不接管（按键属于那个界面）")
    void screenOpenNeverTakesOver() {
        assertFalse(ViewPhaseKeys.godHotbar(true, true), "开界面时数字键不归上帝快捷栏");
        assertFalse(ViewPhaseKeys.cameraWheel(true, true), "开界面时滚轮不归相机");
    }

    @Test
    @DisplayName("不在沙盘维度：不接管")
    void outsideSandboxNeverTakesOver() {
        assertFalse(ViewPhaseKeys.godHotbar(false, false), "沙盘外数字键不归上帝快捷栏");
        assertFalse(ViewPhaseKeys.cameraWheel(false, false), "沙盘外滚轮不归相机");
        assertFalse(ViewPhaseKeys.godHotbar(false, true), "沙盘外开界面数字键不归上帝快捷栏");
        assertFalse(ViewPhaseKeys.cameraWheel(false, true), "沙盘外开界面滚轮不归相机");
    }

    @Test
    void onlyCreativePlayersWithAvailableFlightAutoStart() {
        assertTrue(ViewPhaseKeys.startCameraFlight(true, true, false));
        assertFalse(ViewPhaseKeys.startCameraFlight(false, true, false));
        assertFalse(ViewPhaseKeys.startCameraFlight(true, false, false));
        assertFalse(ViewPhaseKeys.startCameraFlight(true, true, true));
    }

    @Test
    @DisplayName("真值表逐条：只有「沙盘 + 没界面」这一格是 true")
    void truthTable() {
        int taken = 0;
        for (boolean inSandbox : new boolean[] {true, false}) {
            for (boolean screenOpen : new boolean[] {true, false}) {
                boolean expected = inSandbox && !screenOpen;
                assertTrue(expected == ViewPhaseKeys.godHotbar(inSandbox, screenOpen),
                        "数字键判定与真值表不符：" + inSandbox + "/" + screenOpen);
                assertTrue(expected == ViewPhaseKeys.cameraWheel(inSandbox, screenOpen),
                        "滚轮判定与真值表不符：" + inSandbox + "/" + screenOpen);
                if (expected) {
                    taken++;
                }
            }
        }
        assertTrue(taken == 1, "4 种组合里只该有 1 种归模组，实际 " + taken);
    }
}
