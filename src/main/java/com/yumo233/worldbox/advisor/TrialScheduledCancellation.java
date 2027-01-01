package com.yumo233.worldbox.advisor;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** 客户端线程按对局范围合并正在等待回执的定时撤回。 */
final class TrialScheduledCancellation {
    private static final String PENDING = "上一条定时命令正在撤回，请等回执。";
    private static final String UNKNOWN = "撤回结果未知，请先核对待办。";
    private final TrialTickets.Exchange exchange;
    private final Supplier<PlanBinding.Scope> currentScope;
    private final Consumer<String> showReceipt;
    private final Set<PlanBinding.Scope> pending = new HashSet<>();

    TrialScheduledCancellation(TrialTickets.Exchange exchange, Supplier<PlanBinding.Scope> currentScope,
                               Consumer<String> showReceipt) {
        this.exchange = exchange;
        this.currentScope = currentScope;
        this.showReceipt = showReceipt;
    }

    String request(PlanBinding.Scope scope) {
        if (!scope.canIssueOrders()) return "还没有能下令的王国。";
        if (!scope.equals(currentScope.get())) return "当前对局或王国已变化，未撤回。";
        if (!pending.add(scope)) return PENDING;
        try {
            exchange.send(scope, AiActionService.CANCEL_SCHEDULED, List.of(Integer.toString(scope.round()),
                    Integer.toString(scope.polityId()))).whenComplete((reply, failure) -> {
                pending.remove(scope);
                if (scope.equals(currentScope.get())) {
                    // 实况回执走游戏聊天，避免插入千问对话或打断短答的相邻性。
                    showReceipt.accept("【实况】" + (failure == null && reply != null ? reply.message() : UNKNOWN));
                }
            });
        } catch (RuntimeException failed) {
            pending.remove(scope);
            return UNKNOWN;
        }
        return "已提交定时撤回请求，回执会显示在游戏聊天。";
    }
}
