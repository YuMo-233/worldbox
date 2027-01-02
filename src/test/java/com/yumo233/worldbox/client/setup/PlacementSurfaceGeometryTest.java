package com.yumo233.worldbox.client.setup;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import com.yumo233.worldbox.net.SetupGridPayload;
import com.yumo233.worldbox.sandbox.SandboxHeightmap;
import com.yumo233.worldbox.sandbox.SetupSites.Reason;
import com.yumo233.worldbox.sim.SimRules;
import org.junit.jupiter.api.Test;

class PlacementSurfaceGeometryTest {
    @Test
    void previewTracksCapitalTier() {
        // 预览跟随 CityPlots.BUILD_RADIUS：默认人口 20 → 一档 32；80 → 二档 48；250 → 三档 88。
        assertEquals(32, PlacementSurfaceGeometry.radius(List.of()));
        assertEquals(48, PlacementSurfaceGeometry.radius(List.of("startPopulation|80")));
        assertEquals(88, PlacementSurfaceGeometry.radius(List.of("startPopulation|250")));
    }

    @Test
    void noHoverDoesNotEvenSampleTerrain() {
        assertTrue(quads(flat(8), (x, z) -> { throw new AssertionError(); }, null).isEmpty());
    }

    @Test
    void aHeightStepBuildsHorizontalTopsAndClipsAtTheBoardEdge() {
        var quads = quads(flat(8), (x, z) -> x < 4 ? 67 : 69, new PlacementSurfaceGeometry.Preview(1, 1, 3));
        assertEquals(25, area(quads));
        for (var q : quads) {
            assertTrue(q.x0 >= 0 && q.z0 >= 0 && q.x1 <= 5 && q.z1 <= 5);
            assertTrue(q.x1 <= 4 && q.y == 67 || q.x0 >= 4 && q.y == 69);
        }
    }

    private static int area(List<Quad> quads) {
        return quads.stream().mapToInt(q -> (q.x1 - q.x0) * (q.z1 - q.z0)).sum();
    }

    @Test
    void combinesServerGridWithExactWaterSlopeAndCityDistance() {
        int size = 16;
        short[] ground = new short[size * size];
        Arrays.fill(ground, (short) 66);
        ground[3 * size + 3] = 62;
        ground[3 * size + 6] = (short) (66 + SimRules.MAX_SLOPE_STEP);
        var sites = new PlacementSurfaceGeometry.Sites(grid(size, 3, 0, 0, 0, Reason.TOO_NEAR.ordinal()),
                new SandboxHeightmap(size, 63, ground, new byte[ground.length]), new int[]{12, 4});

        assertEquals(Reason.WATER, sites.reasonAt(3, 3));
        assertEquals(Reason.TOO_STEEP, sites.reasonAt(5, 3));
        assertEquals(Reason.TOO_NEAR, sites.reasonAt(10, 4));
        assertEquals(Reason.OK, sites.reasonAt(9, 4));
        assertEquals(Reason.TOO_NEAR, sites.reasonAt(9, 9));
        assertEquals(Reason.OUT_OF_BOUNDS, sites.reasonAt(16, 2));
    }

    @Test
    void wholeFootprintUsesTheSelectedAnchorVerdict() {
        var flat = flat(8);
        var sites = new PlacementSurfaceGeometry.Sites(flat.grid(), flat.map(), new int[]{3, 3});
        var valid = quads(sites, flat.map()::surfaceY, new PlacementSurfaceGeometry.Preview(2, 2, 2));
        assertTrue(valid.contains(new Quad(2, 2, 3, 3, 67, PlacementSurfaceGeometry.ANCHOR)));
        assertTrue(valid.stream().anyMatch(quad -> quad.covers(1, 1) && quad.color() == PlacementSurfaceGeometry.PREVIEW));
        assertEquals(25, area(valid));
        assertTrue(valid.stream().allMatch(q -> q.color == PlacementSurfaceGeometry.PREVIEW || q.color == PlacementSurfaceGeometry.ANCHOR));

        var invalid = quads(sites, flat.map()::surfaceY, new PlacementSurfaceGeometry.Preview(3, 3, 2));
        assertEquals(25, area(invalid));
        assertTrue(invalid.contains(new Quad(3, 3, 4, 4, 67, PlacementSurfaceGeometry.INVALID)));
        assertTrue(invalid.stream().allMatch(q -> q.color == PlacementSurfaceGeometry.INVALID || q.color == PlacementSurfaceGeometry.INVALID_FILL));
    }

    private static PlacementSurfaceGeometry.Sites flat(int size) {
        short[] ground = new short[size * size];
        Arrays.fill(ground, (short) 66);
        return new PlacementSurfaceGeometry.Sites(grid(size, 0, Reason.OK.ordinal()),
                new SandboxHeightmap(size, 63, ground, new byte[ground.length]), new int[0]);
    }

    private static SetupGridPayload grid(int size, int minDistance, int... reasons) {
        byte[] codes = new byte[reasons.length];
        for (int i = 0; i < reasons.length; i++) codes[i] = (byte) reasons[i];
        return new SetupGridPayload(true, size, 8, minDistance, codes);
    }

    private static List<Quad> quads(PlacementSurfaceGeometry.Sites sites, PlacementSurfaceGeometry.Height height,
                                    PlacementSurfaceGeometry.Preview preview) {
        List<Quad> output = new ArrayList<>();
        int size = sites.grid().size();
        int x0 = preview == null ? 0 : Math.max(0, preview.x() - preview.radius());
        int z0 = preview == null ? 0 : Math.max(0, preview.z() - preview.radius());
        int x1 = preview == null ? size : Math.min(size, preview.x() + preview.radius() + 1);
        int z1 = preview == null ? size : Math.min(size, preview.z() + preview.radius() + 1);
        int count = PlacementSurfaceGeometry.emit(sites, height, x0, z0, x1, z1, preview,
                (left, north, right, south, y, color) -> output.add(new Quad(left, north, right, south, y, color)));
        assertEquals(output.size(), count);
        return output;
    }

    private record Quad(int x0, int z0, int x1, int z1, float y, int color) {
        boolean covers(int x, int z) {
            return x >= x0 && x < x1 && z >= z0 && z < z1;
        }
    }
}
