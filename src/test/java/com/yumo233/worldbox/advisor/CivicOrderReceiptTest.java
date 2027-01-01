package com.yumo233.worldbox.advisor;

import static com.yumo233.worldbox.advisor.CivicIntent.Action.EXPAND_FIELD;
import static com.yumo233.worldbox.advisor.CivicIntent.Action.HUNT;
import static com.yumo233.worldbox.advisor.CivicIntent.Action.INDUSTRY;
import static com.yumo233.worldbox.advisor.CivicIntent.Action.ORE;
import static com.yumo233.worldbox.advisor.CivicIntent.Action.STOP_HUNT;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.sim.CivicArea;
import com.yumo233.worldbox.sim.internal.SandboxSim;

class CivicOrderReceiptTest {
    @Test
    void requestsWithoutAUsableSiteReturnBlockedResults() {
        var sim = new SandboxSim(7L, 256);
        int owner = sim.foundPolity("我方", 0xFF33AA33);
        var city = sim.city(sim.foundCityForce(owner, 40, 40, 80, "王城"));

        var site = new CivicArea("POINT", 45, 45, 45, 45);
        var farm = CivicOrders.act(null, sim, city, site, new CivicIntent.Part(EXPAND_FIELD, "在这里开田"));
        assertFalse(farm.accepted());
        assertEquals(0, sim.civic().extraFields(city.id));

        var mine = CivicOrders.act(null, sim, city, null, new CivicIntent.Part(ORE, "去我点选的地方挖矿"));
        assertFalse(mine.accepted());
        for (var action : java.util.List.of(CivicIntent.Action.FARM, CivicIntent.Action.HARVEST, EXPAND_FIELD)) {
            assertFalse(CivicOrders.act(null, sim, city, null, new CivicIntent.Part(action, "请在图上种田")).accepted());
        }
        assertTrue(sim.civic().jobs().isEmpty());
    }

    @Test
    void acceptedIndustryOrderRecordsTheStandingInstruction() {
        var sim = new SandboxSim(7L, 256);
        int owner = sim.foundPolity("我方", 0xFF33AA33);
        var city = sim.city(sim.foundCityForce(owner, 40, 40, 80, "王城"));

        var result = CivicOrders.act(null, sim, city, null, new CivicIntent.Part(INDUSTRY, "请开始发展工业"));
        assertTrue(result.accepted());
        assertTrue(sim.civic().town(city.id).industry);
    }

    @Test
    void structuredHuntCannotDropARequestedSite() {
        var sim = new SandboxSim(7L, 256);
        int owner = sim.foundPolity("我方", 0xFF33AA33);
        var city = sim.city(sim.foundCityForce(owner, 40, 40, 80, "云港"));
        sim.civic().manage(city).stopHunt = true;

        for (String place : List.of("在那块地", "在这一格", "在那片地", "在这里", "在我点的地方")) {
            String order = place + "，请派人打猎";
            var args = CivicOrders.packStructured(1, owner, city.id, "hunt", order, null);
            assertFalse(CivicOrders.executeStructured(null, sim, owner, args).accepted(), order);
        }
        var site = new CivicArea("POINT", 44, 44, 44, 44);
        var args = CivicOrders.packStructured(1, owner, city.id, "hunt", "请派人去这里打猎", site);
        assertFalse(CivicOrders.executeStructured(null, sim, owner, args).accepted());
        assertTrue(sim.civic().town(city.id).stopHunt);
    }

    @Test
    void structuredOrderRejectsOldRegionsAndWrongPoints() {
        var sim = new SandboxSim(7L, 256);
        int owner = sim.foundPolity("我方", 0xFF33AA33);
        int city = sim.foundCityForce(owner, 40, 40, 80, "云港");
        int other = sim.foundPolity("别国", 0xFFAA3333);
        sim.foundCityForce(other, 200, 200, 80, "花城");

        for (String source : List.of("BOX", "POINT", "PHOTO")) {
            var args = List.of("1", Integer.toString(owner), "ore", Integer.toString(city),
                    "请派人去挖矿", source, "45", "45", "46", "46");
            assertThrows(IllegalArgumentException.class, () -> CivicOrders.executeStructured(null, sim, owner, args));
        }
        for (var candidate : List.of(new CivicArea("POINT", 45, 45, 45, 45), new CivicArea("PHOTO", 45, 45, 45, 45))) {
            var region = CivicOrders.packStructured(1, owner, city, "ore", "请派人去我圈选的地方挖矿", candidate);
            assertFalse(CivicOrders.executeStructured(null, sim, owner, region).accepted());
        }
        var wrongPoint = CivicOrders.packStructured(1, owner, city, "ore", "（45，45），请派人挖矿",
                new CivicArea("POINT", 46, 45, 46, 45));
        assertThrows(IllegalArgumentException.class, () -> CivicOrders.executeStructured(null, sim, owner, wrongPoint));
        var foreignPoint = CivicOrders.packStructured(1, owner, city, "ore", "请派人去这里挖矿",
                new CivicArea("POINT", 200, 200, 200, 200));
        assertFalse(CivicOrders.executeStructured(null, sim, owner, foreignPoint).accepted());
        assertTrue(sim.civic().jobs().isEmpty());
    }

