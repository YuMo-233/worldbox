package com.yumo233.worldbox.client.ui;

import java.util.Locale;

import com.mojang.blaze3d.systems.RenderSystem;
import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.client.LiveFov;
import com.yumo233.worldbox.client.ProjectionMorph;
import com.yumo233.worldbox.client.ViewPhase;
import com.yumo233.worldbox.client.ViewState;
import com.yumo233.worldbox.sandbox.SandboxParams;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.client.event.ViewportEvent;

import org.joml.Matrix4f;
import org.slf4j.Logger;

/**
 * 沙盘相机的操控层（ADR 0016 / Item 114）。
 *
 * <p>分工：</p>
 * <ul>
 *   <li><b>滚轮</b>：两段都生效，只改相机高度、不动 fov。往上滚 = 降低（靠近放大），
 *       往下滚 = 抬高（拉远）。从近景升回俯瞰也只有这条路。</li>
 *   <li><b>俯瞰段</b>：锁 yaw + 钉 90° 正俯（ADR 0011），放开鼠标（不画准星、不抓鼠标）。</li>
 *   <li><b>近景段</b>：朝向、抓鼠标、左右键全部交还原版；这里只负责「放锁」和「抓回鼠标」。</li>
 *   <li><b>平移</b>：{@link #panPixels} 一格像素多少世界单位取自活投影矩阵的 {@code m11}，
 *       不读配置 fov（旁观者飞行实际 77°，配置写 70°，用配置值差 1.14 倍）。</li>
 * </ul>
 *
 * <p>两段判定一律问 {@link ViewPhase}（状态机的 phase），这里不写任何高度阈值。</p>
 */
@OnlyIn(Dist.CLIENT)
@EventBusSubscriber(modid = WorldBoxMod.MODID, value = Dist.CLIENT)
public final class SandboxCameraController {

    /** 相机最低能降到离海平面多少格（别贴到水面里）。 */
    public static final double MIN_ABOVE_SEA = 2.0;
    /** 滚轮一步 = 当前离海平面高度的这个比例。 */
    private static final double STEP_RATIO = 0.08;
    /** 滚轮最小步长（贴地时别挪不动）。 */
    private static final double MIN_STEP = 0.5;
    /** 俯瞰段钉死的俯仰角。 */
    static final float LOCKED_PITCH = 90.0F;
    /** 角度被按回去的日志间隔（防刷屏）。 */
    private static final long TRAP_LOG_INTERVAL_MILLIS = 1000L;

    private static final Logger LOGGER = com.mojang.logging.LogUtils.getLogger();

    /** 鼠标是我们放开的（不是玩家自己按 Esc 放的）：近景段要替原版抓回来。 */
    private static boolean releasedBySandbox;
    /** 滚轮跨阈值时立刻强制过去的那一段；渐变走完再清掉。 */
    private static ViewState.Phase wheelForced;
    /** 俯瞰段锁住的 yaw；{@code null} = 现在没锁。 */
    private static Float lockedYaw;
    /** 进俯瞰段之前的朝向，回近景段时还回去。 */
    private static Float savedYaw;
    private static Float savedPitch;
    private static long lastTrapLogMillis;

    private SandboxCameraController() {
    }

    // ------------------------------------------------------------------ 每帧

    @SubscribeEvent
    public static void onRenderFramePre(RenderFrameEvent.Pre event) {
        Minecraft minecraft = Minecraft.getInstance();
        LocalPlayer player = minecraft.player;
        if (player == null || !ViewPhase.inSandbox(minecraft)) {
            leaveSandbox(minecraft);
            return;
        }
        if (!minecraft.mouseHandler.isMouseGrabbed()) {
            releasedBySandbox = true;
        }
        if (ViewPhase.overview(minecraft)) {
            enterOverview(player);
            releaseMouseForOverview(minecraft);
            clampOverviewHeight(player);
        } else {
            releaseRotation(player);
            grabMouseForNear(minecraft);
        }
        settleWheelForce();
    }

