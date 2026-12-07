package com.yumo233.worldbox.client.ui;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import org.joml.Matrix4f;
import org.joml.Vector3f;

/**
 * 名牌的纯数学部分：两套朝向怎么切、牌面多大、谁能上屏、基向量怎么摆进 4×4 矩阵。
 *
 * <p>这个类<b>不 import 任何 net.minecraft</b>，JUnit 直接 new 出来测。真正画几何的是
 * {@link NameplateRenderer}。工单 §3.2 / §3.3 / §3.4 的规矩都落在这里，改数值只改这一个文件。</p>
 */
public final class NameplateLayout {

    /** 牌面朝向：透视段是真 billboard（世界里面向相机），正交段是屏幕对齐（像地图上的字）。 */
    public enum Mode {
        PERSPECTIVE,
        ORTHO
    }

    /**
     * 相机俯角 ≥ 这个值就当「正俯视」进正交段，≤ 另一个值才退回透视段，
     * 中间留 10° 滞回，免得在阈值附近来回抖。
     */
    public static final double PITCH_ENTER_ORTHO_DEGREES = 78.0;
    public static final double PITCH_LEAVE_ORTHO_DEGREES = 68.0;

    /** 距离 {@link #REFERENCE_DISTANCE} 格时，1 个牌面像素投影成屏幕像素的倍数（=字多大）。 */
    public static final double SCREEN_SCALE = 1.25;
    public static final double REFERENCE_DISTANCE = 32.0;
    /** 再近也别比这个倍数更小，不然牌面挤成一条线。 */
    public static final double MIN_DISTANCE_FACTOR = 1.0 / REFERENCE_DISTANCE;
    /** 透视段的封顶倍数：距离再远牌面也不继续变大，屏幕上就开始变小了。 */
    public static final double PERSPECTIVE_MAX_FACTOR = 8.0;
    /** 透视段的距离上限（格）。超出不画；正交段没有这道限制。 */
    public static final double MAX_PERSPECTIVE_DISTANCE = 1600.0;

    /** 牌面尺寸（CSS 像素，两张行）。所有城一个尺寸，不分大小城（工单 §3.4）。 */
    public static final int PLATE_WIDTH_PIXELS = 148;
    public static final int PLATE_HEIGHT_PIXELS = 40;

    /**
     * 军队牌的胶囊外轮廓尺寸（牌面像素）。城牌还是 {@link #PLATE_WIDTH_PIXELS}×{@link #PLATE_HEIGHT_PIXELS}
     * 的矩形，军队牌换成左右两端半圆的胶囊（item 113）。
     *
     * <p>比版面本身大一圈，是因为版面坐标还按 148×40 摆（字号、图标、选中态一个像素都不动），
     * 而胶囊两端的半圆往里收：半径 22、直边半长 {@code (162-44)/2 = 59}，
     * 在 y=±17（头像框上沿 / 兵力图标下沿）处半宽 {@code 59+sqrt(22²-17²) = 72.96}，
     * 刚好把 x=-71 的头像框和 x=±70 的图标 / 同盟头像拼图包进去。宽 +9.5%、高 +10%，都在工单的 ±10% 里。</p>
     */
    public static final int ARMY_PLATE_WIDTH_PIXELS = 162;
    public static final int ARMY_PLATE_HEIGHT_PIXELS = 44;

    /** 原版点阵字体的原始字高（牌面像素）。 */
    public static final double FONT_HEIGHT_PIXELS = 9.0;

    /** 牌面第二行小字相对字号，与 {@code NameplateRenderer.ROW2_SCALE} 同源。 */
    public static final double ROW2_TEXT_SCALE = 0.8;

    /** 点阵字再矮就笔画粘连、读不出来（屏幕像素）。 */
    public static final double MIN_LEGIBLE_TEXT_HEIGHT_PIXELS = 6.0;

    /**
     * 距离剔除的可读下限：牌面投影到屏幕后小于这个缩放倍数，就不画了。
     *
     * <p>推导：牌面第二行是最小的字——原版点阵字体 9 牌面像素高，乘 0.8 的行内字号（
     * {@code NameplateRenderer.ROW2_SCALE}）= 7.2 牌面像素；点阵字缩到 6 屏幕像素以下笔画就开始粘，
     * 所以要求 {@code 7.2 × scale ≥ 6}，即 {@code scale ≥ 0.833}。</p>
     *
     * <p>换算到透视段：牌面高度 = {@code PLATE_HEIGHT_PIXELS × scale}，
     * 距离 256 格以外屏幕高度按 {@code 12800/d} 走，故 {@code scale=0.833} 对应
     * {@code d ≈ 384} 格——G168 的 278 格机位屏幕高 46 像素（scale 1.15），仍在门槛之上。</p>
     */
    public static final double MIN_READABLE_SCREEN_SCALE =
            MIN_LEGIBLE_TEXT_HEIGHT_PIXELS / (FONT_HEIGHT_PIXELS * ROW2_TEXT_SCALE);

