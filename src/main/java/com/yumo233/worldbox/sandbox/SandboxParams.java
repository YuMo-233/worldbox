package com.yumo233.worldbox.sandbox;

/**
 * 沙盘参数：棋盘大小、边界、海平面这些世界状态的唯一来源。
 *
 * <p>本类是纯 Java（不引用任何 {@code net.minecraft} 类型），将来 M2 模拟核心可以直接复用它，
 * 不需要把 Minecraft 拖进单元测试的 classpath。渲染、指令、区块加载器一律从这里读世界参数，
 * 不许在各自代码里写死 512 之类的数字。</p>
 *
 * <p>棋盘坐标约定：x ∈ [0, {@link #size()})，z ∈ [0, {@link #size()})，边界外一律是虚空。</p>
 */
public final class SandboxParams {
    /** 默认棋盘边长（方块）。 */
    public static final int DEFAULT_SIZE = 1024;
    /** 配置项允许的最小边长。 */
    public static final int MIN_SIZE = 128;
    /** 配置项允许的最大边长。 */
    public static final int MAX_SIZE = 2048;
    /** 海平面（水面高度），地形噪声就是围绕这个高度起伏的。 */
    public static final int SEA_LEVEL = 66;
    /** 一个区块的边长。 */
    public static final int CHUNK_SIZE = 16;

    private static volatile SandboxParams current = new SandboxParams(DEFAULT_SIZE);

    private final int size;
    private final int chunksPerSide;

    public SandboxParams(int size) {
        this.size = clamp(size);
        this.chunksPerSide = (this.size + CHUNK_SIZE - 1) / CHUNK_SIZE;
    }

    /** 当前世界生效的沙盘参数（服务端启动时由配置项刷新）。 */
    public static SandboxParams get() {
        return current;
    }

    /** 刷新当前世界生效的沙盘参数；传 null 表示回到默认值。 */
    public static void set(SandboxParams params) {
        current = (params == null) ? new SandboxParams(DEFAULT_SIZE) : params;
    }

    public static int clamp(int size) {
        return Math.max(MIN_SIZE, Math.min(MAX_SIZE, size));
    }

    /** 棋盘边长（方块）。 */
    public int size() {
        return this.size;
    }

    /** 海平面高度。 */
    public int seaLevel() {
        return SEA_LEVEL;
    }

    /** 一条边上有多少区块（向上取整）。 */
    public int chunksPerSide() {
        return this.chunksPerSide;
    }

    /** 棋盘总共多少区块。 */
    public int totalChunks() {
        return this.chunksPerSide * this.chunksPerSide;
    }

    /** 棋盘中心的方块 x 坐标（整数，取 size/2）。 */
    public int centerBlockX() {
        return this.size / 2;
    }

    /** 棋盘中心的方块 z 坐标（整数，取 size/2）。 */
    public int centerBlockZ() {
        return this.size / 2;
    }

    /** 棋盘中心的连续 x 坐标（size/2 + 0.5，正好落在方块中心）。 */
    public double centerX() {
        return this.size / 2.0 + 0.5;
    }

    /** 棋盘中心的连续 z 坐标（size/2 + 0.5，正好落在方块中心）。 */
    public double centerZ() {
        return this.size / 2.0 + 0.5;
    }

    /** 方块坐标是否在棋盘内（[0, size) 半开区间）。 */
    public boolean containsBlock(int blockX, int blockZ) {
        return blockX >= 0 && blockX < this.size && blockZ >= 0 && blockZ < this.size;
    }

    /** 区块坐标是否在棋盘内（整块判定）。 */
    public boolean containsChunk(int chunkX, int chunkZ) {
        return chunkX >= 0 && chunkX < this.chunksPerSide && chunkZ >= 0 && chunkZ < this.chunksPerSide;
    }

    /** 方块坐标是否正好落在棋盘最外一圈（用来画镶边）。 */
    public boolean isBorderBlock(int blockX, int blockZ) {
        return containsBlock(blockX, blockZ)
                && (blockX == 0 || blockX == this.size - 1 || blockZ == 0 || blockZ == this.size - 1);
    }

    @Override
    public String toString() {
        return "SandboxParams[size=" + this.size + ", chunksPerSide=" + this.chunksPerSide + ", seaLevel=" + SEA_LEVEL + "]";
    }
}
