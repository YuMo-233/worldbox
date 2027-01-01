package com.yumo233.worldbox.sim.internal;

import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.CityTrend;
import com.yumo233.worldbox.sim.CityTrend.Cause;
import com.yumo233.worldbox.sim.SimStateRecord.CityTrendRecord;
import com.yumo233.worldbox.sim.SimStateRecord.CityTrendDayRecord;

import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 一天结束后统一发布；快照可以复用已经发布的不可变记录。 */
final class CityTrendLedger {
    private Map<Integer, List<CityTrendDayRecord>> history = Map.of();
    private final Map<Integer, Integer> pendingExpansion = new HashMap<>();
    private final Map<Integer, DailyNotes> notes = new HashMap<>();
    private record Losses(int owner, EnumSet<Cause> reasons) {}
    private final Map<Integer, Losses> losses = new HashMap<>();
    private boolean settling;

    void loss(City city, Cause reason) {
        if (city == null) return;
        losses.compute(city.id, (id, old) -> old != null && old.owner == city.polityId
                ? old : new Losses(city.polityId, EnumSet.noneOf(Cause.class))).reasons.add(reason);
    }

    void beginDay() {
        settling = true;
    }

    void harvest(City city, int produced, int consumed) {
        if (settling) notes.put(city.id, new DailyNotes(city, produced, consumed));
    }

    void cause(City city, Cause cause) {
        DailyNotes note = notes.get(city.id);
        if (note != null && note.owner == city.polityId) note.causes.add(cause);
    }

    void settled(City city) {
        DailyNotes note = notes.get(city.id);
        if (note != null) note.settledPopulation = city.population;
    }

    void expansion(City city) {
        pendingExpansion.put(city.id, city.polityId);
    }

    void closeDay(long day, Collection<City> cities) {
        Map<Integer, List<CityTrendDayRecord>> next = new HashMap<>();
        for (City city : cities) {
            List<CityTrendDayRecord> previous = history.getOrDefault(city.id, List.of());
            CityTrendDayRecord last = previous.isEmpty() ? null : previous.getLast();
            DailyNotes note = notes.get(city.id);
            boolean sameOwner = note != null && note.owner == city.polityId;
            EnumSet<Cause> causes = sameOwner ? note.causes : EnumSet.noneOf(Cause.class);
            if ((note != null && !sameOwner) || (last != null && last.polityId() != city.polityId)) {
                causes.add(Cause.OWNERSHIP_CHANGED);
            }
            if (previous.isEmpty() && city.foundedDay >= day - 1 && city.foundedDay <= day) {
                causes.add(Cause.FOUNDED);
            }
            if (pendingExpansion.getOrDefault(city.id, 0) == city.polityId) {
                causes.add(Cause.EXPANSION);
            }
            Losses loss = losses.get(city.id);
            if (loss != null && loss.owner == city.polityId) causes.addAll(loss.reasons);
            else if (sameOwner && !causes.contains(Cause.EXPANSION) && (note.settledPopulation != city.population
                    || last != null && last.polityId() == city.polityId
                    && last.value().population() != note.openingPopulation)) {
                causes.add(Cause.OTHER_POPULATION_CHANGE);
            }
            var sample = new CityTrend.Day(day, city.population, city.food, city.troops,
                    sameOwner ? note.produced : 0, sameOwner ? note.consumed : 0, List.copyOf(causes));
            List<CityTrendDayRecord> window = new ArrayList<>(CityTrend.HISTORY_DAYS);
            for (var entry : previous) {
                if (withinWindow(entry.value().day(), day)) window.add(entry);
            }
            window.add(new CityTrendDayRecord(city.polityId, sample));
            next.put(city.id, List.copyOf(window));
        }
        history = Map.copyOf(next);
        notes.clear();
        pendingExpansion.clear();
        losses.clear();
        settling = false;
    }

    Map<Integer, List<CityTrendDayRecord>> history() {
        return history;
    }

    static List<CityTrend> query(int polityId, Collection<City> cities,
                                 Map<Integer, List<CityTrendDayRecord>> history) {
        if (polityId <= 0) return List.of();
        List<CityTrend> result = new ArrayList<>();
        for (City city : cities) {
            if (city.polityId != polityId) continue;
            List<CityTrend.Day> days = history.getOrDefault(city.id, List.of()).stream()
                    .filter(entry -> entry.polityId() == polityId)
                    .map(CityTrendDayRecord::value).toList();
            result.add(new CityTrend(city.id, city.name, days));
        }
        return List.copyOf(result);
    }

    List<CityTrendRecord> save(Collection<City> cities) {
        List<CityTrendRecord> saved = new ArrayList<>();
        for (City city : cities) {
            var days = history.getOrDefault(city.id, List.of());
            int expansionOwner = pendingExpansion.getOrDefault(city.id, 0);
            if (!days.isEmpty() || expansionOwner != 0) {
                saved.add(new CityTrendRecord(city.id, expansionOwner, days));
            }
        }
        return saved;
    }

    void restore(List<CityTrendRecord> saved, Map<Integer, City> cities, long day) {
        Map<Integer, List<CityTrendDayRecord>> loaded = new HashMap<>();
        for (CityTrendRecord record : saved) {
            City city = cities.get(record.cityId());
            if (city == null) continue;
            List<CityTrendDayRecord> window = new ArrayList<>(CityTrend.HISTORY_DAYS);
            long lastDay = -1;
            for (CityTrendDayRecord entry : record.days()) {
                long sampleDay = entry.value().day();
                if (sampleDay > lastDay && sampleDay <= day && withinWindow(sampleDay, day)) {
                    window.add(entry);
                    lastDay = sampleDay;
                }
            }
            if (!window.isEmpty()) loaded.put(city.id, List.copyOf(window));
            if (city.polityId == record.pendingExpansionPolityId()) expansion(city);
        }
        history = Map.copyOf(loaded);
    }

    void clear() {
        history = Map.of();
        pendingExpansion.clear();
        losses.clear();
        notes.clear();
        settling = false;
    }

    private static boolean withinWindow(long sampleDay, long day) {
        return sampleDay >= 0 && sampleDay > day - CityTrend.HISTORY_DAYS;
    }

    private static final class DailyNotes {
        final int owner;
        final int openingPopulation;
        final int produced;
        final int consumed;
        final EnumSet<Cause> causes = EnumSet.noneOf(Cause.class);
        int settledPopulation;

        DailyNotes(City city, int produced, int consumed) {
            this.owner = city.polityId;
            this.openingPopulation = city.population;
            this.produced = produced;
            this.consumed = consumed;
        }
    }
}
