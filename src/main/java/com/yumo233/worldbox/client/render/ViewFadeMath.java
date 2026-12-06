package com.yumo233.worldbox.client.render;

/**
 * 中心渐变过渡的纯数学（ADR 0017）：进度、圆形遮罩半径、遮罩内外判定。
 *
 * <p>不 import 任何 Minecraft 类，单测直接 new 着算。着色器 {@code worldbox:view_fade}
 * 里同一套公式照着写（{@code radius = progress * length(aspect,1)}，遮罩内 discard），
 * 两边口径不许分叉——改了这里必须同步改 fsh。</p>
 *
 * <p>坐标口径：以屏幕中心为原点的「半高为 1」空间，x 方向按宽高比拉伸，
 * 所以屏幕四角的距离恒为 {@code length(aspect, 1)}（半个对角线）。</p>
 */
public final class ViewFadeMath {

    /** 遮罩边缘的软过渡宽度（占半对角线比例）。纯视觉，别调太大，否则中心会糊。 */
    public static final float FEATHER_FRACTION = 0.03f;

    private ViewFadeMath() {
    }

    /**
     * 过渡进度：0 = 刚开始（旧画面还在），1 = 结束（新画面铺满）。
     *
     * <p>时间用毫秒绝对时间，{@code duration <= 0} 视为「瞬间完成」（返回 1），
     * {@code now} 早于 {@code startMillis} 时返回 0，两头都钳死，
     * 免得时钟往回跳一下就把遮罩推过全程。</p>
     */
    public static float progress(long nowMillis, long startMillis, long durationMillis) {
        if (durationMillis <= 0L) {
            return 1.0f;
        }
        long elapsed = nowMillis - startMillis;
        if (elapsed <= 0L) {
            return 0.0f;
        }
        if (elapsed >= durationMillis) {
            return 1.0f;
        }
        return (float) elapsed / (float) durationMillis;
    }

    /** 宽高比（宽 / 高）；非法值一律当 1（正方形），绝不让 NaN 进着色器。 */
    public static float aspect(int width, int height) {
        if (width <= 0 || height <= 0) {
            return 1.0f;
        }
        return (float) width / (float) height;
    }

    /** 半对角线长度：遮罩半径涨到这里就等于盖满整个屏幕。 */
    public static float radiusCeiling(float aspect) {
        float a = aspect > 0.0f && Float.isFinite(aspect) ? aspect : 1.0f;
        return (float) Math.sqrt((double) a * (double) a + 1.0);
    }

    /** 当前帧的遮罩半径（progress 0 → 0，progress 1 → 半对角线）。 */
    public static float radius(float progress, float aspect) {
        float p = clamp01(progress);
        return p * radiusCeiling(aspect);
    }

    /**
     * 该像素是不是在遮罩里面（里面露新画面，不画旧帧）。
     *
     * @param x       归一化横坐标（屏幕中心 0，左右 ±aspect）
     * @param y       归一化纵坐标（屏幕中心 0，上下 ±1）
     */
    public static boolean insideMask(float x, float y, float progress, float aspect) {
        double distance = Math.sqrt((double) x * (double) x + (double) y * (double) y);
        return distance <= (double) radius(progress, aspect);
    }

    /** 旧帧这一点的 alpha（含边缘羽化）：遮罩内 0、遮罩外按进度整体淡出。 */
    public static float oldFrameAlpha(float x, float y, float progress, float aspect) {
        float p = clamp01(progress);
        float ceiling = radiusCeiling(aspect);
        double distance = Math.sqrt((double) x * (double) x + (double) y * (double) y);
        float r = p * ceiling;
        float feather = ceiling * FEATHER_FRACTION;
        float edge;
        if (feather <= 0.0f) {
            edge = distance > (double) r ? 1.0f : 0.0f;
        } else {
            float t = (float) ((distance - (double) r) / (double) feather);
            edge = clamp01(t);
        }
        return (1.0f - p) * edge;
    }

    private static float clamp01(float value) {
        if (!(value > 0.0f)) {
            return 0.0f;
        }
        return value >= 1.0f ? 1.0f : value;
    }
}
