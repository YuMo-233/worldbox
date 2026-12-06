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
import net.neoforged.neoforge.client.event.ViewportEvent;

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
 *   <li><b>平移</b>：左右键拖拽走同一条平移路径（{@link CameraDragMath#worldDelta}），
 *       只动 XZ，绝不碰朝向。真正读鼠标位置的是 {@link SandboxInputHandler}，
 *       它只把像素位移交过来。</li>
 * </ol>
 *
 * <p>高度变化怎么喂给状态机：{@code ViewStateClient} 每帧拿相机 Y 调
 * {@link ViewState#update}，所以滚轮只改 Y，判定逻辑一个字没动；为了「滚到底立刻落进近景」，
 * 跨过阈值时额外用既有调试入口 {@link ViewState#force} 起渐变（不停留 400 ms），
 * 渐变结束（{@code phase()} 到位且不在过渡）就 {@link ViewState#clearForce()} 交回自动。</p>
 *
 * <p>这里<b>不碰</b> {@code camera.setRotation}：朝向锁死在
 * {@link #onComputeCameraAngles}（{@code Camera#setup} 里那一次角度计算，所有路径
 * ——鼠标、{@code /tp}、别的 mixin——都要过它），pitch 恒 90°、yaw 恒等于进沙盘那帧的值；
 * 玩家实体的 yaw/pitch 每帧也按同一个值写回去，WASD 飞行因此沿锁定朝向走。</p>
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

    /** 沙盘里钉死的俯仰（ADR 0013 二次修订：全程 90°，近景段也不放开）。 */
    public static final float LOCKED_PITCH = 90.0F;

    /** 沙盘里钉死的 yaw：进沙盘第一帧记下，之后不许变；{@code null} = 还没记。 */
    private static Float lockedYaw;

    /**
     * 进沙盘前那一刻的朝向（yaw/pitch）。退出沙盘时要还回去，否则出了沙盘还顶着
     * 俯瞰角看脚尖（工单硬约束：退出沙盒必须恢复原版）。
     */
    private static Float savedYaw;

    private static Float savedPitch;

    /** 上一次打「相机 trap」日志的时间（毫秒），免得每帧刷屏。 */
    private static long lastTrapLogMillis;

    /** trap 日志最短间隔。 */
    private static final long TRAP_LOG_INTERVAL_MILLIS = 1000L;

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
        // 进沙盘第一帧：把此刻的朝向记成锁定值（之后任何输入都不许改）
        if (lockedYaw == null) {
            lockedYaw = player.getYRot();
            savedYaw = player.getYRot();
            savedPitch = player.getXRot();
            LOGGER.info("[worldbox] 沙盒相机锁定 yaw={} pitch={}（进沙盘前朝向 yaw={} pitch={} 已记下）",
                    lockedYaw, LOCKED_PITCH, savedYaw, savedPitch);
        }
        lockPlayerRotation(player);
        // 进沙盘 / 关掉界面回来：原版会想把鼠标抓回去，这里保持自由
        if (minecraft.mouseHandler.isMouseGrabbed() && minecraft.screen == null) {
            minecraft.mouseHandler.releaseMouse();
        }
        clampHeight(minecraft, player);
        settleWheelForce();
    }

    /**
     * 相机层的朝向锁（ADR 0013 二次修订 / G-lock）。
     *
     * <p>{@code Camera#setup} 算角度时会先发 {@link ViewportEvent.ComputeCameraAngles}，我们在
     * <b>返回前</b>把 yaw/pitch 改回来 —— 这是唯一一处能兜住所有路径的地方：鼠标转头、
     * {@code /tp @s x y z yaw pitch}、别的 mod 的 mixin，改完都会在这里被夹平。</p>
     */
    @SubscribeEvent
    public static void onComputeCameraAngles(ViewportEvent.ComputeCameraAngles event) {
        Minecraft minecraft = Minecraft.getInstance();
        if (!active(minecraft)) {
            return;
        }
        // 极端时序（相机比 RenderFrameEvent.Pre 还早一帧）下 lockedYaw 可能还没记：
        // 那就把这一帧看到的 yaw 当锁定值，绝不能往 setYaw 里塞 NaN
        if (lockedYaw == null) {
            lockedYaw = event.getYaw();
        }
        float locked = lockedYaw.floatValue();
        boolean clamped = Math.abs(event.getYaw() - locked) > 1.0e-4F
                || Math.abs(event.getPitch() - LOCKED_PITCH) > 1.0e-4F;
        event.setYaw(locked);
        event.setPitch(LOCKED_PITCH);
        event.setRoll(0.0F);
        // 日志只在真的被夹过时打，且最多每秒一行，免得 60 fps 把 run 日志写爆
        if (clamped) {
            long now = System.currentTimeMillis();
            if (now - lastTrapLogMillis >= TRAP_LOG_INTERVAL_MILLIS) {
                lastTrapLogMillis = now;
                LOGGER.info("[worldbox] 沙盒相机 trap: pitch={} yaw={}", LOCKED_PITCH, locked);
            }
        }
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

    // ------------------------------------------------------------------ 平移

    /**
     * 上一帧**世界渲染**用的投影矩阵 {@code m11}（{@code ViewStateClient} 在 AFTER_SKY 抓的）。
     *
     * <p>为什么不直接读 {@code RenderSystem.getProjectionMatrix()}：输入事件到达时那一格
     * 可能已经换成 GUI 的二维正交投影（m11 ≈ 2/屏高），反解出来是 179° 这种垃圾值。
     * AFTER_SKY 那一刻单独抓一份，才是画面真正在用的数。</p>
     */
    public static volatile double worldProjectionM11 = Double.NaN;

    /** 左键 / 右键拖：相机在地面平面上跟手走，只动 XZ，朝向一律不碰。 */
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
        Camera mainCamera = minecraft.gameRenderer.getMainCamera();
        double cameraY = mainCamera.getPosition().y;
        boolean ortho = !ProjectionMorph.isOrthoDisabled()
                && ViewState.get().orthoWeight() >= 1.0F;
        // 换算必须跟着「真正在用的投影」走，不能跟滑块：原版会把选项值再改一刀
        // （实测滑块 70° 时活投影 m11 反解出 77°）。正交时 m11 = 1/halfHeight，直接读出来。
        double liveM11 = worldProjectionM11;
        if (!Double.isFinite(liveM11) || liveM11 <= 1.0e-6 || liveM11 > 8.0) {
            // 还没抓到（进沙盘第一帧前）或值不像投影矩阵：退回滑块值，行为与改前一致
            liveM11 = Double.NaN;
        }
        double fovY;
        float halfHeight;
        if (ortho && liveM11 > 1.0e-6 && liveM11 < 0.2) {
            halfHeight = (float) (1.0 / liveM11);
            fovY = minecraft.options.fov().get();
        } else {
            fovY = CameraDragMath.fovYFromProjectionM11(liveM11, minecraft.options.fov().get());
            halfHeight = ProjectionMorph.viewHalfHeight(cameraY, seaLevel, fovY);
        }
        double pitch = player.getXRot();
        double yaw = player.getYRot();
        double focus = CameraDragMath.focusDistance(cameraY, seaLevel, pitch);
        CameraDragMath.GroundDelta delta = CameraDragMath.worldDelta(
                dxPixels, dyPixels, minecraft.getWindow().getGuiScale(),
                halfHeight, pitch, yaw, focus,
                minecraft.getWindow().getGuiScaledHeight(), fovY, ortho);
        double beforeX = player.getX();
        double beforeZ = player.getZ();
        player.setPos(player.getX() + delta.dx(), player.getY(), player.getZ() + delta.dz());
        // 门禁 G64-75 要量「拖 N px → 画面挪 N px」，这一行把换算的全部输入与结果都摊开
        double screenHeightPixels = minecraft.getWindow().getGuiScaledHeight()
                * minecraft.getWindow().getGuiScale();
        LOGGER.info("[worldbox] 平移 dx={} dy={} 相机Y={} ortho={} half={} pitch={} yaw={} focus={}"
                        + " 每像素={} 世界位移={} 相机XZ=({},{})→({},{}) 屏高物理={}",
                fmt(dxPixels), fmt(dyPixels), fmt(cameraY), ortho, fmt(halfHeight),
                fmt(pitch), fmt(yaw), fmt(focus),
                String.format(java.util.Locale.ROOT, "%.6f", CameraDragMath.worldPerPixel(
                        halfHeight, focus, fovY, screenHeightPixels, ortho)),
                String.format(java.util.Locale.ROOT, "(%.4f,%.4f)", delta.dx(), delta.dz()),
                fmt(beforeX), fmt(beforeZ), fmt(player.getX()), fmt(player.getZ()),
                fmt(screenHeightPixels));
    }

    /**
     * 把玩家实体的 yaw/pitch 每帧钉回锁定值。
     *
     * <p>相机本身由 {@link #onComputeCameraAngles} 兜着，这里管的是<b>实体</b>：旁观者飞行的方向、
     * 名牌朝向、别的读 {@code player.getYRot()} 的地方都看这两个字段。</p>
     */
    public static void lockPlayerRotation(LocalPlayer player) {
        if (lockedYaw == null) {
            return;
        }
        float yaw = lockedYaw.floatValue();
        if (Float.compare(player.getYRot(), yaw) != 0) {
            player.setYRot(yaw);
            player.yRotO = yaw;
        }
        if (Float.compare(player.getXRot(), LOCKED_PITCH) != 0) {
            player.setXRot(LOCKED_PITCH);
            player.xRotO = LOCKED_PITCH;
        }
    }

    /** 沙盘里锁定的 yaw（没进沙盘 / 还没记时为 {@code null}）。 */
    public static Float lockedYaw() {
        return lockedYaw;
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
        // 退出沙盘：朝向锁解开，原版自由视角立刻回来；进沙盘前的朝向也还回去
        if (lockedYaw != null) {
            LOGGER.info("[worldbox] 沙盒相机解锁 yaw={}", lockedYaw);
            lockedYaw = null;
            restoreRotation(minecraft.player);
        }
    }

    /** 把进沙盘前记下的朝向还给玩家（退出沙盘时用一次）。 */
    private static void restoreRotation(LocalPlayer player) {
        if (player == null || savedYaw == null || savedPitch == null) {
            savedYaw = null;
            savedPitch = null;
            return;
        }
        float yaw = savedYaw.floatValue();
        float pitch = savedPitch.floatValue();
        player.setYRot(yaw);
        player.yRotO = yaw;
        player.setXRot(pitch);
        player.xRotO = pitch;
        LOGGER.info("[worldbox] 沙盒相机还原朝向 yaw={} pitch={}", yaw, pitch);
        savedYaw = null;
        savedPitch = null;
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
