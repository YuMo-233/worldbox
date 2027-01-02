package com.yumo233.worldbox.sim.internal;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.CityPolicy;
import com.yumo233.worldbox.sim.SimRules;

/** 同国调粮。只用当日收支结清后的库存，当日运完，不增加跨日或存档状态。 */
final class GrainRelief {
    private GrainRelief() {}

    static void distribute(List<DayLedger.Harvest> harvests, boolean physical) {
        if (harvests.size() < 2) {
            return;
        }
        List<DayLedger.Harvest> requests = new ArrayList<>();
        for (var harvest : harvests) {
            City city = harvest.city();
            if (city.food < CityGrowth.seedReserve(city.population)) {
                requests.add(harvest);
            }
        }
        if (requests.isEmpty()) {
            return;
        }

        List<Convoy> convoys = new ArrayList<>();
        for (var harvest : harvests) {
            City city = harvest.city();
            // 试玩期收成可能隔几天才入仓。当天无收成时仍可调出仓内超过安全储备的部分。
            if (hasWallDamage(city) || !physical && harvest.foodBalance() < 0) {
                continue;
            }
            long spare = (long) city.food - (long) city.population * reserveDays(harvest);
            if (spare > 0) {
                // 每座城每天最多运出本城一天口粮，不能被多个求援者重复支取。
                convoys.add(new Convoy(city, (int) Math.min(spare, city.population)));
            }
        }
        if (convoys.isEmpty()) {
            return;
        }

        // 口粮缺口小的城先补到零，余下的运力才补种粮。
        requests.sort(Comparator.comparingInt(DayLedger.Harvest::localFood).reversed()
                .thenComparingInt(h -> h.city().id));
        for (var request : requests) {
            if (request.city().food < 0) {
                supply(request, 0, convoys);
            }
        }
        // 优先帮当地收支可维持播种的城补种粮，这一组里受损城优先。
        // 两轮合计每城至多领两天口粮。
        requests.sort(Comparator.comparing((DayLedger.Harvest h) -> h.foodBalance() < 0)
                .thenComparing(h -> !hasWallDamage(h.city()))
                .thenComparingDouble(h -> h.city().food / (double) h.city().population)
                .thenComparingInt(h -> h.city().id));
        for (var request : requests) {
            supply(request, CityGrowth.seedReserve(request.city().population), convoys);
        }
    }

    static boolean hasWallDamage(City city) {
        return city.walls < SimRules.wallsForTier(city.tier);
    }

    static int reserveDays(DayLedger.Harvest harvest) {
        int keepDays = switch (CityPolicy.orDefault(harvest.city().policy)) {
            case EXPAND -> SimRules.START_FOOD_DAYS;
            case MUSTER -> SimRules.START_FOOD_DAYS + SimRules.EXPAND_MIN_FOOD_DAYS;
            case DEFEND -> 2 * SimRules.START_FOOD_DAYS;
        };
        return keepDays + (harvest.atWar() ? SimRules.EXPAND_MIN_FOOD_DAYS : 0);
    }

    private static void supply(DayLedger.Harvest request, long target, List<Convoy> convoys) {
        City city = request.city();
        long limit = Math.min(Integer.MAX_VALUE, (long) request.localFood() + CityGrowth.seedReserve(city.population));
        long need = Math.min(target, limit) - city.food;
        while (need > 0) {
            // 同国就近调粮，等距按城号。城的遍历顺序不影响结果。
            Convoy nearest = null;
            long distance = Long.MAX_VALUE;
            for (Convoy convoy : convoys) {
                City donor = convoy.donor;
                if (convoy.remaining <= 0 || donor.polityId != city.polityId) {
                    continue;
                }
                long d = SiteSelector.squaredDistance(donor.x, donor.z, city.x, city.z);
                if (nearest == null || d < distance || (d == distance && donor.id < nearest.donor.id)) {
                    nearest = convoy;
                    distance = d;
                }
            }
            if (nearest == null) {
                return;
            }
            int sent = (int) Math.min(need, nearest.remaining);
            nearest.remaining -= sent;
            nearest.donor.food -= sent;
            city.food += sent;
            need -= sent;
        }
    }

    private static final class Convoy {
        final City donor;
        int remaining;

        Convoy(City donor, int remaining) {
            this.donor = donor;
            this.remaining = remaining;
        }
    }
}
