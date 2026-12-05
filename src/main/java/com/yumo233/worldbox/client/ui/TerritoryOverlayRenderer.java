package com.yumo233.worldbox.client.ui;

import com.mojang.blaze3d.systems.RenderSystem;

import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.world.phys.Vec3;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

import org.joml.Matrix4f;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.client.FarTerrainClient;
import com.yumo233.worldbox.client.MeshUploader;
import com.yumo233.worldbox.client.VanillaMeshUploader;
import com.yumo233.worldbox.client.pixel.TerritoryArtLayer;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.sandbox.SandboxDimension;

/**
 * 疆域染色（M4 的第一样画面）：世界盒子那种「按格宣称」的方块拼图。
 *
 * <p>算法在 {@link TerritoryClaim} 里（最近城分割 + 海面/山脊阻断 + 外缘噪声 + 每格亮度抖动 +
 * 同王国深浅两档 + 王国边界描边），这里只管四件事：签名变了就重建、按画法选几何、上传、画。
 * 高度取客户端已有的高度图（{@link FarTerrainClient#surfaceYAt(int, int)}）；只在沙盘维度里画。</p>
 *
 * <p>三态画法（{@code /worldbox ui territory mode fill|outline|off}）：{@code fill} 一格一块、
 * {@code outline} 只画王国界线不填内部格。相机离地超过 {@value #OUTLINE_DISTANCE} 格时，
 * 即便开关是 fill 也自动降成 outline —— 最远视图下逐格四边形会在屏幕上挤成一团闪烁，
 * 只留边界线反而更清楚，也省顶点。</p>
 *
 * <p>顶点缓冲只在「城的位置 / 半径 / 归属 / 王国色 / 高度图 / 画法」变了才重建，而且两次重建至少隔
 * {@value #MIN_REBUILD_INTERVAL_MS} 毫秒；平时每帧就是一次 {@code drawWithShader}，没有 CPU 几何开销。
 * 画在 {@code AFTER_LEVEL}：要压在像素风远景合成之后，不然会被那张全屏四边形盖掉。</p>
 *
 * <p><b>注意：这是老路径。</b>ADR 0012 要求远景一切落在同一套艺术像素网格，所以领土现在画在
 * {@code SandboxPixelRenderer} 的 art RT 里（{@code TerritoryArtLayer}）。本类只在 art RT 不可用时
 * 兜底（像素风关了 {@code -Dworldbox.sandboxPixelLook.off=true} / 着色器没编译过 / 远景网格还没到），
 * 见 {@code TerritoryArtLayer#artPathActive()}；两条路径绝不会同时画。</p>
 *
 * <p>城多到 {@value #FILL_MAX_CITIES} 座以上、或采样格超过 {@value #FILL_MAX_CELLS} 格就自动降成
 * outline：逐格填充的顶点数是按采样格算的，早期 speed 4 跑十几分钟到 60+ 座城、五十多万顶点，每次重建
 * 要几十 MB 临时数组，客户端 2G 堆被打爆过（`java.lang.OutOfMemoryError: Java heap space` @
 * TerritoryClaim$Builder.vertex）。现在城数粗筛 64 座 + 采样格硬预算 6.4 万格两道闸。</p>
 */
@OnlyIn(Dist.CLIENT)
@EventBusSubscriber(modid = WorldBoxMod.MODID, value = Dist.CLIENT)
public final class TerritoryOverlayRenderer {

    private static final MeshUploader UPLOADER = new VanillaMeshUploader();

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

    private static MeshUploader.MeshHandle handle;
    private static long builtSignature = Long.MIN_VALUE;
    private static long lastRebuildAtMillis = 0L;
    private static long lastBuildMillis = -1L;
    private static int lastClaimedCells = -1;
    private static int lastQuads = -1;
    private static boolean lastOutline = false;
    private static TerritoryClaim lastClaim;

    private TerritoryOverlayRenderer() {}

