package com.yumo233.worldbox.client.setup;

import com.yumo233.worldbox.client.ui.ScreenProjector;

/**
 * 屏幕点 → 地面格的世界坐标（纯数学，不引用 {@code net.minecraft}，可单测）。
 *
 * <p>从屏幕像素发出一条射线，依次检查穿过的方块列；高度由调用方提供。
 */
public final class ScreenRay {

    /** 覆盖远景投影的最远射线距离。 */
    public static final double MAX_RANGE = 8192.0D;

    /** 地形高度来源：给定 x,z 返回地表 y（没有高度图返回 -1）。 */
    public interface Height {
        double surfaceY(int x, int z);
    }

    private ScreenRay() {}

    /**
     * 屏幕像素 → 世界落点（落在 {@code (x,z)} 格中心）。
     *
     * @return {@code {x, z}}；射线打到天上/越界/没有高度图时返回 {@code null}
     */
    public static int[] pick(ScreenProjector.Camera camera, double mouseX, double mouseY, Height height) {
        return pick(camera, mouseX, mouseY, 0, height);
    }

    public static int[] pick(ScreenProjector.Camera camera, double mouseX, double mouseY, int size, Height height) {
        Hit hit = trace(camera, mouseX, mouseY, size, height);
        return hit == null ? null : new int[]{hit.blockX(), hit.blockZ()};
    }

    /** 保留实际命中点。放大后，点在方块边缘与点在中心可相差数十像素。 */
    public record Hit(int blockX, int blockZ, double x, double y, double z) {}

    public static Hit trace(ScreenProjector.Camera camera, double mouseX, double mouseY, int size, Height height) {
        double[] direction = directionOf(camera, mouseX, mouseY);
        double[] origin = originOf(camera, mouseX, mouseY);
        if (direction == null || origin == null) return null;
        double[] interval = {0.0, MAX_RANGE};
        if (size > 0 && (!clip(origin[0], direction[0], size, interval)
                || !clip(origin[2], direction[2], size, interval))) return null;

        double entry = interval[0];
        int stepX = (int) Math.signum(direction[0]);
        int stepZ = (int) Math.signum(direction[2]);
        int x = enteredColumn(origin[0] + entry * direction[0], stepX);
        int z = enteredColumn(origin[2] + entry * direction[2], stepZ);
        if (size > 0) {
            x = Math.max(0, Math.min(size - 1, x));
            z = Math.max(0, Math.min(size - 1, z));
        }
        while (entry < interval[1]) {
            if (size > 0 && (x < 0 || z < 0 || x >= size || z >= size)) return null;
            double nextX = boundary(x, stepX, origin[0], direction[0]);
            double nextZ = boundary(z, stepZ, origin[2], direction[2]);
            double exit = Math.min(interval[1], Math.min(nextX, nextZ));
            double top = height.surfaceY(x, z);
            double y = origin[1] + entry * direction[1];
            if (top >= 0 && (y <= top || direction[1] < 0 && (top - origin[1]) / direction[1] < exit)) {
                double t = y <= top ? entry : (top - origin[1]) / direction[1];
                return new Hit(x, z, origin[0] + t * direction[0], origin[1] + t * direction[1],
                        origin[2] + t * direction[2]);
            }
            if (nextX <= nextZ) x += stepX;
            if (nextZ <= nextX) z += stepZ;
            entry = exit;
        }
        return null;
    }

    /** 世界锁死画布按海平面采样，把点击像素按合成器的同一规则映射回方块。 */
    public record Canvas(ScreenProjector.Camera camera, double halfHeight, double aspect,
                  double yawCos, double yawSin, double upScale, double upShift) {
        public int[] pick(double mouseX, double mouseY) {
            Hit hit = trace(mouseX, mouseY, 0);
            return hit == null ? null : new int[]{hit.blockX(), hit.blockZ()};
        }

        public Hit trace(double mouseX, double mouseY, double surfaceY) {
            if (camera.screenWidth() <= 0 || camera.screenHeight() <= 0) return null;
            double right = (mouseX / camera.screenWidth() * 2.0 - 1.0) * halfHeight * aspect;
            double up = (1.0 - mouseY / camera.screenHeight() * 2.0) * halfHeight * upScale + upShift;
            double x = camera.x() - yawCos * right - yawSin * up;
            double z = camera.z() - yawSin * right + yawCos * up;
            return new Hit((int) Math.floor(x), (int) Math.floor(z), x, surfaceY, z);
        }

        public ScreenProjector.Projected project(double x, double z) {
            double dx = x - camera.x(), dz = z - camera.z();
            double right = -yawCos * dx - yawSin * dz;
            double up = (-yawSin * dx + yawCos * dz - upShift) / upScale;
            return new ScreenProjector.Projected((1 + right / (halfHeight * aspect)) * camera.screenWidth() / 2,
                    (1 - up / halfHeight) * camera.screenHeight() / 2, 1, Math.hypot(dx, dz));
        }
    }

