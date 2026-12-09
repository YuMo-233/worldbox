package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayDeque;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.far.FarGeometry;
import com.yumo233.worldbox.net.SimSnapshot;

import java.util.List;

/**
 * 工单 Item 166：斜线边界断断续续。
 *
 * <p>场景：128 方块见方的小地图（32×32 采样格），高度 {@code x > z ? 100 : 0}，一座城盖住东北半边。
 * 量化后宣称区是 {@code gx > gz} 的 31 级阶梯，理论边界是一条 45° 斜线。</p>
 *
 * <p>判据：把 {@code buildGeometry} 产出的边界四边形栅格化到每格 {@value #SUB} 个子像素
 * （0.5 格一个子像素），然后</p>
 * <ol>
 *   <li>在每个「三格同主、一格异己」的台阶拐点 V，沿两段边界窄条的中线各取一个点（都在多数国一侧，
 *       离边界 {@code borderWidth/2}），两点连线必须整段落在边界掩膜里 —— 有一个采样点漏掉就算一处断口；</li>
 *   <li>整张掩膜的 8 连通分量必须只有 1 个（斜线断口会把一整条边界切成几十段）。</li>
 * </ol>
 *
 * <p>修前读数（Item 166 报告里的「修前」）：双层 30 处拐点全断、8 连通分量 &gt; 30；
 * 近景单层同样全断。修后两处都是 0 / 1。</p>
 */
class TerritoryDiagonalBorderTest {

    private static final int SIZE = 128;
    private static final int SEA = 66;
    /** 每格栅格化成几个子像素（每边）：8 → 0.5 方块一个子像素。 */
    private static final int SUB = 8;
    private static final int GRID = SIZE / TerritoryClaim.CELL;
    private static final int SIDE = GRID * SUB;
    private static final float STEP = (float) TerritoryClaim.CELL / SUB;
    private static final float EPS = 1e-3F;
    private static final float CHORD_STEP = 0.2F;

    /** 斜线世界：x &gt; z 是陆地。 */
    private static final TerritoryClaim.Height DIAGONAL = (x, z) -> x > z ? 100 : 0;

    // ------------------------------------------------------------------ 判据

    @Test
    void quantizationMakesTheExpectedStaircase() {
        TerritoryClaim claim = claim();
        int wrong = 0;
        for (int gz = 0; gz < GRID; gz++) {
            for (int gx = 0; gx < GRID; gx++) {
                int expected = gx > gz ? 1 : 0;
                if (claim.ownerAt(gx, gz) != expected) {
                    wrong++;
                }
            }
        }
        assertEquals(0, wrong, "量化后宣称区必须正好是 gx > gz 的阶梯（错了说明斜线场景没搭起来）");
    }

    @Test
    void twoLayerBorderIsClosedAlongTheDiagonal() {
        Measure measure = measure(TerritoryClaim.BORDER_LAYERS, TerritoryClaim.BORDER_ALPHA,
                TerritoryClaim.BORDER_WIDTH);
        System.out.println("[item166] 双层边界：" + measure);
        assertTrue(measure.turns() >= 25, "台阶拐点太少，场景没搭起来：" + measure);
        assertEquals(0, measure.gapTurns(), "双层边界在斜线拐点还有断口：" + measure);
        assertEquals(0, measure.uncovered(), "双层边界中线上还有没盖住的采样点：" + measure);
        assertEquals(1, measure.components4(), "边界掩膜必须是 1 个 4 连通分量（点接触不算接上）：" + measure);
    }

    @Test
    void nearViewSingleLayerBorderIsClosedAlongTheDiagonal() {
        // 近景 3D 那条路径：单层、1 格宽、顶点 alpha 拉满（见 TerritoryOverlayRenderer#rebuild）。
        Measure measure = measure(1, 255, 1.0F);
        System.out.println("[item166] 近景单层边界：" + measure);
        assertEquals(0, measure.gapTurns(), "近景单层边界在斜线拐点还有断口：" + measure);
        assertEquals(0, measure.uncovered(), "近景单层边界中线上还有没盖住的采样点：" + measure);
        assertEquals(1, measure.components4(),
                "近景单层边界掩膜必须是 1 个 4 连通分量（点接触不算接上）：" + measure);
    }

