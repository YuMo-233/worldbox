package com.yumo233.worldbox.sim;

import com.yumo233.worldbox.build.CityLayout.House;
import java.util.ArrayDeque;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import org.jetbrains.annotations.Nullable;

/** 按真实空位分房。维修保留原户，拆掉的宅地和已消失的住户才释放地址。 */
final class HouseholdHousing {
    private final Map<Integer, House> residents = new HashMap<>();
    private List<House> planned = List.of();
    private Set<House> habitable = Set.of();

    /** 返回分房状态是否真的变了；只是重复巡检时，近景地址缓存无需作废。 */
    boolean survey(List<House> planned, List<House> completed, Map<Integer, Integer> households) {
        var lots = Set.copyOf(planned);
        var nextHabitable = Set.copyOf(completed);
        boolean changed = !planned.equals(this.planned) || !nextHabitable.equals(habitable);
        var previous = Map.copyOf(residents);
        this.planned = planned;
        habitable = nextHabitable;
        residents.entrySet().removeIf(entry -> !households.containsKey(entry.getKey()) || !lots.contains(entry.getValue()));

        Map<House, Integer> occupied = new HashMap<>();
        residents.forEach((family, address) -> occupied.merge(address, households.get(family), Integer::sum));
        var vacancies = new TreeMap<Integer, ArrayDeque<House>>();
        for (House house : completed.stream().filter(lots::contains).sorted(Comparator.comparingInt(House::index)).toList()) {
            addVacancy(vacancies, house, HousingCapacity.PER_HOME - occupied.getOrDefault(house, 0));
        }

        var waiting = households.entrySet().stream().filter(entry -> !residents.containsKey(entry.getKey()))
                .sorted(Map.Entry.<Integer, Integer>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey()))
                .toList();
        for (var family : waiting) {
            var vacancy = vacancies.ceilingEntry(family.getValue());
            if (vacancy == null) continue;
            House address = vacancy.getValue().removeFirst();
            if (vacancy.getValue().isEmpty()) vacancies.remove(vacancy.getKey());
            residents.put(family.getKey(), address);
            addVacancy(vacancies, address, vacancy.getKey() - family.getValue());
        }
        return changed || !residents.equals(previous);
    }

    @Nullable
    House home(int family, List<House> currentPlan) {
        House home = residents.get(family);
        return home != null && habitable.contains(home) && (planned == currentPlan || currentPlan.contains(home))
                ? home : null;
    }

    private static void addVacancy(TreeMap<Integer, ArrayDeque<House>> vacancies, House house, int places) {
        if (places > 0) vacancies.computeIfAbsent(places, ignored -> new ArrayDeque<>()).addLast(house);
    }
}
