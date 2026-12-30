package com.yumo233.worldbox.client;

import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexFormatElement;

/**
 * 远景体素专用顶点格式：比原版 {@code POSITION_COLOR} 多带两个属性，好让显卡自己算接缝毛边。
 *
 * <p>一个顶点 28 字节：</p>
 * <ul>
 *   <li>{@code Position}：3 个 float，12 字节，棋盘坐标；</li>
 *   <li>{@code Color}：4 个 unsigned byte，4 字节，ABGR；</li>
 *   <li>{@code CellCenter}：2 个 float，8 字节，这一格在棋盘上的中心点，用来算相机距离；</li>
 *   <li>{@code CellHash}：1 个 float，4 字节，这一格固定的伪随机值（0..1），负数表示「永不啃」。</li>
 * </ul>
 *
 * <p>属性顺序就是着色器里 {@code in} 变量的绑定序号，名字必须一一对上（见 {@code far_voxel.json} / {@code far_voxel.vsh}）。</p>
 */
public final class FarVoxelFormat {
    /** 位置属性名。 */
    public static final String POSITION = "Position";
    /** 颜色属性名。 */
    public static final String COLOR = "Color";
    /** 格心属性名。 */
    public static final String CELL_CENTER = "CellCenter";
    /** 每格伪随机值属性名。 */
    public static final String CELL_HASH = "CellHash";

    /** 格心：2 个 float。 */
    public static final VertexFormatElement ELEMENT_CELL_CENTER = VertexElements.registerFloat(2);
    /** 每格伪随机值：1 个 float。 */
    public static final VertexFormatElement ELEMENT_CELL_HASH = VertexElements.registerFloat(1);

    /** 上传与着色器共用的顶点格式。 */
    public static final VertexFormat FORMAT = VertexFormat.builder()
            .add(POSITION, VertexFormatElement.POSITION)
            .add(COLOR, VertexFormatElement.COLOR)
            .add(CELL_CENTER, ELEMENT_CELL_CENTER)
            .add(CELL_HASH, ELEMENT_CELL_HASH)
            .build();

    /** 一个顶点多少字节（由格式自己算，避免和上面的 add 顺序脱节）。 */
    public static final int STRIDE = FORMAT.getVertexSize();

    private FarVoxelFormat() {
    }
}