    /** 牌面形状：城市牌矩形、军队牌胶囊（左右两端半圆，不是小圆角矩形）。 */
    public enum PlateShape {

        /** 矩形：四角是直角，四角的牌底色顶到外接框边上。 */
        RECTANGLE(PLATE_WIDTH_PIXELS, PLATE_HEIGHT_PIXELS),

        /** 胶囊：上下两条直边 + 左右两个半圆，半圆半径 = 半高。 */
        CAPSULE(ARMY_PLATE_WIDTH_PIXELS, ARMY_PLATE_HEIGHT_PIXELS);

        private final double width;
        private final double height;

        PlateShape(int width, int height) {
            this.width = width;
            this.height = height;
        }

        public double width() {
            return width;
        }

        public double height() {
            return height;
        }

        public double halfWidth() {
            return width / 2.0;
        }

        public double halfHeight() {
            return height / 2.0;
        }

        /** 两端半圆的半径（矩形没有圆角，返回 0）。 */
        public double cornerRadius() {
            return this == CAPSULE ? height / 2.0 : 0.0;
        }

        /**
         * 局部坐标 y（原点牌面中心、y 朝下）处的半宽，也就是这一行形状真正铺到哪儿。
         *
         * <p>矩形整列都是半宽；胶囊按两端半圆的方程收口：
         * {@code (width-height)/2 + sqrt(r² - y²)}，到 {@code |y| = r}（上下边）只剩直边半长。</p>
         *
         * @param y 局部 y（牌面像素）
         * @return 该行的半宽；{@code |y|} 超出牌高时返回 0（形状外面）
         */
        public double halfWidthAt(double y) {
            double half = halfHeight();
            if (Math.abs(y) > half) {
                return 0.0;
            }
            if (this == RECTANGLE) {
                return halfWidth();
            }
            return capsuleHalfWidth(halfWidth(), cornerRadius(), y);
        }

        /** 局部坐标点是否落在形状里（给单测和像素判据用）。 */
        public boolean contains(double x, double y) {
            return Math.abs(x) <= halfWidthAt(y);
        }
    }

    /** 城名按 1.5 倍绘制（默认点阵字只有 9 个牌面像素高，放大后才看得清汉字笔画）。 */
    public static final float NAME_TEXT_SCALE = 1.5F;

    /** 同屏最多几块牌（工单 §3.2：超出按人口取前 120）。 */
    public static final int MAX_PLATES = 120;

    private NameplateLayout() {}

    /**
     * 胶囊（上下两条直边 + 左右两个半圆）在局部 y 处的半宽：
     * {@code (halfWidth - radius) + sqrt(radius² - y²)}，直边半长 + 圆弧在这一行的弦长。
     *
     * <p>形状常量走 {@link PlateShape#halfWidthAt(double)}，这里这份是给渲染器按像素切片时用的
     * 参数化版本，两边共用同一个公式，单测直接测这个。</p>
     *
     * @param halfWidth 胶囊外接框的半宽（含两端半圆）
     * @param radius 两端半圆的半径（= 外接框半高）
     * @param y 局部 y（牌面像素，原点在中心）
     * @return 该行的半宽；{@code |y| > radius} 返回 0
     */
    public static double capsuleHalfWidth(double halfWidth, double radius, double y) {
        if (radius <= 0.0 || Math.abs(y) > radius) {
            return 0.0;
        }
        return (halfWidth - radius) + Math.sqrt(Math.max(0.0, radius * radius - y * y));
    }

    /**
     * 带滞回的模式切换：已经在正交段时门槛低一点，没进的时候门槛高一点。
     *
     * @param current 上一帧的模式
     * @param pitchDegrees 相机俯角（0 = 平视，90 = 正下方看）
     */
    public static Mode nextMode(Mode current, double pitchDegrees) {
        if (current == Mode.ORTHO) {
            return pitchDegrees < PITCH_LEAVE_ORTHO_DEGREES ? Mode.PERSPECTIVE : Mode.ORTHO;
        }
        return pitchDegrees >= PITCH_ENTER_ORTHO_DEGREES ? Mode.ORTHO : Mode.PERSPECTIVE;
    }

