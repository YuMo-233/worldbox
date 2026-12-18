package com.yumo233.worldbox.sim.internal.behaviour;

import com.yumo233.worldbox.sim.SimRules;

/**
 * 模拟层的确定性随机源（ADR 0023 决定第 1 节第 3 条）。
 *
 * <p><b>绝对不许用 {@code Math.random()} 或 {@code new Random()}</b>：随机源一变，同一存档重放得到的
 * 行为序列就不一样。这里只在构造时吃一个由「世界种子 + 居民 id + 决策序号」派生出来的 long 种子，
 * 之后每次 {@link #nextDouble()} 都走 SplitMix64，纯函数式、可重放、不受帧率影响。</p>
 *
 * <p>派生用 {@link SimRules#mix(long, long, int, int)}：它已经在战斗扰动 / 宣战天数上用了很久，
 * 同 seed 逐字段相同，是模拟层既有的确定性哈希。</p>
 */
public final class BehaviourRandom {

    private long state;

    /**
     * 由 (世界种子, 居民 id, 决策序号) 派生一个确定性随机源。
     *
     * @param worldSeed   世界种子（{@code SandboxSim#seed()}）
     * @param residentId  居民编号（{@code Resident#id}）
     * @param decisionSeq 这个居民的第几次决策（0 起自增）；同一次决策重放得到同一串数
     */
    public BehaviourRandom(long worldSeed, int residentId, int decisionSeq) {
        // 用 mix 把三样东西揉成一个种子；day 槽塞决策序号，x 槽塞居民 id。
        this.state = SimRules.mix(worldSeed, decisionSeq, residentId, (int) (0x5EED_BEEFL & 0x7FFFFFFFL));
    }

    /** 直接吃一个 long 种子（测试 / 需要自己拼种子时用）。 */
    public BehaviourRandom(long rawSeed) {
        this.state = rawSeed;
    }

    /** SplitMix64 下一个 long。 */
    private long nextLong() {
        long z = (this.state += 0x9E3779B97F4A7C15L);
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    /** [0, 1) 的 double。 */
    public double nextDouble() {
        return (nextLong() >>> 11) / (double) (1L << 53);
    }

    /** [0, bound) 的 int；bound &le; 0 时返回 0。 */
    public int nextInt(int bound) {
        if (bound <= 0) {
            return 0;
        }
        return (int) Math.floorMod(nextLong(), (long) bound);
    }

    /** [min, max] 闭区间内的 int；min &gt; max 时返回 min。 */
    int nextIntBetween(int min, int max) {
        if (max <= min) {
            return min;
        }
        return min + nextInt(max - min + 1);
    }
}
