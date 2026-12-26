package com.yumo233.worldbox.client.ui;

import java.util.Locale;

import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.HitResult;

import com.yumo233.worldbox.client.ViewPhase;
import com.yumo233.worldbox.god.GodActionKind;
import com.yumo233.worldbox.god.GodActionService;

/**
 * 俯瞰段的<b>落点指示</b>（Item 261）：把 {@link GodActionService#pick} 算出的那一格，
 * 按世界坐标投影到屏幕，画一个方块轮廓。
 *
 * <p><b>为什么需要</b>：沙盘把相机钉成 90° 正俯（{@code SandboxCameraController}），
 * 六个能力的落点全在屏幕<b>正下方</b>（准星又被 {@code GuiMixin} 在俯瞰段取消掉了），
 * 玩家看不出这一下会捏 / 烧哪一格。这里补一个「落点在哪」的可视证据。</p>
 *
 * <p><b>落点口径只有一个</b>：直接调 {@link GodActionService#pickResult}，跟服务端
 * {@code target()} 里那条视线落点是<b>同一个方法</b>——画面里画的格就是服务端会用的格，
 * 不是另算一套再用眼睛对。</p>
 *
 * <p><b>什么时候不画</b>：不在俯瞰段 / 不在沙盘 / 视线没打到方块（超出 {@code REACH}）/
 * 投影落在屏幕外。画的时候在日志里留一行「格 → 屏幕坐标 + 方块宽」，门禁拿它跟瞄准读数对账。</p>
 */
public final class GodLanding {

    /** 破坏类用红、塑造类用白（至少两种，门禁按颜色名断）。 */
    private static final int COLOR_DANGER = 0xFFFF4040;
    private static final int COLOR_SHAPE = 0xFFFFFFFF;

    /** 一个方块在屏幕上的宽高（逻辑像素），给门禁当「差 <= 一个方块宽」的阈值来源。 */
    private static double blockWidth;
    private static double blockHeight;
    private static int markerX = Integer.MIN_VALUE;
    private static int markerY = Integer.MIN_VALUE;
    private static int markerCellX = Integer.MIN_VALUE;
    private static int markerCellZ = Integer.MIN_VALUE;
    private static String markerColor = "-";
    private static String lastLogKey = "";
    /** 同一份读数最多一秒重打一次：格位不变时也要有心跳，云端脚本才等得到当前帧的读数。 */
    private static long lastLogAt;

    private GodLanding() {}

