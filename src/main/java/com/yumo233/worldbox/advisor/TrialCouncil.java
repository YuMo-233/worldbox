package com.yumo233.worldbox.advisor;

import java.util.List;
import java.util.concurrent.CompletableFuture;

import com.yumo233.worldbox.advisor.AdvisorDispatch.*;
import com.yumo233.worldbox.advisor.TrialReceipts.State;
import com.yumo233.worldbox.advisor.TrialReceipts.View;
import com.yumo233.worldbox.client.ui.GameUiClientState;
import com.yumo233.worldbox.client.ui.SimClientState;
import com.yumo233.worldbox.net.*;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.WoodlandSite;
import com.yumo233.yumoai.api.ApiPlan;
import com.yumo233.yumoai.core.YumoAiClient;
import com.yumo233.yumoai.core.YumoAiSession;
import com.yumo233.yumoai.ui.YumoAiUi;
import net.minecraft.client.Minecraft;

/** 试玩军师与真实游戏的接线。模型只提出动作，回执由游戏负责。 */
final class TrialCouncil implements AdvisorDispatch.Hooks {
    private String previous = "";
    private String frozen = "";
    private Identity conversation;
    private long generation;
    private int historyStart;
    private Turn active;
    private YumoAiClient.Request speech;
    final AdvisorDispatch input = new AdvisorDispatch(this);

    private final TrialReceipts orders = new TrialReceipts();
    final TrialConsent consent = new TrialConsent();
    private ApiPlan offeredPlan;
    private boolean uninterrupted;
    private Object awaitingPlan;
    private long speechId;
    private View currentReceipt;
    private boolean requestedTrend;

    void offered(ApiPlan plan, String label, PlanConfirm.Stashed action) {
        consent.clear();
        offeredPlan = plan;
        orders.sync(input.identity());
        var city = action instanceof PlanConfirm.SetCityPolicy p && TrialConsent.immediate(p) && active != null
                ? active.snapshot().city(p.cityIds().getFirst()) : null;
        currentReceipt = orders.offer(plan, label, action, city == null ? "" : PolicyAdvice.name(city));
    }

    void changed(Object plan, State state, String detail, boolean announce) {
        changed(plan, state, detail, announce, null);
    }

    /** 单城改策把凭据留在卡片上，对话中只回一句。 */
    boolean changed(Object plan, State state, String detail, boolean announce, PolicyReceipt receipt) {
        if (plan == offeredPlan) consent.clear();
        Identity now = input.identity();
        orders.sync(now);
        View view = orders.update(plan, state, detail, receipt);
        if (view == null) return false;
        AdvisorDispatch.trace(plan, "game", view.state().name());
        if (view.state() == State.APPLIED && plan instanceof ApiPlan card) {
            var result = view.applied();
            YumoAiUi.updatePlanProgress(card, result == null || result.troops() == null ? "城策已生效"
                    : result.policy().displayName() + "已生效 · 驻军 " + result.troops() + " 人");
        } else if (state == State.ACCEPTED && view.state() == State.UNKNOWN && plan instanceof ApiPlan card) {
            YumoAiUi.updatePlanProgress(card, "结果待核对");
            show(view.detail());
            return true;
        }
        if (state == State.WAITING) {
            stop();
            awaitingPlan = plan;
        } else if (announce && (awaitingPlan == plan || state == State.WITHDRAWN || state == State.FAILED && !input.checkingTurn() && active == null)) {
            stop();
            explain(plan, now, view, "");
            return view.applied() != null;
        }
        if (view.applied() != null) show(view.applied().sentence());
        return view.applied() != null;
    }

    private static void receiptOnly(Object key, View view) {
        AdvisorDispatch.trace(key, "game", "receipt_only");
        if (view.applied() != null) show(view.applied().sentence());
    }

