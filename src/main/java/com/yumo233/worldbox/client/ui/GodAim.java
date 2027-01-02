package com.yumo233.worldbox.client.ui;

import java.util.Locale;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.multiplayer.ClientLevel;

import org.lwjgl.glfw.GLFW;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.client.FarTerrainClient;
import com.yumo233.worldbox.client.ViewState;
import com.yumo233.worldbox.client.pixel.SandboxPixelRenderer;
import com.yumo233.worldbox.client.render.ViewTransition;
import com.yumo233.worldbox.client.setup.ScreenRay;
import com.yumo233.worldbox.client.setup.SetupClientState;
import com.yumo233.worldbox.client.ui.GodPanelLayout.Box;
import com.yumo233.worldbox.far.OceanPlane;
import com.yumo233.worldbox.god.GodActionKind;
import com.yumo233.worldbox.god.GodActionService;
import com.yumo233.worldbox.god.GodBrush;
import com.yumo233.worldbox.net.GodActionPayload;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.yumoai.client.photo.PhotoModeClient;

import net.minecraft.Util;

import net.neoforged.neoforge.network.PacketDistributor;

/**
 * 上帝工具的持用态。笔刷按下起笔，单次工具在左键短按松开时执行，右键短按放下。
 * 放置预览与工具用同一套 {@link ScreenRay} 取点，服务端复核距离、权限和边界。
 */
public final class GodAim {

    private static final int BG_RAISED = OverlayPalette.BG_RAISED;
    private static final int TEXT_PRIMARY = OverlayPalette.TEXT_PRIMARY;
    private static final String NO_GROUND = "worldbox.god.aim.no_ground";
    private static final String TOO_FAR = "worldbox.god.aim.too_far";

    private static GodActionKind selected;
    private static final GodStroke STROKE = new GodStroke();
    private static ClientLevel strokeLevel;
    private static ViewState.Phase strokePhase;
    private static ScreenProjector.Camera lastAppliedCamera;
    private static double lastAppliedGuiX;
    private static double lastAppliedGuiY;

    /** 光标坐标（GUI 逻辑像素）：真鼠标读 {@code mouseHandler}，调试命令注入的优先。 */
    private static long probeUntil;
    private static double probeX = Double.NaN;
    private static double probeY = Double.NaN;

    /** 本帧光标算出的落点；没算出来（射线打到天上 / 没高度图）时为空。 */
    private static boolean hasCell;
    private static int cellX;
    private static int cellZ;
    private static String hintKey = "";

    /** 落点最后一次变化时打的行，避免每帧刷屏（判据读的是这一条）。 */
    private static String lastLogKey = "";

    private GodAim() {}

    // ------------------------------------------------------------------ 进 / 退瞄准

    /** 选中一个能力 → 进入瞄准态（面板格子 / 快捷栏格子 / 数字键同一条口径）。 */
    public static void arm(GodActionKind kind) {
        if (kind == null) {
            return;
        }
        endStroke();
        String id = kind.id();
        if (selected == kind) {
            LOGGER.info("[worldbox] 瞄准 进入 能力={} （重复选中，重进瞄准）", id);
        } else {
            LOGGER.info("[worldbox] 瞄准 进入 能力={} 名称={}", id, nameOf(id));
        }
        selected = kind;
        hasCell = false;
        hintKey = "";
        lastLogKey = "";
    }

    /** 退出瞄准态（离开沙盘 / 收调试口时调）。 */
    public static void clear() {
        endStroke();
        selected = null;
        hasCell = false;
        hintKey = "";
        lastLogKey = "";
    }

    public static boolean active() {
        return selected != null;
    }

    public static String actionId() {
        return active() ? selected.id() : "";
    }

    /** 当前落点不可用的短原因，有效时为空。 */
    public static String hint() {
        return hintKey.isEmpty() ? "" : HudText.tr(hintKey);
    }

    // ------------------------------------------------------------------ 光标

