package com.yumo233.worldbox.client;

import com.yumo233.worldbox.far.SeamMask;
import org.joml.FrustumIntersection;
import org.joml.Matrix4f;

/** 用远景绘制实际使用的矩阵测试世界坐标下的区域包围盒。 */
final class FarTerrainFrustum {
    private final Matrix4f worldToClip = new Matrix4f();
    private final FrustumIntersection planes = new FrustumIntersection();

    void set(Matrix4f modelView, Matrix4f projection, float waterPadX, float waterPadY) {
        // 水面着色器在 NDC 里横向和纵向外扩，测试时扩大同样的范围。Z 和 W 维持原投影。
        worldToClip.scaling(1.0f / (1.0f + waterPadX), 1.0f / (1.0f + waterPadY), 1.0f)
                .mul(projection).mul(modelView);
        planes.set(worldToClip, false);
    }

    boolean isVisible(float minX, float minY, float minZ, float maxX, float maxY, float maxZ) {
        return planes.testAab(minX, minY - SeamMask.SINK_DEPTH, minZ, maxX, maxY, maxZ);
    }
}
