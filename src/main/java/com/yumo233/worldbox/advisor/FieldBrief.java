package com.yumo233.worldbox.advisor;

import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.net.SimSnapshot.ArmyInfo;
import com.yumo233.worldbox.net.SimSnapshot.CityInfo;
import com.yumo233.worldbox.net.SimSnapshot.EventInfo;
import com.yumo233.worldbox.sim.CityPolicy;
import com.yumo233.worldbox.sim.SimEventKind;
import com.yumo233.worldbox.sim.SimRules;
import com.yumo233.worldbox.sim.internal.CityGrowth;
import com.yumo233.worldbox.sim.internal.CityGrowth.FoodState;

/** 面向玩家的当日短报，所有判断都来自同一份公开快照。 */
public final class FieldBrief {
    private static final int MAX_CHARS = 240;
    private static final Set<String> TOPICS = Set.of("overview", "supply", "defense", "city");
    private static final Comparator<CityInfo> LEAST_FOOD = Comparator
            .comparingDouble((CityInfo city) -> (double) city.food() / Math.max(1, city.population()))
            .thenComparingInt(CityInfo::id);
    private static final Comparator<CityInfo> WEAKEST_GARRISON = Comparator
            .comparingDouble(FieldBrief::basicDefense).thenComparingInt(CityInfo::id);
    private static final Comparator<Incoming> SOONEST = Comparator.comparingLong(Incoming::days)
            .thenComparingLong(Incoming::distance)
            .thenComparing(Comparator.comparingInt((Incoming move) -> move.army().strength()).reversed())
            .thenComparingInt(move -> move.city().id())
            .thenComparingInt(move -> move.army().id());

    private FieldBrief() {}

    /** cityId 为 0 时查看整个范围，单城诊断需要明确指定城市。 */
    public static String describe(SimSnapshot snapshot, int selfPolity, String topic, int cityId) {
        if (snapshot == null) {
            return AdvisorContext.NOT_IN_GAME + "，进沙盘后才能查看简报。";
        }
        String date = "快照第 " + snapshot.day() + " 天。";
        if (topic == null || !TOPICS.contains(topic)) {
            return "没有这个简报主题，可以查看概况、粮食、防务或单城。" + date;
        }
        if (cityId < 0) {
            return "城市编号须为正数，未选城可用 0。" + date;
        }
        CityInfo focus = cityId == 0 ? null : snapshot.cities().stream()
                .filter(city -> city.id() == cityId).findFirst().orElse(null);
        if (cityId > 0 && focus == null) {
            return "快照里找不到城市 #" + cityId + "，请从地图上重新选城。" + date;
        }
        if (snapshot.cities().isEmpty()) {
            return "沙盘里还没有城市，等建城后就能查看粮食和防务。" + date;
        }
        if (focus == null && "city".equals(topic)) {
            return "请先选一座城，再查看这座城的诊断。" + date;
        }

        String scope = selfPolity > 0 ? "本国" : "全图";
        List<CityInfo> cities = focus != null ? List.of(focus) : snapshot.cities().stream()
                .filter(city -> selfPolity <= 0 || city.polityId() == selfPolity).toList();
        if (cities.isEmpty()) {
            return "本国没有可查的城市。全图有 " + snapshot.cities().size() + " 座城，可选一座查看。" + date;
        }
        boolean trial = snapshot.trialTime() >= 0;
        if ("supply".equals(topic)) {
            return dated(supply(cities, focus, selfPolity, scope, trial), date);
        }

        List<Incoming> incoming = comingFor(snapshot, cities);
        Raid raid = latestRaid(snapshot, cities);
        if (raid != null) {
            String report = incoming.isEmpty() ? "未见正规军来袭。" : incomingReport(incoming);
            CityInfo target = incoming.isEmpty() ? raid.city() : incoming.getFirst().city();
            report += raid.warning() + "城 #" + target.id() + " 的" + garrison(target) + "。";
            if (!"defense".equals(topic)) report += foodStatus(target) + foodStock(target);
            return dated(report + defenseAdvice(target, selfPolity, true), date);
        }
        if (focus != null) {
            return dated(focused(focus, incoming, selfPolity, "defense".equals(topic), trial), date);
        }
        if ("defense".equals(topic)) {
            return dated(defense(cities, incoming, selfPolity, scope), date);
        }
        return dated(overview(snapshot, cities, incoming, selfPolity, scope), date);
    }

