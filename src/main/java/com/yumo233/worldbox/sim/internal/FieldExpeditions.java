package com.yumo233.worldbox.sim.internal;

import java.util.ArrayDeque;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import com.yumo233.worldbox.sim.Army;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.FieldOrder;
import com.yumo233.worldbox.sim.FieldOrder.Mode;
import com.yumo233.worldbox.sim.FieldOrder.Report;
import com.yumo233.worldbox.sim.FieldOrder.State;
import com.yumo233.worldbox.sim.SimRules;
import com.yumo233.worldbox.sim.internal.SiteSelector.Point;

/** 野外队共用军队的日结和接敌，以陆路格和现场观测记录任务进度。 */
final class FieldExpeditions {
    private static final int PATROL_LEG = 4;

    private record Route(Point destination, ArrayDeque<Point> steps) {}

    private final SandboxSim sim;
    private final Map<Integer, Route> routes = new HashMap<>();
    private final Map<Integer, Report> finished = new LinkedHashMap<>();

    FieldExpeditions(SandboxSim sim) {
        this.sim = sim;
    }

    Report dispatch(int polityId, int cityId, Mode mode, int x, int z, int troops) {
        City home = sim.city(cityId);
        if (home == null || home.polityId != polityId || sim.state.pendingEliminations.containsKey(polityId)) {
            throw new IllegalArgumentException("只能从本国城市派出野外小队");
        }
        if (sim.state.ending != null || sim.relocating(home.id) || sim.expansion.newColonyMustMature(home)) {
            throw new IllegalArgumentException("这座城目前不能派兵");
        }
        if (mode == null || troops <= 0) {
            throw new IllegalArgumentException("请指定任务和正整数兵数");
        }
        int available = Math.min(sim.missions.dispatchable(home), home.troops / 2);
        if (troops > available) {
            throw new IllegalArgumentException("城 #" + cityId + " 目前最多可派 " + available + " 人，需保留守军");
        }
        if (sim.countArmiesFrom(cityId) >= SimRules.MAX_ARMIES_PER_CITY) {
            throw new IllegalArgumentException("城 #" + cityId + " 已达到在外军队上限");
        }
        if (sim.state.nextArmyId == Integer.MAX_VALUE) {
            throw new IllegalArgumentException("军队编号已经用尽");
        }
        Point target = new Point(x, z);
        if (!open(home.polityId, target) || cityAt(target)) {
            throw new IllegalArgumentException("野外任务的落点必须是棋盘内可通行的空地，且在别国保护范围外");
        }
        int range = sim.site.supplyRange(home);
        List<Point> path = sim.site.fieldRoute(home, range, home.x, home.z, target, false);
        if (path == null) {
            throw new IllegalArgumentException("出发城到指定落点没有可用陆路，或落点超出补给范围");
        }
        Point patrol = target;
        if (mode == Mode.PATROL) {
            if (path.size() > 1) {
                patrol = path.get(Math.max(0, path.size() - 1 - PATROL_LEG));
            } else {
                patrol = patrolNeighbor(home, range, target);
            }
        }
        Army army = new Army(sim.state.nextArmyId++, polityId, cityId, home.x, home.z, troops, 0);
        army.fieldOrder = new FieldOrder(mode, x, z, patrol.x(), patrol.z(), range, State.OUTBOUND, -1, null);
        army.marching = true;
        routes.put(army.id, new Route(target, new ArrayDeque<>(path)));
        sim.state.armies.put(army.id, army);
        home.troops -= troops;
        sim.roster.syncDuties(home);
        sim.recomputePolityTroops();
        return snapshot(army);
    }

