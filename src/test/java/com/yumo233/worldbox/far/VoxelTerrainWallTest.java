package com.yumo233.worldbox.far;

import static com.yumo233.worldbox.far.VoxelTerrainMap.SIDE_X_NEG;
import static com.yumo233.worldbox.far.VoxelTerrainMap.SIDE_X_POS;
import static com.yumo233.worldbox.far.VoxelTerrainMap.SIDE_Z_NEG;
import static com.yumo233.worldbox.far.VoxelTerrainMap.SIDE_Z_POS;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.yumo233.worldbox.sandbox.SandboxHeightmap;
import com.yumo233.worldbox.sandbox.TerrainPalette;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

class VoxelTerrainWallTest {
    private static final int SEA = 66;
    private static final int GROUND = -1;
    private static final int WATER = -2;

    @Test
    void wallsMeetTheRenderedTopsInAllDirectionsAtBothGridWidths() {
        for (int lod : new int[]{1, 4}) {
            Board board = new Board(32, 65);
            board.set(16, 16, 69);
            if (lod == 4) {
                board.set(15, 16, 69);
                board.set(16, 15, 69);
            }
            VoxelTerrainMap.Built mesh = board.build(lod, 16, 16);
            VoxelSurface surface = mesh.surface();
            assertEquals(69.0f, topY(mesh, 16, 16, lod));
            assertArrayEquals(new boolean[]{true, true, true, true},
                    VoxelTerrainMap.wallsAt(surface, 16, 16, lod, lod, true));
            int[] neighborX = {16 + lod, 16 - lod, 16, 16};
            int[] neighborZ = {16, 16, 16 + lod, 16 - lod};
            for (int side = 0; side < 4; side++) {
                assertEquals(65.0f, topY(mesh, neighborX[side], neighborZ[side], lod));
                assertEquals(65, surface.renderedTopY(neighborX[side], neighborZ[side]));
                assertEquals(65, VoxelTerrainMap.neighborHeight(surface, 16, 16, lod, lod, side));
                assertFace(mesh, 16, 16, lod, side,
                        VoxelTerrainMap.wallFace(side, 16, 16, 16 + lod, 16 + lod, 69, 65));
            }
        }
    }

    @Test
    void negativeSideUsesTheDrawnStepAtTheReportedTile() {
        Board board = new Board(536, 65);
        board.set(520, 532, 69);
        board.set(519, 532, 69);
        board.set(520, 528, 71);
        VoxelTerrainMap.Built mesh = board.build(4, 512.25, 558.375);
        VoxelSurface surface = mesh.surface();

        assertEquals(69, surface.height(519, 532));
        assertEquals(69.0f, topY(mesh, 520, 532, 4));
        assertEquals(65.0f, topY(mesh, 516, 532, 4));
        assertEquals(65, VoxelTerrainMap.neighborHeight(surface, 520, 532, 4, 4, SIDE_X_NEG));
        assertTrue(VoxelTerrainMap.wallsAt(surface, 520, 532, 4, 4, true)[SIDE_X_NEG]);
        List<Quad> negativeX = quads(mesh, 520, 532, 4, SIDE_X_NEG);
        assertEquals(2, negativeX.size());
        assertSplitFace(negativeX,
                new float[]{520, 69, 536, 520, 69, 532, 520, 65, 532, 520, 65, 536}, 66, true);

        assertEquals(65, surface.height(520, 531));
        assertEquals(71.0f, topY(mesh, 520, 528, 4));
        assertEquals(71, VoxelTerrainMap.neighborHeight(surface, 520, 532, 4, 4, SIDE_Z_NEG));
        assertFalse(VoxelTerrainMap.wallsAt(surface, 520, 532, 4, 4, true)[SIDE_Z_NEG]);
        assertTrue(quads(mesh, 520, 532, 4, SIDE_Z_NEG).isEmpty());
    }

