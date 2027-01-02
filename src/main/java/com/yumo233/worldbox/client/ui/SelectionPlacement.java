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

    /** 尽量跟随目标；工具展开后优先换侧，其次挪到工具上方。确实放不下就暂时让位。 */
    static SelectionPlacement besideTools(Anchor target, double width, double height, double viewWidth,
            double viewHeight, boolean preferRight, double progress, GodPanelLayout.Box tools) {
        var first = place(target, width, height, viewWidth, viewHeight, preferRight, progress);
        if (first == null || tools == null || first.clear(width, height, tools)) return first;
        var other = place(target, width, height, viewWidth, viewHeight, !first.right, progress);
        if (other.clear(width, height, tools)) return other;
        int left = (int) Math.floor(tools.x() - MARGIN - width);
        if (left >= MARGIN) return new SelectionPlacement(left, first.top, false);
        int right = (int) Math.ceil(tools.right() + MARGIN);
        if (right + width <= viewWidth - MARGIN) return new SelectionPlacement(right, first.top, true);
        int top = (int) Math.floor(tools.y() - MARGIN - height);
        if (top >= MARGIN) return new SelectionPlacement(first.left, top, first.right);
        return null;
    }

    private boolean clear(double width, double height, GodPanelLayout.Box tools) {
        return !new GodPanelLayout.Box(left, top, width, height).overlaps(tools);
    }

    private static int fit(double value, double remaining) {
        return Math.clamp(Math.round(value), MARGIN, Math.max(MARGIN, (int) Math.floor(remaining) - MARGIN));
    }
}
