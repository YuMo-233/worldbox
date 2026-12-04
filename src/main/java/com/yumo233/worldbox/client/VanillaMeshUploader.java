package com.yumo233.worldbox.client;

import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;

import com.mojang.logging.LogUtils;

import net.minecraft.client.renderer.ShaderInstance;

import org.joml.Matrix4f;
import org.lwjgl.system.MemoryUtil;
import org.slf4j.Logger;

import com.yumo233.worldbox.far.FarGeometry;

/**
 * {@link MeshUploader} 的原版实现：直接用 {@link VertexBuffer} + {@link ByteBufferBuilder} 把顶点写进显存，
 * 着色器用原版 {@code position_color}（不依赖 Sodium，见 docs/adr/0004）。
 *
 * <p>顶点布局：POSITION_COLOR，一个顶点 16 字节（12 坐标 + 4 ABGR 颜色），
 * 一个四边形 6 个索引（两个三角形），索引类型固定 INT（区域最多 65536 个四边形，顶点编号超 short 了）。</p>
 */
public final class VanillaMeshUploader implements MeshUploader {
    private static final Logger LOGGER = LogUtils.getLogger();

    @Override
    public MeshHandle upload(FarGeometry geometry) {
        return upload(geometry, true);
    }

    /**
     * 同 {@link #upload(FarGeometry)}，但可以关掉日志 —— 军队旗帜这种每帧重建的小网格
     * 不想刷屏。
     */
    public MeshHandle upload(FarGeometry geometry, boolean log) {
        int vertexCount = geometry.vertexCount();
        int quadCount = geometry.quadCount();
        long start = System.nanoTime();

        ByteBufferBuilder vertexBuilder = new ByteBufferBuilder(Math.max(1024, vertexCount * 16));
        ByteBufferBuilder indexBuilder = new ByteBufferBuilder(Math.max(1024, quadCount * 24));
        ByteBufferBuilder.Result vertexResult;
        ByteBufferBuilder.Result indexResult;
        try {
            long vertexPointer = vertexBuilder.reserve(vertexCount * 16);
            float[] positions = geometry.positions;
            int[] colors = geometry.colors;
            for (int i = 0; i < vertexCount; i++) {
                long offset = i * 16L;
                MemoryUtil.memPutFloat(vertexPointer + offset, positions[i * 3]);
                MemoryUtil.memPutFloat(vertexPointer + offset + 4L, positions[i * 3 + 1]);
                MemoryUtil.memPutFloat(vertexPointer + offset + 8L, positions[i * 3 + 2]);
                MemoryUtil.memPutInt(vertexPointer + offset + 12L, colors[i]);
            }
            vertexResult = vertexBuilder.build();

            int[] indices = geometry.buildIndices();
            if (indices.length != quadCount * 6) {
                throw new IllegalStateException("索引数不对：" + indices.length + " != " + quadCount * 6);
            }
            long indexPointer = indexBuilder.reserve(indices.length * 4);
            for (int i = 0; i < indices.length; i++) {
                MemoryUtil.memPutInt(indexPointer + i * 4L, indices[i]);
            }
            indexResult = indexBuilder.build();
        } catch (RuntimeException e) {
            vertexBuilder.close();
            indexBuilder.close();
            throw e;
        }

        // 索引长度写死（含看不见的四边形，退化成零面积三角形）：之后只换索引、不重建缓冲
        MeshData.DrawState drawState = new MeshData.DrawState(DefaultVertexFormat.POSITION_COLOR,
                vertexCount, quadCount * 6, VertexFormat.Mode.QUADS, VertexFormat.IndexType.INT);
        MeshData mesh = new MeshData(vertexResult, drawState);
        VertexBuffer vertexBuffer = new VertexBuffer(VertexBuffer.Usage.STATIC);
        vertexBuffer.bind();
        vertexBuffer.upload(mesh);
        vertexBuffer.uploadIndexBuffer(indexResult);
        VertexBuffer.unbind();
        mesh.close();
        indexResult.close();
        vertexBuilder.close();
        indexBuilder.close();

        long uploadNanos = System.nanoTime() - start;
        if (log) {
            LOGGER.info("[worldbox] 远景网格上传：{} 顶点 / {} 四边形，{} ms",
                    vertexCount, quadCount, uploadNanos / 1_000_000L);
        }
        return new VanillaHandle(vertexBuffer, quadCount, uploadNanos);
    }

    @Override
    public void updateIndices(MeshHandle handle, int[] indices) {
        if (indices.length != handle.quadCount() * 6) {
            throw new IllegalArgumentException("索引数必须是 " + (handle.quadCount() * 6) + "，实际 " + indices.length);
        }
        long start = System.nanoTime();
        ByteBufferBuilder indexBuilder = new ByteBufferBuilder(Math.max(1024, indices.length * 4));
        try {
            long pointer = indexBuilder.reserve(indices.length * 4);
            for (int i = 0; i < indices.length; i++) {
                MemoryUtil.memPutInt(pointer + i * 4L, indices[i]);
            }
            ByteBufferBuilder.Result result = indexBuilder.build();
            VertexBuffer vertexBuffer = handle.vertexBuffer();
            vertexBuffer.bind();
            vertexBuffer.uploadIndexBuffer(result);
            VertexBuffer.unbind();
            result.close();
        } finally {
            indexBuilder.close();
        }
        if (handle instanceof VanillaHandle vanilla) {
            vanilla.lastIndexUploadNanos = System.nanoTime() - start;
        }
    }

    @Override
    public void draw(MeshHandle handle, Matrix4f modelView, Matrix4f projection, ShaderInstance shader) {
        VertexBuffer vertexBuffer = handle.vertexBuffer();
        vertexBuffer.bind();
        vertexBuffer.drawWithShader(modelView, projection, shader);
        VertexBuffer.unbind();
    }

    @Override
    public void close(MeshHandle handle) {
        handle.vertexBuffer().close();
    }

    /** 一个上传好的网格。 */
    private static final class VanillaHandle implements MeshHandle {
        private final VertexBuffer vertexBuffer;
        private final int quadCount;
        private long uploadNanos;
        private long lastIndexUploadNanos;

        VanillaHandle(VertexBuffer vertexBuffer, int quadCount, long uploadNanos) {
            this.vertexBuffer = vertexBuffer;
            this.quadCount = quadCount;
            this.uploadNanos = uploadNanos;
        }

        @Override
        public VertexBuffer vertexBuffer() {
            return vertexBuffer;
        }

        @Override
        public int quadCount() {
            return quadCount;
        }

        @Override
        public long lastIndexUploadMillis() {
            return lastIndexUploadNanos / 1_000_000L;
        }
    }
}
