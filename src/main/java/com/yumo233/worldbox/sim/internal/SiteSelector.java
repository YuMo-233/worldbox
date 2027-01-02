package com.yumo233.worldbox.sim.internal;

import com.yumo233.worldbox.sim.ColonySurvey;
import com.yumo233.worldbox.sim.WoodlandSite;

import com.yumo233.worldbox.sim.internal.SandboxSim.ColonyChoice;
import com.yumo233.worldbox.sim.internal.SandboxSim.ColonyTarget;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.Polity;
import com.yumo233.worldbox.sim.SimEvent;
import com.yumo233.worldbox.sim.SimEventKind;
import com.yumo233.worldbox.sim.SimRules;
import com.yumo233.worldbox.sim.SimHazardRules;
import com.yumo233.worldbox.sim.Army;
import com.yumo233.worldbox.sim.CityPolicy;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;

/**
 * 殖民落点（item 210）：落点登记、合法性判据、自动选点与建城（ADR 0028 S6）。
 *
 * <p>整段从 {@link SandboxSim} 机械搬出：落点登记与拒绝原因、落点与自动选点共用的同一套判据、
 * 以及按判据建城。{@link SandboxSim} 保留同名签名做一行委托，行为不变。</p>
 */
final class SiteSelector {
    static final int COLONY_SEARCH_RADIUS = 8;
    private static final int ALTERNATIVE_SITE_LIMIT = 3;
    private static final int[] STEP_X = {1, -1, 0, 0};
    private static final int[] STEP_Z = {0, 0, 1, -1};

    private final SandboxSim sim;
    private final SimState state;
    private final SimConfig config;

    SiteSelector(SandboxSim sim) {
        this.sim = sim;
        this.state = sim.state;
        this.config = sim.config;
    }

    /**
     * 一次分城选址的结果：坐标 + 这一点是怎么选出来的。
     *
     * <p>{@code site} 沿用 {@code {x, z}} 二元数组，和 {@link #findExpansionSite(City)} 同一个形状。</p>
     */
    record SiteChoice(int[] site, ColonyChoice source) {
    }

    /**
     * 指定下一座新城的落点（item 210 A 方案）。
     *
     * <p>只接受棋盘内的坐标；地形能不能建、离别的城够不够远、在不在分城半径内，都在<b>真的分城那一步</b>
     * 再判 —— 判不过就退回自动选点，绝不因此卡住分城（见 {@link SandboxSim#updateExpansion()}）。</p>
     *
     * @throws IllegalArgumentException 坐标出界 / 王国不存在
     */
    void setColonyTarget(int polityId, int x, int z) {
        if (this.state.polities.get(polityId) == null) {
            throw new IllegalArgumentException("王国 #" + polityId + " 不存在");
        }
        if (x < 0 || z < 0 || x >= this.config.size() || z >= this.config.size()) {
            throw new IllegalArgumentException("落点 " + x + "," + z + " 超出沙盘范围 0.." + (this.config.size() - 1));
        }
        this.state.colonyTargets.remove(polityId);
        this.state.colonyTargets.put(polityId, new ColonyTarget(polityId, x, z, this.state.day));
    }

    /** 取消落点。没有落点时调用是空操作。 */
    void clearColonyTarget() {
        this.state.colonyTargets.pollLastEntry();
    }

    /** 当前落点；没有返回 {@code null}。 */
    ColonyTarget colonyTarget() {
        var latest = this.state.colonyTargets.lastEntry();
        return latest == null ? null : latest.getValue();
    }

    /** 上一次分城的选点来源（{@link ColonyChoice#NONE} = 还没分过城）。 */
    ColonyChoice lastExpansionChoice() {
        return this.state.lastExpansionChoice;
    }

    /** 上一次落点被拒的原因；没被拒过 / 已经成功用掉过 = 空串。 */
    String lastColonyReject() {
        return this.state.lastColonyReject;
    }

    /** 上一次落点被拒是第几天；0 = 没被拒过。 */
    long lastColonyRejectDay() {
        return this.state.lastColonyRejectDay;
    }

