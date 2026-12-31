package com.yumo233.worldbox.sim.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.yumo233.worldbox.sim.Army;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class FrontierWarningsTest {
    @Test
    void warnsAtTheDefaultOuterBoundaryOnlyInTrial() {
        SandboxSim sim = new SandboxSim(1L, 1024);
        int source = sim.foundPolity("远行国", 0xFF884400);
        int observer = sim.foundPolity("守望国", 0xFF448800);
        int home = sim.foundCityForce(source, 119, 120, 20, "母城");
        sim.foundCityForce(observer, 260, 120, 20, "边城");
        Army army = new Army(1, source, home, 119, 120, 10, 0);
        ColonyExpedition expedition = expedition(army);

        army.x = 120;
        FrontierWarnings.check(sim, army, expedition);
        assertTrue(sim.drainFrontierNotices().isEmpty());
        assertTrue(expedition.warnedPolities.isEmpty());

        sim.setTrialFrontier(true);
        army.x = 119;
        FrontierWarnings.check(sim, army, expedition);
        assertTrue(sim.drainFrontierNotices().isEmpty());

        army.x = 120;
        army.z = 121;
        FrontierWarnings.check(sim, army, expedition);
        assertTrue(sim.drainFrontierNotices().isEmpty());

        army.z = 120;
        FrontierWarnings.check(sim, army, expedition);
        assertEquals(List.of(new SandboxSim.FrontierNotice(observer,
                        "边境预警：「远行国」的开拓队出现在西侧边境附近。")),
                sim.drainFrontierNotices());
    }

    @Test
    void warningBandFollowsTheLargerOfTerritoryAndConfiguredSpacing() {
        SandboxSim sim = new SandboxSim(1L, 1024);
        sim.setTrialFrontier(true);
        int source = sim.foundPolity("远行国", 0xFF884400);
        int observer = sim.foundPolity("守望国", 0xFF448800);
        int home = sim.foundCityForce(source, 700, 200, 20, "母城");
        int frontier = sim.foundCityForce(observer, 400, 200, 20, "边城");
        sim.city(frontier).tier = 4; // 130 格疆域，超过默认 100 格城距。
        Army army = new Army(1, source, home, 571, 200, 10, 0);
        ColonyExpedition expedition = expedition(army);

        FrontierWarnings.check(sim, army, expedition);
        assertTrue(sim.drainFrontierNotices().isEmpty());
        army.x = 570;
        FrontierWarnings.check(sim, army, expedition);
        assertEquals(observer, sim.drainFrontierNotices().getFirst().polityId());

        sim.setSettleMinDistance(180);
        ColonyExpedition nextExpedition = expedition(army);
        army.x = 579;
        FrontierWarnings.check(sim, army, nextExpedition);
        assertTrue(sim.drainFrontierNotices().isEmpty());
        army.x = 580;
        FrontierWarnings.check(sim, army, nextExpedition);
        assertEquals(observer, sim.drainFrontierNotices().getFirst().polityId());
    }

    @Test
    void warnsEachNearbyForeignRealmOncePerExpedition() {
        SandboxSim sim = new SandboxSim(1L, 1024);
        sim.setTrialFrontier(true);
        int source = sim.foundPolity("远行国", 0xFF884400);
        int east = sim.foundPolity("东方国", 0xFF448800);
        int south = sim.foundPolity("南方国", 0xFF004488);
        int destinationRealm = sim.foundPolity("远方国", 0xFF880044);
        int home = sim.foundCityForce(source, 120, 104, 20, "母城");
        sim.foundCityForce(source, 120, 230, 20, "本国近城");
        sim.foundCityForce(east, 250, 100, 20, "东一城");
        sim.foundCityForce(east, 250, 108, 20, "东二城");
        sim.foundCityForce(south, 120, 240, 20, "南城");
        sim.foundCityForce(destinationRealm, 780, 780, 20, "远城");
        Army army = new Army(1, source, home, 120, 104, 10, 0);
        ColonyExpedition expedition = expedition(army);

        FrontierWarnings.check(sim, army, expedition);
        assertEquals(List.of(
                new SandboxSim.FrontierNotice(east, "边境预警：「远行国」的开拓队出现在西侧边境附近。"),
                new SandboxSim.FrontierNotice(south, "边境预警：「远行国」的开拓队出现在北侧边境附近。")),
                sim.drainFrontierNotices());
        assertEquals(Set.of(east, south), expedition.warnedPolities);

        army.x = 650;
        FrontierWarnings.check(sim, army, expedition);
        army.x = 120;
        FrontierWarnings.check(sim, army, expedition);
        assertTrue(sim.drainFrontierNotices().isEmpty());

        FrontierWarnings.check(sim, army, expedition(army));
        assertEquals(2, sim.drainFrontierNotices().size());
    }

    private static ColonyExpedition expedition(Army army) {
        return new ColonyExpedition(army.x, army.z, 250, 680, 720, 20, 40, false, 250, null);
    }
}
