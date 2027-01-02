package com.yumo233.worldbox.net;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.CityPolicy;
import com.yumo233.worldbox.sim.CivicArea;
import com.yumo233.worldbox.sim.CivicBook;
import com.yumo233.worldbox.sim.CivicJob;
import com.yumo233.worldbox.sim.SimTerrain;
import com.yumo233.worldbox.sim.Stance;
import com.yumo233.worldbox.sim.internal.SandboxSim;
import org.junit.jupiter.api.Test;

class PlayerToolServiceTest {
    @Test
    void rectangleNormalizesCornersAndSurvivesAWorkOrderReload() {
        var command = PlayerToolService.parse(128, "gather", "area", 1, 0, 40, 35, 18, 30, "preview");
        assertEquals(new CivicArea("AREA", 18, 30, 40, 35), command.area());
        assertTrue(command.area().contains(18, 35));
        assertFalse(command.area().contains(41, 35));
        assertFalse(command.area().legacySelection());
        assertThrows(IllegalArgumentException.class, () -> PlayerToolService.parse(
                128, "gather", "area", 1, 0, 40, 35, 128, 30, "preview"));

        var city = new City(1, 2, 20, 33, "母城", 20, 30, 80, 0, 0);
        var book = new CivicBook();
        var original = book.post(city, CivicJob.Kind.WOOD, command.area(), false, false);
        var restored = new CivicBook();
        restored.restore(book.encode());
        var job = restored.jobs().iterator().next();
        assertEquals(original.id, job.id);
        assertEquals(command.area(), job.area);
        assertTrue(job.active());
    }

    @Test
    void fishingCommandsPreserveTheSelectedWaterAndMarkOnlyPreviewReadOnly() {
        var point = PlayerToolService.parse(128, "hunt", "point", 4, 0, 18, 30, 3, 8, "fish");
        var nearest = PlayerToolService.parse(128, "hunt", "auto", 4, 0, 0, 0, 0, 0, "fish");
        var preview = PlayerToolService.parse(128, "gather", "area", 4, 0, 40, 35, 18, 30, "preview:fish");
        var start = PlayerToolService.parse(128, "gather", "area", 4, 0, 18, 30, 40, 35, "start:fish");
        assertEquals(new CivicArea("POINT", 18, 30, 18, 30), point.area());
        assertEquals(new CivicArea("AREA", 18, 30, 40, 35), preview.area());
        assertEquals(preview.area(), start.area());
        assertEquals(preview.cityId(), start.cityId());
        assertNull(nearest.area());
        assertTrue(preview.readOnly());
        assertFalse(point.readOnly());
        assertFalse(nearest.readOnly());
        assertFalse(start.readOnly());
        assertThrows(IllegalArgumentException.class, () -> PlayerToolService.parse(
                128, "hunt", "point", 4, 0, 128, 30, 0, 0, "fish"));
    }

    @Test
    void constructionConfirmationIsSingleUseAndBoundToTheOriginalSelection() {
        var previews = new PlayerToolService.Previews();
        var request = PlayerToolService.parse(128, "expand", "area", 1, 0, 40, 35, 18, 30, "preview");
        String token = previews.remember(request, null, null);
        var swapped = PlayerToolService.parse(128, "expand", "area", 1, 0, 18, 30, 40, 35, "start");
        var otherCity = PlayerToolService.parse(128, "expand", "area", 2, 0, 18, 30, 40, 35, "start");
        var otherArea = PlayerToolService.parse(128, "expand", "area", 1, 0, 19, 30, 40, 35, "start");
        assertThrows(IllegalArgumentException.class, () -> previews.consume(otherCity, token));
        assertThrows(IllegalArgumentException.class, () -> previews.consume(otherArea, token));
        assertThrows(IllegalArgumentException.class, () -> previews.consume(swapped, "wrong-token"));
        assertDoesNotThrow(() -> { previews.consume(swapped, token); });
        assertThrows(IllegalArgumentException.class, () -> previews.consume(swapped, token));
    }

    @Test
    void spectatorQueriesCannotBeUsedAsMutationsAndWarHasNoDirectConfirmationAction() {
        assertTrue(PlayerToolService.parse(128, "gather", "auto", 1, 0, 0, 0, 0, 0, "preview:food").readOnly());
        assertFalse(PlayerToolService.parse(128, "gather", "auto", 1, 0, 0, 0, 0, 0, "start:food").readOnly());
        assertTrue(PlayerToolService.parse(128, "work", "auto", 1, 0, 0, 0, 0, 0, "").readOnly());
        assertFalse(PlayerToolService.parse(128, "war", "auto", 0, 2, 0, 0, 0, 0, "start").readOnly());
        assertFalse(PlayerToolService.parse(128, "war", "auto", 0, 2, 0, 0, 0, 0, "betray").readOnly());
        assertThrows(IllegalArgumentException.class, () -> PlayerToolService.parse(
                128, "war", "point", 0, 0, 20, 20, 20, 20, "betray"));
        assertThrows(IllegalArgumentException.class, () -> PlayerToolService.parse(
                128, "war", "auto", 0, 2, 0, 0, 0, 0, "confirm"));
        assertThrows(IllegalArgumentException.class, () -> PlayerToolService.parse(
                128, "work", "auto", 1, 0, 0, 0, 0, 0, "stop"));
    }

