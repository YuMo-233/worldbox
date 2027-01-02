package com.yumo233.worldbox.diplomacy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.CityPolicy;
import com.yumo233.worldbox.sim.DiplomacyMail;
import com.yumo233.worldbox.sim.MailStatus;
import com.yumo233.worldbox.sim.MailType;
import com.yumo233.worldbox.sim.SimEventKind;
import com.yumo233.worldbox.sim.SimRules;
import com.yumo233.worldbox.sim.SimStateRecord;
import com.yumo233.worldbox.sim.SimTerrain;
import com.yumo233.worldbox.sim.Stance;
import com.yumo233.worldbox.sim.internal.SandboxSim;
import java.util.List;
import org.junit.jupiter.api.Test;

class VassalIndependenceTest {
    private static final int PERIOD = SimRules.AI_DIPLOMACY_PERIOD;
    private static final int DECISION_DAY = 4 * PERIOD;

    @Test
    void prolongedPressureLeadsToPeacefulIndependenceAfterWarning() {
        Scenario scenario = scene(30);
        SandboxSim sim = scenario.sim();
        sim.setStance(scenario.vassal(), scenario.enemy(), Stance.WAR);
        advanceTo(sim, PERIOD);

        DiplomacyMail notice = onlyNotice(sim);
        assertEquals(PERIOD, notice.createdDay);
        assertEquals(MailStatus.PENDING, notice.status);
        assertEquals(Stance.VASSAL, sim.stance(scenario.vassal(), scenario.overlord()));
        assertTrue(sim.recentEvents(100).stream().anyMatch(event ->
                event.kind() == SimEventKind.VASSAL_INDEPENDENCE_WARNED
                        && event.polityId() == scenario.vassal() && event.otherPolityId() == scenario.overlord()));

        advanceTo(sim, DECISION_DAY - 1);
        assertEquals(scenario.overlord(), sim.polity(scenario.vassal()).vassalOf);
        int renown = sim.polity(scenario.vassal()).renown;
        advanceTo(sim, DECISION_DAY);

        assertEquals(MailStatus.ACCEPTED, notice.status);
        assertEquals(0, sim.polity(scenario.vassal()).vassalOf);
        assertEquals(Stance.TRUCE, sim.stance(scenario.vassal(), scenario.overlord()));
        assertTrue(sim.isInTruce(scenario.vassal(), scenario.overlord()));
        assertEquals(Stance.WAR, sim.stance(scenario.vassal(), scenario.enemy()));
        assertTrue(sim.polity(scenario.vassal()).renown >= renown);
        assertTrue(sim.recentEvents(100).stream().anyMatch(event ->
                event.kind() == SimEventKind.VASSAL_INDEPENDENCE_GRANTED
                        && event.polityId() == scenario.vassal() && event.otherPolityId() == scenario.overlord()));
        assertFalse(sim.recentEvents(100).stream().anyMatch(event ->
                event.kind() == SimEventKind.WAR_DECLARED && event.otherPolityId() == scenario.overlord()));
    }

    @Test
    void activeWarAndMilitaryAdvantageAreRequired() {
        Scenario atPeace = scene(30);
        advanceTo(atPeace.sim(), DECISION_DAY);
        assertTrue(notices(atPeace.sim()).isEmpty());

        Scenario protectedVassal = scene(260);
        protectedVassal.sim().setStance(protectedVassal.vassal(), protectedVassal.enemy(), Stance.WAR);
        advanceTo(protectedVassal.sim(), DECISION_DAY);
        assertTrue(notices(protectedVassal.sim()).isEmpty());
    }

    @Test
    void militaryAdvantageAloneDoesNotStartIndependence() {
        Scenario scenario = scene(30);
        SandboxSim sim = scenario.sim();
        sim.city(scenario.vassalCity()).tributeDelta = 0;
        sim.setStance(scenario.vassal(), scenario.enemy(), Stance.WAR);
        advanceTo(sim, DECISION_DAY);

        assertTrue(notices(sim).isEmpty());
        assertEquals(Stance.VASSAL, sim.stance(scenario.vassal(), scenario.overlord()));
    }

