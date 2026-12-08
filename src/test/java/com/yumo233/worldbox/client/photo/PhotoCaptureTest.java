package com.yumo233.worldbox.client.photo;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

/**
 * 拍照的守门与空截图（工单 item 121 §1.2 / G261）。
 *
 * <p>没有视觉投影文件的模型绝不能收到一次空请求：{@link PhotoCapture#shoot(boolean)}
 * 必须在<b>调用截图源之前</b>就返回 {@link PhotoCapture#NO_VISION}。</p>
 */
class PhotoCaptureTest {

    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G'};

    @Test
    void noVisionModelNeverTouchesTheScreenshotSource() {
        AtomicInteger calls = new AtomicInteger();
        PhotoCapture capture = new PhotoCapture(() -> {
            calls.incrementAndGet();
            return PNG;
        });

        PhotoCapture.Result result = capture.shoot(false);

        assertFalse(result.ok());
        assertEquals(PhotoCapture.NO_VISION, result.problem());
        assertNull(result.png());
        assertEquals(0, capture.calls(), "没有视觉模型时不许截图");
        assertEquals(0, calls.get());
    }

    @Test
    void guardMessageMatchesYumoaiWording() {
        // yumoai 的 guard 文案是「当前模型看不了图（没有视觉投影文件），先在设置里配上再拍」，
        // 这里只钉住前半句，免得 yumoai 改尾巴时假红。
        assertTrue(PhotoCapture.NO_VISION.startsWith("当前模型看不了图（没有视觉投影文件）"));
    }

    @Test
    void capturesPngWhenVisionIsAvailable() {
        PhotoCapture capture = new PhotoCapture(() -> PNG);

        PhotoCapture.Result result = capture.shoot(true);

        assertTrue(result.ok());
        assertNull(result.problem());
        assertArrayEquals(PNG, result.png());
        assertEquals(1, capture.calls());
    }

    @Test
    void emptyShotIsReportedAsProblem() {
        PhotoCapture capture = new PhotoCapture(() -> null);

        PhotoCapture.Result result = capture.shoot(true);

        assertFalse(result.ok());
        assertEquals(PhotoCapture.EMPTY_SHOT, result.problem());
    }

    @Test
    void zeroLengthShotIsReportedAsProblem() {
        PhotoCapture capture = new PhotoCapture(() -> new byte[0]);

        PhotoCapture.Result result = capture.shoot(true);

        assertFalse(result.ok());
        assertEquals(PhotoCapture.EMPTY_SHOT, result.problem());
    }
}
