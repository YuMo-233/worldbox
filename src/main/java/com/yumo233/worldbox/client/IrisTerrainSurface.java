package com.yumo233.worldbox.client;

import com.yumo233.worldbox.far.FarGeometry;
import com.yumo233.worldbox.far.SeamMask;

final class IrisTerrainSurface {
    private IrisTerrainSurface() {}

    static boolean isWaterQuad(FarGeometry geometry, int firstIndex) {
        return geometry.cellHashes != null
                && geometry.cellHashes[geometry.quadVerts[firstIndex]] == SeamMask.WATER;
    }

    static float vertexY(float meshY, boolean water, boolean edge, float waterY) {
        // 棋盘水面和海环同高，低于原生海平面源水在岸边的水面。
        if (water) return waterY;
        return edge ? meshY : meshY - SeamMask.SINK_DEPTH;
    }
}
