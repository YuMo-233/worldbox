package com.yumo233.worldbox.net;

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
import com.yumo233.worldbox.sim.SimRules;
import com.yumo233.worldbox.sim.SimTerrain;
import com.yumo233.worldbox.sim.Stance;
import com.yumo233.worldbox.sim.internal.SandboxSim;
import org.junit.jupiter.api.Test;

class PlayerToolServiceTest {
    @Test
    void rectangleNormalizesCornersAndSurvivesAWorkOrderReload() {
        var command = PlayerToolService.parse(128, "gather", "area", 0, 0, 40, 35, 18, 30, "preview");
        assertEquals(new CivicArea("AREA", 18, 30, 40, 35), command.area());
        assertTrue(command.area().contains(18, 35));
        assertFalse(command.area().contains(41, 35));
        assertFalse(command.area().legacySelection());
        assertThrows(IllegalArgumentException.class, () -> PlayerToolService.parse(
                128, "gather", "area", 0, 0, 40, 35, 128, 30, "preview"));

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
        var preview = PlayerToolService.parse(128, "gather", "area", 0, 0, 40, 35, 18, 30, "preview:fish");
        var start = PlayerToolService.parse(128, "gather", "area", 0, 0, 18, 30, 40, 35, "start:fish");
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
        String token = previews.remember(request, "colony plan");
        var swapped = PlayerToolService.parse(128, "expand", "area", 1, 0, 18, 30, 40, 35, "start");
        var otherCity = PlayerToolService.parse(128, "expand", "area", 2, 0, 18, 30, 40, 35, "start");
        var otherArea = PlayerToolService.parse(128, "expand", "area", 1, 0, 19, 30, 40, 35, "start");
        assertThrows(IllegalArgumentException.class, () -> previews.consume(otherCity, token, String.class));
        assertThrows(IllegalArgumentException.class, () -> previews.consume(otherArea, token, String.class));
        assertThrows(IllegalArgumentException.class, () -> previews.consume(swapped, "wrong-token", String.class));
        assertEquals("colony plan", previews.consume(swapped, token, String.class));
        assertThrows(IllegalArgumentException.class, () -> previews.consume(swapped, token, String.class));
    }

    @Test
    void mapGatherConfirmationBindsResourceAndRejectsAForcedSourceCity() {
        var previews = new PlayerToolService.Previews();
        var wood = PlayerToolService.parse(128, "gather", "area", 0, 0, 18, 30, 40, 35, "preview:wood");
        var startWood = PlayerToolService.parse(128, "gather", "area", 0, 0, 40, 35, 18, 30, "start:wood");
        var startOre = PlayerToolService.parse(128, "gather", "area", 0, 0, 18, 30, 40, 35, "start:ore");
        var startAuto = PlayerToolService.parse(128, "gather", "area", 0, 0, 18, 30, 40, 35, "start");
        String token = previews.remember(wood, "wood plan");

        assertEquals("start:auto", startAuto.option());
        assertThrows(IllegalArgumentException.class, () -> previews.consume(startOre, token, String.class));
        assertThrows(IllegalArgumentException.class, () -> previews.consume(startAuto, token, String.class));
        assertEquals("wood plan", previews.consume(startWood, token, String.class));
        assertThrows(IllegalArgumentException.class, () -> PlayerToolService.parse(
                128, "gather", "point", 1, 0, 18, 30, 18, 30, "preview:wood"));
        assertThrows(IllegalArgumentException.class, () -> PlayerToolService.parse(
                128, "gather", "auto", 0, 0, 0, 0, 0, 0, "start:auto"));
    }

