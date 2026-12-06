package com.yumo233.worldbox.client.pixel;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.logging.LogUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.slf4j.Logger;

import com.yumo233.worldbox.Config;
import com.yumo233.worldbox.client.ViewState;
import com.yumo233.worldbox.client.FarTerrainClient;
import com.yumo233.worldbox.client.render.FarSpriteRenderer;
import com.yumo233.worldbox.client.render.ResidentRenderer;
import com.yumo233.worldbox.sandbox.SandboxDimension;

/**
 * 沙盘远景层的像素风管线：<b>低分辨率离屏缓冲 → 最近邻放大 → 调色板量化 + 4x4 抖动</b>。
 *
 * <p>三步和 Ink Studio 的 {@code docs/pixel-look.md} 一一对应（它那边是「低分辨率 WebGL 目标 +
 * {@code image-rendering: pixelated} 放大」，我们这边用 {@link RenderTarget} + 全屏 quad）：</p>
 * <ol>
 *   <li>远景网格按 <b>窗口分辨率 / N</b> 的尺寸画进离屏 {@link RenderTarget}，纹理过滤是 NEAREST；</li>
 *   <li>把它当纹理贴回主画面，一个艺术像素对应屏幕上 N×N 个点，像素格就出现了；</li>
 *   <li>合成时按 {@link SandboxPixelLook} 的规则把颜色压到调色板槽位、按 bayer 阈值抖动。</li>
 * </ol>
 *
 * <p><b>为什么远景能单独走这条路</b>：远景网格是我们自己画的独立网格（{@code FarTerrainClient}），
 * 和区块/实体/第一人称手都不共用状态，换个帧缓冲画一遍就行，不需要把整个世界改成低分辨率。
 * 近景真方块照旧画进主帧缓冲，一点没动。</p>
 *
 * <p><b>遮挡怎么解决</b>：合成时把艺术缓冲里的深度写进 {@code gl_FragDepth}，交给主帧缓冲<b>已经画好的
 * 深度缓冲</b>做比较（LEQUAL + 写深度），于是近景方块天然挡住远景，不用去采样正在写入的主深度纹理
 * （那样会形成采样-写入反馈环）。</p>
 */
@OnlyIn(Dist.CLIENT)
@EventBusSubscriber(modid = com.yumo233.worldbox.WorldBoxMod.MODID, value = Dist.CLIENT)
public final class SandboxPixelRenderer {
    private static final Logger LOGGER = LogUtils.getLogger();

    /**
     * 应急开关：{@code -Dworldbox.sandboxPixelLook.off=true} 时远景层退回改动前的直画路径。
     * 门禁 G23/G24 的「改动前」对照图就是靠它拍的，同一份构建里切换，避免比两个构建。
     *
     * <p>每帧读一次系统属性而不是存成常量：单机里 {@code /worldbox pixel off} 能在不重启客户端的情况下
     * 切回改动前的观感，拍对照图省一次启动。</p>
     */
    public static boolean disabled() {
        return Boolean.getBoolean("worldbox.sandboxPixelLook.off");
    }

    /** 调试输出模式，见 {@code sandbox_post.fsh} 里的 {@code DebugMode}。 */
    public static int debugMode() {
        return Integer.getInteger("worldbox.sandboxPixelLook.debug", 0);
    }

    /**
     * 受光系数的映射窗口，默认是 {@link SandboxPixelLook} 里写死的常量。
     *
     * <p>做成运行期可改（{@code /worldbox pixel shade <min> <max>}）是为了标定：远景网格的
     * 顶点色是「基色 × 明暗」，到底乘出多少只有实测知道，每改一次常量就重启一次客户端太慢。</p>
     */
    public static float shadeMin() {
        return Float.parseFloat(System.getProperty("worldbox.sandboxPixelLook.shadeMin",
                Float.toString(SandboxPixelLook.SHADE_MIN)));
    }

    public static float shadeMax() {
        return Float.parseFloat(System.getProperty("worldbox.sandboxPixelLook.shadeMax",
                Float.toString(SandboxPixelLook.SHADE_MAX)));
    }

