package com.yumo233.worldbox.sim.internal;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.Resident;
import com.yumo233.worldbox.sim.ResidentDuty;
import com.yumo233.worldbox.sim.SimEvent;
import com.yumo233.worldbox.sim.SimEventKind;
import com.yumo233.worldbox.sim.SimRules;
import com.yumo233.worldbox.sim.SimStateRecord;
import java.util.List;
import org.junit.jupiter.api.Test;

class RoyalCapitalArcTest {
    private static final long SEED = 20261207L;

    @Test
    void incumbentEscapesWithSameIdentityAndSuccessorRetakesExactCapitalAfterReload() {
        SandboxSim sim = newSim();
        int defender = sim.foundPolity("东岸", 0xFF112233);
        int homeland = sim.foundCityForce(defender, 100, 100, 80, "江城");
        int farther = sim.foundCityForce(defender, 400, 400, 80, "山城");
        int refuge = sim.foundCityForce(defender, 150, 100, 220, "河口");
        int occupier = sim.foundPolity("西岸", 0xFF334455);
        int attackFrom = sim.foundCityForce(occupier, 110, 100, 300, "关城");
        int namesake = sim.foundCityForce(occupier, 190, 100, 80, "江城");
        sim.tick();
        Resident king = onlyKing(sim, homeland);
        king.hazardHealth = 4.0f;
        int population = sim.residentCount();
        int nextId = sim.nextResidentId();
        int refugeTroops = sim.city(refuge).troops;
        int refugePopulation = sim.city(refuge).population;

        winSiege(sim, attackFrom, homeland);
        RoyalSuccession.settle(sim);

        assertEquals(occupier, sim.city(homeland).polityId);
        assertEquals(refuge, sim.polity(defender).capitalCityId);
        assertEquals(refugeTroops, sim.city(refuge).troops);
        assertEquals(refugePopulation + 1, sim.city(refuge).population);
        assertEquals(population - SimRules.CIVILIAN_LOSS_PER_SOLDIER, sim.residentCount());
        assertEquals(nextId, sim.nextResidentId());
        Resident escaped = onlyKing(sim, refuge);
        assertEquals(king.id, escaped.id);
        assertEquals(king.bornDay, escaped.bornDay);
        assertEquals(king.hazardHealth, escaped.hazardHealth);
        assertTrue(sim.residentsOf(homeland).stream().noneMatch(resident -> resident.id == king.id));
        assertArrayEquals(new Object[]{"东岸", king.name, "江城", "河口"},
                events(sim, SimEvent.KEY_ROYAL_COURT_RETREAT).getFirst().params());
        assertTrue(sim.chronicle().stream().anyMatch(row -> row.name().contains(king.name)
                && row.name().contains("江城") && row.name().contains("河口")));

        sim.tick();
        assertEquals(king.id, onlyKing(sim, refuge).id);
        assertEquals(sim.city(refuge).troops, sim.residentsOf(refuge).stream()
                .filter(resident -> resident.duty == ResidentDuty.SOLDIER).count());
        sim.removeResident(king.id);
        sim.tick();
        Resident successor = onlyKing(sim, refuge);
        assertNotEquals(king.id, successor.id);
        assertTrue(sim.chronicle().stream().anyMatch(row -> row.name().contains(king.name)
                && row.name().contains(successor.name)));

        for (int i = 0; i < SandboxSim.CHRONICLE_ROWS; i++) {
            sim.emit(SimEventKind.BATTLE, defender, occupier, 0, 0, SimEvent.KEY_FIELD_BATTLE, 0, 0);
        }
        assertTrue(sim.chronicle().stream().noneMatch(row -> row.name().contains("江城")));
        SandboxSim loaded = newSim();
        loaded.restoreState(SimStateRecord.decode(sim.currentState().encode()));
        assertEquals(successor.id, onlyKing(loaded, refuge).id);
        assertEquals(List.of(new SimStateRecord.LostCapitalRecord(defender, homeland)),
                loaded.currentState().lostCapitals);

        winSiege(loaded, farther, namesake);
        assertTrue(events(loaded, SimEvent.KEY_ROYAL_HOMELAND_RECLAIMED).isEmpty());
        winSiege(loaded, refuge, homeland);
        assertEquals(defender, loaded.city(homeland).polityId);
        assertEquals(refuge, loaded.polity(defender).capitalCityId);
        assertArrayEquals(new Object[]{"东岸", "江城", "河口"},
                events(loaded, SimEvent.KEY_ROYAL_HOMELAND_RECLAIMED).getFirst().params());
        assertTrue(loaded.currentState().lostCapitals.isEmpty());
        assertEquals(List.of(new SimStateRecord.LostCapitalRecord(defender, homeland)),
                sim.currentState().lostCapitals);
        loaded.resetToEmpty();
        assertTrue(loaded.currentState().lostCapitals.isEmpty());
    }

