package com.yumo233.worldbox.client.ui;

import com.yumo233.worldbox.client.ProjectionMorph;

/** 相机滚轮一步的移动距离和眼高限制。 */
final class CameraScrollMath {
    static final double MIN_ABOVE_SEA = 2.0D;
    private static final double STEP_RATIO = 0.08D;
    private static final double MIN_STEP = 0.5D;
    // 按时间采样，最后一次滚动后最多 90ms 收尾，不随高度、帧率或滚动格数延长。
    private static final long RESPONSE_NS = 90_000_000L;
    private CameraScrollMath() {}

    static double step(double relativeHeight, double speed) {
        return Math.max(MIN_STEP, Math.abs(relativeHeight) * STEP_RATIO) * speed;
    }

    static final class Motion {
        private double start, target;
        private long began;

        void retarget(double shown, double delta, double speed, int sea, double fov, double exit,
                      long now, boolean continuing) {
            // 反向以当前画面为准，不能先滚完旧方向剩下的距离。
            double base = continuing && (target - shown) * delta > 0 ? target : shown;
            start = base == shown ? shown : sample(now);
            target = clampY(base + delta * step(base - sea, speed), sea, fov, exit);
            began = now;
        }

        double sample(long now) {
            double t = Math.clamp((double) (now - began) / RESPONSE_NS, 0.0, 1.0);
            if (t == 1) return target;
            double remaining = 1 - t;
            return target + (start - target) * remaining * remaining * remaining;
        }

        boolean finished(long now) {
            return now - began >= RESPONSE_NS;
        }
    }

    // 俯瞰区间只移动镜头。由近景进入时，身体最多走到交接高度。
    static double bodyTarget(double eye, double desired, double floor) {
        if (desired < floor) return desired;
        return Math.max(eye, floor);
    }

    static double overviewOffset(double actual, double desired, double floor) {
        return Math.max(desired, Math.min(actual, floor)) - actual;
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