    /**
     * 像素风缩放倍数（1..6）。
     *
     * <p>默认跟着视角状态机走：近景 1（基本不糊）、俯瞰 4（粗像素块）。
     * 配置项 {@code client.sandboxPixelScale} 写成 &gt;0 时当手动覆盖用（调试/截图固定档位）。</p>
     */
    public static int scale() {
        int override = Config.SANDBOX_PIXEL_SCALE.getAsInt();
        if (override > 0) {
            return Mth.clamp(override, 1, 6);
        }
        return Mth.clamp(ViewState.get().pixelScale(), 1, 6);
    }

    /** 调色板量化强度：近景 0（原色直出）→ 俯瞰 1（完整量化 + 抖动）。 */
    public static float quantize() {
        return Mth.clamp(ViewState.get().quantize(), 0.0f, 1.0f);
    }

    /**
     * 艺术画面的高度（像素）。LOD 的 bpp 要用它：一个艺术像素覆盖多少方块。
     * 像素风关掉时退回窗口高度（等价于 1 倍缩放）。
     */
    public static int artHeight(Minecraft minecraft) {
        int height = minecraft.getWindow().getHeight();
        if (disabled()) {
            return Math.max(1, height);
        }
        return Math.max(1, Math.round(height / (float) scale()));
    }

    /** 离屏缓冲，尺寸跟着窗口走。 */
    private static RenderTarget art;
    /** 领土层自己的缓冲：量化之后才叠到成品上，半透明王国色不会被调色板吃掉。 */
    private static RenderTarget territory;
    /** 全透明的 1×1 缓冲：精灵层合成时绑给 TerritoryColor，等价于「这一遍不叠领土」。 */
    private static RenderTarget transparentLayer;

    /**
     * 精灵层离屏缓冲：和 {@link #art} 同尺寸、同一套投影，单独画一遍。
     *
     * <p><b>为什么要第二张</b>：影子/房子/树必须落在和地形<b>同一套艺术像素网格</b>上（ADR 0012
     * 决定 1），合成时却不能跟着地形一起量化（决定 3：点与图标不入调色盘）。同一张缓冲做不到
     * 「进去时粗、出来时不量化」，所以精灵单独画一张，合成时 {@code Quantize = 0} 原色叠上去。</p>
     *
     * <p>深度从地形那张 {@code copyDepthFrom} 过来：山能挡住后面的精灵，精灵之间也按深度互相挡；
     * 合成时写进 {@code gl_FragDepth} 的也是这份深度，和主画面里已画的真方块继续比。</p>
     */
    private static RenderTarget spriteArt;

    private static int loggedScreenWidth = -1;
    private static int loggedScreenHeight = -1;
    private static int loggedScale = -1;

    private SandboxPixelRenderer() {
    }

