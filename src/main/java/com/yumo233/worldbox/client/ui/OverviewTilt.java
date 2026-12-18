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
 */
public final class OverviewTilt {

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
}
