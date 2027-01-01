package com.yumo233.worldbox.entity;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Map;
import java.util.WeakHashMap;

import com.yumo233.worldbox.sim.CivicFood.HuntCargo;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.ResidentJob;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimHost;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.AABB;

/** 玩家直接下达的粮食任务，由调用方核验城市权限。 */
public final class FoodOrder {
    private FoodOrder() {}

    private record Report(int owner, WeakReference<AbstractResident> resident,
                          WeakReference<ResidentWork> work, ResidentWork.HuntReceipt receipt) {}
    private static final Map<City, Report> recent = new WeakHashMap<>();

    public static String recall(SimControl sim, City city) {
        HuntCargo cargo = HuntReturn.recall(sim, city);
        if (cargo != null) return HuntReturn.carryingReport(city, cargo);
        var last = recent.get(city);
        if (last == null || last.owner != city.polityId) return report(sim, city);
        var resident = last.resident.get();
        var work = last.work.get();
        var hunter = resident == null ? null : resident.behaviourGoal();
        if (!last.receipt.recalled && hunter != null && work != null) hunter.recallHunt(sim, city, work);
        return report(sim, city);
    }

    public static boolean hunting(City city) {
        return HuntReturn.pending(city) || huntingOrder(city);
    }

    public static boolean hunting(SimControl sim, City city) {
        return currentCargo(sim, city) != null || huntingOrder(city);
    }

    static boolean huntingOrder(City city) {
        var last = recent.get(city);
        if (last == null || last.owner != city.polityId) return false;
        var resident = last.resident.get();
        if (resident == null || !resident.isAlive() || resident.isRemoved()) return false;
        var hunter = resident.behaviourGoal();
        if (hunter == null) return false;
        if (last.receipt.recalled) return hunter.hasOrderedHunt() && !last.receipt.interrupted
                && !last.receipt.arrived && !last.receipt.inTown;
        var work = last.work.get();
        return work != null && hunter.tracking(work);
    }

    public static boolean busyHunter(AbstractResident resident) {
        if (!resident.isAlive() || resident.isRemoved()) return false;
        var goal = resident.behaviourGoal();
        if (goal != null && goal.hasOrderedHunt()) return true;
        if (!(resident.level() instanceof ServerLevel level)) return false;
        return carryingHunt(SimHost.peek(level.getServer()), resident);
    }

    public static boolean carryingHunt(SimControl sim, AbstractResident resident) {
        if (sim == null) return false;
        City city = sim.city(resident.getCityId());
        HuntCargo cargo = city == null ? null : currentCargo(sim, city);
        return cargo != null && cargo.worker() == resident.getResidentId();
    }

    public static void tickHunts(ServerLevel level, SimControl sim) {
        HuntReturn.tick(level, sim);
    }

    public static boolean advanceCargo(ServerLevel level, SimControl sim, AbstractResident resident, boolean safe) {
        if (sim == null || !resident.isAlive() || resident.isRemoved()) return false;
        City city = sim.city(resident.getCityId());
        HuntCargo cargo = city == null ? null : currentCargo(sim, city);
        return cargo != null && cargo.worker() == resident.getResidentId()
                && HuntReturn.advance(level, sim, city, resident, cargo, safe);
    }

    public static String report(SimControl sim, City city) {
        HuntCargo cargo = currentCargo(sim, city);
        return cargo == null ? report(city) : HuntReturn.carryingReport(city, cargo);
    }

