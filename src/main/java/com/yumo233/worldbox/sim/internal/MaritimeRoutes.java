package com.yumo233.worldbox.sim.internal;

import com.yumo233.worldbox.sim.Army;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.SimHazardRules;
import com.yumo233.worldbox.sim.SimRules;
import com.yumo233.worldbox.sim.internal.SiteSelector.OrderedSite;
import com.yumo233.worldbox.sim.internal.SiteSelector.Point;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

/** 陆路前往母城实有码头，乘船经过一段连续水道，再从可步行的岸边上陆。 */
final class MaritimeRoutes {
    private static final int[] DX = {1, -1, 0, 0};
    private static final int[] DZ = {0, 0, 1, -1};
    private static final int WOOD_PER_HULL = 8;
    private static final int PEOPLE_PER_HULL = 12;
    private static final int SHORE = 0;
    private static final int WATER = 1;
    private static final int LANDED = 2;

    private final SandboxSim sim;

    MaritimeRoutes(SandboxSim sim) {
        this.sim = sim;
    }

    record Voyage(OrderedSite site, int wood, int seaGrain) {}

    private record State(Point point, int phase) {}

    private record Step(State state, Step previous, int steps, int waterSteps) {}

    Voyage plan(City city, Point destination, int migrants, boolean homestead) {
        return plan(city, destination, migrants, homestead, null);
    }

    Voyage plan(City city, Point destination, int migrants, boolean homestead, StringBuilder trace) {
        int wood = Math.ceilDiv(migrants + SimRules.ATTACK_MIN_STRENGTH, PEOPLE_PER_HULL) * WOOD_PER_HULL;
        boolean landingOpen = destination == null || landingOpen(city, destination);
        if (trace != null) trace.append(" 已接入码头=").append(sim.harbor != null)
                .append(" 木料=").append(city.wood).append('/').append(wood)
                .append(" 落点合法=").append(landingOpen);
        if (sim.harbor == null || city.wood < wood || !landingOpen) {
            return null;
        }
        int radius = sim.site.supplyRange(city);
        long availableGrain = (long) city.food - (long) (city.population - migrants) * SimRules.EXPAND_MIN_FOOD_DAYS
                - (long) migrants * SimRules.START_FOOD_DAYS;
        if (trace != null) trace.append(" 供给步数=").append(radius).append(" 可用航粮=").append(availableGrain);
        if (availableGrain < 2) return null;
        Point home = new Point(city.x, city.z);
        if (destination != null && distance(home, destination) > (long) radius * radius) return null;

        // 先限制码头搜索范围。没有现成码头的城市无需探索海岸与海域。
        var harbors = findHarbors(city, home, Math.min(radius, city.territoryRadius()));
        if (trace != null) trace.append(" 可用泊位=").append(harbors);
        if (harbors.isEmpty()) return null;

        var start = new State(home, SHORE);
        var queue = new ArrayDeque<Step>();
        var leastWater = new HashMap<State, Integer>();
        queue.add(new Step(start, null, 0, 0));
        leastWater.put(start, 0);
        int[] closest = trace == null ? null : new int[]{Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE};
        int loops = 0;
        while (!queue.isEmpty()) {
            Step step = queue.removeFirst();
            Point point = step.state().point();
            int phase = step.state().phase();
            if (closest != null && destination != null) {
                closest[phase] = Math.min(closest[phase], manhattan(point, destination));
            }
            if (phase == LANDED && (destination == null || destination.equals(point)) && landingOpen(city, point)
                    && (!homestead || suitable(point, migrants))) {
                List<Point> path = pathTo(step);
                if (new HashSet<>(path).size() == path.size() && !path.contains(home)) {
                    if (trace != null) trace.append(" 航线已找到，步数=").append(step.steps());
                    return new Voyage(new OrderedSite(city, point.x(), point.z(), path), wood, 2 * step.waterSteps());
                }
                loops++;
            }
            if (step.steps() == radius) continue;
            for (int i = 0; i < DX.length; i++) {
                Point next = new Point(point.x() + DX[i], point.z() + DZ[i]);
                if (distance(home, next) > (long) radius * radius || !inBoard(next)) continue;
                boolean water = water(next);
                int nextPhase = water ? WATER : phase == WATER ? LANDED : phase;
                int waterSteps = step.waterSteps() + (water ? 1 : 0);
                State nextState = new State(next, nextPhase);
                if (waterSteps >= leastWater.getOrDefault(nextState, Integer.MAX_VALUE)
                        || next.equals(home) || 2L * waterSteps > availableGrain
                        || destination != null && step.steps() + 1 + manhattan(next, destination) > radius
                        || water && phase != WATER && (phase == LANDED || !harbors.getOrDefault(point, List.of()).contains(next))
                        || !spaceOpen(city.polityId, next, water)) continue;
                leastWater.put(nextState, waterSteps);
                queue.addLast(new Step(nextState, step, step.steps() + 1, waterSteps));
            }
        }
        if (closest != null) trace.append(" 三段距落点最近格数（岸上、水上、上岸后）=")
                .append(java.util.Arrays.toString(closest)).append(" 被拒绝的回环航线=").append(loops);
        return null;
    }