    @Test
    void mapArmyOrdersRequireFormalWarAndKeepTheirExactTarget() {
        var sim = new SandboxSim(20261206L, 512, SimTerrain.allLand());
        int owner = sim.foundPolity("甲国", 0xFFE03928);
        int enemy = sim.foundPolity("乙国", 0xFF3061A3);
        int home = sim.foundCityForce(owner, 64, 128, 300, "甲城");
        int target = sim.foundCityForce(enemy, 420, 128, 80, "乙城");
        var attack = PlayerToolService.parse(512, "war", "point", 0, enemy, 420, 128, 420, 128, "attack");
        var defend = PlayerToolService.parse(512, "war", "auto", home, 0, 0, 0, 0, 0, "defend");
        var previews = new PlayerToolService.Previews();

        sim.setStance(owner, enemy, Stance.TENSION);
        assertFalse(attack.readOnly());
        assertFalse(defend.readOnly());
        assertFalse(PlayerToolService.execute(null, sim, owner, attack, previews, "").ok());
        assertFalse(PlayerToolService.execute(null, sim, owner, defend, previews, "").ok());
        assertTrue(sim.armies().isEmpty());

        sim.setStance(owner, enemy, Stance.WAR);
        var misplaced = PlayerToolService.parse(512, "war", "point", 0, enemy, 421, 128, 421, 128, "attack");
        assertFalse(PlayerToolService.execute(null, sim, owner, misplaced, previews, "").ok());
        assertTrue(sim.armies().isEmpty());
        var sent = PlayerToolService.execute(null, sim, owner, attack, previews, "");
        assertTrue(sent.ok(), sent.message());
        assertEquals(target, sim.armies().iterator().next().targetCityId);
        assertTrue(sim.city(home).troops >= 3);

        assertTrue(PlayerToolService.execute(null, sim, owner, defend, previews, "").ok());
        assertEquals(CityPolicy.DEFEND, sim.city(home).policy);
        var foreignGarrison = PlayerToolService.parse(512, "war", "auto", target, 0, 0, 0, 0, 0, "defend");
        assertThrows(IllegalArgumentException.class, () -> PlayerToolService.execute(null, sim, owner, foreignGarrison, previews, ""));
    }

    @Test
    void fieldConstructionRequiresOneCityAndASeparateConfirmation() {
        var preview = PlayerToolService.parse(128, "food", "auto", 4, 0, 0, 0, 0, 0, "preview:field");
        var start = PlayerToolService.parse(128, "food", "auto", 4, 0, 0, 0, 0, 0, "start:field");
        var relief = PlayerToolService.parse(128, "food", "auto", 4, 0, 0, 0, 0, 0, "start");
        var otherCity = PlayerToolService.parse(128, "food", "auto", 5, 0, 0, 0, 0, 0, "start:field");
        var approvals = new PlayerToolService.Previews();
        var token = approvals.remember(preview, null, null);

        assertTrue(preview.readOnly());
        assertFalse(start.readOnly());
        assertThrows(IllegalArgumentException.class, () -> approvals.consume(relief, token));
        assertThrows(IllegalArgumentException.class, () -> approvals.consume(otherCity, token));
        assertDoesNotThrow(() -> { approvals.consume(start, token); });
        assertThrows(IllegalArgumentException.class, () -> approvals.consume(start, token));
        assertThrows(IllegalArgumentException.class, () -> PlayerToolService.parse(
                128, "food", "area", 0, 0, 10, 10, 40, 40, "preview:field"));
    }

    @Test
    void manualCivicOptionsKeepScopeAndMutationChecks() {
        assertFalse(PlayerToolService.parse(128, "food", "auto", 1, 0, 0, 0, 0, 0, "sow").readOnly());
        assertFalse(PlayerToolService.parse(128, "food", "area", 0, 0, 10, 10, 20, 20, "harvest").readOnly());
        assertFalse(PlayerToolService.parse(128, "hunt", "auto", 1, 0, 0, 0, 0, 0, "sow_after").readOnly());
        assertThrows(IllegalArgumentException.class, () -> PlayerToolService.parse(
                128, "hunt", "point", 1, 0, 10, 10, 10, 10, "sow_after"));
        assertFalse(PlayerToolService.parse(128, "work", "auto", 1, 0, 0, 0, 0, 0, "stop_ore").readOnly());
        assertFalse(PlayerToolService.parse(128, "work", "area", 0, 0, 10, 10, 20, 20, "stop_wood").readOnly());
        assertThrows(IllegalArgumentException.class, () -> PlayerToolService.parse(
                128, "work", "auto", 0, 0, 0, 0, 0, 0, "stop_ore"));
        assertThrows(IllegalArgumentException.class, () -> PlayerToolService.parse(
                128, "work", "auto", 1, 2, 0, 0, 0, 0, "stop_wood"));
    }

    @Test
    void nearbyMineSurveyAndAutomaticColonySurveyAreReadOnly() {
        assertTrue(PlayerToolService.parse(128, "mine", "auto", 1, 0, 0, 0, 0, 0, "status").readOnly());
        assertTrue(PlayerToolService.parse(128, "mine", "point", 1, 0, 10, 10, 10, 10, "status").readOnly());
        assertThrows(IllegalArgumentException.class, () -> PlayerToolService.parse(
                128, "mine", "auto", 1, 0, 0, 0, 0, 0, "start"));
        assertTrue(PlayerToolService.parse(128, "expand", "auto", 1, 0, 0, 0, 0, 0, "preview").readOnly());
        assertFalse(PlayerToolService.parse(128, "expand", "auto", 1, 0, 0, 0, 0, 0, "hold").readOnly());
        assertFalse(PlayerToolService.parse(128, "expand", "auto", 1, 0, 0, 0, 0, 0, "resume").readOnly());
        assertThrows(IllegalArgumentException.class, () -> PlayerToolService.parse(
                128, "expand", "point", 1, 0, 10, 10, 10, 10, "hold"));
    }
}
