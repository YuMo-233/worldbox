package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.far.FarGeometry;
import com.yumo233.worldbox.net.SimSnapshot;

/**
 * Item 166 第 1、2、5、6 条的机器判据：
 *
 * <ul>
 *   <li>4 方块量化的<b>众数</b>取法（不是平均值；2:2 平局按块中心那格）；</li>
 *   <li>3×3 众数滤波压掉孤立跳变、但保留真正的国界；</li>
 *   <li>泛洪填内部孤洞（棋盘边缘到不了的封闭未宣称区并入周围王国）；</li>
 *   <li>同色行合并成整条四边形（顶点数下降，像素外观不变）。</li>
 * </ul>
 *
 * <p>前三条直接调包内可见的纯函数（同一包 {@code client.ui}），不经过世界快照，读数稳定；
 * 第四条走 {@link TerritoryClaim#build} 的全链路。</p>
 */
class TerritoryQuantizeTest {

    private static final int SIZE = 1024;
    private static final int SEA = 66;
    private static final TerritoryClaim.Height FLAT = (x, z) -> 100;

    private static final int QUANTUM = TerritoryClaim.TERRITORY_QUANTUM;
    private static final int SAMPLE = TerritoryClaim.SAMPLE;
    private static final int GRID = SIZE / QUANTUM;
    private static final int FINE = SIZE / SAMPLE;

    @Test
    void tileTakesTheModeOfItsFineCells() {
        int[] fine = new int[FINE * FINE];
        Arrays.fill(fine, 1);
        // 块 (1,1) 的四个细分格：3 归 1、1 归 2 → 众数必须是 1（若取平均值会得到 1.25 这种不存在的归属）
        setFine(fine, 2, 2, 2);
        int[] tiles = TerritoryClaim.quantize(fine, SIZE, GRID);
        assertEquals(1, tiles[1 * GRID + 1], "3:1 必须取众数 1");
        assertEquals(1, tiles[0], "没动过的块保持原值");

        // 块 (2,2)：四格全 7 → 7
        for (int sz = 0; sz < SAMPLE; sz++) {
            for (int sx = 0; sx < SAMPLE; sx++) {
                fine[(2 * SAMPLE + sz) * FINE + 2 * SAMPLE + sx] = 7;
            }
        }
        int[] tiles2 = TerritoryClaim.quantize(fine, SIZE, GRID);
        assertEquals(7, tiles2[2 * GRID + 2]);
    }

    @Test
    void tieGoesToTheTileCenterCell() {
        int[] fine = new int[FINE * FINE];
        Arrays.fill(fine, 1);
        // 块 (3,3) 的四个细分格 2:2 平局；中心细分格是 (7,7)，把它设成 2 → 平局按中心那格取 2
        setFine(fine, 6, 6, 1);
        setFine(fine, 7, 6, 1);
        setFine(fine, 6, 7, 2);
        setFine(fine, 7, 7, 2);
        int[] tiles = TerritoryClaim.quantize(fine, SIZE, GRID);
        assertEquals(2, tiles[3 * GRID + 3], "2:2 平局必须按块中心格裁决");

        // 换个方向：中心格改成 1 → 平局取 1
        setFine(fine, 7, 7, 1);
        int[] flipped = TerritoryClaim.quantize(fine, SIZE, GRID);
        assertEquals(1, flipped[3 * GRID + 3], "中心格是 1 时平局必须取 1");
    }

    @Test
    void smoothingRemovesLoneSpecksButKeepsRealBorders() {
        int grid = 7;
        int[] tiles = new int[grid * grid];
        Arrays.fill(tiles, 1);
        tiles[3 * grid + 3] = 2; // 孤立一格
        int[] smoothed = TerritoryClaim.smooth3x3(tiles, grid);
        assertEquals(1, smoothed[3 * grid + 3], "孤立跳变必须被众数滤波压掉");

        int[] split = new int[grid * grid];
        for (int gz = 0; gz < grid; gz++) {
            for (int gx = 0; gx < grid; gx++) {
                split[gz * grid + gx] = gx >= 3 ? 2 : 1;
            }
        }
        int[] kept = TerritoryClaim.smooth3x3(split, grid);
        for (int gz = 0; gz < grid; gz++) {
            for (int gx = 0; gx < grid; gx++) {
                assertEquals(split[gz * grid + gx], kept[gz * grid + gx],
                        "真正的国界（3 格宽以上）不许被滤波抹掉 @" + gx + "," + gz);
            }
        }
    }

