package com.yumo233.worldbox.advisor;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.net.SimSnapshot.CityInfo;
import com.yumo233.worldbox.net.SimSnapshot.EventInfo;
import com.yumo233.worldbox.sim.Mission;
import com.yumo233.worldbox.sim.ResidentActivity;
import com.yumo233.worldbox.sim.SimRules;
import com.yumo233.worldbox.sim.Stance;

/** 用当前对局的已知事实排序建议，不提交命令，也不推测尚未发生的结果。 */
public final class StrategicBrief {
    private static final long ALERT_INTERVAL = TimeUnit.SECONDS.toNanos(60);
    private static final int RECENT_DAYS = 3;
    private static final Comparator<Mission> NEWEST_MISSION = Comparator.comparingLong(Mission::revision)
            .thenComparingInt(Mission::id).reversed();

    private StrategicBrief() {}

    public static String priority(CounselOrders.Context ctx) {
        List<CityInfo> cities = ownCities(ctx);
        if (cities.isEmpty()) return unavailable(ctx);
        if (!running(ctx)) return "第 " + ctx.snapshot().day() + " 天。本国有 " + cities.size()
                + " 座城，当前对局未在进行，可查看现状。";

        CityInfo home = home(ctx, cities);
        List<Risk> risks = risks(ctx, cities);
        Mission mission = activeMission(ctx);
        if (!risks.isEmpty()) {
            Risk first = risks.getFirst();
            String secondary = risks.stream().skip(1).map(Risk::fact).findFirst().orElse("");
            return first.fact() + " " + first.action() + (secondary.isEmpty() ? "" : " 另需留意：" + secondary)
                    + (mission == null ? "" : " 当前委托：" + missionStatus(mission));
        }
        if (mission != null) {
            String next = switch (mission.state()) {
                case EN_ROUTE, REDIRECTED -> "先看队伍进展，暂缓重复派遣。";
                case NEEDS_REVIEW -> "先复查委托条件，再决定是否派遣。";
                default -> "先按委托当前条件准备，达到门槛后再复查。";
            };
            return "优先跟进现有委托。" + missionStatus(mission) + " " + next;
        }
        String city = FieldBrief.cityName(home);
        if (home.population() < SimRules.EXPAND_MIN_POPULATION) {
            return city + "有 " + home.population() + " 人，开拓人口门槛为 " + SimRules.EXPAND_MIN_POPULATION
                    + " 人。先保供粮、发展人口，达到门槛后复查。";
        }
        return city + "有 " + home.population() + " 人，存粮 " + home.food() + "，驻军 " + home.troops()
                + "。可先勘察城址与陆路，派遣前核对母城留粮、守军和队伍带粮。";
    }

    public static String recent(CounselOrders.Context ctx) {
        return recent(ctx, StrategicBrief::describeEvent);
    }

    public static String recent(CounselOrders.Context ctx, AdvisorContext.EventText eventText) {
        Objects.requireNonNull(eventText);
        if (ctx.snapshot() == null || ctx.self() <= 0) return unavailable(ctx);
        long day = ctx.snapshot().day();
        List<String> events = ctx.snapshot().events().stream()
                .filter(event -> event.polityId() == ctx.self() || event.otherPolityId() == ctx.self())
                .filter(event -> event.day() <= day && event.day() >= day - RECENT_DAYS + 1)
                .sorted(Comparator.comparingLong(EventInfo::seq).reversed())
                .map(event -> datedEvent(event, eventText))
                .filter(text -> !text.isEmpty()).distinct().limit(2).toList();
        List<CityInfo> cities = ownCities(ctx);
        long people = cities.stream().mapToLong(CityInfo::population).sum();
        long fieldArmies = ctx.snapshot().armies().stream()
                .filter(army -> army.polityId() == ctx.self() && army.strength() > 0).count();
        String headline = "第 " + day + " 天" + (cities.isEmpty() ? "，快照中没有本国城市。"
                : "，本国有 " + cities.size() + " 座城、" + people + " 人，在外部队 " + fieldArmies + " 支。");
        Mission mission = activeMission(ctx);
        if (mission == null) mission = ctx.missions().stream().min(NEWEST_MISSION).orElse(null);
        return headline + (events.isEmpty() ? " 近 " + RECENT_DAYS + " 天的快照中没有可简报的本国事件。"
                : " 近期：" + String.join(" ", events))
                + (mission == null ? "" : " 当前委托记录：" + missionStatus(mission));
    }