    @Test
    void reinforcementsCancelPendingIndependence() {
        Scenario scenario = scene(30);
        SandboxSim sim = scenario.sim();
        sim.setStance(scenario.vassal(), scenario.enemy(), Stance.WAR);
        advanceTo(sim, PERIOD);
        DiplomacyMail notice = onlyNotice(sim);

        sim.city(scenario.overlordCity()).tributeDelta = 35;
        advanceTo(sim, DECISION_DAY);

        assertEquals(MailStatus.EXPIRED, notice.status);
        assertEquals(Stance.VASSAL, sim.stance(scenario.vassal(), scenario.overlord()));
    }

    @Test
    void saveWithoutNoticeCanIssueOneAndRoundTripKeepsItsDeadline() {
        Scenario scenario = scene(30);
        SandboxSim sim = scenario.sim();
        sim.setStance(scenario.vassal(), scenario.enemy(), Stance.WAR);
        sim = roundTrip(sim);
        assertEquals(Stance.VASSAL, sim.stance(scenario.vassal(), scenario.overlord()));
        assertEquals(Stance.WAR, sim.stance(scenario.vassal(), scenario.enemy()));
        advanceTo(sim, PERIOD);
        long noticeId = onlyNotice(sim).id;

        sim = roundTrip(sim);
        sim.diplomacy().tickCount += SimRules.REPLY_WINDOW_TICKS;
        advanceTo(sim, DECISION_DAY - 1);
        assertEquals(MailStatus.PENDING, onlyNotice(sim).status);
        advanceTo(sim, DECISION_DAY);

        assertEquals(noticeId, onlyNotice(sim).id);
        assertEquals(MailStatus.ACCEPTED, onlyNotice(sim).status);
        assertEquals(0, sim.polity(scenario.vassal()).vassalOf);
    }

    @Test
    void peaceWithEnemyWithdrawsWarningOnTheNextDiplomacyReview() {
        Scenario scenario = scene(30);
        SandboxSim sim = scenario.sim();
        sim.setStance(scenario.vassal(), scenario.enemy(), Stance.WAR);
        advanceTo(sim, PERIOD);
        DiplomacyMail notice = onlyNotice(sim);
        assertEquals(MailStatus.PENDING, notice.status);

        makePeaceWithEnemy(scenario);
        advanceTo(sim, 2 * PERIOD);

        assertEquals(MailStatus.EXPIRED, notice.status);
        assertEquals(Stance.VASSAL, sim.stance(scenario.vassal(), scenario.overlord()));
        assertFalse(sim.recentEvents(100).stream().anyMatch(event ->
                event.kind() == SimEventKind.VASSAL_INDEPENDENCE_GRANTED));
    }

    @Test
    void playerOverlordCannotAcceptAWarningAfterPeaceEvenBeforeTheNextReview() {
        Scenario scenario = scene(30);
        SandboxSim sim = scenario.sim();
        sim.bindPlayerPolity("player-overlord", scenario.overlord());
        sim.setStance(scenario.vassal(), scenario.enemy(), Stance.WAR);
        advanceTo(sim, PERIOD);
        DiplomacyMail notice = onlyNotice(sim);

        makePeaceWithEnemy(scenario);
        assertFalse(sim.diplomacy().respond(sim, notice.id, scenario.overlord(), MailStatus.ACCEPTED, null).ok());
        assertEquals(MailStatus.EXPIRED, notice.status);
        assertEquals(Stance.VASSAL, sim.stance(scenario.vassal(), scenario.overlord()));
    }