    @Test
    void spectatorQueriesAreReadOnlyAndLegacyUnconfirmedAttackIsRejected() {
        assertTrue(PlayerToolService.parse(128, "gather", "auto", 1, 0, 0, 0, 0, 0, "preview:food").readOnly());
        assertFalse(PlayerToolService.parse(128, "gather", "auto", 1, 0, 0, 0, 0, 0, "start:food").readOnly());
        assertTrue(PlayerToolService.parse(128, "work", "auto", 1, 0, 0, 0, 0, 0, "").readOnly());
        assertFalse(PlayerToolService.parse(128, "war", "auto", 0, 2, 0, 0, 0, 0, "start").readOnly());
        assertFalse(PlayerToolService.parse(128, "war", "auto", 0, 2, 0, 0, 0, 0, "declare").readOnly());
        assertFalse(PlayerToolService.parse(128, "war", "auto", 0, 2, 0, 0, 0, 0, "betray").readOnly());
        assertThrows(IllegalArgumentException.class, () -> PlayerToolService.parse(
                128, "war", "point", 0, 0, 20, 20, 20, 20, "betray"));
        assertThrows(IllegalArgumentException.class, () -> PlayerToolService.parse(
                128, "war", "auto", 0, 2, 0, 0, 0, 0, "confirm"));
        assertThrows(IllegalArgumentException.class, () -> PlayerToolService.parse(
                128, "war", "point", 0, 2, 20, 20, 20, 20, "attack"));
        assertThrows(IllegalArgumentException.class, () -> PlayerToolService.parse(
                128, "war", "area", 0, 2, 20, 20, 22, 22, "preview:attack"));
        assertThrows(IllegalArgumentException.class, () -> PlayerToolService.parse(
                128, "work", "auto", 1, 0, 0, 0, 0, 0, "stop"));
    }

    @Test
    void directDeclarationStartsPreparationSeparatelyFromTheAdvisorQuestion() {
        var sim = new SandboxSim(20261206L, 512, SimTerrain.allLand());
        int owner = sim.foundPolity("甲国", 0xFFE03928);
        int enemy = sim.foundPolity("乙国", 0xFF3061A3);
        sim.foundCityForce(owner, 64, 128, 300, "甲城");
        sim.foundCityForce(enemy, 420, 128, 80, "乙城");
        sim.bindPlayerPolity("test-player", owner);
        sim.polity(owner).renown = SimRules.WAR_RENOWN_MIN;
        var advisor = PlayerToolService.parse(512, "war", "auto", 0, enemy, 0, 0, 0, 0, "start");
        var declaration = PlayerToolService.parse(512, "war", "auto", 0, enemy, 0, 0, 0, 0, "declare");
        var previews = new PlayerToolService.Previews();

        var asked = PlayerToolService.execute(null, sim, owner, advisor, previews, "");
        assertTrue(asked.ok(), asked.message());
        assertEquals(Stance.PEACE, sim.stance(owner, enemy));
        var declared = PlayerToolService.execute(null, sim, owner, declaration, previews, "");
        assertTrue(declared.ok(), declared.message());
        assertEquals(Stance.TENSION, sim.stance(owner, enemy));
        assertFalse(PlayerToolService.execute(null, sim, owner, declaration, previews, "").ok());
        assertTrue(sim.armies().isEmpty());
    }

