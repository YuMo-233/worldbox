package com.yumo233.worldbox.client.render;

import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexFormatElement;

/**
 * DOT 档「一个艺术像素的点」专用顶点格式：一个顶点 20 字节。
 *
 * <p>和 {@link SpriteFormat} 的差别是<b>没有贴图、没有图内坐标</b>：</p>
 * <ul>
 *   <li>{@code Position}：3 个 float，<b>世界坐标</b>（格）；</li>
 *   <li>{@code Color}：4 个 ubyte，归一化 RGBA（房子米黄 / 树冠绿）；</li>
 *   <li>{@code Anchor}：1 个 float，精灵的世界边长（格）——只用来判「这棵还算不算点」。</li>
 * </ul>
 *
 * <p><b>为什么点不在 CPU 算世界尺寸</b>：工单 §4.2 的写法是「点的世界尺寸 = 1 / pixelsPerBlock × distance，
 * 再按艺术像素网格量化」。那样算出来的尺寸要并进批次指纹，相机一动就翻档、一翻档就重建 7 万棵树的顶点。
 * 这里改成在顶点着色器里把<b>投影中心</b>取整到艺术像素格、再铺正好 1 个艺术像素的方块：
 * 尺寸天然永远是「1 格」、天然对齐艺术像素网格（G60/G61），且零重建（G58）。</p>
 *
 * <p>属性顺序就是着色器 {@code in} 的绑定序号，名字必须一一对上（见 {@code sprite_dot.json} /
 * {@code sprite_dot.vsh}）。自定义属性用 id 9（原版占 0–5，远景体素 6/7、精灵 8 已占）。</p>
 */
public final class DotFormat {
    /** 世界坐标（格）。 */
    public static final String POSITION = "Position";
    /** 归一化 RGBA。 */
    public static final String COLOR = "Color";
    /** 世界边长（格）。 */
    public static final String ANCHOR = "Anchor";

    private static final int ANCHOR_ID = 9;

    /** 边长：1 个 float。 */
    public static final VertexFormatElement ELEMENT_ANCHOR = generic(ANCHOR_ID, 1);

    /** 上传与着色器共用的顶点格式。 */
    public static final VertexFormat FORMAT = VertexFormat.builder()
            .add(POSITION, VertexFormatElement.POSITION)
            .add(COLOR, VertexFormatElement.COLOR)
            .add(ANCHOR, ELEMENT_ANCHOR)
            .build();

    /** 一个顶点多少字节。 */
    public static final int STRIDE = FORMAT.getVertexSize();

    private DotFormat() {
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