    /** 注入光标位置（GUI 逻辑像素，调试脚本用），超时自动恢复真鼠标。 */
    public static void setPointer(double guiX, double guiY) {
        probeUntil = net.minecraft.Util.getMillis() + 8000L;
        probeX = guiX;
        probeY = guiY;
        LOGGER.info("[worldbox] 瞄准 光标注入=({},{})", fmt(guiX), fmt(guiY));
    }

    /** 收掉注入的坐标（回到真鼠标）。 */
    public static void clearPointer() {
        probeUntil = 0L;
        probeX = Double.NaN;
        probeY = Double.NaN;
    }

    /** 真光标（GUI 逻辑像素）：调试注入的有效期间优先，否则读游戏鼠标。 */
    static boolean pointerInjected() { return net.minecraft.Util.getMillis() < probeUntil; }

    static double cursorX(Minecraft minecraft) {
        if (pointerInjected() && !Double.isNaN(probeX)) {
            return probeX;
        }
        return mouseGuiX(minecraft);
    }

    static double cursorY(Minecraft minecraft) {
        if (pointerInjected() && !Double.isNaN(probeY)) {
            return probeY;
        }
        return mouseGuiY(minecraft);
    }

    /** 近景抓住鼠标时，实际瞄准位置是画面中心。 */
    static double mouseGuiX(Minecraft minecraft) {
        int width = minecraft.getWindow().getGuiScaledWidth();
        return minecraft.mouseHandler.isMouseGrabbed() ? width / 2.0D
                : CameraDragMath.windowToGui(minecraft.mouseHandler.xpos(), width, minecraft.getWindow().getScreenWidth());
    }

    static double mouseGuiY(Minecraft minecraft) {
        int height = minecraft.getWindow().getGuiScaledHeight();
        return minecraft.mouseHandler.isMouseGrabbed() ? height / 2.0D
                : CameraDragMath.windowToGui(minecraft.mouseHandler.ypos(), height, minecraft.getWindow().getScreenHeight());
    }

    // ------------------------------------------------------------------ 落点

    /**
     * 本帧按光标射线刷新落点；落点变了打一行日志（云端判据读这一条，也拿它当画面指示的依据）。
     *
     * <p>在渲染线程调用：读相机必须跟渲染帧同拍，否则射线会跟屏幕上画的对不上。</p>
     */
    public static void render(GuiGraphics graphics, Minecraft minecraft) {
        if (!toolsAvailable(minecraft, selected)) {
            hasCell = false;
            hintKey = "";
            GodPanel.aimLabel(null, null);
            return;
        }
        ScreenProjector.Camera camera = SandboxInputHandler.camera(minecraft);
        double gx = cursorX(minecraft);
        double gy = cursorY(minecraft);
        if (SandboxInputHandler.godMapCovered(minecraft, gx, gy)) {
            hasCell = false;
            hintKey = "";
            GodPanel.aimLabel(null, null);
            return;
        }
        int[] hit = pick(camera, gx, gy);
        hintKey = GodStroke.usesPoint(selected) ? pointProblem(minecraft, hit) : "";
        String key;
        if (hit == null) {
            hasCell = false;
            key = "null:" + fmt(gx) + ":" + fmt(gy);
        } else {
            hasCell = true;
            cellX = hit[0];
            cellZ = hit[1];
            key = "cell:" + cellX + ":" + cellZ + ":" + fmt(gx) + ":" + fmt(gy);
        }
        if (!key.equals(lastLogKey)) {
            lastLogKey = key;
            if (hit == null) {
                LOGGER.info("[worldbox] 瞄准 光标=({},{}) 落点=-（射线没打到地面） 能力={}",
                        fmt(gx), fmt(gy), actionId());
            } else {
                LOGGER.info("[worldbox] 瞄准 光标=({},{}) 落点=({},{}) 能力={}",
                        fmt(gx), fmt(gy), cellX, cellZ, actionId());
            }
        }
        drawMarker(graphics, camera, gx, gy);
    }