    /**
     * 这个落点现在合不合法。{@code null} = 合法。
     *
     * <p>判据和自动选点完全同一套（{@link #isSiteLegal} / {@link #tooCloseToOtherCity} /
     * 分城半径），所以「玩家点的地方」与「自动能找的地方」共用一条规则，不会出现两套口径。</p>
     */
    String colonyRejectReason(City city, int x, int z) {
        if (x < 0 || z < 0 || x >= this.config.size() || z >= this.config.size()) {
            return "(" + x + "," + z + ") 超出沙盘 " + this.config.size() + "×" + this.config.size();
        }
        if (!this.config.terrain().isSettleable(x, z)) {
            return "(" + x + "," + z + ") 地形不可建城（水 / 坡太陡）";
        }
        if (tooCloseToOtherCity(x, z) || colonySiteReserved(x, z, 0)) {
            return "(" + x + "," + z + ") 离已有城太近（要求 ≥ " + this.state.settleMinDistance + " 格）";
        }
        int maxRadius = expansionRadius(city);
        if (maxRadius <= 0
                || squaredDistance(x, z, city.x, city.z) > (long) maxRadius * maxRadius) {
            return "(" + x + "," + z + ") 在城 #" + city.id + " 的分城半径外（上限 " + maxRadius + " 格）";
        }
        return null;
    }

    /**
     * 给这座城挑这次分城的地点：有落点且落点合法就用落点，否则退回自动选点。
     *
     * <p>规则只有这一份：落点与自动选点共用 {@link #colonyRejectReason} / {@link #findExpansionSite}
     * 里的同一套判据。落点非法时<b>不返回 null</b>（那样会卡住分城），而是记下原因再走自动选点。</p>
     *
     * @return 选好的点与来源；连自动选点也找不到合法位置时返回 {@code null}
     */
    SiteChoice chooseExpansionSite(City city) {
        ColonyTarget target = this.state.colonyTargets.get(city.polityId);
        if (target != null) {
            String reject = colonyRejectReason(city, target.x(), target.z());
            if (reject == null) {
                return new SiteChoice(new int[]{target.x(), target.z()}, ColonyChoice.COLONY);
            }
            // 落点非法：记下原因供 /worldbox sim colony 读，然后照旧自动选点 —— 分城不许因此卡住。
            this.state.lastColonyReject = reject;
            this.state.lastColonyRejectDay = this.state.day;
            int[] fallback = findExpansionSite(city);
            return fallback == null ? null : new SiteChoice(fallback, ColonyChoice.AUTO);
        }
        int[] auto = findExpansionSite(city);
        return auto == null ? null : new SiteChoice(auto, ColonyChoice.AUTO);
    }

    record OrderedSite(City source, int x, int z, List<Point> route) {}

    record Point(int x, int z) {}

    OrderedSite findAutomaticColonySite(City city) {
        int range = supplyRange(city);
        LandAccess access = landAccess(city.polityId, city.x, city.z, range, city.x, city.z, range);
        Point chosen = null;
        long best = Long.MAX_VALUE;
        long minimum = (long) this.state.settleMinDistance * this.state.settleMinDistance;
        for (int i = access.reachable.nextSetBit(0); i >= 0; i = access.reachable.nextSetBit(i + 1)) {
            Point point = access.pointAt(i);
            long distance = squaredDistance(city.x, city.z, point.x(), point.z());
            if (distance >= minimum && distance < best && colonyLandingOpen(point.x(), point.z(), 0)) {
                chosen = point;
                best = distance;
            }
        }
        return chosen == null ? null : new OrderedSite(city, chosen.x(), chosen.z(), access.pathTo(chosen));
    }

    private record FarmlandCandidate(Point point, double fertility, long distance) {}

    OrderedSite findFarmlandColonySite(City city, int migrants) {
        int range = supplyRange(city);
        LandAccess access = landAccess(city.polityId, city.x, city.z, range, city.x, city.z, range);
        long minimum = (long) state.settleMinDistance * state.settleMinDistance;
        Comparator<FarmlandCandidate> preferred = Comparator.<FarmlandCandidate, Boolean>comparing(candidate -> candidate.fertility() <= 1.0)
                .thenComparingLong(FarmlandCandidate::distance)
                .thenComparing(Comparator.comparingDouble(FarmlandCandidate::fertility).reversed())
                .thenComparingInt(candidate -> candidate.point().z()).thenComparingInt(candidate -> candidate.point().x());
        // 真实农田布局试算较重，沿用自发迁居只查少量候选点的做法。
        int checks = sim.homestead == null ? 1 : 8;
        var candidates = new PriorityQueue<FarmlandCandidate>(checks, preferred.reversed());
        for (int i = access.reachable.nextSetBit(0); i >= 0; i = access.reachable.nextSetBit(i + 1)) {
            Point point = access.pointAt(i);
            int x = point.x(), z = point.z();
            long distance = squaredDistance(city.x, city.z, x, z);
            if (distance < minimum || !colonyLandingOpen(x, z, 0) || foreignProtected(city.polityId, x, z)) continue;
            double fertility = sim.foodYieldAt(x, z);
            if (!Double.isFinite(fertility) || (sim.homestead == null && fertility <= 1.0)) continue;
            var candidate = new FarmlandCandidate(point, fertility, distance);
            if (candidates.size() == checks) {
                if (preferred.compare(candidate, candidates.element()) >= 0) continue;
                candidates.remove();
            }
            candidates.add(candidate);
        }
        for (var candidate : candidates.stream().sorted(preferred).toList()) {
            Point point = candidate.point();
            if (sim.homestead == null || sim.homestead.suitable(point.x(), point.z(), migrants)) {
                return new OrderedSite(city, point.x(), point.z(), access.pathTo(point));
            }
        }
        return null;
    }

