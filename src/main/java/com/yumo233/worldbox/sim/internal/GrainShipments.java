package com.yumo233.worldbox.sim.internal;

import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.SimRules;
import com.yumo233.worldbox.sim.internal.SiteSelector.Point;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 只管理实物模式下已经出库、仍在路上的粮。 */
final class GrainShipments {
    private static final int MAX_IN_TRANSIT = 4096; // SimStateRecord 在途粮运存档上限。
    private final Map<Integer, GrainShipment> inTransit = new LinkedHashMap<>();

    List<GrainShipment> snapshot() {
        return List.copyOf(inTransit.values());
    }

    void restore(List<GrainShipment> shipments) {
        clear();
        for (GrainShipment shipment : shipments) {
            if (shipment.amount() > 0) inTransit.putIfAbsent(shipment.sourceCityId(), shipment);
        }
    }

    void clear() {
        inTransit.clear();
    }

    boolean busy(City source) {
        return inTransit.containsKey(source.id);
    }

    boolean incoming(City target) {
        return inTransit.values().stream().anyMatch(load -> !load.returning()
                && load.targetCityId() == target.id && load.targetPolityId() == target.polityId);
    }

    boolean canDispatch(SandboxSim sim, City source, City target) {
        return inTransit.size() < MAX_IN_TRANSIT && source.id != target.id && !busy(source) && !incoming(target)
                && depot(sim, source.id, source.polityId) != null && depot(sim, target.id, target.polityId) != null
                && IntercityTraffic.route(sim, source.polityId, target.polityId,
                        IntercityTraffic.depotPoint(sim, source), IntercityTraffic.depotPoint(sim, target)) != null;
    }

    /** 调用者已选定可通行的路线及符合本城储备的数量。 */
    void dispatch(SandboxSim sim, City source, City target, int amount, boolean repayingHelp) {
        source.food -= amount;
        Point departure = IntercityTraffic.depotPoint(sim, source);
        inTransit.put(source.id, new GrainShipment(source.id, source.polityId, target.id, target.polityId,
                departure.x(), departure.z(), amount, false, repayingHelp));
        sim.frontierNotice(source.polityId, source.name + "已向" + target.name + "发出救济粮 " + amount + "，粮队在途。");
    }

    void advance(SandboxSim sim) {
        var convoy = inTransit.entrySet().iterator();
        while (convoy.hasNext()) {
            var entry = convoy.next();
            GrainShipment remaining = advance(sim, entry.getValue());
            if (remaining == null) convoy.remove();
            else entry.setValue(remaining);
        }
    }

    private static GrainShipment advance(SandboxSim sim, GrainShipment load) {
        if (sim.polity(load.sourcePolityId()) == null) return null;
        Point current = new Point(load.currentX(), load.currentZ());
        if (load.returning()) return returnCargo(sim, load, current);

        City target = depot(sim, load.targetCityId(), load.targetPolityId());
        boolean foreign = load.sourcePolityId() != load.targetPolityId();
        List<Point> route = target != null && (!foreign || sim.diplomacy().canDeliverRelief(sim, load))
                ? IntercityTraffic.route(sim, load.sourcePolityId(), load.targetPolityId(), current,
                        IntercityTraffic.depotPoint(sim, target)) : null;
        if (route == null) {
            sim.frontierNotice(load.sourcePolityId(), "救济粮 " + load.amount() + " 无法送达，粮队开始返程。");
            return returnCargo(sim, load.moveTo(current, load.amount(), true), current);
        }
        int steps = IntercityTraffic.travelSteps(sim, route, sim.marchSpeed());
        if (steps < route.size()) return travel(load, route, steps);

        int delivered = unload(target, load.amount());
        if (delivered > 0) {
            if (foreign) sim.diplomacy().recordReliefArrival(sim, load, target, delivered);
            else sim.frontierNotice(target.polityId, target.name + "收到救济粮 " + delivered + "。");
        }
        int remaining = load.amount() - delivered;
        if (remaining == 0) return null;
        sim.frontierNotice(load.sourcePolityId(), target.name + "粮仓已满，余粮 " + remaining + " 随队返程。");
        return load.moveTo(IntercityTraffic.depotPoint(sim, target), remaining, true);
    }

    private static GrainShipment returnCargo(SandboxSim sim, GrainShipment load, Point current) {
        City home = depot(sim, load.sourceCityId(), load.sourcePolityId());
        List<Point> route = home == null ? null : IntercityTraffic.route(sim, load.sourcePolityId(), 0, current,
                IntercityTraffic.depotPoint(sim, home));
        if (route == null) {
            // 原粮仓易主、撤离或道路中断时，就近找仍可抵达的同国粮仓。
            List<City> alternatives = sim.cities().stream()
                    .filter(city -> city.id != load.sourceCityId() && city.polityId == load.sourcePolityId()
                            && city.population > 0 && !sim.relocating(city.id))
                    .sorted(Comparator.<City>comparingLong(city ->
                            SiteSelector.squaredDistance(city.x, city.z, current.x(), current.z()))
                            .thenComparingInt(city -> city.id)).toList();
            for (City alternative : alternatives) {
                route = IntercityTraffic.route(sim, load.sourcePolityId(), 0, current,
                        IntercityTraffic.depotPoint(sim, alternative));
                if (route != null) {
                    home = alternative;
                    break;
                }
            }
        }
        if (route == null) return load;
        int steps = IntercityTraffic.travelSteps(sim, route, sim.marchSpeed());
        if (steps < route.size()) return travel(load, route, steps);
        int remaining = load.amount() - unload(home, load.amount());
        return remaining == 0 ? null : load.moveTo(IntercityTraffic.depotPoint(sim, home), remaining, true);
    }

    private static GrainShipment travel(GrainShipment load, List<Point> route, int steps) {
        return load.moveTo(route.get(steps - 1), load.amount(), load.returning());
    }

    private static City depot(SandboxSim sim, int cityId, int owner) {
        City city = sim.city(cityId);
        return city != null && city.polityId == owner && city.population > 0 && !sim.relocating(cityId) ? city : null;
    }

    private static int unload(City city, int amount) {
        long capacity = Math.min(Integer.MAX_VALUE, (long) city.population * SimRules.FOOD_STORE_MAX_DAYS);
        int delivered = (int) Math.min(amount, Math.max(0, capacity - city.food));
        city.food += delivered;
        return delivered;
    }
}
