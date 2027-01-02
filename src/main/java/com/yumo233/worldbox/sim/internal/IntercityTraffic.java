package com.yumo233.worldbox.sim.internal;

import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.SimHazardRules;
import com.yumo233.worldbox.sim.internal.SiteSelector.Point;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.function.BiPredicate;
import java.util.function.Function;
import java.util.function.Predicate;

/** 同国粮运的路网端口。模拟只读当下可通行的实物路面。 */
public final class IntercityTraffic {
    private static final Map<SandboxSim, Network> NETWORKS = new WeakHashMap<>();
    private static final int MAX_DISTANCE = 192;
    private static final int MAX_CONNECTIONS = 128;

    private IntercityTraffic() {}

    public record Cell(int x, int z) {
        public int distance(Cell other) {
            return Math.abs(x - other.x) + Math.abs(z - other.z);
        }

        Point point() { return new Point(x, z); }
    }

    public record Depot(int cityId, Cell center) {
        static Depot of(City city) { return new Depot(city.id, new Cell(city.x, city.z)); }

        boolean matches(City city, int owner) {
            return city != null && city.population > 0 && city.polityId == owner
                    && city.x == center.x && city.z == center.z;
        }
    }

    public record Link(int polityId, Depot first, Depot second) {
        static Link of(City source, City target) {
            return new Link(source.polityId, Depot.of(source.id < target.id ? source : target),
                    Depot.of(source.id < target.id ? target : source));
        }

        public boolean valid(SandboxSim sim) {
            return first.matches(sim.city(first.cityId), polityId) && second.matches(sim.city(second.cityId), polityId)
                    && !sim.relocating(first.cityId) && !sim.relocating(second.cityId);
        }
    }

    public record Demand(Link link, int payerId, long amount) {}

    private record Donor(City city, long surplus) {}

    private record Region(int owner, int x, int z) {
        static Region of(City city) {
            return new Region(city.polityId, city.x / MAX_DISTANCE, city.z / MAX_DISTANCE);
        }
    }

    /** 该城有未满足的口粮需求，或同国粮队已经出库。 */
    public static List<Demand> demands(SandboxSim sim) {
        Map<Link, Demand> demands = new LinkedHashMap<>();
        GrainShipments shipments = sim.diplomacy().grainShipments;
        for (GrainShipment shipment : shipments.snapshot()) {
            City source = sim.city(shipment.sourceCityId());
            City target = sim.city(shipment.targetCityId());
            if (shipment.returning() || shipment.sourcePolityId() != shipment.targetPolityId()
                    || source == null || source.polityId != shipment.sourcePolityId()
                    || !eligible(sim, source, target)) continue;
            Link link = Link.of(source, target);
            demands.put(link, new Demand(link, source.id, shipment.amount()));
        }
        List<City> available = sim.cities().stream().filter(city -> city.population > 0 && !sim.relocating(city.id))
                .toList();
        Map<Region, List<Donor>> donors = donors(sim, shipments, available);
        for (City target : available) {
            long need = CityGrowth.seedReserve(target.population) - target.food;
            if (need <= 0 || shipments.incoming(target)) continue;
            Donor source = closestDonor(sim, target, donors);
            if (source != null) {
                Link link = Link.of(source.city, target);
                demands.putIfAbsent(link, new Demand(link, source.city.id, Math.min(need, source.surplus)));
            }
        }
        return demands.values().stream().sorted(Comparator.comparingLong(Demand::amount).reversed()
                .thenComparingInt(Demand::payerId).thenComparingInt(demand -> demand.link.first.cityId)
                .thenComparingInt(demand -> demand.link.second.cityId)).toList();
    }

    private static boolean eligible(SandboxSim sim, City source, City target) {
        return target != null && source.id != target.id && source.polityId == target.polityId
                && source.population > 0 && target.population > 0
                && !sim.relocating(source.id) && !sim.relocating(target.id)
                && Math.abs(source.x - target.x) + Math.abs(source.z - target.z) <= MAX_DISTANCE;
    }

