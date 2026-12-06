package com.yumo233.worldbox.far;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
                if (surface.inFine(x, z) || meshTop[z * size + x] < SEA) {
                    continue;
                }
                coarseColumns++;
                assertEquals((int) Math.round(meshTop[z * size + x]), surface.renderedTopY(x, z),
                        "粗层的格 (" + x + "," + z + ") 跟网格顶面对不上");
            }
        }
        assertTrue(coarseColumns > size * size / 10, "粗层窗口是空的：" + coarseColumns);
    }

    // ------------------------------------------------------------------ 工具

    /** 网格每一点实际画出来的地皮顶面高度（一块平顶就是一整块矩形，按列铺开）。 */
    private static float[] meshTops(FarTerrainMap terrain, int size) {
        float[] tops = new float[size * size];
        java.util.Arrays.fill(tops, Float.NEGATIVE_INFINITY);
        for (int i = 0; i < terrain.regionCount(); i++) {
            fillTops(tops, size, terrain.region(i).positions);
        }
        fillTops(tops, size, terrain.solid().positions);
        return tops;
    }

    private static void fillTops(float[] tops, int size, float[] positions) {
        for (int i = 0; i + 11 < positions.length; i += 12) {
            float y0 = positions[i + 1];
            if (y0 != positions[i + 4] || y0 != positions[i + 7] || y0 != positions[i + 10]) {
                continue; // 不是平顶（侧壁 / 裙边）
            }
            float minX = Float.POSITIVE_INFINITY;
            float maxX = Float.NEGATIVE_INFINITY;
            float minZ = Float.POSITIVE_INFINITY;
            float maxZ = Float.NEGATIVE_INFINITY;
            for (int v = 0; v < 4; v++) {
                float vx = positions[i + v * 3];
                float vz = positions[i + v * 3 + 2];
                minX = Math.min(minX, vx);
                maxX = Math.max(maxX, vx);
                minZ = Math.min(minZ, vz);
                maxZ = Math.max(maxZ, vz);
            }
            int x0 = Math.max(0, Math.round(minX));
            int x1 = Math.min(size, Math.round(maxX));
            int z0 = Math.max(0, Math.round(minZ));
            int z1 = Math.min(size, Math.round(maxZ));
            for (int z = z0; z < z1; z++) {
                for (int x = x0; x < x1; x++) {
                    int idx = z * size + x;
                    if (tops[idx] < y0) {
                        tops[idx] = y0;
                    }
                }
            }
        }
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
