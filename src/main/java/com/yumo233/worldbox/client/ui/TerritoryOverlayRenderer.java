package com.yumo233.worldbox.client.ui;

import com.mojang.blaze3d.systems.RenderSystem;

import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.world.phys.Vec3;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.event.level.LevelEvent;

import org.joml.Matrix4f;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.client.FarTerrainClient;
import com.yumo233.worldbox.client.LiveFov;
import com.yumo233.worldbox.client.MeshUploader;
import com.yumo233.worldbox.client.ProjectionMorph;
import com.yumo233.worldbox.client.VanillaMeshUploader;
import com.yumo233.worldbox.client.pixel.TerritoryArtLayer;
import com.yumo233.worldbox.far.FarGeometry;
import com.yumo233.worldbox.far.VoxelSurface;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.sandbox.SandboxDimension;

/**
 * 疆域染色（M4 的第一样画面）：世界盒子那种「按格宣称」的方块拼图。
 *
 * <p>算法在 {@link TerritoryClaim} 里（最近城分割 + 海面/山脊阻断 + 外缘噪声 + 4 方块量化的同色块 +
 * 内外双层边界），这里只管四件事：签名变了就重建、按画法选几何、上传、画。
 * 高度取 {@link TerritoryGround}（默认渲染顶面，{@code -Dworldbox.territory.height=raw} 切回原始高度图）；
 * 只在沙盘维度里画。</p>
 *
 * <p>画法与 {@code /worldbox ui territory mode fill|outline|off} 无关地<b>只画边界线</b>：
 * 工单 Item 166 第 8 条照原版取证 —— 高分辨率 3D 世界视图内部色是 {@code _color_clear}（不填色），
 * 只有低分辨率像素地图才填内部色；所以这条近景 3D 路径只出一条 1 格宽、闭合的王国界线。
 * 线宽 1 格（{@code sandbox} 那条路径是双层各 {@link TerritoryClaim#BORDER_WIDTH} 格），
 * 颜色取提亮档（这条路径只画一层，{@code buildGeometry(…, 1, 255, 1.0F)} 的单层用的就是内层提亮色），
 * alpha 由 {@link #lineOpacity} 按视野缩放插值：贴地 {@value #MIN_LINE_OPACITY}、拉远升到 0.78，
 * 对应原版 {@code getMapOpacity() = clamp(getCameraScaleZoom()*0.3, 0, 0.78)}，只是下限抬高了
 * （原版口径的 0.3 在草地上看不见，Item 166 实测）。</p>
 *
 * <p>顶点缓冲只在「城的位置 / 半径 / 归属 / 王国色 / 高度图」变了才重建，而且两次重建至少隔
 * {@value #MIN_REBUILD_INTERVAL_MS} 毫秒；平时每帧就是一次 {@code drawWithShader}，没有 CPU 几何开销。
 * 画在 {@code AFTER_LEVEL}：要压在像素风远景合成之后，不然会被那张全屏四边形盖掉。</p>
 *
 * <p><b>注意：这是老路径。</b>ADR 0012 要求远景一切落在同一套艺术像素网格，所以领土现在画在
 * {@code SandboxPixelRenderer} 的 art RT 里（{@code TerritoryArtLayer}）。本类只在 art RT 不可用时
 * 兜底（像素风关了 {@code -Dworldbox.sandboxPixelLook.off=true} / 着色器没编译过 / 远景网格还没到），
 * 见 {@code TerritoryArtLayer#artPathActive()}；两条路径绝不会同时画。</p>
 *
 * <p>城多到 {@value #FILL_MAX_CITIES} 座以上、或采样格超过 {@value #FILL_MAX_CELLS} 格时，
 * 艺术路径自动降成 outline：逐格填充的顶点数是按采样格算的，早期 speed 4 跑十几分钟到 60+ 座城、
 * 五十多万顶点，每次重建要几十 MB 临时数组，客户端 2G 堆被打爆过（`java.lang.OutOfMemoryError:
 * Java heap space` @ TerritoryClaim$Builder.vertex）。现在城数粗筛 64 座 + 采样格硬预算 6.4 万格两道闸。</p>
 */
