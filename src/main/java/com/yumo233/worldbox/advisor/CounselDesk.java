package com.yumo233.worldbox.advisor;

import java.util.*;
import java.util.concurrent.TimeUnit;
import com.yumo233.worldbox.client.ui.CouncilMap;
import com.yumo233.worldbox.client.ui.SimClientState;
import com.yumo233.worldbox.net.MissionClient;
import com.yumo233.worldbox.net.MissionViewPayload;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.sim.Mission;
import com.yumo233.yumoai.api.ApiPlan;
import com.yumo233.yumoai.core.YumoAiSession;
import com.yumo233.yumoai.ui.ChatWorkPanel;
import com.yumo233.yumoai.ui.ChatWorkPanel.*;
import com.yumo233.yumoai.ui.YumoAiUi;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

/** 只保留本次连接的待回执和勘察，长期任务由游戏存档拥有。 */
final class CounselDesk {
    private record Pending(ApiPlan plan, PlanBinding.Scope scope, String title, long start) {}
    private record Survey(String words, CounselOrders.Context initial, PlanBinding.Scope scope, long start) {}
    private static final Map<Long, Pending> waiting = new HashMap<>();
    private static final StrategicBrief.Tracker tracker = new StrategicBrief.Tracker();
    private static final Map<Integer, ApiPlan> cards = new HashMap<>();
    private static Survey survey;
    private static CounselOrders.FollowUp followUp;
    private static CouncilSite marked;
    private static MissionViewPayload last;
    private static PlanBinding.Scope owner;
    private static int ticks;
    private static long inquiry;

    private static boolean checkingFood;

    static void cancelSurvey() {
        if (survey != null) YumoAiUi.toolRecordObserver().onToolResult(AdvisorTools.QUERY_WORLD, false, "勘察已取消");
        if (checkingFood) YumoAiUi.toolRecordObserver().onToolResult(AdvisorTools.CITY_TREND, false, "查询已取消");
        checkingFood = false;
        survey = null;
        inquiry++;
        YumoAiUi.clearLocalStatus("正在核对收支…");
    }

    // 在勘察回包所在的客户端帧消费，避免下一次模拟日切换淘汰结果。
    static void surveyReady() {
        var snapshot = SimClientState.snapshot();
        if (survey != null && snapshot != null) resumeSurvey(snapshot, AdvisorClient.planScope());
    }

    static boolean isMission(String kind) {
        return kind.startsWith("MISSION_") || Arrays.stream(Mission.Type.values()).anyMatch(t -> t.name().equals(kind));
    }

    private static long request(String kind, List<String> args) {
        int id = Integer.parseInt(args.getFirst());
        return switch (kind) {
            case "MISSION_CANCEL" -> MissionClient.cancel(id);
            case "MISSION_PAUSE" -> MissionClient.pause(id);
            case "MISSION_RESUME" -> MissionClient.resume(id);
            case "MISSION_DISPATCH" -> MissionClient.dispatch(id);
            case "MISSION_ADJUST" -> MissionClient.adjust(id, Integer.parseInt(args.get(1)));
            default -> MissionClient.submit(Mission.Type.valueOf(kind), id, Integer.parseInt(args.get(1)),
                    Integer.parseInt(args.get(2)), Integer.parseInt(args.get(3)));
        };
    }

    static String send(PlanConfirm.Command command, ApiPlan plan, PlanBinding.Scope scope) {
        long id = request(command.kind(), command.args());
        if (id == 0) {
            String error = "本局委托暂不可用，未下令。";
            if (plan != null) plan.blockConfirmation(error);
            return error;
        }
        waiting.put(id, new Pending(plan, scope, command.label(), System.nanoTime()));
        return "已提交，等待游戏回执。";
    }

    private static CounselOrders.Context context(SimSnapshot snapshot, PlanBinding.Scope scope, int city) {
        var view = MissionClient.view();
        return CounselOrders.context(snapshot, scope.polityId(), scope.round(), city,
                view == null ? List.of() : view.missions()).withFollowUp(scope.equals(owner) ? followUp : null);
    }

