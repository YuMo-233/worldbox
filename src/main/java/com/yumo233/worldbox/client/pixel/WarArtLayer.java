package com.yumo233.worldbox.client.pixel;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import com.mojang.blaze3d.platform.GlStateManager.DestFactor;
import com.mojang.blaze3d.platform.GlStateManager.SourceFactor;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.logging.LogUtils;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import org.joml.Matrix4f;
import org.slf4j.Logger;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.client.FarTerrainClient;
import com.yumo233.worldbox.client.MeshUploader;
import com.yumo233.worldbox.client.particle.BattleAtmosphere;
import com.yumo233.worldbox.client.VanillaMeshUploader;
import com.yumo233.worldbox.client.ViewState;
import com.yumo233.worldbox.client.ui.SimClientState;
import com.yumo233.worldbox.client.ui.TerritoryClaim;
import com.yumo233.worldbox.far.FarGeometry;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sim.SimEventKind;

/**
 * 战争层（ADR 0015 / 工单 Item 104）。
 *
 * <p>三样东西，全部由 {@link WarArtGeometry} 算几何、这里只管状态与上传：</p>
 *
 * <ul>
 *   <li><b>战线</b>：交战两国互相接壤的那段国界描红（俯瞰段）。</li>
 *   <li><b>血迹 / 破城火焰</b>：按快照里的 {@link SimEventKind#BATTLE} 事件在本地养一份战场痕迹
 *       （状态机在 {@link WarTraceBook}，这里只负责画），墙钟 10 秒后自行消失。俯瞰段画进艺术像素缓冲，
 *       近景段画在主帧缓冲的覆盖层（见 {@link #onRenderLevelStage}），两条路径互斥。</li>
 *   <li><b>行军虚线</b>：从军队当前位置到目标城，颜色取该军王国色（俯瞰段）。</li>
 * </ul>
 *
 * <p>俯瞰段的战线 / 血迹 / 虚线画在 {@link SandboxPixelRenderer#drawTerritory} 的领土缓冲里、
 * 领土层之后：深度已经从 art RT 拷来，合成时又在量化之后叠上去，所以半透明红/橙不会被调色板压成色块。
 * 量化系数恒为 0，一个 uniform 都不碰（{@link #QUANTIZE}）。</p>
 */
@OnlyIn(Dist.CLIENT)
@EventBusSubscriber(modid = WorldBoxMod.MODID, value = Dist.CLIENT)
public final class WarArtLayer {
    private static final Logger LOGGER = LogUtils.getLogger();

    /** 战争层跟领土层同一条路：量化系数 0，只往 art RT 里画颜色。 */
    public static final float QUANTIZE = 0.0F;

    private static final VanillaMeshUploader UPLOADER = new VanillaMeshUploader();

    /** 本地战场痕迹表（水位线 / 生存期 / 上限都在里面，纯逻辑，单测直接跑）。 */
    private static final WarTraceBook traceBook = new WarTraceBook();

    private static TerritoryClaim claim;
    private static long claimSignature = Long.MIN_VALUE;

    private static MeshUploader.MeshHandle frontlineHandle;
    private static long frontlineSignature = Long.MIN_VALUE;
    /** 俯瞰段的血迹句柄（画进艺术像素缓冲）。 */
    private static MeshUploader.MeshHandle bloodHandle;
    /** 近景段的血迹句柄（画在主帧缓冲的覆盖层，见 onRenderLevelStage）。 */
    private static MeshUploader.MeshHandle nearBloodHandle;
    /** 俯瞰段的破城火焰竖片句柄（与 bloodHandle 同一条 art RT 路径）。 */
    private static MeshUploader.MeshHandle flameHandle;
    /** 近景段的破城火焰竖片句柄（与 nearBloodHandle 同一条覆盖层路径）。 */
    private static MeshUploader.MeshHandle nearFlameHandle;
    private static MeshUploader.MeshHandle marchHandle;
    private static int lastBloodQuads;
    private static int lastNearBloodQuads;
    /** 上一帧画进去的火焰四边形数：art RT 与主帧缓冲两条路径各记一份，和血迹一样互斥。 */
    private static int lastFlameQuads;
    private static int lastNearFlameQuads;
    /**
     * 本帧血迹已经画进 art RT（俯瞰段）。覆盖层据此让路：同一帧血迹只许有一个来源，
     * 哪怕 {@code ViewState} 的 progress 在同一帧里跨过 0.5 也不会叠两遍。
     */
    private static boolean artBloodThisFrame;
    private static int lastMarchQuads;
    private static int lastLineCount;
    /** 首条虚线的两端（世界格，起点是军队插值位置）。门禁取证用，没有虚线时留 null。 */
    private static WarArtGeometry.March lastMarch;

