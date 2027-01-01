package com.yumo233.worldbox.advisor;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import org.junit.jupiter.api.Test;
import com.yumo233.worldbox.client.ui.LandInspection;
import com.yumo233.worldbox.net.CityTrendPayload;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.sim.CityTrend;
import com.yumo233.worldbox.sim.SiteResources;
import com.yumo233.yumoai.core.YumoAiHistory;

class TrialDialogueTest {
    @Test void questionIsLastAndEarlierTextCannotBecomeCurrentFacts() {
        var previous = TrialDialogue.history(List.of(new YumoAiHistory.Entry(true, "咱们先干什么？"),
                new YumoAiHistory.Entry(false, "昨天有272粮。")));
        String prompt = TrialDialogue.prompt(previous, "幸福53，存粮143", "那大伙过得怎么样？");
        assertTrue(prompt.contains("昨天有272粮"));
        assertTrue(prompt.endsWith("那大伙过得怎么样？"));
        assertFalse(TrialDialogue.grounded("幸福53，存粮143", "现在有272粮。"));
        assertFalse(TrialDialogue.grounded("幸福53，存粮143", "已经派人种地。"));
        assertTrue(TrialDialogue.grounded("幸福53，存粮143", "幸福53，先看看这轮收成。"));
    }

    @Test void distinguishesReserveFromHungerAndFutureFromPast() {
        var city = new SimSnapshot.CityInfo(1, 1, "南城", 21, 40, 80, 143, 8, 53, 0, 2, 2, 5);
        String facts = TrialDialogue.city(city);
        assertTrue(facts.contains("幸福53"));
        assertTrue(facts.contains("每日消耗64"));
        assertTrue(facts.contains("若到日结"));
        assertFalse(facts.contains("断粮"));
    }

    @Test void separatesDailyNeedsSeedReserveAndConfirmation() {
        var city = new SimSnapshot.CityInfo(1, 1, "南城", 21, 40, 80, 400, 8, 50, 0, 2, 2, 5);
        String facts = TrialDialogue.city(city);
        assertTrue(facts.contains("能吃6整天"));
        assertTrue(facts.contains("留种需要160粮"));
        assertTrue(facts.contains("至少有224粮才能在扣掉口粮后仍够留种"));
        String example = "按你说的量，够吃一天。吃完不够留种，也不会因此扣幸福。";
        assertFalse(TrialDialogue.grounded(facts, example));
        assertTrue(TrialDialogue.grounded(facts + TrialDialogue.estimate(city, "只有一百粮"), example));
        assertTrue(TrialDialogue.grounded(facts, "不算新收成，够吃6整天。"));
        assertTrue(TrialDialogue.grounded(facts, "目前存粮 400，够吃 6 天。"));
        assertFalse(TrialDialogue.grounded(facts, "目前存粮 160，够吃 6 天。"));
        assertFalse(TrialDialogue.grounded(facts, "留种线为224粮。"));
        assertTrue(TrialDialogue.grounded(facts, "留种线是160粮。"));
        assertFalse(TrialDialogue.grounded(facts, "立刻执行守城令。"));
        assertFalse(TrialDialogue.grounded(facts, "幸福值卡在50点涨不上去。"));
        assertFalse(TrialDialogue.grounded(facts, "尚未达到留种标准。"));
        assertFalse(TrialDialogue.grounded(facts, "已确认将南城的城策从扩张改为守城。"));
        assertFalse(TrialDialogue.grounded(facts, "**已 确 认**"));
    }

    @Test void adviceCannotInventFoodOrPromiseTheNextHarvest() {
        String facts = "本地食物只来自麦田收割和狩猎入库。下次收获时间和数量未知。";
        assertFalse(TrialDialogue.grounded(facts, "建议派人去采集野果。"));
        assertFalse(TrialDialogue.grounded(facts, "肯定赶得上收成。"));
        assertTrue(TrialDialogue.grounded(facts, "还不知道下批麦子何时成熟，先看有没有熟麦可收。"));
    }

    @Test void validatesMeaningOfKnownGrainNumbers() {
        var city = new SimSnapshot.CityInfo(1, 1, "南城", 21, 40, 80, 196, 8, 50, 0, 2, 2, 5);
        String facts = TrialDialogue.city(city);
        assertTrue(TrialDialogue.grounded(facts, "粮食库存是196，留种线是160粮。"));
        assertTrue(TrialDialogue.grounded(facts, "日结前至少有224粮，才能吃完还够留种。"));
        assertFalse(TrialDialogue.grounded(facts, "粮食库存是160。"));
        assertFalse(TrialDialogue.grounded(facts, "留种线是196粮。"));
        assertFalse(TrialDialogue.grounded(facts, "日结前至少有160粮，才能吃完还够留种。"));
        assertFalse(TrialDialogue.grounded(facts, "每天吃196粮。"));
    }

    @Test void topicalFallbackUsesOnlyTheFirstTwoVerifiedSentences() {
        String facts = "地表有铁矿。到矿点的路还没查清。随队记录详情。";
        assertEquals("地表有铁矿。到矿点的路还没查清。", TrialDialogue.fallback("mine", facts));
        assertEquals("这次还没查到科研进度。", TrialDialogue.fallback("research", ""));
        assertEquals("矿点情况尚未核实。", TrialDialogue.fallback("mine", "矿点情况尚未核实"));
    }

