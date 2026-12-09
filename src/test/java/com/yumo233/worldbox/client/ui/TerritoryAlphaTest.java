package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.far.FarGeometry;
import com.yumo233.worldbox.net.SimSnapshot;

/**
 * 俯瞰段王国色浓度门禁（G115）：艺术路径用加浓的 {@link TerritoryClaim#ART_ALPHA}（0.55），
 * 近景老路径仍用 {@link TerritoryClaim#ALPHA}（0.30），几何结构一格一格不变。
 *
 * <p>浓度判据走 shader 的真实合成式（{@code sandbox_post.fsh} 末尾）：
 * {@code out = kingdom * a + quantizedBase * (1 - a)}，所以色差可以离线精确算，
 * 真机截图只用来核对基色与王国色的实际取值。</p>
 */
class TerritoryAlphaTest {

    private static final int SIZE = 1024;
    private static final int SEA = 66;
    private static final TerritoryClaim.Height FLAT = (x, z) -> 100;

    /** 量化后的基色（取调色板真值：草 / 深林）。 */
    private static final int[][] BASES = {{109, 153, 48}, {0, 106, 0}};
    /** 两个王国的颜色（{@code 0xFF3366CC} 蓝、{@code 0xFFCC6633} 橙红）。 */
    private static final int[] KINGDOM_COLORS = {0xFF3366CC, 0xFFCC6633};

    @Test
    void artAlphaIsHeavierWhileNearAlphaStaysPut() {
        assertEquals(77, TerritoryClaim.ALPHA, "近景老路径 alpha 必须还是 0.30，别跟着加浓");
        assertEquals(140, TerritoryClaim.ART_ALPHA, "艺术路径 alpha 定在 140（0.55）");
        assertTrue(TerritoryClaim.ART_ALPHA > TerritoryClaim.ALPHA, "俯瞰必须比近景浓");
    }

    @Test
    void artGeometryFillsWithArtAlphaAndNearGeometryKeepsAlpha() {
        TerritoryClaim claim = TerritoryClaim.build(
                snapshot(city(1, 1, 400, 512, 130),
                        city(2, 2, 600, 512, 130)),
                FLAT, SIZE, SEA);
        assertTrue(claim.claimedCells() > 0, "得有疆域才能比几何");

        FarGeometry art = claim.artGeometry();
        FarGeometry near = claim.geometry();

        assertEquals(near.quadCount(), art.quadCount(), "加浓只改颜色，四边形数必须一样");
        // 同色行合并后填充四边形不再等于采样格数（Item 166 第 6 条），只要求两种 alpha 各自对得上、
        // 且填充面数远少于采样格数。
        int artFill = countFillQuads(art, TerritoryClaim.ART_ALPHA);
        assertEquals(artFill, countFillQuads(near, TerritoryClaim.ALPHA),
                "两份几何的填充面数量必须一致（只有颜色不同）");
        assertTrue(artFill > 0, "要有填充面");
        assertTrue(artFill <= claim.claimedCells(), "填充面不许超过采样格数（合批只会更少）");
        assertEquals(0, countFillQuads(art, 0) + countFillQuads(art, 255),
                "不许出现 alpha 0 或 255 的填充面（那样要被 shader 的 art.a<0.5 丢掉或者糊成实心）");
        assertEquals(TerritoryClaim.BORDER_ALPHA, countBorderAlpha(art), "边界条 alpha 仍是 190");
    }

    @Test
    void heavierFillSeparatesKingdomsAndKeepsShading() {
        for (int[] base : BASES) {
            double[] art0 = composite(KINGDOM_COLORS[0], base, TerritoryClaim.ART_ALPHA);
            double[] art1 = composite(KINGDOM_COLORS[1], base, TerritoryClaim.ART_ALPHA);
            double near0 = distance(composite(KINGDOM_COLORS[0], base, TerritoryClaim.ALPHA), base);

            assertTrue(distance(art0, base) >= 40,
                    "王国 0 叠加后与基色色差必须 ≥ 40，实测 " + round(distance(art0, base)));
            assertTrue(distance(art1, base) >= 40,
                    "王国 1 叠加后与基色色差必须 ≥ 40，实测 " + round(distance(art1, base)));
            assertTrue(distance(art0, art1) >= 25,
                    "相邻两国在 fill 图里必须能靠颜色分开，实测 " + round(distance(art0, art1)));
            assertTrue(distance(art0, base) > near0,
                    "俯瞰必须比近景显色多（近景保持淡度）");

            for (double[] rgb : new double[][] {art0, art1}) {
                double max = Math.max(rgb[0], Math.max(rgb[1], rgb[2]));
                double min = Math.min(rgb[0], Math.min(rgb[1], rgb[2]));
                assertTrue(max < 255.0, "不许被提成纯白，实测 max = " + round(max));
                assertTrue(max - min >= 40,
                        "不许糊成纯灰（还要看得出是哪个王国），实测饱和度 " + round(max - min));
            }
        }
    }

    // ------------------------------------------------------------------ 工具

    /** shader 的合成式：{@code out = kingdom * a + base * (1 - a)}。 */
    private static double[] composite(int kingdomArgb, int[] base, int alpha) {
        double a = alpha / 255.0;
        return new double[] {
                (((kingdomArgb >> 16) & 0xFF) * a + base[0] * (1 - a)),
                (((kingdomArgb >> 8) & 0xFF) * a + base[1] * (1 - a)),
                ((kingdomArgb & 0xFF) * a + base[2] * (1 - a))};
    }

    private static double distance(double[] a, int[] b) {
        return distance(a, new double[] {b[0], b[1], b[2]});
    }

    private static double distance(double[] a, double[] b) {
        double dr = a[0] - b[0];
        double dg = a[1] - b[1];
        double db = a[2] - b[2];
        return Math.sqrt(dr * dr + dg * dg + db * db);
    }

    private static String round(double v) {
        return String.format("%.1f", v);
    }

    private static int countFillQuads(FarGeometry geometry, int alpha) {
        int fill = 0;
        for (int q = 0; q < geometry.quadCount(); q++) {
            int vertex = geometry.quadVerts[q * 4];
            if (((geometry.colors[vertex] >>> 24) & 0xFF) == alpha) {
                fill++;
            }
        }
        return fill;
    }

    private static int countBorderAlpha(FarGeometry geometry) {
        for (int q = 0; q < geometry.quadCount(); q++) {
            int vertex = geometry.quadVerts[q * 4];
            int alpha = (geometry.colors[vertex] >>> 24) & 0xFF;
            if (alpha == TerritoryClaim.BORDER_ALPHA) {
                return alpha;
            }
        }
        return -1;
    }

    private static SimSnapshot snapshot(SimSnapshot.CityInfo... cities) {
        List<SimSnapshot.PolityInfo> polities = List.of(
                new SimSnapshot.PolityInfo(1, "赤", 0xFF3366CC, 1, 1, 7),
                new SimSnapshot.PolityInfo(2, "青", 0xFFCC6633, 2, 1, 7));
        List<SimSnapshot.ArmyInfo> armies = List.of();
        return new SimSnapshot(0L, 0, SIZE, 0L,
                SimSnapshot.SELECT_NONE, 0, true, true, true, true,
                polities, List.of(cities), armies);
    }

    private static SimSnapshot.CityInfo city(int id, int polityId, int x, int z, int radius) {
        return new SimSnapshot.CityInfo(id, polityId, "城" + id, x, z, 76, 100, 7, 60, 20, 4, 1, radius);
    }
}