    List<OrderedSite> surveyCandidates(City city, ColonySurvey.Preference preference) {
        LandAccess access = colonySurveyAccess(city, null);
        Comparator<Point> nearest = Comparator.comparingLong((Point point) ->
                squaredDistance(city.x, city.z, point.x(), point.z()))
                .thenComparingInt(Point::z).thenComparingInt(Point::x);
        int limit = ColonySurvey.CANDIDATE_LIMIT;
        PriorityQueue<Point> best = new PriorityQueue<>(limit, nearest.reversed());
        long minimum = (long) state.settleMinDistance * state.settleMinDistance;
        for (int i = access.reachable.nextSetBit(0); i >= 0; i = access.reachable.nextSetBit(i + 1)) {
            Point point = access.pointAt(i);
            int x = point.x();
            int z = point.z();
            if (squaredDistance(city.x, city.z, x, z) < minimum
                    || preference == ColonySurvey.Preference.EAST && x <= city.x
                    || best.size() == limit && nearest.compare(point, best.element()) >= 0
                    || !exactLandingOpen(city, point)
                    || preference == ColonySurvey.Preference.WOODLAND
                    && !config.terrain().siteResources(x, z).hasAbundantWoodland()) {
                continue;
            }
            if (best.size() == limit) best.remove();
            best.add(point);
        }
        return best.stream().sorted(nearest)
                .map(point -> new OrderedSite(city, point.x(), point.z(), access.pathTo(point))).toList();
    }

    List<OrderedSite> surveyArea(City city, int minX, int minZ, int maxX, int maxZ) {
        LandAccess access = colonySurveyAccess(city, null);
        record Landing(Point point, int steps) {}
        Comparator<Landing> nearest = Comparator.comparingInt(Landing::steps)
                .thenComparingInt(landing -> landing.point().z())
                .thenComparingInt(landing -> landing.point().x());
        int limit = ColonySurvey.CANDIDATE_LIMIT;
        var best = new PriorityQueue<Landing>(limit, nearest.reversed());
        for (int i = access.reachable().nextSetBit(0); i >= 0; i = access.reachable().nextSetBit(i + 1)) {
            Point point = access.pointAt(i);
            int x = point.x(), z = point.z();
            if (x < minX || x > maxX || z < minZ || z > maxZ
                    || best.size() == limit && Math.abs(x - city.x) + Math.abs(z - city.z) > best.element().steps()
                    || !exactLandingOpen(city, point)) continue;
            var landing = new Landing(point, access.stepsTo(i));
            if (best.size() == limit) {
                if (nearest.compare(landing, best.element()) >= 0) continue;
                best.remove();
            }
            best.add(landing);
        }
        return best.stream().sorted(nearest).map(Landing::point)
                .map(point -> new OrderedSite(city, point.x(), point.z(), access.pathTo(point))).toList();
    }

    OrderedSite findExactColonySite(City city, int x, int z) {
        Point point = new Point(x, z);
        if (!exactLandingOpen(city, point)) return null;
        int range = supplyRange(city);
        if (squaredDistance(city.x, city.z, x, z) > (long) range * range) return null;
        LandAccess access = colonySurveyAccess(city, point);
        return access.reaches(point) ? new OrderedSite(city, x, z, access.pathTo(point)) : null;
    }

    private boolean exactLandingOpen(City city, Point point) {
        int competingPolityId = sim.trialFrontier ? city.polityId : 0;
        return colonyLandingOpen(point.x(), point.z(), 0, competingPolityId)
                && !foreignProtected(city.polityId, point.x(), point.z())
                && (!sim.trialFrontier || Homestead.safeAt(sim, point.x(), point.z()));
    }

    LandAccess colonySurveyAccess(City city, Point target) {
        int range = supplyRange(city);
        return landAccess(city.polityId, city.x, city.z, range, city.x, city.z, range,
                sim.trialFrontier ? LandSearch.REFUGE : LandSearch.ROUTE, target);
    }