    private static Map<Region, List<Donor>> donors(SandboxSim sim, GrainShipments shipments, List<City> available) {
        Set<Integer> atWar = new HashSet<>();
        for (var war : sim.wars()) {
            atWar.add(war.polityA());
            atWar.add(war.polityB());
        }
        Map<Region, List<Donor>> donors = new HashMap<>();
        for (City city : available) {
            if (shipments.busy(city) || sim.polity(city.polityId) == null) continue;
            int reserveDays = GrainRelief.reserveDays(new DayLedger.Harvest(city, 0, atWar.contains(city.polityId),
                    null, 0, 0, city.population, null));
            long spare = (long) city.food - (long) city.population * reserveDays;
            if (spare <= 0) continue;
            donors.computeIfAbsent(Region.of(city), ignored -> new ArrayList<>())
                    .add(new Donor(city, Math.min(spare, city.population)));
        }
        return donors;
    }

    private static Donor closestDonor(SandboxSim sim, City target, Map<Region, List<Donor>> donors) {
        Region region = Region.of(target);
        Comparator<Donor> nearest = Comparator.<Donor>comparingLong(donor ->
                SiteSelector.squaredDistance(donor.city.x, donor.city.z, target.x, target.z))
                .thenComparingInt(donor -> donor.city.id);
        Donor best = null;
        for (int x = region.x - 1; x <= region.x + 1; x++) {
            for (int z = region.z - 1; z <= region.z + 1; z++) {
                for (Donor donor : donors.getOrDefault(new Region(region.owner, x, z), List.of())) {
                    if (eligible(sim, donor.city, target) && (best == null || nearest.compare(donor, best) < 0)) best = donor;
                }
            }
        }
        return best;
    }

    public static boolean foreignProtected(SandboxSim sim, int polityId, Cell cell) {
        return sim.site.foreignProtected(polityId, cell.x, cell.z);
    }

    private static boolean safeOnDeck(SandboxSim sim, Cell cell) {
        SimHazardRules.Kind hazard = sim.hazard.settlementHazard(cell.x, cell.z);
        // 物理路面另行核验，深水可以在完好的桥板下面。
        return hazard == SimHazardRules.Kind.SAFE || hazard == SimHazardRules.Kind.WATER;
    }

    public static boolean canSurvey(SandboxSim sim, Link link, Cell cell) {
        return safeOnDeck(sim, cell) && !foreignProtected(sim, link.polityId, cell);
    }

    public static Network attach(SandboxSim sim, Predicate<Cell> paved) {
        return attach(sim, paved, (link, cell) -> false);
    }

    public static Network attach(SandboxSim sim, Predicate<Cell> paved, BiPredicate<Link, Cell> approach) {
        return attach(sim, paved, approach, (from, to) -> true);
    }

    public static Network attach(SandboxSim sim, Predicate<Cell> paved, BiPredicate<Link, Cell> approach,
                                 BiPredicate<Cell, Cell> walkableStep) {
        return attach(sim, paved, approach, walkableStep, city -> new Cell(city.x, city.z));
    }

    public static Network attach(SandboxSim sim, Predicate<Cell> paved, BiPredicate<Link, Cell> approach,
                                 BiPredicate<Cell, Cell> walkableStep, Function<City, Cell> depotCell) {
        Network network = new Network(paved, approach, walkableStep, depotCell);
        NETWORKS.put(sim, network);
        return network;
    }

    public static void detach(SandboxSim sim) {
        NETWORKS.remove(sim);
    }

    public static final class Network {
        private final Predicate<Cell> paved;
        private final BiPredicate<Link, Cell> approach;
        private final BiPredicate<Cell, Cell> walkableStep;
        private final Function<City, Cell> depotCell;
        private final LinkedHashMap<Link, List<Cell>> connections = new LinkedHashMap<>();

        private Network(Predicate<Cell> paved, BiPredicate<Link, Cell> approach, BiPredicate<Cell, Cell> walkableStep,
                        Function<City, Cell> depotCell) {
            this.paved = paved;
            this.approach = approach;
            this.walkableStep = walkableStep;
            this.depotCell = depotCell;
        }

        /** 两端为已可走的城市街口，中间为实物路面。 */
        public void opened(Link link, List<Cell> road) {
            if (road.size() < 3) return;
            for (int i = 1; i < road.size(); i++) {
                if (road.get(i - 1).distance(road.get(i)) != 1) return;
            }
            connections.put(link, List.copyOf(road));
            if (connections.size() > MAX_CONNECTIONS) connections.pollFirstEntry();
        }

        public void closed(Link link) { connections.remove(link); }

