package com.yumo233.worldbox.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.yumo233.worldbox.far.FarGeometry;
import com.yumo233.worldbox.far.FarRegionMesh;
import com.yumo233.worldbox.far.FarTerrainMap;
import com.yumo233.worldbox.far.OceanPlane;
import com.yumo233.worldbox.far.SeamMask;
import java.lang.ref.WeakReference;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL11;

/** 把已有远景网格交给场景中的标准方块层，由当前渲染器选择程序和目标。 */
final class IrisTerrainRenderer {
    private static final ResourceLocation SOLID_SPRITE = ResourceLocation.withDefaultNamespace("block/white_concrete");
    private static final ResourceLocation WATER_SPRITE = ResourceLocation.withDefaultNamespace("block/water_still");
    private static final int SKY_LIGHT = LightTexture.pack(0, 15);

    private static FarTerrainMap cachedMap;
    private static TextureAtlasSprite cachedSolidSprite;
    private static TextureAtlasSprite cachedWaterSprite;
    private static WeakReference<ShaderInstance> cachedSolidShader = new WeakReference<>(null);
    private static WeakReference<ShaderInstance> cachedWaterShader = new WeakReference<>(null);
    private static Region[] regions;
    private static Region edge;

    private IrisTerrainRenderer() {}

    static void draw(FarTerrainMap map, RenderLevelStageEvent event, boolean water) {
        var atlas = Minecraft.getInstance().getTextureAtlas(InventoryMenu.BLOCK_ATLAS);
        TextureAtlasSprite solidSprite = atlas.apply(SOLID_SPRITE);
        TextureAtlasSprite waterSprite = atlas.apply(WATER_SPRITE);
        if (cachedMap != map || cachedSolidSprite != solidSprite || cachedWaterSprite != waterSprite) {
            release();
            cachedMap = map;
            cachedSolidSprite = solidSprite;
            cachedWaterSprite = waterSprite;
            regions = new Region[map.regionCount()];
            edge = new Region();
        }

        Vec3 camera = event.getCamera().getPosition();
        Matrix4f modelView = new Matrix4f(event.getModelViewMatrix())
                .translate((float) -camera.x, (float) -camera.y, (float) -camera.z);
        TextureAtlasSprite sprite = water ? waterSprite : solidSprite;
        RenderType type = water ? RenderType.translucent() : RenderType.solid();
        type.setupRenderState();
        try {
            ShaderInstance shader = RenderSystem.getShader();
            refreshLayerProgram(water, shader);
            if (shader == null) return;
            float waterY = OceanPlane.height(map.seaLevel());
            if (water) {
                // 原生透明区块已画完。由当前深度决定远水是否写入，同深度的片元也让位。
                RenderSystem.depthFunc(GL11.GL_LESS);
            }
            for (int i = 0; i < regions.length; i++) {
                FarRegionMesh geometry = map.region(i);
                AABB bounds = new AABB(geometry.minX, water ? waterY : geometry.minY - SeamMask.SINK_DEPTH,
                        geometry.minZ, geometry.maxX, water ? waterY : geometry.maxY, geometry.maxZ);
                if (!event.getFrustum().isVisible(bounds)) continue;
                if (regions[i] == null) regions[i] = new Region();
                draw(regions[i], geometry, type, sprite, water, false, waterY,
                        modelView, event.getProjectionMatrix(), shader);
            }
            draw(edge, water ? map.ocean() : map.solid(), type, sprite, water, true, waterY,
                    modelView, event.getProjectionMatrix(), shader);
        } finally {
            VertexBuffer.unbind();
            type.clearRenderState();
        }
    }

    private static void refreshLayerProgram(boolean water, ShaderInstance shader) {
        WeakReference<ShaderInstance> previous = water ? cachedWaterShader : cachedSolidShader;
        if (previous.get() == shader) return;
        // 程序重载时，顶点布局可能变化，即使原图集和棋盘仍是同一份。
        int layer = water ? 1 : 0;
        for (Region region : regions) {
            if (region != null) region.close(layer);
        }
        edge.close(layer);
        if (water) cachedWaterShader = new WeakReference<>(shader);
        else cachedSolidShader = new WeakReference<>(shader);
    }

