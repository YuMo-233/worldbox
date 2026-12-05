package com.yumo233.worldbox.client.ui;

import java.util.List;

/**
 * 世界坐标 → 屏幕坐标的投影（纯数学，不引用任何 {@code net.minecraft}）。
 *
 * <p>为什么不用原版的 {@code GuiGraphics.pose()}：屏幕名牌 / 点选都发生在 GUI 层，
 * 那里拿不到「世界矩阵都没了」之后的相机；而且投影 + 视口剔除 + 40 像素点选这套逻辑
 * 单独拎出来就能用 JUnit 钉死（M4-3 门禁），不必起客户端。</p>
 *
 * <p>约定：屏幕坐标原点在左上角，y 向下；FOV 用的是<b>垂直</b>视场角（和原版
 * {@code Options#fov} 一致），宽高比 = 宽 / 高。</p>
 */
public final class ScreenProjector {

    /**
     * 一帧相机的全部信息。全是 double，测试里想怎么摆就怎么摆。
     *
     * <p>{@code orthoHalfHeight > 0} 走正交投影：{@code ndc = cam / halfHeight}，不再除以
     * 深度；{@code <= 0} 保持原来的透视行为。旧构造（不带该字段）默认透视，老测试和
     * 老调用点不用改。</p>
     */
    public record Camera(double x, double y, double z,
                         double lookX, double lookY, double lookZ,
                         double upX, double upY, double upZ,
                         double fovYDegrees, int screenWidth, int screenHeight,
                         double orthoHalfHeight) {

        /** 兼容旧调用：不带正交半高 = 纯透视。 */
        public Camera(double x, double y, double z,
                      double lookX, double lookY, double lookZ,
                      double upX, double upY, double upZ,
                      double fovYDegrees, int screenWidth, int screenHeight) {
            this(x, y, z, lookX, lookY, lookZ, upX, upY, upZ, fovYDegrees, screenWidth, screenHeight, -1.0);
        }

        public double aspect() {
            return screenHeight == 0 ? 1.0 : (double) screenWidth / (double) screenHeight;
        }

        /** 当前帧是不是正交投影。 */
        public boolean orthographic() {
            return orthoHalfHeight > 0.0;
        }
    }

    /** 投影结果：屏幕像素坐标 + 相机前方深度 + 世界距离。 */
    public record Projected(double screenX, double screenY, double depth, double distance) {}

    /** 一个可以被点中的东西。 */
    public record Candidate(int kind, int id, Projected projected) {}

    private static final double EPSILON = 1.0E-4;

    private ScreenProjector() {}

    /**
     * 把世界坐标投到屏幕上。点在相机背后（或贴着相机平面）时返回 {@code null}。
     */
    public static Projected project(Camera camera, double worldX, double worldY, double worldZ) {
        // 前 / 右 / 上 三根正交基。right = look × up，up' = right × look
        double fx = camera.lookX();
        double fy = camera.lookY();
        double fz = camera.lookZ();
        double flen = Math.sqrt(fx * fx + fy * fy + fz * fz);
        if (flen < EPSILON) {
            return null;
        }
        fx /= flen;
        fy /= flen;
        fz /= flen;

        double ux = camera.upX();
        double uy = camera.upY();
        double uz = camera.upZ();

        // right = forward × up
        double rx = fy * uz - fz * uy;
        double ry = fz * ux - fx * uz;
        double rz = fx * uy - fy * ux;
        double rlen = Math.sqrt(rx * rx + ry * ry + rz * rz);
        if (rlen < EPSILON) {
            return null;
        }
        rx /= rlen;
        ry /= rlen;
        rz /= rlen;

        // 真正的 up（把相机 up 正交化，俯仰时 up 不完全垂直于 look）
        double upx = ry * fz - rz * fy;
        double upy = rz * fx - rx * fz;
        double upz = rx * fy - ry * fx;
        double uplen = Math.sqrt(upx * upx + upy * upy + upz * upz);
        if (uplen < EPSILON) {
            return null;
        }
        upx /= uplen;
        upy /= uplen;
        upz /= uplen;

        double dx = worldX - camera.x();
        double dy = worldY - camera.y();
        double dz = worldZ - camera.z();

        double depth = dx * fx + dy * fy + dz * fz;
        if (depth <= EPSILON) {
            return null;
        }

        double tanHalf = Math.tan(Math.toRadians(camera.fovYDegrees()) * 0.5);
        boolean ortho = camera.orthographic();
        if (!ortho && tanHalf < EPSILON) {
            return null;
        }
        double aspect = camera.aspect();

        double camX = dx * rx + dy * ry + dz * rz;
        double camY = dx * upx + dy * upy + dz * upz;

        double ndcX;
        double ndcY;
        if (ortho) {
            // 正交：视野半高固定，屏幕位置不随深度变化
            ndcX = camX / (camera.orthoHalfHeight() * aspect);
            ndcY = camY / camera.orthoHalfHeight();
        } else {
            ndcX = camX / (depth * tanHalf * aspect);
            ndcY = camY / (depth * tanHalf);
        }

        double screenX = (ndcX + 1.0) * 0.5 * camera.screenWidth();
        double screenY = (1.0 - ndcY) * 0.5 * camera.screenHeight();
        double distance = Math.sqrt(dx * dx + dy * dy + dz * dz);
        return new Projected(screenX, screenY, depth, distance);
    }

    /** 该不该画：相机前方、视口内、距离没超。 */
    public static boolean visible(Camera camera, Projected projected, double maxDistance) {
        if (projected == null) {
            return false;
        }
        if (projected.depth() <= EPSILON || projected.distance() > maxDistance) {
            return false;
        }
        return projected.screenX() >= 0.0
                && projected.screenX() <= camera.screenWidth()
                && projected.screenY() >= 0.0
                && projected.screenY() <= camera.screenHeight();
    }

    /**
     * 屏幕点选：在 {@code maxPixels} 像素内挑最近的那个（按屏幕像素距离算，
     * 不是世界距离）。没有命中返回 {@code null}。
     */
    public static Candidate pick(List<Candidate> candidates, double mouseX, double mouseY, double maxPixels) {
        Candidate best = null;
        double bestDistance = Double.MAX_VALUE;
        double limit = maxPixels * maxPixels;
        for (Candidate candidate : candidates) {
            Projected p = candidate.projected();
            if (p == null || p.depth() <= EPSILON) {
                continue;
            }
            double dx = p.screenX() - mouseX;
            double dy = p.screenY() - mouseY;
            double pixelDistance = dx * dx + dy * dy;
            if (pixelDistance > limit) {
                continue;
            }
            if (pixelDistance < bestDistance) {
                bestDistance = pixelDistance;
                best = candidate;
            }
        }
        return best;
    }
}