    @SubscribeEvent
    public static void onRenderLevelStage(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_LEVEL) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null || !SandboxDimension.isSandbox(minecraft.level)) {
            release();
            return;
        }
        // 老路径守门：art RT 画得通时领土归 TerritoryArtLayer 画，这里一根线都不许再画
        // （同一块领土叠两遍 = 原生分辨率那层盖住像素网格，ADR 0012 白做）
        if (TerritoryArtLayer.fillInArtPath()) {
            release();
            return;
        }
        SimSnapshot snapshot = SimClientState.snapshot();
        if (snapshot == null || !snapshot.territory()) {
            release();
            return;
        }

        Camera camera = event.getCamera();
        Vec3 cameraPos = camera.getPosition();
        // 最远视图：相机离地 > 600 格就只画轮廓，逐格填充在这个距离上会闪成一片
        boolean outline = snapshot.territoryOutline()
                || cameraPos.y - FarTerrainClient.seaLevel() > OUTLINE_DISTANCE
                || snapshot.cities().size() > FILL_MAX_CITIES;

        long signature = signature(snapshot, outline);
        if (handle == null || signature != builtSignature) {
            long now = System.currentTimeMillis();
            // handle 为空（第一次 / 刚切出过沙盘）必须立刻重建，不等节流窗口
            if (handle == null || now - lastRebuildAtMillis >= rebuildIntervalMillis()) {
                rebuild(snapshot, signature, outline);
            }
        }
        if (handle == null) {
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
            RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F);
            // debugQuads 自带的透明状态是 NO_TRANSPARENCY，这里补上混合，alpha 0.30 才看得见地面
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            RenderSystem.depthMask(false);
            RenderSystem.disableCull();
            UPLOADER.draw(handle, modelView, event.getProjectionMatrix(), shader);
        } finally {
            RenderSystem.enableCull();
            RenderSystem.depthMask(true);
            RenderSystem.disableBlend();
            renderType.clearRenderState();
        }
    }

    /** 城的坐标 / 半径 / 归属 / 王国色 + 棋盘尺寸 + 高度图版本 + 画法，任一变化都要重建。 */
    private static long signature(SimSnapshot snapshot, boolean outline) {
        long h = 1469598103934665603L;
        h = mix(h, FarTerrainClient.heightmapStamp());
        h = mix(h, snapshot.size());
        h = mix(h, outline ? 1L : 0L);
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
            h = mix(h, polity.colorArgb());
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

    private static void rebuild(SimSnapshot snapshot, long signature, boolean outline) {
        release();
        lastRebuildAtMillis = System.currentTimeMillis();
        long start = System.nanoTime();
        TerritoryClaim claim = TerritoryClaim.build(snapshot,
                (x, z) -> FarTerrainClient.surfaceYAt(x, z),
                snapshot.size(), FarTerrainClient.seaLevel());
        var geometry = outline ? claim.outlineGeometry() : claim.geometry();
        if (geometry.quadCount() > 0 && !geometry.hasCells()) {
            geometry = geometry.asAnnotation();
        }
        builtSignature = signature;
        lastClaim = claim;
        lastClaimedCells = claim.claimedCells();
        lastQuads = geometry.quadCount();
        lastOutline = outline;
        if (geometry.quadCount() == 0) {
            return;
        }
        handle = UPLOADER.upload(geometry);
        lastBuildMillis = (System.nanoTime() - start) / 1_000_000L;
        WorldBoxMod.LOGGER.info("[worldbox] 疆域宣称重建（{}）：{} 城 / {} 采样格有主 / {} 四边形 / {} 顶点，{} ms",
                outline ? "只画轮廓" : "逐格填充", snapshot.cities().size(), claim.claimedCells(),
                geometry.quadCount(), geometry.vertexCount(), lastBuildMillis);
    }

    private static void release() {
        if (handle != null) {
            UPLOADER.close(handle);
            handle = null;
        }
        builtSignature = Long.MIN_VALUE;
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

    /** 上一次是按哪种画法建的（true = 只画轮廓）。 */
    public static boolean outlineMode() {
        return lastOutline;
    }

    /** 上一次重建的宣称图（M4-5b 门禁从这里取采样格数组算数字）。 */
    public static TerritoryClaim lastClaim() {
        return lastClaim;
    }
}