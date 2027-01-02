package com.yumo233.worldbox.sim.internal;

import java.util.Comparator;
import java.util.List;
import java.util.function.IntPredicate;

import com.yumo233.worldbox.sim.Resident;

/** 城市日结已经支付的口粮，按最久没领到配额的人优先分配。 */
final class ResidentRations {
    private ResidentRations() {}

    static void distribute(List<Resident> roster, long day, int dailyNeed, int balance, IntPredicate embodied) {
        int issued = (int) roster.stream().filter(person -> person.lastRationDay() == day).count();
        int unissued = Math.max(0, dailyNeed + Math.min(0, balance)) - issued;
        if (unissued > 0) {
            roster.stream().filter(person -> person.lastRationDay() < day)
                    .sorted(Comparator.comparing((Resident person) -> person.hasRation(day))
                            .thenComparing(person -> !person.hungry(day))
                            .thenComparingLong(Resident::lastRationDay).thenComparingInt(person -> person.id))
                    .limit(unissued).forEach(person -> person.reserveRation(day));
        }
        // 远景居民和真身共用同一份粮、同一个核销操作。远景在日结时完成领用。
        for (Resident person : roster) {
            if (person.hungry(day) && person.hasRation(day) && !embodied.test(person.id)) person.eatRation(day);
        }
    }
}
