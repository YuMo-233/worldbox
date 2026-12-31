package com.yumo233.worldbox.client.ui;

import com.yumo233.worldbox.client.ProjectionMorph;

/** 相机滚轮一步的移动距离和眼高限制。 */
final class CameraScrollMath {
    static final double MIN_ABOVE_SEA = 2.0D;
    private static final double STEP_RATIO = 0.08D;
    private static final double MIN_STEP = 0.5D;
    // 给原版的移动校验留出普通飞行和连续移动包的余量。
    private static final double MAX_TICK_STEP = 4.0D;

    private CameraScrollMath() {}

    static double step(double relativeHeight, double speed) {
        return Math.max(MIN_STEP, Math.abs(relativeHeight) * STEP_RATIO) * speed;
    }

    static double advance(double eyeY, double targetY) {
        return eyeY + Math.clamp(targetY - eyeY, -MAX_TICK_STEP, MAX_TICK_STEP);
    }

    static double clampY(double cameraY, int seaLevel, double fovYDegrees, double nearBelow) {
        // 低阈值的镜头下限留出 1/4 格，确保滚轮能严格越过近景阈值。
        double min = seaLevel + Math.min(MIN_ABOVE_SEA, nearBelow - 0.25D);
        double tanHalf = Math.tan(Math.toRadians(Math.max(1.0D, Math.min(179.0D, fovYDegrees))) * 0.5D);
        double max = tanHalf > 1.0E-6D
                ? seaLevel + ProjectionMorph.MAX_HALF_HEIGHT / tanHalf
                : seaLevel + ProjectionMorph.MAX_HALF_HEIGHT;
        return Math.max(min, Math.min(max, cameraY));
    }
}
