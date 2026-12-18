package com.yumo233.worldbox.sim.internal.behaviour;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * 把「状态 + 冷却」组装成候选集，再交给 {@link ResidentBehaviourBrain} 抽一条（ADR 0023 决定第 1、2 节）。
 *
 * <p>候选集怎么来：每条行为有自己的<b>触发条件</b>（见 {@link ResidentBehaviour} 的 ADR 表），
 * 满足才进候选；再被冷却过滤掉「刚抽过、还在冷却」的。</p>
 *
 * <p>权重修正：只做 ADR 允许的「个体属性小幅修正」——目前只有「越饿越想吃」一条，
 * 用 {@link #EAT_HUNGER_BOOST} 把进食权重抬一点，不改变层。</p>
 */
public final class ResidentBehaviourSelector {

    /** 饥饿时进食权重的修正系数（小幅抬高，不跨层）。 */
    static final double EAT_HUNGER_BOOST = 2.0;

    private ResidentBehaviourSelector() {
    }

    /**
     * 组装候选集（触发条件 + 冷却 + 门控），抽一条行为。
     *
     * @param state      当前状态快照
     * @param cooldowns  冷却表
     * @param nowTick    当前 tick（冷却判定用）
     * @param random     确定性随机源
     * @return 抽中的行为；候选集为空（例如全被门控挡住）时返回 {@code null}
     */
    public static ResidentBehaviour select(ResidentBehaviourState state,
                                           BehaviourCooldowns cooldowns,
                                           long nowTick,
                                           BehaviourRandom random) {
        List<ResidentBehaviour> candidates = new ArrayList<>();
        for (ResidentBehaviour behaviour : ResidentBehaviour.values()) {
            if (!triggered(behaviour, state)) {
                continue;
            }
            if (!cooldowns.isReady(behaviour, nowTick)) {
                continue; // 冷却中不进候选集
            }
            if (ResidentGates.blocked(behaviour, state)) {
                continue; // 门控挡住的不进候选集
            }
            candidates.add(behaviour);
        }
        Map<ResidentBehaviour, Double> weights = weightModifiers(state);
        return ResidentBehaviourBrain.decide(candidates, weights, random);
    }

    /** 每条行为的触发条件（照 ADR 表）。 */
    static boolean triggered(ResidentBehaviour behaviour, ResidentBehaviourState state) {
        return switch (behaviour) {
            // 随机移动：无目标时的填充，永远可触发（低层，会被高层盖过）。
            case WANDER -> true;
            // 回家：有家且离家够远。
            case GO_HOME -> state.hasHome() && state.homeFar();
            // 求职：没有工作且城里有空位。
            case SEEK_WORK -> !state.hasJob() && state.jobAvailable();
            // 进食：饥饿值低于阈值。
            case EAT -> state.hungry();
            // 逃命：附近有威胁。
            case FLEE -> state.threatNear();
        };
    }

    /** 权重修正（只做 ADR 允许的小幅个体修正）。 */
    private static Map<ResidentBehaviour, Double> weightModifiers(ResidentBehaviourState state) {
        Map<ResidentBehaviour, Double> weights = new EnumMap<>(ResidentBehaviour.class);
        if (state.hungry()) {
            weights.put(ResidentBehaviour.EAT, EAT_HUNGER_BOOST);
        }
        return weights;
    }
}
