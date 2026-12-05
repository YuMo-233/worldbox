package com.yumo233.worldbox.far;

import java.util.function.IntPredicate;

/**
 * 一堆四边形（quad soup）：顶点位置 + 顶点色 + 每四个顶点一个四边形。
 *
 * <p>纯 Java，不引用任何 {@code net.minecraft} 类型 —— 几何在这里算好，
 * 客户端只把它塞进显卡缓冲，GameTest 里也能直接拿去软件光栅化比对。</p>
 *
 * <p>顶点格式和原版 {@code POSITION_COLOR} 一致：每顶点 3 个 float 位置 + 1 个 int 颜色
 * （{@code 0xAABBGGRR}，见 {@link com.yumo233.worldbox.sandbox.TerrainPalette#pack}）。</p>
 */
public class FarGeometry {
    /** 顶点位置，每顶点 3 个 float（x, y, z，世界坐标）。 */
    public final float[] positions;
    /** 顶点颜色，每顶点 1 个 {@code 0xAABBGGRR}。 */
    public final int[] colors;
    /** 每个四边形 4 个顶点下标，顺序是「俯视逆时针」：v00, v10, v11, v01。 */
    public final int[] quadVerts;
    /**
     * 每顶点所属「采样格」的中心水平坐标，每顶点 2 个 float（x, z，世界坐标）。
     * 没有格子概念的几何（岩壁、底锥、海面）为 {@code null}。
     */
    public final float[] cellCenters;
    /** 每顶点所属采样格的固定伪随机值（{@code [0,1)}），每顶点 1 个 float；同上可空。 */
    public final float[] cellHashes;

    public FarGeometry(float[] positions, int[] colors, int[] quadVerts) {
        this(positions, colors, quadVerts, null, null);
    }

    public FarGeometry(float[] positions, int[] colors, int[] quadVerts,
                       float[] cellCenters, float[] cellHashes) {
        if (positions.length != colors.length * 3) {
            throw new IllegalArgumentException("位置数组长度不对：" + positions.length + "，顶点数 " + colors.length);
        }
        if (quadVerts.length % 4 != 0) {
            throw new IllegalArgumentException("四边形数组长度不是 4 的倍数：" + quadVerts.length);
        }
        if (cellCenters != null && cellCenters.length != colors.length * 2) {
            throw new IllegalArgumentException("格心数组长度不对：" + cellCenters.length + "，顶点数 " + colors.length);
        }
        if (cellHashes != null && cellHashes.length != colors.length) {
            throw new IllegalArgumentException("格伪随机数组长度不对：" + cellHashes.length + "，顶点数 " + colors.length);
        }
        this.positions = positions;
        this.colors = colors;
        this.quadVerts = quadVerts;
        this.cellCenters = cellCenters;
        this.cellHashes = cellHashes;
    }

    /** 这份几何是否带格子属性（远景地形要用显卡按格啃接缝）。 */
    public boolean hasCells() {
        return this.cellCenters != null && this.cellHashes != null;
    }

    public int vertexCount() {
        return this.colors.length;
    }

    public int quadCount() {
        return this.quadVerts.length / 4;
    }

    /**
     * 生成索引缓冲：每个四边形 6 个下标（两个三角形，和原版 {@code Mode.QUADS} 的
     * {@code 0,1,2,2,3,0} 约定一致）。
     *
     * <p>被剔除的四边形不写自己的下标，六个位置留成 0 —— 三个顶点下标相同就是零面积三角形，
     * 光栅化阶段直接被丢掉，等于「这一格没画」。这样索引缓冲长度恒定，
     * 区块进出只需要重传索引、不用重建顶点缓冲。</p>
     *
     * @param quadVisible 四边形可见性判定，{@code null} 表示全可见
     */
    public int[] buildIndices(IntPredicate quadVisible) {
        int quads = quadCount();
        int[] out = new int[quads * 6];
        for (int q = 0; q < quads; q++) {
            if (quadVisible != null && !quadVisible.test(q)) {
                continue;
            }
            int o = q * 6;
            int v = q * 4;
            int a = this.quadVerts[v];
            int b = this.quadVerts[v + 1];
            int c = this.quadVerts[v + 2];
            int d = this.quadVerts[v + 3];
            out[o] = a;
            out[o + 1] = b;
            out[o + 2] = c;
            out[o + 3] = c;
            out[o + 4] = d;
            out[o + 5] = a;
        }
        return out;
    }

    /** 全部可见的索引缓冲。 */
    public int[] buildIndices() {
        return buildIndices(null);
    }

    /**
     * 补齐成「注记」几何：格心取顶点自己的水平坐标，伪随机值全部填 {@link SeamMask#ANNOTATION}。
     *
     * <p>疆域宣称这种贴地信息没有采样格的概念，但远景管线要求顶点带格属性；填成注记哨兵后
     * 顶点着色器既不啃也不下压，相机脚下照样看得见（工单 §4 的注记网格）。</p>
     */
    public FarGeometry asAnnotation() {
        int vertices = colors.length;
        float[] centers = new float[vertices * 2];
        float[] hashes = new float[vertices];
        for (int i = 0; i < vertices; i++) {
            centers[i * 2] = this.positions[i * 3];
            centers[i * 2 + 1] = this.positions[i * 3 + 2];
            hashes[i] = SeamMask.ANNOTATION;
        }
        return new FarGeometry(this.positions, this.colors, this.quadVerts, centers, hashes);
    }
}