    @Test
    void borderQuadsSitOnTheTerrainSurface() {
        TerritoryClaim claim = claim();
        FarGeometry geometry = claim.buildGeometry(TerritoryClaim.Mode.OUTLINE, TerritoryClaim.ALPHA,
                TerritoryClaim.BORDER_LAYERS, TerritoryClaim.BORDER_ALPHA);
        float[] pos = geometry.positions;
        int[] verts = geometry.quadVerts;
        float worstLow = 0F;
        float worstHigh = 0F;
        for (int q = 0; q < geometry.quadCount(); q++) {
            float minX = Float.MAX_VALUE;
            float maxX = -Float.MAX_VALUE;
            float minZ = Float.MAX_VALUE;
            float maxZ = -Float.MAX_VALUE;
            for (int k = 0; k < 4; k++) {
                int v = verts[q * 4 + k];
                minX = Math.min(minX, pos[v * 3]);
                maxX = Math.max(maxX, pos[v * 3]);
                minZ = Math.min(minZ, pos[v * 3 + 2]);
                maxZ = Math.max(maxZ, pos[v * 3 + 2]);
            }
            int minSurface = Integer.MAX_VALUE;
            int maxSurface = Integer.MIN_VALUE;
            // 角高按「格点」取：四边形跨到哪两条格线就把那两条线上的角算进来。
            int cxMax = Math.min(GRID, (int) Math.ceil(maxX / TerritoryClaim.CELL));
            int czMax = Math.min(GRID, (int) Math.ceil(maxZ / TerritoryClaim.CELL));
            for (int cz = (int) Math.floor(minZ / TerritoryClaim.CELL); cz <= czMax; cz++) {
                for (int cx = (int) Math.floor(minX / TerritoryClaim.CELL); cx <= cxMax; cx++) {
                    int y = cornerHeight(cx, cz);
                    minSurface = Math.min(minSurface, y);
                    maxSurface = Math.max(maxSurface, y);
                }
            }
            for (int k = 0; k < 4; k++) {
                int v = verts[q * 4 + k];
                float surface = pos[v * 3 + 1] - TerritoryClaim.BORDER_LIFT;
                worstLow = Math.min(worstLow, surface - minSurface);
                worstHigh = Math.max(worstHigh, surface - maxSurface);
            }
        }
        System.out.println("[item166] 边界高度相对地形面：最低 " + worstLow + "，最高 " + worstHigh);
        assertTrue(worstLow >= -0.51F && worstHigh <= 0.51F,
                "边界四边形必须贴着地形面（±0.5 格），不能悬空或扎进地里：最低 " + worstLow
                        + "，最高 " + worstHigh);
    }

    // ------------------------------------------------------------------ 栅格化与连通性

    /** 一个配置的读数。 */
    private record Measure(int turns, int gapTurns, int samples, int uncovered,
                           int components4, int components8) {
        @Override
        public String toString() {
            return "拐点 " + turns + " / 断口拐点 " + gapTurns + " / 中线采样 " + samples
                    + "（漏 " + uncovered + "）/ 4 连通分量 " + components4
                    + " / 8 连通分量 " + components8;
        }
    }

