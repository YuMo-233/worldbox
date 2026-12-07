package com.yumo233.worldbox.client.photo;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.client.ui.TerritoryClaim;
import com.yumo233.worldbox.net.SimSnapshot;

/**
 * 标点坐标 → 城 / 国归属（工单 item 121 §1.3 / G262）。
 *
 * <p>三种落点各来一遍：<b>边界</b>（垂直平分线两侧各归各的国与城）、<b>海面</b>（有主也不认）、
 * <b>无主地</b>（疆域外）——外加地图外与「没有疆域图」两个退化口。</p>
 */
class PinLocatorTest {

    private static final int SIZE = 1024;
    private static final int SEA = 66;
    /** 平地：沙盘地面钉在 100（高于海平面）。 */
    private static final TerritoryClaim.Height FLAT = (x, z) -> 100;

    /** 两座四级城（半径 130）相距 200：垂直平分线在 x=500。 */
    private static SimSnapshot twoCities() {
        return snapshot(city(1, 1, 400, 512, 130), city(2, 2, 600, 512, 130));
    }

    @Test
    void boundaryPointBelongsToTheNearestSide() {
        SimSnapshot snapshot = twoCities();
        TerritoryClaim claim = TerritoryClaim.build(snapshot, FLAT, SIZE, SEA);

        PinTarget left = PinLocator.resolve(snapshot, claim, SEA, FLAT, 495, 512);
        PinTarget right = PinLocator.resolve(snapshot, claim, SEA, FLAT, 505, 512);

        assertEquals(1, left.polityId(), "x=495 在平分线左边，归赤");
        assertEquals(1, left.cityId());
        assertEquals("城1", left.cityName());
        assertEquals(2, right.polityId(), "x=505 在平分线右边，归青");
        assertEquals(2, right.cityId());
        assertEquals("城2", right.cityName());
        assertEquals(claim.ownerAt(495 / TerritoryClaim.CELL, 512 / TerritoryClaim.CELL), left.polityId(),
                "归属必须和疆域图逐格判定一致");
        assertTrue(left.sentence().startsWith("我说的是 (495, 101, 512) 这里，属于「城1」（赤）"), left.sentence());
    }

    @Test
    void seaPointIsSeaEvenInsideClaimedCells() {
        SimSnapshot snapshot = twoCities();
        TerritoryClaim claim = TerritoryClaim.build(snapshot, FLAT, SIZE, SEA);
        TerritoryClaim.Height sea = (x, z) -> SEA - 6;

        PinTarget target = PinLocator.resolve(snapshot, claim, SEA, sea, 400, 512);

        assertTrue(target.sea());
        assertFalse(target.outside());
        assertEquals(0, target.polityId(), "海面不认任何国");
        assertEquals(0, target.cityId());
        assertEquals(SEA + PinLocator.MARK_HEIGHT, target.y(), "标点浮在海平面上方一格");
        assertTrue(target.sentence().endsWith("这里是海面"), target.sentence());
    }

    @Test
    void wildernessPointHasNoOwner() {
        SimSnapshot snapshot = twoCities();
        TerritoryClaim claim = TerritoryClaim.build(snapshot, FLAT, SIZE, SEA);

        PinTarget target = PinLocator.resolve(snapshot, claim, SEA, FLAT, 50, 50);

        assertFalse(target.sea());
        assertFalse(target.outside());
        assertEquals(0, target.polityId());
        assertEquals(0, target.cityId());
        assertTrue(target.sentence().endsWith("这里是无主之地"), target.sentence());
    }

    @Test
    void outsideMapIsReportedSeparately() {
        SimSnapshot snapshot = twoCities();
        TerritoryClaim claim = TerritoryClaim.build(snapshot, FLAT, SIZE, SEA);

        PinTarget target = PinLocator.resolve(snapshot, claim, SEA, (x, z) -> -1, 2000, 2000);

        assertTrue(target.outside());
        assertFalse(target.sea());
        assertEquals(0, target.polityId());
        assertEquals(0, target.y());
        assertTrue(target.sentence().endsWith("这里在地图外"), target.sentence());
    }

    @Test
    void noClaimTreatsEverythingAsUnclaimed() {
        PinTarget target = PinLocator.resolve(twoCities(), null, SEA, FLAT, 400, 512);

        assertEquals(0, target.polityId());
        assertTrue(target.sentence().endsWith("这里是无主之地"), target.sentence());
    }

    @Test
    void contextLineIsTheOneSentenceTheAdvisorGets() {
        SimSnapshot snapshot = twoCities();
        TerritoryClaim claim = TerritoryClaim.build(snapshot, FLAT, SIZE, SEA);

        PinTarget target = PinLocator.resolve(snapshot, claim, SEA, FLAT, 400, 512);

        assertEquals("玩家刚才在世界里标了个点：" + target.sentence() + "。", target.contextLine());
        assertTrue(target.contextLine().startsWith("玩家刚才在世界里标了个点：我说的是 (400, 101, 512) 这里"));
    }

    // ------------------------------------------------------------------ 工具

    private static SimSnapshot snapshot(SimSnapshot.CityInfo... cities) {
        List<SimSnapshot.PolityInfo> polities = List.of(
                new SimSnapshot.PolityInfo(1, "赤", 0xFF3366CC, 1, 1, 7),
                new SimSnapshot.PolityInfo(2, "青", 0xFFCC6633, 2, 1, 7));
        return new SimSnapshot(0L, 0, SIZE, 0L,
                SimSnapshot.SELECT_NONE, 0, true, true, true, true,
                polities, List.of(cities), List.of());
    }

    private static SimSnapshot.CityInfo city(int id, int polityId, int x, int z, int radius) {
        return new SimSnapshot.CityInfo(id, polityId, "城" + id, x, z, 76, 100, 7, 60, 20, 4, 1, radius);
    }
}
