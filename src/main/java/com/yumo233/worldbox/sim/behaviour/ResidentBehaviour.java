package com.yumo233.worldbox.sim.behaviour;

/**
 * 首批五条行为（ADR 0023 决定第 2 节）。
 *
 * <p>每条行为带三样抽签要素：{@link #layer()} 优先级层、{@link #baseWeight()} 基础权重、
 * {@link #cooldownTicks()} 抽中后多久不再进候选集。A3 只做这五条，其余原版行为一条都不提前塞。</p>
 *
 * <p>层与权重照 ADR 表：随机移动低层、回家 / 求职中层、进食高层、逃命关键层。权重是「同层内相对倾向」，
 * 数值本身没有绝对含义，只用来在同层候选之间比大小。</p>
 */
public enum ResidentBehaviour {

    /** 随机移动（低 / 填充）：无目标时在城内随机挑一个点走过去。 */
    WANDER(BehaviourLayer.LOW, 10.0, 40),
    /** 回家（中）：有家且离得远时往家走。 */
    GO_HOME(BehaviourLayer.MID, 6.0, 200),
    /** 求职（中）：没有工作且城里有空位时去工作点报到。 */
    SEEK_WORK(BehaviourLayer.MID, 5.0, 400),
    /** 进食（高 / 生存）：饥饿值低于阈值时找食物点吃。 */
    EAT(BehaviourLayer.HIGH, 8.0, 300),
    /** 逃命（高 / 关键）：附近有威胁时往反方向跑开。 */
    FLEE(BehaviourLayer.CRITICAL, 20.0, 60);

    private final BehaviourLayer layer;
    private final double baseWeight;
    private final int cooldownTicks;

    ResidentBehaviour(BehaviourLayer layer, double baseWeight, int cooldownTicks) {
        this.layer = layer;
        this.baseWeight = baseWeight;
        this.cooldownTicks = cooldownTicks;
    }

    /** 优先级层。 */
    public BehaviourLayer layer() {
        return this.layer;
    }

    /** 基础权重（同层内比大小用）。 */
    public double baseWeight() {
        return this.baseWeight;
    }

    /** 抽中后多少 tick 内不再进候选集。 */
    public int cooldownTicks() {
        return this.cooldownTicks;
    }
}