    /**
     * 一格像素在世界里有多大。
     *
     * <p>两段都按「距离越远世界尺寸越大」走，这样屏幕占比基本不变：正交段<b>不封顶</b>
     * （飞多高都读得清），透视段封顶（{@link #PERSPECTIVE_MAX_FACTOR} 倍），再远就在屏幕上变小。</p>
     */
    public static double worldPerPixel(double distance, Mode mode, double baseWorldPerPixel) {
        double distanceFactor = Math.max(distance, MIN_DISTANCE_FACTOR * REFERENCE_DISTANCE) / REFERENCE_DISTANCE;
        if (mode == Mode.PERSPECTIVE) {
            distanceFactor = Math.min(distanceFactor, PERSPECTIVE_MAX_FACTOR);
        }
        return baseWorldPerPixel * distanceFactor;
    }

    /**
     * 牌面「打底」大小：让距离 {@link #REFERENCE_DISTANCE} 格时 1 个牌面像素正好是
     * {@link #SCREEN_SCALE} 个屏幕像素。
     *
     * <p>屏幕像素/格 = 屏幕高 / (2 × 距离 × tan(fov/2))，所以 1 格 = 这么多个牌面像素；
     * 两个参数都从当前帧的投影矩阵与帧缓冲尺寸来，换分辨率、改 FOV 都自动跟着走。</p>
     *
     * @param tanHalfFovY {@code 1 / projection.m11()}，正切值的倒数
     * @param framebufferHeight 帧缓冲高度（物理像素）
     */
    public static double baseWorldPerPixel(double tanHalfFovY, int framebufferHeight) {
        if (!(tanHalfFovY > 0.0) || framebufferHeight <= 0) {
            return 1.0;
        }
        return 2.0 * REFERENCE_DISTANCE * tanHalfFovY / framebufferHeight * SCREEN_SCALE;
    }

    /**
     * 把「右 / 下 / 法线 + 每像素世界尺寸」拼成 4×4 矩阵：列 0 = right、列 1 = down、列 2 = normal，
     * 三个基向量都乘上 {@code scale}（每牌面像素多少格）。
     *
     * <p>于是 local(1,0,0) 落在 right 方向、local(0,1,0) 落在 down 方向、local(0,0,1) 落在 normal 方向，
     * 牌面就是 132×34 个像素的横牌，跟着相机转。</p>
     *
     * <p><b>坑：</b>{@code Matrix4f(m00, m01, m02, m03, m10, ...)} 的参数是<b>按列</b>给的
     * （m01 是「第 0 列第 1 行」，不是第一行第二列）。所以前三组参数写列 0 的 x/y/z，
     * 也就是 right 的三个分量；写成「行」就是基向量矩阵的转置，牌面会被拧成一条斜的窄条，
     * 而且只有在相机轴正好对齐世界轴（比如正俯视）时才看不出毛病。</p>
     */
    public static Matrix4f basisMatrix(Vector3f right, Vector3f down, Vector3f normal, float scale) {
        return new Matrix4f(
                right.x * scale, right.y * scale, right.z * scale, 0F,
                down.x * scale, down.y * scale, down.z * scale, 0F,
                normal.x * scale, normal.y * scale, normal.z * scale, 0F,
                0F, 0F, 0F, 1F);
    }

    /** 一块待选的牌子。{@code onScreen} 由渲染器投影算好（纯数学这边不碰相机）。 */
    public record Candidate(int kind, int id, double distance, int population,
                            boolean selected, boolean onScreen) {}

    /** 先按「选中 → 人口多 → 距离近」排，决定谁能挤进 120 个名额。 */
    private static final Comparator<Candidate> RANK = Comparator
            .comparing(Candidate::selected).reversed()
            .thenComparing(Comparator.comparingInt(Candidate::population).reversed())
            .thenComparingDouble(Candidate::distance)
            .thenComparingInt(Candidate::id);

    /** 画的时候从远到近（近的后画盖住远的），选中的那块永远最后一个画。 */
    private static final Comparator<Candidate> DRAW_ORDER = Comparator
            .comparing(Candidate::selected)
            .thenComparing(Comparator.comparingDouble(Candidate::distance).reversed());

