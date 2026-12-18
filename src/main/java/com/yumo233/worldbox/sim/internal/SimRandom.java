package com.yumo233.worldbox.sim.internal;

/**
 * 模拟层的确定性随机源（ADR 0024 第 5 节「共用抽签工具」的另一半）。
 *
 * <p>野兽与居民的行为抽签都不许用 {@code Math.random()}，也不许吃帧率：同一个
 * {@code (世界种子, 个体编号, 用途, 序号)} 必须永远得到同一个结果，否则「同 seed 跑两遍结果逐条相同」
 * （ADR 0024 验收第 7 条）就做不到了。</p>
 *
 * <p>哈希混合的形状与 {@link ResidentPlacement#unit(int, int, int)} 同源（Snowflake 的
 * xor-shift 乘子），只是入参从「城 + 居民」换成了「种子 + 编号 + 用途 + 序号」，好让同一头野兽的
 * 「第几次决策」「哪种用途」互相独立。</p>
 */
public final class SimRandom {

    private static final long GOLDEN = 0x9E3779B97F4A7C15L;

    private SimRandom() {
    }

    /**
     * 稳定的 64 位随机位。
     *
     * @param worldSeed 世界种子
     * @param id        个体编号（野兽编号 / 居民编号）
     * @param purpose   用途（不同用途取值不同，见调用点的常量）
     * @param seq       序号（决策序号 / 撒点序号）
     */
    public static long bits(long worldSeed, int id, int purpose, int seq) {
        long h = worldSeed * GOLDEN
                ^ ((long) id * 0xC2B2AE3D27D4EB4FL)
                ^ ((long) purpose * 0x165667B19E3779F9L)
                ^ ((long) seq * 0x27D4EB2F165667C5L);
        return mix(mix(h));
    }

    /** 由 {@link #bits} 取 {@code [0,1)} 的稳定小数（取高 53 位，双精度能逐位表示）。 */
    public static double unit(long worldSeed, int id, int purpose, int seq) {
        long high = bits(worldSeed, id, purpose, seq) >>> 11;
        return high / (double) (1L << 53);
    }

    /** 由一撮随机位取 {@code [0,1)}（{@link WeightedDraw} 用它把 bits 变成抽签位置）。 */
    static double unit(long randomBits) {
        return (randomBits >>> 11) / (double) (1L << 53);
    }

    private static long mix(long value) {
        long v = value;
        v = (v ^ (v >>> 33)) * 0xFF51AFD7ED558CCDL;
        v = (v ^ (v >>> 33)) * 0xC4CEB9FE1A85EC53L;
        return v ^ (v >>> 33);
    }
}