    @Test
    void fullGarrisonLeavesIncumbentBehindAndWaitsForAnEligibleSuccessor() {
        SandboxSim sim = newSim();
        int defender = sim.foundPolity("东岸", 0xFF112233);
        int homeland = sim.foundCityForce(defender, 100, 100, 80, "江城");
        int refuge = sim.foundCityForce(defender, 150, 100, 80, "河口");
        int occupier = sim.foundPolity("西岸", 0xFF334455);
        int attackFrom = sim.foundCityForce(occupier, 110, 100, 300, "关城");
        sim.tick();
        Resident king = onlyKing(sim, homeland);
        sim.city(refuge).troops = sim.city(refuge).population + 1;
        sim.syncDuties(sim.city(refuge));

        winSiege(sim, attackFrom, homeland);
        RoyalSuccession.settle(sim);
        assertEquals(homeland, sim.resident(king.id).cityId);
        assertEquals(ResidentDuty.CITIZEN, sim.resident(king.id).duty);
        assertEquals(1, events(sim, SimEvent.KEY_ROYAL_COURT_STRANDED).size());
        assertEquals(1, events(sim, SimEvent.KEY_ROYAL_VACANCY).size());
        assertEquals(refuge, sim.polity(defender).capitalCityId);

        sim.tick();
        assertNotEquals(king.id, onlyKing(sim, refuge).id);
        assertEquals(1, events(sim, SimEvent.KEY_ROYAL_SUCCESSION).size());
    }

    @Test
    void lastCityStillEliminatesThePolityEvenIfTheIncumbentSurvives() {
        SandboxSim sim = newSim();
        int defender = sim.foundPolity("东岸", 0xFF112233);
        int homeland = sim.foundCityForce(defender, 100, 100, 80, "江城");
        int occupier = sim.foundPolity("西岸", 0xFF334455);
        int attackFrom = sim.foundCityForce(occupier, 110, 100, 300, "关城");
        sim.tick();
        Resident king = onlyKing(sim, homeland);
        sim.setPlayerPolity(defender);

        winSiege(sim, attackFrom, homeland);
        sim.flushEliminations();
        RoyalSuccession.settle(sim);

        assertNull(sim.polity(defender));
        assertEquals(0, sim.playerPolityId());
        assertEquals(homeland, sim.resident(king.id).cityId);
        assertTrue(sim.currentState().lostCapitals.isEmpty());
        assertTrue(events(sim, SimEvent.KEY_ROYAL_COURT_RETREAT).isEmpty());
        assertTrue(events(sim, SimEvent.KEY_ROYAL_HOMELAND_RECLAIMED).isEmpty());
    }

    @Test
    void v15SaveRestoresTheIncumbentAndHasNoClaimForEarlierLosses() {
        SandboxSim sim = newSim();
        int defender = sim.foundPolity("东岸", 0xFF112233);
        int homeland = sim.foundCityForce(defender, 100, 100, 80, "江城");
        int refuge = sim.foundCityForce(defender, 150, 100, 80, "河口");
        int occupier = sim.foundPolity("西岸", 0xFF334455);
        int attackFrom = sim.foundCityForce(occupier, 110, 100, 300, "关城");
        sim.tick();
        int king = onlyKing(sim, homeland).id;
        winSiege(sim, attackFrom, homeland);
        RoyalSuccession.settle(sim);

        SimStateRecord previousVersion = sim.currentState();
        previousVersion.dataVersion = 15;
        SandboxSim loaded = newSim();
        loaded.restoreState(SimStateRecord.decode(previousVersion.encode()));

        assertEquals(king, onlyKing(loaded, refuge).id);
        assertTrue(loaded.currentState().lostCapitals.isEmpty());
        winSiege(loaded, refuge, homeland);
        assertTrue(events(loaded, SimEvent.KEY_ROYAL_HOMELAND_RECLAIMED).isEmpty());
    }

    private static SandboxSim newSim() {
        return new SandboxSim(SEED, 512);
    }

    private static void winSiege(SandboxSim sim, int sourceId, int targetId) {
        City source = sim.city(sourceId);
        City target = sim.city(targetId);
        target.troops = 1;
        int armyId = sim.spawnArmy(sourceId, Math.min(20, source.troops));
        sim.army.resolveBattle(sim.army(armyId), target);
        assertEquals(source.polityId, target.polityId);
    }

    private static Resident onlyKing(SandboxSim sim, int cityId) {
        List<Resident> holders = sim.residentsOf(cityId).stream()
                .filter(resident -> resident.duty == ResidentDuty.KING).toList();
        assertEquals(1, holders.size());
        return holders.getFirst();
    }

    private static List<SimEvent> events(SandboxSim sim, String key) {
        return sim.recentEvents(128).stream().filter(event -> event.messageKey().equals(key)).toList();
    }
}