    @Test
    void interiorHolesAreFloodedIntoTheSurroundingKingdom() {
        int grid = 7;
        int[] tiles = new int[grid * grid];
        Arrays.fill(tiles, 1);
        for (int gz = 3; gz <= 5; gz++) {
            for (int gx = 3; gx <= 5; gx++) {
                tiles[gz * grid + gx] = TerritoryClaim.UNCLAIMED; // 被 1 包住的 3×3 孤洞
            }
        }
        int[] filled = TerritoryClaim.fillInteriorHoles(tiles, grid);
        for (int gz = 3; gz <= 5; gz++) {
            for (int gx = 3; gx <= 5; gx++) {
                assertEquals(1, filled[gz * grid + gx], "封闭孤洞并入周围王国 @" + gx + "," + gz);
            }
        }

        // 贴着棋盘边缘的未宣称区能泛洪到 → 必须保留（那是荒野，不是孤洞）
        int[] edge = new int[grid * grid];
        Arrays.fill(edge, 1);
        for (int gz = 0; gz <= 1; gz++) {
            for (int gx = 0; gx <= 1; gx++) {
                edge[gz * grid + gx] = TerritoryClaim.UNCLAIMED;
            }
        }
        int[] kept = TerritoryClaim.fillInteriorHoles(edge, grid);
        assertEquals(TerritoryClaim.UNCLAIMED, kept[0], "挨着棋盘边缘的未宣称区不许被填");

        // 周围两个王国边数打平 → 取编号小的（确定性）
        int[] two = new int[grid * grid];
        Arrays.fill(two, 1);
        two[3 * grid + 3] = TerritoryClaim.UNCLAIMED;
        two[3 * grid + 2] = 2;
        two[2 * grid + 3] = 2;
        int[] resolved = TerritoryClaim.fillInteriorHoles(two, grid);
        assertEquals(1, resolved[3 * grid + 3], "2:2 平局取编号小的王国");
    }

    @Test
    void sameColorRowsMergeIntoOneQuad() {
        SimSnapshot snapshot = snapshot(city(1, 1, 512, 512, 60));
        TerritoryClaim claim = TerritoryClaim.build(snapshot, FLAT, SIZE, SEA);
        assertTrue(claim.claimedCells() > 100, "平地上半径 60 的城要宣称上百格");

        FarGeometry fill = claim.geometry();
        int fillQuads = countFillQuads(fill);
        // 平地上每一行的同色段合成一整条：四边形数必须远低于采样格数
        assertTrue(fillQuads * 4 <= claim.claimedCells(),
                "同色行合并后填充四边形必须至少降到 1/4（实测 " + fillQuads + " 个 / "
                        + claim.claimedCells() + " 格）");
        assertTrue(fillQuads > 0);
        assertEquals(fill.quadCount() * 4, fill.vertexCount(), "每个四边形 4 个顶点（几何格式不许变）");

        // 至少有一条合并后的四边形横跨多个采样格
        boolean sawWide = false;
        for (int q = 0; q < fill.quadCount(); q++) {
            int v = fill.quadVerts[q * 4];
            int w = fill.quadVerts[q * 4 + 1];
            if (((fill.colors[v] >>> 24) & 0xFF) != TerritoryClaim.ALPHA) {
                continue;
            }
            float span = fill.positions[w * 3] - fill.positions[v * 3];
            if (span > TerritoryClaim.TERRITORY_QUANTUM) {
                sawWide = true;
                break;
            }
        }
        assertTrue(sawWide, "必须出现横跨多个采样格的合并四边形");
    }

