package com.yumo233.worldbox.client;

import org.joml.Matrix4f;

/**
 * 透视 ↔ 正交的投影数学（纯 Java + JOML，不引用任何 {@code net.minecraft} 类）。
 *
 * <p>ADR 0011：俯瞰段用正交投影，视野高度由相机离海平面的高度换算
 * （{@code halfHeight = (cameraY - sea) * tan(fovY/2)}），所以飞高 = 视野变大，
 * 在 120 格切换点上的画面尺度和透视完全一致。切换不硬切：透视矩阵与正交矩阵
 * 按 {@link ViewState#progress()} 的 smoothstep 权重逐元素插值。</p>
 *
 * <p>这里只放纯计算，JUnit 直接测；真正接管投影的是
 * {@code com.yumo233.worldbox.mixin.GameRendererMixin}。</p>
 */
public final class ProjectionMorph {

    /** 正交视野高度的下限（格）：贴地时别缩成针眼。 */
    public static final float MIN_HALF_HEIGHT = 8.0f;
    /** 正交视野高度的上限（格）：飞再高也别把整盘缩成一个点。 */
    public static final float MAX_HALF_HEIGHT = 2048.0f;

    /** 强制关正交的系统属性（排障 / 对照截图用，默认关）。 */
    public static final String DISABLE_PROPERTY = "worldbox.view.ortho.off";

    /** 运行时开关（/worldbox view ortho on|off）：null = 跟随系统属性。 */
    private static volatile Boolean runtimeDisabled;

    private ProjectionMorph() {
    }

    /**
     * 构造标准正交投影：半宽 = {@code halfHeight * aspect}，深度仍是标准 OpenGL
     * {@code [-1, 1]}（{@code m23 = 0}、{@code m33 = 1}）。
     *
     * @param halfHeight 视野半高（格）
     * @param aspect     宽 / 高
     * @param near       近裁剪面
     * @param far        远裁剪面
     */
    public static Matrix4f ortho(float halfHeight, float aspect, float near, float far) {
        float halfWidth = halfHeight * aspect;
        return new Matrix4f().ortho(-halfWidth, halfWidth, -halfHeight, halfHeight, near, far);
    }

    /**
     * 透视 → 正交的逐元素线性插值。
     *
     * <p>{@code weight <= 0} 原样复制透视矩阵（逐位等于原版，G60 用）；
     * {@code weight >= 1} 返回纯正交；中间用 {@link Matrix4f#lerp} 逐元素插值。
     * 两端的 {@code m23}（0 / -1）与 {@code m33}（1 / 0）也一起插值，中间仍是合法投影。</p>
     */
    public static Matrix4f blend(Matrix4f perspective, float weight, float halfHeight, float aspect,
                                 float near, float far) {
        if (weight <= 0.0f) {
            return new Matrix4f(perspective);
        }
        Matrix4f ortho = ortho(halfHeight, aspect, near, far);
        if (weight >= 1.0f) {
            return ortho;
        }
        return new Matrix4f(perspective).lerp(ortho, weight);
    }

    /**
     * 相机高度换算正交视野半高：{@code (cameraY - seaLevel) * tan(fovY/2)}，夹在
     * {@code [8, 2048]} 格。这样在 120 格切换点上的画面尺度和透视完全一致。
     */
    public static float viewHalfHeight(double cameraY, int seaLevel, double fovYDegrees) {
        double half = (cameraY - seaLevel) * Math.tan(Math.toRadians(fovYDegrees) * 0.5);
        if (!(half >= MIN_HALF_HEIGHT)) {
            // 包含 NaN：相机没就绪时退回下限，别把 NaN 灌进投影矩阵
            return MIN_HALF_HEIGHT;
        }
        return (float) Math.min(MAX_HALF_HEIGHT, half);
    }

    /**
     * progress → 正交权重：两端是 0 / 1，中间 smoothstep（{@code t*t*(3-2t)}）。
     *
     * <p>只用于视觉平滑，<b>不改变</b> {@link ViewState#progress()}；状态机的判定层
     * （阈值 / 停留 / 渐变时长）一个字都不动。</p>
     */
    public static float orthoWeight(float progress) {
        if (progress <= 0.0f) {
            return 0.0f;
        }
        if (progress >= 1.0f) {
            return 1.0f;
        }
        return progress * progress * (3.0f - 2.0f * progress);
    }

    /** 排障开关：系统属性 {@code worldbox.view.ortho.off=true} 时强制回到纯透视。 */
    public static boolean isOrthoDisabled() {
        Boolean override = runtimeDisabled;
        return override != null ? override : Boolean.getBoolean(DISABLE_PROPERTY);
    }

    /** {@code /worldbox view ortho on|off} 的运行时开关；{@code null} 清掉改跟随系统属性。 */
    public static void setOrthoDisabled(Boolean disabled) {
        runtimeDisabled = disabled;
    }
}