    private void explain(Object key, Identity owner, View view, String correction) {
        long id = ++speechId;
        String instruction = TrialReply.explain(view) + correction;
        String prompt = view.describe();
        try {
            speech = YumoAiClient.narrateLocal(instruction, prompt, new YumoAiClient.Listener() {
                @Override public void onDelta(String text) {}
                @Override public void onDone(String text, boolean truncated) {
                    Identity now = input.identity();
                    if (speechId != id || now == null || !now.accepts(owner)) return;
                    var checked = TrialReply.check("", text, List.of(view), true);
                    if (truncated || !checked.issue().isEmpty()) {
                        if (correction.isEmpty()) {
                            AdvisorDispatch.trace(key, "Qwen", "retry");
                            explain(key, owner, view, truncated ? "用一句话。" : checked.issue());
                        } else receiptOnly(key, view);
                        return;
                    }
                    orders.remember(view, checked.text());
                    AdvisorDispatch.trace(key, "Qwen", "explanation");
                    YumoAiSession.history().addAssistant(checked.text());
                    YumoAiUi.refreshChat();
                }
                @Override public void onError(String reason) {
                    if (id == speechId) receiptOnly(key, view);
                }
            });
        } catch (RuntimeException unavailable) {
            receiptOnly(key, view);
        }
    }

    static boolean running(SimSnapshot snapshot) {
        return snapshot != null && snapshot.phase() == SimSnapshot.PHASE_RUNNING && snapshot.trialTime() >= 0;
    }

    @Override public boolean writesEnabled() {
        // 正式包仅在独立样本与实机验收通过后启用。开发服可显式开启联测。
        return !net.neoforged.fml.loading.FMLLoader.isProduction()
                && Boolean.getBoolean("worldbox.trialLife.validateModel");
    }

    private boolean current(Turn turn) {
        var mc = Minecraft.getInstance();
        var now = SimClientState.snapshot();
        return turn == active && generation == YumoAiSession.generation() && running(now) && mc.level == turn.identity().level()
                && TreeSitesInbox.boardId() == turn.identity().boardId() && now.day() >= turn.snapshot().day()
                && turn.scope().equals(AdvisorClient.planScope());
    }

    void tick() {
        input.tick();
        Identity current = input.identity();
        consent.check(current, SimClientState.snapshot(), SimClientState.selectedKind(),
                SimClientState.selectedId(), SimClientState.markedSite());
        orders.sync(current);
        if (active != null && !current(active)) stop();
        if (conversation != null && (current == null || !current.accepts(conversation))) {
            conversation = null;
            previous = frozen = "";
        }
    }

    private void stop() {
        speechId++;
        awaitingPlan = null;
        consent.clear();
        offeredPlan = null;
        currentReceipt = null;
        requestedTrend = false;
        active = null;
        if (speech != null) speech.cancel();
        speech = null;
    }

    @Override public void begin(Turn turn) {
        stop();
        orders.sync(turn.identity());
        active = turn;
        uninterrupted = true;
        var entries = YumoAiSession.history().snapshot();
        if (conversation == null || !turn.identity().accepts(conversation) || generation != YumoAiSession.generation()) {
            historyStart = entries.size();
        }
        conversation = turn.identity();
        generation = YumoAiSession.generation();
        previous = TrialDialogue.history(entries.subList(Math.min(historyStart, entries.size()), entries.size()));
        frozen = TrialDialogue.state(turn);
    }

    private static void replacePendingOrder() {
        CounselDesk.cancelSurvey();
        AdvisorClient.clearPendingOrder();
    }

    @Override public String control(Control control, Turn turn) {
        var snapshot = turn.snapshot();
        uninterrupted = false;
        if (control != Control.ASSENT) consent.clear();
        return switch (control) {
            case CONFIRM, ASSENT -> AdvisorClient.confirmPending(turn, control == Control.ASSENT);
            case CANCEL_SCHEDULED -> AdvisorClient.cancelScheduled(turn.scope());
            case CANCEL -> {
                stop();
                CounselDesk.cancelSurvey();
                AdvisorClient.clearPendingOrder(true);
                yield input.awaitingReceipt() ? "已取消后续步骤。已发出的动作还在等回执。"
                        : "已清除待确认和未发送的安排。已执行的动作不会回退。";
            }
            case CLOCK -> "第 " + snapshot.day() + " 天，" + snapshot.trialTime() / SimControl.TRIAL_HOUR_TICKS
                    + " 时，" + (snapshot.speed() == 0 ? "已暂停。" : snapshot.speed() + " 倍速。");
            case PAUSE, RESUME -> {
                var game = GameUiClientState.snapshot();
                if (Minecraft.getInstance().getConnection() == null || game == null || game.round() != turn.scope().round())
                    yield "对局状态已变化，时间设置未提交。";
                if (!game.canControl()) yield "只有房主能暂停或恢复本局。";
                var action = control == Control.PAUSE ? GameSetupActionPayload.ACTION_PAUSE : GameSetupActionPayload.ACTION_RESUME;
                net.neoforged.neoforge.network.PacketDistributor.sendToServer(new GameSetupActionPayload(action, "", ""));
                yield "时间设置已提交，请以沙盘时钟为准。";
            }
            case RECALL_HUNTERS -> {
                input.cancel();
                begin(turn);
                if (!turn.scope().canIssueOrders()) yield "需要先拥有可下令的王国。";
                work(turn, turn.binding().cityId(), "stop_hunt", turn.words(), false)
                        .whenComplete((receipt, error) -> {
                            if (!turn.scope().equals(AdvisorClient.planScope())) return;
                            String msg = error == null ? receipt.message() : "没收到召回猎人的回执，结果未知。";
                            if (current(turn)) narrate(turn, msg); else show(msg);
                        });
                yield "召回请求已提交，等待回执。";
            }
        };
    }

