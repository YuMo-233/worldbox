package com.yumo233.worldbox.sim.internal;

import java.nio.ByteBuffer;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.stream.Stream;

import com.yumo233.worldbox.sim.Resident;

/** 城市和殖民队居民共用一张按居民编号保存的口粮表。 */
public final class ResidentMealCodec {
    private static final int RECORD_BYTES = Integer.BYTES + 2 * Long.BYTES;

    private ResidentMealCodec() {}

    public static byte[] capture(SandboxSim sim) {
        var residents = residents(sim)
                .map(person -> new SavedMeal(person.id, person.mealState()))
                .filter(meal -> meal.state().lastRationDay() >= 0 || meal.state().lastMealDay() >= 0)
                .sorted(Comparator.comparingInt(SavedMeal::id)).toList();
        ByteBuffer buffer = ByteBuffer.allocate(Math.multiplyExact(residents.size(), RECORD_BYTES));
        for (SavedMeal meal : residents) {
            buffer.putInt(meal.id()).putLong(meal.state().lastRationDay()).putLong(meal.state().lastMealDay());
        }
        return buffer.array();
    }

    public static void restore(SandboxSim sim, byte[] bytes) {
        if (bytes == null || bytes.length == 0) return;
        if (bytes.length % RECORD_BYTES != 0) throw new IllegalArgumentException("居民口粮记录不完整");
        var states = new HashMap<Integer, Resident.MealState>();
        ByteBuffer buffer = ByteBuffer.wrap(bytes);
        while (buffer.hasRemaining()) {
            int id = buffer.getInt();
            long ration = buffer.getLong();
            long eaten = buffer.getLong();
            if (id <= 0 || ration < -1 || eaten < -1 || ration > sim.day() || eaten > sim.day()
                    || states.putIfAbsent(id, new Resident.MealState(ration, eaten)) != null) {
                throw new IllegalArgumentException("无效的居民口粮记录");
            }
        }
        residents(sim).forEach(person -> {
            var meal = states.get(person.id);
            if (meal != null) person.restoreMealState(meal);
        });
    }

    private static Stream<Resident> residents(SandboxSim sim) {
        return Stream.concat(sim.state.residentsByCity.values().stream().flatMap(List::stream),
                sim.state.colonyExpeditions.values().stream().flatMap(expedition -> expedition.residents.stream()));
    }

    private record SavedMeal(int id, Resident.MealState state) {}
}