    /** 优先精确落点，其次选八格内最近的点。可抵达同一落点时，从陆路最短的母城出发。 */
    OrderedSite findOrderedSite(List<City> sources, int x, int z) {
        return findOrderedSite(sources, x, z, 0);
    }

    OrderedSite findOrderedSite(List<City> sources, int x, int z, int competingPolityId) {
        List<Point> nearby = new ArrayList<>();
        for (int dz = -COLONY_SEARCH_RADIUS; dz <= COLONY_SEARCH_RADIUS; dz++) {
            for (int dx = -COLONY_SEARCH_RADIUS; dx <= COLONY_SEARCH_RADIUS; dx++) {
                if (dx * dx + dz * dz <= COLONY_SEARCH_RADIUS * COLONY_SEARCH_RADIUS
                        && colonyLandingOpen(x + dx, z + dz, 0, competingPolityId)) {
                    nearby.add(new Point(x + dx, z + dz));
                }
            }
        }
        nearby.sort(Comparator.comparingLong(point -> squaredDistance(x, z, point.x(), point.z())));
        Map<Integer, LandAccess> routes = new HashMap<>();
        for (Point point : nearby) {
            OrderedSite closest = null;
            for (City source : sources) {
                int radius = supplyRange(source);
                if (squaredDistance(point.x(), point.z(), source.x, source.z) > (long) radius * radius) {
                    continue;
                }
                LandAccess access = routes.computeIfAbsent(source.id, ignored ->
                        landAccess(source.polityId, source.x, source.z, radius, source.x, source.z, radius));
                if (!access.reaches(point)) {
                    continue;
                }
                List<Point> path = access.pathTo(point);
                if (closest == null || path.size() < closest.route().size()
                        || path.size() == closest.route().size() && source.id < closest.source().id) {
                    closest = new OrderedSite(source, point.x(), point.z(), path);
                }
            }
            if (closest != null) {
                return closest;
            }
        }
        return null;
    }

    boolean colonyLandingOpen(int x, int z, int exceptArmyId) {
        return colonyLandingOpen(x, z, exceptArmyId, 0);
    }

    boolean colonyLandingOpen(int x, int z, int exceptArmyId, int competingPolityId) {
        return isSiteLegal(x, z) && !tooCloseToOtherCity(x, z)
                && !colonySiteReserved(x, z, exceptArmyId, competingPolityId);
    }

    /** 旧城会搬走，只有其他在册城市、敌境和正在赶来的开拓队挡住新址。 */
    boolean refugeLandingOpen(City origin, Point point) {
        int x = point.x();
        int z = point.z();
        if (!isSiteLegal(x, z) || foreignProtected(origin.polityId, x, z)
                || sim.hazard.hazardAt(x, z) != SimHazardRules.Kind.SAFE
                || colonySiteReserved(x, z, 0)) return false;
        long spacing = state.settleMinDistance;
        for (City other : state.cities.values()) {
            if (other.id != origin.id && squaredDistance(x, z, other.x, other.z) < spacing * spacing) return false;
        }
        return true;
    }

    private boolean colonySiteReserved(int x, int z, int exceptArmyId) {
        return colonySiteReserved(x, z, exceptArmyId, 0);
    }

    private boolean colonySiteReserved(int x, int z, int exceptArmyId, int competingPolityId) {
        long minimum = (long) this.state.settleMinDistance * this.state.settleMinDistance;
        return this.state.colonyExpeditions.entrySet().stream().anyMatch(entry -> {
            ColonyExpedition expedition = entry.getValue();
            if (entry.getKey() == exceptArmyId || expedition.returning
                    || sim.trialFrontier && expedition.waitMillis > 0) {
                return false;
            }
            if (sim.trialFrontier && competingPolityId > 0) {
                Army other = this.state.armies.get(entry.getKey());
                if (other != null && other.polityId != competingPolityId) {
                    return false;
                }
            }
            return squaredDistance(x, z, expedition.siteX, expedition.siteZ) < minimum;
        });
    }

    boolean cityClosesColonySite(City city, int polityId, int x, int z) {
        int spacing = this.state.settleMinDistance;
        return squaredDistance(city.x, city.z, x, z) < (long) spacing * spacing
                || city.polityId != polityId && withinForeignProtection(city, x, z);
    }

    boolean foreignProtected(int polityId, int x, int z) {
        for (City city : this.state.cities.values()) {
            if (city.polityId != polityId && withinForeignProtection(city, x, z)) {
                return true;
            }
        }
        return false;
    }

