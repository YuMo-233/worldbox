package com.yumo233.worldbox.advisor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.client.ui.ScreenProjector;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.net.SimSnapshot.ArmyInfo;
import com.yumo233.worldbox.net.SimSnapshot.CityInfo;
import com.yumo233.worldbox.net.SimSnapshot.PolityInfo;

/**
 * 定位三路合流与「当前选中 / 光标」补齐的纯函数单测（Item 373 · Phase 1 · 活 B）。
 */
class TargetLocatorTest {

    @Test
    void selectionResolvesCityAndArmyAndSkipsMissingIds() {
        SimSnapshot snapshot = world();

        TargetLocator.Target city = TargetLocator.fromSelection(snapshot, SimSnapshot.SELECT_CITY, 2);
        assertTrue(city.isCity());
        assertEquals(2, city.id());
        assertEquals(30, city.x());
        assertEquals(30, city.z());
        assertTrue(city.label().contains("赤岸城"), city.label());

        TargetLocator.Target army = TargetLocator.fromSelection(snapshot, SimSnapshot.SELECT_ARMY, 7);
        assertTrue(army.isArmy());
        assertEquals(7, army.id());
        assertEquals(31, army.x());

        assertFalse(TargetLocator.fromSelection(snapshot, SimSnapshot.SELECT_CITY, 999).found());
        assertFalse(TargetLocator.fromSelection(snapshot, SimSnapshot.SELECT_NONE, 0).found());
        assertFalse(TargetLocator.fromSelection(null, SimSnapshot.SELECT_CITY, 2).found());
    }

    @Test
    void cursorPickFromScreenProjectorResolvesToTarget() {
        SimSnapshot snapshot = world();
        ScreenProjector.Candidate candidate = new ScreenProjector.Candidate(
                SimSnapshot.SELECT_CITY, 2, new ScreenProjector.Projected(10, 10, 5, 12));

        TargetLocator.Target target = TargetLocator.fromCursor(snapshot, candidate);

        assertTrue(target.isCity());
        assertEquals(2, target.id());
    }

    @Test
    void currentPrefersSelectionThenFallsBackToCursor() {
        SimSnapshot snapshot = world();
        ScreenProjector.Candidate cursor = new ScreenProjector.Candidate(
                SimSnapshot.SELECT_ARMY, 7, new ScreenProjector.Projected(10, 10, 5, 12));

        TargetLocator.Target selected = TargetLocator.current(snapshot, SimSnapshot.SELECT_CITY, 2, cursor);
        assertTrue(selected.isCity());
        assertEquals(2, selected.id());

        TargetLocator.Target fallback = TargetLocator.current(snapshot, SimSnapshot.SELECT_NONE, 0, cursor);
        assertTrue(fallback.isArmy());
        assertEquals(7, fallback.id());

        assertFalse(TargetLocator.current(snapshot, SimSnapshot.SELECT_NONE, 0, null).found());
    }

    @Test
    void pointOnCityBecomesCityTargetOtherwiseCellTarget() {
        SimSnapshot snapshot = world();

        TargetLocator.Target onCity = TargetLocator.fromPoint(snapshot, 31, 30, (x, z) -> 80, 66);
        assertTrue(onCity.isCity());
        assertEquals(2, onCity.id());
        assertEquals(30, onCity.x());

        TargetLocator.Target water = TargetLocator.fromPoint(snapshot, 500, 500, (x, z) -> 60, 66);
        assertEquals(TargetLocator.KIND_CELL, water.kind());
        assertEquals(500, water.x());
        assertEquals("水面", water.label());
    }

    @Test
    void priorityIsPhotoAimThenSelectionThenTextDirection() {
        SimSnapshot snapshot = world();
        TargetLocator.Target aim = TargetLocator.fromPoint(snapshot, 31, 30, null, 0);
        TargetLocator.Target selection = TargetLocator.fromSelection(snapshot, SimSnapshot.SELECT_ARMY, 7);

        TargetLocator.Resolution withAim = TargetLocator.locate(snapshot, 1, aim, selection, "打下东南那个城");
        assertEquals(TargetLocator.Source.PHOTO_AIM, withAim.source());
        assertEquals(2, withAim.target().id());

        TargetLocator.Resolution withSelection = TargetLocator.locate(snapshot, 1, TargetLocator.Target.none(),
                selection, "打下东南那个城");
        assertEquals(TargetLocator.Source.SELECTION, withSelection.source());
        assertEquals(7, withSelection.target().id());

        TargetLocator.Resolution byText = TargetLocator.locate(snapshot, 1, null, null, "打下东南那个城");
        assertEquals(TargetLocator.Source.DIRECTION, byText.source());
        assertEquals(2, byText.target().id());

        TargetLocator.Resolution none = TargetLocator.locate(snapshot, 1, null, null, "打下那个城");
        assertEquals(TargetLocator.Source.NONE, none.source());
        assertFalse(none.target().found());
    }

    @Test
    void ambiguousDirectionAsksInsteadOfGuessing() {
        List<CityInfo> cities = List.of(
                new CityInfo(1, 1, "都城", 0, 0, 50, 10, 60, 1, 0, 30, 4, 10),
                new CityInfo(2, 2, "赤岸城", 30, 30, 50, 10, 60, 1, 0, 30, 4, 10),
                new CityInfo(3, 2, "青石城", 32, 30, 50, 10, 60, 1, 0, 30, 4, 10));
        SimSnapshot snapshot = new SimSnapshot(138L, 2, 1024, 1234L, 0, 0,
                true, true, true, false, true, true, true, true, 4,
                List.of(new PolityInfo(1, "南国", 0xFF0000FF, 1, 1, 10),
                        new PolityInfo(2, "北国", 0xFF00FF00, 2, 2, 20)),
                cities, List.of(), List.of(), SimSnapshot.PHASE_RUNNING,
                List.of(), List.of(), List.of());

        TargetLocator.Resolution resolution = TargetLocator.locate(snapshot, 1, null, null, "打下东南那个城");

        assertEquals(TargetLocator.Source.DIRECTION, resolution.source());
        assertTrue(resolution.ambiguous());
        assertFalse(resolution.target().found());
        assertEquals(2, resolution.options().size());
    }

    private static SimSnapshot world() {
        List<PolityInfo> polities = List.of(
                new PolityInfo(1, "南国", 0xFF0000FF, 1, 1, 10),
                new PolityInfo(2, "北国", 0xFF00FF00, 2, 1, 20));
        List<CityInfo> cities = List.of(
                new CityInfo(1, 1, "都城", 0, 0, 50, 10, 60, 1, 0, 30, 4, 10),
                new CityInfo(2, 2, "赤岸城", 30, 30, 50, 10, 60, 1, 0, 30, 4, 10));
        List<ArmyInfo> armies = List.of(new ArmyInfo(7, 1, 1, 31, 30, 40, 0, false));
        return new SimSnapshot(138L, 2, 1024, 1234L, 0, 0,
                true, true, true, false, true, true, true, true, 4,
                polities, cities, armies, List.of(), SimSnapshot.PHASE_RUNNING,
                List.of(), List.of(), List.of());
    }
}