    @Test
    void borderStripsStayInsideTheirOwnBlocks() {
        SimSnapshot snapshot = snapshot(city(1, 1, 512, 512, 60));
        TerritoryClaim claim = TerritoryClaim.build(snapshot, FLAT, SIZE, SEA);
        FarGeometry fill = claim.geometry();
        // 每个顶点都必须落在棋盘内：边界条只许在「自己这一块」的内侧伸，不许穿到棋盘外。
        for (int i = 0; i < fill.vertexCount(); i++) {
            float x = fill.positions[i * 3];
            float z = fill.positions[i * 3 + 2];
            assertTrue(x >= 0.0F && x <= SIZE, "顶点越界（x=" + x + "）");
            assertTrue(z >= 0.0F && z <= SIZE, "顶点越界（z=" + z + "）");
        }
        // 内外双层：竖边条沿 x 方向的跨度、横边条沿 z 方向的跨度，各层都等于 BORDER_WIDTH。
        float width = TerritoryClaim.BORDER_WIDTH;
        boolean sawVertical = false;
        boolean sawHorizontal = false;
        for (int q = 0; q < fill.quadCount(); q++) {
            int a = fill.quadVerts[q * 4];
            int b = fill.quadVerts[q * 4 + 1];
            int c = fill.quadVerts[q * 4 + 2];
            if (((fill.colors[a] >>> 24) & 0xFF) != TerritoryClaim.BORDER_ALPHA) {
                continue;
            }
            float dx = Math.abs(fill.positions[c * 3] - fill.positions[a * 3]);
            float dz = Math.abs(fill.positions[c * 3 + 2] - fill.positions[a * 3 + 2]);
            if (Math.abs(dx - width) < 0.001F) {
                sawVertical = true;
            }
            if (Math.abs(dz - width) < 0.001F) {
                sawHorizontal = true;
            }
        }
        assertTrue(sawVertical, "必须画出竖边条（跨度 = BORDER_WIDTH）");
        assertTrue(sawHorizontal, "必须画出横边条（跨度 = BORDER_WIDTH）");
    }

    // ------------------------------------------------------------------ 工具

    private static void setFine(int[] fine, int fx, int fz, int value) {
        fine[fz * FINE + fx] = value;
    }

    private static int countFillQuads(FarGeometry geometry) {
        int fill = 0;
        for (int q = 0; q < geometry.quadCount(); q++) {
            int vertex = geometry.quadVerts[q * 4];
            if (((geometry.colors[vertex] >>> 24) & 0xFF) == TerritoryClaim.ALPHA) {
                fill++;
            }
        }
        return fill;
    }

    private static SimSnapshot snapshot(SimSnapshot.CityInfo... cities) {
        List<SimSnapshot.PolityInfo> polities = List.of(
                new SimSnapshot.PolityInfo(1, "赤", 0xFF3366CC, 1, 1, 7),
                new SimSnapshot.PolityInfo(2, "青", 0xFFCC6633, 2, 1, 7));
        return new SimSnapshot(0L, 0, SIZE, 0L,
                SimSnapshot.SELECT_NONE, 0, true, true, true, true,
                polities, List.of(cities), List.of());
    }

    private static SimSnapshot.CityInfo city(int id, int polityId, int x, int z, int radius) {
        return new SimSnapshot.CityInfo(id, polityId, "城" + id, x, z, 76, 100, 7, 60, 20, 4, 1, radius);
    }
    @Test
    void quadsStayFlatOnSlopedGroundSoFillNeverSinks() {
        SimSnapshot snapshot = snapshot(city(1, 1, 512, 512, 60));
        // 坡面高度源：x 每过 8 格升 1 —— 模拟起伏地形。旧版双线性面 / 整段角高在这种
        // 地面会沉进渲染顶面被深度裁掉（Item 509：填充漏洞、边界转角断裂）。
        TerritoryClaim.Height slope = (x, z) -> 64 + x / 8;
        TerritoryClaim claim = TerritoryClaim.build(snapshot, slope, SIZE, SEA);
        assertTrue(claim.claimedCells() > 100);
        FarGeometry fill = claim.geometry();
        assertTrue(fill.quadCount() > 0);
        // 每个四边形（填充 / 边界 / 角片）四顶点必须同高 —— 平屋顶口径，
        // 保证整片坐在渲染顶面之上、不会被深度裁出洞。
        for (int q = 0; q < fill.quadCount(); q++) {
            float y = fill.positions[fill.quadVerts[q * 4] * 3 + 1];
            for (int k = 1; k < 4; k++) {
                assertEquals(y, fill.positions[fill.quadVerts[q * 4 + k] * 3 + 1], 0.0F,
                        "四边形四顶点必须同高 @quad " + q);
            }
        }
    }
}