    @Override public CompletableFuture<Receipt> dispatch(Turn turn, String words, FunctionIntentBinding.Bound bound) {
        if (!current(turn)) return blocked("对局或话题已变化。");
        var intent = bound.intent();
        try {
            if (intent.tool().equals("query")) return query(turn, bound);
            if (!writesEnabled() || !turn.scope().canIssueOrders()) return blocked("这轮只能查询实况。");
            if (intent.tool().equals("civic")) {
                var action = CivicIntent.Action.valueOf(intent.argument("action").toUpperCase(java.util.Locale.ROOT));
                CivicOrders.authorize(action, words);
                int city = bound.cityId();
                if (action == CivicIntent.Action.HOLD || action == CivicIntent.Action.RESUME) {
                    if (city != 0 || TrialFocus.pointsToCity(words)) return blocked("这条安排会影响全国。请先说明是否要对全国生效。");
                } else if (city == 0) city = turn.binding().cityId();
                replacePendingOrder();
                return work(turn, city, intent.argument("action"), words, bound.point() != null);
            }
            if (intent.tool().equals("settle") && "woodland".equals(intent.argument("target"))) {
                if (!RealmDirective.trialWoodlandOrder(words)) return blocked("请说明要勘察林地还是派人建城。");
                return woodland(turn, true);
            }
            if (intent.tool().equals("policy") && bound.whenTroops() > 0 && RealmDirective.waitsForMotherCity(words)) {
                return blocked("城策只能等待目标城的兵力，请说明要改的是哪座城，以及等哪座城的兵。未下令。");
            }
            return offer(turn, TrialActions.plan(turn, words, bound));
        } catch (IllegalArgumentException problem) {
            return blocked(problem.getMessage());
        }
    }

    private static CompletableFuture<Receipt> blocked(String why) {
        return CompletableFuture.completedFuture(new Receipt(Result.BLOCKED, why));
    }

    private static String workName(String action) {
        return switch (action) {
            case "industry" -> "发展生产";
            case "wood" -> "伐木";
            case "ore" -> "采矿";
            case "farm" -> "耕种";
            case "expand_field" -> "扩田";
            case "harvest" -> "收割";
            case "hunt" -> "狩猎";
            case "relief" -> "救济";
            case "stop_hunt" -> "召回猎人";
            case "stop_ore" -> "停止采矿";
            case "stop_wood" -> "停止伐木";
            case "stop_industry" -> "暂停生产";
            case "resume_industry" -> "恢复生产";
            case "hold" -> "暂停开拓";
            case "resume" -> "恢复开拓";
            default -> "民生安排";
        };
    }

    private CompletableFuture<Receipt> work(Turn turn, int city, String action, String words, boolean usePoint) {
        var key = new Object();
        var target = turn.snapshot().city(city);
        String label = (target == null ? "" : target.name() + "的") + workName(action);
        var request = civic(turn, city, action, words, usePoint);
        orders.sent(key, label);
        return request.whenComplete((receipt, error) -> {
            orders.sync(input.identity());
            State state = error != null || receipt == null ? State.UNKNOWN
                    : receipt.result() == Result.ADVANCE ? State.ACCEPTED : State.FAILED;
            var view = orders.update(key, state, receipt == null ? "" : receipt.message());
            if (current(turn)) currentReceipt = view;
        });
    }

