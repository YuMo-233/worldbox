package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;

import com.yumo233.worldbox.far.FarGeometry;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.sandbox.TerrainPalette;

/**
 * 边界门禁（G105 的量纲门禁 + Item 166 第 4 条的内外双层判据）。
 *
 * <p>原 G105 只判「宽度 1.4、alpha 190、比王国色亮、不是纯白」。Item 166 要求边界在
 * <b>草地 / 沙滩 / 森林 / 雪地</b>四种底色上都看得见，单方向（只提亮）在浅底上会消失，
 * 所以改成内外两层：贴边一层压暗（{@link TerritoryClaim#borderColorOuter}）、
 * 靠内一层提亮（{@link TerritoryClaim#borderColorInner}）。判据：</p>
 *
 * <ul>
 *   <li>每层颜色都夹在 1..{@value TerritoryClaim#BORDER_CHANNEL_CEIL}，永不为纯黑 / 纯白；</li>
 *   <li>对四种地形底色，两层里至少有一层与底色的 dE76 ≥ 25、WCAG 对比度 ≥ 1.5
 *       （两层是并排画的两条带，只要有一条带在某种底色上看得见，边界就可见）；</li>
 *   <li>合成口径照实机：地形底 → 王国色 {@link TerritoryClaim#ART_ALPHA} 填充 → 边界 190 盖上去；</li>
 *   <li>近景单层用王国色压暗档（{@link TerritoryClaim#borderColorNear}），另判「压在四种地形上都看得见」
 *       且不同王国的线色两两分得开（dE76 ≥ 40）。</li>
 * </ul>
 */
class TerritoryBorderColorTest {

    // 同 TerritoryClaimTest：本类只量边界线的层数与取色，色盲辅助线型自带一种线色 / 一个层高，
    // 混进来会把「两层正好是两层」这类等式打乱。它由 ColorBlindAidTest 单独盯。
    @BeforeEach
    void aidOff() {
        ColorBlindAid.setEnabled(false);
    }

    @AfterEach
    void aidOn() {
        ColorBlindAid.setEnabled(true);
    }

    /** 报告门槛（docs/reports/item166-territory-display-style.md 定量口径）。 */
    private static final double MIN_DE76 = 25.0;
    private static final double MIN_CONTRAST = 1.5;

    /** 四种地形底色，直接取 {@link TerrainPalette} 的色号（像素地图量化用的就是这张表）。 */
    private static final int[] BASE_INDEX = {
            TerrainPalette.GRASS, TerrainPalette.SAND, TerrainPalette.FOREST, TerrainPalette.SNOW};
    private static final String[] BASE_NAMES = {"草地", "沙滩", "森林", "雪地"};

    /** 王国色：新青绿 + 现有橙红/紫 + 极端色（纯白/纯黑也不能被画成纯白/纯黑）。 */
    private static final int[] KINGDOM_COLORS = {0xFF00A693, 0xFFFF6B4A, 0xFFB06BFF, 0xFFFFFFFF, 0xFF000000};

    @Test
    void borderWidthAndAlphaMatchTheWorkOrder() {
        assertEquals(1.4F, TerritoryClaim.BORDER_WIDTH, 0.0F, "每层边界宽度 1.4 格（G105 不变）");
        assertEquals(190, TerritoryClaim.BORDER_ALPHA, "边界 alpha 190（G105 不变）");
        assertEquals(2, TerritoryClaim.BORDER_LAYERS, "默认内外两层");
    }

    @Test
    void bothLayersStayInsideTheChannels() {
        for (int kingdom : KINGDOM_COLORS) {
            for (int border : new int[] {TerritoryClaim.borderColorInner(kingdom),
                    TerritoryClaim.borderColorOuter(kingdom)}) {
                int alpha = (border >>> 24) & 0xFF;
                int red = border & 0xFF;
                int green = (border >>> 8) & 0xFF;
                int blue = (border >>> 16) & 0xFF;
                int max = Math.max(red, Math.max(green, blue));
                int min = Math.min(red, Math.min(green, blue));
                assertEquals(TerritoryClaim.BORDER_ALPHA, alpha, "alpha 固定 190：" + Integer.toHexString(border));
                assertTrue(max <= TerritoryClaim.BORDER_CHANNEL_CEIL,
                        "边界不许纯白（max 通道 " + max + "）：" + Integer.toHexString(border));
                assertTrue(min >= 1, "边界也不许有通道掉到 0（min 通道 " + min + "）");
            }
        }
    }

