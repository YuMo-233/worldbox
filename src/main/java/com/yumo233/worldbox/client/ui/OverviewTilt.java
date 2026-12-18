package com.yumo233.worldbox.client.ui;

/**
 * 俯瞰相机视角倾角的纯数学（Item 423）。
 *
 * <p>俯瞰相机本来钉死在（锁 yaw, pitch 90°, roll 0）。倾角就是在这之上叠加的视角旋转：</p>
 * <ul>
 *   <li>{@code tiltPitch}：抬头角度（度）。正 = 抬头，从正俯往下减：{@code pitch = lockedPitch - tiltPitch}。</li>
 *   <li>{@code tiltYaw}：左右偏移（度）。正 = 从正上方看顺时针（往右），负 = 往左：
 *       {@code yaw = lockedYaw + tiltYaw}。</li>
 * </ul>
 *
 * <p>两者独立，倾角 0 时逐位回到原值。只改视角（view matrix），不改投影矩阵——仍然是正交、
 * 宽高比不变（投影正交性由 {@code ProjectionMorph.ortho} 决定，旋视角不动它）。</p>

 * <p>倾角不只是改相机朝向，它改变世界锁死画布把屏幕像素映回水平面的角度：正俯时「屏幕上」
 * 沿世界北 / 南的像素间隔对应等量的世界格；抬头后，同一份正交视野投影到海平面（或海面）上会被
 * 拉伸 1/sin(pitch) 倍，并且相机正下方那条射线不再落在相机坐标，而是沿偏航方向多出
 * (相机高度 − 参考平面高度) × cot(pitch) 格。这两个量在 Java 侧算出来再传给着色器，
 * 中远 / 最远段的世界锁死画布才不会被倾着的相机拉偏（Item 437）。</p>
*/
public final class OverviewTilt {

    /** 正俯（未叠加倾角）的相机 pitch。 */
    private static final float LOCKED_PITCH = 90.0F;

    private OverviewTilt() {
    }

    /** 叠加抬头角后的相机 pitch：正俯 90° 往下减；倾角 0 时原样返回（逐位一致）。 */
    public static float pitch(float lockedPitch, float tiltPitchDegrees) {
        if (tiltPitchDegrees == 0.0F) {
            return lockedPitch;
        }
        return lockedPitch - tiltPitchDegrees;
    }

    /** 叠加左右偏移后的相机 yaw；倾角 0 时原样返回（逐位一致）。 */
    public static float yaw(float lockedYaw, float tiltYawDegrees) {
        if (tiltYawDegrees == 0.0F) {
            return lockedYaw;
        }
        return lockedYaw + tiltYawDegrees;
    }

    /**
     * 世界锁死画布：屏幕「竖直」方向在世界平面上对应的缩放。
     *
     * <p>正俯（pitch = 90°）时它恒为 1；抬头后正交视野被投影到参考平面上，纵向放大
     * 1 / sin(pitch) 倍。倾角 0 时逐位回到 1，中远 / 最远段画布与改动前一致。</p>
     */
    public static float lockedUpScale(float cameraPitchDegrees) {
        if (Math.abs(cameraPitchDegrees - LOCKED_PITCH) < 1.0E-4F) {
            return 1.0F;
        }
        double radians = Math.toRadians(cameraPitchDegrees);
        double sine = Math.sin(radians);
        if (sine < 1.0E-6) {
            return 1.0F;
        }
        return (float) (1.0 / sine);
    }

    /**
     * 世界锁死画布：相机正下方射线落在参考平面上、沿屏幕「上」方向的世界平移（格）。
     *
     * <p>正俯（pitch = 90°）时恒为 0；抬头后相机朝下看的射线不再落在正下方，而是沿偏航方向
     * 多出 (cameraY − planeY) × cot(pitch) 格。倾角 0 时逐位回到 0。</p>
     */
    public static float lockedUpShift(float cameraPitchDegrees, float cameraY, float planeY) {
        if (Math.abs(cameraPitchDegrees - LOCKED_PITCH) < 1.0E-4F) {
            return 0.0F;
        }
        double radians = Math.toRadians(cameraPitchDegrees);
        double sine = Math.sin(radians);
        if (sine < 1.0E-6) {
            return 0.0F;
        }
        return (float) ((cameraY - planeY) * Math.cos(radians) / sine);
    }
}