    private WarArtLayer() {
    }

    /**
     * 在 art RT 里画战争层（调用点：{@code SandboxPixelRenderer.drawTerritory} 的领土层之后）。
     */
    public static void render(Matrix4f modelView, Matrix4f baseProjection) {
        SimSnapshot snapshot = SimClientState.snapshot();
        if (snapshot == null) {
            release();
            return;
        }
        if (SandboxPixelRenderer.disabled() || !FarTerrainClient.hasMesh()) {
            release();
            return;
        }
        long now = System.nanoTime();
        traceBook.harvest(snapshot.events(), now);
        traceBook.prune(now);

        boolean overview = overviewPhase();
        Matrix4f projection = FarTerrainClient.wideProjection(baseProjection);
        TerritoryClaim.Height height = (x, z) -> FarTerrainClient.surfaceYAt(x, z);

        // 1) 血迹与火焰：两条路径严格按阶段二选一，不共用开关，任何一帧只有一个来源。
        //    · 俯瞰段：照旧画进艺术像素缓冲（ADR 0015 §4），成品由 sandbox_post 合成。
        //    · 近景段：art RT 在相机附近 seamStart=0.6×视距（默认 115 格）内被 far_voxel.vsh 整格剔除，
        //      art.a 恒 0，sandbox_post.fsh 的 art.a<0.5 discard 会连画在 TerritoryColor 里的血迹一起丢掉
        //      （Item 104 / G169 / G172）。所以近景不往 art RT 画，改由 onRenderLevelStage 盖在主帧缓冲上。
        if (overview) {
            WarArtGeometry.BattleArt art = WarArtGeometry.bloodArt(traceBook.traces(), now,
                    WarTraceBook.TRACE_LIFETIME_NANOS, height);
            bloodHandle = reupload(bloodHandle, art.blood(), false);
            flameHandle = reupload(flameHandle, art.flames(), false);
            lastBloodQuads = art.blood().quadCount();
            lastFlameQuads = art.flames().quadCount();
            if (bloodHandle != null) {
                drawGeometry(bloodHandle, modelView, projection, true);
            }
            if (flameHandle != null) {
                drawGeometry(flameHandle, modelView, projection, true);
            }
            artBloodThisFrame = bloodHandle != null || flameHandle != null;
        } else {
            releaseBlood();
        }

        if (!overview) {
            releaseFrontline();
            releaseMarch();
            return;
        }

        // 2) 战线：交战对 + 同一套 TerritoryClaim
        if (!snapshot.wars().isEmpty()) {
            TerritoryClaim built = claim(snapshot);
            long signature = claimSignature;
            if (frontlineHandle == null || frontlineSignature != signature) {
                releaseFrontline();
                FarGeometry geometry = WarArtGeometry.frontline(snapshot, built, height);
                frontlineHandle = reupload(null, geometry, true);
                frontlineSignature = signature;
            }
            if (frontlineHandle != null) {
                drawGeometry(frontlineHandle, modelView, projection, true);
            }
        } else {
            releaseFrontline();
        }

        // 3) 行军虚线：军队端点每帧插值，所以每帧重建
        List<WarArtGeometry.March> lines = marchLines(snapshot);
        lastLineCount = lines.size();
        lastMarch = lines.isEmpty() ? null : lines.get(0);
        FarGeometry march = WarArtGeometry.marchLines(lines, height);
        marchHandle = reupload(marchHandle, march, false);
        lastMarchQuads = marchHandle == null ? 0 : march.quadCount();
        if (marchHandle != null) {
            drawGeometry(marchHandle, modelView, projection, true);
        }
    }

    // ------------------------------------------------------------------ 战线 / 虚线数据

    /** 领土采样图（和领土层同一个 {@link TerritoryClaim#build}）；按快照签名 + 高度图戳缓存。 */
    private static TerritoryClaim claim(SimSnapshot snapshot) {
        long signature = mix(snapshot.signature(), FarTerrainClient.heightmapStamp());
        if (claim == null || claimSignature != signature) {
            claim = TerritoryClaim.build(snapshot,
                    (x, z) -> FarTerrainClient.surfaceYAt(x, z), snapshot.size(), FarTerrainClient.seaLevel());
            claimSignature = signature;
        }
        return claim;
    }

