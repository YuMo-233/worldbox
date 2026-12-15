package com.yumo233.worldbox.client.pixel;

import java.util.List;

import org.joml.Matrix4f;
import org.joml.Vector4f;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.yumo233.worldbox.client.VanillaMeshUploader;
import com.yumo233.worldbox.client.render.CreatureDotSource;
import com.yumo233.worldbox.far.FarGeometry;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ShaderInstance;

/**
 * 野兽色点 —— <b>像素层</b>（Item 296）。
 *
 * <p>画在艺术像素画布那一趟（{@code SandboxPixelRenderer#drawTerritory}），每个色点是一个
 * <b>画布像素</b>大的四边形，颜色写死（羊 {@code #EDEDED}、狼 {@code #6E6E6E}）。</p>

 * <p>点大小按<b>真实画布</b>算：把世界坐标经 projection × modelView 投到裁剪空间，四角在 NDC 上
 * 各扩 {@code 1/画布宽}、{@code 1/画布高}，再用单位矩阵画。这样「一格画布像素」是拿画布尺寸量
 * 出来的，与投影视锥、画布长宽比都无关（早先按世界格估像素、再除画布高度，投影一变尺寸就跑）。
 * 不参与深度测试：野兽站在树底下也该看得见，这是「有没有活物」的读数点，不是遮挡关系演示。</p>
 *
 * <p>逐帧重建（野兽一直在动），顶点极少（一头上限一个四边形），走的是领土层同一套
 * {@link FarGeometry} + {@link VanillaMeshUploader} 路径，没有新写渲染管线。</p>
 */
public final class CreaturePixelLayer {

    /** 一帧画了多少个羊点 / 狼点（探针与门禁读它）。 */
    private static int lastSheepDots;
    private static int lastWolfDots;

    private CreaturePixelLayer() {}

    /** 上一帧的羊点数。 */
    public static int sheepDots() {
        return lastSheepDots;
    }

    /** 上一帧的狼点数。 */
    public static int wolfDots() {
        return lastWolfDots;
    }

    /**
     * 画这一帧的野兽色点。
     *
     * @param modelView  已平移到相机原点的视图矩阵
     * @param projection 与画布像素网格对齐的投影（领土层同一个）
     * @param canvasW    画布宽（像素）
     * @param canvasH    画布高（像素）
     */
    public static void render(Matrix4f modelView, Matrix4f projection, int canvasW, int canvasH) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft == null) {
            return;
        }
        List<CreatureDotSource.Dot> dots = CreatureDotSource.collect(minecraft);
        if (dots.isEmpty()) {
            lastSheepDots = 0;
            lastWolfDots = 0;
            return;
        }
        int width = Math.max(1, canvasW);
        int height = Math.max(1, canvasH);
        FarGeometry geometry = build(dots, modelView, projection, width, height);
        if (geometry.quadCount() == 0) {
            lastSheepDots = 0;
            lastWolfDots = 0;
            return;
        }
        VanillaMeshUploader uploader = new VanillaMeshUploader();
        com.yumo233.worldbox.client.MeshUploader.MeshHandle handle = uploader.upload(geometry);
        try {
            // 顶点已经在 NDC 里，用单位矩阵画
            drawGeometry(uploader, handle, new Matrix4f(), new Matrix4f());
        } finally {
            uploader.close(handle);
        }
        int sheep = 0;
        int wolf = 0;
        for (CreatureDotSource.Dot dot : dots) {
            if (dot.wolf()) {
                wolf++;
            } else {
                sheep++;
            }
        }
        lastSheepDots = sheep;
        lastWolfDots = wolf;
    }

    /** 每头野兽一个画布像素大的四边形（在 NDC 里量出来）。 */
    private static FarGeometry build(List<CreatureDotSource.Dot> dots, Matrix4f modelView, Matrix4f projection,
                                     int canvasW, int canvasH) {
        int count = dots.size();
        float[] positions = new float[count * 4 * 3];
        int[] colors = new int[count * 4];
        int[] quadVerts = new int[count * 4];
        float halfX = 1.0f / (float) canvasW;
        float halfY = 1.0f / (float) canvasH;
        int quads = 0;
        for (CreatureDotSource.Dot dot : dots) {
            Vector4f clip = new Vector4f(dot.x(), dot.y(), dot.z(), 1.0f);
            modelView.transform(clip);
            projection.transform(clip);
            if (clip.w <= 0.05f) {
                continue;
            }
            float ndcX = clip.x / clip.w;
            float ndcY = clip.y / clip.w;
            int base = quads * 4;
            put(positions, base, ndcX - halfX, ndcY - halfY, 0.0f);
            put(positions, base + 1, ndcX + halfX, ndcY - halfY, 0.0f);
            put(positions, base + 2, ndcX + halfX, ndcY + halfY, 0.0f);
            put(positions, base + 3, ndcX - halfX, ndcY + halfY, 0.0f);
            for (int i = 0; i < 4; i++) {
                colors[base + i] = dot.color();
                quadVerts[base + i] = base + i;
            }
            quads++;
        }
        return new FarGeometry(positions, colors, quadVerts);
    }

    private static void put(float[] positions, int vertex, float x, float y, float z) {
        positions[vertex * 3] = x;
        positions[vertex * 3 + 1] = y;
        positions[vertex * 3 + 2] = z;
    }

    /** 和领土层同一套渲染状态：position_color + 不写深度 + 不剔除。 */
    private static void drawGeometry(VanillaMeshUploader uploader, com.yumo233.worldbox.client.MeshUploader.MeshHandle mesh,
                                     Matrix4f modelView, Matrix4f projection) {
        RenderType renderType = RenderType.debugQuads();
        renderType.setupRenderState();
        try {
            ShaderInstance shader = GameRenderer.getPositionColorShader();
            RenderSystem.setShader(GameRenderer::getPositionColorShader);
            RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F);
            RenderSystem.enableBlend();
            RenderSystem.blendFuncSeparate(GlStateManager.SourceFactor.SRC_ALPHA,
                    GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA,
                    GlStateManager.SourceFactor.ONE, GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA);
            RenderSystem.depthMask(false);
            RenderSystem.disableCull();
            uploader.draw(mesh, modelView, projection, shader);
        } finally {
            RenderSystem.enableCull();
            RenderSystem.depthMask(true);
            RenderSystem.disableBlend();
            renderType.clearRenderState();
        }
    }

    /** 顶点格式（供 {@link VanillaMeshUploader} 的调试断言用）。 */
    static com.mojang.blaze3d.vertex.VertexFormat format() {
        return DefaultVertexFormat.POSITION_COLOR;
    }
}