    /**
     * 挑出这一帧真要画的牌子，并按绘制顺序（远 → 近，选中的最后）排好。
     *
     * <p>规则（工单 §3.2）：屏幕外的一律不画；透视段再加距离上限；剩下按人口取前
     * {@link #MAX_PLATES} 块。选中的那块即使人口垫底也一定留着。</p>
     */
    public static List<Candidate> choose(List<Candidate> candidates, Mode mode) {
        List<Candidate> visible = new ArrayList<>(candidates.size());
        for (Candidate candidate : candidates) {
            if (candidate == null || !candidate.onScreen()) {
                continue;
            }
            if (mode == Mode.PERSPECTIVE && candidate.distance() > MAX_PERSPECTIVE_DISTANCE) {
                continue;
            }
            visible.add(candidate);
        }
        visible.sort(RANK);

        List<Candidate> chosen = new ArrayList<>(Math.min(visible.size(), MAX_PLATES + 1));
        // 选中的那块先占名额：人口垫底也不能被挤掉
        for (Candidate candidate : visible) {
            if (candidate.selected()) {
                chosen.add(candidate);
            }
        }
        for (Candidate candidate : visible) {
            if (!candidate.selected() && chosen.size() < MAX_PLATES) {
                chosen.add(candidate);
            }
        }
        chosen.sort(DRAW_ORDER);
        return chosen;
    }

    /** 一块牌在屏幕上的矩形：中心点 + 宽高（屏幕像素）。 */
    public record ScreenBox(int kind, int id, double centerX, double centerY,
                            double width, double height, int rank, boolean selected) {}

    /** 避让结果：offsetY 是屏幕像素，正 = 往下挪；被丢弃的牌不出现在结果里。 */
    public record Placement(ScreenBox box, double offsetY) {}

    /** 屏幕上的一点（左上角原点，y 向下），单位与调用方给的分辨率一致。 */
    public record ScreenPoint(double screenX, double screenY) {}

    /**
     * 正交投影口径：视图空间里「相机右边 / 相机上方」的偏移 → 屏幕像素。
     *
     * <p>为什么要有这一份：透视投影下屏幕位置和深度强相关，{@code ScreenProjector} 那套
     * （除以 {@code depth * tan(fov/2)}）是对的；正交下来多少格就是多少格，再也不除深度，
     * 拿透视口径去投会把牌算到屏幕外（G127 的实测：city1 在 y=240 被算成屏幕 x=-46，
     * 明明看得见却被当成出屏丢掉）。</p>
     *
     * <p>{@code halfHeight} 必须和 {@code ProjectionMorph.ortho} 用同一份（即
     * {@code ProjectionMorph.viewHalfHeight}），{@code aspect} = 宽 / 高；屏幕位置
     * {@code = 中心 + (偏移 / 半宽半高) × 半屏}，不做任何深度缩放。</p>
     */
    public static ScreenPoint orthoProject(double offsetRight, double offsetUp,
            double halfHeight, double aspect, int screenWidth, int screenHeight) {
        double safeHalfHeight = Math.max(1.0E-6, halfHeight);
        double safeAspect = aspect > 1.0E-6 ? aspect : 1.0;
        double halfWidth = safeHalfHeight * safeAspect;
        double ndcX = offsetRight / halfWidth;
        double ndcY = offsetUp / safeHalfHeight;
        return new ScreenPoint((ndcX + 1.0) * 0.5 * screenWidth, (1.0 - ndcY) * 0.5 * screenHeight);
    }

    /**
     * 一块牌在屏幕上的矩形是否和屏幕相交（只要压到一点就算看得见）。
     *
     * <p>和 {@link #avoidOverlaps} 吃的是同一份 {@link ScreenBox}，所以「算不算在屏内」
     * 与「能不能摆得下」不会各说各话。</p>
     */
    public static boolean boxTouchesScreen(ScreenBox box, int screenWidth, int screenHeight) {
        if (box == null) {
            return false;
        }
        double halfWidth = box.width() * 0.5;
        double halfHeight = box.height() * 0.5;
        return box.centerX() + halfWidth >= 0.0 && box.centerX() - halfWidth <= screenWidth
                && box.centerY() + halfHeight >= 0.0 && box.centerY() - halfHeight <= screenHeight;
    }

    /** 垂直错开时两块牌之间至少留的间距（屏幕像素）。 */
    private static final double OVERLAP_GAP = 2.0;
    /** 每块牌最多上下试几档（挪太远就和城对不上了）。 */
    private static final int MAX_AVOID_STEPS = 3;
    /** 牌离屏幕边缘至少留的边距（屏幕像素）。 */
    private static final double SCREEN_MARGIN = 4.0;

