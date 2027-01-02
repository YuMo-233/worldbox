package com.yumo233.worldbox.advisor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.sim.CivicArea;
import com.yumo233.yumoai.PhotoAttachment;

class AdvisorDispatchTest {
    @Test void controlsRequireOneUnqualifiedInstruction() {
        assertEquals(AdvisorDispatch.Control.PAUSE, AdvisorDispatch.control("先暂停。"));
        assertEquals(AdvisorDispatch.Control.CLOCK, AdvisorDispatch.control("现在几点了？"));
        assertNull(AdvisorDispatch.control("把猎人叫回来。"));
        assertNull(AdvisorDispatch.control("继续"));
        assertEquals(AdvisorDispatch.Control.RESUME, AdvisorDispatch.control("继续游戏"));
        assertEquals(AdvisorDispatch.Control.CANCEL_SCHEDULED, AdvisorDispatch.control("取消上一条定时命令。"));
        assertEquals(AdvisorDispatch.Control.CANCEL_SCHEDULED, AdvisorDispatch.control("撤回已登记的预约安排"));
        assertEquals(AdvisorDispatch.Control.CANCEL, AdvisorDispatch.control("取消计划"));
        assertNull(AdvisorDispatch.control("撤回所有定时命令"));
        assertNull(AdvisorDispatch.control("撤回上一条定时命令？"));
        assertNull(AdvisorDispatch.control("先不要把猎人叫回来"));
        assertNull(AdvisorDispatch.control("把猎人叫回来？"));
        assertNull(AdvisorDispatch.control("暂停，再让猎人回来"));
        assertNull(AdvisorDispatch.control("如果粮够了，就继续"));
    }

    @Test void onlyExplicitApprovalCanConfirmTheDisplayedPlan() {
        for (String phrase : List.of("确认执行", "那就这么做。", "同意", "按你说的办吧"))
            assertEquals(AdvisorDispatch.Control.CONFIRM, AdvisorDispatch.control(phrase), phrase);
        for (String phrase : List.of("好", "可以", "可以吗", "确认执行？", "先别确认", "好，但先别下令", "确认执行后会怎样"))
            assertNull(AdvisorDispatch.control(phrase), phrase);
    }

    @Test void verifiesTheWholeSequenceAndWaitsForEachReceipt() {
        var game = new Game();
        String words = "先派人砍树，再派人挖矿";
        game.submit(words);
        assertTrue(game.prompts.getFirst().contains("原话：" + words + "\n"));
        game.choose(sequence("wood", "ore", "local", "accepted"));
        assertEquals(1, game.prompts.size());
        assertEquals(List.of("wood"), game.actions);
        game.receipt(AdvisorDispatch.Result.ADVANCE, "已接收伐木工单");
        assertEquals(List.of("wood", "ore"), game.actions);
        assertTrue(game.clauses.get(0).contains("砍树"));
        assertTrue(game.clauses.get(1).contains("挖矿"));
        game.receipt(AdvisorDispatch.Result.ADVANCE, "已接收采矿工单");
        assertEquals(List.of("第 1 步 已接收伐木工单\n第 2 步 已接收采矿工单"), game.narrations);
    }

    @Test void shortAssentRecordsTheUtteranceAndOnlyCallsTheConsentControl() {
        var game = new Game();
        for (String assent : List.of("好。", "可以！", "行")) game.submit(assent);
        assertEquals(List.of("好。", "可以！", "行"), game.recorded);
        assertEquals(List.of(AdvisorDispatch.Control.ASSENT, AdvisorDispatch.Control.ASSENT,
                AdvisorDispatch.Control.ASSENT), game.controls);
        assertTrue(game.prompts.isEmpty());
        assertTrue(game.actions.isEmpty());
        game.submit("可以吗？");
        assertEquals(3, game.controls.size());
        assertEquals(1, game.prompts.size());
    }

