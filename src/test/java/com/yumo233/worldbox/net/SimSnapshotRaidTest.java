package com.yumo233.worldbox.net;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.sim.CreatureRaid.RaidStage;
import com.yumo233.worldbox.sim.CreatureSpecies;
import com.yumo233.worldbox.sim.internal.SandboxSim;

class SimSnapshotRaidTest {
    private static final UUID FIRST = new UUID(0, 1);
    private static final UUID SECOND = new UUID(0, 2);

    @Test
    void legacyV16PacketHasNoRaidAndKeepsItsLayout() {
        // v16 最小报文：日 7，棋盘边长 64，十个空表，最后一字节为无终局标记。
        byte[] legacy = HexFormat.of().parseHex("5742533110" + "0700400000000001" + "00000000000000000000" + "00");
        SimSnapshot decoded = SimSnapshot.decode(legacy);
        assertEquals(7, decoded.day());
        assertEquals(64, decoded.size());
        assertNull(decoded.raid());
        assertNull(SimSnapshotStreamCodec.fromBytes(legacy).raid());
        assertArrayEquals(legacy, decoded.encode());
    }

    @Test
    void raidSurvivesPersonalizationCountdownAndBothCodecs() {
        SimSnapshot base = update(new SimSyncService.ServerState(), board());
        var raid = new SimSnapshot.RaidInfo(190, 1, (long) Integer.MAX_VALUE + 5,
                RaidStage.APPROACH, 13, 257, 216.25f, 313.75f);
        SimSnapshot changed = base.withRaid(raid)
                .withGodRecents(List.of("rain"))
                .withView(SimSnapshot.SELECT_CITY, 1, false, false, true, true, true, false, true, true)
                .withGodAllowed(true).withSelectedCityStock(new SimSnapshot.CityStock(2, 1, 0, 0, 0));
        SimSnapshot outgoing = changed.withSamplesAndCountdown(changed.residents(), changed.creatures(), 500)
                .withTrialTime(25);
        assertEquals(raid, outgoing.raid());
        assertNotEquals(outgoing.withRaid(null).signature(), outgoing.signature());
        byte[] bytes = outgoing.encode();
        assertArrayEquals(bytes, SimSnapshotStreamCodec.toBytes(outgoing));
        assertEquals(raid, SimSnapshot.decode(bytes).raid());
        assertEquals(raid, SimSnapshotStreamCodec.fromBytes(bytes).raid());
        assertThrows(IllegalArgumentException.class, () -> SimSnapshot.decode(Arrays.copyOf(bytes, bytes.length - 1)));
    }

    @Test
    void warningUsesTheTargetCityBeforeBanditsSpawn() {
        SandboxSim sim = board();
        var warning = sim.creatures().warnRaid(sim, 1, 6);
        var state = new SimSyncService.ServerState();
        SimSnapshot snapshot = update(state, sim);
        assertEquals(new SimSnapshot.RaidInfo(warning.id, 1, warning.startDay, RaidStage.MUSTERING,
                6, 0, 150.0f, 150.0f), snapshot.raid());
        assertSame(snapshot, update(state, sim));
    }

    @Test
    void pausedSyncTracksTheNearestLivingBanditAndClearsRaidForAllPlayers() {
        SandboxSim sim = board();
        var raid = sim.startCreatureRaid(1, 2);
        var first = sim.creatures().all().getFirst();
        var second = sim.creatures().all().getLast();
        var other = sim.addCreature(CreatureSpecies.BANDIT, 150, 150);
        other.targetCityId = 2;
        assertTrue(sim.nearby().trackCreature(first, 11, 130.0, 150.0, 0));
        assertTrue(sim.nearby().trackCreature(second, 12, 160.25, 150.0, 0));

        var state = new SimSyncService.ServerState();
        SimSnapshot initial = update(state, sim);
        assertEquals(new SimSnapshot.RaidInfo(raid.id, 1, raid.startDay, RaidStage.APPROACH,
                2, second.id, 160.25f, 150.0f), initial.raid());
        assertEquals(initial.raid(), sendAndMark(state, FIRST).raid());
        assertNull(state.forSend(FIRST, false, false, Long.MAX_VALUE));
        assertSame(initial, update(state, sim));
        assertEquals(initial.raid(), sendAndMark(state, SECOND).raid());
        state.forgetPlayer(FIRST);
        assertEquals(initial.raid(), sendAndMark(state, FIRST).raid());

        assertTrue(sim.nearby().trackCreature(first, 11, 149.5, 150.0, 0));
        SimSnapshot moved = update(state, sim);
        assertFalse(state.cache.assembled);
        assertEquals(initial.day(), moved.day());
        assertEquals(first.id, moved.raid().leadId());
        assertEquals(149.5f, moved.raid().x());
        assertEquals(moved.raid(), sendAndMark(state, FIRST).raid());
        assertEquals(moved.raid(), sendAndMark(state, SECOND).raid());

        first.health = 0.0f;
        assertEquals(second.id, update(state, sim).raid().leadId());
        assertTrue(sim.removeCreature(first.id, "测试"));
        assertTrue(sim.removeCreature(second.id, "测试"));
        SimSnapshot empty = update(state, sim);
        assertEquals(0, empty.raid().leadId());
        assertEquals(150.0f, empty.raid().x());
        assertEquals(150.0f, empty.raid().z());
        assertEquals(empty.raid(), sendAndMark(state, FIRST).raid());
        assertEquals(empty.raid(), sendAndMark(state, SECOND).raid());

        sim.creatures().tick(sim, 0);
        assertTrue(raid.over());
        assertNull(update(state, sim).raid());
        assertNull(sendAndMark(state, FIRST).raid());
        assertNull(sendAndMark(state, SECOND).raid());
    }

    private static SandboxSim board() {
        SandboxSim sim = new SandboxSim(8888, 1024);
        int north = sim.foundPolity("北国", 0xff3366cc);
        int south = sim.foundPolity("南国", 0xffcc6633);
        sim.foundCity(north, 150, 150, 20, "北城");
        sim.foundCity(south, 350, 150, 20, "南城");
        sim.creatures().configure(512, 8, 0, false, 1, 1);
        sim.setSpeed(0);
        return sim;
    }

    private static SimSnapshot update(SimSyncService.ServerState state, SandboxSim sim) {
        return state.update(sim, List.of(), SimSnapshot.PHASE_RUNNING, List.of());
    }

    private static SimSnapshot sendAndMark(SimSyncService.ServerState state, UUID id) {
        SimSnapshot outgoing = state.forSend(id, false, false, Long.MAX_VALUE);
        state.markSent(id);
        return SimSnapshotStreamCodec.fromBytes(SimSnapshotStreamCodec.toBytes(outgoing));
    }
}