    static String handle(String words, SimSnapshot snapshot, PlanBinding.Scope scope, int city) {
        try {
            if (ColonyAdvice.wildlifeQuestion(words)) {
                YumoAiSession.history().addUser(words);
                YumoAiUi.toolRecordObserver().onToolStart(AdvisorTools.QUERY_WORLD, "核对兽情与开拓条件");
                var view = MissionClient.view();
                String answer = ColonyAdvice.wildlife(snapshot, scope.polityId(), view == null ? null : view.missions());
                YumoAiUi.toolRecordObserver().onToolResult(AdvisorTools.QUERY_WORLD, true, answer);
                return explain(null, answer);
            }
            var query = TrendQuestion.parse(words, snapshot, scope.polityId(), city);
            if (query != null) return investigate(words, scope, query);
            var site = SimClientState.markedSite();
            var field = RealmDirective.hasTiming(words) ? null : site != null && FieldOrders.wantsPoint(words)
                    ? FieldOrders.at(words, snapshot, scope.polityId(), city, site.x(), site.z())
                    : FieldOrders.resolve(words, snapshot, scope.polityId(), city);
            if (field != null && field.kind().isBlank()) return explain(words, field.detail());
            if (field != null) return proceed(words, field.detail(), field, scope);
            var ctx = context(snapshot, scope, city);
            var result = CounselOrders.resolve(words, ctx);
            if (result == null || result.confirmPrevious()) return null;
            if (result.followUp() != null) followUp = result.followUp();
            if (result.awaitingSurvey()) {
                survey = new Survey(words, ctx, scope, System.nanoTime());
                AdvisorClient.clearPendingOrder();
                YumoAiSession.history().addUser(words);
                YumoAiUi.toolRecordObserver().onToolStart(AdvisorTools.QUERY_WORLD, "勘察落点和陆路");
                return "正在勘察落点和陆路…";
            }
            return proceed(words, result.message(), result.draft(), scope);
        } catch (IllegalArgumentException ex) {
            return explain(words, "未下令。" + ex.getMessage());
        }
    }

    static String explain(String words, String text) {
        if (words != null) YumoAiSession.history().addUser(words);
        YumoAiSession.history().addAssistant(text);
        YumoAiUi.refreshChat();
        return "";
    }

    private static String investigate(String words, PlanBinding.Scope scope, TrendQuestion query) {
        long id = ++inquiry;
        YumoAiSession.history().addUser(words);
        checkingFood = true;
        YumoAiUi.toolRecordObserver().onToolStart(AdvisorTools.CITY_TREND, "核对城市收支");
        com.yumo233.worldbox.net.CityTrendClient.request(query.cityId(), query.days())
                .orTimeout(12, TimeUnit.SECONDS).whenComplete((reply, error) -> Minecraft.getInstance().tell(() -> {
                    if (inquiry != id || !scope.equals(AdvisorClient.planScope())) return;
                    YumoAiUi.clearLocalStatus("正在核对收支…");
                    checkingFood = false;
                    YumoAiUi.toolRecordObserver().onToolResult(AdvisorTools.CITY_TREND,
                            error == null && reply != null && reply.ok(), reply == null ? "查询中断" : reply.describe());
                    if (error != null || reply == null) {
                        explain(null, "没有收到日结统计，请稍后再查。");
                    } else if (reply.polityId() == 0 || reply.polityId() == scope.polityId()) {
                        explain(null, TrendQuestion.report(reply.describe()));
                    }
                }));
        return "正在核对收支…";
    }

    private static String proceed(String words, String message, CounselOrders.Draft draft, PlanBinding.Scope scope) {
        if (draft == null || draft.kind().isBlank()) return explain(words, message);
        var orders = new PlanConfirm.Orders(List.of(new PlanConfirm.Orders.Spec(draft.kind(), draft.args())), draft.title());
        if (draft.direct()) {
            AdvisorClient.clearPendingOrder();
            if (!isMission(draft.kind())) return AdvisorClient.executeLocal(words == null ? draft.title() : words, orders);
            String status = send(PlanConfirm.commands(orders).getFirst(), null, scope);
            if (words != null) YumoAiSession.history().addUser(words);
            if (status.contains("未下令")) return explain(null, status);
            return status;
        }
        ApiPlan plan = new ApiPlan();
        plan.summary = draft.title();
        plan.steps.add(new ApiPlan.Step(draft.title(), draft.detail()));
        if (!AdvisorClient.showOrderPlan(plan, orders)) return explain(words, "王国已变更，未下令。");
        return explain(words, message);
    }

    private static void finish(Pending p, TrialReceipts.State outcome, String message) {
        String state = switch (outcome) {
            case ACCEPTED -> "已受理";
            case FAILED -> "未执行";
            default -> "结果未知";
        };
        if (!p.scope().equals(owner)) return;
        if (p.plan() != null) {
            YumoAiUi.updatePlanProgress(p.plan(), state);
            AdvisorClient.missionStatus(p.plan(), owner, outcome, message);
        }
        YumoAiUi.clearLocalStatus("已提交，等待游戏回执。");
        announce("「" + p.title() + "」" + state + "。" + message);
    }