    @Test void cityPolicyKeepsOriginalWordsAndCannotBeReplacedWithAnotherAction() {
        var game = new Game();
        String words = "王城的居民平时就留守";
        game.submit(words);
        assertTrue(game.prompts.getFirst().contains("原话：" + words + "\n"));
        game.choose(civic("hold"));
        assertTrue(game.actions.isEmpty());
        assertTrue(game.rejections.getFirst().contains("未核对到对应城策"));
        game.submit(words);
        game.choose("<start_function_call>call:policy{action:<escape>defend<escape>,"
                + "target:<escape>named_city<escape>,when:<escape>now<escape>}<end_function_call>");
        assertEquals(List.of("policy"), game.tools);
        assertEquals(List.of(1), game.cities);
    }

    @Test void invalidSecondSelectionSendsNoFirstStep() {
        var game = new Game();
        game.submit("先派人砍树，再派人挖矿");
        assertTrue(game.dispatch.checkingTurn());
        game.choose(sequence("wood", "farm", "local", "accepted"));
        assertFalse(game.dispatch.checkingTurn());
        assertTrue(game.actions.isEmpty());
        assertFalse(game.rejections.getFirst().isBlank());
    }

    @Test void deliveredSequenceIsDispatchedOnceWithFullOriginalWords() {
        var game = new Game();
        String words = "等派人打猎的猎队带回猎物，再派人种田";
        game.submit(words);
        game.choose(sequence("hunt", "farm", "local", "delivered"));
        assertEquals(List.of("sequence"), game.tools);
        assertEquals(List.of(words), game.clauses);
        game.receipt(AdvisorDispatch.Result.ADVANCE, "已登记等待猎物交回");
        assertEquals(List.of("sequence"), game.tools);
    }

    @Test void stagedLocationCannotBeDroppedAndAnUncaptionedPhotoStaysReadOnly() {
        var game = new Game();
        var site = new CivicArea("PHOTO", 12, 35, 12, 35);
        var photo = new PhotoAttachment(new byte[0], "photo.png", null);
        game.dispatch.submit(game.turn("在照片里挖矿", site, List.of(photo)));
        game.choose(civic("ore"));
        assertTrue(game.actions.isEmpty());
        assertTrue(game.rejections.getFirst().contains("按原位置核对"));
        game.dispatch.submit(game.turn("", site, List.of(photo)));
        game.drain();
        assertTrue(game.models.isEmpty());
        assertTrue(game.answers.getLast().contains("只发了照片"));
    }

    @Test void missingAttachmentCannotBeInventedOrDispatchAnything() {
        var game = new Game();
        game.submit("派人去我这张照片里的位置挖矿");
        game.choose(civic("ore"));
        assertTrue(game.actions.isEmpty());
        assertTrue(game.rejections.getFirst().contains("没收到照片"));
    }

    @Test void retiredSelectionAndCityConstraintsCannotBeLost() {
        for (String text : List.of("请在我圈起来的地里砍树", "派人去圈里挖矿", "请在选区内收割")) {
            var game = new Game();
            game.dispatch.submit(game.turn(text, new CivicArea("POINT", 12, 35, 12, 35), List.of()));
            game.choose(civic("ore"));
            assertTrue(game.actions.isEmpty(), text);
            assertTrue(game.rejections.getFirst().contains("在地图上拖框并使用玩家工具"));
        }
        var game = new Game();
        game.submit("王城，先派人砍树，再派人挖矿");
        game.choose(sequence("wood", "ore", "local", "accepted"));
        assertTrue(game.actions.isEmpty());
        assertFalse(game.rejections.isEmpty());
        game.submit("王城，先派人砍树，再派人挖矿");
        game.choose(sequence("wood", "ore", "named_city", "accepted"));
        game.receipt(AdvisorDispatch.Result.ADVANCE, "已接收伐木工单");
        assertEquals(List.of(1, 1), game.cities);

        var otherCity = new Game();
        otherCity.submit("王城先派人砍树，再派人去河城挖矿");
        otherCity.choose(sequence("wood", "ore", "named_city", "accepted"));
        assertTrue(otherCity.actions.isEmpty());
        assertFalse(otherCity.rejections.isEmpty());
    }

