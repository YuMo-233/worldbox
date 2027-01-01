package com.yumo233.worldbox.advisor;

import static com.yumo233.worldbox.advisor.CivicIntent.Action.EXPAND_FIELD;
import static com.yumo233.worldbox.advisor.CivicIntent.Action.INDUSTRY;
import static com.yumo233.worldbox.advisor.CivicIntent.Action.ORE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
}
