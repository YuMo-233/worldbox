package com.yumo233.worldbox.client.ui;


import java.nio.ByteBuffer;

import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;

import com.yumo233.worldbox.Config;
import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.client.IrisCompat;
import com.yumo233.worldbox.client.ViewState;
import com.yumo233.worldbox.far.FarGeometry;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.sandbox.SandboxDimension;

import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.LayeredDraw;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

/**
 * 光影包启用时的国界 / 领土填色屏幕层路径（Item 384 Phase D）。
 *
 * <p>Iris 会替换原版 core shader（{@code GameRenderer.getPositionColorShader} 等），
 * 世界层里用原版 POSITION_COLOR 画的疆域线在光影下会变成近黑线，填色四边形也进不了
 * 最终画面（P1 直接让整条像素管线停了，领土层于是整片消失）。这里不再和光影争世界层：
 * 在 {@code AFTER_LEVEL} 收一次主帧颜色 / 深度对应的矩阵与深度缓冲，到 GUI 层用
 * {@code RenderType.gui()}（GUI shader，光影包不接手）把同一份 {@link FarGeometry}
 * 逐顶点投到屏幕坐标画出来，颜色仍取 {@link MapLayerColors} 那一张表；遮挡用主帧
 * 深度缓冲逐顶点比对，避免穿山。发光另走一层 additive 的 GUI RenderType，强度由
 * {@link Config#IRIS_TERRITORY_GLOW} 控制（默认 0.25，0 = 关）。</p>
 *
 * <p>无光影时 {@link #active()} 为 false，本类不画任何东西，旧世界层路径原样保留；
 * 光影下旧世界层路径在 {@link TerritoryOverlayRenderer} 入口让位（否则叠两遍）。</p>
 */
@OnlyIn(Dist.CLIENT)
@EventBusSubscriber(modid = WorldBoxMod.MODID, value = Dist.CLIENT)
public final class IrisTerritoryOverlay implements LayeredDraw.Layer {

    public static final ResourceLocation LAYER_ID =
            ResourceLocation.fromNamespaceAndPath(WorldBoxMod.MODID, "iris_territory");

    /** additive 发光层的顶点色 alpha 上限（乘上配置强度）。 */
    private static final int GLOW_ALPHA = 110;
    /** 发光把边线颜色往白里提的比例：只提亮不换色相。 */
    private static final float GLOW_BRIGHTEN = 0.35F;
    /** 深度比较容差（NDC z，0..1）：给同一张贴地几何和高低起伏留一点余量。 */
    private static final float DEPTH_BIAS = 0.0015F;
    /** 边界顶点 alpha 判定（填充 ART_ALPHA=140 / 边界 BORDER_ALPHA=190）：只给边界叠发光。 */
    private static final int BORDER_ALPHA_MIN = 180;
    /**
     * 俯瞰段屏幕层填充 alpha 的缩放（只作用于 fill 顶点，边界/发光不动）。
     *
     * <p>ART_ALPHA=140 的填充盖在光影压暗过的地形上会把地形明暗对比压掉 55%，实测把
     * {@code edge_density} 从 0.0235 压到 0.0198（判据写死 0.02）——地形在领土里几乎看不见起伏。
     * 世界层画法没有这个问题（它在光影后处理之前就混进画面），所以只在屏幕层这里把填充放淡。</p>
     */
    private static final float OVERVIEW_FILL_ALPHA_SCALE = 0.70F;

    private static final Matrix4f VIEW = new Matrix4f();
    private static final Matrix4f PROJ = new Matrix4f();
    private static final Vector4f SCRATCH = new Vector4f();
    private static final float[] SX = new float[4];
    private static final float[] SY = new float[4];
    private static final float[] NDCZ = new float[4];

    private static float[] depth;
    private static int depthWidth;
    private static int depthHeight;
    private static double frameCameraY;
    private static boolean frameReady;
    private static long lastLogAt;
    /** 深度回读节流：整帧 float 深度回读很贵，每 200ms 取一次（近景镜头动，够用）。 */
    private static final long DEPTH_READ_INTERVAL_MS = 200L;
    private static long depthReadAt;

