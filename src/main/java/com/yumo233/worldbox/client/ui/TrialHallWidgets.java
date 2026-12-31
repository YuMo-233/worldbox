package com.yumo233.worldbox.client.ui;

import com.yumo233.worldbox.client.ui.TrialHallLayout.Box;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;

/** Native controls using the DawnParchment roles in the WorldBox design language. */
final class TrialHallWidgets {
    static final int BASE = 0xFFEFE7D6;
    static final int SURFACE = 0xFFF7F1E3;
    static final int RAISED = 0xFFFDFAF2;
    static final int TEXT = 0xFF2B2419;
    static final int SECONDARY = 0xFF574B39;
    static final int BORDER = 0xFF8B7B63;
    static final int PRIMARY = 0xFF8A3E14;
    static final int SUCCESS = 0xFF2F6B3A;
    static final int WARNING = 0xFF8A5A00;
    static final int INFO = 0xFF2C5C8A;
    static final int DANGER = 0xFFA02020;
    static final float BODY = 1.45f;
    static final float TITLE = 2.0f;

    private TrialHallWidgets() {}

    static void text(GuiGraphics g, Font font, String text, int x, int y, int width, float scale, int color) {
        int limit = (int) (width / scale);
        if (limit <= 0) return;
        String display = font.width(text) > limit
                ? font.plainSubstrByWidth(text, Math.max(0, limit - font.width("…"))) + "…" : text;
        draw(g, font, display, x, y, scale, color);
    }

    private static void draw(GuiGraphics g, Font font, String text, int x, int y, float scale, int color) {
        g.pose().pushPose();
        g.pose().translate(x, y, 0);
        g.pose().scale(scale, scale, 1);
        g.drawString(font, text, 0, 0, color, false);
        g.pose().popPose();
    }

    static void fill(GuiGraphics graphics, Box box, int color) {
        graphics.fill(box.x(), box.y(), box.right(), box.bottom(), color);
    }

    static void frame(GuiGraphics g, Box box, int line, int color) {
        g.fill(box.x(), box.y(), box.right(), box.y() + line, color);
        g.fill(box.x(), box.bottom() - line, box.right(), box.bottom(), color);
        g.fill(box.x(), box.y() + line, box.x() + line, box.bottom() - line, color);
        g.fill(box.right() - line, box.y() + line, box.right(), box.bottom() - line, color);
    }

    static final class Action extends Button {
        private final Font font;
        private final boolean selected;
        private final boolean emphatic;
        private final boolean leftAligned;
        private final int swatch;

        Action(Font font, Box box, String label, boolean enabled, boolean selected, boolean emphatic,
               boolean leftAligned, int swatch, String tooltip, OnPress press) {
            super(box.x(), box.y(), box.width(), box.height(), Component.literal(label), press, DEFAULT_NARRATION);
            this.font = font;
            this.active = enabled;
            this.selected = selected;
            this.emphatic = emphatic;
            this.leftAligned = leftAligned;
            this.swatch = swatch;
            if (!tooltip.isEmpty()) setTooltip(Tooltip.create(Component.literal(tooltip)));
        }

        @Override
        protected void renderWidget(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
            Box box = new Box(getX(), getY(), getWidth(), getHeight());
            int background = selected ? PRIMARY : active && (emphatic || isHovered) ? BASE : RAISED;
            int foreground = selected ? RAISED : active ? TEXT : SECONDARY;
            fill(g, box, background);
            frame(g, box, isFocused() ? 2 : 1, selected ? (isFocused() ? RAISED : PRIMARY)
                    : isFocused() || (active && isHovered) ? PRIMARY : BORDER);
            int inset = 4;
            String label = getMessage().getString();
            if (swatch != 0) {
                if (!leftAligned) {
                    drawColor(g, box, label, foreground);
                    return;
                }
                Box flag = new Box(box.x() + 4, box.y() + 6, 7, 12);
                fill(g, flag, swatch);
                frame(g, flag, 1, foreground);
                inset = 14;
            }
            int labelWidth = Math.round(font.width(label) * BODY);
            int available = box.width() - inset - 4;
            int x = box.x() + inset + (leftAligned ? 0 : Math.max(0, (available - labelWidth) / 2));
            int y = box.y() + (box.height() - (int) (font.lineHeight * BODY)) / 2;
            text(g, font, label, x, y, box.right() - x - 4, BODY, foreground);
        }

        private void drawColor(GuiGraphics g, Box box, String label, int foreground) {
            int x = label.isEmpty() ? box.x() + (box.width() - 12) / 2 : box.x() + 3;
            Box flag = new Box(x, box.y() + 6, 12, 12);
            fill(g, flag, swatch);
            frame(g, flag, 1, foreground);
            int markX = flag.right() + 1;
            text(g, font, label, markX, box.y() + 8, box.right() - markX - 1, 1f, foreground);
        }
    }

    static final class Field extends EditBox {
        private final Box box;

        Field(Font font, Box box, String label, String value) {
            super(font, box.x() + 5, box.y() + (box.height() - Math.round(font.lineHeight * BODY)) / 2,
                    (int) ((box.width() - 10) / BODY), font.lineHeight, Component.literal(label));
            this.box = box;
            setBordered(false);
            setMaxLength(64);
            setTextColor(TEXT);
            setTextColorUneditable(TEXT);
            setValue(value);
            setTooltip(Tooltip.create(Component.literal(label)));
        }

        @Override
        public void renderWidget(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
            fill(g, box, RAISED);
            frame(g, box, isFocused() ? 2 : 1, isFocused() ? PRIMARY : BORDER);
            g.pose().pushPose();
            g.pose().translate(getX(), getY(), 0);
            g.pose().scale(BODY, BODY, 1);
            g.pose().translate(-getX(), -getY(), 0);
            super.renderWidget(g, mouseX, mouseY, partialTick);
            g.pose().popPose();
        }

        @Override
        public boolean mouseClicked(double mouseX, double mouseY, int button) {
            if (button != 0 || !box.contains(mouseX, mouseY)) return false;
            double logicalX = getX() + (mouseX - getX()) / BODY;
            return super.mouseClicked(Math.clamp(logicalX, getX(), getX() + getWidth() - 1),
                    Math.clamp(mouseY, getY(), getY() + getHeight() - 1), button);
        }
    }
}