    @Test void withdrawalKeepsAnInFlightReceiptAndStopsLaterSteps() {
        var game = new Game();
        game.submit("先派人砍树，再派人挖矿");
        game.choose(sequence("wood", "ore", "local", "accepted"));
        assertTrue(game.dispatch.cancel());
        assertFalse(game.receipts.getFirst().isCancelled());
        game.submit("先派人砍树，再派人挖矿");
        assertTrue(game.models.isEmpty());
        game.receipt(AdvisorDispatch.Result.ADVANCE, "已接收伐木工单");
        assertEquals(List.of("wood"), game.actions);
        assertEquals(List.of("先前指令「先派人砍树，再派人挖矿」的回执 第 1 步 已接收伐木工单"), game.reports);
        assertTrue(game.narrations.isEmpty());
    }

    @Test void expiryAndBoardChangePreventLateInferenceFromDispatching() {
        var game = new Game();
        game.submit("派人挖矿");
        game.now = TimeUnit.MINUTES.toNanos(2);
        game.dispatch.tick();
        assertTrue(game.models.removeFirst().isCancelled());
        game.drain();
        game.submit("派人挖矿");
        game.identity = new AdvisorDispatch.Identity(game.identity.scope(), game.identity.level(), 2L, 3L);
        game.choose(civic("ore"));
        assertTrue(game.actions.isEmpty());
    }

    @Test void preparationCannotProduceACardAfterTheTurnDeadlineOrWithdrawal() {
        var game = new Game();
        var turn = game.turn("派人挖矿", null, List.of());
        game.dispatch.submit(turn);
        game.choose(civic("ore"));
        assertTrue(game.dispatch.canPropose(turn));
        game.now = TimeUnit.SECONDS.toNanos(66);
        assertFalse(game.dispatch.canPropose(turn));
        game.dispatch.tick();
        game.receipt(AdvisorDispatch.Result.ADVANCE, "已接收采矿工单");
        assertTrue(game.reports.getLast().contains("已接收采矿工单"));

        var replacement = game.turn("派人砍树", null, List.of());
        game.dispatch.submit(replacement);
        game.choose(civic("wood"));
        assertTrue(game.dispatch.canPropose(replacement));
        assertTrue(game.dispatch.cancel());
        assertFalse(game.dispatch.canPropose(replacement));
    }

    @Test void confirmationAndDisabledWritesBothPreventDispatchingLaterSteps() {
        var game = new Game();
        game.submit("先派人砍树，再派人挖矿");
        game.choose(sequence("wood", "ore", "local", "accepted"));
        game.receipt(AdvisorDispatch.Result.CONFIRMATION, "正在等待确认");
        assertEquals(List.of("wood"), game.actions);
        assertTrue(game.narrations.getFirst().contains("后续步骤尚未提交"));
        game.enabled = false;
        game.submit("派人挖矿");
        game.choose(civic("ore"));
        assertEquals(List.of("wood"), game.actions);
    }

    @Test void changedModelIdentityRejectsItsOldSelectionEvenWhenTicketsAreEqual() {
        record ModelTicket(int version) {}
        var game = new Game();
        game.ticket = new ModelTicket(1);
        game.submit("派人挖矿");
        game.ticket = new ModelTicket(1);
        game.choose(civic("ore"));
        assertTrue(game.actions.isEmpty());
        assertTrue(game.rejections.getFirst().contains("试玩模型已变化"));
        assertFalse(game.dispatch.checkingTurn());
    }

