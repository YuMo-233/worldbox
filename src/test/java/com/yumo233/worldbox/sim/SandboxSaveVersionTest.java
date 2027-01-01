package com.yumo233.worldbox.sim;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.yumo233.worldbox.sim.internal.SandboxSim;
import java.nio.ByteBuffer;
import org.junit.jupiter.api.Test;

class SandboxSaveVersionTest {
    private static final long SEED = 12345L;
    private static final int SIZE = 256;

    @Test
    void ordinary_sandbox_writes_the_original_v28_header_and_tail() {
        var sim = new SandboxSim(SEED, SIZE);
        int polity = sim.foundPolity("甲国", 0xFFFF0000);
        int city = sim.foundCityForce(polity, 100, 100, 20, "甲城");
        sim.polity(polity).expansionPaused = true;
        sim.setCityPolicy(city, CityPolicy.MUSTER);
        var saved = sim.currentState();
        saved.advisorOrders = new byte[] {1, 2, 3};

        byte[] bytes = saved.encode();
        var wire = ByteBuffer.wrap(bytes);
        assertEquals(28, saved.dataVersion);
        assertEquals(28, wire.getInt(Integer.BYTES));
        assertEquals(1, wire.getInt(bytes.length - 2 * Integer.BYTES));
        assertEquals(polity, wire.getInt(bytes.length - Integer.BYTES));

        var decoded = SimStateRecord.decode(bytes);
        assertEquals(0, decoded.civicJobs.length);
        assertEquals(TrialLifeState.Snapshot.EMPTY, decoded.trialLife);
        assertArrayEquals(saved.advisorOrders, decoded.advisorOrders);
        var restored = new SandboxSim(SEED, SIZE);
        restored.restoreState(decoded);
        assertFalse(restored.usesPhysicalFood());
        assertEquals(0, restored.playerPolityId());
        assertEquals(CityPolicy.MUSTER, restored.city(city).policy);
        assertTrue(restored.polity(polity).expansionPaused);
        assertEquals(saved.residents, restored.currentState().residents);
        assertEquals(28, restored.currentState().dataVersion);
    }

    @Test
    void started_trial_stays_v30_without_a_player_or_life_progress() {
        var sim = new SandboxSim(SEED, SIZE);
        sim.setTrialFrontier(true);
        var saved = SimStateRecord.decode(sim.currentState().encode());
        assertEquals(30, saved.dataVersion);
        assertEquals(0, saved.playerPolityId);
        assertEquals(0, saved.trialTime);
        assertEquals(TrialLifeState.Snapshot.EMPTY, saved.trialLife);

        var restored = new SandboxSim(SEED, SIZE);
        restored.restoreState(saved);
        assertTrue(restored.usesPhysicalFood());
        assertEquals(30, restored.currentState().dataVersion);
    }

    @Test
    void v29_civic_cursor_survives_without_a_trial_or_any_ledger_entries() {
        var sim = new SandboxSim(SEED, SIZE);
        int polity = sim.foundPolity("甲国", 0xFFFF0000);
        int city = sim.foundCityForce(polity, 100, 100, 20, "甲城");
        var legacy = sim.currentState();
        legacy.dataVersion = 29;
        // v1 账本内部版本、下一工单号、工单数、城市数、在途猎获数。
        legacy.civicJobs = ByteBuffer.allocate(5 * Integer.BYTES)
                .putInt(1).putInt(57).putInt(0).putInt(0).putInt(0).array();

        var restored = new SandboxSim(SEED, SIZE);
        restored.restoreState(SimStateRecord.decode(legacy.encode()));
        assertFalse(restored.usesPhysicalFood());
        assertTrue(restored.civic().jobs().isEmpty());
        var saved = SimStateRecord.decode(restored.currentState().encode());
        assertEquals(30, saved.dataVersion);

        restored.restoreState(saved);
        var origin = restored.city(city);
        var job = restored.civic().post(origin, CivicJob.Kind.WOOD, CivicArea.near(origin), false, false);
        assertEquals(57, job.id);
    }

    @Test
    void saved_housing_keeps_v30_after_trial_mode_is_disabled() {
        var sim = new SandboxSim(SEED, SIZE);
        int polity = sim.foundPolity("甲国", 0xFFFF0000);
        int city = sim.foundCityForce(polity, 100, 100, 20, "甲城");
        sim.setTrialFrontier(true);
        sim.life().setCompletedHomes(city, 0);
        sim.setTrialFrontier(false);

        var saved = SimStateRecord.decode(sim.currentState().encode());
        assertEquals(30, saved.dataVersion);
        assertEquals(-1, saved.trialTime);
        var restored = new SandboxSim(SEED, SIZE);
        restored.restoreState(saved);
        assertFalse(restored.usesPhysicalFood());
        assertTrue(restored.life().hasHousingSurvey(city));
        assertEquals(0, restored.life().completedHomes(city));
    }
}