    private static String overview(SimSnapshot snapshot, List<CityInfo> cities, List<Incoming> incoming,
                                   int selfPolity, String scope) {
        if (!incoming.isEmpty()) {
            return defense(cities, incoming, selfPolity, scope);
        }
        CityInfo lowest = cities.stream().min(LEAST_FOOD).orElseThrow();
        if (foodState(lowest) != FoodState.SEEDED) {
            return supply(cities, null, selfPolity, scope, snapshot.trialTime() >= 0);
        }
        CityInfo weakest = cities.stream().min(WEAKEST_GARRISON).orElseThrow();
        if (weakest.troops() == 0) {
            return defense(cities, incoming, selfPolity, scope);
        }
        long population = cities.stream().mapToLong(CityInfo::population).sum();
        String wars = selfPolity > 0
                ? "本国有 " + snapshot.wars().stream()
                        .filter(war -> war.polityA() == selfPolity || war.polityB() == selfPolity).count() + " 个交战对手"
                : "全图有 " + snapshot.polities().size() + " 个王国、" + snapshot.wars().size() + " 对交战王国";
        return scope + "各城种粮充足，未见来军。共 " + cities.size() + " 座城、" + population + " 人，"
                + wars + "。" + cityName(weakest) + "的基础守备最薄，" + garrison(weakest) + "。";
    }

    private static String supply(List<CityInfo> cities, CityInfo focus, int selfPolity, String scope, boolean trial) {
        CityInfo lowest = focus != null ? focus : cities.stream().min(LEAST_FOOD).orElseThrow();
        long famine = cities.stream().filter(city -> foodState(city) == FoodState.FAMINE).count();
        long rationed = cities.stream().filter(city -> foodState(city) == FoodState.RATIONED).count();
        String counts = focus == null && famine + rationed > 0
                ? scope + "断粮 " + famine + " 座、种粮不足 " + rationed + " 座。" : "";
        return foodConclusion(lowest) + counts + foodStock(lowest) + foodAdvice(lowest, selfPolity, trial);
    }

    private static String defense(List<CityInfo> cities, List<Incoming> incoming, int selfPolity, String scope) {
        if (!incoming.isEmpty()) {
            CityInfo target = incoming.getFirst().city();
            return incomingReport(incoming) + garrison(target) + "。" + defenseAdvice(target, selfPolity, true);
        }
        CityInfo weakest = cities.stream().min(WEAKEST_GARRISON).orElseThrow();
        String conclusion = weakest.troops() == 0 ? cityName(weakest) + "没有驻军。"
                : scope + "未见来军，" + cityName(weakest) + "的基础守备最薄。";
        return conclusion + garrison(weakest) + "。" + defenseAdvice(weakest, selfPolity, false);
    }

    private static String focused(CityInfo city, List<Incoming> incoming, int selfPolity, boolean defenseOnly,
                                  boolean trial) {
        if (!incoming.isEmpty()) {
            return incomingReport(incoming) + garrison(city) + "。" + defenseAdvice(city, selfPolity, true)
                    + (defenseOnly ? "" : foodStatus(city) + foodStock(city));
        }
        if (defenseOnly || (city.troops() == 0 && foodState(city) == FoodState.SEEDED)) {
            String conclusion = cityName(city) + (city.troops() == 0 ? "没有驻军。" : "未见来军。");
            return conclusion + garrison(city) + "。" + (defenseOnly ? "" : foodStock(city))
                    + defenseAdvice(city, selfPolity, false);
        }
        return foodConclusion(city) + foodStock(city) + garrison(city) + "，未见来军。" + foodAdvice(city, selfPolity, trial);
    }

    private record Raid(CityInfo city, EventInfo event) {
        String warning() {
            String when = cityName(city) + "第 " + event.day() + " 天";
            return event.eventKind() == SimEventKind.RAID_WARNED
                    ? when + "收到强盗袭城预警，出发时间待确认。"
                    : when + "有强盗出发袭城，当前位置待确认。";
        }
    }

    /** 通报只记录预警和出发当天，不能据此推算强盗到达时间。每个地点以最新事件为准。 */
    private static Raid latestRaid(SimSnapshot snapshot, List<CityInfo> cities) {
        record Site(int x, int z) {}
        Map<Site, EventInfo> recent = new HashMap<>();
        for (EventInfo e : snapshot.events()) {
            if (e.day() < 0 || e.day() > snapshot.day()
                    || snapshot.day() - e.day() > SimRules.CREATURE_RAID_WARN_DAYS) continue;
            switch (e.eventKind()) {
                case RAID_WARNED, RAID_STARTED, RAID_ENDED -> recent.merge(new Site(e.x(), e.z()), e,
                        (a, b) -> a.seq() > b.seq() ? a : b);
                default -> { }
            }
        }
        if (recent.isEmpty()) return null;
        Raid latest = null;
        for (CityInfo city : cities) {
            EventInfo event = recent.get(new Site(city.x(), city.z()));
            if (event == null || event.polityId() != city.polityId()
                    || event.eventKind() == SimEventKind.RAID_ENDED) continue;
            if (latest == null || event.seq() > latest.event().seq()) latest = new Raid(city, event);
        }
        return latest;
    }

