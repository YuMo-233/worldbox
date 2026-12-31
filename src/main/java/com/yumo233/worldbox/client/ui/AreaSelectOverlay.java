package com.yumo233.worldbox.client.ui;

import java.util.Locale;

import com.mojang.logging.LogUtils;
import com.yumo233.worldbox.client.chat.WorldInfoSource;
import com.yumo233.worldbox.client.setup.ScreenArea;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;

import org.slf4j.Logger;

/**
 * 鼠标拖拽圈地选框（Item 403 Phase 5）。
 *
 * <p>左键拖拉矩形，松开时把屏幕四角反投影到地面格，归一后写进
 * {@link WorldInfoSource#setArea}。右键和 Esc 可取消正在拖动的矩形。</p>
 *
 * <p>样式取 {@code docs/ui/design-language.md} A 套（晨光羊皮）已登记令牌：
 * 边框与角柄描边 {@code accent-primary #8A3E14}；填充是 {@code accent-primary} 18% 透明面
 * （{@code 0x2E8A3E14}，不引入新色相）；标签底 {@code bg-raised #FDFAF2} 95%；
 * 标签标题 {@code text-primary #2B2419}、提示行 {@code text-secondary #574B39}。</p>
 */
public final class AreaSelectOverlay {

    private static final Logger LOGGER = LogUtils.getLogger();

    /** 拖动超过这么多 GUI 逻辑像素才算圈框，纯点一下不当圈地。 */
    private static final double DRAG_THRESHOLD_PIXELS = 4.0D;

    // docs/ui/design-language.md §2.1 / §2.2 / §2.3（A 套）
    private static final int ACCENT_PRIMARY = 0xFF8A3E14;
    public static final int BG_RAISED = 0xFFFDFAF2;
    private static final int BG_RAISED_PANEL = 0xF2FDFAF2;
    public static final int TEXT_PRIMARY = 0xFF2B2419;
    private static final int TEXT_SECONDARY = 0xFF574B39;
    private static final int AREA_FILL = 0x2E8A3E14;

    private static boolean pending;
    private static boolean dragging;
    private static double startX;
    private static double startY;
    private static double currentX;
    private static double currentY;

    private AreaSelectOverlay() {}

    /** 按下左键（还没越过阈值）。 */
    public static void begin(double guiX, double guiY) {
        pending = true;
        dragging = false;
        startX = guiX;
        startY = guiY;
        currentX = guiX;
        currentY = guiY;
    }

    /** 鼠标拖动到新位置；第一次越过阈值时打「开始」日志。 */
    public static void move(double guiX, double guiY) {
        if (!pending) {
            return;
        }
        currentX = guiX;
        currentY = guiY;
        if (!dragging
                && Math.hypot(guiX - startX, guiY - startY) >= DRAG_THRESHOLD_PIXELS) {
            dragging = true;
            LOGGER.info("[worldbox] {}", String.format(Locale.ROOT,
                    "圈选 开始 屏幕=(%.1f,%.1f) 当前=(%.1f,%.1f)", startX, startY, guiX, guiY));
        }
    }

    public static boolean pending() {
        return pending;
    }

    public static boolean dragging() {
        return dragging;
    }

    /** 静默清状态（手势重置 / 离开沙盘用，不当玩家取消）。 */
    public static void clearSilently() {
        pending = false;
        dragging = false;
    }

    /** 取消拖框：右键 / Esc 走这里，只清状态，不动 {@link WorldInfoSource}。 */
    public static void cancel(String reason) {
        if (!pending && !dragging) {
            return;
        }
        LOGGER.info("[worldbox] {}", String.format(Locale.ROOT,
                "圈选 取消 原因=%s 屏幕=(%.1f,%.1f)->(%.1f,%.1f)", reason, startX, startY,
                currentX, currentY));
        clearSilently();
    }

    /**
     * 松手确认：两角反投影成区域并写进 {@link WorldInfoSource}。
     *
     * @return 这次松手真的圈定了一片地
     */
    public static boolean finish(Minecraft minecraft, double guiX, double guiY) {
        if (!pending && !dragging) {
            return false;
        }
        boolean wasDragging = dragging;
        double sx = startX;
        double sy = startY;
        currentX = guiX;
        currentY = guiY;
        clearSilently();
        if (!wasDragging || minecraft == null || minecraft.level == null) {
            return false;
        }
        int gw = minecraft.getWindow().getGuiScaledWidth();
        int gh = minecraft.getWindow().getGuiScaledHeight();
        double ex = Math.max(0.0D, Math.min(gw, guiX));
        double ey = Math.max(0.0D, Math.min(gh, guiY));
        int[] box = worldArea(minecraft, sx, sy, ex, ey);
        if (box == null) {
            LOGGER.info("[worldbox] {}", String.format(Locale.ROOT,
                    "圈选 未落定 屏幕=(%.1f,%.1f)->(%.1f,%.1f) 原因=射线没打到地面",
                    sx, sy, ex, ey));
            return false;
        }
        WorldInfoSource.setArea(box[0], box[1], box[2], box[3]);
        int[] area = WorldInfoSource.area();
        LOGGER.info("[worldbox] {}", String.format(Locale.ROOT,
                "圈选 完成 屏幕=(%.1f,%.1f)->(%.1f,%.1f) 区域=(%d,%d)-(%d,%d) 尺寸=%dx%d 上下文=\"%s\"",
                sx, sy, ex, ey, area[0], area[1], area[2], area[3],
                area[2] - area[0] + 1, area[3] - area[1] + 1, WorldInfoSource.areaContextLine()));
        return true;
    }

