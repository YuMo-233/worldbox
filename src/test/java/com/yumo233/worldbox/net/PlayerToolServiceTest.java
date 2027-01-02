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
    void cityAndAreaRestrictionsKeepTheirScopeAndPreserveCargo() {
        var sim = new SandboxSim(20261206L, 512, SimTerrain.allLand());
        sim.setTrialFrontier(true);
        int owner = sim.foundPolity("甲国", 0xFFE03928);
        int enemy = sim.foundPolity("乙国", 0xFF3061A3);
        City home = sim.city(sim.foundCityForce(owner, 64, 128, 200, "甲城"));
        City nearby = sim.city(sim.foundCityForce(owner, 148, 128, 80, "近城"));
        City distant = sim.city(sim.foundCityForce(owner, 340, 128, 80, "远城"));
        City foreign = sim.city(sim.foundCityForce(enemy, 225, 128, 80, "乙城"));
        var book = sim.civic();
        var cargo = book.post(home, CivicJob.Kind.ORE, CivicArea.near(home), false, false);
        cargo.amount = 2;
        cargo.item = "IRON";
        book.change(cargo, CivicJob.Stage.RETURNING, "");
        var pending = book.post(home, CivicJob.Kind.ORE, CivicArea.near(home), true, false);
        var untouched = book.post(nearby, CivicJob.Kind.WOOD, CivicArea.near(nearby), false, false);
        var previews = new PlayerToolService.Previews();
        var cityStatus = PlayerToolService.parse(512, "work", "auto", home.id, 0, 0, 0, 0, 0, "status");
        var stopOre = PlayerToolService.parse(512, "work", "auto", home.id, 0, 0, 0, 0, 0, "stop_ore");
        var stopWood = PlayerToolService.parse(512, "work", "area", 0, 0, 48, 96, 252, 160, "stop_wood");
        var areaStatus = PlayerToolService.parse(512, "work", "area", 0, 0, 48, 96, 252, 160, "status");
        var resumeWood = PlayerToolService.parse(512, "work", "area", 0, 0, 48, 96, 252, 160, "resume_wood");
        var resumeOre = PlayerToolService.parse(512, "work", "auto", home.id, 0, 0, 0, 0, 0, "resume_ore");

        assertTrue(PlayerToolService.execute(null, sim, owner, cityStatus, previews, "").message().contains("停采未启用"));
        var stopped = PlayerToolService.execute(null, sim, owner, stopOre, previews, "");
        assertTrue(stopped.ok(), stopped.message());
        assertTrue(stopped.message().contains("1 座城市执行停采禁令"), stopped.message());
        assertTrue(stopped.message().contains("甲城"), stopped.message());
        assertTrue(book.town(home.id).stopOre);
        assertFalse(book.town(nearby.id).stopOre);
        assertEquals(CivicJob.Stage.CANCELLED, pending.stage);
        assertTrue(untouched.active());
        assertEquals(CivicJob.Stage.RETURNING, cargo.stage);
        assertTrue(cargo.stopAfterDelivery);
        assertEquals(2, cargo.amount);
        assertTrue(PlayerToolService.execute(null, sim, owner, stopWood, previews, "").ok());
        var selected = PlayerToolService.execute(null, sim, owner, areaStatus, previews, "");
        assertTrue(selected.ok(), selected.message());
        assertTrue(selected.message().contains("甲城」本城禁令。停伐生效，停采生效"), selected.message());
        assertTrue(selected.message().contains("近城」本城禁令。停伐生效，停采未启用"), selected.message());
        assertTrue(selected.message().contains("交仓后结束本单"), selected.message());
        assertFalse(selected.message().contains(distant.name), selected.message());
        assertFalse(selected.message().contains(foreign.name), selected.message());
        assertFalse(book.manage(distant).stopWood);
        assertFalse(book.manage(foreign).stopWood);

        assertTrue(PlayerToolService.execute(null, sim, owner, resumeWood, previews, "").ok());
        assertFalse(book.town(home.id).stopWood);
        assertFalse(book.town(nearby.id).stopWood);
        assertTrue(book.town(home.id).stopOre);
        book.town(home.id).industry = false;
        var resumed = PlayerToolService.execute(null, sim, owner, resumeOre, previews, "");
        assertTrue(resumed.ok(), resumed.message());
        assertTrue(resumed.message().contains("居民可自行派出新工单"), resumed.message());
        assertFalse(book.town(home.id).stopOre);
        assertFalse(book.town(home.id).industry);
        assertTrue(cargo.stopAfterDelivery);
        assertEquals(CivicJob.Stage.CANCELLED, untouched.stage);
    }

    @Test
    void resumingHuntingRequiresAnExplicitOwnedCityAndKeepsOtherBans() {
        var sim = new SandboxSim(20261206L, 512, SimTerrain.allLand());
        sim.setTrialFrontier(true);
        int owner = sim.foundPolity("甲国", 0xFFE03928);
        int enemy = sim.foundPolity("乙国", 0xFF3061A3);
        City home = sim.city(sim.foundCityForce(owner, 64, 128, 200, "甲城"));
        City other = sim.city(sim.foundCityForce(enemy, 225, 128, 80, "乙城"));
        var book = sim.civic();
        book.manage(home).stopWood = true;
        book.manage(home).stopOre = true;
        book.manage(other).stopHunt = true;
        var previews = new PlayerToolService.Previews();
        var recall = PlayerToolService.parse(512, "hunt", "auto", home.id, 0, 0, 0, 0, 0, "recall");
        var status = PlayerToolService.parse(512, "hunt", "auto", home.id, 0, 0, 0, 0, 0, "status");
        var resume = PlayerToolService.parse(512, "hunt", "auto", home.id, 0, 0, 0, 0, 0, "resume");
        var foreign = PlayerToolService.parse(512, "hunt", "auto", other.id, 0, 0, 0, 0, 0, "resume");
        assertThrows(IllegalArgumentException.class, () -> PlayerToolService.parse(
                512, "hunt", "auto", 0, 0, 0, 0, 0, 0, "resume"));
        assertThrows(IllegalArgumentException.class, () -> PlayerToolService.execute(null, sim, owner, foreign, previews, ""));
        assertFalse(resume.readOnly());
        assertTrue(PlayerToolService.execute(null, sim, owner, recall, previews, "").message().contains("已启用本城停猎禁令"));
        assertTrue(PlayerToolService.execute(null, sim, owner, status, previews, "").message().contains("停猎禁令生效"));
        assertTrue(PlayerToolService.execute(null, sim, owner, resume, previews, "").message().contains("已解除本城停猎禁令"));
        assertFalse(book.town(home.id).stopHunt);
        assertTrue(book.town(home.id).stopWood);
        assertTrue(book.town(home.id).stopOre);
        assertTrue(book.town(other.id).stopHunt);
    }

    @Test
    void stoppingASingleJobLeavesCityRulesAndOtherJobsAlone() {
        var sim = new SandboxSim(20261206L, 512, SimTerrain.allLand());
        sim.setTrialFrontier(true);
        int owner = sim.foundPolity("甲国", 0xFFE03928);
        City city = sim.city(sim.foundCityForce(owner, 64, 128, 200, "甲城"));
        var book = sim.civic();
        var one = book.post(city, CivicJob.Kind.WOOD, CivicArea.near(city), true, false);
        var other = book.post(city, CivicJob.Kind.WOOD, CivicArea.near(city), false, false);
        var previews = new PlayerToolService.Previews();
        var stop = PlayerToolService.parse(512, "work", "auto", city.id, one.id, 0, 0, 0, 0, "stop");
        var status = PlayerToolService.parse(512, "work", "auto", city.id, one.id, 0, 0, 0, 0, "status");
        var cityStatus = PlayerToolService.parse(512, "work", "auto", city.id, 0, 0, 0, 0, 0, "status");

        var reply = PlayerToolService.execute(null, sim, owner, stop, previews, "");
        assertTrue(reply.ok(), reply.message());
        assertTrue(reply.message().contains("单张工单停工。#" + one.id), reply.message());
        assertTrue(reply.message().contains("居民可以另派同类工单"), reply.message());
        assertFalse(book.town(city.id).stopWood);
        assertTrue(other.active());
        var stopped = PlayerToolService.execute(null, sim, owner, status, previews, "");
        assertTrue(stopped.message().contains("已依令停止"), stopped.message());
        assertTrue(stopped.jobs().isEmpty());
        var cityOrders = PlayerToolService.execute(null, sim, owner, cityStatus, previews, "");
        assertTrue(cityOrders.message().contains("最近停工的工单 #" + one.id), cityOrders.message());
        assertEquals(other.id, cityOrders.jobs().getFirst().id());
    }

    @Test
    void expansionHoldCanBeReadFromAnyOwnedCityAndResumedNationwide() {
        var sim = new SandboxSim(20261206L, 512, SimTerrain.allLand());
        int owner = sim.foundPolity("甲国", 0xFFE03928);
        int enemy = sim.foundPolity("乙国", 0xFF3061A3);
        int home = sim.foundCityForce(owner, 64, 128, 200, "甲城");
        int branch = sim.foundCityForce(owner, 148, 128, 80, "近城");
        var previews = new PlayerToolService.Previews();
        var status = PlayerToolService.parse(512, "expand", "auto", 0, 0, 0, 0, 0, 0, "status");
        var branchOrders = PlayerToolService.parse(512, "work", "auto", branch, 0, 0, 0, 0, 0, "status");
        var hold = PlayerToolService.parse(512, "expand", "auto", home, 0, 0, 0, 0, 0, "hold");
        var resume = PlayerToolService.parse(512, "expand", "auto", 0, 0, 0, 0, 0, 0, "resume");

        assertTrue(status.readOnly());
        assertTrue(PlayerToolService.execute(null, sim, owner, status, previews, "").message().contains("全国开拓已放行"));
        var held = PlayerToolService.execute(null, sim, owner, hold, previews, "");
        assertTrue(held.ok(), held.message());
        assertTrue(held.message().contains("在途开拓队继续行进"), held.message());
        assertTrue(sim.polity(owner).expansionPaused);
        assertFalse(sim.polity(enemy).expansionPaused);
        assertTrue(PlayerToolService.execute(null, sim, owner, branchOrders, previews, "").message().contains("全国开拓已暂停"));
        var released = PlayerToolService.execute(null, sim, owner, resume, previews, "");
        assertTrue(released.ok(), released.message());
        assertTrue(released.message().contains("全国开拓已放行"), released.message());
        assertFalse(sim.polity(owner).expansionPaused);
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
