package com.yumo233.worldbox.client.ui;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.logging.LogUtils;
import com.sighs.apricityui.init.Element;

import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.phys.Vec3;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;

import org.lwjgl.glfw.GLFW;
import org.slf4j.Logger;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.advisor.CivicTarget;
import com.yumo233.worldbox.client.FarTerrainClient;
import com.yumo233.worldbox.client.LiveFov;
import com.yumo233.worldbox.client.ProjectionMorph;
import com.yumo233.worldbox.client.ViewPhase;
import com.yumo233.worldbox.client.ViewState;
import com.yumo233.worldbox.client.render.ViewTransition;
import com.yumo233.worldbox.client.setup.PlacementConfirm;
import com.yumo233.worldbox.client.setup.PlacementConfirmHud;
import com.yumo233.worldbox.client.setup.PlacementInput;
import com.yumo233.worldbox.client.setup.ScreenRay;
import com.yumo233.worldbox.client.setup.SetupClientState;
import com.yumo233.worldbox.net.SimSelectPayload;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.sandbox.SandboxDimension;

import net.neoforged.neoforge.network.PacketDistributor;

/**
 * 沙盘鼠标手势 + G 循环切城。
 *
 * <p><b>俯瞰段</b>（{@link ViewPhase#overview}，ADR 0021）：
 * <b>右键</b>按下-拖动 = 平移相机；<b>左键</b>短按（没越过
 * {@link CameraDragMath#CLICK_PIXEL_THRESHOLD}）= 点选名牌、个体或城区，或移动放置预览；
 * 左键拖动不触发点选；
 * 右键短按 = 放下地图工具，或取消开局放置预览。</p>
 *
 * <p>近景左键查看生物。王国工具在松手时拾取目标。上帝工具区分单次施放和按住笔刷。
 * 切换视角时结束正在按住的手势。</p>
 *
 * <p>G：按 id 顺序循环切换城市（Tab 还给原版玩家列表，本模组不再接）。选中先本地生效（面板立刻变），同时发
 * {@link SimSelectPayload} 给服务端，让 HUD 状态跟着走。</p>
 */
@OnlyIn(Dist.CLIENT)
@EventBusSubscriber(modid = WorldBoxMod.MODID, value = Dist.CLIENT)
public final class SandboxInputHandler {

    /** 旧版城市投影查询半径，供视野指令和参谋读取。 */
    public static final double PICK_RADIUS_PIXELS = 40.0;

    private static final Logger LOGGER = LogUtils.getLogger();

    /** 正在按的键（{@code null} = 没按）；左键（点选）或右键（平移）。 */
    private static Integer pressedButton;
    private enum Gesture { MAP, REALM_TOOL, GOD_TOOL, TOOL_RIGHT }
    private static Gesture gesture = Gesture.MAP;
    private static ClientLevel gestureLevel;
    private static long realmAimAtPress;
    private static PlayerTools.Target realmAreaStart;
    private static final PointerMotion MOTION = new PointerMotion();
    /** 这一轮手势是调试命令打进来的，别让帧轮询拿真鼠标位置去掺和。 */
    private static boolean simulated;
    private static boolean leftPressConsumed;
    private static boolean rightMenuPressConsumed;
    private static boolean nearStart, heldStart, grabbedStart;

    private SandboxInputHandler() {}

    // ------------------------------------------------------------------ 事件

