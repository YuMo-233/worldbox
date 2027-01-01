package com.yumo233.worldbox.sim;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** 试玩日结和外迁继续运行所需的跨档状态。由模拟线程持有。 */
public final class TrialLifeState {
    private static final int UNKNOWN_HOMES = -1;
    private static final long NEVER_RELOCATED = -1L;
    private static final CityProgress EMPTY_CITY = new CityProgress(UNKNOWN_HOMES, 0, NEVER_RELOCATED);

    public record CityProgress(int surveyedHomes, int housingShortageDays, long lastRelocationDay) {
        public CityProgress {
            if (surveyedHomes < UNKNOWN_HOMES || housingShortageDays < 0 || lastRelocationDay < NEVER_RELOCATED) {
                throw new IllegalArgumentException("试玩城市进度无效");
            }
        }
    }

    public record CityEntry(int cityId, CityProgress progress) {
        public CityEntry {
            if (cityId <= 0 || progress == null) throw new IllegalArgumentException("试玩城市编号或进度无效");
        }
    }

    /** 目标城编号为 0 表示未建城的目的地。载荷身份和库存仍跟随原城市。 */
    public record RefugeJourney(int cityId, int polityId, int targetCityId, int targetX, int targetZ,
                                int currentX, int currentZ) {
        public RefugeJourney {
            if (cityId <= 0 || polityId <= 0 || targetCityId < 0 || targetCityId == cityId
                    || targetX < 0 || targetZ < 0 || currentX < 0 || currentZ < 0) {
                throw new IllegalArgumentException("试玩迁居路线无效");
            }
        }
    }

    public record Snapshot(List<CityEntry> cities, List<RefugeJourney> refuges) {
        public static final Snapshot EMPTY = new Snapshot(List.of(), List.of());

        public Snapshot {
            cities = List.copyOf(cities);
            refuges = List.copyOf(refuges);
        }
    }

    private final Map<Integer, CityProgress> cities = new TreeMap<>();
    private final Map<Integer, RefugeJourney> refuges = new TreeMap<>();

    /** 老档和未核对的城市暂时没有实际完工数量。 */
    public boolean hasHousingSurvey(int cityId) {
        return progress(cityId).surveyedHomes() != UNKNOWN_HOMES;
    }

    public int completedHomes(int cityId) {
        return Math.max(0, progress(cityId).surveyedHomes());
    }

    public void setCompletedHomes(int cityId, int count) {
        if (count < 0) throw new IllegalArgumentException("完工住宅数量无效");
        CityProgress previous = progress(cityId);
        storeProgress(cityId, new CityProgress(count, previous.housingShortageDays(), previous.lastRelocationDay()));
    }

    public void completeHome(int cityId) {
        setCompletedHomes(cityId, Math.incrementExact(completedHomes(cityId)));
    }

    /** 迁到空地后，旧址的住宅核对结果和连续缺房天数失效。 */
    public void clearHousingSurvey(int cityId) {
        storeProgress(cityId, new CityProgress(UNKNOWN_HOMES, 0, lastRelocationDay(cityId)));
    }

    public int housingShortageDays(int cityId) {
        return progress(cityId).housingShortageDays();
    }

    public void setHousingShortageDays(int cityId, int days) {
        CityProgress previous = progress(cityId);
        storeProgress(cityId, new CityProgress(previous.surveyedHomes(), days, previous.lastRelocationDay()));
    }

    public long lastRelocationDay(int cityId) {
        return progress(cityId).lastRelocationDay();
    }

    public void setLastRelocationDay(int cityId, long day) {
        CityProgress previous = progress(cityId);
        storeProgress(cityId, new CityProgress(previous.surveyedHomes(), previous.housingShortageDays(), day));
    }

    public Map<Integer, RefugeJourney> refuges() {
        return Collections.unmodifiableSortedMap(new TreeMap<>(refuges));
    }

    public RefugeJourney refuge(int cityId) {
        return refuges.get(cityId);
    }

    public void setRefuge(RefugeJourney journey) {
        refuges.put(journey.cityId(), journey);
    }

    public void removeRefuge(int cityId) {
        refuges.remove(cityId);
    }

    public void removeCity(int cityId) {
        cities.remove(cityId);
        removeRefuge(cityId);
    }

    public void clear() {
        cities.clear();
        refuges.clear();
    }

    public Snapshot snapshot(Set<Integer> liveCities) {
        List<CityEntry> cityEntries = new ArrayList<>();
        cities.forEach((cityId, progress) -> {
            if (liveCities.contains(cityId)) cityEntries.add(new CityEntry(cityId, progress));
        });
        List<RefugeJourney> journeys = refuges.values().stream()
                .filter(journey -> liveCities.contains(journey.cityId()))
                .toList();
        return new Snapshot(cityEntries, journeys);
    }

    public void restore(Snapshot saved, Set<Integer> liveCities) {
        clear();
        for (CityEntry entry : saved.cities()) {
            if (liveCities.contains(entry.cityId())) storeProgress(entry.cityId(), entry.progress());
        }
        for (RefugeJourney journey : saved.refuges()) {
            if (liveCities.contains(journey.cityId())) setRefuge(journey);
        }
    }

    private CityProgress progress(int cityId) {
        return cities.getOrDefault(cityId, EMPTY_CITY);
    }

    private void storeProgress(int cityId, CityProgress progress) {
        if (cityId <= 0) throw new IllegalArgumentException("试玩城市编号无效");
        if (progress.equals(EMPTY_CITY)) {
            cities.remove(cityId);
        } else {
            cities.put(cityId, progress);
        }
    }
}