    /** 行军中且目标城存在的军队 → 起点（插值位置）到目标城的虚线。 */
    private static List<WarArtGeometry.March> marchLines(SimSnapshot snapshot) {
        List<WarArtGeometry.March> lines = new ArrayList<>();
        for (SimSnapshot.ArmyInfo army : snapshot.armies()) {
            if (!army.marching() || army.targetCityId() == 0) {
                continue;
            }
            SimSnapshot.CityInfo target = snapshot.city(army.targetCityId());
            if (target == null) {
                continue;
            }
            lines.add(new WarArtGeometry.March(
                    SimClientState.armyX(army.id()), SimClientState.armyZ(army.id()),
                    target.x(), target.z(), WarArtGeometry.MARCH_COLOR_ARGB));
        }
        return lines;
    }

    /** 俯瞰段判定：正交权重 > 0.5（和领土填充同一条阈值）。 */
    public static boolean overviewPhase() {
        return ViewState.get().progress() >= 0.5F;
    }

    // ------------------------------------------------------------------ 上传 / 绘制

    private static MeshUploader.MeshHandle reupload(MeshUploader.MeshHandle handle, FarGeometry geometry,
                                                    boolean log) {
        if (handle != null) {
            UPLOADER.close(handle);
            handle = null;
        }
        if (geometry == null || geometry.quadCount() == 0) {
            return null;
        }
        return UPLOADER.upload(geometry, log);
    }

    private static void releaseFrontline() {
        if (frontlineHandle != null) {
            UPLOADER.close(frontlineHandle);
            frontlineHandle = null;
        }
        frontlineSignature = Long.MIN_VALUE;
    }

    private static void releaseMarch() {
        if (marchHandle != null) {
            UPLOADER.close(marchHandle);
            marchHandle = null;
        }
        lastLineCount = 0;
        lastMarchQuads = 0;
        lastMarch = null;
    }

    /** art RT 那条血迹路径（俯瞰段）的缓冲。 */
    private static void releaseBlood() {
        if (bloodHandle != null) {
            UPLOADER.close(bloodHandle);
            bloodHandle = null;
        }
        if (flameHandle != null) {
            UPLOADER.close(flameHandle);
            flameHandle = null;
        }
        lastBloodQuads = 0;
        lastFlameQuads = 0;
        artBloodThisFrame = false;
    }

    /** 主帧缓冲那条血迹路径（近景段）的缓冲。 */
    private static void releaseNear() {
        if (nearBloodHandle != null) {
            UPLOADER.close(nearBloodHandle);
            nearBloodHandle = null;
        }
        if (nearFlameHandle != null) {
            UPLOADER.close(nearFlameHandle);
            nearFlameHandle = null;
        }
        lastNearBloodQuads = 0;
        lastNearFlameQuads = 0;
    }

