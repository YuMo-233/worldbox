package com.yumo233.worldbox.client.ui;

/** 两栏同高居中，给问策留出输入和计划卡所需的空间。 */
record CouncilLayout(int side, int chat, int height, boolean stacked) {
    static CouncilLayout fit(int width, int height) {
        int usable = Math.max(1, Math.min(1120, width - 24));
        int pane = Math.max(1, Math.min(760, height - 24));
        if (usable < 540) return new CouncilLayout(usable, usable, pane, true);
        int side = Math.clamp(usable / 3, 200, 340);
        return new CouncilLayout(side, usable - side - 8, pane, false);
    }

    int sideHeight() {
        return stacked ? Math.max(48, Math.min(188, height / 3)) : height;
    }

    int chatHeight() {
        return stacked ? Math.max(1, height - sideHeight() - 8) : height;
    }

    static String[] details(String content) {
        return content.lines().flatMap(line -> java.util.Arrays.stream(line.split("(?<=。)")))
                .map(String::strip).filter(s -> !s.isEmpty()).toArray(String[]::new);
    }
}
