package com.yumo233.worldbox.client.ui;

/** 所有尺寸均为 HUD 布局像素。目标中心出画直接隐藏，不能把它夹到屏幕上。 */
record SelectionPlacement(int left, int top, boolean right) {
    private static final int MARGIN = 4;
    private static final int GAP = 10;

    record Anchor(double x, double y, double halfWidth) {}

    static SelectionPlacement place(Anchor target, double width, double height, double viewWidth, double viewHeight,
                                    boolean preferRight, double progress) {
        if (target == null || !(target.x >= 0 && target.x < viewWidth && target.y >= 0 && target.y < viewHeight)
                || width <= 0 || height <= 0) return null;
        double leftRoom = target.x - MARGIN;
        double rightRoom = viewWidth - MARGIN - target.x;
        double needed = width + GAP + target.halfWidth;
        boolean right = preferRight;
        if ((right ? rightRoom : leftRoom) < needed) right = rightRoom >= leftRoom;
        // 进场只动面板与目标之间的间隙，不对相机或人物的位置做缓动。
        double gap = GAP - 6 * Math.pow(1 - Math.clamp(progress, 0, 1), 2);
        double x = right ? target.x + target.halfWidth + gap : target.x - target.halfWidth - gap - width;
        return new SelectionPlacement(fit(x, viewWidth - width), fit(target.y - 16, viewHeight - height), right);
    }

    private static int fit(double value, double remaining) {
        return Math.clamp(Math.round(value), MARGIN, Math.max(MARGIN, (int) Math.floor(remaining) - MARGIN));
    }
}
