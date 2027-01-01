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

    private record Report(int owner, int workerId, int preyId, boolean trial, WeakReference<AbstractResident> resident,
                          WeakReference<ResidentWork> work, ResidentWork.HuntReceipt receipt) {}
    private static final Map<City, Report> recent = new WeakHashMap<>();

    public static String recall(SimControl sim, City city) {
        String followUp = sim.usesPhysicalFood() && HuntFollowUp.discardPending(sim, city, "已召回原猎人") ? "后续农务已撤下。" : "";
        HuntCargo cargo = sim.usesPhysicalFood() ? HuntReturn.recall(sim, city) : null;
        if (cargo != null) return HuntReturn.carryingReport(cargo) + followUp;
        if (sim.usesPhysicalFood() && FarHunt.pending(city)) {
            FarHunt.recall(city);
            return report(sim, city) + followUp;
        }
        var last = recent.get(city);
        if (last == null || last.owner != city.polityId) return sim.usesPhysicalFood() ? report(sim, city) + followUp
                : "未安排新的出猎，本城没有可核对的派猎记录。";
        var resident = last.resident.get();
        var work = last.work.get();
        var hunter = resident == null ? null : resident.behaviourGoal();
        if (last.receipt.delivered == 0 && !last.receipt.recalled && hunter != null && work != null) hunter.recallHunt(sim, city, work);
        return report(sim, city) + followUp;
    }

    public static boolean hunting(City city) {
        return HuntReturn.pending(city) || huntingOrder(city);
    }

    public static boolean hunting(SimControl sim, City city) {
        return currentCargo(sim, city) != null || huntingOrder(city);
    }

    static boolean huntingOrder(City city) {
        return FarHunt.pending(city) || visibleHuntWorker(city) > 0;
    }

    static boolean isHuntingForFollowUp(City city, int worker) {
        var far = FarHunt.activeHunt(city);
        if (far != null && far.worker() == worker) return true;
        var last = recent.get(city);
        return last != null && !last.receipt.recalled && visibleHuntWorker(city) == worker;
    }

    record ActiveHunt(int worker, int prey, long deadline) {}

    static ActiveHunt activeHunt(City city) {
        var far = FarHunt.activeHunt(city);
        if (far != null) return far;
        var last = recent.get(city);
        if (last == null || last.receipt.recalled || last.workerId != visibleHuntWorker(city)) return null;
        var work = last.work.get();
        if (work == null || work.huntPreyId() <= 0) return null;
        return new ActiveHunt(last.workerId, work.huntPreyId(), work.huntDeadline());
    }

    static boolean hasHuntReport(City city) {
        return recent.containsKey(city) || FarHunt.report(city) != null;
    }

    private static int visibleHuntWorker(City city) {
        var last = recent.get(city);
        if (last == null || last.owner != city.polityId) return 0;
        var resident = last.resident.get();
        if (resident == null || !resident.isAlive() || resident.isRemoved()) return 0;
        var hunter = resident.behaviourGoal();
        if (hunter == null) return 0;
        if (last.receipt.recalled) return hunter.hasOrderedHunt() && !last.receipt.interrupted
                && !last.receipt.arrived && !last.receipt.inTown ? last.workerId : 0;
        var work = last.work.get();
        return work != null && hunter.tracking(work) ? last.workerId : 0;
    }

    public static boolean busyHunter(AbstractResident resident) {
        if (!resident.isAlive() || resident.isRemoved()) return false;
        var goal = resident.behaviourGoal();
        if (goal != null && goal.hasOrderedHunt()) return true;
        if (!(resident.level() instanceof ServerLevel level)) return false;
        return busyHunter(SimHost.peek(level.getServer()), resident.getResidentId());
    }

    public static boolean busyHunter(SimControl sim, int residentId) {
        if (sim == null) return false;
        var source = sim.resident(residentId);
        City city = source == null ? null : sim.city(source.cityId);
        if (city == null) return false;
        HuntCargo cargo = currentCargo(sim, city);
        if (cargo != null && cargo.worker() == residentId || FarHunt.workerBusy(city, residentId)
                || HuntFollowUp.boundPrey(sim, city, residentId) != 0) return true;
        var last = recent.get(city);
        return last != null && last.workerId == residentId && huntingOrder(city);
    }

    public static boolean carryingHunt(SimControl sim, AbstractResident resident) {
        if (sim == null) return false;
        City city = sim.city(resident.getCityId());
        HuntCargo cargo = city == null ? null : currentCargo(sim, city);
        return cargo != null && cargo.worker() == resident.getResidentId();
    }

    public static void tickHunts(ServerLevel level, SimControl sim) {
        if (!sim.usesPhysicalFood() || sim.speed() <= 0) return;
        for (City city : sim.cities()) {
            resumeUnobservedHunt(level, sim, city);
            HuntFollowUp.resumeHunt(level, sim, city);
        }
        FarHunt.tick(level, sim);
        HuntReturn.tick(level, sim);
    }

    private static void resumeUnobservedHunt(ServerLevel level, SimControl sim, City city) {
        var last = recent.get(city);
        if (last == null || last.owner != city.polityId || last.receipt.recalled || last.preyId == 0
                || sim.nearby().residentEntityId(last.workerId) != 0 || currentCargo(sim, city) != null) return;
        var body = last.resident.get();
        if (body != null && (!body.isRemoved() || body.isDeadOrDying())) return;
        var work = last.work.get();
        int preyId = work == null ? last.preyId : work.huntPreyId();
        var wait = sim.civic().sites.waiting(city.id);
        int bound = HuntFollowUp.boundPrey(sim, city, last.workerId);
        var worker = sim.resident(last.workerId);
        boolean resumed = bound == 0
                ? FarHunt.resume(level, sim, city, worker, sim.creatureById(preyId))
                : FarHunt.resume(level, sim, city, worker, sim.creatureById(bound), wait.deadline);
        if (resumed) recent.remove(city);
    }

    public static boolean advanceCargo(ServerLevel level, SimControl sim, AbstractResident resident, boolean safe) {
        if (sim == null || !sim.usesPhysicalFood() || !resident.isAlive() || resident.isRemoved()) return false;
        City city = sim.city(resident.getCityId());
        HuntCargo cargo = city == null ? null : currentCargo(sim, city);
        if (city == null || sim.relocating(city.id)) return false;
        if (sim.speed() <= 0 && busyHunter(sim, resident.getResidentId())) {
            HuntReturn.pause(city, resident);
            return true;
        }
        if (cargo != null && cargo.worker() == resident.getResidentId()) {
            return HuntReturn.advance(level, sim, city, resident, cargo, safe);
        }
        return FarHunt.advanceVisible(level, sim, city, resident, safe);
    }

    public static String report(SimControl sim, City city) {
        HuntCargo cargo = currentCargo(sim, city);
        return cargo == null ? report(city) : HuntReturn.carryingReport(cargo);
    }

    public static String report(City city) {
        String result = HuntReturn.report(city);
        if (result != null) return result;
        result = FarHunt.report(city);
        if (result != null) return result;
        var last = recent.get(city);
        if (last == null || last.owner != city.polityId) return city.name + "这次进游戏后还没有可核对的派猎记录。";
        if (!last.trial) {
            if (last.receipt.interrupted) return "已停猎，回程中断，未确认到家。";
            if (last.receipt.arrived) return "已召回，这次出猎的人已回到家。";
            if (last.receipt.inTown) return "已停猎，确认人在城内，未确认到家。";
            if (last.receipt.recalled) return "已停猎并通知回城，尚未确认到家。";
            if (last.receipt.delivered == 0 && huntingOrder(city)) return "上次派的人还在打猎，暂时没有猎获入库。";
        }
        if (last.receipt.delivered > 0) return city.name + "上次派人打猎，已打到猎物，实际入库 " + last.receipt.delivered + " 份粮。";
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
        if (!sim.usesPhysicalFood()) return null;
        HuntCargo cargo = sim.civic().huntCargo(city.id);
        return cargo != null && cargo.owner() == city.polityId ? cargo : null;
    }

    public static String run(ServerLevel level, SimControl sim, City city, String goal) {
        if (city == null || sim.city(city.id) != city || city.population <= 0) {
            throw new IllegalArgumentException("这座城现在没有可调动的居民，可以改选一座有人住的城。");
        }
        return switch (goal) {
            case "hunt" -> hunt(level, sim, city, false).message();
            case "farm" -> {
                if (!sim.usesPhysicalFood()) {
                    throw new IllegalArgumentException("这局没有启用实体农田产粮，可以先派人打猎。");
                }
                yield CivicWork.requestFood(level, sim, city, false);
            }
            case "relief" -> sim.usesPhysicalFood() ? CivicWork.requestFood(level, sim, city, true)
                    : hunt(level, sim, city, true).message();
            default -> throw new IllegalArgumentException("请说明是要派人打猎、增产，还是先找粮救急。");
        };
    }

    record HuntDispatch(int worker, String message) {}

    static HuntDispatch hunt(ServerLevel level, SimControl sim, City city, boolean needsPrey) {
        if (sim.relocating(city.id)) throw new IllegalArgumentException("这座城正在整体搬迁，当前无法派人打猎。");
        boolean trial = sim.usesPhysicalFood();
        if (trial) HuntFollowUp.resumeHunt(level, sim, city);
        if (trial && hunting(sim, city)) return new HuntDispatch(0, "本城已有猎人在行动或回城，未重复派人。");
        if (trial) HuntFollowUp.discardPending(sim, city, "原猎单已结束，不能改等另一批猎获");
        var last = recent.get(city);
        if (!trial && last != null && last.owner == city.polityId) {
            var oldResident = last.resident.get();
            var oldWork = last.work.get();
            var oldGoal = oldResident == null ? null : oldResident.behaviourGoal();
            if (oldGoal != null && oldWork != null && oldGoal.tracking(oldWork)) {
                return new HuntDispatch(0, "本城已有一人出猎，未重复派人。");
            }
        }
        double range = city.territoryRadius() + ResidentWork.HUNT_SEARCH;
        var area = new AABB(city.x - range, level.getMinBuildHeight(), city.z - range,
                city.x + range + 1, level.getMaxBuildHeight(), city.z + range + 1);
        var candidates = new ArrayList<Hunter>();
        for (var resident : level.getEntitiesOfClass(AbstractResident.class, area, r -> r.getCityId() == city.id)) {
            var behaviour = resident.behaviourGoal();
            if (behaviour == null || trial && (!HuntReturn.canCarry(sim, city, resident)
                    || MineLabour.reserved(sim, resident.getResidentId()))
                    || !behaviour.canOrderHunt(level, sim)) continue;
            var work = ResidentWork.prepareHunt(level, resident, sim, city);
            boolean trained = resident.getJob() == ResidentJob.HUNTER;
            if (work.hasHuntPrey() || trained && !needsPrey && !sim.usesPhysicalFood()) {
                candidates.add(new Hunter(resident, behaviour, work, trained));
            }
        }
        var priority = Comparator.comparing((Hunter hunter) -> !hunter.work().hasHuntPrey())
                .thenComparing(hunter -> !hunter.trained());
        candidates.sort(trial ? priority.thenComparingInt(hunter -> hunter.resident().getResidentId()) : priority);
        for (var hunter : candidates) {
            if (!hunter.behaviour().orderHunt(level, sim, city, hunter.work())) continue;
            HuntReturn.clearReport(city);
            FarHunt.clearReport(city);
            recent.put(city, new Report(city.polityId, hunter.resident().getResidentId(), hunter.work().huntPreyId(), trial,
                    new WeakReference<>(hunter.resident()),
                    new WeakReference<>(hunter.work()), hunter.work().receipt));
            String action = hunter.work().hasHuntPrey()
                    ? (hunter.trained() ? "已派猎人追猎" : "已派一位成年居民临时追猎")
                    : "已派猎人去猎场找猎物";
            return new HuntDispatch(hunter.resident().getResidentId(), trial ? action + "。猎获须由原猎人带回城后才会入库。"
                    : (needsPrey ? "眼下没有熟粮可收，" : "") + action + "，打到猎物才会入库。");
        }
        int farWorker = trial ? FarHunt.dispatch(level, sim, city) : 0;
        if (farWorker > 0) {
            HuntReturn.clearReport(city);
            recent.remove(city);
            return new HuntDispatch(farWorker, "已派成年居民追猎。猎获须由原猎人带回城后才会入库。");
        }
        throw new IllegalArgumentException(needsPrey
                ? "眼下没有能马上追猎的人手和猎物。"
                : "眼下没有能安全出猎的居民，或找不到可追猎的动物。可以等附近安全、猎人空闲后再试。");
    }

    private record Hunter(AbstractResident resident, ResidentBehaviourGoal behaviour, ResidentWork work, boolean trained) {}
}
