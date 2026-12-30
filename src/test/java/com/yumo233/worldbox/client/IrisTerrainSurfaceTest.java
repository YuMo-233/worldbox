package com.yumo233.worldbox.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.yumo233.worldbox.far.FarGeometry;
import com.yumo233.worldbox.far.FarTerrainMap;
import com.yumo233.worldbox.far.OceanPlane;
import com.yumo233.worldbox.far.SeamMask;
import com.yumo233.worldbox.far.VoxelTerrainMap;
import com.yumo233.worldbox.sandbox.SandboxHeightmap;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

class IrisTerrainSurfaceTest {
    private static final int SEA_LEVEL = 66;

    @Test
    void usesIndexedWaterMarkerEvenWhenColorsMatch() {
        FarGeometry geometry = new FarGeometry(new float[24], new int[8],
                new int[]{4, 5, 6, 7, 0, 1, 2, 3}, null,
                new float[]{0, 0, 0, 0, SeamMask.WATER, SeamMask.WATER, SeamMask.WATER, SeamMask.WATER});

        assertTrue(IrisTerrainSurface.isWaterQuad(geometry, 0));
        assertFalse(IrisTerrainSurface.isWaterQuad(geometry, 4));
    }

    @Test
    void boardWaterMeetsTheOceanPlaneBelowANativeSourceCorner() {
        float originalBoardWater = SEA_LEVEL - VoxelTerrainMap.WATER_DROP;
        float oceanY = OceanPlane.height(SEA_LEVEL);
        // 1.21.1 原生源水高 8/9，岸边两个空气邻格各有 1 份权重，源水占 10 份。
        float nativeShore = SEA_LEVEL - 1 + (8.0f / 9.0f) * 10 / 12 - 0.001f;

        assertTrue(originalBoardWater > nativeShore);
        assertTrue(oceanY < nativeShore);
        assertEquals(oceanY, IrisTerrainSurface.vertexY(originalBoardWater, true, false, oceanY));
        assertEquals(oceanY, IrisTerrainSurface.vertexY(oceanY, true, true, oceanY));
        assertEquals(70.0f - SeamMask.SINK_DEPTH, IrisTerrainSurface.vertexY(70, false, false, oceanY));
        assertEquals(70.0f, IrisTerrainSurface.vertexY(70, false, true, oceanY));
    }

    @Test
    void keepsWaterAndDryLandOnTheirOwnSideOfTheBoardEdge() {
        FarTerrainMap map = board(128, 127, 64);

        assertTrue(hasWaterAt(map.ocean(), -1, 0, true));
        assertFalse(hasWaterAt(map.region(0), -1, 0, false));
        assertFalse(hasWaterAt(map.ocean(), 0, 0, true));
        assertFalse(hasWaterAt(map.region(0), 0, 0, false));
        assertTrue(hasWaterAt(map.region(0), 127, 64, false));
        assertFalse(hasWaterAt(map.ocean(), 127, 64, true));
        assertTrue(hasWaterAt(map.ocean(), 128, 64, true));
        assertFalse(hasWaterAt(map.region(0), 128, 64, false));
        assertTrue(hasWaterAt(map.ocean(), 191, 64, true));
        assertFalse(hasWaterAt(map.ocean(), 192, 64, true));
    }

    @Test
    void dividesBoardAndOceanWithinTheSameBoundaryChunk() {
        FarTerrainMap map = board(129, 128, 63);

        assertTrue(hasWaterAt(map.region(0), 128, 63, false));
        assertFalse(hasWaterAt(map.region(0), 128, 64, false));
        assertFalse(hasWaterAt(map.ocean(), 128, 64, true));
        assertTrue(hasWaterAt(map.ocean(), 129, 64, true));
        assertFalse(hasWaterAt(map.region(0), 129, 64, false));
    }

    private static FarTerrainMap board(int size, int waterX, int waterZ) {
        short[] heights = new short[size * size];
        Arrays.fill(heights, (short) (SEA_LEVEL + 2));
        heights[waterZ * size + waterX] = (short) (SEA_LEVEL - 3);
        return FarTerrainMap.build(new SandboxHeightmap(size, SEA_LEVEL, heights, new byte[heights.length]),
                1, size / 2.0, size / 2.0);
    }

    private static boolean hasWaterAt(FarGeometry geometry, int x, int z, boolean ocean) {
        for (int start = 0; start < geometry.quadVerts.length; start += 4) {
            if (!ocean && !IrisTerrainSurface.isWaterQuad(geometry, start)) continue;
            int first = geometry.quadVerts[start] * 3;
            int opposite = geometry.quadVerts[start + 2] * 3;
            if (geometry.positions[first] <= x && x < geometry.positions[opposite]
                    && geometry.positions[first + 2] <= z && z < geometry.positions[opposite + 2]) {
                return true;
            }
        }
        return false;
    }
}
