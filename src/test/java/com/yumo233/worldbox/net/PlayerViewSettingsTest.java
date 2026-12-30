package com.yumo233.worldbox.net;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

/**
 * 玩家个人的视图设置（选中 / HUD / 名牌 / 疆域 / 军队旗帜 / 光束 / 面板 / 日志）按玩家分开：
 * 玩家 A 改选中和图层，玩家 B 拿到的快照读数一个都不变，世界内容两人完全一样。
 */
class PlayerViewSettingsTest {

    private static final UUID A = UUID.fromString("00000000-0000-0000-0000-00000000000a");
    private static final UUID B = UUID.fromString("00000000-0000-0000-0000-00000000000b");

    /** 一份写死的世界内容：1 个王国、2 座城、1 支军队、1 条事件。 */
    private static SimSnapshot world() {
        List<SimSnapshot.PolityInfo> polities = List.of(
                new SimSnapshot.PolityInfo(1, "北国", 0xFF3366CC, 3, 2, 120));
        List<SimSnapshot.CityInfo> cities = List.of(
                new SimSnapshot.CityInfo(3, 1, "首府", 10, 20, 50, 60, 5, 70, 2, 1, 1, 40),
                new SimSnapshot.CityInfo(4, 1, "边城", 30, 40, 20, 30, 3, 55, 1, 1, 0, 30));
        List<SimSnapshot.ArmyInfo> armies = List.of(
                new SimSnapshot.ArmyInfo(2, 1, 3, 15, 25, 8, 4, true));
        List<SimSnapshot.EventInfo> events = List.of(
                new SimSnapshot.EventInfo(1L, 5L, 0, 1, 0, 10, 20, "worldbox.event.test", List.of()));
        return new SimSnapshot(7L, 2, 1024, 500L,
                SimSnapshot.SELECT_NONE, 0,
                true, true, true, false, true, true, true, true, 4,
                polities, cities, armies, events);
    }

    @Test
    void playerAChangesSelectionAndLayersPlayerBSnapshotReadsTheSame() {
        SimSyncService.PlayerSettingsStore store = new SimSyncService.PlayerSettingsStore();
        SimSyncService.Settings a = store.forPlayer(A);
        SimSyncService.Settings b = store.forPlayer(B);
        SimSnapshot world = world();

        SimSnapshot bBefore = b.applyTo(world);
        long sigBefore = bBefore.signature();

        // A：选中自己的城 #3、关 HUD / 名牌 / 军队 / 信息面板 / 日志，疆域改只画轮廓
        a.selectedKind = SimSnapshot.SELECT_CITY;
        a.selectedId = 3;
        a.setFlag("hud", false);
        a.setFlag("labels", false);
        a.setFlag("armies", false);
        a.setFlag("panel", false);
        a.setFlag("log", false);
        a.setTerritoryMode("outline");

        SimSnapshot aAfter = a.applyTo(world);
        SimSnapshot bAfter = b.applyTo(world);

        // A 自己的快照读得到他刚改的一切
        assertEquals(SimSnapshot.SELECT_CITY, aAfter.selectedKind());
        assertEquals(3, aAfter.selectedId());
        assertFalse(aAfter.hud());
        assertFalse(aAfter.labels());
        assertFalse(aAfter.armiesOn());
        assertFalse(aAfter.panel());
        assertFalse(aAfter.log());
        assertEquals(SimSnapshot.TERRITORY_OUTLINE, aAfter.territoryMode());
        assertTrue(aAfter.territory());
        assertTrue(aAfter.territoryOutline());

        // B 的快照逐字段都是写死的默认读数：没被 A 带动
        assertEquals(SimSnapshot.SELECT_NONE, bAfter.selectedKind());
        assertEquals(0, bAfter.selectedId());
        assertTrue(bAfter.hud());
        assertTrue(bAfter.labels());
        assertTrue(bAfter.armiesOn());
        assertTrue(bAfter.panel());
        assertTrue(bAfter.log());
        assertTrue(bAfter.territoryBeam());
        assertEquals(SimSnapshot.TERRITORY_FILL, bAfter.territoryMode());
        assertTrue(bAfter.territory());
        assertFalse(bAfter.territoryOutline());
        assertEquals(sigBefore, bAfter.signature());
        assertEquals(bBefore.encode().length, bAfter.encode().length);

        // 两人指纹不同（A 的改动确实进了 A 那份），但世界内容一模一样
        assertNotEquals(aAfter.signature(), bAfter.signature());
        assertEquals(7L, bAfter.day());
        assertEquals(2, bAfter.speed());
        assertEquals(1024, bAfter.size());
        assertEquals(aAfter.polities(), bAfter.polities());
        assertEquals(aAfter.cities(), bAfter.cities());
        assertEquals(aAfter.armies(), bAfter.armies());
        assertEquals(aAfter.events(), bAfter.events());
        assertEquals(2, bAfter.cities().size());
        assertEquals(1, bAfter.armies().size());

        System.out.println("[item329] A: selected=" + a.selectedText()
                + " hud=" + (a.hud ? "on" : "off")
                + " labels=" + (a.labels ? "on" : "off")
                + " armies=" + (a.armiesOn ? "on" : "off")
                + " panel=" + (a.panel ? "on" : "off")
                + " log=" + (a.log ? "on" : "off")
                + " territory=" + a.territoryModeText()
                + " signature=" + aAfter.signature());
        System.out.println("[item329] B: selected=" + b.selectedText()
                + " hud=" + (b.hud ? "on" : "off")
                + " labels=" + (b.labels ? "on" : "off")
                + " armies=" + (b.armiesOn ? "on" : "off")
                + " panel=" + (b.panel ? "on" : "off")
                + " log=" + (b.log ? "on" : "off")
                + " territory=" + b.territoryModeText()
                + " signature=" + bAfter.signature());
    }

