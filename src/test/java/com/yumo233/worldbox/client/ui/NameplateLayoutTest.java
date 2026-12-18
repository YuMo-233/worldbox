package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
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
 * {@link NameplateLayout} 的纯数学部分：模式滞回、飘带形状、牌面尺寸、候选取舍（不再限量）、
 * 重叠避让、距离淡出（近/中/远三档 + 沙盘不衰减）、同盟拼图格数。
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

    @Test
    void orthoProjectionKeepsOrthoLayoutUnderTiltPitch() {
        // Item 437：侧倾开启后默认相机 pitch = 90 - 15 = 75，低于进入门槛 78；
        // 只要主投影已经完整正交，名牌 layout 仍必须是 ORTHO，不能切回透视。
        assertEquals(NameplateLayout.Mode.ORTHO,
                NameplateLayout.nextMode(NameplateLayout.Mode.PERSPECTIVE, 75.0, true),
                "倾角 75° + 正交投影必须留在正交排版");
        assertEquals(NameplateLayout.Mode.ORTHO,
                NameplateLayout.nextMode(NameplateLayout.Mode.ORTHO, 75.0, true));
        // 非正交投影时沿用原门槛：75° 还没到 78°，仍按透视段处理。
        assertEquals(NameplateLayout.Mode.PERSPECTIVE,
                NameplateLayout.nextMode(NameplateLayout.Mode.PERSPECTIVE, 75.0, false));
        // 离开正交投影后仍按 68° 滞回，不会因倾角一刀切。
        assertEquals(NameplateLayout.Mode.ORTHO,
                NameplateLayout.nextMode(NameplateLayout.Mode.ORTHO, 70.0, false));
        assertEquals(NameplateLayout.Mode.PERSPECTIVE,
                NameplateLayout.nextMode(NameplateLayout.Mode.ORTHO, 60.0, false));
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

    /**
     * 屏幕外的剔掉、选中的留到最后画，其余 <b>全留</b>：item 188 起取消「最近 5 个 / 最多 120 块」
     * 这类数量上限，远近改由透明度表达（{@link NameplateLayout#fadeAlpha}），所以 300 块一个不少。
     */
    @Test
    void offScreenAndSelectionAndNoCap() {
        List<NameplateLayout.Candidate> candidates = new ArrayList<>();
        candidates.add(new NameplateLayout.Candidate(1, 1, 10.0, 5000, false, false));
        candidates.add(new NameplateLayout.Candidate(1, 2, 900.0, 1, true, true));
        for (int i = 0; i < 300; i++) {
            candidates.add(new NameplateLayout.Candidate(1, 100 + i, 300.0, i, false, true));
        }
        List<NameplateLayout.Candidate> chosen =
                NameplateLayout.choose(candidates, NameplateLayout.Mode.ORTHO);

        assertEquals(301, chosen.size(), "取消数量上限：屏内候选一块不少（选中 1 块 + 300 块）");
        assertFalse(chosen.stream().anyMatch(candidate -> candidate.id() == 1), "屏幕外的要剔除");
        assertTrue(chosen.stream().anyMatch(NameplateLayout.Candidate::selected), "选中的一定在");
        assertEquals(chosen.get(chosen.size() - 1).id(), 2, "选中的画在最上层（最后画）");
        // 人口多的排前面（RANK 只决定顺序，不再决定名额）
        assertEquals(399, chosen.get(0).id(), "人口最多的（300）排第一");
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
        // item 188 的装饰尺寸沿用旧实现（commit cc22310^）的口径，改动会挪动所有牌的版面
        assertEquals(18, NameplateLayout.AVATAR_SIZE_PIXELS, "头像 18 牌面像素（旧 AVATAR_SIZE=18F）");
        assertEquals(4, NameplateLayout.AVATAR_X_PIXELS);
        assertEquals(6.0F, NameplateLayout.CROWN_BADGE_PIXELS, 1.0E-6, "皇冠角标 = 头像的 1/3");
        assertEquals(12, NameplateLayout.ARMY_FLAG_PIXELS);
        assertEquals(24, NameplateLayout.ARMY_FLAG_X_PIXELS, "军旗紧贴头像右侧");
        assertEquals(38, NameplateLayout.ARMY_TEXT_START_PIXELS, "军旗右边才起文字");
        // v4 头像积木块：格边长基准 = 城主头像、最大占地 2×2 个基准格、最多 5 个盟友头
        assertEquals(18, NameplateLayout.AVATAR_SIZE_PIXELS, "格边长基准 = 城主头像边长（不再放大）");
        assertEquals(36, NameplateLayout.ALLY_BLOCK_BOX_PIXELS, "块最大占地 = 2 × 基准 = 36");
        assertEquals(5, NameplateLayout.MAX_ALLY_CELLS, "最多画 5 个盟友头");
        assertEquals(4, NameplateLayout.ALLY_BLOCK_TEXT_GAP, "块右沿到文字的空档（普通城用）");
        // v3 的「最大放大到 27」作废：任何 m 的格边长都不超过城主头像 18
        for (int m = 1; m <= 16; m++) {
            assertTrue(NameplateLayout.allyBlockGeometry(m).cellSize() <= 18,
                    "m=" + m + " 格边长 " + NameplateLayout.allyBlockGeometry(m).cellSize() + " 超过城主头像 18");
        }
    }

    // -------------------------------------------------------- 头像积木块几何（item 188 v4）

    /**
     * 算例表：m 个格 → 行/列/格边长/块宽高，逐项对算例。
     * {@code m=1→18×18、m=2→36×18、m=3,4→36×36、m=5,6→36×24}。
     */
    @Test
    void allyBlockGeometryMatchesSpec() {
        // m=1：一格 18，正好是一格城主头
        NameplateLayout.AllyBlock one = NameplateLayout.allyBlockGeometry(1);
        assertEquals(1, one.rows());
        assertEquals(1, one.cols());
        assertEquals(18, one.cellSize(), "1 格也用基准 18，不再放大到 27");
        assertEquals(18, one.blockWidth());
        assertEquals(18, one.blockHeight());

        // m=2：2×1，36 宽 18 高
        NameplateLayout.AllyBlock two = NameplateLayout.allyBlockGeometry(2);
        assertEquals(1, two.rows());
        assertEquals(2, two.cols());
        assertEquals(18, two.cellSize());
        assertEquals(36, two.blockWidth());
        assertEquals(18, two.blockHeight());

        // m=3：2×2，上排 1 个居中
        NameplateLayout.AllyBlock three = NameplateLayout.allyBlockGeometry(3);
        assertEquals(2, three.rows());
        assertEquals(2, three.cols());
        assertEquals(18, three.cellSize());
        assertEquals(36, three.blockWidth());
        assertEquals(36, three.blockHeight(), "2 行 × 18 = 36 = 最大占地，正好顶满");

        // m=4：2×2 四方
        NameplateLayout.AllyBlock four = NameplateLayout.allyBlockGeometry(4);
        assertEquals(2, four.rows());
        assertEquals(2, four.cols());
        assertEquals(18, four.cellSize());
        assertEquals(36, four.blockWidth());
        assertEquals(36, four.blockHeight());

        // m=5：3 列装不下 18，缩到 12 → 36 宽 24 高，上排 2 个居中
        NameplateLayout.AllyBlock five = NameplateLayout.allyBlockGeometry(5);
        assertEquals(2, five.rows());
        assertEquals(3, five.cols());
        assertEquals(12, five.cellSize(), "3 列装不下 18，缩到 36/3 = 12");
        assertEquals(36, five.blockWidth());
        assertEquals(24, five.blockHeight());

        // m=6：3 列 2 行填满，仍 12
        NameplateLayout.AllyBlock six = NameplateLayout.allyBlockGeometry(6);
        assertEquals(2, six.rows());
        assertEquals(3, six.cols());
        assertEquals(12, six.cellSize());
        assertEquals(36, six.blockWidth());
        assertEquals(24, six.blockHeight());

        assertEquals(0, NameplateLayout.allyBlockGeometry(0).slots(), "没有格就不画块");
        assertFalse(NameplateLayout.allyBlockGeometry(0).present());
        assertFalse(NameplateLayout.allyBlockGeometry(-3).present(), "负数当 0，不许炸");
    }

    /**
     * 城主格 + 盟友格一起拼：{@code m = 1 + 盟友数}。城主恒是第 0 格（底行最左）。
     */
    @Test
    void allyBlockWithLeaderIsOnePlusAllies() {
        // 0 盟友 + 城主 = 1 格 18
        NameplateLayout.AllyBlock solo = NameplateLayout.allyBlock(NameplateTextLayout.cellsOf(0, true));
        assertEquals(1, solo.slots(), "0 盟友时块就是一格城主格");
        assertEquals(0, solo.cells(), "0 个盟友就没有盟友格");
        assertEquals(1, solo.leader(), "带城主格");
        assertEquals(0, solo.overflow());
        assertEquals(0, solo.overflow());
        assertEquals(18, solo.cellSize());
        assertEquals(18, solo.blockWidth());
        assertEquals(18, solo.blockHeight());

        // 1 盟友 + 城主 = 2 格（1×2），城主是底行最左的第 0 格
        NameplateLayout.AllyBlock two = NameplateLayout.allyBlock(NameplateTextLayout.cellsOf(1, true));
        assertEquals(2, two.slots());
        assertEquals(1, two.cells(), "盟友 1 个");
        assertEquals(1, two.leader());
        assertEquals(0, two.leaderSlot(), "城主恒是第 0 格");
        assertEquals(-1, two.allyIndexOf(0), "第 0 格是城主格，不是盟友");
        assertEquals(0, two.allyIndexOf(1), "第 1 格才是盟友 #0");
        assertEquals(1, two.rows(), "1 个盟友 + 城主是 2×1");
        assertEquals(2, two.cols());
        assertEquals(18, two.cellSize());
        assertEquals(36, two.blockWidth());
        assertEquals(18, two.blockHeight());

        // 3 盟友 + 城主 = 4 格 → 2×2 四方，城主在底行最左，盟友 3 个
        NameplateLayout.AllyBlock four = NameplateLayout.allyBlock(NameplateTextLayout.cellsOf(3, true));
        assertEquals(4, four.slots());
        assertEquals(3, four.cells());
        assertEquals(1, four.leader());
        assertEquals(2, four.rows());
        assertEquals(2, four.cols());
        assertEquals(0, four.leaderSlot(), "城主是第 0 格（底行最左）");
        assertEquals(-1, four.allyIndexOf(0), "第 0 格是城主格");
        assertEquals(0, four.allyIndexOf(1), "slot 1 → 盟友 #0");
        assertEquals(1, four.allyIndexOf(2), "slot 2 → 盟友 #1");
        assertEquals(2, four.allyIndexOf(3), "slot 3 → 盟友 #2");
        assertEquals(-1, four.allyIndexOf(4), "只有 4 格，没有第 4 格");

        // 普通城（无城主）：只有盟友格，1 个盟友 = 1 格
        NameplateLayout.AllyBlock plain = NameplateLayout.allyBlock(NameplateTextLayout.cellsOf(1, false));
        assertEquals(1, plain.slots());
        assertEquals(0, plain.leader());
        assertEquals(1, plain.cells());
        assertEquals(-1, plain.leaderSlot(), "没有城主格就没有第 0 格城主");
        assertEquals(0, plain.allyIndexOf(0), "第 0 格就是盟友 #0");
    }

    /** 格边长永远 ≤ 18（= 城主头像）、块宽高永远 ≤ 36；格数多了靠缩格，而不是撑爆占地。 */
    @Test
    void allyBlockNeverExceedsMaxBox() {
        for (int allies = 0; allies <= 16; allies++) {
            NameplateLayout.AllyBlock block = NameplateLayout.allyBlock(NameplateTextLayout.cellsOf(allies, true));
            assertTrue(block.cellSize() <= NameplateLayout.AVATAR_SIZE_PIXELS,
                    "盟友 " + allies + " 格边长 " + block.cellSize() + " 超过城主头像 18");
            assertTrue(block.cellSize() >= 1, "盟友 " + allies + " 格边长至少 1");
            assertTrue(block.blockWidth() <= NameplateLayout.ALLY_BLOCK_BOX_PIXELS,
                    "盟友 " + allies + " 块宽 " + block.blockWidth() + " 超出 36");
            assertTrue(block.blockHeight() <= NameplateLayout.ALLY_BLOCK_BOX_PIXELS,
                    "盟友 " + allies + " 块高 " + block.blockHeight() + " 超出 36");
            assertTrue(block.slots() <= NameplateLayout.MAX_ALLY_CELLS + 2,
                    "盟友 " + allies + " 格数 " + block.slots() + " 超过 1 格城主 + 5 个头 + 1 个角标");
        }
        // 纯几何口径：m 直接给到 16，块仍守在 36×36 里
        for (int m = 1; m <= 16; m++) {
            NameplateLayout.AllyBlock block = NameplateLayout.allyBlockGeometry(m);
            assertTrue(block.cellSize() <= NameplateLayout.AVATAR_SIZE_PIXELS, "m=" + m + " 格边长超 18");
            assertTrue(block.blockWidth() <= NameplateLayout.ALLY_BLOCK_BOX_PIXELS, "m=" + m + " 块宽超 36");
            assertTrue(block.blockHeight() <= NameplateLayout.ALLY_BLOCK_BOX_PIXELS, "m=" + m + " 块高超 36");
        }
    }

    /** v4 新增：任意 m 所有格都等大 —— 每格边长 == 格边长、每格都在块内，且格与格紧贴无缝。 */
    @Test
    void everyCellOfAnyBlockIsEqualSized() {
        for (int m = 1; m <= 12; m++) {
            NameplateLayout.AllyBlock block = NameplateLayout.allyBlockGeometry(m);
            assertTrue(block.present(), "m=" + m + " 必须画块");
            // 块宽 = 列数 × 格边长、块高 = 行数 × 格边长（紧贴无缝，没有缝与重叠）
            assertEquals(block.cols() * block.cellSize(), block.blockWidth(),
                    "m=" + m + " 块宽 = 列数 × 格边长");
            assertEquals(block.rows() * block.cellSize(), block.blockHeight(),
                    "m=" + m + " 块高 = 行数 × 格边长");
            for (int slot = 0; slot < block.slots(); slot++) {
                int x = block.slotX(slot);
                int y = block.slotY(slot);
                assertTrue(x >= 0 && y >= 0, "m=" + m + " 第 " + slot + " 格起在块内");
                assertTrue(x + block.cellSize() <= block.blockWidth() + 1,
                        "m=" + m + " 第 " + slot + " 格横坐标不出块宽");
                assertTrue(y + block.cellSize() <= block.blockHeight() + 1,
                        "m=" + m + " 第 " + slot + " 格纵坐标不出块高");
            }
            // 每行：格数 × 格边长正好装进块宽，同行相邻格间距 = 格边长（等大无缝）
            for (int row = 0; row < block.rows(); row++) {
                java.util.List<Integer> xs = new java.util.ArrayList<>();
                for (int slot = 0; slot < block.slots(); slot++) {
                    if (slot / block.cols() != block.rows() - 1 - row) {
                        continue;
                    }
                    xs.add(block.slotX(slot));
                }
                assertEquals(block.rowCount(row), xs.size(), "m=" + m + " 第 " + row + " 行格数对得上");
                for (int i = 1; i < xs.size(); i++) {
                    assertEquals(block.cellSize(), xs.get(i) - xs.get(i - 1),
                            "m=" + m + " 第 " + row + " 行相邻格紧贴（等大无缝）");
                }
            }
        }
    }

    /** 任何 m 都关于竖轴对称：每行左右留白相等，且行内格与格紧贴（间距 = 格边长）。 */
    @Test
    void allyBlockIsMirrorSymmetricForEveryCount() {
        for (int m = 1; m <= 8; m++) {
            NameplateLayout.AllyBlock block = NameplateLayout.allyBlockGeometry(m);
            for (int row = 0; row < block.rows(); row++) {
                int count = block.rowCount(row);
                int left = block.rowLeft(row);
                int right = block.blockWidth() - left - count * block.cellSize();
                assertEquals(left, right, "m=" + m + " 第 " + row + " 行左右留白不等，整块不对称");
            }
            // 逐格验证：同一行内 x 递增一格、且最左格 + 最右格 = 块宽（镜像对称）
            for (int slot = 0; slot < block.slots(); slot++) {
                int x = block.slotX(slot);
                assertTrue(x >= 0 && x + block.cellSize() <= block.blockWidth(),
                        "m=" + m + " 第 " + slot + " 格 x=" + x + " 跑出块宽 " + block.blockWidth());
            }
            assertEquals(block.blockWidth(), block.cols() * block.cellSize(),
                    "m=" + m + " 块宽 = 列数 × 格边长（紧贴无缝，不留缝）");
            assertEquals(block.blockHeight(), block.rows() * block.cellSize(),
                    "m=" + m + " 块高 = 行数 × 格边长");
        }
    }

    /** m = 4 的 2×2 四方对称：每行都填满、块宽 == 块高、上下两排 x 完全一致。 */
    @Test
    void allyBlockOfFourIsFourfoldSymmetric() {
        NameplateLayout.AllyBlock block = NameplateLayout.allyBlockGeometry(4);
        assertEquals(4, block.slots());
        assertEquals(block.blockWidth(), block.blockHeight(), "2×2 必须方");
        for (int row = 0; row < 2; row++) {
            assertEquals(2, block.rowCount(row), "2×2 每行都填满");
            assertEquals(0, block.rowLeft(row), "填满的行不留边");
        }
        // 底行两格 x 与顶行两格 x 逐格相同（上下镜像）
        assertEquals(block.slotX(0), block.slotX(2));
        assertEquals(block.slotX(1), block.slotX(3));
        assertEquals(block.slotY(0), block.slotY(1), "同一行同一 y");
        assertEquals(block.slotY(2), block.slotY(3));
        assertEquals(block.cellSize(), block.slotY(0) - block.slotY(2), "两行紧贴，行高 = 格边长");
    }

    /** 从下往上填：不满的那行在最上面，并且水平居中（m=3 上排 1 个居中、m=5 上排 2 个居中）。 */
    @Test
    void allyBlockFillsBottomUpWithCenteredTopRow() {
        NameplateLayout.AllyBlock three = NameplateLayout.allyBlockGeometry(3);
        assertEquals(1, three.rowCount(0), "m=3 时余数 1 个放最上面那行");
        assertEquals(2, three.rowCount(1), "底行 2 个填满");
        assertEquals(9, three.rowLeft(0), "顶行那 1 个居中：(36 − 18) / 2 = 9");
        assertEquals(0, three.rowLeft(1));
        assertEquals(18, three.slotY(0), "slot 0 在底行（y 自块顶往下算）");
        assertEquals(0, three.slotY(2), "slot 2 在顶行");

        NameplateLayout.AllyBlock five = NameplateLayout.allyBlockGeometry(5);
        assertEquals(2, five.rowCount(0), "m=5 顶行 2 个");
        assertEquals(3, five.rowCount(1), "底行 3 个填满");
        assertEquals(6, five.rowLeft(0), "顶行 2 个居中：(36 − 24) / 2 = 6");
        assertEquals(0, five.rowLeft(1));
    }

    /** 超过 5 个：5 个头 + 一格「+N」角标，角标是最后填的那格（块尾）。 */
    @Test
    void allyBlockOverflowAppendsBadgeCell() {
        NameplateLayout.AllyBlock six = NameplateLayout.allyBlock(NameplateTextLayout.cellsOf(6, false));
        assertEquals(6, six.slots(), "5 个头 + 1 个角标格");
        assertEquals(5, six.cells());
        assertEquals(1, six.overflow());
        assertEquals(3, six.cols(), "6 格 → 3 列 2 行，正好填满");
        assertEquals(2, six.rows());
        assertEquals(12, six.cellSize());
        // 角标 = 最后填的那格（填格顺序的块尾）：3 列 2 行时它在顶行最右，同高、同边长
        int badge = six.slots() - 1;
        assertEquals(5, badge);
        assertEquals(0, six.slotY(badge), "填完底行 3 格后到顶行，角标落在顶行");
        assertEquals(six.blockWidth() - six.cellSize(), six.slotX(badge), "角标在顶行最右（块尾）");

        // 有城主格时角标仍在块尾：5 头 + 1 城主 + 1 角标 = 7 格
        NameplateLayout.AllyBlock leader = NameplateLayout.allyBlock(NameplateTextLayout.cellsOf(6, true));
        assertEquals(7, leader.slots());
        assertEquals(1, leader.leader());
        assertEquals(5, leader.cells());
        assertEquals(1, leader.overflow());
        assertEquals(0, leader.leaderSlot(), "城主仍是第 0 格，角标是最后填的那格");
        int badgeSlot = leader.slots() - 1;
        assertEquals(0, leader.slotY(badgeSlot), "角标落在最上面那行");
        assertTrue(leader.slotX(badgeSlot) + leader.cellSize() <= leader.blockWidth(), "角标不出块");

        assertEquals(5, NameplateLayout.allyBlock(NameplateTextLayout.cellsOf(16, false)).cells());
        assertEquals(11, NameplateLayout.allyBlock(NameplateTextLayout.cellsOf(16, false)).overflow());
    }

    // ------------------------------------------- AI 盟友纹章格 / 附庸格（主人 2026-12-11 拍板）

    /** AI 盟友（没有玩家皮肤）也占一格：格数照样进 m，只是类型是纹章格、颜色是该王国的王国色。 */
    @Test
    void aiAllyTakesACellWithKingdomColor() {
        int aiColor = 0xFF20C040;
        NameplateLayout.AllyCell ai = NameplateLayout.AllyCell.ally("", aiColor);
        assertEquals(NameplateLayout.AllyCell.AI, ai.kind(), "没玩家皮肤 → 纹章格");
        assertTrue(ai.crest(), "纹章格要画纹章，不画皮肤头");
        assertFalse(ai.vassalCell(), "AI 盟友不是附庸");
        assertEquals(aiColor, ai.color(), "纹章格的底色就是那个王国的王国色");
        assertEquals("", ai.uuid(), "纹章格没有皮肤 UUID");

        // 城主格 + 1 个玩家盟友 + 1 个 AI 盟友 = 3 格 → 2×2，顶行 1 格居中
        java.util.List<NameplateLayout.AllyCell> cells = java.util.List.of(
                NameplateLayout.AllyCell.leader("00000000-0000-0000-0000-000000000009", 0),
                NameplateLayout.AllyCell.ally("00000000-0000-0000-0000-000000000001", 0),
                ai);
        NameplateLayout.AllyBlock block = NameplateLayout.allyBlock(cells);
        assertEquals(3, block.slots(), "AI 盟友算一格，不许被过滤掉");
        assertEquals(2, block.rows());
        assertEquals(2, block.cols());
        assertEquals(1, block.leader());
        assertEquals(0, block.overflow());
    }

    /** 附庸格：纹章格（不画皮肤头），是独立类型；v5 起它不进盟友块，另起一档。 */
    @Test
    void vassalCellIsCrest() {
        int vassalColor = 0xFF4060FF;
        NameplateLayout.AllyCell vassal = NameplateLayout.AllyCell.vassal(vassalColor);
        assertEquals(NameplateLayout.AllyCell.VASSAL, vassal.kind(), "附庸是独立格类型");
        assertTrue(vassal.crest(), "附庸格画纹章");
        assertTrue(vassal.vassalCell(), "这一格是附庸");
        assertEquals(vassalColor, vassal.color());
        assertEquals("", vassal.uuid());

        // 附庸格与普通盟友格在「类型 / 纹章」上必须能区分开
        NameplateLayout.AllyCell ally = NameplateLayout.AllyCell.ally("00000000-0000-0000-0000-000000000002", 0);
        assertFalse(ally.vassalCell(), "普通盟友格不是附庸");
        assertFalse(ally.crest(), "普通盟友格画皮肤头");
    }

    /** 附庸档几何：边长 = 盟友格的 2/3（撞下限 6），单行左对齐，最多 3 格，多的折成「+N」。 */
    @Test
    void vassalTierIsTwoThirdsAndCapsAtThree() {
        // 盟友格 18 → 附庸 12；18 × 2 / 3 = 12
        assertEquals(12, NameplateLayout.vassalCellSize(18), "盟友 18 → 附庸 12");
        // 盟友格缩到 12（格数多）→ 8
        assertEquals(8, NameplateLayout.vassalCellSize(12), "盟友 12 → 附庸 8");
        // 再小就撞下限 6，不再缩
        assertEquals(NameplateLayout.VASSAL_CELL_MIN_PIXELS, NameplateLayout.vassalCellSize(9),
                "9 × 2/3 = 6，正好等于下限");
        assertEquals(NameplateLayout.VASSAL_CELL_MIN_PIXELS, NameplateLayout.vassalCellSize(4),
                "再小也不低于下限");

        NameplateLayout.VassalTier none = NameplateLayout.vassalTier(18, 0);
        assertFalse(none.present(), "0 个附庸不画档");

        NameplateLayout.VassalTier two = NameplateLayout.vassalTier(18, 2);
        assertTrue(two.present());
        assertEquals(2, two.cells(), "2 个附庸都画出来");
        assertEquals(0, two.overflow(), "没溢出");
        assertEquals(12, two.cellSize());
        assertEquals(2, two.slots(), "单行 2 格（没有角标）");
        assertEquals(24, two.width(), "档宽 = 2 × 12");
        assertEquals(12, two.height(), "档高 = 格边长（单行）");
        assertEquals(0, two.slotX(0), "第 0 格贴档左沿");
        assertEquals(12, two.slotX(1), "第 1 格紧贴第 0 格右侧");
        assertEquals(1, two.vassalIndexOf(1), "第 1 格是第 1 个附庸");

        NameplateLayout.VassalTier many = NameplateLayout.vassalTier(18, 5);
        assertEquals(NameplateLayout.VASSAL_TIER_MAX_CELLS, many.cells(), "最多画 3 格");
        assertEquals(2, many.overflow(), "剩下的 2 个折成「+N」");
        assertEquals(4, many.slots(), "3 个附庸 + 1 个角标格");
        assertTrue(many.isBadge(3), "末格是「+N」角标格");
        assertEquals(-1, many.vassalIndexOf(3), "角标格不对应任何附庸");
        assertEquals(NameplateLayout.VASSAL_TIER_MAX_CELLS * 12 + 12, many.width(),
                "角标格与附庸格等大");
    }

    /** 附庸档上沿 = 盟友块下沿 + 空档：必然在盟友块下方（1 行块就已凸出飘带）。 */
    @Test
    void vassalTierTopSitsBelowAllyBlock() {
        // 1 行的盟友块（高 18）竖直居中在 20 高的飘带里：下沿 = (20 + 18) / 2 = 19
        float oneRowBottom = (NameplateLayout.PLATE_HEIGHT_PIXELS + 18) / 2F;
        float oneRowTop = NameplateLayout.vassalTierTop(18);
        assertTrue(oneRowTop > oneRowBottom, "附庸档上沿必须在盟友块下沿之下");
        assertEquals(oneRowBottom + NameplateLayout.VASSAL_TIER_GAP_PIXELS, oneRowTop,
                "中间正好留一个空档（够画 1 像素的「└」连线）");
        assertTrue(oneRowTop > NameplateLayout.PLATE_HEIGHT_PIXELS,
                "1 行的盟友块只占 18（嵌在 20 高的飘带里），附庸档上沿 22 仍凸出飘带下沿");

        // 2 行的盟友块（高 36）：下沿 = (20 + 36) / 2 = 28
        assertEquals((NameplateLayout.PLATE_HEIGHT_PIXELS + 36) / 2F
                + NameplateLayout.VASSAL_TIER_GAP_PIXELS, NameplateLayout.vassalTierTop(36),
                "2 行块时附庸档跟着往下挪");
        assertTrue(NameplateLayout.vassalTierTop(36) > NameplateLayout.vassalTierTop(18),
                "盟友块越高，附庸档越低");
    }

    /** 没主的王国（AI 首都 / 军牌）城主格也是纹章格，但仍是城主格：位置与块起点不变。 */
    @Test
    void aiLeaderCellIsCrestButStillLeader() {
        NameplateLayout.AllyCell leader = NameplateLayout.AllyCell.leader("", 0xFF996633);
        assertEquals(NameplateLayout.AllyCell.AI, leader.kind(), "没主的城主格画纹章");
        assertTrue(leader.leader(), "但它仍然是城主格（块照样原地顶替头像）");
        assertTrue(leader.crest(), "画纹章不画脸");
        assertEquals(0xFF996633, leader.color());

        java.util.List<NameplateLayout.AllyCell> cells = java.util.List.of(leader);
        NameplateLayout.AllyBlock block = NameplateLayout.allyBlock(cells);
        assertEquals(1, block.slots(), "1 格 18");
        assertEquals(1, block.leader(), "仍是城主格");
        assertEquals(0, block.leaderSlot());

        // 有玩家的城主格才是皮肤格
        NameplateLayout.AllyCell skin = NameplateLayout.AllyCell.leader("00000000-0000-0000-0000-00000000000a", 0xFF996633);
        assertEquals(NameplateLayout.AllyCell.LEADER, skin.kind());
        assertFalse(skin.crest());
        assertEquals(0, skin.color(), "皮肤格不记王国色");
    }

    // ------------------------------------------------------------ 距离淡出（item 188 §二）

    /** 近档：{@code d <= near} 全实。 */
    @Test
    void fadeAlphaIsOpaqueInsideNear() {
        assertEquals(1.0F, NameplateLayout.fadeAlpha(0.0, 60.0, 160.0, 0.25), 1.0E-6);
        assertEquals(1.0F, NameplateLayout.fadeAlpha(59.9, 60.0, 160.0, 0.25), 1.0E-6);
        assertEquals(1.0F, NameplateLayout.fadeAlpha(60.0, 60.0, 160.0, 0.25), 1.0E-6,
                "刚好 near 仍算全实（工单：d <= near → 1.0）");
    }

    /** 远档：{@code d >= far} 停在最低不透明度，<b>不消失</b>（0.25，不是 0）。 */
    @Test
    void fadeAlphaStopsAtFloorBeyondFar() {
        assertEquals(0.25F, NameplateLayout.fadeAlpha(160.0, 60.0, 160.0, 0.25), 1.0E-6,
                "刚好 far 就压到最低");
        assertEquals(0.25F, NameplateLayout.fadeAlpha(900.0, 60.0, 160.0, 0.25), 1.0E-6,
                "再远也不消失，保留 25%");
    }

    /** 中间档：线性插值，中点正好是 (1 + floor) / 2。 */
    @Test
    void fadeAlphaInterpolatesLinearlyBetweenNearAndFar() {
        assertEquals(0.625F, NameplateLayout.fadeAlpha(110.0, 60.0, 160.0, 0.25), 1.0E-6,
                "中间点 = (1.0 + 0.25) / 2");
        assertEquals(0.85F, NameplateLayout.fadeAlpha(80.0, 60.0, 160.0, 0.25), 1.0E-5);
        // 单调递减：远的一定不比近的实
        float previous = NameplateLayout.fadeAlpha(60.0, 60.0, 160.0, 0.25);
        for (double d = 61.0; d <= 160.0; d += 1.0) {
            float current = NameplateLayout.fadeAlpha(d, 60.0, 160.0, 0.25);
            assertTrue(current <= previous + 1.0E-6F, "距离变远不能反而更实（d=" + d + "）");
            assertTrue(current >= 0.25F - 1.0E-6F, "不得低于最低不透明度");
            previous = current;
        }
    }

    /** 配置写坏（far <= near）时退化成阶跃，不产生 NaN / 反向插值。 */
    @Test
    void fadeAlphaDegradesToStepWhenFarNotGreaterThanNear() {
        assertEquals(1.0F, NameplateLayout.fadeAlpha(50.0, 60.0, 60.0, 0.25), 1.0E-6);
        assertEquals(0.25F, NameplateLayout.fadeAlpha(70.0, 60.0, 60.0, 0.25), 1.0E-6);
        assertEquals(1.0F, NameplateLayout.fadeAlpha(10.0, 160.0, 60.0, 0.25), 1.0E-6,
                "near/far 写反时按 near 那档当界");
    }

    /** 最低不透明度越界也夹回 [0,1]。 */
    @Test
    void fadeAlphaClampsFloor() {
        assertEquals(0.0F, NameplateLayout.fadeAlpha(999.0, 60.0, 160.0, -3.0), 1.0E-6);
        assertEquals(1.0F, NameplateLayout.fadeAlpha(999.0, 60.0, 160.0, 7.0), 1.0E-6);
        assertEquals(0.0F, NameplateLayout.fadeAlpha(999.0, 60.0, 160.0, Double.NaN), 1.0E-6,
                "NaN 当 0 处理，别让整块牌变成 NaN 色");
    }

    /** 沙盘（正交）段恒 1.0：主人 2026-12-10 定「沙盘模式不做透明度衰减」。 */
    @Test
    void viewAlphaIsFullyOpaqueInOrtho() {
        assertEquals(1.0F, NameplateLayout.viewAlpha(0.25F, 1.0F), 1.0E-6,
                "正交权重 1 时必须完全不透明，哪怕透视档算出来是 0.25");
        assertEquals(1.0F, NameplateLayout.viewAlpha(0.0F, 1.0F), 1.0E-6);
        assertEquals(0.25F, NameplateLayout.viewAlpha(0.25F, 0.0F), 1.0E-6,
                "纯透视段照用透视档");
    }

    /** 过渡期按正交权重线性混合，不能硬跳。 */
    @Test
    void viewAlphaBlendsLinearlyDuringTransition() {
        assertEquals(0.625F, NameplateLayout.viewAlpha(0.25F, 0.5F), 1.0E-6,
                "半过渡 = (0.25 + 1.0) / 2");
        float previous = NameplateLayout.viewAlpha(0.25F, 0.0F);
        for (float w = 0.0F; w <= 1.0F; w += 0.05F) {
            float current = NameplateLayout.viewAlpha(0.25F, w);
            assertTrue(current >= previous - 1.0E-6F, "朝着沙盘走只能更实，不能更虚（w=" + w + "）");
            previous = current;
        }
    }

    /** 整牌淡出靠顶点色的 alpha 位，缩放不能碰 RGB。 */
    @Test
    void scaleAlphaOnlyTouchesAlphaChannel() {
        int argb = 0xFF12AB34;
        assertEquals(argb, NameplateLayout.scaleAlpha(argb, 1.0F), "alpha=1 原样返回（避免 0xFF 反复乘出 0xFE）");
        assertEquals(0x4012AB34, NameplateLayout.scaleAlpha(argb, 0.25F), "0xFF × 0.25 ≈ 0x40，RGB 不动");
        assertEquals(0x0012AB34, NameplateLayout.scaleAlpha(argb, 0.0F));
        assertEquals(0xFF12AB34, NameplateLayout.scaleAlpha(argb, 2.0F), "超过 1 按 1");
        assertEquals(0x0012AB34, NameplateLayout.scaleAlpha(argb, -1.0F), "负数按 0");
        // 半透明底色的牌再乘一次淡出：alpha 相乘，不是覆盖
        assertEquals(0x20FFFFFF, NameplateLayout.scaleAlpha(0x80FFFFFF, 0.25F));
    }

    /** 盟友格数：最多 5 个头，超出时最后再补一格「+N」，所以格数上限是 6（5 个头 + 角标）。 */
    @Test
    void allyCellsCapsAtFiveWithOverflow() {
        assertArrayEquals(new int[] {0, 0}, NameplateLayout.allyCells(0), "没有玩家成员就不画");
        assertArrayEquals(new int[] {1, 0}, NameplateLayout.allyCells(1));
        assertArrayEquals(new int[] {5, 0}, NameplateLayout.allyCells(5), "恰好 5 个全画，不提示");
        assertArrayEquals(new int[] {5, 1}, NameplateLayout.allyCells(6), "6 个 → 5 个头 + 「+1」");
        assertArrayEquals(new int[] {5, 11}, NameplateLayout.allyCells(16), "16 个 → 5 个 + 「+11」");
    }

    private static void assertVectorEquals(Vector3f expected, Vector3f actual) {        assertEquals((double) expected.x, (double) actual.x, 1.0E-5, "x");
        assertEquals((double) expected.y, (double) actual.y, 1.0E-5, "y");
        assertEquals((double) expected.z, (double) actual.z, 1.0E-5, "z");
    }
}