    private Point patrolNeighbor(City home, int range, Point target) {
        return List.of(new Point(target.x() + 1, target.z()), new Point(target.x() - 1, target.z()),
                        new Point(target.x(), target.z() + 1), new Point(target.x(), target.z() - 1))
                .stream().filter(point -> open(home.polityId, point) && !cityAt(point)
                        && SiteSelector.squaredDistance(home.x, home.z, point.x(), point.z()) <= (long) range * range)
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("落点附近没有可巡逻的空地"));
    }

    Report recall(int polityId, int armyId) {
        if (sim.state.ending != null) {
            throw new IllegalArgumentException("本局已经结束");
        }
        if (armyId == 0) {
            var active = sim.state.armies.values().stream().filter(army -> owned(army, polityId)).limit(2).toList();
            if (active.size() != 1) {
                throw new IllegalArgumentException("请指定本国要撤回的野外小队编号");
            }
            armyId = active.getFirst().id;
        }
        Army army = sim.army(armyId);
        if (!owned(army, polityId)) {
            Report previous = finished.get(armyId);
            if (previous != null && previous.polityId() == polityId && previous.order().state() == State.RETURNED) {
                return previous;
            }
            throw new IllegalArgumentException("找不到可撤回的本国野外小队 #" + armyId);
        }
        City home = home(army);
        if (home == null) {
            throw new IllegalArgumentException("母城已失去，不能将这支小队撤回母城");
        }
        if (sim.relocating(home.id)) {
            throw new IllegalArgumentException("母城正在迁居，请等安顿后再撤回");
        }
        Point destination = new Point(home.x, home.z);
        List<Point> steps = route(army, home, destination, true);
        if (steps == null) {
            throw new IllegalArgumentException("小队目前没有可回母城的陆路");
        }
        sim.army.fronts.withdraw(army.id);
        army.fieldOrder = army.fieldOrder.withState(State.RETURNING);
        army.marching = true;
        routes.put(army.id, new Route(destination, new ArrayDeque<>(steps)));
        if (steps.isEmpty()) {
            arrive(army);
            sim.state.armies.remove(army.id);
            return finished.get(army.id);
        }
        return snapshot(army);
    }

    String report(int polityId, int armyId) {
        if (armyId == 0) {
            return savedReports().stream().filter(report -> report.polityId() == polityId)
                    .max(Comparator.comparingInt(Report::armyId)).map(Report::message)
                    .orElse("本国目前没有野外小队的回报。");
        }
        Army army = sim.army(armyId);
        if (owned(army, polityId)) {
            return snapshot(army).message();
        }
        Report previous = finished.get(armyId);
        if (previous != null && previous.polityId() == polityId) {
            return previous.message();
        }
        throw new IllegalArgumentException("找不到本国野外小队 #" + armyId + " 的回报");
    }

    Point nextStep(Army army) {
        City home = home(army);
        Point destination = destination(army, home);
        if (destination == null || at(army, destination)) {
            army.marching = false;
            return null;
        }
        Route route = routes.get(army.id);
        if (route != null && !route.steps().isEmpty() && at(army, route.steps().peekFirst())) {
            route.steps().removeFirst();
        }
        boolean withdrawing = army.fieldOrder.state() == State.RETURNING;
        if (route == null || !route.destination().equals(destination) || route.steps().isEmpty()
                || !stepOpen(army, route.steps().peekFirst(), withdrawing)) {
            List<Point> steps = route(army, home, destination, withdrawing);
            if (steps == null || steps.isEmpty()) {
                routes.remove(army.id);
                army.marching = false;
                return null;
            }
            route = new Route(destination, new ArrayDeque<>(steps));
            routes.put(army.id, route);
        }
        army.marching = true;
        return route.steps().peekFirst();
    }

    void arrive(Army army) {
        City home = home(army);
        Point destination = destination(army, home);
        if (destination == null || !at(army, destination) || !open(army.polityId, destination)) {
            return;
        }
        routes.remove(army.id);
        FieldOrder order = army.fieldOrder;
        switch (order.state()) {
            case OUTBOUND -> {
                State arrived = switch (order.mode()) {
                    case GARRISON -> State.GARRISONED;
                    case PATROL -> State.PATROL_OUT;
                    case SCOUT -> State.SCOUTED;
                };
                army.fieldOrder = order.withState(arrived);
                if (order.mode() != Mode.GARRISON) {
                    army.fieldOrder = army.fieldOrder.observed(sim.day(), sim.siteResourcesAt(army.x, army.z));
                }
                army.marching = order.mode() == Mode.PATROL;
            }
            case PATROL_OUT -> army.fieldOrder = order.withState(State.PATROL_BACK);
            case PATROL_BACK -> army.fieldOrder = order.withState(State.PATROL_OUT)
                    .observed(sim.day(), sim.siteResourcesAt(army.x, army.z));
            case RETURNING -> {
                home.troops = (int) Math.min(Integer.MAX_VALUE, (long) home.troops + army.strength);
                sim.roster.syncDuties(home);
                finish(army, State.RETURNED);
                army.strength = 0;
                sim.recomputePolityTroops();
            }
            default -> { }
        }
    }

    private Point destination(Army army, City home) {
        FieldOrder order = army.fieldOrder;
        if (home == null) {
            return null;
        }
        return switch (order.state()) {
            case OUTBOUND, PATROL_BACK -> new Point(order.targetX(), order.targetZ());
            case PATROL_OUT -> new Point(order.patrolX(), order.patrolZ());
            case RETURNING -> sim.relocating(home.id) ? null : new Point(home.x, home.z);
            default -> null;
        };
    }

    private List<Point> route(Army army, City home, Point destination, boolean withdrawing) {
        if (!open(army.polityId, destination)) {
            return null;
        }
        return sim.site.fieldRoute(home, army.fieldOrder.range(), army.x, army.z, destination, withdrawing);
    }

    private boolean stepOpen(Army army, Point point, boolean withdrawing) {
        return withdrawing ? sim.site.colonyEscapeStepOpen(army, point) : open(army.polityId, point);
    }

    private boolean cityAt(Point point) {
        return sim.state.cities.values().stream().anyMatch(city -> city.x == point.x() && city.z == point.z());
    }

    private boolean open(int polityId, Point point) {
        return sim.site.isSiteLegal(point.x(), point.z()) && !sim.site.foreignProtected(polityId, point.x(), point.z());
    }

    private static boolean at(Army army, Point point) {
        return army.x == point.x() && army.z == point.z();
    }

    private City home(Army army) {
        City home = sim.city(army.homeCityId);
        return home != null && home.polityId == army.polityId ? home : null;
    }

    private static boolean owned(Army army, int polityId) {
        return army != null && army.polityId == polityId && army.strength > 0 && army.fieldOrder != null;
    }

    private static Report snapshot(Army army) {
        return new Report(army.id, army.polityId, army.homeCityId, army.x, army.z, Math.max(0, army.strength),
                army.marching, army.fieldOrder);
    }

    void lost(Army army) {
        if (army.fieldOrder != null && army.fieldOrder.state().active()) {
            finish(army, State.LOST);
        }
    }

    private void finish(Army army, State state) {
        routes.remove(army.id);
        army.marching = false;
        army.fieldOrder = army.fieldOrder.withState(state);
        remember(snapshot(army));
    }

    private void remember(Report report) {
        finished.put(report.armyId(), report);
        if (finished.size() > FieldOrder.MAX_FINISHED) {
            finished.remove(finished.keySet().iterator().next());
        }
    }

    private void prune() {
        routes.keySet().retainAll(sim.state.armies.keySet());
        finished.values().removeIf(report -> sim.polity(report.polityId()) == null);
    }

    List<Report> savedReports() {
        prune();
        var reports = new java.util.ArrayList<>(finished.values());
        sim.state.armies.values().stream().filter(army -> army.fieldOrder != null && army.strength > 0)
                .map(FieldExpeditions::snapshot).forEach(reports::add);
        return reports;
    }

    void clear() {
        routes.clear();
        finished.clear();
    }

    void restore(List<Report> reports) {
        clear();
        if (reports == null) {
            return;
        }
        for (Report report : reports) {
            if (sim.polity(report.polityId()) == null || report.armyId() <= 0 || report.armyId() >= sim.state.nextArmyId) {
                continue;
            }
            Army army = sim.army(report.armyId());
            FieldOrder order = report.order();
            if (!order.state().active()) {
                if (army == null) remember(report);
            } else if (army != null && army.polityId == report.polityId() && army.homeCityId == report.homeCityId()
                    && !army.settling && army.targetCityId == 0 && order.range() > 0
                    && order.range() <= SandboxSim.MAX_SETTLE_DISTANCE * 3 / 2) {
                army.fieldOrder = order;
                army.marching = report.marching();
            }
        }
    }
}