    @Test
    void innerLayerIsBrighterAndOuterLayerIsDarker() {
        int base = 0xFF3366CC;
        int baseRed = (base >> 16) & 0xFF;
        int innerRed = TerritoryClaim.borderColorInner(base) & 0xFF;
        int outerRed = TerritoryClaim.borderColorOuter(base) & 0xFF;
        assertTrue(innerRed > baseRed + 0x40, "内层必须明显比王国色亮：" + innerRed);
        assertTrue(outerRed < baseRed, "外层必须比王国色暗：" + outerRed);
    }

    @Test
    void oneOfTheTwoLayersIsVisibleOnEveryTerrain() {
        for (int kingdom : KINGDOM_COLORS) {
            double[][] inner = borderOverTerrain(TerritoryClaim.borderColorInner(kingdom), kingdom);
            double[][] outer = borderOverTerrain(TerritoryClaim.borderColorOuter(kingdom), kingdom);
            for (int i = 0; i < BASE_INDEX.length; i++) {
                double[] base = rgbOfPacked(TerrainPalette.color(BASE_INDEX[i]));
                double dInner = deltaE76(inner[i], base);
                double dOuter = deltaE76(outer[i], base);
                double cInner = contrast(inner[i], base);
                double cOuter = contrast(outer[i], base);
                double bestD = Math.max(dInner, dOuter);
                double bestC = Math.max(cInner, cOuter);
                String message = String.format(
                        "王国色 %s 叠%s：内层 dE76 %.1f / 对比度 %.2f，外层 dE76 %.1f / 对比度 %.2f",
                        Integer.toHexString(kingdom), BASE_NAMES[i], dInner, cInner, dOuter, cOuter);
                assertTrue(bestD >= MIN_DE76, "双层边界在" + BASE_NAMES[i] + "上色差不够（≥25）：" + message);
                assertTrue(bestC >= MIN_CONTRAST, "双层边界在" + BASE_NAMES[i] + "上对比度不够（≥1.5）：" + message);
            }
        }
    }

    @Test
    void geometryCarriesExactlyTheRequestedNumberOfLayers() {
        // 直线分割（两城半径 800，宣称区铺满全图、分界是 x≈500 的竖线）：没有台阶拐点，
        // 两层就是同一批窄条叠两层，四边形数正好两倍（Item 166 的转角角片会多出四边形，
        // 见本方法后半段的圆盘世界）。
        TerritoryClaim straight = TerritoryClaim.build(
                snapshot(city(1, 1, 200, 512, 800), city(2, 2, 800, 512, 800)),
                (x, z) -> 100, 1024, 66);
        assertEquals(0, cornerTurns(straight), "直线分割不该有台阶拐点");
        FarGeometry straightTwo = straight.buildGeometry(TerritoryClaim.Mode.OUTLINE,
                TerritoryClaim.ALPHA, 2, TerritoryClaim.BORDER_ALPHA);
        FarGeometry straightOne = straight.buildGeometry(TerritoryClaim.Mode.OUTLINE,
                TerritoryClaim.ALPHA, 1, TerritoryClaim.BORDER_ALPHA);
        assertTrue(straightOne.quadCount() > 0, "边界几何不能是空的");
        assertEquals(straightOne.quadCount() * 2, straightTwo.quadCount(),
                "直线边界：两层边界的四边形数必须正好是一层的两倍");

        // 圆盘边界（有台阶拐点）：窄条数 S 不变，角片是第 0 层 1 片 + 第 1 层 2 片 = 每拐点 3 片。
        // 一层 = S + 拐点数，两层 = 2S + 3*拐点数 = 2*一层 + 拐点数。
        TerritoryClaim claim = TerritoryClaim.build(
                snapshot(city(1, 1, 400, 512, 90), city(2, 2, 600, 512, 90)),
                (x, z) -> 100, 1024, 66);
        int turns = cornerTurns(claim);
        assertTrue(turns > 0, "圆盘边界必须有台阶拐点，不然这条判据测不到角片");
        FarGeometry two = claim.buildGeometry(TerritoryClaim.Mode.OUTLINE, TerritoryClaim.ALPHA,
                2, TerritoryClaim.BORDER_ALPHA);
        FarGeometry one = claim.buildGeometry(TerritoryClaim.Mode.OUTLINE, TerritoryClaim.ALPHA,
                1, TerritoryClaim.BORDER_ALPHA);
        assertEquals(2 * one.quadCount() + turns, two.quadCount(),
                "两层 = 2 * 一层 + 每个台阶拐点 1 片（第 1 层比第 0 层多一片）");
        assertTrue(borderColors(two).size() >= 2, "双层几何里必须同时出现内层与外层两种颜色");

        // 近景 3D 那条路径：只一层、1 格宽、顶点 alpha 拉满（浓度交给 shader 色）
        FarGeometry nearView = claim.buildGeometry(TerritoryClaim.Mode.OUTLINE, TerritoryClaim.ALPHA,
                1, 255, 1.0F);
        assertEquals(one.quadCount(), nearView.quadCount(), "近景只画一层");
        assertEquals(255, (nearView.colors[nearView.quadVerts[0]] >>> 24) & 0xFF,
                "近景边界顶点 alpha 必须拉满 255（实际浓度由 setShaderColor 给）");
    }

