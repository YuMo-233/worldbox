package com.yumo233.worldbox.sim.internal;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.yumo233.worldbox.build.CityPlots;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.CityTrend.Cause;
import com.yumo233.worldbox.sim.SimEvent;
import com.yumo233.worldbox.sim.SimEventKind;
import com.yumo233.worldbox.sim.SimHazardRules;
import com.yumo233.worldbox.sim.SimRules;

/** 日结救济之后安置少量平民，名额只取当日已有的住房、承载和余粮。 */
final class ResidentMigration {
    private static final int CITY_DAILY_LIMIT = 3;
    private static final int WORLD_DAILY_LIMIT = 24;
    private static final int FAMINE_STRESS_DAYS = 4;
    private static final int RESIDENTS_PER_HOUSE = 30;

    private ResidentMigration() {}

    static Map<Integer, Integer> resettle(SandboxSim sim, List<DayLedger.Harvest> harvests) {
        if (harvests.size() < 2) {
            return Map.of();
        }
        List<Departure> departures = new ArrayList<>();
        Map<Integer, List<ReceivingCity>> receiversByPolity = new HashMap<>();
        for (var harvest : harvests) {
            City city = harvest.city();
            int capacity = SimRules.capacityFor(harvest.fertility());
            boolean damaged = disasterDamage(sim, city);
            int requested = requestedPlaces(harvest, capacity, damaged, sim.state.day);
            // 出发城与接收城名单一次确定。接收城当天只接人，安置过的居民没有下一程。
            if (requested > 0) {
                departures.add(new Departure(city, requested));
            } else if (!damaged && harvest.foodBalance() >= 0) {
                int housing = TrialHousing.surveyed(sim, city)
                        ? TrialHousing.capacity(sim, city)
                        : CityPlots.filledPlots(city.tier, harvest.openingPopulation()) * RESIDENTS_PER_HOUSE;
                int fed = Math.max(0, city.food) / GrainRelief.reserveDays(harvest);
                int places = Math.min(Math.min(capacity, housing), fed) - city.population;
                if (places > 0) {
                    receiversByPolity.computeIfAbsent(city.polityId, ignored -> new ArrayList<>())
                            .add(new ReceivingCity(city, Math.min(CITY_DAILY_LIMIT, places)));
                }
            }
        }
        if (departures.isEmpty() || receiversByPolity.isEmpty()) {
            return Map.of();
        }

        Map<Integer, Integer> movedByCity = new HashMap<>();
        int budget = WORLD_DAILY_LIMIT;
        departures.sort(Comparator.comparingDouble((Departure departure) ->
                        departure.city.food / (double) departure.city.population)
                .thenComparingInt(departure -> departure.city.id));
        for (Departure departure : departures) {
            City from = departure.city;
            List<ReceivingCity> receivers = receiversByPolity.get(from.polityId);
            if (receivers == null) {
                continue;
            }
            var candidates = sim.roster.relocationCandidates(from, Math.min(budget, departure.requested),
                    sim.nearby()::hasResident);
            if (candidates.isEmpty()) {
                continue;
            }
            receivers.sort(Comparator.comparingLong((ReceivingCity receiver) ->
                            SiteSelector.squaredDistance(from.x, from.z, receiver.city.x, receiver.city.z))
                    .thenComparingInt(receiver -> receiver.city.id));
            int settled = 0;
            for (ReceivingCity receiver : receivers) {
                if (receiver.places == 0) {
                    continue;
                }
                City to = receiver.city;
                int places = Math.min(receiver.places, candidates.size());
                int moved = sim.roster.relocateCivilians(from, to, candidates, places);
                if (moved > 0) {
                    sim.state.cityTrends.cause(from, Cause.MIGRATION);
                    sim.state.cityTrends.cause(to, Cause.MIGRATION);
                    receiver.places -= moved;
                    settled += moved;
                    sim.emit(SimEventKind.RESIDENT_RELOCATED, from.polityId, 0, to.x, to.z,
                            SimEvent.KEY_RESIDENT_RELOCATED, from.name, to.name, moved);
                    if (candidates.isEmpty()) {
                        break;
                    }
                }
            }
            if (settled > 0) {
                movedByCity.put(from.id, settled);
                budget -= settled;
                if (budget == 0) {
                    break;
                }
            }
        }
        return movedByCity;
    }

    private static int requestedPlaces(DayLedger.Harvest harvest, int capacity, boolean damaged, long day) {
        City city = harvest.city();
        long reserve = CityGrowth.seedReserve(city.population);
        // 缺粮已经留下了持续饥荒的民心损失，且赈济后仍缺播种粮。旧档沿用现有民心和库存。
        int contentment = Math.min(SandboxSim.HAPPINESS_START, SimRules.happinessCapFor(harvest.fertility()));
        boolean stressed = city.happiness <= contentment
                + FAMINE_STRESS_DAYS * SimRules.HAPPINESS_FAMINE_LOSS;
        boolean chronic = day - city.foundedDay >= FAMINE_STRESS_DAYS && stressed
                && harvest.opening() != CityGrowth.FoodState.SEEDED && city.food < reserve
                && (harvest.foodBalance() < 0 || city.food <= -reserve);
        int people = chronic || damaged ? Math.max(1, city.population / SimRules.FAMINE_DIVISOR) : 0;
        int excess = Math.max(0, city.population - capacity);
        return Math.min(CITY_DAILY_LIMIT, Math.max(people, excess));
    }

    static boolean disasterDamage(SandboxSim sim, City city) {
        // 涝损已经记在城墙中，正在燃烧的城可由现有地表探针识别。
        if (GrainRelief.hasWallDamage(city)) {
            return true;
        }
        SimHazardRules.Kind hazard = sim.hazard.settlementHazard(city.x, city.z);
        return hazard == SimHazardRules.Kind.FIRE || hazard == SimHazardRules.Kind.LAVA;
    }

    private record Departure(City city, int requested) {}

    private static final class ReceivingCity {
        final City city;
        int places;

        ReceivingCity(City city, int places) {
            this.city = city;
            this.places = places;
        }
    }
}