    /** 基础层：GUI shader（光影不接管）+ 普通半透明 + 不测深度（遮挡在 CPU 侧算，见 unoccluded）。 */
    private static final RenderType BASE_TYPE = RenderType.create(
            "worldbox_iris_territory_base",
            DefaultVertexFormat.POSITION_COLOR,
            VertexFormat.Mode.QUADS,
            2048,
            false,
            false,
            RenderType.CompositeState.builder()
                    .setShaderState(RenderStateShard.RENDERTYPE_GUI_SHADER)
                    .setTransparencyState(RenderStateShard.TRANSLUCENT_TRANSPARENCY)
                    .setCullState(RenderStateShard.NO_CULL)
                    .setWriteMaskState(RenderStateShard.COLOR_WRITE)
                    .setDepthTestState(RenderStateShard.NO_DEPTH_TEST)
                    .createCompositeState(false));

    private static final RenderType GLOW_TYPE = RenderType.create(
            "worldbox_iris_territory_glow",
            DefaultVertexFormat.POSITION_COLOR,
            VertexFormat.Mode.QUADS,
            1536,
            false,
            false,
            RenderType.CompositeState.builder()
                    .setShaderState(RenderStateShard.RENDERTYPE_GUI_SHADER)
                    .setTransparencyState(RenderStateShard.ADDITIVE_TRANSPARENCY)
                    .setCullState(RenderStateShard.NO_CULL)
                    .setWriteMaskState(RenderStateShard.COLOR_WRITE)
                    .setDepthTestState(RenderStateShard.NO_DEPTH_TEST)
                    .createCompositeState(false));

    private IrisTerritoryOverlay() {}

    public static void register(IEventBus modBus) {
        modBus.addListener(IrisTerritoryOverlay::onRegisterGuiLayers);
    }

    public static void onRegisterGuiLayers(RegisterGuiLayersEvent event) {
        // 必须压在最底：名牌与 AUI HUD 都比它晚注册 / 晚画，盖在领土上面。
        event.registerBelowAll(LAYER_ID, new IrisTerritoryOverlay());
    }

    /** 屏幕层路径是否该接手：只有光影真在跑 + 开关没关 + 人在沙盘里。 */
    public static boolean active() {
        if (!IrisCompat.active()) {
            return false;
        }
        if (!Config.IRIS_TERRITORY_SCREEN_SPACE.get()) {
            return false;
        }
        Minecraft minecraft = Minecraft.getInstance();
        return minecraft.level != null && SandboxDimension.isSandbox(minecraft.level);
    }

    @SubscribeEvent
    public static void onRenderLevelStage(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_LEVEL) {
            return;
        }
        if (!active()) {
            frameReady = false;
            return;
        }
        SimSnapshot snapshot = SimClientState.snapshot();
        if (snapshot == null || !snapshot.territory()) {
            frameReady = false;
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        int w = minecraft.getMainRenderTarget().width;
        int h = minecraft.getMainRenderTarget().height;
        if (w <= 0 || h <= 0) {
            frameReady = false;
            return;
        }
        Vec3 cam = event.getCamera().getPosition();
        VIEW.set(event.getModelViewMatrix()).translate((float) -cam.x, (float) -cam.y, (float) -cam.z);
        PROJ.set(event.getProjectionMatrix());
        frameCameraY = cam.y;
        if (depth == null || depth.length != w * h) {
            depth = new float[w * h];
        }
        long now = System.currentTimeMillis();
        boolean shouldRead = now - depthReadAt >= DEPTH_READ_INTERVAL_MS;
        if (!shouldRead && depthWidth == w && depthHeight == h) {
            // 回读节流期间：矩阵照收，深度沿用上一次（只影响遮挡精度，不影响画不画）
            depthWidth = w;
            depthHeight = h;
            frameReady = true;
            return;
        }
        ByteBuffer pixels = BufferUtils.createByteBuffer(w * h * 4);
        GL11.glReadPixels(0, 0, w, h, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, pixels);
        pixels.asFloatBuffer().get(depth);
        depthWidth = w;
        depthHeight = h;
        depthReadAt = now;
        frameReady = true;
    }

