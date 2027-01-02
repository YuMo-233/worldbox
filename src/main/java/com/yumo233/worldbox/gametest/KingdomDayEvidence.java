package com.yumo233.worldbox.gametest;

import com.yumo233.worldbox.sandbox.SetupService;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.CityPolicy;
import com.yumo233.worldbox.sim.CityTrend;
import com.yumo233.worldbox.sim.DevelopmentFocus;
import com.yumo233.worldbox.sim.HousingCapacity;
import com.yumo233.worldbox.sim.SimEvent;
import com.yumo233.worldbox.sim.SimEventKind;
import com.yumo233.worldbox.sim.SimRules;
import com.yumo233.worldbox.sim.Stance;
import com.yumo233.worldbox.sim.internal.SandboxSim;
import net.minecraft.server.level.ServerLevel;
import org.slf4j.LoggerFactory;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import static com.yumo233.worldbox.gametest.LivingKingdomGameTest.require;

/** 只布置城址、粮库与触发条件，城市分立和迁民均由正式日结完成。 */
final class KingdomDayEvidence {
    static final int SPACING = 24;
    private static final int SPLIT_DAY = 6 * SimRules.AI_DIPLOMACY_PERIOD;
    static final int RESETTLE_DAY = SPLIT_DAY + SimRules.AI_DIPLOMACY_PERIOD;
    private static final int SETTLERS = 6;
    private static final int RATIONS = 36;
    private static final int[][] DIRECTIONS = {{1, 0}, {0, 1}, {-1, 0}, {0, -1}};

    private final SandboxSim sim;
    private final UUID host;
    private final City capital;
    private final City frontier;
    private final Point ruinSite;
    private final int parent;
    private long lastDay;
    private int successor;
    private int oldKingdom;
    private City ruin;
    private Set<Integer> frontierBefore;
    private Set<Integer> donorBefore;
    private int donorStock;
    private int lastResidentId;

    KingdomDayEvidence(SandboxSim sim, ServerLevel level, UUID host) {
        this.sim = sim;
        this.host = host;
        require(level != null, "河湖试玩缺少实物维度");
        parent = sim.playerPolityId(host.toString());
        require(parent > 0, "房主缺少母国");
        capital = sim.city(sim.polity(parent).capitalCityId);
        require(capital != null, "母国缺少首都");
        require(sim.settleMinDistance() == SPACING, "兴衰取证需要 24 格的正式建城间距");
        prepareCity(capital);

        Point seat = findFrontier(level);
        frontier = sim.city(sim.foundCity(parent, seat.x(), seat.z(), 64, "远城"));
        prepareCity(frontier);
        ruinSite = findRuin(level, seat);
        provision();
    }

    boolean observe() {
        long day = sim.day();
        if (day == lastDay) return false;
        require(day == lastDay + 1, "日结观察漏日，从 " + lastDay + " 跳到 " + day);
        lastDay = day;
        if (day == SPLIT_DAY - 1) prepareSplit();
        if (day == SPLIT_DAY) checkSplit();
        if (day == SPLIT_DAY + 1) {
            require(daily(frontier).foodConsumed() > 0, "独立后的远城应继续支付口粮");
        }
        if (day == RESETTLE_DAY - 2) prepareRuin();
        if (day == RESETTLE_DAY) {
            checkResettlement();
            return true;
        }
        provision();
        if (day == RESETTLE_DAY - 1) prepareDonor();
        return false;
    }

    private void prepareSplit() {
        require(frontier.polityId == parent && sim.polities().size() == 1, "复核日前远城仍应属于母国");
        frontier.happiness = 8;
        capital.happiness = SimRules.happinessCapFor(sim.foodYieldAt(capital.x, capital.z));
        frontierBefore = identities(frontier);
    }

