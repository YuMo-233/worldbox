package com.yumo233.worldbox.far;

/**
 * 体素远景的 LOD 表。
 *
 * <p>档位不再由相机高度 / 屏幕 bpp 连续算（那套算法已经删掉，见 ADR 0009）：
 * 现在只有两个值 —— 近景 V=1（512×512 细层窗口跟着相机走）、俯瞰 V=4（铺满整盘），
 * 由 {@code client.ViewState#gridWidth()} 给出。这个类只负责「格宽 → 细层窗口多大」
 * 和「切之前先稳 {@value #HYSTERESIS_FRAMES} 帧」。</p>
 */
public final class VoxelLod {
    public static final int MIN_LOD = 1;
    /** 俯瞰段格宽（V=4）。 */
    public static final int OVERVIEW_LOD = 4;
    public static final int HYSTERESIS_FRAMES = 10;

    /** 近景细层窗口边长：512×512 跟着相机（原点按 128 格对齐）。 */
    public static final int FINE_SPAN_NEAR = 512;

    /** 窗口原点对齐步长（16 的整数倍，也是粗层 8 的整数倍）。 */
    public static final int WINDOW_ALIGN = 128;

    private VoxelLod() {
    }

    /** 细层覆盖边长：V≥4 铺满整盘，其余（近景 V=1）是 512 窗口。 */
    public static int fineSpan(int lod, int size) {
        if (lod >= OVERVIEW_LOD) {
            return size;
        }
        return Math.min(size, FINE_SPAN_NEAR);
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