    @Test
    void voluntaryReleaseClosesThePreviousIndependenceWarningImmediately() {
        Scenario scenario = scene(30);
        SandboxSim sim = scenario.sim();
        sim.setStance(scenario.vassal(), scenario.enemy(), Stance.WAR);
        advanceTo(sim, PERIOD);
        DiplomacyMail notice = onlyNotice(sim);

        var release = sim.diplomacy().send(sim, scenario.overlord(), scenario.vassal(), MailType.RELEASE_VASSAL, "");
        assertTrue(release.ok());
        assertTrue(sim.diplomacy().respond(sim, release.mail().id, scenario.vassal(), MailStatus.ACCEPTED, null).ok());

        assertEquals(MailStatus.EXPIRED, notice.status);
        assertEquals(0, sim.polity(scenario.vassal()).vassalOf);
        assertEquals(Stance.PEACE, sim.stance(scenario.vassal(), scenario.overlord()));
    }

    @Test
    void playerVassalDoesNotReceiveAnAutomaticDecision() {
        Scenario scenario = scene(30);
        SandboxSim sim = scenario.sim();
        sim.bindPlayerPolity("player-vassal", scenario.vassal());
        sim.setStance(scenario.vassal(), scenario.enemy(), Stance.WAR);
        advanceTo(sim, DECISION_DAY);

        assertTrue(notices(sim).isEmpty());
        assertEquals(Stance.VASSAL, sim.stance(scenario.vassal(), scenario.overlord()));
    }

    @Test
    void playerOverlordCanRejectAndWillNotGetAnotherNoticeForThatVassalage() {
        Scenario scenario = scene(30);
        SandboxSim sim = scenario.sim();
        sim.bindPlayerPolity("player-overlord", scenario.overlord());
        sim.setStance(scenario.vassal(), scenario.enemy(), Stance.WAR);
        advanceTo(sim, DECISION_DAY);
        DiplomacyMail notice = onlyNotice(sim);
        assertEquals(MailStatus.PENDING, notice.status);
        assertTrue(sim.diplomacy().respond(sim, notice.id, scenario.overlord(), MailStatus.REJECTED, null).ok());

        advanceTo(sim, DECISION_DAY + SimRules.MAIL_EXPIRE_DAYS + PERIOD);
        assertEquals(MailStatus.REJECTED, onlyNotice(sim).status);
        assertEquals(Stance.VASSAL, sim.stance(scenario.vassal(), scenario.overlord()));
    }

    @Test
    void playerOverlordNoticeStillNeedsConsentAfterReload() {
        Scenario scenario = scene(30);
        SandboxSim sim = scenario.sim();
        sim.bindPlayerPolity("player-overlord", scenario.overlord());
        sim.setStance(scenario.vassal(), scenario.enemy(), Stance.WAR);
        advanceTo(sim, PERIOD);
        sim = roundTrip(sim);
        advanceTo(sim, DECISION_DAY);

        DiplomacyMail notice = onlyNotice(sim);
        assertEquals(MailStatus.PENDING, notice.status);
        assertTrue(sim.diplomacy().respond(sim, notice.id, scenario.overlord(), MailStatus.ACCEPTED, null).ok());
        assertEquals(0, sim.polity(scenario.vassal()).vassalOf);
        assertEquals(Stance.TRUCE, sim.stance(scenario.vassal(), scenario.overlord()));
    }

