package com.yumo233.worldbox.client.pixel;

import java.util.Locale;
import com.yumo233.worldbox.client.setup.SetupClientState;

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
import com.yumo233.worldbox.client.ViewPhase;
import com.yumo233.worldbox.client.ViewState;
import com.yumo233.worldbox.client.FarTerrainClient;
import com.yumo233.worldbox.client.render.FarSpriteRenderer;
import com.yumo233.worldbox.client.render.ResidentRenderer;
import com.yumo233.worldbox.client.render.ResidentPresentation;
import com.yumo233.worldbox.client.setup.PlacementOverlay;
import com.yumo233.worldbox.client.ui.OverviewTilt;
import com.yumo233.worldbox.client.ui.SimClientState;
import com.yumo233.worldbox.far.OceanPlane;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sandbox.SandboxParams;
import org.joml.Vector3f;

/**
 * 沙盘远景像素画布。地形合成使用场景深度，俯瞰精灵与最远档色点只覆盖颜色。
 *
 * <p>地形合成时把艺术缓冲里的深度写进 {@code gl_FragDepth}，由主帧缓冲做深度比较，
 * 避免采样正在写入的深度纹理。俯瞰精灵独立合成，以绘制次序决定覆盖关系。</p>
 */
@OnlyIn(Dist.CLIENT)
@EventBusSubscriber(modid = com.yumo233.worldbox.WorldBoxMod.MODID, value = Dist.CLIENT)
public final class SandboxPixelRenderer {
    private static final Logger LOGGER = LogUtils.getLogger();

