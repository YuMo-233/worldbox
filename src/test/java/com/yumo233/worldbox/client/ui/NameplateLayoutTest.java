package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/** {@link NameplateLayout} 的纯数学部分：模式滞回、牌面尺寸、120 块取舍。 */
class NameplateLayoutTest {

    @Test
    void modeNeedsHysteresis() {
        // 78° 以上进正交，68° 以下才退回来；中间那段保持不动
        assertEquals(NameplateLayout.Mode.ORTHO,
                NameplateLayout.nextMode(NameplateLayout.Mode.PERSPECTIVE, 80.0));
        assertEquals(NameplateLayout.Mode.PERSPECTIVE,
                NameplateLayout.nextMode(NameplateLayout.Mode.PERSPECTIVE, 77.0));
        assertEquals(NameplateLayout.Mode.ORTHO,
                NameplateLayout.nextMode(NameplateLayout.Mode.ORTHO, 77.0));
        assertEquals(NameplateLayout.Mode.PERSPECTIVE,
                NameplateLayout.nextMode(NameplateLayout.Mode.ORTHO, 60.0));
        assertEquals(NameplateLayout.Mode.ORTHO,
                NameplateLayout.nextMode(NameplateLayout.Mode.ORTHO, 89.0));
    }

    /** 打底：1080p 高、FOV 70（tan35°≈0.7）时 1 个牌面像素 ≈ 1.25 个屏幕像素。 */
    private static final double BASE = NameplateLayout.baseWorldPerPixel(0.7, 1080);

    @Test
    void perspectiveGrowsWithDistanceUntilCapped() {
        double near = NameplateLayout.worldPerPixel(16.0, NameplateLayout.Mode.PERSPECTIVE, BASE);
        double far = NameplateLayout.worldPerPixel(64.0, NameplateLayout.Mode.PERSPECTIVE, BASE);
        double veryFar = NameplateLayout.worldPerPixel(4000.0, NameplateLayout.Mode.PERSPECTIVE, BASE);
        assertTrue(far > near, "远处每像素的世界尺寸要更大，牌子才不会缩成点");
        assertEquals(BASE * NameplateLayout.PERSPECTIVE_MAX_FACTOR, veryFar, 1.0E-9, "透视段衰减要封顶");
        assertEquals(BASE / NameplateLayout.REFERENCE_DISTANCE,
                NameplateLayout.worldPerPixel(0.0, NameplateLayout.Mode.PERSPECTIVE, BASE), 1.0E-9,
                "再近也要有个下限，不然牌面挤成一条线");
    }

    @Test
    void orthoKeepsScreenShareConstant() {
        double near = NameplateLayout.worldPerPixel(50.0, NameplateLayout.Mode.ORTHO, BASE);
        double far = NameplateLayout.worldPerPixel(500.0, NameplateLayout.Mode.ORTHO, BASE);
        assertEquals(10.0, far / near, 1.0E-9, "正交段每像素世界尺寸正比于距离 = 屏幕占比恒定");
        // 屏幕像素/格 ∝ wpp / 距离，所以 wpp/距离 才是不变量
        assertEquals(near / 50.0, far / 500.0, 1.0E-9, "屏幕占比不变：wpp/距离 恒定");
    }

    @Test
    void baseWorldPerPixelFollowsResolutionAndFov() {
        double low = NameplateLayout.baseWorldPerPixel(0.7, 720);
        double high = NameplateLayout.baseWorldPerPixel(0.7, 1440);
        assertTrue(high < low, "分辨率越高牌面像素越小");
        assertEquals(low / 2.0, high, 1.0E-9);
        assertEquals(1.0, NameplateLayout.baseWorldPerPixel(0.0, 1080), 1.0E-9, "拿不到投影就退回 1:1");
    }

