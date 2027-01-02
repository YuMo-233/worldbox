package com.yumo233.worldbox.entity;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Map;
import java.util.WeakHashMap;

import com.yumo233.worldbox.sim.CivicFood.HuntCargo;
import com.yumo233.worldbox.sim.CivicArea;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.Resident;
import com.yumo233.worldbox.sim.FishingOrder;
import com.yumo233.worldbox.sim.ResidentJob;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimHost;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.AABB;

/** 玩家直接下达的粮食任务，由调用方核验城市权限。 */
public final class FoodOrder {
    private FoodOrder() {}

    private record Report(int owner, int workerId, WeakReference<AbstractResident> resident,
                          WeakReference<ResidentWork> work, ResidentWork.HuntReceipt receipt) {}
    private static final Map<City, Report> recent = new WeakHashMap<>();
    private record FishingResult(int owner, String detail) {}
    private static final Map<City, FishingResult> fishingResults = new WeakHashMap<>();

    public static String recall(SimControl sim, City city) {
        String followUp = sim.usesPhysicalFood() && HuntFollowUp.discardPending(sim, city, "已召回原猎人") ? "后续农务已撤下。" : "";
        HuntCargo cargo = sim.usesPhysicalFood() ? HuntReturn.recall(sim, city) : null;
        if (cargo != null) return HuntReturn.carryingReport(cargo) + followUp;
        var fishing = sim.civic().fishingOrder(city.id);
        if (fishing != null && fishing.owner() == city.polityId) {
            FishingTrip.recall(sim, city, fishing);
            return "已召回捕鱼的猎人，尚未捕获的鱼不计入库。" + followUp;
        }
        if (sim.usesPhysicalFood() && sim.civic().huntPursuit(city.id) != null) {
            FarHunt.recall(sim, city);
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
        var fishing = sim.civic().fishingOrder(city.id);
        if (fishing != null && fishing.owner() == city.polityId) return true;
        var pursuit = sim.civic().huntPursuit(city.id);
        return currentCargo(sim, city) != null || pursuit != null && pursuit.owner() == city.polityId || huntingOrder(city);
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
        var pursuit = sim.civic().huntPursuit(city.id);
        if (CivicPresence.fishingWorker(sim, source) != null) return true;
        if (cargo != null && cargo.worker() == residentId
                || pursuit != null && pursuit.owner() == city.polityId && pursuit.worker() == residentId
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
        FarHunt.restore(sim);
        for (City city : sim.cities()) {
            HuntFollowUp.resumeHunt(level, sim, city);
        }
        CreatureEntityService.refreshObservation(level, sim);
        FarHunt.tick(level, sim);
        tickFishing(level, sim);
        HuntReturn.tick(level, sim);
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
        if (FishingTrip.advanceExit(level, sim, city, resident, safe)) return true;
        var order = sim.civic().fishingOrder(city.id);
        if (order != null && order.owner() == city.polityId && order.worker() == resident.getResidentId()
                && resident.represents(sim.resident(order.worker()))) {
            FishingTrip.tick(level, sim, city, order, resident, safe);
            return true;
        }
        return FarHunt.advanceVisible(level, sim, city, resident, safe);
    }

    public static String report(SimControl sim, City city) {
        var fishing = sim.civic().fishingOrder(city.id);
        if (fishing != null && fishing.owner() == city.polityId) return fishingStatus(fishing);
        HuntCargo cargo = currentCargo(sim, city);
        if (cargo == null && sim.usesPhysicalFood()) FarHunt.restore(sim);
        return cargo == null ? report(city) : HuntReturn.carryingReport(cargo);
    }

    public static String report(City city) {
        String result = HuntReturn.report(city);
        if (result != null) return result;
        var catchResult = fishingResults.get(city);
        if (catchResult != null && catchResult.owner() == city.polityId) return catchResult.detail();
        result = FarHunt.report(city);
        if (result != null) return result;
        var last = recent.get(city);
        if (last == null || last.owner != city.polityId) return city.name + "这次进游戏后还没有可核对的派猎记录。";
        if (last.receipt.interrupted) return "已停猎，回程中断，未确认到家。";
        if (last.receipt.arrived) return "已召回，这次出猎的人已回到家。";
        if (last.receipt.inTown) return "已停猎，确认人在城内，未确认到家。";
        if (last.receipt.recalled) return "已停猎并通知回城，尚未确认到家。";
        if (last.receipt.delivered > 0) return city.name + "上次派人打猎，已打到猎物，实际入库 " + last.receipt.delivered + " 份粮。";
        if (huntingOrder(city)) return "上次派的人还在打猎，暂时没有猎获入库。";
        var resident = last.resident.get();
        if (resident != null && !resident.isAlive()) return "猎人已死亡，这次出猎没有猎获入库。";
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

    /** 城里统一调人。陆路无猎物时再找有退路的浅水，不用水域面积折算鱼粮。 */
    static String forage(ServerLevel level, SimControl sim, City city) {
        var town = sim.civic().town(city.id);
        if (town != null && town.owner == city.polityId && town.stopHunt) return "本城已停猎，包括捕鱼。";
        FarHunt.restore(sim);
        if (hunting(sim, city)) return report(sim, city);
        HuntFollowUp.resumeHunt(level, sim, city);
        if (hunting(sim, city)) return report(sim, city);
        var hunt = dispatchLand(level, sim, city, null, false);
        if (hunt != null) return hunt.message();
        return dispatchFish(level, sim, city, null, false);
    }

    public static boolean fishAvailable(ServerLevel level, SimControl sim, City city, CivicArea area) {
        if (!canFish(sim, city)) return false;
        var terrain = new HuntTerrain(level, sim, city);
        var start = terrain.feet(city.x, city.z);
        return start != null && FishingShore.find(level, sim, city, start, area) != null;
    }

    private static boolean canFish(SimControl sim, City city) {
        return city != null && sim.city(city.id) == city && city.population > 0 && sim.usesPhysicalFood()
                && !sim.relocating(city.id);
    }

    public static String fishAt(ServerLevel level, SimControl sim, City city, CivicArea area) {
        return dispatchFish(level, sim, city, area, true);
    }

    /** 用与实际派工相同的居民筛选和陆路检查勘察捕鱼。 */
    public static FishingShore.Site inspectFishing(ServerLevel level, SimControl sim, City city, CivicArea area,
                                                  BlockPos selectedWater) {
        if (!canFish(sim, city) || hunting(sim, city)) return null;
        try {
            return findFish(level, sim, city, area, selectedWater).site();
        } catch (IllegalArgumentException unavailable) {
            return null;
        }
    }

    public static CivicWork.Result fishAtConfirmed(ServerLevel level, SimControl sim, City city, CivicArea area,
                                                   BlockPos selectedWater, FishingShore.Site approved) {
        if (!canFish(sim, city) || hunting(sim, city)) return CivicWork.Result.blocked("本城当前无法派人捕鱼。");
        try {
            var trip = findFish(level, sim, city, area, selectedWater);
            if (!trip.site().equals(approved)) return CivicWork.Result.blocked("鱼群或下水点已变，请重新勘察。");
            return CivicWork.Result.accepted(sendFisher(level, sim, city, trip, true));
        } catch (IllegalArgumentException unavailable) {
            return CivicWork.Result.blocked(unavailable.getMessage());
        }
    }

    private static String dispatchFish(ServerLevel level, SimControl sim, City city, CivicArea area, boolean ordered) {
        if (!canFish(sim, city)) throw new IllegalArgumentException("选一座有居民、没有迁居的城市才能派人捕鱼。");
        if (hunting(sim, city)) return "本城已有猎人在行动或回城，未重复派人。";
        return sendFisher(level, sim, city, findFish(level, sim, city, area, null), ordered);
    }

    private record FishDispatch(Resident worker, AbstractResident body, FishingShore.Site site,
                                double x, double y, double z) {}

    private static FishDispatch findFish(ServerLevel level, SimControl sim, City city, CivicArea area, BlockPos selectedWater) {
        var terrain = new HuntTerrain(level, sim, city);
        var workers = sim.residentsOf(city.id).stream()
                .filter(r -> FarHunt.available(sim, city, r) && !busyHunter(sim, r.id))
                .sorted(Comparator.comparing((Resident r) -> r.job != ResidentJob.HUNTER).thenComparingInt(r -> r.id))
                .toList();
        int attempts = 0;
        for (var person : workers) {
            var body = FarHunt.entity(level, sim, person);
            if (body != null && (body.behaviourGoal() == null || !body.behaviourGoal().canOrderHunt(level, sim))) continue;
            if (body == null && sim.nearby().hasResident(person.id)) continue;
            if (!HuntReturn.canCarry(sim, city, person)) continue;
            double x = body == null ? sim.nearby().residentX(city, person) : body.getX();
            double y = body == null ? sim.nearby().residentFeet(person) : body.getY();
            double z = body == null ? sim.nearby().residentZ(city, person) : body.getZ();
            var start = terrain.footing(x, y, z);
            if (start == null) continue;
            if (++attempts > 4) break;
            var site = FishingShore.find(level, sim, city, start, area, selectedWater);
            if (site == null) continue;
            return new FishDispatch(person, body, site, x, Double.isFinite(y) ? y : start.getY(), z);
        }
        throw new IllegalArgumentException(attempts == 0 ? "暂时没有能安全出发的猎人。"
                : "没找到能靠近活鱼的浅水岸线。请换一段河岸或等鱼群靠近。");
    }

    private static String sendFisher(ServerLevel level, SimControl sim, City city, FishDispatch trip, boolean ordered) {
        var bank = trip.site().bank();
        var water = trip.site().shallows();
        var order = new FishingOrder(city.id, city.polityId, trip.worker().id, trip.site().fish(),
                bank.getX(), bank.getY(), bank.getZ(), water.getX(), water.getY(), water.getZ(),
                HuntReturn.returnClock(level, sim) + FarHunt.TIMEOUT, ordered, trip.x(), trip.y(), trip.z(), 0);
        sim.civic().putFishingOrder(order);
        if (ordered) sim.civic().manage(city).stopHunt = false;
        if (trip.body() != null) trip.body().clearSimDestination();
        recent.remove(city);
        fishingResults.remove(city);
        HuntReturn.clearReport(city);
        FarHunt.clearReport(city);
        return fishingStatus(order);
    }

    private static String fishingStatus(FishingOrder order) {
        return "猎人正前往浅水区（" + order.waterX() + "，" + order.waterZ() + "）捕鱼，带回城后才入仓。";
    }

    static void fishingResult(City city, String detail) {
        fishingResults.put(city, new FishingResult(city.polityId, detail));
    }

    private static void tickFishing(ServerLevel level, SimControl sim) {
        RiverFish.tick(level, sim);
        FishingTrip.tickExits(level, sim);
        for (var order : java.util.List.copyOf(sim.civic().fishingOrders())) {
            var city = sim.city(order.cityId());
            var worker = sim.resident(order.worker());
            if (city == null || city.polityId != order.owner() || !FarHunt.available(sim, city, worker)) {
                sim.civic().clearFishingOrder(order.cityId());
                continue;
            }
            var town = sim.civic().town(city.id);
            if (town != null && town.owner == order.owner() && town.stopHunt
                    || HuntReturn.returnClock(level, sim) >= order.deadline()) {
                FishingTrip.recall(sim, city, order);
                continue;
            }
            if (!sim.nearby().hasResident(worker.id)) FishingTrip.tick(level, sim, city, order, null, true);
        }
    }

    private static HuntDispatch dispatchLand(ServerLevel level, SimControl sim, City city, CivicArea area, boolean ordered) {
        int worker = FarHunt.dispatch(level, sim, city, area, ordered);
        if (worker <= 0) return null;
        HuntReturn.clearReport(city);
        recent.remove(city);
        fishingResults.remove(city);
        return new HuntDispatch(worker, "已派猎人追猎。猎获须由原猎人带回城后才会入库。");
    }

    record HuntDispatch(int worker, String message) {}

    static HuntDispatch hunt(ServerLevel level, SimControl sim, City city, boolean needsPrey) {
        return hunt(level, sim, city, needsPrey, null);
    }

    public static String huntAt(ServerLevel level, SimControl sim, City city, CivicArea site) {
        if (city == null || sim.city(city.id) != city || city.population <= 0) {
            throw new IllegalArgumentException("这座城现在没有可调动的居民，可以改选一座有人住的城。");
        }
        return hunt(level, sim, city, false, site).message();
    }

    private static HuntDispatch hunt(ServerLevel level, SimControl sim, City city, boolean needsPrey, CivicArea area) {
        if (sim.relocating(city.id)) throw new IllegalArgumentException("这座城正在整体搬迁，当前无法派人打猎。");
        if (sim.usesPhysicalFood()) {
            FarHunt.restore(sim);
            HuntFollowUp.resumeHunt(level, sim, city);
            if (hunting(sim, city)) return new HuntDispatch(0, "本城已有猎人在行动或回城，未重复派人。");
            HuntFollowUp.discardPending(sim, city, "原猎单已结束，不能改等另一批猎获");
            var hunt = dispatchLand(level, sim, city, area, true);
            if (hunt == null) throw unavailable(needsPrey, area);
            sim.civic().manage(city).stopHunt = false;
            return hunt;
        }
        var last = recent.get(city);
        if (last != null && last.owner == city.polityId) {
            var oldResident = last.resident.get();
            var oldWork = last.work.get();
            var oldGoal = oldResident == null ? null : oldResident.behaviourGoal();
            if (oldGoal != null && oldWork != null && oldGoal.tracking(oldWork)) {
                return new HuntDispatch(0, "本城已有一人出猎，未重复派人。");
            }
        }
        double range = city.territoryRadius() + ResidentWork.HUNT_SEARCH;
        var residentsArea = new AABB(city.x - range, level.getMinBuildHeight(), city.z - range,
                city.x + range + 1, level.getMaxBuildHeight(), city.z + range + 1);
        var candidates = new ArrayList<Hunter>();
        for (var resident : level.getEntitiesOfClass(AbstractResident.class, residentsArea, r -> r.getCityId() == city.id)) {
            var behaviour = resident.behaviourGoal();
            if (behaviour == null || !behaviour.canOrderHunt(level, sim)) continue;
            var work = ResidentWork.prepareHunt(level, resident, sim, city, area);
            boolean trained = resident.getJob() == ResidentJob.HUNTER;
            if (work.hasHuntPrey() || trained && !needsPrey && area == null) {
                candidates.add(new Hunter(resident, behaviour, work, trained));
            }
        }
        var priority = Comparator.comparing((Hunter hunter) -> !hunter.work().hasHuntPrey())
                .thenComparing(hunter -> !hunter.trained());
        candidates.sort(priority);
        for (var hunter : candidates) {
            if (!hunter.behaviour().orderHunt(level, sim, city, hunter.work())) continue;
            HuntReturn.clearReport(city);
            FarHunt.clearReport(city);
            recent.put(city, new Report(city.polityId, hunter.resident().getResidentId(),
                    new WeakReference<>(hunter.resident()),
                    new WeakReference<>(hunter.work()), hunter.work().receipt));
            String action = hunter.work().hasHuntPrey()
                    ? (hunter.trained() ? "已派猎人追猎" : "已派一位成年居民临时追猎")
                    : "已派猎人去猎场找猎物";
            return new HuntDispatch(hunter.resident().getResidentId(),
                    (needsPrey ? "眼下没有熟粮可收，" : "") + action + "，打到猎物才会入库。");
        }
        throw unavailable(needsPrey, area);
    }

    private static IllegalArgumentException unavailable(boolean needsPrey, CivicArea area) {
        return new IllegalArgumentException(area != null ? "指定猎场暂无可追猎的动物，或没有可安全到达的猎人。" : needsPrey
                ? "眼下没有能马上追猎的人手和猎物。"
                : "眼下没有能安全出猎的居民，或找不到可追猎的动物。可以等附近安全、猎人空闲后再试。");
    }

    private record Hunter(AbstractResident resident, ResidentBehaviourGoal behaviour, ResidentWork work, boolean trained) {}
}
