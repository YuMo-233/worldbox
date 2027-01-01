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
        assertTrue(facts.contains("能吃6整天，余16粮"));
        assertTrue(facts.contains("留种需要160粮"));
        assertTrue(TrialDialogue.grounded(facts, "不算新收成，够吃6整天。"));
        assertTrue(TrialDialogue.grounded(facts, "目前存粮 400，够吃 6 天。"));
        assertFalse(TrialDialogue.grounded(facts, "目前存粮 160，够吃 6 天。"));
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

    @Test void usesOnlyOwnCompletedDaysAndNeverCallsMissingDataZero() {
        var city = new CityTrend(2, "南城", List.of(
                new CityTrend.Day(1, 80, 336, 8, 0, 64, List.of()),
                new CityTrend.Day(2, 80, 400, 8, 128, 64, List.of()),
                new CityTrend.Day(3, 80, 648, 8, 312, 64, List.of())));
        var result = new CityTrendPayload.Result(CityTrendPayload.Status.OK, 1, List.of(city), false);
        String ledger = TrialDialogue.ledger(result, 1, 2, 2);
        assertTrue(ledger.contains("实际收粮128，实际消耗64") && ledger.contains("平均每天约收64、吃64"));
        assertFalse(ledger.contains("312"));
        assertEquals("", TrialDialogue.ledger(result, 1, 2, 0));
        assertEquals("", TrialDialogue.ledger(result, 2, 2, 2));
        assertEquals("", TrialDialogue.ledger(result, 1, 1, 2));
        assertEquals("", TrialDialogue.ledger(null, 1, 2, 2));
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
