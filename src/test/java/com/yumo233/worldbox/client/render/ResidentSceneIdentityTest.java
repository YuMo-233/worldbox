package com.yumo233.worldbox.client.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Set;

import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.net.SimSnapshotInbox;
import org.junit.jupiter.api.Test;

class ResidentSceneIdentityTest {
    @Test
    void nativeSubmissionCoversOldCityWhileTheNewSnapshotWaitsForTheClientTick() {
        var old = snapshot(4, List.of(city(1, 200), city(2, 232)), 1);
        var next = snapshot(5, old.cities(), 2);
        var identities = new ResidentSpritePositions.SceneIdentities();
        var connection = new Object();
        var level = new Object();
        identities.acceptSnapshot(false, Set.of());

        // 同一个主线程帧可先处理新实体和快照包，再在无客户端 tick 的情况下绘制。
        try {
            SimSnapshotInbox.offer(connection, connection, level, next);
            assertEquals(1, old.residents().getFirst().cityId());
            assertEquals(Set.of(7), identities.represented(Map.of(102, 7)));
            assertTrue(identities.represented(Map.of()).isEmpty());
            assertSame(next, SimSnapshotInbox.poll(connection, level));
            assertEquals(2, next.residents().getFirst().cityId());
        } finally {
            SimSnapshotInbox.clear();
        }
    }

    @Test
    void resetRetiresOnlyOldTrackedModelsAndAllowsTheReusedResidentId() {
        var old = snapshot(0, List.of(city(1, 200)), 1);
        var next = snapshot(0, List.of(city(1, 232)), 1);
        var identities = new ResidentSpritePositions.SceneIdentities();
        identities.acceptSnapshot(false, Set.of(101, 103));

        assertTrue(ResidentSpritePositions.replacesResidents(old, next));
        identities.acceptSnapshot(true, Set.of(101));
        assertFalse(identities.eligible(101));
        assertTrue(identities.represented(Map.of(101, 7)).isEmpty());

        // 回收消息先到，新模型随后可以在下一份模拟快照之前接管。
        assertEquals(Set.of(7), identities.represented(Map.of(102, 7)));
        identities.acceptSnapshot(false, Set.of(102));
        assertEquals(Set.of(7), identities.represented(Map.of(102, 7)));
        identities.clear();
        assertTrue(identities.eligible(101));
    }

    @Test
    void replacementModelCanArriveBeforeClientPublishesTheNewBoard() {
        var identities = new ResidentSpritePositions.SceneIdentities();
        identities.acceptSnapshot(false, Set.of(101));
        identities.acceptSnapshot(true, Set.of(102));
        assertEquals(Set.of(7), identities.represented(Map.of(102, 7)));
    }

    @Test
    void ordinaryCitySwitchAndMissingResidentSampleDoNotRetireModels() {
        List<SimSnapshot.CityInfo> cities = List.of(city(1, 200), city(2, 232));
        var before = snapshot(4, cities, 1);
        assertFalse(ResidentSpritePositions.replacesResidents(before, snapshot(5, cities, 2)));
        assertFalse(ResidentSpritePositions.replacesResidents(before, snapshot(4, cities, 0)));
        assertTrue(ResidentSpritePositions.replacesResidents(before, snapshot(0, List.of(), 0)));
        assertTrue(ResidentSpritePositions.replacesResidents(before, snapshot(0, cities, 1)));
    }

    private static SimSnapshot snapshot(long day, List<SimSnapshot.CityInfo> cities, int residentCity) {
        var residents = residentCity == 0 ? List.<SimSnapshot.ResidentInfo>of()
                : List.of(new SimSnapshot.ResidentInfo(7, residentCity, (byte) 0, 201.5f, 0.5f));
        return new SimSnapshot(day, 0, 256, 0, 0, 0, true, true, true, false, true,
                true, true, true, 1, List.of(), cities, List.of(), List.of(),
                SimSnapshot.PHASE_RUNNING, List.of(), List.of(), residents, false);
    }

    private static SimSnapshot.CityInfo city(int id, int x) {
        return new SimSnapshot.CityInfo(id, 1, "城", x, 16, 40, 100, 0, 80, 1, 1, 0, 16);
    }
}