    private static CompletableFuture<Receipt> civic(Turn turn, int city, String action, String words, boolean usePoint) {
        var scope = turn.scope();
        var args = CivicOrders.packStructured(scope.round(), scope.polityId(), city, action, words,
                usePoint ? turn.area() : null);
        return AdvisorClient.exchange(scope, CivicOrders.STRUCTURED_KIND, args)
                .thenApply(reply -> new Receipt(reply.ok() ? Result.ADVANCE : Result.BLOCKED, reply.message()));
    }

    private CompletableFuture<Receipt> woodland(Turn turn, boolean order) {
        return AdvisorClient.exchange(turn.scope(), AiActionService.QUERY_WOODLAND, List.of()).thenCompose(reply -> {
            if (!reply.ok()) return blocked(reply.message());
            if (!canPropose(turn)) return blocked("勘察已过期。");
            var site = WoodlandSite.decode(reply.message());
            if (!order) return CompletableFuture.completedFuture(new Receipt(Result.ADVANCE, site.description() + "，仅勘察，尚未派队。"));
            return offer(turn, AdvisorClient.woodlandOrder(site));
        });
    }

    private boolean canPropose(Turn turn) {
        return current(turn) && input.canPropose(turn);
    }

    private CompletableFuture<Receipt> offer(Turn turn, PlanConfirm.Stashed action) {
        if (!canPropose(turn)) return blocked("安排已过期，未下令。");
        replacePendingOrder();
        if (TrialConsent.immediate(action) && action instanceof PlanConfirm.SetCityPolicy policy) {
            var city = turn.snapshot().city(policy.cityIds().getFirst());
            if (city != null && AdvisorContext.policyOf(city) == policy.policy()) {
                return CompletableFuture.completedFuture(new Receipt(Result.ADVANCE, PolicyAdvice.name(city)
                        + "已经在" + policy.policy().displayName() + "，现有驻军 " + city.troops() + " 人。无需再改。"));
            }
        }
        return AdvisorClient.offerTrialPlan(turn.scope(), action, turn.snapshot(), () -> canPropose(turn));
    }

    private CompletableFuture<Receipt> query(Turn turn, FunctionIntentBinding.Bound bound) {
        int self = turn.scope().polityId();
        var snapshot = turn.snapshot();
        var backend = AdvisorClient.orderBackend();
        var topic = bound.intent().argument("topic");
        var named = TrialDialogue.namedCities(snapshot.cities(), turn.words());
        int city = named.size() == 1 ? named.getFirst().id() : bound.cityId();
        if (city == 0 && TrialFocus.pointsToCity(turn.words())) city = turn.binding().cityId();
        if (topic.equals("woodland")) return woodland(turn, false);
        if (topic.equals("trend")) {
            int days = TrendQuestion.requestedDays(turn.words(), 12);
            requestedTrend = true;
            return CityTrendClient.request(city, Math.min(days + 1, com.yumo233.worldbox.sim.CityTrend.HISTORY_DAYS))
                    .thenApply(result -> {
                        String trend = TrialDialogue.trend(result, self, snapshot.day(), days);
                        return trend.isEmpty() ? new Receipt(Result.BLOCKED, "没有取得本国的统计。")
                                : new Receipt(Result.ADVANCE, trend);
                    });
        }
        if (topic.equals("civic") || topic.equals("hunt")) return civic(turn, city,
                topic.equals("hunt") ? "hunt_report" : "status", turn.words(), false);
        String facts = switch (topic) {
            case "world" -> AdvisorContext.worldOverview(snapshot, self);
            case "priority", "self" -> FieldBrief.describe(snapshot, self, "overview", 0);
            case "city", "supply", "defense" -> FieldBrief.describe(snapshot, self, topic, city);
            case "polity" -> backend.politySummary(bound.polityId());
            case "mail" -> backend.mailboxText();
            case "alliances" -> backend.allianceText();
            case "colony" -> {
                var view = MissionClient.view();
                yield ColonyPreview.describe(snapshot, self, city > 0 ? city : turn.binding().capitalId(),
                        view == null ? null : view.missions());
            }
            default -> "请说明想查询的情况。";
        };
        return CompletableFuture.completedFuture(new Receipt(Result.ADVANCE, facts));
    }

    private static void show(String text) {
        if (text.isBlank()) return;
        YumoAiSession.history().addAssistant("【实况】" + text);
        YumoAiUi.refreshChat();
    }

