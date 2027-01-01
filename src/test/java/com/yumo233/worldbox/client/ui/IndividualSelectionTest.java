package com.yumo233.worldbox.client.ui;

import java.util.List;

import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.sim.ResidentActivity;
import com.yumo233.worldbox.sim.ResidentDuty;
import com.yumo233.worldbox.sim.ResidentJob;
import net.minecraft.network.chat.contents.TranslatableContents;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class IndividualSelectionTest {
    @Test void distantResidentShowsActionWithoutLiveVitals() {
        var snapshot = new SimSnapshot(0, 0, 1024, Long.MAX_VALUE, SimSnapshot.SELECT_NONE, 0,
                true, true, true, true, List.of(), List.of(), List.of());
        var resident = new SimSnapshot.ResidentInfo(1, 1, (byte) 0, 1, 2,
                ResidentJob.FARMER, null, ResidentActivity.GOING_HOME);
        var details = IndividualSelection.residentDetails(resident, snapshot);

        assertEquals("worldbox.resident.activity.going_home",
                assertInstanceOf(TranslatableContents.class, details.behavior().getContents()).getKey());
        assertTrue(details.available());
        var card = InspectionCard.individual(details, snapshot);
        assertTrue(card.rows().stream().anyMatch(row -> row.value().equals(details.behavior().getString())));
        assertFalse(card.rows().stream().anyMatch(row -> row.value().equals(HudText.tr("worldbox.inspect.lost"))));
        assertNull(details.health());
        assertNull(details.maxHealth());
    }

    @Test void selectingEveryResidentResolvesOccupationIncludingRoyalDuties() {
        for (var duty : ResidentDuty.values()) {
            for (var job : ResidentJob.values()) {
                var result = IndividualSelection.occupation(duty, job);
                String name = duty == ResidentDuty.KING || duty == ResidentDuty.LEADER ? duty.name() : job.name();
                assertEquals("worldbox.resident.job." + name.toLowerCase(java.util.Locale.ROOT),
                        assertInstanceOf(TranslatableContents.class, result.getContents()).getKey());
            }
        }
    }
}