    /**
     * 俯瞰段把相机角度按死在（锁住的 yaw, 90°, 0）。{@code overviewCameraLocked()} 一放开
     * （往近景切的那一刻）就不管了，交还原版的抬头低头。
     */
    @SubscribeEvent
    public static void onComputeCameraAngles(ViewportEvent.ComputeCameraAngles event) {
        Minecraft minecraft = Minecraft.getInstance();
        Float yaw = lockedYaw;
        if (yaw == null || !ViewPhase.overview(minecraft) || !ViewState.get().overviewCameraLocked()) {
            return;
        }
        if (Math.abs(event.getYaw() - yaw) > 1.0E-3F || Math.abs(event.getPitch() - LOCKED_PITCH) > 1.0E-3F) {
            long now = System.currentTimeMillis();
            if (now - lastTrapLogMillis >= TRAP_LOG_INTERVAL_MILLIS) {
                lastTrapLogMillis = now;
                LOGGER.info("[worldbox] {}", String.format(Locale.ROOT,
                        "沙盒相机 trap 俯瞰段 yaw %.1f→%.1f pitch %.1f→%.1f（近景段交还原版）",
                        event.getYaw(), yaw, event.getPitch(), LOCKED_PITCH));
            }
        }
        event.setYaw(yaw);
        event.setPitch(LOCKED_PITCH);
        event.setRoll(0.0F);
    }

