package com.yumo233.worldbox.advisor;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.server.MinecraftServer;

import com.yumo233.worldbox.sim.SimEventSink;
import com.yumo233.worldbox.sim.SimHost;
import com.yumo233.worldbox.sim.SimNotice;
import com.yumo233.worldbox.sim.SimControl;

/**
 * {@link SimEventSink} 的 advisor 侧实现（ADR 0027 第 2 节 advisor 行）。
 *
 * <p>sim 每个模拟日结算后回调本类，由这里去跑 {@link PendingOrders#tickDay}，把到点的带条件
 * 待办交给 {@link AiActionService} 执行，再把产出的通知翻成 sim 自己的 {@link SimNotice} 交回去。</p>
 *
 * <p>待办队列仍是 advisor 的静态表 {@link PendingOrders}：换局 / 卸载 / 重开那三处 sim 手里
 * 只有服务器、没有当前模拟核心，所以本类按服务器取（{@link SimHost#peek}），不把模拟核心
 * 塞进构造。</p>
 */
public final class AdvisorEventSink implements SimEventSink {

    private final MinecraftServer server;

    public AdvisorEventSink(MinecraftServer server) {
        this.server = server;
    }

    @Override
    public List<SimNotice> onDayTick() {
        SimControl sim = SimHost.peek(this.server);
        if (sim == null) {
            return List.of();
        }
        List<SimNotice> notices = new ArrayList<>();
        for (PendingOrders.Notice notice : PendingOrders.tickDay(sim, AiActionService::executePending)) {
            notices.add(new SimNotice(notice.playerId(), notice.message()));
        }
        for (Plans.Notice notice : Plans.tickDay(sim, AiActionService::executePlanStep)) {
            notices.add(new SimNotice(notice.playerId(), notice.message()));
        }
        return notices;
    }

    @Override
    public byte[] saveOrders(SimControl sim) {
        return AdvisorSave.encode(sim);
    }

    @Override
    public void restoreOrders(SimControl sim, byte[] data) {
        AdvisorSave.restore(sim, data);
    }

    @Override
    public void reset() {
        PendingOrders.clear();
        Plans.clear();
    }
}
