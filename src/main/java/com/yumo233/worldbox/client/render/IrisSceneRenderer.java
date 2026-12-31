package com.yumo233.worldbox.client.render;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.yumo233.worldbox.far.FarGeometry;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.FrustumIntersection;
import org.joml.Matrix4f;
import org.joml.Vector4f;

import java.util.function.Consumer;

/** 在主世界通道提交已有图集几何，沿用当前场景的实体程序和深度。 */
public final class IrisSceneRenderer {
    private static final ResourceLocation WHITE = ResourceLocation.withDefaultNamespace("textures/misc/white.png");
    private static final int SKY_LIGHT = LightTexture.pack(0, 15);

    private final MultiBufferSource.BufferSource buffers;
    private final Matrix4f clipMatrix;
    private final Vector4f clip = new Vector4f();
    final Vec3 camera;

    private IrisSceneRenderer(MultiBufferSource.BufferSource buffers, RenderLevelStageEvent event) {
        this.buffers = buffers;
        this.camera = event.getCamera().getPosition();
        this.clipMatrix = new Matrix4f(event.getProjectionMatrix()).mul(event.getModelViewMatrix());
    }

    public static void draw(RenderLevelStageEvent event) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null || !SandboxDimension.isSandbox(minecraft.level)) return;
        draw(event, scene -> {
            FarSpriteRenderer.frameWithIris(event, scene);
            ResidentRenderer.frameWithIris(event, scene);
        });
    }

    static void drawGrowth(RenderLevelStageEvent event, FarGeometry geometry,
                           float[] flagPositions, int[] flagColors, int[] flagQuads, int flagIndexCount) {
        draw(event, scene -> {
            // 两组四边形共同排序，沿用场景深度测试，只写颜色。
            VertexConsumer out = scene.buffers.getBuffer(RenderType.debugStructureQuads());
            Vec3 camera = scene.camera;
            GrowthQuads.emit(geometry, flagPositions, flagColors, flagQuads, flagIndexCount,
                    (x, y, z, red, green, blue, alpha) ->
                            out.addVertex((float) (x - camera.x), (float) (y - camera.y), (float) (z - camera.z))
                                    .setColor(red, green, blue, alpha));
        });
    }

    private static void draw(RenderLevelStageEvent event, Consumer<IrisSceneRenderer> draw) {
        var view = RenderSystem.getModelViewStack();
        try (ByteBufferBuilder storage = new ByteBufferBuilder(32 * 1024)) {
            view.pushMatrix().set(event.getModelViewMatrix());
            RenderSystem.applyModelViewMatrix();
            try {
                var scene = new IrisSceneRenderer(MultiBufferSource.immediate(storage), event);
                draw.accept(scene);
                scene.buffers.endBatch();
            } finally {
                view.popMatrix();
                RenderSystem.applyModelViewMatrix();
            }
        }
    }

    VertexConsumer cutout(ResourceLocation texture) {
        return buffers.getBuffer(RenderType.entityCutoutNoCull(texture, false));
    }

    VertexConsumer markers() {
        return cutout(WHITE);
    }

    FrustumIntersection forestFrustum() {
        return new FrustumIntersection(clipMatrix);
    }

    boolean visible(float x, float y, float z) {
        clip.set((float) (x - camera.x), (float) (y - camera.y), (float) (z - camera.z), 1).mul(clipMatrix);
        return clip.w > 0 && Math.abs(clip.z) <= clip.w
                && Math.abs(clip.x) <= clip.w * 1.15f && Math.abs(clip.y) <= clip.w * 1.15f;
    }

    void vertex(VertexConsumer out, float x, float y, float z, int color, float u, float v) {
        vertex(out, x, y, z, color, u, v, 0, 1, 0);
    }

    private void vertex(VertexConsumer out, float x, float y, float z, int color, float u, float v,
                        float nx, float ny, float nz) {
        out.addVertex((float) (x - camera.x), (float) (y - camera.y), (float) (z - camera.z))
                .setColor(color).setUv(u, v).setOverlay(OverlayTexture.NO_OVERLAY)
                .setLight(SKY_LIGHT).setNormal(nx, ny, nz);
    }

    void marker(VertexConsumer out, float x, float y, float z, float half, int argb) {
        vertex(out, x - half, y, z - half, argb, 0, 0);
        vertex(out, x - half, y, z + half, argb, 0, 1);
        vertex(out, x + half, y, z + half, argb, 1, 1);
        vertex(out, x + half, y, z - half, argb, 1, 0);
    }

    static final class GrowthQuads {
        @FunctionalInterface
        interface VertexSink {
            void add(float x, float y, float z, int red, int green, int blue, int alpha);
        }

        static void emit(FarGeometry geometry, float[] flagPositions, int[] flagColors, int[] flagQuads,
                         int flagIndexCount, VertexSink out) {
            emit(geometry.positions, geometry.colors, geometry.quadVerts, geometry.quadVerts.length, out);
            emit(flagPositions, flagColors, flagQuads, flagIndexCount, out);
        }

        private static void emit(float[] positions, int[] colors, int[] indices, int indexCount, VertexSink out) {
            for (int start = 0; start < indexCount; start += 4) {
                int quadColors = colors[indices[start]] | colors[indices[start + 1]]
                        | colors[indices[start + 2]] | colors[indices[start + 3]];
                // 全透明面无需提交，避免影响光影包的其他输出附件。
                if ((quadColors >>> 24) == 0) continue;

                for (int corner = 0; corner < 4; corner++) {
                    int vertex = indices[start + corner];
                    int at = vertex * 3;
                    int abgr = colors[vertex];
                    out.add(positions[at], positions[at + 1], positions[at + 2],
                            abgr & 0xff, (abgr >>> 8) & 0xff, (abgr >>> 16) & 0xff, abgr >>> 24);
                }
            }
        }
    }
}
