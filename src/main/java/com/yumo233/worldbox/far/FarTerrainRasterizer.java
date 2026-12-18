package com.yumo233.worldbox.far;

import com.yumo233.worldbox.sandbox.TerrainPalette;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

import javax.imageio.ImageIO;

/**
 * 离线软件光栅器：把远景网格直接画成 PNG，用来出 G13/G14/G15 的截图证据。
 *
 * <p>为什么不用真机截图？调试用的 mcadb 截图通道（{@code GET /api/screen/shot}）
 * 在 {@code docs/debug_md/common_debug.md} 里还标着「施工中，尚未合入」，所以自动门禁这一侧
 * 只能离线渲染同一份顶点/颜色数组来留证；真机观感仍然要人眼过一遍（GATES.md 的「人工」小节）。</p>
 *
 * <p>纯 Java，只用 java.desktop 的 {@link ImageIO}，不引用任何 {@code net.minecraft} 类型 —— 所以能在
 * GameTestServer 里跑。</p>
 */
public final class FarTerrainRasterizer {
    /** 画面背景：淡蓝灰的「天」，和棋盘外的纯黑虚空区分开（游戏里那边是天空）。 */
    public static final int BACKGROUND = 0xFF1B2230;
    private static final float NEAR = 0.05f;

    /**
     * 远平面：游戏里 {@code GameRenderer.getDepthFar() = 视距区块数 × 16 × 4}，12 区块视距只有 768 格。
     * 离线截图按 32 区块视距（2048 格）裁，为的是能在一张图里装下 1024 的整块棋盘；
     * 12 区块视距下远处那一截会被远平面切掉，这是 v1 的已知限制，写进 docs/reports/far-mesh-v1.md。
     */
    private static final float FAR = 2048f;

    private FarTerrainRasterizer() {}

    /**
     * 相机。
     *
     * @param halfWidthBlocks 大于 0 时用正交投影（半个画面宽多少格），否则按 {@code fovDegrees} 透视
     */
    public record View(float eyeX, float eyeY, float eyeZ,
                       float atX, float atY, float atZ,
                       float fovDegrees, float halfWidthBlocks) {

        public static View perspective(float ex, float ey, float ez, float ax, float ay, float az, float fov) {
            return new View(ex, ey, ez, ax, ay, az, fov, -1f);
        }

        public static View orthographic(float ex, float ey, float ez, float ax, float ay, float az, float halfWidth) {
            return new View(ex, ey, ez, ax, ay, az, 0f, halfWidth);
        }
    }

    /** 渲染成 ARGB 像素（行优先，左上角起）。 */
    public static int[] render(FarTerrainMap map, View view, int width, int height) {
        Camera camera = new Camera(view, width, height);
        int[] pixels = new int[width * height];
        float[] depth = new float[width * height];
        Arrays.fill(pixels, BACKGROUND);
        Arrays.fill(depth, Float.POSITIVE_INFINITY);

        for (int i = 0; i < map.regionCount(); i++) {
            drawGeometry(map.region(i), camera, pixels, depth, width, height);
        }
        drawGeometry(map.solid(), camera, pixels, depth, width, height);
        drawGeometry(map.ocean(), camera, pixels, depth, width, height);
        return pixels;
    }

    /** 写 PNG（父目录自动建）。 */
    public static void writePng(int[] pixels, int width, int height, Path file) throws IOException {
        Path parent = file.toAbsolutePath().getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        image.setRGB(0, 0, width, height, pixels, 0, width);
        ImageIO.write(image, "png", file.toFile());
    }

    // ------------------------------------------------------------------ 颜色族

    /**
     * 画面里认得出的「颜色族」：按 <b>方向</b> 比对而不是精确值 —— 顶点色都乘过一个光照系数
     * （{@code 0.62~1.10} 的标量），方向不变，所以拿归一化后的颜色和调色板原色的方向比余弦即可。
     *
     * <p>返回「族名 → 像素数」，只保留占比 ≥ {@code minShare} 的族。</p>
     */
    public static Map<String, Integer> countColorFamilies(int[] pixels, double minShare) {
        Map<String, double[]> families = new LinkedHashMap<>();
        for (int i = 0; i < TerrainPalette.COUNT; i++) {
            families.put(paletteName(i), direction(toArgb(VoxelFarColors.packed(VoxelFarColors.terrain(i)))));
        }
        families.put("WATER", direction(toArgb(VoxelFarColors.packed(VoxelFarColors.water()))));

        Map<String, Integer> counts = new LinkedHashMap<>();
        for (String name : families.keySet()) {
            counts.put(name, 0);
        }
        int considered = 0;
        for (int pixel : pixels) {
            if (pixel == BACKGROUND || (pixel & 0x00FFFFFF) == 0) {
                continue;
            }
            considered++;
            double[] p = direction(pixel);
            for (Map.Entry<String, double[]> entry : families.entrySet()) {
                double[] f = entry.getValue();
                double cos = p[0] * f[0] + p[1] * f[1] + p[2] * f[2];
                if (cos >= 0.999) {
                    counts.merge(entry.getKey(), 1, Integer::sum);
                    break;
                }
            }
        }
        Map<String, Integer> kept = new LinkedHashMap<>();
        int threshold = (int) Math.ceil(considered * minShare);
        for (Map.Entry<String, Integer> entry : counts.entrySet()) {
            if (entry.getValue() > 0 && entry.getValue() >= threshold) {
                kept.put(entry.getKey(), entry.getValue());
            }
        }
        return kept;
    }

