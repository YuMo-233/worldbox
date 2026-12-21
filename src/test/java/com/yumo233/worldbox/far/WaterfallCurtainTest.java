package com.yumo233.worldbox.far;

import com.yumo233.worldbox.sandbox.SandboxParams;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * 世界域边缘水幕瀑布的几何门禁（Item 425）。不碰 Minecraft，直接查
 * {@link WaterfallCurtain#build(int, int)} 的顶点。要命的性质——
 * 四边都有、幕顶贴海面、幕底坠到指定深度、alpha 随落差严格递减、格心/伪随机属性齐全。
 */
class WaterfallCurtainTest {
    private static final int SEA = 66;
    private static final int BOARD = 1024;
    private static final float EPS = 1.0e-4f;

    private static final int ROWS = 15;
    private static int cols() {
        return (SandboxParams.worldMaxBlock(BOARD) - SandboxParams.worldMinBlock(BOARD)) / WaterfallCurtain.COLUMN_BLOCKS;
    }
    private static int perSide() { return cols() + 1; }
    private static int vertsPerSide() { return ROWS * perSide(); }

    @Test void vertexAndQuadCounts() {
        FarGeometry g = WaterfallCurtain.build(SEA, BOARD);
        int verts = 4 * vertsPerSide();
        int quads = 4 * (ROWS - 1) * cols();
        assertEquals(verts, g.vertexCount(), "四个边各 " + vertsPerSide() + " 顶点，实际 " + g.vertexCount());
        assertEquals(quads, g.quadCount(), "四个边各 " + (ROWS - 1) * cols() + " 个四边形，实际 " + g.quadCount());
    }

    @Test void arrayLengthsAreConsistent() {
        FarGeometry g = WaterfallCurtain.build(SEA, BOARD);
        assertEquals(g.vertexCount() * 3, g.positions.length, "位置数组长度该是顶点数 ×3");
        assertEquals(g.vertexCount(), g.colors.length, "颜色数组长度该等于顶点数");
        assertEquals(g.vertexCount() * 2, g.cellCenters.length, "格心数组长度该是顶点数 ×2");
        assertEquals(g.vertexCount(), g.cellHashes.length, "伪随机数组长度该等于顶点数");
        assertEquals(g.quadCount() * 4, g.quadVerts.length, "四边形顶点数组长度该是四边形数 ×4");
    }

    @Test void allFourEdgesReachOutsideTheBoard() {
        FarGeometry g = WaterfallCurtain.build(SEA, BOARD);
        float lo = SandboxParams.worldMinBlock(BOARD);
        float hi = SandboxParams.worldMaxBlock(BOARD);
        boolean west = false, east = false, north = false, south = false;
        for (int i = 0; i < g.vertexCount(); i++) {
            float x = g.positions[i * 3];
            float z = g.positions[i * 3 + 2];
            if (x < lo) west = true;
            if (x > hi) east = true;
            if (z < lo) north = true;
            if (z > hi) south = true;
        }
        assertTrue(west, "西边水幕没往棋盘外（x < lo）延伸");
        assertTrue(east, "东边水幕没往棋盘外（x > hi）延伸");
        assertTrue(north, "北边水幕没往棋盘外（z < lo）延伸");
        assertTrue(south, "南边水幕没往棋盘外（z > hi）延伸");
    }

    @Test void topRowAtSeaBottomRowAtDropDepth() {
        FarGeometry g = WaterfallCurtain.build(SEA, BOARD);
        float top = WaterfallCurtain.topY(SEA);
        for (int edge = 0; edge < 4; edge++) {
            int topVi = edge * vertsPerSide() + 0 * perSide();
            int botVi = edge * vertsPerSide() + (ROWS - 1) * perSide();
            assertEquals(top, g.positions[topVi * 3 + 1], EPS, "边 " + edge + " 幕顶不在海平面上");
            assertEquals(top - WaterfallCurtain.DROP_DEPTH, g.positions[botVi * 3 + 1], EPS,
                    "边 " + edge + " 幕底没坠到 " + WaterfallCurtain.DROP_DEPTH + " 格深");
        }
    }

    @Test void alphaStrictlyDecreasesDownEachColumn() {
        FarGeometry g = WaterfallCurtain.build(SEA, BOARD);
        for (int edge = 0; edge < 4; edge++) {
            for (int col = 0; col <= cols(); col++) {
                int prev = -1;
                for (int row = 0; row < ROWS; row++) {
                    int vi = edge * vertsPerSide() + row * perSide() + col;
                    int alpha = (g.colors[vi] >>> 24) & 0xFF;
                    if (prev >= 0) {
                        assertTrue(alpha < prev,
                                "边 " + edge + " 列 " + col + " 第 " + row + " 行 alpha=" + alpha
                                        + " 没比上一行 " + prev + " 小（alpha 该随落差严格递减）");
                    }
                    prev = alpha;
                }
            }
        }
    }

    @Test void verticalSegmentSitsAtShoulderRadiusOutward() {
        FarGeometry g = WaterfallCurtain.build(SEA, BOARD);
        float lo = SandboxParams.worldMinBlock(BOARD);
        float hi = SandboxParams.worldMaxBlock(BOARD);
        float r = WaterfallCurtain.SHOULDER_RADIUS;
        // 竖直段（最后一行）外扩量正好是肩口半径。
        int westVi = 2 * vertsPerSide() + (ROWS - 1) * perSide();
        int eastVi = 3 * vertsPerSide() + (ROWS - 1) * perSide();
        assertEquals(lo - r, g.positions[westVi * 3], EPS, "西边竖直段该在 x = lo - R");
        assertEquals(hi + r, g.positions[eastVi * 3], EPS, "东边竖直段该在 x = hi + R");
    }

    @Test void cellCenterTMonotonicAndInRange() {
        FarGeometry g = WaterfallCurtain.build(SEA, BOARD);
        for (int edge = 0; edge < 4; edge++) {
            for (int col = 0; col <= cols(); col++) {
                float prev = -1.0f;
                for (int row = 0; row < ROWS; row++) {
                    int vi = edge * vertsPerSide() + row * perSide() + col;
                    float t = g.cellCenters[vi * 2 + 1];
                    assertTrue(t >= 0.0f && t <= 1.0f, "归一化落差越界：" + t);
                    if (prev >= 0.0f) {
                        assertTrue(t > prev, "边 " + edge + " 列 " + col + " 的 t 没随落差递增");
                    }
                    prev = t;
                }
            }
        }
    }

    @Test void cellHashInRangeAndConstantPerColumn() {
        FarGeometry g = WaterfallCurtain.build(SEA, BOARD);
        for (int edge = 0; edge < 4; edge++) {
            for (int col = 0; col <= cols(); col++) {
                float h0 = -1.0f;
                for (int row = 0; row < ROWS; row++) {
                    int vi = edge * vertsPerSide() + row * perSide() + col;
                    float h = g.cellHashes[vi];
                    assertTrue(h >= 0.0f && h < 1.0f, "伪随机越界：" + h);
                    if (row == 0) h0 = h;
                    else assertEquals(h0, h, "边 " + edge + " 列 " + col + " 的伪随机该整列一致");
                }
            }
        }
    }

    @Test void buildIndicesMatchesQuadCount() {
        FarGeometry g = WaterfallCurtain.build(SEA, BOARD);
        int[] indices = g.buildIndices();
        assertEquals(g.quadCount() * 6, indices.length, "索引数该是四边形数 ×6");
        assertFalse(indices.length == 0, "索引不该是空的");
    }

    /** Item 426 立体化：三层水幕——肩口无缝、外层扇开、外层渐薄、alpha 仍逐行递减。 */
    @Test void multiLayerFansOutwardAndDims() {
        FarGeometry core = WaterfallCurtain.build(SEA, BOARD);
        FarGeometry fan1 = WaterfallCurtain.buildLayer(SEA, BOARD, 1);
        FarGeometry fan2 = WaterfallCurtain.buildLayer(SEA, BOARD, 2);
        assertEquals(core.vertexCount(), fan1.vertexCount(), "外层顶点数该与内层一致");
        assertEquals(core.vertexCount(), fan2.vertexCount(), "外层顶点数该与内层一致");
        // 肩口弧面（前 7 行）三层完全一致：贴着海面，没有接缝。
        for (int edge = 0; edge < 4; edge++) {
            for (int row = 0; row <= 6; row++) {
                for (int col = 0; col <= cols(); col++) {
                    int vi = edge * vertsPerSide() + row * perSide() + col;
                    assertEquals(core.positions[vi * 3], fan1.positions[vi * 3], EPS, "肩口弧面该三层一致");
                    assertEquals(core.positions[vi * 3 + 2], fan1.positions[vi * 3 + 2], EPS, "肩口弧面该三层一致");
                    assertEquals(core.positions[vi * 3], fan2.positions[vi * 3], EPS, "肩口弧面该三层一致");
                    assertEquals(core.positions[vi * 3 + 2], fan2.positions[vi * 3 + 2], EPS, "肩口弧面该三层一致");
                }
            }
        }
        // 竖直段：外层越落越往外扇，底行外扩量逐层更大。
        float lo = SandboxParams.worldMinBlock(BOARD);
        float r = WaterfallCurtain.SHOULDER_RADIUS;
        int westBot = 2 * vertsPerSide() + (ROWS - 1) * perSide();
        assertEquals(lo - r, core.positions[westBot * 3], EPS, "内层底行该在肩口半径处");
        assertTrue(fan1.positions[westBot * 3] < core.positions[westBot * 3], "外层 1 底行该更靠外");
        assertTrue(fan2.positions[westBot * 3] < fan1.positions[westBot * 3], "外层 2 底行该更靠外");
        // 透明度：外层顶行 alpha 逐层更低，且每列随落差仍严格递减。
        int aCore = (core.colors[0] >>> 24) & 0xFF;
        int aFan1 = (fan1.colors[0] >>> 24) & 0xFF;
        int aFan2 = (fan2.colors[0] >>> 24) & 0xFF;
        assertTrue(aFan1 < aCore && aFan2 < aFan1, "外层顶行 alpha 该逐层更低：" + aCore + "/" + aFan1 + "/" + aFan2);
        for (FarGeometry g : new FarGeometry[] { fan1, fan2 }) {
            for (int edge = 0; edge < 4; edge++) {
                for (int col = 0; col <= cols(); col++) {
                    int prev = -1;
                    for (int row = 0; row < ROWS; row++) {
                        int vi = edge * vertsPerSide() + row * perSide() + col;
                        int alpha = (g.colors[vi] >>> 24) & 0xFF;
                        if (prev >= 0) {
                            assertTrue(alpha < prev, "外层 alpha 该随落差严格递减");
                        }
                        prev = alpha;
                    }
                }
            }
        }
    }
}
