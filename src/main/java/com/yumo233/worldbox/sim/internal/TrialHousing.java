package com.yumo233.worldbox.sim.internal;

import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.Resident;

/** 居民只能向已交付住宅迁入。开荒时不让第一栋房成为生育的硬前提。 */
final class TrialHousing {
    private static final int PER_HOUSE = com.yumo233.worldbox.sim.HousingCapacity.PER_HOME;
    private TrialHousing() {}

    static boolean surveyed(SandboxSim sim, City city) {
        return sim.usesPhysicalFood() && sim.life().hasHousingSurvey(city.id);
    }

    static int capacity(SandboxSim sim, City city) {
        return (int) Math.min(Integer.MAX_VALUE, (long) sim.life().completedHomes(city.id) * PER_HOUSE);
    }

    static void observe(SandboxSim sim, City city) {
        if (!surveyed(sim, city)) return;
        int days = sim.life().housingShortageDays(city.id);
        sim.life().setHousingShortageDays(city.id, city.population <= capacity(sim, city)
                ? 0 : days == Integer.MAX_VALUE ? days : days + 1);
    }

    static int birthPlaces(SandboxSim sim, City city, int places) {
        if (places <= 0 || !surveyed(sim, city)) return places;
        var raid = sim.activeCreatureRaid();
        if (raid != null && raid.targetCityId == city.id) return 0;
        int room = capacity(sim, city) - city.population;
        if (room > 0) return Math.min(places, room);
        // 拥挤时每个再育周期仅容许一户初次成家。实际资格仍由名册复核。
        for (Resident person : sim.residentsOf(city.id)) {
            if (person.bornDay > sim.day() - Resident.BIRTH_INTERVAL && person.parentA != 0) return 0;
        }
        return 1;
    }
}
