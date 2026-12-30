package com.yumo233.worldbox.advisor;

import java.util.Comparator;
import java.util.List;

import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.net.SimSnapshot.ArmyInfo;
import com.yumo233.worldbox.net.SimSnapshot.CityInfo;
import com.yumo233.worldbox.order.ArmyOrderMode;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimEvent;

/** 一份防务跟踪只认同一局、同一城、同一来军、同一支出征军。只读客户端已有情报。 */
public final class ReliefWatch {
    public record Route(int round, int city, int foe, int incoming, int unit, int front, int owner) {
        boolean threatened(SimSnapshot s, int self) {
            CityInfo town = s.city(city);
            ArmyInfo invader = s.army(incoming);
            return town != null && town.polityId() == self && moving(invader, foe, city)
                    && hostile(s, self, foe);
        }

        boolean canReturn(SimSnapshot s, int self) {
            if (s == null || s.phase() != SimSnapshot.PHASE_RUNNING || s.ending() != null
                    || !threatened(s, self) || !moving(s.army(unit), self, front)) return false;
            var ahead = s.city(front);
            return ahead != null && ahead.polityId() == owner && hostile(s, self, owner);
        }

        PlanConfirm.Relief prepare(SimSnapshot s, int self) {
            if (!canReturn(s, self)) throw new IllegalArgumentException("军情已变，请重看防务");
            return new PlanConfirm.Relief(PlanConfirm.OrderArmy.prepare(s, self, unit, city, 0, 0,
                    ArmyOrderMode.REINFORCE, 0), this, s.day());
        }

        /** 标准增援参数之后附带防务卡的见证条件。普通增援不受这组条件约束。 */
        String guard(long day) {
            return "relief:" + round + ":" + day + ":" + incoming + ":" + foe + ":" + front + ":" + owner;
        }
    }

    /** 复核网络延迟期间的局次、双方动向和城权。复用正常军令处理来检查玩家权限和驻防条件。 */
    static List<String> verify(List<String> args, SimControl sim, int self, int round) {
        if (args.size() != 4 || !args.getLast().startsWith("relief:")) return args;
        String[] parts = args.getLast().split(":", -1);
        if (parts.length != 7 || !ArmyOrderMode.REINFORCE.id().equals(args.get(2))) {
            throw new IllegalArgumentException("回援参数不完整");
        }
        try {
            int city = Integer.parseInt(args.get(1)), unit = Integer.parseInt(args.getFirst());
            var route = new Route(Integer.parseInt(parts[1]), city, Integer.parseInt(parts[4]),
                    Integer.parseInt(parts[3]), unit, Integer.parseInt(parts[5]), Integer.parseInt(parts[6]));
            long day = Long.parseLong(parts[2]);
            if (round > 0 && round == route.round() && day >= 0 && day <= sim.day() && sim.day() - day <= 3
                    && route.canReturn(SimSnapshot.from(sim, 0, 0, false, false, false, false, false, false,
                            false, false, SimSnapshot.PHASE_RUNNING, List.of()), self)) return args.subList(0, 3);
        } catch (NumberFormatException ignored) {
            throw new IllegalArgumentException("回援参数无效");
        }
        throw new IllegalArgumentException("军情已变或命令已过期，请重新核对防务");
    }

    public record Report(Route route, String headline, String unit, String news, boolean canReturn,
                         boolean canLocateCity, boolean canLocateUnit) {}

    private Route route;
    private long seen, ended = -1;
    private String clash = "", siege = "";
    private Report report;
    private int marchX, marchZ;
    private boolean returning, departed;

    public Report report() { return report; }

    void observe(SimSnapshot s, int self, int round, List<RealmAlert.Alert> alerts) {
        if (s == null || self <= 0 || round <= 0 || s.phase() != SimSnapshot.PHASE_RUNNING || s.ending() != null) {
            report = null;
            route = null;
            return;
        }
        if (route != null && route.round() == round) {
            recordBattles(s, self);
            if (!route.threatened(s, self)) {
                if (ended < 0) ended = s.day();
            } else if (ended >= 0) {
                // 同一天撤令又重发也属于一次新的威胁，旧确认卡不能复用。
                route = null;
            } else if (report != null && report.canReturn() && !route.canReturn(s, self)) {
                // 继续跟踪原军的战况，但改令、停军或易主后让旧卡永久失效。
                route = new Route(round, route.city(), route.foe(), route.incoming(), route.unit(),
                        route.front(), route.owner());
            }
        }
        if (route == null || route.round() != round || ended >= 0) {
            Route next = choose(s, self, round, alerts);
            if (next != null || route == null || route.round() != round || s.day() - ended > 5) {
                route = next;
                clash = siege = "";
                ended = -1;
                returning = departed = false;
                seen = s.events().stream().mapToLong(SimSnapshot.EventInfo::seq).max().orElse(0);
            }
        }
        report = route == null ? null : describe(s, self);
    }

