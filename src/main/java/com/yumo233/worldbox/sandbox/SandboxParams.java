package com.yumo233.worldbox.sandbox;

/**
 * 沙盘参数：棋盘大小、边界、海平面这些世界状态的唯一来源。
 *
 * <p>本类是纯 Java（不引用任何 {@code net.minecraft} 类型），将来 M2 模拟核心可以直接复用它，
 * 不需要把 Minecraft 拖进单元测试的 classpath。渲染、指令、区块加载器一律从这里读世界参数，
 * 不许在各自代码里写死 512 之类的数字。</p>
 *
 * <p>棋盘坐标约定：x ∈ [0, {@link #size()})，z ∈ [0, {@link #size()})。棋盘是建城、高度图、
 * 群系色这些「棋盘内」事实的范围，存档坐标也钉在棋盘里。</p>
 *
 * <p>世界域约定：{@code [center - size, center + size)}（center = {@code size() / 2}），边长是棋盘
 * 边长的 2 倍（{@link #worldSize()}），中心与棋盘中心重合，每边比棋盘多出 {@code size / 2} 格
 * （{@link #oceanRingWidth()}）。棋盘外、世界域内那一圈是<b>海洋</b>（水体语义：不能建城、
 * 肥力 0、路径不可通行），世界域之外留空。模拟域边界、探针、路径格、生物夹取与远景海面几何
 * 一律以世界域为准，{@link #containsBlock} 仍然只管棋盘。</p>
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

    /** 相机进入俯瞰段的默认海面相对眼高。 */
    public static final int OVERVIEW_ABOVE = 120;
    /** 客户端允许配置的最高入口，服务端实体覆盖到这一高度。 */
    public static final double MAX_ENTRY_THRESHOLD = 256.0;

    public boolean nearEntities(double eyeY) {
        // 每个玩家可独立调整镜头入口。服务端按共同上限筛选激活中心。
        return Double.isFinite(eyeY) && eyeY <= seaLevel() + MAX_ENTRY_THRESHOLD;
    }

    /** 初次传送时高度图可能还为空。入场高度由海平面和维度高度决定。 */
    public double overviewY(int maxBuildHeight) {
        return Math.min(maxBuildHeight - 4.0, seaLevel() + 144.0);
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

    /** 世界域边长（方块）：棋盘边长的 2 倍，海洋外扩后的总边长。 */
    public static int worldSize(int size) {
        int clamped = clamp(size);
        return clamped * 2;
    }

    /** 世界域下界（含，方块坐标）：棋盘中心 - 棋盘边长。 */
    public static int worldMinBlock(int size) {
        int clamped = clamp(size);
        return clamped / 2 - clamped;
    }

    /** 世界域上界（不含，方块坐标）：棋盘中心 + 棋盘边长。 */
    public static int worldMaxBlock(int size) {
        int clamped = clamp(size);
        return clamped / 2 + clamped;
    }

    /** 世界域边长（方块）：棋盘（{@link #size()}）边长的 2 倍。 */
    public int worldSize() {
        return worldSize(this.size);
    }

    /** 世界域下界（含，方块坐标）：棋盘中心 - 棋盘边长。 */
    public int worldMinBlockX() {
        return worldMinBlock(this.size);
    }

    /** 世界域上界（不含，方块坐标）：棋盘中心 + 棋盘边长。 */
    public int worldMaxBlockX() {
        return worldMaxBlock(this.size);
    }

    /** 世界域下界（含，方块坐标）：棋盘中心 - 棋盘边长。 */
    public int worldMinBlockZ() {
        return worldMinBlock(this.size);
    }

    /** 世界域上界（不含，方块坐标）：棋盘中心 + 棋盘边长。 */
    public int worldMaxBlockZ() {
        return worldMaxBlock(this.size);
    }

    /** 海洋环每一边比棋盘外扩的宽度（格）：{@code size / 2}。 */
    public int oceanRingWidth() {
        return this.size / 2;
    }

    /** 方块坐标是否在世界域内（{@code [center - size, center + size)} 半开区间）。 */
    public boolean containsWorldBlock(int blockX, int blockZ) {
        return blockX >= worldMinBlockX() && blockX < worldMaxBlockX()
                && blockZ >= worldMinBlockZ() && blockZ < worldMaxBlockZ();
    }

    /** 方块坐标是否是海洋格：在世界域内、但不在棋盘里（棋盘外那一圈）。 */
    public boolean isOceanBlock(int blockX, int blockZ) {
        return containsWorldBlock(blockX, blockZ) && !containsBlock(blockX, blockZ);
    }

    @Override
    public String toString() {
        return "SandboxParams[size=" + this.size + ", chunksPerSide=" + this.chunksPerSide + ", seaLevel=" + SEA_LEVEL + "]";
    }
}