    private static void announce(String text) {
        explain(null, text);
        var mc = Minecraft.getInstance();
        if (mc.player != null && !(mc.screen instanceof YumoAiUi.ChatScreen))
            mc.player.displayClientMessage(Component.literal("【军师】" + text), false);
    }

    static void tick(SimSnapshot snapshot, PlanBinding.Scope scope) {
        var view = MissionClient.view();
        if (!scope.equals(owner) || (last != null && (view == null || !last.scope().equals(view.scope())))) {
            cancelSurvey();
            waiting.clear(); cards.clear(); tracker.reset();
            owner = scope; last = null; followUp = null;
            ChatWorkPanel.publish(null);
        }
        if (snapshot == null || !scope.canIssueOrders()) return;
        ticks++;
        if (survey != null) resumeSurvey(snapshot, scope);
        if (view == null) return;
        for (var receipt = MissionClient.pollReceipt(); receipt != null; receipt = MissionClient.pollReceipt()) {
            Pending p = waiting.remove(receipt.requestId());
            if (p == null || !receipt.scope().equals(view.scope())) continue;
            if (receipt.ok() && p.plan() != null) cards.put(receipt.missionId(), p.plan());
            finish(p, receipt.ok() ? TrialReceipts.State.ACCEPTED : TrialReceipts.State.FAILED, receipt.message());
        }
        long now = System.nanoTime();
        waiting.values().removeIf(p -> {
            if (now - p.start() < TimeUnit.SECONDS.toNanos(30)) return false;
            finish(p, TrialReceipts.State.UNKNOWN, "没有收到回执，请先查计划再决定是否重试。");
            return true;
        });
        if (last != view || !Objects.equals(marked, SimClientState.markedSite())) {
            marked = SimClientState.markedSite();
            last = view;
            publish(view, snapshot, scope);
        }
        List<String> updates = new ArrayList<>();
        for (var m = MissionClient.pollReport(); m != null; m = MissionClient.pollReport()) {
            if (m.polityId() != scope.polityId()) continue;
            var card = cards.get(m.id());
            if (card != null) YumoAiUi.updatePlanProgress(card, state(m));
            if (m.state().terminal()) cards.remove(m.id());
            if (m.state().terminal() || m.state() == Mission.State.NEEDS_REVIEW
                    || m.state() == Mission.State.EN_ROUTE || m.state() == Mission.State.REDIRECTED)
                updates.add(title(m) + " · " + m.report());
        }
        if (!updates.isEmpty()) announce(String.join(System.lineSeparator(), updates));
        if (ticks % 100 == 0 && updates.isEmpty() && !YumoAiUi.isBusy()) {
            var advice = tracker.poll(context(snapshot, scope, 0), now);
            if (advice != null) announce(advice.message());
        }
    }

    private static void resumeSurvey(SimSnapshot snapshot, PlanBinding.Scope scope) {
        var pending = survey;
        int city = SimClientState.selectedKind() == SimSnapshot.SELECT_CITY ? SimClientState.selectedId() : 0;
        var ctx = context(snapshot, scope, city);
        String result;
        try {
            if (!scope.equals(pending.scope()) || pending.initial().selectedCity() != city
                    || !Objects.equals(pending.initial().markedSite(), ctx.markedSite())) {
                result = "选中目标已变化，原勘察没有下令。";
            } else if (System.nanoTime() - pending.start() > TimeUnit.SECONDS.toNanos(15)) {
                result = "勘察超时，未派队。";
            } else {
                var answer = CounselOrders.resolvePending(pending.words(), ctx);
                if (answer != null && answer.awaitingSurvey()) return;
                if (answer != null && answer.followUp() != null) followUp = answer.followUp();
                result = answer == null ? "没有拿到可用的勘察结果，未下令。"
                        : proceed(null, answer.message(), answer.draft(), scope);
            }
        } catch (IllegalArgumentException ex) {
            result = "未下令。" + ex.getMessage();
        }
        survey = null;
        YumoAiUi.toolRecordObserver().onToolResult(AdvisorTools.QUERY_WORLD, !result.contains("未下令") && !result.contains("超时"), result);
        YumoAiUi.clearLocalStatus("正在勘察落点和陆路…");
        if (!result.isBlank() && !result.startsWith("已提交") && !result.startsWith("已下令")) announce(result);
        YumoAiUi.refreshChat();
    }

    private static String state(Mission m) {
        return switch (m.state()) {
            case ACTIVE -> "执行中";
            case NEEDS_REVIEW -> "待决定";
            case PAUSED -> "已暂停";
            case EN_ROUTE -> "行军中";
            case REDIRECTED -> "已改道";
            case CANCELLED -> "已取消";
            case COMPLETED -> "已完成";
            case FAILED -> "未办成";
        };
    }

