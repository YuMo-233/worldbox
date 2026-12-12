package com.yumo233.worldbox.sim.behaviour;

import java.util.EnumMap;
import java.util.Map;

/**
 * 每条行为各自的冷却（ADR 0023 决定第 1 节「冷却」一行）。纯 Java，按 tick 计数。
 *
 * <p>一个行为抽中后进入冷却，冷却期内<b>不进入候选集</b>（由 {@link #isReady} 过滤），所以长冷却行为
 * （如回家）不会每 4 tick 都算一次路径——冷却本身就是节流。</p>
 */
public final class BehaviourCooldowns {

    /** 每个行为「冷却到哪一 tick 才解冻」；缺省 0 = 从没抽过、随时可抽。 */
    private final Map<ResidentBehaviour, Long> readyAt = new EnumMap<>(ResidentBehaviour.class);

    /** 这个行为现在能不能抽（不在冷却中）。 */
    public boolean isReady(ResidentBehaviour behaviour, long nowTick) {
        Long at = this.readyAt.get(behaviour);
        return at == null || nowTick >= at;
    }

    /** 抽中一条行为后调用：按它的 {@link ResidentBehaviour#cooldownTicks()} 设冷却。 */
    public void markUsed(ResidentBehaviour behaviour, long nowTick) {
        this.readyAt.put(behaviour, nowTick + behaviour.cooldownTicks());
    }

    /** 手动设冷却（测试用）。 */
    public void setReadyAt(ResidentBehaviour behaviour, long tick) {
        this.readyAt.put(behaviour, tick);
    }

    /** 清空所有冷却（测试 / 重置用）。 */
    public void clear() {
        this.readyAt.clear();
    }
}
