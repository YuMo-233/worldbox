package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.client.ui.PlayerTools.Target;
import com.yumo233.worldbox.client.ui.PlayerTools.WaterSelection;
import com.yumo233.worldbox.net.GatherResource;
import com.yumo233.worldbox.net.SimSnapshot.CityInfo;

class PlayerToolsTest {
    @Test
    void retainsEightToolsAndPreservesTheResourceWhenConfirming() {
        assertEquals(List.of("player.food", "player.gather", "player.expand", "player.hunt",
                "player.war", "player.work", "player.research", "player.mine"), PlayerTools.ids());
        assertEquals("start:wood", PlayerTools.startOptionForPreview("preview:wood"));
        assertEquals("start:field", PlayerTools.startOptionForPreview("preview:field"));
        assertEquals("start", PlayerTools.startOptionForPreview("preview"));
    }

    @Test
    void fishingMapModesAcceptOnlyTheirOwnShapesAndRejectCityLabels() {
        var point = Target.point(10, 10);
        var drag = Target.area(11, 12, 10, 10);
        var cityLabel = Target.city(city(1, 1, 10, 10, 10));
        assertTrue(WaterSelection.POINT.accepts(point));
        assertFalse(WaterSelection.POINT.accepts(drag));
        assertFalse(WaterSelection.POINT.accepts(cityLabel));
        assertTrue(WaterSelection.AREA.accepts(drag));
        assertFalse(WaterSelection.AREA.accepts(point));
        assertFalse(WaterSelection.AREA.accepts(cityLabel));
    }

    @Test
    void resourceCodeChoosesFishingIndependentlyOfTheDisplayText() {
        assertEquals("渔猎", PlayerTools.label("player.hunt"));
        var fish = GatherResource.fromId(GatherResource.FISH.id());
        assertEquals("preview:fish", fish.previewOption());
        assertEquals("start:fish", fish.startOption());
    }

    @Test
    void woodAndOreDispatchExplainThatExistingBansStillApplyToAutonomousWork() {
        assertTrue(PlayerTools.gatherDispatchNotice(GatherResource.WOOD).contains("手动派单伐木"));
        assertTrue(PlayerTools.gatherDispatchNotice(GatherResource.WOOD).contains("停伐禁令继续生效"));
        assertTrue(PlayerTools.gatherDispatchNotice(GatherResource.ORE).contains("手动派单采矿"));
        assertTrue(PlayerTools.gatherDispatchNotice(GatherResource.ORE).contains("停采禁令继续生效"));
        assertEquals("", PlayerTools.gatherDispatchNotice(GatherResource.STONE));
        assertEquals("", PlayerTools.gatherDispatchNotice(GatherResource.FISH));
    }

    @Test
    void paginatesWorkOrdersWithinTheMinimumGuiHeight() {
        assertEquals(12, PlayerToolMenu.pageSize(24, 2, 240));
        assertEquals(9, PlayerToolMenu.pageSize(9, 2, 240));
        assertEquals(2, PlayerToolMenu.pageSize(24, 2, 100));
    }

    @Test
    void normalizesMapDragAndKeepsSingleCellAsPoint() {
        Target range = Target.area(80, 60, 18, 12);
        assertEquals(new Target("area", 18, 12, 80, 60, 0), range);
        assertEquals(Target.point(18, 12), Target.area(18, 12, 18, 12));
        assertTrue(range.inside(81));
        assertFalse(range.inside(80));
    }

    @Test
    void onlyExactCenterTurnsGroundPointIntoCitySelection() {
        var town = city(1, 1, 10, 10, 10);
        var neighboringGround = Target.point(11, 10);
        assertEquals(Target.city(town), PlayerTools.atCityCenter(List.of(town), Target.point(10, 10)));
        assertEquals(neighboringGround, PlayerTools.atCityCenter(List.of(town), neighboringGround));
    }

    @Test
    void dragCanTargetSeveralCitiesFromExactlyOneForeignPolity() {
        Target range = Target.area(5, 5, 20, 20);
        CityInfo own = city(1, 1, 10, 10, 10);
        CityInfo first = city(2, 2, 5, 5, 10);
        CityInfo same = city(3, 2, 20, 20, 10);
        CityInfo abandoned = city(4, 3, 12, 12, 0);
        CityInfo outside = city(5, 3, 21, 12, 10);
        CityInfo other = city(6, 3, 10, 12, 10);

        assertEquals(2, PlayerTools.uniqueForeignPolity(List.of(own, first, same, abandoned, outside), range, 1));
        assertEquals(0, PlayerTools.uniqueForeignPolity(List.of(own, first, other), range, 1));
        assertEquals(0, PlayerTools.uniqueForeignPolity(List.of(other, first, own), range, 1));
        assertEquals(0, PlayerTools.uniqueForeignPolity(List.of(own, abandoned, outside), range, 1));
    }

    private static CityInfo city(int id, int polity, int x, int z, int population) {
        return new CityInfo(id, polity, "城 " + id, x, z, population, 0, 0, 0, 0, 0, 0, 1);
    }
}
