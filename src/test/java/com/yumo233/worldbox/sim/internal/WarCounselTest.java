package com.yumo233.worldbox.sim.internal;

import com.yumo233.worldbox.sim.CivicFood;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.CityPolicy;
import com.yumo233.worldbox.sim.MailStatus;
import com.yumo233.worldbox.sim.MailType;
import com.yumo233.worldbox.sim.RealmQuestion;
import com.yumo233.worldbox.sim.SimRules;
import com.yumo233.worldbox.sim.Stance;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WarCounselTest {
    @Test
    void theSameWarIntentWaitsForPlayerApprovalAndExecutesForAi() {
        Scene ai = scene(false);
        ai.sim().updateAiDiplomacy();
        assertEquals(Stance.TENSION, ai.stance());
        assertEquals(1, ai.sim().outbox(ai.from()).size());

        Scene player = scene(true);
        player.sim().updateAiDiplomacy();
        assertEquals(Stance.PEACE, player.stance());
        assertTrue(player.sim().outbox(player.from()).isEmpty());
        RealmQuestion question = question(player);
        assertEquals(player.to(), question.targetPolityId());
        assertEquals(RealmQuestion.Status.STALE, reply(player, question, player.to(), true).status());
        assertEquals(Stance.PEACE, player.stance());
        assertEquals(RealmQuestion.Status.APPROVED, reply(player, question, player.from(), true).status());
        assertEquals(Stance.TENSION, player.stance());
        assertEquals(ai.sim().diplomacy().warStartDay(ai.from(), ai.to()),
                player.sim().diplomacy().warStartDay(player.from(), player.to()));
        assertEquals(RealmQuestion.Status.APPROVED, reply(player, question, player.from(), true).status());
        assertEquals(1, player.sim().outbox(player.from()).size());
    }

    @Test
    void autonomousPlayerRealmWaitsForFoodAndAnOffensiveCityBeforeDeclaring() {
        Scene scene = scene(true);
        var sim = scene.sim();
        sim.setTrialFrontier(true);
        sim.setAutonomousRealm(true);
        sim.setAiCanDeclareWarOnPlayer(false);
        scene.home().food = CivicFood.dailyNeed(scene.home()) - 1;
        sim.updateAiDiplomacy();
        assertEquals(Stance.PEACE, scene.stance());

        scene.home().food++;
        scene.home().policy = CityPolicy.DEFEND;
        sim.updateAiDiplomacy();
        assertEquals(Stance.PEACE, scene.stance());

        scene.home().policy = CityPolicy.EXPAND;
        sim.updateAiDiplomacy();
        assertEquals(Stance.TENSION, scene.stance());
        assertEquals(MailType.DECLARE_WAR, sim.outbox(scene.from()).getFirst().type);
        assertTrue(sim.realmDecisions().questions(scene.from()).isEmpty());
    }

    @Test
    void autonomousModeStillHonorsTheBanOnAttackingThePlayer() {
        Scene scene = scene(false);
        var sim = scene.sim();
        sim.bindPlayerPolity("player", scene.to());
        sim.setTrialFrontier(true);
        sim.setAutonomousRealm(true);
        sim.setAiCanDeclareWarOnPlayer(false);
        sim.updateAiDiplomacy();
        assertEquals(Stance.PEACE, scene.stance());

        sim.setAiCanDeclareWarOnPlayer(true);
        sim.updateAiDiplomacy();
        assertEquals(Stance.TENSION, scene.stance());
    }

    @Test
    void autonomousAllianceHonorsAllianceMailRejectionBeforeForming() {
        Scene scene = scene(true);
        var sim = scene.sim();
        sim.setTrialFrontier(true);
        sim.polity(scene.from()).renown = SimRules.AI_ALLIANCE_RENOWN_MIN;
        sim.polity(scene.to()).renown = SimRules.AI_ALLIANCE_RENOWN_MIN;
        scene.home().policy = CityPolicy.DEFEND;
        sim.city(scene.target()).policy = CityPolicy.DEFEND;
        sim.updateAiDiplomacy();
        var offer = sim.inbox(scene.from()).getFirst();
        assertEquals(MailType.ALLIANCE, offer.type);
        assertTrue(sim.respondMail(offer.id, scene.from(), MailStatus.REJECTED, null).ok());

        sim.setAutonomousRealm(true);
        sim.updateAiDiplomacy();
        assertEquals(Stance.PEACE, scene.stance());

        sim.state.day += SimRules.MAIL_EXPIRE_DAYS;
        sim.updateAiDiplomacy();
        assertEquals(Stance.ALLIANCE, scene.stance());
        assertTrue(sim.diplomacy().allianceOf(scene.from()).has(scene.to()));
    }

    @Test
    void mapDeclarationStartsPreparationWithoutCreatingAnApproval() {
        Scene scene = scene(true);
        var sim = scene.sim();
        int prepDays = 6;
        sim.diplomacy().setWarPrepDays(prepDays);
        int renown = sim.polity(scene.from()).renown;

        var result = WarCounsel.declareFromMap(sim, scene.from(), scene.to());
        assertTrue(result.ok(), result.message());
        assertEquals(Stance.TENSION, scene.stance());
        assertEquals(sim.day() + prepDays, sim.diplomacy().warStartDay(scene.from(), scene.to()));
        assertEquals(renown, sim.polity(scene.from()).renown);
        assertTrue(sim.realmDecisions().questions(scene.from()).isEmpty());
        assertFalse(WarCounsel.declareFromMap(sim, scene.from(), scene.to()).ok());
        var outbox = sim.outbox(scene.from());
        assertEquals(1, outbox.size());
        assertEquals(MailType.DECLARE_WAR, outbox.getFirst().type);
        assertEquals(MailStatus.ACCEPTED, outbox.getFirst().status);
    }

    @Test
    void mapDeclarationLeavesPendingDiplomaticApprovalToItsOwnPath() {
        Scene scene = scene(true);
        var sim = scene.sim();
        assertTrue(sim.sendMail(scene.from(), scene.to(), MailType.DECLARE_WAR, "").ok());
        assertEquals(Stance.PEACE, scene.stance());
        RealmQuestion pending = question(scene);

        assertTrue(WarCounsel.declareFromMap(sim, scene.from(), scene.to()).ok());
        assertEquals(pending, question(scene));
        assertEquals(RealmQuestion.Status.CHANGED, reply(scene, pending, scene.from(), true).status());
        assertEquals(Stance.TENSION, scene.stance());
        assertEquals(1, sim.outbox(scene.from()).size());
    }

    @Test
    void mapDeclarationRejectsAnAiOwnerAndHonorsTheTruce() {
        Scene scene = scene(false);
        var sim = scene.sim();
        assertFalse(WarCounsel.declareFromMap(sim, scene.from(), scene.to()).ok());
        assertEquals(Stance.PEACE, scene.stance());

        sim.bindPlayerPolity("player", scene.from());
        sim.diplomacy().startTruce(scene.from(), scene.to(), sim.day());
        sim.setStance(scene.from(), scene.to(), Stance.TRUCE);
        assertFalse(WarCounsel.declareFromMap(sim, scene.from(), scene.to()).ok());
        assertEquals(Stance.TRUCE, scene.stance());
        assertEquals(-1L, sim.diplomacy().warStartDay(scene.from(), scene.to()));
        assertTrue(sim.outbox(scene.from()).isEmpty());
    }

    @Test
    void mapDeclarationHonorsACommonAllianceBeyondTheFirst() {
        Scene scene = scene(true);
        var sim = scene.sim();
        int firstAlly = sim.foundPolity("先盟友", 0xFF00FF00);
        int secondAlly = sim.foundPolity("后盟友", 0xFF00FFFF);
        sim.diplomacy().foundAlliance(sim, scene.from(), firstAlly, "先盟");
        var shared = sim.diplomacy().foundAlliance(sim, scene.to(), secondAlly, "共同盟约");
        sim.formAlliance(scene.to(), scene.from());
        assertEquals(Stance.PEACE, scene.stance());
        assertTrue(shared.has(scene.from()));
        int renown = sim.polity(scene.from()).renown;

        var result = WarCounsel.declareFromMap(sim, scene.from(), scene.to());
        assertFalse(result.ok());
        assertTrue(result.message().contains(shared.name));
        assertEquals(Stance.PEACE, scene.stance());
        assertTrue(shared.has(scene.from()));
        assertTrue(shared.has(scene.to()));
        assertEquals(renown, sim.polity(scene.from()).renown);
        assertEquals(-1L, sim.diplomacy().warStartDay(scene.from(), scene.to()));
        assertTrue(sim.outbox(scene.from()).isEmpty());
    }

    @Test
    void refusalCoolsDownAndAChangedTargetInvalidatesApproval() {
        Scene player = scene(true);
        player.sim().updateAiDiplomacy();
        RealmQuestion refused = question(player);
        assertEquals(RealmQuestion.Status.REJECTED, reply(player, refused, player.from(), false).status());
        player.sim().state.day = RealmDecisions.COOLDOWN_DAYS - 1;
        player.sim().updateAiDiplomacy();
        assertTrue(player.sim().realmDecisions().questions(player.from()).isEmpty());
        assertEquals(Stance.PEACE, player.stance());

        player.sim().state.day++;
        player.sim().updateAiDiplomacy();
        RealmQuestion stale = question(player);
        player.sim().setStance(player.from(), player.to(), Stance.ALLIANCE);
        assertEquals(RealmQuestion.Status.CHANGED, reply(player, stale, player.from(), true).status());
        assertEquals(Stance.ALLIANCE, player.stance());
    }

    @Test
    void insufficientStoredFoodPreventsBothAutonomousWarIntents() {
        for (boolean isPlayer : new boolean[] {false, true}) {
            Scene scene = scene(isPlayer);
            scene.sim().setTrialFrontier(true);
            scene.home().food = CivicFood.dailyNeed(scene.home()) - 1;
            scene.sim().updateAiDiplomacy();
            assertEquals(Stance.PEACE, scene.stance());
            assertTrue(scene.sim().realmDecisions().questions(scene.from()).isEmpty());

            scene.home().food++;
            scene.sim().updateAiDiplomacy();
            if (isPlayer) {
                assertEquals(scene.to(), question(scene).targetPolityId());
            } else {
                assertEquals(Stance.TENSION, scene.stance());
            }
        }
    }

    @Test
    void approvingBetrayalBreaksTheAllianceAndStartsWarImmediately() {
        Scene scene = scene(true);
        var sim = scene.sim();
        sim.setStance(scene.from(), scene.to(), Stance.ALLIANCE);
        int defenderAlly = sim.foundPolity("守方盟友", 0xFF00FF00);
        sim.foundCityForce(defenderAlly, 164, 190, 100, "守方盟城");
        sim.setStance(scene.to(), defenderAlly, Stance.ALLIANCE);
        sim.diplomacy().allianceOf(defenderAlly).level = SimRules.ALLY_WAR_FOLLOW_MIN_LEVEL;
        int renown = sim.polity(scene.from()).renown;

        assertTrue(sim.sendMail(scene.from(), scene.to(), MailType.BETRAY, "").ok());
        RealmQuestion question = question(scene);
        assertEquals(RealmQuestion.Kind.BETRAYAL, question.kind());
        assertEquals(Stance.ALLIANCE, scene.stance());
        assertEquals(renown, sim.polity(scene.from()).renown);
        assertEquals(RealmQuestion.Status.APPROVED, reply(scene, question, scene.from(), true).status());
        assertEquals(Stance.WAR, scene.stance());
        assertEquals(Stance.WAR, sim.stance(scene.from(), defenderAlly));
        assertEquals(Stance.ALLIANCE, sim.stance(scene.to(), defenderAlly));
        assertEquals(renown - SimRules.BETRAY_RENOWN_PENALTY, sim.polity(scene.from()).renown);
        assertTrue(sim.diplomacy().allianceOf(scene.from()) == null
                || !sim.diplomacy().allianceOf(scene.from()).has(scene.to()));
    }

    @Test
    void oldAutomaticTensionCannotStartWar() {
        Scene scene = scene(false);
        var sim = scene.sim();
        sim.polity(scene.from()).renown = 0;
        sim.setStance(scene.from(), scene.to(), Stance.TENSION);
        long key = SimRules.stanceKey(scene.from(), scene.to());
        sim.state.tensionSince.put(key, 0L);
        sim.state.warDelay.put(key, 1);
        sim.state.day = 5;

        sim.updateAiDiplomacy();

        assertEquals(Stance.PEACE, scene.stance());
        assertFalse(sim.state.tensionSince.containsKey(key));
        assertFalse(sim.state.warDelay.containsKey(key));
        assertTrue(sim.armies().isEmpty());
    }

    @Test
    void boundAllyFollowsWarAndDispatchesWithoutEmptyingTheHomeGarrison() {
        Scene scene = scene(false);
        var sim = scene.sim();
        int ally = sim.foundPolity("同盟", 0xFF00FF00);
        sim.bindPlayerPolity("allied-player", ally);
        int allyCity = sim.foundCityForce(ally, 64, 190, 300, "盟友城");
        sim.formAlliance(scene.from(), ally);
        sim.diplomacy().allianceOf(ally).level = SimRules.ALLY_WAR_FOLLOW_MIN_LEVEL;
        sim.recomputePolityTroops();
        assertTrue(sim.sendMail(scene.from(), scene.to(), MailType.DECLARE_WAR, "").ok());
        assertEquals(Stance.TENSION, sim.stance(ally, scene.to()));
        assertTrue(sim.realmDecisions().questions(ally).isEmpty());

        sim.state.day = sim.diplomacy().warStartDay(scene.from(), scene.to());
        sim.diplomacy().dailyTick(sim);
        assertEquals(Stance.WAR, sim.stance(ally, scene.to()));
        int before = sim.city(allyCity).troops;
        sim.updateAiArmies();

        assertTrue(sim.armies().stream().anyMatch(army -> army.polityId == ally && army.targetCityId == scene.target()));
        assertTrue(sim.city(allyCity).troops >= Math.ceilDiv(before, 3));
        assertTrue(sim.realmDecisions().questions(ally).isEmpty());
    }

    @Test
    void defensiveAllianceSharesTheWarDateWhileLowLevelAndTrucedAlliesStayOut() {
        Scene scene = scene(false);
        var sim = scene.sim();
        int ally = sim.foundPolity("攻方盟友", 0xFF00FF00);
        int guard = sim.foundPolity("守方盟友", 0xFFFFFF00);
        int truced = sim.foundPolity("停战盟友", 0xFFFF00FF);
        sim.foundCityForce(ally, 64, 190, 100, "攻方盟城");
        sim.foundCityForce(guard, 164, 190, 100, "守方盟城");
        sim.foundCityForce(truced, 210, 110, 100, "停战盟城");
        sim.bindPlayerPolity("defensive-ally", guard);
        sim.formAlliance(scene.from(), ally);
        sim.formAlliance(scene.to(), guard);
        sim.formAlliance(scene.to(), truced);
        sim.diplomacy().allianceOf(guard).level = SimRules.ALLY_WAR_FOLLOW_MIN_LEVEL;
        sim.startTruceBetween(scene.from(), truced);
        sim.startTruceBetween(ally, truced);
        assertTrue(sim.sendMail(scene.from(), scene.to(), MailType.DECLARE_WAR, "").ok());

        long opens = sim.diplomacy().warStartDay(scene.from(), scene.to());
        assertEquals(Stance.TENSION, sim.stance(scene.from(), guard));
        assertEquals(opens, sim.diplomacy().warStartDay(scene.from(), guard));
        assertEquals(Stance.PEACE, sim.stance(ally, scene.to()));
        assertEquals(Stance.PEACE, sim.stance(ally, guard));
        assertEquals(Stance.TRUCE, sim.stance(scene.from(), truced));
        assertTrue(sim.realmDecisions().questions(guard).isEmpty());

        sim.state.day = opens;
        sim.diplomacy().dailyTick(sim);
        assertEquals(Stance.WAR, sim.stance(scene.from(), guard));
        assertEquals(Stance.PEACE, sim.stance(ally, guard));
    }

    @Test
    void overlordAndFellowVassalDefendAnAttackedVassal() {
        Scene scene = scene(false);
        var sim = scene.sim();
        int overlord = sim.foundPolity("守方宗主", 0xFF00FF00);
        int fellowVassal = sim.foundPolity("守方友邦", 0xFFFFFF00);
        sim.foundCityForce(overlord, 64, 190, 100, "宗主城");
        sim.foundCityForce(fellowVassal, 164, 190, 100, "同宗城");
        sim.bindPlayerPolity("defensive-overlord", overlord);
        sim.polity(scene.to()).vassalOf = overlord;
        sim.polity(fellowVassal).vassalOf = overlord;

        assertTrue(sim.sendMail(scene.from(), scene.to(), MailType.DECLARE_WAR, "").ok());
        long opens = sim.diplomacy().warStartDay(scene.from(), scene.to());
        assertEquals(opens, sim.diplomacy().warStartDay(scene.from(), overlord));
        assertEquals(opens, sim.diplomacy().warStartDay(scene.from(), fellowVassal));
        assertTrue(sim.realmDecisions().questions(overlord).isEmpty());

        sim.state.day = opens;
        sim.diplomacy().dailyTick(sim);
        assertEquals(Stance.WAR, sim.stance(scene.from(), overlord));
        assertEquals(Stance.WAR, sim.stance(scene.from(), fellowVassal));
    }

    @Test
    void bothActiveAlliancesCanFightAcrossTheSameBattleLines() {
        Scene scene = scene(false);
        var sim = scene.sim();
        int ally = sim.foundPolity("攻方盟友", 0xFF00FF00);
        int guard = sim.foundPolity("守方盟友", 0xFFFFFF00);
        sim.foundCityForce(ally, 64, 190, 100, "攻方盟城");
        sim.foundCityForce(guard, 164, 190, 100, "守方盟城");
        sim.setStance(scene.from(), ally, Stance.ALLIANCE);
        sim.setStance(scene.to(), guard, Stance.ALLIANCE);
        sim.diplomacy().allianceOf(ally).level = SimRules.ALLY_WAR_FOLLOW_MIN_LEVEL;
        sim.diplomacy().allianceOf(guard).level = SimRules.ALLY_WAR_FOLLOW_MIN_LEVEL;
        assertTrue(sim.sendMail(scene.from(), scene.to(), MailType.DECLARE_WAR, "").ok());

        long opens = sim.diplomacy().warStartDay(scene.from(), scene.to());
        assertEquals(opens, sim.diplomacy().warStartDay(ally, scene.to()));
        assertEquals(opens, sim.diplomacy().warStartDay(scene.from(), guard));
        assertEquals(opens, sim.diplomacy().warStartDay(ally, guard));
        sim.state.day = opens;
        sim.diplomacy().dailyTick(sim);
        assertEquals(Stance.WAR, sim.stance(ally, guard));
        assertEquals(Stance.ALLIANCE, sim.stance(guard, scene.to()));
    }

    @Test
    void hostileCounterClosesItsOriginalMailOnlyAfterApprovalEvenAfterStorage() throws IOException {
        Scene scene = scene(true);
        var sim = scene.sim();
        assertTrue(sim.sendMail(scene.to(), scene.from(), MailType.THREAT, "").ok());
        var original = sim.inbox(scene.from()).getFirst();
        assertTrue(sim.respondMail(original.id, scene.from(), MailStatus.COUNTERED, MailType.DECLARE_WAR, "").ok());
        assertEquals(MailStatus.PENDING, original.status);
        assertEquals(Stance.PEACE, scene.stance());
        RealmQuestion question = question(scene);
        var bytes = new ByteArrayOutputStream();
        try (var out = new DataOutputStream(bytes)) {
            RealmDecisionStore.write(out, sim.realmDecisions().snapshot());
        }
        try (var in = new DataInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
            sim.realmDecisions().restore(RealmDecisionStore.read(in));
            assertEquals(-1, in.read());
        }

        assertEquals(RealmQuestion.Status.APPROVED, reply(scene, question, scene.from(), true).status());
        assertEquals(Stance.TENSION, scene.stance());
        assertEquals(MailStatus.COUNTERED, original.status);
        assertEquals(sim.outbox(scene.from()).getFirst().id, original.counterId);
        assertTrue(sim.realmDecisions().snapshot().counteredMails().isEmpty());
    }

    @Test
    void closingTheOriginalMailInvalidatesItsPendingHostileCounter() {
        Scene scene = scene(true);
        var sim = scene.sim();
        assertTrue(sim.sendMail(scene.to(), scene.from(), MailType.THREAT, "").ok());
        var original = sim.inbox(scene.from()).getFirst();
        assertTrue(sim.respondMail(original.id, scene.from(), MailStatus.COUNTERED, MailType.DECLARE_WAR, "").ok());
        RealmQuestion question = question(scene);
        assertTrue(sim.respondMail(original.id, scene.from(), MailStatus.REJECTED, null, "").ok());

        assertEquals(RealmQuestion.Status.CHANGED, reply(scene, question, scene.from(), true).status());
        assertEquals(MailStatus.REJECTED, original.status);
        assertEquals(Stance.PEACE, scene.stance());
    }

    private static RealmQuestion question(Scene scene) {
        var questions = scene.sim().realmDecisions().questions(scene.from());
        assertEquals(1, questions.size());
        return questions.getFirst();
    }

    private static RealmQuestion.Receipt reply(Scene scene, RealmQuestion question, int signer, boolean accept) {
        var sim = scene.sim();
        return sim.realmDecisions().reply(question.gameId(), question.ownerPolityId(), signer, question.id(),
                accept, sim.day(), pending -> {
                    var result = WarCounsel.resolveQuestion(sim, pending);
                    return result.ok() ? RealmQuestion.Outcome.approved(result.message())
                            : RealmQuestion.Outcome.changed(result.message());
                });
    }

    private static Scene scene(boolean player) {
        var sim = new SandboxSim(20261206L, 256);
        int from = sim.foundPolity("甲国", 0xFFFF0000);
        int to = sim.foundPolity("乙国", 0xFF0000FF);
        int home = sim.foundCityForce(from, 64, 64, 300, "甲城");
        int target = sim.foundCityForce(to, 164, 64, 50, "乙城");
        if (player) sim.bindPlayerPolity("player", from);
        sim.polity(from).renown = SimRules.WAR_RENOWN_MIN;
        sim.recomputePolityTroops();
        return new Scene(sim, from, to, sim.city(home), target);
    }

    private record Scene(SandboxSim sim, int from, int to, City home, int target) {
        Stance stance() { return sim.stance(from, to); }
    }
}
