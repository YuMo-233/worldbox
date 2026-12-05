package com.yumo233.worldbox.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;

/**
 * G60：透视 ↔ 正交纯数学。两端钉死（weight=0 逐位等于原透视、weight=1 是标准正交），
 * 中间只要求无 NaN 且每个元素都夹在两端之间。
 */
class ProjectionMorphTest {

    private static final float HALF_HEIGHT = 100.0f;
    private static final float ASPECT = 16.0f / 9.0f;
    private static final float NEAR = 0.05f;
    private static final float FAR = 4096.0f;

    private static Matrix4f perspective() {
        return new Matrix4f().perspective((float) Math.toRadians(70.0), ASPECT, NEAR, FAR);
    }

    private static float[] elements(Matrix4f matrix) {
        return new float[]{
                matrix.m00(), matrix.m01(), matrix.m02(), matrix.m03(),
                matrix.m10(), matrix.m11(), matrix.m12(), matrix.m13(),
                matrix.m20(), matrix.m21(), matrix.m22(), matrix.m23(),
                matrix.m30(), matrix.m31(), matrix.m32(), matrix.m33()};
    }

    /** weight=0：逐位等于原透视矩阵，不能因为「乘了个 1」就漂。 */
    @Test
    void zeroWeightIsBitIdenticalToThePerspectiveMatrix() {
        Matrix4f original = perspective();
        Matrix4f blended = ProjectionMorph.blend(original, 0.0f, HALF_HEIGHT, ASPECT, NEAR, FAR);
        float[] a = elements(original);
        float[] b = elements(blended);
        for (int i = 0; i < a.length; i++) {
            assertEquals(Float.floatToIntBits(a[i]), Float.floatToIntBits(b[i]),
                    "第 " + i + " 个元素必须逐位相同");
        }
        assertTrue(original.equals(blended), "整体也必须 equals");
    }

    /** weight=1：纯正交，m23=0、m33=1、m00=1/(halfHeight*aspect)、m11=1/halfHeight。 */
    @Test
    void fullWeightIsStandardOrthographic() {
        Matrix4f ortho = ProjectionMorph.blend(perspective(), 1.0f, HALF_HEIGHT, ASPECT, NEAR, FAR);
        assertEquals(0.0f, ortho.m23(), 1.0e-7f, "正交的 w 行没有 -1");
        assertEquals(1.0f, ortho.m33(), 1.0e-7f, "正交 w=1");
        assertEquals(1.0f / (HALF_HEIGHT * ASPECT), ortho.m00(), 1.0e-6f, "m00 = 1/halfWidth");
        assertEquals(1.0f / HALF_HEIGHT, ortho.m11(), 1.0e-6f, "m11 = 1/halfHeight");
        // 同一份构造函数出来的矩阵也必须一样
        assertTrue(ProjectionMorph.ortho(HALF_HEIGHT, ASPECT, NEAR, FAR).equals(ortho));
    }

    /** weight=0.5：无 NaN，16 个元素都夹在透视与正交之间。 */
    @Test
    void halfWeightStaysInsideBothEnds() {
        Matrix4f perspective = perspective();
        Matrix4f ortho = ProjectionMorph.ortho(HALF_HEIGHT, ASPECT, NEAR, FAR);
        Matrix4f middle = ProjectionMorph.blend(perspective, 0.5f, HALF_HEIGHT, ASPECT, NEAR, FAR);
        float[] p = elements(perspective);
        float[] o = elements(ortho);
        float[] m = elements(middle);
        for (int i = 0; i < m.length; i++) {
            assertFalse(Float.isNaN(m[i]), "第 " + i + " 个元素 NaN 了");
            float low = Math.min(p[i], o[i]);
            float high = Math.max(p[i], o[i]);
            assertTrue(m[i] >= low - 1.0e-6f && m[i] <= high + 1.0e-6f,
                    "第 " + i + " 个元素 " + m[i] + " 不在 [" + low + ", " + high + "]");
        }
        // m23 和 m33 必须真的在动，否则就只是透视矩阵缩了点
        assertEquals(-0.5f, middle.m23(), 1.0e-6f);
        assertEquals(0.5f, middle.m33(), 1.0e-6f);
    }

    /** 视野半高：120 格切换点上和透视同一尺度，并且会被上下限夹住。 */
    @Test
    void viewHalfHeightMatchesPerspectiveAtTheSwitchPoint() {
        double sea = 66.0;
        double fov = 70.0;
        double expected = (120.0 - sea) * Math.tan(Math.toRadians(fov) * 0.5);
        assertEquals((float) expected, ProjectionMorph.viewHalfHeight(120.0, (int) sea, fov), 1.0e-5f);

        assertEquals(ProjectionMorph.MIN_HALF_HEIGHT,
                ProjectionMorph.viewHalfHeight(66.0, 66, fov), 1.0e-6f, "贴地走下限");
        assertEquals(ProjectionMorph.MIN_HALF_HEIGHT,
                ProjectionMorph.viewHalfHeight(Double.NaN, 66, fov), 1.0e-6f, "NaN 也不能灌进矩阵");
        assertEquals(ProjectionMorph.MAX_HALF_HEIGHT,
                ProjectionMorph.viewHalfHeight(100000.0, 66, fov), 1.0e-6f, "飞太高走上限");
    }

    /** smoothstep：0→0、1→1、0.5→0.5，中间单调。 */
    @Test
    void orthoWeightIsSmoothstepAndMonotonic() {
        assertEquals(0.0f, ProjectionMorph.orthoWeight(0.0f), 1.0e-7f);
        assertEquals(1.0f, ProjectionMorph.orthoWeight(1.0f), 1.0e-7f);
        assertEquals(0.5f, ProjectionMorph.orthoWeight(0.5f), 1.0e-6f);
        assertEquals(0.0f, ProjectionMorph.orthoWeight(-3.0f), 1.0e-7f, "负进度也当 0");
        assertEquals(1.0f, ProjectionMorph.orthoWeight(9.0f), 1.0e-7f, "超出也当 1");

        float previous = -1.0f;
        for (int i = 0; i <= 100; i++) {
            float w = ProjectionMorph.orthoWeight(i / 100.0f);
            assertTrue(w >= previous, "progress=" + i + " 处权重倒退了");
            previous = w;
        }
    }
}