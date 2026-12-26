package com.yumo233.worldbox.client.ui;

import java.util.Locale;

import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;

import org.lwjgl.glfw.GLFW;

import com.yumo233.worldbox.client.FarTerrainClient;
import com.yumo233.worldbox.client.ViewPhase;
import com.yumo233.worldbox.client.setup.ScreenRay;
import com.yumo233.worldbox.god.GodActionKind;
import com.yumo233.worldbox.net.GodActionPayload;
import com.yumo233.worldbox.sandbox.SandboxDimension;

import net.neoforged.neoforge.network.PacketDistributor;

/**
 * 上帝能力的<b>瞄准态</b>（Item 299；单击 / 长按判定见 Item 708）：面板 / 快捷栏选中一个能力之后，
 * 不立刻执行，而是进入瞄准；左键落点、右键取消，落点取<b>光标射线</b>命中的地面格。
 *
 * <p><b>落点为什么由客户端算</b>：玩家视线指向的是屏幕中心（相机前方），而玩家真正想打的是
 * 鼠标指着的那格。落点与放置预览（{@code PlacementOverlay}）同一套口径（{@link ScreenRay}），
 * 落点随光标实时更新，屏幕上的光标位置画一个落点指示。近景（3D）段鼠标被抓进窗口、光标就是
 * 准星，所以那一段直接按屏幕正中算 —— 读 {@code mouseHandler} 的坐标在抓鼠标时是冻住的，
 * 照它算射线会一直打到天上，看起来就像「3D 里怎么点都不动」。</p>
 *
 * <p><b>单击 / 长按</b>：按下就落第一下（不等阈值，想单击的一下就是一下），按住超过
 * {@link GodHold#HOLD_MS} 才原地连发，按住挪到别的格子按格落笔。落点之后<b>不退出瞄准</b>，
 * 还能接着点 / 接着画；只有右键（或离开沙盘）才取消。判定全在 {@link GodHold}，这里只管发包。</p>
 *
 * <p><b>服务端仍复核</b>：客户端算出的坐标只作为输入，{@link com.yumo233.worldbox.god.GodActionService}
 * 仍按同样的距离 / 权限 / 边界口径复核、夹住，客户端乱发也改不了口径。</p>
 *
 * <p><b>三个进路口</b>：真人鼠标按下 / 松开 / 每帧走 {@code SandboxInputHandler} 与渲染帧，
 * 云端脚本（Xvfb 里没有真鼠标）走脚手架的点击注入钩子（{@code PlacementInjectHook}）与
 * {@code /worldbox view aim ...} 命令，全部汇到本类的方法上，没有第二套实现。</p>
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

    /** 单击 / 长按判定（Item 708）。 */
    private static final GodHold HOLD = new GodHold();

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
        HOLD.drop();
        hasCell = false;
        cellX = 0;
        cellZ = 0;
        lastLogKey = "";
    }

    /** 退出瞄准态（离开沙盘 / 收调试口时调）。 */
    public static void clear() {
        HOLD.drop();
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

    /** 正在按住世界（长按中）。 */
    public static boolean holding() {
        return HOLD.pressed();
    }

    /** 这次按住到此刻一共落了几发（云端取证读数用）。 */
    public static int fires() {
        return HOLD.fires();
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

    /**
     * 近景（3D）段光标就是准星。
     *
     * <p>那一段鼠标被抓进窗口（{@code MouseHandlerMixin} 只拦俯瞰段的 {@code grabMouse}），
     * {@code mouseHandler} 的坐标从抓进去那一刻起就不动了 —— 照它算射线，等于永远拿一个
     * 过期位置去打天。屏幕上玩家看的就是准星，所以那一段按屏幕正中算，跟原版准星一致。</p>
     */
    private static boolean crosshair(Minecraft minecraft) {
        return ViewPhase.near(minecraft) && minecraft.screen == null;
    }

    /** 真光标（GUI 逻辑像素）：调试注入的有效期间优先，否则读游戏鼠标（近景段取准星）。 */
    private static double cursorX(Minecraft minecraft) {
        if (probeTicks > 0.0D && !Double.isNaN(probeX)) {
            return probeX;
        }
        if (crosshair(minecraft)) {
            return minecraft.getWindow().getGuiScaledWidth() / 2.0D;
        }
        return minecraft.mouseHandler.xpos() * minecraft.getWindow().getGuiScaledWidth()
                / (double) minecraft.getWindow().getScreenWidth();
    }

    private static double cursorY(Minecraft minecraft) {
        if (probeTicks > 0.0D && !Double.isNaN(probeY)) {
            return probeY;
        }
        if (crosshair(minecraft)) {
            return minecraft.getWindow().getGuiScaledHeight() / 2.0D;
        }
        return minecraft.mouseHandler.ypos() * minecraft.getWindow().getGuiScaledHeight()
                / (double) minecraft.getWindow().getScreenHeight();
    }

    // ------------------------------------------------------------------ 落点

    /**
     * 本帧按光标射线刷新落点；按住时按判定再落（长按 / 拖画），落点变了打一行日志。
     *
     * <p>在渲染线程调用：读相机必须跟渲染帧同拍，否则射线会跟屏幕上画的对不上。</p>
     */
    public static void render(GuiGraphics graphics, Minecraft minecraft) {
        if (minecraft.screen != null || minecraft.level == null
                || !SandboxDimension.isSandbox(minecraft.level)) {
            // 界面盖上来 / 离开沙盘：按住的那一下作废，别等界面关掉又自己接着发
            HOLD.drop();
            return;
        }
        if (!active) {
            HOLD.drop();
            return;
        }
        ScreenProjector.Camera camera = SandboxInputHandler.camera(minecraft);
        double gx = cursorX(minecraft);
        double gy = cursorY(minecraft);
        int[] hit = ScreenRay.pick(camera, gx, gy, FarTerrainClient::surfaceYAt);
        if (hit == null) {
            hasCell = false;
        } else {
            hasCell = true;
            cellX = hit[0];
            cellZ = hit[1];
        }
        String key;
        if (hit == null) {
            key = "null:" + fmt(gx) + ":" + fmt(gy);
        } else {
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
        if (HOLD.frame(gx, gy, cellX, cellZ, hasCell, Util.getMillis())) {
            fireAt(cellX, cellZ, gx, gy);
        }
        drawMarker(graphics, minecraft, gx, gy);
    }

    /** 画面落点指示：光标位置一个十字框 + 一行落点读数（不用弹窗，别挡世界视野）。 */
    private static void drawMarker(GuiGraphics graphics, Minecraft minecraft, double gx, double gy) {
        int x = (int) Math.round(gx);
        int y = (int) Math.round(gy);
        graphics.fill(x - MARKER, y - MARKER, x + MARKER, y + MARKER, 0xFF1F6FEB);
        graphics.fill(x - 1, y - MARKER - 4, x + 1, y + MARKER + 4, 0xFF1F6FEB);
        graphics.fill(x - MARKER - 4, y - 1, x + MARKER + 4, y + 1, 0xFF1F6FEB);
        String text = "瞄准 " + actionId + " 落点=" + (hasCell ? cellX + "," + cellZ : "-")
                + (HOLD.pressed() ? " 按住×" + HOLD.fires() : "");
        // 一行别画到屏幕外
        int tx = Math.min(x + MARKER + 8, minecraft.getWindow().getGuiScaledWidth() - 240);
        int ty = Math.max(y - MARKER - 26, 8);
        graphics.fill(tx - 4, ty - 2, tx + 240, ty + 12, 0x90000000);
        graphics.drawString(minecraft.font, text, tx, ty, 0xFFFFFFFF, true);
    }

    // ------------------------------------------------------------------ 输入

    /**
     * 按下：瞄准态里左键落第一下并进入按住态，右键取消瞄准。
     *
     * <p>真鼠标与脚本注入共用这一个入口。被瞄准态吃掉返回 {@code true}，调用方不该再走别的判定。</p>
     */
    public static boolean press(Minecraft minecraft, double guiX, double guiY, int button) {
        if (button == GLFW.GLFW_MOUSE_BUTTON_RIGHT) {
            if (!active) {
                return false;
            }
            cancel();
            return true;
        }
        if (button != GLFW.GLFW_MOUSE_BUTTON_LEFT) {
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
        // 近景段光标就是准星，跟 currentCell() / frame() 用的是同一对坐标；这里把传入的注入坐标
        // 换成准星，不然「按住锚点」和「每帧落点」两套坐标，3D 下判定会飘。
        if (crosshair(minecraft)) {
            guiX = cursorX(minecraft);
            guiY = cursorY(minecraft);
        }
        int[] hit = currentCell();
        boolean fired = HOLD.press(guiX, guiY, hit == null ? 0 : hit[0], hit == null ? 0 : hit[1],
                hit != null, Util.getMillis());
        if (fired) {
            fireAt(hit[0], hit[1], guiX, guiY);
        } else {
            LOGGER.info("[worldbox] 瞄准 光标=({},{}) 落点=- 未发（射线没打到地面） 能力={}",
                    fmt(guiX), fmt(guiY), actionId);
        }
        return true;
    }

    /** 松开：结束按住态（长按停在这里）。不是本类吃下的那一次返回 {@code false}。 */
    public static boolean release(Minecraft minecraft, double guiX, double guiY, int button) {
        if (!HOLD.pressed() || button != GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            return false;
        }
        long now = Util.getMillis();
        boolean longPress = HOLD.longPress(now);
        long held = HOLD.release(now);
        LOGGER.info("[worldbox] 瞄准 松开 能力={} 按住={}ms 长按={} 次数={}",
                actionId, held, longPress ? "是" : "否", HOLD.fires());
        return true;
    }

    /**
     * 瞄准态里吃一次点击（脚本注入的一下 = 按下 + 立刻松开，与真人单击同效）。
     *
     * @return 这次点击被瞄准态吃掉返回 {@code true}（调用方不该再走别的判定）
     */
    public static boolean tap(Minecraft minecraft, double guiX, double guiY, int button) {
        boolean taken = press(minecraft, guiX, guiY, button);
        if (taken) {
            release(minecraft, guiX, guiY, button);
        }
        return taken;
    }

    /** 左键：按光标射线落点发出动作包（点-less 能力照发，服务端自己忽略落点）。 */
    public static void fire(double guiX, double guiY) {
        int[] hit = currentCell();
        if (hit == null) {
            LOGGER.info("[worldbox] 瞄准 光标=({},{}) 落点=- 未发（射线没打到地面） 能力={}",
                    fmt(guiX), fmt(guiY), actionId);
            return;
        }
        fireAt(hit[0], hit[1], guiX, guiY);
    }

    /**
     * 落一次（单击的第一下、长按的每一发、拖画的每一格都走这里）。
     *
     * <p>Item 710：上帝面板不再有确认条，这里直接发；撤销兜底仍在服务端（{@code GodUndo}）。</p>
     */
    private static void fireAt(int x, int z, double guiX, double guiY) {
        GodActionKind kind = GodActionKind.fromId(actionId);
        if (kind == null) {
            return;
        }
        send(kind, x, z, guiX, guiY);
    }

    /** 真正把动作包发出去的那一步（只有这一个出口）。 */
    private static void send(GodActionKind kind, int x, int z, double guiX, double guiY) {
        if (kind == null) {
            return;
        }
        // Item 313：面板选中的笔刷档跟着包一起走（0 / 负数 = 这两档「没指定」，服务端回落到它那边的
        // 自定义档）。这里发的是**请求**不是授权：服务端仍然自己夹上限，客户端改不了世界边界。
        int radius = GodPanel.brushRadius();
        int amount = GodPanel.brushAmount();
        PacketDistributor.sendToServer(new GodActionPayload(kind.id(), true, x, z, radius, amount));
        LOGGER.info("[worldbox] 瞄准 落点=({},{}) 已发 能力={} 笔刷=r{} a{} 光标=({},{})",
                x, z, kind.id(), radius, amount, fmt(guiX), fmt(guiY));
    }

    /** 右键：取消瞄准态，不产生任何落点动作。 */
    public static void cancel() {
        HOLD.drop();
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
        Minecraft minecraft = Minecraft.getInstance();
        return String.format(Locale.ROOT,
                "active=%s 能力=%s 落点=%s 光标=(%s,%s) 按住=%s 次数=%s",
                active ? "on" : "off",
                active ? actionId : "-",
                hasCell ? cellX + "," + cellZ : "-",
                fmt(cursorX(minecraft)), fmt(cursorY(minecraft)),
                HOLD.pressed() ? "on" : "off",
                HOLD.fires());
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
