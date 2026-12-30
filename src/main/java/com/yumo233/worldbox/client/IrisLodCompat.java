package com.yumo233.worldbox.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexFormatElement;
import com.mojang.blaze3d.vertex.VertexSorting;
import com.mojang.logging.LogUtils;
import net.irisshaders.iris.Iris;
import net.irisshaders.iris.pipeline.IrisRenderingPipeline;
import net.irisshaders.iris.pipeline.WorldRenderingPipeline;
import net.irisshaders.iris.pipeline.programs.ExtendedShader;
import net.irisshaders.iris.pipeline.programs.ShaderKey;
import net.irisshaders.iris.vertices.IrisVertexFormats;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import org.joml.Matrix4f;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL11;
import java.nio.file.Files;
import java.nio.file.Path;
import org.slf4j.Logger;

import com.yumo233.worldbox.far.FarGeometry;
import com.yumo233.worldbox.far.FarTerrainMap;
import com.yumo233.worldbox.far.FarRegionMesh;
import com.yumo233.worldbox.far.OceanPlane;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Item 440 第一步：把一小块远景地形按 {@link IrisVertexFormats#TERRAIN} 顶点格式提交，
 * 用光影包自己的 TERRAIN_SOLID 程序（ExtendedShader）写进 Iris gbuffer，让包的
 * gbuffer / deferred / composite 真处理它 —— 对标 Iris 自带的 Distant Horizons 集成，
 * 但不依赖光影包提供 dh_* 专用程序（任意包都能跑）。
 *
 * <p>只在 {@link IrisCompat#active()} 时被调；无光影路径一行都不碰。所有 Iris 内部调用
 * 都包了 try/catch，任何异常都退化成「这一步不画」，绝不影响主渲染。</p>
 */
@OnlyIn(Dist.CLIENT)
public final class IrisLodCompat {
    private IrisLodCompat() {
    }

    private static final Logger LOGGER = LogUtils.getLogger();

    /** 一次提交多少面（第一步只验证机制，不铺整个网格）。 */
    private static final int MAX_QUADS = 120_000;

    /** 云视觉差分开关：run/ 下放这个空文件时，本帧不画（证明「关掉就变样」= 真被光影管线吃进去）。 */
    private static final String PROOF_OFF_FLAG = "lod440-off.flag";
    private static long flagCheckAt;
    private static boolean proofOff;

    private static VertexBuffer terrainBuf;
    private static FarTerrainMap terrainBufMap;
    private static int terrainBufQuads;
    private static VertexBuffer waterBuf;
    private static FarTerrainMap waterBufMap;
    private static int waterBufQuads;
    private static int whiteTexId;
    private static long logAt;
    private static long waterLogAt;

    /** 光影下远景海面的下压量：比原版水方块顶面低 1/16 格，避免共面闪烁。 */
    private static final float WATER_SURFACE_DROP = 0.0625F;

    /**
     * 拿光影包当前的 TERRAIN_SOLID 程序。Iris 的 ProgramId 兜底链保证它一定存在
     * （真包程序或兜底程序）。返回 null 表示 Iris 不可用或没拿到，这一步就不画。
     */
    private static ShaderInstance terrainShader() {
        try {
            if (!IrisCompat.active()) {
                return null;
            }
            WorldRenderingPipeline pipeline = Iris.getPipelineManager().getPipelineNullable();
            if (!(pipeline instanceof IrisRenderingPipeline irisPipeline)) {
                return null;
            }
            ShaderInstance shader = irisPipeline.getShaderMap().getShader(ShaderKey.TERRAIN_SOLID);
            if (!(shader instanceof ExtendedShader)) {
                LOGGER.debug("[worldbox] Iris LOD：TERRAIN_SOLID 不可用（{}），跳过",
                        shader == null ? "null" : shader.getClass().getSimpleName());
                return null;
            }
            return shader;
        } catch (Throwable t) {
            LOGGER.warn("[worldbox] Iris LOD 取 TERRAIN_SOLID 程序失败：{}", t.toString());
            return null;
        }
    }

    /**
     * Item 522：拿光影包的半透明地形程序（gbuffers_water）。原版水、光影包的水面波纹都认它，
     * 所以远景水用它提交才和近景原版水是同一套光照与波形 —— 这就是「自绘 LOD 与原版水合并绘制」。
     */
    private static ShaderInstance waterShader() {
        try {
            if (!IrisCompat.active()) {
                return null;
            }
            WorldRenderingPipeline pipeline = Iris.getPipelineManager().getPipelineNullable();
            if (!(pipeline instanceof IrisRenderingPipeline irisPipeline)) {
                return null;
            }
            ShaderInstance shader = irisPipeline.getShaderMap().getShader(ShaderKey.TERRAIN_TRANSLUCENT);
            if (!(shader instanceof ExtendedShader)) {
                LOGGER.debug("[worldbox] Iris LOD：TERRAIN_TRANSLUCENT 不可用（{}），跳过水体",
                        shader == null ? "null" : shader.getClass().getSimpleName());
                return null;
            }
            return shader;
        } catch (Throwable t) {
            LOGGER.warn("[worldbox] Iris LOD 取 TERRAIN_TRANSLUCENT 程序失败：{}", t.toString());
            return null;
        }
    }

    /** 1x1 纯白纹理：让包的 albedo 采样到白，顶点色直接驱动反照率（不靠贴图伪装）。 */
    private static int whiteTexture() {
        int id = whiteTexId;
        if (id == 0) {
            id = GL11.glGenTextures();
            int previous = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, id);
            ByteBuffer white = ByteBuffer.allocateDirect(4).order(ByteOrder.nativeOrder());
            white.put((byte) 255).put((byte) 255).put((byte) 255).put((byte) 255).flip();
            GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, 1, 1, 0, GL11.GL_RGBA,
                    GL11.GL_UNSIGNED_BYTE, white);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, previous);
            whiteTexId = id;
        }
        return id;
    }

    private static boolean proofDisabled() {
        long now = System.nanoTime();
        if (now - flagCheckAt >= 500_000_000L) {
            flagCheckAt = now;
            try {
                Path flag = Minecraft.getInstance().gameDirectory.toPath().resolve(PROOF_OFF_FLAG);
                proofOff = Files.exists(flag);
            } catch (Throwable t) {
                proofOff = false;
            }
        }
        return proofOff;
    }

    /**
     * 把 {@code map.region(0,0)}（一角地形面片）的前 {@link #MAX_QUADS} 个四边形按 TERRAIN 格式编码成 VBO。
     *
     * <p>按格式寻找 UV2，远景露天地表用满天空可见度、零方块光。环境亮度交给包实时计算。</p>
     */
    private static VertexBuffer terrainBuffer(FarTerrainMap map) {
        if (terrainBuf != null && terrainBufMap == map) {
            return terrainBuf;
        }
        closeBuffer();
        // 取一块「远景地形」：region(0,0) 是沙盘一个角上的地形面片，在 1024 沙盘、
        // 渲染距离 20（≈320 格）的俯瞰机位下整块都落在原版渲染距离之外 —— 干净的远景区，
        // 画出来就是「本该由 LOD 补上的那块地面」，不会和原版区块重叠。
        FarRegionMesh solid = map.region(0, 0);
        if (solid == null || solid.quadCount() <= 0) {
            return null;
        }
        int quadsToDraw = Math.min(MAX_QUADS, solid.quadCount());
        int maxVertex = 0;
        for (int q = 0; q < quadsToDraw; q++) {
            for (int v = 0; v < 4; v++) {
                maxVertex = Math.max(maxVertex, solid.quadVerts[q * 4 + v]);
            }
        }
        int vertexCount = maxVertex + 1;
        int indexCount = quadsToDraw * 6;
        int stride = IrisVertexFormats.TERRAIN.getVertexSize();
        ByteBufferBuilder vertexBuilder = new ByteBufferBuilder(vertexCount * stride);
        ByteBufferBuilder indexBuilder = new ByteBufferBuilder(indexCount * 4);
        ByteBufferBuilder.Result vertexResult;
        ByteBufferBuilder.Result indexResult;
        try {
            long vptr = vertexBuilder.reserve(vertexCount * stride);
            // 先把整块清零，再按需填；剩下的属性（mc_Entity / at_tangent / at_midBlock）留 0。
            for (int i = 0; i < vertexCount; i++) {
                MemoryUtil.memSet(vptr + (long) i * stride, (byte) 0, stride);
            }
            // 属性偏移不写死：按格式元素顺序累加，认 usage/index 找到 UV2（光照贴图）、
            // Normal 和 UV1（mc_midTexCoord）。光影包靠 UV2 决定明暗 —— 留 0 等于
            // 「天空光 0、方块光 0」，gbuffers_terrain 会把整块算成全黑（云上实测就是纯黑）。
            int uv2Offset = -1;
            int normalOffset = -1;
            int midTexOffset = -1;
            int walk = 0;
            for (VertexFormatElement element : IrisVertexFormats.TERRAIN.getElements()) {
                if (element.usage() == VertexFormatElement.Usage.UV && element.index() == 2) {
                    uv2Offset = walk;
                } else if (element.usage() == VertexFormatElement.Usage.NORMAL) {
                    normalOffset = walk;
                } else if (element.usage() == VertexFormatElement.Usage.UV && element.index() == 1) {
                    midTexOffset = walk;
                }
                walk += element.byteSize();
            }
            if (logAt == 0L) {
                LOGGER.info("[worldbox] Iris LOD：顶点属性偏移 步长={} UV2={} Normal={} midTexCoord={}",
                        stride, uv2Offset, normalOffset, midTexOffset);
            }
            float[] pos = solid.positions;
            int[] col = solid.colors;
            for (int i = 0; i < vertexCount; i++) {
                long o = vptr + (long) i * stride;
                // Position：格式里第一个元素，3 个 float，偏移 0
                MemoryUtil.memPutFloat(o, pos[i * 3]);
                MemoryUtil.memPutFloat(o + 4, pos[i * 3 + 1]);
                MemoryUtil.memPutFloat(o + 8, pos[i * 3 + 2]);
                // Color：紧跟 Position 的 4 个 ubyte（ABGR，原样用）
                MemoryUtil.memPutInt(o + 12, col[i]);
                if (uv2Offset >= 0) {
                    // 露天地表不自发光。包负责按太阳角和天气换算天空光。
                    putSurfaceLight(o + uv2Offset);
                }
                if (normalOffset >= 0) {
                    // 法线是 3 个 signed byte（±127）；远景是高度场，朝上即 (0, 1, 0)。
                    MemoryUtil.memPutByte(o + normalOffset, (byte) 0);
                    MemoryUtil.memPutByte(o + normalOffset + 1, (byte) 127);
                    MemoryUtil.memPutByte(o + normalOffset + 2, (byte) 0);
                }
                if (midTexOffset >= 0) {
                    // 方块中心 UV：没有真贴图，给 0.5，让包的中缝/晃动逻辑拿到合理值。
                    MemoryUtil.memPutFloat(o + midTexOffset, 0.5F);
                    MemoryUtil.memPutFloat(o + midTexOffset + 4, 0.5F);
                    // at_tangent 紧跟在 mc_midTexCoord（8 字节）之后：4 个 signed byte。
                    // PBR 类光影包（MakeUp）拿它建切线空间，留 0 会让法线贴图整块变黑。
                    int tangentOffset = midTexOffset + 8;
                    if (tangentOffset + 4 <= stride) {
                        MemoryUtil.memPutByte(o + tangentOffset, (byte) 127);
                        MemoryUtil.memPutByte(o + tangentOffset + 1, (byte) 0);
                        MemoryUtil.memPutByte(o + tangentOffset + 2, (byte) 0);
                        MemoryUtil.memPutByte(o + tangentOffset + 3, (byte) 127);
                    }
                }
            }
            long iptr = indexBuilder.reserve(indexCount * 4);
            for (int q = 0; q < quadsToDraw; q++) {
                int a = solid.quadVerts[q * 4];
                int b = solid.quadVerts[q * 4 + 1];
                int c = solid.quadVerts[q * 4 + 2];
                int d = solid.quadVerts[q * 4 + 3];
                int o = q * 6;
                MemoryUtil.memPutInt(iptr + (long) o * 4L, a);
                MemoryUtil.memPutInt(iptr + (long) (o + 1) * 4L, b);
                MemoryUtil.memPutInt(iptr + (long) (o + 2) * 4L, c);
                MemoryUtil.memPutInt(iptr + (long) (o + 3) * 4L, c);
                MemoryUtil.memPutInt(iptr + (long) (o + 4) * 4L, d);
                MemoryUtil.memPutInt(iptr + (long) (o + 5) * 4L, a);
            }
            vertexResult = vertexBuilder.build();
            indexResult = indexBuilder.build();
        } catch (RuntimeException e) {
            vertexBuilder.close();
            indexBuilder.close();
            throw e;
        }
        MeshData.DrawState drawState = new MeshData.DrawState(IrisVertexFormats.TERRAIN, vertexCount,
                indexCount, VertexFormat.Mode.TRIANGLES, VertexFormat.IndexType.INT);
        MeshData mesh = new MeshData(vertexResult, drawState);
        VertexBuffer buffer = new VertexBuffer(VertexBuffer.Usage.STATIC);
        buffer.bind();
        buffer.upload(mesh);
        buffer.uploadIndexBuffer(indexResult);
        VertexBuffer.unbind();
        mesh.close();
        indexResult.close();
        vertexBuilder.close();
        indexBuilder.close();
        terrainBuf = buffer;
        terrainBufMap = map;
        terrainBufQuads = quadsToDraw;
        LOGGER.info("[worldbox] Iris LOD：远景地形 {} 顶点 / {} 面已按 TERRAIN 格式（步长 {}）提交",
                vertexCount, quadsToDraw, stride);
        LOGGER.info("[worldbox] Iris LOD：远景区域 region(0,0) 世界坐标 X[{},{}] Z[{},{}] 全画",
                solid.minX, solid.maxX, solid.minZ, solid.maxZ);
        return buffer;
    }

    private static void putSurfaceLight(long uv2) {
        MemoryUtil.memPutShort(uv2, (short) 0);
        MemoryUtil.memPutShort(uv2 + 2, (short) 240);
    }

    static void release() {
        closeBuffer();
        closeWaterBuffer();
    }

    private static void closeBuffer() {
        if (terrainBuf != null) {
            try {
                terrainBuf.close();
            } catch (Throwable ignored) {
                // 释放失败不影响画面
            }
            terrainBuf = null;
        }
        terrainBufMap = null;
        terrainBufQuads = 0;
    }

    /**
     * 用光影包的 TERRAIN_SOLID 程序把这块地形画进 Iris gbuffer。画完把主帧缓冲和投影恢复原样。
     *
     * <p>{@code ExtendedShader.apply()} 会自己绑 Iris 的 gbuffer 帧缓冲并推 iris_* uniform，
     * {@code clear()} 把主帧缓冲绑回来 —— 所以这块几何是真的进了光影包的 gbuffer，
     * 后面的 deferred / composite 会处理它，不是往主画面糊一层贴图。</p>
     */
    public static void drawTerrainLod(FarTerrainMap map, Matrix4f modelView, Matrix4f wide) {
        if (map == null) {
            return;
        }
        if (proofDisabled()) {
            return;
        }
        try {
            ShaderInstance shader = terrainShader();
            if (shader == null) {
                return;
            }
            VertexBuffer buffer = terrainBuffer(map);
            if (buffer == null) {
                return;
            }
            int white = whiteTexture();
            RenderSystem.setShaderTexture(0, white);
            RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
            RenderSystem.disableBlend();
            RenderSystem.enableDepthTest();
            RenderSystem.depthMask(true);
            // 远景 LOD 在渲染距离之外，原版雾（FogStart/FogEnd 由 RenderSystem 喂给包）会把它糊成雾色。
            // 临时把雾推开：让包的 gbuffers_terrain 真画到我们这块几何，而不是雾化掉。
            float prevFogStart = RenderSystem.getShaderFogStart();
            float prevFogEnd = RenderSystem.getShaderFogEnd();
            RenderSystem.setShaderFogStart(0.0F);
            RenderSystem.setShaderFogEnd(1.0E7F);
            Matrix4f previousProjection = RenderSystem.getProjectionMatrix();
            VertexSorting previousSorting = RenderSystem.getVertexSorting();
            RenderSystem.setProjectionMatrix(wide, VertexSorting.DISTANCE_TO_ORIGIN);
            VertexBuffer.unbind();
            try {
                buffer.bind();
                buffer.drawWithShader(modelView, wide, shader);
            } finally {
                VertexBuffer.unbind();
                RenderSystem.setProjectionMatrix(previousProjection, previousSorting);
                RenderSystem.setShaderFogStart(prevFogStart);
                RenderSystem.setShaderFogEnd(prevFogEnd);
            }
            if (logAt == 0L) {
                logAt = System.nanoTime();
                LOGGER.info("[worldbox] Iris LOD：已用光影包 TERRAIN_SOLID 程序提交远景地形 {} 面并写进 gbuffer",
                        terrainBufQuads);
            }
        } catch (Throwable t) {
            LOGGER.warn("[worldbox] Iris LOD 渲染失败：{}", t.toString());
        }
    }

    // ---------------------------------------------------------------- Item 522：水体走光影包的水程序

    /**
     * 把盘外海环按 {@link IrisVertexFormats#TERRAIN} 编码成一份 VBO。
     *
     * <p>几何来源只有 {@link OceanPlane#build} 的回字形海环（北南东西 4 面），下压量
     * {@link #WATER_SURFACE_DROP}。顶点色自带 alpha（144..224），交给混合当透明度。</p>
     */
    private static VertexBuffer waterBuffer(FarTerrainMap map) {
        if (waterBuf != null && waterBufMap == map) {
            return waterBuf;
        }
        closeWaterBuffer();
        // 海环比原版水方块顶面低 1/16 格，绝不与它共面：共面的话深度测试两边都过不去，
        // 谁先画谁赢，边界那一圈会闪。低这 1/16 格之后，原版水在前面就盖住我们，
        // 原版没画到的地方（渲染距离之外）才露出来 —— 正好是 LOD 该补的那一圈。
        FarGeometry ocean = OceanPlane.build(map.seaLevel(), map.size(), WATER_SURFACE_DROP);
        // 只铺盘外海环（回字形 4 面）。盘内湖面不在这儿补：光影下近景是原版 1 格地形，
        // 而湖面面片是 4 格一格的粗几何，两者贴在一起岸线必花；本机又没法实测，先不碰。
        int totalQuads = ocean.quadCount();
        if (totalQuads <= 0) {
            return null;
        }
        int vertexCount = totalQuads * 4;
        int indexCount = totalQuads * 6;
        int stride = IrisVertexFormats.TERRAIN.getVertexSize();
        float[] positions = new float[vertexCount * 3];
        int[] colors = new int[vertexCount];
        int[] quadVerts = new int[vertexCount];
        int v = 0;
        for (int q = 0; q < totalQuads; q++) {
            for (int k = 0; k < 4; k++) {
                int src = ocean.quadVerts[q * 4 + k];
                positions[v * 3] = ocean.positions[src * 3];
                positions[v * 3 + 1] = ocean.positions[src * 3 + 1];
                positions[v * 3 + 2] = ocean.positions[src * 3 + 2];
                colors[v] = ocean.colors[src];
                quadVerts[v] = v;
                v++;
            }
        }
        ByteBufferBuilder vertexBuilder = new ByteBufferBuilder(vertexCount * stride);
        ByteBufferBuilder indexBuilder = new ByteBufferBuilder(indexCount * 4);
        ByteBufferBuilder.Result vertexResult;
        ByteBufferBuilder.Result indexResult;
        try {
            long vptr = vertexBuilder.reserve(vertexCount * stride);
            for (int i = 0; i < vertexCount; i++) {
                MemoryUtil.memSet(vptr + (long) i * stride, (byte) 0, stride);
            }
            int uv2Offset = -1;
            int normalOffset = -1;
            int midTexOffset = -1;
            int walk = 0;
            for (VertexFormatElement element : IrisVertexFormats.TERRAIN.getElements()) {
                if (element.usage() == VertexFormatElement.Usage.UV && element.index() == 2) {
                    uv2Offset = walk;
                } else if (element.usage() == VertexFormatElement.Usage.NORMAL) {
                    normalOffset = walk;
                } else if (element.usage() == VertexFormatElement.Usage.UV && element.index() == 1) {
                    midTexOffset = walk;
                }
                walk += element.byteSize();
            }
            for (int i = 0; i < vertexCount; i++) {
                long o = vptr + (long) i * stride;
                MemoryUtil.memPutFloat(o, positions[i * 3]);
                MemoryUtil.memPutFloat(o + 4, positions[i * 3 + 1]);
                MemoryUtil.memPutFloat(o + 8, positions[i * 3 + 2]);
                MemoryUtil.memPutInt(o + 12, colors[i]);
                if (uv2Offset >= 0) {
                    putSurfaceLight(o + uv2Offset);
                }
                if (normalOffset >= 0) {
                    MemoryUtil.memPutByte(o + normalOffset, (byte) 0);
                    MemoryUtil.memPutByte(o + normalOffset + 1, (byte) 127);
                    MemoryUtil.memPutByte(o + normalOffset + 2, (byte) 0);
                }
                if (midTexOffset >= 0) {
                    MemoryUtil.memPutFloat(o + midTexOffset, 0.5F);
                    MemoryUtil.memPutFloat(o + midTexOffset + 4, 0.5F);
                    int tangentOffset = midTexOffset + 8;
                    if (tangentOffset + 4 <= stride) {
                        MemoryUtil.memPutByte(o + tangentOffset, (byte) 127);
                        MemoryUtil.memPutByte(o + tangentOffset + 1, (byte) 0);
                        MemoryUtil.memPutByte(o + tangentOffset + 2, (byte) 0);
                        MemoryUtil.memPutByte(o + tangentOffset + 3, (byte) 127);
                    }
                }
            }
            long iptr = indexBuilder.reserve(indexCount * 4);
            for (int q = 0; q < totalQuads; q++) {
                int o = q * 6;
                MemoryUtil.memPutInt(iptr + (long) o * 4L, quadVerts[q * 4]);
                MemoryUtil.memPutInt(iptr + (long) (o + 1) * 4L, quadVerts[q * 4 + 1]);
                MemoryUtil.memPutInt(iptr + (long) (o + 2) * 4L, quadVerts[q * 4 + 2]);
                MemoryUtil.memPutInt(iptr + (long) (o + 3) * 4L, quadVerts[q * 4 + 2]);
                MemoryUtil.memPutInt(iptr + (long) (o + 4) * 4L, quadVerts[q * 4 + 3]);
                MemoryUtil.memPutInt(iptr + (long) (o + 5) * 4L, quadVerts[q * 4]);
            }
            vertexResult = vertexBuilder.build();
            indexResult = indexBuilder.build();
        } catch (RuntimeException e) {
            vertexBuilder.close();
            indexBuilder.close();
            throw e;
        }
        MeshData.DrawState drawState = new MeshData.DrawState(IrisVertexFormats.TERRAIN, vertexCount,
                indexCount, VertexFormat.Mode.TRIANGLES, VertexFormat.IndexType.INT);
        MeshData mesh = new MeshData(vertexResult, drawState);
        VertexBuffer buffer = new VertexBuffer(VertexBuffer.Usage.STATIC);
        buffer.bind();
        buffer.upload(mesh);
        buffer.uploadIndexBuffer(indexResult);
        VertexBuffer.unbind();
        mesh.close();
        indexResult.close();
        vertexBuilder.close();
        indexBuilder.close();
        waterBuf = buffer;
        waterBufMap = map;
        waterBufQuads = totalQuads;
        LOGGER.info("[worldbox] Iris LOD：远景水体 {} 顶点 / {} 面已按 TERRAIN 格式提交",
                vertexCount, totalQuads);
        return buffer;
    }

    private static void closeWaterBuffer() {
        if (waterBuf != null) {
            try {
                waterBuf.close();
            } catch (Throwable ignored) {
                // 释放失败不影响画面
            }
            waterBuf = null;
        }
        waterBufMap = null;
        waterBufQuads = 0;
    }

    /**
     * Item 522：用光影包的半透明地形程序（gbuffers_water）把远景水画进 Iris gbuffer。
     *
     * <p>关键点和地形那条路不同：水要开混合、且不写深度（透明面不能占深度，否则后面的水
     * 和天空会被它挡住）。画完把深度掩码和混合恢复原样。</p>
     */
    public static boolean drawWaterLod(FarTerrainMap map, Matrix4f modelView, Matrix4f wide) {
        if (map == null || proofDisabled()) {
            return false;
        }
        boolean submitted = false;
        try {
            ShaderInstance shader = waterShader();
            if (shader == null) {
                return false;
            }
            VertexBuffer buffer = waterBuffer(map);
            if (buffer == null) {
                return false;
            }
            int white = whiteTexture();
            RenderSystem.setShaderTexture(0, white);
            RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            RenderSystem.enableDepthTest();
            RenderSystem.depthMask(false);
            float prevFogStart = RenderSystem.getShaderFogStart();
            float prevFogEnd = RenderSystem.getShaderFogEnd();
            RenderSystem.setShaderFogStart(0.0F);
            RenderSystem.setShaderFogEnd(1.0E7F);
            Matrix4f previousProjection = RenderSystem.getProjectionMatrix();
            VertexSorting previousSorting = RenderSystem.getVertexSorting();
            RenderSystem.setProjectionMatrix(wide, VertexSorting.DISTANCE_TO_ORIGIN);
            VertexBuffer.unbind();
            try {
                buffer.bind();
                buffer.drawWithShader(modelView, wide, shader);
                submitted = true;
            } finally {
                VertexBuffer.unbind();
                RenderSystem.setProjectionMatrix(previousProjection, previousSorting);
                RenderSystem.setShaderFogStart(prevFogStart);
                RenderSystem.setShaderFogEnd(prevFogEnd);
                // 混合与深度掩码也放进 finally：画到一半抛异常也不能把全局状态留在「不写深度」上。
                RenderSystem.depthMask(true);
                RenderSystem.disableBlend();
            }
            if (waterLogAt == 0L) {
                waterLogAt = System.nanoTime();
                LOGGER.info("[worldbox] Iris LOD：已用光影包 gbuffers_water 程序提交远景水体 {} 面", waterBufQuads);
            }
        } catch (Throwable t) {
            LOGGER.warn("[worldbox] Iris LOD 水体渲染失败：{}", t.toString());
        }
        return submitted;
    }
}
