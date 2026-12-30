package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayDeque;
import java.util.List;
import java.util.Queue;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.net.SimSnapshot;

class SimClientStateQueuedTest {
    @AfterEach
    void reset() {
        SimClientState.reset();
    }

    @Test
    void nextWorldCanRenderBeforeItsFirstTickWithoutShowingTheOldGame() {
        Replay replay = new Replay();
        replay.receive(snapshot(40, 4, true, true));
        replay.drain();
        replay.tick();
        assertTrue(SimClientState.snapshot().godAllowed());
        assertTrue(SimClientState.snapshot().creatures().getFirst().wolf());
        SimClientState.unload(new Object(), replay.level);
        assertTrue(SimClientState.hasSnapshot());

        replay.receive(snapshot(41, 5, true, true));
        replay.switchWorld(); // 旧沙盘 → 主世界
        replay.switchWorld(); // 主世界 → 新沙盘
        replay.drain();

        assertNull(SimClientState.snapshot());
        assertNull(SimClientState.previous());
        assertEquals(0.0, SimClientState.armyX(5));
        assertEquals(SimSnapshot.SELECT_NONE, SimClientState.selectedKind());
        replay.tick();
        assertNull(SimClientState.snapshot());
    }

    @Test
    void theFirstNewSnapshotInTheSameQueueSurvivesBothTransitions() {
        Replay replay = new Replay();
        replay.receive(snapshot(40, 4, true, true));
        replay.switchWorld();
        replay.switchWorld();
        replay.receive(snapshot(1, 7, false, false));
        replay.drain();
        replay.tick();

        SimSnapshot fresh = SimClientState.snapshot();
        assertEquals(1, fresh.day());
        assertEquals(7, fresh.army(5).targetCityId());
        assertFalse(fresh.godAllowed());
        assertFalse(fresh.creatures().getFirst().wolf());
        assertNull(SimClientState.previous());
    }

    private static SimSnapshot snapshot(int day, int targetCity, boolean godAllowed, boolean wolf) {
        return new SimSnapshot(day, 1, 512, 1000, SimSnapshot.SELECT_ARMY, 5,
                true, true, true, true, List.of(), List.of(),
                List.of(new SimSnapshot.ArmyInfo(5, 1, 1, 100, 200, 50, targetCity, true)))
                .withGodAllowed(godAllowed)
                .withCreatures(List.of(new SimSnapshot.CreatureInfo(wolf, 100, 200)));
    }

    private static final class Replay {
        private final Queue<Runnable> mainTasks = new ArrayDeque<>();
        private final Object connection = new Object();
        private Object level = new Object();

        void receive(SimSnapshot packet) {
            SimSnapshot decoded = SimSnapshot.decode(packet.encode());
            mainTasks.add(() -> SimClientState.receive(connection, connection, level, decoded));
        }

        void switchWorld() {
            mainTasks.add(() -> {
                SimClientState.unload(level, level);
                level = new Object();
            });
        }

        void drain() {
            while (!mainTasks.isEmpty()) {
                mainTasks.remove().run();
            }
        }

        void tick() {
            SimClientState.accept(SimClientState.pollFrame(connection, level));
        }
    }
}
