package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.far.FarGeometry;
import com.yumo233.worldbox.net.SimSnapshot;

/**
 * 城市竖直光束的纯 Java 测试（G102 / G103 / G104 / G108）。
 *
 * <p>光束的全部判据都是「屏幕投影宽度」的纯函数，所以不需要起 Minecraft：直接给三座城喂
 * 小于 / 等于 / 大于 96 px 的屏幕宽度，看几何里剩下几条四边形、alpha 是多少。</p>
 */
class TerritoryBeamTest {

    private static final int RED_POLITY = 0xFF3366CC;

    // ------------------------------------------------------------------ G102

    @Test
    void onlyTheSmallCityEmitsABeam() {
        // 三座城：一座投影 40 px（远景，要光柱）、一座正好 96 px（临界，淡出到 0）、一座 200 px（近景，真房子够了）
        List<TerritoryBeam.CityBeam> cities = List.of(
                beam(1, 40.0),
                beam(2, TerritoryBeam.FADE_OUT_SCREEN_WIDTH),
                beam(3, 200.0));

        FarGeometry geometry = TerritoryBeam.build(cities, false);

        assertEquals(1, geometry.quadCount(), "只有投影 < 96 px 的那一座产生光束四边形");
        int firstVertex = geometry.quadVerts[0];
        int alpha = (geometry.colors[firstVertex] >>> 24) & 0xFF;
        assertTrue(alpha > 0, "40 px 那座的光束必须看得见，实际 alpha=" + alpha);
        assertTrue(alpha <= Math.round(255 * TerritoryBeam.MAX_ALPHA),
                "alpha 不许超过最亮值，实际 " + alpha);
    }

    @Test
    void exactlyNinetySixPixelsIsFullyFadedOut() {
        assertEquals(0, TerritoryBeam.fadeAlpha(TerritoryBeam.FADE_OUT_SCREEN_WIDTH),
                "96 px 是淡出终点，alpha 必须是 0");
        FarGeometry geometry = TerritoryBeam.build(List.of(beam(7, TerritoryBeam.FADE_OUT_SCREEN_WIDTH)), false);
        assertEquals(0, geometry.quadCount(), "淡出到 0 的城不占顶点");
    }

    @Test
    void allCitiesTooBigMeansNoQuads() {
        List<TerritoryBeam.CityBeam> cities = List.of(
                beam(1, 96.0), beam(2, 120.0), beam(3, 300.0));
        assertEquals(0, TerritoryBeam.build(cities, false).quadCount(),
                "三座都 ≥ 96 px 时四边形数为 0");
    }

    @Test
    void fadeIsLinearNotAHardCut() {
        int atZero = TerritoryBeam.fadeAlpha(0.0);
        int atHalf = TerritoryBeam.fadeAlpha(TerritoryBeam.FADE_OUT_SCREEN_WIDTH * 0.5);
        int atNinety = TerritoryBeam.fadeAlpha(90.0);
        assertEquals(Math.round(255 * TerritoryBeam.MAX_ALPHA), atZero, "屏幕宽度 0 → 最亮");
        assertEquals(Math.round(atZero * 0.5), atHalf, 1, "48 px 大约是一半亮度（线性）");
        assertTrue(atNinety > 0 && atNinety < atHalf, "90 px 还有一点点，但比一半更淡：" + atNinety);
    }

    @Test
    void oneQuadPerCityAndEachBeamIsSixtyFourBlocksTall() {
        FarGeometry geometry = TerritoryBeam.build(List.of(beam(1, 10.0), beam(2, 20.0)), false);
        assertEquals(2, geometry.quadCount(), "每座城一条四边形");
        assertEquals(8, geometry.vertexCount(), "四条边 = 4 个顶点");

        for (int q = 0; q < geometry.quadCount(); q++) {
            int base = geometry.quadVerts[q * 4];
            double minY = Double.MAX_VALUE;
            double maxY = -Double.MAX_VALUE;
            for (int v = 0; v < 4; v++) {
                double y = geometry.positions[(base + v) * 3 + 1];
                minY = Math.min(minY, y);
                maxY = Math.max(maxY, y);
            }
            assertEquals(TerritoryBeam.BEAM_HEIGHT_BLOCKS, maxY - minY, 1.0E-3,
                    "光束高度必须是常量 " + TerritoryBeam.BEAM_HEIGHT_BLOCKS + " 格");
        }
    }

    // ------------------------------------------------------------------ G103

    @Test
    void beamHeightAndWidthAreNamedConstants() {
        assertEquals(64, TerritoryBeam.BEAM_HEIGHT_BLOCKS, "光束高度写死常量 64");
        assertEquals(0.5F, TerritoryBeam.WIDTH_SCREEN_RATIO, 0.0F, "宽度比例是具名常量");
        assertEquals(2, TerritoryBeam.MIN_WIDTH_PX, "最细 2 px 是具名常量");
    }

    @Test
    void widthIsHalfTheCityScreenWidthWithAFloorOfTwo() {
        for (double screenWidth : new double[]{0.0, 1.0, 3.0, 47.0, 96.0, 300.0}) {
            int expected = Math.max(2, (int) Math.round(screenWidth * 0.5));
            assertEquals(expected, TerritoryBeam.widthPixels(screenWidth),
                    "屏幕宽度 " + screenWidth + " px 的光束宽度");
        }
        assertEquals(2, TerritoryBeam.widthPixels(0.0), "再小也得有 2 px");
        assertEquals(48, TerritoryBeam.widthPixels(96.0), "96 px 的城 → 48 px 宽");
    }

