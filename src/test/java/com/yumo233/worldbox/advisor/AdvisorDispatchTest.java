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
        assertEquals(AdvisorDispatch.Control.RECALL_HUNTERS, AdvisorDispatch.control("把猎人叫回来。"));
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
        game.submit("先派人砍树，再派人挖矿");
        game.choose(civic("wood"));
        assertTrue(game.actions.isEmpty());
        game.choose(civic("ore"));
        assertEquals(List.of("wood"), game.actions);
        game.receipt(AdvisorDispatch.Result.ADVANCE, "已接收伐木工单");
        assertEquals(List.of("wood", "ore"), game.actions);
        game.receipt(AdvisorDispatch.Result.ADVANCE, "已接收采矿工单");
        assertEquals(List.of("第 1 步 已接收伐木工单\n第 2 步 已接收采矿工单"), game.narrations);
    }

    @Test void invalidSecondSelectionSendsNoFirstStep() {
        var game = new Game();
        game.submit("先派人砍树，再派人挖矿");
        assertTrue(game.dispatch.checkingTurn());
        game.choose(civic("wood"));
        assertTrue(game.dispatch.checkingTurn());
        game.choose(civic("farm"));
        assertFalse(game.dispatch.checkingTurn());
        assertTrue(game.actions.isEmpty());
        assertTrue(game.answers.getFirst().contains("本轮没有下令"));
    }

    @Test void stagedLocationCannotBeDroppedAndAnUncaptionedPhotoStaysReadOnly() {
        var game = new Game();
        var site = new CivicArea("PHOTO", 12, 35, 12, 35);
        var photo = new PhotoAttachment(new byte[0], "photo.png", null);
        game.dispatch.submit(game.turn("在照片里挖矿", site, List.of(photo)));
        game.choose(civic("ore"));
        assertTrue(game.actions.isEmpty());
        assertTrue(game.answers.getFirst().contains("按原位置核对"));
        game.dispatch.submit(game.turn("", site, List.of(photo)));
        game.drain();
        assertTrue(game.models.isEmpty());
        assertTrue(game.answers.getLast().contains("只发了照片"));
    }

    @Test void missingAttachmentCannotBeInventedOrDispatchAnything() {
        var game = new Game();
        game.submit("派人去我这张照片里的位置挖矿");
        game.drain();
        assertTrue(game.models.isEmpty() && game.actions.isEmpty());
        assertTrue(game.reports.getFirst().contains("没收到照片"));
    }

    @Test void retiredSelectionAndSplitCityConstraintsCannotBeLost() {
        for (String text : List.of("请在我圈起来的地里砍树", "派人去圈里挖矿", "请在选区内收割")) {
            var game = new Game();
            game.dispatch.submit(game.turn(text, new CivicArea("POINT", 12, 35, 12, 35), List.of()));
            game.drain();
            assertTrue(game.models.isEmpty() && game.actions.isEmpty(), text);
            assertTrue(game.reports.getFirst().contains("圈地功能已取消"));
        }
        var game = new Game();
        game.submit("王城，先派人砍树，再暂停开拓");
        game.drain();
        assertTrue(game.models.isEmpty() && game.actions.isEmpty());
        assertTrue(game.answers.getFirst().contains("分开"));
    }

    @Test void withdrawalKeepsAnInFlightReceiptAndStopsLaterSteps() {
        var game = new Game();
        game.submit("先派人砍树，再派人挖矿");
        game.choose(civic("wood"));
        game.choose(civic("ore"));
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
        game.choose(civic("wood"));
        game.choose(civic("ore"));
        game.receipt(AdvisorDispatch.Result.CONFIRMATION, "正在等待确认");
        assertEquals(List.of("wood"), game.actions);
        assertTrue(game.narrations.getFirst().contains("后续步骤尚未提交"));
        game.enabled = false;
        game.submit("派人挖矿");
        game.choose(civic("ore"));
        assertEquals(List.of("wood"), game.actions);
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
        final List<String> answers = new ArrayList<>();
        final ArrayDeque<Runnable> tasks = new ArrayDeque<>();
        final ArrayDeque<CompletableFuture<String>> models = new ArrayDeque<>();
        final ArrayDeque<CompletableFuture<AdvisorDispatch.Receipt>> receipts = new ArrayDeque<>();
        final List<String> actions = new ArrayList<>();
        final List<String> narrations = new ArrayList<>();
        final List<String> reports = new ArrayList<>();
        final AdvisorDispatch dispatch = new AdvisorDispatch(this, this, prompt -> {
            assertFalse(prompt.isEmpty());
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
                    List.of(new FunctionIntentBinding.Named(1, "王城")), List.of(), identity.day());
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
        @Override public void record(AdvisorDispatch.Turn turn) {}
        @Override public void report(String text, boolean clearWaiting) {
            if (!text.isEmpty()) reports.add(text);
        }
        @Override public boolean writesEnabled() { return enabled; }
        @Override public void begin(AdvisorDispatch.Turn turn) {}
        @Override public String control(AdvisorDispatch.Control control, AdvisorDispatch.Turn turn) { return ""; }
        @Override public CompletableFuture<AdvisorDispatch.Receipt> dispatch(
                AdvisorDispatch.Turn turn, String clause, FunctionIntentBinding.Bound action) {
            actions.add(action.intent().argument("action"));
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
