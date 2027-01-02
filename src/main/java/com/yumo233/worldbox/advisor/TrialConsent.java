package com.yumo233.worldbox.advisor;

import java.text.Normalizer;
import java.util.List;

import com.yumo233.worldbox.advisor.AdvisorDispatch.Identity;
import com.yumo233.worldbox.advisor.AdvisorDispatch.Turn;
import com.yumo233.worldbox.advisor.PlanConfirm.*;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.net.SimSnapshot.CityInfo;
import com.yumo233.worldbox.order.ArmyOrderMode;
import com.yumo233.worldbox.order.EmperorCommand;

import com.yumo233.yumoai.api.ApiPlan;
import com.yumo233.yumoai.core.YumoAiHistory.Entry;

/** 仅本次提问之后的第一句话能点头。消息对象只用于核对相邻性，不从聊天文字重建授权。 */
final class TrialConsent {
    private record Question(ApiPlan card, SetCityPolicy action, Identity owner, CityInfo city,
                            int kind, int selected, CouncilSite site, Entry message) {}
    private Question question;

    static String normalized(String words) {
        return Normalizer.normalize(words.strip(), Normalizer.Form.NFKC).replaceFirst("[。.!]+$", "");
    }

    static boolean shortAnswer(String words) {
        return normalized(words).matches("好|可以|行");
    }

    static boolean immediate(Stashed action) {
        // 批令即使只含一条城策，也必须照卡片上的安排明确确认。
        return action instanceof SetCityPolicy p && p.policy() != null
                && p.cityIds().size() == 1 && p.cityIds().getFirst() > 0
                && p.whenDay() == 0 && p.whenTroops() == 0;
    }

    static boolean permits(Stashed action, String words, boolean adjacent) {
        if (action == null || needsWarButton(action)) return false;
        if (shortAnswer(words)) return adjacent && immediate(action);
        if (dangerous(action)) return normalized(words).equals("确认执行");
        return AdvisorDispatch.control(words) == AdvisorDispatch.Control.CONFIRM;
    }

    static boolean needsWarButton(Stashed action) {
        return switch (action) {
            case SendMail mail -> hostile(mail.kind());
            case ReplyMail reply -> "counter".equals(reply.option()) && hostile(reply.counterKind());
            case Orders orders -> orders.orders().stream().anyMatch(spec -> {
                var args = new EmperorCommand(spec.kind(), spec.args()).plainArgs();
                return switch (spec.kind()) {
                    case AiActionService.KIND_SEND_MAIL -> args.size() >= 2
                            && hostile(AdvisorMailKind.parse(args.get(1)));
                    case AiActionService.KIND_RESPOND_MAIL -> args.size() >= 3 && "counter".equals(args.get(1))
                            && hostile(AdvisorMailKind.parse(args.get(2)));
                    default -> false;
                };
            });
            default -> false;
        };
    }

    static boolean dangerous(Stashed action) {
        return switch (action) {
            case SendMail mail -> hostile(mail.kind());
            case ReplyMail reply -> hostile(reply.counterKind());
            case OrderArmy army -> army.mode() == ArmyOrderMode.ATTACK;
            case Relief relief -> dangerous(relief.army());
            case Orders orders -> orders.orders().stream().anyMatch(TrialConsent::dangerous);
            case SetCityPolicy ignored -> false;
        };
    }

    private static boolean hostile(AdvisorMailKind kind) {
        return kind == AdvisorMailKind.DECLARE_WAR || kind == AdvisorMailKind.BETRAY;
    }

    private static boolean dangerous(Orders.Spec spec) {
        try {
            var args = new EmperorCommand(spec.kind(), spec.args()).plainArgs();
            return switch (spec.kind()) {
                case AiActionService.KIND_POLITY_ATTACK, AiActionService.KIND_PLAN -> true;
                case AiActionService.KIND_SEND_MAIL -> hostile(AdvisorMailKind.parse(args.get(1)));
                case AiActionService.KIND_RESPOND_MAIL -> "counter".equals(args.get(1))
                        && hostile(AdvisorMailKind.parse(args.get(2)));
                case AiActionService.KIND_ORDER_ARMY -> ArmyOrderMode.Guard.decode(Integer.parseInt(args.get(1)),
                        args.size() > 2 ? args.get(2) : null).mode() == ArmyOrderMode.ATTACK;
                default -> false;
            };
        } catch (IllegalArgumentException | IndexOutOfBoundsException invalid) {
            return true;
        }
    }

    void clear() { question = null; }

    void asked(Turn turn, ApiPlan card, Stashed action, Entry message) {
        clear();
        if (!(action instanceof SetCityPolicy policy) || !immediate(policy) || turn.snapshot() == null
                || !turn.photos().isEmpty() || message == null || message.user || card == null) return;
        var city = turn.snapshot().city(policy.cityIds().getFirst());
        if (city == null || city.polityId() != turn.scope().polityId() || !turn.scope().canIssueOrders()
                || AdvisorContext.policyOf(city) == policy.policy()
                || !PolicyAdvice.question(city, policy.policy()).equals(message.text)) return;
        question = new Question(card, policy, turn.identity(), city, turn.selectedKind(), turn.selectedId(),
                turn.markedSite(), message);
    }

    void check(Identity now, SimSnapshot snapshot, int kind, int selected, CouncilSite site) {
        var q = question;
        if (q == null) return;
        var city = snapshot == null ? null : snapshot.city(q.city.id());
        if (now == null || !now.accepts(q.owner) || kind != q.kind || selected != q.selected
                || !java.util.Objects.equals(site, q.site) || city == null || city.polityId() != q.city.polityId()
                || city.x() != q.city.x() || city.z() != q.city.z() || !city.policy().equals(q.city.policy())) clear();
    }

    /** 输入已先记入历史，第二条同文消息或迟到回执都会打断相邻性。 */
    boolean take(Turn turn, ApiPlan card, Stashed action, List<Entry> history) {
        check(turn.identity(), turn.snapshot(), turn.selectedKind(), turn.selectedId(), turn.markedSite());
        var q = question;
        clear();
        return q != null && card == q.card && action == q.action && turn.photos().isEmpty()
                && shortAnswer(turn.words()) && history.size() >= 2 && history.get(history.size() - 2) == q.message
                && history.getLast().user && history.getLast().text.equals(turn.words());
    }
}
