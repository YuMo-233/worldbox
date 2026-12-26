package com.yumo233.worldbox.client.ui;

import java.util.Locale;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;

import org.lwjgl.glfw.GLFW;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.client.FarTerrainClient;
import com.yumo233.worldbox.client.setup.ScreenRay;
import com.yumo233.worldbox.god.GodActionKind;
import com.yumo233.worldbox.net.GodActionPayload;
import com.yumo233.worldbox.sandbox.SandboxDimension;

import net.minecraft.Util;

import net.neoforged.neoforge.network.PacketDistributor;

/**
 * 上帝能力的<b>瞄准态</b>（Item 299）：面板 / 快捷栏选中一个能力之后，不立刻执行，
 * 而是进入瞄准；左键落点、右键取消，落点取<b>光标射线</b>命中的地面格，不是屏幕中心。
 *
 * <p><b>为什么落点不能仍由服务端按玩家视线算</b>：玩家视线指向的是屏幕中心（相机前方），
 * 而玩家真正想打的是鼠标指着的那格。原来面板点一下就执行，落点只能跟着视线走；现在
 * 选中之后先进入瞄准态，落点由客户端用光标射线算出来，跟放置预览（{@code PlacementOverlay}）
 * 同一套口径（{@link ScreenRay}），落点随光标实时更新，屏幕上的光标位置画一个落点指示。</p>
 *
 * <p><b>服务端仍复核</b>：客户端算出的坐标只作为输入，{@link com.yumo233.worldbox.god.GodActionService}
 * 仍按同样的距离 / 权限 / 边界口径复核、夹住，客户端乱发也改不了口径。</p>
 *
 * <p><b>两条进路口</b>：真人鼠标走 {@code SandboxInputHandler} 的手势状态机，云端脚本
 * （Xvfb 里没有真鼠标）走脚手架的点击注入钩子（{@code PlacementInjectHook}），两条路都汇到
 * {@link #tap(Minecraft, double, double, int)} 这一个方法，没有第二套实现。</p>
 */
public final class GodAim {

    /** 瞄准指示的尺寸（GUI 像素）：十字框半宽。 */
    private static final int MARKER = 6;

    private static boolean active;
    private static String actionId = "";

    /** 光标坐标（GUI 逻辑像素）：真鼠标读 {@code mouseHandler}，调试命令注入的优先。 */
    private static double probeTicks;
    private static double probeX = Double.NaN;
    private static double probeY = Double.NaN;

    /** 本帧光标算出的落点；没算出来（射线打到天上 / 没高度图）时为空。 */
    private static boolean hasCell;
    private static int cellX;
    private static int cellZ;

    /** 落点最后一次变化时打的行，避免每帧刷屏（判据读的是这一条）。 */
    private static String lastLogKey = "";

    /** Item 261：挂着的确认是哪一条能力（超时 / 取消的日志要报出它）。 */
    private static String lastConfirmId = "";
    /** 确认条的日志去抖指纹（每帧都画，只在变化时打一行）。 */
    private static String confirmLogKey = "";

    /** 上次真正发出去的落点（判据对账用）。 */
    private static int firedX;
    private static int firedZ;
    private static boolean hasFired;

    private GodAim() {}

    // ------------------------------------------------------------------ 进 / 退瞄准

    /** 选中一个能力 → 进入瞄准态（面板格子 / 快捷栏格子 / 数字键同一条口径）。 */
    public static void arm(GodActionKind kind) {
        if (kind == null) {
            return;
        }
        String id = kind.id();
        // 同一个能力重复点：重新进入瞄准，落点重新算
        if (active && id.equals(actionId)) {
            LOGGER.info("[worldbox] 瞄准 进入 能力={} （重复选中，重进瞄准）", id);
        } else {
            active = true;
            actionId = id;
            LOGGER.info("[worldbox] 瞄准 进入 能力={} 名称={}", id, nameOf(id));
        }
        hasCell = false;
        cellX = 0;
        cellZ = 0;
        lastLogKey = "";
        hasFired = false;
        firedX = 0;
        firedZ = 0;
        // Item 261：换能力就把上一个没确认的作废，别让「上次那个能力」在 8 秒里还挂着
        GodConfirm.cancel();
    }

