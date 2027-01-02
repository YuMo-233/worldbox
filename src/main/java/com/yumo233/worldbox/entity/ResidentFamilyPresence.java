package com.yumo233.worldbox.entity;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.yumo233.worldbox.sim.Resident;
import com.yumo233.worldbox.sim.ResidentDuty;
import com.yumo233.worldbox.sim.ResidentRoutine;
import com.yumo233.worldbox.sim.SimControl;

/** 按真实户籍和同一近景观察范围，辨识可一起保留真身的成年居民。 */
final class ResidentFamilyPresence {
    private static final int PRESENT_PARTNER_PRIORITY = 3;

    record Member(Resident resident, double x, double z, boolean present) {}

    private record Match(int priority, int partner) {}

    record Preference(Map<Integer, Match> matches, Set<Integer> paired) {
        int priority(int id) {
            Match match = matches.get(id);
            return match == null ? 0 : match.priority();
        }

        int partner(int id) { return matches.get(id).partner(); }
        boolean joinsPresent(int id) { return priority(id) >= PRESENT_PARTNER_PRIORITY; }
    }

    private ResidentFamilyPresence() {}

    static Preference assess(SimControl sim, List<SimControl.Point> centers, double radius, List<Member> members) {
        double range = radius * radius;
        Map<Integer, List<Member>> households = new HashMap<>();
        for (Member member : members) {
            Resident resident = member.resident();
            if (resident.duty != ResidentDuty.CITIZEN || resident.childAt(sim.day()) || !(resident.hazardHealth > 0)
                    || EntityActivation.distanceSquared(centers, member.x(), member.z()) > range) continue;
            var city = sim.city(resident.cityId);
            if (city == null) continue;
            int household = ResidentRoutine.household(sim, city, resident.id);
            households.computeIfAbsent(household, ignored -> new ArrayList<>()).add(member);
        }

        Set<Integer> paired = new HashSet<>();
        Map<Integer, Match> matches = new HashMap<>();
        for (List<Member> household : households.values()) {
            var present = household.stream().filter(Member::present).toList();
            for (int i = 0; i < present.size(); i++) {
                for (int j = i + 1; j < present.size(); j++) {
                    Member first = present.get(i);
                    Member second = present.get(j);
                    if (sharesObserver(centers, range, first, second)) {
                        paired.add(first.resident().id);
                        paired.add(second.resident().id);
                    }
                }
            }
            for (Member member : household) {
                if (member.present()) continue;
                for (Member other : household) {
                    if (member == other || paired.contains(other.resident().id)
                            || !sharesObserver(centers, range, member, other)) continue;
                    int priority = other.present() ? PRESENT_PARTNER_PRIORITY : 1;
                    if (isParent(member.resident(), other.resident()) || isParent(other.resident(), member.resident())) {
                        priority++;
                    }
                    Match previous = matches.get(member.resident().id);
                    if (previous == null || priority > previous.priority()
                            || priority == previous.priority() && other.resident().id < previous.partner()) {
                        matches.put(member.resident().id, new Match(priority, other.resident().id));
                    }
                }
            }
        }
        return new Preference(matches, paired);
    }

    private static boolean isParent(Resident parent, Resident child) {
        return parent.id == child.parentA || parent.id == child.parentB;
    }

    private static boolean sharesObserver(List<SimControl.Point> centers, double range, Member first, Member second) {
        for (SimControl.Point center : centers) {
            if (distanceSquared(center, first) <= range && distanceSquared(center, second) <= range) return true;
        }
        return false;
    }

    private static double distanceSquared(SimControl.Point center, Member member) {
        double dx = center.x() - member.x(), dz = center.z() - member.z();
        return dx * dx + dz * dz;
    }
}