    @Test
    void mapArmyOrdersRequireFormalWarAndKeepTheirExactTarget() {
        var sim = new SandboxSim(20261206L, 512, SimTerrain.allLand());
        int owner = sim.foundPolity("甲国", 0xFFE03928);
        int enemy = sim.foundPolity("乙国", 0xFF3061A3);
        int home = sim.foundCityForce(owner, 64, 128, 300, "甲城");
        int target = sim.foundCityForce(enemy, 420, 128, 80, "乙城");
        sim.city(home).troops = 30;
        var attack = PlayerToolService.parse(512, "war", "point", 0, enemy, 420, 128, 420, 128, "preview:attack");
        var launch = PlayerToolService.parse(512, "war", "point", 0, enemy, 420, 128, 420, 128, "launch");
        var defend = PlayerToolService.parse(512, "war", "auto", home, 0, 0, 0, 0, 0, "defend");
        var previews = new PlayerToolService.Previews();

        sim.setStance(owner, enemy, Stance.TENSION);
        assertTrue(attack.readOnly());
        assertFalse(launch.readOnly());
        assertFalse(defend.readOnly());
        assertFalse(PlayerToolService.execute(null, sim, owner, attack, previews, "").ok());
        assertFalse(PlayerToolService.execute(null, sim, owner, defend, previews, "").ok());
        assertTrue(sim.armies().isEmpty());

        sim.setStance(owner, enemy, Stance.WAR);
        var misplaced = PlayerToolService.parse(512, "war", "point", 0, enemy, 421, 128, 421, 128, "preview:attack");
        assertFalse(PlayerToolService.execute(null, sim, owner, misplaced, previews, "").ok());
        assertThrows(IllegalArgumentException.class, () -> PlayerToolService.execute(null, sim, owner, launch, previews, ""));
        var first = PlayerToolService.execute(null, sim, owner, attack, previews, "");
        assertTrue(first.ok(), first.message());
        assertEquals(new PreviewInfo.Cost("troops", 20), first.preview().costs().getFirst());
        assertEquals(30, sim.city(home).troops);
        var wrongPoint = PlayerToolService.parse(512, "war", "point", 0, enemy, 421, 128, 421, 128, "launch");
        int otherEnemy = sim.foundPolity("丙国", 0xFF554253);
        var wrongEnemy = PlayerToolService.parse(512, "war", "point", 0, otherEnemy, 420, 128, 420, 128, "launch");
        assertThrows(IllegalArgumentException.class, () -> PlayerToolService.execute(null, sim, owner, wrongPoint, previews, first.token()));
        assertThrows(IllegalArgumentException.class, () -> PlayerToolService.execute(null, sim, owner, wrongEnemy, previews, first.token()));
        sim.city(home).troops = 42;
        assertFalse(PlayerToolService.execute(null, sim, owner, launch, previews, first.token()).ok());
        assertTrue(sim.armies().isEmpty());
        var refreshed = PlayerToolService.execute(null, sim, owner, attack, previews, "");
        assertTrue(refreshed.ok(), refreshed.message());
        var sent = PlayerToolService.execute(null, sim, owner, launch, previews, refreshed.token());
        assertTrue(sent.ok(), sent.message());
        assertEquals(target, sim.armies().iterator().next().targetCityId);
        assertEquals(refreshed.preview().costs().getFirst().amount(), sim.armies().iterator().next().strength);
        assertThrows(IllegalArgumentException.class, () -> PlayerToolService.execute(null, sim, owner, launch, previews, refreshed.token()));
        assertTrue(sim.city(home).troops >= 3);

        assertTrue(PlayerToolService.execute(null, sim, owner, defend, previews, "").ok());
        assertEquals(CityPolicy.DEFEND, sim.city(home).policy);
        var foreignGarrison = PlayerToolService.parse(512, "war", "auto", target, 0, 0, 0, 0, 0, "defend");
        assertThrows(IllegalArgumentException.class, () -> PlayerToolService.execute(null, sim, owner, foreignGarrison, previews, ""));
    }

    @Test
    void specifiedArmySourceNeverFallsBackToAnotherCity() {
        var sim = new SandboxSim(20261206L, 512, SimTerrain.allLand());
        int owner = sim.foundPolity("甲国", 0xFFE03928);
        int enemy = sim.foundPolity("乙国", 0xFF3061A3);
        int home = sim.foundCityForce(owner, 64, 128, 300, "甲城");
        int backup = sim.foundCityForce(owner, 128, 128, 300, "甲城二");
        sim.foundCityForce(enemy, 420, 128, 80, "乙城");
        sim.setStance(owner, enemy, Stance.WAR);
        sim.city(backup).troops = 60;
        var attack = PlayerToolService.parse(512, "war", "point", home, enemy, 420, 128, 420, 128, "preview:attack");
        var launch = PlayerToolService.parse(512, "war", "point", home, enemy, 420, 128, 420, 128, "launch");
        var automatic = PlayerToolService.parse(512, "war", "point", 0, enemy, 420, 128, 420, 128, "launch");
        var previews = new PlayerToolService.Previews();

        sim.city(home).troops = 0;
        assertFalse(PlayerToolService.execute(null, sim, owner, attack, previews, "").ok());
        sim.city(home).troops = 30;
        var confirmed = PlayerToolService.execute(null, sim, owner, attack, previews, "");
        assertTrue(confirmed.ok(), confirmed.message());
        assertEquals(new PreviewInfo.Cost("troops", 20), confirmed.preview().costs().getFirst());
        assertThrows(IllegalArgumentException.class, () -> PlayerToolService.execute(null, sim, owner, automatic, previews, confirmed.token()));
        assertTrue(PlayerToolService.execute(null, sim, owner, launch, previews, confirmed.token()).ok());
        assertEquals(home, sim.armies().iterator().next().homeCityId);
        assertEquals(60, sim.city(backup).troops);
    }

