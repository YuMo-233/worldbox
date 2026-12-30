package com.yumo233.worldbox.far;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.function.IntBinaryOperator;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.sandbox.SandboxHeightmap;
import com.yumo233.worldbox.sandbox.TerrainPalette;

/**
 * 「贴地要用网格画出来的那张顶面」的门禁（Item 69 实机零像素的回归用例）。
 *
 * <p>背景：远景地形在粗格里一格 8×8 只铺一块平顶，高度取整格最高的 surfaceY；细格 V×V 取<b>格原点</b>那一列。
 * 像素精灵如果按 {@code map.surfaceY(x, z)}（自己那一列）贴地，就会埋在凸出来的地皮里 ——
 * 顶点全过、draw 也在跑，屏幕上却一个像素都不出。</p>
 *
 * <p>这里不看截图、不开游戏：直接建网格，再从网格的顶点里把每一点实际画出来的顶面高度捞出来，
 * 跟 {@link VoxelSurface#renderedTopY} 对账。</p>
 */
class VoxelSurfaceTopTest {

    private static final int SEA = 66;

    /** 起伏地形：起伏幅度够大，粗格最高和格内最低差好几格。 */
    private static final IntBinaryOperator HILLS = (x, z) -> {
        double h = SEA + 7.0 * (valueNoise(x / 33.0, z / 33.0) - 0.5) * 2.0
                + 2.5 * (valueNoise(x / 11.0, z / 11.0) - 0.5) * 2.0;
        return (int) Math.round(h);
    };

    // ------------------------------------------------------------------ 基本对账

    /**
     * 整盘逐格对账：{@code renderedTopY(x, z)} 必须等于网格在 (x+0.5, z+0.5) 处最高的那块平顶。
     *
     * <p>水面单独算（水不是地皮，精灵不站水上），所以只比「不淹水」的列。</p>
     */
    @Test
    void renderedTopMatchesMeshEverywhere() {
        int size = 128;
        SandboxHeightmap map = board(size, HILLS);
        int lod = 4;
        FarTerrainMap terrain = FarTerrainMap.build(map, lod, size * 0.5, size * 0.5);
        VoxelSurface surface = VoxelSurface.of(map, terrain.lod(),
                terrain.fineX0(), terrain.fineZ0(), terrain.fineSpan());

        float[] meshTop = meshTops(terrain, size);
        int checked = 0;
        for (int z = 0; z < size; z++) {
            for (int x = 0; x < size; x++) {
                int expected = surface.renderedTopY(x, z);
                if (expected < SEA) {
                    continue; // 淹水的列上画的是水面，不是地皮
                }
                assertEquals(expected, (int) Math.round(meshTop[z * size + x]),
                        "格 (" + x + "," + z + ") 的顶面高度跟网格对不上");
                checked++;
            }
        }
        assertTrue(checked > size * size / 3, "对账的列太少：" + checked);
    }

    /**
     * 钉住「用 map.surfaceY 贴地会被埋」这件事：起伏地形上必须有一批格子的实际顶面比本列地面高。
     *
     * <p>这条要是哪天变成 0，说明远景改成逐列平顶了，那时 {@code renderedTopY} 就可以退化成 surfaceY，
     * 精灵的抬地逻辑也该一起下线。</p>
     */
    @Test
    void fineGroundIsBuriedUnderRenderedTop() {
        int size = 128;
        SandboxHeightmap map = board(size, HILLS);
        FarTerrainMap terrain = FarTerrainMap.build(map, 4, size * 0.5, size * 0.5);
        VoxelSurface surface = VoxelSurface.of(map, terrain.lod(),
                terrain.fineX0(), terrain.fineZ0(), terrain.fineSpan());

        int buried = 0;
        int deepest = 0;
        for (int z = 0; z < size; z++) {
            for (int x = 0; x < size; x++) {
                int gap = surface.renderedTopY(x, z) - map.surfaceY(x, z);
                if (gap > 0) {
                    buried++;
                    deepest = Math.max(deepest, gap);
                }
            }
        }
        assertTrue(buried > size * size / 20,
                "被埋的格子只有 " + buried + " / " + (size * size) + "，测试地形不够起伏");
        assertTrue(deepest >= 3, "最深只埋 " + deepest + " 格，地形不够起伏");
    }

    // ------------------------------------------------------------------ 细/粗两层分开看

