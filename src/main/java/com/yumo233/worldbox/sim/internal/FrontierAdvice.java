package com.yumo233.worldbox.sim.internal;

import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.Polity;
import com.yumo233.worldbox.sim.SiteResources;
import com.yumo233.worldbox.sim.internal.SiteSelector.LandAccess;
import com.yumo233.worldbox.sim.internal.SiteSelector.Point;
import java.util.ArrayList;
import java.util.List;

/** 试赛开局参谋只查本国能从现有城市派队前往的落点。 */
final class FrontierAdvice {
    private FrontierAdvice() {}

    static List<String> opportunities(SandboxSim sim, int polityId) {
        Polity owner = sim.polity(polityId);
        if (!sim.trialFrontier || owner == null || sim.state.pendingEliminations.containsKey(polityId)
                || sim.state.nextArmyId == Integer.MAX_VALUE || sim.expansion.orderBlocked(polityId) != null) {
            return List.of();
        }

        int spacing = sim.state.settleMinDistance;
        List<Search> searches = new ArrayList<>();
        for (int cityId : owner.cityIds) {
            City city = sim.city(cityId);
            if (city == null || city.polityId != polityId || sim.expansion.dispatchBlocked(city) != null
                    || !sim.expansion.canAllocateCity(ExpansionScheduler.migrantsFrom(city))) {
                continue;
            }
            int range = sim.site.supplyRange(city);
            if (range >= spacing) {
                LandAccess access = sim.site.landAccess(polityId, city.x, city.z, range, city.x, city.z, range);
                searches.add(new Search(city, access));
            }
        }

        Landing first = findLanding(sim, searches, null);
        if (first == null) return List.of();
        Landing second = findLanding(sim, searches, first.point());
        return second == null ? List.of(describe(sim, first)) : List.of(describe(sim, first), describe(sim, second));
    }

    /** 先找靠近母城的落点，再尽量给出另一处相隔较远的选择。 */
    private static Landing findLanding(SandboxSim sim, List<Search> searches, Point first) {
        Landing best = null;
        long bestScore = Long.MAX_VALUE;
        long minimum = (long) sim.state.settleMinDistance * sim.state.settleMinDistance;
        for (Search search : searches) {
            City city = search.city();
            LandAccess access = search.access();
            var reachable = access.reachable();
            for (int index = reachable.nextSetBit(0); index >= 0; index = reachable.nextSetBit(index + 1)) {
                Point point = access.pointAt(index);
                long fromCity = SiteSelector.squaredDistance(city.x, city.z, point.x(), point.z());
                if (fromCity < minimum || point.equals(first)) continue;
                long score = first == null ? fromCity
                        : -SiteSelector.squaredDistance(first.x(), first.z(), point.x(), point.z());
                if (score < bestScore && sim.site.colonyLandingOpen(point.x(), point.z(), 0, city.polityId)) {
                    best = new Landing(search, point);
                    bestScore = score;
                }
            }
        }
        return best;
    }

    private static String describe(SandboxSim sim, Landing landing) {
        Point point = landing.point();
        Search search = landing.search();
        int steps = search.access().pathTo(point).size();
        StringBuilder text = new StringBuilder()
                .append("(").append(point.x()).append(",").append(point.z()).append(") 可建城，从「")
                .append(search.city().name).append("」走 ").append(steps).append(" 格陆路可达");
        SiteResources resources = sim.siteResourcesAt(point.x(), point.z());
        long foodGain = Math.round((resources.foodMultiplier() - 1) * 100);
        if (foodGain > 0) {
            text.append("，水源距 ").append(resources.waterDistance()).append(" 格，灌溉使粮产 +").append(foodGain).append("%");
        }
        if (resources.wallBonus() > 0) {
            text.append("，林地占 ").append(resources.woodlandPercent()).append("%，有利筑墙");
        }
        if (resources.techIntervalDays(10) < 10) {
            text.append("，岩矿占 ").append(resources.mineralPercent()).append("%，有利研究");
        }
        return text.append("。").toString();
    }

    private record Search(City city, LandAccess access) {}

    private record Landing(Search search, Point point) {}
}