    static boolean sculpting() {
        return GodStroke.terrain(selected);
    }

    /** 地图上只标示笔刷覆盖的外圈。边缘裁剪仍由服务端判定。 */
    private static Box drawBrush(GuiGraphics graphics, ScreenProjector.Camera camera, int radius, Box cursor) {
        var pixel = SandboxPixelRenderer.readout();
        double y = pixel != null && pixel.worldLocked() ? OceanPlane.height(FarTerrainClient.seaLevel())
                : FarTerrainClient.surfaceYAt(cellX, cellZ);
        double left = cursor.x(), right = cursor.right(), top = cursor.y(), bottom = cursor.bottom();
        for (int i = 0; i < 96; i++) {
            double angle = 2.0 * Math.PI * i / 96;
            var p = ScreenProjector.project(camera, cellX + 0.5 + radius * Math.cos(angle), y,
                    cellZ + 0.5 + radius * Math.sin(angle));
            if (p == null) continue;
            left = Math.min(left, p.screenX());
            right = Math.max(right, p.screenX());
            top = Math.min(top, p.screenY());
            bottom = Math.max(bottom, p.screenY());
            if (!ScreenProjector.visible(camera, p, Double.POSITIVE_INFINITY)) continue;
            int x = (int) Math.round(p.screenX());
            int sy = (int) Math.round(p.screenY());
            graphics.fill(x - 1, sy - 1, x + 2, sy + 2, TEXT_PRIMARY);
            graphics.fill(x, sy, x + 1, sy + 1, BG_RAISED);
        }
        return new Box(left - 3, top - 3, right - left + 6, bottom - top + 6);
    }

    private static void drawMarker(GuiGraphics graphics, ScreenProjector.Camera camera, double gx, double gy) {
        int x = (int) Math.round(gx);
        int y = (int) Math.round(gy);
        String text = nameOf(actionId());
        Box bounds = new Box(x - 8, y - 8, 16, 16);
        if (!hintKey.isEmpty()) {
            text = hint();
        } else if (sculpting()) {
            int r = GodPanel.brushRadius();
            int step = GodPanel.brushAmount();
            if (hasCell && r > 0) bounds = drawBrush(graphics, camera, r, bounds);
            String range = r > 0 ? HudText.tr("worldbox.god.brush.radius", r) : HudText.tr("worldbox.god.brush.server");
            String effect = selected == GodActionKind.SCULPT_FLATTEN
                    ? HudText.tr("worldbox.god.brush.flat") : step > 0
                    ? HudText.tr("worldbox.god.brush.step", step) : HudText.tr("worldbox.god.brush.custom");
            text = HudText.tr("worldbox.god.brush.preview", text, effect, range);
        }
        graphics.fill(x - 5, y - 1, x + 6, y + 2, TEXT_PRIMARY);
        graphics.fill(x - 1, y - 5, x + 2, y + 6, TEXT_PRIMARY);
        graphics.fill(x - 4, y, x + 5, y + 1, BG_RAISED);
        graphics.fill(x, y - 4, x + 1, y + 5, BG_RAISED);
        GodPanel.aimLabel(bounds, text);
    }

    // ------------------------------------------------------------------ 输入

    /** 注入短按与真实鼠标共用按下和松开。坐标均为 GUI 逻辑像素。 */
    public static boolean tap(Minecraft minecraft, double guiX, double guiY, int button) {
        if (button == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            boolean consumed = beginStroke(minecraft, guiX, guiY);
            releaseStroke(minecraft, guiX, guiY, true);
            return consumed;
        }
        if (button == GLFW.GLFW_MOUSE_BUTTON_RIGHT && toolsAvailable(minecraft, selected)) {
            cancel();
            return true;
        }
        return false;
    }