    @Test void missingModelTicketStopsSelectionAndFurtherPacketsAfterAReceipt() {
        var game = new Game();
        game.ticket = null;
        game.submit("派人挖矿");
        game.drain();
        assertTrue(game.prompts.isEmpty());
        assertTrue(game.rejections.getFirst().contains("当前不可用"));

        game.ticket = new Object();
        var turn = game.turn("先派人砍树，再派人挖矿", null, List.of());
        game.dispatch.submit(turn);
        game.choose(sequence("wood", "ore", "local", "accepted"));
        assertTrue(game.dispatch.canPropose(turn));
        game.ticket = null;
        assertFalse(game.dispatch.canPropose(turn));
        game.receipt(AdvisorDispatch.Result.ADVANCE, "已接收伐木工单");
        assertEquals(List.of("wood"), game.actions);
        assertTrue(game.rejections.getLast().contains("已接收伐木工单"));
        assertTrue(game.rejections.getLast().contains("余下步骤已停止"));
    }

    @Test void explicitStopsCannotTurnIntoStartsOrQuestions() {
        var game = new Game();
        game.submit("先别打猎");
        game.choose(civic("stop_hunt"));
        assertEquals(List.of("stop_hunt"), game.actions);
        game.receipt(AdvisorDispatch.Result.ADVANCE, "已停猎");
        game.submit("不要挖矿");
        game.choose(civic("ore"));
        game.submit("先别打猎好吗？");
        game.choose(civic("stop_hunt"));
        assertEquals(List.of("stop_hunt"), game.actions);
        game.submit("把猎人叫回来。");
        assertEquals(List.of("stop_hunt"), game.actions);
        game.choose(civic("stop_hunt"));
        assertEquals(List.of("stop_hunt", "stop_hunt"), game.actions);
    }

    @Test void questionsOnlySendFactsToTheSpeakerEvenWhenItFailsOrIsReplaced() {
        String ask = "<start_function_call>call:query{topic:<escape>supply<escape>}<end_function_call>";
        var game = new Game();
        game.submit("咱们先干啥？");
        game.choose(ask);
        game.receipt(AdvisorDispatch.Result.ADVANCE, "库存400");
        assertEquals(List.of("库存400"), game.answers);
        assertTrue(game.narrations.isEmpty() && game.reports.isEmpty());
        game.speakerBroken = true;
        game.submit("够不够？");
        game.choose(ask);
        game.receipt(AdvisorDispatch.Result.ADVANCE, "库存320");
        assertEquals(List.of(AdvisorDispatch.UNAVAILABLE), game.reports);
        game.submit("那接下来呢？");
        game.choose(ask);
        game.submit("再聊点别的");
        game.receipt(AdvisorDispatch.Result.ADVANCE, "库存268");
        assertEquals(List.of(AdvisorDispatch.UNAVAILABLE), game.reports);
        assertTrue(game.narrations.isEmpty());
    }

    @Test void followIsSelectedByTheModelAndProceedCannotExecuteAQuestionOrPlan() {
        var game = new Game();
        game.suggestion = "hunt";
        game.submit("继续");
        assertTrue(game.prompts.getFirst().contains("上轮提议：hunt"));
        game.choose(follow("proceed"));
        assertEquals(List.of("proceed"), game.actions);
        game.receipt(AdvisorDispatch.Result.ADVANCE, "已接收狩猎工单");
        for (String words : List.of("那你快去组织", "快点行动行动啊")) {
            game.submit(words);
            game.choose(follow("proceed"));
            game.receipt(AdvisorDispatch.Result.ADVANCE, "已接收狩猎工单");
        }
        var accepted = List.of("proceed", "proceed", "proceed");
        assertEquals(accepted, game.actions);
        for (String words : List.of("能继续吗？", "先给我方案，再说要不要继续",
                "等粮够了再快去组织", "那你别去组织", "快去组织，但先别行动")) {
            game.submit(words);
            game.choose(follow("proceed"));
            assertEquals(accepted, game.actions);
        }
        game.enabled = false;
        game.submit("进展到哪了？");
        game.choose(follow("status"));
        assertEquals(List.of("proceed", "proceed", "proceed", "status"), game.actions);
    }

