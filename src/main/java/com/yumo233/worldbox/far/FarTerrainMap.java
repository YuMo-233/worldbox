package com.yumo233.worldbox.far;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntPredicate;

import com.yumo233.worldbox.sandbox.SandboxHeightmap;

/**
 * 沙盘远景：一整盘体素几何（地形台阶 + 侧壁 + 水面 + 外围岩壁 + 盘外海面）。
 *
 * <p>几何本身由 {@link VoxelTerrainMap} 生成，这里只做三件事：
 * <ol>
 *   <li>按 256×256 分成若干 {@link FarRegionMesh}，一块一个顶点/索引缓冲；</li>
 *   <li>记住建网格花了多久、一共多少面/顶点，供门禁与报告引用；</li>
 *   <li>接缝毛边要用的格子中心与伪随机值随顶点一起带上去（§3.10）。</li>
 * </ol>
 *
 * <p>旧的平滑斜面（节点四列平均 + 法线明暗）已经整段删掉：现在每格是水平平顶，
 * 只在邻居更矮的一侧立侧壁。
 *
 * <p><b>纯 Java</b>：不引用任何 {@code net.minecraft} 类型，GameTest 与单测里可以直接建、软件光栅化。
 */
public final class FarTerrainMap {
    /** 每建一次网格加一；G16 断言区块进出不会让它涨。 */
    private static final AtomicInteger BUILD_COUNT = new AtomicInteger();

    private final int size;
    private final int seaLevel;
    private final FarRegionMesh[] regions;
    private final int regionsPerSide;
    private final int chunksPerSide;
    private final FarGeometry solid;
    private final FarGeometry ocean;
    private final VoxelSurface surface;

    private final int lod;
    private final int fineX0;
    private final int fineZ0;
    private final int fineSpan;
    private final int cellCount;
    private final int topQuads;
    private final int wallQuads;
    private final int waterQuads;

    private final long buildNanos;
    private final int vertexCount;
    private final int quadCount;
    private final int indexCount;

    private FarTerrainMap(int size, int seaLevel, VoxelTerrainMap.Built built) {
        this.size = size;
        this.seaLevel = seaLevel;
        this.regions = built.regions();
        this.regionsPerSide = Math.max(1, (size + FarRegionMesh.REGION_BLOCKS - 1) / FarRegionMesh.REGION_BLOCKS);
        this.chunksPerSide = (size + 15) / 16;
        this.solid = built.solid();
        this.ocean = built.ocean();
        this.surface = built.surface();
        this.lod = built.lod();
        this.fineX0 = built.fineX0();
        this.fineZ0 = built.fineZ0();
        this.fineSpan = built.fineSpan();
        this.cellCount = built.cellCount();
        this.topQuads = built.topQuads();
        this.wallQuads = built.wallQuads();
        this.waterQuads = built.waterQuads();
        this.buildNanos = built.buildNanos();
        this.vertexCount = built.vertexCount();
        this.quadCount = built.quadCount();
        this.indexCount = quadCount * 6;
    }

    /** 直接复用建网格时的采样面，贴地查询与已上传几何永远使用同一份高度图和窗口。 */
    public VoxelSurface surface() {
        return surface;
    }

    /** 网格建了几次（G16 断言恒为 1）。 */
    public static int buildCount() {
        return BUILD_COUNT.get();
    }

    /** 测试用：把计数清零。 */
    public static void resetBuildCount() {
        BUILD_COUNT.set(0);
    }

    public int size() {
        return size;
    }

    public int seaLevel() {
        return seaLevel;
    }

    public int regionCount() {
        return regions.length;
    }

    public FarRegionMesh region(int index) {
        return regions[index];
    }

    public FarRegionMesh region(int x, int z) {
        return regions[z * regionsPerSide + x];
    }

    /** 外围岩壁 + 底锥台阶 + 虚空之外的杂项几何。 */
    public FarGeometry solid() {
        return solid;
    }

