package com.yumo233.worldbox.sandbox;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.game.GameRules;
import com.yumo233.worldbox.game.TrialLobby;
import com.yumo233.worldbox.sim.SimRules;
import com.yumo233.worldbox.sim.internal.SandboxSim;

class TrialPlacementTest {
    private final SandboxSim sim = new SandboxSim(42L, 128);
    private final SetupSession session = SetupSession.get(null);

    TrialPlacementTest() {
        session.reset(SetupSession.Mode.MANUAL, 42L);
        sim.setSettleMinDistance(20);
    }

    @AfterEach
    void clearSession() {
        SetupSession.clear(null);
    }

    @Test
    void placesTheBatchWithChosenNamesColorsAndBindings() {
        var first = entrant(1, 16, 16);
        var second = entrant(2, 36, 16);
        List<Integer> built = new ArrayList<>();

        assertEquals("", SetupService.placeTrial(sim, session, List.of(first, second), 120,
                (x, z) -> SetupSites.Reason.OK, city -> {
                    assertEquals(2, sim.cities().size());
                    assertEquals(0, session.placedCount());
                    built.add(city.id);
                }, id -> fail("成功批次不应撤回首都")));

        assertEquals(List.of(1, 2), built);
        for (var entrant : List.of(first, second)) {
            var polity = sim.polity(sim.playerPolityId(entrant.id().toString()));
            var capital = sim.city(polity.capitalCityId);
            assertEquals(entrant.nationName(), polity.name);
            assertEquals(entrant.flagColor(), polity.colorArgb);
            assertEquals(entrant.capitalName(), capital.name);
            assertEquals(entrant.start().x(), capital.x);
            assertEquals(entrant.start().z(), capital.z);
            assertEquals(120, capital.population);
            assertTrue(session.hasPlaced(entrant.id()));
        }
        assertEquals(0, sim.speed());
    }

    @Test
    void everyTrialCapitalCanSendAnExpeditionOnTheFirstDay() {
        var entrants = List.of(entrant(1, 16, 16), entrant(2, 112, 16));
        sim.setTrialFrontier(true);

        assertEquals("", SetupService.placeTrial(sim, session, entrants, GameRules.START_POPULATION_DEFAULT,
                (x, z) -> SetupSites.Reason.OK, city -> {
                    assertEquals(80, city.population);
                    assertEquals(400, city.food);
                    assertEquals(8, city.troops);
                    assertEquals(city.population, sim.residentsOf(city.id).size());
                }, id -> fail("成功批次不应撤回首都")));

        sim.setSpeed(1);
        sim.tick();
        assertTrue(sim.armies().isEmpty());
        for (var entrant : entrants) {
            var polity = sim.polity(sim.playerPolityId(entrant.id().toString()));
            var capital = sim.city(polity.capitalCityId);
            int population = capital.population;
            int food = capital.food;
            int troops = capital.troops;
            int targetZ = capital.z + sim.settleMinDistance();

            var order = sim.orderColony(polity.id, capital.x, targetZ);

            assertTrue(order.success(), order.reason());
            assertEquals(capital.id, order.sourceCityId());
            assertEquals(capital.x, order.x());
            assertEquals(targetZ, order.z());
            assertEquals(population * SimRules.EXPAND_SHARE_PERCENT / 100, order.population());
            assertEquals(order.population() * SimRules.START_FOOD_DAYS, order.food());
            assertEquals(SimRules.ATTACK_MIN_STRENGTH, order.escortStrength());
            assertEquals(population - order.population(), capital.population);
            assertEquals(capital.population, sim.residentsOf(capital.id).size());
            assertEquals(food - order.food(), capital.food);
            assertEquals(troops - order.escortStrength(), capital.troops);
            var army = sim.army(order.armyId());
            assertNotNull(army);
            assertTrue(army.settling);
            assertEquals(order.escortStrength(), army.strength);
        }
        assertEquals(2, sim.armies().size());
    }

    @Test
    void rejectsBadTerrainWithoutChangingTheBoard() {
        var first = entrant(1, 16, 16);
        var second = entrant(2, 80, 16);

        String error = SetupService.placeTrial(sim, session, List.of(first, second), 37,
                (x, z) -> x == 80 ? SetupSites.Reason.WATER : SetupSites.Reason.OK,
                city -> fail("地形校验应该早于所有铺放"), id -> fail("校验失败无需撤回"));

        assertTrue(error.contains(second.start().id()));
        assertTrue(error.contains("水"));
        assertEmptyBoard();
    }

