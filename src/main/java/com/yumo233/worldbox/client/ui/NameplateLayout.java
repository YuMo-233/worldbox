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
    public static final int PLATE_WIDTH_PIXELS = 132;
    public static final int PLATE_HEIGHT_PIXELS = 34;

    /** 同屏最多几块牌（工单 §3.2：超出按人口取前 120）。 */
    public static final int MAX_PLATES = 120;

    private NameplateLayout() {}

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
}