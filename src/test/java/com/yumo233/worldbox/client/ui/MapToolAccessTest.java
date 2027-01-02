package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.client.ui.MapToolAccess.GodTools;
import com.yumo233.worldbox.god.GodActionKind;

class MapToolAccessTest {
    @Test
    void participantAndSpectatorUseTheServerConfirmedCountry() {
        assertTrue(MapToolAccess.countryTools(false, true, 7, 7, true));
        assertFalse(MapToolAccess.countryTools(true, true, 7, 7, true));
        assertFalse(MapToolAccess.countryTools(false, true, 7, 0, true));
        assertFalse(MapToolAccess.countryTools(false, true, 7, 2, true));
        assertFalse(MapToolAccess.countryTools(false, true, 7, 7, false));
        assertTrue(MapToolAccess.countryTools(false, false, 7, 0, true));
    }

    @Test
    void authorizedTrialSpectatorCanOnlyExitObservation() {
        GodTools tools = MapToolAccess.godTools(true, true, true);
        assertEquals(GodTools.EXIT_OBSERVATION, tools);
        assertEquals(List.of(GodActionKind.VIEW_GOD_OFF),
                Arrays.stream(GodActionKind.values()).filter(tools::allows).toList());
        assertEquals(GodTools.NONE, MapToolAccess.godTools(false, true, true));
    }

    @Test
    void freeModeAndActiveTrialHostRetainTheirWorldTools() {
        assertEquals(GodTools.FULL, MapToolAccess.godTools(true, false, true));
        GodTools activeHost = MapToolAccess.godTools(true, true, false);
        assertTrue(activeHost.hasWorldTools());
        assertTrue(activeHost.allows(GodActionKind.VIEW_GOD_ON));
        assertFalse(activeHost.allows(GodActionKind.VIEW_GOD_OFF));
        assertEquals(GodTools.NONE, MapToolAccess.godTools(false, true, false));
    }

    @Test
    void dockHotkeysYieldToAnOpenScreen() {
        assertTrue(MapToolAccess.dockHotkeysAllowed(true, false, false));
        assertFalse(MapToolAccess.dockHotkeysAllowed(true, true, false));
        assertFalse(MapToolAccess.dockHotkeysAllowed(true, false, true));
        assertFalse(MapToolAccess.dockHotkeysAllowed(false, false, false));
    }
}
