package com.yumo233.worldbox.client.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.Map;

import com.yumo233.worldbox.far.VoxelSurface;
import com.yumo233.worldbox.sandbox.SandboxHeightmap;
import org.junit.jupiter.api.Test;

class ResidentSpriteGroundTest {
    private static final float EPSILON = 0.0001f;

    @Test
    void samePathFollowsTheUploadedGridEvenWhileTheSnapshotStaysStill() {
        int size = 256;
        short[] heights = new short[size * size];
        Arrays.fill(heights, (short) 71);
        heights[200] = 74;
        SandboxHeightmap map = new SandboxHeightmap(size, 64, heights, new byte[heights.length]);
        VoxelSurface fine = VoxelSurface.create(map, 1, 201, 0);
        VoxelSurface coarse = VoxelSurface.create(map, 4, 201, 0);
        SpriteMotion.Point legacy = new SpriteMotion.Point(201.5f, 73.03f, 0.5f);
        SpriteMotion.Path path = SpriteMotion.Path.still(legacy);

        assertEquals(72, fine.renderedTopY(201, 0));
        assertEquals(75, coarse.renderedTopY(201, 0));
        assertTrue(legacy.y() < 74.85f);
        assertEquals(new SpriteMotion.Point(201.5f, 72.03f, 0.5f), frame(fine).feet(path, false));
        SpriteMotion.Point feet = frame(coarse).feet(path, false);
        assertEquals(74.88f, feet.y(), EPSILON);
        assertEquals(legacy.x(), feet.x());
        assertEquals(legacy.z(), feet.z());
        assertEquals(72.03f, frame(fine).feet(path, false).y(), EPSILON);
        assertEquals(legacy, frame(null).feet(path, false));
        assertEquals(legacy, frame(coarse).feet(path, true));
    }

    @Test
    void theAnchorSamplesItsOwnColumnAtEachInterpolatedPosition() {
        int size = 256;
        short[] heights = new short[size * size];
        Arrays.fill(heights, (short) 71);
        heights[204] = 82;
        SandboxHeightmap map = new SandboxHeightmap(size, 64, heights, new byte[heights.length]);
        VoxelSurface coarse = VoxelSurface.create(map, 4, 201, 0);
        SpriteMotion.Path path = SpriteMotion.Path.step(new SpriteMotion.Point(203.7f, 73.03f, 0.5f),
                new SpriteMotion.Point(204.7f, 73.03f, 0.5f), 0, 1);

        assertEquals(72.03f, new ResidentSpritePositions.Frame(Map.of(), Map.of(), 0.25f, 0, coarse)
                .feet(path, false).y(), EPSILON);
        assertEquals(83.03f, new ResidentSpritePositions.Frame(Map.of(), Map.of(), 0.75f, 0, coarse)
                .feet(path, false).y(), EPSILON);
    }

    private static ResidentSpritePositions.Frame frame(VoxelSurface surface) {
        return new ResidentSpritePositions.Frame(Map.of(), Map.of(), 0, 0, surface);
    }
}
