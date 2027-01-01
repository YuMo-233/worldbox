package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.client.setup.ScreenRay;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.net.SimSnapshotInbox;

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
    void pinnedLocationSurvivesSelectionAckButNeverMovesToAnotherTarget() {
        SimClientState.accept(snapshot(1, 1, 0, 0, List.of()));
        var point = new ScreenRay.Hit(5, 8, 5.75, 66, 8.1);
        SimClientState.setLocalSelection(0, 0);
        SimClientState.pinGround(0, point);
        SimClientState.accept(snapshot(2, 1, 0, 0, List.of()));
        assertSame(point, SimClientState.groundHit());
        SimClientState.setLocalSelection(SimSnapshot.SELECT_CITY, 12);
        assertNull(SimClientState.groundHit());
        SimClientState.pinGround(12, point);
        SimClientState.accept(snapshot(3, 1, SimSnapshot.SELECT_CITY, 12, List.of()));
        assertSame(point, SimClientState.groundHit());
        SimClientState.accept(snapshot(4, 1, SimSnapshot.SELECT_CITY, 11, List.of()));
        assertNull(SimClientState.groundHit());
        SimClientState.setLocalSelection(0, 0);
        SimClientState.pinGround(0, point);
        SimClientState.reset();
        assertNull(SimClientState.groundHit());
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

    @Test
    void repeatedSameDaySnapshotsKeepEachArmyMovingAndAcceptCommandData() {
        SimClientState.accept(armySnapshot(1, 1, 100, 200, 2), 1_000_000_000L);
        SimClientState.accept(armySnapshot(2, 1, 104, 202, 2), 3_000_000_000L);
        assertArmyAt(3_500_000_000L, 101, 200.5);
        SimClientState.accept(armySnapshot(2, 1, 104, 202, 7), 3_500_000_000L);
        assertEquals(7, SimClientState.snapshot().army(5).targetCityId());
        assertArmyAt(3_500_000_000L, 101, 200.5);
        SimClientState.accept(armySnapshot(2, 1, 104, 202, 7), 4_000_000_000L);
        assertArmyAt(4_000_000_000L, 102, 201);
        assertArmyAt(5_000_000_000L, 104, 202);
    }

    @Test
    void burstUsesLatestFullStateAndKeepsSameDayInterpolation() {
        Object connection = new Object();
        Object level = new Object();
        SimClientState.accept(armySnapshot(1, 1, 100, 200, 2), 1_000_000_000L);
        SimClientState.accept(armySnapshot(2, 1, 104, 202, 2), 3_000_000_000L);
        SimClientState.setLocalSelection(SimSnapshot.SELECT_ARMY, 5);
        for (int target = 3; target <= 7; target++) {
            SimSnapshotInbox.offer(connection, connection, level, armySnapshot(2, 1, 104, 202, target));
        }
        SimClientState.accept(SimSnapshotInbox.poll(connection, level), 3_500_000_000L);
        assertNull(SimSnapshotInbox.poll(connection, level));
        assertEquals(7, SimClientState.snapshot().army(5).targetCityId());
        assertArmyAt(4_000_000_000L, 102, 201);
        SimClientState.accept(snapshot(2, 1, SimSnapshot.SELECT_NONE, 0, List.of()), 4_000_000_000L);
        assertEquals(SimSnapshot.SELECT_NONE, SimClientState.selectedKind());
    }

    @Test
    void lateConnectionCannotOverwriteNewWorldAndOldWorldIsDiscarded() {
        Object oldConnection = new Object();
        Object connection = new Object();
        Object oldLevel = new Object();
        Object level = new Object();
        SimSnapshot old = armySnapshot(10, 1, 100, 200, 2);
        SimSnapshot current = armySnapshot(1, 1, 104, 202, 3);
        SimSnapshotInbox.offer(connection, connection, oldLevel, old);
        assertNull(SimSnapshotInbox.poll(connection, level));
        SimSnapshotInbox.offer(connection, connection, level, current);
        SimSnapshotInbox.offer(oldConnection, connection, level, old);
        assertSame(current, SimSnapshotInbox.poll(connection, level));
        SimSnapshotInbox.offer(connection, connection, level, current);
        SimClientState.reset();
        assertNull(SimSnapshotInbox.poll(connection, level));
    }

    @Test
    void sameDayRelocationAndNewGameClearTheOldTrack() {
        SimClientState.accept(armySnapshot(1, 1, 100, 200, 2), 1_000_000_000L);
        SimClientState.accept(armySnapshot(2, 1, 104, 202, 2), 3_000_000_000L);
        SimClientState.accept(armySnapshot(2, 1, 150, 210, 0), 3_500_000_000L);
        assertArmyAt(3_500_000_000L, 150, 210);
        SimClientState.accept(armySnapshot(1, 1, 20, 40, 0), 4_000_000_000L);
        assertArmyAt(4_000_000_000L, 20, 40);
        SimClientState.reset();
        SimClientState.accept(armySnapshot(1, 1, 22, 42, 0), 5_000_000_000L);
        assertArmyAt(5_000_000_000L, 22, 42);
    }

    @Test
    void pauseAndSpeedChangeResumeFromTheSamePosition() {
        SimClientState.accept(armySnapshot(1, 1, 100, 200, 2), 1_000_000_000L);
        SimClientState.accept(armySnapshot(2, 1, 104, 204, 2), 3_000_000_000L);
        SimClientState.accept(armySnapshot(2, 0, 104, 204, 2), 3_500_000_000L);
        assertArmyAt(8_000_000_000L, 101, 201);
        SimClientState.accept(armySnapshot(2, 4, 104, 204, 2), 8_000_000_000L);
        assertArmyAt(8_000_000_000L, 101, 201);
        assertArmyAt(8_250_000_000L, 103, 203);
        assertArmyAt(8_375_000_000L, 104, 204);
    }

    @Test
    void earlyNextDayKeepsPreviousWaypointBeforeTheTurn() {
        SimClientState.accept(armySnapshot(1, 1, 100, 200, 2), 1_000_000_000L);
        SimClientState.accept(armySnapshot(2, 1, 104, 200, 2), 3_000_000_000L);
        SimClientState.accept(armySnapshot(3, 1, 104, 204, 7), 4_000_000_000L);
        assertArmyAt(4_000_000_000L, 102, 200);
        assertArmyAt(5_000_000_000L, 104, 201);
        assertArmyAt(6_000_000_000L, 104, 204);
    }

    @Test
    void missingDayOrDisbandedArmyDoesNotReuseAnOldRoute() {
        SimClientState.accept(armySnapshot(1, 1, 100, 200, 2), 1_000_000_000L);
        SimClientState.accept(armySnapshot(2, 1, 104, 204, 2), 3_000_000_000L);
        SimClientState.accept(armySnapshot(4, 1, 104, 204, 2), 3_500_000_000L);
        assertArmyAt(3_500_000_000L, 104, 204);
        SimClientState.accept(snapshot(4, 1, 0, 0, List.of()), 6_000_000_000L);
        assertArmyAt(6_000_000_000L, 0, 0);
        SimClientState.accept(armySnapshot(5, 1, 50, 80, 2), 7_000_000_000L);
        assertArmyAt(7_000_000_000L, 50, 80);
    }

    @Test
    void distantNextDayPositionRebasesWithoutDrawingATrail() {
        SimClientState.accept(armySnapshot(1, 1, 100, 200, 2), 1_000_000_000L);
        SimClientState.accept(armySnapshot(2, 1, 125, 225, 2), 3_000_000_000L);
        assertArmyAt(3_000_000_000L, 125, 225);
    }

    private static SimSnapshot armySnapshot(long day, int speed, int x, int z, int target) {
        return snapshot(day, speed, SimSnapshot.SELECT_ARMY, 5,
                List.of(new SimSnapshot.ArmyInfo(5, 1, 1, x, z, 50, target, target != 0)));
    }

    private static void assertArmyAt(long nanos, double x, double z) {
        var position = SimClientState.armyPosition(5, nanos);
        assertEquals(x, position.x(), 1e-8);
        assertEquals(z, position.z(), 1e-8);
    }

}
