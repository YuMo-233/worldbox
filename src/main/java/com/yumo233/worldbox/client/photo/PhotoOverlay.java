package com.yumo233.worldbox.client.photo;

import com.yumo233.worldbox.client.ui.SandboxInputHandler;
import com.yumo233.worldbox.client.ui.ScreenProjector;
import com.yumo233.worldbox.client.ui.SimClientState;
import com.yumo233.worldbox.net.SimSnapshot;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;

/**
 * 拍照 / 标点的屏幕覆盖层：取景框、提示行、标点圈。
 *
 * <p>由 {@code SandboxHud.render} 调，只在沙盘维度且没有界面时画；为了不把 UI 拍进照片，
 * 截图那一帧 {@link PhotoPinClient#hidingOverlay()} 为真，这里整层让路。</p>
 */
@OnlyIn(Dist.CLIENT)
public final class PhotoOverlay {

    private static final int PHOTO_FRAME = 0xE6FFFFFF;
    private static final int PIN_FRAME = 0xE6FFB020;
    private static final int PIN_MARK = 0xFFFF5533;
    private static final int WHITE = 0xFFFFFFFF;
    private static final int AMBER = 0xFFFFC24A;
    private static final int BACKDROP = 0xA0000000;

    private static final int MARGIN = 16;
    private static final int CORNER = 30;
    private static final int THICK = 3;
    private static final int CROSS_RADIUS = 10;
    private static final int MARK_RADIUS = 11;

    private PhotoOverlay() {}

    public static void render(GuiGraphics graphics, Minecraft minecraft) {
        if (minecraft.screen != null || PhotoPinClient.hidingOverlay()) {
            return;
        }
        if (PhotoPinClient.pin() != null) {
            renderPin(graphics, minecraft, PhotoPinClient.pin());
        }
        PhotoModeMachine.Mode mode = PhotoPinClient.mode();
        if (mode == PhotoModeMachine.Mode.OFF) {
            return;
        }
        boolean photo = mode == PhotoModeMachine.Mode.PHOTO;
        int frame = photo ? PHOTO_FRAME : PIN_FRAME;
        drawFrame(graphics, frame);
        drawCrosshair(graphics, minecraft, frame);

        int width = graphics.guiWidth();
        int height = graphics.guiHeight();
        drawLabel(graphics, minecraft, photo ? "拍照模式" : "标点模式", width / 2, MARGIN + 10, false,
                photo ? WHITE : AMBER);
        drawLabel(graphics, minecraft, liveLine(), width / 2, MARGIN + 24, false, WHITE);
        drawLabel(graphics, minecraft, photo ? "左键拍照 · 右键退出" : "左键落点 · 右键退出",
                width / 2, height - MARGIN - 22, false, photo ? WHITE : AMBER);
        PinTarget pin = PhotoPinClient.pin();
        if (!photo && pin != null) {
            drawLabel(graphics, minecraft, "已标点 · " + pin.sentence(), width / 2, height - MARGIN - 36,
                    false, AMBER);
        }
    }

    // ------------------------------------------------------------------ 取景框

    private static void drawFrame(GuiGraphics graphics, int color) {
        int width = graphics.guiWidth();
        int height = graphics.guiHeight();
        int left = MARGIN;
        int top = MARGIN;
        int right = width - MARGIN;
        int bottom = height - MARGIN;
        // 四角折线
        graphics.fill(left, top, left + CORNER, top + THICK, color);
        graphics.fill(left, top, left + THICK, top + CORNER, color);
        graphics.fill(right - CORNER, top, right, top + THICK, color);
        graphics.fill(right - THICK, top, right, top + CORNER, color);
        graphics.fill(left, bottom - THICK, left + CORNER, bottom, color);
        graphics.fill(left, bottom - CORNER, left + THICK, bottom, color);
        graphics.fill(right - CORNER, bottom - THICK, right, bottom, color);
        graphics.fill(right - THICK, bottom - CORNER, right, bottom, color);
        // 中间四边的小刻度，让框更显眼（拍照模式的白框在浅色地图上也看得见）
        int midX = width / 2;
        int midY = height / 2;
        graphics.fill(midX - CORNER / 2, top, midX + CORNER / 2, top + THICK, color);
        graphics.fill(midX - CORNER / 2, bottom - THICK, midX + CORNER / 2, bottom, color);
        graphics.fill(left, midY - CORNER / 2, left + THICK, midY + CORNER / 2, color);
        graphics.fill(right - THICK, midY - CORNER / 2, right, midY + CORNER / 2, color);
    }