    /** 退出瞄准态（离开沙盘 / 收调试口时调）。 */
    public static void clear() {
        if (!active) {
            return;
        }
        active = false;
        actionId = "";
        lastLogKey = "";
    }

    public static boolean active() {
        return active;
    }

    public static String actionId() {
        return active ? actionId : "";
    }

    // ------------------------------------------------------------------ 光标

    /** 注入光标位置（GUI 逻辑像素，给云端脚本用），{@code ticks} 以内都算有效。 */
    public static void setPointer(double guiX, double guiY) {
        probeTicks = 8.0D;
        probeX = guiX;
        probeY = guiY;
        LOGGER.info("[worldbox] 瞄准 光标注入=({},{})", fmt(guiX), fmt(guiY));
    }

    /** 收掉注入的坐标（回到真鼠标）。 */
    public static void clearPointer() {
        probeTicks = 0.0D;
        probeX = Double.NaN;
        probeY = Double.NaN;
    }

    /** 真光标（GUI 逻辑像素）：调试注入的有效期间优先，否则读游戏鼠标。 */
    private static double cursorX(Minecraft minecraft) {
        if (probeTicks > 0.0D && !Double.isNaN(probeX)) {
            return probeX;
        }
        return minecraft.mouseHandler.xpos() * minecraft.getWindow().getGuiScaledWidth()
                / (double) minecraft.getWindow().getScreenWidth();
    }

    private static double cursorY(Minecraft minecraft) {
        if (probeTicks > 0.0D && !Double.isNaN(probeY)) {
            return probeY;
        }
        return minecraft.mouseHandler.ypos() * minecraft.getWindow().getGuiScaledHeight()
                / (double) minecraft.getWindow().getScreenHeight();
    }

    // ------------------------------------------------------------------ 落点