    /** 细层：一格 V×V 全部按格原点那一列的高度铺平顶。 */
    @Test
    void fineCellUsesOriginColumn() {
        int size = 64;
        SandboxHeightmap map = board(size, HILLS);
        FarTerrainMap terrain = FarTerrainMap.build(map, 4, 32, 32);
        VoxelSurface surface = VoxelSurface.of(map, terrain.lod(),
                terrain.fineX0(), terrain.fineZ0(), terrain.fineSpan());

        int lod = surface.lod();
        int samples = 0;
        for (int z = surface.fineZ0(); z < surface.fineZ1(); z += lod) {
            for (int x = surface.fineX0(); x < surface.fineX1(); x += lod) {
                int origin = map.surfaceY(x, z);
                for (int dz = 0; dz < lod; dz++) {
                    for (int dx = 0; dx < lod; dx++) {
                        assertEquals(origin, surface.renderedTopY(x + dx, z + dz),
                                "细格 (" + x + "," + z + ") 里的点没按格原点取高度");
                    }
                }
                samples++;
            }
        }
        assertTrue(samples > 0, "细层窗口是空的");
    }

    /** 粗层：一格 8×8 取整格最高 —— 拿网格实际画出来顶面当准绳，确认粗层窗口真的被走到。 */
    @Test
    void coarseCellUsesFootprintMaximum() {
        // 粗层只在「细层窗口之外」出现：棋盘 640 块、V=1 近景 → 细层是 512 窗口，外面一圈就是粗层。
        int size = 640;
        SandboxHeightmap map = board(size, HILLS);
        FarTerrainMap terrain = FarTerrainMap.build(map, 1, size * 0.5, size * 0.5);
        VoxelSurface surface = VoxelSurface.of(map, terrain.lod(),
                terrain.fineX0(), terrain.fineZ0(), terrain.fineSpan());
        float[] meshTop = meshTops(terrain, size);

        int coarseColumns = 0;
        for (int z = 0; z < size; z++) {
            for (int x = 0; x < size; x++) {
                if (surface.inFine(x, z)) {
                    continue;
                }
                float actual = meshTop[z * size + x];
                assertTrue(Float.isFinite(actual), "粗层的格 (" + x + "," + z + ") 没有顶面覆盖");
                if (actual < SEA) {
                    continue;
                }
                coarseColumns++;
                assertEquals((int) Math.round(actual), surface.renderedTopY(x, z),
                        "粗层的格 (" + x + "," + z + ") 跟网格顶面对不上");
            }
        }
        assertTrue(coarseColumns > size * size / 10, "粗层窗口是空的：" + coarseColumns);
    }

    @Test
    void wallVerticesAtTheSameHeightDoNotMakeATop() {
        FarGeometry geometry = new FarGeometry(new float[]{
                0, 67, 0, 0, 67, 2, 2, 67, 2, 2, 67, 0,
                0, 89, 0, 0, 89, 2, 0, 66, 2, 0, 66, 0,
                2, 89, 0, 2, 89, 2, 2, 66, 2, 2, 66, 0,
                // 连续读这四个切边顶点会把本来 Y=67 的四列误记成 Y=85。
                0, 85, 0, 0, 85, 2, 2, 85, 0, 2, 85, 2
        }, new int[16], new int[]{
                0, 1, 2, 3,
                4, 13, 6, 12, 4, 5, 13, 13, 6, 7, 12, 12,
                8, 15, 10, 14, 8, 9, 15, 15, 10, 11, 14, 14
        });
        float[] tops = emptyTops(2);
        fillTops(tops, 2, geometry);
        assertArrayEquals(new float[]{67, 67, 67, 67}, tops);
    }

    @Test
    void sparseIndicesUseOnlyCoveredColumnCenters() {
        FarGeometry geometry = new FarGeometry(new float[]{
                0, 71, 0, 0, 93, 0, 0, 71, 3, 1, 93, 1, 3, 71, 3, 3, 93, 3,
                0, 95, 0, 3, 95, 3, 0, 95, 3
        }, new int[9], new int[]{
                0, 2, 4, 4, // 朝上的半块顶面，第二个三角形退化
                1, 3, 5, 5, // 共线点组成的零面积面片
                6, 7, 8, 8  // 朝下的面片
        });
        float[] tops = emptyTops(3);
        fillTops(tops, 3, geometry);
        float empty = Float.NEGATIVE_INFINITY;
        assertArrayEquals(new float[]{71, empty, empty, 71, 71, empty, 71, 71, 71}, tops);
    }

