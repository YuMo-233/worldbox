package com.yumo233.worldbox.advisor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import com.yumo233.worldbox.entity.MineSurvey;
import com.yumo233.worldbox.net.AiActionPayload;
import com.yumo233.worldbox.net.SimSnapshot.CityInfo;
import com.yumo233.worldbox.sim.CivicArea;
import com.yumo233.worldbox.sim.internal.SandboxSim;
import org.junit.jupiter.api.Test;

class TrialOfficeTest {
    private static final PlanBinding.Scope SCOPE = new PlanBinding.Scope(2, new Object(), 9, 3);
    private static final CityInfo CITY = new CityInfo(7, 9, "母城", 128, 128, 200, 1000, 20, 70, 0, 1, 0, 12);

    @Test
    void buildTicketPreservesTheMineSurveyAndFreezesTheMarkedOutcrop() {
        var site = new MineSurvey.Site(true, "勘察记录", 141, 128, 143, 61, 128, 1);
        String reply = TrialFacts.mineConstructionLine(site) + "\n当前库存木材 2 份、石料 3 份。";
        var packet = AiActionService.trialReceipt(1, true, reply);
        var plan = TrialOffice.preview(SCOPE, CITY, point(141, 128), "build_mine", packet.message());
        var command = PlanConfirm.commands(plan).getFirst();

        assertEquals(List.of("3", "9", AiActionService.KIND_BUILD_MINE, "3", "9", "7", "141", "128",
                "build_mine", reply), TrialTickets.envelope(SCOPE, command));
        assertTrue(plan.label().contains("开口朝东"));
        assertEquals("城 #7 建矿场（141，128）", TrialOffice.cardTitle(plan, plan.label()));
        assertTrue(plan.label().contains("#7"));
        assertThrows(IllegalArgumentException.class,
                () -> TrialOffice.preview(SCOPE, CITY, point(142, 128), "build_mine", reply));
        assertThrows(IllegalArgumentException.class,
                () -> TrialOffice.preview(SCOPE, CITY, null, "build_mine", reply));
    }

    @Test
    void autoTicketUsesRealLandingAndMotherCityWhileLeavingNameToTheGame() {
        var sim = new SandboxSim(20261206L, 256, (x, z) -> true);
        sim.setTrialFrontier(true);
        int polity = sim.foundPolity("测", 0xFF00FF00);
        sim.foundCityForce(polity, 128, 128, 200, "母城");
        sim.setSettleMinDistance(60);
        var home = sim.cities().iterator().next();
        home.troops = 20;
        home.food = 1000;
        var city = new CityInfo(home.id, polity, home.name, 128, 128, 200, 1000, 20, 70, 0, 1, 0, 12);
        var scope = new PlanBinding.Scope(2, new Object(), polity, 3);
        String survey = TrialFacts.query(null, sim, home, -1, -1, "auto");
        var packet = AiActionService.trialReceipt(1, true, survey);
        var plan = TrialOffice.preview(scope, city, null, "auto", packet.message());
        String[] landing = survey.split("\n", 2)[0].split(",");
        var args = List.of(landing[0], landing[1], "", Integer.toString(home.id), survey);

        assertEquals(args, plan.orders().getFirst().args());
        assertEquals(plan, TrialOffice.preview(scope, city,
                point(Integer.parseInt(landing[0]), Integer.parseInt(landing[1])), "auto", packet.message()));
        assertEquals(List.of("3", Integer.toString(polity), AiActionService.KIND_SETTLE,
                landing[0], landing[1], "", Integer.toString(home.id), survey),
                TrialTickets.envelope(scope, PlanConfirm.commands(plan).getFirst()));
        assertTrue(AiActionService.settlementWitness(sim, polity, args).getAsBoolean());
        assertThrows(IllegalArgumentException.class, () -> AiActionService.settlementWitness(sim, polity,
                List.of(landing[0], landing[1], "", Integer.toString(home.id + 1), survey)));
        assertThrows(IllegalArgumentException.class, () -> AiActionService.settlementWitness(sim, polity,
                List.of(landing[0], landing[1], "", Integer.toString(home.id), survey + "追加内容")));
        assertTrue(plan.label().contains("母城 #" + home.id));
        assertEquals("母城 #" + home.id + " 开拓（" + landing[0] + "，" + landing[1] + "）",
                TrialOffice.cardTitle(plan, plan.label()));
    }