    @Test
    void coarseSidesMeetEachFineTopAlongTheBoundary() {
        Board board = new Board(520, 67);
        board.set(8, 40, 72);
        board.set(8, 41, 68);
        board.set(8, 42, 70);
        board.set(40, 511, 74);
        board.set(41, 511, 69);
        board.set(42, 511, 70);
        VoxelTerrainMap.Built mesh = board.build(1, 1000, 256);
        VoxelSurface surface = mesh.surface();
        assertEquals(8, mesh.fineX0());
        assertEquals(512, surface.fineZ1());
        assertCoarseEdge(mesh, 0, 40, SIDE_X_POS, 72, new int[]{72, 68, 70, 67, 67, 67, 67, 67});
        assertCoarseEdge(mesh, 40, 512, SIDE_Z_NEG, 74, new int[]{74, 69, 70, 67, 67, 67, 67, 67});
        assertEquals(72, VoxelTerrainMap.neighborHeight(surface, 8, 41, 1, 1, SIDE_X_NEG));
        assertEquals(74, VoxelTerrainMap.neighborHeight(surface, 41, 511, 1, 1, SIDE_Z_POS));
        assertFalse(VoxelTerrainMap.wallsAt(surface, 8, 41, 1, 1, true)[SIDE_X_NEG]);
        assertFalse(VoxelTerrainMap.wallsAt(surface, 41, 511, 1, 1, true)[SIDE_Z_POS]);
        assertTrue(quads(mesh, 8, 41, 1, SIDE_X_NEG).isEmpty());
        assertTrue(quads(mesh, 41, 511, 1, SIDE_Z_POS).isEmpty());
    }

    @Test
    void alignsOnlyTheSharedVerticalEdgeAcrossMeshRegions() {
        VoxelMeshBuilder builder = new VoxelMeshBuilder(512);
        float[] longWall = VoxelTerrainMap.wallFace(SIDE_X_POS, 252, 252, 256, 256, 82, 67);
        float[] shortWall = VoxelTerrainMap.wallFace(SIDE_X_POS, 252, 256, 256, 260, 82, 81);
        float[] disjoint = VoxelTerrainMap.wallFace(SIDE_X_NEG, 256, 256, 260, 260, 66, 65);
        int color = 0xff443322;
        builder.wall(252, 252, longWall, color, 254, 254, 0.25f);
        builder.wall(252, 256, shortWall, color, 254, 258, 0.75f);
        builder.wall(256, 256, disjoint, color, 258, 258, 0.5f);
        assertEquals(1, builder.alignWallEdges());

        FarRegionMesh[] regions = builder.regions();
        FarRegionMesh longer = regions[0];
        assertEquals(5, longer.vertexCount());
        assertEquals(2, longer.quadCount());
        assertArrayEquals(new int[]{0, 4, 2, 3, 0, 1, 4, 4}, longer.quadVerts);
        assertSplitFace(List.of(readQuad(longer, 0), readQuad(longer, 4)), longWall, 81, false);
        assertArrayEquals(new int[]{0, 0}, longer.quadChunkSlot);
        assertEquals(color, longer.colors[4]);
        assertEquals(254.0f, longer.cellCenters[8]);
        assertEquals(254.0f, longer.cellCenters[9]);
        assertEquals(0.25f, longer.cellHashes[4]);
        assertArrayEquals(shortWall, readQuad(regions[2], 0).positions());
        assertEquals(1, regions[2].quadCount());
        assertArrayEquals(disjoint, readQuad(regions[3], 0).positions());
        assertEquals(1, regions[3].quadCount());
    }

