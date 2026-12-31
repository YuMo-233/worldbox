package com.yumo233.worldbox.client.render;

import java.util.function.LongConsumer;

import com.yumo233.worldbox.client.sprite.SpriteMath;
import com.yumo233.worldbox.far.VoxelSurfaceOverride;
import com.yumo233.worldbox.sandbox.SandboxHeightmap;
import com.yumo233.worldbox.sandbox.TerrainPalette;

/** 仅给远景画树的锚点。每个 8×8 地块最多试四列，保留一棵。 */
final class ForestPreview {
    static final int REGION_CHUNK_SHIFT = 4;
    static final int REGION_SIZE = 16 << REGION_CHUNK_SHIFT;
    private static final int CELL_SIZE = 8;
    private static final long PLACEMENT_SALT = 0xA63B527F9E13D6C5L;

    private ForestPreview() {}

    static void forChunk(SandboxHeightmap map, int chunkX, int chunkZ,
                         LongConsumer real, LongConsumer preview) {
        if (chunkX < 0 || chunkZ < 0) return;
        if (TreeSiteStore.knowsChunk(chunkX, chunkZ)) {
            TreeSiteStore.forEachTreeInChunk(chunkX, chunkZ, real);
            return;
        }
        int baseX = chunkX << 4, baseZ = chunkZ << 4;
        for (int dx = 0; dx < 16; dx += CELL_SIZE) {
            for (int dz = 0; dz < 16; dz += CELL_SIZE) {
                int cellX = baseX + dx, cellZ = baseZ + dz;
                if (cellX < map.size() && cellZ < map.size()) {
                    sampleCell(map, cellX, cellZ, preview);
                }
            }
        }
    }

    private static void sampleCell(SandboxHeightmap map, int baseX, int baseZ, LongConsumer preview) {
        long hash = SpriteMath.mix64(pack(baseX, baseZ) ^ PLACEMENT_SALT);
        boolean sparseGrass = (hash & 7L) == 0;
        hash >>>= 3;
        for (int sample = 0; sample < 4; sample++, hash >>>= 6) {
            int x = baseX + ((int) hash & 7);
            int z = baseZ + ((int) (hash >>> 3) & 7);
            if (x >= map.size() || z >= map.size() || map.topSolidAt(x, z) < map.seaLevel()
                    || map.overrideAt(x, z) != VoxelSurfaceOverride.NONE) {
                continue;
            }
            int color = map.colorAt(x, z);
            if (color == TerrainPalette.FOREST || (sparseGrass && color == TerrainPalette.GRASS)) {
                preview.accept(pack(x, z));
                return;
            }
        }
    }

    private static long pack(int x, int z) {
        return ((long) x << 32) | (z & 0xFFFFFFFFL);
    }
}
