package com.yumo233.worldbox.advisor;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.net.SimSnapshot.ArmyInfo;
import com.yumo233.worldbox.net.SimSnapshot.CityInfo;
import com.yumo233.worldbox.net.SimSnapshot.EventInfo;
import com.yumo233.worldbox.net.SimSnapshot.PolityInfo;
import com.yumo233.worldbox.net.SimSnapshot.StanceInfo;
import com.yumo233.worldbox.sim.SimEvent;
import com.yumo233.worldbox.sim.SimEventKind;
import com.yumo233.worldbox.sim.SimRules;
import com.yumo233.worldbox.sim.Stance;

/** 本国军情。只读公开快照，按对局和玩家王国记忆近期战事。 */
public final class RealmAlert {
    private static final int ATTACK_DAYS = 3;
    private static final int LOSS_DAYS = SimRules.PEACE_COOLDOWN_DAYS + 4;
    private static final Update EMPTY = new Update(List.of(), List.of());

    private RealmAlert() {}

    public enum Kind { INCOMING, ATTACKED, CITY_LOST }

    public record Alert(Kind kind, int cityId, int opponentPolityId, long day, String message, String advice,
                        long troops, long arrivalDays) {
        public Alert(Kind kind, int cityId, int opponentPolityId, long day, String message, String advice) {
            this(kind, cityId, opponentPolityId, day, message, advice, 0, 0);
        }
    }

    /** active 用于持续显示；newlyRaised 用于一次性提示。 */
    public record Update(List<Alert> active, List<Alert> newlyRaised) {
        public Update {
            active = List.copyOf(active);
            newlyRaised = List.copyOf(newlyRaised);
        }
    }

    public static final class Tracker {
        private final int selfPolityId;
        private final Map<Integer, EventInfo> recentByCity = new HashMap<>();
        private Set<Threat> previousIncoming = Set.of();
        private long lastSequence;
        private SimSnapshot previousSnapshot;
        private Update steady = EMPTY;

        /** 每局为玩家自己的王国建一个。旁观者可传 0。 */
        public Tracker(int selfPolityId) {
            this.selfPolityId = selfPolityId;
        }