    @Test
    void outsideCoordinatesUseSeaLevelAndShoreStillUsesRawColumns() {
        Board board = new Board(32, 63);
        board.set(0, 0, 69);
        board.set(12, 16, 60);
        board.set(15, 16, SEA);
        VoxelTerrainMap.Built mesh = board.build(4, 16, 16);
        VoxelSurface surface = mesh.surface();
        assertEquals(SEA, surface.renderedTopY(-1, 0));
        assertEquals(SEA, surface.renderedTopY(0, -1));
        assertEquals(SEA, VoxelTerrainMap.neighborHeight(surface, 0, 0, 4, 4, SIDE_X_NEG));
        assertEquals(SEA, VoxelTerrainMap.neighborHeight(surface, 0, 0, 4, 4, SIDE_Z_NEG));
        assertTrue(VoxelTerrainMap.wallsAt(surface, 0, 0, 4, 4, true)[SIDE_X_NEG]);
        assertTrue(VoxelTerrainMap.wallsAt(surface, 0, 0, 4, 4, true)[SIDE_Z_NEG]);
        for (int side : new int[]{SIDE_X_NEG, SIDE_Z_NEG}) {
            List<Quad> boundary = quads(mesh, 0, 0, 4, side);
            assertEquals(2, boundary.size());
            assertArrayEquals(VoxelTerrainMap.wallFace(side, 0, 0, 4, 4, 69, SEA),
                    boundary.get(0).positions());
            assertArrayEquals(VoxelTerrainMap.wallFace(side, 0, 0, 4, 4, SEA, SEA - VoxelTerrainMap.SKIRT_DEPTH),
                    boundary.get(1).positions());
        }

        assertEquals(SEA, surface.height(15, 16));
        assertEquals(60.0f, topY(mesh, 12, 16, 4));
        assertEquals(60, VoxelTerrainMap.neighborHeight(surface, 16, 16, 4, 4, SIDE_X_NEG));
        assertTrue(VoxelTerrainMap.wallsAt(surface, 16, 16, 4, 4, true)[SIDE_X_NEG]);
        assertFace(mesh, 16, 16, 4, SIDE_X_NEG,
                VoxelTerrainMap.wallFace(SIDE_X_NEG, 16, 16, 20, 20, 63, 60));
        List<Quad> water = quads(mesh, 16, 16, 4, WATER);
        assertEquals(1, water.size());
        assertEquals(SEA - VoxelTerrainMap.WATER_DROP, water.getFirst().positions()[1]);
        assertEquals(192, water.getFirst().color() >>> 24);
        assertEquals(176, quads(mesh, 16, 24, 4, WATER).getFirst().color() >>> 24);
    }

    private static void assertCoarseEdge(VoxelTerrainMap.Built mesh, int x, int z, int side,
                                         int top, int[] bottoms) {
        int width = VoxelTerrainMap.COARSE;
        assertEquals((float) top, topY(mesh, x, z, width));
        assertTrue(VoxelTerrainMap.wallsAt(mesh.surface(), x, z, width, width, false)[side]);
        List<Quad> walls = quads(mesh, x, z, width, side);
        assertEquals(9, walls.size());
        int wallIndex = 0;
        for (int offset = 0; offset < width; offset++) {
            boolean xSide = side == SIDE_X_POS;
            int edgeX = xSide ? x : x + offset;
            int edgeZ = xSide ? z + offset : z;
            int neighborX = xSide ? x + width : edgeX;
            int neighborZ = xSide ? edgeZ : z - 1;
            assertEquals((float) bottoms[offset], topY(mesh, neighborX, neighborZ, 1));
            assertEquals(bottoms[offset], VoxelTerrainMap.neighborHeight(mesh.surface(),
                    edgeX, edgeZ, width, width, side));
            if (offset > 0) {
                int endX = xSide ? x + width : edgeX + 1;
                int endZ = xSide ? edgeZ + 1 : z + width;
                float[] face = VoxelTerrainMap.wallFace(side, edgeX, edgeZ, endX, endZ, top, bottoms[offset]);
                if (offset == 1 || offset == 3) {
                    assertSplitFace(walls.subList(wallIndex, wallIndex + 2), face, bottoms[2], offset == 3);
                    wallIndex += 2;
                } else {
                    assertArrayEquals(face, walls.get(wallIndex++).positions());
                }
            }
        }
        assertEquals(walls.size(), wallIndex);
    }