    /**
     * 滚轮：两段都生效（从近景升回俯瞰的唯一入口），只改高度不改 fov。
     *
     * <p>方向（ADR 0016 §1）：{@code delta > 0}（往上滚）= 相机降低（靠近放大）；
     * {@code delta < 0}（往下滚）= 抬高（拉远）。旧实现是反的，Item 114 拍板对调。</p>
     */
    @SubscribeEvent
    public static void onMouseScrolling(InputEvent.MouseScrollingEvent event) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.screen != null || !ViewPhase.inSandbox(minecraft)) {
            return;
        }
        double delta = event.getScrollDeltaY();
        if (delta == 0.0D) {
            return;
        }
        // 拦掉整个滚轮事件：近景段不让它去切物品栏，俯瞰段本来也不该切
        event.setCanceled(true);
        scrollStep(delta > 0.0D ? -1.0D : 1.0D);
    }

    // ------------------------------------------------------------------ 滚轮 / 高度

    /**
     * 滚一格相机高度。
     *
     * @param direction {@code +1} = 抬高（拉远），{@code -1} = 降低（靠近放大）
     */
    public static void scrollStep(double direction) {
        Minecraft minecraft = Minecraft.getInstance();
        LocalPlayer player = minecraft.player;
        if (player == null) {
            return;
        }
        int seaLevel = SandboxParams.get().seaLevel();
        double fovY = LiveFov.fovY(minecraft);
        double eyeY = player.getEyeY();
        double relative = eyeY - seaLevel;
        double step = Math.max(MIN_STEP, Math.abs(relative) * STEP_RATIO);
        double target = clampCameraY(eyeY + Math.signum(direction) * step, seaLevel, fovY);
        double moved = target - eyeY;
        if (Math.abs(moved) < 1.0E-6D) {
            LOGGER.info("[worldbox] {}", String.format(Locale.ROOT,
                    "滚轮 dir=%.0f 已到边界 相机高度=%.2f 离海平面=%.2f fov=%.2f 视角段=%s",
                    direction, eyeY, relative, fovY, ViewPhase.describe(minecraft)));
            return;
        }
        player.setPos(player.getX(), player.getY() + moved, player.getZ());
        LOGGER.info("[worldbox] {}", String.format(Locale.ROOT,
                "滚轮 dir=%.0f 相机高度=%.2f 离海平面=%.2f 步长=%.2f fov=%.2f 视角段=%s",
                direction, target, target - seaLevel, step, fovY, ViewPhase.describe(minecraft)));
        feedImmediatePhase(target - seaLevel);
    }

    /** 相机高度的上下界：下界海平面 +2，上界正交半高刷满 2048 时的最大高度。 */
    public static double clampCameraY(double cameraY, int seaLevel, double fovYDegrees) {
        double min = seaLevel + MIN_ABOVE_SEA;
        double tanHalf = Math.tan(Math.toRadians(Math.max(1.0D, Math.min(179.0D, fovYDegrees))) * 0.5D);
        double max = tanHalf > 1.0E-6D
                ? seaLevel + ProjectionMorph.MAX_HALF_HEIGHT / tanHalf
                : seaLevel + ProjectionMorph.MAX_HALF_HEIGHT;
        return Math.max(min, Math.min(max, cameraY));
    }

    /** 俯瞰段每帧把眼睛高度夹回界内（滚轮、传送、别的模组乱改都兜住）。 */
    private static void clampOverviewHeight(LocalPlayer player) {
        int seaLevel = SandboxParams.get().seaLevel();
        double eyeY = player.getEyeY();
        double clamped = clampCameraY(eyeY, seaLevel, LiveFov.fovY());
        if (Math.abs(clamped - eyeY) < 1.0E-6D) {
            return;
        }
        player.setPos(player.getX(), player.getY() + (clamped - eyeY), player.getZ());
    }

    /**
     * 滚轮跨过阈值就立刻让状态机切过去，不等 400 ms 停留。
     * 留在缓冲带里不动（状态机自己的判定）。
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

    /** 滚轮触发的强制，渐变走完就撤掉，别一直钉着。 */
    private static void settleWheelForce() {
        ViewState state = ViewState.get();
        if (wheelForced == null) {
            return;
        }
        if (!state.transitioning() && state.phase() == wheelForced && state.forced() == wheelForced) {
            state.clearForce();
            wheelForced = null;
        }
    }

    // ------------------------------------------------------------------ 平移

    /**
     * 把一次「按下-拖动」的手势位移换成相机地面位移（只动 XZ，不动高度）。
     *
     * @param dxPixels 窗口像素（x 向右为正）
     * @param dyPixels 窗口像素（y 向下为正）
     */
    public static void panPixels(double dxPixels, double dyPixels) {
        Minecraft minecraft = Minecraft.getInstance();
        LocalPlayer player = minecraft.player;
        if (player == null) {
            return;
        }
        int seaLevel = SandboxParams.get().seaLevel();
        double screenHeightPixels = Math.max(1.0D, minecraft.getWindow().getGuiScaledHeight())
                * Math.max(1.0D, minecraft.getWindow().getGuiScale());
        Matrix4f projection = RenderSystem.getProjectionMatrix();
        double perPixel = CameraDragMath.worldPerPixelFromM11(projection.m11(), screenHeightPixels);
        boolean ortho = !ProjectionMorph.isOrthoDisabled() && ViewState.get().orthoWeight() >= 1.0F;
        boolean fallback = !Double.isFinite(perPixel) || perPixel <= 0.0D;
        double pitch = player.getXRot();
        double yaw = player.getYRot();
        CameraDragMath.GroundDelta delta;
        if (fallback) {
            // 投影矩阵读不到（理论上不会）：按活 fov / 正交半高现算一遍
            double halfHeight = ProjectionMorph.viewHalfHeight(player.getEyeY(), seaLevel, LiveFov.fovY(minecraft));
            delta = CameraDragMath.pan(dxPixels, dyPixels, minecraft.getWindow().getGuiScale(),
                    halfHeight, pitch, yaw,
                    CameraDragMath.focusDistance(player.getEyeY(), seaLevel, pitch),
                    minecraft.getWindow().getGuiScaledHeight(), LiveFov.fovY(minecraft), ortho);
        } else {
            delta = CameraDragMath.pan(dxPixels, dyPixels, perPixel, pitch, yaw);
        }
        player.setPos(player.getX() + delta.dx(), player.getY(), player.getZ() + delta.dz());
        LOGGER.info("[worldbox] {}", String.format(Locale.ROOT,
                "拖拽平移 dx=%.1f dy=%.1f worldPerPixel=%.4f%s 世界位移=(%.2f,%.2f) 相机XZ=(%.2f,%.2f) 视角段=%s",
                dxPixels, dyPixels, delta.worldPerPixel(), fallback ? "(兜底)" : "",
                delta.dx(), delta.dz(), player.getX(), player.getZ(),
                ViewPhase.describe(minecraft)));
    }

    // ------------------------------------------------------------------ 朝向 / 鼠标

    private static void enterOverview(LocalPlayer player) {
        if (lockedYaw != null) {
            lockPlayerRotation(player);
            return;
        }
        lockedYaw = player.getYRot();
        savedYaw = player.getYRot();
        savedPitch = player.getXRot();
        lockPlayerRotation(player);
        LOGGER.info("[worldbox] {}", String.format(Locale.ROOT,
                "沙盒相机锁定 yaw=%.1f pitch=%.1f（俯瞰段钉死；近景段交还原版）",
                lockedYaw, LOCKED_PITCH));
    }

    /** 俯瞰段把玩家朝向钉住（yaw 锁、pitch 钉 90°）；渐变一开始就不钉俯仰（ADR 0011 §5）。 */
    public static void lockPlayerRotation(LocalPlayer player) {
        Float yaw = lockedYaw;
        if (yaw == null || !ViewState.get().overviewCameraLocked()) {
            return;
        }
        player.setYRot(yaw);
        player.yRotO = yaw;
        player.setXRot(LOCKED_PITCH);
        player.xRotO = LOCKED_PITCH;
    }

    /** 回近景段：停止钉朝向，把进俯瞰前的朝向还回去（不然玩家一落地就在看自己的脚）。 */
    private static void releaseRotation(LocalPlayer player) {
        if (lockedYaw == null) {
            return;
        }
        Float yaw = savedYaw;
        Float pitch = savedPitch;
        lockedYaw = null;
        savedYaw = null;
        savedPitch = null;
        if (yaw != null) {
            player.setYRot(yaw);
            player.yRotO = yaw;
        }
        if (pitch != null) {
            player.setXRot(pitch);
            player.xRotO = pitch;
        }
        LOGGER.info("[worldbox] {}", String.format(Locale.ROOT,
                "沙盒相机放开朝向 yaw=%s pitch=%s（近景段交还原版）",
                fmt(yaw), fmt(pitch)));
    }

    /** 俯瞰段放开鼠标（{@code MouseHandlerMixin} 同时拦住原版自己抓回去）。 */
    private static void releaseMouseForOverview(Minecraft minecraft) {
        if (minecraft.screen == null && minecraft.mouseHandler.isMouseGrabbed()) {
            minecraft.mouseHandler.releaseMouse();
            releasedBySandbox = true;
            LOGGER.info("[worldbox] 俯瞰段放开鼠标 grabbed={}", minecraft.mouseHandler.isMouseGrabbed());
        }
    }

    /** 近景段：鼠标是我们放开的话，替原版抓回来（原版不会每帧自己抓）。 */
    private static void grabMouseForNear(Minecraft minecraft) {
        if (!releasedBySandbox || minecraft.screen != null || !minecraft.isWindowActive()) {
            return;
        }
        if (minecraft.mouseHandler.isMouseGrabbed()) {
            releasedBySandbox = false;
            return;
        }
        minecraft.mouseHandler.grabMouse();
        releasedBySandbox = !minecraft.mouseHandler.isMouseGrabbed();
        LOGGER.info("[worldbox] 近景段抓回鼠标 grabbed={}", minecraft.mouseHandler.isMouseGrabbed());
    }

    /** 离开沙盘：鼠标抓回去、朝向还回去、滚轮的强制撤掉。 */
    private static void leaveSandbox(Minecraft minecraft) {
        if (lockedYaw != null || savedYaw != null || savedPitch != null) {
            Float yaw = savedYaw;
            Float pitch = savedPitch;
            lockedYaw = null;
            savedYaw = null;
            savedPitch = null;
            LocalPlayer player = minecraft.player;
            if (player != null && yaw != null) {
                player.setYRot(yaw);
                player.yRotO = yaw;
            }
            if (player != null && pitch != null) {
                player.setXRot(pitch);
                player.xRotO = pitch;
            }
            LOGGER.info("[worldbox] 离开沙盘 还原朝向 yaw={} pitch={}", fmt(yaw), fmt(pitch));
        }
        if (wheelForced != null) {
            wheelForced = null;
            ViewState.get().clearForce();
        }
        if (releasedBySandbox && minecraft.level != null && minecraft.screen == null
                && minecraft.isWindowActive() && !minecraft.mouseHandler.isMouseGrabbed()) {
            minecraft.mouseHandler.grabMouse();
            LOGGER.info("[worldbox] 离开沙盘 抓回鼠标 grabbed={}", minecraft.mouseHandler.isMouseGrabbed());
        }
        releasedBySandbox = false;
    }

    // ------------------------------------------------------------------ 只读口子

    /** 俯瞰段锁着的 yaw；没锁返回 {@code null}。 */
    public static Float lockedYaw() {
        return lockedYaw;
    }

    /** 相机眼睛高度；玩家没就绪返回 {@link Double#NaN}。 */
    public static double cameraHeight(Minecraft minecraft) {
        LocalPlayer player = minecraft == null ? null : minecraft.player;
        return player == null ? Double.NaN : player.getEyeY();
    }

    /** 鼠标是我们放开的吗（调试打印用）。 */
    public static boolean releasedMouse() {
        return releasedBySandbox;
    }

    private static String fmt(Float value) {
        return value == null ? "null" : String.format(Locale.ROOT, "%.1f", value);
    }
}