    private static List<Risk> risks(CounselOrders.Context ctx, List<CityInfo> cities) {
        var risks = new ArrayList<Risk>();
        var incoming = ctx.alerts().stream().filter(a -> a.kind() == RealmAlert.Kind.INCOMING)
                .filter(a -> cities.stream().anyMatch(city -> city.id() == a.cityId()))
                .min(Comparator.comparingLong(RealmAlert.Alert::arrivalDays)
                        .thenComparing(Comparator.comparingLong(RealmAlert.Alert::troops).reversed())
                        .thenComparingInt(RealmAlert.Alert::cityId).thenComparingInt(RealmAlert.Alert::opponentPolityId));
        incoming.ifPresent(a -> risks.add(new Risk("incoming:" + a.cityId(), Urgency.INCOMING, 0,
                a.message(), a.advice(), false)));
        ctx.alerts().stream().filter(a -> a.kind() != RealmAlert.Kind.INCOMING)
                .filter(a -> a.kind() == RealmAlert.Kind.CITY_LOST
                        || cities.stream().anyMatch(city -> city.id() == a.cityId()))
                .max(Comparator.comparingLong(RealmAlert.Alert::day).thenComparingInt(RealmAlert.Alert::cityId))
                .ifPresent(a -> risks.add(new Risk("battle:" + a.cityId(), Urgency.RECENT_ATTACK, 0,
                        a.message(), a.advice(), false)));

        Map<Integer, Mission> floors = new HashMap<>();
        for (Mission mission : ctx.missions()) {
            if (mission.type() == Mission.Type.GARRISON_FLOOR && mission.state() == Mission.State.ACTIVE) {
                floors.merge(mission.cityId(), mission, (a, b) -> a.id() > b.id() ? a : b);
            }
        }
        for (CityInfo city : cities) {
            addCityRisks(risks, ctx.snapshot(), city, floors.get(city.id()));
        }
        addRelations(risks, ctx);
        risks.sort(Comparator.comparing(Risk::urgency).thenComparingDouble(Risk::measure).thenComparing(Risk::key));
        return risks;
    }

    private static void addCityRisks(List<Risk> risks, SimSnapshot snapshot, CityInfo city, Mission floor) {
        long reserve = (long) Math.max(1, city.population()) * SimRules.EXPAND_MIN_FOOD_DAYS;
        if (city.food() < reserve) {
            Urgency urgency = city.food() < 0 ? Urgency.FAMINE
                    : city.food() == 0 ? Urgency.EMPTY_STORE : Urgency.LOW_FOOD;
            String condition = switch (urgency) {
                case FAMINE -> "已断粮，口粮缺口 " + -(long) city.food();
                case EMPTY_STORE -> "粮仓见底，存粮 0";
                default -> "余粮偏少，存粮 " + city.food();
            };
            String fact = FieldBrief.cityName(city) + condition + "。";
            // 试玩的托管粮警在服务端日结发送，客户端只在玩家问策时展示。
            risks.add(new Risk("food:" + city.id(), urgency, (double) city.food() / reserve, fact,
                    foodAdvice(snapshot, city), snapshot.trialTime() < 0));
        }
        if (floor != null && city.troops() < floor.threshold()) {
            String fact = FieldBrief.cityName(city) + "驻军 " + city.troops() + "，低于委托 #" + floor.id()
                    + " 的下限 " + floor.threshold() + "。";
            risks.add(new Risk("floor:" + city.id(), Urgency.GARRISON_FLOOR, (long) city.troops() - floor.threshold(), fact,
                    "先保留守军，可检查可调兵力。", true));
        }
    }

