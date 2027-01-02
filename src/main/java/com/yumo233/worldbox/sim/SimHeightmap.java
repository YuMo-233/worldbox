package com.yumo233.worldbox.sim;

/**
 * 高度图的只读投影（ADR 0027 第 2 节的端口数据）。
 *
 * <p>建地形要用高度图，原先 sim 直接用 {@code sandbox.SandboxHeightmap}。为让 sim 不再
 * import 外部包，这里定义 sim 自己的只读值类型：本类型只管读，不负责生成。</p>
 *
 * <p>基础高度和色号由 {@code SandboxHeightmap} 提供。适配器可查询已加载区块的草地，
 * 本类型只暴露纯 Java 的只读接口。</p>
 */
public interface SimHeightmap {

    /** 棋盘边长（方块）。 */
    int size();

    /** 海平面高度。 */
    int seaLevel();

    /** 格子总数（{@code size * size}）。 */
    int cellCount();

    /** 指定列最高固体方块的 y。 */
    int topSolidAt(int x, int z);

    /** 指定列地表的 y（最高固体方块的上表面，等于 {@link #topSolidAt} 加一）。 */
    int surfaceY(int x, int z);

    /** 指定列的地表色号。 */
    int colorAt(int x, int z);

    /** 是否有可供放牧的地表草方块。默认按生成器的草地和森林色号判断。 */
    default boolean hasGrassSurface(int x, int z) {
        int color = colorAt(x, z);
        return color == 2 || color == 3;
    }

    /** 采样已被写入的列，世界适配器可在指定顶高读取实际地表。 */
    default TerrainColumnPatch sampleColumn(int x, int z, int topSolid) {
        return new TerrainColumnPatch(topSolid, colorAt(x, z), hasGrassSurface(x, z), false);
    }

    /** 指定列地表覆盖 id；没有覆盖段时恒返回 {@code 0}。 */
    int overrideAt(int x, int z);

    /** 这份图带不带地表覆盖段。 */
    boolean hasSurfaceOverride();
}