    private boolean withinForeignProtection(City city, int x, int z) {
        int radius = Math.max(city.territoryRadius(), this.state.settleMinDistance);
        return squaredDistance(city.x, city.z, x, z) < (long) radius * radius;
    }

    int supplyRange(City city) {
        int spacing = this.state.settleMinDistance;
        int local = Math.max(spacing, Math.min(spacing + spacing / 2, this.config.size() / 2));
        return Math.min(expansionRadius(city), local);
    }

    List<Point> colonyRouteFrom(Army army, ColonyExpedition expedition) {
        int maxSteps = sim.trialFrontier ? Integer.MAX_VALUE : expedition.remainingSteps;
        Point destination = new Point(expedition.destinationX(), expedition.destinationZ());
        return colonyRouteTo(army, expedition, destination, maxSteps);
    }

    List<Point> colonyRouteTo(Army army, ColonyExpedition expedition, Point destination, int maxSteps) {
        LandAccess access = landAccess(army.polityId, expedition.homeX, expedition.homeZ, expedition.radius,
                army.x, army.z, maxSteps);
        return access.reaches(destination) ? access.pathTo(destination) : null;
    }

    List<Point> colonyEscapeRoute(Army army, ColonyExpedition expedition) {
        LandAccess access = landAccess(army.polityId, expedition.homeX, expedition.homeZ, expedition.radius,
                army.x, army.z, Integer.MAX_VALUE, LandSearch.ESCAPE);
        return access.safeExit == null ? null : access.pathTo(access.safeExit);
    }

    boolean entersForeignProtection(int owner, int fromX, int fromZ, int x, int z) {
        for (City city : state.cities.values()) {
            if (city.polityId != owner && withinForeignProtection(city, x, z)
                    && !withinForeignProtection(city, fromX, fromZ)) return true;
        }
        return false;
    }

    boolean colonyEscapeStepOpen(Army army, Point point) {
        return isSiteLegal(point.x(), point.z())
                && !entersForeignProtection(army.polityId, army.x, army.z, point.x(), point.z());
    }

    List<Point> colonyAlternatives(Army army, ColonyExpedition expedition) {
        LandAccess access = landAccess(army.polityId, expedition.homeX, expedition.homeZ, expedition.radius,
                army.x, army.z, Integer.MAX_VALUE);
        Comparator<Point> nearest = Comparator.<Point>comparingLong(point ->
                squaredDistance(expedition.siteX, expedition.siteZ, point.x(), point.z()))
                .thenComparingInt(Point::x).thenComparingInt(Point::z);
        PriorityQueue<Point> best = new PriorityQueue<>(ALTERNATIVE_SITE_LIMIT, nearest.reversed());
        for (int i = access.reachable.nextSetBit(0); i >= 0; i = access.reachable.nextSetBit(i + 1)) {
            Point point = access.pointAt(i);
            if ((best.size() < ALTERNATIVE_SITE_LIMIT || nearest.compare(point, best.element()) < 0)
                    && colonyLandingOpen(point.x(), point.z(), army.id, army.polityId)
                    && !foreignProtected(army.polityId, point.x(), point.z())) {
                if (best.size() == ALTERNATIVE_SITE_LIMIT) {
                    best.remove();
                }
                best.add(point);
            }
        }
        return best.stream().sorted(nearest).toList();
    }

    WoodlandSite nearestWoodland(City city, int limit) {
        int range = Math.min(supplyRange(city), limit);
        if (range < state.settleMinDistance) return null;
        LandAccess access = landAccess(city.polityId, city.x, city.z, range, city.x, city.z, range, LandSearch.WOODLAND);
        return access.woodland;
    }

    List<Point> fieldRoute(City home, int range, int startX, int startZ, Point destination, boolean withdrawing) {
        LandAccess access = landAccess(home.polityId, home.x, home.z, range, startX, startZ,
                Integer.MAX_VALUE, withdrawing ? LandSearch.ESCAPE : LandSearch.ROUTE, destination);
        return access.reaches(destination) ? access.pathTo(destination) : null;
    }

    LandAccess refugeAccess(City origin, int radius, Point current, Point destination) {
        return landAccess(origin.polityId, origin.x, origin.z, radius, current.x(), current.z(),
                Integer.MAX_VALUE, LandSearch.REFUGE, destination);
    }

