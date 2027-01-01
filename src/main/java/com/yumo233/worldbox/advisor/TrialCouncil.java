package com.yumo233.worldbox.advisor;

import java.util.List;
import java.util.concurrent.CompletableFuture;

import com.yumo233.worldbox.advisor.AdvisorDispatch.*;
import com.yumo233.worldbox.client.ui.GameUiClientState;
import com.yumo233.worldbox.client.ui.SimClientState;
import com.yumo233.worldbox.net.*;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.WoodlandSite;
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
        if (active != null && !current(active)) stop();
        if (conversation != null && (Minecraft.getInstance().level != conversation.level()
                || generation != YumoAiSession.generation() || !running(SimClientState.snapshot()))) {
            conversation = null;
            previous = frozen = "";
        }
    }

    private void stop() {
        active = null;
        if (speech != null) speech.cancel();
        speech = null;
    }

    @Override public void begin(Turn turn) {
        stop();
        active = turn;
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
        return switch (control) {
            case CONFIRM -> AdvisorClient.confirmPending(turn.scope());
            case CANCEL_SCHEDULED -> AdvisorClient.cancelScheduled(turn.scope());
            case CANCEL -> {
                stop();
                replacePendingOrder();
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
                civic(turn, turn.binding().cityId(), "stop_hunt", turn.words(), false)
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
                return civic(turn, city, intent.argument("action"), words, bound.point() != null);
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
        return AdvisorClient.offerTrialPlan(turn.scope(), action, turn.snapshot(), () -> canPropose(turn));
    }

    private CompletableFuture<Receipt> query(Turn turn, FunctionIntentBinding.Bound bound) {
        int self = turn.scope().polityId();
        var snapshot = turn.snapshot();
        var backend = AdvisorClient.orderBackend();
        var topic = bound.intent().argument("topic");
        int city = bound.cityId();
        if (city == 0 && TrialFocus.pointsToCity(turn.words())) city = turn.binding().cityId();
        if (topic.equals("woodland")) return woodland(turn, false);
        if (topic.equals("trend")) {
            int days = TrendQuestion.requestedDays(turn.words(), 12);
            return CityTrendClient.request(city, days).thenApply(result ->
                    result.polityId() == self && self > 0 ? new Receipt(Result.ADVANCE, TrendQuestion.report(result.describe()))
                            : new Receipt(Result.BLOCKED, "没有取得本国的统计。"));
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

    /** 写入回执和确认单直接来自游戏，不让模型重述为已执行。 */
    @Override public void narrate(Turn turn, String facts) {
        if (!current(turn)) return;
        YumoAiUi.clearLocalStatus("召回请求已提交，等待回执。");
        YumoAiUi.clearLocalStatus(AdvisorDispatch.WAITING);
        AdvisorDispatch.trace(turn, "game", "receipt");
        show(facts);
    }

    @Override public void answer(Turn turn, String facts, boolean queried) {
        if (!current(turn)) return;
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
        var own = turn.snapshot().cities().stream().filter(c -> c.polityId() == self).toList();
        int target = turn.binding().cityId();
        if (target == 0 && own.size() == 1) target = own.getFirst().id();
        var city = turn.snapshot().city(target);
        if (city == null || city.polityId() != self || turn.snapshot().day() == 0) {
            respond(turn, context + "\n本次没有取得单城日结，不能推测收成。", "");
            return;
        }
        // 日结与发话时的即时库存不同。即使跨日，也只给模型看发话前已有的记录。
        final String evidence = context;
        CityTrendClient.request(city.id(), 7).completeOnTimeout(null, 1200, java.util.concurrent.TimeUnit.MILLISECONDS)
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

    private void respond(Turn turn, String context, String correction) {
        String instruction = TrialDialogue.ROLE;
        if (!correction.isEmpty()) instruction += "复核后重新作答。" + correction;
        if (!turn.photos().isEmpty()) instruction += "只回答本次照片和问题。区分目测和核实情况，不推断灌溉效率。";
        String prompt = TrialDialogue.prompt(turn.photos().isEmpty() && correction.isEmpty() ? previous : "",
                context + "\n本轮没有确认、提交或执行任何新命令。", turn.words());
        try {
            speech = YumoAiClient.narrateLocal(instruction, prompt, turn.photos(), new YumoAiClient.Listener() {
                @Override public void onDelta(String text) {}
                @Override public void onDone(String text, boolean truncated) {
                    if (!current(turn)) return;
                    String issue = truncated ? "请用一句话回答。" : TrialDialogue.correction(context, text);
                    if (issue.isEmpty()) {
                        reply(turn, text, true);
                    } else if (correction.isEmpty()) {
                        AdvisorDispatch.trace(turn, "Qwen", "retry");
                        respond(turn, context, issue);
                    } else {
                        reply(turn, "这次我没把情况核对清楚，不能给你可靠的判断，也没下令。", false);
                    }
                }
                @Override public void onError(String reason) {
                    reply(turn, turn.photos().isEmpty() ? AdvisorDispatch.UNAVAILABLE
                            : "我这次没能看清照片，不能据此判断。这次没下令。", false);
                }
            });
        } catch (RuntimeException unavailable) {
            reply(turn, AdvisorDispatch.UNAVAILABLE, false);
        }
    }
}
