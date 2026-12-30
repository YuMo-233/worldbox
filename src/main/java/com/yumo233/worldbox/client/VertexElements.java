package com.yumo233.worldbox.client;

import com.mojang.blaze3d.vertex.VertexFormatElement;

/** 自绘格式在共用注册表中分配自己的顶点属性。 */
public final class VertexElements {
    private VertexElements() {
    }

    public static synchronized VertexFormatElement registerFloat(int count) {
        return VertexFormatElement.register(VertexFormatElement.findNextId(), 0,
                VertexFormatElement.Type.FLOAT, VertexFormatElement.Usage.GENERIC, count);
    }
}
