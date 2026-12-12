package com.yumo233.worldbox.sim.behaviour;

import java.util.List;

/**
 * 沿路径点序列按固定速度推进的跟随器（ADR 0025 决定第 2、3 条）。
 *
 * <p>模拟层负责「每 tick 在哪、朝哪」，实体层只把结果画出来（{@code applySimTransform}）。
 * 本类是这条链路上的「每 tick 位置」产出点：给它一串路径点和每 tick 能走的距离，它按拍吐位置。</p>
 *
 * <p><b>无随机、无世界状态</b>：纯几何推进，同路径同速度必得同一串位置，重放逐字相同。</p>
 *
 * <p><b>不寻路</b>：路径由 {@link SimPathGrid} 算好后传进来；IDLE 微动传两点直线（起点→终点），
 * 也算「走直线、不建搜索结构」。</p>
 */
public final class SimPathFollower {

    private final List<SimPathGrid.Point> path;
    /** 每 tick 最多走多远（格）。 */
    private final double step;

    /** 段起点下标；当前位于 {@code path[index-1]} 与 {@code path[index]} 之间。 */
    private int index;
    private double x;
    private double z;

    /**
     * @param path           路径点序列（含起点与终点），至少两个点才有推进意义
     * @param blocksPerTick  每 tick 走的距离（格）
     */
    public SimPathFollower(List<SimPathGrid.Point> path, double blocksPerTick) {
        this.path = List.copyOf(path);
        this.step = Math.max(0.0d, blocksPerTick);
        if (this.path.isEmpty()) {
            this.index = 0;
        } else {
            this.x = this.path.get(0).x();
            this.z = this.path.get(0).z();
            this.index = 1;
        }
    }

    /** 走一拍。返回是否还有剩余路程（false = 已到终点）。 */
    public boolean tick() {
        double budget = this.step;
        while (budget > 1e-9d && this.index < this.path.size()) {
            SimPathGrid.Point target = this.path.get(this.index);
            double dx = target.x() - this.x;
            double dz = target.z() - this.z;
            double dist = Math.sqrt(dx * dx + dz * dz);
            if (dist <= budget) {
                this.x = target.x();
                this.z = target.z();
                budget -= dist;
                this.index++;
            } else {
                this.x += dx / dist * budget;
                this.z += dz / dist * budget;
                budget = 0.0d;
            }
        }
        return !done();
    }

    /** 是否已走到终点。 */
    public boolean done() {
        return this.path.isEmpty() || this.index >= this.path.size();
    }

    /** 本拍位置 x。 */
    public double x() {
        return this.x;
    }

    /** 本拍位置 z。 */
    public double z() {
        return this.z;
    }

    /** 走过的距离（诊断用）。 */
    public double travelled() {
        double total = 0.0d;
        for (int i = 1; i < Math.min(this.index, this.path.size()); i++) {
            SimPathGrid.Point a = this.path.get(i - 1);
            SimPathGrid.Point b = this.path.get(i);
            total += Math.hypot(b.x() - a.x(), b.z() - a.z());
        }
        if (this.index > 0 && this.index <= this.path.size()) {
            int last = Math.min(this.index, this.path.size()) - 1;
            SimPathGrid.Point a = this.path.get(last);
            total += Math.hypot(this.x - a.x(), this.z - a.z());
        }
        return total;
    }

    /** 两点直线路径（IDLE 微动用：不寻路，走直线，碰墙滑）。 */
    public static List<SimPathGrid.Point> straightLine(double fromX, double fromZ,
                                                       double toX, double toZ) {
        return List.of(new SimPathGrid.Point(fromX, fromZ), new SimPathGrid.Point(toX, toZ));
    }
}
