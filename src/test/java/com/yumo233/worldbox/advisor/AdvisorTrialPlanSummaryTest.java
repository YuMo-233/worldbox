package com.yumo233.worldbox.advisor;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.sim.CityPolicy;

class AdvisorTrialPlanSummaryTest {
    @Test void showsBoundCityNamesRolesAndDirectionWithOriginalConditions() {
        var policy = new PlanConfirm.SetCityPolicy(List.of(23, 12), CityPolicy.DEFEND, 40, 35);
        assertEquals("把「河湾」（分城 #23，首都东南侧）、「松原」（首都 #12）的城策改成守城（第 40 天以后、兵至少 35）",
                AdvisorClient.trialPlanSummary(snapshot(), policy));
    }

    @Test void keepsUnknownTargetIdWithoutSubstitutingAnotherCity() {
        var policy = new PlanConfirm.SetCityPolicy(List.of(99), CityPolicy.MUSTER, 0, 0);
        assertEquals("把城市（#99）的城策改成征兵", AdvisorClient.trialPlanSummary(snapshot(), policy));
        assertEquals(policy.label(), AdvisorClient.trialPlanSummary(null, policy));
    }

    private static SimSnapshot snapshot() {
        var polity = new SimSnapshot.PolityInfo(1, "本国", 0, 12, 2, 60);
        var capital = new SimSnapshot.CityInfo(12, 1, "松原", 0, 0, 80, 200, 30, 70, 1, 1, 0, 5);
        var branch = new SimSnapshot.CityInfo(23, 1, "河湾", 25, 30, 80, 200, 30, 70, 1, 1, 0, 5);
        return new SimSnapshot(7, 1, 128, 0, SimSnapshot.SELECT_CITY, 12, true, true, true, true,
                List.of(polity), List.of(capital, branch), List.of());
    }
}
