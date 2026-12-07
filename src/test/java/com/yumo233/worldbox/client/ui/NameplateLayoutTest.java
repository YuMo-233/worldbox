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
    void orthoPlateAtScreenEdgeIsNotDropped() {
        // 正交下屏幕右边缘的一块牌：中心正好压在边上，牌身还有一半在屏内，必须算「看得见」
        double halfHeight = 585.107421875;
        double aspect = 854.0 / 480.0;
        NameplateLayout.ScreenPoint edge = NameplateLayout.orthoProject(halfHeight * aspect, 0.0,
                halfHeight, aspect, 854, 480);
        assertEquals(854.0, edge.screenX(), 1.0E-6, "正交右边缘应正好落在屏幕右边界");
        NameplateLayout.ScreenBox box = new NameplateLayout.ScreenBox(0, 1, edge.screenX(), edge.screenY(),
                185.0, 50.0, 0, false);
        assertTrue(NameplateLayout.boxTouchesScreen(box, 854, 480), "压在屏幕边上的牌不许被当成出屏丢掉");
        NameplateLayout.ScreenPoint outside = NameplateLayout.orthoProject(halfHeight * aspect + 400.0, 0.0,
                halfHeight, aspect, 854, 480);
        NameplateLayout.ScreenBox gone = new NameplateLayout.ScreenBox(0, 2, outside.screenX(), outside.screenY(),
                185.0, 50.0, 0, false);
        assertFalse(NameplateLayout.boxTouchesScreen(gone, 854, 480), "完全出屏的牌才丢");
    }

    @Test
    void orthoPlateBoxSizeStaysReasonable() {
        // 正交 854×480、半高 585.1 下 1 个牌面像素 ≈ 3.05 格；148×40 的牌投影到屏幕应是约 185×50
        double halfHeight = 585.107421875;
        double aspect = 854.0 / 480.0;
        double wpp = 2.0 * halfHeight * NameplateLayout.SCREEN_SCALE / 480.0;
        double halfWorldWidth = NameplateLayout.PLATE_WIDTH_PIXELS * wpp * 0.5;
        double halfWorldHeight = NameplateLayout.PLATE_HEIGHT_PIXELS * wpp * 0.5;
        NameplateLayout.ScreenPoint left = NameplateLayout.orthoProject(-halfWorldWidth, halfWorldHeight,
                halfHeight, aspect, 854, 480);
        NameplateLayout.ScreenPoint right = NameplateLayout.orthoProject(halfWorldWidth, -halfWorldHeight,
                halfHeight, aspect, 854, 480);
        double width = right.screenX() - left.screenX();
        double height = right.screenY() - left.screenY();
        assertEquals(185.0, width, 1.0, "正交牌面宽度应约 185 屏幕像素");
        assertEquals(50.0, height, 1.0, "正交牌面高度应约 50 屏幕像素");
        assertEquals(148.0 / 40.0, width / height, 0.02, "投影后宽高比保持 148:40");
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

    // ---------------------------------------------------------------- 屏幕空间重叠避让（工单改动 B）

    private static NameplateLayout.ScreenBox box(int id, double x, double y, int rank, boolean selected) {
        return new NameplateLayout.ScreenBox(1, id, x, y,
                NameplateLayout.PLATE_WIDTH_PIXELS, NameplateLayout.PLATE_HEIGHT_PIXELS, rank, selected);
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
                NameplateLayout.PLATE_WIDTH_PIXELS, NameplateLayout.PLATE_HEIGHT_PIXELS, 1, true);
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
        // 屏幕只有 60px 高，三块 40px 的牌叠在同一点：只留优先级最高的那块，其余不画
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
        assertEquals(4, placements.size(), "四块 40px 的牌在 200px 高的屏里应该错得开");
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
    void plateIsBigEnoughForReadableName() {
        // 工单硬指标：参考距离 32 格（1 牌面像素 = SCREEN_SCALE 屏幕像素）下，
        // 城名汉字屏幕高 ≥13px；4 个汉字不截断；单牌宽 ≤200 屏幕像素。
        int plateWidth = NameplateLayout.PLATE_WIDTH_PIXELS;
        int plateHeight = NameplateLayout.PLATE_HEIGHT_PIXELS;
        float nameScale = NameplateLayout.NAME_TEXT_SCALE;
        assertEquals(148, plateWidth);
        assertEquals(40, plateHeight);
        assertEquals(1.5F, nameScale, 1.0E-6);

        // 默认点阵字 9 个牌面像素高：放大 1.5 倍再乘参考距离的屏幕倍率，就是汉字的屏幕高
        double glyphScreenHeight = 9.0 * nameScale * NameplateLayout.SCREEN_SCALE;
        assertTrue(glyphScreenHeight >= 13.0, "城名汉字屏幕高要 ≥13px，实际 " + glyphScreenHeight);
        // 牌面宽 × 参考倍率 = 屏幕上多宽
        assertTrue(plateWidth * NameplateLayout.SCREEN_SCALE <= 200.0, "单牌宽要 ≤200 屏幕像素");

        // 城名区 x=26 → 人口图标左缘 106，共 80 牌面像素；截断按 NAME_MAX_WIDTH / 1.5 折算
        int nameArea = 106 - 26;
        int truncateWidth = (int) (nameArea / nameScale);
        assertTrue(4 * 9 <= truncateWidth, "4 个汉字（9px/字）不能被截断，允许 " + truncateWidth + "px");
        assertTrue(26 + nameArea + 11 <= plateWidth, "城名区 + 人口图标要能塞进牌面");
    }

    // ---------------------------------------------------------------- 牌面形状（item 113：军队牌胶囊）

    private static final NameplateLayout.PlateShape CAPSULE = NameplateLayout.PlateShape.CAPSULE;
    private static final NameplateLayout.PlateShape RECTANGLE = NameplateLayout.PlateShape.RECTANGLE;

    @Test
    void cityPlateStaysRectangle() {
        assertEquals(148.0, RECTANGLE.width(), 1.0E-9);
        assertEquals(40.0, RECTANGLE.height(), 1.0E-9);
        assertEquals(0.0, RECTANGLE.cornerRadius(), 1.0E-9, "城市牌没有圆角，还是矩形");
        assertTrue(RECTANGLE.contains(73.0, 19.0), "矩形牌的四个角照样是牌底色（G167 判据）");
        assertTrue(RECTANGLE.contains(-73.0, -19.0));
        assertFalse(RECTANGLE.contains(75.0, 0.0), "矩形也不许超出外接框");
    }

    @Test
    void armyPlateIsCapsuleNotRoundedRectangle() {
        assertEquals(162.0, CAPSULE.width(), 1.0E-9);
        assertEquals(44.0, CAPSULE.height(), 1.0E-9);
        assertEquals(22.0, CAPSULE.cornerRadius(), 1.0E-9, "两端半圆半径 = 半高，才是胶囊不是小圆角");
        // 中间最宽，正好顶到外接框左右边
        assertEquals(81.0, CAPSULE.halfWidthAt(0.0), 1.0E-9);
        // 上下两条直边只剩「半宽 - 半径」
        assertEquals(59.0, CAPSULE.halfWidthAt(22.0), 1.0E-9);
        assertEquals(59.0, CAPSULE.halfWidthAt(-22.0), 1.0E-9);
        // 四角必须空出来：外接框四角都在形状外（像素判据 G167 要求那里透出背景）
        assertFalse(CAPSULE.contains(80.0, 21.0), "右上角要在胶囊外面");
        assertFalse(CAPSULE.contains(-80.0, 21.0), "左上角要在胶囊外面");
        assertFalse(CAPSULE.contains(80.0, -21.0));
        assertFalse(CAPSULE.contains(-80.0, -21.0));
        // 小圆角矩形的对照：y=21 处若只圆 12 像素，半宽会是 69；胶囊只有 65.6，收口明显更狠
        assertTrue(CAPSULE.halfWidthAt(21.0) < 66.0, "y=21 处要收得很窄，实际 " + CAPSULE.halfWidthAt(21.0));
    }

    @Test
    void capsuleHalfWidthIsSymmetricAndShrinksTowardEnds() {
        assertEquals(CAPSULE.halfWidthAt(-13.0), CAPSULE.halfWidthAt(13.0), 1.0E-9, "上下对称");
        double previous = Double.MAX_VALUE;
        for (double y = 0.0; y <= 22.0; y += 1.0) {
            double halfWidth = CAPSULE.halfWidthAt(y);
            assertTrue(halfWidth <= previous + 1.0E-9, "越靠近上下边越窄，y=" + y);
            previous = halfWidth;
        }
        assertEquals(0.0, CAPSULE.halfWidthAt(22.5), 1.0E-9, "牌高以外不属于牌面");
    }

    /**
     * 胶囊必须把现有版面整个包进去——字号、图标一个像素都不动，椭圆不许裁到字。
     *
     * <p>这些坐标是从 {@code NameplateRenderer} 的版面常量算出来的实测极值：
     * 头像黑框左上 (-71,-17)、第二行兵力图标下沿 (-70,16)、同盟头像拼图右下 (70,15)、
     * 人口数字右缘 (62,-13)、城名区右下 (32,-3.5)。</p>
     */
    @Test
    void capsuleKeepsExistingContentInside() {
        assertTrue(CAPSULE.contains(-71.0, -17.0), "头像框左上角不许被胶囊切掉");
        assertTrue(CAPSULE.contains(-70.0, 16.0), "兵力图标下沿不许被胶囊切掉");
        assertTrue(CAPSULE.contains(70.0, 15.0), "同盟头像拼图右下角不许被胶囊切掉");
        assertTrue(CAPSULE.contains(62.0, -13.0), "人口数字右缘要在牌里");
        assertTrue(CAPSULE.contains(32.0, -3.5), "城名右下要在牌里");
        // 留的余量：两处最紧的地方（y=±17）还有 1.9 个牌面像素
        assertTrue(CAPSULE.halfWidthAt(-17.0) - 71.0 > 1.5, "头像框那行至少留 1.5px 余量");
        assertTrue(CAPSULE.halfWidthAt(16.0) - 70.0 > 3.0, "兵力图标那行至少留 3px 余量");
    }

    @Test
    void capsuleBoundingBoxGrowsAtMostTenPercent() {
        double widthGrowth = (double) NameplateLayout.ARMY_PLATE_WIDTH_PIXELS
                / NameplateLayout.PLATE_WIDTH_PIXELS - 1.0;
        double heightGrowth = (double) NameplateLayout.ARMY_PLATE_HEIGHT_PIXELS
                / NameplateLayout.PLATE_HEIGHT_PIXELS - 1.0;
        assertTrue(widthGrowth <= 0.1 + 1.0E-9, "外接框宽度涨幅要 ≤10%，实际 " + widthGrowth);
        assertTrue(heightGrowth <= 0.1 + 1.0E-9, "外接框高度涨幅要 ≤10%，实际 " + heightGrowth);
        assertTrue(widthGrowth > 0.0 && heightGrowth > 0.0, "胶囊为了不裁字只能比版面大一点，不该缩");
    }

    @Test
    void capsuleHalfWidthHelperMatchesShape() {
        // 渲染器按像素切片时用的参数化版本，必须和形状常量算出来的一模一样
        for (double y = -22.0; y <= 22.0; y += 1.5) {
            assertEquals(CAPSULE.halfWidthAt(y),
                    NameplateLayout.capsuleHalfWidth(CAPSULE.halfWidth(), CAPSULE.cornerRadius(), y), 1.0E-9,
                    "y=" + y);
        }
        assertEquals(0.0, NameplateLayout.capsuleHalfWidth(81.0, 22.0, 30.0), 1.0E-9, "超出半径范围返回 0");
    }

    private static void assertVectorEquals(Vector3f expected, Vector3f actual) {
        assertEquals((double) expected.x, (double) actual.x, 1.0E-5, "x");
        assertEquals((double) expected.y, (double) actual.y, 1.0E-5, "y");
        assertEquals((double) expected.z, (double) actual.z, 1.0E-5, "z");
    }

    /** 距离剔除的可读门槛（2026-12-08 起按牌宽 160 设备像素；牌宽不足 = 1 字体像素 < 2 设备像素）。 */
    @Test
    void readableFloorIsLayoutLineAndKeepsG168Camera() {
        // 门槛 = 牌面宽 160 设备像素（高 10 只是防御），与 layout() 返回 null 是同一根线
        assertTrue(NameplateTextLayout.isReadable(80.0, 21.6, 2), "160×43 设备像素可读");
        assertFalse(NameplateTextLayout.isReadable(79.0, 21.6, 2), "158 设备像素宽就糊了");
        assertFalse(NameplateTextLayout.isReadable(80.0, 4.6, 2), "9 设备像素高摆不下");
        assertTrue(NameplateTextLayout.isReadable(160.0, 43.0, 1), "GUI 缩放 1 时按 GUI 像素算");
        assertFalse(NameplateTextLayout.isReadable(159.0, 43.0, 1));
        assertFalse(NameplateTextLayout.isReadable(159.0, 43.0, 0), "GUI 缩放取整口径与渲染器一致，至少 1");

        // 城牌牌面宽 148 牌面像素，缩到 160 设备像素对应 scale = 160/148 ≈ 1.081
        double floorScale = NameplateTextLayout.MIN_PLATE_W_DEVICE_PIXELS
                / (double) NameplateLayout.PLATE_WIDTH_PIXELS;
        assertEquals(160.0 / 148.0, floorScale, 1.0E-9);

        // G168 的 278 格透视机位：城牌宽 148×320/278≈170 设备像素，必须还画得出来（现有门禁的命脉）
        assertTrue(screenScale(278.0, NameplateLayout.Mode.PERSPECTIVE) > floorScale, "G168 机位不能剔掉");
        // 透视段 296 格正好是 160 设备像素宽，再远就剔（不写死距离，按版面判据折算）
        assertEquals(floorScale, screenScale(296.0, NameplateLayout.Mode.PERSPECTIVE), 1.0E-9,
                "296 格是城牌的剔除距离");
        assertTrue(screenScale(320.0, NameplateLayout.Mode.PERSPECTIVE) < floorScale, "再远就该剔了");
        // 正交段牌面占比恒定 1.25 → 城牌 185 设备像素宽，够读，永远不会触发剔除
        assertTrue(NameplateLayout.SCREEN_SCALE * NameplateLayout.PLATE_WIDTH_PIXELS
                >= NameplateTextLayout.MIN_PLATE_W_DEVICE_PIXELS);
        assertEquals(NameplateLayout.SCREEN_SCALE, screenScale(500.0, NameplateLayout.Mode.ORTHO), 1.0E-9);
    }

    /** 1 个牌面像素投到屏幕上是多少个屏幕像素（854×480、FOV 70）。 */
    private static double screenScale(double distance, NameplateLayout.Mode mode) {
        double base = NameplateLayout.baseWorldPerPixel(0.7, 480);
        return NameplateLayout.worldPerPixel(distance, mode, base) * 480.0 / (2.0 * distance * 0.7);
    }
}
