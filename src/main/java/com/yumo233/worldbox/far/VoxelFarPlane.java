package com.yumo233.worldbox.far;

/**
 * 远景的远裁剪面与关雾常数（§2.1 / §2.2）。
 *
 * <p>原版 {@code GameRenderer.getDepthFar() = 视距区块数 × 16 × 4}：视距 8 只有 512 格、
 * 视距 12 只有 768 格，而 1024 沙盘的对角线有 1448 格——直接用原版投影，远景会被整块裁掉。
 * 所以画远景时必须自己换一个远裁剪面：{@code max(2048, size*1.6 + 512)}。</p>
 *
 * <p>这里只放纯计算，方便单测（客户端类 {@code FarTerrainClient} 带 Minecraft 静态初始化，
 * 进不了 JUnit）。</p>
 */
public final class VoxelFarPlane {
    /** 远裁剪面的绝对下限（格）：不管视距设成几，远景都要画到这么远。 */
    public static final float MIN_FAR_PLANE = 2048.0f;
    /** 画远景期间把雾推到这么远（等同关雾，G32 断言的就是这个值）。 */
    public static final float FOG_OFF = 1.0E7F;
    /** 近裁剪面：和原版手部渲染一个量级，太大会把脚下的远景切掉。 */
    public static final float NEAR_PLANE = 0.05f;

    private VoxelFarPlane() {
    }

    /**
     * 远景的远裁剪面：棋盘越大画得越远，最大的一张 2048 盘要 3788 格。
     *
     * @param boardSize 沙盘边长（格）
     */
    public static float farPlane(int boardSize) {
        return Math.max(MIN_FAR_PLANE, boardSize * 1.6f + 512.0f);
    }

    /**
     * 从投影矩阵的 {@code m11} 反解出竖直视场角（弧度）。
     *
     * <p>{@code GameRenderer.getFov} 是私有的，而 {@code m11 = 1 / tan(fovY/2)}，
     * 所以 {@code fovY = 2*atan(1/m11)}。m11 不合法时退回 70°。</p>
     */
    public static float fovYFromM11(float m11) {
        if (!(m11 > 1.0e-6f)) {
            return (float) Math.toRadians(70.0);
        }
        return (float) (2.0 * Math.atan(1.0 / m11));
    }
}
