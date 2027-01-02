package com.yumo233.worldbox.advisor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.yumo233.worldbox.build.MineWorks;
import com.yumo233.worldbox.entity.MineSurvey;
import com.yumo233.worldbox.net.AiActionResultPayload;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.CityPolicy;
import com.yumo233.worldbox.sim.CivicArea;
import com.yumo233.worldbox.sim.CivicFood;
import com.yumo233.worldbox.sim.CivicJob;
import com.yumo233.worldbox.sim.ColonySurvey;
import com.yumo233.worldbox.sim.DevelopmentFocus;
import com.yumo233.worldbox.sim.SimTerrain;
import com.yumo233.worldbox.sim.SiteResources;
import com.yumo233.worldbox.sim.internal.SandboxSim;
import java.util.List;
import java.util.Set;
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
    void sitesReturnsTwoExactAlternativesWithLocalResourcesWithoutDispatch() {
        SandboxSim sim = world(new SimTerrain() {
            @Override public boolean isSettleable(int x, int z) { return true; }

            @Override public SiteResources siteResources(int x, int z) {
                return new SiteResources(3, x % 100, z % 100);
            }
        });
        City city = sim.cities().iterator().next();
        var residents = List.copyOf(sim.residentsOf(city.id));
        String reply = TrialFacts.query(null, sim, city, -1, -1, TrialFacts.SITES);
        var points = TrialFacts.sitePoints(reply);

        assertEquals(Set.of("a", "b"), points.keySet(), reply);
        assertTrue(reply.length() <= AiActionResultPayload.MAX_MESSAGE_CHARS, reply);
        assertEquals(reply, AiActionService.trialReceipt(1, true, reply).message());
        assertTrue(reply.contains("矿物丰度是地形指标，并非真实矿点"), reply);
        for (var point : points.values()) {
            assertEquals("POINT", point.source());
            var candidate = sim.surveyColonySite(city.polityId, point.x0(), point.z0()).candidates().getFirst();
            assertEquals(city.id, candidate.cityId());
            assertEquals(new ColonySurvey.Point(point.x0(), point.z0()), candidate.landing());
            assertTrue(reply.contains("（" + point.x0() + "，" + point.z0() + "）迁民" + candidate.migrants()
                    + "、护卫" + candidate.escort() + "、携粮" + candidate.food() + "、留守" + candidate.garrisonLeft()
                    + "、陆路" + candidate.steps() + "格；水距3格、林地" + point.x0() % 100 + "%、矿物丰度"
                    + point.z0() % 100 + "%"), reply);
        }
        assertEquals(1000, city.food);
        assertEquals(20, city.troops);
        assertEquals(200, city.population);
        assertEquals(residents, sim.residentsOf(city.id));
        assertEquals(1, sim.cities().size());
        assertTrue(sim.armies().isEmpty());
        assertTrue(sim.missions(city.polityId).isEmpty());
        assertTrue(sim.civic().jobs().isEmpty());
    }

    @Test
    void sitesReportsMissingAlternativeAndRejectsSitesDispatchedByAnotherCity() {
        SandboxSim sim = new SandboxSim(20261206L, 256, (x, z) -> z == 128 && x >= 8 && x <= 128);
        sim.setTrialFrontier(true);
        sim.setSettleMinDistance(60);
        int owner = sim.foundPolity("测", 0xFF00FF00);
        City west = sim.city(sim.foundCityForce(owner, 8, 128, 200, "西城"));
        City east = sim.city(sim.foundCityForce(owner, 128, 128, 200, "东城"));
        west.food = east.food = 1000;
        west.troops = east.troops = 20;
        var eastSurvey = sim.surveyColonyCandidates(owner, east.id, ColonySurvey.Preference.ANY);
        assertEquals(new ColonySurvey.Point(68, 128), eastSurvey.candidates().getFirst().landing());
        assertEquals(west.id, sim.surveyColonySite(owner, 68, 128).candidates().getFirst().cityId());

        String westReply = TrialFacts.query(null, sim, west, -1, -1, TrialFacts.SITES);
        assertEquals(Set.of("a"), TrialFacts.sitePoints(westReply).keySet(), westReply);
        assertTrue(westReply.contains("B 未核实第二处原址"), westReply);
        String eastReply = TrialFacts.query(null, sim, east, -1, -1, TrialFacts.SITES);
        assertTrue(eastReply.contains("未核实能从所选母城"), eastReply);
        assertTrue(TrialFacts.sitePoints(eastReply).isEmpty());

        west.food = 0;
        String blocked = TrialFacts.query(null, sim, west, -1, -1, TrialFacts.SITES);
        assertTrue(blocked.contains("库存 0，还差"), blocked);
        assertTrue(TrialFacts.sitePoints(blocked).isEmpty());
        assertTrue(sim.armies().isEmpty());
        assertTrue(sim.missions(owner).isEmpty());
    }

    @Test
    void sitePointsRejectsAlteredAndIncompleteReplies() {
        SandboxSim sim = world((x, z) -> true);
        City city = sim.cities().iterator().next();
        String reply = TrialFacts.query(null, sim, city, -1, -1, TrialFacts.SITES);
        var rows = reply.lines().toList();
        assertEquals(Set.of("a", "b"), TrialFacts.sitePoints(reply).keySet(), reply);
        assertTrue(TrialFacts.sitePoints(String.join("\n", rows.subList(0, 3))).isEmpty());
        assertTrue(TrialFacts.sitePoints(reply.replace("B（", "A（")).isEmpty());
        assertTrue(TrialFacts.sitePoints(reply.replace(rows.get(2), "B" + rows.get(1).substring(1))).isEmpty());
        assertTrue(TrialFacts.sitePoints(reply.replaceFirst("母城 #[0-9]+", "母城 #2147483648")).isEmpty());
        assertTrue(TrialFacts.sitePoints(reply.replaceFirst("A（[0-9]+，", "A（2147483648，")).isEmpty());
        assertTrue(TrialFacts.sitePoints(reply.replaceFirst("A（[0-9]+，", "A（-1，")).isEmpty());
        assertTrue(TrialFacts.sitePoints(reply.replace("矿物丰度0%", "矿物丰度101%")).isEmpty());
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
    void workKeepsLocalWaitingDepositsCargoAndMineWithinReceiptLimit() {
        SandboxSim sim = world((x, z) -> true);
        City city = sim.cities().iterator().next();
        City other = sim.city(sim.foundCityForce(city.polityId, 200, 128, 30, "分城"));
        city.policy = CityPolicy.MUSTER;
        other.policy = CityPolicy.DEFEND;
        var book = sim.civic();
        book.manage(city).grain = 4;
        book.town(city.id).game = 6;
        book.manage(other).grain = 91;
        book.sites.waitFor(city.id, city.polityId, 7, "harvest");
        book.sites.waitFor(other.id, other.polityId, 8, "farm");
        book.putHuntCargo(new CivicFood.HuntCargo(city.id, city.polityId, 7, 5, false));
        book.putHuntCargo(new CivicFood.HuntCargo(other.id, other.polityId, 8, 50, false));
        var returning = book.post(city, CivicJob.Kind.STONE, CivicArea.near(city), false, false);
        returning.item = "STONE";
        returning.amount = 2;
        book.change(returning, CivicJob.Stage.RETURNING, "");
        book.post(other, CivicJob.Kind.ORE, CivicArea.near(other), false, false);
        var mine = book.sites.addMine(city.id, city.polityId, 141, 128, 143, 61, 128, 1);
        mine.issue = "工棚施工格被其他方块占用，等待清理。";
        for (int i = 0; i < 3; i++) {
            var job = book.post(city, CivicJob.Kind.WOOD, CivicArea.near(city), false, false);
            book.retry(job, "木料详情".repeat(80));
        }
        book.sites.addMine(other.id, other.polityId, 200, 131, 201, 61, 131, 0);

        String reply = TrialFacts.query(null, sim, city, -1, -1, "work");
        assertTrue(reply.length() <= AiActionResultPayload.MAX_MESSAGE_CHARS, reply);
        assertEquals(reply, AiActionService.trialReceipt(1, true, reply).message());
        assertTrue(reply.endsWith("…"), reply);
        assertTrue(reply.startsWith("母城存粮 1000 份，日耗 " + CivicFood.dailyNeed(city) + " 份。"), reply);
        assertTrue(reply.contains("待办收割。等原猎人交清猎获后再登记。"), reply);
        assertTrue(reply.contains("实际入库田粮 4、猎获 6"), reply);
        assertTrue(reply.contains("带 5 份猎获回城，尚未入库"), reply);
        assertTrue(reply.contains("工单 4 单，其中 1 单携货待交仓"), reply);
        assertTrue(reply.contains("携带 2 份石料返城，尚未交清"), reply);
        assertTrue(reply.contains("本城矿场 1 处"), reply);
        assertTrue(reply.contains(mine.issue), reply);
        assertFalse(reply.contains("田粮 91"), reply);
        assertFalse(reply.contains("50 份猎获"), reply);
        assertFalse(reply.contains("待办播种"), reply);
        assertFalse(reply.contains("200，131"), reply);

        book.clearHuntCargo(city.id);
        book.sites.markDelivered(city.id, city.polityId, 7);
        String delivered = TrialFacts.query(null, sim, city, -1, -1, "work");
        assertTrue(delivered.contains("原猎人已交清猎获，等农务登记"), delivered);
        assertFalse(delivered.contains("带 5 份猎获回城"), delivered);
    }

    @Test
    void workShowsLocalRestrictionsAndNationalExpansionBeforeJobDetails() {
        SandboxSim sim = world((x, z) -> true);
        City city = sim.cities().iterator().next();
        City other = sim.city(sim.foundCityForce(city.polityId, 200, 128, 30, "分城"));
        sim.civic().manage(city).stopWood = true;
        sim.civic().manage(other).stopOre = true;
        sim.polity(city.polityId).expansionPaused = true;

        String reply = TrialFacts.query(null, sim, city, -1, -1, "work");
        assertTrue(reply.contains("本城禁令。停伐生效，停采未启用"), reply);
        assertTrue(reply.contains("全国开拓已暂停"), reply);
        String otherReply = TrialFacts.query(null, sim, other, -1, -1, "work");
        assertTrue(otherReply.contains("本城禁令。停伐未启用，停采生效"), otherReply);
        assertTrue(otherReply.contains("全国开拓已暂停"), otherReply);
    }

    @Test
    void workUsesCurrentBoundMiningJobRatherThanAnOldMineIssue() {
        SandboxSim sim = world((x, z) -> true);
        City city = sim.cities().iterator().next();
        var book = sim.civic();
        var mine = book.sites.addMine(city.id, city.polityId, 141, 128, 143, 61, 128, 1);
        mine.paid = mine.complete = true;
        mine.progress = 7;
        var job = book.post(city, CivicJob.Kind.ORE, new CivicArea("POINT", 141, 128, 141, 128), true, true);
        mine.jobId = job.id;
        mine.issue = "#" + job.id + " 已登记，待核实工地和人手。";
        book.retry(job, "等待矿道通行。");

        String blocked = TrialFacts.query(null, sim, city, -1, -1, "work");
        assertTrue(blocked.contains("工棚已建成，采矿工单 #" + job.id + " 暂时受阻"), blocked);
        assertTrue(blocked.contains("等待矿道通行"), blocked);
        assertTrue(book.claim(job, 7));
        String assigned = TrialFacts.query(null, sim, city, -1, -1, "work");
        assertTrue(assigned.contains("工棚已建成，采矿工单 #" + job.id + " 已派工"), assigned);
        assertFalse(assigned.contains("待核实工地和人手"), assigned);
        book.close(job, true, "已交回矿料。");
        String finished = TrialFacts.query(null, sim, city, -1, -1, "work");
        assertTrue(finished.contains("工棚已建成，暂无关联采矿工单"), finished);
        assertFalse(finished.contains("已派工"), finished);
        assertEquals(job.id, mine.jobId);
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
