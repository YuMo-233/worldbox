package com.yumo233.worldbox.client.ui;

/** Keeps the hall and its controls inside Minecraft’s 320 × 240 minimum GUI canvas. */
record TrialHallLayout(Box panel, Box roster, Box workspace, Box footer, int rosterRows) {
    static final int BUTTON = 24;
    static final int GAP = 4;

    static TrialHallLayout fit(int screenWidth, int screenHeight) {
        int width = Math.min(screenWidth - 8, Math.min(584, Math.max(304, screenWidth * 3 / 5)));
        int height = Math.min(352, screenHeight - 8);
        Box panel = new Box((screenWidth - width) / 2, (screenHeight - height) / 2, width, height);
        int left = panel.x + 8;
        int top = panel.y + 34;
        int contentHeight = height - 70;
        int rosterWidth = Math.max(116, (width - 24) * 42 / 100);
        Box roster = new Box(left, top, rosterWidth, contentHeight);
        int workspaceX = roster.right() + 8;
        Box workspace = new Box(workspaceX, top, panel.right() - 8 - workspaceX, contentHeight);
        Box footer = new Box(left, panel.bottom() - 30, width - 16, BUTTON);
        return new TrialHallLayout(panel, roster, workspace, footer, Math.max(1, (contentHeight - 76) / BUTTON));
    }

    record Box(int x, int y, int width, int height) {
        int right() { return x + width; }
        int bottom() { return y + height; }

        boolean contains(double pointX, double pointY) {
            return pointX >= x && pointX < right() && pointY >= y && pointY < bottom();
        }

        Box row(int offset, int rowHeight) {
            return new Box(x, y + offset, width, rowHeight);
        }

        Box part(int index, int count) {
            return part(index, count, GAP);
        }

        Box part(int index, int count, int gap) {
            int start = (width + gap) * index / count;
            int end = (width + gap) * (index + 1) / count - gap;
            return new Box(x + start, y, end - start, height);
        }
    }
}