    private static float topY(VoxelTerrainMap.Built mesh, int x, int z, int width) {
        List<Quad> tops = quads(mesh, x, z, width, GROUND);
        assertEquals(1, tops.size());
        return tops.getFirst().positions()[1];
    }

    private static void assertFace(VoxelTerrainMap.Built mesh, int x, int z, int width, int side, float[] expected) {
        List<Quad> walls = quads(mesh, x, z, width, side);
        assertEquals(1, walls.size());
        assertArrayEquals(expected, walls.getFirst().positions());
    }

    private static void assertSplitFace(List<Quad> walls, float[] original, float splitY, boolean left) {
        float[] main = original.clone();
        main[left ? 10 : 4] = splitY;
        float[] fan = left
                ? new float[]{original[6], original[7], original[8], original[9], original[10], original[11],
                    original[0], splitY, original[2], original[0], splitY, original[2]}
                : new float[]{original[0], original[1], original[2], original[3], original[4], original[5],
                    original[3], splitY, original[5], original[3], splitY, original[5]};
        assertArrayEquals(main, walls.getFirst().positions());
        assertArrayEquals(fan, walls.getLast().positions());
        assertEquals(walls.getFirst().color(), walls.getLast().color());
    }

    private static List<Quad> quads(VoxelTerrainMap.Built mesh, int x, int z, int width, int face) {
        List<Quad> matches = new ArrayList<>();
        for (FarRegionMesh region : mesh.regions()) {
            for (int offset = 0; offset < region.quadVerts.length; offset += 4) {
                int first = region.quadVerts[offset];
                if (region.cellCenters[first * 2] != x + width * 0.5f
                        || region.cellCenters[first * 2 + 1] != z + width * 0.5f) {
                    continue;
                }
                Quad quad = readQuad(region, offset);
                int shape = region.cellHashes[first] == SeamMask.WATER ? WATER : direction(quad.positions());
                if (shape == face) {
                    matches.add(quad);
                }
            }
        }
        return matches;
    }

    private static Quad readQuad(FarRegionMesh region, int offset) {
        float[] positions = new float[12];
        for (int vertex = 0; vertex < 4; vertex++) {
            int index = region.quadVerts[offset + vertex];
            System.arraycopy(region.positions, index * 3, positions, vertex * 3, 3);
        }
        return new Quad(positions, region.colors[region.quadVerts[offset]]);
    }

    private static int direction(float[] positions) {
        if (positions[1] == positions[7]) {
            return GROUND;
        }
        if (positions[0] == positions[6]) {
            float normalX = (positions[4] - positions[1]) * (positions[8] - positions[2])
                    - (positions[5] - positions[2]) * (positions[7] - positions[1]);
            return normalX > 0 ? SIDE_X_POS : SIDE_X_NEG;
        }
        float normalZ = (positions[3] - positions[0]) * (positions[7] - positions[1])
                - (positions[4] - positions[1]) * (positions[6] - positions[0]);
        return normalZ > 0 ? SIDE_Z_POS : SIDE_Z_NEG;
    }

    private record Quad(float[] positions, int color) {}

    private static final class Board {
        private final int size;
        private final short[] top;
        private final byte[] colors;

        Board(int size, int height) {
            this.size = size;
            top = new short[size * size];
            colors = new byte[size * size];
            Arrays.fill(top, (short) (height - 1));
            Arrays.fill(colors, (byte) TerrainPalette.colorIndex(height, SEA, 0.9));
        }

        void set(int x, int z, int height) {
            int index = z * size + x;
            top[index] = (short) (height - 1);
            colors[index] = (byte) TerrainPalette.colorIndex(height, SEA, 0.9);
        }

        VoxelTerrainMap.Built build(int lod, double x, double z) {
            return VoxelTerrainMap.build(new SandboxHeightmap(size, SEA, top, colors), lod, x, z);
        }
    }
}
