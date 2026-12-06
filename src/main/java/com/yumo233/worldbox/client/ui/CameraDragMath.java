package com.yumo233.worldbox.client.ui;

/**
 * 鼠标位移 → 相机位移的纯换算（工单 §4 / ADR 0013 修订版 §3）。
 *
 * <p>这个类里<b>没有</b> {@code Minecraft}、没有事件、没有状态，只有 double 进 double 出，
 * 所以能直接拿 JUnit 钉死数值；实机路径由 {@link SandboxCameraController} 调用。</p>
 *
 * <p>只算<b>平移</b>：ADR 0013 二次修订后沙盘里禁止转头（pitch 恒 90°、yaw 锁死），
 * 所以这里没有、也不该有「转多少度」的换算。左右键拖拽走同一条平移公式。</p>
 *
 * <h2>坐标系</h2>
 * <p>屏幕像素的 x 向右、y 向下（GLFW 的 {@code xpos()/ypos()} 同向）。世界是 Minecraft 的
 * zyx 右手系：yaw 0 朝 +Z（南），yaw 90 朝 -X（西），跟 {@code NameplateLayout} 用的那套一致。
 * 玩家朝向 {@code forward = (-sin yaw, cos yaw)}（只取 XZ 平面），屏幕右方
 * {@code right = forward × up = (-cos yaw, -sin yaw)}，正俯视（pitch = 90°）时屏幕上方的地面方向
 * 就是 {@code forward}。</p>
 *
 * <h2>为什么「相机反向走」</h2>
 * <p>要的是「抓住地面拖」的观感：鼠标往右，地面就往右走。地面在屏幕上的位置
 * {@code screenRight = dot(P - camera, right)}，地面点 P 不动，所以相机必须往
 * {@code -right} 方向挪同样的世界距离。纵向同理（俯视时屏幕上方 = {@code forward}）。</p>
 *
 * <h2>每像素多少格</h2>
 * <ul>
 *   <li>正交段：世界半高 {@code halfHeight} 铺满半个屏幕高，所以
 *       {@code worldPerPixel = 2 * halfHeight / 屏幕高(像素)}；</li>
 *   <li>透视段：焦平面的半高是 {@code distanceToFocus * tan(fovY / 2)}，同理得到
 *       {@code worldPerPixel = 2 * distanceToFocus * tan(fovY / 2) / 屏幕高(像素)}。</li>
 * </ul>
 * <p>纵向再除以 {@code sin(pitch)}：屏幕往上挪一个像素，在地面上要走
 * {@code 1 / sin(pitch)} 个「每像素格数」才追得平（俯视 90° 时系数是 1）。</p>
 */
public final class CameraDragMath {

    /** 按下到松开的直线位移小于这个值（屏幕像素）算「点一下」，不算拖拽（工单 §4）。 */
    public static final double CLICK_PIXEL_THRESHOLD = 4.0;

    /**
     * {@code 1 / sin(pitch)} 的上限保护：pitch 接近 0（平视/抬头）时地面在无穷远处，
     * 夹到 sin >= 0.2（约 11.5°）免得拖一下飞出几万格。
     */
    private static final double MIN_SIN_PITCH = 0.2;

    private CameraDragMath() {
    }

    /**
     * 一次拖拽换算出来的相机平移（只动 XZ，绝不碰 Y / yaw / pitch）。
     *
     * @param dx 世界 X 方向要挪多少格
     * @param dz 世界 Z 方向要挪多少格
     * @param worldPerPixel 本次用的每像素格数（正交 / 透视不同，调试打印要用）
     */
    public record GroundDelta(double dx, double dz, double worldPerPixel) {
    }

    /**
     * 屏幕像素位移 → 相机在世界 XZ 上的位移。
     *
     * @param dxPixels        鼠标横向位移，<b>窗口像素</b>（未除 GUI 缩放），右为正
     * @param dyPixels        鼠标纵向位移，<b>窗口像素</b>，下为正
     * @param guiScale        GUI 缩放（{@code Window#getGuiScale()}），和 {@code screenHeightGui} 一起还原窗口像素高
     * @param halfHeight      正交段世界半高（{@code ProjectionMorph.viewHalfHeight}），透视段忽略
     * @param pitchDegrees    当前俯仰（度），只影响纵向的 {@code 1 / sin(pitch)} 系数
     * @param yawDegrees      当前 yaw（度），把屏幕方向转到世界 XZ
     * @param distanceToFocus 相机到地面交点的距离（透视段用；取不到就给相机离地高度）
     * @param screenHeightGui GUI 缩放后的屏幕高（{@code Window#getGuiScaledHeight()}）
     * @param fovYDegrees     纵向 fov（度），透视段用
     * @param ortho           这一帧画面是不是正交（{@code ViewState#orthoWeight()} 满 1 且没被排障开关关掉）
     * @return 相机该挪的世界位移
     */
    public static GroundDelta worldDelta(double dxPixels, double dyPixels, double guiScale,
            double halfHeight, double pitchDegrees, double yawDegrees, double distanceToFocus,
            double screenHeightGui, double fovYDegrees, boolean ortho) {
        double screenHeightPixels = Math.max(1.0, screenHeightGui) * Math.max(1.0e-6, guiScale);
        double perPixel = worldPerPixel(halfHeight, distanceToFocus, fovYDegrees, screenHeightPixels, ortho);
        double sinPitch = Math.max(MIN_SIN_PITCH, Math.abs(Math.sin(Math.toRadians(pitchDegrees))));
        double verticalPerPixel = perPixel / sinPitch;

        double yawRadians = Math.toRadians(yawDegrees);
        double cosYaw = Math.cos(yawRadians);
        double sinYaw = Math.sin(yawRadians);

        // 横向：相机往 -right 走；right = (-cos yaw, -sin yaw) → -right = (cos yaw, sin yaw)
        // 纵向：相机往 +forward 走（俯视时屏幕上方的地面方向）；forward = (-sin yaw, cos yaw)
        double dxWorld = dxPixels * perPixel * cosYaw - dyPixels * verticalPerPixel * sinYaw;
        double dzWorld = dxPixels * perPixel * sinYaw + dyPixels * verticalPerPixel * cosYaw;
        return new GroundDelta(dxWorld, dzWorld, perPixel);
    }