    private void checkSplit() {
        successor = frontier.polityId;
        require(successor != parent && sim.polity(successor) != null && sim.polities().size() == 2,
                "第 " + lastDay + " 日远城未独立开国，民心=" + frontier.happiness + " 粮=" + frontier.food);
        require(sim.polity(successor).cityIds.equals(Set.of(frontier.id))
                        && sim.polity(successor).capitalCityId == frontier.id
                        && sim.polity(parent).cityIds.equals(Set.of(capital.id))
                        && sim.playerPolityId(host.toString()) == parent, "分立后的首都、城籍或玩家归属错误");
        require(frontierBefore.equals(identitiesBeforeToday(frontier)) && frontier.food >= frontier.population * 2
                        && daily(frontier).causes().contains(CityTrend.Cause.OWNERSHIP_CHANGED),
                "分立应保留城内原有居民编号和足够口粮，且在正式日账记录易主");
        require(sim.stance(parent, successor) == Stance.TRUCE && sim.stance(successor, parent) == Stance.TRUCE
                        && sim.truceDaysLeft(parent, successor) > 0, "分立双方应有对称的停战期");
        requireEvent(SimEventKind.KINGDOM_SPLIT, successor, parent, frontier);
    }

    private void prepareRuin() {
        oldKingdom = sim.foundPolity("故国", 0xff876453);
        ruin = sim.city(sim.foundCity(oldKingdom, ruinSite.x(), ruinSite.z(), 1, "故国旧都"));
        prepareCity(ruin);
        sim.setStance(parent, oldKingdom, Stance.ALLIANCE);
        int lost = sim.residentsOf(ruin.id).getFirst().id;
        require(sim.removeResident(lost) != null && ruin.population == 0, "绝户布置应通过名册清空旧都");
    }

    private void prepareDonor() {
        require(sim.city(ruin.id) == ruin && ruin.population == 0 && identities(ruin).isEmpty()
                        && daily(ruin).population() == 0 && daily(ruin).food() == 0
                        && sim.polity(oldKingdom).capitalCityId == ruin.id, "故国旧都应实际经过一日零人零粮结算");
        require(sim.life().hasHousingSurvey(capital.id), "母国首都尚无正式住宅调查");
        int beds = HousingCapacity.PER_HOME * sim.life().completedHomes(capital.id);
        int target = Math.max(80, beds + 12);
        require(target <= SimRules.capacityFor(sim.foodYieldAt(capital.x, capital.z)), "布置住房压力不能超过地力承载");
        sim.spawnResidents(capital.id, target - capital.population);
        require(capital.population >= target, "母国首都未达到迁民所需的人口及住房压力");
        capital.food = 6 * capital.population;
        donorStock = capital.food;
        donorBefore = identities(capital);
        lastResidentId = sim.nextResidentId();
    }

    private void checkResettlement() {
        var arrivals = identities(ruin);
        var remaining = identitiesBeforeToday(capital);
        var accounted = new HashSet<>(remaining);
        accounted.addAll(arrivals);
        require(sim.city(ruin.id) == ruin && ruin.polityId == oldKingdom && sim.polity(oldKingdom).capitalCityId == ruin.id
                        && ruin.x == ruinSite.x() && ruin.z == ruinSite.z() && ruin.population == SETTLERS,
                "旧都没有原址复居，当前人口=" + ruin.population);
        require(arrivals.size() == SETTLERS && remaining.stream().noneMatch(arrivals::contains)
                        && arrivals.stream().allMatch(id -> id < lastResidentId) && accounted.equals(donorBefore),
                "复居居民应来自母国首都，且转籍前后居民编号互斥、合计守恒");
        var donorDay = daily(capital);
        var ruinDay = daily(ruin);
        require(donorDay.foodConsumed() > 0 && ruin.food == RATIONS && ruinDay.food() == ruin.food
                        && donorDay.food() + ruinDay.food() == donorStock + donorDay.foodProduced() - donorDay.foodConsumed()
                        && donorDay.causes().contains(CityTrend.Cause.MIGRATION)
                        && ruinDay.causes().contains(CityTrend.Cause.MIGRATION),
                "复居当日日账应同时核销供给城 36 粮及旧都入仓，供给城=" + donorDay + "，旧都=" + ruinDay);
        require(sim.stance(parent, oldKingdom) == Stance.ALLIANCE && sim.stance(oldKingdom, parent) == Stance.ALLIANCE
                        && sim.allianceId(parent) > 0 && sim.allianceId(parent) == sim.allianceId(oldKingdom)
                        && sim.polity(oldKingdom).vassalOf == 0 && sim.truceDaysLeft(parent, successor) > 0,
                "复居应保留故国的联盟和独立地位，以及母国与分立国的停战");
        requireEvent(SimEventKind.RUIN_RESETTLED, oldKingdom, parent, ruin);
        LoggerFactory.getLogger(KingdomDayEvidence.class).info(
                "[living_kingdom] split_day={} successor={} split_residents={} resettle_day={} old_city={} settler_ids={} grain={} relations={}/{}",
                SPLIT_DAY, successor, frontierBefore.size(), lastDay, ruin.id, arrivals.stream().sorted().toList(),
                ruin.food, sim.stance(parent, successor), sim.stance(parent, oldKingdom));
    }