    List<Point> grainRoute(int owner, int receiver, Point current, Point destination) {
        int range = (int) Math.ceil(Math.sqrt(squaredDistance(current.x(), current.z(),
                destination.x(), destination.z()))) + 2 * state.settleMinDistance;
        LandAccess access = landAccess(owner, current.x(), current.z(), range, current.x(), current.z(),
                Integer.MAX_VALUE, LandSearch.GRAIN, destination, receiver);
        return access.reaches(destination) ? access.pathTo(destination) : null;
    }

    private enum LandSearch { ROUTE, WOODLAND, ESCAPE, REFUGE, GRAIN }

    record LandAccess(int minX, int minZ, int width, int height, BitSet reachable, int[] previous,
                      WoodlandSite woodland, Point safeExit) {
        boolean reaches(Point point) {
            return point.x() >= minX && point.x() < minX + width
                    && point.z() >= minZ && point.z() < minZ + height && reachable.get(indexOf(point));
        }

        List<Point> pathTo(Point point) {
            List<Point> route = new ArrayList<>();
            for (int index = indexOf(point); previous[index] != -1; index = previous[index]) {
                route.add(pointAt(index));
            }
            return route.reversed();
        }

        int stepsTo(int index) {
            int steps = 0;
            for (; previous[index] != -1; index = previous[index]) steps++;
            return steps;
        }

        Point pointAt(int index) {
            return new Point(minX + index % width, minZ + index / width);
        }

        private int indexOf(Point point) {
            return (point.z() - minZ) * width + point.x() - minX;
        }
    }

    /** 在分城半径内沿四邻连通的可通行地形搜索，不跨水或陡坡。 */
    LandAccess landAccess(int polityId, int homeX, int homeZ, int radius,
                          int startX, int startZ, int maxSteps) {
        return landAccess(polityId, homeX, homeZ, radius, startX, startZ, maxSteps, LandSearch.ROUTE);
    }

    private LandAccess landAccess(int polityId, int homeX, int homeZ, int radius,
                                  int startX, int startZ, int maxSteps, LandSearch search) {
        return landAccess(polityId, homeX, homeZ, radius, startX, startZ, maxSteps, search, null);
    }

    private LandAccess landAccess(int polityId, int homeX, int homeZ, int radius,
                                  int startX, int startZ, int maxSteps, LandSearch search, Point destination) {
        return landAccess(polityId, homeX, homeZ, radius, startX, startZ, maxSteps, search, destination, 0);
    }

