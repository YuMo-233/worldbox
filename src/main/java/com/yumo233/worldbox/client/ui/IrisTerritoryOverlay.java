package com.yumo233.worldbox.client.ui;

import org.joml.Matrix4f;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.yumo233.worldbox.Config;
import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.client.IrisCompat;
import com.yumo233.worldbox.client.MeshUploader;
import com.yumo233.worldbox.client.ViewState;
import com.yumo233.worldbox.far.FarGeometry;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.sandbox.SandboxDimension;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.LevelEvent;

/** 光影启用时，用世界坐标在本帧主目标上绘制领土。 */
@OnlyIn(Dist.CLIENT)
public final class IrisTerritoryOverlay {
    /** 原版半透明位置色四边形，逐片元测深，只写颜色。 */
    private static final RenderType TERRITORY = RenderType.debugStructureQuads();
    private static final int BORDER_ALPHA_MIN = 180;
    /** 俯瞰填充保留原有透明度，露出底下的地形明暗。 */
    private static final float OVERVIEW_FILL_ALPHA_SCALE = 0.70F;

    private static FarGeometry uploadedGeometry;
    private static float uploadedOpacity;
    private static VertexBuffer buffer;
    private static long lastLogAt;

    private IrisTerritoryOverlay() {}

    public static void register(IEventBus ignoredModBus) {
        NeoForge.EVENT_BUS.register(IrisTerritoryOverlay.class);
    }

    /** 光影正在使用、光影领土路径已开启且当前处于沙盘时接管绘制。 */
    public static boolean active() {
        if (!IrisCompat.active() || !Config.IRIS_TERRITORY_SCREEN_SPACE.get()) {
            return false;
        }
        Minecraft minecraft = Minecraft.getInstance();
        return minecraft.level != null && SandboxDimension.isSandbox(minecraft.level);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onRenderLevelStage(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_LEVEL) {
            return;
        }
        if (!active()) {
            releaseBuffer();
            return;
        }
        SimSnapshot snapshot = SimClientState.snapshot();
        if (snapshot == null || snapshot.cities().isEmpty()) {
            release();
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.screen != null) {
            return;
        }

        Vec3 camera = event.getCamera().getPosition();
        boolean overview = ViewState.get().progress() >= 0.5F;
        TerritoryClaim claim = null;
        if (snapshot.territory()) {
            claim = TerritoryOverlayRenderer.claimFor(snapshot, MapLayerColors.current(snapshot));
            FarGeometry geometry = overview ? claim.artGeometry() : claim.outlineGeometry();
            if (geometry.quadCount() > 0) {
                float opacity = overview ? 1.0F : TerritoryOverlayRenderer.lineOpacity(minecraft, camera.y);
                uploadIfNeeded(geometry, overview, opacity);
            } else {
                releaseBuffer();
            }
        } else {
            releaseBuffer();
        }
        MeshUploader.MeshHandle highlight = TerritoryOverlayRenderer.highlightedMesh(snapshot, claim);
        if (buffer == null && highlight == null) {
            return;
        }

        // 世界已结束，手部和 GUI 还没清深度。事件的相机和矩阵与主目标属于同一轮绘制。
        minecraft.getMainRenderTarget().bindWrite(true);
        Matrix4f modelView = new Matrix4f(event.getModelViewMatrix())
                .translate((float) -camera.x, (float) -camera.y, (float) -camera.z);
        TERRITORY.setupRenderState();
        try {
            RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F);
            if (buffer != null) {
                buffer.bind();
                buffer.drawWithShader(modelView, event.getProjectionMatrix(), RenderSystem.getShader());
            }
            if (highlight != null) {
                VertexBuffer highlightBuffer = highlight.vertexBuffer();
                highlightBuffer.bind();
                highlightBuffer.drawWithShader(modelView, event.getProjectionMatrix(), RenderSystem.getShader());
            }
        } finally {
            VertexBuffer.unbind();
            TERRITORY.clearRenderState();
        }

        long now = System.currentTimeMillis();
        if (buffer != null && now - lastLogAt >= 1000L) {
            lastLogAt = now;
            // screen=true 是既有取证脚本匹配的功能开关标记。
            WorldBoxMod.LOGGER.info("[iris-territory] screen=true mode={} quads={} depth=world",
                    overview ? "fill+border" : "border", uploadedGeometry.quadCount());
        }
    }

    private static void uploadIfNeeded(FarGeometry geometry, boolean overview, float opacity) {
        if (geometry == uploadedGeometry && opacity == uploadedOpacity) {
            return;
        }
        uploadedGeometry = null;
        int byteCount = geometry.quadVerts.length * TERRITORY.format().getVertexSize();
        try (ByteBufferBuilder bytes = new ByteBufferBuilder(byteCount)) {
            BufferBuilder vertices = new BufferBuilder(bytes, TERRITORY.mode(), TERRITORY.format());
            float[] positions = geometry.positions;
            for (int vertex : geometry.quadVerts) {
                int position = vertex * 3;
                int color = geometry.colors[vertex];
                int alpha = color >>> 24;
                float scale = overview && alpha < BORDER_ALPHA_MIN ? OVERVIEW_FILL_ALPHA_SCALE : opacity;
                vertices.addVertex(positions[position], positions[position + 1], positions[position + 2])
                        .setColor(color & 0xFF, (color >> 8) & 0xFF, (color >> 16) & 0xFF, (int) (alpha * scale));
            }
            if (buffer == null) {
                buffer = new VertexBuffer(VertexBuffer.Usage.DYNAMIC);
            }
            buffer.bind();
            try {
                buffer.upload(vertices.buildOrThrow());
            } finally {
                VertexBuffer.unbind();
            }
        }
        uploadedGeometry = geometry;
        uploadedOpacity = opacity;
    }

    @SubscribeEvent
    public static void onLevelUnload(LevelEvent.Unload event) {
        if (event.getLevel().isClientSide()) {
            release();
        }
    }

    private static void release() {
        releaseBuffer();
        TerritoryOverlayRenderer.clearIrisClaim();
    }

    private static void releaseBuffer() {
        if (buffer != null) {
            buffer.close();
            buffer = null;
        }
        uploadedGeometry = null;
    }
}
