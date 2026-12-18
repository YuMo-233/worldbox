package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.yumo233.worldbox.client.ProjectionMorph;

import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;

/**
 * Item 423：俯瞰相机视角倾角 —— 倾角 0 逐位回到正俯、默认 15 / -10 符合需求、倾角只改视角不动投影正交性。
 */
class OverviewTiltTest {

    private static final float LOCKED_PITCH = 90.0F;
    private static final float LOCKED_YAW = 180.0F;
    private static final float HALF_HEIGHT = 100.0F;
    private static final float ASPECT = 16.0f / 9.0f;

    /** 和 MC Camera.rotation() 同式：rotationYXZ(π - yaw, -pitch, 0) 展开成矩阵（只有旋转）。 */
    private static Matrix4f viewRotation(float yawDegrees, float pitchDegrees) {
        float yaw = (float) Math.toRadians(yawDegrees);
        float pitch = (float) Math.toRadians(pitchDegrees);
        return new Matrix4f().rotateY((float) Math.PI - yaw).rotateX(-pitch);
    }

    /** 倾角 0：pitch/yaw 逐位等于锁定值，和改动前一模一样。 */
    @Test
    void zeroTiltIsBitIdenticalToLockedAngles() {
        assertEquals(Float.floatToIntBits(LOCKED_PITCH),
                Float.floatToIntBits(OverviewTilt.pitch(LOCKED_PITCH, 0.0F)));
        assertEquals(Float.floatToIntBits(LOCKED_YAW),
                Float.floatToIntBits(OverviewTilt.yaw(LOCKED_YAW, 0.0F)));
    }

    /** 默认配置：抬头 15° = pitch 90-15=75；偏航 -10° = 从正上方往左 10°。 */
    @Test
    void defaultTiltRaisesPitchBy15AndTurnsLeftBy10() {
        assertEquals(75.0F, OverviewTilt.pitch(LOCKED_PITCH, 15.0F), 1.0E-5F);
        assertEquals(170.0F, OverviewTilt.yaw(LOCKED_YAW, -10.0F), 1.0E-5F);
    }

    /**
     * 投影矩阵正交：倾角是纯旋转，乘上它之后第 4 行仍是 (0,0,0,1)——没有透视除法。
     * 这直接钉死「改 view matrix 而不是改透视投影」，正交性不会被倾角破坏。
     */
    @Test
    void tiltIsAPureRotationAndKeepsProjectionOrthographic() {
        Matrix4f projection = ProjectionMorph.ortho(HALF_HEIGHT, ASPECT, 0.05f, 4096.0f);
        // 投影矩阵本身是正交的：w 行 = (0,0,0,1)，没有 -1
        assertEquals(0.0f, projection.m23(), 1.0E-6f, "正交投影的 w 行没有 -1");
        assertEquals(0.0f, projection.m03(), 1.0E-6f, "正交投影第 4 行第 1 列为 0");
        assertEquals(0.0f, projection.m13(), 1.0E-6f, "正交投影第 4 行第 2 列为 0");
        assertEquals(1.0f, projection.m33(), 1.0E-6f, "正交投影 w = 1");

        float[][] tilts = {{0.0F, 0.0F}, {15.0F, -10.0F}, {60.0F, -180.0F}};
        for (float[] t : tilts) {
            float pitch = OverviewTilt.pitch(LOCKED_PITCH, t[0]);
            float yaw = OverviewTilt.yaw(LOCKED_YAW, t[1]);
            Matrix4f view = viewRotation(yaw, pitch);
            // 倾角后视图矩阵仍是纯旋转：行列式 = 1，不缩放不剪影
            assertEquals(1.0F, view.determinant(), 1.0E-4F,
                    "倾角后视图矩阵仍是纯旋转（行列式 1）：tilt=" + java.util.Arrays.toString(t));
            // 正交投影 × 旋转视图：第 4 行仍 (0,0,0,1)，w 恒 = 1，投影仍是正交的
            Matrix4f pv = new Matrix4f(projection).mul(view);
            assertEquals(0.0F, pv.m03(), 1.0E-5f,
                    "倾角后第 4 行第 1 列仍为 0：tilt=" + java.util.Arrays.toString(t));
            assertEquals(0.0F, pv.m13(), 1.0E-5f,
                    "倾角后第 4 行第 2 列仍为 0：tilt=" + java.util.Arrays.toString(t));
            assertEquals(0.0F, pv.m23(), 1.0E-5f,
                    "倾角后第 4 行第 3 列仍为 0（w 不依赖 z）：tilt=" + java.util.Arrays.toString(t));
            assertEquals(1.0F, pv.m33(), 1.0E-5f,
                    "倾角后 w 恒为 1：tilt=" + java.util.Arrays.toString(t));
        }
    }

    /** 世界锁死画布：正俯（pitch=90°）时 scale=1、shift=0 逐位等于改动前；倾角下按 1/sin 与 cot 推导。 */
    @Test
    void worldLockedTiltScaleAndShiftMatchProjection() {
        // 倾角 0：逐位回到原公式
        assertEquals(Float.floatToIntBits(1.0F),
                Float.floatToIntBits(OverviewTilt.lockedUpScale(LOCKED_PITCH)));
        assertEquals(Float.floatToIntBits(0.0F),
                Float.floatToIntBits(OverviewTilt.lockedUpShift(LOCKED_PITCH, 450.0F, 65.5F)));

        float defaultPitch = 75.0F;
        double radians = Math.toRadians(defaultPitch);
        float expectedScale = (float) (1.0 / Math.sin(radians));
        float expectedShift = (float) ((450.0 - 65.5) * Math.cos(radians) / Math.sin(radians));
        assertEquals(expectedScale, OverviewTilt.lockedUpScale(defaultPitch), 1.0E-6F,
                "屏幕纵向在世界平面上拉伸 1/sin(pitch)");
        assertEquals(expectedShift, OverviewTilt.lockedUpShift(defaultPitch, 450.0F, 65.5F), 1.0E-4F,
                "屏幕中心沿偏航方向平移 (camY-planeY)*cot(pitch)");
    }
}