    @Override
    public void render(GuiGraphics graphics, DeltaTracker deltaTracker) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.screen != null || !active() || !frameReady || depth == null) {
            return;
        }
        SimSnapshot snapshot = SimClientState.snapshot();
        if (snapshot == null || !snapshot.territory()) {
            return;
        }
        TerritoryClaim claim = TerritoryOverlayRenderer.claimFor(snapshot, MapLayerColors.current(snapshot));
        if (claim == null) {
            return;
        }
        boolean overview = ViewState.get().progress() >= 0.5F;
        FarGeometry geometry = overview ? claim.artGeometry() : claim.outlineGeometry();
        if (geometry == null || geometry.quadCount() == 0) {
            return;
        }
        float glowStrength = (float) Math.max(0.0, Math.min(1.0, Config.IRIS_TERRITORY_GLOW.get()));
        float alphaScale = overview ? 1.0F
                : TerritoryOverlayRenderer.lineOpacity(minecraft, frameCameraY);
        int guiWidth = minecraft.getWindow().getGuiScaledWidth();
        int guiHeight = minecraft.getWindow().getGuiScaledHeight();
        if (guiWidth <= 0 || guiHeight <= 0) {
            return;
        }

        MultiBufferSource.BufferSource buffers = graphics.bufferSource();
        // 共享 ByteBufferBuilder 同一时刻只能有一个在 building 的 BufferBuilder：
        // 不能同时 getBuffer(BASE_TYPE) 与 getBuffer(GLOW_TYPE) 再交错加顶点（第二次 getBuffer 会把前一个 end 掉，
        // 再加顶点就 "Not building!" 崩溃）。所以先画基础层并 flush，再拿发光层画第二遍。
        int[] borderQuads = new int[geometry.quadCount()];
        VertexConsumer base = buffers.getBuffer(BASE_TYPE);
        Matrix4f pose = graphics.pose().last().pose();
        float[] positions = geometry.positions;
        int[] colors = geometry.colors;
        int[] quadVerts = geometry.quadVerts;
        int quads = geometry.quadCount();
        int drawn = 0;
        int borderDrawn = 0;

        try {
            graphics.setColor(1.0F, 1.0F, 1.0F, 1.0F);
            for (int q = 0; q < quads; q++) {
                int baseIndex = q * 4;
                boolean anyVisible = false;
                float midZ = 0.0F;
                for (int i = 0; i < 4; i++) {
                    int v = quadVerts[baseIndex + i];
                    SCRATCH.set(positions[v * 3], positions[v * 3 + 1], positions[v * 3 + 2], 1.0F)
                            .mul(VIEW).mul(PROJ);
                    float w = SCRATCH.w;
                    if (Math.abs(w) < 1.0E-6F) {
                        anyVisible = false;
                        break;
                    }
                    float ndcX = SCRATCH.x / w;
                    float ndcY = SCRATCH.y / w;
                    float ndcZ = SCRATCH.z / w;
                    SX[i] = (ndcX * 0.5F + 0.5F) * guiWidth;
                    SY[i] = (1.0F - (ndcY * 0.5F + 0.5F)) * guiHeight;
                    NDCZ[i] = ndcZ * 0.5F + 0.5F;
                    midZ += NDCZ[i];
                    if (unoccluded(ndcX, ndcY, NDCZ[i])) {
                        anyVisible = true;
                    }
                    if (i == 3 && !anyVisible) {
                        // 四角都被挡时再看一眼格心，避免细边线整条被抠掉
                        float cx = (SX[0] + SX[1] + SX[2] + SX[3]) * 0.25F;
                        float cy = (SY[0] + SY[1] + SY[2] + SY[3]) * 0.25F;
                        float ndcMidX = cx / guiWidth * 2.0F - 1.0F;
                        float ndcMidY = 1.0F - cy / guiHeight * 2.0F;
                        anyVisible = unoccluded(ndcMidX, ndcMidY, midZ * 0.25F);
                    }
                }
                if (!anyVisible) {
                    continue;
                }
                drawn++;
                for (int i = 0; i < 4; i++) {
                    int c = colors[quadVerts[baseIndex + i]];
                    int rawA = (c >>> 24) & 0xFF;
                    float scale = alphaScale;
                    if (overview && rawA < BORDER_ALPHA_MIN) {
                        scale *= OVERVIEW_FILL_ALPHA_SCALE;
                    }
                    int a = (int) (rawA * scale);
                    base.addVertex(pose, SX[i], SY[i], 0.0F)
                            .setColor(c & 0xFF, (c >> 8) & 0xFF, (c >> 16) & 0xFF, a);
                }
                int firstColor = colors[quadVerts[baseIndex]];
                int firstAlpha = (firstColor >>> 24) & 0xFF;
                if (firstAlpha >= BORDER_ALPHA_MIN) {
                    borderQuads[borderDrawn++] = q;
                }
            }
            graphics.flush();
            if (glowStrength > 0.0F && borderDrawn > 0) {
                // 第二遍：发光层（additive），只有首顶点 alpha 到边界阈值（140/190）的边界四边形才叠。
                VertexConsumer glow = buffers.getBuffer(GLOW_TYPE);
                int glowAlpha = Math.max(0, Math.min(255, Math.round(GLOW_ALPHA * glowStrength)));
                for (int bq = 0; bq < borderDrawn; bq++) {
                    int baseIndex = borderQuads[bq] * 4;
                    boolean ok = true;
                    for (int i = 0; i < 4; i++) {
                        int v = quadVerts[baseIndex + i];
                        SCRATCH.set(positions[v * 3], positions[v * 3 + 1], positions[v * 3 + 2], 1.0F)
                                .mul(VIEW).mul(PROJ);
                        float w = SCRATCH.w;
                        if (Math.abs(w) < 1.0E-6F) {
                            ok = false;
                            break;
                        }
                        float ndcX = SCRATCH.x / w;
                        float ndcY = SCRATCH.y / w;
                        SX[i] = (ndcX * 0.5F + 0.5F) * guiWidth;
                        SY[i] = (1.0F - (ndcY * 0.5F + 0.5F)) * guiHeight;
                    }
                    if (!ok) {
                        continue;
                    }
                    for (int i = 0; i < 4; i++) {
                        int c = colors[quadVerts[baseIndex + i]];
                        int r = c & 0xFF;
                        int g = (c >> 8) & 0xFF;
                        int b = (c >> 16) & 0xFF;
                        int gr = r + Math.round((255 - r) * GLOW_BRIGHTEN);
                        int gg = g + Math.round((255 - g) * GLOW_BRIGHTEN);
                        int gb = b + Math.round((255 - b) * GLOW_BRIGHTEN);
                        glow.addVertex(pose, SX[i], SY[i], 0.0F).setColor(gr, gg, gb, glowAlpha);
                    }
                }
                graphics.flush();
            }
            long now = System.currentTimeMillis();
            if (now - lastLogAt >= 1000L) {
                lastLogAt = now;
                WorldBoxMod.LOGGER.info("[iris-territory] screen=true mode={} quads={} drawn={} borderGlow={} glow={} gui={}x{} depth={}x{}",
                        overview ? "fill+border" : "border", quads, drawn, borderDrawn,
                        String.format(java.util.Locale.ROOT, "%.2f", glowStrength),
                        guiWidth, guiHeight, depthWidth, depthHeight);
            }
        } finally {
            graphics.setColor(1.0F, 1.0F, 1.0F, 1.0F);
        }
    }

    /** 投到屏幕上的点是否没被主帧里的地形挡住（采样主帧深度缓冲）。 */
    private static boolean unoccluded(float ndcX, float ndcY, float depthValue) {
        if (depth == null || depthWidth <= 0 || depthHeight <= 0) {
            return true;
        }
        int px = (int) Math.round((ndcX * 0.5F + 0.5F) * (depthWidth - 1));
        int py = (int) Math.round((ndcY * 0.5F + 0.5F) * (depthHeight - 1));
        if (px < 0 || px >= depthWidth || py < 0 || py >= depthHeight) {
            return true;
        }
        float stored = depth[py * depthWidth + px];
        if (stored <= 1.0E-5F || stored >= 0.99999F) {
            // 深度纹理不可用 / 空背景：宁可不挡，也别把整层吞掉
            return true;
        }
        return depthValue <= stored + DEPTH_BIAS;
    }

    /** 探针 / 门禁：当前帧的深度缓冲是否捕获成功。 */
    public static boolean frameReady() {
        return frameReady;
    }
}