    private static void draw(Region region, FarGeometry geometry, RenderType type, TextureAtlasSprite sprite,
                             boolean water, boolean edge, float waterY,
                             Matrix4f modelView, Matrix4f projection, ShaderInstance shader) {
        int layer = water ? 1 : 0;
        if (!region.built[layer]) {
            region.buffers[layer] = upload(geometry, type, sprite, water, edge, waterY);
            region.built[layer] = true;
        }
        VertexBuffer buffer = region.buffers[layer];
        if (buffer != null) {
            buffer.bind();
            buffer.drawWithShader(modelView, projection, shader);
        }
    }

    private static VertexBuffer upload(FarGeometry geometry, RenderType type, TextureAtlasSprite sprite,
                                       boolean water, boolean edge, float waterY) {
        BufferBuilder vertices = Tesselator.getInstance().begin(type.mode(), type.format());
        float[] positions = geometry.positions;
        int[] indices = geometry.quadVerts;
        Vector3f normal = new Vector3f();
        Vector3f side = new Vector3f();
        for (int start = 0; start < indices.length; start += 4) {
            if (!edge && IrisTerrainSurface.isWaterQuad(geometry, start) != water) continue;
            int a = indices[start] * 3;
            int b = indices[start + 1] * 3;
            int d = indices[start + 3] * 3;
            normal.set(positions[b] - positions[a], positions[b + 1] - positions[a + 1], positions[b + 2] - positions[a + 2]);
            side.set(positions[d] - positions[a], positions[d + 1] - positions[a + 1], positions[d + 2] - positions[a + 2]);
            normal.cross(side);
            if (normal.lengthSquared() == 0.0f) continue;
            normal.normalize();
            for (int corner = 0; corner < 4; corner++) {
                int vertex = indices[start + corner];
                int offset = vertex * 3;
                float y = IrisTerrainSurface.vertexY(positions[offset + 1], water, edge, waterY);
                vertices.addVertex(positions[offset], y, positions[offset + 2])
                        .setColor(argb(geometry.colors[vertex]))
                        .setUv(spriteU(sprite, corner), spriteV(sprite, corner))
                        .setLight(SKY_LIGHT).setNormal(normal.x, normal.y, normal.z);
            }
        }
        MeshData mesh = vertices.build();
        if (mesh == null) return null;
        VertexBuffer buffer = new VertexBuffer(VertexBuffer.Usage.STATIC);
        buffer.bind();
        buffer.upload(mesh);
        return buffer;
    }

    static int argb(int abgr) {
        return (abgr & 0xff00ff00) | ((abgr & 0x00ff0000) >>> 16) | ((abgr & 0x000000ff) << 16);
    }

    private static float spriteU(TextureAtlasSprite sprite, int corner) {
        return corner < 2 ? sprite.getU0() : sprite.getU1();
    }

    private static float spriteV(TextureAtlasSprite sprite, int corner) {
        return corner == 0 || corner == 3 ? sprite.getV0() : sprite.getV1();
    }

    static void release() {
        if (regions == null) return;
        for (Region region : regions) {
            if (region != null) region.close();
        }
        edge.close();
        edge = null;
        regions = null;
        cachedMap = null;
        cachedSolidSprite = null;
        cachedWaterSprite = null;
        cachedSolidShader.clear();
        cachedWaterShader.clear();
    }

    private static final class Region {
        private final VertexBuffer[] buffers = new VertexBuffer[2];
        private final boolean[] built = new boolean[2];

        private void close(int layer) {
            VertexBuffer buffer = buffers[layer];
            if (buffer != null) buffer.close();
            buffers[layer] = null;
            built[layer] = false;
        }

        private void close() {
            for (int layer = 0; layer < buffers.length; layer++) {
                close(layer);
            }
        }
    }
}
