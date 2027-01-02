package com.yumo233.worldbox.sim.internal;

import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.Polity;
import com.yumo233.worldbox.sim.Resident;
import com.yumo233.worldbox.sim.ResidentDuty;
import com.yumo233.worldbox.sim.SimEvent;
import com.yumo233.worldbox.sim.SimEventKind;
import com.yumo233.worldbox.sim.SimRules;
import com.yumo233.worldbox.sim.SimStateRecord;
import java.util.Comparator;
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
    private final Map<Integer, Integer> lostCapitals = new HashMap<>();

    void clear() {
        this.reigns.clear();
        this.lostCapitals.clear();
    }

    void restoreLostCapitals(SimStateRecord saved, SimState state) {
        if (saved.lostCapitals == null) {
            return;
        }
        for (var loss : saved.lostCapitals) {
            if (isLostCapital(state, loss.polityId(), loss.cityId())) {
                lostCapitals.putIfAbsent(loss.polityId(), loss.cityId());
            }
        }
    }

    void exportLostCapitals(SimStateRecord saved, SimState state) {
        lostCapitals.entrySet().stream().sorted(Map.Entry.comparingByKey())
                .filter(loss -> isLostCapital(state, loss.getKey(), loss.getValue()))
                .forEach(loss -> saved.lostCapitals.add(
                        new SimStateRecord.LostCapitalRecord(loss.getKey(), loss.getValue())));
    }

    private static boolean isLostCapital(SimState state, int polityId, int cityId) {
        City city = state.cities.get(cityId);
        return state.polities.containsKey(polityId) && city != null && city.polityId != polityId;
    }

    /** 王宫易手后的撤离在本场伤亡之后结算。首座失都在本国夺回前保持为故都。 */
    void capitalFell(SandboxSim sim, Polity polity, City fallen, int occupier) {
        if (polity.capitalCityId != 0) {
            Integer previousLoss = lostCapitals.get(polity.id);
            if (previousLoss == null || !isLostCapital(sim.state, polity.id, previousLoss)) {
                lostCapitals.put(polity.id, fallen.id);
            }
        } else {
            lostCapitals.remove(polity.id);
        }

        Reign former = reigns.get(polity.id);
        if (former == null || former.vacant()) {
            return;
        }
        Resident incumbent = sim.resident(former.holder().id);
        if (incumbent == null) {
            emitFate(sim, polity, fallen, occupier, SimEvent.KEY_ROYAL_COURT_FALLEN,
                    former.name(), fallen.name);
            return;
        }

        City refuge = chooseRefuge(sim, polity, fallen, incumbent);
        if (refuge != null) {
            Resident arrived = incumbent.cityId == refuge.id ? incumbent : sim.moveRoyalResident(incumbent, fallen, refuge);
            polity.capitalCityId = refuge.id;
            reigns.put(polity.id, new Reign(arrived));
            emitFate(sim, polity, refuge, occupier, SimEvent.KEY_ROYAL_COURT_RETREAT,
                    arrived.name, fallen.name, refuge.name);
        } else {
            if (incumbent.cityId == fallen.id && incumbent.duty == ResidentDuty.KING) {
                incumbent.duty = ResidentDuty.CITIZEN;
            }
            emitFate(sim, polity, fallen, occupier, SimEvent.KEY_ROYAL_COURT_STRANDED,
                    incumbent.name, fallen.name);
        }
    }

    private static City chooseRefuge(SandboxSim sim, Polity polity, City fallen, Resident incumbent) {
        if (!isNamed(incumbent) || !canHoldCourt(incumbent) || polity.capitalCityId == 0) {
            return null;
        }
        if (incumbent.cityId != fallen.id) {
            // 当日普通过境迁居已将本人安置在本国另一城。
            City home = sim.city(incumbent.cityId);
            return home != null && home.polityId == polity.id ? home : null;
        }
        if (sim.rosterSize(fallen.id) <= 1) {
            return null;
        }
        return polity.cityIds.stream().map(sim::city)
                .filter(city -> city != null && city.polityId == polity.id && city.id != fallen.id)
                .filter(city -> city.food > city.population && city.troops <= sim.rosterSize(city.id)
                        && city.population < SimRules.capacityFor(sim.foodYieldAt(city.x, city.z)))
                .min(Comparator.comparingLong((City city) -> SiteSelector.squaredDistance(
                                fallen.x, fallen.z, city.x, city.z))
                        .thenComparingInt(city -> city.id))
                .orElse(null);
    }

    /** 王都整城并入本国接收城后，让王位跟随名册中同编号的居民。 */
    void refugeMerged(SandboxSim sim, Polity polity, City from, City to) {
        if (polity.capitalCityId != from.id) return;
        polity.capitalCityId = to.id;
        Reign reign = reigns.get(polity.id);
        if (reign == null || reign.vacant()) return;
        Resident king = sim.resident(reign.holder().id);
        if (king != null && king.cityId == to.id) reigns.put(polity.id, new Reign(king));
    }

    void cityRetaken(SandboxSim sim, Polity polity, City city, int formerOwner) {
        if (!lostCapitals.remove(polity.id, city.id)) {
            return;
        }
        City seat = sim.city(polity.capitalCityId);
        if (seat != null) {
            emitFate(sim, polity, city, formerOwner, SimEvent.KEY_ROYAL_HOMELAND_RECLAIMED,
                    city.name, seat.name);
        }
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
                holder.job = com.yumo233.worldbox.sim.ResidentJob.NONE;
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

    /** 有替补平民时保留在位国王，同时维持征兵人数。退入新城的旧王编号可能早于当地老兵。 */
    void preserveIncumbents(SandboxSim sim) {
        var state = sim.state;
        for (Polity polity : state.polities.values()) {
            Reign reign = reigns.get(polity.id);
            if (reign == null || reign.vacant() || reign.holder().duty != ResidentDuty.SOLDIER
                    || reign.holder().cityId != polity.capitalCityId) {
                continue;
            }
            List<Resident> roster = state.residentsByCity.getOrDefault(polity.capitalCityId, List.of());
            if (roster.contains(reign.holder())) {
                roster.stream().filter(resident -> resident.duty == ResidentDuty.CITIZEN && !resident.childAt(state.day))
                        .filter(resident -> !sim.usesPhysicalFood() || !sim.roster.carryingSupplies(resident.cityId, resident.id))
                        .min(Comparator.comparingInt(resident -> resident.id)).ifPresent(replacement -> {
                            replacement.duty = ResidentDuty.SOLDIER;
                            replacement.job = com.yumo233.worldbox.sim.ResidentJob.WARRIOR;
                            reign.holder().duty = ResidentDuty.CITIZEN;
                            state.nearby.invalidateResidentSample();
                        });
            }
        }
    }

    /** 在当天的伤亡、攻城和迁居完成后，为仍然存在的王国结算继任。 */
    static void settle(SandboxSim sim) {
        SimState state = sim.state;
        Map<Integer, Reign> reigns = state.royalSuccession.reigns;
        // 先记下本日开场的各国君主，避免两座首都易手时一位旧王被另一国当场加冕。
        Set<Integer> incumbentsAtDayStart = new HashSet<>();
        for (Reign reign : reigns.values()) {
            if (!reign.vacant()) {
                incumbentsAtDayStart.add(reign.holder().id);
            }
        }
        reigns.keySet().retainAll(state.polities.keySet());
        state.royalSuccession.lostCapitals.entrySet().removeIf(
                loss -> !isLostCapital(state, loss.getKey(), loss.getValue()));
        for (Polity polity : state.polities.values()) {
            Reign previous = reigns.get(polity.id);
            City seat = chooseSeat(sim, polity);
            List<Resident> roster = seat == null ? List.of()
                    : state.residentsByCity.getOrDefault(seat.id, List.of());
            Resident holder = select(sim, roster, previous, incumbentsAtDayStart);
            if (holder == null) {
                if (previous != null && !previous.vacant()) {
                    emit(sim, polity, seat, SimEvent.KEY_ROYAL_VACANCY,
                            polity.name, previous.name());
                    reigns.put(polity.id, new Reign(null, previous.name()));
                }
                continue;
            }

            holder.duty = ResidentDuty.KING;
            holder.job = com.yumo233.worldbox.sim.ResidentJob.NONE;
            if (previous == null || previous.vacant() || holder != previous.holder()) {
                reigns.put(polity.id, new Reign(holder));
                if (previous != null) {
                    emit(sim, polity, seat, SimEvent.KEY_ROYAL_SUCCESSION,
                            polity.name, previous.name(), holder.name);
                }
            }
        }
    }

    private static City chooseSeat(SandboxSim sim, Polity polity) {
        City seat = sim.city(polity.capitalCityId);
        boolean existingSeat = seat != null && seat.polityId == polity.id;
        if (existingSeat && sim.rosterSize(seat.id) > 0) return seat;
        City replacement = polity.cityIds.stream().map(sim::city)
                .filter(city -> city != null && city.polityId == polity.id)
                .filter(city -> sim.rosterSize(city.id) > 0 && !sim.relocating(city.id))
                .min(Comparator.comparingInt(city -> city.id)).orElse(existingSeat ? seat : null);
        polity.capitalCityId = replacement == null ? 0 : replacement.id;
        return replacement;
    }

    private static Resident select(SandboxSim sim, List<Resident> roster, Reign previous, Set<Integer> incumbentsAtDayStart) {
        Resident incumbent = previous == null || previous.vacant() ? null : previous.holder();
        if (incumbent != null && isNamed(incumbent) && canHoldCourt(incumbent)
                && roster.contains(incumbent) && !delivering(sim, incumbent)) {
            return incumbent;
        }

        Resident oldest = null;
        Resident newest = null;
        for (Resident resident : roster) {
            if (!eligibleHeir(sim, resident, incumbentsAtDayStart)) {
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
            if (!eligibleHeir(sim, resident, incumbentsAtDayStart)) {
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

    private static boolean eligibleHeir(SandboxSim sim, Resident resident, Set<Integer> incumbentsAtDayStart) {
        return resident.duty == ResidentDuty.CITIZEN && isNamed(resident) && !incumbentsAtDayStart.contains(resident.id)
                && !delivering(sim, resident);
    }

    // 王位会解除原工种。先让搬运人和猎人交货，无人可选时保留空位。
    private static boolean delivering(SandboxSim sim, Resident resident) {
        return sim.usesPhysicalFood() && sim.roster.carryingSupplies(resident.cityId, resident.id);
    }

    private static boolean canHoldCourt(Resident resident) {
        return resident.duty == ResidentDuty.CITIZEN || resident.duty == ResidentDuty.KING;
    }

    private static boolean isNamed(Resident resident) {
        return resident.job != com.yumo233.worldbox.sim.ResidentJob.CHILD && resident.id > 0 && resident.name != null && !resident.name.isBlank();
    }

    private static void emit(SandboxSim sim, Polity polity, City seat, String key, Object... params) {
        int x = seat == null ? SimEvent.NO_POS : seat.x;
        int z = seat == null ? SimEvent.NO_POS : seat.z;
        String history = SimEvent.KEY_ROYAL_SUCCESSION.equals(key)
                ? ChronicleText.names(polity.name, (String) params[1], (String) params[2])
                : ChronicleText.names(polity.name, (String) params[1]);
        sim.emitChronicleEvent(SimEventKind.ROYAL_SUCCESSION, polity.id, 0, x, z, key, history, params);
    }

    private static void emitFate(SandboxSim sim, Polity polity, City at, int otherPolityId,
                                 String key, String... names) {
        String[] params = new String[names.length + 1];
        params[0] = polity.name;
        System.arraycopy(names, 0, params, 1, names.length);
        sim.emitChronicleEvent(SimEventKind.ROYAL_SUCCESSION, polity.id, otherPolityId, at.x, at.z,
                key, ChronicleText.names(params), (Object[]) params);
    }
}