    /**
     * 调试时可切换为直画。Iris 光影启用时也由直画入口分派各场景层。
     */
    public static boolean disabled() {
        return Boolean.getBoolean("worldbox.sandboxPixelLook.off") || IrisCompat.active();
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
    /** 领土层自己的缓冲，合成时按预乘 alpha 叠加。 */
    private static RenderTarget territory;
    /** 领土缓冲尚未建立时使用的透明纹理。 */
    private static RenderTarget transparentLayer;
    /**
     * 精灵层离屏缓冲：和 {@link #art} 同尺寸、同一套投影，单独画一遍。
     *
     * <p>房子、树和地图标记与地形共用像素网格，单独合成可保留图标原色。</p>
     *
     * <p>俯瞰图标按提交顺序叠放。近景仍复用地形深度，与真方块一起遮挡。</p>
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
        // 选址需要看清坡面和河岸。直接提交三维几何，拾取也使用相同镜头，避免俯视画布压平高差。
        if (SetupClientState.selecting() || disabled() || shader == null || level == null || !SandboxDimension.isSandbox(level) || !FarTerrainClient.hasMesh()) {
            // 老路径：远景网格直接画进主画面（改动前的行为，一格不差）。
            // 精灵层也跟着直画：pixelScale = 1，尺寸口径退化成「1 设备像素 = 1 艺术像素」，
            // 所以像素风关掉时三档精灵照样对（只是没有像素格）。
            BAND.reset();
            lastReadout = null;
            PlacementOverlay.drawRealTerrain(event);
            FarTerrainClient.draw(event);
            Vec3 cameraPos = event.getCamera().getPosition();
            Matrix4f modelView = new Matrix4f(event.getModelViewMatrix())
                    .translate((float) -cameraPos.x, (float) -cameraPos.y, (float) -cameraPos.z);
            PlacementOverlay.drawFarTerrain(modelView, FarTerrainClient.wideProjection(event.getProjectionMatrix()), false);
            FarSpriteRenderer.frame(event.getCamera(), modelView,
                    FarTerrainClient.wideProjection(event.getProjectionMatrix()),
                    screenWidth, screenHeight, 1.0f);
            // 居民：中档纸片走同一遍（这里 pixelScale = 1，口径退化成 1 设备像素 = 1 艺术像素），
            // 近景模型的清单也在这里算好，等 AFTER_ENTITIES 的 LOWEST 阶段画主画面
            ResidentRenderer.frame(event.getCamera(), modelView,
                    FarTerrainClient.wideProjection(event.getProjectionMatrix()),
                    screenWidth, screenHeight, 1.0f, 0.0f);
            return;
        }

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
        PlacementOverlay.drawRealTerrain(event);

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
        // 棋盘画布走正方形投影。所有叠层共用地形的投影，不能再按窗口宽高比拉伸。
        Matrix4f layerProjection = worldLocked ? canvasProjection : FarTerrainClient.wideProjection(canvasProjection);

        // ---- 第 1 步：远景层画进低分辨率缓冲 ----
        target.setClearColor(0.0F, 0.0F, 0.0F, 0.0F);
        target.clear(Minecraft.ON_OSX);
        target.bindWrite(true);
        // 画布保留地形底色与基础光照，合成时继续用这份颜色。
        float fogStart = RenderSystem.getShaderFogStart();
        float fogEnd = RenderSystem.getShaderFogEnd();
        RenderSystem.setShaderFogStart(1.0E7F);
        RenderSystem.setShaderFogEnd(1.0E7F + 1.0F);
        try {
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
            PlacementOverlay.drawFarTerrain(canvasView, layerProjection, true);
            // 领土步骤：填充 / 边界 / 城市光束画进同尺寸的领土缓冲（ADR 0012：远景一切同一套像素网格）
            drawTerritory(canvasView, layerProjection, target, sprites);
        } finally {
            RenderSystem.setShaderFogStart(fogStart);
            RenderSystem.setShaderFogEnd(fogEnd);
            main.bindWrite(true);
        }

        boolean overlay = ViewPhase.overview(minecraft);
        // 最远段整层不画（工单 §3）：一格还不到一个屏幕像素，精灵除了脏点什么都留不下
        RenderTarget spriteTarget = null;
        PixelDotLayer.Result farDots = null;
        if (sprites) {
            spriteTarget = ensureSpriteTarget(artWidth, artHeight);
            try {
                spriteTarget.setClearColor(0.0F, 0.0F, 0.0F, 0.0F);
                spriteTarget.clear(Minecraft.ON_OSX);
                if (!overlay) spriteTarget.copyDepthFrom(target);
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
                    FarSpriteRenderer.frame(event.getCamera(), modelView, layerProjection,
                            artWidth, artHeight, artScale);
                }
            } finally {
                RenderSystem.setShaderFogStart(fogStart);
                RenderSystem.setShaderFogEnd(fogEnd);
                main.bindWrite(true);
            }
        } else if (worldLocked) {
            // Item 297：最远段也走像素管线 —— 居民与城市画成 1x1 / 2x2 画布像素的点，
            // 画进同一张精灵缓冲，合成时直接使用画布颜色。
            // 以前这里直画居民纸片：位置错位、不进像素管线，而且最远段没有城市点，
            // 就成了「有人没房」。
            spriteTarget = ensureSpriteTarget(artWidth, artHeight);
            try {
                spriteTarget.setClearColor(0.0F, 0.0F, 0.0F, 0.0F);
                spriteTarget.clear(Minecraft.ON_OSX);
                if (!overlay) spriteTarget.copyDepthFrom(target);
                spriteTarget.bindWrite(true);
                RenderSystem.setShaderFogStart(1.0E7F);
                RenderSystem.setShaderFogEnd(1.0E7F + 1.0F);
                RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F);
                CreaturePixelLayer.render(canvasView, canvasProjection, artWidth, artHeight);
                farDots = PixelDotLayer.render(canvasView, canvasProjection, pixelsPerCell);
            } finally {
                RenderSystem.setShaderFogStart(fogStart);
                RenderSystem.setShaderFogEnd(fogEnd);
                main.bindWrite(true);
            }
            ResidentRenderer.clearStats();
        } else {
            FarSpriteRenderer.markTreeFrameSkipped();
        }

        // ---- 海面：世界锁死画布装不下棋盘外的「回」字海环，直接画进主画面 ----
        if (worldLocked) {
            FarTerrainClient.drawOceanOnly(modelView, event.getProjectionMatrix());
        }

        composite(shader, target, locked, false);
        if (spriteTarget != null) {
            composite(shader, spriteTarget, locked, true);
        }
        // 矿石、动物和居民最后按屏幕分辨率绘制。最远档仍只画地图点。
        if (farDots == null) {
            Matrix4f residentView = modelView;
            Matrix4f residentProjection = layerProjection;
            if (locked != null) {
                residentView = ResidentPresentation.mapView(locked.cameraX(), (float) cameraPos.y, locked.cameraZ(),
                        locked.yawCos(), locked.yawSin(), locked.upScale(), locked.upShift());
                residentProjection = new Matrix4f(canvasProjection)
                        .m00(1.0f / (locked.halfHeight() * locked.aspect())).m11(1.0f / locked.halfHeight());
            }
            ResidentRenderer.frame(event.getCamera(), residentView, residentProjection,
                    main.width, main.height, 1.0f, locked == null ? 0.0f : (float) pixelsPerCell);
        }
        if (farDots != null) {
            // 落屏证据：精灵层合成完再读主画面亮白像素（居民点是亮灰白）。这是「点真画到屏幕上」
            // 的结构读数 —— 正交俯视帧不做截图逐像素差分（像素级门禁只认透视干净帧）。
            logPixelFar(band, farDots, artWidth, artHeight, pixelsPerCell, minecraft);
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
    private static void drawTerritory(Matrix4f modelView, Matrix4f projection, RenderTarget artTarget, boolean sprites) {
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
            TerritoryArtLayer.render(modelView, projection);
            // 战争层（ADR 0015）：战线 / 血迹 / 行军虚线，同一张领土缓冲、量化之后叠加
            WarArtLayer.render(modelView, projection);
            if (sprites && !ResidentRenderer.mapSprites()) {
                CreaturePixelLayer.render(modelView, projection, artTarget.width, artTarget.height);
            }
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
     * 领土缓冲尚未建立时，用惰性创建的 1×1 透明纹理作采样兜底。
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
     * 把画布的基本颜色和深度合回主画面。精灵原色输出，领土仅叠在地形上。
     *
     * @param locked 世界锁死画布的采样参数，null 表示画布铺满屏幕
     */
    private static void composite(ShaderInstance shader, RenderTarget target, LockedUv locked, boolean spritePass) {
        shader.setSampler("ArtColor", target.getColorTextureId());
        shader.setSampler("ArtDepth", target.getDepthTextureId());
        if (!spritePass) {
            shader.setSampler("TerritoryColor", territory != null
                    ? territory.getColorTextureId() : transparentColorTexture());
        }
        shader.safeGetUniform("SpritePass").set(spritePass ? 1 : 0);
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

        RenderSystem.disableScissor();
        RenderSystem.disableBlend();
        RenderSystem.disableCull();
        boolean overlay = spritePass && ViewPhase.overview(Minecraft.getInstance());
        if (overlay) {
            RenderSystem.disableDepthTest();
            RenderSystem.depthMask(false);
        } else {
            RenderSystem.enableDepthTest();
            RenderSystem.depthMask(true);
            RenderSystem.depthFunc(GL11.GL_LEQUAL);
        }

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
            RenderSystem.enableDepthTest();
            RenderSystem.depthMask(true);
            RenderSystem.depthFunc(GL11.GL_LEQUAL);
            RenderSystem.enableCull();
            RenderSystem.defaultBlendFunc();
        }
    }

    /** 与地形画布同尺寸，近景才需要深度比较。 */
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
                                   Minecraft minecraft) {
        pixelFarFrames++;
        long now = System.currentTimeMillis();
        if (now - lastPixelFarLogMillis < 5000L) {
            return;
        }
        lastPixelFarLogMillis = now;
        // 只在输出这一条样本时同步回读。上面的累计帧数仍覆盖每个 FAR 帧。
        int screenBright = Boolean.getBoolean("worldbox.pixel.readback") ? countBrightScreen(minecraft) : -1;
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