    public static String report(City city) {
        String result = HuntReturn.report(city);
        if (result != null) return result;
        var last = recent.get(city);
        if (last == null || last.owner != city.polityId) return city.name + "这次进游戏后还没有可核对的派猎记录。";
        var resident = last.resident.get();
        if (resident != null && !resident.isAlive()) return "猎人已死亡，这次出猎没有猎获入库。";
        if (last.receipt.interrupted) return "已停猎，回程中断，未确认到家，本次没有猎获入库。";
        if (last.receipt.arrived) return "已召回，猎人已回到家，本次没有猎获入库。";
        if (last.receipt.inTown) return "已停猎，猎人在城内，本次没有猎获入库。";
        if (last.receipt.recalled) return huntingOrder(city) ? "已停猎，猎人空手回城途中。"
                : "已停猎，回程中断，本次没有猎获入库。";
        if (huntingOrder(city)) return "上次派的人还在打猎，尚未确认取得猎获。";
        return "上一次出猎已经结束，没有猎获入库。";
    }

    private static HuntCargo currentCargo(SimControl sim, City city) {
        HuntCargo cargo = sim.civic().huntCargo(city.id);
        return cargo != null && cargo.owner() == city.polityId ? cargo : null;
    }

    public static String run(ServerLevel level, SimControl sim, City city, String goal) {
        if (city == null || sim.city(city.id) != city || city.population <= 0) {
            throw new IllegalArgumentException("这座城现在没有可调动的居民，可以改选一座有人住的城。");
        }
        return switch (goal) {
            case "hunt" -> hunt(level, sim, city, false);
            case "farm" -> {
                if (!sim.usesPhysicalFood()) {
                    throw new IllegalArgumentException("这局没有启用实体农田产粮，可以先派人打猎。");
                }
                yield CivicWork.requestFood(level, sim, city, false);
            }
            case "relief" -> sim.usesPhysicalFood() ? CivicWork.requestFood(level, sim, city, true)
                    : hunt(level, sim, city, true);
            default -> throw new IllegalArgumentException("请说明是要派人打猎、增产，还是先找粮救急。");
        };
    }

    private static String hunt(ServerLevel level, SimControl sim, City city, boolean needsPrey) {
        if (hunting(sim, city)) return "本城已有猎人在行动或回城，未重复派人。";
        double range = city.territoryRadius() + ResidentWork.HUNT_SEARCH;
        var area = new AABB(city.x - range, level.getMinBuildHeight(), city.z - range,
                city.x + range + 1, level.getMaxBuildHeight(), city.z + range + 1);
        var candidates = new ArrayList<Hunter>();
        for (var resident : level.getEntitiesOfClass(AbstractResident.class, area, r -> r.getCityId() == city.id)) {
            var behaviour = resident.behaviourGoal();
            if (behaviour == null || !HuntReturn.canCarry(sim, city, resident)
                    || !behaviour.canOrderHunt(level, sim)) continue;
            var work = ResidentWork.prepareHunt(level, resident, sim, city);
            boolean trained = resident.getJob() == ResidentJob.HUNTER;
            if (work.hasHuntPrey() || trained && !needsPrey) candidates.add(new Hunter(resident, behaviour, work, trained));
        }
        candidates.sort(Comparator.comparing((Hunter hunter) -> !hunter.work().hasHuntPrey())
                .thenComparing(hunter -> !hunter.trained())
                .thenComparingInt(hunter -> hunter.resident().getResidentId()));
        for (var hunter : candidates) {
            if (!hunter.behaviour().orderHunt(level, sim, city, hunter.work())) continue;
            HuntReturn.clearReport(city);
            recent.put(city, new Report(city.polityId, new WeakReference<>(hunter.resident()),
                    new WeakReference<>(hunter.work()), hunter.work().receipt));
            String action = hunter.work().hasHuntPrey()
                    ? (hunter.trained() ? "已派猎人追猎" : "已派一位成年居民临时追猎")
                    : "已派猎人去猎场找猎物";
            return action + "。猎获须由原猎人带回城后才会入库。";
        }
        throw new IllegalArgumentException(needsPrey
                ? "眼下没有能马上追猎的人手和猎物。"
                : "眼下没有能安全出猎的居民，或找不到可追猎的动物。可以等附近安全、猎人空闲后再试。");
    }

    private record Hunter(AbstractResident resident, ResidentBehaviourGoal behaviour, ResidentWork work, boolean trained) {}
}