    static boolean canDragTool(int x, int y) {
        Minecraft client = Minecraft.getInstance();
        return client.screen == null && client.getOverlay() == null && ViewPhase.inSandbox(client)
                && !ViewTransition.active() && !PlacementInput.placementActive(client)
                && !leftPressConsumed && pressedButton == null && !GodAim.strokeActive()
                && (!ViewPhase.near(client) || GodPanel.cursorHeld())
                && !RealmQuestionHud.covers(client, x, y)
                && !AuiHud.coversSpeedMenu(AuiHud.toLayout(x), AuiHud.toLayout(y))
                && GodPanel.checkTool(x, y, false);
    }

    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void onMouseButton(InputEvent.MouseButton.Pre event) {
        Minecraft minecraft = Minecraft.getInstance();
        int button = event.getButton();
        boolean left = button == GLFW.GLFW_MOUSE_BUTTON_LEFT;
        boolean right = button == GLFW.GLFW_MOUSE_BUTTON_RIGHT;
        // 调试拖放只走工具手势，不能因换页或短距离移动退回普通点击。
        if (left && AiscaffoldBridge.swipeDispatching()) {
            double x = GodAim.mouseGuiX(minecraft), y = GodAim.mouseGuiY(minecraft);
            if (event.getAction() == InputConstants.PRESS) {
                if (canDragTool((int) Math.round(x), (int) Math.round(y)) && GodPanel.pressTool(x, y)) {
                    leftPressConsumed = true;
                    event.setCanceled(true);
                }
            } else if (event.getAction() == InputConstants.RELEASE) {
                leftPressConsumed = false;
                if (AiscaffoldBridge.swipeCancelled()) {
                    GodPanel.cancelToolDrag();
                    event.setCanceled(true);
                } else if (GodPanel.releaseTool(x, y)) {
                    event.setCanceled(true);
                }
            }
            return;
        }
        if (RealmQuestionHud.handleMouseButton(minecraft, button, event.getAction())) {
            if (left) {
                leftPressConsumed = event.getAction() == InputConstants.PRESS;
                reset();
            }
            event.setCanceled(true);
            return;
        }
        if (event.getAction() == InputConstants.PRESS) {
            if (left) {
                leftPressConsumed = false;
            }
            if (right) rightMenuPressConsumed = false;
            if (ViewTransition.active()) {
                reset();
                event.setCanceled(true);
                return;
            }
            if (pressedButton != null && (left || right)) {
                if (button != pressedButton) {
                    leftPressConsumed = left;
                    rightMenuPressConsumed = right;
                }
                event.setCanceled(true);
                return;
            }
            if (mapInputAvailable(minecraft)) {
                double aimGuiX = GodAim.mouseGuiX(minecraft);
                double aimGuiY = GodAim.mouseGuiY(minecraft);
                double hudX = AuiHud.toLayout(aimGuiX);
                double hudY = AuiHud.toLayout(aimGuiY);
                if (left && AuiHud.speedMenuTapped(hudX, hudY)) {
                    leftPressConsumed = true;
                    event.setCanceled(true);
                    return;
                }
                if (!left && AuiHud.coversSpeedMenu(hudX, hudY)) {
                    rightMenuPressConsumed = right;
                    event.setCanceled(true);
                    return;
                }
                boolean grabbed = minecraft.mouseHandler.isMouseGrabbed();
                if ((left || right && grabbed) && PlacementInput.placementActive(minecraft)) {
                    reset();
                    if (left && !grabbed && !placementButton(aimGuiX, aimGuiY) && tapHud(aimGuiX, aimGuiY, true)) {
                        leftPressConsumed = true;
                        event.setCanceled(true);
                    }
                    return;
                }
                if (left && !grabbed && GodPanel.pressTool(aimGuiX, aimGuiY)) {
                    leftPressConsumed = true;
                    event.setCanceled(true);
                    return;
                }
                if (left && tapHud(aimGuiX, aimGuiY, true)) {
                    leftPressConsumed = true;
                    event.setCanceled(true);
                    return;
                }
                if (left && PlayerTools.targeting()) {
                    if (godMapCovered(minecraft, aimGuiX, aimGuiY)) {
                        leftPressConsumed = true;
                    } else {
                        beginMouseGesture(minecraft, button, Gesture.REALM_TOOL);
                        if (!grabbed) realmAreaStart = pickAreaCorner(minecraft, aimGuiX, aimGuiY);
                    }
                    event.setCanceled(true);
                    return;
                }
                if (left && GodAim.beginStroke(minecraft, aimGuiX, aimGuiY)) {
                    beginMouseGesture(minecraft, button, Gesture.GOD_TOOL);
                    event.setCanceled(true);
                    return;
                }
                if (right && (PlayerTools.targeting() || GodAim.active())) {
                    beginMouseGesture(minecraft, button, Gesture.TOOL_RIGHT);
                    event.setCanceled(true);
                    return;
                }
                if (left && ViewPhase.near(minecraft) && !GodAim.active()) {
                    boolean livingTarget = IndividualSelection.underCrosshair(minecraft) != null;
                    boolean picked = pickAt(minecraft, aimGuiX, aimGuiY, grabbed);
                    if (livingTarget || picked) {
                        leftPressConsumed = true;
                        event.setCanceled(true);
                        return;
                    }
                }
            }
            if (!gestureAllowed(minecraft)) {
                // 近景其余按键和沙盘外操作走原版。
                reset();
                return;
            }
            // 左键（点选 / 放置预览）与右键（平移）进手势；其余键不拦，交还原版
            if (!SandboxDragButtons.gestureButton(event.getButton())) {
                return;
            }
            beginMouseGesture(minecraft, button, Gesture.MAP);
            event.setCanceled(true);
            return;
        }
        if (event.getAction() == InputConstants.RELEASE) {
            if (left && GodPanel.releaseTool(GodAim.mouseGuiX(minecraft), GodAim.mouseGuiY(minecraft))) {
                leftPressConsumed = false;
                event.setCanceled(true);
                return;
            }
            if (right && rightMenuPressConsumed) {
                rightMenuPressConsumed = false;
                event.setCanceled(true);
                return;
            }
            boolean wasConsumed = left && leftPressConsumed;
            if (left) {
                leftPressConsumed = false;
            }
            // Item 372：日志拖动把手松手 —— 落到最后指针位置并落盘记住，不交给相机手势。
            if (EventLogPanel.isDragging() && event.getButton() == InputConstants.MOUSE_BUTTON_LEFT) {
                EventLogPanel.moveDrag(
                        AuiHud.toLayout(CameraDragMath.windowToGui(minecraft.mouseHandler.xpos(),
                                minecraft.getWindow().getGuiScaledWidth(), minecraft.getWindow().getScreenWidth())),
                        AuiHud.toLayout(CameraDragMath.windowToGui(minecraft.mouseHandler.ypos(),
                                minecraft.getWindow().getGuiScaledHeight(), minecraft.getWindow().getScreenHeight())));
                EventLogPanel.endDrag();
                event.setCanceled(true);
                return;
            }
            // Item 372 评论 e5002：底部热区拖高度松手 —— 落盘记住新高度。
            if (EventLogPanel.isResizing() && event.getButton() == InputConstants.MOUSE_BUTTON_LEFT) {
                EventLogPanel.moveResize(
                        AuiHud.toLayout(CameraDragMath.windowToGui(minecraft.mouseHandler.ypos(),
                                minecraft.getWindow().getGuiScaledHeight(), minecraft.getWindow().getScreenHeight())));
                EventLogPanel.endResize();
                event.setCanceled(true);
                return;
            }
            if (wasConsumed) {
                event.setCanceled(true);
                return;
            }
            if (pressedButton == null || pressedButton != button) {
                return;
            }
            if (!gestureAllowed(minecraft)) {
                reset();
            } else {
                finishGesture(button, minecraft.mouseHandler.xpos(), minecraft.mouseHandler.ypos());
            }
            event.setCanceled(true);
            return;
        }
        reset();
    }