    private static Measure measure(int layers, int borderAlpha, float borderWidth) {
        TerritoryClaim claim = claim();
        FarGeometry geometry = claim.buildGeometry(TerritoryClaim.Mode.OUTLINE, TerritoryClaim.ALPHA,
                layers, borderAlpha, borderWidth);
        boolean[] mask = borderMask(geometry, borderAlpha);
        int turns = 0;
        int gapTurns = 0;
        int samples = 0;
        int uncovered = 0;
        for (int vz = 0; vz <= GRID; vz++) {
            for (int vx = 0; vx <= GRID; vx++) {
                int[] dir = turnAt(claim, vx, vz);
                if (dir == null) {
                    continue;
                }
                turns++;
                // dir = 异己格相对拐点的方位；多数国在它的对角象限。
                float sx = -dir[0];
                float sz = -dir[1];
                float vxw = vx * (float) TerritoryClaim.CELL;
                float vzw = vz * (float) TerritoryClaim.CELL;
                // 两段窄条各自的中线端点：横条在 V 西 / 东侧，竖条在 V 北 / 南侧。
                float p1x = vxw;
                float p1z = vzw + sz * borderWidth / 2F;
                float p2x = vxw + sx * borderWidth / 2F;
                float p2z = vzw;
                float length = (float) Math.hypot(p2x - p1x, p2z - p1z);
                int steps = Math.max(1, (int) Math.ceil(length / CHORD_STEP));
                boolean gap = false;
                for (int i = 0; i <= steps; i++) {
                    float t = i / (float) steps;
                    float x = p1x + (p2x - p1x) * t;
                    float z = p1z + (p2z - p1z) * t;
                    samples++;
                    if (!covered(mask, x, z)) {
                        uncovered++;
                        gap = true;
                    }
                }
                if (gap) {
                    gapTurns++;
                }
            }
        }
        return new Measure(turns, gapTurns, samples, uncovered, components(mask, 4), components(mask, 8));
    }

    /**
     * 台阶拐点：V 四周三格同主、一格异己，且多数国有主。返回异己格相对 V 的方位 {@code [ux, uz]}
     * （-1 = 西 / 北半边）；不是拐点返回 null。凸角（三格无主）不算：那格自己的两条窄条本来就接得上。
     */
    private static int[] turnAt(TerritoryClaim claim, int vx, int vz) {
        int nw = claim.ownerAt(vx - 1, vz - 1);
        int ne = claim.ownerAt(vx, vz - 1);
        int sw = claim.ownerAt(vx - 1, vz);
        int se = claim.ownerAt(vx, vz);
        if (ne == nw && se == nw && sw != nw && nw != TerritoryClaim.UNCLAIMED) {
            return new int[] {-1, 1};
        }
        if (nw == ne && nw == sw && se != nw && nw != TerritoryClaim.UNCLAIMED) {
            return new int[] {1, 1};
        }
        if (nw == sw && nw == se && ne != nw && nw != TerritoryClaim.UNCLAIMED) {
            return new int[] {1, -1};
        }
        if (ne == sw && ne == se && nw != ne && ne != TerritoryClaim.UNCLAIMED) {
            return new int[] {-1, -1};
        }
        return null;
    }

    /** 边界四边形（顶点 alpha 匹配）栅格化：子像素中心落在四边形 x/z 包围盒内即为覆盖。 */
    private static boolean[] borderMask(FarGeometry geometry, int borderAlpha) {
        boolean[] mask = new boolean[SIDE * SIDE];
        float[] pos = geometry.positions;
        int[] verts = geometry.quadVerts;
        int[] colors = geometry.colors;
        for (int q = 0; q < geometry.quadCount(); q++) {
            if (((colors[verts[q * 4]] >>> 24) & 0xFF) != borderAlpha) {
                continue;
            }
            float minX = Float.MAX_VALUE;
            float maxX = -Float.MAX_VALUE;
            float minZ = Float.MAX_VALUE;
            float maxZ = -Float.MAX_VALUE;
            for (int k = 0; k < 4; k++) {
                int v = verts[q * 4 + k];
                minX = Math.min(minX, pos[v * 3]);
                maxX = Math.max(maxX, pos[v * 3]);
                minZ = Math.min(minZ, pos[v * 3 + 2]);
                maxZ = Math.max(maxZ, pos[v * 3 + 2]);
            }
            int sx0 = Math.max(0, (int) Math.floor(minX / STEP));
            int sx1 = Math.min(SIDE, (int) Math.ceil(maxX / STEP));
            int sz0 = Math.max(0, (int) Math.floor(minZ / STEP));
            int sz1 = Math.min(SIDE, (int) Math.ceil(maxZ / STEP));
            for (int sx = sx0; sx < sx1; sx++) {
                float cx = (sx + 0.5F) * STEP;
                if (cx < minX - EPS || cx > maxX + EPS) {
                    continue;
                }
                for (int sz = sz0; sz < sz1; sz++) {
                    float cz = (sz + 0.5F) * STEP;
                    if (cz >= minZ - EPS && cz <= maxZ + EPS) {
                        mask[sz * SIDE + sx] = true;
                    }
                }
            }
        }
        return mask;
    }

