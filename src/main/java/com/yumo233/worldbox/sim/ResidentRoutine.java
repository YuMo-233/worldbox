package com.yumo233.worldbox.sim;

import com.yumo233.worldbox.build.CityLayout;
import com.yumo233.worldbox.sim.internal.ResidentPlacement;
import com.yumo233.worldbox.sim.internal.behaviour.ResidentAnchors;
import java.util.List;
import net.minecraft.core.BlockPos;
import org.jetbrains.annotations.Nullable;

/** 近景导航和远景位置共用同一套地址与作息。 */
public final class ResidentRoutine {
    private static final int DAY_TICKS = 24_000;
    private static final int DEPART_FOR_HOME = 16_000;
    private static final int DEPART_FOR_WORK = 500;
    private static final int COMMUTE = 2_500;

    private ResidentRoutine() {}

    public record Address(@Nullable CityLayout.House house, SimControl.Point yard) {
        public BlockPos door() {
            return new BlockPos(house.doorX(), house.floorY() + 1, house.doorZ());
        }
    }

    public static boolean homeTime(SimControl sim, long daylight, int residentId) {
        int time = localTime(sim, daylight, residentId);
        return time >= DEPART_FOR_HOME || time < DEPART_FOR_WORK;
    }

    public static double atWork(SimControl sim, long daylight, int residentId) {
        int time = localTime(sim, daylight, residentId);
        if (time < DEPART_FOR_WORK) return 0;
        if (time < DEPART_FOR_WORK + COMMUTE) return (time - DEPART_FOR_WORK) / (double) COMMUTE;
        return Math.clamp(1 - (time - DEPART_FOR_HOME) / (double) COMMUTE, 0.0, 1.0);
    }

    private static int localTime(SimControl sim, long daylight, int residentId) {
        int trial = sim.trialTime();
        // 试玩的零点在午夜，Minecraft 的零点在六点。每户错开少量出门时间。
        long time = trial < 0 ? daylight : (long) trial * DAY_TICKS / SimControl.TRIAL_DAY_TICKS - 6_000;
        return Math.floorMod(time - Math.floorMod(residentId * 137, 700), DAY_TICKS);
    }

    public static int household(SimControl sim, City city, int residentId) {
        Resident person = sim.resident(residentId);
        // 始终沿城内同一支亲缘找家，孩子成年时继续住在原街坊。编号递减也能防坏档循环。
        while (person != null && person.cityId == city.id) {
            Resident parent = sim.resident(person.parentA);
            if (parent == null || parent.cityId != city.id || parent.id >= person.id) {
                parent = sim.resident(person.parentB);
            }
            if (parent == null || parent.cityId != city.id || parent.id >= person.id) break;
            residentId = parent.id;
            person = parent;
        }
        return residentId;
    }

    @Nullable
    public static CityLayout.House house(int cityId, int household, List<CityLayout.House> houses) {
        CityLayout.House best = null;
        long score = 0;
        for (CityLayout.House house : houses) {
            long candidate = ResidentAnchors.addressScore(cityId, household, house.index());
            if (best == null || Long.compareUnsigned(candidate, score) > 0) {
                best = house;
                score = candidate;
            }
        }
        return best;
    }

    public static Address address(SimControl sim, City city, int residentId, @Nullable CityLayout.Plan plan) {
        int family = household(sim, city, residentId);
        CityLayout.House house = plan == null ? null : house(city.id, family, plan.houses());
        if (house == null) {
            return new Address(null, ResidentPlacement.neighborhood(city.id, family, residentId,
                    city.x, city.z, city.territoryRadius()));
        }
        var outward = house.doorFacing();
        int across = Math.floorMod(residentId * 17, 5) - 2;
        int ahead = 2 + Math.floorMod(residentId, 3);
        return new Address(house, new SimControl.Point(
                house.doorX() + 0.5 + outward.getStepX() * ahead - outward.getStepZ() * across,
                house.doorZ() + 0.5 + outward.getStepZ() * ahead + outward.getStepX() * across));
    }

    public static SimControl.Point workplace(SimControl sim, City city, ResidentJob job, int id,
                                             @Nullable CityLayout.Plan plan) {
        if (plan != null && job == ResidentJob.FARMER && !plan.farmSlots().isEmpty()) {
            var field = plan.farmSlots().get(Math.floorMod(id, plan.farmSlots().size()));
            return new SimControl.Point(field.minX() + field.width() / 2.0, field.minZ() - 1.5);
        }
        if (job == ResidentJob.NONE && plan != null) return address(sim, city, id, plan).yard();
        if (plan != null && (job == ResidentJob.COOK || job == ResidentJob.MAGE)) {
            int radius = CityLayout.plazaHalf(plan.tier());
            int slot = Math.floorMod(id * 37L, 8 * radius);
            int offset = slot % (2 * radius) - radius;
            return switch (slot / (2 * radius)) {
                case 0 -> new SimControl.Point(city.x + offset + 0.5, city.z - radius + 0.5);
                case 1 -> new SimControl.Point(city.x + radius + 0.5, city.z + offset + 0.5);
                case 2 -> new SimControl.Point(city.x - offset + 0.5, city.z + radius + 0.5);
                default -> new SimControl.Point(city.x - radius + 0.5, city.z - offset + 0.5);
            };
        }
        if (job == ResidentJob.COOK || job == ResidentJob.MAGE) {
            return sim.workAnchor(city);
        }
        var point = ResidentAnchors.work(sim.seed(), city.id, id, job.ordinal(),
                city.x, city.z, city.territoryRadius());
        return new SimControl.Point(point.x(), point.z());
    }
}
