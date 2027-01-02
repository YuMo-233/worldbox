package com.yumo233.worldbox.entity;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import com.yumo233.worldbox.build.CityBuilder;
import com.yumo233.worldbox.build.CityLayout;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.CivicBook;
import com.yumo233.worldbox.sim.CivicFood;
import com.yumo233.worldbox.sim.CivicJob;
import com.yumo233.worldbox.sim.PhysicalTownProduction;
import com.yumo233.worldbox.sim.Resident;
import com.yumo233.worldbox.sim.ResidentJob;
import com.yumo233.worldbox.sim.ResidentRoutine;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.internal.ResidentSociety;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

/** 取货前的常规班次预算。到仓交货后仍须给居民留出从城心回家的路程。 */
final class CivicShift {
    private static final int EVENING_HOUR = 22;
    private static final int CARE_BUFFER = SimControl.TRIAL_HOUR_TICKS;
    private static final int ROUTE_BUFFER = SimControl.TRIAL_HOUR_TICKS / 2;

    private final long daylight;
    private final boolean scheduled;
    private final List<Resident> roster;
    private final SimControl sim;
    private final City city;
    private final CivicJob job;
    private final CityLayout.Plan plan;
    private final int remaining;
    private final boolean foodSecure;
    private final Set<Integer> caregivers = new HashSet<>();

    CivicShift(ServerLevel level, SimControl sim, City city, CivicJob job) {
        daylight = level.getDayTime();
        scheduled = scheduled(level, sim, city, job);
        roster = sim.residentsOf(city.id);
        this.sim = sim;
        this.city = city;
        this.job = job;
        plan = CityBuilder.planOf(level.getServer(), city.id);
        remaining = untilEvening(sim.trialTime(), daylight, sim.speed());
        foodSecure = city.food >= 2L * CivicFood.dailyNeed(city);
        for (Resident child : roster) {
            if (!child.childAt(sim.day())) continue;
            caregivers.add(child.parentA);
            caregivers.add(child.parentB);
        }
    }

    private static boolean scheduled(ServerLevel level, SimControl sim, City city, CivicJob job) {
        if (!job.automatic || job.hasCargo()) return false;
        if (job.kind != CivicJob.Kind.FARM) {
            if (!job.urgent) return true;
            // 建材订单也会标为紧急。下一道施工的预算已备齐时可以留到白天。
            var demand = CityBuilder.materialDemand(level.getServer(), city.id);
            return switch (job.kind) {
                case WOOD -> city.wood >= demand.wood();
                case STONE -> city.stone >= demand.stone();
                case ORE, FARM -> false;
            };
        }
        // 第一季还没有收成时，先保住播种和临熟麦的去程，不能让远田因通勤预算永远没人接。
        var town = sim.civic().town(city.id);
        return (town == null || town.grain > 0) && !urgentHarvest(sim, city);
    }

    static boolean urgentHarvest(SimControl sim, City city) {
        var town = sim.civic().town(city.id);
        // 往返远田可能跨日，库存应覆盖下一轮成熟和交仓，不能等到只剩两天口粮才出发。
        return city.food < (long) CivicWork.turnoverDays() * CivicFood.dailyNeed(city)
                || town != null && town.relief;
    }

    static boolean offShift(ServerLevel level, SimControl sim, City city, CivicJob job, Resident worker) {
        return ResidentRoutine.homeTime(sim, level.getDayTime(), worker.id) && scheduled(level, sim, city, job);
    }

    List<Resident> roster() { return roster; }

    double score(Resident person, double x, double z, BlockPos feet, boolean embodied) {
        if (scheduled && ResidentRoutine.homeTime(sim, daylight, person.id)) return Double.POSITIVE_INFINITY;
        var home = ResidentRoutine.address(sim, city, person.id, plan).yard();
        double outbound = distance(x, z, feet.getX() + 0.5, feet.getZ() + 0.5);
        boolean caregiver = caregivers.contains(person.id);
        if (scheduled) {
            double inbound = distance(feet.getX() + 0.5, feet.getZ() + 0.5, city.x + 0.5, city.z + 0.5);
            double homeward = distance(city.x + 0.5, city.z + 0.5, home.x(), home.z());
            // 留出仓口和地形余量。真身的走路速度跟真实刻走，名册每两个模拟刻走一格。
            double trip = tripTicks(outbound, inbound, homeward, labourTicks(sim, city, job, person),
                    embodied, sim.speed(), caregiver && foodSecure);
            if (!canStart(scheduled, false, trip, remaining)) return Double.POSITIVE_INFINITY;
        }
        // 工地相近时优先住得近的人，同时保留擅长职业和失败换人的既有排序。
        double fromHome = distance(home.x(), home.z(), feet.getX() + 0.5, feet.getZ() + 0.5);
        return outbound + fromHome * 0.5 + (caregiver ? 6 : 0);
    }

    static boolean canStart(boolean scheduled, boolean homeTime, double trip, int remaining) {
        return !scheduled || !homeTime && trip <= remaining;
    }

    static int untilEvening(int trialTime, long daylight, int speed) {
        // 试玩午夜为零刻，原版六点为零刻。采用未错峰的傍晚作为共同的预算上限。
        if (trialTime >= 0) return Math.max(0, EVENING_HOUR * SimControl.TRIAL_HOUR_TICKS - trialTime);
        return Math.max(0, 16_000 - Math.floorMod(daylight, 24_000)) * speed;
    }

    static double tripTicks(double outbound, double inbound, double homeward, int workTicks,
                            boolean embodied, int speed, boolean caregiver) {
        return (outbound + inbound) * (embodied ? 4.0 * speed : 2.0)
                + homeward * (embodied ? 7.0 * speed : 2.0) + workTicks + ROUTE_BUFFER
                + (caregiver ? CARE_BUFFER : 0);
    }

    static ResidentJob vocation(CivicJob job) {
        return switch (job.kind) {
            case WOOD -> ResidentJob.WOODCUTTER;
            case ORE, STONE -> ResidentJob.MINER;
            case FARM -> ResidentJob.FARMER;
        };
    }

    static int labourTicks(SimControl sim, City city, CivicJob job, Resident worker) {
        int base = switch (job.kind) { case FARM -> 20; case WOOD -> 40; case ORE, STONE -> 50; };
        return PhysicalTownProduction.workTicks(sim, city, ResidentSociety.workTicks(worker, vocation(job), base));
    }

    private static double distance(double x, double z, double targetX, double targetZ) {
        return Math.hypot(x - targetX, z - targetZ);
    }
}
