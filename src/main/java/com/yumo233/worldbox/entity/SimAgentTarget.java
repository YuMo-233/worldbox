package com.yumo233.worldbox.entity;

import java.util.List;

import com.yumo233.worldbox.sim.SimControl;

/** 行为层给出目标与速度，近景实体使用 Minecraft 导航。 */
public interface SimAgentTarget {

    /** path 只为兼容旧调用方保留，近景寻路使用实际方块。 */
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
