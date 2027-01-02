package com.yumo233.worldbox.client.pixel;

import java.util.ArrayList;
import java.util.List;

import com.mojang.blaze3d.platform.GlStateManager.DestFactor;
import com.mojang.blaze3d.platform.GlStateManager.SourceFactor;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.logging.LogUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ShaderInstance;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.level.LevelEvent;
import org.joml.Matrix4f;
import org.slf4j.Logger;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.build.CityPlots;
import com.yumo233.worldbox.client.FarTerrainClient;
import com.yumo233.worldbox.client.MeshUploader;
import com.yumo233.worldbox.client.VanillaMeshUploader;
import com.yumo233.worldbox.client.ui.ColorBlindAid;
import com.yumo233.worldbox.client.ui.SandboxInputHandler;
import com.yumo233.worldbox.client.ui.SimClientState;
import com.yumo233.worldbox.client.ui.MapLayerColors;
import com.yumo233.worldbox.client.ui.MapLayerMode;
import com.yumo233.worldbox.client.ui.ScreenProjector;
import com.yumo233.worldbox.client.ui.TerritoryBeam;
import com.yumo233.worldbox.client.ui.TerritoryClaim;
import com.yumo233.worldbox.client.ui.TerritoryGround;
import com.yumo233.worldbox.client.ui.TerritoryMeshBuild;
import com.yumo233.worldbox.client.ViewState;
import com.yumo233.worldbox.client.ui.TerritoryOverlayRenderer;
import com.yumo233.worldbox.far.FarGeometry;
import com.yumo233.worldbox.far.VoxelSurface;
import com.yumo233.worldbox.net.SimSnapshot;

/**
 * 领土层在<b>艺术像素缓冲</b>里的一步：领土填充、边界、城市竖直光束。
 *
 * <p>ADR 0012 定的是「远景一切必须落在同一套艺术像素网格」。原来领土层画在 {@code AFTER_LEVEL}
 * 的主画面上（原生分辨率），等于把混素又请回来了；这里改成在 {@code SandboxPixelRenderer} 的
 * 画布里先画远景地形，再画领土层，最后在同一像素网格上合成。</p>
 *
 * <p><b>和 {@link TerritoryOverlayRenderer} 的关系</b>：这里是唯一的新路径。旧类只在
 * art RT 不可用（像素风关掉 / 着色器没编译过 / 远景网格还没到）时兜底，两套不会同时画。</p>
 */
@OnlyIn(Dist.CLIENT)
@EventBusSubscriber(modid = WorldBoxMod.MODID, value = Dist.CLIENT)
public final class TerritoryArtLayer {
    private static final Logger LOGGER = LogUtils.getLogger();

    /**
     * 用具体实现（不是 {@link MeshUploader} 接口）：光束每个城市要轻量地反复上传，需要
     * {@code upload(geometry, log=false)} 这个重载，不然每帧一条「远景网格上传」日志就刷屏了
     * （军队旗帜也是这么干的）。
     */
    private static final VanillaMeshUploader UPLOADER = new VanillaMeshUploader();

    /** 领土填充 + 边界的几何缓存（跟 {@link TerritoryOverlayRenderer} 同一套签名 / 节流思路）。 */
    private static final TerritoryMeshBuild BUILD = new TerritoryMeshBuild();
    private static MeshUploader.MeshHandle handle;
    private static long lastBuildMillis = -1L;
    private static boolean lastOutline;
    private static TerritoryClaim lastClaim;

    /** 城数超限的光束关闭只打一次日志，避免每帧刷屏。 */
    private static boolean loggedBeamDisabled;

    private TerritoryArtLayer() {
    }

    /**
     * 艺术像素缓冲这条路走不走得通（和 {@code SandboxPixelRenderer.render} 里那道门槛一字不差）。
     *
     * <p>走通了领土就在 art RT 里画，{@link TerritoryOverlayRenderer} 的旧路径必须让位 —— 否则
     * 同一块领土会在主画面上叠一遍原生分辨率的透明层，像素网格就白做了（ADR 0012）。</p>
     *
     * <p>只问「这条缓冲通不通」，不问画的是哪一段 —— 城市光束只在 art RT 里有，远景段必须能画。</p>
     */
    public static boolean artPathActive() {
        if (SandboxPixelRenderer.disabled()) {
            return false;
        }
        return SandboxPixelShaders.shader() != null && FarTerrainClient.hasMesh();
    }

    /**
     * 领土<b>填充与边界</b>是不是该由 art RT 画（俯瞰段）。
     *
     * <p>art RT 的深度只来自远景网格那层壳，近景段相机贴地时壳和地表高度对不上，领土四边形会被深度
     * 整片挡掉（实机读回 alpha 全 0）。所以近景段把填充/边界交回 {@link TerritoryOverlayRenderer}
     * 用主帧缓冲的真实深度画；城市光束是远景专用的，不受这条影响。</p>
     */
    public static boolean fillInArtPath() {
        return artPathActive() && ViewState.get().progress() >= 0.5F;
    }