    @Test void anErroneousWriteSelectionForAQuestionKeepsTheReplyReadOnly() {
        var game = new Game();
        game.submit("要不要派人挖矿？");
        game.choose(civic("ore"));
        assertTrue(game.actions.isEmpty());
        assertTrue(game.rejections.isEmpty());
        assertTrue(game.answers.getFirst().contains("按问策处理"));
    }

    @Test void unavailableModelReportsTheGateWithoutInventingOrderConditions() {
        var game = new Game();
        game.unavailable = "试玩模型未通过验收，未下令。可从地图使用玩家工具。";
        game.submit("把这座城的发展重点改成科研");
        game.drain();
        assertEquals(List.of(game.unavailable), game.rejections);
        assertTrue(game.prompts.isEmpty());
        assertTrue(game.answers.isEmpty());
        assertTrue(game.actions.isEmpty());
        assertTrue(game.narrations.isEmpty());
    }

    @Test void unavailableModelUsesTheReadOnlySpeakerAndBlockedOrdersUseTheRejectionHook() {
        var game = new Game();
        game.unavailable = "本机未安装模型。";
        game.submit("能看看现在有多少粮吗？");
        game.drain();
        assertTrue(game.prompts.isEmpty());
        assertEquals(List.of("本机未安装模型。"), game.answers);
        game.unavailable = "";
        game.submit("派人挖矿");
        game.choose(civic("ore"));
        game.receipt(AdvisorDispatch.Result.BLOCKED, "附近无可采矿点。");
        assertEquals(List.of("附近无可采矿点。"), game.rejections);
        assertTrue(game.narrations.isEmpty());
    }

    @Test void pilotMayAskForAdviceButNeverWriteOnAnInvalidOrUnsupportedSelection() {
        for (String selection : List.of("{}", "<start_function_call>call:clarify{reason:<escape>unsupported<escape>}<end_function_call>")) {
            var game = new Game();
            game.pilot = true;
            game.submit("我想把这里弄成一个小渔港");
            game.choose(selection);
            assertEquals(1, game.answers.size());
            assertTrue(game.answers.getFirst().contains("没有下令"));
            assertTrue(game.tools.isEmpty());
            assertTrue(game.receipts.isEmpty());
        }
    }

    @Test void pilotCannotInventSitesOrTreatPreviewsAsOrders() {
        var sites = java.util.Map.of("a", new CivicArea("POINT", 3, 5, 3, 5));
        assertTrue(TrialPlanner.accepts("sites", "current", false, sites));
        assertTrue(TrialPlanner.accepts("colony", "a", false, sites));
        assertFalse(TrialPlanner.accepts("colony", "b", true, sites));
        assertFalse(TrialPlanner.accepts("mine", "a", true, sites));
        assertFalse(TrialPlanner.accepts("build_mine", "point", false, sites));
        assertTrue(TrialPlanner.accepts("build_mine", "point", true, sites));
        for (String query : List.of("suggest_hunt", "manual_civic", "auto", "settle", "follow_civic"))
            assertFalse(TrialPlanner.accepts(query, "current", true, sites));
    }

    private static String sequence(String first, String second, String target, String after) {
        return "<start_function_call>call:sequence{first:<escape>" + first
                + "<escape>,second:<escape>" + second + "<escape>,target:<escape>" + target
                + "<escape>,after:<escape>" + after + "<escape>}<end_function_call>";
    }

    private static String follow(String action) {
        return "<start_function_call>call:follow{action:<escape>" + action + "<escape>}<end_function_call>";
    }

    private static String civic(String action) {
        return "<start_function_call>call:civic{action:<escape>" + action
                + "<escape>,target:<escape>local<escape>}<end_function_call>";
    }

