package com.yumo233.worldbox.client.ui;

import java.util.Locale;

import com.mojang.blaze3d.systems.RenderSystem;
import com.sighs.apricityui.client.CursorReleaseController;
import com.sighs.apricityui.spi.AuiServices;
import com.yumo233.worldbox.Config;
import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.client.LiveFov;
import com.yumo233.worldbox.client.ProjectionMorph;
import com.yumo233.worldbox.client.ViewPhase;
import com.yumo233.worldbox.client.ViewState;
import com.yumo233.worldbox.client.render.ViewTransition;
import com.yumo233.worldbox.sandbox.SandboxParams;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.client.event.ViewportEvent;

import org.slf4j.Logger;

/**
 * 沙盘相机的操控层（ADR 0016 / Item 114）。
 *
 * <p>分工：</p>
 * <ul>
 *   <li><b>滚轮</b>：沙盘内的近景和俯瞰都可以滚动相机高度，往上滚降低，往下滚抬高。
 *       界面和沙盘工具优先接收各自的滚轮输入。</li>
 *   <li><b>俯瞰段</b>：锁 yaw + 钉 90° 正俯（ADR 0011），脱离鼠标（不画准星、不抓鼠标）。</li>
 *   <li><b>近景段</b>：朝向和鼠标操作交还原版。</li>
 *   <li><b>光标交接</b>：切入俯瞰时放一次，回到近景时抓一次。若正按键释放光标，
 *       等松键后再完成近景交接（{@link NearCursorHandoff}）。</li>
 *   <li><b>平移</b>：{@link #panPixels} 用活半高 {@link ProjectionMorph#viewHalfHeight} 配活 fov
 *       （{@link LiveFov}）算一格像素多少世界单位，不读配置 fov（旁观者飞行实际 77°，
 *       配置写 70°，用配置值差 1.14 倍）；活投影矩阵 {@code m11} 的反解不是世界投影比例
 *       （透视段差一个距离因子），只打进日志做参考。</li>
 *   <li><b>朝向存档</b>：{@link OverviewOrientation}，进俯瞰段前先存玩家朝向再钉 90°，
 *       回近景段原样还回去。</li>
 * </ul>
 *
 * <p>两段判定一律问 {@link ViewPhase}（状态机的 phase），这里不写任何高度阈值。</p>
 */
@OnlyIn(Dist.CLIENT)
@EventBusSubscriber(modid = WorldBoxMod.MODID, value = Dist.CLIENT)
public final class SandboxCameraController {

    /** 相机通常最低能降到离海平面多少格。 */
    public static final double MIN_ABOVE_SEA = CameraScrollMath.MIN_ABOVE_SEA;
    /** 俯瞰段钉死的俯仰角。 */
    static final float LOCKED_PITCH = 90.0F;
    /** 角度被按回去的日志间隔（防刷屏）。 */
    private static final long TRAP_LOG_INTERVAL_MILLIS = 1000L;

    private static final Logger LOGGER = com.mojang.logging.LogUtils.getLogger();

    /** 上一帧的视角段（{@code null} = 还没记过）；段切换只在它变化那一帧发生。 */
    private static ViewState.Phase lastPhase;
    private static final NearCursorHandoff CURSOR_HANDOFF = new NearCursorHandoff();
    /** 滚轮跨阈值时立刻强制过去的那一段；渐变走完再清掉。 */
    private static ViewState.Phase wheelForced;
    private static LocalPlayer scrollPlayer;
    private static final CameraScrollMath.Motion SCROLL = new CameraScrollMath.Motion();
    private static double remoteBudget = 4.0D;
    private static double offset;
    private static boolean scrolling;

