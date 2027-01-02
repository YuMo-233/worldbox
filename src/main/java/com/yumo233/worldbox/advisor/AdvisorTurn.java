package com.yumo233.worldbox.advisor;

import com.yumo233.worldbox.sim.WoodlandSite;

/** 一个请求可以多次查证，执行结果返回同一工具循环。只把真实工具参数交给计划卡。 */
final class AdvisorTurn {
    enum Mode { ASK, PLAN, ACT }
    final PlanBinding.Scope scope;
    final Mode mode;
    volatile WoodlandSite woodland;
    volatile boolean colonyBlocked;
    volatile int sourceCity;
    private volatile boolean submitted;
    private volatile boolean surveyOnly;

    void remember(WoodlandSite site, boolean dispatch) {
        woodland = site;
        surveyOnly = !dispatch && !submitted && mode != Mode.PLAN;
    }

    AdvisorTurn(PlanBinding.Scope scope, String words) {
        this.scope = scope;
        var intent = PlayerGoals.parse(words);
        Mode requested = mode(words);
        this.mode = switch (intent) {
            case null -> requested;
            case ADVICE, HELP, CLARIFY, MINE_REPORT, HUNT_REPORT, DIPLOMACY_REPORT ->
                    requested == Mode.PLAN ? Mode.PLAN : Mode.ASK;
            default -> requested == Mode.PLAN ? Mode.PLAN : Mode.ACT;
        };
    }

    static Mode mode(String words) {
        if (words == null || words.isBlank()) return Mode.ASK;
        String text = words.strip();
        if (text.startsWith("/plan") || text.contains("计划模式") || text.contains("先做计划")
                || text.contains("先给我方案") || text.contains("先拟计划") || text.contains("先规划") || text.contains("先出计划") || text.contains("先给我计划")
                || text.contains("只做计划") || text.contains("先出方案")) return Mode.PLAN;
        // 单独要求照实反馈不改变前面的命令。保留所有疑问、否定和条件。
        text = text.replaceFirst("[，,。](?:按|根据)(?:实际|真实)?回执(?:告诉我|汇报|回复我)[。！!]*$", "");
        if (RealmDirective.isConsultation(text) || text.contains("先看看") || text.contains("只查")
                || text.contains("先别执行") || text.contains("不要执行")) return Mode.ASK;
        return Mode.ACT;
    }

    private static final java.util.regex.Pattern CLAIM = java.util.regex.Pattern.compile(
            "(?:已(?:经)?|刚刚|现已|成功)(?:为您|替您|帮您|将|把|正式|成功|向|给|完成|立即|按令|按您的要求|按要求|照办|我方|为你|经)*.{0,16}(?:安排|派人|送信|递信|发信|发出邀请|下达|下令|派出|派遣|发兵|调派|调动|改为|改成|调整为|切换|设置|设为|更改|修改|执行|宣战|发出命令|提交命令|办妥)|(?:命令|指令|城策)(?:已|已经)(?:执行|下达|生效|变更)");

    static String verifyUnconfirmed(String reply) {
        String plain = reply.replace("*", "").replace(" ", "");
        return CLAIM.matcher(plain).find() ? "本轮没有取得下令回执，不能确认已执行。请先核对现状。" : reply;
    }

    static boolean accept(String words) {
        return words != null && words.strip().matches("(?:确认|确定|同意|执行|执行计划|确认执行|确定执行|直接开干|开干|就这么干|开始执行|那就这么做|那就这样做|就这么做|就这样办|按你说的办|按你说的做|照办|按计划执行|(?:我同意[，,]?)?就按刚才(?:拟|说|商量)的办)[吧！!。\\s]*");
    }

    static String timingProblem(String words, PlanConfirm.Stashed action, long currentDay) {
        int day, troops;
        if (action instanceof PlanConfirm.SetCityPolicy p) {
            day = p.whenDay();
            troops = p.whenTroops();
        } else if (action instanceof PlanConfirm.OrderArmy a) {
            day = a.whenDay();
            troops = a.whenTroops();
        } else return null;
        try {
            var timing = RealmDirective.timing(words, currentDay);
            if (timing.day() != day) return "执行日期与原话不符，未下令。";
            if (timing.troops() != troops) return "等待兵数与原话不符，未下令。";
            return null;
        } catch (IllegalArgumentException e) {
            return e.getMessage();
        }
    }

    /** 供军令核对使用，先用 timingProblem 验证原话和条件，再核对余下的动作和目标。 */
    static String withoutTiming(String words, long currentDay) {
        return RealmDirective.timing(words, currentDay).orderWords();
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