    @Test
    void structuredExpansionSwitchNeverWidensACityRequest() {
        var sim = new SandboxSim(7L, 256);
        int owner = sim.foundPolity("我方", 0xFF33AA33);
        int city = sim.foundCityForce(owner, 40, 40, 80, "云港");

        for (String words : List.of("云港，先暂停开拓", "先暂停首都开拓", "请让那座城暂停开拓", "请让刚才那座城暂停开拓")) {
            for (int boundCity : List.of(0, city)) {
                var args = CivicOrders.packStructured(1, owner, boundCity, "hold", words, null);
                assertThrows(IllegalArgumentException.class, () -> CivicOrders.executeStructured(null, sim, owner, args), words);
            }
        }
        assertFalse(sim.polity(owner).expansionPaused);
        var pause = CivicOrders.packStructured(1, owner, 0, "hold", "请暂停全国开拓", null);
        assertTrue(CivicOrders.executeStructured(null, sim, owner, pause).accepted());
        var scopedResume = CivicOrders.packStructured(1, owner, city, "resume", "请恢复开拓", null);
        assertThrows(IllegalArgumentException.class, () -> CivicOrders.executeStructured(null, sim, owner, scopedResume));
        assertTrue(sim.polity(owner).expansionPaused);
        var resume = CivicOrders.packStructured(1, owner, 0, "resume", "请恢复全国开拓", null);
        assertTrue(CivicOrders.executeStructured(null, sim, owner, resume).accepted());
        assertFalse(sim.polity(owner).expansionPaused);
    }

    @Test
    void structuredLocalOrderUsesTheFrozenCityAndCurrentOwnership() {
        var sim = new SandboxSim(7L, 512);
        int owner = sim.foundPolity("我方", 0xFF33AA33);
        int other = sim.foundPolity("别国", 0xFFAA3333);
        var first = sim.city(sim.foundCityForce(owner, 40, 40, 80, "云港"));
        var second = sim.city(sim.foundCityForce(owner, 200, 200, 80, "星港"));
        var firstTown = sim.civic().manage(first);
        firstTown.industry = false;
        sim.civic().manage(second).industry = false;
        String words = "请让刚才那座城发展工业";

        var missing = CivicOrders.packStructured(1, owner, 0, "industry", words, null);
        assertThrows(IllegalArgumentException.class, () -> CivicOrders.executeStructured(null, sim, owner, missing));
        var conflicting = CivicOrders.packStructured(1, owner, first.id, "industry", "星港，请开始发展工业", null);
        assertThrows(IllegalArgumentException.class, () -> CivicOrders.executeStructured(null, sim, owner, conflicting));
        var bound = CivicOrders.packStructured(1, owner, second.id, "industry", words, null);
        assertTrue(CivicOrders.executeStructured(null, sim, owner, bound).accepted());
        assertFalse(firstTown.industry);
        assertTrue(sim.civic().town(second.id).industry);

        second.polityId = other;
        assertThrows(IllegalArgumentException.class, () -> CivicOrders.executeStructured(null, sim, owner, bound));
    }

    @Test
    void civicParsingRestoresTheCityReferenceAndKeepsNegations() {
        for (String reference : List.of("这座城", "那座城", "刚才那座城", "另外一座城")) {
            String order = "请让" + reference + "派人打猎";
            assertEquals(List.of(new CivicIntent.Part(HUNT, order)), CivicOrders.parts(order));
            assertEquals(order, CivicOrders.authorize(HUNT, order));
        }
        for (String words : List.of("不要让刚才那座城派人打猎", "刚才那座城派人打猎了吗？",
                "如果粮够再让刚才那座城打猎", "刚才派人打猎")) {
            assertThrows(IllegalArgumentException.class, () -> CivicOrders.authorize(HUNT, words), words);
        }
        String stop = "请让刚才那座城先别打猎";
        assertEquals(stop, CivicOrders.authorize(STOP_HUNT, stop));
        assertThrows(IllegalArgumentException.class,
                () -> CivicOrders.authorize(STOP_HUNT, "不要让刚才那座城停打猎"));
    }
}