    // ------------------------------------------------------------------ 工具

    /** 读取覆盖各列中心的最高水平顶面。调用方沿用原来的海平面筛选。 */
    private static float[] meshTops(FarTerrainMap terrain, int size) {
        float[] tops = emptyTops(size);
        for (int i = 0; i < terrain.regionCount(); i++) {
            fillTops(tops, size, terrain.region(i));
        }
        fillTops(tops, size, terrain.solid());
        return tops;
    }

    private static float[] emptyTops(int size) {
        float[] tops = new float[size * size];
        Arrays.fill(tops, Float.NEGATIVE_INFINITY);
        return tops;
    }

    private static void fillTops(float[] tops, int size, FarGeometry geometry) {
        float[] positions = geometry.positions;
        int[] quadVerts = geometry.quadVerts;
        for (int i = 0; i < quadVerts.length; i += 4) {
            int a = quadVerts[i] * 3;
            int b = quadVerts[i + 1] * 3;
            int c = quadVerts[i + 2] * 3;
            int d = quadVerts[i + 3] * 3;
            float y = positions[a + 1];
            if (y != positions[b + 1] || y != positions[c + 1] || y != positions[d + 1]) {
                continue; // 侧壁、侧裙
            }
            fillTriangle(tops, size, positions, a, b, c, y);
            fillTriangle(tops, size, positions, c, d, a, y);
        }
    }

    private static void fillTriangle(float[] tops, int size, float[] p, int a, int b, int c, float y) {
        double ax = p[a];
        double az = p[a + 2];
        double bx = p[b];
        double bz = p[b + 2];
        double cx = p[c];
        double cz = p[c + 2];
        // XZ 平面有向面积为负时，三维法线朝上。零面积三角形没有覆盖。
        if (edge(ax, az, bx, bz, cx, cz) >= 0) {
            return;
        }
        int x0 = Math.max(0, (int) Math.floor(Math.min(ax, Math.min(bx, cx))));
        int x1 = Math.min(size, (int) Math.ceil(Math.max(ax, Math.max(bx, cx))));
        int z0 = Math.max(0, (int) Math.floor(Math.min(az, Math.min(bz, cz))));
        int z1 = Math.min(size, (int) Math.ceil(Math.max(az, Math.max(bz, cz))));
        for (int z = z0; z < z1; z++) {
            for (int x = x0; x < x1; x++) {
                double px = x + 0.5;
                double pz = z + 0.5;
                if (edge(ax, az, bx, bz, px, pz) <= 0
                        && edge(bx, bz, cx, cz, px, pz) <= 0
                        && edge(cx, cz, ax, az, px, pz) <= 0) {
                    int index = z * size + x;
                    tops[index] = Math.max(tops[index], y);
                }
            }
        }
    }

    private static double edge(double ax, double az, double bx, double bz, double px, double pz) {
        return (bx - ax) * (pz - az) - (bz - az) * (px - ax);
    }

    private static SandboxHeightmap board(int size, IntBinaryOperator height) {
        short[] top = new short[size * size];
        byte[] colors = new byte[size * size];
        for (int z = 0; z < size; z++) {
            for (int x = 0; x < size; x++) {
                int h = height.applyAsInt(x, z);
                top[z * size + x] = (short) (h - 1);
                colors[z * size + x] = (byte) TerrainPalette.colorIndex(h, SEA, 0.9);
            }
        }
        return new SandboxHeightmap(size, SEA, top, colors);
    }

    /** 二维值噪声（和 VoxelFarTest 一样的廉价版本，就为了造起伏）。 */
    private static double valueNoise(double x, double z) {
        int xi = (int) Math.floor(x);
        int zi = (int) Math.floor(z);
        double fx = x - xi;
        double fz = z - zi;
        double sx = fx * fx * (3 - 2 * fx);
        double sz = fz * fz * (3 - 2 * fz);
        double n00 = hash(xi, zi);
        double n10 = hash(xi + 1, zi);
        double n01 = hash(xi, zi + 1);
        double n11 = hash(xi + 1, zi + 1);
        double a = n00 + (n10 - n00) * sx;
        double b = n01 + (n11 - n01) * sx;
        return a + (b - a) * sz;
    }

    private static double hash(int x, int z) {
        int h = x * 374761393 + z * 668265263;
        h = (h ^ (h >> 13)) * 1274126177;
        return ((h ^ (h >> 16)) & 0xFFFFFF) / (double) 0xFFFFFF;
    }
}
