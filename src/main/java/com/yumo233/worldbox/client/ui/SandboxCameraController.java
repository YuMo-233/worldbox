package com.yumo233.worldbox.client.ui;

import com.mojang.logging.LogUtils;
import com.yumo233.worldbox.client.ProjectionMorph;
import com.yumo233.worldbox.client.ViewState;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sandbox.SandboxParams;

import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;

import org.slf4j.Logger;

/**
 * 沙盘相机姿态的唯一维护者（工单 §2 / §3 / §5，ADR 0013）。
 *
 * <p>手里攥着三样东西，每帧集中往玩家身上写：</p>
 * <ol>
 *   <li><b>鼠标是不是自由的</b>：进沙盘就 {@code releaseMouse()}；原版想抓回去由
 *       {@code MouseHandlerMixin} 拦着，这里再兜一层（关界面、换窗口回来都可能触发抓取）。
 *       退出沙盘时把鼠标抓回去，恢复原版。</li>
 *   <li><b>相机离地高度</b>：滚轮一步 {@code max(0.5, 当前高度 * 0.08)} 格，夹在
 *       {@code 海平面 + 2} 到 {@code 海平面 + 2048 / tan(fovY / 2)}（即正交半高不超过
 *       {@link ProjectionMorph#MAX_HALF_HEIGHT} 反解出来的相机高度）之间。只改玩家 Y，
 *       不改 fov、不改正交参数。</li>
 *   <li><b>平移与朝向</b>：左键拖平移 XZ（不动 yaw/pitch），右键拖只改 yaw
 *       （{@link CameraDragMath#yawDelta}）。真正读鼠标位置的是
 *       {@link SandboxInputHandler}，它只把像素位移交过来。</li>
 * </ol>
 *
 * <p>高度变化怎么喂给状态机：{@code ViewStateClient} 每帧拿相机 Y 调
 * {@link ViewState#update}，所以滚轮只改 Y，判定逻辑一个字没动；为了「滚到底立刻落进近景」，
 * 跨过阈值时额外用既有调试入口 {@link ViewState#force} 起渐变（不停留 400 ms），
 * 渐变结束（{@code phase()} 到位且不在过渡）就 {@link ViewState#clearForce()} 交回自动。</p>
 *
 * <p>这里<b>不碰</b> {@code camera.setRotation}：俯仰由 {@code OverviewCameraLock}
 * 每帧钉 90°，yaw 与位置写玩家实体，原版相机路径（{@code Camera#setup} 读实体眼睛位置与朝向）
 * 自然跟着走。</p>
 */
@OnlyIn(Dist.CLIENT)
public final class SandboxCameraController {

    private static final Logger LOGGER = LogUtils.getLogger();

    /** 相机最低比海平面高多少格（工单 §3：钻不进地形）。 */
    public static final double MIN_ABOVE_SEA = 2.0;

    /** 滚轮一步占当前高度的比例（工单 §3）。 */
    public static final double STEP_RATIO = 0.08;

    /** 滚轮一步的绝对下限（格），免得贴地时滚不动。 */
    public static final double MIN_STEP = 0.5;

    /** 沙盘里被我们放开的鼠标：退出时要抓回去（只抓一次）。 */
    private static boolean releasedBySandbox;

    /** 我们借 {@link ViewState#force} 顶着的目标状态；{@code null} = 没借。 */
    private static ViewState.Phase wheelForced;

    private SandboxCameraController() {
    }

    // ------------------------------------------------------------------ 每帧

    @SubscribeEvent
    public static void onRenderFramePre(RenderFrameEvent.Pre event) {
        Minecraft minecraft = Minecraft.getInstance();
        LocalPlayer player = minecraft.player;
        if (minecraft.level == null || player == null || !SandboxDimension.isSandbox(minecraft.level)) {
            leaveSandbox(minecraft);
            return;
        }
        if (!minecraft.mouseHandler.isMouseGrabbed()) {
            releasedBySandbox = true;
        }
        // 进沙盘 / 关掉界面回来：原版会想把鼠标抓回去，这里保持自由
        if (minecraft.mouseHandler.isMouseGrabbed() && minecraft.screen == null) {
            minecraft.mouseHandler.releaseMouse();
        }
        clampHeight(minecraft, player);
        settleWheelForce();
    }

