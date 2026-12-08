package com.yumo233.worldbox.client.photo;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * {@link PhotoShot} 的消息拼装（工单 item 121 §1.2 / G261）。
 *
 * <p>钉住三件事：字段原样进结构化上下文、坐标按视角换写法、回执是那一句人话。</p>
 */
class PhotoShotTest {

    @Test
    void receiptListsDaySpeedViewAndPlaneCoordinate() {
        PhotoShot shot = new PhotoShot(138L, 3, PhotoView.SANDBOX,
                12, 100, 34, true, false, "城「长安」（赤）", "#1「赤」", "无");

        assertEquals("[照片] 已发送（第 138 天 · 3 倍速 · 沙盘视角 · 坐标 12, 34）", shot.receipt());
        assertEquals("第 138 天", shot.dayText());
        assertEquals("3 倍速", shot.speedText());
        assertEquals("坐标 12, 34", shot.coordinateText());
    }

    @Test
    void blockCoordinatesShowThreeNumbers() {
        PhotoShot shot = new PhotoShot(7L, 1, PhotoView.NEAR,
                12, 64, 34, true, true, "无", "无", "城「长安」");

        assertEquals("坐标 12, 64, 34", shot.coordinateText());
        assertTrue(shot.receipt().contains("3D 视角"));
        assertTrue(shot.receipt().contains("坐标 12, 64, 34"));
    }

    @Test
    void missingPointSaysUnknownInsteadOfZero() {
        PhotoShot shot = new PhotoShot(7L, 8, PhotoView.ORTHO,
                0, 0, 0, false, false, null, null, null);

        assertEquals("坐标未知", shot.coordinateText());
        assertFalse(shot.receipt().contains("坐标 0, 0"));
        // 空白的人话字段归一成「无」，不让模型看到 null
        assertEquals("无", shot.selected());
        assertEquals("无", shot.polity());
        assertEquals("无", shot.hit());
    }

    @Test
    void pausedSpeedReadsAsPaused() {
        PhotoShot shot = new PhotoShot(1L, 0, PhotoView.SANDBOX,
                1, 100, 2, true, false, "无", "无", "无");

        assertEquals("已暂停", shot.speedText());
        assertTrue(shot.receipt().contains("已暂停"));
    }

    @Test
    void extraContextCarriesEveryFieldForTheModel() {
        PhotoShot shot = new PhotoShot(138L, 3, PhotoView.SANDBOX,
                12, 100, 34, true, false, "城「长安」（赤）", "#1「赤」", "军队#4（赤）");

        String context = shot.extraContext();
        assertTrue(context.contains("第 138 天"), context);
        assertTrue(context.contains("3 倍速"), context);
        assertTrue(context.contains("沙盘视角"), context);
        assertTrue(context.contains("沙盘平面格 (12, 34)"), context);
        assertTrue(context.contains("地表 y=100"), context);
        assertTrue(context.contains("城「长安」（赤）"), context);
        assertTrue(context.contains("军队#4（赤）"), context);
        assertTrue(context.contains("#1「赤」"), context);
        assertTrue(context.contains("回答可以引用"), context);
    }

    @Test
    void extraContextSaysNoGroundWhenRayMissed() {
        PhotoShot shot = new PhotoShot(1L, 1, PhotoView.NEAR,
                0, 0, 0, false, false, "无", "无", "无");

        String context = shot.extraContext();
        assertTrue(context.contains("没打到地面"), context);
        assertFalse(context.contains("方块坐标"), context);
    }

    @Test
    void extraContextUsesBlockCoordinatesInNearView() {
        PhotoShot shot = new PhotoShot(1L, 2, PhotoView.NEAR,
                12, 64, 34, true, true, "无", "无", "无");

        assertTrue(shot.extraContext().contains("方块坐标 (12, 64, 34)"));
    }

    @Test
    void nullViewFallsBackToSandbox() {
        PhotoShot shot = new PhotoShot(1L, 1, null, 0, 0, 0, false, false, "无", "无", "无");
        assertEquals(PhotoView.SANDBOX, shot.view());
    }

    @Test
    void modelContextIsReceiptPlusDetails() {
        PhotoShot shot = new PhotoShot(138L, 3, PhotoView.SANDBOX,
                12, 100, 34, true, false, "城「长安」（赤）", "#1「赤」", "无");

        // 回执（天数/速度/视角/坐标）只走后台上下文，聊天栏里看不到它。
        assertEquals(shot.receipt() + "\n" + shot.extraContext(), shot.modelContext());
        assertTrue(shot.modelContext().startsWith("[照片] 已发送（第 138 天"));
        assertTrue(shot.modelContext().contains("照片附带的世界信息："));
    }
}
