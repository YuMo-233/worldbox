package com.yumo233.worldbox.client.ui;

/** 只放大大厅外框，沿用原有字体和控件。窄屏留出边距，内容沿用面板滚动。 */
record TrialPanelBounds(int left, int top, int width, int height) {
    static TrialPanelBounds centered(int viewportWidth, int viewportHeight) {
        int width = Math.max(1, Math.min(484 * 3 / 2, viewportWidth - 16));
        int height = Math.max(1, Math.min(320 * 3 / 2, viewportHeight - 16));
        return new TrialPanelBounds((viewportWidth - width) / 2, (viewportHeight - height) / 2, width, height);
    }
}