        public boolean connected(SandboxSim sim, Link link) {
            List<Cell> road = connections.get(link);
            return road != null && usable(sim, link, road);
        }

        private boolean usable(SandboxSim sim, Link link, List<Cell> road) {
            return link.valid(sim) && usableFrom(sim, link, road, 0);
        }

        private boolean usableFrom(SandboxSim sim, Link link, List<Cell> road, int start) {
            for (int i = start; i < road.size(); i++) {
                Cell cell = road.get(i);
                if (!canSurvey(sim, link, cell) || !paved.test(cell) && !approach.test(link, cell)
                        || i > start && !walkableStep.test(road.get(i - 1), cell)) return false;
            }
            return true;
        }
    }

    static Point depotPoint(SandboxSim sim, City city) {
        Network network = NETWORKS.get(sim);
        return network == null ? new Point(city.x, city.z) : network.depotCell.apply(city).point();
    }

    static List<Point> route(SandboxSim sim, int owner, int receiver, Point current, Point destination) {
        Network network = NETWORKS.get(sim);
        Cell origin = new Cell(current.x(), current.z());
        boolean onRoad = false;
        List<Point> best = null;
        if (network != null && (receiver == owner || receiver == 0)) {
            for (var entry : network.connections.entrySet()) {
                Link link = entry.getKey();
                if (link.polityId != owner || !link.valid(sim)) continue;
                boolean towardFirst = destination.equals(depotPoint(sim, sim.city(link.first.cityId)));
                if (!towardFirst && !destination.equals(depotPoint(sim, sim.city(link.second.cityId)))) continue;
                List<Cell> road = towardFirst ? entry.getValue().reversed() : entry.getValue();
                onRoad |= road.contains(origin);
                List<Point> candidate = viaRoad(sim, owner, receiver, current, destination, road, network, link);
                if (candidate != null && (best == null || cost(network, candidate) < cost(network, best))) best = candidate;
            }
        }
        List<Point> land = sim.site.grainRoute(owner, receiver, current, destination);
        // 陆路搜索允许从危险格撤出。粮队从桥上改走陆路时仍要能迈到第一格，
        // 前进时脚下的桥板也必须还在。
        if (land != null && !land.isEmpty() && onRoad && !sim.site.isSiteLegal(origin.x, origin.z)) {
            Point first = land.getFirst();
            if (receiver != 0 && !network.paved.test(origin)
                    || !network.walkableStep.test(origin, new Cell(first.x(), first.z()))) land = null;
        }
        if (land == null) return best;
        if (best == null) return land;
        return cost(network, best) <= cost(network, land) ? best : land;
    }

    private static List<Point> viaRoad(SandboxSim sim, int owner, int receiver, Point current, Point destination,
                                       List<Cell> road, Network network, Link link) {
        Cell origin = new Cell(current.x(), current.z());
        Cell entry = road.getFirst();
        int start = road.indexOf(origin);
        List<Point> approach = List.of();
        if (start < 0) {
            // 已经到终点城街口一侧的粮队直接走原陆路，免得回头兜路。
            if (origin.distance(entry) >= origin.distance(road.getLast())) return null;
            approach = sim.site.grainRoute(owner, receiver, current, entry.point());
            if (approach == null) return null;
            start = 0;
        }
        if (!network.usableFrom(sim, link, road, start)) return null;
        List<Point> exit = sim.site.grainRoute(owner, receiver, road.getLast().point(), destination);
        if (exit == null) return null;
        List<Point> route = new ArrayList<>(approach);
        for (int i = start + 1; i < road.size(); i++) route.add(road.get(i).point());
        route.addAll(exit);
        return route;
    }

    private static long cost(Network network, List<Point> path) {
        long cost = 0;
        for (Point point : path) cost += stepCost(network, point);
        return cost;
    }

    static int travelSteps(SandboxSim sim, List<Point> route, int speed) {
        Network network = NETWORKS.get(sim);
        if (network == null) return Math.min(speed, route.size());
        long budget = 2L * speed;
        int steps = 0;
        while (steps < route.size() && budget >= 1) {
            int cost = stepCost(network, route.get(steps));
            if (cost > budget) break;
            budget -= cost;
            steps++;
        }
        return steps;
    }

    private static int stepCost(Network network, Point point) {
        return network.paved.test(new Cell(point.x(), point.z())) ? 1 : 2;
    }
}
