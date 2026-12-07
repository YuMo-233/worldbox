package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Item 114 §5 第 3 条：进俯瞰段再回近景段，玩家的 pitch / yaw 必须和进入前一模一样。
 *
 * <p>实机出过的 bug：{@code OverviewCameraLock} 与视角控制器同帧各写一次
 * {@code xRot = 90°}，前者先跑，于是「进俯瞰前存档」拿到的是被污染过的 90°，
 * 回近景段一落地就低头看自己的脚。所以除了「存了能原样还回来」，还要钉住
 * 「重复 {@link OverviewOrientation#enter} 不覆盖存档」这一条 —— 那正是当时的失效形态。</p>
 */
class OverviewOrientationTest {

    private static final float YAW = 45.0F;
    private static final float PITCH_BEFORE = 12.5F;
    private static final float LOCKED_PITCH = 90.0F;

    @Test
    void 进俯瞰再回近景pitch与进入前同值() {
        OverviewOrientation orientation = new OverviewOrientation();
        orientation.enter(YAW, PITCH_BEFORE);

        // 俯瞰段：控制器每帧把 xRot 钉成 90°，存档不受影响
        orientation.enter(YAW, LOCKED_PITCH);

        OverviewOrientation.Saved restored = orientation.exit();
        assertNotNull(restored, "回近景段必须拿到存档");
        assertEquals(PITCH_BEFORE, restored.pitch(), 0.0F, "pitch 必须与进入俯瞰前同值，不能是 90");
        assertEquals(YAW, restored.yaw(), 0.0F, "yaw 也照原样还回去");
    }

    @Test
    void 重复enter不覆盖存档() {
        OverviewOrientation orientation = new OverviewOrientation();
        orientation.enter(YAW, PITCH_BEFORE);
        // 不管谁在这中间把 getXRot() 写成 90°，第二次 enter 都不能改存档
        for (int i = 0; i < 5; i++) {
            orientation.enter(YAW, LOCKED_PITCH);
        }
        OverviewOrientation.Saved restored = orientation.exit();
        assertNotNull(restored);
        assertEquals(PITCH_BEFORE, restored.pitch(), 0.0F);
    }

    @Test
    void enter返回锁住的yaw且重复调用不变() {
        OverviewOrientation orientation = new OverviewOrientation();
        assertEquals(YAW, orientation.enter(YAW, PITCH_BEFORE), 0.0F);
        // 俯瞰段里玩家 yaw 就算被别的东西改了，锁的还是第一次进去那个
        assertEquals(YAW, orientation.enter(-120.0F, LOCKED_PITCH), 0.0F);
        assertEquals(YAW, orientation.lockedYaw().floatValue(), 0.0F);
    }

    @Test
    void 没锁过时exit返回null且不动玩家() {
        OverviewOrientation orientation = new OverviewOrientation();
        assertFalse(orientation.isLocked());
        assertNull(orientation.exit(), "没进过俯瞰段就没有朝向要还");
        assertNull(orientation.saved());
    }

    @Test
    void exit之后状态清干净再exit就没有存档了() {
        OverviewOrientation orientation = new OverviewOrientation();
        orientation.enter(YAW, PITCH_BEFORE);
        assertTrue(orientation.isLocked());

        assertNotNull(orientation.exit());
        assertFalse(orientation.isLocked(), "回近景段之后不再钉朝向");
        assertNull(orientation.exit(), "同一段只还一次，别每帧都往玩家身上写角度");
    }

    @Test
    void 离开沙盘用clear不交还() {
        OverviewOrientation orientation = new OverviewOrientation();
        orientation.enter(YAW, PITCH_BEFORE);
        orientation.clear();
        assertFalse(orientation.isLocked());
        assertNull(orientation.exit());
        assertNull(orientation.saved());
    }
}