@OnlyIn(Dist.CLIENT)
@EventBusSubscriber(modid = WorldBoxMod.MODID, value = Dist.CLIENT)
public final class TerritoryOverlayRenderer {

    private static final VanillaMeshUploader UPLOADER = new VanillaMeshUploader();

    /** 相机离地超过这么多格 → 自动只画轮廓（最远视图）。 */
    public static final double OUTLINE_DISTANCE = 600.0;
    /** 城数超过这个值就只画轮廓：逐格填充的顶点数按采样格算，城一多就几十万顶点、每帧几十 MB 临时数组。 */
    public static final int FILL_MAX_CITIES = TerritoryClaim.FILL_MAX_CITIES;

    /** 逐格填充的采样格预算（定义在 {@link TerritoryClaim}，跟填充几何一起走）。 */
    public static final int FILL_MAX_CELLS = TerritoryClaim.FILL_MAX_CELLS;

    /**
     * 两次重建之间的最小间隔（毫秒）。签名变了就立刻重建，但城多的时候（实测 speed 4 十四分钟
     * 自跑到 98 城）每帧都要重建一遍几何（约 32MB），客户端 2g 堆会被反复分配压爆：
     * {@code OutOfMemoryError: Java heap space} at {@code TerritoryClaim$Builder.vertex}。
     * 所以最差每 500ms 重建一次，中间的帧继续画旧句柄 —— 画面最多慢半拍，不崩。
     */
    public static final long MIN_REBUILD_INTERVAL_MS = 500L;

    /** 重建间隔的上限：一次重建太贵（城多）时按上次耗时自适应放宽，最多这么久重建一次。 */
    public static final long MAX_REBUILD_INTERVAL_MS = 5000L;

    /**
     * 边界线浓度的下限（Item 166）：贴地 zoom=1 时原版口径只给 0.3，近景那根 1 格宽的线
     * 在草地上等于没画（云端开/关差分读数「开 3035 / 关 4270 像素」）。抬到 0.62 后同一个
     * 场景开 &gt; 关；拉远仍按 {@code zoom*0.3} 升到 0.78 上限。
     */
    public static final float MIN_LINE_OPACITY = 0.62F;

    private static final TerritoryMeshBuild BUILD = new TerritoryMeshBuild();
    private static MeshUploader.MeshHandle handle;
    private static long lastBuildMillis = -1L;
    private static int lastClaimedCells = -1;
    private static int lastQuads = -1;
    private static boolean lastOutline = false;
    private static TerritoryClaim lastClaim;

    /** 临时轮廓由三条路径共用，命中变化时独立于基础领土网格更新。 */
    private static TerritoryClaim highlightClaim;
    private static int highlightPolityId;
    private static int highlightColor;
    private static MeshUploader.MeshHandle highlightHandle;

    /** 光影和临时轮廓的宣称图沿用现有签名和重建间隔，缓存按关卡实例区分。 */
    private static ClientLevel irisClaimLevel;
    private static VoxelSurface irisClaimSurface;
    private static TerritoryClaim irisClaim;
    private static long irisClaimSignature = Long.MIN_VALUE;
    private static long irisClaimAtMillis;

    private TerritoryOverlayRenderer() {}

