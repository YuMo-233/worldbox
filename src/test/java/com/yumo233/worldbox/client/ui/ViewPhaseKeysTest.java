package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * {@link ViewPhaseKeys} 的单测（Item 315）：把「哪些键在哪个视角段归模组」钉成一张真值表。
 *
 * <p>核心承诺：上帝快捷栏（数字键 1~9）与相机滚轮<b>只在沙盘俯瞰段</b>接管；近景段、
 * 开界面、以及出了沙盘的任何情况都交还原版 —— 近景段滚轮与数字键必须能换手持物。</p>
 */
class ViewPhaseKeysTest {

    @Test
    @DisplayName("俯瞰段 + 沙盘 + 没开界面：数字键与滚轮都归模组")
    void overviewInSandboxTakesOver() {
        assertTrue(ViewPhaseKeys.godHotbar(true, false, true), "俯瞰段数字键该归上帝快捷栏");
        assertTrue(ViewPhaseKeys.cameraWheel(true, false, true), "俯瞰段滚轮该归相机高度");
    }

    @Test
    @DisplayName("近景段 + 沙盘 + 没开界面：数字键与滚轮都交还原版（换手持物）")
    void nearInSandboxFallsBackToVanilla() {
        assertFalse(ViewPhaseKeys.godHotbar(true, false, false), "近景段数字键该交给原版选格");
        assertFalse(ViewPhaseKeys.cameraWheel(true, false, false), "近景段滚轮该交给原版切格");
    }

    @Test
    @DisplayName("界面开着：两段都不接管（按键属于那个界面）")
    void screenOpenNeverTakesOver() {
        for (boolean overview : new boolean[] {true, false}) {
            assertFalse(ViewPhaseKeys.godHotbar(true, true, overview), "开界面时数字键不归上帝快捷栏");
            assertFalse(ViewPhaseKeys.cameraWheel(true, true, overview), "开界面时滚轮不归相机");
        }
    }

    @Test
    @DisplayName("不在沙盘维度：哪怕状态机说俯瞰也不接管")
    void outsideSandboxNeverTakesOver() {
        for (boolean overview : new boolean[] {true, false}) {
            assertFalse(ViewPhaseKeys.godHotbar(false, false, overview), "沙盘外数字键不归上帝快捷栏");
            assertFalse(ViewPhaseKeys.cameraWheel(false, false, overview), "沙盘外滚轮不归相机");
        }
    }

    @Test
    @DisplayName("真值表逐条：只有「沙盘 + 没界面 + 俯瞰」这一格是 true")
    void truthTable() {
        int taken = 0;
        for (boolean inSandbox : new boolean[] {true, false}) {
            for (boolean screenOpen : new boolean[] {true, false}) {
                for (boolean overview : new boolean[] {true, false}) {
                    boolean expected = inSandbox && !screenOpen && overview;
                    assertTrue(expected == ViewPhaseKeys.godHotbar(inSandbox, screenOpen, overview),
                            "数字键判定与真值表不符：" + inSandbox + "/" + screenOpen + "/" + overview);
                    assertTrue(expected == ViewPhaseKeys.cameraWheel(inSandbox, screenOpen, overview),
                            "滚轮判定与真值表不符：" + inSandbox + "/" + screenOpen + "/" + overview);
                    if (expected) {
                        taken++;
                    }
                }
            }
        }
        assertTrue(taken == 1, "8 种组合里只该有 1 种归模组，实际 " + taken);
    }
}
