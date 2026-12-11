package com.yumo233.worldbox.far;

import com.yumo233.worldbox.sandbox.SandboxHeightmap;

/**
 * 体素远景的采样面：把 {@link SandboxHeightmap} 按 LOD 折成格，回答「这块地多高、什么基色」。
 *
 * <p>分两层：
 * <ul>
 *   <li>细层：相机周边 512×512（俯瞰 V=4 时铺满整盘）的一格 V×V，高度取格原点方块的 surfaceY；</li>
 *   <li>粗层：其余地方固定 8×8，高度取整个 8×8 足迹里最高的 surfaceY —— 绝不比底下任何细格低，
 *       所以细/粗接缝不会露洞。紧贴细层的那圈粗格额外把足迹外扩 2 格，保证不比相邻细格矮。</li>
 * </ul>
 * 棋盘外的邻格一律按 seaLevel 参与比较。
 */
public final class VoxelSurface {
    /** 粗层固定格宽。 */
    public static final int COARSE = 8;

    private final SandboxHeightmap map;
    private final int size;
    private final int seaLevel;
    private final int lod;
    private final int fineX0;
    private final int fineZ0;
    private final int fineSpan;
    private final int coarseSide;
    private final int[] coarseHeights;

    private VoxelSurface(SandboxHeightmap map, int lod, int fineX0, int fineZ0, int fineSpan) {
        this.map = map;
        this.size = map.size();
        this.seaLevel = map.seaLevel();
        this.lod = lod;
        this.fineSpan = fineSpan;
        this.fineX0 = fineX0;
        this.fineZ0 = fineZ0;
        this.coarseSide = (size + COARSE - 1) / COARSE;
        this.coarseHeights = new int[coarseSide * coarseSide];
        for (int cz = 0; cz < coarseSide; cz++) {
            for (int cx = 0; cx < coarseSide; cx++) {
                coarseHeights[cz * coarseSide + cx] = sampleCoarse(cx, cz);
            }
        }
    }

    /**
     * 按 LOD 与相机位置建采样面。细层窗口对齐到 {@link VoxelLod#WINDOW_ALIGN} 的倍数（是粗层 8 的整数倍，
     * 所以粗格要么整格在里、要么整格在外），贴到棋盘边时整体平移，窗口尺寸不变。
     */
    public static VoxelSurface create(SandboxHeightmap map, int lod, double cameraX, double cameraZ) {
        int size = map.size();
        int clampedLod = Math.max(VoxelLod.MIN_LOD, lod);
        int span = VoxelLod.fineSpan(clampedLod, size);
        int x0 = windowOrigin(size, span, cameraX);
        int z0 = windowOrigin(size, span, cameraZ);
        return new VoxelSurface(map, clampedLod, x0, z0, span);
    }

    /**
     * 给定细层边长时，相机在 (camera, camera) 处期望的细层窗口原点。
     * 客户端拿它和已建好的窗口比，不一致才重建（相机在棋盘外时窗口被夹住，不会每帧都判漂移）。
     */
    public static int windowOrigin(int size, int span, double camera) {
        return alignDown(camera - span * 0.5, size, span);
    }

    private static int alignDown(double value, int size, int span) {
        int align = VoxelLod.WINDOW_ALIGN;
        int v = (int) Math.floor(value / align) * align;
        return Math.max(0, Math.min(size - span, v));
    }

    public int size() {
        return size;
    }

    public int seaLevel() {
        return seaLevel;
    }

    public int lod() {
        return lod;
    }

    public int fineX0() {
        return fineX0;
    }

    public int fineZ0() {
        return fineZ0;
    }

    public int fineSpan() {
        return fineSpan;
    }

    public int fineX1() {
        return fineX0 + fineSpan;
    }

    public int fineZ1() {
        return fineZ0 + fineSpan;
    }

    /** 这一格是否落在细层覆盖区内。 */
    public boolean inFine(int x, int z) {
        return x >= fineX0 && x < fineX1() && z >= fineZ0 && z < fineZ1();
    }

    /** 细层一格的高度：取格原点方块的 surfaceY。 */
    public int fineHeight(int x, int z) {
        return map.surfaceY(clamp(x), clamp(z));
    }

    /** 粗层一格的高度：整个 8×8 足迹里最高的 surfaceY。 */
    public int coarseHeight(int x, int z) {
        int cx = Math.floorDiv(x, COARSE);
        int cz = Math.floorDiv(z, COARSE);
        if (cx < 0 || cz < 0 || cx >= coarseSide || cz >= coarseSide) {
            return seaLevel;
        }
        return coarseHeights[cz * coarseSide + cx];
    }

    /** 任意格（按它自己的层）的高度；棋盘外按 seaLevel。 */
    public int height(int x, int z) {
        if (x < 0 || z < 0 || x >= size || z >= size) {
            return seaLevel;
        }
        return inFine(x, z) ? fineHeight(x, z) : coarseHeight(x, z);
    }

