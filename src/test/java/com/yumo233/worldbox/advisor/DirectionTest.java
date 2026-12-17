package com.yumo233.worldbox.advisor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.net.SimSnapshot.CityInfo;
import com.yumo233.worldbox.net.SimSnapshot.PolityInfo;

/**
 * {@link Direction} 与文字方位定位的纯函数单测（Item 373 · Phase 1 · 活 B）。
 */
class DirectionTest {

    @Test
    void parsesEightChineseDirectionsLongestFirst() {
        assertEquals(Direction.Dir.SE, Direction.parse("打下东南那个城"));
        assertEquals(Direction.Dir.NE, Direction.parse("东北边的城"));
        assertEquals(Direction.Dir.SW, Direction.parse("西南"));
        assertEquals(Direction.Dir.NW, Direction.parse("西北方"));
        assertEquals(Direction.Dir.E, Direction.parse("东边那个"));
        assertEquals(Direction.Dir.S, Direction.parse("南面"));
        assertEquals(Direction.Dir.W, Direction.parse("西边的城"));
        assertEquals(Direction.Dir.N, Direction.parse("北边"));
        assertNull(Direction.parse("打下那个城"));
        assertNull(Direction.parse(""));
        assertNull(Direction.parse(null));
    }

    @Test
    void mapsOffsetToEightSectorsWithEastPlusXAndSouthPlusZ() {
        assertEquals(Direction.Dir.E, Direction.of(10, 0));
        assertEquals(Direction.Dir.SE, Direction.of(10, 10));
        assertEquals(Direction.Dir.S, Direction.of(0, 10));
        assertEquals(Direction.Dir.SW, Direction.of(-10, 10));
        assertEquals(Direction.Dir.W, Direction.of(-10, 0));
        assertEquals(Direction.Dir.NW, Direction.of(-10, -10));
        assertEquals(Direction.Dir.N, Direction.of(0, -10));
        assertEquals(Direction.Dir.NE, Direction.of(10, -10));
        assertNull(Direction.of(0, 0));
    }

    @Test
    void picksNearestForeignCityInQuadrantExcludingAlliesAndSelf() {
        SimSnapshot snapshot = directionalWorld(false);

        TargetLocator.Directional result = TargetLocator.locateByDirection(snapshot, 1, Direction.Dir.SE);

        assertEquals(Direction.Dir.SE, result.direction());
        assertFalse(result.ambiguous());
        assertTrue(result.target().isCity());
        assertEquals(2, result.target().id());
        assertEquals("赤岸城", result.ranked().get(0).target().label().contains("赤岸城")
                ? "赤岸城" : result.ranked().get(0).target().label());
        // 盟友城（id=3）不进候选，自己的城（id=1）更不进
        assertFalse(result.ranked().stream().anyMatch(c -> c.target().id() == 3), result.ranked().toString());
        assertFalse(result.ranked().stream().anyMatch(c -> c.target().id() == 1), result.ranked().toString());
    }

    @Test
    void closeCandidatesInSameQuadrantAreAmbiguous() {
        SimSnapshot snapshot = directionalWorld(true);

        TargetLocator.Directional result = TargetLocator.locateByDirection(snapshot, 1, Direction.Dir.SE);

        assertTrue(result.ambiguous());
        assertFalse(result.target().found());
        assertEquals(2, result.options().size());
    }

    @Test
    void locatesByText() {
        SimSnapshot snapshot = directionalWorld(false);

        TargetLocator.Directional result = TargetLocator.locateByText(snapshot, 1, "打下东南那个城");

        assertFalse(result.ambiguous());
        assertEquals(2, result.target().id());
    }

    private static SimSnapshot directionalWorld(boolean withCloseRival) {
        List<PolityInfo> polities = List.of(
                new PolityInfo(1, "南国", 0xFF0000FF, 1, 1, 10, "human", "", List.of(3), 0, 0, 0),
                new PolityInfo(2, "北国", 0xFF00FF00, 2, 1, 20),
                new PolityInfo(3, "盟国", 0xFFFFFF00, 3, 1, 20));
        List<CityInfo> cities = new java.util.ArrayList<>(List.of(
                new CityInfo(1, 1, "都城", 0, 0, 50, 10, 60, 1, 0, 30, 4, 10),
                new CityInfo(2, 2, "赤岸城", 30, 30, 50, 10, 60, 1, 0, 30, 4, 10),
                new CityInfo(3, 3, "盟友城", 50, 50, 50, 10, 60, 1, 0, 30, 4, 10),
                new CityInfo(4, 2, "青石城", 60, 60, 50, 10, 60, 1, 0, 30, 4, 10)));
        if (withCloseRival) {
            cities.add(new CityInfo(5, 2, "近邻城", 31, 30, 50, 10, 60, 1, 0, 30, 4, 10));
        }
        return new SimSnapshot(138L, 2, 1024, 1234L, 0, 0,
                true, true, true, false, true, true, true, true, 4,
                polities, cities, List.of(), List.of(), SimSnapshot.PHASE_RUNNING,
                List.of(), List.of(), List.of());
    }
}