    private static String foodAdvice(SimSnapshot snapshot, CityInfo city) {
        if (snapshot.trialTime() < 0) return "先收熟粮或打猎救急，也可以在城边多种些粮。";

        var advice = new StringBuilder("先保口粮，暂缓征兵和开拓。");
        boolean farming = false, hunting = false;
        for (var resident : snapshot.residents()) {
            if (resident.cityId() != city.id()) continue;
            farming |= resident.activity() == ResidentActivity.FARMING;
            hunting |= resident.activity() == ResidentActivity.HUNTING;
        }
        if (farming) advice.append("看到有居民正在做农活，可核对工单进展。");
        if (hunting) advice.append("看到有居民正在打猎，可等猎获入库后再核算。");
        return advice.append("选中这座城后，可问「农田工单进展」，核对田况和已入库的粮食。").toString();
    }

    private static void addRelations(List<Risk> risks, CounselOrders.Context ctx) {
        Map<Integer, Stance> relations = new HashMap<>();
        for (var stance : ctx.snapshot().stances()) {
            int other = counterpart(ctx.self(), stance.polityA(), stance.polityB());
            if (other > 0 && (stance.stanceEnum() == Stance.WAR || stance.stanceEnum() == Stance.TENSION)) {
                relations.put(other, stance.stanceEnum());
            }
        }
        for (var war : ctx.snapshot().wars()) {
            int other = counterpart(ctx.self(), war.polityA(), war.polityB());
            if (other > 0) relations.put(other, Stance.WAR);
        }
        for (var relation : relations.entrySet()) {
            int other = relation.getKey();
            boolean war = relation.getValue() == Stance.WAR;
            var polity = ctx.snapshot().polity(other);
            String name = FieldBrief.shortName(polity == null ? null : polity.name());
            if (name.isEmpty()) name = "王国 #" + other;
            else name = "「" + name + "」";
            risks.add(new Risk("border:" + other, war ? Urgency.WAR : Urgency.TENSION, other, "本国与" + name
                    + (war ? "正在交战。" : "关系紧张。"), war ? "先核对城防与在途部队。"
                    : "先留足边境守军，再评估开拓。", true));
        }
    }

    private static int counterpart(int self, int a, int b) {
        return a == self ? b : b == self ? a : 0;
    }

    private static String datedEvent(EventInfo event, AdvisorContext.EventText eventText) {
        // 没有结构化简报口径的事件留在完整日志里。
        String fallback = describeEvent(event);
        if (fallback.isEmpty()) return "";
        String rendered = shortText(eventText.of(event), 65);
        if (rendered.isEmpty() || rendered.equals(event.messageKey())) rendered = fallback;
        return "第 " + event.day() + " 天，" + sentence(rendered);
    }

    private static String describeEvent(EventInfo event) {
        var p = event.params();
        return switch (event.eventKind()) {
            case CITY_FOUNDED -> "建城：" + shortText(p.isEmpty() ? "城名未载明" : p.getFirst(), 30);
            case CITY_CAPTURED -> p.size() >= 3 ? shortText(p.get(0), 24) + "易手（"
                    + shortText(p.get(2), 14) + " → " + shortText(p.get(1), 14) + "）" : "有城市易手";
            case CAPITAL_FALL -> "一座参战王国的都城失守";
            case BATTLE -> "本国参与了一场战斗";
            case WAR_DECLARED -> "本国进入交战状态";
            case WAR_ENDED -> "本国的一场战争结束";
            case RAID_STARTED -> "本国城市遭强盗袭击";
            case RAID_ENDED -> "本国城市的一场强盗袭击结束";
            case RESIDENT_RELOCATED -> "本国有居民迁往另一座城市";
            case DISASTER_FIRE -> "本国境内出现火灾记录";
            case DISASTER_QUAKE -> "本国境内出现地震记录";
            case DISASTER_PLAGUE -> "本国境内出现瘟疫记录";
            case DISASTER_DROUGHT -> "本国境内出现旱灾记录";
            case DISASTER_FLOOD -> "本国境内出现涝灾记录";
            case DISASTER_SWARM -> "本国境内出现虫灾记录";
            default -> "";
        };
    }

    private static String missionStatus(Mission mission) {
        String state = switch (mission.state()) {
            case ACTIVE -> "执行中";
            case PAUSED -> "已暂停";
            case NEEDS_REVIEW -> "待复查";
            case EN_ROUTE -> "在途";
            case REDIRECTED -> "已改道";
            case COMPLETED -> "已完成";
            case FAILED -> "失败";
            case CANCELLED -> "已取消";
        };
        String detail = shortText(mission.report(), 65);
        return sentence("#" + mission.id() + " " + state + (detail.isEmpty() ? "" : "，" + detail));
    }

