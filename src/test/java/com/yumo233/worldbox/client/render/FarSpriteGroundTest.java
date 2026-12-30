package com.yumo233.worldbox.client.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.far.VoxelSurface;
import com.yumo233.worldbox.sandbox.SandboxHeightmap;

class FarSpriteGroundTest {
    @Test
    void uploadedGridAndWindowChangeTheAnchorsWithOneHeightmap() {
        int size = 768;
        int x = 201;
        int z = 32;
        short[] tops = new short[size * size];
        Arrays.fill(tops, (short) 71);
        tops[z * size + 200] = 74;
        tops[z * size + 203] = 78;
        SandboxHeightmap map = new SandboxHeightmap(size, 66, tops, new byte[tops.length]);
        VoxelSurface near = VoxelSurface.create(map, 1, 256, 256);
        VoxelSurface overview = VoxelSurface.create(map, 4, 256, 256);
        VoxelSurface shifted = VoxelSurface.create(map, 1, 512, 256);
        SpriteGround ground = new SpriteGround();

        assertTrue(ground.update(near));
        assertEquals(72, ground.topY(x, z));
        assertFalse(ground.update(near));
        assertTrue(ground.update(overview));
        assertEquals(75, ground.topY(x, z));
        assertFalse(ground.update(overview));

        assertTrue(ground.update(near));
        assertEquals(72, ground.topY(x, z));
        assertTrue(ground.update(shifted));
        assertEquals(79, ground.topY(x, z));
        assertFalse(ground.update(shifted));
        assertTrue(ground.update(near));
        assertEquals(72, ground.topY(x, z));
    }
}