    /**
     * 每屏幕像素多少格。
     *
     * @param screenHeightPixels 窗口高度（真正的物理像素，不是 GUI 缩放后的）
     */
    public static double worldPerPixel(double halfHeight, double distanceToFocus, double fovYDegrees,
            double screenHeightPixels, boolean ortho) {
        double screen = Math.max(1.0, screenHeightPixels);
        double halfExtent;
        if (ortho) {
            halfExtent = Math.max(1.0e-3, halfHeight);
        } else {
            double fov = Math.max(1.0, Math.min(179.0, fovYDegrees));
            halfExtent = Math.max(0.0, distanceToFocus) * Math.tan(Math.toRadians(fov) * 0.5);
        }
        return 2.0 * halfExtent / screen;
    }

    /**
     * 从投影矩阵的 {@code m11} 反解**真正在用的**竖直视角（度）。
     *
     * <p>{@code m11 = 1 / tan(fovY/2)}（透视），所以 {@code fovY = 2 * atan(1 / m11)}。
     * 为什么不用 {@code options.fov()}：那是滑块上的数字，原版会按效果、速度、窗口宽高比
     * 再改一刀，实际投影经常不等于滑块值（实测滑块 70° 时活投影是 77°）。截图动的是活投影，
     * 「拖 N 像素画面挪 N 像素」就必须跟着活投影算。</p>
     *
     * @param m11             活投影矩阵的 {@code m11}
     * @param fallbackDegrees 反解不出来（正交、退化矩阵）时用的兜底视角
     */
    public static double fovYFromProjectionM11(double m11, double fallbackDegrees) {
        if (!(m11 > 1.0e-6) || !Double.isFinite(m11)) {
            return fallbackDegrees;
        }
        double fov = 2.0 * Math.toDegrees(Math.atan(1.0 / m11));
        if (!Double.isFinite(fov) || fov < 1.0 || fov > 179.0) {
            return fallbackDegrees;
        }
        return fov;
    }

    /**
     * 相机到地面交点的距离：{@code (相机高 - 海平面) / sin(pitch)}。
     *
     * <p>地面按海平面算（和 {@code ProjectionMorph.viewHalfHeight} 一个口径），不查真地形——
     * 拖拽只要跟手，差一两格无所谓。抬头到看不到地面时 {@code sin} 被夹到 0.2，
     * 距离变大但仍有限（不会把平移变成 0，拖拽不会「死掉」）。</p>
     */
    public static double focusDistance(double cameraY, double seaLevel, double pitchDegrees) {
        double sinPitch = Math.max(MIN_SIN_PITCH, Math.abs(Math.sin(Math.toRadians(pitchDegrees))));
        return Math.max(0.0, cameraY - seaLevel) / sinPitch;
    }

    /**
     * 按下到松开的直线位移算不算拖拽（{@code >= 4.0} 像素算拖，严格小于算点）。
     */
    public static boolean isDrag(double dxPixels, double dyPixels) {
        return Math.hypot(dxPixels, dyPixels) >= CLICK_PIXEL_THRESHOLD;
    }

    /**
     * 窗口像素 → GUI 缩放坐标（{@link ScreenProjector} 全程用 GUI 坐标，鼠标事件给的是窗口像素）。
     *
     * <p>窗口尺寸为 0（最小化、初始化那一瞬）时原样返回：宁可当作已经在 GUI 坐标里，
     * 也不要乘出一个 0 把点击扔到屏幕左上角。</p>
     */
    public static double windowToGui(double windowPixels, int guiScaledPixels, int screenPixels) {
        if (guiScaledPixels <= 0 || screenPixels <= 0) {
            return windowPixels;
        }
        return windowPixels * guiScaledPixels / (double) screenPixels;
    }

    /** GUI 缩放坐标 → 窗口像素（{@link #windowToGui} 的逆；窗口尺寸为 0 时原样返回）。 */
    public static double guiToWindow(double guiPixels, int guiScaledPixels, int screenPixels) {
        if (guiScaledPixels <= 0 || screenPixels <= 0) {
            return guiPixels;
        }
        return guiPixels * screenPixels / (double) guiScaledPixels;
    }
}
