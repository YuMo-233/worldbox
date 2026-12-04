package com.yumo233.worldbox.client;

import net.minecraft.client.renderer.ShaderInstance;
import com.mojang.blaze3d.vertex.VertexBuffer;

import org.joml.Matrix4f;

import com.yumo233.worldbox.far.FarGeometry;

/**
 * 远景网格的 GL 上传桥（ADR 0004）：抽象成接口，这样后面真上 Sodium 时只多一个实现，
 * 网格几何和剔除逻辑一行不用改。目前只有原版实现。
 *
 * <p>每个句柄绑住一个 {@link VertexBuffer}：顶点数据一次性上传，
 * 索引数据会因为区块进出反复换（隐藏的方块写成退化三角形，索引数不变）。</p>
 */
public interface MeshUploader {
    /**
     * 把一份几何传上显卡。<b>调用时必须在渲染线程</b>（GL 上下文）。
     *
     * @return 上传好的句柄
     */
    MeshHandle upload(FarGeometry geometry);

    /**
     * 换掉一份几何的索引（区块可见性变了就调）。索引数必须和上传时一致，
     * 看不见的方块写成退化三角形即可（索引长度不变，省得每帧重建缓冲）。
     */
    void updateIndices(MeshHandle handle, int[] indices);

    /** 画一份几何。 */
    void draw(MeshHandle handle, Matrix4f modelView, Matrix4f projection, ShaderInstance shader);

    /** 释放句柄的 GL 资源。 */
    void close(MeshHandle handle);

    interface MeshHandle {
        VertexBuffer vertexBuffer();

        /** 这份几何有几个四边形（索引数 = quadCount × 6）。 */
        int quadCount();

        /** 上次换索引是什么时候（毫秒，用于日志）。 */
        long lastIndexUploadMillis();
    }
}