    /**
     * 画这一帧的落点指示（渲染线程）。
     *
     * <p>在 {@code Gui.renderCrosshair} 的注入点里调：那里正好是「俯瞰段准星被取消」的那一刻，
     * 面板 / HUD 都还没画，指示压在世界上、压不到按钮上。</p>
     */
    public static void render(GuiGraphics graphics, Minecraft minecraft) {
        if (minecraft == null || minecraft.player == null || minecraft.level == null
                || !ViewPhase.overview(minecraft)) {
            return;
        }
        HitResult hit = GodActionService.pickResult(minecraft.player);
        if (hit == null || hit.getType() == HitResult.Type.MISS) {
            // 视线没打到方块（够不到 / 指空）：不画，只打一行说明
            logOnce("miss", "[worldbox] 落点指示 无（视线没打到方块，REACH=" + fmt(GodActionService.reach()) + "）");
            return;
        }
        BlockPos cell = BlockPos.containing(hit.getLocation());
        ScreenProjector.Camera camera = SandboxInputHandler.camera(minecraft);
        if (camera == null) {
            return;
        }
        // 方块顶面的四个角（y+1 是顶面；俯视时它就是屏幕上的那个方块）
        double y = cell.getY() + 1.0D;
        ScreenProjector.Projected[] corners = new ScreenProjector.Projected[] {
            ScreenProjector.project(camera, cell.getX(), y, cell.getZ()),
            ScreenProjector.project(camera, cell.getX() + 1.0D, y, cell.getZ()),
            ScreenProjector.project(camera, cell.getX() + 1.0D, y, cell.getZ() + 1.0D),
            ScreenProjector.project(camera, cell.getX(), y, cell.getZ() + 1.0D),
        };
        for (ScreenProjector.Projected corner : corners) {
            if (corner == null) {
                return;
            }
        }
        int color = colorOf(GodAim.active() ? GodAim.actionId() : "");
        for (int i = 0; i < 4; i++) {
            ScreenProjector.Projected from = corners[i];
            ScreenProjector.Projected to = corners[(i + 1) % 4];
            edge(graphics, from, to, color);
        }
        // 中心点也点一下：细线上更容易认出「就是这一格」
        double cx = (corners[0].screenX() + corners[2].screenX()) / 2.0D;
        double cy = (corners[0].screenY() + corners[2].screenY()) / 2.0D;
        graphics.fill((int) Math.round(cx) - 1, (int) Math.round(cy) - 1,
                (int) Math.round(cx) + 1, (int) Math.round(cy) + 1, color);
        blockWidth = Math.abs(corners[1].screenX() - corners[0].screenX());
        blockHeight = Math.abs(corners[3].screenY() - corners[0].screenY());
        markerX = (int) Math.round(cx);
        markerY = (int) Math.round(cy);
        markerCellX = cell.getX();
        markerCellZ = cell.getZ();
        markerColor = color == COLOR_DANGER ? "红" : "白";
        logOnce("cell:" + markerCellX + ":" + markerCellZ + ":" + markerX + ":" + markerY
                + ":" + fmt(blockWidth) + ":" + markerColor,
                String.format(Locale.ROOT,
                        "[worldbox] 落点指示 格=(%d,%d) 屏幕=(%d,%d) 方块宽=%spx 方块高=%spx 颜色=%s 来源=pick",
                        markerCellX, markerCellZ, markerX, markerY,
                        fmt(blockWidth), fmt(blockHeight), markerColor));
    }

    /** 一条边：按投影后的两点画一条 2px 粗的线（水平 / 垂直拆开，够俯视看）。 */
    private static void edge(GuiGraphics graphics, ScreenProjector.Projected from,
            ScreenProjector.Projected to, int color) {
        int x1 = (int) Math.round(from.screenX());
        int y1 = (int) Math.round(from.screenY());
        int x2 = (int) Math.round(to.screenX());
        int y2 = (int) Math.round(to.screenY());
        graphics.fill(Math.min(x1, x2) - 1, Math.min(y1, y2) - 1,
                Math.max(x1, x2) + 1, Math.max(y1, y2) + 1, color);
    }

    /** 当前能力 → 颜色：破坏类红、其余（含没选中能力）白。 */
    private static int colorOf(String actionId) {
        GodActionKind kind = GodActionKind.fromId(actionId);
        if (kind == null) {
            return COLOR_SHAPE;
        }
        // Item 710：破坏类确认条整条删掉，配色只是「这一类动作看着更扎眼」的视觉信号，
        // 与「要不要确认」无关，所以在这里就地定集合（确认条已随 Item 710 删除）。
        return switch (kind) {
            case DISASTER_FIRE, DISASTER_PLAGUE, DISASTER_QUAKE, SETTLE, ORDER_ATTACK -> COLOR_DANGER;
            default -> COLOR_SHAPE;
        };
    }

    private static void logOnce(String key, String line) {
        long now = Util.getMillis();
        if (key.equals(lastLogKey) && now - lastLogAt < 1000L) {
            return;
        }
        lastLogKey = key;
        lastLogAt = now;
        LOGGER.info(line);
    }

    /** 落点指示的读数（调试命令 / 门禁对账读它）：{@code 格=… 屏幕=… 方块宽=…}。 */
    public static String status() {
        if (markerCellX == Integer.MIN_VALUE) {
            return "落点指示=无";
        }
        return String.format(Locale.ROOT, "落点指示 格=(%d,%d) 屏幕=(%d,%d) 方块宽=%spx 颜色=%s",
                markerCellX, markerCellZ, markerX, markerY, fmt(blockWidth), markerColor);
    }

    private static String fmt(double value) {
        return String.format(Locale.ROOT, "%.1f", value);
    }

    private static final org.slf4j.Logger LOGGER = com.yumo233.worldbox.WorldBoxMod.LOGGER;
}