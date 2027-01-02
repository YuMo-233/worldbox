package com.yumo233.worldbox.client.ui;

import java.util.List;

import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

/** 只为刚选中的地图目标提供一组动作。 */
final class PlayerToolMenu extends Screen {
    record Action(String label, String description, Runnable run) {
        Action(String label, Runnable run) { this(label, label, run); }
    }

    private static final int BUTTON_HEIGHT = 24;
    private static final int GAP = 4;
    private static final int ROW_HEIGHT = BUTTON_HEIGHT + GAP;
    private final List<Action> actions;
    private int page;

    PlayerToolMenu(String title, List<Action> actions) {
        super(Component.literal(title));
        this.actions = List.copyOf(actions);
    }

    @Override protected void init() {
        int columns = actions.size() <= 3 ? 1 : 2;
        int pageSize = pageSize(actions.size(), columns, height);
        int pages = Math.max(1, Math.ceilDiv(actions.size(), pageSize));
        page = Math.min(page, pages - 1);
        int from = page * pageSize;
        int to = Math.min(actions.size(), from + pageSize);
        int rows = Math.ceilDiv(to - from, columns);
        int menuWidth = Math.min(width * (width >= 480 ? 3 : 4) / 5, columns == 1 ? 200 : 400);
        int x = (width - menuWidth) / 2;
        int y = (height - (rows + 2) * ROW_HEIGHT) / 2;
        String title = getTitle().getString();
        if (pages > 1) title = (page + 1) + "/" + pages + " · " + title;
        var heading = new StringWidget(x, y, menuWidth, BUTTON_HEIGHT, clip(title, menuWidth), font);
        addRenderableOnly(heading);
        int columnWidth = (menuWidth - GAP * (columns - 1)) / columns;
        for (int i = 0; i < to - from; i++) {
            var action = actions.get(from + i);
            int left = x + i % columns * (columnWidth + GAP);
            int top = y + (i / columns + 1) * ROW_HEIGHT;
            var button = Button.builder(clip(action.label, columnWidth - 8), pressed -> {
                onClose();
                action.run.run();
            }).bounds(left, top, columnWidth, BUTTON_HEIGHT).tooltip(Tooltip.create(Component.literal(action.description))).build();
            addRenderableWidget(button);
        }
        int bottom = y + (rows + 1) * ROW_HEIGHT;
        int backWidth = menuWidth;
        int backX = x;
        if (pages > 1) {
            int navWidth = (menuWidth - GAP * 2) / 3;
            pageButton("上一页", x, bottom, navWidth, -1, page > 0);
            pageButton("下一页", x + menuWidth - navWidth, bottom, navWidth, 1, page + 1 < pages);
            backX += navWidth + GAP;
            backWidth -= (navWidth + GAP) * 2;
        }
        addRenderableWidget(Button.builder(CommonComponents.GUI_BACK, pressed -> onClose())
                .bounds(backX, bottom, backWidth, BUTTON_HEIGHT).build());
    }

    static int pageSize(int actions, int columns, int height) {
        int rows = Math.max(1, (height - GAP * 2) / ROW_HEIGHT - 2);
        return Math.max(1, Math.min(actions, rows * columns));
    }

    private void pageButton(String label, int x, int y, int width, int delta, boolean enabled) {
        var button = Button.builder(Component.literal(label), pressed -> {
            page += delta;
            rebuildWidgets();
        }).bounds(x, y, width, BUTTON_HEIGHT).build();
        button.active = enabled;
        addRenderableWidget(button);
    }

    private Component clip(String label, int maxWidth) {
        if (font.width(label) <= maxWidth) return Component.literal(label);
        return Component.literal(font.plainSubstrByWidth(label, maxWidth - font.width("…")) + "…");
    }
}
