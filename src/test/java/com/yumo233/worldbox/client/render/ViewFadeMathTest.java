package com.yumo233.worldbox.client.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * G115：中心渐变过渡的数学（ADR 0017）。
 *
 * <p>这里只测纯函数，不碰 GL：着色器 {@code worldbox:view_fade} 照着同一套公式写，
 * 所以「进度怎么涨、半径涨到哪、哪个像素算遮罩里」三条规则在这里钉死，实机只验观感。</p>
 */
class ViewFadeMathTest {

    /** 常见 16:9。 */
    private static final float ASPECT = 16.0f / 9.0f;

    /** 进度两头钳死：开始前是 0、到点就是 1，时钟往回跳也不会倒着退。 */
    @Test
    void progressClampsAtBothEnds() {
        assertEquals(0.0f, ViewFadeMath.progress(1_000L, 1_000L, 600L), 1e-6f);
        assertEquals(0.0f, ViewFadeMath.progress(900L, 1_000L, 600L), 1e-6f);
        assertEquals(0.5f, ViewFadeMath.progress(1_300L, 1_000L, 600L), 1e-6f);
        assertEquals(1.0f, ViewFadeMath.progress(1_600L, 1_000L, 600L), 1e-6f);
        assertEquals(1.0f, ViewFadeMath.progress(9_999L, 1_000L, 600L), 1e-6f);
    }

    /** 时长给 0（配置坏了/贴图没抓到）就当瞬间完成，绝不停在中间态。 */
    @Test
    void zeroDurationFinishesImmediately() {
        assertEquals(1.0f, ViewFadeMath.progress(1_000L, 1_000L, 0L), 1e-6f);
        assertEquals(1.0f, ViewFadeMath.progress(1_000L, 1_000L, -5L), 1e-6f);
    }

    /** 半径从 0 涨到半对角线：进度 1 时四角也在圈里，旧画面一点也不剩。 */
    @Test
    void radiusGrowsFromZeroToHalfDiagonal() {
        float ceiling = ViewFadeMath.radiusCeiling(ASPECT);
        assertEquals(Math.sqrt((double) ASPECT * ASPECT + 1.0), (double) ceiling, 1e-4);
        assertEquals(0.0f, ViewFadeMath.radius(0.0f, ASPECT), 1e-6f);
        assertEquals(0.5f * ceiling, ViewFadeMath.radius(0.5f, ASPECT), 1e-4);
        assertEquals(ceiling, ViewFadeMath.radius(1.0f, ASPECT), 1e-4);
        // 越往后越大，中途不会缩
        float previous = -1.0f;
        for (int i = 0; i <= 20; i++) {
            float radius = ViewFadeMath.radius(i / 20.0f, ASPECT);
            assertTrue(radius >= previous, "半径必须单调不降");
            previous = radius;
        }
    }

    /** 遮罩先露中心：进度 0.5 时中心已经在新画面里，四角还是旧画面。 */
    @Test
    void centerOpensBeforeCorners() {
        assertTrue(ViewFadeMath.insideMask(0.0f, 0.0f, 0.5f, ASPECT));
        assertFalse(ViewFadeMath.insideMask(ASPECT, 1.0f, 0.5f, ASPECT));
        assertFalse(ViewFadeMath.insideMask(-ASPECT, -1.0f, 0.5f, ASPECT));
        // 进度 0：连中心都没露（整屏旧画面）
        assertTrue(ViewFadeMath.insideMask(0.0f, 0.0f, 0.0f, ASPECT));
        // 进度 1：四角也进圈，旧画面全没
        assertTrue(ViewFadeMath.insideMask(ASPECT, 1.0f, 1.0f, ASPECT));
    }

    /** 旧帧的 alpha：遮罩内 0，遮罩外随进度整体淡出，走到 1 全归零。 */
    @Test
    void oldFrameAlphaFadesWithProgress() {
        assertEquals(0.0f, ViewFadeMath.oldFrameAlpha(0.0f, 0.0f, 0.5f, ASPECT), 1e-6f);
        assertEquals(1.0f, ViewFadeMath.oldFrameAlpha(ASPECT, 1.0f, 0.0f, ASPECT), 1e-6f);
        assertEquals(0.1f, ViewFadeMath.oldFrameAlpha(ASPECT, 1.0f, 0.9f, ASPECT), 0.02f);
        assertEquals(0.0f, ViewFadeMath.oldFrameAlpha(ASPECT, 1.0f, 1.0f, ASPECT), 1e-6f);
        // 越往后四角越淡
        float earlier = ViewFadeMath.oldFrameAlpha(ASPECT, 1.0f, 0.2f, ASPECT);
        float later = ViewFadeMath.oldFrameAlpha(ASPECT, 1.0f, 0.7f, ASPECT);
        assertTrue(later < earlier, "进度越大四角越淡");
    }

    /** 宽高比非法（窗口还没建好 / 尺寸为 0）一律当正方形，别让 NaN 进着色器。 */
    @Test
    void degenerateAspectFallsBackToSquare() {
        assertEquals(1.0f, ViewFadeMath.aspect(0, 0), 1e-6f);
        assertEquals(1.0f, ViewFadeMath.aspect(-5, 10), 1e-6f);
        assertEquals(1.0f, ViewFadeMath.aspect(10, 0), 1e-6f);
        assertEquals(2.0f, ViewFadeMath.aspect(1920, 960), 1e-6f);
        float ceiling = ViewFadeMath.radiusCeiling(Float.NaN);
        assertTrue(Float.isFinite(ceiling) && ceiling > 0.0f, "半径上限必须是有限正数");
        // NaN 进度当 0 处理
        assertEquals(0.0f, ViewFadeMath.radius(Float.NaN, ASPECT), 1e-6f);
    }
}