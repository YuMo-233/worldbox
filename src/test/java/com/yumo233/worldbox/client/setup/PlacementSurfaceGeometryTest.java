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
    void flatGroundMergesWithoutLeavingAnyPartOfTheBlockTopUncovered() {
        var sites = flat(8);
        var quads = quads(sites, sites.map()::surfaceY, null);
        assertEquals(List.of(new Quad(0, 0, 8, 8, 67, PlacementSurfaceGeometry.LEGAL)), quads);
    }

    @Test
    void aHeightStepBuildsTwoHorizontalTopsWithNoDiagonalRamp() {
        var sites = flat(8);
        var quads = quads(sites, (x, z) -> x < 4 ? 67 : 69, null);
        assertEquals(List.of(new Quad(0, 0, 4, 8, 67, PlacementSurfaceGeometry.LEGAL),
                new Quad(4, 0, 8, 8, 69, PlacementSurfaceGeometry.LEGAL)), quads);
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
        var quads = quads(sites, sites.map()::surfaceY, null);
        assertTrue(quads.stream().noneMatch(quad -> quad.covers(3, 3) || quad.covers(5, 3) || quad.covers(10, 4)));
    }

    @Test
    void previewFillsLegalTilesAndMarksAnInvalidAnchorByItself() {
        var flat = flat(8);
        var sites = new PlacementSurfaceGeometry.Sites(flat.grid(), flat.map(), new int[]{3, 3});
        var valid = quads(sites, flat.map()::surfaceY, new PlacementSurfaceGeometry.Preview(2, 2, 2));
        assertTrue(valid.contains(new Quad(2, 2, 3, 3, 67, PlacementSurfaceGeometry.ANCHOR)));
        assertTrue(valid.stream().anyMatch(quad -> quad.covers(1, 1) && quad.color() == PlacementSurfaceGeometry.PREVIEW));
        assertTrue(valid.stream().noneMatch(quad -> quad.covers(3, 3)));

        var invalid = quads(sites, flat.map()::surfaceY, new PlacementSurfaceGeometry.Preview(3, 3, 2));
        assertEquals(List.of(new Quad(3, 3, 4, 4, 67, PlacementSurfaceGeometry.INVALID)), invalid);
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
