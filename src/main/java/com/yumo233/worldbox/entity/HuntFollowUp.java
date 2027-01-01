package com.yumo233.worldbox.entity;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.CivicFood.HuntCargo;
import com.yumo233.worldbox.sim.CivicSites.Waiting;
import com.yumo233.worldbox.sim.SimControl;

import net.minecraft.server.level.ServerLevel;

/** 将农务安排在本次原猎人实际交粮之后。等待凭据跟随民生账存档。 */
public final class HuntFollowUp {
    private HuntFollowUp() {}

    public static CivicWork.Result start(ServerLevel level, SimControl sim, City city, String next) {
        return start(level, sim, city, next, false);
    }

    public static CivicWork.Result start(ServerLevel level, SimControl sim, City city, String next, boolean existingOnly) {
        if (!"farm".equals(next) && !"harvest".equals(next)) {
            return CivicWork.Result.blocked("出猎后只能接播种或收割。");
        }
        if (!sim.usesPhysicalFood() || !SandboxDimension.isSandbox(level) || !CivicWork.validCity(sim, city)) {
            return CivicWork.Result.blocked("需要选择本局有居民的出发城。");
        }
        var sites = sim.civic().sites;
        resumeHunt(level, sim, city);
        var existing = sites.waiting(city.id);
        if (existing != null && stillValid(level, sim, city, existing)) {
            if (!next.equals(existing.action)) return CivicWork.Result.blocked("本城已有待办的出猎后农务。");
            return CivicWork.Result.accepted("已有这项安排。" + (existing.delivered
                    ? "原猎人已实际交粮，正在等农务登记。" : waitingFor(next)));
        }
        sites.clearWait(city.id);
        if (existingOnly) {
            var cargo = sim.civic().huntCargo(city.id);
            if (cargo != null && validCargo(sim, city, cargo, cargo.worker())) {
                sites.waitFor(city.id, city.polityId, cargo.worker(), next);
                return CivicWork.Result.accepted("已绑定本城正在返程的猎人。" + waitingFor(next));
            }
            var active = FoodOrder.activeHunt(city);
            if (cargo == null && validHunt(level, sim, city, active)) {
                bind(sim, city, next, active);
                return CivicWork.Result.accepted("已绑定本城已经出发的猎人。" + waitingFor(next));
            }
            return CivicWork.Result.blocked("本城没有正在出猎或携带猎获回城的猎人，未另行派人。");
        }
        FoodOrder.HuntDispatch dispatched;
        try {
            dispatched = FoodOrder.hunt(level, sim, city, false);
        } catch (IllegalArgumentException unavailable) {
            return CivicWork.Result.blocked(unavailable.getMessage());
        }
        if (dispatched.worker() <= 0) return CivicWork.Result.blocked(dispatched.message());
        var active = FoodOrder.activeHunt(city);
        if (!validHunt(level, sim, city, active) || active.worker() != dispatched.worker()) {
            return CivicWork.Result.blocked("未能核对刚派出的猎人和猎物，未安排后续农务。");
        }
        bind(sim, city, next, active);
        sim.civic().manage(city).stopHunt = false;
        return CivicWork.Result.accepted(dispatched.message() + waitingFor(next));
    }

    private static void bind(SimControl sim, City city, String next, FoodOrder.ActiveHunt hunt) {
        var sites = sim.civic().sites;
        sites.waitFor(city.id, city.polityId, hunt.worker(), next);
        var wait = sites.waiting(city.id);
        wait.prey = hunt.prey();
        wait.deadline = hunt.deadline();
    }

    private static String waitingFor(String action) {
        return "等这位猎人带回的猎获实际交清，再安排" + ("harvest".equals(action) ? "收割。" : "播种。");
    }

    public static void tick(ServerLevel level, SimControl sim) {
        if (!sim.usesPhysicalFood() || sim.speed() <= 0 || !SandboxDimension.isSandbox(level)) return;
        var sites = sim.civic().sites;
        for (City city : sim.cities()) {
            var wait = sites.waiting(city.id);
            if (wait == null) continue;
            if (!stillValid(level, sim, city, wait)) {
                sites.clearWait(city.id);
                continue;
            }
            if (!wait.delivered) continue;
            CivicWork.Result result;
            try {
                result = CivicWork.requestFarm(level, sim, city, null, "harvest".equals(wait.action));
            } catch (IllegalArgumentException queueFull) {
                // 保留已交粮的凭据，等民生账有空位再登记。
                continue;
            }
            // 即便田暂未就绪，requestFarm 也已登记可重试的工单。
            sites.clearWait(city.id);
            WorldBoxMod.LOGGER.info("[worldbox] 猎获交粮后已登记农务 城={} 猎人={} 动作={} 结果={}",
                    city.id, wait.worker, wait.action, result.message());
        }
    }

    private static boolean stillValid(ServerLevel level, SimControl sim, City city, Waiting wait) {
        if (!CivicWork.validCity(sim, city) || wait.owner != city.polityId) return false;
        if (wait.delivered) return true;
        var cargo = sim.civic().huntCargo(city.id);
        if (cargo != null) return validCargo(sim, city, cargo, wait.worker);
        var hunt = FoodOrder.activeHunt(city);
        return validHunt(level, sim, city, hunt) && hunt.worker() == wait.worker
                && (wait.prey == 0 || hunt.prey() == wait.prey && hunt.deadline() == wait.deadline);
    }

    private static boolean validCargo(SimControl sim, City city, HuntCargo cargo, int worker) {
        var hunter = sim.resident(worker);
        return hunter != null && hunter.cityId == city.id && !cargo.recalled() && cargo.amount() > 0
                && cargo.cityId() == city.id && cargo.owner() == city.polityId && cargo.worker() == worker;
    }

    private static boolean validHunt(ServerLevel level, SimControl sim, City city, FoodOrder.ActiveHunt hunt) {
        if (hunt == null || hunt.deadline() <= HuntReturn.returnClock(level, sim)) return false;
        var prey = sim.creatureById(hunt.prey());
        return HuntReturn.canCarry(sim, city, sim.resident(hunt.worker())) && ResidentWork.huntable(prey, true)
                && ResidentWork.inHuntingGround(sim, city, prey.x, prey.z);
    }

    static int boundPrey(SimControl sim, City city, int worker) {
        var wait = sim.civic().sites.waiting(city.id);
        return wait != null && !wait.delivered && wait.owner == city.polityId && wait.worker == worker ? wait.prey : 0;
    }

    static void resumeHunt(ServerLevel level, SimControl sim, City city) {
        var wait = sim.civic().sites.waiting(city.id);
        if (wait == null || wait.delivered || wait.prey <= 0 || wait.owner != city.polityId
                || !CivicWork.validCity(sim, city) || sim.civic().huntCargo(city.id) != null
                || FoodOrder.hasHuntReport(city)) return;
        var town = sim.civic().town(city.id);
        if (town != null && town.owner == city.polityId && town.stopHunt) return;
        FarHunt.resume(level, sim, city, sim.resident(wait.worker), sim.creatureById(wait.prey), wait.deadline);
    }

    static void discardPending(SimControl sim, City city) {
        var wait = sim.civic().sites.waiting(city.id);
        if (wait != null && !wait.delivered) sim.civic().sites.clearWait(city.id);
    }

    static void discardFailedCargo(SimControl sim, HuntCargo cargo) {
        var wait = sim.civic().sites.waiting(cargo.cityId());
        if (wait != null && !wait.delivered && wait.owner == cargo.owner() && wait.worker == cargo.worker()) {
            sim.civic().sites.clearWait(cargo.cityId());
        }
    }
}
