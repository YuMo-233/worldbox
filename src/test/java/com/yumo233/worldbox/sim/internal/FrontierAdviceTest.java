package com.yumo233.worldbox.sim.internal;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.yumo233.worldbox.sim.CityPolicy;
import com.yumo233.worldbox.sim.SimTerrain;
import com.yumo233.worldbox.sim.SiteResources;
import java.util.List;
import org.junit.jupiter.api.Test;

class FrontierAdviceTest {
    private static final int HOME = 64;
    private static final int SPACING = 30;

    @Test
    void recommendsTwoDistinctSitesAcceptedByTheRealColonyOrder() {
        SimTerrain terrain = new SimTerrain() {
            @Override
            public boolean isSettleable(int x, int z) {
                return true;
            }

            @Override
            public SiteResources siteResources(int x, int z) {
                if (x == HOME && z == HOME - SPACING) return new SiteResources(2, 0, 0);
                if (x == HOME && z == HOME + 45) return new SiteResources(-1, 60, 33);
                return SiteResources.NONE;
            }
        };
        SandboxSim sim = opening(terrain);
        int polity = firstPolity(sim);
        byte[] before = sim.currentState().encode();

        List<String> advice = FrontierAdvice.opportunities(sim, polity);

        assertEquals(List.of(
                "(64,34) 可建城，从「母城」走 30 格陆路可达，水源距 2 格，需有可耕地和收成才有粮。",
                "(64,109) 可建城，从「母城」走 45 格陆路可达，林地占 60%，有利就地采木，岩矿占 33%，有利研究。"), advice);
        assertArrayEquals(before, sim.currentState().encode(), "参谋建议不应改动模拟状态");
        assertExactOrder(sim, HOME, HOME - SPACING, SPACING);
        assertExactOrder(opening(terrain), HOME, HOME + 45, 45);
    }

    @Test
    void reportsTheActualDetourAndSkipsTheDisconnectedSite() {
        SandboxSim sim = opening((x, z) -> (z == HOME && x >= HOME && x <= HOME + SPACING && x != 78)
                || (z == HOME + 1 && x >= 77 && x <= 79)
                || (z == HOME && x == HOME - 40));

        assertEquals(List.of("(94,64) 可建城，从「母城」走 32 格陆路可达。"),
                FrontierAdvice.opportunities(sim, firstPolity(sim)));
        assertExactOrder(sim, HOME + SPACING, HOME, SPACING + 2);
    }

    @Test
    void staysEmptyWhenLandEndsBeforeTheMinimumCitySpacing() {
        SandboxSim sim = opening((x, z) -> z == HOME && x >= HOME && x < HOME + SPACING);

        assertTrue(FrontierAdvice.opportunities(sim, firstPolity(sim)).isEmpty());
    }

    @Test
    void respectsForeignCityProtectionWithoutMentioningForeignOrders() {
        SandboxSim sim = opening((x, z) -> (z == HOME && x >= HOME && x <= HOME + SPACING)
                || (x == HOME && z >= HOME - SPACING && z <= HOME)
                || (x == 94 && z == 24));
        int opponent = sim.foundPolity("别国", 0xFF0000FF);
        sim.foundCityForce(opponent, 94, 24, 20, "别国首都");
        int polity = firstPolity(sim);
        List<String> reachable = List.of("(94,64) 可建城，从「母城」走 30 格陆路可达。");

        assertEquals(reachable, FrontierAdvice.opportunities(sim, polity));
        sim.setColonyTarget(opponent, HOME + SPACING, HOME);
        assertEquals(reachable, FrontierAdvice.opportunities(sim, polity));
    }

    @Test
    void recommendationsStayTheSameWhenAnOpponentDispatchesToANearbySite() {
        SandboxSim sim = new SandboxSim(1L, 192, SimTerrain.allLand());
        sim.setSettleMinDistance(60);
        sim.setTrialFrontier(true);
        int mine = sim.foundPolity("本国", 0xFF00FF00);
        int opponent = sim.foundPolity("别国", 0xFF0000FF);
        sim.foundCity(mine, HOME, HOME, 100, "母城");
        sim.foundCity(opponent, 139, HOME, 100, "别国首都");

        List<String> before = FrontierAdvice.opportunities(sim, mine);
        assertEquals(2, before.size());
        assertTrue(before.getFirst().startsWith("(64,4)"));

        // 这个落点与第一条建议相距不到 60 格，足以让普通预约规则挡掉该建议。
        var order = sim.orderColony(opponent, 108, 12);
        assertTrue(order.success(), order.reason());
        assertEquals(108, order.x());
        assertEquals(12, order.z());
        assertEquals(before, FrontierAdvice.opportunities(sim, mine));
    }

    @Test
    void needsTrialModeAndAnEligibleHomeCity() {
        SandboxSim sim = opening(SimTerrain.allLand());
        int polity = firstPolity(sim);
        sim.setTrialFrontier(false);
        assertTrue(FrontierAdvice.opportunities(sim, polity).isEmpty());

        sim.setTrialFrontier(true);
        sim.setCityPolicy(sim.polity(polity).capitalCityId, CityPolicy.DEFEND);
        assertTrue(FrontierAdvice.opportunities(sim, polity).isEmpty());
    }

    private static SandboxSim opening(SimTerrain terrain) {
        SandboxSim sim = new SandboxSim(1L, 128, terrain);
        sim.setSettleMinDistance(SPACING);
        int polity = sim.foundPolity("本国", 0xFF00FF00);
        sim.foundCityForce(polity, HOME, HOME, 200, "母城");
        sim.setTrialFrontier(true);
        return sim;
    }

    private static int firstPolity(SandboxSim sim) {
        return sim.polities().iterator().next().id;
    }

    private static void assertExactOrder(SandboxSim sim, int x, int z, int distance) {
        var result = sim.orderColony(firstPolity(sim), x, z);
        assertTrue(result.success(), result.reason());
        assertEquals(x, result.x());
        assertEquals(z, result.z());
        assertEquals(distance, result.distance());
    }
}
