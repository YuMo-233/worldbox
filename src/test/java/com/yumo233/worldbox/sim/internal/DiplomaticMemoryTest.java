package com.yumo233.worldbox.sim.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.yumo233.worldbox.sim.DiplomacyMail;
import com.yumo233.worldbox.sim.MailStatus;
import com.yumo233.worldbox.sim.MailType;
import com.yumo233.worldbox.sim.SimEventKind;
import com.yumo233.worldbox.sim.SimRules;
import com.yumo233.worldbox.sim.SimTerrain;
import com.yumo233.worldbox.sim.Stance;
import org.junit.jupiter.api.Test;

/** 外交记忆只验证真实信件路径和真实粮库变动。 */
class DiplomaticMemoryTest {
    private static final int SIZE = 256;

    @Test
    void earlyAllianceBreakLeavesRenownCostAndTrustCooldown() {
        SandboxSim sim = scene();
        int a = sim.foundPolity("甲", 0xFFFF0000);
        int b = sim.foundPolity("乙", 0xFF0000FF);
        sim.foundCityForce(a, 64, 64, 20, "甲城");
        sim.foundCityForce(b, 192, 64, 20, "乙城");
        sim.polity(a).renown = SimRules.ALLIANCE_RENOWN_MIN;
        DiplomacyMail offer = sim.diplomacy().send(sim, a, b, MailType.ALLIANCE, "").mail();
        assertTrue(sim.diplomacy().respond(sim, offer.id, b, MailStatus.ACCEPTED, null).ok());
        DiplomacyMail leave = sim.diplomacy().send(sim, a, b, MailType.BREAK_ALLIANCE, "").mail();
        assertTrue(sim.diplomacy().respond(sim, leave.id, b, MailStatus.ACCEPTED, null).ok());

        assertEquals(SimRules.ALLIANCE_RENOWN_MIN - SimRules.BETRAY_RENOWN_PENALTY / 2, sim.polity(a).renown);
        DiplomaticMemory.Between memory = sim.diplomacy().memory().between(a, b);
        assertTrue(memory.distrusts(sim.day()));
        assertTrue(sim.recentEvents(20).stream().anyMatch(event ->
                event.kind() == SimEventKind.ALLIANCE_FORMED
                        && DiplomaticMemory.KEY_EARLY_BREAK.equals(event.messageKey())));
    }

    @Test
    void betrayalBlocksAllianceUntilTrustRecovers() {
        SandboxSim sim = scene();
        int a = sim.foundPolity("甲", 0xFFFF0000);
        int b = sim.foundPolity("乙", 0xFF0000FF);
        sim.foundCityForce(a, 64, 64, 20, "甲城");
        sim.foundCityForce(b, 192, 64, 20, "乙城");
        sim.polity(a).renown = SimRules.ALLIANCE_RENOWN_MIN;
        DiplomacyMail offer = sim.diplomacy().send(sim, a, b, MailType.ALLIANCE, "").mail();
        assertTrue(sim.diplomacy().respond(sim, offer.id, b, MailStatus.ACCEPTED, null).ok());
        assertTrue(sim.diplomacy().send(sim, a, b, MailType.BETRAY, "").ok());

        assertEquals(Stance.WAR, sim.stance(a, b));
        DiplomaticMemory.Between memory = sim.diplomacy().memory().between(a, b);
        assertTrue(memory.distrusts(sim.day()));
        sim.setStance(a, b, Stance.PEACE);
        sim.polity(b).renown = SimRules.ALLIANCE_RENOWN_MIN;
        assertTrue(!sim.diplomacy().send(sim, b, a, MailType.ALLIANCE, "").ok());
    }

    @Test
    void alliedAiReliefMovesFoodAndSurvivesSave() {
        SandboxSim sim = scene();
        int donor = sim.foundPolity("援", 0xFFFF0000);
        int recipient = sim.foundPolity("困", 0xFF0000FF);
        int donorCity = sim.foundCityForce(donor, 64, 64, 20, "援城");
        int recipientCity = sim.foundCityForce(recipient, 192, 64, 20, "困城");
        sim.city(donorCity).food = 1000;
        sim.city(recipientCity).food = 0;
        sim.polity(donor).renown = SimRules.ALLIANCE_RENOWN_MIN;
        DiplomacyMail offer = sim.diplomacy().send(sim, donor, recipient, MailType.ALLIANCE, "").mail();
        assertTrue(sim.diplomacy().respond(sim, offer.id, recipient, MailStatus.ACCEPTED, null).ok());
        sim.diplomacy().sendEmergencyRelief(sim, sim.diplomacy().memory());

        assertTrue(sim.city(recipientCity).food > 0);
        assertEquals(sim.city(recipientCity).food, sim.diplomacy().memory().between(donor, recipient).aidSent().food());
        assertTrue(sim.recentEvents(20).stream().anyMatch(event ->
                DiplomaticMemory.KEY_RELIEF.equals(event.messageKey())));

        SandboxSim restored = scene();
        restored.restoreState(com.yumo233.worldbox.sim.SimStateRecord.decode(sim.currentState().encode()));
        assertEquals(sim.diplomacy().memory().between(donor, recipient).aidSent().food(),
                restored.diplomacy().memory().between(donor, recipient).aidSent().food());
    }

    private static SandboxSim scene() {
        SandboxSim sim = new SandboxSim(20261206L, SIZE, SimTerrain.allLand());
        sim.setSettleMinDistance(40);
        return sim;
    }
}
