package com.yumo233.worldbox.client.setup;

import java.util.Arrays;
import java.util.Objects;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.yumo233.worldbox.client.FarTerrainClient;
import com.yumo233.worldbox.client.ui.SimClientState;
import com.yumo233.worldbox.far.OceanPlane;
import com.yumo233.worldbox.far.SeamMask;
import com.yumo233.worldbox.far.VoxelSurface;
import com.yumo233.worldbox.far.VoxelTerrainMap;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.sandbox.SetupSites.Reason;

import net.minecraft.client.renderer.RenderType;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.system.MemoryStack;

/** 每条绘制路径只保留当前城址的一份局部预览。 */
final class PlacementWorldRenderer {
    private static final RenderType TYPE = RenderType.debugQuads();
    private static final float LIFT = 0.045F;
    private static final SurfaceMesh REAL = new SurfaceMesh();
    private static final SurfaceMesh FAR = new SurfaceMesh();
    private static final SurfaceMesh IRIS_FAR = new SurfaceMesh();
    private static PlacementSurfaceGeometry.Sites sites;
    private static SimSnapshot snapshot;

    private PlacementWorldRenderer() {}

    static float farTop(VoxelSurface surface, int x, int z, boolean iris) {
        return iris ? Math.max(surface.renderedTopY(x, z) - SeamMask.SINK_DEPTH, OceanPlane.height(surface.seaLevel()))
                : Math.max(surface.renderedTopY(x, z), surface.seaLevel() - VoxelTerrainMap.WATER_DROP);
    }

    static Reason reasonAt(int x, int z) {
        var current = sites();
        return current == null ? Reason.OUT_OF_BOUNDS : current.reasonAt(x, z);
    }

    private static PlacementSurfaceGeometry.Sites sites() {
        var grid = SetupClientState.grid();
        if (grid == null) return null;
        var map = FarTerrainClient.heightmap();
        var latest = SimClientState.snapshot();
        if (sites != null && sites.grid() == grid && sites.map() == map && snapshot == latest) return sites;
        int[] cities = cityCoords(latest, grid.size());
        if (sites == null || sites.grid() != grid || sites.map() != map || !Arrays.equals(sites.cities(), cities)) {
            sites = new PlacementSurfaceGeometry.Sites(grid, map, cities);
        }
        snapshot = latest;
        return sites;
    }

    private static int[] cityCoords(SimSnapshot current, int boardSize) {
        if (current == null || current.size() != boardSize || current.cities().isEmpty()) return new int[0];
        int[] coords = new int[current.cities().size() * 2];
        int at = 0;
        for (var city : current.cities()) {
            coords[at++] = city.x();
            coords[at++] = city.z();
        }
        return coords;
    }

    enum Surface { REAL, FAR, IRIS_FAR }

    static void draw(Matrix4f modelView, Matrix4f projection, Surface layer, boolean canvas) {
        var selected = preview();
        if (selected == null) return;
        var current = sites();
        if (current == null || current.map() == null || current.map().size() != current.grid().size()) return;
        VoxelSurface surface = layer == Surface.REAL ? null : FarTerrainClient.renderedSurface();
        if (layer != Surface.REAL && (surface == null || surface.size() != current.grid().size())) return;
        SurfaceMesh mesh = switch (layer) {
            case REAL -> REAL;
            case FAR -> FAR;
            case IRIS_FAR -> IRIS_FAR;
        };
        mesh.prepare(current, surface, layer);
        mesh.preparePreview(selected);
        if (mesh.previewMesh == null) return;
        drawMesh(mesh.previewMesh, modelView, projection, canvas);
    }

