package com.yumo233.worldbox.client.ui;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.logging.LogUtils;

import net.minecraft.client.Camera;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.network.PacketDistributor;

import org.lwjgl.glfw.GLFW;
import org.slf4j.Logger;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.client.FarTerrainClient;
import com.yumo233.worldbox.client.ProjectionMorph;
import com.yumo233.worldbox.client.ViewState;
import com.yumo233.worldbox.net.SimSelectPayload;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.sandbox.SandboxDimension;

/**
 * 沙盘的鼠标手势：按下 → 拖动 → 松开（工单 §4，ADR 0013 二次修订版）。
 *
 * <p>两种结局：</p>
 * <ul>
 *   <li><b>拖</b>：左右键<b>都走同一条平移路径</b>（{@link SandboxCameraController#panPixels}），
 *       地面跟手走，朝向一律不动（沙盘里禁止转头，见 {@code SandboxCameraController} 的相机 trap）；</li>
 *   <li><b>点一下</b>（按下到松开直线位移 &lt; {@link CameraDragMath#CLICK_PIXEL_THRESHOLD}）：
 *       左键照旧点城/取消选中（{@code PICK_RADIUS_PIXELS} 不变），右键原样交给原版，
 *       也就是「使用物品 / 交互」。</li>
 * </ul>
 *
 * <p>判成拖拽后，<b>松开</b>这一下会 {@code setCanceled(true)} 拦下来（按下那一瞬间还不知道
 * 是拖是点，只能让原版收到；沙盘里玩家是旁观模式，按一下不会挖也不会用），顺带把原版
 * {@code KeyMapping} 的按下态清掉，免得右键拖完 {@code keyUse} 还挂着、每 tick 触发
 * {@code startUseItem}。点一下则完全不拦，右键照旧交给原版。</p>
 *
 * <p>位移都在<b>窗口像素</b>里算（{@code mouseHandler.xpos()/ypos()} 原值），4 像素阈值按这个
 * 口径，跟 GUI 缩放无关。点击换算成 GUI 坐标再去投影（{@link ScreenProjector} 一直用 GUI
 * 缩放后的坐标系）。</p>
 *
 * <p>Tab 循环切换城市沿用原逻辑。</p>
 */
@OnlyIn(Dist.CLIENT)
@EventBusSubscriber(modid = WorldBoxMod.MODID, value = Dist.CLIENT)
public final class SandboxInputHandler {

    /** 点选判定半径（GUI 缩放后的屏幕像素）。 */
    public static final double PICK_RADIUS_PIXELS = 40.0;

    private static final Logger LOGGER = LogUtils.getLogger();

    /** 当前按着哪个键（{@code -1} = 没按）。 */
    private static int pressedButton = -1;
    /** 按下点（窗口像素）。 */
    private static double pressX;
    private static double pressY;
    /** 上一次采样点（窗口像素）。 */
    private static double lastX;
    private static double lastY;
    /** 已经升级成拖拽了（位移过阈值）。 */
    private static boolean dragging;
    /** 调试口驱动中：不要拿真鼠标位置每帧采样，免得跟合成坐标打架。 */
    private static boolean simulated;
    /** 调试口的合成光标位置（窗口像素）。 */
    private static double simulatedX;
    private static double simulatedY;

    private SandboxInputHandler() {
    }

    // ------------------------------------------------------------------ 按下 / 松开