    private static String shortText(String text, int limit) {
        if (text == null) return "";
        String clean = text.replaceAll("[\\p{Cntrl}\\p{Zl}\\p{Zp}]+", " ").strip();
        return clean.codePointCount(0, clean.length()) <= limit ? clean
                : clean.substring(0, clean.offsetByCodePoints(0, limit - 1)) + "…";
    }

    private static String sentence(String text) {
        return text.isEmpty() || "。！？…".indexOf(text.charAt(text.length() - 1)) >= 0 ? text : text + "。";
    }

    private static Mission activeMission(CounselOrders.Context ctx) {
        return ctx.missions().stream().filter(m -> m.type() != Mission.Type.GARRISON_FLOOR)
                .filter(m -> m.state() != Mission.State.PAUSED && !m.state().terminal())
                .min(Comparator.comparingInt((Mission m) -> switch (m.state()) {
                    case EN_ROUTE, REDIRECTED -> 0;
                    case NEEDS_REVIEW -> 1;
                    default -> 2;
                }).thenComparing(NEWEST_MISSION)).orElse(null);
    }

    private static List<CityInfo> ownCities(CounselOrders.Context ctx) {
        if (ctx.snapshot() == null || ctx.self() <= 0) return List.of();
        return ctx.snapshot().cities().stream().filter(city -> city.polityId() == ctx.self())
                .sorted(Comparator.comparingInt(CityInfo::id)).toList();
    }

    private static CityInfo home(CounselOrders.Context ctx, List<CityInfo> cities) {
        var polity = ctx.snapshot().polity(ctx.self());
        int capital = polity == null ? 0 : polity.capitalCityId();
        return cities.stream().filter(city -> city.id() == ctx.selectedCity()).findFirst()
                .orElseGet(() -> cities.stream().filter(city -> city.id() == capital).findFirst().orElse(cities.getFirst()));
    }

    private static boolean running(CounselOrders.Context ctx) {
        return ctx.snapshot() != null && ctx.snapshot().phase() == SimSnapshot.PHASE_RUNNING;
    }

    private static String unavailable(CounselOrders.Context ctx) {
        return ctx.snapshot() == null ? "还没有收到当前对局的局势。" : "快照中没有可供判断的本国城市。";
    }

    private enum Urgency { INCOMING, FAMINE, RECENT_ATTACK, GARRISON_FLOOR, WAR, EMPTY_STORE, LOW_FOOD, TENSION }

    private record Risk(String key, Urgency urgency, double measure, String fact, String action, boolean proactive) {}

    /** 同一问题持续时只报一次，恶化或解除后复发时可再报，所有主动消息共享一分钟冷却。 */
    public static final class Tracker {
        private final Map<String, Urgency> announced = new HashMap<>();
        private int round;
        private int self;
        private long day;
        private long lastNotice;
        private boolean sent;

        public CounselOrders.Advice poll(CounselOrders.Context ctx, long nowNanos) {
            if (!running(ctx) || ctx.self() <= 0) {
                reset();
                return null;
            }
            if (self != ctx.self() || round != ctx.round()) reset();
            if (self == ctx.self() && ctx.snapshot().day() < day) return null;
            self = ctx.self();
            round = ctx.round();
            day = ctx.snapshot().day();
            List<CityInfo> cities = ownCities(ctx);
            List<Risk> active = cities.isEmpty() ? List.of() : risks(ctx, cities);
            announced.keySet().removeIf(key -> active.stream().noneMatch(r -> r.key().equals(key)));
            if (sent && nowNanos - lastNotice < ALERT_INTERVAL) return null;
            for (Risk risk : active) {
                Urgency previous = announced.get(risk.key());
                if (!risk.proactive() || previous != null && risk.urgency().compareTo(previous) >= 0) continue;
                announced.put(risk.key(), risk.urgency());
                lastNotice = nowNanos;
                sent = true;
                return new CounselOrders.Advice(risk.key(), risk.fact() + " " + risk.action());
            }
            return null;
        }

        public void reset() {
            announced.clear();
            round = 0;
            self = 0;
            day = 0;
            lastNotice = 0;
            sent = false;
        }
    }
}