    /** 地图左键按下。返回是否接管，命中界面或射线落空时仍拦下地图的其他点击。 */
    public static boolean beginStroke(Minecraft minecraft, double guiX, double guiY) {
        endStroke();
        if (!toolsAvailable(minecraft, selected)) {
            return false;
        }
        if (SandboxInputHandler.godMapCovered(minecraft, guiX, guiY)) {
            return true;
        }
        STROKE.begin(selected);
        strokeLevel = minecraft.level;
        strokePhase = ViewState.get().phase();
        if (GodStroke.brush(selected)) {
            sample(minecraft, guiX, guiY, true);
        }
        return true;
    }

    /** 按住期间采当前落点。经过界面或切换环境会结束这次按住，重新按下才能继续。 */
    public static void continueStroke(Minecraft minecraft, double guiX, double guiY) {
        if (!STROKE.active()) {
            return;
        }
        if (!strokeAllowed(minecraft, guiX, guiY)) {
            endStroke();
            return;
        }
        if (GodStroke.brush(selected)) {
            sample(minecraft, guiX, guiY, false);
        }
    }

    /** 单次工具只在同一次短按松开时执行，笔刷松开时停止采样。 */
    public static void releaseStroke(Minecraft minecraft, double guiX, double guiY, boolean shortClick) {
        try {
            if (shortClick && STROKE.active() && !GodStroke.brush(selected) && strokeAllowed(minecraft, guiX, guiY)) {
                sample(minecraft, guiX, guiY, true);
            }
        } finally {
            endStroke();
        }
    }

    private static boolean strokeAllowed(Minecraft minecraft, double guiX, double guiY) {
        return strokeLevel == minecraft.level && strokePhase == ViewState.get().phase()
                && toolsAvailable(minecraft, selected) && !SandboxInputHandler.godMapCovered(minecraft, guiX, guiY);
    }

    public static void endStroke() {
        STROKE.end();
        strokeLevel = null;
        strokePhase = null;
        lastAppliedCamera = null;
    }

    static boolean strokeActive() {
        return STROKE.active();
    }

    static boolean isControl(GodActionKind kind) {
        return kind == GodActionKind.SCULPT_UNDO || kind == GodActionKind.VIEW_GOD_ON
                || kind == GodActionKind.VIEW_GOD_OFF;
    }

    /** 供明确的无目标面板按钮调用，权限仍由客户端和服务端各自复核。 */
    static boolean runControl(Minecraft minecraft, GodActionKind kind) {
        if (!isControl(kind) || !toolsAvailable(minecraft, kind)) {
            return false;
        }
        endStroke();
        send(kind, false, 0, 0, 0, 0, mouseGuiX(minecraft), mouseGuiY(minecraft));
        return true;
    }

    private static boolean toolsAvailable(Minecraft minecraft, GodActionKind kind) {
        if (kind == null || minecraft.screen != null || minecraft.player == null || !SandboxDimension.isSandbox(minecraft.level)
                || minecraft.options.hideGui || ViewTransition.active() || SetupClientState.selecting()
                || PhotoModeClient.active() || EndingPanel.available()) {
            return false;
        }
        SimSnapshot snapshot = SimClientState.snapshot();
        return GodPanel.actionAllowed(minecraft, snapshot, kind);
    }

    static int[] pick(ScreenProjector.Camera camera, double guiX, double guiY) {
        int size = SimClientState.snapshot().size();
        int[] hit = ScreenRay.pick(camera, guiX, guiY, FarTerrainClient::surfaceYAt);
        if (hit == null || hit[0] < 0 || hit[0] >= size || hit[1] < 0 || hit[1] >= size) {
            return null;
        }
        return hit;
    }