    /**
     * 屏幕空间重叠避让：只上下错开，不左右挪。
     *
     * <p>优先级：选中的牌永远第一；其余按 {@code rank}（城=人口，军队=兵力）从大到小，
     * 再按离屏幕中心近的优先，最后按 {@code id} 小的优先。按优先级依次摆放，每块先试原位；
     * 被已摆好的牌压住就依次试 +1 步、-1 步、+2 步、-2 步、+3 步、-3 步（步长 = 该牌高度 + 2px）。
     * 任何候选位置都必须让牌完整落在屏幕内（留 4px 边距）；所有位置都不行就<b>不画</b>，
     * 绝不留叠字。矩形相交判定留 2px 余量（贴边不算压）。</p>
     *
     * <p>输出顺序与输入顺序一致（渲染层仍按原来的远→近顺序画），被丢弃的牌不出现在结果里。
     * 选中的牌永远不挪（offsetY = 0）、永远不丢。</p>
     */
    public static List<Placement> avoidOverlaps(List<ScreenBox> boxes, int screenWidth, int screenHeight) {
        if (boxes == null || boxes.isEmpty()) {
            return List.of();
        }
        int count = boxes.size();
        double screenCenterX = screenWidth / 2.0;
        double screenCenterY = screenHeight / 2.0;
        Comparator<ScreenBox> priority = Comparator
                .comparing(ScreenBox::selected).reversed()
                .thenComparing(Comparator.comparingInt(ScreenBox::rank).reversed())
                .thenComparingDouble(box -> sq(box.centerX() - screenCenterX) + sq(box.centerY() - screenCenterY))
                .thenComparingInt(ScreenBox::id);

        List<Integer> order = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            if (boxes.get(i) != null) {
                order.add(i);
            }
        }
        order.sort((a, b) -> priority.compare(boxes.get(a), boxes.get(b)));

        boolean[] placed = new boolean[count];
        double[] offsets = new double[count];
        for (int index : order) {
            ScreenBox box = boxes.get(index);
            if (box.selected()) {
                // 选中的永远不挪、永远不丢：原位就是唯一位置
                placed[index] = true;
                offsets[index] = 0.0;
                continue;
            }
            double step = box.height() + OVERLAP_GAP;
            for (int attempt = 0; attempt <= MAX_AVOID_STEPS * 2; attempt++) {
                double offset = attempt == 0 ? 0.0 : candidateOffset(attempt, step);
                if (!insideScreen(box, offset, screenWidth, screenHeight)) {
                    continue;
                }
                if (!collides(box, offset, boxes, placed, offsets)) {
                    placed[index] = true;
                    offsets[index] = offset;
                    break;
                }
            }
        }

        List<Placement> placements = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            if (placed[i]) {
                placements.add(new Placement(boxes.get(i), offsets[i]));
            }
        }
        return placements;
    }

    /** attempt 1..6 → +1 步、-1 步、+2 步、-2 步、+3 步、-3 步。 */
    private static double candidateOffset(int attempt, double step) {
        int magnitude = (attempt + 1) / 2;
        return attempt % 2 == 1 ? magnitude * step : -magnitude * step;
    }

    private static boolean insideScreen(ScreenBox box, double offsetY, int screenWidth, int screenHeight) {
        double left = box.centerX() - box.width() / 2.0;
        double right = box.centerX() + box.width() / 2.0;
        double top = box.centerY() + offsetY - box.height() / 2.0;
        double bottom = box.centerY() + offsetY + box.height() / 2.0;
        return left >= SCREEN_MARGIN && right <= screenWidth - SCREEN_MARGIN
                && top >= SCREEN_MARGIN && bottom <= screenHeight - SCREEN_MARGIN;
    }

    /** 和已摆好的牌比：两个方向都压住超过 2px 才算「压」，贴边不算。 */
    private static boolean collides(ScreenBox box, double offsetY, List<ScreenBox> boxes,
            boolean[] placed, double[] offsets) {
        for (int i = 0; i < boxes.size(); i++) {
            if (!placed[i]) {
                continue;
            }
            ScreenBox other = boxes.get(i);
            double dx = Math.abs(box.centerX() - other.centerX());
            double dy = Math.abs(box.centerY() + offsetY - other.centerY() - offsets[i]);
            double limitX = (box.width() + other.width()) / 2.0 - OVERLAP_GAP;
            double limitY = (box.height() + other.height()) / 2.0 - OVERLAP_GAP;
            if (dx < limitX && dy < limitY) {
                return true;
            }
        }
        return false;
    }

    private static double sq(double value) {
        return value * value;
    }
}