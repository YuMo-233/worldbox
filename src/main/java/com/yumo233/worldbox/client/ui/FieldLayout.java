package com.yumo233.worldbox.client.ui;

/** 以原版 GUI 坐标分配横向空间。状态、时间和左右侧栏共享同一个可视区域。 */
record FieldLayout(int width, int height, int ledgerWidth, int controlsWidth, int railTop,
                   int railLimit, boolean compact, boolean stacked, boolean inlineClock) {
    static FieldLayout measure(int guiWidth, int guiHeight) {
        int w = Math.max(1, guiWidth);
        int h = Math.max(1, guiHeight);
        boolean compact = w < 590;
        boolean stacked = w < 410;
        boolean inlineClock = w >= 788;
        int controls = compact ? 98 : 152;
        int reserve = stacked ? 0 : controls + 6 + (inlineClock ? 206 : 0);
        int ledger = Math.max(1, Math.min(compact ? 334 : 468, w - 12 - reserve));
        int top = inlineClock ? 36 : 62;
        // 下方预留快捷栏、地图图例和一行提示。用户主动拖过的日志保留手动位置。
        return new FieldLayout(w, h, ledger, controls, top, Math.max(24, h - top - 82),
                compact, stacked, inlineClock);
    }
}