    /** 原版攻击和持续破坏还会读取按键映射。在沙盘点选时拦住该入口。 */
    @SubscribeEvent
    public static void onAttack(InputEvent.InteractionKeyMappingTriggered event) {
        if (!event.isAttack()) return;
        Minecraft minecraft = Minecraft.getInstance();
        boolean held = (leftPressConsumed || pressedButton != null && pressedButton == GLFW.GLFW_MOUSE_BUTTON_LEFT)
                && GLFW.glfwGetMouseButton(
                minecraft.getWindow().getWindow(), GLFW.GLFW_MOUSE_BUTTON_LEFT) == GLFW.GLFW_PRESS;
        if (minecraft.screen == null && (ViewPhase.overview(minecraft)
                || ViewPhase.near(minecraft) && (held || IndividualSelection.underCrosshair(minecraft) != null))) {
            event.setSwingHand(false);
            event.setCanceled(true);
        }
    }

    /**
     * 拖动靠每帧比鼠标位置（原版没有「鼠标移动」可订阅的客户端事件）。
     * 一帧补一段位移，所以拖多快都不会丢。
     */
    @SubscribeEvent
    public static void onRenderFramePre(RenderFrameEvent.Pre event) {
        Minecraft minecraft = Minecraft.getInstance();
        // Item 409：上帝面板底部收纳条每帧采指针、做接近预测与弹出/收回动效（早于下面所有早退）。
        GodPanel.frame(minecraft);
        RealmHover.tick(minecraft);
        // Item 372：日志拖动把手跟手（跟相机手势是两条独立线，不共用 pressedButton）。
        if (EventLogPanel.isDragging()) {
            EventLogPanel.moveDrag(
                    AuiHud.toLayout(CameraDragMath.windowToGui(minecraft.mouseHandler.xpos(),
                            minecraft.getWindow().getGuiScaledWidth(), minecraft.getWindow().getScreenWidth())),
                    AuiHud.toLayout(CameraDragMath.windowToGui(minecraft.mouseHandler.ypos(),
                            minecraft.getWindow().getGuiScaledHeight(), minecraft.getWindow().getScreenHeight())));
        }
        // Item 372 评论 e5002：底部热区拖高度跟手（只吃 Y 位移）。
        if (EventLogPanel.isResizing()) {
            EventLogPanel.moveResize(
                    AuiHud.toLayout(CameraDragMath.windowToGui(minecraft.mouseHandler.ypos(),
                            minecraft.getWindow().getGuiScaledHeight(), minecraft.getWindow().getScreenHeight())));
        }
        if (pressedButton == null) {
            return;
        }
        if (simulated) {
            return;
        }
        if (!gestureAllowed(minecraft)) {
            reset();
            return;
        }
        dragTo(minecraft.mouseHandler.xpos(), minecraft.mouseHandler.ypos());
        if (gesture == Gesture.GOD_TOOL) sampleGodStroke(minecraft);
    }

    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void onScreenOpening(ScreenEvent.Opening event) {
        var minecraft = Minecraft.getInstance();
        if (event.getScreen() instanceof PauseScreen && mapInputAvailable(minecraft)) {
            if (!PlacementInput.placementActive(minecraft) && cancelArmedTool()) {
                event.setCanceled(true);
            } else {
                CouncilMap.clear();
            }
        }
        reset();
        RealmQuestionHud.cancelAction();
    }

