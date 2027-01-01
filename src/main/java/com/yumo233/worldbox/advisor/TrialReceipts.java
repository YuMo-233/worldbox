package com.yumo233.worldbox.advisor;

import java.util.ArrayList;
import java.util.List;

import com.yumo233.worldbox.advisor.AdvisorDispatch.Identity;
import com.yumo233.worldbox.advisor.AdvisorDispatch.Receipt;
import com.yumo233.worldbox.sim.CityPolicy;

/** 客户端线程的只读凭据。用卡片实例跟踪同一笔操作，绝不从聊天文本还原执行状态。 */
final class TrialReceipts {
    enum State {
        PENDING("等玩家确认，尚未下令"), WITHDRAWN("已撤回，未执行"),
        WAITING("等待服务器回执，结果未定"), ACCEPTED("命令已受理，不代表任务已完成"),
        APPLIED("即时城策已生效"), FAILED("未执行"),
        PARTIAL("仅部分受理，按明细区分"), UNKNOWN("没有可靠回执，结果未知");

        final String text;
        State(String text) { this.text = text; }
    }

    record Applied(String city, CityPolicy policy, Integer troops) {
        String sentence() {
            return city + "已改成" + policy.displayName() + (troops == null ? "。" : "，改完时有 " + troops + " 名驻军。");
        }
    }

    record View(String label, State state, String detail, Applied applied, String gameMessage) {
        View(String label, State state, String detail) { this(label, state, detail, null); }
        View(String label, State state, String detail, Applied applied) { this(label, state, detail, applied, null); }

        boolean isWork() { return gameMessage != null; }

        String describe() {
            return label + "。进度为“" + state.text + "”。" + (detail.isBlank() ? "" : "凭据“" + detail + "”。");
        }
    }

    private record Entry(Object key, PlanConfirm.SetCityPolicy immediate, String city, View view, String explanation) {}
    private static final int LIMIT = 5;
    private final List<Entry> orders = new ArrayList<>();
    private Identity scope;

    void sync(Identity now) {
        if (now == null || scope == null || !now.accepts(scope)) orders.clear();
        scope = now;
    }

    View offer(Object plan, String label, PlanConfirm.Stashed action) {
        return offer(plan, label, action, "");
    }

    View offer(Object plan, String label, PlanConfirm.Stashed action, String city) {
        var immediate = action instanceof PlanConfirm.SetCityPolicy p && p.whenDay() == 0 && p.whenTroops() == 0 ? p : null;
        return add(plan, immediate, city, new View(brief(label), State.PENDING, ""));
    }

    void sent(Object key, String label) { add(key, null, "", new View(brief(label), State.WAITING, "")); }

    void sentWork(Object key, String label) {
        add(key, null, "", new View(brief(label), State.WAITING, "", null, ""));
    }

    /** 仅接派工结果。查询工单进度单独读取实况，游戏原文与对话摘要分别留存。 */
    View completeWork(Object key, Receipt receipt) {
        State state = receipt == null ? State.UNKNOWN : switch (receipt.result()) {
            case ADVANCE -> State.ACCEPTED;
            case BLOCKED -> State.FAILED;
            case UNKNOWN, CONFIRMATION -> State.UNKNOWN;
        };
        String message = receipt == null || receipt.message() == null ? "" : receipt.message();
        return update(key, state, message, null, message);
    }

    private View add(Object key, PlanConfirm.SetCityPolicy immediate, String city, View view) {
        if (scope == null || !scope.scope().canIssueOrders() || key == null
                || orders.stream().anyMatch(e -> e.key() == key)) return null;
        orders.addFirst(new Entry(key, immediate, city, view, ""));
        if (orders.size() > LIMIT) orders.removeLast();
        return view;
    }

    /** 迟到回执只更新原来那一笔，不能抢走新命令的“刚才”。终态不能被重复确认或撤回重写。 */
    View update(Object key, State state, String detail) {
        return update(key, state, detail, null);
    }

    View update(Object key, State state, String detail, PolicyReceipt receipt) {
        return update(key, state, detail, receipt, null);
    }

    private View update(Object key, State state, String detail, PolicyReceipt receipt, String gameMessage) {
        for (int i = 0; i < orders.size(); i++) {
            var entry = orders.get(i);
            if (entry.key() != key || entry.view().isWork() != (gameMessage != null)) continue;
            State old = entry.view().state();
            boolean valid = switch (old) {
                case PENDING -> state == State.WAITING || state == State.WITHDRAWN || state == State.FAILED;
                case WAITING -> state == State.ACCEPTED || state == State.UNKNOWN || state == State.FAILED
                        || state == State.PARTIAL || state == State.WITHDRAWN;
                default -> false;
            };
            if (!valid) return null;
            Applied applied = null;
            var policy = entry.immediate();
            if (state == State.ACCEPTED && policy != null) {
                state = State.APPLIED;
                if (TrialConsent.immediate(policy) && !entry.city().isBlank()) {
                    if (receipt != null && (receipt.cityId() != policy.cityIds().getFirst() || receipt.policy() != policy.policy())) {
                        state = State.UNKNOWN;
                        detail = "回执与目标不符，请核对当前城况。";
                    } else {
                        applied = new Applied(entry.city(), policy.policy(), receipt == null ? null : receipt.troops());
                        // 回执编号和城号不能充当驻军数。只把此单核实过的内容交给军师。
                        detail = applied.sentence();
                    }
                }
            }
            var view = new View(entry.view().label(), state, brief(detail), applied, gameMessage);
            orders.set(i, new Entry(key, policy, entry.city(), view, ""));
            return view;
        }
        return null;
    }

    /** 已审核的千问原话只与这次状态对象绑定。换状态、同名重下或换局均不可沿用。 */
    void remember(View view, String text) {
        for (int i = 0; i < orders.size(); i++) {
            var entry = orders.get(i);
            if (entry.view() != view) continue;
            orders.set(i, new Entry(entry.key(), entry.immediate(), entry.city(), view, text));
            return;
        }
    }

    String explanation(View view) {
        return orders.stream().filter(e -> e.view() == view).map(Entry::explanation).findFirst().orElse("");
    }

    List<View> recent() { return orders.stream().map(Entry::view).toList(); }

    private static String brief(String text) {
        return TrialDialogue.limit(text.replaceAll("[\\p{Cntrl}]+", " ").strip(), 180);
    }
}
