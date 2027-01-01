package com.yumo233.worldbox.advisor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.yumo233.worldbox.build.MineWorks;
import com.yumo233.worldbox.entity.MineSurvey;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.CivicArea;
import com.yumo233.worldbox.sim.CivicJob;
import com.yumo233.worldbox.sim.ColonySurvey;
import com.yumo233.worldbox.sim.DevelopmentFocus;
import com.yumo233.worldbox.sim.SimTerrain;
import com.yumo233.worldbox.sim.internal.SandboxSim;
import org.junit.jupiter.api.Test;

class TrialFactsTest {
    @Test
    void autoReturnsServerLandingAndCostsWithoutDispatch() {
        SandboxSim sim = world((x, z) -> true);
        City city = sim.cities().iterator().next();
        var candidate = sim.surveyColonyCandidates(city.polityId, city.id, ColonySurvey.Preference.ANY)
                .candidates().getFirst();
        var point = candidate.landing();
        String reply = TrialFacts.query(null, sim, city, -1, -1, "auto");

        assertTrue(reply.startsWith(point.x() + "," + point.z() + "\n开拓预览"), reply);
        assertEquals(reply, TrialFacts.query(null, sim, city, point.x(), point.z(), "auto"));
        assertTrue(reply.contains(candidate.migrants() + " 名居民"), reply);
        assertTrue(reply.contains("携粮 " + candidate.food() + " 份"), reply);
        assertTrue(reply.contains(candidate.escort() + " 名护卫"), reply);
        assertTrue(reply.contains("陆路 " + candidate.steps() + " 格"), reply);
        assertEquals(1000, city.food);
        assertTrue(sim.armies().isEmpty());
    }

    @Test
    void costsExplainBlockerAndAutoRefusesEmptyOrShiftedLanding() {
        SandboxSim sim = world((x, z) -> x != 208 || z != 128);
        City city = sim.cities().iterator().next();
        var shifted = assertThrows(IllegalArgumentException.class,
                () -> TrialFacts.query(null, sim, city, 208, 128, "auto"));
        assertTrue(shifted.getMessage().contains("无法按原址开拓"), shifted.getMessage());

        city.food = 0;
        String consultation = TrialFacts.query(null, sim, city, -1, -1, "colony");
        assertTrue(consultation.contains("携粮 150 份"), consultation);
        assertTrue(consultation.contains("库存 0，还差"), consultation);
        var blocked = assertThrows(IllegalArgumentException.class,
                () -> TrialFacts.query(null, sim, city, -1, -1, "auto"));
        assertTrue(blocked.getMessage().contains("库存 0，还差"), blocked.getMessage());
        assertTrue(sim.armies().isEmpty());
    }

    @Test
    void researchReportsCurrentDirectionAndActualAccelerationInputs() {
        SandboxSim sim = world((x, z) -> true);
        City city = sim.cities().iterator().next();
        sim.setTechFoodThreshold(73);
        city.tech = 19;
        city.developmentFocus = DevelopmentFocus.RESEARCH;
        city.coal = 2;
        city.iron = 3;
        city.diamond = 1;

        String reply = TrialFacts.query(null, sim, city, -1, -1, "research");
        assertTrue(reply.contains("19/73 点，发展方向为「科技」"), reply);
        assertTrue(reply.contains("400 份种粮后再有 200 份余粮"), reply);
        assertTrue(reply.contains("煤 2、铁 3、钻石 1"), reply);
        assertTrue(reply.contains("实收和实猎入库"), reply);
        assertFalse(reply.contains("10%"), reply);
        assertEquals(19, city.tech);
        assertEquals(1000, city.food);
        assertEquals(1, city.diamond);
    }

    @Test
    void workShowsReturningMaterialSeparatelyFromDepositsAndConstruction() {
        SandboxSim sim = world((x, z) -> true);
        City city = sim.cities().iterator().next();
        var book = sim.civic();
        var matter = book.post(city, CivicJob.Kind.ORE, new CivicArea("POINT", 141, 128, 141, 128), false, false);
        matter.amount = 2;
        matter.item = "IRON";
        matter.x = 141;
        matter.z = 128;
        book.change(matter, CivicJob.Stage.RETURNING, "");
        book.town(city.id).grain = 4;
        book.town(city.id).game = 6;
        var mine = book.sites.addMine(city.id, city.polityId, 141, 128, 143, 61, 128, 1);
        mine.paid = true;
        mine.progress = 7;

        String reply = TrialFacts.query(null, sim, city, -1, -1, "work");
        assertTrue(reply.contains("实际入库田粮 4、猎获 6"), reply);
        assertTrue(reply.contains("携带 2 份铁返城，尚未交清"), reply);
        assertTrue(reply.contains("工单 1 单"), reply);
        assertTrue(reply.contains("矿场 #" + mine.id), reply);
        assertTrue(reply.contains("已放置 7 格方块"), reply);
        assertEquals(2, matter.amount);
        assertEquals(7, mine.progress);
    }

    @Test
    void mineConstructionLineBindsBaseDirectionAndCosts() {
        String[] openings = {"北", "东", "南", "西"};
        for (int turn = 0; turn < openings.length; turn++) {
            var site = new MineSurvey.Site(true, "勘察记录", 141, 128, 143, 61, 128, turn);
            assertEquals("矿场建造预览。绑定露头（141，128），工棚基座（143，61，128），开口朝"
                    + openings[turn] + "。需要木材 " + MineWorks.WOOD_COST + " 份、石料 "
                    + MineWorks.STONE_COST + " 份。", TrialFacts.mineConstructionLine(site));
        }
    }

    private static SandboxSim world(SimTerrain terrain) {
        SandboxSim sim = new SandboxSim(20261206L, 256, terrain);
        sim.setTrialFrontier(true);
        int polity = sim.foundPolity("测", 0xFF00FF00);
        sim.foundCityForce(polity, 128, 128, 200, "母城");
        sim.setSettleMinDistance(60);
        City city = sim.cities().iterator().next();
        city.troops = 20;
        city.food = 1000;
        return sim;
    }
}