    @Test
    void rejectsMalformedOverflowingOrShiftedColonyCoordinates() {
        String preview = "\n开拓预览。由「母城」前往（10，20）。";
        for (String invalid : List.of("10,", "-1,20", "2147483648,20", "1,99999999999", "01,20")) {
            assertThrows(IllegalArgumentException.class,
                    () -> TrialOffice.preview(SCOPE, CITY, null, "auto", invalid + preview), invalid);
        }
        assertThrows(IllegalArgumentException.class,
                () -> TrialOffice.preview(SCOPE, CITY, null, "auto", "10,20"));
        assertThrows(IllegalArgumentException.class,
                () -> TrialOffice.preview(SCOPE, CITY, null, "auto", "10,20\n当前开拓受阻。"));
        assertThrows(IllegalArgumentException.class,
                () -> TrialOffice.preview(SCOPE, CITY, point(11, 20), "auto", "10,20" + preview));
    }

    @Test
    void enforcesArgumentLimitWithoutTruncatingTheWitness() {
        String head = "10,20\n开拓预览。";
        String limit = head + "田".repeat(AiActionPayload.MAX_ARG_CHARS - head.length());
        assertEquals(limit, TrialOffice.preview(SCOPE, CITY, null, "auto", limit).orders().getFirst().args().getLast());
        assertThrows(IllegalArgumentException.class,
                () -> TrialOffice.preview(SCOPE, CITY, null, "auto", limit + "地"));
        var truncated = AiActionService.trialReceipt(1, true, limit + "地".repeat(60));
        assertTrue(truncated.message().endsWith("…"));
        assertThrows(IllegalArgumentException.class,
                () -> TrialOffice.preview(SCOPE, CITY, null, "auto", truncated.message()));
    }

    @Test
    void invalidCityOrPointCannotTurnIntoARealmOrUnpinnedOrder() {
        assertEquals(List.of("3", "9", "7", "-1", "-1", "auto"), TrialOffice.args(SCOPE, 7, null, "auto"));
        assertEquals(List.of("3", "9", "7", "0", "0", "auto"), TrialOffice.args(SCOPE, 7, point(0, 0), "auto"));
        assertThrows(IllegalArgumentException.class, () -> TrialOffice.args(SCOPE, 7, point(-1, -1), "auto"));
        assertThrows(IllegalArgumentException.class,
                () -> TrialOffice.args(SCOPE, 7, new CivicArea("BOX", 0, 0, 1, 1), "auto"));
        assertThrows(IllegalArgumentException.class, () -> TrialOffice.args(SCOPE, 0, null, "research"));
        var other = new PlanBinding.Scope(2, new Object(), 10, 3);
        assertEquals("请指定一座有居民的本国城市。",
                TrialOffice.plan(other, CITY, null, "research", () -> true, null).join().message());
        assertEquals("操作已过期。", TrialOffice.plan(SCOPE, CITY, null, "auto", () -> false, null).join().message());
        assertEquals("请先在地图上点一处矿脉露头。",
                TrialOffice.plan(SCOPE, CITY, null, "build_mine", () -> true, null).join().message());
    }

    @Test
    void readOnlyQueriesKeepTheirCityPointAndTopic() {
        assertEquals(List.of("3", "9", "7", "-1", "-1", "work"), TrialOffice.args(SCOPE, 7, null, "work"));
        assertEquals(List.of("3", "9", "7", "141", "128", "mine"),
                TrialOffice.args(SCOPE, 7, point(141, 128), "mine"));
    }

    @Test
    void obsoleteModelCannotStartASurveyOrOfferAPlanWithoutSurvey() {
        Object outdated = new Object();
        for (String action : List.of("auto", "research")) {
            var receipt = TrialOffice.plan(SCOPE, CITY, null, action, () -> true, outdated).join();
            assertEquals(AdvisorDispatch.Result.BLOCKED, receipt.result());
            assertTrue(receipt.message().contains("试玩模型已变化"));
        }
    }

    private static CivicArea point(int x, int z) {
        return new CivicArea("POINT", x, z, x, z);
    }
}