    @Test
    void perspectiveDropsFarPlates() {
        List<NameplateLayout.Candidate> candidates = new ArrayList<>();
        candidates.add(new NameplateLayout.Candidate(1, 1, NameplateLayout.MAX_PERSPECTIVE_DISTANCE + 1.0, 999, false,
                true));
        assertEquals(0, NameplateLayout.choose(candidates, NameplateLayout.Mode.PERSPECTIVE).size());
        assertEquals(1, NameplateLayout.choose(candidates, NameplateLayout.Mode.ORTHO).size(),
                "正交段不设距离上限");
    }

    @Test
    void offScreenAndSelectionAndCap() {
        List<NameplateLayout.Candidate> candidates = new ArrayList<>();
        candidates.add(new NameplateLayout.Candidate(1, 1, 10.0, 5000, false, false));
        candidates.add(new NameplateLayout.Candidate(1, 2, 900.0, 1, true, true));
        for (int i = 0; i < 300; i++) {
            candidates.add(new NameplateLayout.Candidate(1, 100 + i, 300.0, i, false, true));
        }
        List<NameplateLayout.Candidate> chosen =
                NameplateLayout.choose(candidates, NameplateLayout.Mode.ORTHO);

        assertEquals(NameplateLayout.MAX_PLATES, chosen.size(), "每帧最多 120 块");
        assertFalse(chosen.stream().anyMatch(candidate -> candidate.id() == 1), "屏幕外的要剔除");
        assertTrue(chosen.stream().anyMatch(NameplateLayout.Candidate::selected), "选中的先占名额");
        assertEquals(chosen.get(chosen.size() - 1).id(), 2, "选中的画在最上层（最后画）");
    }

    @Test
    void drawOrderIsFarToNear() {
        List<NameplateLayout.Candidate> candidates = List.of(
                new NameplateLayout.Candidate(1, 1, 10.0, 10, false, true),
                new NameplateLayout.Candidate(1, 2, 300.0, 20, false, true),
                new NameplateLayout.Candidate(1, 3, 100.0, 30, false, true));
        List<NameplateLayout.Candidate> chosen =
                NameplateLayout.choose(candidates, NameplateLayout.Mode.ORTHO);
        assertEquals(2, chosen.get(0).id());
        assertEquals(3, chosen.get(1).id());
        assertEquals(1, chosen.get(2).id());
    }

    /**
     * 基向量必须落在矩阵的列上：local(1,0,0) → right、local(0,1,0) → down、local(0,0,1) → normal。
     *
     * <p>用一组斜的基（相机带偏航 + 俯仰时的样子），而不是 (1,0,0)/(0,1,0)/(0,0,1)：
     * 只有斜着才照得出「把列填成行」的转置错误——正俯视时两者恰好等价，看着像没毛病。</p>
     */
    @Test
    void basisMatrixPutsAxisVectorsInColumns() {
        Vector3f right = new Vector3f(0.8F, 0.0F, 0.6F);
        Vector3f down = new Vector3f(-0.36F, -0.8F, 0.48F);
        Vector3f normal = new Vector3f(down).cross(right).normalize();
        float scale = 0.05F;

        Matrix4f basis = NameplateLayout.basisMatrix(right, down, normal, scale);

        assertVectorEquals(new Vector3f(right).mul(scale), basis.transformPosition(new Vector3f(1F, 0F, 0F)));
        assertVectorEquals(new Vector3f(down).mul(scale), basis.transformPosition(new Vector3f(0F, 1F, 0F)));
        assertVectorEquals(new Vector3f(normal).mul(scale), basis.transformPosition(new Vector3f(0F, 0F, 1F)));
    }

    private static void assertVectorEquals(Vector3f expected, Vector3f actual) {
        assertEquals((double) expected.x, (double) actual.x, 1.0E-5, "x");
        assertEquals((double) expected.y, (double) actual.y, 1.0E-5, "y");
        assertEquals((double) expected.z, (double) actual.z, 1.0E-5, "z");
    }
}