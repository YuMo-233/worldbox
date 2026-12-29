package com.yumo233.worldbox.advisor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.advisor.RealmAlert.Kind;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.net.SimSnapshot.ArmyInfo;
import com.yumo233.worldbox.net.SimSnapshot.CityInfo;
import com.yumo233.worldbox.net.SimSnapshot.EventInfo;
import com.yumo233.worldbox.net.SimSnapshot.PolityInfo;
import com.yumo233.worldbox.net.SimSnapshot.StanceInfo;
import com.yumo233.worldbox.sim.SimEvent;
import com.yumo233.worldbox.sim.SimEventKind;
import com.yumo233.worldbox.sim.SimRules;
import com.yumo233.worldbox.sim.Stance;

class RealmAlertTest {
    private static final CityInfo CAPITAL = city(1, 1, "首府", 20, 0);
    private static final CityInfo PORT = city(2, 1, "云港", 0, 0);
    private static final CityInfo ENEMY_CITY = city(3, 2, "海关", 40, 0);
    private static final List<PolityInfo> POLITIES = List.of(
            polity(1, "山国", 0, 0), polity(2, "海国", 0, 0), polity(3, "林国", 0, 0));

    @Test
    void warnsForAnUnselectedCityOnceAndRefreshesArrival() {
        var tracker = new RealmAlert.Tracker(1);
        var cities = List.of(CAPITAL, PORT, ENEMY_CITY);
        var initial = snapshot(20, cities, List.of(
                army(5, 2, 2, -7, 9, 10, true), army(6, 2, 2, 18, 0, 6, true),
                army(8, 1, 0, -2, 0, 5, false), army(9, 1, 3, 1, 0, 10, true)), List.of());
        var first = tracker.observe(initial);
        assertEquals(first.active(), first.newlyRaised());
        var alert = first.active().getFirst();
        assertEquals(Kind.INCOMING, alert.kind());
        assertEquals(2, alert.cityId());
        assertEquals(2, alert.opponentPolityId());
        assertEquals(16, alert.troops());
        assertEquals(3, alert.arrivalDays());
        assertTrue(alert.message().contains("海国") && alert.message().contains("云港"));
        assertTrue(alert.message().contains("16 兵") && alert.message().contains("9 格")
                && alert.message().contains("3 天"));
        assertTrue(alert.advice().contains("军队 #8") && alert.advice().contains("1 天"));
        assertEquals(first.active(), tracker.observe(initial).active());
        assertTrue(tracker.observe(initial).newlyRaised().isEmpty());

        var closer = tracker.observe(snapshot(21, cities, List.of(army(6, 2, 2, -4, 0, 6, true),
                army(8, 1, 0, -2, 0, 5, false)), List.of()));
        assertTrue(closer.newlyRaised().isEmpty());
        assertTrue(closer.active().getFirst().message().contains("4 格"));
        assertEquals(6, closer.active().getFirst().troops());
        assertEquals(1, closer.active().getFirst().arrivalDays());
        assertFalse(closer.active().getFirst().advice().contains("军队 #8"));

        var atGate = tracker.observe(snapshot(22, cities, List.of(army(6, 2, 2, 0, 0, 6, false),
                army(8, 1, 2, -1, 0, 5, true)), List.of()));
        assertTrue(atGate.newlyRaised().isEmpty());
        assertTrue(atGate.active().getFirst().message().contains("已到城下"));
        assertEquals(0, atGate.active().getFirst().arrivalDays());
        assertTrue(atGate.active().getFirst().advice().contains("已有本国援军在路上"));
        assertTrue(tracker.observe(snapshot(23, cities, List.of(), List.of())).active().isEmpty());
        assertEquals(1, tracker.observe(snapshot(24, cities,
                List.of(army(10, 2, 2, 10, 0, 6, true)), List.of())).newlyRaised().size());
    }