    @Test
    void checksTheDistanceBetweenNewCapitalsBeforeFoundingEither() {
        var first = entrant(1, 16, 16);
        var second = entrant(2, 35, 16);

        String error = SetupService.placeTrial(sim, session, List.of(first, second), 37,
                (x, z) -> SetupSites.Reason.OK, city -> fail("间距校验应该早于所有铺放"),
                id -> fail("校验失败无需撤回"));

        assertTrue(error.contains("距离不足 20 格"));
        assertEmptyBoard();
    }

    @Test
    void refusesToStartWhenTheBoardAlreadyContainsAPlayer() {
        var existing = entrant(1, 16, 16);
        int polity = sim.foundPolity(existing.nationName(), existing.flagColor());
        int city = sim.foundCity(polity, existing.start().x(), existing.start().z(), 37, existing.capitalName());
        sim.bindPlayerPolity(existing.id().toString(), polity);
        session.markPlaced(existing.id());

        String error = SetupService.placeTrial(sim, session, List.of(entrant(2, 80, 16)), 37,
                (x, z) -> fail("已有玩家时无需查地形"), cityToPlace -> fail("已有玩家时不应铺放"),
                id -> fail("已有玩家时不应撤回"));

        assertTrue(error.contains("空棋盘"));
        assertEquals(1, sim.cities().size());
        assertEquals(existing.capitalName(), sim.city(city).name);
        assertEquals(polity, sim.playerPolityId(existing.id().toString()));
        assertTrue(session.hasPlaced(existing.id()));
    }

    @Test
    void rollsBackAnInterruptedBatchAndCanRetryWithTheSameIds() {
        var first = entrant(1, 16, 16);
        var second = entrant(2, 36, 16);
        var third = entrant(3, 56, 16);
        var entrants = List.of(first, second, third);
        List<Integer> built = new ArrayList<>();
        List<Integer> withdrawn = new ArrayList<>();

        String error = SetupService.placeTrial(sim, session, entrants, 37,
                (x, z) -> SetupSites.Reason.OK, city -> {
                    built.add(city.id);
                    if (city.id == 2) {
                        throw new IllegalStateException("模拟第二座首都铺了一半后失败");
                    }
                }, id -> {
                    withdrawn.add(id);
                    assertTrue(built.remove(Integer.valueOf(id)));
                });

        assertTrue(error.contains("已撤回"));
        assertEquals(List.of(2, 1), withdrawn);
        assertTrue(built.isEmpty());
        for (var entrant : entrants) {
            assertEquals(0, sim.playerPolityId(entrant.id().toString()));
            assertFalse(session.hasPlaced(entrant.id()));
        }
        assertEmptyBoard();
        assertEquals(20, sim.settleMinDistance());

        assertEquals("", SetupService.placeTrial(sim, session, entrants, 37,
                (x, z) -> SetupSites.Reason.OK, city -> built.add(city.id),
                id -> fail("重试成功后不应撤回")));
        assertEquals(List.of(1, 2, 3), built);
        assertEquals(3, session.placedCount());
    }

    @Test
    void rejectsDuplicateAndUnknownFlagsBeforeBuilding() {
        var first = entrant(1, 16, 16);
        var second = entrant(2, 80, 16);
        for (int color : List.of(first.flagColor(), 0, 0xFF123456)) {
            var invalid = new TrialLobby.Entrant(second.id(), "乙", "乙国", "乙城", color, second.start());
            String error = SetupService.placeTrial(sim, session, List.of(first, invalid), 80,
                    (x, z) -> SetupSites.Reason.OK, city -> fail(), id -> fail());
            assertTrue(error.contains("旗色"));
            assertEmptyBoard();
        }
    }

    private void assertEmptyBoard() {
        assertTrue(sim.cities().isEmpty());
        assertTrue(sim.polities().isEmpty());
        assertTrue(sim.recentEvents(1).isEmpty());
        assertEquals(0, session.placedCount());
        assertEquals(1, sim.nextCityId());
        assertEquals(1, sim.nextPolityId());
    }

    private static TrialLobby.Entrant entrant(int id, int x, int z) {
        return new TrialLobby.Entrant(new UUID(0L, id), "玩家" + id, "王国" + id, "首都" + id,
                new TrialLobby(new UUID(0L, id)).snapshot().flagColors().get(id - 1), new TrialLobby.Start("起点" + id, x, z));
    }
}
