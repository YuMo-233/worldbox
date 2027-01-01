package com.yumo233.worldbox.client.render;

import org.joml.Matrix4f;

/** 每次世界绘制只选择一种居民表现。实体的追踪、剔除和到包时间不能改变表现方式。 */
public enum ResidentPresentation {
    ENTITIES, SPRITES, HIDDEN;

    // 只放大纸片的局部顶点，屏幕最小尺寸和自然比例都乘同一倍率。
    static final float SPRITE_SCALE = 1.5f;

    static float pixelSize() {
        return ResidentRenderer.PERSON_HEIGHT * SPRITE_SCALE / 21;
    }

    static ResidentPresentation choose(boolean enabled, boolean overview, boolean ready) {
        if (!enabled) return HIDDEN;
        return overview && ready ? SPRITES : ENTITIES;
    }

    boolean drawsEntity(boolean tracked, boolean retired) {
        return this == ENTITIES && tracked && !retired;
    }

    /** XY 反解地图着色器的屏幕采样，Z 只参与视锥裁剪。 */
    public static Matrix4f mapView(float x, float y, float z, float cos, float sin, float scale, float shift) {
        float up = 1.0f / scale;
        return new Matrix4f()
                .m00(-cos).m10(0).m20(-sin).m30(cos * x + sin * z)
                .m01(-sin * up).m11(0).m21(cos * up).m31((sin * x - cos * z - shift) * up)
                .m02(0).m12(1).m22(0).m32(-y);
    }

    /** 以屏幕像素计。中距保留职业轮廓，缩远时随地块缩小，避免挤成一团。 */
    static float minHeight(float pixelsPerCell) {
        return pixelsPerCell > 0 ? Math.clamp(4.0f * pixelsPerCell, 5.0f, 16.0f) : 12.0f;
    }
}
