package com.yumo233.worldbox.client.ui;

import com.yumo233.worldbox.sim.ResidentDuty;
import com.yumo233.worldbox.sim.ResidentJob;
import net.minecraft.network.chat.contents.TranslatableContents;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class IndividualSelectionTest {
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
