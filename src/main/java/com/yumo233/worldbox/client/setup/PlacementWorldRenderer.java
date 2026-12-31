package com.yumo233.worldbox.client.setup;

import java.util.Arrays;
import java.util.Objects;
import java.util.function.Predicate;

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
import net.minecraft.world.phys.AABB;
import org.joml.FrustumIntersection;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.system.MemoryStack;

/** 选点覆盖层的分区显存缓存。悬停变化只更新很小的预览网格。 */
final class PlacementWorldRenderer {
    private static final RenderType TYPE = RenderType.debugQuads();
    private static final int REGION = 128;
    private static final int REGION_UPLOADS_PER_PASS = 6;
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

    static void draw(Matrix4f modelView, Matrix4f projection, Surface layer, boolean canvas,
                     Predicate<AABB> visible) {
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
        // 用本路径真正使用的远裁剪面。普通远景会比事件里主画面的远裁剪面更长。
        FrustumIntersection frustum = new FrustumIntersection(new Matrix4f(projection).mul(modelView));
        Predicate<AABB> intersects = box -> visible.test(box) && frustum.testAab(
                (float) box.minX, (float) box.minY, (float) box.minZ,
                (float) box.maxX, (float) box.maxY, (float) box.maxZ);
        drawMesh(mesh, modelView, projection, canvas, intersects);
    }

    private static void drawMesh(SurfaceMesh mesh, Matrix4f modelView, Matrix4f projection, boolean canvas,
                                 Predicate<AABB> visible) {
        float fogStart = RenderSystem.getShaderFogStart();
        float fogEnd = RenderSystem.getShaderFogEnd();
        float[] shaderColor = RenderSystem.getShaderColor().clone();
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
                mesh.drawGrid(modelView, projection, visible);
                mesh.drawPreview(modelView, projection);
            } finally {
                VertexBuffer.unbind();
                TYPE.clearRenderState();
                RenderSystem.colorMask(mask.get(0) != 0, mask.get(1) != 0, mask.get(2) != 0, mask.get(3) != 0);
                RenderSystem.depthMask(depthWrite);
                RenderSystem.setShaderFogStart(fogStart);
                RenderSystem.setShaderFogEnd(fogEnd);
                RenderSystem.setShaderColor(shaderColor[0], shaderColor[1], shaderColor[2], shaderColor[3]);
            }
        }
    }

    static int gridQuads() {
        return Math.max(REAL.gridQuads, Math.max(FAR.gridQuads, IRIS_FAR.gridQuads));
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
            return new PlacementSurfaceGeometry.Preview(PlacementConfirm.x(), PlacementConfirm.z(), PlacementOverlay.PREVIEW_SIDE / 2);
        }
        if (SetupClientState.hasHover()) {
            return new PlacementSurfaceGeometry.Preview(SetupClientState.hoverX(), SetupClientState.hoverZ(), PlacementOverlay.PREVIEW_SIDE / 2);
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
        private Region[] regions;
        private AABB[] bounds;
        private Region previewMesh;
        private PlacementSurfaceGeometry.Preview preview;
        private int gridQuads = -1;

        void prepare(PlacementSurfaceGeometry.Sites sites, VoxelSurface renderedSurface, Surface layer) {
            if (sites == current && renderedSurface == surface) return;
            close();
            current = sites;
            surface = renderedSurface;
            this.layer = layer;
            int size = sites.grid().size();
            int side = (size + REGION - 1) / REGION;
            regions = new Region[side * side];
            bounds = new AABB[regions.length];
            for (int z = 0, index = 0; z < size; z += REGION) {
                for (int x = 0; x < size; x += REGION, index++) {
                    bounds[index] = new AABB(x, -64, z, Math.min(size, x + REGION), 320, Math.min(size, z + REGION));
                }
            }
            gridQuads = 0;
        }

        void drawGrid(Matrix4f modelView, Matrix4f projection, Predicate<AABB> visible) {
            int uploadsLeft = REGION_UPLOADS_PER_PASS;
            for (int index = 0; index < regions.length; index++) {
                AABB region = bounds[index];
                if (!visible.test(region)) continue;
                if (regions[index] == null) {
                    if (uploadsLeft == 0) continue;
                    regions[index] = upload((int) region.minX, (int) region.minZ,
                            (int) region.maxX, (int) region.maxZ, null);
                    gridQuads += regions[index].quads();
                    uploadsLeft--;
                }
                regions[index].draw(modelView, projection);
            }
        }

        void drawPreview(Matrix4f modelView, Matrix4f projection) {
            var next = preview();
            if (!Objects.equals(next, preview)) {
                if (previewMesh != null) previewMesh.close();
                preview = next;
                previewMesh = null;
                int size = current.grid().size();
                if (next != null && next.x() >= 0 && next.x() < size && next.z() >= 0 && next.z() < size) {
                    previewMesh = upload(Math.max(0, next.x() - next.radius()), Math.max(0, next.z() - next.radius()),
                            Math.min(size, next.x() + next.radius() + 1), Math.min(size, next.z() + next.radius() + 1), next);
                }
            }
            if (previewMesh != null) previewMesh.draw(modelView, projection);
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
            if (regions != null) {
                for (Region region : regions) {
                    if (region != null) region.close();
                }
            }
            if (previewMesh != null) previewMesh.close();
            current = null;
            surface = null;
            regions = null;
            bounds = null;
            previewMesh = null;
            preview = null;
            gridQuads = -1;
        }
    }
}
