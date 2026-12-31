package com.yumo233.worldbox.royal;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.Resident;
import com.yumo233.worldbox.sim.ResidentDuty;
import com.yumo233.worldbox.sim.SimEvent;
import com.yumo233.worldbox.sim.SimEventKind;
import com.yumo233.worldbox.sim.SimStateRecord;
import com.yumo233.worldbox.sim.Stance;
import com.yumo233.worldbox.sim.internal.SandboxSim;
import java.util.List;
import org.junit.jupiter.api.Test;

class RoyalSuccessionTest {

    private static final long SEED = 20261207L;
    private static final int SIZE = 512;

    @Test
    void firstElectionIsSilentAndIncumbentSurvivesOrdinaryDaysAndTakeover() {
        SandboxSim sim = new SandboxSim(SEED, SIZE);
        int polity = sim.foundPolity("河谷", 0xFF112233);
        int capital = sim.foundCityForce(polity, 128, 128, 120, "河谷城");
        int otherCity = sim.foundCityForce(polity, 380, 380, 20, "山城");

        sim.tick();
        Resident holder = onlyKing(sim, capital);
        assertFalse(holder.name.isBlank());
        assertTrue(kings(sim, otherCity).isEmpty());
        assertTrue(royalEvents(sim).isEmpty());

        sim.setPlayerPolity(polity);
        for (int day = 0; day < 5; day++) {
            sim.tick();
            assertEquals(holder.id, onlyKing(sim, capital).id);
        }
        assertEquals(polity, sim.playerPolityId());
        assertTrue(royalEvents(sim).isEmpty());
    }

    @Test
    void olderSaveElectsTheSameKingSilentlyOnEachLoad() throws Exception {
        SandboxSim original = new SandboxSim(SEED, SIZE);
        int polity = original.foundPolity("河谷", 0xFF112233);
        int capital = original.foundCityForce(polity, 128, 128, 120, "河谷城");
        SimStateRecord record = original.currentState();
        record.dataVersion = 3;
        byte[] archive = record.encode();
        SandboxSim first = new SandboxSim(SEED, SIZE);
        SandboxSim second = new SandboxSim(SEED, SIZE);
        first.restoreState(SimStateRecord.decode(archive));
        second.restoreState(SimStateRecord.decode(archive));
        assertTrue(kings(first, capital).isEmpty());
        assertEquals(120, first.residentsOf(capital).size());

        first.tick();
        second.tick();
        assertEquals(onlyKing(first, capital).id, onlyKing(second, capital).id);
        assertEquals(onlyKing(first, capital).name, onlyKing(second, capital).name);
        assertTrue(royalEvents(first).isEmpty());
        assertTrue(royalEvents(second).isEmpty());
    }

    @Test
    void deathImmediatelyAfterSaveRoundTripProducesOneNamedSuccessor() throws Exception {
        SandboxSim sim = new SandboxSim(SEED, SIZE);
        int polity = sim.foundPolity("河谷", 0xFF112233);
        int capital = sim.foundCityForce(polity, 128, 128, 120, "河谷城");
        sim.tick();
        Resident former = onlyKing(sim, capital);
        former.name = "齐木";

        SandboxSim loaded = new SandboxSim(SEED, SIZE);
        loaded.restoreState(SimStateRecord.decode(sim.currentState().encode()));
        assertEquals(former.id, onlyKing(loaded, capital).id);
        assertEquals(former.name, onlyKing(loaded, capital).name);
        int nextResidentBefore = loaded.nextResidentId();
        loaded.removeResident(former.id);
        loaded.tick();

        Resident heir = onlyKing(loaded, capital);
        assertNull(loaded.resident(former.id));
        assertNotEquals(former.id, heir.id);
        assertTrue(heir.id < nextResidentBefore, "应从已有名册选人");
        SimEvent handoff = royalEvents(loaded).getFirst();
        assertEquals(SimEvent.KEY_ROYAL_SUCCESSION, handoff.messageKey());
        assertEquals(polity, handoff.polityId());
        assertEquals(128, handoff.x());
        assertEquals(128, handoff.z());
        assertArrayEquals(new Object[]{"河谷", "齐木", heir.name}, handoff.params());
        loaded.tick();
        assertEquals(heir.id, onlyKing(loaded, capital).id);
        assertEquals(1, royalEvents(loaded).size());

        loaded.removeResident(heir.id);
        loaded.tick();
        Resident secondHeir = onlyKing(loaded, capital);
        assertNotEquals(heir.id, secondHeir.id);
        assertEquals(2, royalEvents(loaded).size());
        assertArrayEquals(new Object[]{"河谷", heir.name, secondHeir.name}, royalEvents(loaded).getLast().params());
    }

