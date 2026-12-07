package com.yumo233.worldbox.client.setup;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.client.setup.PlacementConfirmHud.AuiSwitch;
import com.yumo233.worldbox.client.setup.PlacementConfirmHud.ButtonRect;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 「/worldbox view place aui on|off」强制兜底开关的纯判定（{@link AuiSwitch}）：
 * 默认 on（文档活着走 AUI，行为与原来一致）；off 时文档活着也走纯文字兜底 ——
 * 来源=兜底、命中只吃兜底矩形、AUI 包围盒缓存清空；on 回到 AUI 口径。
 * 427x240 视口下兜底矩形：确定 (163.5,182.0,44,14)、取消 (219.5,182.0,44,14)。
 */
@DisplayName("放置确认面板：强制兜底开关（aui on|off）")
class PlacementConfirmHudAuiSwitchTest {

    /** 模拟一次 tick 填进来的 AUI 按钮 rect {x,y,w,h}，故意放在远离兜底矩形的位置。 */
    private static final double[] AUI_CONFIRM = {10, 10, 50, 20};
    private static final double[] AUI_CANCEL = {70, 10, 50, 20};

    @BeforeEach
    void setUp() {
        AuiSwitch.setEnabled(true);
        AuiSwitch.clearRects();
    }

    @AfterEach
    void tearDown() {
        AuiSwitch.setEnabled(true);
        AuiSwitch.clearRects();
    }

    @Test
    @DisplayName("默认 on：文档活着时走 AUI 口径，来源=AUI、命中吃 AUI rect")
    void defaultOnUsesAui() {
        assertTrue(AuiSwitch.enabled());
        AuiSwitch.setRects(AUI_CONFIRM, AUI_CANCEL);

        assertTrue(AuiSwitch.available(true));
        assertTrue(AuiSwitch.rectDebug(427, 240, true).contains("来源=AUI"));
        assertTrue(AuiSwitch.hitConfirm(20, 20, 427, 240, true));    // AUI rect 内
        assertTrue(AuiSwitch.hitCancel(80, 20, 427, 240, true));     // AUI 取消 rect 内
        // 兜底矩形的位置（427x240 视口）不算数
        assertFalse(AuiSwitch.hitConfirm(185.5, 189, 427, 240, true));
        assertFalse(AuiSwitch.hitCancel(241.5, 189, 427, 240, true));
    }

    @Test
    @DisplayName("off：文档活着也 available=false，rectDebug 来源=兜底并给兜底 rect")
    void offForcesFallbackDebug() {
        AuiSwitch.setRects(AUI_CONFIRM, AUI_CANCEL);
        AuiSwitch.setEnabled(false);

        assertFalse(AuiSwitch.enabled());
        assertFalse(AuiSwitch.available(true));
        assertFalse(AuiSwitch.available(false));
        String line = AuiSwitch.rectDebug(427, 240, true);
        assertTrue(line.contains("来源=兜底"), line);
        assertTrue(line.contains("确定rect=" + new ButtonRect(163.5, 182.0, 44.0, 14.0)), line);
        assertTrue(line.contains("取消rect=" + new ButtonRect(219.5, 182.0, 44.0, 14.0)), line);
        // 切换即清包围盒：AUI rect 缓存不复存在
        assertTrue(line.contains("来源=兜底") && !line.contains("(10.0,10.0"), line);
    }

    @Test
    @DisplayName("off：hitConfirm/hitCancel 只吃兜底矩形，AUI rect 位置点了不算")
    void offHitTestUsesFallbackOnly() {
        AuiSwitch.setRects(AUI_CONFIRM, AUI_CANCEL);
        AuiSwitch.setEnabled(false);

        // 旧 AUI rect 的位置不再命中（切换时 rect 已被清掉，双重保险）
        assertFalse(AuiSwitch.hitConfirm(20, 20, 427, 240, true));
        assertFalse(AuiSwitch.hitCancel(80, 20, 427, 240, true));
        // 兜底矩形中心命中
        assertTrue(AuiSwitch.hitConfirm(185.5, 189, 427, 240, true));
        assertTrue(AuiSwitch.hitCancel(241.5, 189, 427, 240, true));
        // 取消按钮不串到确定
        assertFalse(AuiSwitch.hitConfirm(241.5, 189, 427, 240, true));
        // 连 AUI rect 缓存被外部塞回来的极端情况也不吃：off 时命中只走兜底
        AuiSwitch.setRects(AUI_CONFIRM, AUI_CANCEL);
        assertFalse(AuiSwitch.hitConfirm(20, 20, 427, 240, true));
        assertFalse(AuiSwitch.hitCancel(80, 20, 427, 240, true));
    }

    @Test
    @DisplayName("off 再 on：回到 AUI 口径，切换时清掉的 rect 由下一 tick 重填后才命中")
    void backOnRestoresAui() {
        AuiSwitch.setRects(AUI_CONFIRM, AUI_CANCEL);
        AuiSwitch.setEnabled(false);
        AuiSwitch.setEnabled(true);

        assertTrue(AuiSwitch.enabled());
        assertTrue(AuiSwitch.available(true));
        // 切换已清缓存：tick 重填之前不命中（不会拿旧 rect 命中）
        assertFalse(AuiSwitch.hitConfirm(20, 20, 427, 240, true));
        assertTrue(AuiSwitch.rectDebug(427, 240, true).contains("来源=AUI"));

        // 模拟下一 tick 重填包围盒：命中恢复
        AuiSwitch.setRects(AUI_CONFIRM, AUI_CANCEL);
        assertTrue(AuiSwitch.hitConfirm(20, 20, 427, 240, true));
        assertTrue(AuiSwitch.hitCancel(80, 20, 427, 240, true));
    }

    @Test
    @DisplayName("文档没活（docActive=false）时 on/off 都是兜底，开关不改变这个现实")
    void noDocAlwaysFallback() {
        assertTrue(AuiSwitch.rectDebug(427, 240, false).contains("来源=兜底"));
        assertFalse(AuiSwitch.hitConfirm(20, 20, 427, 240, false));
        assertTrue(AuiSwitch.hitConfirm(185.5, 189, 427, 240, false));
        AuiSwitch.setEnabled(false);
        assertTrue(AuiSwitch.rectDebug(427, 240, false).contains("来源=兜底"));
        assertTrue(AuiSwitch.hitConfirm(185.5, 189, 427, 240, false));
    }
}