    @Test
    void singleLayerBorderKeepsTheKingdomColorForTheNearView() {
        // Item 166 回修：近景 3D 只画一层，原来取提亮档 → 所有国家的线都是浅白，分不出归属。
        // 现在单层必须用「王国色压暗」档；双层仍保持「外层压暗 + 内层提亮」不变。
        TerritoryClaim claim = TerritoryClaim.build(
                snapshot(city(1, 1, 400, 512, 90), city(2, 2, 600, 512, 90)),
                (x, z) -> 100, 1024, 66);
        int[] kingdoms = {0xFF3366CC, 0xFFCC6633};
        Set<Integer> nearExpected = new HashSet<>();
        for (int kingdom : kingdoms) {
            int near = TerritoryClaim.borderColorNear(kingdom);
            assertEquals(255, (near >>> 24) & 0xFF, "近景色自身 alpha 固定 255");
            assertTrue((near & 0x00FFFFFF) != (TerritoryClaim.borderColorInner(kingdom) & 0x00FFFFFF),
                    "近景色不许再是提亮档：" + Integer.toHexString(near));
            nearExpected.add((near & 0x00FFFFFF) | (255 << 24));
        }
        FarGeometry nearView = claim.buildGeometry(TerritoryClaim.Mode.OUTLINE, TerritoryClaim.ALPHA,
                1, 255, 1.0F);
        Set<Integer> used = new HashSet<>();
        for (int i = 0; i < nearView.colors.length; i++) {
            int color = nearView.colors[i];
            assertTrue(nearExpected.contains(color),
                    "近景单层边界必须取王国色压暗档（顶点 " + i + " = " + Integer.toHexString(color) + "）");
            used.add(color);
        }
        assertEquals(2, used.size(), "两国各自压暗后的线色都要出现：" + used);

        // 双层不受影响：外层压暗 + 内层提亮。
        Set<Integer> layers = borderColors(claim.buildGeometry(TerritoryClaim.Mode.OUTLINE,
                TerritoryClaim.ALPHA, 2, TerritoryClaim.BORDER_ALPHA));
        for (int kingdom : kingdoms) {
            assertTrue(layers.contains(TerritoryClaim.borderColorInner(kingdom)), "双层必须有提亮档：" + layers);
            assertTrue(layers.contains(TerritoryClaim.borderColorOuter(kingdom)), "双层必须有压暗档：" + layers);
        }
    }

