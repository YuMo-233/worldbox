package com.yumo233.worldbox.client.setup;

import com.yumo233.worldbox.client.ui.ScreenProjector;

/**
 * 屏幕点 → 地面格的世界坐标（纯数学，不引用 {@code net.minecraft}，可单测）。
 *
 * <p>{@link ScreenProjector} 只做「世界 → 屏幕」；选点要反过来：鼠标在哪一格上。
 * 做法是从相机沿视线方向发一条射线，按固定步长往前走，第一次钻到地表以下就停，
 * 那一点投影到 xz 平面就是落点。地形高度由调用方用 {@link Height} 给（客户端拿的是
 * 远景高度图 {@code FarTerrainClient.surfaceYAt}）。</p>
 */
public final class ScreenRay {

    /** 射线最长走多远（格）。1024 盘对角 1448，1500 足够。 */
    public static final double MAX_RANGE = 1500.0D;

    /** 前进步长（格）。1 格一步，够细也不贵。 */
    public static final double STEP = 1.0D;

    /** 地形高度来源：给定 x,z 返回地表 y（没有高度图返回 -1）。 */
    public interface Height {
        int surfaceY(int x, int z);
    }

    private ScreenRay() {}

    /**
     * 屏幕像素 → 世界落点（落在 {@code (x,z)} 格中心）。
     *
     * @return {@code {x, z}}；射线打到天上/越界/没有高度图时返回 {@code null}
     */
    public static int[] pick(ScreenProjector.Camera camera, double mouseX, double mouseY, Height height) {
        double[] direction = directionOf(camera, mouseX, mouseY);
        if (direction == null) {
            return null;
        }
        double[] origin;
        if (camera.orthographic()) {
            // 正交是平行射线：起点按屏幕像素在近平面（同深度）上铺开，方向一律相机 forward
            origin = originOf(camera, mouseX, mouseY);
            if (origin == null) {
                return null;
            }
        } else {
            origin = new double[]{camera.x(), camera.y(), camera.z()};
        }
        double px = origin[0];
        double py = origin[1];
        double pz = origin[2];
        for (double travelled = 0.0D; travelled <= MAX_RANGE; travelled += STEP) {
            double x = px + direction[0] * travelled;
            double y = py + direction[1] * travelled;
            double z = pz + direction[2] * travelled;
            int cellX = (int) Math.floor(x);
            int cellZ = (int) Math.floor(z);
            int surface = height.surfaceY(cellX, cellZ);
            if (surface < 0) {
                // 已经走出有高度图的区域：再走也回不来，直接判失败
                return null;
            }
            if (y <= surface) {
                return new int[]{cellX, cellZ};
            }
        }
        return null;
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
