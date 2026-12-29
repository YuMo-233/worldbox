package com.yumo233.worldbox.sim.internal;

import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.Polity;
import com.yumo233.worldbox.sim.Resident;
import com.yumo233.worldbox.sim.ResidentDuty;
import com.yumo233.worldbox.sim.SimEvent;
import com.yumo233.worldbox.sim.SimEventKind;
import com.yumo233.worldbox.sim.SimStateRecord;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 王位由首都名册中的一位具名平民担任。名册中的 KING 是现任国王的存档标记。 */
final class RoyalSuccession {

    private record Reign(Resident holder, String lastName) {
        Reign(Resident holder) { this(holder, holder.name); }
        boolean vacant() { return holder == null; }
        String name() { return vacant() || !isNamed(holder) ? lastName : holder.name; }
    }

    void restoreVacancies(SimStateRecord saved, SimState state) {
        for (var seat : saved.vacancies) {
            if (state.polities.containsKey(seat.polityId()) && !seat.previousName().isBlank()) {
                reigns.putIfAbsent(seat.polityId(), new Reign(null, seat.previousName()));
            }
        }
    }

    void exportVacancies(SimStateRecord saved) {
        reigns.entrySet().stream().filter(entry -> entry.getValue().vacant())
                .sorted(Map.Entry.comparingByKey()).forEach(entry -> saved.vacancies.add(
                        new SimStateRecord.VacancyRecord(entry.getKey(), entry.getValue().name())));
    }

    private final Map<Integer, Reign> reigns = new HashMap<>();

    void clear() {
        this.reigns.clear();
    }

    /** 恢复已在位的国王，首都以外的旧标记和重复标记退回平民。 */
    static void restore(SandboxSim sim) {
        SimState state = sim.state;
        Map<Integer, Reign> reigns = state.royalSuccession.reigns;
        reigns.clear();
        for (City city : state.cities.values()) {
            Polity owner = state.polities.get(city.polityId);
            Resident holder = null;
            for (Resident resident : state.residentsByCity.getOrDefault(city.id, List.of())) {
                if (resident.duty != ResidentDuty.KING) {
                    continue;
                }
                resident.duty = ResidentDuty.CITIZEN;
                if (owner != null && owner.capitalCityId == city.id && isNamed(resident)
                        && (holder == null || resident.id < holder.id)) {
                    holder = resident;
                }
            }
            if (holder != null) {
                holder.duty = ResidentDuty.KING;
                reigns.put(owner.id, new Reign(holder));
            }
        }
    }

    /** 让迁居、征兵和伤亡按原有兵民职业结算。日末再挂回王位标记。 */
    static void beginDay(SandboxSim sim) {
        for (Reign reign : sim.state.royalSuccession.reigns.values()) {
            if (!reign.vacant() && reign.holder().duty == ResidentDuty.KING) {
                reign.holder().duty = ResidentDuty.CITIZEN;
            }
        }
    }

    /** 在当天的伤亡、攻城和迁居完成后，为仍然存在的王国结算继任。 */
    static void settle(SandboxSim sim) {
        SimState state = sim.state;
        Map<Integer, Reign> reigns = state.royalSuccession.reigns;
        // 先记下本日开场的各国君主，避免两座首都易手时一位旧王被另一国当场加冕。
        Set<Resident> incumbentsAtDayStart = new HashSet<>();
        for (Reign reign : reigns.values()) {
            if (!reign.vacant()) {
                incumbentsAtDayStart.add(reign.holder());
            }
        }
        reigns.keySet().retainAll(state.polities.keySet());
        for (Polity polity : state.polities.values()) {
            Reign previous = reigns.get(polity.id);
            City seat = state.cities.get(polity.capitalCityId);
            if (seat != null && seat.polityId != polity.id) {
                seat = null;
            }
            List<Resident> roster = seat == null ? List.of()
                    : state.residentsByCity.getOrDefault(seat.id, List.of());
            Resident holder = select(roster, previous, incumbentsAtDayStart);
            if (holder == null) {
                if (previous != null && !previous.vacant()) {
                    emit(sim, polity, seat, SimEvent.KEY_ROYAL_VACANCY,
                            polity.name, previous.name());
                    reigns.put(polity.id, new Reign(null, previous.name()));
                }
                continue;
            }

            holder.duty = ResidentDuty.KING;
            if (previous == null || previous.vacant() || holder != previous.holder()) {
                reigns.put(polity.id, new Reign(holder));
                if (previous != null) {
                    emit(sim, polity, seat, SimEvent.KEY_ROYAL_SUCCESSION,
                            polity.name, previous.name(), holder.name);
                }
            }
        }
    }

    private static Resident select(List<Resident> roster, Reign previous, Set<Resident> incumbentsAtDayStart) {
        Resident incumbent = previous == null || previous.vacant() ? null : previous.holder();
        if (incumbent != null && isNamed(incumbent)
                && (incumbent.duty == ResidentDuty.CITIZEN || incumbent.duty == ResidentDuty.KING)
                && roster.contains(incumbent)) {
            return incumbent;
        }

        Resident oldest = null;
        Resident newest = null;
        for (Resident resident : roster) {
            if (!eligibleHeir(resident, incumbentsAtDayStart)) {
                continue;
            }
            if (oldest == null || resident.id < oldest.id) {
                oldest = resident;
            }
            if (newest == null || resident.id > newest.id) {
                newest = resident;
            }
        }
        if (oldest == newest) {
            return oldest;
        }

        // 避开靠前的征兵顺位与尾部的批量减员。距离相同，优先编号小的居民。
        long midpointTwice = (long) oldest.id + newest.id;
        Resident choice = oldest;
        long distance = midpointTwice - 2L * oldest.id;
        for (Resident resident : roster) {
            if (!eligibleHeir(resident, incumbentsAtDayStart)) {
                continue;
            }
            long candidateDistance = Math.abs(2L * resident.id - midpointTwice);
            if (candidateDistance < distance || (candidateDistance == distance && resident.id < choice.id)) {
                choice = resident;
                distance = candidateDistance;
            }
        }
        return choice;
    }

    private static boolean eligibleHeir(Resident resident, Set<Resident> incumbentsAtDayStart) {
        return resident.duty == ResidentDuty.CITIZEN && isNamed(resident) && !incumbentsAtDayStart.contains(resident);
    }

    private static boolean isNamed(Resident resident) {
        return resident.id > 0 && resident.name != null && !resident.name.isBlank();
    }

    private static void emit(SandboxSim sim, Polity polity, City seat, String key, Object... params) {
        int x = seat == null ? SimEvent.NO_POS : seat.x;
        int z = seat == null ? SimEvent.NO_POS : seat.z;
        sim.emit(SimEventKind.ROYAL_SUCCESSION, polity.id, 0, x, z, key, params);
    }
}
