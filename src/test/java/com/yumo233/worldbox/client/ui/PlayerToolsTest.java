package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.client.ui.PlayerTools.Target;
import com.yumo233.worldbox.net.GatherResource;
import com.yumo233.worldbox.net.SimSnapshot.CityInfo;

class PlayerToolsTest {
    @Test
    void keepsDailyRationsTogetherOnTheReceipt() {
        String text = PlayerTools.brief("Dev城：临时增粮，已入仓 224 / 336 份，日耗 56 份，剩约 10 天。正在核对熟麦。");
        assertTrue(text.contains("日耗 56 份"), text);
        assertTrue(text.contains("\n"));
    }

    @Test
    void exposesRealmToolsWithDedicatedWoodAndOreChoices() {
        assertEquals(List.of("player.food", "player.gather", "player.field", "player.mine", "player.wood",
                "player.expand", "player.research", "player.declare", "player.attack", "player.ore"), PlayerTools.ids());
        assertEquals("伐木", PlayerTools.label("player.wood"));
        assertEquals("采矿", PlayerTools.label("player.ore"));
    }

    @Test
    void resourceCodeChoosesFishingIndependentlyOfTheDisplayText() {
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
    void confirmsAnAreaOnlyWithAPointInsideTheOriginalBounds() {
        var area = Target.area(12, 12, 10, 10);
        assertTrue(area.acceptsConfirmation(Target.point(10, 10)));
        assertTrue(area.acceptsConfirmation(Target.city(city(1, 1, 12, 12, 10))));
        assertFalse(area.acceptsConfirmation(Target.point(13, 12)));
        assertFalse(area.acceptsConfirmation(Target.area(10, 10, 11, 11)));
        assertFalse(Target.area(0, 0, 2, 2).acceptsConfirmation(Target.auto()));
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

    @Test
    void sortieRequiresOneLivingEnemyCityInsideTheArea() {
        Target range = Target.area(5, 5, 20, 20);
        CityInfo first = city(2, 2, 5, 5, 10);
        CityInfo second = city(3, 2, 20, 20, 10);
        CityInfo abandoned = city(4, 2, 12, 12, 0);
        CityInfo outside = city(5, 2, 21, 12, 10);

        assertEquals(first, PlayerTools.uniqueEnemyCity(List.of(first, abandoned, outside), range, 2));
        assertNull(PlayerTools.uniqueEnemyCity(List.of(first, second), range, 2));
        assertNull(PlayerTools.uniqueEnemyCity(List.of(abandoned, outside), range, 2));
    }

    private static CityInfo city(int id, int polity, int x, int z, int population) {
        return new CityInfo(id, polity, "城 " + id, x, z, population, 0, 0, 0, 0, 0, 0, 1);
    }
}
