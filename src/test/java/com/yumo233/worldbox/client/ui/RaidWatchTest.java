package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.*;

import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.sim.CreatureRaid.RaidStage;
import com.yumo233.worldbox.sim.SimEventKind;
import com.yumo233.worldbox.sim.SimRules;
import org.junit.jupiter.api.Test;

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