    private static List<Incoming> comingFor(SimSnapshot snapshot, List<CityInfo> cities) {
        Map<Integer, CityInfo> targets = new HashMap<>();
        cities.forEach(city -> targets.put(city.id(), city));
        int speed = Math.max(1, snapshot.marchSpeed());
        // 目标城仍不同属时才算来军，已抵城的部队也会进入下一次战斗结算。
        return snapshot.armies().stream().filter(army -> army.strength() > 0 && army.targetCityId() > 0)
                .map(army -> {
                    CityInfo target = targets.get(army.targetCityId());
                    if (target == null || target.polityId() == army.polityId()) {
                        return null;
                    }
                    long distance = distanceTo(army, target);
                    return army.marching() || distance == 0
                            ? new Incoming(army, target, distance, Math.ceilDiv(distance, speed)) : null;
                }).filter(Objects::nonNull).sorted(SOONEST).toList();
    }

    private static String incomingReport(List<Incoming> incoming) {
        Incoming next = incoming.getFirst();
        String location = next.distance() == 0 ? "已到城下"
                : "距城 " + next.distance() + " 格，按当前速度约 " + next.days() + " 天抵达";
        long troops = incoming.stream().filter(move -> move.city().id() == next.city().id())
                .mapToLong(move -> move.army().strength()).sum();
        return cityName(next.city()) + "有来军。军队 #" + next.army().id() + "（" + next.army().strength()
                + " 兵）" + location + "，该城来军共 " + troops + " 兵。";
    }

    private static FoodState foodState(CityInfo city) {
        return CityGrowth.foodState(city.population(), city.food());
    }

    private static String foodConclusion(CityInfo city) {
        return cityName(city) + foodStatus(city);
    }

    private static String foodStatus(CityInfo city) {
        return switch (foodState(city)) {
            case FAMINE -> "断粮，人口有下滑风险。";
            case RATIONED -> "种粮不足，日结仍缺粮会暂停人口增长。";
            case SEEDED -> "种粮充足。";
            case UNKNOWN -> "粮情待确认。";
        };
    }

    private static String foodStock(CityInfo city) {
        long capacity = (long) city.population() * SimRules.FOOD_STORE_MAX_DAYS;
        String full = capacity > 0 && city.food() >= capacity ? "，达到粮仓上限" : "";
        return "人口 " + city.population() + "，幸福 " + city.happiness() + "，存粮 " + AdvisorContext.foodAmount(city.food()) + full + "。";
    }

    private static String foodAdvice(CityInfo city, int selfPolity, boolean trial) {
        if (foodState(city) == FoodState.SEEDED) {
            return "可等下次日结再看存粮变化。";
        }
        if (trial) {
            return owns(city, selfPolity) ? "急缺粮可先看有没有熟麦可收，或安排打猎。" : "可在下次日结后复查存粮。";
        }
        String check = "下次日结可查看同国余粮能否补进来。";
        return owns(city, selfPolity) && AdvisorContext.policyOf(city) != CityPolicy.DEFEND
                ? "可考虑改用守城城策节省粮耗。" + check : check;
    }

    private static String defenseAdvice(CityInfo city, int selfPolity, boolean incoming) {
        if (!owns(city, selfPolity)) {
            return "可在下次日结后复查驻军和来军。";
        }
        if (!incoming && city.troops() > 0) {
            return "出兵前可再核对这座城的守备。";
        }
        return AdvisorContext.policyOf(city) == CityPolicy.DEFEND
                ? "建议暂停抽调兵力，等日结后复查。" : "可考虑切到守城城策，暂缓出兵。";
    }

    private static boolean owns(CityInfo city, int selfPolity) {
        return selfPolity > 0 && city.polityId() == selfPolity;
    }

    private static double basicDefense(CityInfo city) {
        return city.troops() * (1 + SimRules.WALL_DEFENSE_BONUS * city.walls())
                * SimRules.defenseMultiplier(AdvisorContext.policyOf(city));
    }

    private static String garrison(CityInfo city) {
        return "驻军 " + city.troops() + "，城墙 " + city.walls() + " 级，城策为"
                + AdvisorContext.policyOf(city).displayName();
    }

    static long distanceTo(ArmyInfo army, CityInfo city) {
        return Math.max(Math.abs((long) army.x() - city.x()), Math.abs((long) army.z() - city.z()));
    }

    static String cityName(CityInfo city) {
        String name = shortName(city.name());
        if (name.isEmpty()) {
            return "编号 " + city.id() + " 的城市";
        }
        return "「" + name + "」（#" + city.id() + "）";
    }

    static String shortName(String name) {
        name = name == null ? "" : name.replaceAll("[\\p{Cntrl}\\p{Zl}\\p{Zp}]+", " ").strip();
        if (name.codePointCount(0, name.length()) > 18) {
            return name.substring(0, name.offsetByCodePoints(0, 18)) + "…";
        }
        return name;
    }

    private static String dated(String text, String date) {
        int budget = MAX_CHARS - date.length();
        if (text.length() > budget) {
            text = text.substring(0, text.lastIndexOf('。', budget - 1) + 1);
        }
        return text + date;
    }

    private record Incoming(ArmyInfo army, CityInfo city, long distance, long days) {}
}