        public Update observe(SimSnapshot snapshot) {
            if (snapshot == null || selfPolityId <= 0) return EMPTY;
            if (previousSnapshot == snapshot || previousSnapshot != null && snapshot.day() < previousSnapshot.day()) {
                return steady;
            }
            Map<Integer, CityInfo> cities = new HashMap<>();
            Map<Site, Integer> cityAt = new HashMap<>();
            boolean hasOwnCity = false;
            for (CityInfo city : snapshot.cities()) {
                cities.put(city.id(), city);
                cityAt.put(new Site(city.x(), city.z()), city.id());
                hasOwnCity |= city.polityId() == selfPolityId;
            }
            Map<Integer, PolityInfo> polities = new HashMap<>();
            snapshot.polities().forEach(polity -> polities.put(polity.id(), polity));
            Map<Integer, StanceInfo> relations = new HashMap<>();
            for (StanceInfo relation : snapshot.stances()) {
                if (relation.polityA() == selfPolityId) relations.put(relation.polityB(), relation);
                if (relation.polityB() == selfPolityId) relations.put(relation.polityA(), relation);
            }
            PolityInfo self = polities.get(selfPolityId);
            boolean ended = snapshot.phase() == SimSnapshot.PHASE_ENDED || snapshot.ending() != null;
            int speed = Math.max(1, snapshot.marchSpeed());
            Map<Threat, Approach> incoming = new HashMap<>();
            List<ArmyInfo> ownArmies = new ArrayList<>();
            if (!ended && hasOwnCity) {
                for (ArmyInfo army : snapshot.armies()) {
                    if (army.strength() <= 0 || army.polityId() <= 0) continue;
                    if (army.polityId() == selfPolityId) {
                        ownArmies.add(army);
                        continue;
                    }
                    CityInfo target = cities.get(army.targetCityId());
                    if (target == null || target.polityId() != selfPolityId
                            || blocksAttack(self, polities.get(army.polityId()), relations.get(army.polityId()))) continue;
                    long distance = FieldBrief.distanceTo(army, target);
                    if (army.marching() || distance == 0) {
                        incoming.merge(new Threat(target.id(), army.polityId()), new Approach(distance, army.strength()),
                                Approach::combine);
                    }
                }
            }

            List<Alert> active = new ArrayList<>();
            List<Alert> raised = new ArrayList<>();
            var arrivals = incoming.entrySet().stream().sorted(Comparator
                    .comparingLong((Map.Entry<Threat, Approach> entry) -> entry.getValue().distance())
                    .thenComparingInt(entry -> entry.getKey().cityId())
                    .thenComparingInt(entry -> entry.getKey().opponent())).toList();
            for (var entry : arrivals) {
                Threat threat = entry.getKey();
                Approach approach = entry.getValue();
                CityInfo city = cities.get(threat.cityId());
                long days = Math.ceilDiv(approach.distance(), speed);
                String location = approach.distance() == 0 ? "已到城下"
                        : "最近距城 " + approach.distance() + " 格，按当前速度约 " + days + " 天抵达";
                String message = polityName(polities, threat.opponent()) + "正攻向" + FieldBrief.cityName(city)
                        + "，" + approach.troops() + " 兵，" + location + "。";
                Alert alert = new Alert(Kind.INCOMING, city.id(), threat.opponent(), snapshot.day(), message,
                        reinforcement(city, days, speed, ownArmies), approach.troops(), days);
                active.add(alert);
                if (!previousIncoming.contains(threat)) raised.add(alert);
            }

            long seen = lastSequence;
            remember(snapshot, cityAt);
            recentByCity.entrySet().removeIf(entry -> !stillRelevant(snapshot.day(), cities.get(entry.getKey()), entry.getValue()));
            var recent = recentByCity.entrySet().stream().sorted(Map.Entry.<Integer, EventInfo>comparingByValue(
                    Comparator.comparingLong(EventInfo::seq).reversed())).toList();
            for (var entry : recent) {
                CityInfo city = cities.get(entry.getKey());
                EventInfo event = entry.getValue();
                int opponent = event.polityId();
                String target = FieldBrief.cityName(city);
                String foe = polityName(polities, opponent);
                String when = "第 " + event.day() + " 天，";
                Alert alert;
                boolean announce;
                if (event.eventKind() == SimEventKind.CITY_CAPTURED) {
                    String advice = recapture(ended, hasOwnCity, self, polities.get(opponent), relations.get(opponent));
                    alert = new Alert(Kind.CITY_LOST, city.id(), opponent, event.day(),
                            when + target + "被" + foe + "占领，目前驻军 " + city.troops() + "。", advice);
                    announce = true;
                } else {
                    Threat threat = new Threat(city.id(), opponent);
                    if (incoming.containsKey(threat)) continue;
                    alert = new Alert(Kind.ATTACKED, city.id(), opponent, event.day(),
                            when + foe + "攻打了" + target + "，目前仍由我方控制。",
                            "可复查城防，给后续增援留出兵力。");
                    // 守方折损小于或等于攻方时，御前战报已经有胜战演出。
                    announce = lacksVictoryBulletin(event) && !previousIncoming.contains(threat)
                            && !recentlyAttacked(threat, snapshot.day());
                }
                active.add(alert);
                if (previousSnapshot != null && event.seq() > seen && announce) raised.add(alert);
            }

            previousSnapshot = snapshot;
            previousIncoming = Set.copyOf(incoming.keySet());
            steady = new Update(active, List.of());
            return raised.isEmpty() ? steady : new Update(steady.active(), raised);
        }

        private boolean recentlyAttacked(Threat threat, long day) {
            return steady.active().stream().anyMatch(alert -> alert.kind() == Kind.ATTACKED
                    && alert.cityId() == threat.cityId() && alert.opponentPolityId() == threat.opponent()
                    && day - alert.day() <= ATTACK_DAYS);
        }

        private void remember(SimSnapshot snapshot, Map<Site, Integer> cityAt) {
            long newest = lastSequence;
            for (EventInfo event : snapshot.events()) {
                if (event.seq() <= lastSequence || event.day() < 0 || event.day() > snapshot.day()) continue;
                newest = Math.max(newest, event.seq());
                if (snapshot.day() - event.day() > LOSS_DAYS) continue;
                SimEventKind kind = event.eventKind();
                boolean ownership = kind == SimEventKind.CITY_CAPTURED || kind == SimEventKind.CITY_FOUNDED
                        || kind == SimEventKind.CITY_DESTROYED;
                boolean siege = kind == SimEventKind.BATTLE && event.otherPolityId() == selfPolityId
                        && SimEvent.KEY_BATTLE.equals(event.messageKey()) && event.params().size() >= 3
                        && "0".equals(event.params().get(2));
                if (!ownership && !siege) continue;
                Integer cityId = cityAt.get(new Site(event.x(), event.z()));
                if (cityId != null) {
                    recentByCity.merge(cityId, event, (a, b) -> a.seq() > b.seq() ? a : b);
                }
            }
            lastSequence = newest;
        }