    private static String paletteName(int index) {
        return switch (index) {
            case TerrainPalette.SEABED -> "SEABED";
            case TerrainPalette.SAND -> "SAND";
            case TerrainPalette.GRASS -> "GRASS";
            case TerrainPalette.FOREST -> "FOREST";
            case TerrainPalette.ROCK -> "ROCK";
            case TerrainPalette.SNOW -> "SNOW";
            default -> "COLOR_" + index;
        };
    }

    private static double[] direction(int argb) {
        double r = (argb >> 16) & 0xFF;
        double g = (argb >> 8) & 0xFF;
        double b = argb & 0xFF;
        double len = Math.sqrt(r * r + g * g + b * b);
        if (len < 1.0e-6) {
            return new double[] {0.0, 0.0, 0.0};
        }
        return new double[] {r / len, g / len, b / len};
    }

    /**
     * 网格顶点色是 Minecraft 的 {@code 0xAABBGGRR}（内存里按 A,B,G,R 排），而 {@code BufferedImage.setRGB}
     * 要的是 {@code 0xAARRGGBB}。写 RGB 分量的地方都要先换一次红蓝，否则海的蓝会变成橙、沙滩的黄会变成蓝。
     */
    private static int toArgb(int abgr) {
        // 离线光栅器的输出一律不透明：水面顶点 alpha 现在编码了深度档（Item 384 Phase A），
        // 那是给着色器读的元数据，不是 PNG 的透明度。
        return 0xFF000000 | (abgr & 0x0000FF00) | ((abgr & 0x000000FF) << 16) | ((abgr >>> 16) & 0x000000FF);
    }

    // ------------------------------------------------------------------ 内部

    private static void drawGeometry(FarGeometry geometry, Camera camera, int[] pixels, float[] depth,
                                     int width, int height) {
        float[] positions = geometry.positions;
        int[] colors = geometry.colors;
        int[] quadVerts = geometry.quadVerts;
        float[] sx = new float[geometry.vertexCount()];
        float[] sy = new float[geometry.vertexCount()];
        float[] sz = new float[geometry.vertexCount()];
        boolean[] visible = new boolean[geometry.vertexCount()];
        for (int v = 0; v < geometry.vertexCount(); v++) {
            visible[v] = camera.project(positions[v * 3], positions[v * 3 + 1], positions[v * 3 + 2],
                    sx, sy, sz, v, width, height);
        }
        for (int q = 0; q < geometry.quadCount(); q++) {
            int a = quadVerts[q * 4];
            int b = quadVerts[q * 4 + 1];
            int c = quadVerts[q * 4 + 2];
            int d = quadVerts[q * 4 + 3];
            int color = colors[a];
            if (!visible[a] || !visible[b] || !visible[c] || !visible[d]) {
                continue;
            }
            triangle(sx[a], sy[a], sz[a], sx[b], sy[b], sz[b], sx[c], sy[c], sz[c], color, pixels, depth, width, height);
            triangle(sx[a], sy[a], sz[a], sx[c], sy[c], sz[c], sx[d], sy[d], sz[d], color, pixels, depth, width, height);
        }
    }

