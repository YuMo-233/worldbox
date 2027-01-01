package com.yumo233.worldbox.advisor;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import org.junit.jupiter.api.Test;
import com.yumo233.worldbox.client.ui.LandInspection;
import com.yumo233.worldbox.net.SimSnapshot;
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