    @Test
    void selectionAndLayerChangesKeepCreaturePositionsForBothPlayers() {
        var store = new SimSyncService.PlayerSettingsStore();
        var a = store.forPlayer(A);
        var b = store.forPlayer(B);
        var animals = IntStream.range(0, SimSnapshot.MAX_CREATURES_IN_SNAPSHOT)
                .mapToObj(i -> new SimSnapshot.CreatureInfo(i % 2 == 0, i + 0.25f, 900.5f - i))
                .toList();
        SimSnapshot shared = world().withCreatures(animals);
        assertSame(shared, a.applyTo(shared));
        long baseline = shared.signature();

        for (int step = 0; step < 6; step++) {
            // 依次只选城、只关名牌、恢复默认，第二轮交换两人的面板权限。
            boolean selected = step % 3 == 0;
            boolean labels = step % 3 != 1;
            boolean allowed = step >= 3;
            a.selectedKind = selected ? SimSnapshot.SELECT_CITY : SimSnapshot.SELECT_NONE;
            a.selectedId = selected ? 3 : 0;
            a.setFlag("labels", labels);

            SimSnapshot mine = a.applyTo(shared).withGodAllowed(allowed);
            SimSnapshot other = b.applyTo(shared).withGodAllowed(!allowed);
            for (SimSnapshot view : List.of(mine, other)) {
                assertEquals(animals.size(), view.creatures().size());
                assertEquals(animals, view.creatures());
                SimSnapshot decoded = SimSnapshot.decode(view.encode());
                assertEquals(animals, decoded.creatures());
                assertEquals(view.signature(), decoded.signature());
                assertEquals(view.godAllowed(), decoded.godAllowed());
                assertEquals(view.selectedKind(), decoded.selectedKind());
                assertEquals(view.selectedId(), decoded.selectedId());
                assertEquals(view.labels(), decoded.labels());
            }
            assertEquals(a.selectedKind, mine.selectedKind());
            assertEquals(a.selectedId, mine.selectedId());
            assertEquals(labels, mine.labels());
            assertEquals(allowed, mine.godAllowed());
            assertEquals(SimSnapshot.SELECT_NONE, other.selectedKind());
            assertEquals(0, other.selectedId());
            assertTrue(other.labels());
            assertEquals(!allowed, other.godAllowed());
            assertEquals(baseline, shared.signature());
            assertTrue(a.applyTo(world()).withGodAllowed(allowed).creatures().isEmpty());
        }
    }

    @Test
    void playerSettingsAreKeyedByPlayerIdAndConsoleHasItsOwnCopy() {
        SimSyncService.PlayerSettingsStore store = new SimSyncService.PlayerSettingsStore();
        SimSyncService.Settings a = store.forPlayer(A);
        SimSyncService.Settings b = store.forPlayer(B);
        SimSyncService.Settings console = store.fallback();

        assertSame(a, store.forPlayer(A));
        assertNotSame(a, b);
        assertNotSame(a, console);

        a.setFlag("panel", false);
        a.selectedKind = SimSnapshot.SELECT_ARMY;
        a.selectedId = 9;

        assertTrue(b.panel);
        assertEquals(SimSnapshot.SELECT_NONE, b.selectedKind);
        assertEquals(0, b.selectedId);
        assertTrue(console.panel);
        assertEquals(SimSnapshot.SELECT_NONE, console.selectedKind);
        assertEquals(0, console.selectedId);

        // 反过来 B 改图层也不影响 A 的选中与面板开关
        b.setTerritoryMode("off");
        assertTrue(a.territory());
        assertEquals(SimSnapshot.TERRITORY_FILL, a.territoryMode);
        assertEquals("none", console.selectedText());
        assertEquals("army:9", a.selectedText());
        assertEquals("none", b.selectedText());
    }
}
