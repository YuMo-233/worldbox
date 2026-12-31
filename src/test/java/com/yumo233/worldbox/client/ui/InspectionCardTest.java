package com.yumo233.worldbox.client.ui;

import java.util.Optional;
import java.util.OptionalInt;

import com.yumo233.worldbox.sim.SiteResources;
import net.minecraft.network.chat.Component;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class InspectionCardTest {
    @Test void miningAndRegrowthChangeStockWithoutChangingLandBonuses() {
        var unknown = reading(OptionalInt.empty());
        var empty = reading(OptionalInt.of(0));
        var restored = reading(OptionalInt.of(1));
        assertEquals("25, 32", empty.title());
        assertNotEquals(unknown.rows().get(1), empty.rows().get(1));
        assertEquals("0/0/0", empty.rows().get(1).value());
        assertEquals("0/1/0", restored.rows().get(1).value());
        assertEquals(empty.rows().subList(2, 4), restored.rows().subList(2, 4));
        assertEquals("35% / 42%", empty.rows().get(2).value());
        assertTrue(empty.rows().get(3).value().endsWith("+20%"));
        for (int scale = 1; scale <= 3; scale++) {
            var layout = FieldLayout.measure(1280 / scale, 720 / scale);
            int limit = layout.selectionLimit(false);
            int rowHeight = layout.compactSelection(limit) ? 18 : 20;
            assertTrue(layout.detailLimit(limit) >= empty.rows().size() * rowHeight);
        }
    }

    private static InspectionCard reading(OptionalInt iron) {
        var zero = iron.isPresent() ? OptionalInt.of(0) : OptionalInt.empty();
        return InspectionCard.land(new LandInspection.Reading(25, 32, LandInspection.Terrain.ROCK,
                Optional.of(new SiteResources(2, 35, 42)), zero, zero, iron, zero));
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
            assertTrue(values.size() <= InspectionCard.MAX_ROWS);
        }
    }
}