    /**
     * 本帧按光标射线刷新落点；落点变了打一行日志（云端判据读这一条，也拿它当画面指示的依据）。
     *
     * <p>在渲染线程调用：读相机必须跟渲染帧同拍，否则射线会跟屏幕上画的对不上。</p>
     */
    public static void render(GuiGraphics graphics, Minecraft minecraft) {
        // Item 261：破坏类的确认条每帧都要判超时（8 秒不动就丢），不依赖有没有在瞄准
        if (GodConfirm.tick(Util.getMillis())) {
            LOGGER.info("[worldbox] 确认 超时 丢弃 能力={}", lastConfirmId);
            lastConfirmId = "";
            confirmLogKey = "";
        }
        if (minecraft.screen != null || minecraft.level == null
                || !SandboxDimension.isSandbox(minecraft.level)) {
            return;
        }
        drawConfirmBar(graphics, minecraft);
        if (!active) {
            return;
        }
        ScreenProjector.Camera camera = SandboxInputHandler.camera(minecraft);
        double gx = cursorX(minecraft);
        double gy = cursorY(minecraft);
        int[] hit = ScreenRay.pick(camera, gx, gy, FarTerrainClient::surfaceYAt);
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
                        fmt(gx), fmt(gy), actionId);
            } else {
                LOGGER.info("[worldbox] 瞄准 光标=({},{}) 落点=({},{}) 能力={}",
                        fmt(gx), fmt(gy), cellX, cellZ, actionId);
            }
        }
        drawMarker(graphics, minecraft, gx, gy);
    }

    /**
     * 破坏类的<b>确认条</b>（Item 261）：贴屏幕上方空白带居中（版面见 {@link GodConfirm#layout}），一行说「确认对谁用什么」，
     * 一行说还剩几秒，右「确认」左「取消」。点中判定与版面同源（{@link GodConfirm#layout}），
     * 所以画在哪就能点在哪。
     */
    private static void drawConfirmBar(GuiGraphics graphics, Minecraft minecraft) {
        if (!GodConfirm.pending()) {
            return;
        }
        GodConfirm.Layout layout = GodConfirm.layout(
                minecraft.getWindow().getGuiScaledWidth(), minecraft.getWindow().getGuiScaledHeight());
        GodConfirm.Rect bar = layout.bar();
        long left = GodConfirm.remainingMs(Util.getMillis()) / 1000L + 1L;
        String title = HudText.tr("worldbox.god.confirm.title") + " " + nameOf(GodConfirm.actionId())
                + " (" + GodConfirm.cellX() + "," + GodConfirm.cellZ() + ")";
        String hint = HudText.tr("worldbox.god.confirm.hint", left);
        // 条身：破坏类用暗红底 + 红边，一眼知道这一下不可逆
        graphics.fill((int) bar.x(), (int) bar.y(), (int) (bar.x() + bar.w()), (int) (bar.y() + bar.h()),
                0xE0281418);
        graphics.fill((int) bar.x(), (int) bar.y(), (int) (bar.x() + bar.w()), (int) bar.y() + 1, 0xFFFF4040);
        graphics.fill((int) bar.x(), (int) (bar.y() + bar.h()) - 1,
                (int) (bar.x() + bar.w()), (int) (bar.y() + bar.h()), 0xFFFF4040);
        graphics.drawString(minecraft.font, title, (int) bar.x() + 6, (int) bar.y() + 4, 0xFFFFE0E0, true);
        graphics.drawString(minecraft.font, hint, (int) bar.x() + 6, (int) bar.y() + 14, 0xFFB0B8C4, true);
        drawConfirmButton(graphics, minecraft, layout.cancel(), HudText.tr("worldbox.god.confirm.cancel"), 0xFF2A3444);
        drawConfirmButton(graphics, minecraft, layout.ok(), HudText.tr("worldbox.god.confirm.ok"), 0xFFB02020);
        // 每帧都画，但只在「第一次出现 / 版面变了」时打一行（8 秒 × 60 帧刷屏会淹掉别的读数）
        String key = GodConfirm.actionId() + ":" + GodConfirm.cellX() + ":" + GodConfirm.cellZ()
                + ":" + bar.text();
        if (!key.equals(confirmLogKey)) {
            confirmLogKey = key;
            LOGGER.info("[worldbox] 确认 待确认 能力={} 落点=({},{}) 条rect={} 确认rect={} 取消rect={} 剩余={}s",
                    GodConfirm.actionId(), GodConfirm.cellX(), GodConfirm.cellZ(),
                    bar.text(), layout.ok().text(), layout.cancel().text(), left);
        }
    }

    /** 一个确认键（底色 + 边 + 居中文本）。 */
    private static void drawConfirmButton(GuiGraphics graphics, Minecraft minecraft,
            GodConfirm.Rect rect, String text, int color) {
        graphics.fill((int) rect.x(), (int) rect.y(), (int) (rect.x() + rect.w()), (int) (rect.y() + rect.h()), color);
        graphics.fill((int) rect.x(), (int) rect.y(), (int) (rect.x() + rect.w()), (int) rect.y() + 1, 0xFFFFFFFF);
        int width = minecraft.font.width(text);
        graphics.drawString(minecraft.font, text,
                (int) Math.round(rect.centerX() - width / 2.0D),
                (int) Math.round(rect.centerY() - 4.0D), 0xFFFFFFFF, true);
    }

    /** 画面落点指示：光标位置一个十字框 + 一行落点读数（不用弹窗，别挡世界视野）。 */
    private static void drawMarker(GuiGraphics graphics, Minecraft minecraft, double gx, double gy) {
        int x = (int) Math.round(gx);
        int y = (int) Math.round(gy);
        graphics.fill(x - MARKER, y - MARKER, x + MARKER, y + MARKER, 0xFF1F6FEB);
        graphics.fill(x - 1, y - MARKER - 4, x + 1, y + MARKER + 4, 0xFF1F6FEB);
        graphics.fill(x - MARKER - 4, y - 1, x + MARKER + 4, y + 1, 0xFF1F6FEB);
        String text = "瞄准 " + actionId + " 落点=" + (hasCell ? cellX + "," + cellZ : "-");
        // 一行别画到屏幕外
        int tx = Math.min(x + MARKER + 8, minecraft.getWindow().getGuiScaledWidth() - 240);
        int ty = Math.max(y - MARKER - 26, 8);
        graphics.fill(tx - 4, ty - 2, tx + 240, ty + 12, 0x90000000);
        graphics.drawString(minecraft.font, text, tx, ty, 0xFFFFFFFF, true);
    }

    // ------------------------------------------------------------------ 输入

    /**
     * 瞄准态里吃一次点击（真鼠标与脚本注入共用这一个入口）。
     *
     * @param guiX 点击的 GUI 逻辑像素横坐标
     * @param guiY 点击的 GUI 逻辑像素纵坐标
     * @param button 鼠标键（GLFW 编号：左 0 / 右 1）
     * @return 这次点击被瞄准态吃掉返回 {@code true}（调用方不该再走别的判定）
     */
    public static boolean tap(Minecraft minecraft, double guiX, double guiY, int button) {
        // Item 261：破坏类的确认条在瞄准态之外也要吃点击（点「确认」才执行、点「取消」丢掉）
        if (!active && GodConfirm.pending()) {
            if (button != GLFW.GLFW_MOUSE_BUTTON_LEFT) {
                return false;
            }
            int hit = GodConfirm.hit(GodConfirm.layout(
                    minecraft.getWindow().getGuiScaledWidth(), minecraft.getWindow().getGuiScaledHeight()), guiX, guiY);
            if (hit == GodConfirm.HIT_OK) {
                String fired = GodConfirm.confirm(Util.getMillis());
                lastConfirmId = "";
                // 同一条能力打同一格时日志指纹会跟前一次撞上，清掉才能再打一行
                confirmLogKey = "";
                if (fired == null) {
                    LOGGER.info("[worldbox] 确认 执行 丢失（已过期）");
                    return true;
                }
                GodActionKind kind = GodActionKind.fromId(fired);
                LOGGER.info("[worldbox] 确认 执行 能力={} 落点=({},{})", fired, GodConfirm.cellX(), GodConfirm.cellZ());
                send(kind, GodConfirm.cellX(), GodConfirm.cellZ(), guiX, guiY);
                return true;
            }
            if (hit == GodConfirm.HIT_CANCEL) {
                String cancelled = GodConfirm.actionId();
                lastConfirmId = "";
                confirmLogKey = "";
                GodConfirm.cancel();
                LOGGER.info("[worldbox] 确认 取消 能力={}", cancelled);
                return true;
            }
            // 点条外：这一次作废（跟「取消」同效），并把这一击交回平常流程 ——
            // 别把玩家的点击吞掉：他只是点到了别处，不是要点「确认」。
            String dropped = GodConfirm.actionId();
            lastConfirmId = "";
            confirmLogKey = "";
            GodConfirm.cancel();
            LOGGER.info("[worldbox] 确认 取消 能力={} 原因=点条外", dropped);
            return false;
        }
        if (!active) {
            return false;
        }
        if (minecraft.screen != null || minecraft.level == null
                || !SandboxDimension.isSandbox(minecraft.level)) {
            // 界面开着 / 不在沙盘：这一下归界面，别在瞄准态里硬吃
            return false;
        }
        if (button == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            fire(guiX, guiY);
            return true;
        }
        if (button == GLFW.GLFW_MOUSE_BUTTON_RIGHT) {
            cancel();
            return true;
        }
        return false;
    }

    /** 左键：按光标射线落点发出动作包（点-less 能力照发，服务端自己忽略落点）。 */
    public static void fire(double guiX, double guiY) {
        int x;
        int z;
        int[] hit = currentCell();
        if (hit == null) {
            LOGGER.info("[worldbox] 瞄准 光标=({},{}) 落点=- 未发（射线没打到地面） 能力={}",
                    fmt(guiX), fmt(guiY), actionId);
            return;
        }
        x = hit[0];
        z = hit[1];
        firedX = x;
        firedZ = z;
        hasFired = true;
        // Item 261：破坏类第一次只挂确认条、不发包；捏地形 / 视角直接发（有撤销兜底）
        GodActionKind kind = GodActionKind.fromId(actionId);
        if (GodConfirm.needsConfirm(kind)) {
            GodConfirm.request(kind, x, z, Util.getMillis());
            lastConfirmId = actionId;
            active = false;
            actionId = "";
            lastLogKey = "";
            LOGGER.info("[worldbox] 确认 请求 能力={} 落点=({},{}) 窗口={}s 未发（要点「确认」才执行）",
                    kind.id(), x, z, GodConfirm.TTL_MS / 1000L);
            return;
        }
        send(kind, x, z, guiX, guiY);
        active = false;
        actionId = "";
        lastLogKey = "";
    }

    /** 真正把动作包发出去的那一步（瞄准与确认两条路共用，只有这一个出口）。 */
    private static void send(GodActionKind kind, int x, int z, double guiX, double guiY) {
        if (kind == null) {
            return;
        }
        // Item 313：面板选中的笔刷档跟着包一起走（0 / 负数 = 这两档「没指定」，服务端回落到它那边的
        // 自定义档）。这里发的是**请求**不是授权：服务端仍然自己夹上限，客户端改不了世界边界。
        int radius = GodPanel.brushRadius();
        int amount = GodPanel.brushAmount();
        String element = GodPanel.brushElement().id();
        PacketDistributor.sendToServer(new GodActionPayload(kind.id(), true, x, z, radius, amount, element));
        LOGGER.info("[worldbox] 瞄准 落点=({},{}) 已发 能力={} 笔刷=r{} a{} 元素={} 光标=({},{})",
                x, z, kind.id(), radius, amount, element, fmt(guiX), fmt(guiY));
    }

    /** 右键：取消瞄准态，不产生任何落点动作。 */
    public static void cancel() {
        if (!active) {
            return;
        }
        LOGGER.info("[worldbox] 瞄准 取消 能力={}", actionId);
        active = false;
        actionId = "";
        lastLogKey = "";
    }

    /** 落点读数（调试命令打印给判据看）。 */
    public static String status() {
        return String.format(Locale.ROOT,
                "%s active=%s 能力=%s 落点=%s 光标=(%s,%s)",
                GodConfirm.status(),
                active ? "on" : "off",
                active ? actionId : "-",
                hasCell ? cellX + "," + cellZ : "-",
                fmt(cursorX(Minecraft.getInstance())), fmt(cursorY(Minecraft.getInstance())));
    }

    /** 当前光标射线落点（不重算状态，只算这一次射线）。 */
    private static int[] currentCell() {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.screen != null || minecraft.level == null
                || !SandboxDimension.isSandbox(minecraft.level)) {
            return null;
        }
        ScreenProjector.Camera camera = SandboxInputHandler.camera(minecraft);
        return ScreenRay.pick(camera, cursorX(minecraft), cursorY(minecraft),
                FarTerrainClient::surfaceYAt);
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
        return HudText.tr("worldbox.god.action." + id);
    }

    private static final org.slf4j.Logger LOGGER = com.yumo233.worldbox.WorldBoxMod.LOGGER;
}