    @Test
    void strongerUltimateOverlordPreventsIndependenceUntilTheProtectionChainBreaks() {
        Scenario scenario = scene(30);
        SandboxSim sim = scenario.sim();
        int protector = sim.foundPolity("北庭", 0xFFAA8844);
        foundDefendingCity(sim, protector, 95, 380, 900);
        acceptVassalage(sim, protector, scenario.overlord());
        sim.setStance(scenario.vassal(), scenario.enemy(), Stance.WAR);
        advanceTo(sim, PERIOD);

        assertEquals(protector, sim.diplomacy().rootPolityOf(sim, scenario.vassal()));
        assertTrue(notices(sim).isEmpty());
        var release = sim.diplomacy().send(sim, protector, scenario.overlord(), MailType.RELEASE_VASSAL, "");
        assertTrue(release.ok(), release.message());
        assertTrue(sim.diplomacy().respond(sim, release.mail().id, scenario.overlord(), MailStatus.ACCEPTED, null).ok());
        advanceTo(sim, 2 * PERIOD);

        assertEquals(scenario.overlord(), sim.diplomacy().rootPolityOf(sim, scenario.vassal()));
        assertTrue(notices(sim).stream().anyMatch(mail -> mail.pending()
                && mail.fromPolityId == scenario.vassal() && mail.toPolityId == scenario.overlord()));
    }

    @Test
    void stalePeaceAndCrossedVassalageOffersCannotOverwriteNewVassalage() {
        SandboxSim sim = world();
        int east = sim.foundPolity("东岸", 0xFF112233);
        int west = sim.foundPolity("西岸", 0xFF334455);
        sim.setStance(east, west, Stance.WAR);
        var peace = sim.diplomacy().send(sim, east, west, MailType.PEACE, "");
        var first = sim.diplomacy().send(sim, east, west, MailType.VASSAL, "");
        var second = sim.diplomacy().send(sim, west, east, MailType.VASSAL, "");
        assertTrue(peace.ok(), peace.message());
        assertTrue(first.ok(), first.message());
        assertTrue(second.ok(), second.message());

        assertTrue(sim.diplomacy().respond(sim, first.mail().id, west, MailStatus.ACCEPTED, null).ok());
        assertFalse(sim.diplomacy().respond(sim, second.mail().id, east, MailStatus.ACCEPTED, null).ok());
        assertEquals(MailStatus.EXPIRED, second.mail().status);
        assertFalse(sim.diplomacy().respond(sim, peace.mail().id, west, MailStatus.ACCEPTED, null).ok());
        assertEquals(MailStatus.EXPIRED, peace.mail().status);
        assertEquals(0, sim.polity(east).vassalOf);
        assertEquals(east, sim.polity(west).vassalOf);
        assertEquals(Stance.VASSAL, sim.stance(east, west));
    }

    @Test
    void formalWarFollowsTheVassalChainAndHonorsASubjectsExistingCeasefire() {
        SandboxSim sim = world();
        int root = sim.foundPolity("北庭", 0xFF112233);
        int lord = sim.foundPolity("河谷", 0xFF334455);
        int subject = sim.foundPolity("山城", 0xFF556677);
        int protectedSubject = sim.foundPolity("港城", 0xFF778899);
        int enemy = sim.foundPolity("南庭", 0xFF998877);
        foundDefendingCity(sim, root, 64, 80, 400);
        foundDefendingCity(sim, lord, 128, 160, 200);
        foundDefendingCity(sim, subject, 200, 260, 100);
        foundDefendingCity(sim, protectedSubject, 120, 320, 100);
        foundDefendingCity(sim, enemy, 260, 80, 100);
        acceptVassalage(sim, lord, subject);
        acceptVassalage(sim, root, lord);
        acceptVassalage(sim, root, protectedSubject);
        sim.setStance(protectedSubject, enemy, Stance.WAR);
        var peace = sim.diplomacy().send(sim, protectedSubject, enemy, MailType.PEACE, "");
        assertTrue(peace.ok(), peace.message());
        assertTrue(sim.diplomacy().respond(sim, peace.mail().id, enemy, MailStatus.ACCEPTED, null).ok());
        sim.polity(root).renown = SimRules.WAR_RENOWN_MIN;

        assertFalse(sim.diplomacy().declareWar(sim, root, subject).ok());
        var declaration = sim.diplomacy().declareWar(sim, root, enemy);
        assertTrue(declaration.ok(), declaration.message());
        long startDay = sim.diplomacy().warStartDay(root, enemy);
        assertTrue(startDay > sim.day());
        assertEquals(startDay, sim.diplomacy().warStartDay(lord, enemy));
        assertEquals(startDay, sim.diplomacy().warStartDay(subject, enemy));
        assertEquals(Stance.TENSION, sim.stance(subject, enemy));
        assertEquals(-1L, sim.diplomacy().warStartDay(protectedSubject, enemy));
        assertEquals(Stance.PEACE, sim.stance(protectedSubject, enemy));
        assertEquals(Stance.VASSAL, sim.stance(subject, lord));
    }