    /** 和 {@link TerritoryArtLayer} 同款渲染状态：透明缓冲必须用分离 alpha 混合。 */
    private static void drawGeometry(MeshUploader.MeshHandle mesh, Matrix4f modelView,
                                     Matrix4f projection, boolean depthTest) {
        RenderType renderType = RenderType.debugQuads();
        renderType.setupRenderState();
        try {
            ShaderInstance shader = GameRenderer.getPositionColorShader();
            RenderSystem.setShader(GameRenderer::getPositionColorShader);
            RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F);
            RenderSystem.enableBlend();
            RenderSystem.blendFuncSeparate(SourceFactor.SRC_ALPHA, DestFactor.ONE_MINUS_SRC_ALPHA,
                    SourceFactor.ONE, DestFactor.ONE_MINUS_SRC_ALPHA);
            RenderSystem.depthMask(false);
            // 两条路径都要显式定深度测试：art RT 里近景不测、全景测；主帧缓冲覆盖层一律测，
            // 让城墙/房子能挡住后面的血（上一个渲染阶段可能把 GL_DEPTH_TEST 关了）
            if (depthTest) {
                RenderSystem.enableDepthTest();
            } else {
                RenderSystem.disableDepthTest();
            }
            RenderSystem.disableCull();
            UPLOADER.draw(mesh, modelView, projection, shader);
        } finally {
            if (!depthTest) {
                RenderSystem.enableDepthTest();
            }
            RenderSystem.enableCull();
            RenderSystem.depthMask(true);
            RenderSystem.disableBlend();
            renderType.clearRenderState();
        }
    }

    // ------------------------------------------------------------------ 诊断 / 生命周期

    /**
     * {@code /worldbox view war} 的一行读数：
     * {@code wars=交战对数 battles_live=存活痕迹数 stains=当前血点四边形数 line=行军虚线数 phase=...}，
     * 后面跟取证用的明细：{@code bloodq=上一帧画进 art RT 的血点四边形数 nearq=上一帧画进主帧缓冲的血点
     * 四边形数 flameq=上一帧画进去的火焰竖片四边形数 marchq=上一帧虚线四边形数 captured=破城痕迹数
     * march0=首条虚线 起点x,起点z->终点x,终点z}（没有虚线时 {@code march0=none}）。
     * bloodq 与 nearq 互斥：近景 bloodq=0、俯瞰 nearq=0；flameq 跟着当前阶段的血迹路径走。
     * flameq&gt;0 而图上没有橙黄像素 = 被城墙挡住；flameq=0 = 这一帧根本没画火焰（痕迹过世或没破城）。
     * {@code freeze=on|off} 是衰减时钟是否被钉住（{@code /worldbox view war freeze} 的取证开关，
     * 同机位连拍两帧时用，见 {@link WarArtGeometry#setFrozenClock(long)}）。
     */
    public static String diagnosticsLine() {
        SimSnapshot snapshot = SimClientState.snapshot();
        int wars = snapshot == null ? 0 : snapshot.wars().size();
        int live = traceBook.size();
        int stains = 0;
        int captured = 0;
        for (WarArtGeometry.Trace trace : traceBook.traces()) {
            stains += trace.captured() ? 40 : 35;
            if (trace.captured()) {
                captured++;
            }
        }
        int line = lastLineCount;
        WarArtGeometry.March first = lastMarch;
        if (snapshot != null && overviewPhase()) {
            List<WarArtGeometry.March> lines = marchLines(snapshot);
            line = lines.size();
            first = lines.isEmpty() ? null : lines.get(0);
        }
        String march0 = first == null ? "none"
                : String.format(Locale.ROOT, "%.1f,%.1f->%d,%d",
                first.fromX(), first.fromZ(), first.toX(), first.toZ());
        return String.format(Locale.ROOT,
                "wars=%d battles_live=%d stains=%d line=%d phase=%s"
                        + " bloodq=%d nearq=%d flameq=%d marchq=%d captured=%d march0=%s freeze=%s"
                        + " dust=%d sites=%d debris=%d",
                wars, live, stains, line, overviewPhase() ? "OVERVIEW" : "NEAR",
                lastBloodQuads, lastNearBloodQuads, flameQuadCount(), lastMarchQuads, captured, march0,
                WarArtGeometry.clockFrozen() ? "on" : "off",
                BattleAtmosphere.dustSpawned(), BattleAtmosphere.activeSites(), BattleAtmosphere.debrisSpawned());
    }

    /** 存活痕迹数（门禁 / 测试用）。 */
    public static int liveTraces() {
        return traceBook.size();
    }

    /** 最近一帧画进 art RT 的血点四边形数（俯瞰段；近景恒 0，见 {@link #lastNearBloodQuads()}）。 */
    public static int lastBloodQuads() {
        return lastBloodQuads;
    }

    /** 上一帧画进去的火焰竖片四边形数（跟当前阶段的血迹路径走；门禁取证用）。 */
    public static int flameQuadCount() {
        return overviewPhase() ? lastFlameQuads : lastNearFlameQuads;
    }

    /** 当前行军虚线数。 */
    public static int lastLineCount() {
        return lastLineCount;
    }

    /** 近景段主帧缓冲里的血点四边形数（门禁取证用；与 {@link #lastBloodQuads()} 互斥）。 */
    public static int lastNearBloodQuads() {
        return lastNearBloodQuads;
    }

    /**
     * 近景段的血迹覆盖层（Item 104 / G169 / G172）。
     *
     * <p><b>为什么不在 art RT 里画：</b>近景相机周围 {@code seamStart}（0.6×视距，默认约 115 格）
     * 内的远景格被 {@code far_voxel.vsh} 整格剔除，art RT 的 alpha 恒 0；
     * {@code sandbox_post.fsh} 里 {@code if (art.a < 0.5) discard;} 会把整块像素丢掉 ——
     * 画在同一张 RT 的 TerritoryColor 里的血迹会跟着一起没。所以近景改在这里，用主帧缓冲的
     * 真实深度画同一份 {@link WarArtGeometry#blood}。</p>
     *
     * <p><b>两条路径互斥：</b>本方法只在 {@code !overviewPhase()} 时画，art RT 只在
     * {@code overviewPhase()} 时画，任何一帧的血迹只有一个来源（{@code /worldbox view war} 的
     * {@code bloodq}/{@code nearq} 可验证：近景 bloodq=0、nearq>0；俯瞰反过来）。</p>
     *
     * <p>挂在 {@code AFTER_LEVEL} 且 {@code EventPriority.LOWEST}：要压在远景合成和领土填充之后。
     * <b>深度照测</b>（城墙/房子挡住后面的血才对），所以高度要跟主帧缓冲里那套深度对齐：
     * 优先取真方块顶面（heightmap），但它跟远景网格高度差超过
     * {@link WarArtGeometry#NEAR_BLOCK_TOLERANCE} 就说明这列方块不是地形本体（沙盘不少地方只有 y≈-6 的
     * 平台），退回 {@code surfaceYAt}（取舍与判据见 {@link WarArtGeometry#nearSurfaceY}）。</p>
     */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onRenderLevelStage(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_LEVEL) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null || !SandboxDimension.isSandbox(minecraft.level)) {
            releaseNear();
            return;
        }
        if (overviewPhase() || artBloodThisFrame || !FarTerrainClient.hasMesh()) {
            releaseNear();
            return;
        }
        SimSnapshot snapshot = SimClientState.snapshot();
        if (snapshot == null) {
            releaseNear();
            return;
        }
        // 像素风关掉时 render() 不跑，这里自己收事件，近景血迹照样出得来（覆盖层不依赖 art RT）
        long now = System.nanoTime();
        traceBook.harvest(snapshot.events(), now);
        traceBook.prune(now);
        ClientLevel world = minecraft.level;
        int minBuildHeight = world.getMinBuildHeight();
        // 近景高度取真方块顶面（heightmap 给的是「最高方块 + 1」= 顶面上方那一格的 y）
        TerritoryClaim.Height height = (x, z) -> WarArtGeometry.nearSurfaceY(
                world.getHeight(Heightmap.Types.WORLD_SURFACE, x, z),
                minBuildHeight, FarTerrainClient.surfaceYAt(x, z));
        WarArtGeometry.BattleArt art = WarArtGeometry.bloodArt(traceBook.traces(), now,
                WarTraceBook.TRACE_LIFETIME_NANOS, height);
        lastNearBloodQuads = art.blood().quadCount();
        lastNearFlameQuads = art.flames().quadCount();
        nearBloodHandle = reupload(nearBloodHandle, art.blood(), false);
        nearFlameHandle = reupload(nearFlameHandle, art.flames(), false);
        if (nearBloodHandle == null && nearFlameHandle == null) {
            return;
        }
        Camera camera = event.getCamera();
        Vec3 cameraPos = camera.getPosition();
        Matrix4f modelView = new Matrix4f(event.getModelViewMatrix())
                .translate((float) -cameraPos.x, (float) -cameraPos.y, (float) -cameraPos.z);
        if (nearBloodHandle != null) {
            drawGeometry(nearBloodHandle, modelView, event.getProjectionMatrix(), true);
        }
        if (nearFlameHandle != null) {
            drawGeometry(nearFlameHandle, modelView, event.getProjectionMatrix(), true);
        }
    }

    @SubscribeEvent
    public static void onLevelUnload(LevelEvent.Unload event) {
        if (event.getLevel().isClientSide()) {
            release();
        }
    }

    /** 世界卸载 / 像素风关掉时释放全部缓冲与本地状态。 */
    public static void release() {
        releaseFrontline();
        releaseMarch();
        releaseBlood();
        releaseNear();
        traceBook.clear();
        claim = null;
        claimSignature = Long.MIN_VALUE;
    }

    private static long mix(long h, long value) {
        h ^= value + 0x9E3779B97F4A7C15L + (h << 6) + (h >>> 2);
        return h;
    }
}
