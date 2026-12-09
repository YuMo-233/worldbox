package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import com.yumo233.worldbox.client.ui.NameplateTextLayout.FontMetrics;

/**
 * {@link NameplateLayout} 的纯数学部分：模式滞回、飘带形状、牌面尺寸、120 块取舍、重叠避让。
 */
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
        assertEquals(near / 50.0, far / 500.0, 1.0E-9, "屏幕占比不变：wpp/距离 恒定");
    }

    @Test
    void orthoPlateAtScreenEdgeIsNotDropped() {
        // 正交下屏幕右边缘的一块牌：中心正好压在边上，牌身还有一半在屏内，必须算「看得见」
        double halfHeight = 585.107421875;
        double aspect = 854.0 / 480.0;
        NameplateLayout.ScreenPoint edge = NameplateLayout.orthoProject(halfHeight * aspect, 0.0,
                halfHeight, aspect, 854, 480);
        assertEquals(854.0, edge.screenX(), 1.0E-6, "正交右边缘应正好落在屏幕右边界");
        NameplateLayout.ScreenBox box = new NameplateLayout.ScreenBox(0, 1, edge.screenX(), edge.screenY(),
                NameplateLayout.BANNER_MIN_WIDTH_PIXELS, NameplateLayout.PLATE_HEIGHT_PIXELS, 0, false);
        assertTrue(NameplateLayout.boxTouchesScreen(box, 854, 480), "压在屏幕边上的牌不许被当成出屏丢掉");
        NameplateLayout.ScreenPoint outside = NameplateLayout.orthoProject(halfHeight * aspect + 400.0, 0.0,
                halfHeight, aspect, 854, 480);
        NameplateLayout.ScreenBox gone = new NameplateLayout.ScreenBox(0, 2, outside.screenX(), outside.screenY(),
                NameplateLayout.BANNER_MIN_WIDTH_PIXELS, NameplateLayout.PLATE_HEIGHT_PIXELS, 0, false);
        assertFalse(NameplateLayout.boxTouchesScreen(gone, 854, 480), "完全出屏的牌才丢");
    }

    @Test
    void bannerWidthGrowsWithText() {
        FontMetrics name3 = new FontMetrics(27, 18, 0, 0);
        FontMetrics name6 = new FontMetrics(54, 18, 0, 0);
        int w3 = NameplateTextLayout.bannerWidth(name3, 1);
        int w6 = NameplateTextLayout.bannerWidth(name6, 1);
        assertTrue(w6 > w3, "名字越长牌越宽");
        assertTrue(w3 >= NameplateLayout.BANNER_MIN_WIDTH_PIXELS, "宽度不低于下限");
        assertEquals(NameplateLayout.BANNER_MIN_WIDTH_PIXELS,
                NameplateTextLayout.bannerWidth(new FontMetrics(0, 0, 0, 0), 1), "空名字也守住下限");
    }

    @Test
    void bannerLeftEdgeIsRoundAndRightEdgeIsPointed() {
        double halfHeight = NameplateLayout.PLATE_HEIGHT_PIXELS / 2.0;
        // 左端：y=0 时最靠左 = -halfWidth + halfHeight - halfHeight = -halfWidth（圆顶）
        assertEquals(-40.0, NameplateLayout.bannerLeftEdge(40.0, halfHeight, 0.0), 1.0E-9);
        // 越往上下越往里收，收到半高时 = -halfWidth + halfHeight
        assertEquals(-30.0, NameplateLayout.bannerLeftEdge(40.0, halfHeight, halfHeight), 1.0E-9);
        assertEquals(-30.0, NameplateLayout.bannerLeftEdge(40.0, halfHeight, -halfHeight), 1.0E-9);
        // 右端：y=0 时在 halfWidth，上下边收回到 halfWidth - tip
        assertEquals(40.0, NameplateLayout.bannerRightEdge(40.0, halfHeight, 8.0, 0.0), 1.0E-9);
        assertEquals(32.0, NameplateLayout.bannerRightEdge(40.0, halfHeight, 8.0, halfHeight), 1.0E-9);
        assertEquals(36.0, NameplateLayout.bannerRightEdge(40.0, halfHeight, 8.0, 5.0), 1.0E-9);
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
        candidates.add(new NameplateLayout.Candidate(1, 1, NameplateLayout.MAX_PERSPECTIVE_DISTANCE + 1.0, 999,
                false, true));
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

    // ---------------------------------------------------------------- 屏幕空间重叠避让

    private static NameplateLayout.ScreenBox box(int id, double x, double y, int rank, boolean selected) {
        return new NameplateLayout.ScreenBox(1, id, x, y,
                NameplateLayout.BANNER_MIN_WIDTH_PIXELS, NameplateLayout.PLATE_HEIGHT_PIXELS, rank, selected);
    }

    private static NameplateLayout.Placement byId(List<NameplateLayout.Placement> placements, int id) {
        for (NameplateLayout.Placement placement : placements) {
            if (placement.box().id() == id) {
                return placement;
            }
        }
        throw new AssertionError("结果里没有 id=" + id + " 的牌");
    }

    @Test
    void overlapAvoidanceKeepsSelectedAnchored() {
        // 选中的牌被三块高优先级的牌围在中间：它必须原地不动、且一定在结果里
        NameplateLayout.ScreenBox selected = new NameplateLayout.ScreenBox(1, 99, 427, 240,
                NameplateLayout.BANNER_MIN_WIDTH_PIXELS, NameplateLayout.PLATE_HEIGHT_PIXELS, 1, true);
        List<NameplateLayout.ScreenBox> boxes = List.of(
                selected,
                box(1, 427, 240, 9000, false),
                box(2, 427, 245, 8000, false),
                box(3, 427, 235, 7000, false));
        List<NameplateLayout.Placement> placements = NameplateLayout.avoidOverlaps(boxes, 854, 480);

        NameplateLayout.Placement anchored = byId(placements, 99);
        assertEquals(0.0, anchored.offsetY(), 1.0E-9, "选中的牌永远不挪");
        assertEquals(427.0, anchored.box().centerX(), 1.0E-9);
        assertEquals(240.0, anchored.box().centerY(), 1.0E-9);
        assertEquals(boxes.size(), placements.size(), "选中的牌在场时，其他牌照样上下错开、不丢");
    }

    @Test
    void overlapAvoidanceDropsWhenNoRoom() {
        // 屏幕只有 60px 高，三块 20px 的牌叠在同一点：只留优先级最高的那块，其余不画
        List<NameplateLayout.ScreenBox> boxes = List.of(
                box(1, 100, 30, 300, false),
                box(2, 100, 30, 200, false),
                box(3, 100, 30, 100, false));
        List<NameplateLayout.Placement> placements = NameplateLayout.avoidOverlaps(boxes, 200, 60);
        assertEquals(1, placements.size(), "所有候选位置都压住就不画，绝不留叠字");
        assertEquals(1, placements.get(0).box().id(), "优先级最高的先占原位");
        assertEquals(0.0, placements.get(0).offsetY(), 1.0E-9);
    }

    @Test
    void overlapAvoidanceStaysInsideScreen() {
        // 牌叠在屏幕顶端附近：往上错会出屏，只能往下，且任何结果都要完整留在屏内（4px 边距）
        List<NameplateLayout.ScreenBox> boxes = List.of(
                box(1, 200, 25, 400, false),
                box(2, 200, 25, 300, false),
                box(3, 200, 25, 200, false),
                box(4, 200, 25, 100, false));
        List<NameplateLayout.Placement> placements = NameplateLayout.avoidOverlaps(boxes, 400, 200);
        assertEquals(4, placements.size(), "四块 20px 的牌在 200px 高的屏里应该错得开");
        for (NameplateLayout.Placement placement : placements) {
            NameplateLayout.ScreenBox placed = placement.box();
            double top = placed.centerY() + placement.offsetY() - placed.height() / 2.0;
            double bottom = placed.centerY() + placement.offsetY() + placed.height() / 2.0;
            double left = placed.centerX() - placed.width() / 2.0;
            double right = placed.centerX() + placed.width() / 2.0;
            assertTrue(top >= 4.0, "上边不能出屏，top=" + top);
            assertTrue(bottom <= 196.0, "下边不能出屏，bottom=" + bottom);
            assertTrue(left >= 4.0 && right <= 396.0, "左右也不许出屏");
        }
    }

    @Test
    void overlapAvoidanceMovesOnlyVertically() {
        List<NameplateLayout.ScreenBox> boxes = List.of(
                box(10, 300, 120, 500, false),
                box(20, 300, 120, 400, false),
                box(30, 300, 120, 300, false));
        List<NameplateLayout.Placement> placements = NameplateLayout.avoidOverlaps(boxes, 600, 400);
        assertEquals(3, placements.size());
        double step = NameplateLayout.PLATE_HEIGHT_PIXELS + 2.0;
        for (int i = 0; i < placements.size(); i++) {
            NameplateLayout.Placement placement = placements.get(i);
            assertEquals(boxes.get(i).id(), placement.box().id(), "输出顺序必须等于输入顺序");
            assertEquals(300.0, placement.box().centerX(), 1.0E-9, "只许上下挪，横坐标不动");
            assertEquals(120.0, placement.box().centerY(), 1.0E-9, "原中心不动，偏移只记在 offsetY 里");
            double steps = placement.offsetY() / step;
            assertEquals(Math.rint(steps), steps, 1.0E-9, "偏移只能是整档，步长 = 牌高 + 2px");
        }
        assertTrue(placements.stream().anyMatch(placement -> placement.offsetY() != 0.0), "有重叠时必须至少挪一块");
    }

    @Test
    void plateScaleConstantsAreStable() {
        assertEquals(20, NameplateLayout.PLATE_HEIGHT_PIXELS);
        assertEquals(64, NameplateLayout.BANNER_MIN_WIDTH_PIXELS);
        assertEquals(11, NameplateLayout.CREST_RADIUS_PIXELS);
        assertEquals(1.25, NameplateLayout.SCREEN_SCALE, 1.0E-9);
        assertEquals(120, NameplateLayout.MAX_PLATES);
    }

    private static void assertVectorEquals(Vector3f expected, Vector3f actual) {
        assertEquals((double) expected.x, (double) actual.x, 1.0E-5, "x");
        assertEquals((double) expected.y, (double) actual.y, 1.0E-5, "y");
        assertEquals((double) expected.z, (double) actual.z, 1.0E-5, "z");
    }
}