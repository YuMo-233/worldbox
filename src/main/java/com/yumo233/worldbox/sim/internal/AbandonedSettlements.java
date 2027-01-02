package com.yumo233.worldbox.sim.internal;

import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.Polity;

import java.util.HashSet;
import java.util.Set;

/** 清理日结后仍然没有居民的城市，同时保护出发在外的开拓队。 */
final class AbandonedSettlements {
    private AbandonedSettlements() {}

    static void settle(SandboxSim sim) {
        var state = sim.state;
        var empty = state.cities.values().stream().filter(city -> sim.rosterSize(city.id) == 0).toList();
        if (empty.isEmpty()) return;

        Set<Integer> expeditionHomes = new HashSet<>();
        Set<Integer> expeditionOwners = new HashSet<>();
        for (var entry : state.colonyExpeditions.entrySet()) {
            var army = state.armies.get(entry.getKey());
            if (army == null || !army.settling || army.strength <= 0 || entry.getValue().population <= 0) continue;
            expeditionOwners.add(army.polityId);
            City home = sim.city(army.homeCityId);
            if (home != null && home.polityId == army.polityId) expeditionHomes.add(home.id);
        }

        for (City city : empty) {
            Polity owner = sim.polity(city.polityId);
            if (expeditionHomes.contains(city.id)) continue;
            boolean lastCity = owner != null && owner.cityIds.size() == 1 && owner.cityIds.contains(city.id);
            if (lastCity && (sim.autonomousRealm() || expeditionOwners.contains(owner.id))) continue;
            retire(sim, city, owner);
            if (lastCity) {
                sim.removePolity(owner.id);
                sim.frontierNotice(owner.id, "「" + owner.name + "」的最后一座城已无人居住，王国消亡。");
            } else {
                sim.frontierNotice(city.polityId, "「" + city.name + "」已无人居住，城市废弃。");
            }
        }
    }

    private static void retire(SandboxSim sim, City city, Polity owner) {
        var state = sim.state;
        if (owner != null) owner.cityIds.remove(city.id);
        sim.civic().retireCity(city.id, "城里已无人居住，工地停工。");
        state.cities.remove(city.id);
        state.residentsByCity.remove(city.id);
        state.lastExpandDay.remove(city.id);
        state.expandRequested.remove(city.id);
        state.newColonies.remove(city.id);
        state.manpowerDebt.remove(city.id);
        state.growthQueue.removeIf(change -> change.cityId() == city.id);
        sim.deliveries.remove(city.id);
        sim.life().removeCity(city.id);
        state.nearby.invalidateResidentSample();
    }
}
