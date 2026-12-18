package com.yumo233.worldbox.sim.internal.behaviour;

/**
 * 行为优先级层（ADR 0023 决定第 1 节）。
 *
 * <p>层先于权重：一次决策只在<b>当前可触发的最高层</b>里抽，低层的行为不能盖掉高层的行为，
 * 哪怕它的权重更高。权重只在同一层的候选之间比大小。</p>
 *
 * <p>层序（{@link #priority()} 越大越优先）：</p>
 * <ul>
 *   <li>{@link #LOW} —— 填充（随机移动）。</li>
 *   <li>{@link #MID} —— 中优先（回家、求职）。</li>
 *   <li>{@link #HIGH} —— 生存（进食）。</li>
 *   <li>{@link #CRITICAL} —— 关键（逃命）。</li>
 * </ul>
 */
public enum BehaviourLayer {

    /** 低（填充）：无目标时的「动一动」。 */
    LOW(0),
    /** 中：回家 / 求职这类有去处但不紧急的行为。 */
    MID(1),
    /** 高（生存）：进食这类有即时生理后果的行为。 */
    HIGH(2),
    /** 关键：逃命，最高优先。 */
    CRITICAL(3);

    private final int priority;

    BehaviourLayer(int priority) {
        this.priority = priority;
    }

    /** 层序，越大越优先。 */
    int priority() {
        return this.priority;
    }
}