    /** 每帧在 {@code AFTER_ENTITIES} 调。 */
    public static void render(RenderLevelStageEvent event) {
        Minecraft minecraft = Minecraft.getInstance();
        ShaderInstance shader = SandboxPixelShaders.shader();
        ClientLevel level = minecraft.level;
        int screenWidth = minecraft.getWindow().getWidth();
        int screenHeight = minecraft.getWindow().getHeight();
        if (disabled() || shader == null || level == null || !SandboxDimension.isSandbox(level) || !FarTerrainClient.hasMesh()) {
            // 老路径：远景网格直接画进主画面（改动前的行为，一格不差）。
            // 精灵层也跟着直画：pixelScale = 1，尺寸口径退化成「1 设备像素 = 1 艺术像素」，
            // 所以像素风关掉时三档精灵照样对（只是没有像素格）。
            FarTerrainClient.draw(event);
            Vec3 cameraPos = event.getCamera().getPosition();
            Matrix4f modelView = new Matrix4f(event.getModelViewMatrix())
                    .translate((float) -cameraPos.x, (float) -cameraPos.y, (float) -cameraPos.z);
            FarSpriteRenderer.frame(event.getCamera(), modelView,
                    FarTerrainClient.wideProjection(event.getProjectionMatrix()),
                    screenWidth, screenHeight, 1.0f);
            // 居民：中档纸片走同一遍（这里 pixelScale = 1，口径退化成 1 设备像素 = 1 艺术像素），
            // 近景模型的清单也在这里算好，等 AFTER_ENTITIES 的 LOWEST 阶段画主画面
            ResidentRenderer.frame(event.getCamera(), modelView,
                    FarTerrainClient.wideProjection(event.getProjectionMatrix()),
                    screenWidth, screenHeight, 1.0f);
            return;
        }

        int scale = scale();
        int artWidth = Math.max(1, Math.round(screenWidth / (float) scale));
        int artHeight = Math.max(1, Math.round(screenHeight / (float) scale));

        RenderTarget target = ensureTarget(artWidth, artHeight);
        RenderTarget main = minecraft.getMainRenderTarget();
        logResolution(artWidth, artHeight, screenWidth, screenHeight, scale);

        Vec3 cameraPos = event.getCamera().getPosition();
        // 和 FarTerrainClient 里一模一样的视图矩阵：事件给的是「只有旋转」的矩阵，这里补 -相机位置
        Matrix4f modelView = new Matrix4f(event.getModelViewMatrix())
                .translate((float) -cameraPos.x, (float) -cameraPos.y, (float) -cameraPos.z);

        // ---- 第 1 步：远景层画进低分辨率缓冲 ----
        target.setClearColor(0.0F, 0.0F, 0.0F, 0.0F);
        target.clear(Minecraft.ON_OSX);
        target.bindWrite(true);
        // 雾要关掉：position_color 会按 FogStart/FogEnd 把顶点色往雾色上混，
        // 远景层动辄两三百格远，混完就不是「基色 × 明暗」了，量化会认错基色（实测草地灰度掉到 0.55 倍
        // 基色以下，直接卡在色阶最低一档）。像素风本来就是平色块，不需要大气透视。
        float fogStart = RenderSystem.getShaderFogStart();
        float fogEnd = RenderSystem.getShaderFogEnd();
        RenderSystem.setShaderFogStart(1.0E7F);
        RenderSystem.setShaderFogEnd(1.0E7F + 1.0F);
        try {
            // 远景网格的颜色是「基色 × 明暗」，不能被残留的 shader color 再乘一遍，否则量化会认错基色
            RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F);
            FarTerrainClient.drawMeshes(modelView, event.getProjectionMatrix());
            // 领土步骤：填充 / 边界 / 城市光束画进同尺寸的领土缓冲（ADR 0012：远景一切同一套像素网格）
            drawTerritory(modelView, event.getProjectionMatrix(), target);
        } finally {
            RenderSystem.setShaderFogStart(fogStart);
            RenderSystem.setShaderFogEnd(fogEnd);
            main.bindWrite(true);
        }

