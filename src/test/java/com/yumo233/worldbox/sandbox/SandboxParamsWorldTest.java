package com.yumo233.worldbox.sandbox;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * 世界域（海洋外扩）的边界事实：边长是棋盘的 2 倍、中心与棋盘中心重合、每边外扩 size / 2。
 *
 * <p>棋盘 [0, size) 与存档坐标不动；世界域另立为 [center - size, center + size)，
 * 是模拟域/探针/路径格/生物夹取与远景海面几何的边界事实来源。</p>
 */
class SandboxParamsWorldTest {

    private static final int BOARD = 1024;

    /** 世界域边长 = 2 × 棋盘边长，且中心不动。 */
    @Test
    void worldIsTwiceTheBoardAndSharesItsCenter() {
        SandboxParams params = new SandboxParams(BOARD);
        assertEquals(BOARD * 2, params.worldSize(), "世界域边长该是棋盘边长的 2 倍");
        int spanX = params.worldMaxBlockX() - params.worldMinBlockX();
        int spanZ = params.worldMaxBlockZ() - params.worldMinBlockZ();
        assertEquals(params.worldSize(), spanX, "世界域 x 跨度该等于边长");
        assertEquals(params.worldSize(), spanZ, "世界域 z 跨度该等于边长");
        // 中心没动：棋盘中心 = size / 2，世界域的中心也是 size / 2
        assertEquals(params.centerBlockX(), (params.worldMinBlockX() + params.worldMaxBlockX()) / 2.0d, 1.0e-9d,
                "世界域 x 中心该与棋盘中心重合");
        assertEquals(params.centerBlockZ(), (params.worldMinBlockZ() + params.worldMaxBlockZ()) / 2.0d, 1.0e-9d,
                "世界域 z 中心该与棋盘中心重合");
        assertEquals(BOARD / 2.0 + 0.5, params.centerX(), 1.0e-9d, "棋盘中心连续坐标不该被改");
        assertEquals(BOARD / 2.0 + 0.5, params.centerZ(), 1.0e-9d, "棋盘中心连续坐标不该被改");
    }

    /** 海洋环每边宽 size / 2，四条边各外扩同样多。 */
    @Test
    void oceanRingIsHalfTheBoardWideOnEverySide() {
        SandboxParams params = new SandboxParams(BOARD);
        assertEquals(BOARD / 2, params.oceanRingWidth(), "环宽该是 size / 2");
        assertEquals(BOARD / 2, 0 - params.worldMinBlockX(), "西边外扩宽度该是 size / 2");
        assertEquals(BOARD / 2, params.worldMaxBlockX() - BOARD, "东边外扩宽度该是 size / 2");
        assertEquals(BOARD / 2, 0 - params.worldMinBlockZ(), "北边外扩宽度该是 size / 2");
        assertEquals(BOARD / 2, params.worldMaxBlockZ() - BOARD, "南边外扩宽度该是 size / 2");
        assertEquals(-BOARD / 2, params.worldMinBlockX(), "默认 1024 棋盘的世界域下界该是 -512");
        assertEquals(BOARD + BOARD / 2, params.worldMaxBlockX(), "默认 1024 棋盘的世界域上界该是 1536");
    }

    /** 棋盘判定一个字节都没动：还是 [0, size)。 */
    @Test
    void boardCoordinatesStayUntouched() {
        SandboxParams params = new SandboxParams(BOARD);
        assertTrue(params.containsBlock(0, 0));
        assertTrue(params.containsBlock(BOARD - 1, BOARD - 1));
        assertFalse(params.containsBlock(-1, 0), "棋盘外一格仍不在棋盘内");
        assertFalse(params.containsBlock(BOARD, 0), "棋盘外一格仍不在棋盘内");
        assertEquals(BOARD, params.size(), "棋盘边长不该动");
    }

    /** 世界域包含棋盘，海洋格 = 世界域内但不在棋盘里。 */
    @Test
    void worldDomainCoversBoardAndOceanIsTheRing() {
        SandboxParams params = new SandboxParams(BOARD);
        assertTrue(params.containsWorldBlock(params.worldMinBlockX(), params.worldMinBlockZ()), "世界域左上角该在域内");
        assertTrue(params.containsWorldBlock(params.worldMaxBlockX() - 1, params.worldMaxBlockZ() - 1), "世界域右下角该在域内");
        assertFalse(params.containsWorldBlock(params.worldMaxBlockX(), 0), "世界域外一格不在域内");
        assertFalse(params.containsWorldBlock(params.worldMinBlockX() - 1, 0), "世界域外一格不在域内");
        assertTrue(params.containsWorldBlock(0, 0), "棋盘格一定在世界域内");
        assertTrue(params.isOceanBlock(-1, 0), "棋盘西侧一格该是海洋");
        assertTrue(params.isOceanBlock(BOARD, 5), "棋盘东侧一格该是海洋");
        assertTrue(params.isOceanBlock(params.worldMinBlockX(), params.worldMinBlockZ()), "世界域角落该是海洋");
        assertFalse(params.isOceanBlock(0, 0), "棋盘格不是海洋");
        assertFalse(params.isOceanBlock(params.worldMinBlockX() - 1, 0), "世界域外不是海洋（留空）");
        assertFalse(params.isOceanBlock(0, params.worldMaxBlockZ()), "世界域外不是海洋（留空）");
    }

    /** 静态换算与实例读数对同一张棋盘给同一套边界（多种边长，含奇数）。 */
    @Test
    void staticHelpersAgreeWithInstanceForEverySize() {
        int[] sizes = {128, 512, 1023, 1024, 2048};
        for (int size : sizes) {
            SandboxParams params = new SandboxParams(size);
            int s = SandboxParams.clamp(size);
            assertEquals(s * 2, params.worldSize(), "size=" + size + " 的世界域边长");
            assertEquals(s * 2, SandboxParams.worldSize(size), "size=" + size + " 的静态世界域边长");
            assertEquals(SandboxParams.worldMinBlock(size), params.worldMinBlockX(), "size=" + size + " 的下界");
            assertEquals(SandboxParams.worldMaxBlock(size), params.worldMaxBlockX(), "size=" + size + " 的上界");
            assertEquals(params.worldMaxBlockX() - params.worldMinBlockX(), params.worldSize(),
                    "size=" + size + " 的世界域跨度该等于边长");
        }
    }

    /**
     * 旧边界对照：旧口径「棋盘外一律虚空 / 海铺到 ±4096」的点必须被新世界域判掉（判红）。
     *
     * <p>旧几何在 (±2000, 512) 处有海；世界域只到 -512..1536，这些点既不在世界域里、也不是海洋格。</p>
     */
    @Test
    void oldExtentGeometryIsRejectedByTheWorldDomain() {
        SandboxParams params = new SandboxParams(BOARD);
        int[][] legacyOcean = {{-2000, BOARD / 2}, {BOARD + 2000, BOARD / 2}, {BOARD / 2, -2000}, {BOARD / 2, BOARD + 2000}};
        for (int[] p : legacyOcean) {
            assertFalse(params.containsWorldBlock(p[0], p[1]), "旧海面点 (" + p[0] + "," + p[1] + ") 不该落在世界域内");
            assertFalse(params.isOceanBlock(p[0], p[1]), "旧海面点 (" + p[0] + "," + p[1] + ") 不该再算海洋");
        }
        assertTrue(params.isOceanBlock(-1, BOARD / 2), "新海洋仍然紧贴棋盘西沿");
    }
}
