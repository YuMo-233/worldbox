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
        show(facts);
    }

    @Override public void answer(Turn turn, String facts, boolean queried) {
        if (!current(turn)) return;
        String details = TrialDialogue.limit(facts, 1100);
        String context = frozen + "\n本轮没有提交任何新命令。";
        if (turn.photos().isEmpty()) {
            context += queried ? "\n补充资料，有关才用。\n" + details : "\n操作核验结果（咨询时忽略）\n" + details;
        }
        String fallback = queried && !details.isBlank() && turn.photos().isEmpty() ? details
                : !turn.photos().isEmpty() ? "没能核实照片里的情况，请再对准想看的地方拍一张。本轮没有下令。"
                : "军师这次没能给出可靠答复。" + details;
        respond(turn, context, fallback, false);
    }

    private void respond(Turn turn, String context, String fallback, boolean retry) {
        String instruction = TrialDialogue.ROLE + (retry ? "只用一句简短的话回答，不写任何数字，也不要声称已执行。" : "");
        if (!turn.photos().isEmpty()) instruction += "只回答眼前照片和本轮提问。看不清的细节说不确定，勿引入上个话题。";
        String prompt = TrialDialogue.prompt(turn.photos().isEmpty() ? previous : "", context, turn.words());
        speech = YumoAiClient.narrateLocal(instruction, prompt, turn.photos(), new YumoAiClient.Listener() {
            @Override public void onDelta(String text) {}
            @Override public void onDone(String text, boolean truncated) {
                if (!current(turn)) return;
                if (truncated || !TrialDialogue.grounded(context, text)) {
                    if (!retry) respond(turn, context, fallback, true);
                    else narrate(turn, fallback);
                    return;
                }
                YumoAiUi.clearLocalStatus(AdvisorDispatch.WAITING);
                YumoAiSession.history().addAssistant(text.strip());
                YumoAiUi.refreshChat();
            }
            @Override public void onError(String reason) {
                if (current(turn)) narrate(turn, fallback);
            }
        });
    }
}