    @Test
    void excludesFriendlyArmiesAndOtherCountriesTargets() {
        var tracker = new RealmAlert.Tracker(1);
        var polities = List.of(new PolityInfo(1, "山国", 0, 1, 2, 10, "human", "", List.of(5), 0, 0, 6),
                polity(2, "海国", 0, 0), polity(3, "林国", 6, 0), polity(4, "附庸", 0, 1),
                polity(5, "盟友", 0, 0), polity(6, "敌国", 0, 0));
        var cities = List.of(CAPITAL, PORT, ENEMY_CITY);
        var armies = List.of(army(1, 1, 2, 8, 0, 20, true), army(2, 2, 2, 7, 0, 20, true),
                army(3, 3, 2, 6, 0, 20, true), army(4, 4, 2, 5, 0, 20, true),
                army(5, 5, 2, 4, 0, 20, true), army(6, 6, 3, 3, 0, 20, true),
                army(7, 6, 2, 2, 0, 20, false), army(8, 6, 2, 1, 0, 0, true),
                army(9, 6, 99, 0, 0, 20, true), army(10, 6, 1, 15, 0, 20, true));
        var update = tracker.observe(snapshot(20, polities, cities, armies, List.of(),
                List.of(new StanceInfo(1, 2, Stance.TRUCE.ordinal(), 4))));
        assertEquals(1, update.active().size());
        assertEquals(1, update.active().getFirst().cityId());
        assertEquals(6, update.active().getFirst().opponentPolityId());
        var capturedCapital = city(1, 6, "首府", 20, 0);
        assertTrue(tracker.observe(snapshot(21, polities, List.of(capturedCapital, PORT, ENEMY_CITY),
                List.of(armies.getLast()), List.of(), List.of())).active().isEmpty());
    }

    @Test
    void remembersOneLossAfterTheEventWindowMovesAndRespectsTruce() {
        var tracker = new RealmAlert.Tracker(1);
        var lostPort = city(2, 2, "云港", 0, 0);
        var cities = List.of(CAPITAL, lostPort, ENEMY_CITY);
        tracker.observe(snapshot(20, List.of(CAPITAL, PORT, ENEMY_CITY), List.of(), List.of()));
        var capture = capture(3, 20, 2, 1);
        var captureBattle = battle(4, 20, SimEvent.KEY_BATTLE, "1");
        var lossSnapshot = snapshot(20, POLITIES, cities, List.of(), List.of(captureBattle, capture),
                List.of(new StanceInfo(1, 2, Stance.TRUCE.ordinal(), SimRules.PEACE_COOLDOWN_DAYS)));
        var loss = tracker.observe(lossSnapshot);
        assertEquals(loss.active(), loss.newlyRaised());
        assertEquals(1, loss.active().size());
        var alert = loss.active().getFirst();
        assertEquals(Kind.CITY_LOST, alert.kind());
        assertEquals(20, alert.day());
        assertTrue(alert.message().contains("云港") && alert.message().contains("海国"));
        assertTrue(alert.advice().contains("停战还剩 " + SimRules.PEACE_COOLDOWN_DAYS + " 天"));
        assertTrue(tracker.observe(lossSnapshot).newlyRaised().isEmpty());

        long afterTruce = 21 + SimRules.PEACE_COOLDOWN_DAYS;
        var later = tracker.observe(snapshot(afterTruce, cities, List.of(), List.of()));
        assertTrue(later.newlyRaised().isEmpty());
        assertTrue(later.active().getFirst().advice().contains("再考虑反攻"));
        assertFalse(later.active().getFirst().advice().contains("停战"));
        assertTrue(tracker.observe(snapshot(afterTruce + 4, cities, List.of(), List.of())).active().isEmpty());
    }

    @Test
    void skipsFirstFrameHistoryToastsAndObsoleteOwnershipEvents() {
        var tracker = new RealmAlert.Tracker(1);
        var lostPort = city(2, 2, "云港", 0, 0);
        var oldLoss = capture(4, 19, 2, 1);
        var oldWorld = tracker.observe(snapshot(20, List.of(CAPITAL, lostPort), List.of(), List.of(oldLoss)));
        assertEquals(Kind.CITY_LOST, oldWorld.active().getFirst().kind());
        assertTrue(oldWorld.newlyRaised().isEmpty());

        var thirdPartyPort = city(2, 3, "云港", 0, 0);
        assertTrue(tracker.observe(snapshot(21, List.of(CAPITAL, thirdPartyPort), List.of(),
                List.of(oldLoss, capture(5, 21, 3, 2)))).active().isEmpty());
        assertTrue(tracker.observe(snapshot(22, List.of(CAPITAL, PORT), List.of(),
                List.of(oldLoss, capture(6, 22, 1, 3)))).active().isEmpty());

        var reoccupied = new RealmAlert.Tracker(1).observe(snapshot(22, List.of(CAPITAL, lostPort), List.of(),
                List.of(capture(7, 22, 2, 3), oldLoss)));
        assertTrue(reoccupied.active().isEmpty());
    }

