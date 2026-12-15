package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.far.FarGeometry;

/**
 * Item 294：正交段贴地光圈。
 *
 * <p>正俯视下竖直光束退化成一条看不见的细线，所以正交段改画贴在城地面上的环带光圈；
 * 俯仰渐变（BLEND）期间光束按 {@code 1 - 正交权重} 变淡、光圈按正交权重变亮，
 * 两边都是线性系数，不做 hard off。</p>
 */
class TerritoryBeamGlowTest {

    private static final int POLITY = 0xFF3366CC;
    private static final double RADIUS = 24.0;
    /** 一像素几格：城墙半径 = screenWidthPx × 这个数 ÷ 2，所以 24 px 对应 24 格半径。 */
    private static final double PER_PIXEL = 1.0;
    private static final double GROUND_Y = 66.0;

    private static TerritoryBeam.CityBeam city(double screenWidthPx) {
        return new TerritoryBeam.CityBeam(1, 100.0, -40.0, GROUND_Y, screenWidthPx, PER_PIXEL, POLITY);
    }

    private static int alphaOf(FarGeometry geometry) {
        if (geometry.quadCount() == 0) {
            return -1;
        }
        return (geometry.colors[geometry.quadVerts[0]] >>> 24) & 0xFF;
    }

    @Test
    void orthographicSegmentDrawsAGroundGlowInsteadOfNothing() {
        FarGeometry geometry = TerritoryBeam.buildGroundGlow(List.of(city(2.0 * RADIUS)), 1.0F);
        assertTrue(geometry.quadCount() > 0, "正交段不再整层不画：贴地光圈要有几何");
        assertEquals(TerritoryBeam.GLOW_SEGMENTS * TerritoryBeam.GLOW_BANDS.length, geometry.quadCount(),
                "一座城 = 段数 × 环带数");
        float expectedY = (float) (GROUND_Y + TerritoryClaim.LIFT + TerritoryBeam.GLOW_LIFT);
        for (int v = 0; v < geometry.quadCount() * 4; v++) {
            assertEquals(expectedY, geometry.positions[v * 3 + 1], 1.0E-4, "光圈贴着城地面，所有顶点共面");
        }
    }

    @Test
    void glowStaysWithinTheCityRadius() {
        FarGeometry geometry = TerritoryBeam.buildGroundGlow(List.of(city(2.0 * RADIUS)), 1.0F);
        double maxRadius = 0.0;
        for (int v = 0; v < geometry.quadCount() * 4; v++) {
            double dx = geometry.positions[v * 3] - 100.0;
            double dz = geometry.positions[v * 3 + 2] + 40.0;
            maxRadius = Math.max(maxRadius, Math.hypot(dx, dz));
        }
        assertEquals(RADIUS * TerritoryBeam.GLOW_BANDS[TerritoryBeam.GLOW_BANDS.length - 1][1],
                maxRadius, 0.05, "最外圈半径 = 城墙半径 × 最外环带比例");
        assertTrue(maxRadius > RADIUS, "光圈要铺到城墙外面一点，俯瞰才看得见一圈亮边，实际 " + maxRadius);
    }

    @Test
    void glowBandsFadeOutwards() {
        FarGeometry geometry = TerritoryBeam.buildGroundGlow(List.of(city(2.0 * RADIUS)), 1.0F);
        int quadsPerBand = TerritoryBeam.GLOW_SEGMENTS;
        int previous = Integer.MAX_VALUE;
        for (int band = 0; band < TerritoryBeam.GLOW_BANDS.length; band++) {
            // quadVerts 是「每顶点一条」的，一个四边形占 4 条，所以第 band 段的首顶点在 band × 段数 × 4。
            int alpha = (geometry.colors[band * quadsPerBand * 4] >>> 24) & 0xFF;
            assertTrue(alpha > 0, "每一段环带都要看得见，第 " + band + " 段 alpha=" + alpha);
            assertTrue(alpha < previous, "由内向外逐段掉 alpha（软光晕，不是硬边）：第 " + band + " 段 " + alpha);
            previous = alpha;
        }
    }

    @Test
    void blendWeightFadesBeamAndGlowLinearly() {
        List<TerritoryBeam.CityBeam> cities = List.of(city(20.0));
        int full = alphaOf(TerritoryBeam.build(cities, false, 1.0, 0.0, 1.0F));
        int half = alphaOf(TerritoryBeam.build(cities, false, 1.0, 0.0, 0.5F));
        assertTrue(full > 0, "透视段的光束照旧看得见");
        assertEquals(Math.round(full * 0.5F), half, 1, "光束 alpha 按正交权重线性衰减（BLEND 段渐隐）");
        assertEquals(0, TerritoryBeam.build(cities, false, 1.0, 0.0, 0.0F).quadCount(),
                "权重到 0 才不画，没有提前 hard off");

        int glowFull = alphaOf(TerritoryBeam.buildGroundGlow(cities, 1.0F));
        int glowHalf = alphaOf(TerritoryBeam.buildGroundGlow(cities, 0.5F));
        assertTrue(glowFull > 0, "正交段光圈必须看得见");
        assertEquals(Math.round(glowFull * 0.5F), glowHalf, 1, "光圈 alpha 按正交权重线性淡入");
        assertEquals(0, TerritoryBeam.buildGroundGlow(cities, 0.0F).quadCount(), "正交权重 0 时不画光圈");
    }

    @Test
    void fullyFadedCityHasNoGlow() {
        assertEquals(0, TerritoryBeam.buildGroundGlow(
                List.of(city(2.0 * TerritoryBeam.FADE_OUT_SCREEN_WIDTH)), 1.0F).quadCount(),
                "城里已经看得清房子（屏幕宽度 ≥ 96 px）就不需要光圈");
    }
}