    private static boolean covered(boolean[] mask, float x, float z) {
        int sx = (int) Math.floor(x / STEP);
        int sz = (int) Math.floor(z / STEP);
        if (sx < 0 || sz < 0 || sx >= SIDE || sz >= SIDE) {
            return false;
        }
        return mask[sz * SIDE + sx];
    }

    /**
     * 掩膜的连通分量数。
     *
     * <p>4 连通才是断口的真凭据：两段窄条在拐角只是<b>点接触</b>，8 连通照样算连上（修前修后都是 1），
     * 4 连通会把斜线切成几十段。</p>
     */
    private static int components(boolean[] mask, int connectivity) {
        boolean[] seen = new boolean[mask.length];
        ArrayDeque<Integer> queue = new ArrayDeque<>();
        int components = 0;
        for (int start = 0; start < mask.length; start++) {
            if (!mask[start] || seen[start]) {
                continue;
            }
            components++;
            seen[start] = true;
            queue.add(start);
            while (!queue.isEmpty()) {
                int cell = queue.poll();
                int cx = cell % SIDE;
                int cz = cell / SIDE;
                for (int dz = -1; dz <= 1; dz++) {
                    for (int dx = -1; dx <= 1; dx++) {
                        if (connectivity == 4 && Math.abs(dx) + Math.abs(dz) > 1) {
                            continue;
                        }
                        int nx = cx + dx;
                        int nz = cz + dz;
                        if (nx < 0 || nz < 0 || nx >= SIDE || nz >= SIDE) {
                            continue;
                        }
                        int next = nz * SIDE + nx;
                        if (mask[next] && !seen[next]) {
                            seen[next] = true;
                            queue.add(next);
                        }
                    }
                }
            }
        }
        return components;
    }

    // ------------------------------------------------------------------ 场景

    private static TerritoryClaim claim() {
        return TerritoryClaim.build(snapshot(), DIAGONAL, SIZE, SEA);
    }

    /** 与 {@code TerritoryClaim#buildGeometry} 同口径的角高采样。 */
    private static int cornerHeight(int cx, int cz) {
        int blockX = Math.min(cx * TerritoryClaim.CELL, SIZE - 1);
        int blockZ = Math.min(cz * TerritoryClaim.CELL, SIZE - 1);
        int y = DIAGONAL.surfaceY(blockX, blockZ);
        return y < 0 ? TerritoryClaim.FALLBACK_Y : y;
    }

    private static SimSnapshot snapshot() {
        List<SimSnapshot.PolityInfo> polities = List.of(
                new SimSnapshot.PolityInfo(1, "赤", 0xFF3366CC, 1, 1, 7));
        List<SimSnapshot.CityInfo> cities = List.of(
                new SimSnapshot.CityInfo(1, 1, "城1", 127, 0, 76, 100, 7, 60, 20, 4, 1, 400));
        return new SimSnapshot(0L, 0, SIZE, 0L,
                SimSnapshot.SELECT_NONE, 0, true, true, true, true,
                polities, cities, List.of());
    }
}