    /** 光标处的十字：沙盘视角下真实光标可见，再补个十字更好瞄准。 */
    private static void drawCrosshair(GuiGraphics graphics, Minecraft minecraft, int color) {
        double guiWidth = minecraft.getWindow().getGuiScaledWidth();
        double guiHeight = minecraft.getWindow().getGuiScaledHeight();
        double scaleX = guiWidth / Math.max(1, minecraft.getWindow().getScreenWidth());
        double scaleY = guiHeight / Math.max(1, minecraft.getWindow().getScreenHeight());
        int x = (int) Math.round(minecraft.mouseHandler.xpos() * scaleX);
        int y = (int) Math.round(minecraft.mouseHandler.ypos() * scaleY);
        graphics.fill(x - CROSS_RADIUS, y, x + CROSS_RADIUS + 1, y + 1, color);
        graphics.fill(x, y - CROSS_RADIUS, x + 1, y + CROSS_RADIUS + 1, color);
    }

    // ------------------------------------------------------------------ 标点

    private static void renderPin(GuiGraphics graphics, Minecraft minecraft, PinTarget pin) {
        if (minecraft.level == null) {
            return;
        }
        ScreenProjector.Camera camera = SandboxInputHandler.camera(minecraft);
        ScreenProjector.Projected projected = ScreenProjector.project(camera,
                pin.x() + 0.5, pin.y() + 0.5, pin.z() + 0.5);
        if (!ScreenProjector.visible(camera, projected, 4096.0)) {
            return;
        }
        int cx = (int) Math.round(projected.screenX());
        int cy = (int) Math.round(projected.screenY());
        graphics.fill(cx - MARK_RADIUS, cy, cx + MARK_RADIUS + 1, cy + 1, PIN_MARK);
        graphics.fill(cx, cy - MARK_RADIUS, cx + 1, cy + MARK_RADIUS + 1, PIN_MARK);
        circle(graphics, cx, cy, MARK_RADIUS, PIN_MARK);
        circle(graphics, cx, cy, MARK_RADIUS - 4, 0xFFFFD0C0);
        String label = pin.polityName() == null || pin.polityName().isBlank()
                ? "标点 (" + pin.x() + ", " + pin.y() + ", " + pin.z() + ")"
                : "标点 (" + pin.x() + ", " + pin.y() + ", " + pin.z() + ") · " + pin.polityName();
        drawTag(graphics, minecraft, label, cx + MARK_RADIUS + 4, cy - MARK_RADIUS - 4, AMBER);
    }

    private static void circle(GuiGraphics graphics, int cx, int cy, int radius, int color) {
        int steps = 24;
        for (int i = 0; i < steps; i++) {
            double angle = i * Math.PI * 2.0 / steps;
            int x = cx + (int) Math.round(Math.cos(angle) * radius);
            int y = cy + (int) Math.round(Math.sin(angle) * radius);
            graphics.fill(x, y, x + 2, y + 2, color);
        }
    }

    // ------------------------------------------------------------------ 文字

    private static String liveLine() {
        SimSnapshot snapshot = SimClientState.snapshot();
        if (snapshot == null) {
            return "不在对局";
        }
        return "第 " + snapshot.day() + " 天 · " + speedText(snapshot.speed());
    }

    private static String speedText(int speed) {
        return speed <= 1 ? "已暂停" : speed + " 倍速";
    }

    private static void drawLabel(GuiGraphics graphics, Minecraft minecraft, String text,
                                  int centerX, int y, boolean leftAligned, int color) {
        int width = minecraft.font.width(text);
        int x = leftAligned ? centerX : centerX - width / 2;
        graphics.fill(x - 3, y - 2, x + width + 3, y + 10, BACKDROP);
        graphics.drawString(minecraft.font, text, x, y, color, false);
    }

    private static void drawTag(GuiGraphics graphics, Minecraft minecraft, String text, int x, int y, int color) {
        int width = minecraft.font.width(text);
        graphics.fill(x - 3, y - 2, x + width + 3, y + 10, BACKDROP);
        graphics.drawString(minecraft.font, text, x, y, color, false);
    }
}
