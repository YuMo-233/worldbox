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
import com.yumo233.worldbox.sim.HuntPursuit;
import com.yumo233.worldbox.sim.ResidentJob;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimHost;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.animal.AbstractFish;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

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
            return huntActivity(sim, city) + followUp;
        }
        var last = recent.get(city);
        if (last == null || last.owner != city.polityId) return sim.usesPhysicalFood() ? huntActivity(sim, city) + followUp
                : "未安排新的出猎，本城没有可核对的派猎记录。";
        var resident = last.resident.get();
        var work = last.work.get();
        var hunter = resident == null ? null : resident.behaviourGoal();
        if (last.receipt.delivered == 0 && !last.receipt.recalled && hunter != null && work != null) hunter.recallHunt(sim, city, work);
        return huntActivity(sim, city) + followUp;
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
        String status = huntingPaused(sim, city) ? "本城停猎禁令生效，暂停自主打猎和捕鱼。" : "";
        return status + huntActivity(sim, city);
    }

    private static String huntActivity(SimControl sim, City city) {
        var fishing = sim.civic().fishingOrder(city.id);
        if (fishing != null && fishing.owner() == city.polityId) return fishingStatus(fishing);
        HuntCargo cargo = currentCargo(sim, city);
        if (cargo == null && sim.usesPhysicalFood()) FarHunt.restore(sim);
        return cargo == null ? report(city) : HuntReturn.carryingReport(cargo);
    }

    public static boolean huntingPaused(SimControl sim, City city) {
        var town = sim.civic().town(city.id);
        return town != null && town.owner == city.polityId && town.stopHunt;
    }

    public static String stopHunting(SimControl sim, City city) {
        if (!sim.usesPhysicalFood()) return recall(sim, city);
        sim.civic().manage(city).stopHunt = true;
        return "已启用本城停猎禁令，暂停自主打猎和捕鱼。" + recall(sim, city);
    }

    public static String resumeHunting(SimControl sim, City city) {
        if (!huntingPaused(sim, city)) return "本城没有生效中的停猎禁令。";
        sim.civic().town(city.id).stopHunt = false;
        return "已解除本城停猎禁令，居民可按条件自主打猎和捕鱼。";
    }

    private static String orderedHuntStatus(SimControl sim, City city, String message) {
        return huntingPaused(sim, city) ? message + "本城停猎禁令仍生效，这是一张手动工单。" : message;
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
        if (huntingPaused(sim, city)) return "本城已停猎，包括捕鱼。";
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
        var order = sim.civic().fishingOrder(city.id);
        if (order != null && order.owner() == city.polityId && !order.ordered()
                && matchingFishingSite(level, sim, city, order, area, null) != null) return true;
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
        if (!canFish(sim, city)) return null;
        try {
            return findFish(level, sim, city, area, selectedWater, true).site();
        } catch (IllegalArgumentException unavailable) {
            return null;
        }
    }

    public static CivicWork.Result fishAtConfirmed(ServerLevel level, SimControl sim, City city, CivicArea area,
                                                   BlockPos selectedWater, FishingShore.Site approved) {
        if (!canFish(sim, city)) return CivicWork.Result.blocked("本城当前无法派人捕鱼。");
        try {
            var trip = findFish(level, sim, city, area, selectedWater, true);
            if (!trip.site().equals(approved)) return CivicWork.Result.blocked("鱼群或下水点已变，请重新勘察。");
            return CivicWork.Result.accepted(sendFisher(sim, city, trip));
        } catch (IllegalArgumentException unavailable) {
            return CivicWork.Result.blocked(unavailable.getMessage());
        }
    }

    private static String dispatchFish(ServerLevel level, SimControl sim, City city, CivicArea area, boolean ordered) {
        if (!canFish(sim, city)) throw new IllegalArgumentException("选一座有居民、没有迁居的城市才能派人捕鱼。");
        if (!ordered && hunting(sim, city)) return "本城已有猎人在行动或回城，未重复派人。";
        return sendFisher(sim, city, findFish(level, sim, city, area, null, ordered));
    }

    private record FishDispatch(AbstractResident body, FishingShore.Site site, FishingOrder order, HuntPursuit pursuit) {}

    private static FishDispatch findFish(ServerLevel level, SimControl sim, City city, CivicArea area,
                                         BlockPos selectedWater, boolean ordered) {
        var pursuit = sim.civic().huntPursuit(city.id);
        var fishing = sim.civic().fishingOrder(city.id);
        var cargo = currentCargo(sim, city);
        if (ordered && cargo != null) {
            throw new IllegalArgumentException("本次捕鱼未受理。" + HuntReturn.carryingReport(cargo));
        }
        if (FishingTrip.exitingOrder(sim, city) != null) {
            throw new IllegalArgumentException("原捕鱼居民正在回岸，本次捕鱼未受理。");
        }
        int reassigned = 0;
        if (ordered && (pursuit != null || fishing != null)) {
            reassigned = pursuit == null ? fishing.worker() : pursuit.worker();
            boolean autonomous = pursuit == null ? fishing.owner() == city.polityId && !fishing.ordered()
                    : pursuit.owner() == city.polityId && !pursuit.ordered();
            if (!autonomous || HuntFollowUp.boundPrey(sim, city, reassigned) != 0) {
                throw new IllegalArgumentException("本城仍有已指定的猎务，本次捕鱼未受理。");
            }
        } else if (ordered && hunting(sim, city)) {
            throw new IllegalArgumentException("本城已有猎人在行动或回城，本次捕鱼未受理。");
        }
        var terrain = new HuntTerrain(level, sim, city);
        final int originalWorker = reassigned;
        var workers = sim.residentsOf(city.id).stream()
                .filter(r -> FarHunt.available(sim, city, r)
                        && (originalWorker == 0 ? !busyHunter(sim, r.id) : r.id == originalWorker))
                .sorted(Comparator.comparing((Resident r) -> r.job != ResidentJob.HUNTER).thenComparingInt(r -> r.id))
                .toList();
        int attempts = 0;
        for (var person : workers) {
            var body = FarHunt.entity(level, sim, person);
            if (body != null && (body.behaviourGoal() == null
                    || !body.behaviourGoal().canOrderHunt(level, sim, originalWorker != 0))) continue;
            if (body == null && sim.nearby().hasResident(person.id)) continue;
            if (!HuntReturn.canCarry(sim, city, person)) continue;
            if (fishing != null && originalWorker != 0) {
                var existingSite = matchingFishingSite(level, sim, city, fishing, area, selectedWater);
                if (existingSite != null) return new FishDispatch(null, existingSite, fishing.asPlayerOrder(), null);
            }
            if (originalWorker != 0 && body != null && (!body.onGround() || body.isInWater())) continue;
            Vec3 position;
            if (body != null) position = body.position();
            else if (pursuit != null) position = new Vec3(pursuit.lastX(), pursuit.lastY(), pursuit.lastZ());
            else if (fishing != null) position = new Vec3(fishing.lastX(), fishing.lastY(), fishing.lastZ());
            else position = new Vec3(sim.nearby().residentX(city, person), sim.nearby().residentFeet(person),
                    sim.nearby().residentZ(city, person));
            var start = terrain.footing(position.x, position.y, position.z);
            if (start == null) continue;
            if (++attempts > 4) break;
            var site = FishingShore.find(level, sim, city, start, area, selectedWater);
            if (site == null) continue;
            var bank = site.bank();
            var water = site.shallows();
            var order = new FishingOrder(city.id, city.polityId, person.id, site.fish(),
                    bank.getX(), bank.getY(), bank.getZ(), water.getX(), water.getY(), water.getZ(),
                    HuntReturn.returnClock(level, sim) + FarHunt.TIMEOUT, ordered, position.x,
                    Double.isFinite(position.y) ? position.y : start.getY(), position.z, 0);
            return new FishDispatch(body, site, order, pursuit);
        }
        throw new IllegalArgumentException(attempts == 0 ? "暂时没有能安全出发的猎人，本次捕鱼未受理。"
                : "没找到能靠近活鱼的浅水岸线。请换一段河岸或等鱼群靠近。");
    }

    private static FishingShore.Site matchingFishingSite(ServerLevel level, SimControl sim, City city,
                                                         FishingOrder order, CivicArea area, BlockPos selectedWater) {
        if (HuntReturn.returnClock(level, sim) >= order.deadline()) return null;
        var fish = level.getEntity(order.fish());
        var water = new BlockPos(order.waterX(), order.waterY(), order.waterZ());
        CivicArea selected = area == null ? CivicArea.near(city) : area;
        if (selectedWater != null && !selectedWater.equals(water)
                || !(fish instanceof AbstractFish alive) || !RiverFish.edible(alive)
                || !ResidentWork.allowedHuntingGround(sim, city, fish.getX(), fish.getZ())
                || !FarHunt.matchesArea(selected, fish.getX(), fish.getZ())
                || !FarHunt.matchesArea(selected, water.getX() + 0.5, water.getZ() + 0.5)) return null;
        var bank = new BlockPos(order.bankX(), order.bankY(), order.bankZ());
        var site = new FishingShore.Site(order.fish(), bank, water);
        return FishingShore.approach(level, sim, city, site) == null ? null : site;
    }

    private static String sendFisher(SimControl sim, City city, FishDispatch trip) {
        var order = trip.order();
        if (trip.pursuit() == null) sim.civic().putFishingOrder(order);
        else sim.civic().replaceAutonomousHuntWithFishing(trip.pursuit(), order);
        if (trip.body() != null) trip.body().clearSimDestination();
        recent.remove(city);
        fishingResults.remove(city);
        HuntReturn.clearReport(city);
        FarHunt.clearReport(city);
        String message = fishingStatus(order);
        return order.ordered() ? orderedHuntStatus(sim, city, message) : message;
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
            if (!order.ordered() && huntingPaused(sim, city)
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
            return new HuntDispatch(hunt.worker(), orderedHuntStatus(sim, city, hunt.message()));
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