    private static boolean clip(double origin, double direction, int size, double[] interval) {
        if (direction == 0.0) return origin >= 0 && origin < size;
        double a = -origin / direction;
        double b = (size - origin) / direction;
        interval[0] = Math.max(interval[0], Math.min(a, b));
        interval[1] = Math.min(interval[1], Math.max(a, b));
        return interval[0] < interval[1];
    }

    private static int enteredColumn(double position, int step) {
        if (step < 0) return (int) Math.floor(Math.nextDown(position));
        return (int) Math.floor(position);
    }

    private static double boundary(int column, int step, double origin, double direction) {
        if (step == 0) return Double.POSITIVE_INFINITY;
        return (column + (step > 0 ? 1 : 0) - origin) / direction;
    }

    /**
     * 屏幕像素 → 归一化视线方向。相机背后 / 相机参数退化时返回 {@code null}。
     *
     * <p>正交投影下所有射线平行：直接返回相机 forward，不按屏幕点偏转。</p>
     */
    public static double[] directionOf(ScreenProjector.Camera camera, double mouseX, double mouseY) {
        if (camera.screenWidth() <= 0 || camera.screenHeight() <= 0) {
            return null;
        }
        double[] forward = normalize(camera.lookX(), camera.lookY(), camera.lookZ());
        if (forward == null) {
            return null;
        }
        if (camera.orthographic()) {
            return forward;
        }
        double fov = Math.toRadians(camera.fovYDegrees()) * 0.5D;
        double tanHalf = Math.tan(fov);
        if (tanHalf <= 0.0D) {
            return null;
        }
        // 屏幕 → NDC（y 向上）
        double ndcX = mouseX / camera.screenWidth() * 2.0D - 1.0D;
        double ndcY = 1.0D - mouseY / camera.screenHeight() * 2.0D;

        double[] right = normalize(
                forward[1] * camera.upZ() - forward[2] * camera.upY(),
                forward[2] * camera.upX() - forward[0] * camera.upZ(),
                forward[0] * camera.upY() - forward[1] * camera.upX());
        if (right == null) {
            return null;
        }
        double[] up = normalize(
                right[1] * forward[2] - right[2] * forward[1],
                right[2] * forward[0] - right[0] * forward[2],
                right[0] * forward[1] - right[1] * forward[0]);
        if (up == null) {
            return null;
        }
        double aspect = camera.aspect();
        double sx = ndcX * tanHalf * aspect;
        double sy = ndcY * tanHalf;
        return normalize(
                forward[0] + right[0] * sx + up[0] * sy,
                forward[1] + right[1] * sx + up[1] * sy,
                forward[2] + right[2] * sx + up[2] * sy);
    }

    /**
     * 正交射线的起点：相机位置 + 屏幕像素在近平面上的偏移
     * （{@code right * ndcX * halfWidth + up * ndcY * halfHeight}）。
     *
     * <p>透视相机没有「平行射线」这回事，直接返回相机位置，让老路径保持原样。
     * 相机参数退化（宽高为 0、look/up 共线）时返回 {@code null}。</p>
     */
    public static double[] originOf(ScreenProjector.Camera camera, double mouseX, double mouseY) {
        if (!camera.orthographic()) {
            return new double[]{camera.x(), camera.y(), camera.z()};
        }
        if (camera.screenWidth() <= 0 || camera.screenHeight() <= 0) {
            return null;
        }
        double[] forward = normalize(camera.lookX(), camera.lookY(), camera.lookZ());
        if (forward == null) {
            return null;
        }
        double[] right = normalize(
                forward[1] * camera.upZ() - forward[2] * camera.upY(),
                forward[2] * camera.upX() - forward[0] * camera.upZ(),
                forward[0] * camera.upY() - forward[1] * camera.upX());
        if (right == null) {
            return null;
        }
        double[] up = normalize(
                right[1] * forward[2] - right[2] * forward[1],
                right[2] * forward[0] - right[0] * forward[2],
                right[0] * forward[1] - right[1] * forward[0]);
        if (up == null) {
            return null;
        }
        double ndcX = mouseX / camera.screenWidth() * 2.0D - 1.0D;
        double ndcY = 1.0D - mouseY / camera.screenHeight() * 2.0D;
        double halfHeight = camera.orthoHalfHeight();
        double halfWidth = halfHeight * camera.aspect();
        return new double[]{
                camera.x() + right[0] * ndcX * halfWidth + up[0] * ndcY * halfHeight,
                camera.y() + right[1] * ndcX * halfWidth + up[1] * ndcY * halfHeight,
                camera.z() + right[2] * ndcX * halfWidth + up[2] * ndcY * halfHeight};
    }

    private static double[] normalize(double x, double y, double z) {
        double length = Math.sqrt(x * x + y * y + z * z);
        if (length < 1.0E-4D) {
            return null;
        }
        return new double[]{x / length, y / length, z / length};
    }
}