    @Test
    void nearViewLineIsVisibleAndStillTellsKingdomsApart() {
        // 实机近景没有填充，屏幕像素 = shader alpha 0.62 × 线色 + 0.38 × 地形。
        // 判据：每种王国色在四种地形上都要跟底色拉开（dE76≥20、对比度≥1.15），
        // 且任意两个王国的线色两两 dE76≥40——这就是「分得清是谁的」。
        int[] kingdoms = {0xFFFF6B4A, 0xFF00A693, 0xFFB06BFF};
        double[][] composite = new double[kingdoms.length * BASE_INDEX.length][];
        for (int k = 0; k < kingdoms.length; k++) {
            double[] line = rgbOfPacked(TerritoryClaim.borderColorNear(kingdoms[k]));
            for (int i = 0; i < BASE_INDEX.length; i++) {
                double[] terrain = rgbOfPacked(TerrainPalette.color(BASE_INDEX[i]));
                double[] pixel = blend(line, 0.62, terrain);
                composite[k * BASE_INDEX.length + i] = pixel;
                double d = deltaE76(pixel, terrain);
                double c = contrast(pixel, terrain);
                String message = String.format("王国色 %s 在%s上：线色 dE76 %.1f / 对比度 %.2f",
                        Integer.toHexString(kingdoms[k]), BASE_NAMES[i], d, c);
                assertTrue(d >= 20.0, "近景线在" + BASE_NAMES[i] + "上跟底色差不够（≥20）：" + message);
                assertTrue(c >= 1.15, "近景线在" + BASE_NAMES[i] + "上对比度不够（≥1.15）：" + message);
            }
        }
        for (int a = 0; a < kingdoms.length; a++) {
            for (int b = a + 1; b < kingdoms.length; b++) {
                for (int i = 0; i < BASE_INDEX.length; i++) {
                    double d = deltaE76(composite[a * BASE_INDEX.length + i],
                            composite[b * BASE_INDEX.length + i]);
                    assertTrue(d >= 40.0, String.format("两国线色在%s上分不开：%s vs %s dE76 %.1f",
                            BASE_NAMES[i], Integer.toHexString(kingdoms[a]),
                            Integer.toHexString(kingdoms[b]), d));
                }
            }
        }
    }

    /** {@code 三格同主、一格异己} 的台阶拐点数（和 TerritoryClaim#emitCornerPatches 同一口径）。 */
    private static int cornerTurns(TerritoryClaim claim) {
        int turns = 0;
        for (int vz = 0; vz <= claim.gridHeight(); vz++) {
            for (int vx = 0; vx <= claim.gridWidth(); vx++) {
                int nw = claim.ownerAt(vx - 1, vz - 1);
                int ne = claim.ownerAt(vx, vz - 1);
                int sw = claim.ownerAt(vx - 1, vz);
                int se = claim.ownerAt(vx, vz);
                if ((ne == nw && se == nw && sw != nw && nw != TerritoryClaim.UNCLAIMED)
                        || (nw == ne && nw == sw && se != nw && nw != TerritoryClaim.UNCLAIMED)
                        || (nw == sw && nw == se && ne != nw && nw != TerritoryClaim.UNCLAIMED)
                        || (ne == sw && ne == se && nw != ne && ne != TerritoryClaim.UNCLAIMED)) {
                    turns++;
                }
            }
        }
        return turns;
    }

    // ------------------------------------------------------------------ 颜色工具

    /** 实机合成（按底色下标返回）：地形底 → 王国色 {@link TerritoryClaim#ART_ALPHA} 填充 → 边界 190。 */
    private static double[][] borderOverTerrain(int borderPacked, int kingdomArgb) {
        double[] kingdom = rgbOfArgb(kingdomArgb);
        double[] border = rgbOfPacked(borderPacked);
        double[][] out = new double[BASE_INDEX.length][];
        for (int i = 0; i < BASE_INDEX.length; i++) {
            double[] terrain = rgbOfPacked(TerrainPalette.color(BASE_INDEX[i]));
            double[] filled = blend(kingdom, TerritoryClaim.ART_ALPHA / 255.0, terrain);
            out[i] = blend(border, TerritoryClaim.BORDER_ALPHA / 255.0, filled);
        }
        return out;
    }