    /** 盘外那张跟着相机走的海面（一个四边形，中心在棋盘中心，实际位置由模型矩阵挪）。 */
    public FarGeometry ocean() {
        return ocean;
    }

    /** 这份几何用的体素格宽（1/2/4/8）。 */
    public int lod() {
        return lod;
    }

    /** 细层窗口起点 X。 */
    public int fineX0() {
        return fineX0;
    }

    /** 细层窗口起点 Z。 */
    public int fineZ0() {
        return fineZ0;
    }

    /** 细层窗口边长。 */
    public int fineSpan() {
        return fineSpan;
    }

    /** 细层窗口右边界（不含）。 */
    public int fineX1() {
        return fineX0 + fineSpan;
    }

    /** 细层窗口下边界（不含）。 */
    public int fineZ1() {
        return fineZ0 + fineSpan;
    }

    /** 细层窗口是否覆盖整盘。 */
    public boolean fineCoversWholeBoard() {
        return fineSpan >= size;
    }

    /** 采样的格总数（细层 + 粗层）。 */
    public int cellCount() {
        return cellCount;
    }

    /** 平顶四边形数。 */
    public int topQuads() {
        return topQuads;
    }

    /** 侧壁四边形数（含细层边界侧裙）。 */
    public int wallQuads() {
        return wallQuads;
    }

    /** 水面四边形数。 */
    public int waterQuads() {
        return waterQuads;
    }

    /** 建网格花了多少纳秒。 */
    public long buildNanos() {
        return buildNanos;
    }

    public int vertexCount() {
        return vertexCount;
    }

    public int quadCount() {
        return quadCount;
    }

    public int indexCount() {
        return indexCount;
    }

    /**
     * 建整张网格，LOD 与相机位置取沙盘中心。
     * 整个过程中 {@code BUILD_COUNT} 只加一，之后区块怎么进出都不再调这个（G16）。
     */
    public static FarTerrainMap build(SandboxHeightmap map) {
        BUILD_COUNT.incrementAndGet();
        return new FarTerrainMap(map.size(), map.seaLevel(), VoxelTerrainMap.build(map));
    }

    /**
     * 按 LOD 与相机位置建整张网格。
     *
     * @param lod     体素格宽 1/2/4/8
     * @param cameraX 相机 X（决定细层窗口位置）
     * @param cameraZ 相机 Z
     */
    public static FarTerrainMap build(SandboxHeightmap map, int lod, double cameraX, double cameraZ) {
        BUILD_COUNT.incrementAndGet();
        return new FarTerrainMap(map.size(), map.seaLevel(),
                VoxelTerrainMap.build(map, lod, cameraX, cameraZ));
    }

    /**
     * 更新区块可见性，返回变脏的区域下标（要重传索引）。
     *
     * @return 哪些区域要重建索引缓冲
     */
    public int[] updateVisibility(IntPredicate boardChunkVisible) {
        List<Integer> dirty = new ArrayList<>();
        for (int i = 0; i < regions.length; i++) {
            if (regions[i].updateVisibility(boardChunkVisible)) {
                dirty.add(i);
            }
        }
        int[] out = new int[dirty.size()];
        for (int i = 0; i < out.length; i++) {
            out[i] = dirty.get(i);
        }
        return out;
    }

    /** 磁盘上这份几何的粗略占用（字节），报告用。 */
    public long estimatedBytes() {
        long bytes = 0;
        for (FarRegionMesh region : regions) {
            bytes += region.positions.length * 4L + region.colors.length * 4L + region.quadVerts.length * 4L;
            bytes += region.quadChunkSlot.length * 4L;
        }
        bytes += solid.positions.length * 4L + solid.colors.length * 4L + solid.quadVerts.length * 4L;
        bytes += ocean.positions.length * 4L + ocean.colors.length * 4L + ocean.quadVerts.length * 4L;
        return bytes;
    }
}
