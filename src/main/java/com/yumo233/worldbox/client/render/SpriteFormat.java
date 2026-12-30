package com.yumo233.worldbox.client.render;

import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexFormatElement;

/**
 * 像素精灵专用顶点格式：一个顶点 36 字节。
 *
 * <p>跟远景体素的差别在「顶点里存的是图内坐标而不是世界坐标」：</p>
 * <ul>
 *   <li>{@code Position}：2 个 float，图内「右、远」（格），锚点为准；第三位留着不用，方便格式对齐；</li>
 *   <li>{@code UV0}：2 个 float，贴图坐标；</li>
 *   <li>{@code Anchor}：4 个 float，{@code (锚点x, 锚点y, 锚点z, 精灵边长格数)}。</li>
 * </ul>
 *
 * <p>世界坐标由顶点着色器现算（{@code world = Anchor.xyz + rot(Position.xy)}），
 * 于是<b>相机转圈时顶点一个都不用重传</b>。剔除也全在着色器里按相机判，
 * 所以网格只在高度图换版或城数据变的时候才重建（G58）。</p>
 *
 * <p>属性顺序就是着色器 {@code in} 的绑定序号，名字必须一一对上（见 {@code sprite.json} / {@code sprite.vsh}）。
 * 自定义属性用 id 8（原版和远景体素已占 0..7）。</p>
 */
public final class SpriteFormat {
    /** 图内坐标（右、远、0）。 */
    public static final String POSITION = "Position";
    /** 贴图坐标。 */
    public static final String UV = "UV0";
    /** 锚点 + 边长。 */
    public static final String ANCHOR = "Anchor";

    private static final int ANCHOR_ID = 8;

    /** 锚点：4 个 float。 */
    public static final VertexFormatElement ELEMENT_ANCHOR = generic(ANCHOR_ID, 4);

    /** 上传与着色器共用的顶点格式。 */
    public static final VertexFormat FORMAT = VertexFormat.builder()
            .add(POSITION, VertexFormatElement.POSITION)
            .add(UV, VertexFormatElement.UV0)
            .add(ANCHOR, ELEMENT_ANCHOR)
            .build();

    static final VertexFormat RESIDENT_FORMAT = VertexFormat.builder()
            .add(POSITION, VertexFormatElement.POSITION)
            .add(UV, VertexFormatElement.UV0)
            .add(ANCHOR, ELEMENT_ANCHOR)
            .add("PathTurn", generic(10, 4))
            .add("PathEnd", generic(11, 4))
            .build();

    /** 一个顶点多少字节。 */
    public static final int STRIDE = FORMAT.getVertexSize();
    /** 一个顶点多少个 float（攒批数组的步长）。 */
    public static final int FLOATS = 3 + 2 + 4;
    static final int RESIDENT_FLOATS = FLOATS + 8;

    private SpriteFormat() {
    }

    private static VertexFormatElement generic(int id, int count) {
        VertexFormatElement existing = VertexFormatElement.byId(id);
        if (existing != null) {
            return existing;
        }
        return VertexFormatElement.register(id, 0, VertexFormatElement.Type.FLOAT,
                VertexFormatElement.Usage.GENERIC, count);
    }
}