    @Test
    void fallOfCapitalWithoutItsKingTransfersOnlyTheDefeatedCrown() {
        SandboxSim sim = new SandboxSim(SEED, SIZE);
        int defender = sim.foundPolity("东岸", 0xFF112233);
        int fallen = sim.foundCityForce(defender, 100, 100, 6, "江城");
        int refuge = sim.foundCityForce(defender, 350, 350, 20, "远城");
        int attacker = sim.foundPolity("西岸", 0xFF334455);
        int attackingCapital = sim.foundCityForce(attacker, 120, 100, 300, "关城");
        sim.tick();
        Resident former = onlyKing(sim, fallen);
        Resident attackingKing = onlyKing(sim, attackingCapital);
        sim.removeResident(former.id);

        sim.setMarchSpeed(32);
        sim.setStance(attacker, defender, Stance.WAR);
        sim.orderAttack(attackingCapital, fallen);
        sim.tick();

        assertEquals(attacker, sim.city(fallen).polityId);
        assertEquals(refuge, sim.polity(defender).capitalCityId);
        assertEquals(attackingKing.id, onlyKing(sim, attackingCapital).id);
        assertTrue(kings(sim, fallen).isEmpty());
        Resident heir = onlyKing(sim, refuge);
        List<SimEvent> events = sim.recentEvents(128);
        SimEvent fall = events.stream().filter(event -> event.kind() == SimEventKind.CAPITAL_FALL)
                .findFirst().orElseThrow();
        SimEvent handoff = royalEvents(sim).getFirst();
        assertEquals(fall.day(), handoff.day());
        assertTrue(events.indexOf(fall) < events.indexOf(handoff));
        assertEquals(defender, handoff.polityId());
        assertArrayEquals(new Object[]{"东岸", former.name, heir.name}, handoff.params());
        assertEquals(1, royalEvents(sim).size());
    }

    @Test
    void twoDisplacedCrownedResidentsDoNotTradeCrownsOnTheSameDay() {
        SandboxSim sim = new SandboxSim(SEED, SIZE);
        int east = sim.foundPolity("东岸", 0xFF112233);
        int eastSeat = sim.foundCityForce(east, 100, 100, 24, "江城");
        int west = sim.foundPolity("西岸", 0xFF334455);
        int westSeat = sim.foundCityForce(west, 400, 400, 24, "关城");
        sim.tick();
        Resident eastKing = onlyKing(sim, eastSeat);
        Resident westKing = onlyKing(sim, westSeat);
        Resident eastHeir = leaveOnlyNamedHeir(sim, eastSeat, eastKing);
        Resident westHeir = leaveOnlyNamedHeir(sim, westSeat, westKing);

        // 摆出两座首都都已易手、旧王都留在当地的日末所有权。
        changeSeatOwner(sim, east, eastSeat, westSeat);
        changeSeatOwner(sim, west, westSeat, eastSeat);
        sim.tick();

        assertEquals(westHeir.id, onlyKing(sim, westSeat).id);
        assertEquals(eastHeir.id, onlyKing(sim, eastSeat).id);
        assertEquals(ResidentDuty.CITIZEN, eastKing.duty);
        assertEquals(ResidentDuty.CITIZEN, westKing.duty);
        List<SimEvent> events = royalEvents(sim);
        assertEquals(2, events.size());
        SimEvent eastHandoff = events.stream().filter(event -> event.polityId() == east).findFirst().orElseThrow();
        SimEvent westHandoff = events.stream().filter(event -> event.polityId() == west).findFirst().orElseThrow();
        assertArrayEquals(new Object[]{"东岸", eastKing.name, westHeir.name}, eastHandoff.params());
        assertArrayEquals(new Object[]{"西岸", westKing.name, eastHeir.name}, westHandoff.params());
    }

