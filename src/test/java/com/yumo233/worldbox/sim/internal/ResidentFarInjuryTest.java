package com.yumo233.worldbox.sim.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.sim.ResidentDuty;
import com.yumo233.worldbox.sim.SimHazardRules;
import com.yumo233.worldbox.sim.SimHazardRules.Kind;
import com.yumo233.worldbox.sim.SimTerrain;

class ResidentFarInjuryTest {
    @Test
    void farHazardContinuesFractionalInjuryAndBooksSoldierOnce() {
        var sim = new SandboxSim(71, 512, SimTerrain.allLand(),
                (x, z) -> x == 192 && z == 192 ? Kind.FIRE : Kind.SAFE);
        int polity = sim.foundPolity("河谷", 0xff00bb22);
        var city = sim.city(sim.foundCityForce(polity, 128, 128, 50, "林场"));
        var resident = sim.residentsOf(city.id).getLast();
        resident.duty = ResidentDuty.SOLDIER;
        city.troops = 2;
        float fractionalHealth = SimHazardRules.hitDamage(Kind.FIRE) + 0.375f;
        resident.hazardHealth = fractionalHealth;
        assertTrue(sim.nearby().trackResident(resident, city, 42, 192.5, 192.5, 0));

        sim.applyEnvironmentalHazards();
        assertEquals(fractionalHealth, resident.hazardHealth);
        sim.nearby().releaseResident(resident.id, 42);

        sim.applyEnvironmentalHazards();
        assertSame(resident, sim.resident(resident.id));
        assertEquals(0.375f, resident.hazardHealth);
        assertEquals(2, city.troops);

        sim.applyEnvironmentalHazards();
        sim.applyEnvironmentalHazards();
        assertNull(sim.resident(resident.id));
        assertEquals(0.0f, resident.hazardHealth);
        assertEquals(1, city.troops);
    }
}
