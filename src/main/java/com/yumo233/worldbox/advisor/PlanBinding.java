package com.yumo233.worldbox.advisor;

import java.util.function.BooleanSupplier;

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
        } else if (!prepared) {
            result = new Draft(Preparation.UNAVAILABLE, null);
        } else {
            bind(plan, scope, draft, completed);
            result = new Draft(Preparation.READY, draft);
        }
        closeDraft();
        return result;
    }

    boolean bind(ApiPlan plan, Scope scope, PlanConfirm.Stashed action) {
        return bind(plan, scope, action, () -> true);
    }

    private boolean bind(ApiPlan plan, Scope scope, PlanConfirm.Stashed action, BooleanSupplier completed) {
        if (plan == null || !scope.canIssueOrders() || action == null) {
            return false;
        }
        bound = new Bound(plan, scope, action, completed);
        return true;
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
