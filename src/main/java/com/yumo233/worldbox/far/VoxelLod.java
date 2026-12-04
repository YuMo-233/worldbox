package com.yumo233.worldbox.far;

/**
 * 体素远景的 LOD 选择。
 *
 * <p>V ∈ {1,2,4,8}：一格覆盖 V×V 个方块。取值由两件事兜底取较大者：
 * 屏幕上的方块每像素（bpp）和相机高度表；切换要连续 {@value #HYSTERESIS_FRAMES} 帧同值才生效，
 * 因为每次切换都意味着整盘重建。
 */
public final class VoxelLod {
    public static final int MIN_LOD = 1;
    public static final int MAX_LOD = 8;
    public static final int HYSTERESIS_FRAMES = 10;

    /** 细层覆盖的方块边长：V=8/4 全盘，V=2 相机周边 512，V=1 相机周边 256。 */
    public static final int FINE_SPAN_V2 = 512;
    public static final int FINE_SPAN_V1 = 256;

    private VoxelLod() {
    }

    /** 相机高度兜底表：≥600→8、300–600→4、100–300→2、<100→1。 */
    public static int byCameraHeight(float cameraY) {
        if (cameraY >= 600.0f) {
            return 8;
        }
        if (cameraY >= 300.0f) {
            return 4;
        }
        if (cameraY >= 100.0f) {
            return 2;
        }
        return 1;
    }

    /** bpp = 2 × 到沙盘中心的距离 × tan(fovY/2) ÷ 画面高度。 */
    public static float blocksPerPixel(double cameraX, double cameraZ, int size, float fovY, int artHeight) {
        double dx = cameraX - size * 0.5;
        double dz = cameraZ - size * 0.5;
        double distance = Math.sqrt(dx * dx + dz * dz);
        double tan = Math.tan(fovY * 0.5);
        double h = Math.max(1, artHeight);
        return (float) (2.0 * distance * tan / h);
    }

    /** V = clamp(2^floor(log2(bpp)), 1, 8)。 */
    public static int byBlocksPerPixel(float bpp) {
        if (!(bpp >= 2.0f)) {
            return MIN_LOD;
        }
        int lod = MIN_LOD;
        while (lod < MAX_LOD && lod * 2 <= bpp) {
            lod *= 2;
        }
        return lod;
    }

    /** 两个依据取较大者（高度表管高处，bpp 管远处）。 */
    public static int choose(float cameraY, float bpp) {
        return Math.max(byCameraHeight(cameraY), byBlocksPerPixel(bpp));
    }

    /** 细层覆盖边长：V≥4 全盘，V=2 取 512，V=1 取 256。 */
    public static int fineSpan(int lod, int size) {
        if (lod >= 4) {
            return size;
        }
        return Math.min(size, lod == 2 ? FINE_SPAN_V2 : FINE_SPAN_V1);
    }

    /** 带滞回的 LOD 跟踪器：连续 N 帧同值才切换。 */
    public static final class Hysteresis {
        private int current = MIN_LOD;
        private int candidate = MIN_LOD;
        private int streak;

        public int current() {
            return current;
        }

        public void reset(int lod) {
            this.current = lod;
            this.candidate = lod;
            this.streak = 0;
        }

        /** 返回 true 表示 LOD 真的变了，需要整盘重建。 */
        public boolean update(int target) {
            if (target == current) {
                candidate = target;
                streak = 0;
                return false;
            }
            if (target != candidate) {
                candidate = target;
                streak = 1;
                return false;
            }
            if (++streak < HYSTERESIS_FRAMES) {
                return false;
            }
            current = target;
            streak = 0;
            return true;
        }
    }
}