    private LandAccess landAccess(int polityId, int homeX, int homeZ, int radius, int startX, int startZ,
                                  int maxSteps, LandSearch search, Point destination, int receivingPolity) {
        int minX = Math.max(0, homeX - radius);
        int minZ = Math.max(0, homeZ - radius);
        int width = Math.min(this.config.size() - 1, homeX + radius) - minX + 1;
        int height = Math.min(this.config.size() - 1, homeZ + radius) - minZ + 1;
        BitSet reachable = new BitSet(width * height);
        int[] previous = new int[width * height];
        LandAccess access = new LandAccess(minX, minZ, width, height, reachable, previous, null, null);
        // 新出现的积水或灾害可以切断前路，但粮队仍能从脚下的格子退回。
        boolean legalStart = search == LandSearch.GRAIN
                ? startX >= minX && startX < minX + width && startZ >= minZ && startZ < minZ + height
                : isSiteLegal(startX, startZ);
        if (!legalStart || squaredDistance(homeX, homeZ, startX, startZ) > (long) radius * radius) {
            return access;
        }
        BitSet visited = new BitSet(width * height);
        int[] queue = new int[width * height];
        List<City> protectedCities = this.state.cities.values().stream()
                .filter(city -> city.polityId != polityId && (receivingPolity == 0 || city.polityId != receivingPolity))
                .filter(city -> {
                    long reach = (long) radius + Math.max(city.territoryRadius(), this.state.settleMinDistance);
                    return squaredDistance(homeX, homeZ, city.x, city.z) < reach * reach;
                }).toList();
        // 新城可能让开拓队当前格落在保护圈内。撤出时只允许走出已置身其中的保护圈。
        boolean safePassage = search == LandSearch.REFUGE || search == LandSearch.GRAIN;
        List<City> enclosingCities = search == LandSearch.ESCAPE || safePassage
                ? protectedCities.stream()
                .filter(city -> withinForeignProtection(city, startX, startZ)).toList() : List.of();
        List<City> blockedCities = enclosingCities.isEmpty() ? protectedCities : protectedCities.stream()
                .filter(city -> !enclosingCities.contains(city)).toList();
        int start = (startZ - minZ) * width + startX - minX;
        queue[0] = start;
        previous[start] = -1;
        visited.set(start);
        reachable.set(start);
        if (destination != null && destination.x() == startX && destination.z() == startZ) {
            return access;
        }
        int tail = 1;
        int layerEnd = 1;
        int steps = 0;
        long maxDistance = (long) radius * radius;
        for (int head = 0; head < tail; head++) {
            if (head == layerEnd) {
                layerEnd = tail;
                steps++;
            }
            if (steps >= maxSteps) {
                break;
            }
            int fromX = queue[head] % width + minX;
            int fromZ = queue[head] / width + minZ;
            for (int step = 0; step < STEP_X.length; step++) {
                int x = queue[head] % width + STEP_X[step];
                int z = queue[head] / width + STEP_Z[step];
                if (x < 0 || x >= width || z < 0 || z >= height) {
                    continue;
                }
                int index = z * width + x;
                if (visited.get(index)) {
                    continue;
                }
                int worldX = x + minX;
                int worldZ = z + minZ;
                if (!enclosingCities.isEmpty() && enclosingCities.stream().anyMatch(city ->
                        withinForeignProtection(city, worldX, worldZ) && !withinForeignProtection(city, fromX, fromZ))) {
                    continue;
                }
                visited.set(index);
                if (squaredDistance(worldX, worldZ, homeX, homeZ) <= maxDistance
                        && isSiteLegal(worldX, worldZ)
                        && (!safePassage || sim.hazard.settlementHazard(worldX, worldZ)
                                == SimHazardRules.Kind.SAFE)
                        && blockedCities.stream().noneMatch(city -> withinForeignProtection(city, worldX, worldZ))) {
                    // 队列按实际陆路长度展开，第一个合规林地就是最近的落点。
                    if (search == LandSearch.WOODLAND && steps + 1 >= state.settleMinDistance
                            && colonyLandingOpen(worldX, worldZ, 0, polityId)) {
                        var resources = config.terrain().siteResources(worldX, worldZ);
                        if (resources.hasAbundantWoodland()) {
                            var found = new WoodlandSite(worldX, worldZ,
                                    resources.woodlandPercent(), steps + 1);
                            return new LandAccess(minX, minZ, width, height, reachable, previous, found, null);
                        }
                    }
                    reachable.set(index);
                    previous[index] = queue[head];
                    if (destination != null && destination.x() == worldX && destination.z() == worldZ) {
                        return access;
                    }
                    if (search == LandSearch.ESCAPE && destination == null && enclosingCities.stream()
                            .noneMatch(city -> withinForeignProtection(city, worldX, worldZ))) {
                        return new LandAccess(minX, minZ, width, height, reachable, previous, null, new Point(worldX, worldZ));
                    }
                    queue[tail++] = index;
                }
            }
        }
        return access;
    }

    static int expansionRadius(City city) {
        return city.territoryRadius() * SimRules.EXPAND_RADIUS_FACTOR;
    }

    /**
     * 在母城周围找一块地：距母城 &ge; {@code settleMinDistance}、距任何别的城也
     * &ge; {@code settleMinDistance}、在 {@code territoryRadius * 3} 半径内、地形可建。
     *
     * <p>扫描顺序完全确定（半径从小到大、方向 0..15），所以同 seed 结果一致。</p>
     *
     * @return {@code {x, z}}，找不到返回 {@code null}
     */
    int[] findExpansionSite(City city) {
        int maxRadius = expansionRadius(city);
        if (maxRadius <= 0) {
            return null;
        }
        int minRadius = this.state.settleMinDistance;
        for (int radius = minRadius; radius <= maxRadius; radius += SimRules.EXPAND_RING_STEP) {
            for (int d = 0; d < SimRules.EXPAND_DIRECTIONS; d++) {
                double angle = (Math.PI * 2.0d) * d / SimRules.EXPAND_DIRECTIONS;
                int x = city.x + (int) Math.round(Math.cos(angle) * radius);
                int z = city.z + (int) Math.round(Math.sin(angle) * radius);
                if (!isSiteLegal(x, z)) {
                    continue;
                }
                if (squaredDistance(x, z, city.x, city.z) < (long) this.state.settleMinDistance * this.state.settleMinDistance) {
                    continue;
                }
                if (tooCloseToOtherCity(x, z) || colonySiteReserved(x, z, 0)) {
                    continue;
                }
                return new int[]{x, z};
            }
        }
        return null;
    }

    boolean isSiteLegal(int x, int z) {
        return x >= 0 && z >= 0 && x < this.config.size() && z < this.config.size() && this.config.terrain().isSettleable(x, z);
    }