        // ---- 第 1.5 步：精灵层画进第二张同尺寸缓冲（不量化，合成时原色叠上去）----
        RenderTarget spriteTarget = ensureSpriteTarget(artWidth, artHeight);
        try {
            spriteTarget.setClearColor(0.0F, 0.0F, 0.0F, 0.0F);
            spriteTarget.clear(Minecraft.ON_OSX);
            // 地形的深度搬过来：精灵被山挡住、精灵之间也按深度互相挡（搬运会解绑帧缓冲，所以随后重新 bindWrite）
            spriteTarget.copyDepthFrom(target);
            spriteTarget.bindWrite(true);
            RenderSystem.setShaderFogStart(1.0E7F);
            RenderSystem.setShaderFogEnd(1.0E7F + 1.0F);
            RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F);
            FarSpriteRenderer.frame(event.getCamera(), modelView,
                    FarTerrainClient.wideProjection(event.getProjectionMatrix()),
                    artWidth, artHeight, scale);
            // 居民纸片：和精灵层同一个艺术分辨率缓冲（ADR 0012 / 0015），不许直接画主画面
            ResidentRenderer.frame(event.getCamera(), modelView,
                    FarTerrainClient.wideProjection(event.getProjectionMatrix()),
                    artWidth, artHeight, scale);
        } finally {
            RenderSystem.setShaderFogStart(fogStart);
            RenderSystem.setShaderFogEnd(fogEnd);
            main.bindWrite(true);
        }

        // ---- 第 2 步：最近邻放大 + 量化 + 抖动，贴回主画面；精灵层不量化 ----
        composite(shader, target, artWidth, artHeight, quantize());
        composite(shader, spriteTarget, artWidth, artHeight, 0.0F);
    }

    /**
     * 领土步骤（ADR 0012：领土与地形共用同一套艺术像素网格，不做调色盘量化）。
     *
     * <p>领土画在自己的同尺寸缓冲里，深度从 art RT 拷过来（和远景网格同一个投影，深度可比），
     * 这样既按地形正确遮挡，又能在 {@link #composite} 里<b>量化之后</b>再叠上去 —— 30% 的半透明
     * 王国色如果先混进 art RT 再走调色板，会被最近的调色板槽整个吃掉（俯瞰段实测等于没画）。</p>
     */
    private static void drawTerritory(Matrix4f modelView, Matrix4f baseProjection, RenderTarget artTarget) {
        RenderTarget layer = ensureTerritoryTarget(artTarget.width, artTarget.height);
        layer.setClearColor(0.0F, 0.0F, 0.0F, 0.0F);
        layer.clear(Minecraft.ON_OSX);
        if (!TerritoryArtLayer.artPathActive()) {
            // 像素风关掉（或远景网格没就绪）：art RT 压根不存在，领土交给旧路径。
            artTarget.bindWrite(true);
            return;
        }
        layer.copyDepthFrom(artTarget);
        layer.bindWrite(true);
        try {
            TerritoryArtLayer.render(modelView, baseProjection);
            // 战争层（ADR 0015）：战线 / 血迹 / 行军虚线，同一张领土缓冲、量化之后叠加
            WarArtLayer.render(modelView, baseProjection);
        } finally {
            artTarget.bindWrite(true);
        }
    }

    private static RenderTarget ensureTerritoryTarget(int width, int height) {
        if (territory == null) {
            territory = new TextureTarget(width, height, true, Minecraft.ON_OSX);
        }
        if (territory.width != width || territory.height != height) {
            territory.resize(width, height, Minecraft.ON_OSX);
        }
        return territory;
    }

    /**
     * 一张全透明的 1×1 缓冲（惰性建一次）。{@link #composite} 的精灵层那一遍用它顶替
     * TerritoryColor：着色器最后一行是 {@code territory.rgb + base * (1 - territory.a)}，
     * 采样到 (0,0,0,0) 就正好原样输出 base。
     */
    private static int transparentColorTexture() {
        if (transparentLayer == null) {
            transparentLayer = new TextureTarget(1, 1, false, Minecraft.ON_OSX);
            transparentLayer.setClearColor(0.0F, 0.0F, 0.0F, 0.0F);
            transparentLayer.clear(Minecraft.ON_OSX);
        }
        return transparentLayer.getColorTextureId();
    }

    /**
     * 合成一遍，默认叠领土层（地形那一遍走这个）。
     */
    private static void composite(ShaderInstance shader, RenderTarget target, int artWidth, int artHeight,
                                  float quantizeAmount) {
        composite(shader, target, artWidth, artHeight, quantizeAmount, true);
    }

    /**
     * 合成一遍。{@code withTerritory = false} 是精灵层那一遍：精灵本来就是原色直出（量化只作用于
     * 地形），领土再叠一次会把房子/树也染上王国色，破坏贴图原色 —— G65 就是按贴图原色（红烟囱
     * (160,4,30)、树干棕 (102,33,19)）量的，染过就量不出来。所以那一遍绑一张全透明的 1×1 缓冲，
     * shader 里 {@code territory.rgb + base * (1 - territory.a)} 退化成恒等。
     */
    private static void composite(ShaderInstance shader, RenderTarget target, int artWidth, int artHeight,
                                  float quantizeAmount, boolean withTerritory) {
        shader.setSampler("ArtColor", target.getColorTextureId());
        shader.setSampler("ArtDepth", target.getDepthTextureId());
        // 领土层（没建过就绑纹理 0 会采到白，等于给全屏刷白，所以必须有就用、没有就绑空纹理；
        // 精灵层那一遍绑透明缓冲，等价于这遍不叠领土）
        shader.setSampler("TerritoryColor", withTerritory && territory != null
                ? territory.getColorTextureId() : transparentColorTexture());
        shader.safeGetUniform("ArtSize").set((float) artWidth, (float) artHeight);
        shader.safeGetUniform("DebugMode").set(debugMode());
        // 0 = 不量化直出原色（近景 / 精灵层），1 = 完整调色板量化 + 抖动（俯瞰的地形）。端点与交付 A 一致。
        shader.safeGetUniform("Quantize").set(quantizeAmount);
        shader.safeGetUniform("ShadeMin").set(shadeMin());
        shader.safeGetUniform("ShadeMax").set(shadeMax());

        RenderSystem.disableScissor();
        RenderSystem.disableBlend();
        RenderSystem.disableCull();
        RenderSystem.enableDepthTest();
        RenderSystem.depthMask(true);
        RenderSystem.depthFunc(GL11.GL_LEQUAL);

        shader.apply();
        try {
            BufferBuilder builder = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION);
            builder.addVertex(-1.0F, -1.0F, 0.0F);
            builder.addVertex(1.0F, -1.0F, 0.0F);
            builder.addVertex(1.0F, 1.0F, 0.0F);
            builder.addVertex(-1.0F, 1.0F, 0.0F);
            BufferUploader.draw(builder.buildOrThrow());
        } finally {
            shader.clear();
        }

        // 交还给后面的渲染阶段：深度照旧、剔除开回来、混合关着（MC 的默认状态）
        RenderSystem.enableCull();
        RenderSystem.disableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.depthFunc(GL11.GL_LEQUAL);
        RenderSystem.depthMask(true);
    }

    /** 精灵层缓冲：和地形缓冲同尺寸，深度也要（copyDepthFrom + 合成时写 gl_FragDepth）。 */
    private static RenderTarget ensureSpriteTarget(int width, int height) {
        if (spriteArt == null) {
            spriteArt = new TextureTarget(width, height, true, Minecraft.ON_OSX);
        }
        if (spriteArt.width != width || spriteArt.height != height) {
            spriteArt.resize(width, height, Minecraft.ON_OSX);
        }
        return spriteArt;
    }

    private static RenderTarget ensureTarget(int width, int height) {
        if (art == null) {
            // useDepth = true：合成时要用它的深度给远景层遮挡。
            // 用 TextureTarget 而不是裸 RenderTarget —— 1.21.1 里 RenderTarget 是抽象类。
            // 颜色纹理默认就是 NEAREST 过滤（放大不糊），深度是 DEPTH_COMPONENT32F，可以当纹理采样。
            art = new TextureTarget(width, height, true, Minecraft.ON_OSX);
        }
        if (art.width != width || art.height != height) {
            art.resize(width, height, Minecraft.ON_OSX);
        }
        return art;
    }

    /** G19：窗口或缩放一变就打一行，形如 {@code sandbox art 341x192 from 1024x576 scale 3}。 */
    private static void logResolution(int artWidth, int artHeight, int screenWidth, int screenHeight, int scale) {
        if (screenWidth == loggedScreenWidth && screenHeight == loggedScreenHeight && scale == loggedScale) {
            return;
        }
        loggedScreenWidth = screenWidth;
        loggedScreenHeight = screenHeight;
        loggedScale = scale;
        LOGGER.info("[worldbox] sandbox art {}x{} from {}x{} scale {}", artWidth, artHeight, screenWidth, screenHeight, scale);
    }

    /** 世界卸载时释放离屏缓冲（约 0.5 MB，不释放也不会出事，但没必要留着）。 */
    @SubscribeEvent
    public static void onLevelUnload(LevelEvent.Unload event) {
        if (event.getLevel().isClientSide()) {
            reset();
        }
    }

    /** 世界卸载时释放离屏缓冲。 */
    public static void reset() {
        if (art != null) {
            art.destroyBuffers();
            art = null;
        }
        if (spriteArt != null) {
            spriteArt.destroyBuffers();
            spriteArt = null;
        }
        if (territory != null) {
            territory.destroyBuffers();
            territory = null;
        }
        if (transparentLayer != null) {
            transparentLayer.destroyBuffers();
            transparentLayer = null;
        }
        loggedScreenWidth = -1;
        loggedScreenHeight = -1;
        loggedScale = -1;
        // 居民层的纸片显卡缓冲和外观缓存也跟着扔（下一次 frame 重建）
        ResidentRenderer.reset();
    }
}
