package com.yumo233.worldbox.advisor;

import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Function;

import com.yumo233.yumoai.api.ApiPlan;

/** 客户端线程持有的一张可确认卡，以及当前聊天轮准备的动作。 */
final class PlanBinding {
    record Scope(long generation, Object connection, int polityId, int round) {
        boolean canIssueOrders() {
            return connection != null && polityId > 0;
        }
    }

    enum Preparation { READY, AMBIGUOUS, UNAVAILABLE }

    record Draft(Preparation state, PlanConfirm.Stashed action) {}

    private record Bound(ApiPlan plan, Scope scope, PlanConfirm.Stashed action, BooleanSupplier completed) {}

    private Scope preparing;
    private PlanConfirm.Stashed draft;
    private boolean ambiguous;
    private boolean prepared;
    private Bound bound;

    void beginTurn(Scope scope, boolean isolated) {
        closeDraft();
        if (bound != null && (!bound.scope().equals(scope) || !bound.completed().getAsBoolean())) {
            bound = null;
        }
        if (isolated && scope.canIssueOrders()) {
            preparing = scope;
        }
    }

    Preparation prepare(Scope scope, PlanConfirm.Stashed action) {
        if (!scope.equals(preparing)) {
            return Preparation.UNAVAILABLE;
        }
        if (draft != null || ambiguous) {
            draft = null;
            ambiguous = true;
            return Preparation.AMBIGUOUS;
        }
        draft = action;
        return Preparation.READY;
    }

    void notePrepared(Scope scope) {
        if (scope.equals(preparing) && draft != null) {
            prepared = true;
        }
    }

    Draft bindDraft(ApiPlan plan, Scope scope, BooleanSupplier completed) {
        bound = null;
        Draft result;
        if (!scope.equals(preparing)) {
            result = new Draft(Preparation.UNAVAILABLE, null);
        } else if (ambiguous) {
            result = new Draft(Preparation.AMBIGUOUS, null);
        } else if (prepared && bind(plan, scope, draft, completed)) {
            result = new Draft(Preparation.READY, draft);
        } else {
            result = new Draft(Preparation.UNAVAILABLE, null);
        }
        closeDraft();
        if (plan != null && result.state() != Preparation.READY && plan.confirmationProblem().isEmpty()) {
            plan.blockConfirmation(result.state() == Preparation.AMBIGUOUS
                    ? "这轮准备了多条动作，请逐条下令。"
                    : "这轮没有准备可提交的动作。如需执行，请下一条明确的指令。");
        }
        return result;
    }

    boolean bind(ApiPlan plan, Scope scope, PlanConfirm.Stashed action) {
        return bind(plan, scope, action, () -> true);
    }

    private boolean bind(ApiPlan plan, Scope scope, PlanConfirm.Stashed action, BooleanSupplier completed) {
        if (plan == null || !scope.canIssueOrders() || action == null || !plan.confirmationProblem().isEmpty()) {
            return false;
        }
        bound = new Bound(plan, scope, action, completed);
        return true;
    }

    boolean pending(ApiPlan plan, Scope scope) {
        return bound != null && bound.plan() == plan && bound.scope().equals(scope)
                && bound.completed().getAsBoolean() && plan.confirmationProblem().isEmpty();
    }

    PlanConfirm.Stashed pendingAction(ApiPlan plan, Scope scope) {
        return pending(plan, scope) ? bound.action() : null;
    }

    PlanConfirm.Stashed take(ApiPlan plan, Scope scope) {
        if (bound == null) {
            return null;
        }
        if (!bound.scope().equals(scope)) {
            bound = null;
        } else if (bound.plan() == plan) {
            PlanConfirm.Stashed action = bound.completed().getAsBoolean() ? bound.action() : null;
            bound = null;
            return action;
        }
        return null;
    }

    List<PlanConfirm.Command> confirm(ApiPlan plan, Scope scope, Function<PlanConfirm.Stashed, String> validate) {
        if (!plan.confirmationProblem().isEmpty()) {
            return List.of();
        }
        PlanConfirm.Stashed action = take(plan, scope);
        String problem;
        if (!scope.canIssueOrders()) {
            problem = "你还没有自己的王国，未提交任何动作。";
        } else if (action == null) {
            problem = "这张计划已没有可提交的动作，请重新下令。";
        } else {
            problem = validate.apply(action);
        }
        if (problem != null) {
            plan.blockConfirmation(problem);
            return List.of();
        }
        return PlanConfirm.commands(action);
    }

    void closeDraft() {
        preparing = null;
        draft = null;
        ambiguous = false;
        prepared = false;
    }

    ReliefWatch.Route boundRelief() {
        return bound != null && bound.action() instanceof PlanConfirm.Relief r ? r.route() : null;
    }

    void clear() {
        closeDraft();
        bound = null;
    }
}
