package com.yumo233.worldbox.client.pixel;

import java.util.List;

import org.joml.Matrix4f;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.yumo233.worldbox.client.FarTerrainClient;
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
 * <p>画在艺术像素画布那一趟（{@code SandboxPixelRenderer#render} 第 1 步之后、领土层同侧），
 * 每个色点是一个「一格艺术像素」大的四边形，颜色写死（羊 {@code #EDEDED}、狼 {@code #6E6E6E}），
 * 与远景树点同级。不参与深度测试：野兽站在树底下也该看得见，这是「有没有活物」的读数点，
 * 不是遮挡关系演示。</p>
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
     * @param modelView      已平移到相机原点的视图矩阵
     * @param baseProjection 事件给的基础投影（内部换成远景宽投影，和领土层一致）
     */
    public static void render(Matrix4f modelView, Matrix4f baseProjection) {
        render(modelView, baseProjection, true);
    }

    /** 远景精灵层用：投影已经是远景宽投影，别再套一层（item 296）。 */
    public static void renderFar(Matrix4f modelView, Matrix4f projection) {
        render(modelView, projection, false);
    }

    private static void render(Matrix4f modelView, Matrix4f baseProjection, boolean widen) {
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
        int artHeight = Math.max(1, SandboxPixelRenderer.artHeight(minecraft));
        int boardSize = FarTerrainClient.boardSize();
        // 一格艺术像素等于几个世界单位：画布高度吃整个棋盘，所以是除法
        float pixelBlocks = boardSize <= 0 ? 1.0f : Math.max(1.0f, (float) boardSize / (float) artHeight);
        FarGeometry geometry = build(dots, pixelBlocks);
        if (geometry.quadCount() == 0) {
            return;
        }
        VanillaMeshUploader uploader = new VanillaMeshUploader();
        com.yumo233.worldbox.client.MeshUploader.MeshHandle handle = uploader.upload(geometry);
        try {
            drawGeometry(uploader, handle, modelView,
                    widen ? FarTerrainClient.wideProjection(baseProjection) : baseProjection);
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

    /** 每头野兽一个贴地四边形（艺术像素大小）。 */
    private static FarGeometry build(List<CreatureDotSource.Dot> dots, float size) {
        int count = dots.size();
        float[] positions = new float[count * 4 * 3];
        int[] colors = new int[count * 4];
        int[] quadVerts = new int[count * 4];
        float half = size * 0.5f;
        int quads = 0;
        for (CreatureDotSource.Dot dot : dots) {
            int base = quads * 4;
            float x = dot.x();
            float y = dot.y();
            float z = dot.z();
            put(positions, base, x - half, y, z - half);
            put(positions, base + 1, x + half, y, z - half);
            put(positions, base + 2, x + half, y, z + half);
            put(positions, base + 3, x - half, y, z + half);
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