    @SubscribeEvent
    public static void onRenderLevelStage(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_LEVEL) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null || !SandboxDimension.isSandbox(minecraft.level)) {
            release();
            releaseHighlight();
            return;
        }
        SimSnapshot snapshot = SimClientState.snapshot();
        if (snapshot == null || snapshot.cities().isEmpty()) {
            release();
            releaseHighlight();
            return;
        }
        // 光影领土路径启用时，本阶段由 IrisTerritoryOverlay 提交几何。
        if (IrisTerritoryOverlay.active()) {
            release();
            return;
        }
        // 老路径守门：art RT 画得通时领土归 TerritoryArtLayer 画，这里一根线都不许再画
        // （同一块领土叠两遍 = 原生分辨率那层盖住像素网格，ADR 0012 白做）
        if (TerritoryArtLayer.fillInArtPath()) {
            release();
            return;
        }
        Camera camera = event.getCamera();
        Vec3 cameraPos = camera.getPosition();

        TerritoryClaim claim = null;
        if (snapshot.territory()) {
            // 图层（Item 218）：近景兜底路径的边界线色同样跟着图层走。
            MapLayerColors colors = MapLayerColors.current(snapshot);
            long signature = signature(snapshot, colors);
            VoxelSurface surface = FarTerrainClient.renderedSurface();
            long now = System.currentTimeMillis();
            if (BUILD.shouldRebuild(signature, surface, handle != null, now, rebuildIntervalMillis())) {
                rebuild(snapshot, signature, colors, surface, now);
            }
            claim = lastClaim;
        } else {
            release();
        }
        MeshUploader.MeshHandle highlight = highlightedMesh(snapshot, claim);
        if (handle == null && highlight == null) {
            return;
        }

        Matrix4f modelView = new Matrix4f(event.getModelViewMatrix())
                .translate((float) -cameraPos.x, (float) -cameraPos.y, (float) -cameraPos.z);

        RenderType renderType = RenderType.debugQuads();
        renderType.setupRenderState();
        try {
            // 着色器必须自己钉死：RenderSystem.getShader() 是上一个渲染步骤留下的那个，俯瞰段实测拿到
            // 的是地形着色器，领土几何只有 Position + Color，会被它采样成一片平色（看起来像没画）。
            ShaderInstance shader = GameRenderer.getPositionColorShader();
            RenderSystem.setShader(GameRenderer::getPositionColorShader);
            // debugQuads 自带的透明状态是 NO_TRANSPARENCY，这里补上混合，alpha 0.30 才看得见地面
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            RenderSystem.depthMask(false);
            RenderSystem.disableCull();
            if (handle != null) {
                RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, lineOpacity(minecraft, cameraPos.y));
                UPLOADER.draw(handle, modelView, event.getProjectionMatrix(), shader);
            }
            if (highlight != null) {
                RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F);
                UPLOADER.draw(highlight, modelView, event.getProjectionMatrix(), shader);
            }
        } finally {
            // Item 193：shaderColor 是全局状态（RenderSystem.shaderColor，默认 {1,1,1,1}），之后画的所有东西
            // 都还会再乘它一遍 —— GUI 的文字、面板、按钮全在 AFTER_LEVEL 之后画，还回去之前整层 GUI
            // 就被乘上这里的 opacity（拉满 0.78），玩家看到的是「面板和字全变淡」。放 finally：几何上传
            // 抛异常也要还。兄弟类 TerritoryArtLayer / WarArtLayer 写的是 (1,1,1,1)，所以它们不用还。
            RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F);
            RenderSystem.enableCull();
            RenderSystem.depthMask(true);
            RenderSystem.disableBlend();
            renderType.clearRenderState();
        }
    }

    /**
     * 边界线不透明度：照原版 {@code getMapOpacity() = clamp(zoom*0.3, 0, 0.78)}，
     * {@code zoom = clamp(视野半高 / 20, 1, 30)}（原版是 {@code clamp(orthographicSize/20, 1, 30)}）。
     *
     * <p>视野半高取 {@link ProjectionMorph#viewHalfHeight}：贴地时被夹到最小值 8 格 ⇒ zoom = 1，
     * 相机爬高后半高变大 ⇒ 一路升到 0.78 上限。线色顶点自带的 alpha 是 255（见 {@link #rebuild}），
     * 所以这里乘出来的就是最终 alpha，拉满正好是 0.78。</p>
     *
     * <p>下限 0.3 → {@value #MIN_LINE_OPACITY}（Item 166）：近景贴地整条线只有 0.3 浓度，
     * 王国色再怎么提亮也被草地吃掉（云端差分读数「开 3035 / 关 4270 像素」，开了反而更少）。
     * 0.62 是修后实测能稳压关掉那一帧的下限，拉远仍按 zoom*0.3 升到 0.78。</p>
     */
    static float lineOpacity(Minecraft minecraft, double cameraY) {
        double halfHeight = ProjectionMorph.viewHalfHeight(cameraY, FarTerrainClient.seaLevel(),
                LiveFov.fovY(minecraft));
        float zoom = (float) Math.max(1.0, Math.min(30.0, halfHeight / 20.0));
        return Math.max(MIN_LINE_OPACITY, Math.min(0.78F, zoom * 0.3F));
    }

    /** 城的坐标 / 半径 / 归属 / 王国色 + 棋盘尺寸 + 高度图版本 + 图层，任一变化都要重建。 */
    private static long signature(SimSnapshot snapshot, MapLayerColors colors) {
        long h = 1469598103934665603L;
        h = mix(h, FarTerrainClient.heightmapStamp());
        h = mix(h, snapshot.size());
        // Item 218：图层位进签名，切图层立刻重建（世界没变、只是取色变了）。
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
            // Item 308 评审：入盟状态也进签名，入盟 / 退盟时立刻重建。
            h = mix(h, polity.allianceId());
            h = mix(h, colors == null ? polity.colorArgb() : colors.colorOf(polity.id()));
        }
        // 联盟成员表也进签名：联盟 id 变化同样要触发重建。
        for (SimSnapshot.AllianceInfo alliance : snapshot.alliances()) {
            h = mix(h, alliance.allianceId());
        }
        return h;
    }

    private static long mix(long h, long value) {
        h ^= value + 0x9E3779B97F4A7C15L + (h << 6) + (h >>> 2);
        return h;
    }

    /**
     * 本次允许的重建间隔：上次重建花了多久就至少等它 8 倍时间，夹在
     * {@value #MIN_REBUILD_INTERVAL_MS}~{@value #MAX_REBUILD_INTERVAL_MS} 之间。
     * 城少时（重建几毫秒）不受影响，城多时（一次 400ms+）把重建 CPU 压在 12% 以内，
     * 不然渲染线程 96% 都花在重建上，连客户端指令都会超时。
     */
    private static long rebuildIntervalMillis() {
        if (lastBuildMillis <= 0L) {
            return MIN_REBUILD_INTERVAL_MS;
        }
        long wanted = lastBuildMillis * 8L;
        return Math.max(MIN_REBUILD_INTERVAL_MS, Math.min(MAX_REBUILD_INTERVAL_MS, wanted));
    }

    private static void rebuild(SimSnapshot snapshot, long signature, MapLayerColors colors,
                                VoxelSurface surface, long now) {
        release();
        long start = System.nanoTime();
        TerritoryClaim claim = TerritoryClaim.build(snapshot, TerritoryGround.height(),
                snapshot.size(), FarTerrainClient.seaLevel(), colors);
        // Item 308：色盲辅助的线型读数（开关一拨就跟着重建，所以这一行就是开关的读数留档）。
        WorldBoxMod.LOGGER.info("[colorblind] {}", ColorBlindAid.probeLine(snapshot));
        // 近景 3D：只画一层、1 格宽、闭合的王国界线，顶点 alpha 拉满 255，
        // 实际浓度交给每帧的 setShaderColor(…, opacity)（见 lineOpacity）。
        var geometry = claim.buildGeometry(TerritoryClaim.Mode.OUTLINE, TerritoryClaim.ALPHA, 1, 255, 1.0F);
        if (geometry.quadCount() > 0 && !geometry.hasCells()) {
            geometry = geometry.asAnnotation();
        }
        lastClaim = claim;
        lastClaimedCells = claim.claimedCells();
        lastQuads = geometry.quadCount();
        lastOutline = true;
        if (lastQuads > 0) {
            handle = UPLOADER.upload(geometry);
        }
        BUILD.remember(signature, surface, now);
        if (handle == null) {
            return;
        }
        lastBuildMillis = (System.nanoTime() - start) / 1_000_000L;
        // Item 218：图层诊断行（和艺术路径同一格式，门禁只认 `[map-layer]` 前缀）。
        WorldBoxMod.LOGGER.info(colors.diagnosticLine());
        WorldBoxMod.LOGGER.info("[worldbox] 疆域宣称重建（{}）：{} 城 / {} 采样格有主 / {} 四边形 / {} 顶点，{} ms，高度={}",
                "只画边界线", snapshot.cities().size(), claim.claimedCells(),
                geometry.quadCount(), geometry.vertexCount(), lastBuildMillis, TerritoryGround.name());
    }

    private static void release() {
        if (handle != null) {
            UPLOADER.close(handle);
            handle = null;
        }
        BUILD.clear();
    }

    /** 上一次重建花了多少毫秒（调试 / 门禁用）。 */
    public static long lastBuildMillis() {
        return lastBuildMillis;
    }

    /** 当前有没有几何在显卡上（调试 / 门禁用）。 */
    public static boolean hasGeometry() {
        return handle != null;
    }

    /** 上一次重建时有多少个采样格被宣称（调试 / 门禁用）。 */
    public static int claimedCells() {
        return lastClaimedCells;
    }

    /** 上一次重建出来的四边形数（调试 / 门禁用）。 */
    public static int quads() {
        return lastQuads;
    }

    /** 根据当前工具命中返回临时轮廓，基础领土关闭时按同一规则计算宣称图。 */
    public static MeshUploader.MeshHandle highlightedMesh(SimSnapshot snapshot, TerritoryClaim claim) {
        int polityId = PlayerTools.highlightedPolity();
        SimSnapshot.PolityInfo polity = polityId > 0 ? snapshot.polity(polityId) : null;
        if (polity == null) {
            releaseHighlight();
            return null;
        }
        if (claim == null) {
            claim = claimFor(snapshot, MapLayerColors.current(snapshot));
        }
        int color = polity.colorArgb();
        if (claim != highlightClaim || polityId != highlightPolityId || color != highlightColor) {
            releaseHighlight();
            FarGeometry geometry = claim.highlightedOutline(polityId, color);
            if (geometry.quadCount() > 0) {
                highlightHandle = UPLOADER.upload(geometry.asAnnotation(), false);
            }
            highlightClaim = claim;
            highlightPolityId = polityId;
            highlightColor = color;
        }
        return highlightHandle;
    }

    private static void releaseHighlight() {
        if (highlightHandle != null) {
            UPLOADER.close(highlightHandle);
            highlightHandle = null;
        }
        highlightClaim = null;
        highlightPolityId = 0;
    }

    @SubscribeEvent
    public static void onLevelUnload(LevelEvent.Unload event) {
        if (event.getLevel().isClientSide()) {
            release();
            releaseHighlight();
            clearIrisClaim();
        }
    }

    /** 给光影路径和临时轮廓提供当前关卡的宣称图。 */
    public static TerritoryClaim claimFor(SimSnapshot snapshot, MapLayerColors colors) {
        if (snapshot == null) {
            return null;
        }
        ClientLevel level = Minecraft.getInstance().level;
        VoxelSurface surface = FarTerrainClient.renderedSurface();
        // 同一高度图也会随镜头切换更换远景采样面。旧领土高度会落到新地面下。
        boolean sameGround = irisClaim != null && irisClaimLevel == level && irisClaimSurface == surface;
        long signature = signature(snapshot, colors);
        if (sameGround && signature == irisClaimSignature) {
            return irisClaim;
        }
        long now = System.currentTimeMillis();
        if (sameGround && now - irisClaimAtMillis < rebuildIntervalMillis()) {
            return irisClaim;
        }
        irisClaim = TerritoryClaim.build(snapshot, TerritoryGround.height(),
                snapshot.size(), FarTerrainClient.seaLevel(), colors);
        irisClaimLevel = level;
        irisClaimSurface = surface;
        irisClaimSignature = signature;
        irisClaimAtMillis = now;
        return irisClaim;
    }

    static void clearIrisClaim() {
        irisClaim = null;
        irisClaimLevel = null;
        irisClaimSurface = null;
    }

    /** 上一次是按哪种画法建的（true = 只画轮廓）。 */
    public static boolean outlineMode() {
        return lastOutline;
    }

    /** 上一次重建的宣称图（M4-5b 门禁从这里取采样格数组算数字）。 */
    public static TerritoryClaim lastClaim() {
        return lastClaim;
    }
}
