package com.yumo233.worldbox.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.yumo233.worldbox.game.GamePhase;
import org.junit.jupiter.api.Test;

/**
 * {@code /worldbox enter} 落速度的口径（工单 323）。
 *
 * <p>进沙盘本来不碰模拟核心的速度，模拟核心默认从暂停起步，于是进来是张不动的地图。
 * 这里只对「纯策略」这一层做测试：给定进沙盘前的当前速度、对局有没有暂停时间，
 * 该落什么速度、以及回执该怎么写。实际落速在 {@code WorldBoxCommands#appendEnterSpeed} 里。</p>
 */
class EnterSpeedPolicyTest {

    private static final int DEFAULT = 4;

    @Test
    void 重取高度图不能恢复正式局的手动暂停() {
        assertEquals(0, EnterSpeedPolicy.resolveSpeed(0, GamePhase.RUNNING, DEFAULT));
        assertEquals(8, EnterSpeedPolicy.resolveSpeed(8, GamePhase.RUNNING, DEFAULT));
        assertEquals(0, EnterSpeedPolicy.resolveSpeed(0, GamePhase.PLACING, DEFAULT));
        assertEquals(0, EnterSpeedPolicy.resolveSpeed(0, GamePhase.ENDED, DEFAULT));
        assertEquals(DEFAULT, EnterSpeedPolicy.resolveSpeed(0, GamePhase.IDLE, DEFAULT));
    }

    @Test
    void 已有非零速度时原样保留不覆盖() {
        assertEquals(8, EnterSpeedPolicy.resolveSpeed(8, false, DEFAULT));
        assertEquals(1, EnterSpeedPolicy.resolveSpeed(1, true, DEFAULT));
    }

    @Test
    void 速度为零且对局未暂停时给默认档() {
        assertEquals(4, EnterSpeedPolicy.resolveSpeed(0, false, DEFAULT));
    }

    @Test
    void 速度为零且对局暂停时间时保持零不假写速度() {
        assertEquals(0, EnterSpeedPolicy.resolveSpeed(0, true, DEFAULT));
    }

    @Test
    void 默认档非法时兜底为一() {
        assertEquals(1, EnterSpeedPolicy.resolveSpeed(0, false, 0));
    }

    @Test
    void 回执文案带上速度与每过一天的毫秒数() {
        String text = EnterSpeedPolicy.describe(4);
        assertTrue(text.contains("4"), text);
        assertTrue(text.contains("500"), text);
    }

    @Test
    void 零速回执说明已暂停() {
        String text = EnterSpeedPolicy.describe(0);
        assertTrue(text.contains("0"), text);
        assertTrue(text.contains("暂停"), text);
    }
}