    @Test
    void fieldConstructionBindsTheCityOrMapSelectionAndRequiresConfirmation() {
        var preview = PlayerToolService.parse(128, "food", "auto", 4, 0, 0, 0, 0, 0, "preview:field");
        var start = PlayerToolService.parse(128, "food", "auto", 4, 0, 0, 0, 0, 0, "start:field");
        var relief = PlayerToolService.parse(128, "food", "auto", 4, 0, 0, 0, 0, 0, "start");
        var otherCity = PlayerToolService.parse(128, "food", "auto", 5, 0, 0, 0, 0, 0, "start:field");
        var approvals = new PlayerToolService.Previews();
        var token = approvals.remember(preview, "field plan");

        assertTrue(preview.readOnly());
        assertFalse(start.readOnly());
        var areaPreview = PlayerToolService.parse(128, "food", "area", 0, 0, 10, 10, 40, 40, "preview:field");
        var areaStart = PlayerToolService.parse(128, "food", "area", 0, 0, 40, 40, 10, 10, "start:field");
        var pointStart = PlayerToolService.parse(128, "food", "point", 0, 0, 40, 40, 40, 40, "start:field");
        assertThrows(IllegalArgumentException.class, () -> approvals.consume(relief, token, String.class));
        assertThrows(IllegalArgumentException.class, () -> approvals.consume(otherCity, token, String.class));
        assertThrows(IllegalArgumentException.class, () -> approvals.consume(areaStart, token, String.class));
        assertEquals("field plan", approvals.consume(start, token, String.class));
        assertThrows(IllegalArgumentException.class, () -> approvals.consume(start, token, String.class));
        var areaToken = approvals.remember(areaPreview, "field bounds");
        assertThrows(IllegalArgumentException.class, () -> approvals.consume(pointStart, areaToken, String.class));
        assertEquals("field bounds", approvals.consume(areaStart, areaToken, String.class));
        assertThrows(IllegalArgumentException.class, () -> PlayerToolService.parse(
                128, "food", "area", 4, 0, 10, 10, 40, 40, "preview:field"));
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
    void cityWorkStatusReturnsFlagsAlongsideRealJobIds() {
        var sim = new SandboxSim(20261206L, 512, SimTerrain.allLand());
        int owner = sim.foundPolity("甲国", 0xFFE03928);
        int cityId = sim.foundCityForce(owner, 64, 128, 300, "甲城");
        City city = sim.city(cityId);
        var job = sim.civic().post(city, CivicJob.Kind.WOOD, new CivicArea("POINT", 64, 140, 64, 140), false, false);
        sim.civic().manage(city).relief = true;
        sim.polity(owner).expansionPaused = true;
        var cityStatus = PlayerToolService.parse(512, "work", "auto", cityId, 0, 0, 0, 0, 0, "status");
        var realmStatus = PlayerToolService.parse(512, "work", "auto", 0, 0, 0, 0, 0, 0, "status");
        var jobStatus = PlayerToolService.parse(512, "work", "auto", cityId, job.id, 0, 0, 0, 0, "status");
        var previews = new PlayerToolService.Previews();

        var cityReply = PlayerToolService.execute(null, sim, owner, cityStatus, previews, "");
        assertTrue(cityReply.ok(), cityReply.message());
        assertEquals(new PlayerToolsNetwork.WorkItem(0, "city:relief,expansion_paused"), cityReply.jobs().getFirst());
        assertEquals(job.id, cityReply.jobs().get(1).id());
        assertEquals(job.id, PlayerToolService.execute(null, sim, owner, realmStatus, previews, "").jobs().getFirst().id());
        assertEquals(job.id, PlayerToolService.execute(null, sim, owner, jobStatus, previews, "").jobs().getFirst().id());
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