    /** 先展示真实凭据，再独立生成解释。模型失败也不影响确认与提交。 */
    @Override public void narrate(Turn turn, String facts) {
        if (!current(turn)) return;
        YumoAiUi.clearLocalStatus("召回请求已提交，等待回执。");
        YumoAiUi.clearLocalStatus(AdvisorDispatch.WAITING);
        AdvisorDispatch.trace(turn, "game", "receipt");
        if (uninterrupted && offeredPlan != null && currentReceipt != null && currentReceipt.state() == State.PENDING
                && turn.photos().isEmpty() && AdvisorClient.pendingAction(offeredPlan, turn.scope())
                instanceof PlanConfirm.SetCityPolicy policy && TrialConsent.immediate(policy)) {
            var city = turn.snapshot().city(policy.cityIds().getFirst());
            if (city != null) {
                var history = YumoAiSession.history();
                history.addAssistant(PolicyAdvice.question(city, policy.policy()));
                consent.asked(turn, offeredPlan, policy, history.snapshot().getLast());
                YumoAiUi.refreshChat();
                return;
            }
        }
        show(facts);
        if (currentReceipt == null && facts.endsWith("无需再改。")) return;
        var result = currentReceipt != null ? currentReceipt : new View("本次请求", State.UNKNOWN, facts);
        explain(turn, turn.identity(), result, "");
    }

    @Override public void answer(Turn turn, String facts, boolean queried) {
        if (!current(turn)) return;
        if (!queried && turn.photos().isEmpty() && writesEnabled() && turn.scope().canIssueOrders()) {
            String clarification = PolicyAdvice.clarification(turn.words());
            if (!clarification.isEmpty()) {
                reply(turn, clarification, false);
                return;
            }
        }
        String extra = turn.photos().isEmpty() && queried ? TrialDialogue.limit(facts, 850) : "";
        String context = frozen + (extra.isBlank() ? "" : "\n补充查询，仅在切题时参考。\n" + extra);
        if (!queried && turn.photos().isEmpty()) context += "\n如属下令，当前未获执行许可，原因是“" + TrialDialogue.limit(facts, 120) + "”。若只是聊天或咨询则忽略此条。";
        if (!queried && !writesEnabled()) context += "\n本局不开放模型代下令，仍可讨论建议。";
        if (!turn.targetProblem().isBlank()) context += "\n未核实位置。" + turn.targetProblem();
        if (!turn.photos().isEmpty() || !turn.scope().canIssueOrders()) {
            respond(turn, context, "");
            return;
        }
        int self = turn.scope().polityId();
        var city = TrialDialogue.subject(turn);
        if (city != null && city.polityId() == self && turn.cityProblem().isEmpty()) {
            String sortie = TrialDialogue.sortieFacts(city, turn.words());
            if (!sortie.isEmpty()) {
                respond(turn, sortie, "");
                return;
            }
            String comparison = TrialDialogue.comparison(city, turn.words());
            if (!comparison.isEmpty() || PolicyAdvice.asksCurrent(turn.words())) {
                context += "\n" + TrialDialogue.holdingFacts(city) + comparison;
            }
            String estimate = TrialDialogue.estimate(city, turn.words());
            if (!estimate.isEmpty()) {
                respond(turn, context + estimate, "");
                return;
            }
        }
        if (requestedTrend) {
            respond(turn, context, "");
            return;
        }
        if (city == null || city.polityId() != self || turn.snapshot().day() == 0) {
            respond(turn, context + "\n本次没有取得单城日结，不能推测收成。", "");
            return;
        }
        // 日结与发话时的即时库存不同。即使跨日，也只给模型看发话前已有的记录。
        final String evidence = context;
        CityTrendClient.request(city.id(), 8).completeOnTimeout(null, 1200, java.util.concurrent.TimeUnit.MILLISECONDS)
                .whenComplete((result, error) -> Minecraft.getInstance().execute(() -> {
                    if (!current(turn)) return;
                    String ledger = TrialDialogue.ledger(result, self, city.id(), turn.snapshot().day());
                    respond(turn, evidence + "\n" + (ledger.isEmpty() ? "未取得日结，不能推测收成。" : ledger), "");
                }));
    }

    private void reply(Turn turn, String text, boolean generated) {
        if (!current(turn)) return;
        AdvisorDispatch.trace(turn, generated ? "Qwen" : "game", generated ? "answer" : "unavailable");
        YumoAiUi.clearLocalStatus(AdvisorDispatch.WAITING);
        YumoAiSession.history().addAssistant(text.strip());
        YumoAiUi.refreshChat();
    }

