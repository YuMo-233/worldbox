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
    private final TrialProposal proposals = new TrialProposal();
    private String topic = "";
    private String evidence = "";
    private String notice = "";
    private int proposalCity;
    private String proposalAction = "";
    private Object turnTicket;
    private String pendingToken = "";
    private ApiPlan askedCard;
    private boolean manualPending;
    private boolean registered;
    private TrialPlanner planner;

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

    @Override public boolean writesEnabled() { return TrialModel.enabled(); }
    @Override public Object ticket() { return TrialModel.ticket(); }
    @Override public String unavailable() { return TrialModel.unavailable(); }
    @Override public String suggestion(Turn turn) { return proposals.suggestion(turn); }

    @Override public void rejected(Turn turn, String facts) {
        proposals.clear();
        if (!current(turn)) return;
        String why = facts == null || facts.isBlank() ? TrialModel.inferenceFailed() : facts.strip();
        String help = PolicyAdvice.clarification(turn.words());
        reply(turn, why + (help.isEmpty() ? "" : "\n" + help), false);
    }

    private boolean selected(Turn turn) {
        return current(turn) && turn.selectedKind() == SimClientState.selectedKind()
                && turn.selectedId() == SimClientState.selectedId()
                && java.util.Objects.equals(turn.markedSite(), SimClientState.markedSite());
    }

    private boolean current(Turn turn) {
        var mc = Minecraft.getInstance();
        var now = SimClientState.snapshot();
        return turn == active && generation == YumoAiSession.generation() && running(now) && mc.level == turn.identity().level()
                && TreeSitesInbox.boardId() == turn.identity().boardId() && now.day() >= turn.snapshot().day()
                && turn.scope().equals(AdvisorClient.planScope());
    }

    void tick() {
        boolean running = running(SimClientState.snapshot());
        if (running != registered) {
            registered = running;
            if (running) YumoAiUi.setTrialActions(TrialModel::status, this::openOffice);
            else {
                YumoAiUi.setTrialActions(null, null);
                proposals.clear();
                stop();
            }
        }
        input.tick();
        if (planner != null) planner.live();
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
        if (planner != null) planner.cancel();
        planner = null;
        speechId++;
        awaitingPlan = null;
        consent.clear();
        offeredPlan = null;
        currentReceipt = null;
        requestedTrend = false;
        topic = evidence = notice = proposalAction = "";
        proposalCity = 0;
        pendingToken = "";
        askedCard = null;
        active = null;
        if (speech != null) speech.cancel();
        speech = null;
    }

    @Override public void begin(Turn turn) {
        stop();
        orders.sync(turn.identity());
        active = turn;
        turnTicket = ticket();
        if (!turn.photos().isEmpty() || turn.words().isBlank() || turn.words().length() > 256) proposals.clear();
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

    private void openOffice() {
        var scope = AdvisorClient.planScope();
        var owner = input.identity();
        var snapshot = SimClientState.snapshot();
        if (owner == null || !running(snapshot) || !scope.canIssueOrders()) {
            show("本局没有可派工的王国。");
            return;
        }
        if (manualPending || input.checkingTurn() || input.awaitingReceipt()) {
            show("正在核对上一项安排。收到回执后可以手动办事。");
            return;
        }
        var cities = snapshot.cities().stream().filter(c -> c.polityId() == scope.polityId() && c.population() > 0).toList();
        if (cities.isEmpty()) { show("本国还没有可用的出发城。"); return; }
        proposals.clear();
        stop();
        java.util.function.BooleanSupplier valid = () -> {
            var current = input.identity();
            return current != null && current.accepts(owner) && running(SimClientState.snapshot());
        };
        Minecraft.getInstance().setScreen(new TrialOfficeScreen(cities, valid,
                (city, point, action) -> manual(scope, city, point, action, valid)));
    }

    private void manual(PlanBinding.Scope scope, SimSnapshot.CityInfo city, com.yumo233.worldbox.sim.CivicArea point,
                        String action, java.util.function.BooleanSupplier valid) {
        if (manualPending || !valid.getAsBoolean()) return;
        var now = SimClientState.snapshot().city(city.id());
        if (now == null || now.polityId() != scope.polityId() || now.x() != city.x() || now.z() != city.z()) {
            show("出发城已经变化。请重新选择。");
            return;
        }
        boolean readOnly = action.equals("work") || action.equals("mine");
        boolean project = List.of("build_mine", "expand_field", "research", "auto").contains(action);
        if (!readOnly && AdvisorClient.hasTrialPlan(scope)) {
            show("请先确认或撤回原计划。这次没有派人。");
            return;
        }
        manualPending = true;
        long revision = speechId;
        CompletableFuture<Receipt> request;
        try {
            if (readOnly) request = TrialOffice.query(scope, city.id(), point, action);
            else if (project) request = TrialOffice.plan(scope, city, point, action,
                    () -> valid.getAsBoolean() && speechId == revision && manualPending, null);
            else request = track(null, city.name() + "的" + workName(action),
                    () -> TrialOffice.send(scope, AiActionService.KIND_MANUAL_CIVIC, TrialOffice.args(scope, city.id(), point, action)));
        } catch (RuntimeException error) {
            manualPending = false;
            show("手动办理未取得回执，请先查工单。");
            return;
        }
        request.whenComplete((receipt, error) -> {
            manualPending = false;
            if (!valid.getAsBoolean() || (readOnly || project) && revision != speechId) return;
            show("手动办事 · " + city.name() + " · " + (error == null && receipt != null ? receipt.message()
                    : "尚未取得回执，请先查工单，不要重复提交。"));
        });
    }

    private static void replacePendingOrder() {
        CounselDesk.cancelSurvey();
        AdvisorClient.clearPendingOrder();
    }

    @Override public String control(Control control, Turn turn) {
        if (planner != null) {
            planner.cancel();
            planner = null;
            YumoAiUi.clearLocalStatus(AdvisorDispatch.WAITING);
        }
        proposals.clear();
        proposalAction = "";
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
                net.neoforged.neoforge.network.PacketDistributor.sendToServer(new GameSetupActionPayload(action, "round", Integer.toString(turn.scope().round())));
                yield "时间设置已提交，请以沙盘时钟为准。";
            }
        };
    }

    private SimSnapshot.CityInfo city(Turn turn, int id) {
        return TrialOffice.home(turn.snapshot(), turn.scope().polityId(), id == 0 ? turn.binding().cityId() : id);
    }

    private CompletableFuture<Receipt> project(Turn turn, int id, String action, boolean pinned) {
        var town = city(turn, id);
        if (!selected(turn) || !canPropose(turn)) return blocked("选择已更改，请重新核对目标。");
        if (pinned && turn.area() == null) return blocked("请先在地图点一下目标地块。");
        replacePendingOrder();
        return TrialOffice.plan(turn.scope(), town, pinned ? turn.area() : null, action,
                () -> selected(turn) && canPropose(turn));
    }

    private CompletableFuture<Receipt> follow(Turn turn, String action) {
        if (action.equals("status") || proposals.cityId() == 0) {
            proposals.clear();
            if (AdvisorClient.hasTrialPlan(turn.scope())) return blocked("已有计划在等你确认。请核对计划，确认执行或撤回。");
            if (action.equals("proceed") && orders.recent().isEmpty())
                return blocked("没有能直接接着办的提议。请说清要安排的事和出发城。");
            topic = "work";
            var town = city(turn, 0);
            return TrialOffice.query(turn.scope(), town.id(), null, topic).thenApply(r ->
                    new Receipt(r.result(), "只查进度，没有重复派人。" + r.message()));
        }
        if (!writesEnabled() || !selected(turn)) return blocked("对局或目标已变化，没有继续下令。");
        int id = proposals.cityId();
        var accepted = proposals.take(turn);
        String proposal = accepted.action();
        if (AdvisorClient.hasTrialPlan(turn.scope())) return blocked("请先核对待确认的计划。催办不会代替确认。");
        if (proposal.equals("research")) return project(turn, id, proposal, false);
        if (proposal.equals("settle")) {
            var site = turn.markedSite();
            if (site == null || site.water()) return blocked("请重新标记开拓点。");
            return TrialOffice.plan(turn.scope(), city(turn, id),
                    new com.yumo233.worldbox.sim.CivicArea("POINT", site.x(), site.z(), site.x(), site.z()),
                    "auto", () -> selected(turn) && canPropose(turn));
        }
        var town = city(turn, id);
        if (!proposal.equals("hunt") || accepted.token().isEmpty()) return blocked("没有有效的出猎提议，请重新说明安排。");
        var args = new java.util.ArrayList<>(TrialOffice.args(turn.scope(), town.id(), null, proposal));
        args.add(accepted.token());
        args.add(turn.words());
        var packet = TrialTickets.envelope(turn.scope(), new PlanConfirm.Command(AiActionService.KIND_FOLLOW_CIVIC, args, "出猎"));
        return track(turn, town.name() + "的" + workName(proposal),
                () -> TrialOffice.send(turn.scope(), AiActionService.DIRECT_ORDER, packet));
    }

    private CompletableFuture<Receipt> waitForHunt(Turn turn, int city, String next, String words) {
        var town = city(turn, city);
        var args = new java.util.ArrayList<>(TrialOffice.args(turn.scope(), town.id(), null, next));
        args.add(words);
        replacePendingOrder();
        return track(turn, town.name() + "猎获入库后" + workName(next),
                () -> TrialOffice.send(turn.scope(), AiActionService.KIND_WAIT_HUNT, args));
    }

    @Override public CompletableFuture<Receipt> dispatch(Turn turn, String words, FunctionIntentBinding.Bound bound) {
        if (!current(turn)) return blocked("对局或话题已变化。");
        var intent = bound.intent();
        try {
            if (intent.tool().equals("follow")) return follow(turn, intent.argument("action"));
            proposals.clear();
            if (intent.tool().equals("query")) return query(turn, bound);
            if (!writesEnabled() || !turn.scope().canIssueOrders()) return blocked("这轮只能查询实况。");
            if (intent.tool().equals("sequence")) {
                if (!intent.argument("after").equals("delivered") || !intent.argument("first").equals("hunt"))
                    return blocked("没有核实两步的先后条件。");
                return waitForHunt(turn, bound.cityId(), intent.argument("second"), words);
            }
            if (intent.tool().equals("civic")) {
                if (intent.argument("action").equals("build_mine")) {
                    TrialActions.validateMine(turn, words);
                    return project(turn, bound.cityId(), "build_mine", true);
                }
                var action = CivicIntent.Action.valueOf(intent.argument("action").toUpperCase(java.util.Locale.ROOT));
                CivicOrders.authorize(action, words);
                if (intent.argument("action").equals("expand_field"))
                    return project(turn, bound.cityId(), "expand_field", false);
                int city = bound.cityId();
                if (action == CivicIntent.Action.HOLD || action == CivicIntent.Action.RESUME) {
                    if (city != 0 || TrialFocus.pointsToCity(words)) return blocked("这条安排会影响全国。请先说明是否要对全国生效。");
                } else if (city == 0) city = turn.binding().cityId();
                replacePendingOrder();
                return work(turn, city, intent.argument("action"), words, bound.point() != null);
            }
            if (intent.tool().equals("settle") && "auto".equals(intent.argument("target"))) {
                TrialActions.validateAuto(turn, words);
                return project(turn, 0, "auto", false);
            }
            if (intent.tool().equals("settle") && "point".equals(intent.argument("target"))) {
                TrialActions.plan(turn, words, bound);
                return project(turn, 0, "auto", true);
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
            case "hunt_sow" -> "打猎交仓后播种";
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
        var target = turn.snapshot().city(city);
        String label = (target == null ? "" : target.name() + "的") + workName(action);
        return track(turn, label, () -> civic(turn, city, action, words, usePoint));
    }

    private CompletableFuture<Receipt> track(Turn turn, String label,
            java.util.function.Supplier<CompletableFuture<Receipt>> send) {
        var key = new Object();
        orders.sentWork(key, label);
        CompletableFuture<Receipt> request;
        try { request = send.get(); }
        catch (RuntimeException failure) {
            orders.completeWork(key, null);
            throw failure;
        }
        return request.whenComplete((receipt, error) -> {
            orders.sync(input.identity());
            var view = orders.completeWork(key, error == null ? receipt : null);
            if (turn != null && current(turn)) currentReceipt = view;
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
        return AdvisorClient.offerTrialPlan(turn.scope(), action, turn.snapshot(), () -> canPropose(turn))
                .thenApply(r -> {
                    if (r.result() == Result.CONFIRMATION && current(turn) && TrialConsent.immediate(action)
                            && offeredPlan != null && AdvisorClient.pendingAction(offeredPlan, turn.scope()) == action)
                        askedCard = offeredPlan;
                    return r;
                });
    }

    private CompletableFuture<Receipt> query(Turn turn, FunctionIntentBinding.Bound bound) {
        int self = turn.scope().polityId();
        var snapshot = turn.snapshot();
        var backend = AdvisorClient.orderBackend();
        var topic = bound.intent().argument("topic");
        var named = TrialDialogue.namedCities(snapshot.cities(), turn.words());
        int city = named.size() == 1 ? named.getFirst().id() : bound.cityId();
        if (city == 0 && TrialFocus.pointsToCity(turn.words())) city = turn.binding().cityId();
        if (List.of("research", "colony", "mine", "work", "hunt").contains(topic)) {
            if (named.size() > 1) return blocked("请一次指定一座本国城市。");
            if (!turn.targetProblem().isEmpty() && (topic.equals("mine") || topic.equals("colony")))
                return blocked(turn.targetProblem());
            var town = city(turn, city);
            this.topic = topic;
            boolean suggest = turn.photos().isEmpty() && selected(turn) && !AdvisorClient.hasTrialPlan(turn.scope())
                    && turn.scope().canIssueOrders() && uninterrupted;
            var point = topic.equals("mine") || topic.equals("colony") ? turn.area() : null;
            if (topic.equals("hunt") && !suggest) return civic(turn, town.id(), "hunt_report", turn.words(), false);
            return TrialOffice.query(turn.scope(), town.id(), point, topic.equals("hunt") ? "suggest_hunt" : topic)
                    .thenApply(r -> {
                        if (r.result() != Result.ADVANCE || !suggest) return r;
                        if (topic.equals("hunt")) {
                            int split = r.message().indexOf('\n');
                            if (split <= 0) return new Receipt(Result.BLOCKED, "未取得出猎勘察回执。");
                            String report = r.message().substring(split + 1);
                            if (!selected(turn) || !uninterrupted) return new Receipt(r.result(), report);
                            pendingToken = r.message().substring(0, split);
                            proposalCity = town.id();
                            proposalAction = "hunt";
                            return new Receipt(r.result(), report);
                        }
                        if (topic.equals("research") && turn.area() == null && selected(turn) && uninterrupted) {
                            proposalCity = town.id();
                            proposalAction = "research";
                        }
                        return r;
                    });
        }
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
        if (topic.equals("civic")) return civic(turn, city, "status", turn.words(), false);
        String facts = switch (topic) {
            case "world" -> AdvisorContext.worldOverview(snapshot, self);
            case "priority", "self" -> FieldBrief.describe(snapshot, self, "overview", 0);
            case "city", "supply", "defense" -> FieldBrief.describe(snapshot, self, topic, city);
            case "polity" -> backend.politySummary(bound.polityId());
            case "mail" -> backend.mailboxText();
            case "alliances" -> backend.allianceText();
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
        YumoAiUi.clearLocalStatus(AdvisorDispatch.WAITING);
        AdvisorDispatch.trace(turn, "game", "receipt");
        if (uninterrupted && offeredPlan != null && askedCard == offeredPlan && currentReceipt != null
                && currentReceipt.state() == State.PENDING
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
        // 计划卡和服务端回执已完整说明待确认事项，不能另行生成执行结果。
        if (currentReceipt != null && currentReceipt.state() == State.PENDING) return;
        if (currentReceipt == null && facts.endsWith("无需再改。")) return;
        var result = currentReceipt != null ? currentReceipt : new View("本次请求", State.UNKNOWN, facts);
        explain(turn, turn.identity(), result, "");
    }

    @Override public boolean readOnlyPilot() {
        return Boolean.getBoolean("worldbox.trialLife.planner") && !net.neoforged.fml.loading.FMLLoader.isProduction();
    }

    private boolean planReadOnly(Turn turn) {
        if (!readOnlyPilot() || turn.words().length() > 256
                || !turn.photos().isEmpty() || turn.words().isBlank() || !current(turn)) return false;
        SimSnapshot.CityInfo subject = null;
        if (turn.scope().canIssueOrders() && turn.cityProblem().isBlank()) {
            var named = TrialDialogue.namedCities(turn.snapshot().cities(), turn.words());
            if (named.size() < 2) {
                try { subject = city(turn, named.isEmpty() ? 0 : named.getFirst().id()); }
                catch (IllegalArgumentException ambiguous) { /* 不替玩家选城。 */ }
            }
        }
        var town = subject;
        long revision = ++speechId;
        proposals.clear();
        proposalAction = "";
        planner = new TrialPlanner(turn, town, () -> {
            if (speechId != revision || !selected(turn)) return false;
            if (town == null) return true;
            var current = SimClientState.snapshot().city(town.id());
            return current != null && current.polityId() == town.polityId() && current.x() == town.x()
                    && current.z() == town.z() && current.population() > 0;
        }, (answer, generated) -> {
            if (revision != speechId || !current(turn)) return;
            planner = null;
            reply(turn, "【只读建议】" + answer, generated);
        });
        planner.start();
        return true;
    }

    @Override public void answer(Turn turn, String facts, boolean queried) {
        if (!current(turn)) return;
        if (!queried) {
            proposals.clear();
            if (!turn.words().isBlank()) notice = facts.isBlank() ? TrialModel.inferenceFailed() : facts;
        }
        if ((!queried || AdvisorTurn.mode(turn.words()) == AdvisorTurn.Mode.PLAN) && planReadOnly(turn)) return;
        if (queried && !topic.isEmpty()) {
            evidence = facts;
            frozen = TrialDialogue.state(turn, topic);
            if (topic.equals("work") || topic.equals("mine") && turn.area() != null && turn.photos().isEmpty()) {
                reply(turn, facts, false);
                return;
            }
            respond(turn, frozen + "\n本轮专查，回答只限这项事实。\n" + facts, "");
            return;
        }
        if (!queried && turn.photos().isEmpty() && writesEnabled() && turn.scope().canIssueOrders()) {
            String clarification = PolicyAdvice.clarification(turn.words());
            if (!clarification.isEmpty()) {
                reply(turn, clarification, false);
                return;
            }
        }
        String extra = turn.photos().isEmpty() && queried ? TrialDialogue.limit(facts, 850) : "";
        String context = frozen + (extra.isBlank() ? "" : "\n补充查询，仅在切题时参考。\n" + extra);
        if (!queried) context += "\n本轮只能咨询。不要承诺派人、拟单或执行。未下令的原因由游戏单独显示。";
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
        var result = new StringBuilder();
        if (!notice.isBlank()) result.append("【本轮未下令】").append(notice).append('\n');
        result.append(text.strip());
        if (!proposalAction.isBlank() && uninterrupted && selected(turn) && !AdvisorClient.hasTrialPlan(turn.scope())) {
            proposals.propose(turn, proposalCity, proposalAction, turnTicket, pendingToken);
            if (proposals.cityId() > 0) {
                var town = turn.snapshot().city(proposalCity);
                result.append("\n【可办】").append(town.name()).append(proposalAction.equals("hunt")
                        ? "可安排一次出猎。要我去组织吗？" : "可改为优先科研。要我拟一份计划给你确认吗？");
            }
        }
        YumoAiSession.history().addAssistant(result.toString());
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

    private String fallback(Turn turn, String failure) {
        return topic.isBlank() ? TrialDialogue.fallbackCurrentPolicy(turn, failure) : TrialDialogue.fallback(topic, evidence);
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
        boolean livePolicy = !topic.isEmpty() || PolicyAdvice.asksCurrent(turn.words()) || context.contains("只回答守军会不会自己出兵");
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
                        reply(turn, fallback(turn, "这次我没核对清楚，暂时不能给你可靠的判断。"), false);
                    }
                }
                @Override public void onError(String reason) {
                    if (id != speechId) return;
                    reply(turn, turn.photos().isEmpty() ? fallback(turn, AdvisorDispatch.UNAVAILABLE)
                            : "我这次没能看清照片，不能据此判断。这次没下令。", false);
                }
            });
        } catch (RuntimeException unavailable) {
            reply(turn, fallback(turn, AdvisorDispatch.UNAVAILABLE), false);
        }
    }
}
