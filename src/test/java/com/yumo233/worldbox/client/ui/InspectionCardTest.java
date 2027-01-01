package com.yumo233.worldbox.client.ui;

import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;

import com.yumo233.worldbox.sandbox.SurfaceOre;
import com.yumo233.worldbox.sim.SiteResources;
import net.minecraft.network.chat.Component;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class InspectionCardTest {
    private static final OptionalInt UNKNOWN = OptionalInt.empty();
    private static final OptionalInt ZERO = OptionalInt.of(0);

    @Test void exposedOreNamesTheSelectedBlockEvenWithoutLocalStockCounts() {
        var point = new LandInspection.Reading(12, 7, LandInspection.Terrain.ROCK, Optional.empty(),
                UNKNOWN, UNKNOWN, UNKNOWN, UNKNOWN);
        for (var ore : SurfaceOre.values()) {
            var card = InspectionCard.land(point, ore);
            var block = "block.minecraft." + ore.name().toLowerCase(java.util.Locale.ROOT) + "_ore";
            assertEquals("12, 7", card.title());
            assertEquals(List.of(new InspectionCard.Row(Component.translatable(block).getString(), "")), card.rows());
        }
    }

    @Test void miningAndRegrowthChangeStockWithoutChangingLandBonuses() {
        var unknown = reading(UNKNOWN);
        var empty = reading(ZERO);
        var restored = reading(OptionalInt.of(2));
        assertEquals("25, 32", empty.title());
        assertEquals(unknown.rows(), empty.rows());
        assertEquals(List.of(row("rock", ""), row("land", "35% / 42%"),
                row("food", text("blocks", 2) + " · " + text("food_bonus") + " +20%")), empty.rows());
        assertEquals(row("iron", "2"), restored.rows().get(1));
        assertEquals(empty.rows().subList(1, empty.rows().size()), restored.rows().subList(2, restored.rows().size()));
        for (int scale = 1; scale <= 3; scale++) {
            var layout = FieldLayout.measure(1280 / scale, 720 / scale);
            int limit = layout.selectionLimit(false);
            int rowHeight = layout.compactSelection(limit) ? 18 : 20;
            assertTrue(layout.detailLimit(limit) >= empty.rows().size() * rowHeight);
        }
    }

    private static InspectionCard reading(OptionalInt iron) {
        return InspectionCard.land(new LandInspection.Reading(25, 32, LandInspection.Terrain.ROCK,
                Optional.of(new SiteResources(2, 35, 42)), ZERO, UNKNOWN, iron, ZERO));
    }

    @Test void emptyLandKeepsOnlyTerrainAndWaterKeepsCampWarning() {
        var land = InspectionCard.land(new LandInspection.Reading(11, 12, LandInspection.Terrain.GRASS,
                Optional.of(SiteResources.NONE), ZERO, UNKNOWN, ZERO, UNKNOWN));
        assertEquals("11, 12", land.title());
        assertEquals(List.of(row("grass", "")), land.rows());

        var water = InspectionCard.land(new LandInspection.Reading(13, 14, LandInspection.Terrain.WATER,
                Optional.empty(), OptionalInt.of(1), UNKNOWN, ZERO, UNKNOWN));
        assertEquals("13, 14", water.title());
        assertEquals(List.of(row("water", text("nocamp")), row("tree", "1")), water.rows());
    }

    @Test void zeroLandCoverDoesNotSuppressTheOtherCoverOrAddAPlaceholder() {
        var land = InspectionCard.land(new LandInspection.Reading(11, 12, LandInspection.Terrain.GRASS,
                Optional.of(new SiteResources(-1, 0, 12)), UNKNOWN, UNKNOWN, UNKNOWN, UNKNOWN));
        assertEquals(List.of(row("grass", ""), row("mineral", "12%")), land.rows());
    }

    @Test void allKnownResourcesFitInSixRows() {
        var land = InspectionCard.land(new LandInspection.Reading(11, 12, LandInspection.Terrain.FOREST,
                Optional.of(new SiteResources(5, 1, 2)), OptionalInt.of(3),
                OptionalInt.of(4), OptionalInt.of(5), OptionalInt.of(6)));
        assertEquals(InspectionCard.MAX_ROWS, land.rows().size());
        assertEquals(List.of(row("forest", text("tree") + " 3"), row("coal", "4"),
                row("iron", "5"), row("diamond", "6"), row("land", "1% / 2%"),
                row("food", text("blocks", 5) + " · " + text("food_bonus") + " +10%")), land.rows());
    }

    @Test void individualOmitsBlankAndDuplicateFields() {
        var d = new IndividualSelection.Details(Component.literal("Fox"), Component.literal("Fox").copy(),
                7, Component.literal(" "), Component.empty(), null, null, true);
        assertEquals(List.of(row("name", "Fox")), InspectionCard.individual(d, null).rows());
    }

    @Test void lostAnimalKeepsIdentityButNeverReportsStaleHealthOrActivity() {
        var name = Component.literal("Pip");
        var animal = Component.literal("Fox");
        for (boolean visible : new boolean[]{true, false}) {
            var d = new IndividualSelection.Details(name, animal, 0, null, Component.literal("running"), 3.5f, 8f, visible);
            var card = InspectionCard.individual(d, null);
            var values = card.rows().stream().map(InspectionCard.Row::value).toList();
            assertTrue(card.individual());
            assertTrue(values.contains("Pip"));
            assertTrue(values.contains("Fox"));
            assertEquals(visible, values.contains("3.5 / 8"));
            assertEquals(visible, values.contains("running"));
            assertEquals(!visible, values.contains(text("lost")));
            assertTrue(values.size() <= InspectionCard.MAX_ROWS);
        }
    }

    private static InspectionCard.Row row(String label, String value) {
        return new InspectionCard.Row(text(label), value);
    }

    private static String text(String key, Object... args) {
        return HudText.tr("worldbox.inspect." + key, args);
    }
}