        private boolean stillRelevant(long day, CityInfo city, EventInfo event) {
            if (city == null || city.x() != event.x() || city.z() != event.z()
                    || event.otherPolityId() != selfPolityId
                    || event.polityId() <= 0 || event.polityId() == selfPolityId) return false;
            return switch (event.eventKind()) {
                case CITY_CAPTURED -> city.polityId() == event.polityId() && day - event.day() <= LOSS_DAYS;
                case BATTLE -> city.polityId() == selfPolityId && day - event.day() <= ATTACK_DAYS;
                default -> false;
            };
        }
    }

    private static boolean blocksAttack(PolityInfo self, PolityInfo other, StanceInfo relation) {
        if (relation != null && switch (relation.stanceEnum()) {
            case TRUCE, ALLIANCE, VASSAL -> true;
            default -> false;
        }) return true;
        if (self == null || other == null) return false;
        return self.allyPolityIds().contains(other.id()) || other.allyPolityIds().contains(self.id())
                || self.allianceId() > 0 && self.allianceId() == other.allianceId()
                || self.vassalOf() == other.id() || other.vassalOf() == self.id();
    }

    private static String reinforcement(CityInfo city, long enemyDays, int speed, List<ArmyInfo> ownArmies) {
        ArmyInfo closest = null;
        long distance = Long.MAX_VALUE;
        for (ArmyInfo army : ownArmies) {
            long away = FieldBrief.distanceTo(army, city);
            if (army.targetCityId() == city.id() && army.marching()) {
                return "已有本国援军在路上，可核对抵达时间，暂缓抽调城中守军。";
            }
            if (army.targetCityId() != 0 || army.marching() || away == 0) continue;
            if (closest == null || away < distance || away == distance && army.id() < closest.id()) {
                closest = army;
                distance = away;
            }
        }
        if (closest != null && Math.ceilDiv(distance, speed) < enemyDays) {
            return "可核对原防区后，考虑调军队 #" + closest.id() + " 增援，约 "
                    + Math.ceilDiv(distance, speed) + " 天可到。";
        }
        return "建议先保留驻军、稳住城防，再核对附近可调兵力。";
    }

    private static String recapture(boolean ended, boolean hasOwnCity, PolityInfo self, PolityInfo other,
                                    StanceInfo relation) {
        if (ended || !hasOwnCity) return "可查看战果与城池现状。";
        if (relation != null && relation.stanceEnum() == Stance.TRUCE) {
            String wait = relation.daysLeft() > 0 ? "停战还剩 " + relation.daysLeft() + " 天。" : "双方仍在停战。";
            return wait + "可先整军，期满后再评估反攻。";
        }
        if (blocksAttack(self, other, relation)) return "当前外交关系限制出兵，可关注城池现状。";
        return "可核对守军、城墙和自己的可调兵力，再考虑反攻。";
    }

    private static String polityName(Map<Integer, PolityInfo> polities, int id) {
        PolityInfo polity = polities.get(id);
        String name = FieldBrief.shortName(polity == null ? null : polity.name());
        return name.isEmpty() ? "王国 #" + id : "「" + name + "」";
    }

    private static boolean lacksVictoryBulletin(EventInfo event) {
        try {
            int attackerLosses = Integer.parseInt(event.params().get(0));
            int defenderLosses = Integer.parseInt(event.params().get(1));
            return attackerLosses >= 0 && attackerLosses < defenderLosses;
        } catch (NumberFormatException ignored) {
            return false;
        }
    }

    private record Site(int x, int z) {}

    private record Threat(int cityId, int opponent) {}

    private record Approach(long distance, long troops) {
        Approach combine(Approach next) {
            return new Approach(Math.min(distance, next.distance()), troops + next.troops());
        }
    }
}