    /**
     * 在 art RT 里画领土（调用点：{@code SandboxPixelRenderer.render} 的第 1 步之后）。
     *
     * @param modelView      已经平移到相机原点的视图矩阵（和远景网格同一个）
     * @param projection     当前地形画布已经选定的投影，世界锁定时覆盖整张方形地图
     */
    public static void render(Matrix4f modelView, Matrix4f projection) {
        SimSnapshot snapshot = SimClientState.snapshot();
        if (snapshot == null || snapshot.cities().isEmpty()) {
            release();
            return;
        }
        if (!snapshot.territory()) {
            release();
        }

        // 填充/边界只在俯瞰段走 art RT；近景段让位给旧路径（见 fillInArtPath 的注释）。
        if (fillInArtPath()) {
            TerritoryClaim claim = null;
            if (snapshot.territory()) {
                boolean outline = outlineFor(snapshot);
                // 图层取色表每帧算一次，切图层时随几何签名更新，联盟色沿用服务端快照。
                MapLayerColors colors = MapLayerColors.of(snapshot, MapLayerMode.current());
                long signature = signature(snapshot, outline, colors);
                VoxelSurface surface = FarTerrainClient.renderedSurface();
                long now = System.currentTimeMillis();
                if (BUILD.shouldRebuild(signature, surface, handle != null, now, rebuildIntervalMillis())) {
                    rebuild(snapshot, signature, outline, colors, surface, now);
                }
                claim = lastClaim;
                if (handle != null) {
                    drawGeometry(handle, modelView, projection);
                }
            }
            MeshUploader.MeshHandle highlight = TerritoryOverlayRenderer.highlightedMesh(snapshot, claim);
            if (highlight != null) {
                drawGeometry(highlight, modelView, projection);
            }
        }

        if (snapshot.territory() && snapshot.territoryBeam()) {
            drawBeams(snapshot, Minecraft.getInstance(), modelView, projection);
        }
    }

    /** 和旧路径一样的降级判据（常量都从 {@link TerritoryOverlayRenderer} 取，不另起一套）。 */
    private static boolean outlineFor(SimSnapshot snapshot) {
        Minecraft minecraft = Minecraft.getInstance();
        double cameraY = minecraft.gameRenderer.getMainCamera().getPosition().y;
        return snapshot.territoryOutline()
                || cameraY - FarTerrainClient.seaLevel() > TerritoryOverlayRenderer.OUTLINE_DISTANCE
                || cityBudgetExceeded(snapshot.cities().size());
    }

    /** 城数超上限就只画轮廓（粗筛）。 */
    public static boolean cityBudgetExceeded(int cityCount) {
        return TerritoryClaim.cityBudgetExceeded(cityCount);
    }

    /** 采样格超预算就只画轮廓。逐格填充的顶点数按格算，这才是 OOM 的真开关。 */
    public static boolean fillBudgetExceeded(int claimedCells) {
        return TerritoryClaim.fillBudgetExceeded(claimedCells);
    }

    /** 城市竖直光束：每帧重建（顶点极少，一城一个四边形）。 */
    private static void drawBeams(SimSnapshot snapshot, Minecraft minecraft,
                                  Matrix4f modelView, Matrix4f projection) {
        List<SimSnapshot.CityInfo> cities = snapshot.cities();
        if (TerritoryBeam.disabledByCityCount(cities.size())) {
            if (!loggedBeamDisabled) {
                loggedBeamDisabled = true;
                LOGGER.info("[worldbox] 城数 {} 超过 {}，城市光束整体关闭（防 OOM）",
                        cities.size(), TerritoryBeam.MAX_CITIES);
            }
            return;
        }
        loggedBeamDisabled = false;

        // Item 294：正俯视下光束退化成一条看不见的细线，改成画「贴地光圈」；两者按正交权重交叉
        // 淡入淡出 —— 俯瞰切换的那几帧（BLEND）里光束变淡、光圈变亮，不做 hard off。
        FarTerrainClient.ProjectionMode mode = FarTerrainClient.currentProjectionMode();
        float orthoWeight = mode == FarTerrainClient.ProjectionMode.ORTHO ? 1.0F
                : mode == FarTerrainClient.ProjectionMode.BLEND ? ViewState.get().orthoWeight() : 0.0F;
        float beamScale = 1.0F - orthoWeight;
        float glowScale = orthoWeight;
        if (!(beamScale > 0.0F) && !(glowScale > 0.0F)) {
            return;
        }

        ScreenProjector.Camera camera = SandboxInputHandler.camera(minecraft);
        // 光束四边形朝向相机（屏幕右方向），侧着看也是一条有宽度的柱，不是一张纸
        double rightX = camera.lookY() * camera.upZ() - camera.lookZ() * camera.upY();
        double rightZ = camera.lookX() * camera.upY() - camera.lookY() * camera.upX();
        List<TerritoryBeam.CityBeam> beams = new ArrayList<>(cities.size());
        for (SimSnapshot.CityInfo city : cities) {
            int groundY = FarTerrainClient.surfaceYAt(city.x(), city.z());
            if (groundY < 0) {
                groundY = TerritoryClaim.FALLBACK_Y;
            }
            // 城的视觉半径取城墙半径（近景看到的就是这道墙围出来的城）
            double worldRadius = CityPlots.wallRadius(city.tier());
            TerritoryBeam.CityBeam beam = TerritoryBeam.cityBeam(camera, city.id(), city.x(), city.z(),
                    groundY, worldRadius, snapshot.polityColor(city.polityId()));
            if (beam != null) {
                beams.add(beam);
            }
        }
        drawBeamGeometry(TerritoryBeam.build(beams, false, rightX, rightZ, beamScale), modelView, projection);
        drawBeamGeometry(TerritoryBeam.buildGroundGlow(beams, glowScale), modelView, projection);
    }

