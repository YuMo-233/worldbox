package com.yumo233.worldbox.command;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 沙盘操作提示文案的钉死单测（Item 255）。
 *
 * <p>病根：进沙盘第一句引导写着「空格上升 · Shift 下降 · 滚轮调速」，三样全不对 ——
 * 空格是跳跃、滚轮在沙盘里被 {@code SandboxCameraController} 抢去改视角高度、时间速度
 * 只有 {@code /worldbox speed} 一条路。这条引导是玩家进沙盘看到的第一句话，写错就把人带沟里。</p>
 *
 * <p>这里只钉「文案里有真的 / 没有假的」，不测排版（排版是 AUI 的事）。</p>
 */
class SandboxHintsTest {

    @Test
    @DisplayName("按键那行只写真的按得出来的：滚轮是升降视角，不是调速")
    void keybindingsMatchRealInputs() {
        String line = SandboxHints.GOD_KEYBINDINGS;
        assertTrue(line.contains("WASD 移动"), "走路是 WASD");
        assertTrue(line.contains("滚轮升降视角"), "滚轮在沙盘里改的是相机高度，必须写升降视角");
        assertTrue(line.contains("右键拖平移"), "右键拖才是平移");
        assertTrue(line.contains("Tab 切城"), "Tab 循环切城");
        assertTrue(line.contains("B 外交"), "外交面板键位是 B");
        assertTrue(line.contains("J 开局设置"), "开局设置键位是 J");
        assertTrue(line.contains("X 图层"), "图层键位是 X");
    }

    @Test
    @DisplayName("旧文案里那三样错的，一个都不许回来")
    void staleClaimsAreGone() {
        String line = SandboxHints.GOD_KEYBINDINGS;
        assertFalse(line.contains("滚轮调速"), "滚轮不调时间速度，调速只有 /worldbox speed");
        assertFalse(line.contains("空格上升"), "空格是跳跃，不是上升");
        assertFalse(line.contains("Shift 下降"), "Shift 是潜行，不是下降");
    }

    @Test
    @DisplayName("时间速度单独一行，写明唯一入口是 /worldbox speed")
    void speedHintPointsAtTheCommand() {
        String line = SandboxHints.GOD_SPEED_HINT;
        assertTrue(line.contains("/worldbox speed"), "调速唯一入口就是这个命令");
        assertTrue(line.contains("<0|1|2|4|8>"), "倍数取值写出来，玩家照抄就行");
        assertFalse(line.contains("滚轮"), "速度这行不许再提滚轮");
    }

    @Test
    @DisplayName("两行各管一件事：按键行不夹速度，速度行不夹按键")
    void theTwoLinesDoNotOverlap() {
        assertFalse(SandboxHints.GOD_KEYBINDINGS.contains("speed"), "按键行不该出现 speed");
        assertFalse(SandboxHints.GOD_SPEED_HINT.contains("WASD"), "速度行不该混进移动键");
    }
}