    /** 滚轮：只认沙盘、只认没有界面的时候，其余情况交还原版（快捷键、物品栏切换）。 */
    @SubscribeEvent
    public static void onMouseScrolling(InputEvent.MouseScrollingEvent event) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.screen != null || !active(minecraft)) {
            return;
        }
        double delta = event.getScrollDeltaY();
        if (delta == 0.0D) {
            return;
        }
        event.setCanceled(true);
        scrollStep(delta > 0.0D ? 1.0D : -1.0D);
    }

    // ------------------------------------------------------------------ 高度

    /**
     * 滚轮一步。
     *
     * @param direction {@code +1} 抬高、{@code -1} 压低（工单 §3：滚轮上=升、下=降）
     */
    public static void scrollStep(double direction) {
        Minecraft minecraft = Minecraft.getInstance();
        LocalPlayer player = minecraft.player;
        if (player == null || !active(minecraft) || direction == 0.0D) {
            return;
        }
        int seaLevel = SandboxParams.get().seaLevel();
        double fovY = minecraft.options.fov().get();
        double eyeY = player.getEyeY();
        double relative = eyeY - seaLevel;
        double step = Math.max(MIN_STEP, relative * STEP_RATIO);
        double target = clampCameraY(eyeY + Math.signum(direction) * step, seaLevel, fovY);
        double moved = target - eyeY;
        if (moved != 0.0D) {
            player.setPos(player.getX(), player.getY() + moved, player.getZ());
        }
        double afterRelative = player.getEyeY() - seaLevel;
        feedImmediatePhase(afterRelative);
        LOGGER.info("[worldbox] 滚轮 dir={} 相机高度={} 离海平面={} 步长={} fov={}",
                String.format(java.util.Locale.ROOT, "%.0f", Math.signum(direction)),
                fmt(player.getEyeY()), fmt(afterRelative), fmt(step), fmt(fovY));
    }

    /** 相机 Y 下限：海平面 + 2 格。 */
    public static double minCameraY(int seaLevel) {
        return seaLevel + MIN_ABOVE_SEA;
    }

    /** 相机 Y 上限：{@code halfHeight = 2048} 反解出来的高度（不改 fov，纯反解）。 */
    public static double maxCameraY(int seaLevel, double fovYDegrees) {
        double fov = Math.max(1.0D, Math.min(179.0D, fovYDegrees));
        double tanHalf = Math.max(1.0e-3D, Math.tan(Math.toRadians(fov) * 0.5D));
        return seaLevel + ProjectionMorph.MAX_HALF_HEIGHT / tanHalf;
    }

    public static double clampCameraY(double cameraY, int seaLevel, double fovYDegrees) {
        double min = minCameraY(seaLevel);
        double max = Math.max(min, maxCameraY(seaLevel, fovYDegrees));
        return Math.max(min, Math.min(max, cameraY));
    }

    /** 每帧把相机高度夹回 [海平面+2, 半高 2048 反解高度]（WASD 上下飞也一样）。 */
    private static void clampHeight(Minecraft minecraft, LocalPlayer player) {
        int seaLevel = SandboxParams.get().seaLevel();
        double eyeY = player.getEyeY();
        double clamped = clampCameraY(eyeY, seaLevel, minecraft.options.fov().get());
        if (clamped != eyeY) {
            player.setPos(player.getX(), player.getY() + (clamped - eyeY), player.getZ());
        }
    }

    /**
     * 把新高度喂给状态机的既有判定：跨过阈值就借 {@code force} 立刻起渐变（不等 400 ms 停留），
     * 判定阈值本身仍由 {@link ViewState#update} 按当前相机高度算。
     */
    private static void feedImmediatePhase(double relative) {
        ViewState state = ViewState.get();
        ViewState.Phase wanted;
        if (relative > state.overviewAbove()) {
            wanted = ViewState.Phase.OVERVIEW;
        } else if (relative < state.nearBelow()) {
            wanted = ViewState.Phase.NEAR;
        } else {
            return;
        }
        if (wanted == state.phase() && !state.transitioning()) {
            return;
        }
        state.force(wanted);
        wheelForced = wanted;
    }

    /** 渐变走完就把 force 还回去，状态机回到按高度自动判定。 */
    private static void settleWheelForce() {
        if (wheelForced == null) {
            return;
        }
        ViewState state = ViewState.get();
        if (state.transitioning() || state.phase() != wheelForced) {
            return;
        }
        if (state.forced() == wheelForced) {
            state.clearForce();
        }
        wheelForced = null;
    }

    // ------------------------------------------------------------------ 平移 / 转向

    /** 左键拖：相机在地面平面上跟手走，只动 XZ。 */
    public static void panPixels(double dxPixels, double dyPixels) {
        Minecraft minecraft = Minecraft.getInstance();
        LocalPlayer player = minecraft.player;
        if (player == null || !active(minecraft)) {
            return;
        }
        if (Math.abs(dxPixels) < 1.0e-6D && Math.abs(dyPixels) < 1.0e-6D) {
            return;
        }
        int seaLevel = SandboxParams.get().seaLevel();
        double fovY = minecraft.options.fov().get();
        Camera mainCamera = minecraft.gameRenderer.getMainCamera();
        double cameraY = mainCamera.getPosition().y;
        boolean ortho = !ProjectionMorph.isOrthoDisabled()
                && ViewState.get().orthoWeight() >= 1.0F;
        float halfHeight = ProjectionMorph.viewHalfHeight(cameraY, seaLevel, fovY);
        double pitch = player.getXRot();
        double yaw = player.getYRot();
        double focus = CameraDragMath.focusDistance(cameraY, seaLevel, pitch);
        CameraDragMath.GroundDelta delta = CameraDragMath.worldDelta(
                dxPixels, dyPixels, minecraft.getWindow().getGuiScale(),
                halfHeight, pitch, yaw, focus,
                minecraft.getWindow().getGuiScaledHeight(), fovY, ortho);
        player.setPos(player.getX() + delta.dx(), player.getY(), player.getZ() + delta.dz());
    }

    /** 右键拖：只转 yaw，俯仰一律不碰。 */
    public static void yawPixels(double dxPixels) {
        Minecraft minecraft = Minecraft.getInstance();
        LocalPlayer player = minecraft.player;
        if (player == null || !active(minecraft)) {
            return;
        }
        if (Math.abs(dxPixels) < 1.0e-6D) {
            return;
        }
        float yaw = player.getYRot() + (float) CameraDragMath.yawDelta(dxPixels);
        player.setYRot(yaw);
        player.yRotO = yaw;
    }

    // ------------------------------------------------------------------ 进出沙盘

    /** 退出沙盘：鼠标抓回去（只做一次），滚轮借的 force 还掉，状态机恢复原版行为。 */
    private static void leaveSandbox(Minecraft minecraft) {
        if (releasedBySandbox) {
            releasedBySandbox = false;
            if (minecraft.screen == null && minecraft.level != null && minecraft.isWindowActive()
                    && !minecraft.mouseHandler.isMouseGrabbed()) {
                minecraft.mouseHandler.grabMouse();
            }
        }
        if (wheelForced != null) {
            if (ViewState.get().forced() == wheelForced) {
                ViewState.get().clearForce();
            }
            wheelForced = null;
        }
    }

    // ------------------------------------------------------------------ 查询

    /** 只有「沙盘维度 + 有玩家」才由本类接管鼠标与滚轮。 */
    public static boolean active(Minecraft minecraft) {
        return minecraft.level != null && minecraft.player != null
                && SandboxDimension.isSandbox(minecraft.level);
    }

    /** 相机（眼睛）高度，调试打印用。 */
    public static double cameraHeight(Minecraft minecraft) {
        return minecraft.player == null ? Double.NaN : minecraft.player.getEyeY();
    }

    private static String fmt(double value) {
        return String.format(java.util.Locale.ROOT, "%.2f", value);
    }
}
