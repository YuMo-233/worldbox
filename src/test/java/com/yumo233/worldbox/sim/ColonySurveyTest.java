package com.yumo233.worldbox.sim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.yumo233.worldbox.sim.ColonySurvey.Point;
import com.yumo233.worldbox.sim.ColonySurvey.Preference;
import com.yumo233.worldbox.sim.internal.SandboxSim;
import org.junit.jupiter.api.Test;

class ColonySurveyTest {
    @Test
    void exactPointUsesTheSameDetourAndCostsAsDispatch() {
        SandboxSim sim = world((x, z) -> x != 160 || z == 132);
        City home = sim.cities().iterator().next();
        int troops = home.troops;
        int food = home.food;
        int population = home.population;

        var survey = sim.surveyColonySite(home.polityId, 208, 128);
        assertEquals("", survey.reason());
        var preview = survey.candidates().getFirst();
        assertEquals(new Point(128, 128), preview.route().getFirst());
        assertEquals(new Point(208, 128), preview.route().getLast());
        assertTrue(preview.route().contains(new Point(160, 132)));
        assertTrue(preview.steps() > 80);
        assertEquals(preview.steps() + 1, preview.route().size());
        assertEquals(troops, home.troops);
        assertEquals(food, home.food);
        assertEquals(population, home.population);
        assertTrue(sim.armies().isEmpty());

        var dispatched = sim.orderColony(home.polityId, 208, 128);
        assertTrue(dispatched.success(), dispatched.reason());
        assertEquals(preview.cityId(), dispatched.sourceCityId());
        assertEquals(preview.landing(), new Point(dispatched.x(), dispatched.z()));
        assertEquals(preview.steps(), dispatched.distance());
        assertEquals(preview.migrants(), dispatched.population());
        assertEquals(preview.food(), dispatched.food());
        assertEquals(preview.escort(), dispatched.escortStrength());
        assertEquals(preview.garrisonLeft(), home.troops);
    }

    @Test
    void eastAndWoodlandConstrainTheSearchBeforeResultsAreLimited() {
        SandboxSim sim = world(new SimTerrain() {
            @Override public boolean isSettleable(int x, int z) { return true; }
            @Override public SiteResources siteResources(int x, int z) {
                return x < 60 ? new SiteResources(-1, 60, 0) : SiteResources.NONE;
            }
        });
        City home = sim.cities().iterator().next();
        var east = sim.surveyColonyCandidates(home.polityId, home.id, Preference.EAST);
        var woodland = sim.surveyColonyCandidates(home.polityId, home.id, Preference.WOODLAND);

        assertEquals(ColonySurvey.CANDIDATE_LIMIT, east.candidates().size(), east.reason());
        assertTrue(east.candidates().stream().allMatch(c -> c.landing().x() > home.x));
        assertEquals(ColonySurvey.CANDIDATE_LIMIT, woodland.candidates().size(), woodland.reason());
        assertTrue(woodland.candidates().stream().allMatch(c -> c.landing().x() < 60 && c.woodlandPercent() == 60));
        assertTrue(sim.armies().isEmpty());
    }

    @Test
    void unreachablePointAndEmptyPreferenceHaveAnExplicitReason() {
        SandboxSim sim = world((x, z) -> x != 160);
        City home = sim.cities().iterator().next();
        var unreachable = sim.surveyColonySite(home.polityId, 208, 128);
        var woodland = sim.surveyColonyCandidates(home.polityId, home.id, Preference.WOODLAND);
        assertTrue(unreachable.candidates().isEmpty());
        assertTrue(unreachable.reason().contains("陆路"));
        assertFalse(sim.orderColony(home.polityId, 208, 128).success());
        assertTrue(woodland.candidates().isEmpty());
        assertTrue(woodland.reason().contains("林地"));
    }

    private static SandboxSim world(SimTerrain terrain) {
        SandboxSim sim = new SandboxSim(20261206L, 256, terrain);
        int polity = sim.foundPolity("测", 0xFF00FF00);
        sim.foundCityForce(polity, 128, 128, 200, "母城");
        sim.setSettleMinDistance(60);
        City home = sim.cities().iterator().next();
        home.troops = 20;
        home.food = 1000;
        return sim;
    }
}
