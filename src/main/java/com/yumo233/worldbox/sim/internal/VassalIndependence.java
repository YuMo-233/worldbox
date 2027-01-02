package com.yumo233.worldbox.sim.internal;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import com.yumo233.worldbox.sim.Army;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.Polity;
import com.yumo233.worldbox.sim.ResidentDuty;
import com.yumo233.worldbox.sim.SimRules;
import com.yumo233.worldbox.sim.Stance;

/** 按战时供养和单人试炼中的辖地治理判断和平独立诉求。 */
final class VassalIndependence {

    enum Pressure {
        FOOD("辖地粮仓告急"),
        TRIBUTE("多轮兵贡削薄了驻军"),
        GOVERNANCE("王庭遥远，辖地民心承压");

        final String description;

        Pressure(String description) {
            this.description = description;
        }
    }

    private VassalIndependence() {}

    static boolean isPlayerControlled(SandboxSim sim, Polity polity) {
        return sim.isPlayerPolity(polity.id) || sim.state.playerPolities.containsValue(polity.id);
    }

    static boolean isAiVassalOf(SandboxSim sim, Polity vassal, Polity overlord) {
        return vassal != null && overlord != null && vassal.id != overlord.id
                && vassal.vassalOf == overlord.id && sim.stance(vassal.id, overlord.id) == Stance.VASSAL
                && !isPlayerControlled(sim, vassal);
    }

    static Map<Integer, Pressure> candidates(SandboxSim sim) {
        Map<Integer, Long> strength = liveStrength(sim.state);
        Map<Integer, Integer> roots = new LinkedHashMap<>();
        for (Polity polity : sim.state.polities.values()) {
            roots.put(polity.id, sim.state.diplomacy.rootPolityOf(sim, polity.id));
        }
        Map<Integer, Long> enemies = strongestEnemies(sim.state, strength, roots);
        Map<Integer, Pressure> result = new LinkedHashMap<>();
        for (Polity vassal : sim.state.polities.values()) {
            Polity overlord = sim.polity(vassal.vassalOf);
            if (!isAiVassalOf(sim, vassal, overlord) || overlord.cityIds.isEmpty()) {
                continue;
            }
            long vassalStrength = strength.getOrDefault(vassal.id, 0L);
            long overlordStrength = Math.max(strength.getOrDefault(overlord.id, 0L),
                    strength.getOrDefault(roots.get(overlord.id), 0L));
            long enemyStrength = enemies.getOrDefault(vassal.id, 0L);
            if (enemyStrength == 0 && KingdomContinuity.enabled(sim)
                    && !sim.isAtWar(roots.get(overlord.id))
                    && governancePressure(sim, vassal, overlord, vassalStrength, overlordStrength)) {
                result.put(vassal.id, Pressure.GOVERNANCE);
                continue;
            }
            // 反用称臣门槛。附庸与敌军都须有实力，宗主也压不住其中任何一方。
            if (vassalStrength >= SimRules.AI_ATTACK_MIN_TROOPS
                    && overlordStrength <= vassalStrength * SimRules.VASSAL_STRENGTH_RATIO
                    && enemyStrength >= SimRules.AI_ATTACK_MIN_TROOPS
                    && overlordStrength < enemyStrength * SimRules.VASSAL_STRENGTH_RATIO) {
                Pressure pressure = pressureOf(sim, vassal);
                if (pressure != null) {
                    result.put(vassal.id, pressure);
                }
            }
        }
        return result;
    }

    private static boolean governancePressure(SandboxSim sim, Polity vassal, Polity overlord,
                                              long vassalStrength, long overlordStrength) {
        City seat = sim.city(vassal.capitalCityId);
        City court = sim.city(overlord.capitalCityId);
        if (seat == null || court == null || seat.polityId != vassal.id || court.polityId != overlord.id
                || seat.population < 24 || court.population == 0 || sim.day() - seat.foundedDay < 30
                || vassalStrength < SimRules.AI_ATTACK_MIN_TROOPS
                || vassalStrength < overlordStrength * SimRules.VASSAL_STRENGTH_RATIO
                || sim.relocating(seat.id) || sim.relocating(court.id)) return false;
        long reach = 3L * sim.settleMinDistance();
        int contentment = Math.min(SandboxSim.HAPPINESS_START,
                SimRules.happinessCapFor(sim.foodYieldAt(seat.x, seat.z)));
        boolean royalVacancy = sim.roster.residentsOf(court.id).stream()
                .noneMatch(resident -> resident.duty == ResidentDuty.KING);
        return SiteSelector.squaredDistance(seat.x, seat.z, court.x, court.z) >= reach * reach
                && contentment - seat.happiness >= (royalVacancy ? 8 : 14)
                && (royalVacancy || pressureOf(sim, vassal) != null);
    }

    private static Map<Integer, Long> liveStrength(SimState state) {
        Map<Integer, Long> result = new LinkedHashMap<>();
        for (City city : state.cities.values()) {
            result.merge(city.polityId, (long) city.troops, Long::sum);
        }
        for (Army army : state.armies.values()) {
            result.merge(army.polityId, (long) army.strength, Long::sum);
        }
        return result;
    }

    private static Map<Integer, Long> strongestEnemies(SimState state, Map<Integer, Long> strength,
                                                        Map<Integer, Integer> roots) {
        Map<Integer, Long> result = new LinkedHashMap<>();
        for (Map.Entry<Long, Stance> entry : state.stances.entrySet()) {
            if (entry.getValue() != Stance.WAR) {
                continue;
            }
            int a = DiplomacyOffice.lowIdOf(entry.getKey());
            int b = DiplomacyOffice.highIdOf(entry.getKey());
            if (!roots.containsKey(a) || !roots.containsKey(b) || Objects.equals(roots.get(a), roots.get(b))) {
                continue;
            }
            result.merge(a, strength.getOrDefault(b, 0L), Math::max);
            result.merge(b, strength.getOrDefault(a, 0L), Math::max);
        }
        return result;
    }

    private static Pressure pressureOf(SandboxSim sim, Polity vassal) {
        long population = 0;
        long shortOfFood = 0;
        long normalGarrison = 0;
        long troopsPaid = 0;
        for (int cityId : vassal.cityIds) {
            City city = sim.city(cityId);
            if (city == null || city.polityId != vassal.id) {
                continue;
            }
            population += city.population;
            if (CityGrowth.foodState(city.population, city.food) != CityGrowth.FoodState.SEEDED) {
                shortOfFood += city.population;
            }
            normalGarrison += SimRules.garrisonForPopulation(city.population, city.policy);
            troopsPaid += Math.max(0L, -(long) city.tributeDelta);
        }
        if (population > 0 && shortOfFood * 2 >= population) {
            return Pressure.FOOD;
        }
        if (normalGarrison > 0 && troopsPaid * 100
                >= normalGarrison * 2 * SimRules.VASSAL_TRIBUTE_TROOPS_PERCENT) {
            return Pressure.TRIBUTE;
        }
        return null;
    }
}