    /** 三角形光栅化（z-buffer，双面不剔除）。 */
    private static void triangle(float x0, float y0, float z0,
                                 float x1, float y1, float z1,
                                 float x2, float y2, float z2,
                                 int color, int[] pixels, float[] depth, int width, int height) {
        float area = (x1 - x0) * (y2 - y0) - (x2 - x0) * (y1 - y0);
        if (Math.abs(area) < 1.0e-7f) {
            return;
        }
        int minX = Math.max(0, (int) Math.floor(Math.min(x0, Math.min(x1, x2))));
        int maxX = Math.min(width - 1, (int) Math.ceil(Math.max(x0, Math.max(x1, x2))));
        int minY = Math.max(0, (int) Math.floor(Math.min(y0, Math.min(y1, y2))));
        int maxY = Math.min(height - 1, (int) Math.ceil(Math.max(y0, Math.max(y1, y2))));
        if (minX > maxX || minY > maxY) {
            return;
        }
        float invArea = 1.0f / area;
        for (int py = minY; py <= maxY; py++) {
            float cy = py + 0.5f;
            int row = py * width;
            for (int px = minX; px <= maxX; px++) {
                float cx = px + 0.5f;
                float w0 = ((x1 - cx) * (y2 - cy) - (x2 - cx) * (y1 - cy)) * invArea;
                float w1 = ((x2 - cx) * (y0 - cy) - (x0 - cx) * (y2 - cy)) * invArea;
                float w2 = ((x0 - cx) * (y1 - cy) - (x1 - cx) * (y0 - cy)) * invArea;
                if (w0 < 0.0f || w1 < 0.0f || w2 < 0.0f) {
                    continue;
                }
                float z = w0 * z0 + w1 * z1 + w2 * z2;
                int index = row + px;
                if (z < depth[index]) {
                    depth[index] = z;
                    pixels[index] = toArgb(color);
                }
            }
        }
    }

    /** 视图/投影：世界坐标 → 屏幕坐标 + 视图深度。 */
    private static final class Camera {
        private final float eyeX;
        private final float eyeY;
        private final float eyeZ;
        private final float rightX;
        private final float rightY;
        private final float rightZ;
        private final float upX;
        private final float upY;
        private final float upZ;
        private final float forwardX;
        private final float forwardY;
        private final float forwardZ;
        private final float focal;
        private final float orthoHalfWidth;
        private final float orthoHalfHeight;
        private final int width;
        private final int height;

        Camera(View view, int width, int height) {
            this.width = width;
            this.height = height;
            this.eyeX = view.eyeX();
            this.eyeY = view.eyeY();
            this.eyeZ = view.eyeZ();
            float fx = view.atX() - view.eyeX();
            float fy = view.atY() - view.eyeY();
            float fz = view.atZ() - view.eyeZ();
            float forwardLength = (float) Math.sqrt(fx * fx + fy * fy + fz * fz);
            this.forwardX = fx / forwardLength;
            this.forwardY = fy / forwardLength;
            this.forwardZ = fz / forwardLength;

            // right = normalize(forward × worldUp)，俯视到底时退化，退化成 +x。
            float rx = -this.forwardZ;
            float rz = this.forwardX;
            float rightLength = (float) Math.sqrt(rx * rx + rz * rz);
            if (rightLength < 1.0e-5f) {
                rx = 1.0f;
                rz = 0.0f;
                rightLength = 1.0f;
            }
            this.rightX = rx / rightLength;
            this.rightY = 0.0f;
            this.rightZ = rz / rightLength;

            // up = right × forward
            this.upX = this.rightY * this.forwardZ - this.rightZ * this.forwardY;
            this.upY = this.rightZ * this.forwardX - this.rightX * this.forwardZ;
            this.upZ = this.rightX * this.forwardY - this.rightY * this.forwardX;

            this.focal = view.halfWidthBlocks() > 0f
                    ? 0f
                    : (float) (1.0 / Math.tan(Math.toRadians(view.fovDegrees()) * 0.5));
            this.orthoHalfWidth = view.halfWidthBlocks();
            this.orthoHalfHeight = view.halfWidthBlocks() * (height / (float) width);
        }

        /** 投影一个顶点，写进 {@code sx/sy/sz[index]}；在近平面后面就返回 false。 */
        boolean project(float wx, float wy, float wz, float[] sx, float[] sy, float[] sz, int index,
                        int imageWidth, int imageHeight) {
            float dx = wx - this.eyeX;
            float dy = wy - this.eyeY;
            float dz = wz - this.eyeZ;
            float viewX = dx * this.rightX + dy * this.rightY + dz * this.rightZ;
            float viewY = dx * this.upX + dy * this.upY + dz * this.upZ;
            float viewZ = dx * this.forwardX + dy * this.forwardY + dz * this.forwardZ;
            if (this.orthoHalfWidth > 0f) {
                float ndcX = viewX / this.orthoHalfWidth;
                float ndcY = viewY / this.orthoHalfHeight;
                sx[index] = (ndcX + 1.0f) * 0.5f * imageWidth;
                sy[index] = (1.0f - ndcY) * 0.5f * imageHeight;
                sz[index] = viewZ;
                return true;
            }
            if (viewZ < NEAR || viewZ > FAR) {
                return false;
            }
            float aspect = imageWidth / (float) imageHeight;
            float ndcX = this.focal * viewX / (viewZ * aspect);
            float ndcY = this.focal * viewY / viewZ;
            sx[index] = (ndcX + 1.0f) * 0.5f * imageWidth;
            sy[index] = (1.0f - ndcY) * 0.5f * imageHeight;
            sz[index] = viewZ;
            return true;
        }
    }
}
