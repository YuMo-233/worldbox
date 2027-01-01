package com.yumo233.worldbox.entity;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.CityPolicy;
import com.yumo233.worldbox.sim.internal.FieldDestinations;
import com.yumo233.worldbox.sim.internal.SandboxSim;
import org.junit.jupiter.api.Test;

class MineOrderTest {
    @Test
    void field_destinations_require_land_route_and_exclude_foreign_protection() {
        var sim = new SandboxSim(1L, 512, (x, z) -> x != 260);
        int homePolity = sim.foundPolity("母国", 0xff334466);
        int foreign = sim.foundPolity("邻国", 0xff663344);
        City city = sim.city(sim.foundCityForce(homePolity, 256, 256, 80, "母城"));
        sim.setCityPolicy(city.id, CityPolicy.DEFEND);
        sim.foundCityForce(foreign, 130, 256, 80, "邻城");

        var reachable = FieldDestinations.reachable(sim, city);
        assertTrue(reachable.contains(257, 256));
        assertFalse(reachable.contains(261, 256));
        assertFalse(reachable.contains(256, 256));
        assertFalse(FieldDestinations.open(sim, homePolity, 131, 256));
    }
}
