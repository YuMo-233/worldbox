package com.yumo233.worldbox.sim.internal;

import com.yumo233.worldbox.sim.Army;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.CityPolicy;
import com.yumo233.worldbox.sim.MailStatus;
import com.yumo233.worldbox.sim.MailType;
import com.yumo233.worldbox.sim.SimEventKind;
import com.yumo233.worldbox.sim.SimRules;
import com.yumo233.worldbox.sim.Stance;
import org.junit.jupiter.api.Test;

import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class KingdomContinuityTest {
    private static final int DAY = 6 * SimRules.AI_DIPLOMACY_PERIOD;

    @Test
    void dailySettlementSeparatesDistantUnhappyCityAndKeepsItsResidents() {
        SandboxSim sim = trial();
        City capital = capital(sim, "旧国", 40, 70);
        City frontier = city(sim, capital.polityId, "远城", 148, 64);
        int parent = capital.polityId;
        frontier.happiness = 12;
        capital.policy = CityPolicy.DEFEND;
        frontier.policy = CityPolicy.DEFEND;
        sim.setPlayerPolity(parent);
        sim.bindPlayerPolity("player", parent);
        Set<Integer> residents = identities(sim, frontier);

        sim.state.day = DAY - 1;
        new DailySettlement(sim).tick();

        int child = frontier.polityId;
        assertNotEquals(parent, child);
        assertEquals(parent, sim.playerPolityId("player"));
        assertEquals(Set.of(capital.id), sim.polity(parent).cityIds);
        assertEquals(frontier.id, sim.polity(child).capitalCityId);
        assertEquals(residents, identities(sim, frontier));
        assertEquals(Stance.TRUCE, sim.stance(parent, child));
        assertTrue(sim.recentEvents(50).stream().anyMatch(event -> event.kind() == SimEventKind.KINGDOM_SPLIT));

        SandboxSim restored = reload(sim);
        assertEquals(Set.of(frontier.id), restored.polity(child).cityIds);
        assertEquals(parent, restored.playerPolityId("player"));
        assertEquals(residents, identities(restored, restored.city(frontier.id)));
        assertEquals(Stance.TRUCE, restored.stance(parent, child));
        assertTrue(restored.chronicle().stream().anyMatch(row -> row.kind() == SimEventKind.KINGDOM_SPLIT.ordinal()));
    }

    @Test
    void militaryDutyAndMultiplePlayersBlockCitySeparation() {
        SandboxSim sim = trial();
        City capital = capital(sim, "旧国", 40, 70);
        City frontier = city(sim, capital.polityId, "远城", 148, 64);
        City other = capital(sim, "他国", 220, 80);
        frontier.happiness = 12;
        var army = new Army(1, capital.polityId, frontier.id, frontier.x, frontier.z, 8, 0);
        sim.state.armies.put(army.id, army);

        KingdomContinuity.settle(sim);
        assertEquals(capital.polityId, frontier.polityId);
        assertEquals(army, sim.army(army.id));
        assertEquals(8, sim.army(army.id).strength);

        sim.bindPlayerPolity("first", capital.polityId);
        sim.bindPlayerPolity("second", other.polityId);
        sim.state.armies.clear();
        KingdomContinuity.settle(sim);
        assertEquals(capital.polityId, frontier.polityId);
        assertEquals(other.polityId, sim.playerPolityId("second"));
        assertFalse(sim.recentEvents(50).stream().anyMatch(event -> event.kind() == SimEventKind.KINGDOM_SPLIT));
    }

    @Test
    void savedEmptyKingdomReopensWithExistingPeopleAndGrain() {
        SandboxSim sim = trial();
        City donor = capital(sim, "邻国", 40, 80);
        City ruin = capital(sim, "故国", 78, 1);
        sim.life().setCompletedHomes(donor.id, 3);
        sim.removeResident(sim.residentsOf(ruin.id).getFirst().id);
        AbandonedSettlements.settle(sim);

        SandboxSim restored = reload(sim);
        City origin = restored.city(donor.id);
        City oldSeat = restored.city(ruin.id);
        assertNotNull(oldSeat);
        assertEquals(0, oldSeat.population);
        assertEquals(0, restored.rosterSize(ruin.id));
        Set<Integer> originalPeople = identities(restored, origin);
        int nextResident = restored.nextResidentId();
        int stock = origin.food;

        KingdomContinuity.settle(restored);

        assertEquals(6, oldSeat.population);
        assertEquals(74, origin.population);
        assertEquals(nextResident, restored.nextResidentId());
        assertEquals(ruin.polityId, oldSeat.polityId);
        assertEquals(oldSeat.id, restored.polity(oldSeat.polityId).capitalCityId);
        Set<Integer> resettled = identities(restored, oldSeat);
        Set<Integer> remaining = identities(restored, origin);
        assertTrue(java.util.Collections.disjoint(resettled, remaining));
        assertTrue(originalPeople.containsAll(resettled));
        assertTrue(originalPeople.containsAll(remaining));
        assertEquals(originalPeople.size(), resettled.size() + remaining.size());
        assertEquals(stock, origin.food + oldSeat.food);
        assertTrue(restored.recentEvents(50).stream().anyMatch(event -> event.kind() == SimEventKind.RUIN_RESETTLED));
        SandboxSim resumed = reload(restored);
        assertEquals(resettled, identities(resumed, resumed.city(oldSeat.id)));
    }

    @Test
    void starvingLastResidentCanReceiveNamedNeighborsWhenHomesAndGrainAreAvailable() {
        SandboxSim sim = trial();
        City donor = capital(sim, "邻国", 40, 80);
        City seat = capital(sim, "末城", 78, 1);
        sim.life().setCompletedHomes(donor.id, 3);
        sim.life().setCompletedHomes(seat.id, 0);
        int incumbent = sim.residentsOf(seat.id).getFirst().id;
        int nextId = sim.nextResidentId();
        int stock = donor.food;
        Set<Integer> originalPeople = identities(sim, donor);

        seat.food = -1;
        KingdomContinuity.settle(sim);
        assertEquals(1, seat.population);
        assertEquals(stock, donor.food);

        sim.life().setCompletedHomes(seat.id, 1);
        seat.food = 1;
        KingdomContinuity.settle(sim);
        assertEquals(1, seat.population);
        assertEquals(stock, donor.food);

        seat.food = -1;
        KingdomContinuity.settle(sim);
        assertEquals(7, seat.population);
        assertEquals(74, donor.population);
        assertEquals(36, seat.food);
        assertEquals(stock, donor.food + seat.food);
        assertEquals(nextId, sim.nextResidentId());
        assertEquals(seat.id, sim.resident(incumbent).cityId);
        Set<Integer> transferred = identities(sim, seat);
        assertTrue(transferred.remove(incumbent));
        assertTrue(originalPeople.containsAll(transferred));
        assertTrue(java.util.Collections.disjoint(transferred, identities(sim, donor)));
        assertTrue(sim.recentEvents(50).stream().anyMatch(event -> event.kind() == SimEventKind.RESIDENT_RELOCATED));
    }

    @Test
    void distantSubjectUsesSavedWarningToGainIndependenceInPeace() {
        SandboxSim sim = trial();
        City court = capital(sim, "宗主", 40, 30);
        City subject = capital(sim, "附庸", 160, 140);
        subject.happiness = 12;
        int vassal = subject.polityId;
        int overlord = court.polityId;
        sim.polity(vassal).vassalOf = overlord;
        sim.setStance(vassal, overlord, Stance.VASSAL);

        assertEquals(VassalIndependence.Pressure.GOVERNANCE, VassalIndependence.candidates(sim).get(vassal));
        sim.state.diplomacy.updateVassalIndependence(sim);
        SandboxSim restored = reload(sim);
        var notice = restored.state.diplomacy.mails().stream()
                .filter(mail -> mail.type == MailType.RELEASE_VASSAL).findFirst().orElseThrow();
        assertEquals(MailStatus.PENDING, notice.status);
        assertEquals(Stance.VASSAL, restored.stance(vassal, overlord));

        restored.state.day += 3L * SimRules.AI_DIPLOMACY_PERIOD;
        restored.state.diplomacy.updateVassalIndependence(restored);
        assertEquals(MailStatus.ACCEPTED, notice.status);
        assertEquals(0, restored.polity(vassal).vassalOf);
        assertEquals(Stance.TRUCE, restored.stance(vassal, overlord));
        assertEquals(vassal, restored.city(subject.id).polityId);
    }

    private static SandboxSim trial() {
        var sim = new SandboxSim(9347L, 256);
        sim.setTrialFrontier(true);
        sim.setAutonomousRealm(true);
        sim.setSettleMinDistance(24);
        sim.state.day = DAY;
        return sim;
    }

    private static SandboxSim reload(SandboxSim source) {
        SandboxSim restored = trial();
        restored.restoreState(source.currentState());
        return restored;
    }

    private static City capital(SandboxSim sim, String name, int x, int population) {
        return city(sim, sim.foundPolity(name, 0xff556677), name + "城", x, population);
    }

    private static City city(SandboxSim sim, int owner, String name, int x, int population) {
        long day = sim.state.day;
        sim.state.day = 0;
        City city = sim.city(sim.foundCityForce(owner, x, 128, population, name));
        sim.state.day = day;
        city.food = population * 8;
        return city;
    }

    private static Set<Integer> identities(SandboxSim sim, City city) {
        return sim.roster.residentsOf(city.id).stream().map(resident -> resident.id).collect(Collectors.toSet());
    }
}
