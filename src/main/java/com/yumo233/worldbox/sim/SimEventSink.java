package com.yumo233.worldbox.sim;

import java.util.List;

/**
 * 模拟日结算事件回调的端口（ADR 0027 第 2 节）。
 *
 * <p>模拟核心每天结算后要执行带条件的待办，原先直接调用
 * {@code advisor.PendingOrders.tickDay(sim, AiActionService::executePending)}，并把产出的通知
 * 交回宿主派发。按 ADR，sim 不再直接 import {@code PendingOrders} / {@code AiActionService}，
 * 改为定义本端口，由 advisor 实现。</p>
 *
 * <p>不把 {@code SandboxSim} 当参数传进端口：模拟核心是 sim 内部实现类，让它出现在端口签名上，
 * 等于让外部实现反过来依赖 sim 内部，方向反了。实现方的适配器本就持有 sim 引用。</p>
 *
 * <p>返回 sim 自己的 {@link SimNotice}，不引用 advisor 的通知类型。</p>
 */
public interface SimEventSink {

    /**
     * 每个模拟日结算后回调一次，执行到点的带条件待办。
     *
     * @return 本批待办产生的通知，交回宿主派发
     */
    List<SimNotice> onDayTick();
}
