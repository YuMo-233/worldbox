package com.yumo233.worldbox.sim.internal;

import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.CivicStrategy;
import com.yumo233.worldbox.sim.Resident;
import com.yumo233.worldbox.sim.ResidentJob;
import com.yumo233.worldbox.sim.SimHazardRules;
import com.yumo233.worldbox.sim.SiteResources;
import com.yumo233.worldbox.sim.internal.SiteSelector.OrderedSite;
import com.yumo233.worldbox.sim.internal.SiteSelector.Point;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** 从实际需要和可走到的土地中挑一处能养活迁居者的城址。 */
record Homestead(Resident leader, OrderedSite site, String reason, MaritimeRoutes.Voyage voyage) {
    private static final int CANDIDATE_LIMIT = 128;
    private static final int FARM_CHECK_LIMIT = 16;
    private static final int SURVEY_STRIDE = 7919;
    private static final int WOOD_RESERVE = 6;
    private static final int STONE_RESERVE = 6;

    static Homestead find(SandboxSim sim, City city, int migrants) {
        Resident leader = null;
        Resident parent = null;
        Resident woodcutter = null;
        for (Resident resident : sim.residentsOf(city.id)) {
            if (!sim.roster.availableForExpedition(resident) || resident.childAt(sim.day())) continue;
            if (leader == null) leader = resident;
            if (woodcutter == null && resident.job == ResidentJob.WOODCUTTER) woodcutter = resident;
            if (resident.lastBirthDay >= 0 && sim.day() - resident.lastBirthDay < Resident.CHILD_DAYS
                    && (parent == null || resident.lastBirthDay > parent.lastBirthDay)) parent = resident;
        }
        if (leader == null) return null;
        var town = sim.civic().town(city.id);
        int orePairs = CivicStrategy.researchOrePairs(city.tech, sim.techFoodThreshold(), city.diamond);
        boolean ore = town != null && town.owner == city.polityId && town.industry && !town.stopOre
                && Math.min(city.coal, city.iron) < orePairs;
        var needs = new Needs(city.wood < WOOD_RESERVE && (town == null || !town.stopWood),
                city.stone < STONE_RESERVE, ore, parent != null, sim.life().housingShortageDays(city.id) > 0);
        if (!sim.autonomousRealm() && !needs.wood() && !needs.stone() && !needs.ore()
                && !needs.family() && !needs.housing()) return null;

        var land = sim.site.colonySurveyAccess(city, null);
        var reachable = land.reachable();
        int length = reachable.length();
        int offset = Math.floorMod(sim.seed() + city.id * (long) SURVEY_STRIDE + sim.day() / 6 * 3571L, Math.max(1, length));
        int stride = length % SURVEY_STRIDE == 0 ? 1 : SURVEY_STRIDE;
        List<Candidate> candidates = new ArrayList<>();
        // 每轮轮换勘察起点，让无路可达的方向与过稀的资源带都不会锁死之后的尝试。
        for (int i = 0; i < length && candidates.size() < CANDIDATE_LIMIT; i++) {
            int index = (int) ((offset + i * (long) stride) % length);
            if (!reachable.get(index)) continue;
            Point point = land.pointAt(index);
            int x = point.x(), z = point.z();
            if (!sim.site.colonyLandingOpen(x, z, 0) || !safeAt(sim, x, z)
                    || sim.homeCenter != null && !sim.homeCenter.suitable(x, z, migrants)) continue;
            SiteResources resources = sim.siteResourcesAt(x, z);
            double fertility = sim.config.terrain().foodYield(x, z) * resources.foodMultiplier();
            double score = fertility + (needs.wood() ? resources.woodlandPercent() / 100.0d : 0)
                    + (needs.stone() || needs.ore() ? resources.mineralPercent() / 100.0d : 0);
            candidates.add(new Candidate(point, resources, score));
        }
        // 同一片密林可能占满前十六名。保留一半给资源优选，另一半在不同方位查真实农田。
        candidates.sort(Comparator.comparingDouble(Candidate::score).reversed());
        var shortlist = new ArrayList<>(candidates.subList(0, Math.min(FARM_CHECK_LIMIT / 2, candidates.size())));
        int rotation = Math.floorMod(sim.day() / 6, 8);
        for (int i = 0; i < 8; i++) {
            int sector = (rotation + i) % 8;
            Candidate pick = null;
            double best = -1;
            for (var option : candidates) {
                var p = option.point();
                int bearing = (int) Math.floor((Math.atan2(p.z() - city.z, p.x() - city.x) + Math.PI) * 4 / Math.PI) % 8;
                if (bearing != sector || shortlist.contains(option)) continue;
                double spacing = Double.MAX_VALUE;
                for (var prior : shortlist) {
                    var q = prior.point();
                    spacing = Math.min(spacing, SiteSelector.squaredDistance(p.x(), p.z(), q.x(), q.z()));
                }
                if (spacing > best) { best = spacing; pick = option; }
            }
            if (pick != null) shortlist.add(pick);
        }
        for (var candidate : candidates) {
            if (shortlist.size() >= FARM_CHECK_LIMIT) break;
            if (!shortlist.contains(candidate)) shortlist.add(candidate);
        }
        for (Candidate candidate : shortlist) {
            Point point = candidate.point();
            if (!sim.homestead.suitable(point.x(), point.z(), migrants)) continue;
            List<Point> route = land.pathTo(point);
            if (!safeRoute(sim, route)) continue;
            Resident initiator = parent != null ? parent : leader;
            if (parent == null && needs.wood() && candidate.resources().hasAbundantWoodland() && woodcutter != null) {
                initiator = woodcutter;
            }
            return new Homestead(initiator, new OrderedSite(city, point.x(), point.z(), route),
                    needs.reason(candidate.resources()), null);
        }
        var voyage = new MaritimeRoutes(sim).plan(city, null, migrants, true);
        if (voyage == null) return null;
        var destination = voyage.site();
        return new Homestead(parent != null ? parent : leader, destination,
                needs.reason(sim.siteResourcesAt(destination.x(), destination.z())) + " 从母城码头渡海。", voyage);
    }

    static boolean safeAt(SandboxSim sim, int x, int z) {
        return sim.hazard.settlementHazard(x, z) == SimHazardRules.Kind.SAFE;
    }

    static boolean safeRoute(SandboxSim sim, List<Point> route) {
        return route.stream().allMatch(point -> safeAt(sim, point.x(), point.z()));
    }

    private record Candidate(Point point, SiteResources resources, double score) {}

    private record Needs(boolean wood, boolean stone, boolean ore, boolean family, boolean housing) {
        String reason(SiteResources resources) {
            List<String> pressures = new ArrayList<>();
            if (wood) pressures.add("家乡缺木料");
            if (stone) pressures.add("家乡缺石料");
            if (ore) pressures.add("家乡的工坊缺矿料");
            if (family) pressures.add("有家庭添了孩子");
            if (housing) pressures.add("城里住房紧张");
            if (pressures.isEmpty()) pressures.add("乡亲们想开垦新的田地");

            List<String> advantages = new ArrayList<>();
            if (wood && resources.woodlandPercent() > 0) advantages.add("林边有木料");
            if ((stone || ore) && resources.mineralPercent() > 0) advantages.add("附近有岩矿");
            advantages.add(resources.waterDistance() >= 1 ? "水边有地可耕" : "有足够的耕地");
            return String.join("，", pressures) + "。这处" + String.join("，", advantages) + "。";
        }
    }
}