    private static void sample(Minecraft minecraft, double guiX, double guiY, boolean initial) {
        int radius = GodPanel.brushRadius();
        int amount = GodPanel.brushAmount();
        // 服务器自定义档由服务器决定，客户端用已知默认档确定拖动间距与间隔。
        int samplingRadius = radius > 0 ? radius : GodBrush.RADIUS_DEFAULT;
        long now = Util.getMillis();
        if (!STROKE.ready(now, samplingRadius)) {
            return;
        }
        boolean hasPoint = GodStroke.usesPoint(selected);
        int x = 0;
        int z = 0;
        ScreenProjector.Camera camera = null;
        if (hasPoint) {
            camera = SandboxInputHandler.camera(minecraft);
            // 地形被抬高后射线可能命中另一格。真鼠标没动时，不能靠地形变化继续施放。
            if (lastAppliedCamera != null && guiX == lastAppliedGuiX && guiY == lastAppliedGuiY
                    && (!minecraft.mouseHandler.isMouseGrabbed() || camera.equals(lastAppliedCamera))) {
                return;
            }
            int[] hit = pick(camera, guiX, guiY);
            hintKey = pointProblem(minecraft, hit);
            if (!hintKey.isEmpty()) {
                if (initial && hit == null) {
                    LOGGER.info("[worldbox] 瞄准 光标=({},{}) 落点=- 未发（射线没打到地面） 能力={}",
                            fmt(guiX), fmt(guiY), actionId());
                } else if (initial) {
                    LOGGER.info("[worldbox] 瞄准 落点=({},{}) 未发（超过作用距离） 能力={}", hit[0], hit[1], actionId());
                }
                return;
            }
            x = hit[0];
            z = hit[1];
        }
        if (STROKE.applyAt(x, z, now, samplingRadius)) {
            lastAppliedCamera = camera;
            lastAppliedGuiX = guiX;
            lastAppliedGuiY = guiY;
            send(selected, hasPoint, x, z, radius, amount, guiX, guiY);
        }
    }

    private static String pointProblem(Minecraft minecraft, int[] hit) {
        if (hit == null) {
            return NO_GROUND;
        }
        // 服务端收到越距格会回退到准星，客户端拦住它以免作用在另一格。
        double distance = Math.hypot(hit[0] + 0.5D - minecraft.player.getX(), hit[1] + 0.5D - minecraft.player.getZ());
        return distance > GodActionService.reach() ? TOO_FAR : "";
    }

    private static void send(GodActionKind kind, boolean hasPoint, int x, int z, int radius, int amount,
                             double guiX, double guiY) {
        PacketDistributor.sendToServer(new GodActionPayload(kind.id(), hasPoint, x, z, radius, amount));
        if (hasPoint) {
            LOGGER.info("[worldbox] 瞄准 落点=({},{}) 已发 能力={} 笔刷=r{} a{} 光标=({},{})",
                    x, z, kind.id(), radius, amount, fmt(guiX), fmt(guiY));
        } else {
            LOGGER.info("[worldbox] 瞄准 落点=- 已发 能力={} 光标=({},{})",
                    kind.id(), fmt(guiX), fmt(guiY));
        }
    }

    /** 右键放下工具，也结束按住手势。 */
    public static void cancel() {
        if (active()) {
            LOGGER.info("[worldbox] 瞄准 取消 能力={}", actionId());
        }
        clear();
    }

    /** 落点读数（调试命令打印给判据看）。 */
    public static String status() {
        Minecraft minecraft = Minecraft.getInstance();
        return String.format(Locale.ROOT, "active=%s 能力=%s 落点=%s 光标=(%s,%s)",
                active() ? "on" : "off", active() ? actionId() : "-",
                hasCell ? cellX + "," + cellZ : "-", fmt(cursorX(minecraft)), fmt(cursorY(minecraft)));
    }

    private static String fmt(double value) {
        return String.format(Locale.ROOT, "%.1f", value);
    }

    /** 能力在面板上的显示名（跟 {@code GodPanel} 用的是同一串翻译键）。 */
    private static String nameOf(String id) {
        GodActionKind kind = GodActionKind.fromId(id);
        if (kind == null) {
            return id;
        }
        return HudText.tr("worldbox.god.action." + id.replace('.', '_'));
    }

    private static final org.slf4j.Logger LOGGER = WorldBoxMod.LOGGER;
}
