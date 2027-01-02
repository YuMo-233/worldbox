package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.*;

import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.sim.CreatureRaid.RaidStage;
import com.yumo233.worldbox.sim.CreatureSpecies;
import com.yumo233.worldbox.sim.CreatureState;
import com.yumo233.worldbox.sim.SimEventKind;
import com.yumo233.worldbox.sim.SimRules;
import org.junit.jupiter.api.Test;

import java.util.List;

class RaidWatchTest {
    private SimSnapshot.RaidInfo raid(RaidStage stage, int lead) {
        return new SimSnapshot.RaidInfo(1, 9, 30, stage, 3, lead, 41.5F, 79.5F);
    }

    @Test void warningShowsCityUntilThereIsARealMemberToFollow() {
        var warning = raid(RaidStage.MUSTERING, 0);
        assertEquals(SimRules.CREATURE_RAID_WARN_DAYS, RaidWatch.warningDays(warning, 30));
        assertEquals(0, RaidWatch.warningDays(warning, 80));
        assertFalse(RaidWatch.marching(warning));
        assertFalse(RaidWatch.marching(raid(RaidStage.APPROACH, 0)));
        assertTrue(RaidWatch.marching(raid(RaidStage.APPROACH, 17)));
        assertTrue(RaidWatch.marching(raid(RaidStage.ENGAGED, 17)));
        assertTrue(RaidWatch.marching(raid(RaidStage.RETREATING, 17)));
        assertFalse(RaidWatch.marching(raid(RaidStage.OVER, 17)));
        assertFalse(RaidWatch.marching(null));
    }

    @Test void overtakingDoesNotSwitchTheCameraToAnotherBandit() {
        var start = raid(RaidStage.APPROACH, 17);
        var watch = new RaidWatch.Watch(start);
        assertEquals(new RaidWatch.Point(start.x(), start.z()), watch.position(start, List.of()));
        var overtaken = raid(RaidStage.ENGAGED, 23);
        var original = new SimSnapshot.CreatureInfo(17, CreatureSpecies.BANDIT, CreatureState.HUNT, 8, 39, 72);
        var other = new SimSnapshot.CreatureInfo(23, CreatureSpecies.BANDIT, CreatureState.HUNT, 10, 41, 79);
        assertEquals(new RaidWatch.Point(original.x(), original.z()),
                watch.position(overtaken, List.of(other, original)));
        assertNull(watch.position(overtaken, List.of(other)));
        assertNull(watch.position(raid(RaidStage.OVER, 17), List.of(original)));
        assertNull(watch.position(new SimSnapshot.RaidInfo(2, 9, 60, RaidStage.APPROACH, 2, 17, 41, 79),
                List.of(original)));
    }

    @Test void unavailableMemberNeverRedirectsToTheNewLeader() {
        var watch = new RaidWatch.Watch(raid(RaidStage.APPROACH, 17));
        var retreat = raid(RaidStage.RETREATING, 23);
        for (var invalid : List.of(
                new SimSnapshot.CreatureInfo(17, CreatureSpecies.WOLF, CreatureState.FLEE, 10, 38, 72),
                new SimSnapshot.CreatureInfo(17, CreatureSpecies.BANDIT, CreatureState.FLEE, 0, 38, 72),
                new SimSnapshot.CreatureInfo(17, CreatureSpecies.BANDIT, CreatureState.FLEE, 10, Float.NaN, 72))) {
            assertNull(watch.position(retreat, List.of(invalid)));
        }
    }

    @Test void oldWarningAndOtherCitiesNeverRedirectToCurrentTroops() {
        var raid = raid(RaidStage.APPROACH, 17);
        var now = event(30, SimEventKind.RAID_WARNED);
        assertTrue(RaidWatch.matches(raid, 9, now));
        assertFalse(RaidWatch.matches(raid, 2, now));
        assertFalse(RaidWatch.matches(raid, 9, event(10, SimEventKind.RAID_STARTED)));
        assertFalse(RaidWatch.matches(raid, 9, event(40, SimEventKind.RAID_ENDED)));
    }

    private SimSnapshot.EventInfo event(long day, SimEventKind kind) {
        return new SimSnapshot.EventInfo(1, day, kind.ordinal(), 1, 0, 42, 80, "", null);
    }
}
