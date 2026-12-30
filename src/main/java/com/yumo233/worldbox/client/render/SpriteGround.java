package com.yumo233.worldbox.client.render;

import com.yumo233.worldbox.client.FarTerrainClient;
import com.yumo233.worldbox.far.VoxelSurface;

/** 用本帧已上传的体素采样面为光影精灵取地。 */
final class SpriteGround {
    private VoxelSurface surface;

    /** 每个上传的网格有自己的采样面，沿用同一采样面的帧可以重用已有锚点。 */
    boolean update(VoxelSurface next) {
        if (surface == next) return false;
        surface = next;
        return true;
    }

    int topY(int x, int z) {
        return surface != null ? surface.renderedTopY(x, z) : FarTerrainClient.renderedTopYAt(x, z);
    }
}
