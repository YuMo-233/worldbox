package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.net.SimSnapshot;

/**
 * {@link SimClientState} 的纯 Java 测试：时间换算、插值系数、军队坐标插值、本地选中覆盖。
 */
class SimClientStateTest {

    @BeforeEach
    void clean() {
        SimClientState.reset();
    }

    private static SimSnapshot snapshot(long day, int speed, int selectedKind, int selectedId, List<SimSnapshot.ArmyInfo> armies) {
        return new SimSnapshot(day, speed, 512, 1000L,
                selectedKind, selectedId, true, true, true, true,
                List.of(), List.of(), armies);
    }

    @Test
    void periodFollowsSpeed() {
        SimClientState.accept(snapshot(1L, 1, 0, 0, List.of()));
        assertEquals(2000L, SimClientState.periodMillis());
        SimClientState.accept(snapshot(1L, 2, 0, 0, List.of()));
        assertEquals(1000L, SimClientState.periodMillis());
        SimClientState.accept(snapshot(1L, 4, 0, 0, List.of()));
        assertEquals(500L, SimClientState.periodMillis());
        SimClientState.accept(snapshot(1L, 0, 0, 0, List.of()));
        assertEquals(0L, SimClientState.periodMillis());
        assertEquals(1.0, SimClientState.interpFraction(), 1.0E-9, "暂停时插值系数固定 1.0");
    }

    @Test
    void interpFractionGrowsFromZeroToOne() {
        SimClientState.accept(snapshot(1L, 1, 0, 0, List.of()));
        double t = SimClientState.interpFraction();
        assertTrue(t >= 0.0 && t <= 1.0, "插值系数必须在 0..1：" + t);
        assertTrue(t < 0.5, "刚收到快照时插值系数应该接近 0：" + t);
    }

    @Test
    void armyPositionInterpolatesBetweenSnapshots() {
        SimClientState.accept(snapshot(1L, 1, 0, 0,
                List.of(new SimSnapshot.ArmyInfo(5, 1, 1, 100, 200, 50, 2, true))));
        SimClientState.accept(snapshot(2L, 1, 0, 0,
                List.of(new SimSnapshot.ArmyInfo(5, 1, 1, 108, 216, 50, 2, true))));
        double x = SimClientState.armyX(5);
        double z = SimClientState.armyZ(5);
        assertTrue(x >= 100.0 && x <= 108.0, "插值 x 必须落在两帧之间：" + x);
        assertTrue(z >= 200.0 && z <= 216.0, "插值 z 必须落在两帧之间：" + z);
        assertEquals(0.0, SimClientState.armyX(999), 1.0E-9, "不存在的军队返回 0");
    }

    @Test
    void missingPreviousSnapshotUsesCurrentPosition() {
        SimClientState.accept(snapshot(1L, 1, 0, 0,
                List.of(new SimSnapshot.ArmyInfo(5, 1, 1, 100, 200, 50, 2, true))));
        assertEquals(100.0, SimClientState.armyX(5), 1.0E-9);
        assertEquals(200.0, SimClientState.armyZ(5), 1.0E-9);
    }

    @Test
    void localSelectionOverridesUntilServerConfirms() {
        SimClientState.accept(snapshot(1L, 1, SimSnapshot.SELECT_NONE, 0, List.of()));
        SimClientState.setLocalSelection(SimSnapshot.SELECT_CITY, 3);
        assertEquals(SimSnapshot.SELECT_CITY, SimClientState.selectedKind());
        assertEquals(3, SimClientState.selectedId());

        // 服务端还没确认：换一份别的选中，本地覆盖要保持
        SimClientState.accept(snapshot(2L, 1, SimSnapshot.SELECT_NONE, 0, List.of()));
        assertEquals(SimSnapshot.SELECT_CITY, SimClientState.selectedKind());

        // 服务端确认了 city:3：覆盖清掉，跟随服务端
        SimClientState.accept(snapshot(3L, 1, SimSnapshot.SELECT_CITY, 3, List.of()));
        assertEquals(SimSnapshot.SELECT_CITY, SimClientState.selectedKind());
        assertEquals(3, SimClientState.selectedId());
        assertFalse(SimClientState.hasSnapshot() && SimClientState.snapshot().day() != 3L);
    }
}