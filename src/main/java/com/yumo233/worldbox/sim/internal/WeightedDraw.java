package com.yumo233.worldbox.sim.internal;

import java.util.List;

/**
 * 「候选行为 + 优先级层 + 权重」的抽签工具（ADR 0024 第 5 节）。
 *
 * <p>规矩与 ADR 0023 的行为层同源，野兽与将来的居民行为层共用这一份：</p>
 * <ol>
 *   <li><b>一次决策只出一条行为</b>：返回一个候选的 key。</li>
 *   <li><b>优先级层先于权重</b>：只在「可用且层级最高」的那一层里抽；低层的权重再大也盖不过高层。</li>
 *   <li><b>权重只在同层之间比大小</b>：同层按 {@code exp(权重)} 归一化，权重差 1 大约等于 e 倍机会。</li>
 *   <li><b>抽签位置来自确定性随机位</b>：{@code randomBits} 由调用方用 {@link SimRandom} 算好。</li>
 * </ol>
 *
 * <p>全部候选都不可用时返回 {@code null}（而不是抛异常）——调用方拿 {@code null} 当「什么都不做」。</p>
 */
public final class WeightedDraw {

    /**
     * 一条候选行为。
     *
     * @param key     行为键（调用方自己认，比如 {@code WANDER} / {@code HUNT}）
     * @param tier    优先级层，<b>越大越优先</b>；只在最高可用层里抽签
     * @param weight  同层内的权重（按 {@code exp(weight)} 参与归一化）
     * @param enabled 候选是否可用（门控结果；不可用的候选不参与，也不占层）
     */
    public record Candidate(String key, int tier, double weight, boolean enabled) {
    }

    private WeightedDraw() {
    }

    /** 抽一条；全部不可用返回 {@code null}。 */
    public static String draw(List<Candidate> candidates, long randomBits) {
        if (candidates == null || candidates.isEmpty()) {
            return null;
        }
        int bestTier = Integer.MIN_VALUE;
        for (Candidate candidate : candidates) {
            if (candidate != null && candidate.enabled() && candidate.tier() > bestTier) {
                bestTier = candidate.tier();
            }
        }
        if (bestTier == Integer.MIN_VALUE) {
            return null;
        }
        double total = 0.0d;
        for (Candidate candidate : candidates) {
            if (candidate != null && candidate.enabled() && candidate.tier() == bestTier) {
                total += Math.exp(candidate.weight());
            }
        }
        if (total <= 0.0d || Double.isNaN(total)) {
            // exp 全下溢（权重极小）时退化成「同层第一条」，仍然是确定性的。
            for (Candidate candidate : candidates) {
                if (candidate != null && candidate.enabled() && candidate.tier() == bestTier) {
                    return candidate.key();
                }
            }
            return null;
        }
        double pick = SimRandom.unit(randomBits) * total;
        double cumulative = 0.0d;
        String last = null;
        for (Candidate candidate : candidates) {
            if (candidate == null || !candidate.enabled() || candidate.tier() != bestTier) {
                continue;
            }
            last = candidate.key();
            cumulative += Math.exp(candidate.weight());
            if (pick < cumulative) {
                return candidate.key();
            }
        }
        // 浮点累加的尾巴：落在最后一个可用候选上，保证一定抽出一条。
        return last;
    }
}
