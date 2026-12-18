package com.yumo233.worldbox.sim.internal.behaviour;

import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * 候选行为加权抽签（ADR 0023 决定第 1 节）。纯 Java，不碰 Minecraft，单测直接验。
 *
 * <p>一次决策的三条硬口径：</p>
 * <ol>
 *   <li><b>一次决策只出一条行为</b>：{@link #decide} 返回一个 {@link ResidentBehaviour}，不是一堆。</li>
 *   <li><b>优先级层先于权重</b>：先按层分组，取<b>当前候选里层序最高</b>的那一层，只在这一层内按权重抽；
 *       低层行为哪怕权重更高也不能盖过高层。</li>
 *   <li><b>确定性</b>：抽签用 {@link BehaviourRandom}（种子 = 世界种子 + 居民 id + 决策序号），
 *       不用 {@code Math.random()} / {@code new Random()}。</li>
 * </ol>
 *
 * <p>冷却与门控都是<b>候选集过滤</b>：冷却中的行为、被门控挡住的行为根本不进候选集，不会出现
 * 「抽中了又反悔」。本类只管「给定候选集 + 冷却表 + 权重修正，抽哪一条」，门控与冷却的判定在调用方
 * 组装候选集时完成（见 {@link ResidentGates}）。</p>
 */
public final class ResidentBehaviourBrain {

    private ResidentBehaviourBrain() {
    }

    /**
     * 从候选集里抽一条行为。
     *
     * @param candidates 当前可触发的行为（已经过门控与冷却过滤，非空）
     * @param weights    每个行为的权重修正（乘在 {@link ResidentBehaviour#baseWeight()} 上）；
     *                   缺省按 1.0 处理。允许做「饥饿时进食权重更高」这类小幅修正。
     * @param random     确定性随机源
     * @return 抽中的行为；候选集为空时返回 {@code null}
     */
    public static ResidentBehaviour decide(Collection<ResidentBehaviour> candidates,
                                           Map<ResidentBehaviour, Double> weights,
                                           BehaviourRandom random) {
        if (candidates == null || candidates.isEmpty()) {
            return null;
        }
        // ① 按层分组，同时记下最高层。
        Map<BehaviourLayer, List<ResidentBehaviour>> byLayer = new EnumMap<>(BehaviourLayer.class);
        BehaviourLayer top = null;
        for (ResidentBehaviour behaviour : candidates) {
            byLayer.computeIfAbsent(behaviour.layer(), k -> new ArrayList<>()).add(behaviour);
            if (top == null || behaviour.layer().priority() > top.priority()) {
                top = behaviour.layer();
            }
        }
        // ② 只取最高层那一组（层先于权重）。
        List<ResidentBehaviour> pool = byLayer.get(top);
        // ③ 同层内按权重比抽。
        return weightedPick(pool, weights, random);
    }

    /** 同层内按权重比抽一条；权重全 &le; 0 时退化成等概率。 */
    private static ResidentBehaviour weightedPick(List<ResidentBehaviour> pool,
                                                  Map<ResidentBehaviour, Double> weights,
                                                  BehaviourRandom random) {
        double total = 0.0;
        for (ResidentBehaviour behaviour : pool) {
            total += weightOf(behaviour, weights);
        }
        if (total <= 0.0) {
            // 权重全被修正成 0（或负）：退化成等概率，不让决策卡死。
            return pool.get(random.nextInt(pool.size()));
        }
        double roll = random.nextDouble() * total;
        double cursor = 0.0;
        for (ResidentBehaviour behaviour : pool) {
            cursor += weightOf(behaviour, weights);
            if (roll < cursor) {
                return behaviour;
            }
        }
        // 浮点累加误差兜底：落到最后一条。
        return pool.get(pool.size() - 1);
    }

    /** 一条行为的有效权重 = 基础权重 × 修正系数（缺省 1.0）。 */
    private static double weightOf(ResidentBehaviour behaviour, Map<ResidentBehaviour, Double> weights) {
        double modifier = 1.0;
        if (weights != null) {
            Double m = weights.get(behaviour);
            if (m != null) {
                modifier = m;
            }
        }
        return Math.max(0.0, behaviour.baseWeight() * modifier);
    }
}
