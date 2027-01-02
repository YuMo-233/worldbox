package com.yumo233.worldbox.advisor;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Supplier;

import com.yumo233.worldbox.net.AiActionResultPayload;
import com.yumo233.yumoai.api.ApiPlan;

/** 客户端线程持有的确认单。发起准备和点击确认是两个分开的事件。 */
final class TrialTickets {
    interface Exchange {
        CompletableFuture<AiActionResultPayload> send(PlanBinding.Scope scope, String kind, List<String> args);
    }

    private static final String WITHDRAWN = "已撤回准备，未下令。";
    private static final String NO_TICKET = "未收到待办确认，未下令。";
    static final String MODEL_CHANGED = "生成计划的试玩模型已变化或不可用，未下令。请重新下令，或从地图使用玩家工具。";
    private static final String SCOPE_CHANGED = "计划所属对局或会话已变化，未下令。";

    private final Exchange exchange;
    private final Supplier<Object> currentModel;
    private Pending current;

    record Invalidation(ApiPlan card, String problem) {}

    private static final class Pending {
        final ApiPlan card;
        final PlanBinding.Scope scope;
        final Object modelTicket;
        final List<PlanConfirm.Command> commands;
        final List<String> tokens = new ArrayList<>();
        Consumer<String> ready;

        Pending(ApiPlan card, PlanBinding.Scope scope, List<PlanConfirm.Command> commands, Object modelTicket,
                Consumer<String> ready) {
            this.card = card;
            this.scope = scope;
            this.modelTicket = modelTicket;
            this.commands = commands.stream().map(command -> new PlanConfirm.Command(
                    command.kind(), List.copyOf(command.args()), command.label())).toList();
            this.ready = ready;
        }

        void finish(String problem) {
            var callback = ready;
            ready = null;
            if (callback != null) callback.accept(problem);
        }
    }

    TrialTickets(Exchange exchange, Supplier<Object> currentModel) {
        this.exchange = exchange;
        this.currentModel = currentModel;
    }

    boolean modelValid(Object modelTicket) {
        return modelTicket == null || modelTicket == currentModel.get();
    }

    Invalidation invalidateObsolete(PlanBinding.Scope scope) {
        var pending = current;
        if (pending == null) return null;
        String problem = !pending.scope.equals(scope) ? SCOPE_CHANGED
                : modelValid(pending.modelTicket) ? "" : MODEL_CHANGED;
        if (problem.isEmpty()) return null;
        fail(pending, problem);
        return new Invalidation(pending.card, problem);
    }

    void cancel() {
        var pending = current;
        current = null;
        retire(pending, WITHDRAWN);
    }

    private void retire(Pending pending, String problem) {
        if (pending == null) return;
        for (String token : pending.tokens) {
            if (!token.isEmpty()) discard(pending, token);
        }
        pending.finish(problem);
    }

    private void discard(Pending pending, String token) {
        try {
            exchange.send(pending.scope, AiActionService.CANCEL_ORDER, List.of(token));
        } catch (RuntimeException ignored) {
            // A lost connection can prevent cleanup. The server expires unused tickets.
        }
    }

    static List<String> envelope(PlanBinding.Scope scope, PlanConfirm.Command command) {
        var args = new ArrayList<>(List.of(Integer.toString(scope.round()), Integer.toString(scope.polityId()), command.kind()));
        args.addAll(command.args());
        if (!AiActionService.KIND_DEVELOP_REALM.equals(command.kind())
                && args.size() > 3 && args.getLast().equals(AiActionService.CONFIRMED)) args.removeLast();
        return List.copyOf(args);
    }

    void prepare(ApiPlan plan, PlanBinding.Scope scope, List<PlanConfirm.Command> commands, Object modelTicket,
                 Consumer<String> ready) {
        if (!modelValid(modelTicket)) {
            ready.accept(MODEL_CHANGED);
            return;
        }
        var pending = new Pending(plan, scope, commands, modelTicket, ready);
        var previous = current;
        current = pending;
        retire(previous, WITHDRAWN);
        if (pending != current) return;
        var orders = new HashSet<List<String>>();
        for (var command : pending.commands) {
            switch (command.kind()) {
                case AiActionService.PREPARE_ORDER, AiActionService.CONFIRM_ORDER,
                        AiActionService.CANCEL_ORDER, AiActionService.DIRECT_ORDER -> {
                    fail(pending, "计划不能直接使用确认单操作，未下令。");
                    return;
                }
                default -> {
                    if (AiActionService.requiresTicket(command.kind()) && !orders.add(envelope(scope, command))) {
                        fail(pending, "计划中有重复的待确认命令，未下令。");
                        return;
                    }
                }
            }
        }
        next(pending);
    }

    private void fail(Pending pending, String problem) {
        if (pending != current) return;
        current = null;
        retire(pending, problem);
    }

    private void next(Pending pending) {
        if (pending != current) return;
        if (!modelValid(pending.modelTicket)) {
            fail(pending, MODEL_CHANGED);
            return;
        }
        while (pending == current && pending.tokens.size() < pending.commands.size()) {
            var command = pending.commands.get(pending.tokens.size());
            if (AiActionService.requiresTicket(command.kind())) {
                CompletableFuture<AiActionResultPayload> response;
                try {
                    response = exchange.send(pending.scope, AiActionService.PREPARE_ORDER, envelope(pending.scope, command));
                } catch (RuntimeException failure) {
                    fail(pending, NO_TICKET);
                    return;
                }
                response.whenComplete((result, failure) -> receive(pending, result, failure));
                return;
            }
            pending.tokens.add("");
        }
        if (pending == current) pending.finish("");
    }

    private void receive(Pending pending, AiActionResultPayload result, Throwable failure) {
        if (failure != null || result == null || result.message().isBlank()) {
            fail(pending, NO_TICKET);
        } else if (!result.ok()) {
            fail(pending, result.message());
        } else if (pending != current) {
            discard(pending, result.message());
        } else if (pending.tokens.contains(result.message())) {
            fail(pending, "服务端返回了重复的确认单，未下令。");
        } else {
            pending.tokens.add(result.message());
            next(pending);
        }
    }

    boolean holds(ApiPlan plan) { return current != null && current.card == plan; }

    Object modelTicket(ApiPlan plan) { return holds(plan) ? current.modelTicket : null; }

    List<PlanConfirm.Command> consume(ApiPlan plan, PlanBinding.Scope scope, List<PlanConfirm.Command> commands) {
        var pending = current;
        if (!holds(plan)) return List.of();
        if (invalidateObsolete(scope) != null) return List.of();
        if (!pending.commands.equals(commands)
                || commands.size() != pending.tokens.size()) {
            cancel();
            return List.of();
        }
        current = null;
        var result = new ArrayList<PlanConfirm.Command>();
        for (int i = 0; i < commands.size(); i++) {
            var command = pending.commands.get(i);
            var ticket = pending.tokens.get(i);
            result.add(ticket.isEmpty() ? command : new PlanConfirm.Command(AiActionService.CONFIRM_ORDER,
                    List.of(ticket), command.label()));
        }
        return List.copyOf(result);
    }
}
