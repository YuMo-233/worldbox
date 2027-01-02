package com.yumo233.worldbox.sim;

import com.yumo233.worldbox.build.CityLayout;
import com.yumo233.worldbox.sim.internal.ResidentPlacement;
import com.yumo233.worldbox.sim.internal.behaviour.ResidentAnchors;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import org.jetbrains.annotations.Nullable;

/** 近景导航和远景位置共用同一套地址与作息。 */
public final class ResidentRoutine {
    private static final int DAY_TICKS = 24_000;
    // 试玩日只有 480 刻，22:00 才动身时远距离住户走到天亮也进不了门；提前一小时归家，留出入屋与同睡余量。
    private static final int DEPART_FOR_HOME = 15_000;
    private static final int DEPART_FOR_WORK = 500;
    private static final int COMMUTE = 2_500;
    private static final Map<SimControl, Map<Integer, HouseholdHousing>> HOUSING = new WeakHashMap<>();
    /** 分房巡检的修订号：只有住户/住宅真被重排，近景地址缓存才需要整批失效。 */
    private static final Map<SimControl, long[]> HOUSING_REVISION = new WeakHashMap<>();

    private ResidentRoutine() {}

    public record Address(@Nullable CityLayout.House house, SimControl.Point yard, boolean openShelter) {
        public Address(@Nullable CityLayout.House house, SimControl.Point yard) {
            this(house, yard, false);
        }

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

    /** 每次实体住宅巡检只发布能够入住的宅地，同一对局内保留现有住户。 */
    public static void surveyHomes(SimControl sim, City city, CityLayout.Plan plan, List<CityLayout.House> completed) {
        var homes = HOUSING.computeIfAbsent(sim, ignored -> new HashMap<>())
                .computeIfAbsent(city.id, ignored -> new HouseholdHousing());
        Map<Integer, Integer> households = new HashMap<>();
        for (Resident resident : sim.residentsOf(city.id)) {
            households.merge(household(sim, city, resident.id), 1, Integer::sum);
        }
        if (homes.survey(plan.houses(), completed, households)) {
            HOUSING_REVISION.computeIfAbsent(sim, ignored -> new long[1])[0]++;
        }
    }

    /** 分房修订号；没有巡检过就是 0。只在服务端主线程读。 */
    public static long housingRevision(SimControl sim) {
        long[] revision = HOUSING_REVISION.get(sim);
        return revision == null ? 0L : revision[0];
    }

    @Nullable
    private static CityLayout.House residence(SimControl sim, City city, int family, CityLayout.Plan plan) {
        if (!sim.usesPhysicalFood()) return house(city.id, family, plan.houses());
        var cities = HOUSING.get(sim);
        var homes = cities == null ? null : cities.get(city.id);
        return homes == null ? null : homes.home(family, plan.houses());
    }

    public static Address address(SimControl sim, City city, int residentId, @Nullable CityLayout.Plan plan) {
        int family = household(sim, city, residentId);
        CityLayout.House house = plan == null ? null : residence(sim, city, family, plan);
        if (house == null) {
            return new Address(null, ResidentPlacement.neighborhood(city.id, family, residentId,
                    city.x, city.z, city.territoryRadius()));
        }
        var outward = house.doorFacing();
        int across = Math.floorMod(residentId * 17, 5) - 2;
        int ahead = 2 + Math.floorMod(residentId, 3);
        return new Address(house, new SimControl.Point(
                house.doorX() + 0.5 + outward.getStepX() * ahead - outward.getStepZ() * across,
                house.doorZ() + 0.5 + outward.getStepZ() * ahead + outward.getStepX() * across), plan.openShelter(house));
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