    @Test void rejectsUnsupportedResearchMiningAndSowingClaims() {
        assertFalse(TrialDialogue.grounded("当前科技点2。", "再研究就能解锁科技树。"));
        assertFalse(TrialDialogue.grounded("当前科技点2。", "可以建造研究院提升科研。"));
        assertTrue(TrialDialogue.grounded("当前科技点2。", "目前不能解锁科技树。"));
        assertFalse(TrialDialogue.grounded("矿点只讨论矿物。", "建议先开田。"));
        assertFalse(TrialDialogue.grounded("查到露天铁矿。", "建议建造矿井。"));
        assertFalse(TrialDialogue.grounded("有空田可以补种。", "补种马上就能补充粮食。"));
        assertTrue(TrialDialogue.grounded("有空田可以补种。", "补种不能马上补粮，要等麦子成熟。"));
        assertFalse(TrialDialogue.grounded("地表有煤。", "我无法回答你的问题。"));
    }

    @Test void readingAConfirmationRequirementDoesNotSelectAnOlderReceipt() {
        var withdrawn = new TrialReceipts.View("改守城", TrialReceipts.State.WITHDRAWN, "");
        String facts = "现场仍需确认矿物和通路。";
        var checked = TrialReply.check(facts, "矿点还需现场核实，请先确认通路。", List.of(withdrawn), false);
        assertTrue(checked.issue().isEmpty());
        assertNull(checked.retry());
        assertFalse(TrialReply.check(facts, "【进度9】已撤回。", List.of(withdrawn), false).issue().isEmpty());
        assertTrue(TrialReply.check(facts, "守城已撤回。", List.of(withdrawn), false).issue().isEmpty());
    }

    @Test void usesOnlyOwnCompletedDaysAndNeverCallsMissingDataZero() {
        var city = new CityTrend(2, "南城", List.of(
                new CityTrend.Day(1, 80, 336, 8, 0, 64, List.of()),
                new CityTrend.Day(2, 80, 400, 8, 128, 64, List.of()),
                new CityTrend.Day(3, 80, 648, 8, 312, 64, List.of())));
        var result = new CityTrendPayload.Result(CityTrendPayload.Status.OK, 1, List.of(city), false);
        String ledger = TrialDialogue.ledger(result, 1, 2, 2);
        assertTrue(ledger.contains("实际收粮128，应扣口粮64") && ledger.contains("平均每天约收64、应扣64"));
        assertFalse(ledger.contains("312"));
        assertEquals("", TrialDialogue.ledger(result, 1, 2, 0));
        assertEquals("", TrialDialogue.ledger(result, 2, 2, 2));
        assertEquals("", TrialDialogue.ledger(result, 1, 1, 2));
        assertEquals("", TrialDialogue.ledger(null, 1, 2, 2));
        String trend = TrialDialogue.trend(result, 1, 2, 1);
        assertTrue(trend.contains("第 2 天") && trend.contains("产粮 128"));
        assertFalse(trend.contains("312") || trend.contains("336"));
        assertEquals("", TrialDialogue.trend(result, 2, 2, 1));
    }

    @Test void grainComparisonUsesTheClosingBalanceWithoutChangingTheSnapshot() {
        var c = new SimSnapshot.CityInfo(1, 1, "南城", 21, 40, 80, 400, 8, 50, 0, 2, 2, 5);
        var sample = TrialDialogue.estimate(c, "要是只有一百粮，够这八十口人吃一天吗？");
        assertTrue(sample.contains("够吃一天，余36粮，未达留种线，粮食项幸福不变"));
        assertFalse(TrialDialogue.grounded(sample, "够吃一天，但会因口粮不足扣掉两点幸福。"));
        assertTrue(TrialDialogue.grounded(sample, "够吃一天，余36粮，不扣幸福。"));
        assertTrue(TrialDialogue.estimate(c, "63 份粮").contains("缺1粮"));
        assertTrue(TrialDialogue.estimate(c, "64粮").contains("余0粮，未达留种线"));
        assertTrue(TrialDialogue.estimate(c, "224粮").contains("余160粮，够留种"));
        assertEquals("", TrialDialogue.estimate(c, "我有100粮还是120粮？"));
        assertEquals("", TrialDialogue.estimate(c, "-20粮"));
        assertEquals("", TrialDialogue.estimate(c, "八十口人"));
        assertEquals(400, c.food());
    }

    @Test void clockIsAutomaticAndSeedShortfallDoesNotImplyFamine() {
        String facts = TrialDialogue.clock(1) + "不足留种不等于断粮";
        assertTrue(TrialDialogue.clock(0).contains("继续游戏"));
        assertFalse(TrialDialogue.grounded(facts, "点 Dev 城即可推进一天。"));
        assertFalse(TrialDialogue.grounded(facts, "我会明天告诉你。"));
        assertFalse(TrialDialogue.grounded(facts, "若不足则断粮。"));
        assertTrue(TrialDialogue.grounded(facts, "等时钟走到明天，再问我收了多少就行。"));
    }

    @Test void distinguishesNearbyWaterFromConfirmedIrrigation() {
        var unknown = OptionalInt.empty();
        var reading = new LandInspection.Reading(15, 36, LandInspection.Terrain.GRASS,
                Optional.of(new SiteResources(3, 0, 0)), unknown, unknown, unknown, unknown);
        String ground = TrialDialogue.land(reading);
        assertTrue(ground.contains("草地"));
        assertTrue(ground.contains("约3格"));
        assertTrue(ground.contains("现场核实"));
        assertTrue(TrialDialogue.land(new LandInspection.Reading(2, 2, LandInspection.Terrain.WATER,
                Optional.empty(), unknown, unknown, unknown, unknown)).contains("不能在水面"));
    }
}