    /** 城间距检查：与任何已有城（含被攻陷的）距离都 &ge; {@code settleMinDistance}。 */
    boolean tooCloseToOtherCity(int x, int z) {
        long minSq = (long) this.state.settleMinDistance * this.state.settleMinDistance;
        for (City other : this.state.cities.values()) {
            if (squaredDistance(x, z, other.x, other.z) < minSq) {
                return true;
            }
        }
        return false;
    }

    static long squaredDistance(int x1, int z1, int x2, int z2) {
        long dx = (long) x1 - x2;
        long dz = (long) z1 - z2;
        return dx * dx + dz * dz;
    }

    /**
     * 建城的唯一入口。{@code enforceSpacing} 为 true 时检查新城间距与地形；
     * 开局布局（{@code SimHost}）先用 false 放第一座城，之后都走 true。
     */
    int foundCityInternal(int polityId, int x, int z, int population, String name,
                          boolean enforceSpacing, int expeditionArmyId) {
        Polity polity = this.state.polities.get(polityId);
        if (polity == null) {
            throw new IllegalArgumentException("王国 #" + polityId + " 不存在");
        }
        if (x < 0 || z < 0 || x >= this.config.size() || z >= this.config.size()) {
            throw new IllegalArgumentException("坐标 " + x + "," + z + " 超出沙盘范围 0.." + (this.config.size() - 1));
        }
        for (City existing : this.state.cities.values()) {
            if (existing.x == x && existing.z == z) {
                throw new IllegalArgumentException("(" + x + "," + z + ") 已经有城 #" + existing.id);
            }
        }
        if (enforceSpacing) {
            if (!this.config.terrain().isSettleable(x, z)) {
                throw new IllegalArgumentException("(" + x + "," + z + ") 不是可建城的地形（水 / 坡太陡）");
            }
            if (tooCloseToOtherCity(x, z)) {
                throw new IllegalArgumentException("(" + x + "," + z + ") 离别的城太近，新城间距要求 "
                        + this.state.settleMinDistance + " 格");
            }
        }

        int pop = Math.max(1, population);
        int id = this.state.nextCityId++;
        String cityName = (name == null || name.isBlank()) ? SimRules.cityName(this.config.seed(), id) : name;
        City city = new City(id, polityId, x, z, cityName, pop,
                pop * SimRules.START_FOOD_DAYS, SandboxSim.HAPPINESS_START, 0, this.state.day);
        this.state.cities.put(id, city);
        polity.cityIds.add(id);
        if (polity.capitalCityId == 0) {
            polity.capitalCityId = id;
        }
        // 建城即有人：名册一次性落位，之后的出生 / 死亡都走 addResidents / removeResidents
        ColonyExpedition arrivals = state.colonyExpeditions.get(expeditionArmyId);
        if (arrivals == null) this.sim.addResidents(id, pop);
        else this.sim.roster.settleExpedition(city, arrivals);
        // item 97：建城（含自动分城）都在这儿记账，事件顺序 = 建城顺序
        if (expeditionArmyId > 0) {
            this.sim.emit(SimEventKind.CITY_FOUNDED, polityId, 0, x, z, SimEvent.KEY_CITY_FOUNDED,
                    cityName, polity.name, expeditionArmyId, city.id);
        } else {
            this.sim.emit(SimEventKind.CITY_FOUNDED, polityId, 0, x, z, SimEvent.KEY_CITY_FOUNDED,
                    cityName, polity.name);
        }
        return id;
    }

    public void setCityPolicy(SandboxSim sim, int cityId, CityPolicy policy) {
        if (policy == null) {
            throw new IllegalArgumentException("城策不能为空");
        }
        City city = sim.requireCity(cityId);
        if (city.policy == policy) return;
        city.policy = policy;
        if (sim.relocating(cityId)) return;
        int outStrength = 0;
        for (Army army : sim.state.armies.values()) {
            if (army.homeCityId == city.id && army.polityId == city.polityId) {
                outStrength += army.strength;
            }
        }
        int capacity = SimRules.garrisonWithTribute(
                SimRules.garrisonForPopulation(city.population, policy), city.tributeDelta, outStrength);
        // 换城策当天不能补回刚阵亡的人员；伤亡欠账仍由日结推进。
        city.troops = sim.manpowerDebtOf(cityId) > 0 ? Math.min(city.troops, capacity) : capacity;
        sim.recomputePolityTroops();
    }
public boolean isSettleable(SandboxSim sim, int x, int z) { if (!sim.isSiteLegal(x, z)) { return false; } for (City existing : sim.state.cities.values()) { if (existing.x == x && existing.z == z) { return false; } } return true; }
}