    private static Resident leaveOnlyNamedHeir(SandboxSim sim, int cityId, Resident king) {
        List<Resident> roster = sim.residentsOf(cityId);
        Resident heir = roster.stream().filter(resident -> resident.duty == ResidentDuty.CITIZEN && resident.id > king.id)
                .findFirst().orElseThrow();
        for (Resident resident : roster) {
            if (resident != king && resident != heir) {
                resident.name = "";
            }
        }
        return heir;
    }

    private static void changeSeatOwner(SandboxSim sim, int ownerId, int oldSeat, int newSeat) {
        var owner = sim.polity(ownerId);
        owner.cityIds.remove(oldSeat);
        owner.cityIds.add(newSeat);
        owner.capitalCityId = newSeat;
        sim.city(newSeat).polityId = ownerId;
    }

    @Test
    void vacantThroneWaitsForCivilianWithoutChangingAnySoldier() {
        SandboxSim sim = new SandboxSim(SEED, SIZE);
        int polity = sim.foundPolity("河谷", 0xFF112233);
        int capital = sim.foundCityForce(polity, 128, 128, 24, "河谷城");
        sim.tick();
        Resident former = onlyKing(sim, capital);
        sim.removeResident(former.id);
        City city = sim.city(capital);

        for (int day = 0; day < 2; day++) {
            city.tributeDelta = city.population * 2;
            sim.tick();
            var people = sim.residentsOf(capital);
            assertTrue(people.stream().anyMatch(r -> r.childAt(sim.day())));
            assertTrue(city.troops >= city.population, "朝贡外援仍计入总兵力");
            assertEquals(people.stream().filter(r -> !r.childAt(sim.day())).count(),
                    people.stream().filter(r -> r.duty == ResidentDuty.SOLDIER).count());
            assertTrue(people.stream().allMatch(r -> r.duty == (r.childAt(sim.day())
                    ? ResidentDuty.CITIZEN : ResidentDuty.SOLDIER)));
        }
        assertEquals(1, royalEvents(sim).size());
        SimEvent vacancy = royalEvents(sim).getFirst();
        assertEquals(SimEvent.KEY_ROYAL_VACANCY, vacancy.messageKey());
        assertArrayEquals(new Object[]{"河谷", former.name}, vacancy.params());

        SandboxSim loaded = new SandboxSim(SEED, SIZE);
        loaded.restoreState(SimStateRecord.decode(sim.currentState().encode()));
        loaded.city(capital).tributeDelta = 0;
        loaded.tick();
        Resident successor = onlyKing(loaded, capital);
        assertEquals(1, royalEvents(loaded).size());
        assertArrayEquals(new Object[]{"河谷", former.name, successor.name}, royalEvents(loaded).getFirst().params());

        city.tributeDelta = 0;
        sim.tick();
        Resident heir = onlyKing(sim, capital);
        assertEquals(2, royalEvents(sim).size());
        assertArrayEquals(new Object[]{"河谷", former.name, heir.name}, royalEvents(sim).getLast().params());
    }

    private static Resident onlyKing(SandboxSim sim, int cityId) {
        List<Resident> holders = kings(sim, cityId);
        assertEquals(1, holders.size());
        return holders.getFirst();
    }

    private static List<Resident> kings(SandboxSim sim, int cityId) {
        return sim.residentsOf(cityId).stream().filter(resident -> resident.duty == ResidentDuty.KING).toList();
    }

    private static List<SimEvent> royalEvents(SandboxSim sim) {
        return sim.recentEvents(128).stream().filter(event ->
                event.messageKey().equals(SimEvent.KEY_ROYAL_SUCCESSION)
                        || event.messageKey().equals(SimEvent.KEY_ROYAL_VACANCY)).toList();
    }
}
