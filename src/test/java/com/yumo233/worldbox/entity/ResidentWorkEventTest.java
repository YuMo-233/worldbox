package com.yumo233.worldbox.entity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.yumo233.worldbox.entity.AbstractResident.WorkEvent;
import com.yumo233.worldbox.sim.ResidentActivity;
import org.junit.jupiter.api.Test;

class ResidentWorkEventTest {
    @Test void gatheringSharesTheSiteButNotThePlacementGesture() {
        assertEquals(ResidentActivity.WOODCUTTING, WorkEvent.decode(WorkEvent.encode(null, true, -1)));
        assertEquals(ResidentActivity.MINING, WorkEvent.decode(WorkEvent.encode(null, true, -2)));
        assertEquals(ResidentActivity.BUILDING, WorkEvent.decode(WorkEvent.encode(null, true, 1)));
        assertEquals(ResidentActivity.BUILDING, WorkEvent.decode(WorkEvent.encode(null, true, 0)));
        assertEquals(ResidentActivity.UNKNOWN, WorkEvent.decode(WorkEvent.encode(null, false, 0)));
    }

    @Test void civicOrdersKeepTheirOwnGesturesAndOtherEventsPassThrough() {
        for (var activity : new ResidentActivity[]{ResidentActivity.FARMING, ResidentActivity.MINING,
                ResidentActivity.WOODCUTTING}) {
            assertEquals(activity, WorkEvent.decode(WorkEvent.encode(activity, false, 0)));
        }
        assertNull(WorkEvent.decode((byte) 2)); // 原版受伤事件
    }
}
