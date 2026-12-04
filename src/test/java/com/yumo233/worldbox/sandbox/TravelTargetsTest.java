package com.yumo233.worldbox.sandbox;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * {@code /worldbox travel} 的纯逻辑门禁：最近城、环状切城、名字解析、落点高度。
 *
 * <p>全部不碰 Minecraft —— {@link TravelTargets} 只认 {@code CityRef}，
 * 所以能当普通 JUnit 跑。需要真玩家、真维度的门禁在
 * {@code gametest/TravelGameTest} 里。</p>
 */
class TravelTargetsTest {

    private static TravelTargets.CityRef city(int id, String name, int x, int z) {
        return new TravelTargets.CityRef(id, name, x, z, 1, 20);
    }

    /** 三座城：原点、正东 100 格、正北 100 格。 */
    private static final List<TravelTargets.CityRef> THREE = List.of(
            city(1, "云起城", 0, 0),
            city(2, "河湾镇", 100, 0),
            city(3, "North", 0, 100));

    // ---------------------------------------------------------------- nearest

    @Test
    void nearestPicksClosestByHorizontalDistance() {
        assertSame(THREE.get(1), TravelTargets.nearest(THREE, 90.0, 5.0, -1));
        assertSame(THREE.get(2), TravelTargets.nearest(THREE, -5.0, 90.0, -1));
        assertSame(THREE.get(0), TravelTargets.nearest(THREE, 10.0, 10.0, -1));
    }

    @Test
    void nearestSkipsExcludedCity() {
        // 站在云起城上，排除自己后：2 号与 3 号都差 100²+100²，平局取 id 小的 → 2 号。
        TravelTargets.CityRef winner = TravelTargets.nearest(THREE, 0.0, 0.0, 1);
        assertNotNull(winner);
        assertEquals(2, winner.id());
    }

    @Test
    void nearestTieBreaksToSmallerId() {
        // 对 (50, 50) 来说三座城距离都是 50²+50²，取 id 最小的 1 号。
        TravelTargets.CityRef winner = TravelTargets.nearest(THREE, 50.0, 50.0, -1);
        assertNotNull(winner);
        assertEquals(1, winner.id());
    }

    @Test
    void nearestReturnsNullWhenNothingToPick() {
        assertNull(TravelTargets.nearest(List.of(), 0.0, 0.0, -1));
        assertNull(TravelTargets.nearest(List.of(city(7, "独城", 0, 0)), 0.0, 0.0, 7));
    }

    // ---------------------------------------------------------------- next / prev

    @Test
    void nextCyclesForwardAndWraps() {
        List<Integer> ids = TravelTargets.sortedIds(THREE);
        assertEquals(List.of(1, 2, 3), ids);
        assertEquals(2, TravelTargets.next(ids, 1));
        assertEquals(3, TravelTargets.next(ids, 2));
        assertEquals(1, TravelTargets.next(ids, 3), "末尾要回到第一座");
    }

    @Test
    void prevCyclesBackwardAndWraps() {
        List<Integer> ids = TravelTargets.sortedIds(THREE);
        assertEquals(3, TravelTargets.prev(ids, 1), "第一座往前要回到末尾");
        assertEquals(2, TravelTargets.prev(ids, 3));
        assertEquals(1, TravelTargets.prev(ids, 2));
    }

    @Test
    void nextAndPrevFallBackWhenCurrentMissing() {
        List<Integer> ids = TravelTargets.sortedIds(THREE);
        assertEquals(1, TravelTargets.next(ids, -1));
        assertEquals(1, TravelTargets.next(ids, 99));
        assertEquals(3, TravelTargets.prev(ids, -1));
        assertEquals(3, TravelTargets.prev(ids, 99));
    }

    @Test
    void nextAndPrevOnEmptyTableGiveMinusOne() {
        assertEquals(-1, TravelTargets.next(List.of(), 1));
        assertEquals(-1, TravelTargets.prev(List.of(), 1));
    }

    @Test
    void sortedIdsSortsById() {
        List<TravelTargets.CityRef> unsorted = List.of(
                city(9, "C", 0, 0), city(2, "A", 0, 0), city(5, "B", 0, 0));
        assertEquals(List.of(2, 5, 9), TravelTargets.sortedIds(unsorted));
    }

    // ---------------------------------------------------------------- resolveCity

    @Test
    void resolveByExactIdWithAndWithoutHash() {
        TravelTargets.Resolution a = TravelTargets.resolveCity("2", THREE);
        assertTrue(a.ok());
        assertEquals(2, a.city().id());
        assertEquals("", a.error());

        TravelTargets.Resolution b = TravelTargets.resolveCity(" #3 ", THREE);
        assertTrue(b.ok());
        assertEquals(3, b.city().id());
    }

    @Test
    void resolveMissingIdDoesNotFallBackToName() {
        // 名字叫 "5" 的城不该被 "5" 命中——纯数字只按 id 解释。
        List<TravelTargets.CityRef> cities = List.of(city(1, "5", 0, 0));
        TravelTargets.Resolution res = TravelTargets.resolveCity("5", cities);
        assertFalse(res.ok());
        assertTrue(res.ambiguous().isEmpty());
        assertTrue(res.error().contains("没找到"));
    }

    @Test
    void resolveByExactNameBeatsPrefix() {
        List<TravelTargets.CityRef> cities = List.of(
                city(1, "云起城", 0, 0),
                city(2, "云起城北关", 10, 0));
        TravelTargets.Resolution exact = TravelTargets.resolveCity("云起城", cities);
        assertTrue(exact.ok());
        assertEquals(1, exact.city().id());

        TravelTargets.Resolution prefix = TravelTargets.resolveCity("云起", cities);
        assertFalse(prefix.ok(), "「云起」两座都命中，应当报歧义");
        assertEquals(2, prefix.ambiguous().size());
        assertTrue(prefix.error().contains("2 座"));
    }

    @Test
    void resolveUniquePrefixHits() {
        TravelTargets.Resolution res = TravelTargets.resolveCity("河", THREE);
        assertTrue(res.ok());
        assertEquals(2, res.city().id());
    }

    @Test
    void resolveIsCaseInsensitiveForLatinNames() {
        assertEquals(3, TravelTargets.resolveCity("north", THREE).city().id());
        assertEquals(3, TravelTargets.resolveCity("NOR", THREE).city().id());
    }

    @Test
    void resolveUnknownAndEmptyInput() {
        TravelTargets.Resolution empty = TravelTargets.resolveCity("", THREE);
        assertFalse(empty.ok());
        assertFalse(empty.error().isEmpty());

        TravelTargets.Resolution nul = TravelTargets.resolveCity(null, THREE);
        assertFalse(nul.ok());

        TravelTargets.Resolution miss = TravelTargets.resolveCity("不存在的城", THREE);
        assertFalse(miss.ok());
        assertTrue(miss.ambiguous().isEmpty());
        assertTrue(miss.error().contains("没找到"));
    }

    // ---------------------------------------------------------------- landingY

    @Test
    void landingYDependsOnSpectator() {
        assertEquals(101.0, TravelTargets.landingY(100.0, false));
        assertEquals(130.0, TravelTargets.landingY(100.0, true));
        assertEquals(130.5, TravelTargets.landingY(100.5, true));
    }

    // ---------------------------------------------------------------- label

    @Test
    void labelShowsIdAndName() {
        assertEquals("#3 North", city(3, "North", 0, 0).label());
        assertEquals("#4", city(4, "", 0, 0).label());
        assertEquals("#5", city(5, null, 0, 0).label());
    }
}