    private static final class Game implements AdvisorDispatch.Client, AdvisorDispatch.Hooks {
        AdvisorDispatch.Identity identity = new AdvisorDispatch.Identity(
                new PlanBinding.Scope(1L, new Object(), 1, 1), new Object(), 1L, 3L);
        long now;
        boolean enabled = true;
        boolean speakerBroken;
        Object ticket = new Object();
        String suggestion = "无";
        String unavailable = "";
        final List<String> rejections = new ArrayList<>();
        final List<String> prompts = new ArrayList<>();
        final List<String> clauses = new ArrayList<>();
        final List<Integer> cities = new ArrayList<>();
        final List<String> tools = new ArrayList<>();
        final List<String> answers = new ArrayList<>();
        final ArrayDeque<Runnable> tasks = new ArrayDeque<>();
        final ArrayDeque<CompletableFuture<String>> models = new ArrayDeque<>();
        final ArrayDeque<CompletableFuture<AdvisorDispatch.Receipt>> receipts = new ArrayDeque<>();
        final List<String> actions = new ArrayList<>();
        final List<String> narrations = new ArrayList<>();
        final List<String> reports = new ArrayList<>();
        final List<String> recorded = new ArrayList<>();
        final List<AdvisorDispatch.Control> controls = new ArrayList<>();
        final AdvisorDispatch dispatch = new AdvisorDispatch(this, this, prompt -> {
            prompts.add(prompt);
            var result = new CompletableFuture<String>();
            models.add(result);
            return result;
        });

        void submit(String words) {
            dispatch.submit(turn(words, null, List.of()));
        }

        AdvisorDispatch.Turn turn(String words, CivicArea site, List<PhotoAttachment> photos) {
            var point = site == null ? null : new FunctionIntentBinding.Point(site.x0(), site.z0());
            var binding = new FunctionIntentBinding.Context(1, 0, 0, 0L, point,
                    List.of(new FunctionIntentBinding.Named(1, "王城"), new FunctionIntentBinding.Named(2, "河城")),
                    List.of(), identity.day());
            return new AdvisorDispatch.Turn(identity, null, SimSnapshot.SELECT_CITY, 1,
                    null, site, "", words, photos, binding);
        }

        void choose(String result) {
            models.removeFirst().complete(result);
            drain();
        }

        void receipt(AdvisorDispatch.Result result, String message) {
            receipts.removeFirst().complete(new AdvisorDispatch.Receipt(result, message));
            drain();
        }

        void drain() {
            while (!tasks.isEmpty()) tasks.removeFirst().run();
        }

        @Override public AdvisorDispatch.Identity identity() { return identity; }
        @Override public long now() { return now; }
        @Override public void execute(Runnable action) { tasks.add(action); }
        @Override public void record(AdvisorDispatch.Turn turn) { recorded.add(turn.words()); }
        @Override public void report(String text, boolean clearWaiting) {
            if (!text.isEmpty()) reports.add(text);
        }
        boolean pilot;
        @Override public boolean readOnlyPilot() { return pilot; }
        @Override public boolean writesEnabled() { return enabled; }
        @Override public Object ticket() { return ticket; }
        @Override public String unavailable() { return unavailable; }
        @Override public String suggestion(AdvisorDispatch.Turn turn) { return suggestion; }
        @Override public void rejected(AdvisorDispatch.Turn turn, String reason) { rejections.add(reason); }
        @Override public void begin(AdvisorDispatch.Turn turn) {}
        @Override public String control(AdvisorDispatch.Control control, AdvisorDispatch.Turn turn) {
            assertEquals(turn.words(), recorded.getLast());
            controls.add(control);
            return "";
        }
        @Override public CompletableFuture<AdvisorDispatch.Receipt> dispatch(
                AdvisorDispatch.Turn turn, String clause, FunctionIntentBinding.Bound action) {
            actions.add(action.intent().argument("action"));
            tools.add(action.intent().tool());
            clauses.add(clause);
            cities.add(action.cityId());
            var result = new CompletableFuture<AdvisorDispatch.Receipt>();
            receipts.add(result);
            return result;
        }
        @Override public void answer(AdvisorDispatch.Turn turn, String facts, boolean queried) {
            if (speakerBroken) throw new IllegalStateException();
            answers.add(facts);
        }
        @Override public void narrate(AdvisorDispatch.Turn turn, String facts) { narrations.add(facts); }
    }
}