    /** {@code 0xAARRGGBB} → RGB。 */
    private static double[] rgbOfArgb(int argb) {
        return new double[] {argb >> 16 & 0xFF, argb >> 8 & 0xFF, argb & 0xFF};
    }

    /** {@code 0xAABBGGRR}（顶点色字节序）→ RGB。 */
    private static double[] rgbOfPacked(int packed) {
        return new double[] {packed & 0xFF, packed >>> 8 & 0xFF, packed >>> 16 & 0xFF};
    }

    private static double[] blend(double[] top, double alpha, double[] bottom) {
        return new double[] {
                top[0] * alpha + bottom[0] * (1 - alpha),
                top[1] * alpha + bottom[1] * (1 - alpha),
                top[2] * alpha + bottom[2] * (1 - alpha)};
    }

    private static double contrast(double[] a, double[] b) {
        double la = luminance(a);
        double lb = luminance(b);
        double hi = Math.max(la, lb);
        double lo = Math.min(la, lb);
        return (hi + 0.05) / (lo + 0.05);
    }

    private static double luminance(double[] rgb) {
        return 0.2126 * srgbToLinear(rgb[0]) + 0.7152 * srgbToLinear(rgb[1])
                + 0.0722 * srgbToLinear(rgb[2]);
    }

    private static double srgbToLinear(double channel) {
        double c = channel / 255.0;
        return c <= 0.04045 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4);
    }

    /** CIE76 色差（sRGB → Lab，D65）。 */
    private static double deltaE76(double[] a, double[] b) {
        double[] labA = lab(a);
        double[] labB = lab(b);
        double dl = labA[0] - labB[0];
        double da = labA[1] - labB[1];
        double db = labA[2] - labB[2];
        return Math.sqrt(dl * dl + da * da + db * db);
    }

    private static double[] lab(double[] rgb) {
        double r = srgbToLinear(rgb[0]);
        double g = srgbToLinear(rgb[1]);
        double b = srgbToLinear(rgb[2]);
        double x = r * 0.4124 + g * 0.3576 + b * 0.1805;
        double y = r * 0.2126 + g * 0.7152 + b * 0.0722;
        double z = r * 0.0193 + g * 0.1192 + b * 0.9505;
        double fx = labF(x / 0.95047);
        double fy = labF(y / 1.0);
        double fz = labF(z / 1.08883);
        return new double[] {116.0 * fy - 16.0, 500.0 * (fx - fy), 200.0 * (fy - fz)};
    }

    private static double labF(double t) {
        return t > 0.008856 ? Math.cbrt(t) : 7.787 * t + 16.0 / 116.0;
    }

    /** 几何里出现过的边界颜色（只看 alpha == BORDER_ALPHA 的四边形首顶点）。 */
    private static Set<Integer> borderColors(FarGeometry geometry) {
        Set<Integer> colors = new HashSet<>();
        for (int q = 0; q < geometry.quadCount(); q++) {
            int vertex = geometry.quadVerts[q * 4];
            int color = geometry.colors[vertex];
            if (((color >>> 24) & 0xFF) == TerritoryClaim.BORDER_ALPHA) {
                colors.add(color);
            }
        }
        return colors;
    }

    private static SimSnapshot snapshot(SimSnapshot.CityInfo... cities) {
        List<SimSnapshot.PolityInfo> polities = List.of(
                new SimSnapshot.PolityInfo(1, "赤", 0xFF3366CC, 1, 1, 7),
                new SimSnapshot.PolityInfo(2, "青", 0xFFCC6633, 2, 1, 7));
        return new SimSnapshot(0L, 0, 1024, 0L,
                SimSnapshot.SELECT_NONE, 0, true, true, true, true,
                polities, List.of(cities), List.of());
    }

    private static SimSnapshot.CityInfo city(int id, int polityId, int x, int z, int radius) {
        return new SimSnapshot.CityInfo(id, polityId, "城" + id, x, z, 76, 100, 7, 60, 20, 4, 1, radius);
    }
}
