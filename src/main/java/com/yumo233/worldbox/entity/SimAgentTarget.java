package com.yumo233.worldbox.entity;

import java.util.List;

import com.yumo233.worldbox.sim.SimControl;

/**
 * 共用基类要暴露给行为层的目标 setter（ADR 0023 分工边界 / ADR 0025 决定第 1、2 条）。
 *
 * <p><b>行为层只写这里</b>：写到「这个人这一拍想去哪、朝哪、沿哪串点走」。位置推进、朝向插值、
 * 走路动画一律归共用基类的 {@code applySimTransform(tx, tz, targetYaw, partialTick)}，
 * 行为层不碰、也不调 {@code getNavigation()}（ADR 0025 决定第 4 条：全仓库调用数为 0）。</p>
 *
 * <p>基类尚未合入时，{@link AbstractResident} 用同签名的过渡实现先顶上；基类落地后删掉它、
 * 改为继承，行为层不用改。</p>
 */
public interface SimAgentTarget {

    /**
     * 设置本拍要走到的目标点与路径点序列。
     *
     * @param x    目的地 x
     * @param z    目的地 z
     * @param path 模拟层网格 A* 算出的路径点序列（含起点与终点），空 = 无解
     * @param speed 行走速度系数（1.0 = 常速）
     */
    void setSimDestination(double x, double z, List<SimControl.Point> path, double speed);

    /**
     * 设置想要的朝向（度）。
     *
     * @param yaw 目标 yaw；基类负责插值过去
     */
    void setSimFacing(float yaw);

    /** 当前是否还有没走完的模拟层目标（行为层的「有不可取消任务」门控读这个，不读原版导航）。 */
    boolean hasSimTask();

    /** 清掉本拍目标（行为放弃 / 被打断）。 */
    void clearSimDestination();
}
