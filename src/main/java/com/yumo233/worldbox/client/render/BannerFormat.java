package com.yumo233.worldbox.client.render;

import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexFormatElement;

/**
 * 建城旗帜专用顶点格式：一个顶点 24 字节。
 *
 * <ul>
 *   <li>{@code Position}：3 个 float，世界坐标（已经加上 LIFT，着色器直接拿去摆）；</li>
 *   <li>{@code Color}：4 个字节（归一化），按 {@code 0xAABBGGRR} 打包；</li>
 *   <li>{@code UV0}：2 个 float，{@code x} = 离旗杆的摆动权重（0 旗杆不动，1 自由端摆满），
 *       {@code y} 留着不用。</li>
 * </ul>
 */
public final class BannerFormat {
    public static final VertexFormat FORMAT = VertexFormat.builder()
            .add("Position", VertexFormatElement.POSITION)
            .add("Color", VertexFormatElement.COLOR)
            .add("UV0", VertexFormatElement.UV0)
            .build();

    public static final int STRIDE = FORMAT.getVertexSize();

    private BannerFormat() {
    }
}