    @Test
    void remembersARepelledSiegeWithoutRepeatingTheVictoryBulletin() {
        var tracker = new RealmAlert.Tracker(1);
        var cities = List.of(CAPITAL, PORT, ENEMY_CITY);
        tracker.observe(snapshot(20, cities, List.of(), List.of()));
        var fieldBattle = battle(2, 20, SimEvent.KEY_FIELD_BATTLE, "0");
        var futureBattle = battle(9, 21, SimEvent.KEY_BATTLE, "0");
        assertTrue(tracker.observe(snapshot(20, cities, List.of(), List.of(fieldBattle, futureBattle))).active().isEmpty());
        var siege = battle(3, 20, SimEvent.KEY_BATTLE, "0");
        var defended = tracker.observe(snapshot(20, cities, List.of(), List.of(fieldBattle, siege)));
        assertEquals(Kind.ATTACKED, defended.active().getFirst().kind());
        assertTrue(defended.active().getFirst().message().contains("仍由我方控制"));
        assertTrue(defended.newlyRaised().isEmpty());
        assertEquals(1, tracker.observe(snapshot(21, cities, List.of(), List.of())).active().size());
        assertTrue(tracker.observe(snapshot(22, List.of(CAPITAL, city(2, 3, "云港", 0, 0)),
                List.of(), List.of(capture(4, 22, 3, 2)))).active().isEmpty());
        assertTrue(tracker.observe(snapshot(23, cities, List.of(), List.of(siege))).active().isEmpty());
        assertTrue(new RealmAlert.Tracker(1).observe(snapshot(24, cities,
                List.of(), List.of(siege))).active().isEmpty());
    }

    @Test
    void updatesRepeatedSiegesWithoutRaisingTheSameThreatAgain() {
        var tracker = new RealmAlert.Tracker(1);
        var cities = List.of(CAPITAL, PORT, ENEMY_CITY);
        tracker.observe(snapshot(20, cities, List.of(), List.of()));
        var first = new EventInfo(3, 20, SimEventKind.BATTLE.ordinal(), 2, 1,
                0, 0, SimEvent.KEY_BATTLE, List.of("2", "4", "0"));
        var followUp = new EventInfo(4, 21, SimEventKind.BATTLE.ordinal(), 2, 1,
                0, 0, SimEvent.KEY_BATTLE, List.of("3", "6", "0"));
        assertEquals(Kind.ATTACKED, tracker.observe(snapshot(20, cities, List.of(),
                List.of(first))).newlyRaised().getFirst().kind());
        var repeated = tracker.observe(snapshot(21, cities, List.of(), List.of(first, followUp)));
        assertEquals(21L, repeated.active().getFirst().day());
        assertTrue(repeated.newlyRaised().isEmpty());
    }

    private static CityInfo city(int id, int owner, String name, int x, int z) {
        return new CityInfo(id, owner, name, x, z, 100, 300, 8, 65, 0, 1, 2, 8);
    }

    private static PolityInfo polity(int id, String name, int allianceId, int overlordId) {
        return new PolityInfo(id, name, 0, 1, 1, 10, "human", "", List.of(), 0, overlordId, allianceId);
    }

    private static ArmyInfo army(int id, int owner, int target, int x, int z, int troops, boolean marching) {
        return new ArmyInfo(id, owner, 1, x, z, troops, target, marching);
    }

    private static EventInfo capture(long seq, long day, int newOwner, int oldOwner) {
        return new EventInfo(seq, day, SimEventKind.CITY_CAPTURED.ordinal(), newOwner, oldOwner,
                0, 0, SimEvent.KEY_CITY_CAPTURED, List.of("云港"));
    }

    private static EventInfo battle(long seq, long day, String messageKey, String captured) {
        return new EventInfo(seq, day, SimEventKind.BATTLE.ordinal(), 2, 1,
                0, 0, messageKey, List.of("8", "3", captured));
    }

    private static SimSnapshot snapshot(long day, List<CityInfo> cities, List<ArmyInfo> armies, List<EventInfo> events) {
        return snapshot(day, POLITIES, cities, armies, events, List.of());
    }

    private static SimSnapshot snapshot(long day, List<PolityInfo> polities, List<CityInfo> cities,
                                        List<ArmyInfo> armies, List<EventInfo> events, List<StanceInfo> stances) {
        return new SimSnapshot(day, 1, 256, 0, SimSnapshot.SELECT_CITY, CAPITAL.id(),
                true, true, true, false, true, true, true, true, 4, polities, cities, armies, events,
                SimSnapshot.PHASE_RUNNING, stances, List.of(), List.of());
    }
}