    @SubscribeEvent
    public static void onMouseButton(InputEvent.MouseButton.Pre event) {
        int action = event.getAction();
        if (action != InputConstants.PRESS && action != InputConstants.RELEASE) {
            return;
        }
        boolean press = action == InputConstants.PRESS;
        int button = event.getButton();
        if (button != GLFW.GLFW_MOUSE_BUTTON_LEFT && button != GLFW.GLFW_MOUSE_BUTTON_RIGHT) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.screen != null || minecraft.level == null
                || !SandboxDimension.isSandbox(minecraft.level)) {
            // 不在沙盘（或打开了界面）：手上这一下作废，别让「按着」的状态跨场景留着
            if (!press) {
                reset();
            }
            return;
        }
        // 选点模式（M6）下左键归 PlacementInput 放部落，不进这套手势
        if (button == GLFW.GLFW_MOUSE_BUTTON_LEFT
                && com.yumo233.worldbox.client.setup.SetupClientState.selecting()) {
            return;
        }
        double x = minecraft.mouseHandler.xpos();
        double y = minecraft.mouseHandler.ypos();
        if (press) {
            beginPress(button, x, y);
            return;
        }
        if (button != pressedButton) {
            return;
        }
        boolean dragged = finishGesture(x, y);
        if (dragged) {
            // 拖拽不是点击：原版的按下/松开都别收到
            event.setCanceled(true);
            releaseVanillaKey(button);
            return;
        }
        if (button == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            pickAt(minecraft, x, y);
        }
        // 右键单击：什么都不做，事件不 cancel，原版照常「使用物品」
    }

    /** 每帧采样一次鼠标位置：跨过 4 像素升级成拖拽，之后逐帧把位移交给相机。 */
    @SubscribeEvent
    public static void onRenderFramePre(RenderFrameEvent.Pre event) {
        if (pressedButton < 0 || simulated) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.screen != null || minecraft.level == null
                || !SandboxDimension.isSandbox(minecraft.level)) {
            reset();
            return;
        }
        extend(minecraft.mouseHandler.xpos(), minecraft.mouseHandler.ypos());
    }

    @SubscribeEvent
    public static void onKey(InputEvent.Key event) {
        if (event.getAction() != InputConstants.PRESS || event.getKey() != GLFW.GLFW_KEY_TAB) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.screen != null || minecraft.level == null || !SandboxDimension.isSandbox(minecraft.level)) {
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
        select(SimSnapshot.SELECT_CITY, cities.get(nextIndex).id());
    }

    // ------------------------------------------------------------------ 手势状态机

    private static void beginPress(int button, double x, double y) {
        pressedButton = button;
        pressX = x;
        pressY = y;
        lastX = x;
        lastY = y;
        dragging = false;
    }

    /**
     * 采到一个新位置：没到阈值就只记着，到了就从按下点整段补上（抓地图的手感：
     * 阈值以内的那几像素不丢），之后只交增量。
     */
    private static void extend(double x, double y) {
        if (pressedButton < 0) {
            return;
        }
        if (!dragging) {
            double totalDx = x - pressX;
            double totalDy = y - pressY;
            if (!CameraDragMath.isDrag(totalDx, totalDy)) {
                lastX = x;
                lastY = y;
                return;
            }
            dragging = true;
            applyDrag(totalDx, totalDy);
            lastX = x;
            lastY = y;
            return;
        }
        applyDrag(x - lastX, y - lastY);
        lastX = x;
        lastY = y;
    }

    /**
     * 松开：先把最后一小段位移补上，再判断这一下算拖还是算点。
     *
     * @return {@code true} = 拖拽（调用方要拦原版事件），{@code false} = 点击
     */
    private static boolean finishGesture(double x, double y) {
        extend(x, y);
        boolean wasDragging = dragging;
        reset();
        return wasDragging;
    }

    private static void applyDrag(double dxPixels, double dyPixels) {
        // 左右键同一个动作：平移地面（ADR 0013 二次修订 §3）
        SandboxCameraController.panPixels(dxPixels, dyPixels);
    }

    private static void reset() {
        pressedButton = -1;
        dragging = false;
        pressX = 0.0D;
        pressY = 0.0D;
        lastX = 0.0D;
        lastY = 0.0D;
    }

    /**
     * 拖拽把原版的按下拦掉了，原版 {@code KeyMapping} 的那一位可能还停在上一次的状态，
     * 手动松开一次（否则右键拖完会一直 {@code startUseItem}）。
     */
    private static void releaseVanillaKey(int button) {
        try {
            KeyMapping.set(InputConstants.Type.MOUSE.getOrCreate(button), false);
        } catch (RuntimeException ignored) {
            // 按键表还没建好（极早启动）就没什么要松的
        }
    }

    // ------------------------------------------------------------------ 点选

    /** 左键单击：把每座城（名牌位置）和每支军队（旗帜位置）投到屏幕上，40 像素内最近的那个胜出。 */
    private static void pickAt(Minecraft minecraft, double windowPixelX, double windowPixelY) {
        SimSnapshot snapshot = SimClientState.snapshot();
        if (snapshot == null) {
            return;
        }
        double mouseX = CameraDragMath.windowToGui(windowPixelX,
                minecraft.getWindow().getGuiScaledWidth(), minecraft.getWindow().getScreenWidth());
        double mouseY = CameraDragMath.windowToGui(windowPixelY,
                minecraft.getWindow().getGuiScaledHeight(), minecraft.getWindow().getScreenHeight());
        ScreenProjector.Camera camera = camera(minecraft);
        List<ScreenProjector.Candidate> candidates = pickCandidates(snapshot, camera);
        ScreenProjector.Candidate hit = ScreenProjector.pick(candidates, mouseX, mouseY, PICK_RADIUS_PIXELS);
        LOGGER.info("[worldbox] 点选换算 window=({},{}) gui=({},{}) 候选={} 命中={}",
                fmt(windowPixelX), fmt(windowPixelY), fmt(mouseX), fmt(mouseY), candidates.size(),
                hit == null ? "null" : hit.id());
        if (hit == null) {
            select(SimSnapshot.SELECT_NONE, 0);
        } else {
            select(hit.kind(), hit.id());
        }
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

    /** 当前相机 → 纯数学相机。 */
    public static ScreenProjector.Camera camera(Minecraft minecraft) {
        Camera camera = minecraft.gameRenderer.getMainCamera();
        Vec3 position = camera.getPosition();
        // 视角跟「真正在用的投影」走：滑块值和活投影能差 10% 以上（实测 70° vs 77°），
        // 按滑块算会让点击/拖拽的落点偏离光标。
        double liveM11 = SandboxCameraController.worldProjectionM11;
        if (!Double.isFinite(liveM11) || liveM11 <= 1.0e-6 || liveM11 > 8.0) {
            liveM11 = Double.NaN;
        }
        double fovYDegrees = CameraDragMath.fovYFromProjectionM11(liveM11, minecraft.options.fov().get());
        // 正交段（且没被排障开关关掉）才填半高；渐变中用透视近似，300ms 内点选误差可接受
        double orthoHalfHeight = -1.0;
        if (!ProjectionMorph.isOrthoDisabled()
                && ViewState.get().orthoWeight() >= 1.0f) {
            orthoHalfHeight = (liveM11 > 1.0e-6 && liveM11 < 0.2)
                    ? 1.0 / liveM11
                    : ProjectionMorph.viewHalfHeight(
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

    // ------------------------------------------------------------------ 调试口（G71 / G75 / G76 取证）

    /**
     * 合成一次「按下」：起手点放在窗口中心。
     *
     * <p>环境里的合成鼠标事件进不了 GLFW（mcadb 没有 GLFW 注入），所以拖拽/滚轮门禁只能
     * 用这个入口走<b>同一条</b>状态机与换算路径。真实鼠标走 {@link #onMouseButton}。</p>
     */
    public static void debugPress(int button) {
        Minecraft minecraft = Minecraft.getInstance();
        simulated = true;
        simulatedX = minecraft.getWindow().getScreenWidth() / 2.0D;
        simulatedY = minecraft.getWindow().getScreenHeight() / 2.0D;
        beginPress(button, simulatedX, simulatedY);
        LOGGER.info("[worldbox] 拖拽模拟 按下 button={} at=({},{})", button, fmt(simulatedX), fmt(simulatedY));
    }

    /** 合成一次「移动 dx / dy 个窗口像素」（一次调用 = 一帧的采样量）。 */
    public static void debugMove(double dxPixels, double dyPixels) {
        if (pressedButton < 0) {
            return;
        }
        simulated = true;
        simulatedX += dxPixels;
        simulatedY += dyPixels;
        extend(simulatedX, simulatedY);
        LOGGER.info("[worldbox] 拖拽模拟 移动 dx={} dy={} at=({},{}) 拖动={} 累计位移=({},{})",
                fmt(dxPixels), fmt(dyPixels), fmt(simulatedX), fmt(simulatedY), dragging,
                fmt(lastX - pressX), fmt(lastY - pressY));
    }

    /**
     * 合成一次「左键单击」：坐标给 GUI 缩放后的屏幕像素（和 {@code ScreenProjector} 一个口径），
     * 内部换回窗口像素再走与真实松开完全相同的 {@link #pickAt} 路径。
     */
    public static void debugClickAt(double guiX, double guiY) {
        Minecraft minecraft = Minecraft.getInstance();
        double windowX = CameraDragMath.guiToWindow(guiX,
                minecraft.getWindow().getGuiScaledWidth(), minecraft.getWindow().getScreenWidth());
        double windowY = CameraDragMath.guiToWindow(guiY,
                minecraft.getWindow().getGuiScaledHeight(), minecraft.getWindow().getScreenHeight());
        beginPress(GLFW.GLFW_MOUSE_BUTTON_LEFT, windowX, windowY);
        finishGesture(windowX, windowY);
        pickAt(minecraft, windowX, windowY);
        LOGGER.info("[worldbox] 点击模拟 gui=({},{}) 选中={}:{}", fmt(guiX), fmt(guiY),
                SimClientState.selectedKind(), SimClientState.selectedId());
    }

    /**
     * 合成一次「松开」。
     *
     * @return 按下到松开的直线位移（窗口像素）
     */
    public static double debugRelease() {
        if (pressedButton < 0) {
            return 0.0D;
        }
        int button = pressedButton;
        double dx = simulatedX - pressX;
        double dy = simulatedY - pressY;
        boolean dragged = finishGesture(simulatedX, simulatedY);
        if (!dragged && button == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            pickAt(Minecraft.getInstance(), simulatedX, simulatedY);
        }
        simulated = false;
        double distance = Math.hypot(dx, dy);
        LOGGER.info("[worldbox] 拖拽模拟 松开 button={} 位移={} 判定={}",
                button, fmt(distance), dragged ? "拖拽" : "点击");
        return distance;
    }

    /** 当前按着哪个键（调试打印 / 断言用）。 */
    public static int pressedButton() {
        return pressedButton;
    }

    public static boolean dragging() {
        return dragging;
    }

    private static String fmt(double value) {
        return String.format(java.util.Locale.ROOT, "%.1f", value);
    }
}