    private Map<Point, List<Point>> findHarbors(City city, Point home, int radius) {
        var harbors = new HashMap<Point, List<Point>>();
        for (int z = Math.max(0, city.z - radius); z <= Math.min(sim.config.size() - 1, city.z + radius); z++) {
            for (int x = Math.max(0, city.x - radius); x <= Math.min(sim.config.size() - 1, city.x + radius); x++) {
                Point shore = new Point(x, z);
                if (distance(home, shore) > (long) radius * radius || !sim.site.isSiteLegal(x, z)) continue;
                for (int i = 0; i < DX.length; i++) {
                    Point water = new Point(x + DX[i], z + DZ[i]);
                    if (inBoard(water) && water(water) && sim.harbor.usable(city.id, x, z, water.x(), water.z())) {
                        harbors.computeIfAbsent(shore, ignored -> new ArrayList<>()).add(water);
                    }
                }
            }
        }
        return harbors;
    }

    private boolean landingOpen(City city, Point point) {
        int competing = sim.trialFrontier ? city.polityId : 0;
        return sim.site.colonyLandingOpen(point.x(), point.z(), 0, competing)
                && spaceOpen(city.polityId, point, false);
    }

    private boolean suitable(Point point, int migrants) {
        return sim.homestead != null && (sim.homeCenter == null || sim.homeCenter.suitable(point.x(), point.z(), migrants))
                && sim.homestead.suitable(point.x(), point.z(), migrants);
    }

    private static List<Point> pathTo(Step step) {
        var points = new ArrayList<Point>(step.steps());
        for (Step current = step; current.previous() != null; current = current.previous()) {
            points.add(current.state().point());
        }
        return List.copyOf(points.reversed());
    }

    Point next(Army army, ColonyExpedition expedition) {
        Point from = new Point(army.x, army.z);
        int i = expedition.voyage.indexOf(from);
        Point home = new Point(expedition.homeX, expedition.homeZ);
        if (i < 0 && !from.equals(home)) return null;
        int nextIndex = i + (expedition.returning ? -1 : 1);
        if (nextIndex >= expedition.voyage.size() || nextIndex < -1) return null;
        Point next = nextIndex == -1 ? home : expedition.voyage.get(nextIndex);
        boolean water = water(next);
        if (water && expedition.food == 0 || !spaceOpen(army.polityId, next, water)) return null;
        if (!expedition.returning && water && !water(from) && (sim.harbor == null
                || !sim.harbor.usable(army.homeCityId, from.x(), from.z(), next.x(), next.z()))) return null;
        return next;
    }

    boolean water(Point point) {
        return sim.config.terrain().isNavigableWater(point.x(), point.z());
    }

    private boolean spaceOpen(int polityId, Point point, boolean water) {
        if (!water && !sim.site.isSiteLegal(point.x(), point.z())
                || sim.site.foreignProtected(polityId, point.x(), point.z())) return false;
        var hazard = sim.hazard.settlementHazard(point.x(), point.z());
        return hazard == SimHazardRules.Kind.SAFE || water && hazard == SimHazardRules.Kind.WATER;
    }

    private boolean inBoard(Point point) {
        return point.x() >= 0 && point.z() >= 0 && point.x() < sim.config.size() && point.z() < sim.config.size();
    }

    private static long distance(Point a, Point b) {
        return SiteSelector.squaredDistance(a.x(), a.z(), b.x(), b.z());
    }

    private static int manhattan(Point a, Point b) {
        return Math.abs(a.x() - b.x()) + Math.abs(a.z() - b.z());
    }
}