    private void progressFallback(Turn turn, View view) {
        if (!current(turn)) return;
        String prior = orders.explanation(view);
        if (prior.isEmpty()) {
            reply(turn, view.applied() != null ? view.applied().sentence()
                    : "这条安排的进度我没说清，请以游戏回执为准。", false);
            return;
        }
        AdvisorDispatch.trace(turn, "Qwen", "reuse");
        YumoAiUi.clearLocalStatus(AdvisorDispatch.WAITING);
        YumoAiSession.history().addAssistant(prior);
        YumoAiUi.refreshChat();
    }

    private void retryProgress(Turn turn, View view, List<View> recent) {
        long id = ++speechId;
        try {
            speech = YumoAiClient.narrateLocal(TrialReply.explain(view), view.describe(), new YumoAiClient.Listener() {
                @Override public void onDelta(String text) {}
                @Override public void onDone(String text, boolean truncated) {
                    if (id != speechId || !current(turn)) return;
                    if (!recent.equals(orders.recent())) {
                        respond(turn, frozen, "请按更新后的记录作答。");
                        return;
                    }
                    var checked = TrialReply.check("", text, List.of(view), true);
                    if (!truncated && checked.issue().isEmpty()) reply(turn, checked.text(), true);
                    else progressFallback(turn, view);
                }
                @Override public void onError(String reason) {
                    if (id == speechId) progressFallback(turn, view);
                }
            });
        } catch (RuntimeException unavailable) {
            progressFallback(turn, view);
        }
    }

    private void respond(Turn turn, String context, String correction) {
        String instruction = TrialDialogue.ROLE;
        String material = context;
        if (!correction.isEmpty()) {
            instruction += "复核后重新作答。" + correction;
            int example = context.indexOf("\n仅供比较的试算");
            if (example >= 0) {
                instruction += "只解释本轮试算，避免混入实际库存。";
                material = context.substring(example);
            }
        }
        if (!turn.photos().isEmpty()) instruction += "只回答本次照片和问题。区分目测和核实情况，不推断灌溉效率。";
        boolean livePolicy = PolicyAdvice.asksCurrent(turn.words()) || context.contains("只回答守军会不会自己出兵");
        var recent = turn.photos().isEmpty() && !livePolicy ? orders.recent() : List.<View>of();
        final String checkedMaterial = material;
        String prompt = TrialDialogue.prompt(turn.photos().isEmpty() && !livePolicy && correction.isEmpty() ? previous : "",
                material + "\n本次为只读答复。上次办没办看游戏凭据，不能从本次没有新命令推断。"
                        + TrialReply.history(recent), turn.words());
        long id = ++speechId;
        try {
            speech = YumoAiClient.narrateLocal(instruction, prompt, turn.photos(), new YumoAiClient.Listener() {
                @Override public void onDelta(String text) {}
                @Override public void onDone(String text, boolean truncated) {
                    if (!current(turn) || id != speechId) return;
                    if (turn.photos().isEmpty() && !livePolicy && !recent.equals(orders.recent())) {
                        respond(turn, context, "凭据已更新，以新结果为准。");
                        return;
                    }
                    var checked = TrialReply.check(checkedMaterial, text, recent, false);
                    String issue = truncated ? "请用一句话回答。" : checked.issue();
                    if (issue.isEmpty()) {
                        reply(turn, checked.text(), true);
                    } else if (correction.isEmpty()) {
                        AdvisorDispatch.trace(turn, "Qwen", "retry");
                        if (checked.retry() != null) retryProgress(turn, checked.retry(), recent);
                        else respond(turn, context, issue);
                    } else {
                        reply(turn, TrialDialogue.fallback(turn, "这次我没核对清楚，暂时不能给你可靠的判断。"), false);
                    }
                }
                @Override public void onError(String reason) {
                    if (id != speechId) return;
                    reply(turn, turn.photos().isEmpty() ? TrialDialogue.fallback(turn, AdvisorDispatch.UNAVAILABLE)
                            : "我这次没能看清照片，不能据此判断。这次没下令。", false);
                }
            });
        } catch (RuntimeException unavailable) {
            reply(turn, TrialDialogue.fallback(turn, AdvisorDispatch.UNAVAILABLE), false);
        }
    }
}
