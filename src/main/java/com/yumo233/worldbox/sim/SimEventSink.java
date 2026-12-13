package com.yumo233.worldbox.sim;

import com.yumo233.worldbox.advisor.PendingOrders;
import java.util.List;

/**
 * 模拟事件回调的端口（ADR 0027 第 2 节）。
 *
 * <p>模拟核心每天结算后要执行带条件的待办，现在直接调用
 * {@code advisor.PendingOrders.tickDay(sim, AiActionService::executePending)}，并把产出的通知
 * 交回宿主派发。按 ADR，sim 不再直接 import {@code PendingOrders} / {@code AiActionService}，
 * 改为定义本端口，由 advisor 实现。</p>
 *
 * <p>ADR 要求本端口最后落地，先只固定 {@code onDayTick} 这一个已知调用点。</p>
 */
public interface SimEventSink {

    /**
     * 每个模拟日结算后回调一次，执行到点的带条件待办。
     *
     * @param sim 当前模拟核心
     * @return 本批待办产生的通知，交回宿主派发
     */
    List<PendingOrders.Notice> onDayTick(SandboxSim sim);
}
