package com.yumo233.worldbox.client.pixel;

import java.util.Locale;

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
import com.yumo233.worldbox.build.CityPlots;
import com.yumo233.worldbox.client.IrisCompat;
import com.yumo233.worldbox.client.ViewState;
import com.yumo233.worldbox.client.ViewFx;
import com.yumo233.worldbox.client.FarTerrainClient;
import com.yumo233.worldbox.client.render.FarSpriteRenderer;
import com.yumo233.worldbox.client.postfx.PostFxState;
import com.yumo233.worldbox.client.render.ResidentRenderer;
import com.yumo233.worldbox.client.render.WaterfallRenderer;
import com.yumo233.worldbox.client.ui.OverviewTilt;
import com.yumo233.worldbox.client.ui.SimClientState;
import com.yumo233.worldbox.far.OceanPlane;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sandbox.SandboxParams;
import org.joml.Vector3f;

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
     * <p>Item 384：Iris 光影包在用时同样退回旧路径 —— 自绘 / 像素 / 过渡 shader 会和 Iris 合成
     * 打架，而旧路径里的远景 / 精灵 / 纸片层各自被 {@code IrisCompat.active()} 挡掉，
     * 最后就是「不画自绘、原版地形交给 Iris 受光」。</p>
     *
     * <p>Item 446 拆分单：像素化后处理总开关 {@code client.pixelPostFx}（Config.PIXEL_POST_FX，默认开）
     * 关掉时也走这里 —— 不开光影时回到无像素风的直画路径；光影下的像素后处理改由后期链的
     * 最后一遍负责（见 {@code PostFxLayer} 的 Pixelate uniform），那条路在光影处理完画面之后接入。</p>
     *
     * <p>每帧读一次系统属性而不是存成常量：单机里 {@code /worldbox debug pixel off} 能在不重启客户端的情况下
     * 切回改动前的观感，拍对照图省一次启动。</p>
     */
    public static boolean disabled() {
        return Boolean.getBoolean("worldbox.sandboxPixelLook.off") || IrisCompat.active()
                || !Config.PIXEL_POST_FX.get();
    }

    /** 调试输出模式，见 {@code sandbox_post.fsh} 里的 {@code DebugMode}。 */
    public static int debugMode() {
        return Integer.getInteger("worldbox.sandboxPixelLook.debug", 0);
    }

    /**
     * 受光系数的映射窗口，默认是 {@link SandboxPixelLook} 里写死的常量。
     *
     * <p>做成运行期可改（{@code /worldbox debug pixel shade <min> <max>}）是为了标定：远景网格的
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
    /** Item 384 Phase B：云影图（512×512 可平铺 3 阶值噪声，R 通道）。-1 = 还没烘。 */
    private static int cloudTexture = -1;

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
    private static int loggedBoardSize = -1;

    /** 像素档位状态机（只在客户端渲染线程上用，单线程，不加锁）。 */
    private static final PixelBand.Tracker BAND = new PixelBand.Tracker();

    /** 最近一帧的像素档位读数；{@code /worldbox view pixel} 和门禁 D 读它。还没渲染过是 null。 */
    private static Readout lastReadout;

    /**
     * 一帧的像素档位读数（{@code /worldbox view pixel}）。
     *
     * @param band          当前档位（NEAR / MID / FAR）
     * @param viewHalfHeight 正交视野半高 vhh（世界格）
     * @param worldLocked   这一帧画布是不是「跟世界锁死」（宽高 = 地图格数）
     * @param canvasWidth   画布宽（像素）
     * @param canvasHeight  画布高（像素）
     * @param pixelsPerCell 一格在屏幕上投影像素数（&lt; 1 说明一格还不到一个屏幕像素）
     * @param smooth        是否改成了平滑采样（最远段 + 一格不足 1 像素）
     * @param sprites       精灵层这一帧画不画（最远段不画）
     */
    public record Readout(PixelBand.Band band, double viewHalfHeight, boolean worldLocked,
                          int canvasWidth, int canvasHeight, double pixelsPerCell,
                          boolean smooth, boolean sprites) {
        /** 一行中文读数（门禁 D 直接 grep 这一行）。 */
        public String describe() {
            return String.format(java.util.Locale.ROOT,
                    "像素档位 %s(%s) vhh=%.1f 画布=%dx%d 一格投影=%.3fpx 平滑采样=%s 精灵=%s 世界锁死=%s",
                    band.cn(), band.id(), viewHalfHeight, canvasWidth, canvasHeight, pixelsPerCell,
                    smooth ? "开" : "关", sprites ? "画" : "不画", worldLocked ? "是" : "否");
        }
    }

    /** 最近一帧的像素档位读数（还没渲染过返回 {@code null}）。 */
    public static Readout readout() {
        return lastReadout;
    }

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
            BAND.reset();
            lastReadout = null;
            FarTerrainClient.draw(event);
            Vec3 cameraPos = event.getCamera().getPosition();
            Matrix4f modelView = new Matrix4f(event.getModelViewMatrix())
                    .translate((float) -cameraPos.x, (float) -cameraPos.y, (float) -cameraPos.z);
            FarSpriteRenderer.frame(event.getCamera(), modelView,
                    FarTerrainClient.wideProjection(event.getProjectionMatrix()),
                    screenWidth, screenHeight, 1.0f);
            // 居民：本层只算三档统计（手搓纸片人形层已删，见 Item 526）。
            // 近景由原版实体渲染器画，远处由 FAR 像素点层画。
            ResidentRenderer.frame(screenWidth, screenHeight);
            return;
        }

        SandboxPixelShaders.syncUniforms(shader);

        // ---- 像素档位（纯函数 + 迟滞，见 PixelBand）：按正交视野半高切近 / 中远 / 最远 ----
        double viewHalfHeight = FarTerrainClient.viewHalfHeight(minecraft);
        PixelBand.Band band = BAND.update(viewHalfHeight,
                Config.PIXEL_BAND_NEAR_MAX.get(),
                Config.PIXEL_BAND_MID_MAX.get(),
                Config.PIXEL_BAND_HYSTERESIS.get());
        int boardSize = FarTerrainClient.boardSize();
        // 高度图还没到时（boardSize = 0）先按屏幕画布凑一帧，别拿 0×0 去建缓冲
        boolean worldLocked = PixelBand.worldLocked(band) && boardSize > 0;
        double pixelsPerCell = PixelBand.pixelsPerCell(screenHeight, viewHalfHeight);
        boolean smooth = PixelBand.smooth(band, pixelsPerCell);
        boolean sprites = PixelBand.spritesVisible(band);
        int artScale = scale();
        int artWidth;
        int artHeight;
        if (worldLocked) {
            // 中远 / 最远段：画布跟世界锁死 —— 宽高 = 地图格数，一格一个画布像素
            artWidth = PixelBand.worldLockedCanvas(boardSize);
            artHeight = artWidth;
        } else {
            // 近段（以及高度图没就绪的帧）：画布 = 屏幕分辨率 / 缩放，和改动前一致
            artWidth = PixelBand.screenCanvas(screenWidth, artScale);
            artHeight = PixelBand.screenCanvas(screenHeight, artScale);
        }
        lastReadout = new Readout(band, viewHalfHeight, worldLocked, artWidth, artHeight,
                pixelsPerCell, smooth, sprites);

        // Item 225：远景/正交模式诊断行（判据靠它确认「这一帧确实是远景，不是拿近景帧冒充」）。
        // 每 5 秒最多打一条，形如 [far-view] mode=ortho dist=<相机离海平面高度> band=<档> vhh=<正交视野半高>。
        logFarView(minecraft, band, viewHalfHeight);

        // Item 297：比例读数 —— 判据 ① 读它量「房宽 vs 人高」的像素比。
        logScale(minecraft, band, worldLocked, pixelsPerCell);
        // Item 225：把灾害圆盘投影成屏幕矩形打一行 [disaster-region]（判据读它当采样区）。
        // 用这一帧真正的相机 / 投影矩阵（和画远景同一套），所以采样区是程序算的、不是写死的。
        {
            Vec3 camPos = event.getCamera().getPosition();
            Matrix4f drModelView = new Matrix4f(event.getModelViewMatrix())
                    .translate((float) -camPos.x, (float) -camPos.y, (float) -camPos.z);
            logDisasterRegion(event.getProjectionMatrix(), drModelView, screenWidth, screenHeight);
        }

        RenderTarget target = ensureTarget(artWidth, artHeight);
        // 一格投影不足 1 个屏幕像素时改平滑采样（最远段）：再按最近邻画只会抖成噪点
        applySmooth(target, smooth);
        RenderTarget main = minecraft.getMainRenderTarget();
        logResolution(artWidth, artHeight, screenWidth, screenHeight, artScale, band, worldLocked);

        Vec3 cameraPos = event.getCamera().getPosition();
        // 和 FarTerrainClient 里一模一样的视图矩阵：事件给的是「只有旋转」的矩阵，这里补 -相机位置
        Matrix4f modelView = new Matrix4f(event.getModelViewMatrix())
                .translate((float) -cameraPos.x, (float) -cameraPos.y, (float) -cameraPos.z);
        // 世界锁死时换成「正北朝上、纵向正好覆盖整张棋盘」的视图 / 投影：画布内容和相机 yaw 解耦，
        // 相机平移 / 旋转 / 缩放只影响合成时的采样（见 sandbox_post.fsh 的 WorldLocked 分支）。
        Matrix4f canvasView = modelView;
        Matrix4f canvasProjection = event.getProjectionMatrix();
        LockedUv locked = null;
        if (worldLocked) {
            canvasView = FarTerrainClient.boardView((float) cameraPos.y, boardSize);
            canvasProjection = FarTerrainClient.boardProjection(boardSize);
            float yaw = (float) Math.toRadians(event.getCamera().getYRot());
            Vector3f look = event.getCamera().getLookVector();
            float cameraPitch = (float) Math.toDegrees(Math.asin(Mth.clamp(-look.y(), -1.0F, 1.0F)));
            // 倾角生效时相机不再正俯：屏幕纵向按 1/sin(pitch) 拉伸，并沿 dirUp 平移 (camY-海面)*cot(pitch)。
            // 参考平面取盘外海面高度，画布边缘才和主画面里的海面「回」字环对齐。
            float planeY = OceanPlane.height(FarTerrainClient.seaLevel());
            locked = new LockedUv((float) cameraPos.x, (float) cameraPos.z,
                    Mth.cos(yaw), Mth.sin(yaw),
                    FarTerrainClient.viewHalfHeight(minecraft),
                    screenWidth / (float) screenHeight,
                    0.0F, 0.0F, (float) boardSize, (float) boardSize,
                    OverviewTilt.lockedUpScale(cameraPitch),
                    OverviewTilt.lockedUpShift(cameraPitch, (float) cameraPos.y, planeY));
        }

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
            if (worldLocked) {
                // 画布只有棋盘那么大：只画棋盘内的地形，海面「回」字环整块在棋盘外，留给主画面
                FarTerrainClient.drawBoardTerrain(canvasView, canvasProjection);
            } else {
                // Item 422：近景画布一格才 ~0.4 艺术像素，水方块亚像素会随机掉格，直边水带
                // 碎成断段。给水格屏幕外扩 0.35 艺术像素（小于中缝采样块到环带的 1 格距离，
                // 不侵入中缝），让水带盖满、覆盖确定。世界锁死档不外扩（上分支），mid/far 零回归。
                float waterPad = 0.35F;
                FarTerrainClient.drawMeshes(canvasView, canvasProjection,
                        2.0F * waterPad / artWidth, 2.0F * waterPad / artHeight);
            }
            // 领土步骤：填充 / 边界 / 城市光束画进同尺寸的领土缓冲（ADR 0012：远景一切同一套像素网格）
            drawTerritory(canvasView, canvasProjection, target);
        } finally {
            RenderSystem.setShaderFogStart(fogStart);
            RenderSystem.setShaderFogEnd(fogEnd);
            main.bindWrite(true);
        }

        // 居民层跟着精灵层用同一套投影（世界锁死时是棋盘投影，否则是远景宽的投影）
        Matrix4f residentProjection = worldLocked
                ? canvasProjection
                : FarTerrainClient.wideProjection(event.getProjectionMatrix());

        // ---- 第 1.5 步：精灵层画进第二张同尺寸缓冲（不量化，合成时原色叠上去）----
        // 最远段整层不画（工单 §3）：一格还不到一个屏幕像素，精灵除了脏点什么都留不下
        RenderTarget spriteTarget = null;
        PixelDotLayer.Result farDots = null;
        if (sprites) {
            spriteTarget = ensureSpriteTarget(artWidth, artHeight);
            try {
                spriteTarget.setClearColor(0.0F, 0.0F, 0.0F, 0.0F);
                spriteTarget.clear(Minecraft.ON_OSX);
                // 地形的深度搬过来：精灵被山挡住、精灵之间也按深度互相挡（搬运会解绑帧缓冲，所以随后重新 bindWrite）
                spriteTarget.copyDepthFrom(target);
                spriteTarget.bindWrite(true);
                RenderSystem.setShaderFogStart(1.0E7F);
                RenderSystem.setShaderFogEnd(1.0E7F + 1.0F);
                RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F);
                if (worldLocked) {
                    // 世界锁死画布：精灵按 yaw=180 的世界轴摆（画布是正北朝上的地图），几何尺寸天生
                    // 1 格 = 1 画布像素。但精灵着色器的 px 公式是透视形（Anchor.w × PixelsPerBlock ÷ 距离），
                    // 正交画布要让它算出「画布像素」就得把 PixelsPerBlock 填成相机离地高度 ——
                    // 棋盘中心处 dist ≈ 相机高度，px 正好等于世界格数（画布像素）。
                    float cameraHeight = (float) (viewHalfHeight
                            / Math.tan(Math.toRadians(FarTerrainClient.fovY(minecraft)) * 0.5));
                    FarSpriteRenderer.frame(event.getCamera(), canvasView, canvasProjection,
                            artWidth, artHeight, (float) pixelsPerCell, 180.0F, cameraHeight);
                } else {
                    FarSpriteRenderer.frame(event.getCamera(), modelView,
                            FarTerrainClient.wideProjection(event.getProjectionMatrix()),
                            artWidth, artHeight, artScale);
                }
                // 居民：和精灵层同一个艺术分辨率口径算三档统计；人形 quad 已删（Item 526）。
                ResidentRenderer.frame(artWidth, artHeight);
                // 中景档的居民 = 纯图标点：复用 FAR 点层，一人一个画布像素方块（不再手填 UV / 手抄变换）。
                // 近景半径内的人是真实体（原版模型），按近景半径跳过，点不盖人。
                PixelDotLayer.Result icons = PixelDotLayer.render(
                        worldLocked ? canvasView : modelView, residentProjection,
                        worldLocked ? pixelsPerCell : artScale,
                        event.getCamera().getPosition(), ResidentRenderer.nearRadiusBlocks());
                ResidentRenderer.noteIconDots(icons.residentDots());
            } finally {
                RenderSystem.setShaderFogStart(fogStart);
                RenderSystem.setShaderFogEnd(fogEnd);
                main.bindWrite(true);
            }
        } else if (worldLocked) {
            // Item 297：最远段也走像素管线 —— 居民与城市画成 1x1 / 2x2 画布像素的点，
            // 画进同一张精灵缓冲（合成时 Quantize=0，原色直出），不再直画主画面。
            // 以前这里直画居民纸片：位置错位、不进像素管线，而且最远段没有城市点，
            // 就成了「有人没房」。
            spriteTarget = ensureSpriteTarget(artWidth, artHeight);
            try {
                spriteTarget.setClearColor(0.0F, 0.0F, 0.0F, 0.0F);
                spriteTarget.clear(Minecraft.ON_OSX);
                spriteTarget.copyDepthFrom(target);
                spriteTarget.bindWrite(true);
                RenderSystem.setShaderFogStart(1.0E7F);
                RenderSystem.setShaderFogEnd(1.0E7F + 1.0F);
                RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F);
                farDots = PixelDotLayer.render(canvasView, canvasProjection, pixelsPerCell);
            } finally {
                RenderSystem.setShaderFogStart(fogStart);
                RenderSystem.setShaderFogEnd(fogEnd);
                main.bindWrite(true);
            }
            ResidentRenderer.clearStats();
            // 最远段的人形也是像素点层的图标点：回填读数，档位读数的「图标」位才是实数。
            ResidentRenderer.noteIconDots(farDots.residentDots());
        } else {
            // 高度图还没到（boardSize=0，worldLocked=false）：过渡帧保持旧路径。
            // 不画精灵也要把居民层的统计清掉，别让上一帧的读数留在 /worldbox debug sprite info 里
            // 顺带把精灵层的「上一帧画过树」也清掉：最远段整层不画精灵，
            // 上一帧留下的标志会让 mesh_ready 谎报树还在屏幕上。
            FarSpriteRenderer.markTreeFrameSkipped();
            ResidentRenderer.frame(artWidth, artHeight);
        }

        // ---- 海面：世界锁死画布装不下棋盘外的「回」字海环，直接画进主画面 ----
        if (worldLocked) {
            FarTerrainClient.drawOceanOnly(modelView, event.getProjectionMatrix());
        }

        // ---- 第 2 步：最近邻放大 + 量化 + 抖动，贴回主画面；精灵层不量化 ----
        // Item 297 ③-3：最远段（一格不足 1 像素，已改平滑采样）关掉拜耳明暗抖动，
        // 否则 4x4 抖动图案缩到亚像素后只剩噪点，盘内地形抖动卡不住 6.0 倍。
        composite(shader, target, artWidth, artHeight, quantize(), true, locked, false, smooth);
        if (spriteTarget != null) {
            // 精灵层（含最远段的居民点 / 城市点）走原色直出分支：像素点是标记，不能交给地形的
            // 基色分类和调色板映射 —— 白点会被归到最近的地形基色上，出来和地形同色，等于没画。
            composite(shader, spriteTarget, artWidth, artHeight, 0.0F, false, locked, true);
        }
        if (farDots != null) {
            // 落屏证据：精灵层合成完再读主画面亮白像素（居民点是亮灰白）。这是「点真画到屏幕上」
            // 的结构读数 —— 正交俯视帧不做截图逐像素差分（像素级门禁只认透视干净帧）。
            logPixelFar(band, farDots, artWidth, artHeight, pixelsPerCell, countBrightScreen(minecraft));
        }

        // Item 425：世界域边缘的水幕瀑布。合成之后画到主帧缓冲，不进艺术缓冲（alpha 渐隐会被合成丢弃）。
        if (ViewFx.waterfall()) {
            FarTerrainClient.drawWaterfall(modelView, event.getProjectionMatrix());
        }
    }

    /**
     * 主画面亮白像素计数：精灵层合成之后读一次默认帧缓冲，数 RGB 都 ≥240 的像素。
     *
     * <p>用来证明最远段的居民 / 城点<b>真的画到了屏幕上</b>——只数「往精灵缓冲里塞了几个点」不够，
     * 点可能被深度测试整片丢掉、或合成时被地形基色吃掉。正交俯视帧不做截图逐像素差分
     * （像素级门禁只认透视干净帧），就拿这行结构读数当落屏证据。调用点已按 5 秒节流。</p>
     */
    private static int countBrightScreen(Minecraft minecraft) {
        int w = minecraft.getMainRenderTarget().width;
        int h = minecraft.getMainRenderTarget().height;
        java.nio.ByteBuffer buf = org.lwjgl.BufferUtils.createByteBuffer(w * h * 4);
        org.lwjgl.opengl.GL11.glReadPixels(0, 0, w, h, org.lwjgl.opengl.GL11.GL_RGBA,
                org.lwjgl.opengl.GL11.GL_UNSIGNED_BYTE, buf);
        int n = 0;
        for (int i = 0; i < w * h; i++) {
            if ((buf.get(i * 4) & 0xFF) >= 240 && (buf.get(i * 4 + 1) & 0xFF) >= 240
                    && (buf.get(i * 4 + 2) & 0xFF) >= 240) {
                n++;
            }
        }
        return n;
    }

    /**
     * 世界锁死画布的合成参数：把屏幕像素按相机 yaw / 位置换算回画布 uv（对应
     * {@code sandbox_post.fsh} 的 {@code WorldLocked} 分支）。
     *
     * @param cameraX / {@code cameraZ} 相机世界坐标（画布 uv 的原点参考）
     * @param yawCos  / {@code yawSin} 相机水平朝向的 (cos, sin)
     * @param halfHeight 正交视野半高（世界格）
     * @param aspect     屏幕宽 / 高
     * @param originX / {@code originZ} 画布 uv(0,0) 对应的世界 (x, z)
     * @param spanX   / {@code spanZ}   画布覆盖的世界宽高（格）
     */
    private record LockedUv(float cameraX, float cameraZ, float yawCos, float yawSin,
                            float halfHeight, float aspect,
                            float originX, float originZ, float spanX, float spanZ,
                            float upScale, float upShift) {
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
            // 野兽色点（item 296）：羊 #EDEDED / 狼 #6E6E6E，一格艺术像素
            CreaturePixelLayer.render(modelView, baseProjection, artTarget.width, artTarget.height);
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
     * 云影图（Item 384 Phase B）：512×512、可无缝平铺的 3 阶值噪声，值存进 R 通道（0..255）。
     *
     * <p>和原来在着色器里逐像素算的是同一条曲线（每张地图 256 / 512 / 1024 格，幅度 0.5 / 0.25 /
     * 0.125，除以 0.875 归一到 0..1），只是烘一次存成纹理：逐像素算 3 阶噪声在软件渲染下要吃一倍
     * 帧时间（实测 53ms → 106ms），采一次纹理就回去了。格坐标按格数取模，所以整张图首尾相接。</p>
     */
    private static int cloudShadowTexture() {
        if (cloudTexture > 0) {
            return cloudTexture;
        }
        int size = 512;
        int[] cells = {256, 512, 1024};
        double[] amps = {0.5, 0.25, 0.125};
        java.nio.ByteBuffer buf = java.nio.ByteBuffer.allocateDirect(size * size * 4);
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                double u = (x + 0.5) / size;
                double v = (y + 0.5) / size;
                double n = 0.0;
                for (int o = 0; o < 3; o++) {
                    n += amps[o] * periodicValueNoise(u * cells[o], v * cells[o], cells[o]);
                }
                int b = (int) Math.round(Math.max(0.0, Math.min(1.0, n / 0.875)) * 255.0);
                buf.put((byte) b).put((byte) b).put((byte) b).put((byte) 255);
            }
        }
        buf.flip();
        cloudTexture = GL11.glGenTextures();
        com.mojang.blaze3d.platform.GlStateManager._bindTexture(cloudTexture);
        GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA, size, size, 0,
                GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, buf);
        // NEAREST：软件渲染下双线性采样是每像素 4 次纹理取（llvmpipe 没缓存，实测 +53ms），
        // NEAREST 只取 1 次（约 +12ms）。512 texel 摊到 1024 格、屏上一格约 1.8 像素，
        // 云块本来就带像素画的粗颗粒感，和沙盘风格一致。
        com.mojang.blaze3d.platform.GlStateManager._texParameter(
                GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
        com.mojang.blaze3d.platform.GlStateManager._texParameter(
                GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
        com.mojang.blaze3d.platform.GlStateManager._texParameter(
                GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL11.GL_REPEAT);
        com.mojang.blaze3d.platform.GlStateManager._texParameter(
                GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL11.GL_REPEAT);
        com.mojang.blaze3d.platform.GlStateManager._bindTexture(0);
        return cloudTexture;
    }

    /** 周期值噪声：格坐标按 cells 取模，所以首尾相接、可平铺。 */
    private static double periodicValueNoise(double x, double y, int cells) {
        int xi = (int) Math.floor(x);
        int yi = (int) Math.floor(y);
        double fx = x - xi;
        double fy = y - yi;
        fx = fx * fx * (3.0 - 2.0 * fx);
        fy = fy * fy * (3.0 - 2.0 * fy);
        int x0 = Math.floorMod(xi, cells);
        int y0 = Math.floorMod(yi, cells);
        int x1 = (x0 + 1) % cells;
        int y1 = (y0 + 1) % cells;
        double a = cloudHash(x0, y0);
        double b = cloudHash(x1, y0);
        double c = cloudHash(x0, y1);
        double d = cloudHash(x1, y1);
        double top = a + (b - a) * fx;
        double bottom = c + (d - c) * fx;
        return top + (bottom - top) * fy;
    }

    /** 整数格点哈希，返回 [0,1)。 */
    private static double cloudHash(int x, int y) {
        double v = Math.sin(x * 123.34 + y * 456.21) * 43758.5453;
        return v - Math.floor(v);
    }

    /**
     * 合成一遍。{@code withTerritory = false} 是精灵层那一遍：精灵本来就是原色直出（量化只作用于
     * 地形），领土再叠一次会把房子/树也染上王国色，破坏贴图原色 —— G65 就是按贴图原色（红烟囱
     * (160,4,30)、树干棕 (102,33,19)）量的，染过就量不出来。所以那一遍绑一张全透明的 1×1 缓冲，
     * shader 里 {@code territory.rgb + base * (1 - territory.a)} 退化成恒等。
     *
     * @param locked 世界锁死画布的采样参数；{@code null} 表示画布铺满屏幕（近段 / 旧路径）
     */
    private static void composite(ShaderInstance shader, RenderTarget target, int artWidth, int artHeight,
                                  float quantizeAmount, boolean withTerritory, LockedUv locked) {
        composite(shader, target, artWidth, artHeight, quantizeAmount, withTerritory, locked, false, false);
    }

    /**
     * 同 {@link #composite(ShaderInstance, RenderTarget, int, int, float, boolean, LockedUv)}，多一个
     * 「这一遍是不是精灵层」的开关。
     *
     * @param spritePass true = 精灵层：颜色原样贴上去，不进地形基色分类与调色板量化
     */
    private static void composite(ShaderInstance shader, RenderTarget target, int artWidth, int artHeight,
                                  float quantizeAmount, boolean withTerritory, LockedUv locked,
                                  boolean spritePass) {
        composite(shader, target, artWidth, artHeight, quantizeAmount, withTerritory, locked, spritePass, false);
    }

    /**
     * 同 {@link #composite(ShaderInstance, RenderTarget, int, int, float, boolean, LockedUv, boolean)}，多一个
     * 「这一遍关不关拜耳明暗抖动」的开关。
     *
     * @param ditherOff true = 关抖动（最远段一格不足 1 像素、已改平滑采样的帧）：4x4 抖动图案缩到亚像素后
     *                  只剩噪点，关掉后地形落在基色平均色上，与盘外不抖的平色海一致（Item 297 ③-3）
     */
    private static void composite(ShaderInstance shader, RenderTarget target, int artWidth, int artHeight,
                                  float quantizeAmount, boolean withTerritory, LockedUv locked,
                                  boolean spritePass, boolean ditherOff) {
        shader.setSampler("ArtColor", target.getColorTextureId());
        shader.setSampler("ArtDepth", target.getDepthTextureId());
        // 领土层（没建过就绑纹理 0 会采到白，等于给全屏刷白，所以必须有就用、没有就绑空纹理；
        // 精灵层那一遍绑透明缓冲，等价于这遍不叠领土）
        shader.setSampler("TerritoryColor", withTerritory && territory != null
                ? territory.getColorTextureId() : transparentColorTexture());
        // Item 384 Phase B：云影图（3 阶值噪声烘成 512×512 可平铺纹理）。云影关时绑 1×1 透明纹理，
        // 着色器里没开就不采它。
        shader.setSampler("CloudTex", ViewFx.atmosCloudShadow()
                ? cloudShadowTexture() : transparentColorTexture());
        shader.safeGetUniform("ArtSize").set((float) artWidth, (float) artHeight);
        shader.safeGetUniform("DebugMode").set(debugMode());
        // 0 = 不量化直出原色（近景 / 精灵层），1 = 完整调色板量化 + 抖动（俯瞰的地形）。端点与交付 A 一致。
        shader.safeGetUniform("Quantize").set(quantizeAmount);
        // 精灵层原色直出：居民点 / 城市点是标记，不是地形，不能被基色分类接走（见 sandbox_post.fsh）
        shader.safeGetUniform("SpritePass").set(spritePass ? 1 : 0);
        // Item 297 ③-3：最远段亚像素档关掉拜耳明暗抖动（0.86 / 1.12 两档），否则盘内地形抖动收敛不了
        shader.safeGetUniform("DitherOff").set(ditherOff ? 1 : 0);
        shader.safeGetUniform("ShadeMin").set(shadeMin());
        shader.safeGetUniform("ShadeMax").set(shadeMax());
        // 画布跟世界锁死时，屏幕像素要按相机 yaw / 位置换算回地图 uv（近段 WorldLocked = 0，退化成 vUv）
        shader.safeGetUniform("WorldLocked").set(locked != null ? 1.0F : 0.0F);
        if (locked != null) {
            shader.safeGetUniform("CanvasOrigin").set(locked.originX(), locked.originZ());
            shader.safeGetUniform("CanvasSpan").set(locked.spanX(), locked.spanZ());
            shader.safeGetUniform("CameraXZ").set(locked.cameraX(), locked.cameraZ());
            shader.safeGetUniform("YawCS").set(locked.yawCos(), locked.yawSin());
            shader.safeGetUniform("HalfHeight").set(locked.halfHeight());
            shader.safeGetUniform("Aspect").set(locked.aspect());
            shader.safeGetUniform("LockedUpScale").set(locked.upScale());
            shader.safeGetUniform("LockedUpShift").set(locked.upShift());
        }
        // Item 384 Phase B：云影（量化之后叠，世界锁）。每帧都设（不放在 locked 块里，否则近段会
        // 沿用上一帧的旧值）；近段画布是屏幕坐标、没有地图 uv，直接给 0。时间用世界昼夜时间，
        // 场景冻结后是定值（不漂）。
        shader.safeGetUniform("AtmosCloudShadow").set(locked != null && ViewFx.atmosCloudShadow() ? 1.0F : 0.0F);
        shader.safeGetUniform("AtmosTime").set(
                (float) (Minecraft.getInstance().level != null ? Minecraft.getInstance().level.getDayTime() : 0L));
        // Item 384 Phase C：交战命中火花（默认关）。只有世界锁死的俯瞰段画（那里才有地图 uv）；
        // Spark 强度跟 PostFxState 走（比白色暗角晚 320ms），开关在 ViewFx 上，两处都关才画。
        shader.safeGetUniform("SparkParticles").set(locked != null && ViewFx.sparkParticles() ? 1.0F : 0.0F);
        shader.safeGetUniform("Spark").set(locked != null ? PostFxState.spark() : 0.0F);
        shader.safeGetUniform("SparkXZ").set(PostFxState.sparkX(), PostFxState.sparkZ());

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

    /** 上一次打 {@code [far-view]} 诊断的墙钟毫秒（节流用）。 */
    private static long lastFarViewLogMillis;

    /**
     * 要标注的灾害区域（世界坐标 + 半径 + 种类），由 {@code /worldbox view disaster-region ...} 设置。
     * 拍图前那一刻，渲染器用当前相机 / 投影把它投影成屏幕矩形打一行 {@code [disaster-region]}，
     * 判据读这行当采样区，不再写死坐标（Item 225）。
     */
    private record DisasterRegion(String kind, double centerX, double centerZ, double radius) {}

    private static volatile DisasterRegion disasterRegion;
    /** 上一次打 {@code [disaster-region]} 的墙钟毫秒（节流到 1 秒一条，别每帧刷屏）。 */
    private static long lastDisasterRegionLogMillis;

    /** {@code /worldbox view disaster-region <x> <z> <r> <kind>} 设置要标注的灾害区域。 */
    public static void setDisasterRegion(String kind, double centerX, double centerZ, double radius) {
        disasterRegion = new DisasterRegion(kind, centerX, centerZ, radius);
    }

    /** 清掉灾害区域标注（{@code /worldbox view disaster-region clear}）。 */
    public static void clearDisasterRegion() {
        disasterRegion = null;
    }

    /**
     * 把灾害圆盘投影成屏幕矩形并打一行 {@code [disaster-region]}（Item 225）。
     *
     * <p>用<b>当前这一帧</b>的相机与投影（和真正画远景用的是同一套矩阵）把圆心和半径投到屏幕，
     * 得到采样矩形。判据读这行的 {@code screen_rect} 当采样区，不再靠肉眼猜坐标。
     * 格式：{@code [disaster-region] kind=fire center=wx,wz radius=r screen_rect=x,y,w,h 屏=WxH 模式=远景|近景}。</p>
     *
     * @param projection 这一帧的投影矩阵（近景透视 / 远景正交都在里面）
     * @param modelView  这一帧的视图矩阵（含相机平移）
     * @param screenW    屏幕宽（物理像素）
     * @param screenH    屏幕高（物理像素）
     */
    private static void logDisasterRegion(org.joml.Matrix4f projection, org.joml.Matrix4f modelView,
                                          int screenW, int screenH) {
        DisasterRegion region = disasterRegion;
        if (region == null) {
            return;
        }
        long nowMillis = System.currentTimeMillis();
        if (nowMillis - lastDisasterRegionLogMillis < 1000L) {
            return;
        }
        lastDisasterRegionLogMillis = nowMillis;
        org.joml.Matrix4f viewProj = new org.joml.Matrix4f(projection).mul(modelView);
        // 圆盘中心取海平面高度附近（远景看的是地表色块，取 sea 附近即可；投影对 y 不敏感，正交更是无关）。
        double sea = SandboxParams.get().seaLevel();
        // 投影圆心 + 圆盘在 +X / +Z 两个方向的边缘点，反算「一格几像素」，再拼出屏幕矩形。
        double[] cx = projectToScreen(viewProj, region.centerX(), sea, region.centerZ(), screenW, screenH);
        double[] ex = projectToScreen(viewProj, region.centerX() + region.radius(), sea, region.centerZ(), screenW, screenH);
        double[] ez = projectToScreen(viewProj, region.centerX(), sea, region.centerZ() + region.radius(), screenW, screenH);
        if (cx == null || ex == null || ez == null) {
            return;
        }
        double pxPerCellX = Math.hypot(ex[0] - cx[0], ex[1] - cx[1]) / Math.max(1.0, region.radius());
        double pxPerCellZ = Math.hypot(ez[0] - cx[0], ez[1] - cx[1]) / Math.max(1.0, region.radius());
        double pxPerCell = (pxPerCellX + pxPerCellZ) * 0.5;
        double halfPx = pxPerCell * region.radius();
        int rectX = (int) Math.round(cx[0] - halfPx);
        int rectY = (int) Math.round(cx[1] - halfPx);
        int rectW = Math.max(1, (int) Math.round(halfPx * 2));
        int rectH = Math.max(1, (int) Math.round(halfPx * 2));
        String mode = ViewState.get().orthoWeight() >= 0.5f ? "远景" : "近景";
        LOGGER.info("[worldbox] [disaster-region] kind={} center={},{} radius={} screen_rect={},{},{},{} 屏={}x{} 模式={}",
                region.kind(), String.format(java.util.Locale.ROOT, "%.1f", region.centerX()),
                String.format(java.util.Locale.ROOT, "%.1f", region.centerZ()),
                String.format(java.util.Locale.ROOT, "%.1f", region.radius()),
                rectX, rectY, rectW, rectH, screenW, screenH, mode);
    }

    /** 世界点 (wx,wy,wz) → 屏幕像素 (x,y)；在相机背后 / 退化返回 {@code null}。 */
    private static double[] projectToScreen(org.joml.Matrix4f viewProj, double wx, double wy, double wz,
                                            int screenW, int screenH) {
        org.joml.Vector4f clip = new org.joml.Vector4f((float) wx, (float) wy, (float) wz, 1.0f);
        viewProj.transform(clip);
        if (Math.abs(clip.w) < 1.0e-6f) {
            return null;
        }
        double ndcX = clip.x / clip.w;
        double ndcY = clip.y / clip.w;
        // NDC → 屏幕像素（左上原点）
        double sx = (ndcX * 0.5 + 0.5) * screenW;
        double sy = (1.0 - (ndcY * 0.5 + 0.5)) * screenH;
        return new double[]{sx, sy};
    }

    /**
     * 远景/正交模式诊断行（Item 225）。每 5 秒最多一条，判据靠它断言「这一帧确实是远景」。
     *
     * <p>格式：{@code [far-view] mode=ortho dist=<d> band=<档> vhh=<正交视野半高>}。
     * {@code mode} 取 {@link ViewState#orthoWeight()}：≥0.5 记 {@code ortho}（俯瞰/远景段），
     * 否则 {@code persp}（近景段）。{@code dist} 是相机离海平面的高度（世界格），远景时很大。</p>
     */
    private static void logFarView(Minecraft minecraft, PixelBand.Band band, double viewHalfHeight) {
        long now = System.currentTimeMillis();
        if (now - lastFarViewLogMillis < 5000L) {
            return;
        }
        lastFarViewLogMillis = now;
        float orthoWeight = ViewState.get().orthoWeight();
        String mode = orthoWeight >= 0.5f ? "ortho" : "persp";
        double seaLevel = SandboxParams.get().seaLevel();
        double cameraY = minecraft.player != null ? minecraft.player.getY() : 0.0d;
        double dist = cameraY - seaLevel;
        LOGGER.info("[worldbox] [far-view] mode={} dist={} band={} vhh={} orthoWeight={}",
                mode, String.format(java.util.Locale.ROOT, "%.1f", dist), band.id(),
                String.format(java.util.Locale.ROOT, "%.1f", viewHalfHeight),
                String.format(java.util.Locale.ROOT, "%.2f", orthoWeight));
    }

    /** G19：窗口或缩放一变就打一行，形如 {@code sandbox art 341x192 from 1024x576 scale 3}。 */
    private static void logResolution(int artWidth, int artHeight, int screenWidth, int screenHeight, int scale,
                                      PixelBand.Band band, boolean worldLocked) {
        int boardSize = worldLocked ? artWidth : 0;
        if (screenWidth == loggedScreenWidth && screenHeight == loggedScreenHeight && scale == loggedScale
                && boardSize == loggedBoardSize) {
            return;
        }
        loggedScreenWidth = screenWidth;
        loggedScreenHeight = screenHeight;
        loggedScale = scale;
        loggedBoardSize = boardSize;
        LOGGER.info("[worldbox] sandbox art {}x{} from {}x{} scale {} band {} worldLocked {}",
                artWidth, artHeight, screenWidth, screenHeight, scale, band.id(), worldLocked);
    }

    /**
     * Item 297 比例读数：最近一座城的房宽（格）对比人高（格），以及世界锁死画布下
     * 两者各占多少画布像素。判据 ① 读它量「房人比例」（目标约 2.4-3:1，或房宽收到 5-9 格）。
     * 每 5 秒最多一条。
     */
    private static long lastScaleLogMillis;

    private static void logScale(Minecraft minecraft, PixelBand.Band band, boolean worldLocked,
                                 double pixelsPerCell) {
        long now = System.currentTimeMillis();
        if (now - lastScaleLogMillis < 5000L) {
            return;
        }
        lastScaleLogMillis = now;
        SimSnapshot snapshot = SimClientState.snapshot();
        if (snapshot == null || snapshot.cities().isEmpty()) {
            LOGGER.info("[worldbox] [scale] band={} 城=0 没有城可定标", band.id());
            return;
        }
        Vec3 cam = minecraft.gameRenderer.getMainCamera().getPosition();
        // 取 tier 最高的城（同级取离相机最近的）：房宽按 tier 查表，报最高的那座才量得出上限。
        SimSnapshot.CityInfo nearest = null;
        int nearestTier = -1;
        double nearestDist = Double.MAX_VALUE;
        for (SimSnapshot.CityInfo city : snapshot.cities()) {
            double dx = city.x() + 0.5 - cam.x;
            double dz = city.z() + 0.5 - cam.z;
            double dist = dx * dx + dz * dz;
            if (city.tier() > nearestTier || (city.tier() == nearestTier && dist < nearestDist)) {
                nearestTier = city.tier();
                nearestDist = dist;
                nearest = city;
            }
        }
        int tier = CityPlots.clampTier(nearest.tier());
        int houseWidth = CityPlots.HOUSE_MAX[tier];
        float personHeight = ResidentRenderer.PERSON_HEIGHT;
        String ratioText = String.format(Locale.ROOT, "%.2f", houseWidth / personHeight);
        if (worldLocked) {
            LOGGER.info("[worldbox] [scale] band={} 城=#{} tier={} 房宽={}格 一格像素={} 房宽像素={} 人高像素={} 比={} 口径=房宽格/人高格",
                    band.id(), nearest.id(), tier, houseWidth,
                    String.format(Locale.ROOT, "%.2f", pixelsPerCell),
                    String.format(Locale.ROOT, "%.1f", houseWidth * pixelsPerCell),
                    String.format(Locale.ROOT, "%.2f", personHeight * pixelsPerCell),
                    ratioText);
        } else {
            // 近段透视：像素宽度随距离变，比例只跟格数有关，与距离无关。
            LOGGER.info("[worldbox] [scale] band={} 城=#{} tier={} 房宽={}格 比={} 口径=房宽格/人高格（近段透视，像素随距离变）",
                    band.id(), nearest.id(), tier, houseWidth, ratioText);
        }
    }

   /** Item 297 最远段像素点层读数：居民点 / 城点数量与画布尺寸。每 5 秒最多一条。 */
   private static long lastPixelFarLogMillis;

    /**
     * FAR 像素层画过的帧数（只增不减，进程内累计）。
     *
     * <p>门禁要靠它证明「客户端在这段时间里确实还在出帧」。场景把模拟/时间/天气全冻住了，
     * 此时**正确**的渲染两拍本就该逐字节相同，用「两拍字节不同」当更新凭据会误杀正确实现；
     * 反过来，「两拍字节相同」也说明不了画面是活的。所以更新凭据用这个计数器：跨两拍读数
     * 单调增大 = 渲染循环一直在跑，两拍相同就可以解释成「场景稳定」而不是「客户端卡死」。</p>
     */
    private static long pixelFarFrames;

   private static void logPixelFar(PixelBand.Band band, PixelDotLayer.Result dots,
                                   int artWidth, int artHeight, double pixelsPerCell,
                                   int screenBright) {
        pixelFarFrames++;
        long now = System.currentTimeMillis();
        if (now - lastPixelFarLogMillis < 5000L) {
            return;
        }
        lastPixelFarLogMillis = now;
        LOGGER.info("[worldbox] [pixel-far] band={} 通道=像素缓冲 居民点={} 城点={} 画布={}x{} 一格像素={} 点边长={}格 落屏亮白={} 帧={}",
                band.id(), dots.residentDots(), dots.cityDots(), artWidth, artHeight,
                String.format(Locale.ROOT, "%.2f", pixelsPerCell), dots.footprint(), screenBright,
                pixelFarFrames);
    }

    /** 上一次设过的过滤模式 + 设在哪张纹理上（纹理重建会重置，所以连纹理 id 一起记）。 */
    private static boolean smoothApplied;
    private static int smoothAppliedTexture = -1;

    /**
     * 画布纹理的过滤模式：最远段一格不足 1 个屏幕像素时改 LINEAR（平滑采样），否则 NEAREST（像素格）。
     *
     * <p>过滤是纹理对象上的状态，改一次一直有效；连纹理 id 一起缓存，避免每帧两次 {@code glTexParameter}
     * 又在缓冲 resize（换了纹理）之后忘记重设。</p>
     */
    private static void applySmooth(RenderTarget target, boolean smooth) {
        int texture = target.getColorTextureId();
        if (texture == smoothAppliedTexture && smooth == smoothApplied) {
            return;
        }
        smoothApplied = smooth;
        smoothAppliedTexture = texture;
        int filter = smooth ? GL11.GL_LINEAR : GL11.GL_NEAREST;
        com.mojang.blaze3d.platform.GlStateManager._bindTexture(texture);
        com.mojang.blaze3d.platform.GlStateManager._texParameter(
                GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, filter);
        com.mojang.blaze3d.platform.GlStateManager._texParameter(
                GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, filter);
        com.mojang.blaze3d.platform.GlStateManager._bindTexture(0);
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
        if (cloudTexture > 0) {
            GL11.glDeleteTextures(cloudTexture);
            cloudTexture = -1;
        }
        loggedScreenWidth = -1;
        loggedScreenHeight = -1;
        loggedScale = -1;
        loggedBoardSize = -1;
        smoothAppliedTexture = -1;
        // 档位状态机清空：下次重新按裸切点定档（否则换个存档会带着上一个世界的滞回带）
        BAND.reset();
        lastReadout = null;
        // 居民层的纸片显卡缓冲和外观缓存也跟着扔（下一次 frame 重建）
        ResidentRenderer.reset();
    }
}