    private static void drawMesh(Region mesh, Matrix4f modelView, Matrix4f projection, boolean canvas) {
        float fogStart = RenderSystem.getShaderFogStart();
        float fogEnd = RenderSystem.getShaderFogEnd();
        boolean depthWrite = GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            var mask = stack.malloc(4);
            GL11.glGetBooleanv(GL11.GL_COLOR_WRITEMASK, mask);
            TYPE.setupRenderState();
            // 画布 alpha 存远景交接与水面的标签，覆盖层只混合 RGB。底图深度也保持原值。
            RenderSystem.colorMask(mask.get(0) != 0, mask.get(1) != 0, mask.get(2) != 0, !canvas && mask.get(3) != 0);
            RenderSystem.depthMask(false);
            try {
                RenderSystem.setShaderFogStart(1.0E7F);
                RenderSystem.setShaderFogEnd(1.0E7F + 1.0F);
                RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F);
                mesh.draw(modelView, projection);
            } finally {
                VertexBuffer.unbind();
                TYPE.clearRenderState();
                RenderSystem.colorMask(mask.get(0) != 0, mask.get(1) != 0, mask.get(2) != 0, mask.get(3) != 0);
                RenderSystem.depthMask(depthWrite);
                RenderSystem.setShaderFogStart(fogStart);
                RenderSystem.setShaderFogEnd(fogEnd);
                RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F);
            }
        }
    }

    static int gridQuads() {
        return preview() == null ? 0 : Math.max(REAL.quads(), Math.max(FAR.quads(), IRIS_FAR.quads()));
    }

    static void release() {
        REAL.close();
        FAR.close();
        IRIS_FAR.close();
        sites = null;
        snapshot = null;
    }

    private static PlacementSurfaceGeometry.Preview preview() {
        if (PlacementConfirm.previewing()) {
            return new PlacementSurfaceGeometry.Preview(PlacementConfirm.x(), PlacementConfirm.z(), PlacementOverlay.previewRadius());
        }
        if (SetupClientState.hasHover()) {
            return new PlacementSurfaceGeometry.Preview(SetupClientState.hoverX(), SetupClientState.hoverZ(), PlacementOverlay.previewRadius());
        }
        return null;
    }

    private record Region(VertexBuffer buffer, int quads) {
        void draw(Matrix4f modelView, Matrix4f projection) {
            if (buffer == null) return;
            buffer.bind();
            buffer.drawWithShader(modelView, projection, RenderSystem.getShader());
        }

        void close() {
            if (buffer != null) buffer.close();
        }
    }

    private static final class SurfaceMesh {
        private PlacementSurfaceGeometry.Sites current;
        private VoxelSurface surface;
        private Surface layer;
        private Region previewMesh;
        private PlacementSurfaceGeometry.Preview preview;

        void prepare(PlacementSurfaceGeometry.Sites sites, VoxelSurface renderedSurface, Surface layer) {
            if (sites == current && renderedSurface == surface) return;
            close();
            current = sites;
            surface = renderedSurface;
            this.layer = layer;
        }

        int quads() {
            return previewMesh == null ? 0 : previewMesh.quads();
        }

        void preparePreview(PlacementSurfaceGeometry.Preview next) {
            if (!Objects.equals(next, preview)) {
                if (previewMesh != null) previewMesh.close();
                preview = next;
                previewMesh = null;
                int size = current.grid().size();
                if (next.x() >= 0 && next.x() < size && next.z() >= 0 && next.z() < size) {
                    previewMesh = upload(Math.max(0, next.x() - next.radius()), Math.max(0, next.z() - next.radius()),
                            Math.min(size, next.x() + next.radius() + 1), Math.min(size, next.z() + next.radius() + 1), next);
                }
            }
        }

        private Region upload(int x0, int z0, int x1, int z1, PlacementSurfaceGeometry.Preview selected) {
            try (ByteBufferBuilder bytes = new ByteBufferBuilder(16 * 1024)) {
                BufferBuilder vertices = new BufferBuilder(bytes, TYPE.mode(), TYPE.format());
                int count = PlacementSurfaceGeometry.emit(current, this::top, x0, z0, x1, z1, selected,
                        (left, north, right, south, y, color) -> {
                            vertices.addVertex(left, y, north).setColor(color);
                            vertices.addVertex(left, y, south).setColor(color);
                            vertices.addVertex(right, y, south).setColor(color);
                            vertices.addVertex(right, y, north).setColor(color);
                        });
                if (count == 0) return new Region(null, 0);
                VertexBuffer buffer = new VertexBuffer(VertexBuffer.Usage.STATIC);
                buffer.bind();
                buffer.upload(vertices.buildOrThrow());
                return new Region(buffer, count);
            }
        }

        private float top(int x, int z) {
            return switch (layer) {
                case REAL -> Math.max(current.map().surfaceY(x, z), current.map().seaLevel());
                case FAR, IRIS_FAR -> farTop(surface, x, z, layer == Surface.IRIS_FAR);
            } + LIFT;
        }

        void close() {
            if (previewMesh != null) previewMesh.close();
            current = null;
            surface = null;
            previewMesh = null;
            preview = null;
        }
    }
}
