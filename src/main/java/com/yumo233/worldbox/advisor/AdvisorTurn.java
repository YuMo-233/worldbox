package com.yumo233.worldbox.advisor;

import com.yumo233.worldbox.sim.WoodlandSite;

/** 一个请求可以多次查证，执行结果返回同一工具循环。只把真实工具参数交给计划卡。 */
final class AdvisorTurn {
    enum Mode { ASK, PLAN, ACT }
    final PlanBinding.Scope scope;
    final Mode mode;
    volatile WoodlandSite woodland;
    private volatile boolean submitted;
    private volatile boolean surveyOnly;

    void remember(WoodlandSite site, boolean dispatch) {
        woodland = site;
        surveyOnly = !dispatch && !submitted && mode != Mode.PLAN;
    }

    AdvisorTurn(PlanBinding.Scope scope, String words) {
        this.scope = scope;
        this.mode = mode(words);
    }

    static Mode mode(String words) {
        if (words == null || words.isBlank()) return Mode.ASK;
        String text = words.strip();
        if (text.startsWith("/plan") || text.contains("计划模式") || text.contains("先做计划")
                || text.contains("先给我方案") || text.contains("先拟计划") || text.contains("先规划") || text.contains("先出计划") || text.contains("先给我计划")
                || text.contains("只做计划") || text.contains("先出方案")) return Mode.PLAN;
        if (RealmDirective.isConsultation(text) || text.contains("先看看") || text.contains("只查")
                || text.contains("先别执行") || text.contains("不要执行")) return Mode.ASK;
        return Mode.ACT;
    }

    static boolean accept(String words) {
        return words != null && words.strip().matches("(?:确认|确定|同意|执行|执行计划|确认执行|确定执行|直接开干|开干|就这么干|开始执行|那就这么做|那就这样做|就这么做|就这样办|按你说的办|按你说的做|照办|按计划执行)[吧！!。\\s]*");
    }

    boolean direct(PlanConfirm.Stashed action) {
        if (mode != Mode.ACT) return false;
        if (action instanceof PlanConfirm.SetCityPolicy p) {
            return p.cityIds().size() == 1 && p.whenDay() == 0 && p.whenTroops() == 0;
        }
        if (!(action instanceof PlanConfirm.Orders o) || o.orders().size() != 1) return false;
        var spec = o.orders().getFirst();
        return spec.args().size() == 2 && (AiActionService.KIND_SETTLE.equals(spec.kind())
                || AiActionService.KIND_SET_CITY_POLICY.equals(spec.kind()));
    }

    boolean claimSurvey(PlanBinding.Scope current) {
        if (!surveyOnly || woodland == null || submitted || !scope.equals(current) || !current.canIssueOrders()) return false;
        submitted = true;
        return true;
    }

    boolean submitted() { return submitted; }

    boolean claim(PlanBinding.Scope current) {
        if (submitted || mode == Mode.ASK || !scope.equals(current) || !current.canIssueOrders()) return false;
        submitted = true;
        return true;
    }
}