    public static double cameraOffset(net.minecraft.client.Camera camera) {
        return scrollPlayer != null && camera.getEntity() == scrollPlayer
                && camera == Minecraft.getInstance().gameRenderer.getMainCamera() ? offset : 0;
    }
    /** 俯瞰段锁住的 yaw；{@code null} = 现在没锁。 */
    private static final OverviewOrientation ORIENTATION = new OverviewOrientation();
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
        advanceScroll(minecraft, player);
        handoffMouse(minecraft);
        if (ViewPhase.overview(minecraft)) {
            enterOverview(player);
            clampOverviewHeight(player); // 只限制镜头，绝不传送玩家。
        } else {
            releaseRotation(player);
        }
        settleWheelForce();
    }

    /**
     * 俯瞰段视角倾角是否生效：整个俯瞰段都生效（近段屏幕画布 + 中远 / 最远段世界锁死画布）。
     *
     * <p>Item 423 只在近段叠加倾角，因为当时世界锁死画布只按 yaw 采样、不含 pitch；
     * Item 437 把 pitch 也带进 {@code sandbox_post.fsh} 的 WorldLocked 映射，三档可以共用同一个倾角。</p>
     */
    static boolean tiltActive(Minecraft minecraft) {
        return ViewPhase.overview(minecraft) && minecraft.player != null;
    }

    /** 当前该钉的俯瞰 pitch：倾角生效时按配置抬头，否则 90° 正俯（倾角 0 也返回 90°）。 */
    static float lockedPitch(Minecraft minecraft) {
        if (!tiltActive(minecraft)) {
            return LOCKED_PITCH;
        }
        return OverviewTilt.pitch(LOCKED_PITCH, Config.OVERVIEW_TILT_PITCH.get().floatValue());
    }

    /** 当前该钉的俯瞰 yaw：倾角生效时在锁定 yaw 上叠加左右偏移，否则原样。 */
    static float lockedYaw(float yaw, Minecraft minecraft) {
        if (!tiltActive(minecraft)) {
            return yaw;
        }
        return OverviewTilt.yaw(yaw, Config.OVERVIEW_TILT_YAW.get().floatValue());
    }

    /**
     * 俯瞰段把相机角度按死在（锁住的 yaw, 90°, 0）；倾角生效时按配置叠加抬头与左右偏移。
     * {@code overviewCameraLocked()} 一放开（往近景切的那一刻）就不管了，交还原版的抬头低头。
     */
    @SubscribeEvent
    public static void onComputeCameraAngles(ViewportEvent.ComputeCameraAngles event) {
        Minecraft minecraft = Minecraft.getInstance();
        Float yaw = ORIENTATION.lockedYaw();
        if (yaw == null || !ViewPhase.overview(minecraft) || !ViewState.get().overviewCameraLocked()) {
            return;
        }
        float targetYaw = lockedYaw(yaw, minecraft);
        float targetPitch = lockedPitch(minecraft);
        if (Math.abs(event.getYaw() - targetYaw) > 1.0E-3F || Math.abs(event.getPitch() - targetPitch) > 1.0E-3F) {
            long now = System.currentTimeMillis();
            if (now - lastTrapLogMillis >= TRAP_LOG_INTERVAL_MILLIS) {
                lastTrapLogMillis = now;
                LOGGER.info("[worldbox] {}", String.format(Locale.ROOT,
                        "沙盒相机 trap 俯瞰段 yaw %.1f→%.1f pitch %.1f→%.1f（近景段交还原版）",
                        event.getYaw(), targetYaw, event.getPitch(), targetPitch));
            }
        }
        event.setYaw(targetYaw);
        event.setPitch(targetPitch);
        event.setRoll(0.0F);
    }

    /** 请示卡、工具格和持键笔刷需要在 AUI 吞掉释放光标期间的滚轮前先命中。 */
    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void onCursorScrolling(InputEvent.MouseScrollingEvent event) {
        Minecraft minecraft = Minecraft.getInstance();
        double delta = event.getScrollDeltaY();
        if (minecraft.player == null || !ViewPhase.inSandbox(minecraft) || minecraft.screen != null
                || minecraft.getOverlay() != null || !minecraft.isWindowActive() || ViewTransition.active()
                || !Double.isFinite(delta) || delta == 0.0D) {
            return;
        }
        double guiX = GodAim.mouseGuiX(minecraft);
        double guiY = GodAim.mouseGuiY(minecraft);
        if (RealmQuestionHud.covers(minecraft, guiX, guiY)
                || (GodPanel.cursorHeld() && (draggingPanel()
                        || scrollHud(minecraft, guiX, guiY, delta) || GodPanel.scrollBrush(delta)))) {
            scrolling = false;
            event.setCanceled(true);
        }
    }

    /**
     * 沙盘地图上的滚轮在近景和俯瞰中都改相机高度。
     *
     * <p>方向（ADR 0016 §1，Item 315 保留）：{@code delta > 0}（往上滚）= 相机降低（靠近放大）；
     * {@code delta < 0}（往下滚）= 抬高（拉远）。旧实现是反的，Item 114 拍板对调。</p>
     *
     * <p>界面、HUD 面板和画笔按各自的规则优先处理滚轮。</p>
     */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onMouseScrolling(InputEvent.MouseScrollingEvent event) {
        Minecraft minecraft = Minecraft.getInstance();
        LocalPlayer player = minecraft.player;
        if (player == null || !ViewPhaseKeys.cameraWheel(ViewPhase.inSandbox(minecraft), minecraft.screen != null)) {
            // 开界面 / 出了沙盘：滚轮交界面或原版
            return;
        }
        double delta = event.getScrollDeltaY();
        if (!Double.isFinite(delta) || delta == 0.0D) {
            return;
        }
        // 释放键刚按下、AUI 还没更新时，同样让光标操作优先于相机缩放。
        if (AuiServices.keys().isReleaseMouseDown() || draggingPanel()
                || scrollHud(minecraft, GodAim.mouseGuiX(minecraft), GodAim.mouseGuiY(minecraft), delta)) {
            scrolling = false;
            event.setCanceled(true);
            return;
        }
        // 吞掉滚轮：归相机高度，别让它顺手把快捷栏格子也切了
        event.setCanceled(true);
        var abilities = player.getAbilities();
        boolean creative = minecraft.gameMode != null && minecraft.gameMode.getPlayerMode().isCreative();
        if (ViewPhaseKeys.startCameraFlight(creative, abilities.mayfly, abilities.flying)) {
            boolean onGround = player.onGround();
            abilities.flying = true;
            if (onGround) {
                player.jumpFromGround();
            }
            player.onUpdateAbilities();
            // 第一次起飞时先离地，避免向下移动立刻触发原版的落地停飞。
            if (onGround && delta > 0.0D) {
                scrolling = false;
                return;
            }
        }
        scrollStep(-delta);
    }

    // ------------------------------------------------------------------ 滚轮 / 高度

    private static boolean scrollHud(Minecraft minecraft, double guiX, double guiY, double delta) {
        double layoutX = AuiHud.toLayout(guiX);
        double layoutY = AuiHud.toLayout(guiY);
        return AuiHud.coversSpeedMenu(layoutX, layoutY)
                || EndingPanel.scrollWheel(layoutX, layoutY, delta)
                || SelectionPanel.scrollWheel(layoutX, layoutY, delta)
                || GodPanel.scrollWheel(layoutX, layoutY, delta)
                || SandboxInputHandler.godMapCovered(minecraft, guiX, guiY);
    }

    private static boolean draggingPanel() {
        return EventLogPanel.isDragging() || EventLogPanel.isResizing();
    }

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
        if (scrollPlayer != player) offset = 0;
        SCROLL.retarget(player.getEyeY() + offset, direction, Config.cameraScrollSpeed(), seaLevel,
                LiveFov.fovY(minecraft), ViewState.get().nearBelow(), System.nanoTime(), scrolling && scrollPlayer == player);
        scrolling = true;
        scrollPlayer = player;
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Pre event) {
        // 联机仍遵守原版位置同步的单 tick 位移限制。单人房主没有这个限制。
        remoteBudget = 4.0D;
    }

    private static void advanceScroll(Minecraft minecraft, LocalPlayer player) {
        if (scrollPlayer == null) return;
        if (player != scrollPlayer) {
            resetScroll();
            return;
        }
        if (!scrolling) return;
        if (minecraft.screen != null || minecraft.isPaused() || draggingPanel()) {
            scrolling = false;
            return;
        }
        long now = System.nanoTime();
        int sea = SandboxParams.get().seaLevel();
        double eye = player.getEyeY();
        double next = clampCameraY(SCROLL.sample(now), sea, LiveFov.fovY(minecraft));
        double floor = sea + ViewState.get().nearBelow();
        boolean overview = ViewPhase.overview(minecraft) || offset != 0
                || next > sea + ViewState.get().overviewAbove();
        double body = overview ? CameraScrollMath.bodyTarget(eye, next, floor) : next;
        double movement = body - eye;
        boolean remote = !minecraft.hasSingleplayerServer();
        if (remote) {
            movement = Math.clamp(movement, -remoteBudget, remoteBudget);
            remoteBudget -= Math.abs(movement);
        }
        if (Math.abs(movement) > 1.0E-6D) {
            player.move(MoverType.SELF, new Vec3(0.0D, movement, 0.0D));
            double moved = player.getEyeY() - eye;
            // 滚轮已经逐帧插值，只平移这部分的前帧位置，保留正常飞行与跳跃插值。
            player.yo += moved;
            player.yOld += moved;
            if (Math.abs(moved - movement) > 1.0E-6D) {
                resetScroll();
                feedImmediatePhase(player.getEyeY() - sea);
                return;
            }
        }
        offset = overview ? CameraScrollMath.overviewOffset(player.getEyeY(), next, floor) : 0;
        feedImmediatePhase(player.getEyeY() + offset - sea);
        if (SCROLL.finished(now) && Math.abs(player.getEyeY() - body) <= 1.0E-6D) scrolling = false;
    }

    /** 相机高度的下界能越过近景线，上界取正交投影的最大视野。 */
    public static double clampCameraY(double cameraY, int seaLevel, double fovYDegrees) {
        return CameraScrollMath.clampY(cameraY, seaLevel, fovYDegrees, ViewState.get().nearBelow());
    }

    private static void resetScroll() {
        scrollPlayer = null;
        offset = 0;
        scrolling = false;
    }

    private static void clampOverviewHeight(LocalPlayer player) {
        double eye = player.getEyeY();
        double shown = eye + (scrollPlayer == player ? offset : 0);
        double clamped = clampCameraY(shown, SandboxParams.get().seaLevel(), LiveFov.fovY());
        if (Math.abs(clamped - shown) > 1.0E-6D) {
            scrollPlayer = player;
            offset = clamped - eye;
        }
    }

    /**
     * 滚轮跨过阈值就立刻让状态机切过去，不等 400 ms 停留。
     * 留在缓冲带里不动（状态机自己的判定）。
     */
    private static void feedImmediatePhase(double relative) {
        ViewState state = ViewState.get();
        ViewState.Phase wanted = state.phaseAtHeight(relative);
        if (wanted == null || wanted == state.forced() || (wanted == state.phase() && !state.transitioning())) {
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
     * <p>「一格像素多少世界单位」取当前正交半高（{@link ProjectionMorph#viewHalfHeight}）
     * 配活 fov（{@link LiveFov}）——不读配置 fov，否则旁观者飞行的 77° 会被按 70° 算，
     * 拖 200 px 只走 176 px。正交段下活投影矩阵 {@code m11 = 1/halfHeight} 反解出来的
     * 正是同一个数，所以把它一起打进日志；但它<em>不是世界投影比例</em>（透视段还差一个
     * 距离因子），只当参考，别拿它判读世界位移。</p>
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
        double fovY = LiveFov.fovY(minecraft);
        double halfHeight = ProjectionMorph.viewHalfHeight(cameraHeight(minecraft), seaLevel, fovY);
        double perPixel = CameraDragMath.worldPerPixel(halfHeight, screenHeightPixels);
        double m11PerPixel = CameraDragMath.worldPerPixelFromM11(
                RenderSystem.getProjectionMatrix().m11(), screenHeightPixels);
        double pitch = player.getXRot();
        double yaw = player.getYRot();
        CameraDragMath.GroundDelta delta = CameraDragMath.pan(dxPixels, dyPixels, perPixel, pitch, yaw);
        player.setPos(player.getX() + delta.dx(), player.getY(), player.getZ() + delta.dz());
        if (!LOGGER.isDebugEnabled()) return;
        LOGGER.debug("[worldbox] {}", String.format(Locale.ROOT,
                "拖拽平移 dx=%.1f dy=%.1f worldPerPixel=%.4f m11反解(非世界投影,仅参考)=%.4f 半高=%.2f fov=%.2f"
                        + " 世界位移=(%.2f,%.2f) 相机XZ=(%.2f,%.2f) 视角段=%s",
                dxPixels, dyPixels, delta.worldPerPixel(), m11PerPixel, halfHeight, fovY,
                delta.dx(), delta.dz(), player.getX(), player.getZ(),
                ViewPhase.describe(minecraft)));
    }

    // ------------------------------------------------------------------ 朝向 / 鼠标

    private static void enterOverview(LocalPlayer player) {
        if (ORIENTATION.lockedYaw() != null) {
            lockPlayerRotation(player);
            return;
        }
        // 存档必须在任何写 xRot = 90° 的路径之前：旧实现里 OverviewCameraLock 也盯
        // 90°，它先跑就把 getXRot() 变成 90，savedPitch 存成 90 后回近景段落地就低头看脚
        // （Item 114 §5 第 3 条）。现在写 90° 的只有 lockPlayerRotation 一处。
        float yaw = player.getYRot();
        float pitch = player.getXRot();
        ORIENTATION.enter(yaw, pitch);
        lockPlayerRotation(player);
        Minecraft minecraft = Minecraft.getInstance();
        LOGGER.info("[worldbox] {}", String.format(Locale.ROOT,
                "沙盒相机锁定 yaw=%.1f pitch=%.1f（倾角生效后 yaw=%.1f pitch=%.1f；近景段交还原版）存档 yaw=%.1f pitch=%.1f",
                yaw, LOCKED_PITCH, lockedYaw(yaw, minecraft), lockedPitch(minecraft), yaw, pitch));
    }

    /** 俯瞰段把玩家朝向钉住（yaw 锁、pitch 钉 90°）；渐变一开始就不钉俯仰（ADR 0011 §5）。 */
    public static void lockPlayerRotation(LocalPlayer player) {
        Float yaw = ORIENTATION.lockedYaw();
        if (yaw == null || !ViewState.get().overviewCameraLocked()) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        float targetYaw = lockedYaw(yaw, minecraft);
        float targetPitch = lockedPitch(minecraft);
        player.setYRot(targetYaw);
        player.yRotO = targetYaw;
        player.setXRot(targetPitch);
        player.xRotO = targetPitch;
    }

    /** 回近景段：停止钉朝向，把进俯瞰前的朝向原样还回去（不然玩家一落地就在看自己的脚）。 */
    private static void releaseRotation(LocalPlayer player) {
        OverviewOrientation.Saved restored = ORIENTATION.exit();
        if (restored == null) {
            return;
        }
        float yaw = restored.yaw();
        float pitch = restored.pitch();
        player.setYRot(yaw);
        player.yRotO = yaw;
        player.setXRot(pitch);
        player.xRotO = pitch;
        LOGGER.info("[worldbox] {}", String.format(Locale.ROOT,
                "沙盒相机放开朝向 yaw=%.1f pitch=%.1f（近景段交还原版）",
                yaw, pitch));
    }

    /** 回到近景需补一次原版抓取，AUI 持有光标期间暂缓交接。 */
    private static void handoffMouse(Minecraft minecraft) {
        ViewState.Phase now = ViewState.get().phase();
        ViewState.Phase prev = lastPhase;
        lastPhase = now;
        boolean grabAllowed = minecraft.isWindowActive() && minecraft.getOverlay() == null
                && !CursorReleaseController.isActive() && !AuiServices.keys().isReleaseMouseDown();
        MouseHandoff.Action action = CURSOR_HANDOFF.onFrame(prev, now, minecraft.screen != null,
                minecraft.mouseHandler.isMouseGrabbed(), grabAllowed);
        if (action == MouseHandoff.Action.NONE) {
            return;
        }
        if (action == MouseHandoff.Action.RELEASE_ONCE) {
            minecraft.mouseHandler.releaseMouse();
        } else {
            minecraft.mouseHandler.grabMouse();
        }
        LOGGER.info("[worldbox] 鼠标交接 段={}→{} 动作={} grabbed={}", prev, now, action,
                minecraft.mouseHandler.isMouseGrabbed());
    }

    /** 离开沙盘：朝向还回去、滚轮的强制撤掉（鼠标交还原版）。 */
    private static void leaveSandbox(Minecraft minecraft) {
        resetScroll();
        if (ORIENTATION.isLocked()) {
            OverviewOrientation.Saved saved = ORIENTATION.saved();
            ORIENTATION.clear();
            LocalPlayer player = minecraft.player;
            if (player != null && saved != null) {
                player.setYRot(saved.yaw());
                player.yRotO = saved.yaw();
                player.setXRot(saved.pitch());
                player.xRotO = saved.pitch();
            }
            LOGGER.info("[worldbox] {}", String.format(Locale.ROOT,
                    "离开沙盘 还原朝向 yaw=%s pitch=%s",
                    saved == null ? "null" : String.format(Locale.ROOT, "%.1f", saved.yaw()),
                    saved == null ? "null" : String.format(Locale.ROOT, "%.1f", saved.pitch())));
        }
        if (wheelForced != null) {
            wheelForced = null;
            ViewState.get().clearForce();
        }
        lastPhase = null;
        CURSOR_HANDOFF.clear();
        // 鼠标不在这里抓：离开沙盘一律交还原版（Item 146 §28）。
    }

    // ------------------------------------------------------------------ 只读口子

    /** 俯瞰段锁着的 yaw；没锁返回 {@code null}。 */
    public static Float lockedYaw() {
        return ORIENTATION.lockedYaw();
    }

    /** 相机眼睛高度；玩家没就绪返回 {@link Double#NaN}。 */
    public static double cameraHeight(Minecraft minecraft) {
        LocalPlayer player = minecraft == null ? null : minecraft.player;
        return player == null ? Double.NaN : player.getEyeY() + (scrollPlayer == player ? offset : 0);
    }

}
