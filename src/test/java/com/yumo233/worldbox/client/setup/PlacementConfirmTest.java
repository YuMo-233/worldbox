package com.yumo233.worldbox.client.setup;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * 放营地二次确认（ADR 0021 / Item 138）：单击只挪预览，确定才建，取消什么都不建。
 * 「建城数」用计数器代替：只有 {@link PlacementConfirm#confirm()} 返回 true 才 +1，
 * 与 {@code PlacementInput.confirmPending()} 里「true 才发 PlaceTribePayload」一一对应。
 */
class PlacementConfirmTest {

    @Test
    void onlyAnotherAimedClickOnTheSameLegalBlockConfirms() {
        assertFalse(PlacementConfirm.repeatConfirms(true, 8, 9, true));
        PlacementConfirm.click(8, 9, true);
        assertFalse(PlacementConfirm.repeatConfirms(false, 8, 9, true));
        assertFalse(PlacementConfirm.repeatConfirms(true, 9, 9, true));
        assertFalse(PlacementConfirm.repeatConfirms(true, 8, 10, true));
        assertFalse(PlacementConfirm.repeatConfirms(true, 8, 9, false));
        assertTrue(PlacementConfirm.repeatConfirms(true, 8, 9, true));
        assertTrue(PlacementConfirm.confirm());
        assertFalse(PlacementConfirm.repeatConfirms(true, 8, 9, true));
        PlacementConfirm.click(9, 9, false);
        assertFalse(PlacementConfirm.repeatConfirms(true, 9, 9, true));
        PlacementConfirm.cancel();
        assertFalse(PlacementConfirm.repeatConfirms(true, 9, 9, true));
    }

    private final AtomicInteger tribes = new AtomicInteger();

    @BeforeEach
    void setUp() {
        PlacementConfirm.reset();
        tribes.set(0);
    }

    /** 与 PlacementInput 同一条规矩：confirm() 为 true 才建一个。 */
    private void confirmAndPlace() {
        if (PlacementConfirm.confirm()) {
            tribes.incrementAndGet();
        }
    }

    @Test
    void 没点选时确定不建城() {
        assertEquals(PlacementConfirm.Stage.IDLE, PlacementConfirm.stage());
        assertFalse(PlacementConfirm.previewing());
        confirmAndPlace();
        assertEquals(0, tribes.get());
    }

    @Test
    void 单击只进预览不建城() {
        PlacementConfirm.click(64, 72, true);
        assertTrue(PlacementConfirm.previewing());
        assertEquals(64, PlacementConfirm.x());
        assertEquals(72, PlacementConfirm.z());
        assertTrue(PlacementConfirm.legal());
        assertEquals(0, tribes.get(), "单击路径上没有任何建城出口");
    }

    @Test
    void 确定后才建城且只建一次() {
        PlacementConfirm.click(64, 72, true);
        confirmAndPlace();
        assertEquals(1, tribes.get(), "确定之后 +1");
        assertEquals(PlacementConfirm.Stage.IDLE, PlacementConfirm.stage());
        confirmAndPlace();
        assertEquals(1, tribes.get(), "确定不会重复建");
    }

    @Test
    void 再单击别处只挪预览() {
        PlacementConfirm.click(8, 8, true);
        PlacementConfirm.click(128, 240, true);
        assertEquals(128, PlacementConfirm.x());
        assertEquals(240, PlacementConfirm.z());
        assertEquals(0, tribes.get());
        confirmAndPlace();
        assertEquals(1, tribes.get());
    }

    @Test
    void 非法落点能预览但不能确定() {
        PlacementConfirm.click(16, 16, false);
        assertTrue(PlacementConfirm.previewing());
        assertFalse(PlacementConfirm.legal());
        confirmAndPlace();
        assertEquals(0, tribes.get());
        assertTrue(PlacementConfirm.previewing(), "非法确定不消耗预览，玩家可以改点别处");
        PlacementConfirm.click(32, 32, true);
        confirmAndPlace();
        assertEquals(1, tribes.get());
    }

    @Test
    void 取消预览什么都不建() {
        PlacementConfirm.click(64, 72, true);
        PlacementConfirm.cancel();
        assertFalse(PlacementConfirm.previewing());
        confirmAndPlace();
        assertEquals(0, tribes.get(), "ESC / 右键短按取消后确定不再有效");
    }

    @Test
    void 离开选点模式清掉预览() {
        PlacementConfirm.click(64, 72, true);
        PlacementConfirm.reset();
        assertFalse(PlacementConfirm.previewing());
        confirmAndPlace();
        assertEquals(0, tribes.get());
    }
}