    private static void acceptVassalage(SandboxSim sim, int overlord, int vassal) {
        var offer = sim.diplomacy().send(sim, overlord, vassal, MailType.VASSAL, "");
        assertTrue(offer.ok(), offer.message());
        var answer = sim.diplomacy().respond(sim, offer.mail().id, vassal, MailStatus.ACCEPTED, null);
        assertTrue(answer.ok(), answer.message());
    }

    private static void makePeaceWithEnemy(Scenario scenario) {
        SandboxSim sim = scenario.sim();
        var offer = sim.diplomacy().send(sim, scenario.vassal(), scenario.enemy(), MailType.PEACE, "");
        assertTrue(offer.ok());
        assertTrue(sim.diplomacy().respond(sim, offer.mail().id, scenario.enemy(), MailStatus.ACCEPTED, null).ok());
        assertEquals(Stance.PEACE, sim.stance(scenario.vassal(), scenario.enemy()));
    }

    private static Scenario scene(int overlordPopulation) {
        SandboxSim sim = world();
        int overlord = sim.foundPolity("宗主", 0xFFE35050);
        int vassal = sim.foundPolity("附庸", 0xFF558AE3);
        int enemy = sim.foundPolity("敌国", 0xFF5B9A5B);
        var vassalage = sim.diplomacy().send(sim, overlord, vassal, MailType.VASSAL, "");
        assertTrue(vassalage.ok(), vassalage.message());
        assertTrue(sim.diplomacy().respond(sim, vassalage.mail().id, vassal, MailStatus.ACCEPTED, null).ok());
        int overlordCity = foundDefendingCity(sim, overlord, 60, 90, overlordPopulation);
        int vassalCity = foundDefendingCity(sim, vassal, 400, 90, 320);
        foundDefendingCity(sim, enemy, 400, 420, 290);
        sim.city(vassalCity).tributeDelta = -12;
        return new Scenario(sim, overlord, vassal, enemy, overlordCity, vassalCity);
    }

    private static int foundDefendingCity(SandboxSim sim, int polityId, int x, int z, int population) {
        int id = sim.foundCityForce(polityId, x, z, population, "城" + polityId);
        assertTrue(id > 0);
        City city = sim.city(id);
        city.policy = CityPolicy.DEFEND;
        city.food = population * 20;
        return id;
    }

    private static SandboxSim roundTrip(SandboxSim sim) {
        SandboxSim restored = world();
        restored.restoreState(SimStateRecord.decode(sim.currentState().encode()));
        return restored;
    }

    private static SandboxSim world() {
        return new SandboxSim(20261206L, 512, SimTerrain.allLand());
    }

    private static void advanceTo(SandboxSim sim, long day) {
        while (sim.day() < day) {
            sim.tick();
        }
    }

    private static List<DiplomacyMail> notices(SandboxSim sim) {
        return sim.diplomacy().mails().stream().filter(mail -> mail.type == MailType.RELEASE_VASSAL).toList();
    }

    private static DiplomacyMail onlyNotice(SandboxSim sim) {
        List<DiplomacyMail> notices = notices(sim);
        assertEquals(1, notices.size());
        return notices.getFirst();
    }

    private record Scenario(SandboxSim sim, int overlord, int vassal, int enemy, int overlordCity, int vassalCity) {}
}
