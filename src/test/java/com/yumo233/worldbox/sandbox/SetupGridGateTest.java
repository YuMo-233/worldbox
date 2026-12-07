package com.yumo233.worldbox.sandbox;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * {@link SetupGridGate} 的三种输入：没投过、投过、reset 之后（已投名单被清空）。
 *
 * <p>纯函数，不依赖 Minecraft 类，单测里直接调。</p>
 */
class SetupGridGateTest {

    @Test
    void 没投过收正常栅格() {
        assertTrue(SetupGridGate.shouldSelect(true, false));
    }

    @Test
    void 投过只收off不再预览() {
        assertFalse(SetupGridGate.shouldSelect(true, true));
    }

    @Test
    void reset清空已投名单后又能预览() {
        // /worldbox setup reset -> SetupSession.reset() 会 clear() 已投名单，
        // 判定看到的就是 hasPlaced=false，栅格重新推下去。
        boolean hasPlacedAfterReset = false;
        assertTrue(SetupGridGate.shouldSelect(true, hasPlacedAfterReset));
    }

    @Test
    void 不在选点阶段谁都不收() {
        assertFalse(SetupGridGate.shouldSelect(false, false));
        assertFalse(SetupGridGate.shouldSelect(false, true));
    }
}