    private static String title(Mission m) {
        return switch (m.type()) {
            case POPULATION_REVIEW -> m.armyId() > 0 ? "开拓建城" : "人口达 " + m.threshold() + " 后复查";
            case EXPANSION -> "开拓建城";
            case AUTO_EXPANSION -> "条件满足后建城";
            case GARRISON_FLOOR -> "至少留守 " + m.threshold() + " 人";
        } + " #" + m.id();
    }

    private static void publish(MissionViewPayload view, SimSnapshot snapshot, PlanBinding.Scope scope) {
        List<Item> rows = new ArrayList<>();
        int pending = 0, active = 0;
        var missions = view.missions().stream().filter(m -> m.polityId() == scope.polityId())
                .sorted(Comparator.<Mission>comparingInt(m -> m.state() == Mission.State.NEEDS_REVIEW ? 0 : m.state().terminal() ? 2 : 1)
                        .thenComparing(Comparator.comparingInt(Mission::id).reversed())).toList();
        for (Mission m : missions) {
            if (!m.state().terminal()) active++;
            if (m.state() == Mission.State.NEEDS_REVIEW) pending++;
            var actions = new ArrayList<Action>();
            if (m.state() == Mission.State.NEEDS_REVIEW && m.armyId() == 0 && m.type() == Mission.Type.POPULATION_REVIEW)
                actions.add(action(m, "派出开拓队", "MISSION_DISPATCH", scope));
            if (m.state() == Mission.State.PAUSED) actions.add(action(m, "继续", "MISSION_RESUME", scope));
            else if (m.state() == Mission.State.ACTIVE) actions.add(action(m, "暂停", "MISSION_PAUSE", scope));
            if (!m.state().terminal() && m.armyId() == 0) actions.add(action(m, "取消委托", "MISSION_CANCEL", scope));
            if (m.state() == Mission.State.NEEDS_REVIEW && m.armyId() > 0) {
                var marked = SimClientState.markedSite();
                if (marked != null && !marked.water()) actions.add(frontier(m, scope, marked));
                actions.add(frontier(m, scope, null));
            }
            boolean target = m.x() >= 0 && m.z() >= 0 && m.x() < snapshot.size() && m.z() < snapshot.size();
            var town = snapshot.city(m.cityId());
            if (target || town != null) actions.add(new Action(target ? "看落点" : "看城市", () -> {
                if (!(target ? CouncilMap.focus(m.x(), m.z()) : CouncilMap.focusCity(m.cityId()))) return "位置已失效。";
                YumoAiUi.closeChat();
                return "";
            }));
            rows.add(new Item(state(m) + " · " + title(m), (town == null ? "" : town.name() + " · ") + m.report(), actions));
        }
        if (rows.isEmpty()) rows.add(new Item("暂无持续委托", "试试说“人口到 60 人提醒我”。一次性命令的回执留在问策中。", List.of()));
        ChatWorkPanel.publish(new Board(pending > 0 ? "待决定 " + pending : active > 0 ? "计划 " + active : "计划",
                "国事计划 · " + active + " 件在办", rows));
    }

    private static Action action(Mission m, String label, String kind, PlanBinding.Scope scope) {
        var tone = switch (kind) {
            case "MISSION_DISPATCH", "MISSION_RESUME" -> ChatWorkPanel.Tone.PRIMARY;
            case "MISSION_CANCEL" -> ChatWorkPanel.Tone.CAUTION;
            default -> ChatWorkPanel.Tone.NORMAL;
        };
        return new Action(label, tone, () -> {
            if (waiting.values().stream().anyMatch(p -> p.title().equals(title(m)))) return "正等回执，请勿重复下令。";
            return send(new PlanConfirm.Command(kind, List.of(Integer.toString(m.id())), title(m)), null, scope);
        });
    }

    private static Action frontier(Mission m, PlanBinding.Scope scope, CouncilSite site) {
        return new Action(site == null ? "撤回" : "改往标记点 " + site.x() + "," + site.z(),
                site == null ? ChatWorkPanel.Tone.CAUTION : ChatWorkPanel.Tone.PRIMARY, () -> {
            var connection = Minecraft.getInstance().getConnection();
            if (connection == null || connection != scope.connection()) return "对局已变化。";
            String args = scope.round() + " " + m.armyId();
            connection.sendCommand("worldbox frontier " + (site == null ? "recall " + args
                    : "redirect " + args + " " + site.x() + " " + site.z()));
            YumoAiUi.closeChat();
            return "已提交，等待游戏回执。";
        });
    }
}
