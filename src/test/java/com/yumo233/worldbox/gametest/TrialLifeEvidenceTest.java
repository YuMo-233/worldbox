package com.yumo233.worldbox.gametest;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import com.yumo233.worldbox.sim.SimStateRecord.ResidentRecord;
import com.yumo233.worldbox.gametest.TrialLifeEvidence.Home;

class TrialLifeEvidenceTest {
    @Test
    void firstObservationMayBeInTransitOnlyWithTraceableParents() {
        var child = new ResidentRecord(82, 1, "新生儿", 0, 17, 15, 16, -1);
        var parent = new ResidentRecord(15, 1, "家长", 0, 0);
        var local = new Home(1, 0, 0, 0);
        var homes = Map.of(15, local, 16, local);
        var family = List.of(parent, child);
        assertTrue(TrialLifeEvidence.accompaniedNewborn(child, 17, 1, homes, family));
        assertFalse(TrialLifeEvidence.accompaniedNewborn(child, 18, 1, homes, family));
        assertFalse(TrialLifeEvidence.accompaniedNewborn(child, 17, 1, homes, List.of(child)));
        assertFalse(TrialLifeEvidence.accompaniedNewborn(child, 17, 1, Map.of(15, local), family));
        assertFalse(TrialLifeEvidence.accompaniedNewborn(child, 17, 1,
                Map.of(15, local, 16, new Home(2, 0, 0, 0)), family));
    }
}
