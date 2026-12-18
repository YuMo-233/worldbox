package com.yumo233.worldbox.sim.internal.behaviour;

import java.util.List;

/**
 * 一条行为的「意图」——只描述「这个人这一拍想去哪」，不含任何实体操作（ADR 0023 分工）。
 *
 * <p>行为层（{@link ResidentBehaviourSelector} 的调用方）产出 {@code BehaviourPlan}，
 * 交给实体侧的 {@code ResidentBehaviourGoal} 转成基类目标 setter；位置推进、朝向、走路动画
 * 全归共用基类，本类不碰。</p>
 *
 * @param behaviour  这条意图源出哪条行为（诊断用）
 * @param x          目的地 x（世界坐标）
 * @param z          目的地 z（世界坐标）
 * @param path       模拟层网格 A* 算出的路径点序列，含起点与终点；空 = 无解，按放弃处理
 * @param facingYaw  想要朝向（度）；{@code null} = 不指定，由基类按移动方向决定
 */
public record BehaviourPlan(ResidentBehaviour behaviour, double x, double z,
                            List<SimPathGrid.Point> path, Float facingYaw) {

    public BehaviourPlan {
        path = List.copyOf(path);
    }

    /** 无解计划：别的地方不用，调用方据此放弃本拍、等下一个决策窗口。 */
    public static BehaviourPlan unroutable(ResidentBehaviour behaviour, double x, double z) {
        return new BehaviourPlan(behaviour, x, z, List.of(), null);
    }

    /** 有没有算出一条可走的路径。 */
    public boolean routable() {
        return !this.path.isEmpty();
    }
}
