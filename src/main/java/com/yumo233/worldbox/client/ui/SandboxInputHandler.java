package com.yumo233.worldbox.client.ui;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.logging.LogUtils;

import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;

import org.lwjgl.glfw.GLFW;
import org.slf4j.Logger;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.client.FarTerrainClient;
import com.yumo233.worldbox.client.LiveFov;
import com.yumo233.worldbox.client.ProjectionMorph;
import com.yumo233.worldbox.client.ViewPhase;
import com.yumo233.worldbox.client.ViewState;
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
 * {@link CameraDragMath#CLICK_PIXEL_THRESHOLD}）= 点选（城 / 军队，40 像素内最近者胜，
 * 没命中就取消选中）或移动放置预览，左键拖动<b>不平移</b>（交还原版，松手也不点选）；
 * 右键短按 = 取消放置预览（没有预览时什么都不做）。</p>
 *
 * <p><b>近景段</b>（{@link ViewPhase#near}）：整段不接管左右键，原版挖/用/选照旧。从俯瞰降到
 * 近景的那一刻手势状态立刻作废，免得按着的手拖到地面后补一段位移。</p>
 *
 * <p>G：按 id 顺序循环切换城市（Tab 还给原版玩家列表，本模组不再接）。选中先本地生效（面板立刻变），同时发
 * {@link SimSelectPayload} 给服务端，让 HUD 状态跟着走。</p>
 */
@OnlyIn(Dist.CLIENT)
@EventBusSubscriber(modid = WorldBoxMod.MODID, value = Dist.CLIENT)
public final class SandboxInputHandler {

    /** 点选判定半径（屏幕像素）。 */
    public static final double PICK_RADIUS_PIXELS = 40.0;

    private static final Logger LOGGER = LogUtils.getLogger();

    /** 正在按的键（{@code null} = 没按）；左键（点选）或右键（平移）。 */
    private static Integer pressedButton;
    private static double pressX;
    private static double pressY;
    private static double lastX;
    private static double lastY;
    /** 已经越过短按阈值，转成平移了。 */
    private static boolean dragging;
    /** 这一轮手势是调试命令打进来的，别让帧轮询拿真鼠标位置去掺和。 */
    private static boolean simulated;

    /**
     * Item 708：瞄准态正在按住世界（左键按下之后、松手之前）。
     *
     * <p>不能复用 {@link #pressedButton}：那是俯瞰段手势的私有状态，近景段整段不接管时它一直是
     * {@code null}，而瞄准态在两段都要工作。所以单开一个位，跟手势互不影响。</p>
     */
    private static boolean aimHold;

    private SandboxInputHandler() {}

    // ------------------------------------------------------------------ 事件

    @SubscribeEvent
    public static void onMouseButton(InputEvent.MouseButton.Pre event) {
        Minecraft minecraft = Minecraft.getInstance();
        if (event.getAction() == InputConstants.PRESS) {
            // 圈地拖框：拖着时右键取消，只清选框不动世界信息。
            if (AreaSelectOverlay.pending()
                    && event.getButton() == InputConstants.MOUSE_BUTTON_RIGHT) {
                AreaSelectOverlay.cancel("右键");
                reset();
                event.setCanceled(true);
                return;
            }
            // 上帝面板（Item 200）先判：面板是常驻 HUD，点它的按钮不能同时触发相机平移 / 城点选。
            // 这一判放在 gestureAllowed 之前 —— 近景段（鼠标被抓回去）里面板同样在屏上，
            // 那时点它也该生效，而手势那套在近景段整段不接管。
            // 命中就吃掉这一下（cancel）：否则「放火」会顺手把城也点选了。
            if (event.getButton() == InputConstants.MOUSE_BUTTON_LEFT
                    && godPanelTapped(minecraft, event.getButton())) {
                event.setCanceled(true);
                return;
            }
            // item 296：事件日志的行 / 过滤 chip 也能点（点行飞镜头、点 chip 过滤）。
            // 和上帝面板同一个口径：只命中才吞，没命中照旧交给世界选城。
            // 还有一层：日志是常驻 HUD，但别的界面（物品栏、聊天以外的任何 screen）盖在上面时
            // 这一下属于那个界面，不能顺手把日志行也点了。
            if (minecraft.screen == null
                    && event.getButton() == InputConstants.MOUSE_BUTTON_LEFT) {
                double logGuiX = CameraDragMath.windowToGui(minecraft.mouseHandler.xpos(),
                        minecraft.getWindow().getGuiScaledWidth(), minecraft.getWindow().getScreenWidth());
                double logGuiY = CameraDragMath.windowToGui(minecraft.mouseHandler.ypos(),
                        minecraft.getWindow().getGuiScaledHeight(), minecraft.getWindow().getScreenHeight());
                // Item 372：拖动把手就在标题行上（chips 也在那一行）——先让 handleClick 认 chip / 行，
                // 都没命中才轮到把手起拖。评论 e4958 起选中信息面板的把手也在这里起拖。
                // 评论 e5002：底部 8px 热区是拖高度，排在把手之后（把手优先）。
                if (EventLogPanel.handleClick(logGuiX, logGuiY)
                        || EventLogPanel.beginDrag(logGuiX, logGuiY)
                        // Item 411：选中面板标题行的「+N」按钮排在拖动把手前面（按钮压在把手上，先认它）。
                        || SelectionPanel.handleFoldClick(logGuiX, logGuiY)
                        || SelectionPanel.beginDrag(logGuiX, logGuiY)
                        || EventLogPanel.beginResize(logGuiX, logGuiY)) {
                    event.setCanceled(true);
                    return;
                }
            }
            // item 262 + Item 298：状态条控制条上的档位/跳年/倍速芯片都能点（只命中才吞，没命中照旧交给世界选城）。
            // 只认左键：右键是相机平移，压在「+1 年」上不该被当成跳年（Item 298 复核）。
            if (event.getButton() == InputConstants.MOUSE_BUTTON_LEFT
                    && AuiHud.controlTapped(
                    CameraDragMath.windowToGui(minecraft.mouseHandler.xpos(),
                            minecraft.getWindow().getGuiScaledWidth(), minecraft.getWindow().getScreenWidth()),
                    CameraDragMath.windowToGui(minecraft.mouseHandler.ypos(),
                            minecraft.getWindow().getGuiScaledHeight(), minecraft.getWindow().getScreenHeight()))) {
                    event.setCanceled(true);
                    return;
            }
            // Item 299：瞄准态里左右键都归瞄准态（左键落点 / 右键取消）。
            // 这一句必须放在面板 / 日志 / 控制条判定**之后**、相位门**之前**：面板上的点先给面板，
            // 世界里的点才归瞄准态；近景段手势状态机整段不接管，不在这一拦就永远轮不到瞄准态。
            if (event.getButton() == InputConstants.MOUSE_BUTTON_LEFT
                    || event.getButton() == InputConstants.MOUSE_BUTTON_RIGHT) {
                double aimGuiX = CameraDragMath.windowToGui(minecraft.mouseHandler.xpos(),
                        minecraft.getWindow().getGuiScaledWidth(), minecraft.getWindow().getScreenWidth());
                double aimGuiY = CameraDragMath.windowToGui(minecraft.mouseHandler.ypos(),
                        minecraft.getWindow().getGuiScaledHeight(), minecraft.getWindow().getScreenHeight());
                int aimButton = event.getButton() == InputConstants.MOUSE_BUTTON_LEFT ? 0 : 1;
                if (aimButton == 0) {
                    // Item 708：左键按「按下」处理，不再按完就算一次短按 —— 按住不放要能连续作用。
                    // 落第一下在按下这一刻就发生（想单击的一下还是一下），按住的那部分由渲染帧推进。
                    // 右键照旧一下就算（它的语义是取消瞄准，没有「按住」可言）。
                    if (GodAim.press(minecraft, aimGuiX, aimGuiY, aimButton)) {
                        aimHold = true;
                        // 这一下被瞄准态吃掉：别顺手再去点城 / 取消放置预览
                        event.setCanceled(true);
                        return;
                    }
                } else if (GodAim.tap(minecraft, aimGuiX, aimGuiY, aimButton)) {
                    event.setCanceled(true);
                    return;
                }
            }
            if (!gestureAllowed(minecraft)) {
                // 近景段 / 离开沙盘：整段交还原版，手上的手势就地作废
                reset();
                return;
            }
            // 左键（点选 / 放置预览）与右键（平移）进手势；其余键不拦，交还原版
            if (!SandboxDragButtons.gestureButton(event.getButton())) {
                return;
            }
            if (pressedButton != null) {
                return;
            }
            beginGesture(event.getButton(), minecraft.mouseHandler.xpos(), minecraft.mouseHandler.ypos());
            return;
        }
        if (event.getAction() == InputConstants.RELEASE) {
            // Item 372：日志拖动把手松手 —— 落到最后指针位置并落盘记住，不交给相机手势。
            if (EventLogPanel.isDragging() && event.getButton() == InputConstants.MOUSE_BUTTON_LEFT) {
                EventLogPanel.moveDrag(
                        CameraDragMath.windowToGui(minecraft.mouseHandler.xpos(),
                                minecraft.getWindow().getGuiScaledWidth(), minecraft.getWindow().getScreenWidth()),
                        CameraDragMath.windowToGui(minecraft.mouseHandler.ypos(),
                                minecraft.getWindow().getGuiScaledHeight(), minecraft.getWindow().getScreenHeight()));
                EventLogPanel.endDrag();
                event.setCanceled(true);
                return;
            }
            // Item 372 评论 e4958：选中面板把手松手。
            if (SelectionPanel.isDragging() && event.getButton() == InputConstants.MOUSE_BUTTON_LEFT) {
                SelectionPanel.moveDrag(
                        CameraDragMath.windowToGui(minecraft.mouseHandler.xpos(),
                                minecraft.getWindow().getGuiScaledWidth(), minecraft.getWindow().getScreenWidth()),
                        CameraDragMath.windowToGui(minecraft.mouseHandler.ypos(),
                                minecraft.getWindow().getGuiScaledHeight(), minecraft.getWindow().getScreenHeight()));
                SelectionPanel.endDrag();
                event.setCanceled(true);
                return;
            }
            // Item 372 评论 e5002：底部热区拖高度松手 —— 落盘记住新高度。
            if (EventLogPanel.isResizing() && event.getButton() == InputConstants.MOUSE_BUTTON_LEFT) {
                EventLogPanel.moveResize(
                        CameraDragMath.windowToGui(minecraft.mouseHandler.ypos(),
                                minecraft.getWindow().getGuiScaledHeight(), minecraft.getWindow().getScreenHeight()));
                EventLogPanel.endResize();
                event.setCanceled(true);
                return;
            }
            // Item 708：瞄准态按住的那一下在这里收口。必须排在下面「pressedButton == null 就 return」
            // 之前 —— 近景段（3D）手势状态机整段不接管，pressedButton 一直是 null，照原来的顺序
            // 松手事件根本到不了瞄准层，长按就只能一直连发、永远不会停。
            if (aimHold && event.getButton() == InputConstants.MOUSE_BUTTON_LEFT) {
                aimHold = false;
                GodAim.release(minecraft,
                        CameraDragMath.windowToGui(minecraft.mouseHandler.xpos(),
                                minecraft.getWindow().getGuiScaledWidth(), minecraft.getWindow().getScreenWidth()),
                        CameraDragMath.windowToGui(minecraft.mouseHandler.ypos(),
                                minecraft.getWindow().getGuiScaledHeight(), minecraft.getWindow().getScreenHeight()),
                        0);
                reset();
                event.setCanceled(true);
                return;
            }
            if (pressedButton == null || pressedButton != event.getButton()) {
                return;
            }
            finishGesture(event.getButton(), minecraft.mouseHandler.xpos(), minecraft.mouseHandler.ypos());
            return;
        }
        aimHold = false;
        reset();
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
        // Item 372：日志拖动把手跟手（跟相机手势是两条独立线，不共用 pressedButton）。
        if (EventLogPanel.isDragging()) {
            EventLogPanel.moveDrag(
                    CameraDragMath.windowToGui(minecraft.mouseHandler.xpos(),
                            minecraft.getWindow().getGuiScaledWidth(), minecraft.getWindow().getScreenWidth()),
                    CameraDragMath.windowToGui(minecraft.mouseHandler.ypos(),
                            minecraft.getWindow().getGuiScaledHeight(), minecraft.getWindow().getScreenHeight()));
        }
        if (SelectionPanel.isDragging()) {
            SelectionPanel.moveDrag(
                    CameraDragMath.windowToGui(minecraft.mouseHandler.xpos(),
                            minecraft.getWindow().getGuiScaledWidth(), minecraft.getWindow().getScreenWidth()),
                    CameraDragMath.windowToGui(minecraft.mouseHandler.ypos(),
                            minecraft.getWindow().getGuiScaledHeight(), minecraft.getWindow().getScreenHeight()));
        }
        // Item 372 评论 e5002：底部热区拖高度跟手（只吃 Y 位移）。
        if (EventLogPanel.isResizing()) {
            EventLogPanel.moveResize(
                    CameraDragMath.windowToGui(minecraft.mouseHandler.ypos(),
                            minecraft.getWindow().getGuiScaledHeight(), minecraft.getWindow().getScreenHeight()));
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
    }

    @SubscribeEvent
    public static void onKey(InputEvent.Key event) {
        if (event.getAction() != InputConstants.PRESS) {
            return;
        }
        if (event.getKey() == GLFW.GLFW_KEY_ESCAPE && AreaSelectOverlay.pending()) {
            AreaSelectOverlay.cancel("Esc");
            reset();
            return;
        }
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

    /**
     * 这一击落在上帝面板（Item 200）的按钮 / 分类 tab 上吗？落在就执行并返回 {@code true}。
     *
     * <p>坐标：鼠标位置是<b>窗口物理像素</b>，面板缓存的包围盒是 <b>GUI 逻辑像素</b>，
     * 所以要过一遍 {@link CameraDragMath#windowToGui}（跟 {@link #pickAt} 同一套换算）。
     * 换算不出来（窗口还没建好）就当没命中，交还原版。</p>
     */
    private static boolean godPanelTapped(Minecraft minecraft, int button) {
        if (minecraft.screen != null || minecraft.level == null
                || !SandboxDimension.isSandbox(minecraft.level)) {
            return false;
        }
        if (button != InputConstants.MOUSE_BUTTON_LEFT) {
            return false;
        }
        double guiX = CameraDragMath.windowToGui(minecraft.mouseHandler.xpos(),
                minecraft.getWindow().getGuiScaledWidth(), minecraft.getWindow().getScreenWidth());
        double guiY = CameraDragMath.windowToGui(minecraft.mouseHandler.ypos(),
                minecraft.getWindow().getGuiScaledHeight(), minecraft.getWindow().getScreenHeight());
        return GodPanel.tap(guiX, guiY);
    }

    /** 手势只在「没开界面 + 沙盘 + 俯瞰段 + 不在过渡」里成立。 */
    private static boolean gestureAllowed(Minecraft minecraft) {
        return minecraft.screen == null && minecraft.level != null && ViewPhase.overview(minecraft)
                && !com.yumo233.worldbox.client.render.ViewTransition.active();
    }

    private static void beginGesture(int button, double windowX, double windowY) {
        if (!SandboxDragButtons.gestureButton(button)) {
            return;
        }
        pressedButton = button;
        pressX = windowX;
        pressY = windowY;
        lastX = windowX;
        lastY = windowY;
        dragging = false;
        if (button == InputConstants.MOUSE_BUTTON_LEFT && !SetupClientState.selecting()) {
            Minecraft minecraft = Minecraft.getInstance();
            AreaSelectOverlay.begin(guiX(minecraft, windowX), guiY(minecraft, windowY));
        }
    }

    /** 鼠标挪到窗口像素 ({@code windowX}, {@code windowY})：先判阈值，越过就按帧补位移。 */
    private static void dragTo(double windowX, double windowY) {
        if (pressedButton == null) {
            return;
        }
        if (!dragging) {
            if (!CameraDragMath.isDrag(windowX - pressX, windowY - pressY)) {
                return;
            }
            dragging = true;
            // 越过阈值这一下把「按下点到当前点」的整段位移补上，拖拽起点才对得上手指
            double dx = windowX - pressX;
            double dy = windowY - pressY;
            lastX = windowX;
            lastY = windowY;
            if (pressedButton == InputConstants.MOUSE_BUTTON_LEFT) {
                Minecraft minecraft = Minecraft.getInstance();
                AreaSelectOverlay.move(guiX(minecraft, windowX), guiY(minecraft, windowY));
            }
            panBy(dx, dy);
            return;
        }
        double dx = windowX - lastX;
        double dy = windowY - lastY;
        lastX = windowX;
        lastY = windowY;
        if (dx == 0.0D && dy == 0.0D) {
            return;
        }
        if (pressedButton == InputConstants.MOUSE_BUTTON_LEFT) {
            Minecraft minecraft = Minecraft.getInstance();
            AreaSelectOverlay.move(guiX(minecraft, windowX), guiY(minecraft, windowY));
        }
        panBy(dx, dy);
    }

    /** 只有右键拖动会平移（ADR 0021）；左键越过阈值只是「这次松手不算点击」，不平移。 */
    private static void panBy(double dxPixels, double dyPixels) {
        if (pressedButton == null || !SandboxDragButtons.panButton(pressedButton)) {
            return;
        }
        SandboxCameraController.panPixels(dxPixels, dyPixels);
    }

    /**
     * 松手：拖过就收尾（右键的位移已经按帧补完，左键拖动什么都不做），
     * 没拖过就是短按 —— 左键 = 点选（按松开落点算，ADR 0016 §4），右键 = 取消放置预览。
     */
    private static void finishGesture(int button, double releaseX, double releaseY) {
        int pressed = pressedButton;
        boolean wasDragging = dragging;
        boolean wasSimulated = simulated;
        double x = releaseX;
        double y = releaseY;
        boolean areaDragging = AreaSelectOverlay.dragging();
        if (pressed == button && wasDragging && areaDragging) {
            Minecraft minecraft = Minecraft.getInstance();
            AreaSelectOverlay.finish(minecraft, guiX(minecraft, x), guiY(minecraft, y));
        }
        reset();
        if (pressed != button || wasSimulated) {
            return;
        }
        if (wasDragging) {
            return;
        }
        Minecraft aimMinecraft = Minecraft.getInstance();
        if (SandboxDragButtons.clickSelectButton(pressed)) {
            // Item 299：瞄准态里左键 = 按光标射线落点（不走点选城）
            if (GodAim.tap(aimMinecraft, guiX(aimMinecraft, x), guiY(aimMinecraft, y), pressed)) {
                return;
            }
            pickAt(aimMinecraft, x, y);
            return;
        }
        // 右键短按：瞄准态里先取消瞄准（Item 299）；否则取消放置预览（不点选、不平移）
        if (GodAim.tap(aimMinecraft, guiX(aimMinecraft, x), guiY(aimMinecraft, y), pressed)) {
            return;
        }
        com.yumo233.worldbox.client.setup.PlacementInput.cancelPreview();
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
        pressedButton = null;
        dragging = false;
        simulated = false;
        AreaSelectOverlay.clearSilently();
        // Item 372：离开沙盘 / 手势作废时把手也松手（在拖就顺手记住当前位置）。
        EventLogPanel.endDrag();
        EventLogPanel.endResize();
        SelectionPanel.endDrag();
    }

    /** 现在有没有按着手势（调试打印用）。 */
    public static boolean gestureActive() {
        return pressedButton != null;
    }

    // ------------------------------------------------------------------ 点选

    /**
     * 在窗口像素 ({@code windowX}, {@code windowY}) 点一下。
     *
     * @return 是否点中了城或军队
     */
    public static boolean pickAt(Minecraft minecraft, double windowX, double windowY) {
        if (minecraft.screen != null || minecraft.level == null || !SandboxDimension.isSandbox(minecraft.level)) {
            return false;
        }
        // 选点模式（M6）下左键归 PlacementInput 放部落，不在这里点城
        if (com.yumo233.worldbox.client.setup.SetupClientState.selecting()) {
            return false;
        }
        SimSnapshot snapshot = SimClientState.snapshot();
        if (snapshot == null) {
            return false;
        }
        double guiX = CameraDragMath.windowToGui(windowX,
                minecraft.getWindow().getGuiScaledWidth(), minecraft.getWindow().getScreenWidth());
        double guiY = CameraDragMath.windowToGui(windowY,
                minecraft.getWindow().getGuiScaledHeight(), minecraft.getWindow().getScreenHeight());
        ScreenProjector.Camera camera = camera(minecraft);
        List<ScreenProjector.Candidate> candidates = pickCandidates(snapshot, camera);
        ScreenProjector.Candidate hit = ScreenProjector.pick(candidates, guiX, guiY, PICK_RADIUS_PIXELS);
        if (hit == null) {
            select(SimSnapshot.SELECT_NONE, 0);
        } else {
            select(hit.kind(), hit.id());
        }
        LOGGER.info("[worldbox] {}", String.format(Locale.ROOT,
                "点选 screen=(%.1f,%.1f) hit=%s 视角段=%s",
                windowX, windowY, hit == null ? "none" : (hit.kind() + "#" + hit.id()),
                ViewPhase.describe(minecraft)));
        return hit != null;
    }

    private static void select(int kind, int id) {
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
        beginGesture(button, cx, cy);
        if (pressedButton == null) {
            reset();
            LOGGER.info("[worldbox] 拖拽手势 button={} 未接管（不是左右键，交还原版）", button);
            return false;
        }
        dragTo(cx + dxPixels, cy + dyPixels);
        int pressed = pressedButton;
        boolean taken = dragging && SandboxDragButtons.panButton(pressed);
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

    /**
     * 模拟一次短按（GUI 逻辑像素 + GLFW 键号），走真手势状态机（按下 → 松开 → {@link #finishGesture}）。
     *
     * <p>云端脚手架的 {@code /api/input/tap} 只会发左键，瞄准态的「右键取消」没法从脚本那头按出来，
     * 所以给 {@code /worldbox view aim} 留了这一个口子：它进的是和真人右键<b>同一个</b>
     * {@code finishGesture} → {@link GodAim#tap} 分支，不是绕过产品逻辑直接改状态。</p>
     */
    public static boolean debugTapButton(int button, double guiX, double guiY) {
        Minecraft minecraft = Minecraft.getInstance();
        double wx = guiX * minecraft.getWindow().getScreenWidth()
                / (double) minecraft.getWindow().getGuiScaledWidth();
        double wy = guiY * minecraft.getWindow().getScreenHeight()
                / (double) minecraft.getWindow().getGuiScaledHeight();
        reset();
        // Item 708：瞄准态的短按要在**两段**都能投进去。近景（3D）段手势状态机整段不接管，
        // 原来的闸门在这里直接把注入挡掉，3D 里云端脚本一点火就是「未接管」——跟真人鼠标
        // 按下一样，在闸门前先问瞄准态，命中就走 {GodAim.tap}（按下 + 立刻松开），没命中再走手势。
        if (GodAim.active()) {
            boolean taken = GodAim.tap(minecraft, guiX, guiY, button);
            LOGGER.info("[worldbox] 短按注入 button={} 点=({},{}) 瞄准态接管={}",
                    button, guiX, guiY, taken);
            return taken;
        }
        if (!gestureAllowed(minecraft)) {
            LOGGER.info("[worldbox] 短按注入 button={} 未接管（{}）", button, ViewPhase.describe(minecraft));
            return false;
        }
        beginGesture(button, wx, wy);
        if (pressedButton == null) {
            reset();
            LOGGER.info("[worldbox] 短按注入 button={} 未接管（不是左右键，交还原版）", button);
            return false;
        }
        finishGesture(button, wx, wy);
        return true;
    }

    /** 模拟一次短按点选（窗口像素）。 */
    public static boolean debugClickAt(double windowX, double windowY) {
        reset();
        return pickAt(Minecraft.getInstance(), windowX, windowY);
    }

    /**
     * 圈地拖拽调试口：按 GUI 逻辑像素模拟「左键按下」，走跟真人一样的 {@link #beginGesture}。
     * 云端没有可直接用的拖动 API，这条只驱动同一套状态机。
     */
    public static boolean debugAreaDragStart(double guiX, double guiY) {
        Minecraft minecraft = Minecraft.getInstance();
        reset();
        if (!gestureAllowed(minecraft)) {
            LOGGER.info("[worldbox] 圈选 调试按下 未接管（{}）", ViewPhase.describe(minecraft));
            return false;
        }
        if (GodAim.active() || SetupClientState.selecting()) {
            LOGGER.info("[worldbox] 圈选 调试按下 未接管（瞄准态或布线态）");
            return false;
        }
        double windowX = guiXToWindow(minecraft, guiX);
        double windowY = guiYToWindow(minecraft, guiY);
        simulated = true;
        beginGesture(InputConstants.MOUSE_BUTTON_LEFT, windowX, windowY);
        if (pressedButton == null || !AreaSelectOverlay.pending()) {
            reset();
            LOGGER.info("[worldbox] 圈选 调试按下 未接管 button=None");
            return false;
        }
        LOGGER.info("[worldbox] {}", String.format(Locale.ROOT,
                "圈选 调试按下 屏幕=(%.1f,%.1f)", guiX, guiY));
        return true;
    }

    /** 圈地拖拽调试口：移到新位置（GUI 逻辑像素），越过阈值才算真在拖。 */
    public static boolean debugAreaDragMove(double guiX, double guiY) {
        if (pressedButton == null || pressedButton != InputConstants.MOUSE_BUTTON_LEFT) {
            return false;
        }
        Minecraft minecraft = Minecraft.getInstance();
        dragTo(guiXToWindow(minecraft, guiX), guiYToWindow(minecraft, guiY));
        return AreaSelectOverlay.dragging();
    }

    /** 圈地拖拽调试口：松开（GUI 逻辑像素），真圈定就写 WorldInfoSource。 */
    public static boolean debugAreaDragEnd(double guiX, double guiY) {
        if (pressedButton == null || pressedButton != InputConstants.MOUSE_BUTTON_LEFT) {
            return false;
        }
        boolean wasDragging = AreaSelectOverlay.dragging();
        Minecraft minecraft = Minecraft.getInstance();
        finishGesture(InputConstants.MOUSE_BUTTON_LEFT,
                guiXToWindow(minecraft, guiX), guiYToWindow(minecraft, guiY));
        return wasDragging;
    }

    /** 圈地拖拽调试口：取消当前拖框（不写 WorldInfoSource）。 */
    public static boolean debugAreaDragCancel() {
        if (!AreaSelectOverlay.pending()) {
            return false;
        }
        AreaSelectOverlay.cancel("调试取消");
        reset();
        return true;
    }

    private static double guiXToWindow(Minecraft minecraft, double guiX) {
        return guiX * minecraft.getWindow().getScreenWidth()
                / (double) minecraft.getWindow().getGuiScaledWidth();
    }

    private static double guiYToWindow(Minecraft minecraft, double guiY) {
        return guiY * minecraft.getWindow().getScreenHeight()
                / (double) minecraft.getWindow().getGuiScaledHeight();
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
        minecraft.player.setPos(city.x() + 0.5d, minecraft.player.getY(), city.z() + 0.5d);
        com.yumo233.worldbox.WorldBoxMod.LOGGER.info("[worldbox] G 切城 镜头跟到 #{}({},{}) 玩家=({},{})",
                city.id(), city.x(), city.z(), Math.round(minecraft.player.getX()),
                Math.round(minecraft.player.getZ()));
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