    @SubscribeEvent
    public static void onKey(InputEvent.Key event) {
        if (event.getAction() != InputConstants.PRESS) {
            return;
        }
        if (event.getKey() == GLFW.GLFW_KEY_H && event.getModifiers() == 0 && GodPanel.toggleHud()) return;
        // Item 409：P 打开并聚焦上帝面板固定钮（再按失焦）；焦点在固定钮上时 Enter / 空格切换钉住。
        // 只在完整上帝面板（屏幕未开、沙盘内）且还没被别的功能占用时生效，P 不与既有热键冲突。
        if (event.getKey() == GLFW.GLFW_KEY_P && GodPanel.toggleDockFocus()) {
            return;
        }
        if ((event.getKey() == GLFW.GLFW_KEY_ENTER || event.getKey() == GLFW.GLFW_KEY_KP_ENTER
                || event.getKey() == GLFW.GLFW_KEY_SPACE) && GodPanel.dockFocusActivate()) {
            return;
        }
        // 界面开着时 G / 1~9 压根进不了后面的分支（都先判 screen == null），玩家只会以为按键坏了：
        // 这里给一行能看懂的提示（item 262），带 2 秒冷却免得连按刷屏。
        Minecraft screenMinecraft = Minecraft.getInstance();
        if (screenMinecraft.screen != null
                && (event.getKey() == GLFW.GLFW_KEY_G || hotbarSlot(event.getKey()) >= 0)) {
            screenKeyHint(event.getKey());
            return;
        }
        // 3D 快捷栏：数字键 1~9 只负责「选中第几格」，执行交给左键（主人定的口径）
        if (godHotbarKey(event.getKey())) {
            return;
        }
        // 切换城市的键是 G：Tab 不接，原版玩家列表照常（item 316）。
        if (event.getKey() != GLFW.GLFW_KEY_G) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.screen != null || minecraft.level == null || !SandboxDimension.isSandbox(minecraft.level)) {
            return;
        }
        if (com.yumo233.worldbox.client.render.ViewTransition.active()) {
            // 过渡期间不切选中（同一条「输入全部吃掉」）
            return;
        }
        SimSnapshot snapshot = SimClientState.snapshot();
        if (snapshot == null || snapshot.cities().isEmpty()) {
            return;
        }
        List<SimSnapshot.CityInfo> cities = new ArrayList<>(snapshot.cities());
        cities.sort(Comparator.comparingInt(SimSnapshot.CityInfo::id));
        int current = SimClientState.selectedKind() == SimSnapshot.SELECT_CITY ? SimClientState.selectedId() : -1;
        int nextIndex = 0;
        for (int i = 0; i < cities.size(); i++) {
            if (cities.get(i).id() == current) {
                nextIndex = (i + 1) % cities.size();
                break;
            }
        }
        SimSnapshot.CityInfo nextCity = cities.get(nextIndex);
        select(SimSnapshot.SELECT_CITY, nextCity.id());
        // item 262：切完城镜头留在原地等于没切，直接把镜头挪到新城。
        focusCity(nextCity);
    }

    /**
     * 数字键 1~9 → 上帝快捷栏（{@code GodPanel} 的 9 格）的第几格。
     *
     * <p><b>沙盘内且没开界面就接，不分视角段</b>（Item 315 返工，判据在 {@link ViewPhaseKeys#godHotbar}）：
     * 3D 视角下法术本来就以快捷栏形式显示、按数字键切换。开了界面时按键属于那个界面，不接。</p>
     *
     * @return 这次按键被上帝快捷栏吃掉了（调用方别再当 G / 其他键处理）；
     *         {@code false} = 不接管，原版照常选格
     */
    private static boolean godHotbarKey(int key) {
        int index = key - GLFW.GLFW_KEY_1;
        if (index < 0 || index >= com.yumo233.worldbox.god.GodRecents.SLOTS) {
            return false;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (!ViewPhaseKeys.godHotbar(ViewPhase.inSandbox(minecraft), minecraft.screen != null)) {
            return false;
        }
        // 消化掉这一下：点了没选中态变化也算「我处理了」，免得掉到原版那里去（原版 1~9 是快捷栏切物品）
        GodPanel.selectSlot(index);
        return true;
    }

    // ------------------------------------------------------------------ 手势状态机

    /** 真人和注入点击先交给界面。只有真人按下可以开始拖动事件日志。 */
    public static boolean tapHud(double guiX, double guiY, boolean allowDrag) {
        double hudX = AuiHud.toLayout(guiX);
        double hudY = AuiHud.toLayout(guiY);
        if (AuiHud.speedMenuTapped(hudX, hudY)) return true;
        if (GodPanel.tap(guiX, guiY)) return true;
        return EventLogPanel.handleClick(hudX, hudY)
                || (allowDrag && EventLogPanel.beginDrag(hudX, hudY))
                || SelectionPanel.handleFoldClick(hudX, hudY)
                || (allowDrag && EventLogPanel.beginResize(hudX, hudY))
                || AuiHud.controlTapped(hudX, hudY)
                || SelectionPanel.contains(hudX, hudY);
    }

    private static boolean placementButton(double guiX, double guiY) {
        return PlacementConfirm.previewing()
                && (PlacementConfirmHud.hitConfirm(guiX, guiY) || PlacementConfirmHud.hitCancel(guiX, guiY));
    }

    /** 仅判断地图是否被遮挡，不调用任何按钮或拖拽回调。 */
    static boolean godMapCovered(Minecraft minecraft, double guiX, double guiY) {
        if (!Double.isFinite(guiX) || !Double.isFinite(guiY) || guiX < 0 || guiY < 0
                || guiX >= minecraft.getWindow().getGuiScaledWidth() || guiY >= minecraft.getWindow().getGuiScaledHeight()
                || GodPanel.covers(guiX, guiY) || RealmQuestionHud.covers(minecraft, guiX, guiY)) return true;
        guiX = AuiHud.toLayout(guiX);
        guiY = AuiHud.toLayout(guiY);
        return AuiHud.coversControls(guiX, guiY)
                || inside(EventLogPanel.rootBox(), guiX, guiY) || SelectionPanel.contains(guiX, guiY);
    }

    private static boolean inside(Element.DOMRect box, double x, double y) {
        return box != null && box.width > 0 && box.height > 0
                && x >= box.x && x < box.x + box.width && y >= box.y && y < box.y + box.height;
    }

    /** 记录两帧之间越过的阈值和面板，避免绕回起点的拖动被当成短按。 */
    public static void onPointerMove(long window, double windowX, double windowY) {
        if (pressedButton == null || simulated) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (window != minecraft.getWindow().getWindow()) return;
        MOTION.observe(windowX, windowY);
        if (gesture == Gesture.GOD_TOOL && GodAim.strokeActive() && !grabbedStart
                && godMapCovered(minecraft, guiX(minecraft, windowX), guiY(minecraft, windowY))) {
            GodAim.endStroke();
        }
    }

    private static void sampleGodStroke(Minecraft minecraft) {
        if (GLFW.glfwGetMouseButton(minecraft.getWindow().getWindow(), GLFW.GLFW_MOUSE_BUTTON_LEFT) == GLFW.GLFW_PRESS) {
            GodAim.continueStroke(minecraft, GodAim.mouseGuiX(minecraft), GodAim.mouseGuiY(minecraft));
        } else {
            reset();
        }
    }

    /** 自由光标支持地图拖拽。瞄准工具也能用近景准星短按。 */
    private static boolean gestureAllowed(Minecraft minecraft) {
        if (!mapInputAvailable(minecraft)) return false;
        boolean grabbed = minecraft.mouseHandler.isMouseGrabbed();
        boolean near = ViewPhase.near(minecraft);
        if (pressedButton != null && !simulated && (minecraft.level != gestureLevel || near != nearStart
                || grabbed != grabbedStart || heldStart && !GodPanel.cursorHeld())) return false;
        return ViewPhase.overview(minecraft) || near && GodPanel.cursorHeld() && !grabbed || gesture != Gesture.MAP;
    }

    private static boolean mapInputAvailable(Minecraft minecraft) {
        return minecraft.screen == null && minecraft.getOverlay() == null && minecraft.isWindowActive()
                && ViewPhase.inSandbox(minecraft) && !ViewTransition.active();
    }

    private static void beginMouseGesture(Minecraft minecraft, int button, Gesture kind) {
        beginGesture(minecraft, button, minecraft.mouseHandler.xpos(), minecraft.mouseHandler.ypos(), kind);
    }

    private static void beginGesture(Minecraft minecraft, int button, double windowX, double windowY, Gesture kind) {
        if (!SandboxDragButtons.gestureButton(button)) {
            return;
        }
        pressedButton = button;
        gesture = kind;
        gestureLevel = minecraft.level;
        realmAimAtPress = kind == Gesture.REALM_TOOL ? PlayerTools.aimRevision() : 0;
        nearStart = ViewPhase.near(minecraft);
        heldStart = GodPanel.cursorHeld();
        grabbedStart = minecraft.mouseHandler.isMouseGrabbed();
        MOTION.start(windowX, windowY);
    }

    /** 鼠标挪到窗口像素 ({@code windowX}, {@code windowY})：先判阈值，越过就按帧补位移。 */
    private static void dragTo(double windowX, double windowY) {
        if (pressedButton == null) {
            return;
        }
        MOTION.observe(windowX, windowY);
        if (!MOTION.dragging) return;
        double dx = windowX - MOTION.lastX;
        double dy = windowY - MOTION.lastY;
        MOTION.lastX = windowX;
        MOTION.lastY = windowY;
        if (SandboxDragButtons.panButton(pressedButton) && !grabbedStart && (dx != 0.0D || dy != 0.0D)) {
            SandboxCameraController.panPixels(dx, dy);
        }
    }

    static final class PointerMotion {
        double pressX, pressY, lastX, lastY;
        boolean dragging;

        void start(double x, double y) {
            pressX = lastX = x;
            pressY = lastY = y;
            dragging = false;
        }

        void observe(double x, double y) {
            dragging |= CameraDragMath.isDrag(x - pressX, y - pressY);
        }
    }

    /** 先补最后一段位移，再用松手点处理一次点击、框选或取消。 */
    private static void finishGesture(int button, double releaseX, double releaseY) {
        if (pressedButton == null || pressedButton != button || simulated) return;
        dragTo(releaseX, releaseY);
        boolean shortClick = !MOTION.dragging;
        boolean useCrosshair = grabbedStart;
        Gesture finished = gesture;
        long aim = realmAimAtPress;
        PlayerTools.Target areaStart = realmAreaStart;
        Minecraft minecraft = Minecraft.getInstance();
        double x = useCrosshair ? GodAim.mouseGuiX(minecraft) : guiX(minecraft, releaseX);
        double y = useCrosshair ? GodAim.mouseGuiY(minecraft) : guiY(minecraft, releaseY);
        if (finished == Gesture.GOD_TOOL) {
            GodAim.releaseStroke(minecraft, x, y, shortClick);
        }
        reset();
        if (finished == Gesture.GOD_TOOL) return;
        if (finished == Gesture.REALM_TOOL) {
            if (aim != PlayerTools.aimRevision()) return;
            if (shortClick) {
                clickRealmTool(minecraft, x, y, useCrosshair);
            } else if (areaStart != null) {
                finishArea(minecraft, areaStart, x, y);
            }
            return;
        }
        if (!shortClick) return;
        if (SandboxDragButtons.clickSelectButton(button)) {
            if (!PlayerTools.targeting() && !GodAim.active()) pickAt(minecraft, x, y, useCrosshair);
        } else {
            rightClick(minecraft, x, y);
        }
    }

    private static boolean clickRealmTool(Minecraft minecraft, double x, double y, boolean useCrosshair) {
        if (!PlayerTools.targeting()) return false;
        var target = RealmHover.pick(minecraft, x, y, useCrosshair);
        if (target != null) PlayerTools.click(target);
        return true;
    }

    private static boolean rightClick(Minecraft minecraft, double x, double y) {
        if (godMapCovered(minecraft, x, y)) return true;
        if (PlacementInput.placementActive(minecraft)) return PlacementInput.cancelPreview();
        return cancelArmedTool();
    }

    private static boolean cancelArmedTool() {
        if (PlayerTools.targeting()) {
            PlayerTools.clearAim();
            return true;
        }
        if (!GodAim.active()) return false;
        GodAim.cancel();
        return true;
    }

    /** 窗口像素 → GUI 逻辑像素（横）。 */
    private static double guiX(Minecraft minecraft, double windowX) {
        return CameraDragMath.windowToGui(windowX,
                minecraft.getWindow().getGuiScaledWidth(), minecraft.getWindow().getScreenWidth());
    }

    /** 窗口像素 → GUI 逻辑像素（纵）。 */
    private static double guiY(Minecraft minecraft, double windowY) {
        return CameraDragMath.windowToGui(windowY,
                minecraft.getWindow().getGuiScaledHeight(), minecraft.getWindow().getScreenHeight());
    }

    /** 清手势状态（切段 / 关界面 / 离开沙盘都走这儿）。 */
    public static void reset() {
        GodPanel.cancelToolDrag();
        GodAim.endStroke();
        pressedButton = null;
        gesture = Gesture.MAP;
        gestureLevel = null;
        realmAreaStart = null;
        simulated = false;
        // Item 372：离开沙盘 / 手势作废时把手也松手（在拖就顺手记住当前位置）。
        EventLogPanel.endDrag();
        EventLogPanel.endResize();
    }

    /** 现在有没有按着手势（调试打印用）。 */
    public static boolean gestureActive() {
        return pressedButton != null;
    }

    // ------------------------------------------------------------------ 点选

    /**
     * 在窗口像素 ({@code windowX}, {@code windowY}) 点一下。
     *
     * @return 是否点中了地块、城、军队或个体
     */
    public static boolean pickAt(Minecraft minecraft, double windowX, double windowY) {
        double x = guiX(minecraft, windowX), y = guiY(minecraft, windowY);
        return clickRealmTool(minecraft, x, y, false) || pickAt(minecraft, x, y, false);
    }

    private static boolean pickAt(Minecraft minecraft, double guiX, double guiY, boolean useCrosshair) {
        if (minecraft.screen != null || minecraft.level == null || !SandboxDimension.isSandbox(minecraft.level)) {
            return false;
        }
        if (SetupClientState.selecting() || godMapCovered(minecraft, guiX, guiY)) {
            return false;
        }
        if (CouncilMapOverlay.pick(minecraft, guiX, guiY)) return true;
        SimSnapshot snapshot = SimClientState.snapshot();
        if (snapshot != null && snapshot.labels()) {
            var plate = NameplateOverlay.pick(minecraft, guiX, guiY);
            if (plate != null && (plate.kind() == SimSnapshot.SELECT_CITY && snapshot.city(plate.id()) != null
                    || plate.kind() == SimSnapshot.SELECT_ARMY && snapshot.army(plate.id()) != null)) {
                toggleStrategic(plate.kind(), plate.id(), null);
                return true;
            }
        }
        ScreenProjector.Camera camera = camera(minecraft);
        var individual = InspectionPicking.individual(minecraft, camera, guiX, guiY, useCrosshair);
        if (individual != null && IndividualSelection.matches(individual)) {
            select(SimSnapshot.SELECT_NONE, 0);
            return true;
        }
        if (individual != null && individual.creature() != null) {
            select(SimSnapshot.SELECT_NONE, 0);
            IndividualSelection.select(minecraft.level, individual.creature(), individual.site());
            return true;
        }
        if (individual != null && individual.entity() != null) {
            select(SimSnapshot.SELECT_NONE, 0);
            IndividualSelection.select(minecraft.level, individual.entity());
            return true;
        }
        if (snapshot == null) return false;
        if (individual != null) {
            for (var resident : snapshot.residents()) {
                if (resident.id() == individual.rosterId()) {
                    select(SimSnapshot.SELECT_NONE, 0);
                    IndividualSelection.select(minecraft.level, resident, snapshot);
                    return true;
                }
            }
        }
        var point = InspectionPicking.selectedGround(minecraft, camera, snapshot, guiX, guiY, useCrosshair);
        if (point != null) {
            var city = TerritoryClaim.cityAt(snapshot.cities(), TerritoryGround.height(),
                    FarTerrainClient.seaLevel(), point.blockX(), point.blockZ());
            if (city != null && !LandInspection.resourceAt(minecraft.level, point.blockX(), point.blockZ())) {
                toggleStrategic(SimSnapshot.SELECT_CITY, city.id(), point);
                return true;
            }
            markMapSite(point);
            return true;
        }
        select(SimSnapshot.SELECT_NONE, 0);
        return false;
    }

    /** 用两次地图拾取复现框选，供没有拖动输入的调试客户端核对预览与确认。 */
    public static boolean debugArea(int x0, int y0, int x1, int y1) {
        Minecraft client = Minecraft.getInstance();
        if (pressedButton != null || !PlayerTools.targeting() || client.mouseHandler.isMouseGrabbed()
                || !CameraDragMath.isDrag(x1 - x0, y1 - y0)) return false;
        var start = pickAreaCorner(client, x0, y0);
        return start != null && finishArea(client, start, x1, y1);
    }

    private static boolean finishArea(Minecraft client, PlayerTools.Target start, double x, double y) {
        var end = pickAreaCorner(client, x, y);
        return end != null && !end.equals(start) && PlayerTools.area(start.x0(), start.z0(), end.x0(), end.z0());
    }

    private static PlayerTools.Target pickAreaCorner(Minecraft minecraft, double x, double y) {
        var target = RealmHover.pick(minecraft, x, y, false);
        return target != null && target.city() == 0 ? target : null;
    }

    @SubscribeEvent
    public static void drawArea(net.neoforged.neoforge.client.event.RenderGuiEvent.Post event) {
        if (gesture != Gesture.REALM_TOOL || !MOTION.dragging || realmAreaStart == null
                || realmAimAtPress != PlayerTools.aimRevision()) {
            var area = PlayerTools.areaPreview();
            Minecraft mc = Minecraft.getInstance();
            if (area != null && !mc.options.hideGui && mc.screen == null && mc.getOverlay() == null
                    && ViewPhase.inSandbox(mc) && !ViewTransition.active() && !EndingPanel.available()) {
                drawOrderArea(mc, event.getGuiGraphics(), area);
            }
            return;
        }
        Minecraft client = Minecraft.getInstance();
        if (!gestureAllowed(client)) return;
        int x0 = (int) guiX(client, Math.min(MOTION.pressX, MOTION.lastX));
        int y0 = (int) guiY(client, Math.min(MOTION.pressY, MOTION.lastY));
        int x1 = (int) guiX(client, Math.max(MOTION.pressX, MOTION.lastX));
        int y1 = (int) guiY(client, Math.max(MOTION.pressY, MOTION.lastY));
        var graphics = event.getGuiGraphics();
        graphics.fill(x0, y0, x1, y1, (OverlayPalette.BG_RAISED & 0xFFFFFF) | (48 << 24));
        graphics.renderOutline(x0, y0, x1-x0, y1-y0, OverlayPalette.TEXT_PRIMARY);
    }

    /** 松手后的框按沙盘格重投影，平移或缩放不会改变已预览的范围。 */
    private static void drawOrderArea(Minecraft client, net.minecraft.client.gui.GuiGraphics graphics, PlayerTools.Target area) {
        var camera = camera(client);
        var pixel = com.yumo233.worldbox.client.pixel.SandboxPixelRenderer.readout();
        boolean flat = pixel != null && pixel.worldLocked();
        int sea = FarTerrainClient.seaLevel();
        int[] xs = {area.x0(), area.x1() + 1, area.x1() + 1, area.x0()};
        int[] zs = {area.z0(), area.z0(), area.z1() + 1, area.z1() + 1};
        for (int i = 0; i < 4; i++) {
            int next = (i + 1) % 4;
            int steps = Math.clamp(Math.abs(xs[next] - xs[i]) + Math.abs(zs[next] - zs[i]), 8, 80);
            for (int n = 0; n <= steps; n++) {
                double t = (double) n / steps;
                double x = xs[i] + t * (xs[next] - xs[i]);
                double z = zs[i] + t * (zs[next] - zs[i]);
                double y = flat ? com.yumo233.worldbox.far.OceanPlane.height(sea)
                        : Math.max(sea, FarTerrainClient.surfaceYAt(Math.min(area.x1(), (int) x), Math.min(area.z1(), (int) z)));
                var p = ScreenProjector.project(camera, x, y, z);
                if (!ScreenProjector.visible(camera, p, Double.POSITIVE_INFINITY)) continue;
                int px = (int) Math.round(p.screenX()), py = (int) Math.round(p.screenY());
                if (GodPanel.covers(px, py)) continue;
                int r = n == 0 || n == steps ? 2 : 1;
                graphics.fill(px-r, py-r, px+r+1, py+r+1, OverlayPalette.TEXT_PRIMARY);
                graphics.fill(px-r+1, py-r+1, px+r, py+r, OverlayPalette.BG_RAISED);
            }
        }
    }

    static void markMapSite(int x, int z) {
        double y = Math.max(FarTerrainClient.surfaceYAt(x, z), FarTerrainClient.seaLevel());
        markMapSite(new ScreenRay.Hit(x, z, x + 0.5, y, z + 0.5));
    }

    private static void toggleStrategic(int kind, int id, ScreenRay.Hit site) {
        if (kind == SimClientState.selectedKind() && id == SimClientState.selectedId()) {
            select(SimSnapshot.SELECT_NONE, 0);
            return;
        }
        select(kind, id);
        if (site != null) SimClientState.pinGround(id, site);
    }

    private static void markMapSite(ScreenRay.Hit point) {
        int x = point.blockX(), z = point.blockZ();
        var old = SimClientState.groundHit();
        boolean same = SimClientState.selectedKind() == SimSnapshot.SELECT_NONE && old != null
                && old.blockX() == x && old.blockZ() == z;
        select(SimSnapshot.SELECT_NONE, 0);
        if (same) return;
        CivicTarget.recordPoint(x, z);
        SimClientState.pinGround(0, point);
        var snapshot = SimClientState.snapshot();
        var map = FarTerrainClient.heightmap();
        if (snapshot != null && map != null && snapshot.size() == map.size()) {
            SimClientState.markSite(RealmMap.site(map, x, z));
        }
    }

    static void select(int kind, int id) {
        CivicTarget.clearPoint();
        SimClientState.setLocalSelection(kind, id);
        PacketDistributor.sendToServer(new SimSelectPayload(kind, id));
    }

    /** 所有可点的城 / 军队候选（屏幕坐标）。 */
    public static List<ScreenProjector.Candidate> pickCandidates(SimSnapshot snapshot, ScreenProjector.Camera camera) {
        List<ScreenProjector.Candidate> candidates = new ArrayList<>(snapshot.cities().size() + snapshot.armies().size());
        for (SimSnapshot.CityInfo city : snapshot.cities()) {
            int groundY = FarTerrainClient.surfaceYAt(city.x(), city.z());
            if (groundY < 0) {
                groundY = TerritoryClaim.FALLBACK_Y;
            }
            ScreenProjector.Projected projected = ScreenProjector.project(camera,
                    city.x() + 0.5, groundY + 6.0, city.z() + 0.5);
            if (projected != null) {
                candidates.add(new ScreenProjector.Candidate(SimSnapshot.SELECT_CITY, city.id(), projected));
            }
        }
        for (SimSnapshot.ArmyInfo army : snapshot.armies()) {
            int groundY = FarTerrainClient.surfaceYAt((int) Math.floor(SimClientState.armyX(army.id())),
                    (int) Math.floor(SimClientState.armyZ(army.id())));
            if (groundY < 0) {
                groundY = TerritoryClaim.FALLBACK_Y;
            }
            ScreenProjector.Projected projected = ScreenProjector.project(camera,
                    SimClientState.armyX(army.id()), groundY + 4.0, SimClientState.armyZ(army.id()));
            if (projected != null) {
                candidates.add(new ScreenProjector.Candidate(SimSnapshot.SELECT_ARMY, army.id(), projected));
            }
        }
        return candidates;
    }

    /**
     * 当前相机 → 纯数学相机。
     *
     * <p>fov 用 {@link LiveFov}（世界投影真正在用的那个，旁观者飞行是 77° 不是配置的 70°），
     * 否则屏幕点选会和实际画面差 1.14 倍。</p>
     */
    public static ScreenProjector.Camera camera(Minecraft minecraft) {
        Camera camera = minecraft.gameRenderer.getMainCamera();
        Vec3 position = camera.getPosition();
        double fovYDegrees = LiveFov.fovY(minecraft);
        // 正交段（且没被排障开关关掉）才填半高；渐变中用透视近似，300ms 内点选误差可接受
        double orthoHalfHeight = -1.0;
        if (!ProjectionMorph.isOrthoDisabled()
                && ViewState.get().orthoWeight() >= 1.0f) {
            orthoHalfHeight = ProjectionMorph.viewHalfHeight(
                    position.y, com.yumo233.worldbox.sandbox.SandboxParams.get().seaLevel(), fovYDegrees);
        }
        return new ScreenProjector.Camera(
                position.x, position.y, position.z,
                camera.getLookVector().x(), camera.getLookVector().y(), camera.getLookVector().z(),
                camera.getUpVector().x(), camera.getUpVector().y(), camera.getUpVector().z(),
                fovYDegrees,
                minecraft.getWindow().getGuiScaledWidth(),
                minecraft.getWindow().getGuiScaledHeight(),
                orthoHalfHeight);
    }

    // ------------------------------------------------------------------ 调试入口

    /**
     * 模拟一次「按下 → 拖动 → 松开」（给 {@code /worldbox view drag gesture} 用）。
     *
     * <p>ADR 0021 之后：{@code right} 拖动 = 平移（返回 {@code true}），{@code left}
     * 拖动不平移（返回 {@code false}，相机 XZ 不动），近景段两个键都交还原版。</p>
     *
     * @param button    GLFW 鼠标键
     * @param dxPixels  窗口像素位移（右为正）
     * @param dyPixels  窗口像素位移（下为正）
     * @return 这次拖动有没有被沙盒接管成平移（左键 / 近景段都是 {@code false}）
     */
    public static boolean debugGesture(int button, double dxPixels, double dyPixels) {
        Minecraft minecraft = Minecraft.getInstance();
        reset();
        if (!gestureAllowed(minecraft)) {
            LOGGER.info("[worldbox] 拖拽手势 button={} 未接管（{}）", button, ViewPhase.describe(minecraft));
            return false;
        }
        double cx = minecraft.getWindow().getScreenWidth() * 0.5D;
        double cy = minecraft.getWindow().getScreenHeight() * 0.5D;
        simulated = true;
        beginGesture(minecraft, button, cx, cy, Gesture.MAP);
        if (pressedButton == null) {
            reset();
            LOGGER.info("[worldbox] 拖拽手势 button={} 未接管（不是左右键，交还原版）", button);
            return false;
        }
        dragTo(cx + dxPixels, cy + dyPixels);
        int pressed = pressedButton;
        boolean taken = MOTION.dragging && SandboxDragButtons.panButton(pressed);
        reset();
        if (!taken) {
            LOGGER.info("[worldbox] 拖拽手势 button={} 位移=({},{}) 未接管（左键拖动不平移，交还原版）",
                    button, dxPixels, dyPixels);
            return false;
        }
        LOGGER.info("[worldbox] {}", String.format(Locale.ROOT,
                "拖拽手势 button=%d 位移=(%.1f,%.1f) 已接管（右键平移，松手不点选）",
                pressed, dxPixels, dyPixels));
        return true;
    }

    /** 注入已完成的短按，坐标为 GUI 逻辑像素。 */
    public static boolean debugTapButton(int button, double guiX, double guiY) {
        return tapButton(button, guiX, guiY, true);
    }

    /** 脚手架只接管沙盘工具和界面，让剩余点击继续交给注入链。 */
    public static boolean injectTapButton(int button, double guiX, double guiY) {
        return tapButton(button, guiX, guiY, false);
    }

    private static boolean tapButton(int button, double guiX, double guiY, boolean inspectMap) {
        Minecraft minecraft = Minecraft.getInstance();
        // 定向注入不依赖系统前台焦点。真人手势仍在失焦时中止。
        if (minecraft.screen != null || minecraft.getOverlay() != null || !ViewPhase.inSandbox(minecraft)
                || ViewTransition.active() || !SandboxDragButtons.gestureButton(button)) return false;
        if (pressedButton != null) return true;
        reset();
        if (SandboxDragButtons.panButton(button)) {
            return rightClick(minecraft, guiX, guiY);
        }
        if (PlacementInput.placementActive(minecraft)) {
            return !minecraft.mouseHandler.isMouseGrabbed() && !placementButton(guiX, guiY)
                    && tapHud(guiX, guiY, false) || PlacementInput.handleClick(guiX, guiY, button);
        }
        return tapHud(guiX, guiY, false) || clickRealmTool(minecraft, guiX, guiY, false)
                || GodAim.tap(minecraft, guiX, guiY, button) || inspectMap && pickAt(minecraft, guiX, guiY, false);
    }

    /** 模拟一次短按点选（窗口像素）。 */
    public static boolean debugClickAt(double windowX, double windowY) {
        reset();
        return pickAt(Minecraft.getInstance(), windowX, windowY);
    }

    /**
     * G 切城之后把镜头挪到那座城（item 262）。
     *
     * <p>沙盘相机就是本地玩家：{@code SandboxCameraController} 的平移最后一步也是 {@code player.setPos}，
     * 所以挪人就是挪镜头，不用另起一套相机状态。y 不动——高度由控制器按海平面夹好。</p>
     */
    public static void focusCity(SimSnapshot.CityInfo city) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player == null) {
            return;
        }
        focusPoint(minecraft, city.x(), city.z());
        com.yumo233.worldbox.WorldBoxMod.LOGGER.info("[worldbox] G 切城 镜头跟到 #{}({},{}) 玩家=({},{})",
                city.id(), city.x(), city.z(), Math.round(minecraft.player.getX()),
                Math.round(minecraft.player.getZ()));
    }

    static void focusPoint(Minecraft minecraft, int x, int z) {
        reset();
        minecraft.player.setPos(x + 0.5d, minecraft.player.getY(), z + 0.5d);
    }

    /** 数字键 1~9 对应的上帝面板槽位下标，不在范围返回 -1（跟 {@link #godHotbarKey(int)} 同一套算法）。 */
    private static int hotbarSlot(int key) {
        int index = key - GLFW.GLFW_KEY_1;
        return index >= 0 && index < com.yumo233.worldbox.god.GodRecents.SLOTS ? index : -1;
    }

    private static long screenKeyHintAt;

    /** 界面开着时按键不生效 → 给玩家一行提示（2 秒冷却），再打一条日志给云端判据读。 */
    private static void screenKeyHint(int key) {
        long now = System.currentTimeMillis();
        if (now - screenKeyHintAt < 2000L) {
            return;
        }
        screenKeyHintAt = now;
        AuiHud.notifyPlayer("worldbox.hud.screen.key");
        com.yumo233.worldbox.WorldBoxMod.LOGGER.info("[worldbox] 界面开着 键={} 不响应（已提示玩家）", key);
    }
}