    private Point findFrontier(ServerLevel level) {
        int reach = 3 * SPACING;
        for (int dz = -2 * reach; dz <= 2 * reach; dz += 8) {
            for (int dx = -2 * reach; dx <= 2 * reach; dx += 8) {
                var point = new Point(capital.x + dx, capital.z + dz);
                if (distanceSquared(point, new Point(capital.x, capital.z)) >= square(reach + 24)
                        && sim.isSettleable(point.x(), point.z())
                        && SetupService.homesteadSuitable(level, sim, point.x(), point.z(), 64)) return point;
            }
        }
        throw new AssertionError("正式河湖图上找不到治理距离外的合法远城");
    }

    private Point findRuin(ServerLevel level, Point seat) {
        int reach = 3 * SPACING;
        var origin = new Point(capital.x, capital.z);
        var queue = new ArrayDeque<Point>();
        var visited = new HashSet<Point>();
        queue.add(origin);
        visited.add(origin);
        while (!queue.isEmpty()) {
            var point = queue.removeFirst();
            if (distanceSquared(origin, point) >= square(SPACING + 8)
                    && distanceSquared(seat, point) > square(reach)
                    && SetupService.homesteadSuitable(level, sim, point.x(), point.z(), SETTLERS)) return point;
            for (var direction : DIRECTIONS) {
                var next = new Point(point.x() + direction[0], point.z() + direction[1]);
                if (distanceSquared(origin, next) <= square(reach) && visited.add(next)
                        && sim.isSettleable(next.x(), next.z())) queue.addLast(next);
            }
        }
        throw new AssertionError("首都陆路范围内找不到适于复居的真实旧址");
    }

    private void prepareCity(City city) {
        sim.setCityPolicy(city.id, CityPolicy.DEFEND);
        city.developmentFocus = DevelopmentFocus.BALANCED;
    }

    // 受控开局只补库存，避免饥荒干扰分立。末日用正式产耗账核算迁民口粮。
    private void provision() {
        for (City city : sim.cities()) {
            if (city.population > 0) city.food = Math.max(city.food, city.population * 6);
        }
    }

    private Set<Integer> identities(City city) {
        return sim.residentsOf(city.id).stream().map(person -> person.id).collect(Collectors.toSet());
    }

    private Set<Integer> identitiesBeforeToday(City city) {
        return sim.residentsOf(city.id).stream().filter(person -> person.bornDay < lastDay)
                .map(person -> person.id).collect(Collectors.toSet());
    }

    private CityTrend.Day daily(City city) {
        var sample = sim.cityTrends(city.polityId).stream().filter(trend -> trend.cityId() == city.id)
                .findFirst().orElseThrow().days().getLast();
        require(sample.day() == lastDay, "城市 " + city.name + " 缺少当日日账");
        return sample;
    }

    private void requireEvent(SimEventKind kind, int owner, int other, City city) {
        require(sim.recentEvents(40).stream().anyMatch(event -> matches(event, kind, owner, other, city)),
                "当日缺少事件 " + kind + "，城市=" + city.name);
    }

    private boolean matches(SimEvent event, SimEventKind kind, int owner, int other, City city) {
        return event.day() == lastDay && event.kind() == kind && event.polityId() == owner
                && event.otherPolityId() == other && event.x() == city.x && event.z() == city.z;
    }

    private static long distanceSquared(Point first, Point second) {
        return square(first.x() - second.x()) + square(first.z() - second.z());
    }

    private static long square(long value) {
        return value * value;
    }

    private record Point(int x, int z) {}
}