    /** 上传 + 画 + 立刻回收：光束 / 光圈每帧重建，顶点极少（一城一个四边形 / 一城几十个）。 */
    private static void drawBeamGeometry(FarGeometry geometry, Matrix4f modelView, Matrix4f projection) {
        if (geometry.quadCount() == 0) {
            return;
        }
        MeshUploader.MeshHandle handle = UPLOADER.upload(geometry, false);
        try {
            drawGeometry(handle, modelView, projection);
        } finally {
            UPLOADER.close(handle);
        }
    }


    /** 半透明 + 不写深度 + 不剔除，和旧路径同一套渲染状态。 */
    private static void drawGeometry(MeshUploader.MeshHandle mesh, Matrix4f modelView, Matrix4f projection) {
        RenderType renderType = RenderType.debugQuads();
        renderType.setupRenderState();
        try {
            // 着色器必须自己钉死。原先用 RenderSystem.getShader() 拿的是上一个渲染步骤留下的那个，
            // 俯瞰段实测是地形着色器：领土几何只有 Position + Color，被它当成缺 UV/法线的地形采样成
            // 一片平色（海蓝/浅绿），看起来就像「领土根本没画」。position_color 正好匹配这个格式。
            ShaderInstance shader = GameRenderer.getPositionColorShader();
            RenderSystem.setShader(GameRenderer::getPositionColorShader);
            RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F);
            RenderSystem.enableBlend();
            // 画进透明缓冲必须用分离的 alpha 混合：颜色按 SRC_ALPHA 预乘，alpha 按 1 累积。
            // 用 defaultBlendFunc() 会把 alpha 也乘一遍（0.30 -> 0.09），合成时等于二次衰减，领土直接看不见。
            RenderSystem.blendFuncSeparate(SourceFactor.SRC_ALPHA, DestFactor.ONE_MINUS_SRC_ALPHA,
                    SourceFactor.ONE, DestFactor.ONE_MINUS_SRC_ALPHA);
            RenderSystem.depthMask(false);
            RenderSystem.disableCull();
            UPLOADER.draw(mesh, modelView, projection, shader);
        } finally {
            RenderSystem.enableCull();
            RenderSystem.depthMask(true);
            RenderSystem.disableBlend();
            renderType.clearRenderState();
        }
    }

    private static void rebuild(SimSnapshot snapshot, long signature, boolean outline,
                                MapLayerColors colors, VoxelSurface surface, long now) {
        release();
        long start = System.nanoTime();
        TerritoryClaim claim = TerritoryClaim.build(snapshot, TerritoryGround.height(),
                snapshot.size(), FarTerrainClient.seaLevel(), colors);
        // Item 308：色盲辅助的线型读数（开关一拨就跟着重建，所以这一行就是开关的读数留档）。
        LOGGER.info("[colorblind] {}", ColorBlindAid.probeLine(snapshot));
        // 城数之外的兜底：真正吃内存的是采样格数（每格 4 顶点 × 28 字节）。格数超预算就降轮廓，
        // 这样把城数上限从 32 提到 64 也不会在超大棋盘上 OOM。
        boolean mode = outline || TerritoryClaim.fillBudgetExceeded(claim.claimedCells());
        // 艺术路径用加浓版填充（ART_ALPHA 0.55）：俯瞰段是远看分国，0.30 在量化后只剩一层灰调。
        FarGeometry geometry = mode ? claim.outlineGeometry() : claim.artGeometry();
        if (geometry.quadCount() > 0 && !geometry.hasCells()) {
            geometry = geometry.asAnnotation();
        }
        lastClaim = claim;
        lastOutline = mode;
        if (geometry.quadCount() > 0) {
            handle = UPLOADER.upload(geometry);
        }
        BUILD.remember(signature, surface, now);
        if (handle == null) {
            return;
        }
        lastBuildMillis = (System.nanoTime() - start) / 1_000_000L;
        // Item 218：图层诊断行。门禁抓这一行判「同联盟同色 / 异联盟异色 / 交战两侧不同色」，
        // 不靠看图。只在重建时打（切图层、换城、改色都会重建），不每帧刷屏。
        LOGGER.info(colors.diagnosticLine());
        LOGGER.info("[worldbox] 疆域宣称重建（{}）：{} 城 / {} 采样格有主 / {} 四边形 / {} 顶点，{} ms",
                mode ? "轮廓" : "填充", snapshot.cities().size(), claim.claimedCells(),
                geometry.quadCount(), geometry.vertexCount(), lastBuildMillis);
    }

    private static long signature(SimSnapshot snapshot, boolean outline, MapLayerColors colors) {
        long h = 1469598103934665603L;
        h = mix(h, FarTerrainClient.heightmapStamp());
        h = mix(h, snapshot.size());
        h = mix(h, outline ? 1 : 0);
        // Item 218：图层也进签名。切图层不改世界、只改取色，不混这一位就会一直画旧色。
        h = mix(h, colors == null ? 0 : colors.mode().ordinal());
        // Item 308：色盲辅助开关也进签名 —— 拨开关不改世界、只改线型，不混这一位就会一直画旧图。
        h = mix(h, ColorBlindAid.enabled() ? 1 : 2);
        // 高度口径（surfaceYAt / renderedTopYAt）算进签名：A/B 换源时立刻重建，不用等世界改动。
        h = mix(h, "surfaceYAt".equals(TerritoryGround.name()) ? 1 : 2);
        h = mix(h, snapshot.polities().size());
        h = mix(h, snapshot.cities().size());
        for (SimSnapshot.CityInfo city : snapshot.cities()) {
            h = mix(h, city.id());
            h = mix(h, city.x());
            h = mix(h, city.z());
            h = mix(h, city.polityId());
            h = mix(h, city.tier());
            h = mix(h, city.territoryRadius());
        }
        for (SimSnapshot.PolityInfo polity : snapshot.polities()) {
            h = mix(h, polity.id());
            // Item 308 评审：入盟状态也进签名 —— 政体入盟 / 退盟时图层色与边界线型一起变，
            // 不混这一位就会一直画旧图。
            h = mix(h, polity.allianceId());
            // 图层色的而不是王国色：联盟 / 战争图层下换的是这张表里的颜色。
            h = mix(h, colors == null ? polity.colorArgb() : colors.colorOf(polity.id()));
        }
        // 联盟成员表也进签名：联盟 id 变化（新增 / 解散）同样要触发重建。
        for (SimSnapshot.AllianceInfo alliance : snapshot.alliances()) {
            h = mix(h, alliance.allianceId());
        }
        return h;
    }

    private static long mix(long h, long value) {
        h ^= value + 0x9E3779B97F4A7C15L + (h << 6) + (h >>> 2);
        return h;
    }

    /** 重建节流：上次花了多久就等它的 8 倍，夹在 500ms..5s。 */
    public static long rebuildIntervalMillis() {
        if (lastBuildMillis <= 0L) {
            return TerritoryOverlayRenderer.MIN_REBUILD_INTERVAL_MS;
        }
        long interval = lastBuildMillis * 8L;
        return Math.max(TerritoryOverlayRenderer.MIN_REBUILD_INTERVAL_MS,
                Math.min(TerritoryOverlayRenderer.MAX_REBUILD_INTERVAL_MS, interval));
    }

    /** 世界卸载时释放顶点缓冲（和 {@link SandboxPixelRenderer#onLevelUnload(LevelEvent.Unload)} 同步）。 */
    @SubscribeEvent
    public static void onLevelUnload(LevelEvent.Unload event) {
        if (event.getLevel().isClientSide()) {
            release();
        }
    }

    /** 世界卸载 / 关掉领土时释放。 */
    public static void release() {
        if (handle != null) {
            UPLOADER.close(handle);
            handle = null;
        }
        BUILD.clear();
    }

    // ---------------------------------------------------------------- 门禁用

    public static boolean hasGeometry() {
        return handle != null;
    }

    public static long lastBuildMillis() {
        return lastBuildMillis;
    }

    public static boolean outlineMode() {
        return lastOutline;
    }

    public static int claimedCells() {
        return lastClaim == null ? -1 : lastClaim.claimedCells();
    }

    public static TerritoryClaim lastClaim() {
        return lastClaim;
    }
}
