package com.yumo233.worldbox.far;

import com.yumo233.worldbox.sandbox.SandboxParams;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * 盘外海面必须是棋盘外围的<b>回字形</b>（G111 的几何门禁）。
 *
 * <p>不碰 Minecraft：直接查 {@link OceanPlane#build(int, int)} 的顶点。四条要命的性质——
 * 四条边、高度统一、棋盘范围内一点海都没有、棋盘外面一点不落。
 */
class OceanPlaneRingTest {

    private static final int SEA = 66;
    private static final int BOARD = 1024;
    /** 浮点比对留的余量（格）。 */
    private static final double EPS = 1.0e-4;

    /** ① 回字形是四条边四个四边形、16 个顶点。 */
    @Test
    void ringHasFourQuads() {
        FarGeometry ocean = OceanPlane.build(SEA, BOARD);
        assertEquals(4, ocean.quadCount(), "回字形海面该是北南东西四条边，实际 " + ocean.quadCount() + " 个四边形");
        assertEquals(16, ocean.vertexCount(), "4 个四边形 16 个顶点，实际 " + ocean.vertexCount());
    }

    /** ② 整条海都在 seaLevel - 0.5 这一层。 */
    @Test
    void ringStaysOneHalfBlockBelowSeaLevel() {
        FarGeometry ocean = OceanPlane.build(SEA, BOARD);
        for (int i = 0; i < ocean.vertexCount(); i++) {
            assertEquals(SEA - 0.5f, ocean.positions[i * 3 + 1], EPS, "第 " + i + " 个顶点不在海平面上");
        }
    }

    /**
     * ③ 棋盘内部（含边界一圈）一片海都没有。
     *
     * <p>棋盘底下的那片纯蓝（55,55,220 盖住棋盘）就是旧「一张大平面铺到棋盘底下」留下的；
     * 洞开在棋盘正上方，海才可能永远盖不到棋盘。
     */
    @Test
    void holeCoversTheWholeBoard() {
        FarGeometry ocean = OceanPlane.build(SEA, BOARD);
        for (int x = 0; x <= BOARD; x += 8) {
            for (int z = 0; z <= BOARD; z += 8) {
                assertFalse(inAnyTriangle(ocean, x, z, false),
                        "棋盘格 (" + x + "," + z + ") 上有海，洞没开对");
            }
        }
        // 洞的四条边都贴住棋盘：往外挪一格就该有海了
        for (int i = 0; i < BOARD; i += 64) {
            assertTrue(inAnyTriangle(ocean, -1, i, true), "洞的西边没贴住棋盘（x=-1, z=" + i + " 处没海）");
            assertTrue(inAnyTriangle(ocean, BOARD + 1, i, true), "洞的东边没贴住棋盘（x=" + (BOARD + 1) + ", z=" + i + " 处没海）");
            assertTrue(inAnyTriangle(ocean, i, -1, true), "洞的北边没贴住棋盘（x=" + i + ", z=-1 处没海）");
            assertTrue(inAnyTriangle(ocean, i, BOARD + 1, true), "洞的南边没贴住棋盘（x=" + i + ", z=" + (BOARD + 1) + " 处没海）");
        }
    }

    /** ④ 盘外四个方向都盖得到，相机不管在棋盘哪一侧脚下都是海。 */
    @Test
    void ringCoversEverythingOutsideTheBoard() {
        FarGeometry ocean = OceanPlane.build(SEA, BOARD);
        double[][] outside = {
                {-100, -100}, {512, -100}, {1124, 512}, {-100, 1124}, // 四个角 / 四条边外侧
                {BOARD / 2, -400}, {BOARD / 2, BOARD + 400}, {-400, BOARD / 2}, {BOARD + 400, BOARD / 2}, // 世界域四条边内侧
                {0, -5}, {BOARD + 5, BOARD}, {BOARD, BOARD + 5}, {-5, 0} // 贴着棋盘外沿
        };
        for (double[] p : outside) {
            assertTrue(inAnyTriangle(ocean, p[0], p[1], true),
                    "盘外 (" + p[0] + "," + p[1] + ") 没有海，远方会漏出天空");
        }
    }

    /** ⑤ 海面外沿正好是世界域：边长 = 2 × 棋盘边长，中心不动，环宽 = size / 2。 */
    @Test
    void ringOuterEdgeIsTheWorldDomainBoundary() {
        FarGeometry ocean = OceanPlane.build(SEA, BOARD);
        float[] box = bounds(ocean);
        assertEquals(SandboxParams.worldMinBlock(BOARD), box[0], EPS, "环的西沿该是世界域下界");
        assertEquals(SandboxParams.worldMaxBlock(BOARD), box[1], EPS, "环的东沿该是世界域上界");
        assertEquals(SandboxParams.worldMinBlock(BOARD), box[2], EPS, "环的北沿该是世界域下界");
        assertEquals(SandboxParams.worldMaxBlock(BOARD), box[3], EPS, "环的南沿该是世界域上界");
        assertEquals(-BOARD / 2.0f, box[0], EPS, "1024 棋盘的世界域下界该是 -512");
        assertEquals(BOARD + BOARD / 2.0f, box[1], EPS, "1024 棋盘的世界域上界该是 1536");
        assertEquals(BOARD * 2.0f, box[1] - box[0], EPS, "海洋边长该是棋盘边长的 2 倍");
        assertEquals(BOARD * 2.0f, box[3] - box[2], EPS, "海洋边长该是棋盘边长的 2 倍");
        assertEquals(BOARD / 2.0f, (box[0] + box[1]) / 2.0f, EPS, "海面中心该与棋盘中心重合");
        assertEquals(BOARD / 2.0f, (box[2] + box[3]) / 2.0f, EPS, "海面中心该与棋盘中心重合");
        assertEquals(BOARD / 2.0f, 0.0f - box[0], EPS, "环宽该是 size / 2");
        assertEquals(BOARD / 2.0f, box[1] - BOARD, EPS, "环宽该是 size / 2");
        // 世界域之外没有海（留空，接 Item 425 的水幕）
        assertFalse(inAnyTriangle(ocean, -2000, BOARD / 2.0, true), "世界域外 (-2000) 不该有海");
        assertFalse(inAnyTriangle(ocean, BOARD + 2000, BOARD / 2.0, true), "世界域外 (size+2000) 不该有海");
        assertFalse(inAnyTriangle(ocean, BOARD / 2.0, -2000, true), "世界域外 (z=-2000) 不该有海");
        assertFalse(inAnyTriangle(ocean, BOARD / 2.0, BOARD + 2000, true), "世界域外 (z=size+2000) 不该有海");
    }

    /**
     * ⑥ 旧边界对照帧：旧口径「海铺到 ±4096」的几何必须被新世界域判据判红。
     *
     * <p>同一套判据对旧几何返回 false（外沿不对、世界域外还有海），旧的 EXTENT 判据作废。</p>
     */
    @Test
    void legacyExtentGeometryIsRejectedByTheNewBoundary() {
        FarGeometry legacy = legacyRing(SEA, BOARD);
        FarGeometry current = OceanPlane.build(SEA, BOARD);
        assertTrue(matchesWorldDomain(current, BOARD), "新海面该过世界域判据");
        assertFalse(matchesWorldDomain(legacy, BOARD), "旧 ±EXTENT 几何必须被新世界域判据判红");
        assertTrue(inAnyTriangle(legacy, -2000, BOARD / 2.0, true), "对照帧：旧几何在 -2000 处有海");
    }

    // ------------------------------------------------------------------ 内部工具

    /** 几何的世界坐标外框 {@code {minX, maxX, minZ, maxZ}}。 */
    private static float[] bounds(FarGeometry g) {
        float minX = Float.MAX_VALUE, maxX = -Float.MAX_VALUE;
        float minZ = Float.MAX_VALUE, maxZ = -Float.MAX_VALUE;
        for (int i = 0; i < g.vertexCount(); i++) {
            minX = Math.min(minX, g.positions[i * 3]);
            maxX = Math.max(maxX, g.positions[i * 3]);
            minZ = Math.min(minZ, g.positions[i * 3 + 2]);
            maxZ = Math.max(maxZ, g.positions[i * 3 + 2]);
        }
        return new float[]{minX, maxX, minZ, maxZ};
    }

    /** 外沿是否正好是世界域、边长是否 2 × 棋盘、中心是否不动。 */
    private static boolean matchesWorldDomain(FarGeometry g, int board) {
        float[] b = bounds(g);
        return Math.abs(b[0] - SandboxParams.worldMinBlock(board)) < EPS
                && Math.abs(b[1] - SandboxParams.worldMaxBlock(board)) < EPS
                && Math.abs(b[2] - SandboxParams.worldMinBlock(board)) < EPS
                && Math.abs(b[3] - SandboxParams.worldMaxBlock(board)) < EPS
                && Math.abs((b[1] - b[0]) - board * 2.0f) < EPS
                && Math.abs((b[0] + b[1]) / 2.0f - board / 2.0f) < EPS;
    }

    /** 旧口径（±4096 外沿）的对照帧：只给「旧边界必须判红」用。 */
    private static FarGeometry legacyRing(int seaLevel, int boardSize) {
        float y = OceanPlane.height(seaLevel);
        float lo = -4096.0f;
        float hi = boardSize + 4096.0f;
        float[][] faces = {
                {lo, lo, hi, 0.0f},
                {lo, boardSize, hi, hi},
                {lo, 0.0f, 0.0f, boardSize},
                {boardSize, 0.0f, hi, boardSize}
        };
        float[] positions = new float[4 * 12];
        int[] colors = new int[4 * 4];
        int[] quadVerts = new int[4 * 4];
        float[] cellCenters = new float[4 * 8];
        float[] cellHashes = new float[4 * 4];
        int color = VoxelFarColors.packed(VoxelFarColors.water());
        for (int q = 0; q < 4; q++) {
            float[] face = faces[q];
            System.arraycopy(VoxelTerrainMap.topFace(face[0], y, face[1], face[2], face[3]), 0, positions, q * 12, 12);
            for (int v = 0; v < 4; v++) {
                colors[q * 4 + v] = color;
                quadVerts[q * 4 + v] = q * 4 + v;
                cellCenters[q * 8 + v * 2] = 0.0f;
                cellCenters[q * 8 + v * 2 + 1] = 0.0f;
                cellHashes[q * 4 + v] = -1.0f;
            }
        }
        return new FarGeometry(positions, colors, quadVerts, cellCenters, cellHashes);
    }

    /**
     * (x, z) 落在海面任一三角形内。
     *
     * <p>用四边形对角线切成两个三角形：{@code FarGeometry#buildIndices} 的 0,1,2 / 2,3,0 就是这两片。
     *
     * @param inclusive true = 压在三边上也算在内（查盘外有没有海）；false = 只算严格内部（查棋盘洞里有没有海）
     */
    private static boolean inAnyTriangle(FarGeometry ocean, double x, double z, boolean inclusive) {
        int[] indices = ocean.buildIndices();
        for (int t = 0; t < indices.length; t += 3) {
            if (inTriangle(ocean, indices[t], indices[t + 1], indices[t + 2], x, z, inclusive)) {
                return true;
            }
        }
        return false;
    }

    /** 点在三角形内（inclusive 时含边界）。 */
    private static boolean inTriangle(FarGeometry ocean, int a, int b, int c, double x, double z, boolean inclusive) {
        double ax = ocean.positions[a * 3], az = ocean.positions[a * 3 + 2];
        double bx = ocean.positions[b * 3], bz = ocean.positions[b * 3 + 2];
        double cx = ocean.positions[c * 3], cz = ocean.positions[c * 3 + 2];
        double d1 = sign(x, z, ax, az, bx, bz);
        double d2 = sign(x, z, bx, bz, cx, cz);
        double d3 = sign(x, z, cx, cz, ax, az);
        if (inclusive) {
            boolean hasNeg = d1 < -EPS || d2 < -EPS || d3 < -EPS;
            boolean hasPos = d1 > EPS || d2 > EPS || d3 > EPS;
            return !(hasNeg && hasPos);
        }
        boolean allPos = d1 > EPS && d2 > EPS && d3 > EPS;
        boolean allNeg = d1 < -EPS && d2 < -EPS && d3 < -EPS;
        return allPos || allNeg;
    }

    /** 叉积方向：点与 (x1,z1)-(x2,z2) 这条边的有向面积。 */
    private static double sign(double px, double pz, double x1, double z1, double x2, double z2) {
        return (px - x2) * (z1 - z2) - (x1 - x2) * (pz - z2);
    }
}
