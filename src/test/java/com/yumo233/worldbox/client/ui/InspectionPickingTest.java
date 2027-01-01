package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import com.yumo233.worldbox.client.setup.ScreenRay;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.sim.CreatureSpecies;
import com.yumo233.worldbox.sim.CreatureState;
import net.minecraft.world.entity.Entity;
import org.junit.jupiter.api.Test;

class InspectionPickingTest {
    @Test
    void distantAnimalOnlyShowsItsKnownSpecies() {
        try {
            var spot = new ScreenRay.Hit(10, 23, 10.2, 66, 23.1);
            var legacy = new SimSnapshot.CreatureInfo(true, 10.2f, 23.1f);
            var old = IndividualSelection.creatureDetails(legacy);
            assertTrue(old.available());
            assertNull(old.behavior());
            assertNull(old.health());
            IndividualSelection.select(null, legacy, spot);
            assertSame(spot, IndividualSelection.distantPoint());
            assertTrue(IndividualSelection.matches(new InspectionPicking.Individual(null, 0, legacy, spot)));
            var sheep = new SimSnapshot.CreatureInfo(false, 10.2f, 23.1f);
            assertFalse(IndividualSelection.matches(new InspectionPicking.Individual(null, 0, sheep, spot)));
            assertTrue(IndividualSelection.active());
            assertNull(IndividualSelection.liveEntity());
            IndividualSelection.clear();
            assertFalse(IndividualSelection.active());
        } finally {
            IndividualSelection.clear();
        }
    }

    @Test
    void selectionFollowsOneAnimalAndTogglesOnlyThatIdentity() {
        var first = new SimSnapshot.CreatureInfo(17, CreatureSpecies.RAT, CreatureState.IDLE, 3, 10, 20);
        var moved = new SimSnapshot.CreatureInfo(17, CreatureSpecies.RAT, CreatureState.FLEE, 2, 14, 22);
        var other = new SimSnapshot.CreatureInfo(18, CreatureSpecies.RAT, CreatureState.IDLE, 3, 10, 20);
        try {
            IndividualSelection.select(null, first, null);
            assertNull(IndividualSelection.distantPoint());
            assertTrue(IndividualSelection.matches(new InspectionPicking.Individual(null, 0, moved, null)));
            assertFalse(IndividualSelection.matches(new InspectionPicking.Individual(null, 0, other, null)));
            assertFalse(IndividualSelection.matches(new InspectionPicking.Individual(null, 17)));
        } finally {
            IndividualSelection.clear();
        }
    }

    @Test
    void distantCreatureUsesItsOwnNameActionAndHealth() {
        for (var species : CreatureSpecies.ALL) {
            var info = new SimSnapshot.CreatureInfo(7, species, CreatureState.FLEE, 3, 12, 4);
            var details = IndividualSelection.creatureDetails(info);
            assertTrue(details.available());
            assertEquals(net.minecraft.network.chat.Component.translatable("entity.worldbox." + species.entityId()), details.name());
            assertEquals(net.minecraft.network.chat.Component.translatable("worldbox.creature.activity.flee"), details.behavior());
            assertEquals(3.0f, details.health());
            assertEquals(species.maxHealth(), details.maxHealth());
        }
    }

    @Test
    void overlappingNameplatesUseTheLastDrawnTarget() {
        var city = new NameplateOverlay.Target(1, 22, 100, 100, 30, 30);
        var army = new NameplateOverlay.Target(2, 31, 110, 110, 50, 20);
        var drawn = List.of(city, army);

        assertSame(city, NameplateOverlay.hit(drawn, 105, 105));
        assertSame(army, NameplateOverlay.hit(drawn, 115, 115));
        assertNull(NameplateOverlay.hit(drawn, 161, 115));
        assertNull(NameplateOverlay.hit(List.of(), 115, 115));
    }

    @Test
    void nearbyDotsAreSelectableButAnActualBodyHitWins() {
        var dot = new InspectionPicking.Hit(null, 14, 10, 14, 10, 12);
        var body = new InspectionPicking.Hit(null, 5, 5, 12, 15, 16);

        assertTrue(InspectionPicking.better(dot, null, 10, 10));
        assertFalse(InspectionPicking.better(dot, null, 9, 10));
        assertTrue(InspectionPicking.better(body, dot, 10, 10));
        assertFalse(InspectionPicking.better(dot, body, 10, 10));
    }

    @Test
    void lastPaintedSpriteWinsEvenIfItsFeetAreBelowAnotherSprite() {
        var lower = new InspectionPicking.Hit(null, 5, 5, 15, 15, 8, 1);
        var upper = new InspectionPicking.Hit(null, 10, 10, 20, 20, 50, 2);
        assertTrue(InspectionPicking.better(upper, lower, 12, 12));
        assertFalse(InspectionPicking.better(lower, upper, 12, 12));
        assertFalse(InspectionPicking.better(upper, lower, 9, 9));
    }

    @Test
    void overlappingBodiesPreferTheCloserVisibleBody() {
        var near = new InspectionPicking.Hit(null, 5, 5, 15, 15, 12);
        var far = new InspectionPicking.Hit(null, 5, 5, 15, 15, 16);

        assertTrue(InspectionPicking.better(near, far, 10, 10));
        assertFalse(InspectionPicking.better(far, near, 10, 10));
    }

    @Test
    void losingContactHidesUnconfirmedDynamicDetails() {
        var live = new IndividualSelection.Details(null, null, 7, null, null, 5.0f, 10.0f, true);
        var unavailable = live.unavailable();

        assertFalse(unavailable.available());
        assertEquals(7, unavailable.cityId());
        assertNull(unavailable.health());
        assertNull(unavailable.maxHealth());
    }

    @Test
    void distanceAndEntityRecyclingAreNotEvidenceOfDeath() {
        assertFalse(IndividualSelection.confirmedDead(false, null));
        assertFalse(IndividualSelection.confirmedDead(false, Entity.RemovalReason.DISCARDED));
        assertFalse(IndividualSelection.confirmedDead(false, Entity.RemovalReason.UNLOADED_TO_CHUNK));
        assertTrue(IndividualSelection.confirmedDead(false, Entity.RemovalReason.KILLED));
        assertTrue(IndividualSelection.confirmedDead(true, Entity.RemovalReason.DISCARDED));
    }
}