    /**
     * 网格<b>实际画出来</b>的那张顶面在这根柱子上有多高。
     *
     * <p>和 {@link #height} 的差别是采样口径，不是随手取整：</p>
     * <ul>
     *   <li>细层一格 {@code lod×lod} 块，网格只在<b>格原点</b>那一列采一次高度（见
     *       {@code VoxelTerrainMap.emitLayer}），整格铺一块平顶 —— 所以格内任何一点都得按格原点算；</li>
     *   <li>粗层一格 8×8 取整格最高的 surfaceY —— 所以粗格里站在低处的东西会被本格的高处地皮盖住。</li>
     * </ul>
     * <p>贴地的东西（像素精灵、牌子、旗帜）必须用这个而不是 {@code map.surfaceY}，
     * 否则在粗格里会被凸出来的地皮挡掉、在细格里会被格内高处挡掉。</p>
     *
     * <p>棋盘外按 seaLevel（和网格一致：盘外是海）。</p>
     */
    public int renderedTopY(int x, int z) {
        if (x < 0 || z < 0 || x >= size || z >= size) {
            return seaLevel;
        }
        if (!inFine(x, z)) {
            return coarseHeight(x, z);
        }
        int cellX = fineX0 + Math.floorDiv(x - fineX0, lod) * lod;
        int cellZ = fineZ0 + Math.floorDiv(z - fineZ0, lod) * lod;
        return fineHeight(cellX, cellZ);
    }

    /**
     * 按已经建好的窗口参数拼回一张采样面。
     *
     * <p>客户端贴地要和<b>已经上显卡的那份网格</b>用同一套窗口 / LOD，不能按当前相机重算
     * （相机一动窗口就变，网格还是旧的，贴地就会整体错位）。</p>
     */
    public static VoxelSurface of(SandboxHeightmap map, int lod, int fineX0, int fineZ0, int fineSpan) {
        return new VoxelSurface(map, Math.max(VoxelLod.MIN_LOD, lod), fineX0, fineZ0, fineSpan);
    }

    /** 新渲染从哪一层采这一格。 */
    public boolean isCoarse(int x, int z) {
        return !inFine(x, z);
    }

    /** 这一格的基色索引（0..5），取格原点方块。 */
    public int colorIndex(int x, int z) {
        return map.colorAt(clamp(x), clamp(z)) & 0xFF;
    }

    /**
     * 这一格地表的覆盖 id（{@link VoxelSurfaceOverride}），取格原点方块。
     *
     * <p>跟 {@link #colorIndex} 同口径：细层/粗层都按格原点那一列的地表方块状态算。
     * 没覆盖段（旧图）时恒 {@link VoxelSurfaceOverride#NONE}。</p>
     */
    public int overrideIndex(int x, int z) {
        return map.overrideAt(clamp(x), clamp(z));
    }

    /** 棋盘外或越界时夹回盘内。 */
    public int clamp(int v) {
        return Math.max(0, Math.min(size - 1, v));
    }

    private int sampleCoarse(int cx, int cz) {
        int x0 = cx * COARSE;
        int z0 = cz * COARSE;
        int x1 = Math.min(size, x0 + COARSE);
        int z1 = Math.min(size, z0 + COARSE);
        boolean ring = touchesFine(x0, z0, x1, z1);
        int margin = ring ? 2 : 0;
        int px0 = Math.max(0, x0 - margin);
        int pz0 = Math.max(0, z0 - margin);
        int px1 = Math.min(size, x1 + margin);
        int pz1 = Math.min(size, z1 + margin);
        int best = Integer.MIN_VALUE;
        for (int z = pz0; z < pz1; z++) {
            for (int x = px0; x < px1; x++) {
                int h = map.surfaceY(x, z);
                if (h > best) {
                    best = h;
                }
            }
        }
        return best == Integer.MIN_VALUE ? seaLevel : best;
    }

    /** 粗格是否紧贴细层（自身在细层外但外扩一格就碰上）。 */
    private boolean touchesFine(int x0, int z0, int x1, int z1) {
        boolean insideFine = x0 >= fineX0 && x1 <= fineX1() && z0 >= fineZ0 && z1 <= fineZ1();
        if (insideFine) {
            return false;
        }
        return x0 - COARSE < fineX1() && x1 + COARSE > fineX0
                && z0 - COARSE < fineZ1() && z1 + COARSE > fineZ0;
    }

    /** 全盘最低的粗层高度，虚空平面用它。 */
    public int lowestCoarseHeight() {
        int lowest = Integer.MAX_VALUE;
        for (int h : coarseHeights) {
            if (h < lowest) {
                lowest = h;
            }
        }
        return lowest == Integer.MAX_VALUE ? seaLevel : lowest;
    }
}