    /** 在 HUD 层画选框和标签（只在拖动时画）。 */
    public static void render(GuiGraphics graphics, Minecraft minecraft) {
        if (!dragging || minecraft == null || minecraft.level == null) {
            return;
        }
        int gw = minecraft.getWindow().getGuiScaledWidth();
        int gh = minecraft.getWindow().getGuiScaledHeight();
        int x0 = (int) Math.floor(Math.min(startX, currentX));
        int y0 = (int) Math.floor(Math.min(startY, currentY));
        int x1 = (int) Math.ceil(Math.max(startX, currentX));
        int y1 = (int) Math.ceil(Math.max(startY, currentY));
        int vx0 = Math.max(0, Math.min(gw, x0));
        int vy0 = Math.max(0, Math.min(gh, y0));
        int vx1 = Math.max(0, Math.min(gw, x1));
        int vy1 = Math.max(0, Math.min(gh, y1));
        if (vx1 - vx0 < 1 || vy1 - vy0 < 1) {
            return;
        }
        graphics.fill(vx0, vy0, vx1, vy1, AREA_FILL);
        drawBorder(graphics, vx0, vy0, vx1, vy1, 2);
        drawHandle(graphics, vx0, vy0);
        drawHandle(graphics, vx1, vy0);
        drawHandle(graphics, vx0, vy1);
        drawHandle(graphics, vx1, vy1);

        int[] live = worldArea(minecraft, vx0, vy0, vx1, vy1);
        String title = live == null ? "圈地" : String.format(Locale.ROOT,
                "圈地 (%d,%d)-(%d,%d) %dx%d", live[0], live[1], live[2], live[3],
                live[2] - live[0] + 1, live[3] - live[1] + 1);
        String hint = "松手确认 · 右键 / Esc 取消";
        int width = Math.max(minecraft.font.width(title), minecraft.font.width(hint)) + 10;
        int height = 24;
        int lx = Math.max(2, Math.min(gw - width - 2, vx0));
        int ly = vy0 - height - 6;
        if (ly < 2) {
            ly = Math.min(gh - height - 2, vy0 + 6);
        }
        graphics.fill(lx, ly, lx + width, ly + height, BG_RAISED_PANEL);
        drawBorder(graphics, lx, ly, lx + width, ly + height, 1);
        graphics.drawString(minecraft.font, title, lx + 5, ly + 4, TEXT_PRIMARY, false);
        graphics.drawString(minecraft.font, hint, lx + 5, ly + 13, TEXT_SECONDARY, false);
    }

    private static int[] worldArea(Minecraft minecraft, double x0, double y0, double x1, double y1) {
        var snapshot = SimClientState.snapshot();
        if (snapshot == null) return null;
        var camera = SandboxInputHandler.camera(minecraft);
        return ScreenArea.frame(x0, y0, x1, y1,
                (x, y) -> InspectionPicking.ground(minecraft, camera, snapshot, x, y));
    }

    private static void drawBorder(GuiGraphics graphics, int x0, int y0, int x1, int y1, int t) {
        graphics.fill(x0, y0, x1, y0 + t, ACCENT_PRIMARY);
        graphics.fill(x0, y1 - t, x1, y1, ACCENT_PRIMARY);
        graphics.fill(x0, y0 + t, x0 + t, y1 - t, ACCENT_PRIMARY);
        graphics.fill(x1 - t, y0 + t, x1, y1 - t, ACCENT_PRIMARY);
    }

    private static void drawHandle(GuiGraphics graphics, int cx, int cy) {
        int x0 = cx - 3;
        int y0 = cy - 3;
        graphics.fill(x0, y0, x0 + 6, y0 + 6, ACCENT_PRIMARY);
        if (BG_RAISED != 0) {
            graphics.fill(x0 + 1, y0 + 1, x0 + 5, y0 + 5, BG_RAISED);
        }
    }
}