    private static Route choose(SimSnapshot s, int self, int round, List<RealmAlert.Alert> alerts) {
        for (var alert : alerts) {
            if (alert.kind() != RealmAlert.Kind.INCOMING) continue;
            CityInfo city = s.city(alert.cityId());
            if (city == null || city.polityId() != self) continue;
            Comparator<ArmyInfo> nearest = Comparator.comparingLong((ArmyInfo a) -> FieldBrief.distanceTo(a, city))
                    .thenComparingInt(ArmyInfo::id);
            var enemy = s.armies().stream().filter(a -> moving(a, alert.opponentPolityId(), city.id()))
                    .min(nearest).orElse(null);
            if (enemy == null || !hostile(s, self, enemy.polityId())) continue;
            var own = s.armies().stream().filter(a -> a.polityId() == self && a.strength() > 0 && a.marching()
                    && a.targetCityId() > 0 && FieldBrief.distanceTo(a, city) > 0)
                    .filter(a -> {
                        var target = s.city(a.targetCityId());
                        return target != null && hostile(s, self, target.polityId());
                    }).min(nearest).orElse(null);
            if (own != null) return new Route(round, city.id(), enemy.polityId(), enemy.id(),
                    own.id(), own.targetCityId(), s.city(own.targetCityId()).polityId());
        }
        return null;
    }

    private static boolean moving(ArmyInfo a, int polity, int city) {
        return a != null && a.strength() > 0 && a.marching() && a.polityId() == polity && a.targetCityId() == city;
    }

    private static boolean hostile(SimSnapshot s, int self, int other) {
        return self > 0 && other > 0 && self != other && s.polity(other) != null && s.polity(self) != null
                && !RealmAlert.blocksAttack(s.polity(self), s.polity(other), AdvisorContext.stanceBetween(s, self, other));
    }

    private void recordBattles(SimSnapshot s, int self) {
        CityInfo city = s.city(route.city());
        long last = seen;
        for (var e : s.events()) {
            if (e.seq() <= seen || e.day() > s.day()) continue;
            last = Math.max(last, e.seq());
            var p = e.params();
            String id = Integer.toString(route.unit());
            if (SimEvent.KEY_FIELD_BATTLE.equals(e.messageKey()) && p.size() >= 4
                    && (e.polityId() == self && id.equals(p.get(2)) || e.otherPolityId() == self && id.equals(p.get(3)))) {
                clash = "第" + e.day() + "天（" + e.x() + "，" + e.z() + "）野战\n";
            }
            if (!SimEvent.KEY_BATTLE.equals(e.messageKey())) continue;
            if (city != null && e.x() == city.x() && e.z() == city.z() && e.otherPolityId() == self
                    && e.polityId() == route.foe() && p.size() >= 4 && "0".equals(p.get(2))
                    && Integer.toString(route.incoming()).equals(p.get(3))) {
                siege = "第" + e.day() + "天守住本次攻城\n";
            }
            if (e.polityId() == self && p.size() >= 4 && id.equals(p.get(3))) {
                clash = "第" + e.day() + "天，第" + id + "军已接战攻城\n";
            }
        }
        seen = last;
    }

    private Report describe(SimSnapshot s, int self) {
        CityInfo city = s.city(route.city()), front = s.city(route.front());
        ArmyInfo unit = s.army(route.unit());
        boolean present = unit != null && unit.polityId() == self && unit.strength() > 0;
        String title = name(city, route.city());
        if (ended < 0) {
            ArmyInfo enemy = s.army(route.incoming());
            title = polity(s, route.foe()) + "第" + enemy.id() + "军攻向" + title + "\n" + enemy.strength() + "兵，距城"
                    + FieldBrief.distanceTo(enemy, city) + "格";
        } else if (city != null && city.polityId() != self) title += "现由" + polity(s, city.polityId()) + "控制";
        else title += city == null ? "情报中断" : "仍属我方，未再观察到该军攻城";
        if (!moving(unit, self, route.city())) returning = departed = false;
        String status = "第" + route.unit() + "军";
        if (!present) status += "已不在我方军报中";
        else {
            status += "（" + unit.strength() + "兵）";
            if (moving(unit, self, route.city()) && city != null && city.polityId() == self) {
                if (!returning) { marchX = unit.x(); marchZ = unit.z(); }
                departed |= marchX != unit.x() || marchZ != unit.z();
                returning = true;
                status += (departed ? "回援途中" : "已接回援令") + "，距城" + FieldBrief.distanceTo(unit, city) + "格";
            } else if (city != null && city.polityId() == self && !unit.marching() && FieldBrief.distanceTo(unit, city) == 0) {
                status += "已到城驻防";
            } else if (unit.marching()) {
                status += "正往" + name(s.city(unit.targetCityId()), unit.targetCityId());
                if (route.canReturn(s, self)) {
                    long distance = FieldBrief.distanceTo(unit, city);
                    status += "\n回援" + distance + "格，按现速约" + Math.ceilDiv(distance, Math.max(1, s.marchSpeed())) + "天";
                }
            } else status += "驻于（" + unit.x() + "，" + unit.z() + "）";
        }
        String other = front == null ? "前线情报中断" : name(front, route.front()) + "现属" + polity(s, front.polityId());
        return new Report(route, title, status, clash + siege + other, route.canReturn(s, self), city != null, present);
    }

    private static String name(CityInfo city, int id) {
        return city == null ? "城#" + id : FieldBrief.shortName(city.name()) + "#" + id;
    }

    private static String polity(SimSnapshot s, int id) {
        return s.polity(id) == null ? "王国#" + id : FieldBrief.shortName(s.polity(id).name());
    }
}
