package com.yumo233.worldbox.advisor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.net.SimSnapshot.CityInfo;
import com.yumo233.worldbox.net.SimSnapshot.PolityInfo;

/**
 * {@link WhoAt} 纯函数单测（Item 373 · Phase 1 · 活 B）。
 */
class WhoAtTest {

    @Test
    void insideTerritoryReportsCityAndPolity() {
        WhoAt.Result r = WhoAt.whoAt(sample(), 105, 100);

        assertEquals(WhoAt.Kind.CITY, r.kind());
        assertEquals(10, r.cityId());
        assertEquals("赤岸城", r.cityName());
        assertEquals(2, r.polityId());
        assertEquals("北国", r.polityName());
        assertTrue(r.isCity());
        String text = r.text();
        assertTrue(text.contains("赤岸城"), text);
        assertTrue(text.contains("北国"), text);
        assertTrue(text.contains("#10"), text);
    }

    @Test
    void edgeOfTerritoryCountsInside() {
        WhoAt.Result r = WhoAt.whoAt(sample(), 120, 100);

        assertEquals(WhoAt.Kind.CITY, r.kind());
        assertEquals(10, r.cityId());
    }

    @Test
    void outsideAllTerritoriesIsUnclaimed() {
        WhoAt.Result r = WhoAt.whoAt(sample(), 121, 100);

        assertEquals(WhoAt.Kind.UNCLAIMED, r.kind());
        assertFalse(r.isCity());
        assertEquals("无主格", r.text());
    }

    @Test
    void nearestContainingCityWins() {
        List<PolityInfo> polities = List.of(new PolityInfo(1, "南国", 0xFF0000FF, 1, 2, 20));
        List<CityInfo> cities = List.of(
                city(1, 1, "远一点的城", 0, 0, 30),
                city(2, 1, "近一点的城", 5, 0, 30));
        SimSnapshot snapshot = snapshot(polities, cities);

        WhoAt.Result r = WhoAt.whoAt(snapshot, 4, 0);

        assertEquals(WhoAt.Kind.CITY, r.kind());
        assertEquals(2, r.cityId());
        assertEquals("近一点的城", r.cityName());
    }

    @Test
    void ignoresNearerCityWhoseRadiusDoesNotReachThePoint() {
        List<PolityInfo> polities = List.of(new PolityInfo(1, "南国", 0xFF0000FF, 1, 2, 20));
        List<CityInfo> cities = List.of(
                city(1, 1, "小城", 10, 0, 1),
                city(2, 1, "大城", 20, 0, 20));
        SimSnapshot snapshot = snapshot(polities, cities);

        WhoAt.Result r = WhoAt.whoAt(snapshot, 12, 0);

        assertEquals(WhoAt.Kind.CITY, r.kind());
        assertEquals(2, r.cityId());
        assertEquals("大城", r.cityName());
    }

    @Test
    void cityCheckBeatsTerrain() {
        WhoAt.Result r = WhoAt.whoAt(sample(), 100, 100, (x, z) -> 60, 66);

        assertEquals(WhoAt.Kind.CITY, r.kind());
        assertEquals(10, r.cityId());
    }

    @Test
    void terrainClassifiesWaterMountainAndOpenLand() {
        SimSnapshot empty = snapshot(List.of(new PolityInfo(1, "南国", 0xFF0000FF, 1, 0, 0)), List.of());

        assertEquals(WhoAt.Kind.WATER, WhoAt.whoAt(empty, 0, 0, (x, z) -> 66, 66).kind());
        assertEquals(WhoAt.Kind.WATER, WhoAt.whoAt(empty, 0, 0, (x, z) -> 60, 66).kind());
        assertEquals(WhoAt.Kind.MOUNTAIN,
                WhoAt.whoAt(empty, 0, 0, (x, z) -> 66 + WhoAt.MOUNTAIN_ABOVE_SEA + 1, 66).kind());
        assertEquals(WhoAt.Kind.UNCLAIMED,
                WhoAt.whoAt(empty, 0, 0, (x, z) -> 66 + WhoAt.MOUNTAIN_ABOVE_SEA, 66).kind());
        assertEquals(WhoAt.Kind.UNCLAIMED, WhoAt.whoAt(empty, 0, 0, (x, z) -> 80, 66).kind());
        assertEquals("水面", WhoAt.whoAt(empty, 0, 0, (x, z) -> 60, 66).text());
        assertEquals("山", WhoAt.whoAt(empty, 0, 0, (x, z) -> 120, 66).text());
    }

    @Test
    void unknownHeightIsNotGuessedAsWaterOrMountain() {
        SimSnapshot empty = snapshot(List.of(new PolityInfo(1, "南国", 0xFF0000FF, 1, 0, 0)), List.of());

        assertEquals(WhoAt.Kind.UNCLAIMED, WhoAt.whoAt(empty, 0, 0, (x, z) -> -1, 66).kind());
    }

    @Test
    void nullSnapshotIsUnclaimedNotCrash() {
        assertEquals(WhoAt.Kind.UNCLAIMED, WhoAt.whoAt(null, 0, 0).kind());
        assertEquals("无主格", WhoAt.whoAt(null, 0, 0).text());
    }

    private static SimSnapshot sample() {
        List<PolityInfo> polities = List.of(
                new PolityInfo(1, "南国", 0xFF0000FF, 1, 1, 10),
                new PolityInfo(2, "北国", 0xFF00FF00, 2, 1, 20));
        List<CityInfo> cities = List.of(
                city(1, 1, "甲城", 0, 0, 10),
                city(10, 2, "赤岸城", 100, 100, 20));
        return snapshot(polities, cities);
    }

    private static CityInfo city(int id, int polityId, String name, int x, int z, int radius) {
        return new CityInfo(id, polityId, name, x, z, 50, 10, 60, 1, 0, 30, 4, radius);
    }
    private static SimSnapshot snapshot(List<PolityInfo> polities, List<CityInfo> cities) {
        return new SimSnapshot(138L, 2, 1024, 1234L, 0, 0,
                true, true, true, false, true, true, true, true, 4,
                polities, cities, List.of(), List.of(), SimSnapshot.PHASE_RUNNING,
                List.of(), List.of(), List.of());
    }
}
