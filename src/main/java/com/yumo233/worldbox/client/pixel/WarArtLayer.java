package com.yumo233.worldbox.client.pixel;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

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
import com.yumo233.worldbox.client.FarTerrainClient;
import com.yumo233.worldbox.client.MeshUploader;
import com.yumo233.worldbox.client.VanillaMeshUploader;
import com.yumo233.worldbox.client.ViewState;
import com.yumo233.worldbox.client.ui.SimClientState;
import com.yumo233.worldbox.client.ui.TerritoryClaim;
import com.yumo233.worldbox.far.FarGeometry;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.sim.SimEventKind;

/**
 * 战争层在<b>艺术像素缓冲</b>里的一步（ADR 0015 / 工单 Item 104）。
 *
 * <p>三样东西，全部由 {@link WarArtGeometry} 算几何、这里只管状态与上传：</p>
 *
 * <ul>
 *   <li><b>战线</b>：交战两国互相接壤的那段国界描红（俯瞰段）。</li>
 *   <li><b>血迹 / 破城火焰</b>：按快照里的 {@link SimEventKind#BATTLE} 事件在本地养一份战场痕迹
 *       （状态机在 {@link WarTraceBook}，这里只负责画），墙钟 10 秒后自行消失（两段都画，近景段只留这个）。</li>
 *   <li><b>行军虚线</b>：从军队当前位置到目标城，颜色取该军王国色（俯瞰段）。</li>
 * </ul>
 *
 * <p>画在 {@link SandboxPixelRenderer#drawTerritory} 的领土缓冲里、领土层之后：深度已经从 art RT
 * 拷来，合成时又在量化之后叠上去，所以半透明红/橙不会被调色板压成色块。量化系数恒为 0，
 * 一个 uniform 都不碰（{@link #QUANTIZE}）。</p>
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
    private static MeshUploader.MeshHandle bloodHandle;
    private static MeshUploader.MeshHandle marchHandle;
    private static int lastBloodQuads;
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

        // 1) 血迹与火焰：两段都画
        FarGeometry blood = WarArtGeometry.blood(traceBook.traces(), now,
                WarTraceBook.TRACE_LIFETIME_NANOS, height);
        bloodHandle = reupload(bloodHandle, blood, false);
        lastBloodQuads = blood.quadCount();
        if (bloodHandle != null) {
            // 近景段 art RT 的深度来自远景网格那层壳，和真实地面差得远，开着深度测试会被整片挡掉
            // （领土填充就是因为这个改回主帧缓冲的）。血迹只在战场附近出现，近景段直接免深度画，
            // 保证「走过战场还看得见」；俯瞰段有正确壳面可依，照常测深度。
            drawGeometry(bloodHandle, modelView, projection, overview);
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
                    target.x(), target.z(), snapshot.polityColor(army.polityId())));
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
            if (!depthTest) {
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
     * 后面跟取证用的明细：{@code bloodq=上一帧血点四边形数 marchq=上一帧虚线四边形数 captured=破城痕迹数
     * march0=首条虚线 起点x,起点z->终点x,终点z}（没有虚线时 {@code march0=none}）。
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
                        + " bloodq=%d marchq=%d captured=%d march0=%s",
                wars, live, stains, line, overviewPhase() ? "OVERVIEW" : "NEAR",
                lastBloodQuads, lastMarchQuads, captured, march0);
    }

    /** 存活痕迹数（门禁 / 测试用）。 */
    public static int liveTraces() {
        return traceBook.size();
    }

    /** 最近一帧画出来的血点四边形数（门禁取证用）。 */
    public static int lastBloodQuads() {
        return lastBloodQuads;
    }

    /** 当前行军虚线数。 */
    public static int lastLineCount() {
        return lastLineCount;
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
        if (bloodHandle != null) {
            UPLOADER.close(bloodHandle);
            bloodHandle = null;
        }
        lastBloodQuads = 0;
        traceBook.clear();
        claim = null;
        claimSignature = Long.MIN_VALUE;
    }

    private static long mix(long h, long value) {
        h ^= value + 0x9E3779B97F4A7C15L + (h << 6) + (h >>> 2);
        return h;
    }
}