    @Test
    void beamColorIsTheKingdomColorBrightenedNotWhite() {
        int color = TerritoryBeam.beamColor(RED_POLITY);
        int red = (color >> 16) & 0xFF;
        int green = (color >> 8) & 0xFF;
        int blue = color & 0xFF;
        // 0xFF3366CC 混白 0.40：红 0x33→0x7C、绿 0x66→0x91、蓝 0xCC→0xDD
        assertTrue(red > 0x33 && red < 0xFF, "红光束要比王国色亮，但不是纯白：" + red);
        assertTrue(green > 0x66 && green < 0xFF, "绿：" + green);
        assertTrue(blue > 0xCC && blue < 0xFF, "蓝：" + blue);
        assertEquals(0xFF, (color >>> 24) & 0xFF, "光束色本身不透明，alpha 由淡入单独给");
    }

    // ------------------------------------------------------------------ G104

    @Test
    void orthographicCameraDrawsNoBeamButTerritoryFillStillDraws() {
        List<TerritoryBeam.CityBeam> cities = List.of(beam(1, 10.0), beam(2, 20.0));
        assertEquals(0, TerritoryBeam.build(cities, true).quadCount(),
                "正俯视（正交相机）下光束整体不画");

        // 同一帧里领土填充照画：这里拿真正的 TerritoryClaim 出几何来对
        TerritoryClaim claim = TerritoryClaim.build(snapshot(), (x, z) -> 100, 1024, 66);
        FarGeometry fill = claim.geometry();
        assertTrue(claim.claimedCells() > 0, "正交视角必须有宣称格");
        assertTrue(countFillQuads(fill) > 0, "正交视角下填充四边形照画，实际 " + fill.quadCount());
    }

    // ------------------------------------------------------------------ G108

    @Test
    void moreThanSixtyFourCitiesTurnsBeamsOffEntirely() {
        assertFalse(TerritoryBeam.disabledByCityCount(64), "64 座（含）还画");
        assertTrue(TerritoryBeam.disabledByCityCount(65), "65 座就整体关掉");

        List<TerritoryBeam.CityBeam> many = new java.util.ArrayList<>();
        for (int i = 0; i < 65; i++) {
            many.add(beam(i, 5.0));
        }
        assertEquals(0, TerritoryBeam.build(many, false).quadCount(),
                "65 座城时一条光束都不许产生（防 OOM）");
    }

    // ------------------------------------------------------------------ 投影换算

    @Test
    void cityBeamMeasuresScreenWidthFromProjection() {
        // 相机在原点朝 +Z 看，fov 70°，屏 800×600：depth=100 处每像素 ≈ 0.238 格
        ScreenProjector.Camera camera = new ScreenProjector.Camera(
                0, 0, 0, 0, 0, 1, 0, 1, 0, 70.0, 800, 600, -1.0);
        double perPixel = TerritoryBeam.worldPerScreenPixel(camera, 100.0);
        double expected = 2.0 * 100.0 * Math.tan(Math.toRadians(35.0)) / 600.0;
        assertEquals(expected, perPixel, 1.0E-9, "透视：每像素 = 2·depth·tan(fovY/2)/屏幕高");

        TerritoryBeam.CityBeam beam = TerritoryBeam.cityBeam(camera, 5, 0, 100, 100.0, 30.0, RED_POLITY);
        assertNotNull(beam);
        assertEquals(2.0 * 30.0 / perPixel, beam.screenWidthPx(), 1.0E-6,
                "屏幕宽度 = 直径 ÷ 每像素格数");
    }

    @Test
    void cameraBehindCityGivesNoBeam() {
        // 朝 -Z 看，城在 +Z：在相机背后
        ScreenProjector.Camera camera = new ScreenProjector.Camera(
                0, 0, 0, 0, 0, -1, 0, 1, 0, 70.0, 800, 600, -1.0);
        assertNull(TerritoryBeam.cityBeam(camera, 1, 0, 100, 100.0, 30.0, RED_POLITY));
    }

    @Test
    void orthographicCameraUsesHalfHeightPerPixel() {
        ScreenProjector.Camera camera = new ScreenProjector.Camera(
                0, 200, 0, 0, 0, 0, 0, 0, 1, 70.0, 800, 600, 256.0);
        assertTrue(camera.orthographic(), "^正交相机：orthoHalfHeight > 0");
        assertEquals(2.0 * 256.0 / 600.0, TerritoryBeam.worldPerScreenPixel(camera, 100.0), 1.0E-9);
    }

    // ------------------------------------------------------------------ 工具

    private static TerritoryBeam.CityBeam beam(int cityId, double screenWidthPx) {
        // 每像素 1 格：屏幕宽 40 px → 世界宽 40 格，读数最直观
        return new TerritoryBeam.CityBeam(cityId, 100 + cityId * 10, 100, 100.0, screenWidthPx, 1.0, RED_POLITY);
    }

    /** 两座四级城（半径 130），平地，够画一堆填充格。 */
    private static SimSnapshot snapshot() {
        List<SimSnapshot.PolityInfo> polities = List.of(
                new SimSnapshot.PolityInfo(1, "赤", RED_POLITY, 1, 1, 7),
                new SimSnapshot.PolityInfo(2, "青", 0xFFCC6633, 2, 1, 7));
        List<SimSnapshot.CityInfo> cities = List.of(
                new SimSnapshot.CityInfo(1, 1, "甲", 400, 512, 76, 100, 7, 60, 20, 4, 1, 130),
                new SimSnapshot.CityInfo(2, 2, "乙", 600, 512, 76, 100, 7, 60, 20, 4, 1, 130));
        return new SimSnapshot(0L, 0, 1024, 0L,
                SimSnapshot.SELECT_NONE, 0, true, true, true, true,
                polities, cities, List.of());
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
}
