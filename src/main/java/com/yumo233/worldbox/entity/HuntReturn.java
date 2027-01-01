package com.yumo233.worldbox.entity;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.sim.CivicFood.HuntCargo;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.Resident;
import com.yumo233.worldbox.sim.ResidentActivity;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimRules;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.levelgen.Heightmap;

/** 猎获由模拟层保存，原猎人走到交粮点后按实际收粮量交接。 */
final class HuntReturn {
    private static final int RETURN_TIMEOUT = 3 * SimControl.TRIAL_DAY_TICKS;
    private static final int ROUTE_RETRY = 20;
    private static final Map<City, Route> routes = new WeakHashMap<>();

    private HuntReturn() {}

    private static final class Route {
        final int owner;
        final int worker;
        final Set<BlockPos> blocked = new HashSet<>();
        HuntCargo cargo;
        BlockPos feet;
        boolean walking;
        long retryAt;
        long nextFarStep;
        String result;

        Route(HuntCargo cargo) {
            this.cargo = cargo;
            owner = cargo.owner();
            worker = cargo.worker();
        }
    }

    static boolean canCarry(SimControl sim, City city, AbstractResident worker) {
        int workerId = worker.getResidentId();
        var resident = sim.resident(workerId);
        return canCarry(sim, city, resident) && worker.isAlive() && !worker.isRemoved() && !worker.isPassenger()
                && !worker.onSiteDuty() && !worker.onCivicDuty() && worker.getCityId() == city.id && worker.represents(resident);
    }

    static boolean canCarry(SimControl sim, City city, Resident resident) {
        if (resident == null || resident.id <= 0 || resident.cityId != city.id || sim.resident(resident.id) != resident
                || sim.city(city.id) != city || sim.relocating(city.id) || sim.civic().huntCargo(city.id) != null
                || sim.civic().worker(resident.id) != null) return false;
        for (City other : sim.cities()) {
            HuntCargo cargo = sim.civic().huntCargo(other.id);
            if (cargo != null && cargo.worker() == resident.id) return false;
        }
        return true;
    }

    static boolean record(ServerLevel level, SimControl sim, City city, AbstractResident worker, int amount) {
        if (amount <= 0 || !canCarry(sim, city, worker)) return false;
        HuntCargo cargo = new HuntCargo(city.id, city.polityId, worker.getResidentId(), amount, false,
                Double.NaN, Double.NaN, Double.NaN, returnClock(level, sim) + RETURN_TIMEOUT, false, 0);
        if (!FoodOrder.isHuntingForFollowUp(city, cargo.worker())) {
            HuntFollowUp.discardFailedCargo(sim, cargo, "本次猎获与原猎单不符");
        }
        cargo = atGround(cargo, worker);
        sim.civic().putHuntCargo(cargo);
        routes.put(city, new Route(cargo));
        return true;
    }

    static void record(ServerLevel level, SimControl sim, City city, Resident worker, int amount, BlockPos feet) {
        if (amount <= 0 || !canCarry(sim, city, worker)) return;
        var cargo = new HuntCargo(city.id, city.polityId, worker.id, amount, false,
                feet.getX() + 0.5, feet.getY(), feet.getZ() + 0.5,
                returnClock(level, sim) + RETURN_TIMEOUT, false, 0);
        if (!FoodOrder.isHuntingForFollowUp(city, cargo.worker())) {
            HuntFollowUp.discardFailedCargo(sim, cargo, "本次猎获与原猎单不符");
        }
        sim.civic().putHuntCargo(cargo);
        sim.nearby().restoreHuntCarrier(city, worker, cargo);
        routes.put(city, new Route(cargo));
    }

    static HuntCargo recall(SimControl sim, City city) {
        HuntCargo cargo = sim.civic().huntCargo(city.id);
        if (cargo == null || cargo.owner() != city.polityId) return null;
        if (!cargo.recalled()) {
            cargo = new HuntCargo(cargo.cityId(), cargo.owner(), cargo.worker(), cargo.amount(), true,
                    cargo.lastX(), cargo.lastY(), cargo.lastZ(), cargo.returnDeadline(), cargo.reachedDepot(), cargo.delivered());
            sim.civic().putHuntCargo(cargo);
            Route route = routes.get(city);
            if (route != null && route.owner == cargo.owner() && route.worker == cargo.worker()) route.cargo = cargo;
        }
        return cargo;
    }

    static void tick(ServerLevel level, SimControl sim) {
        long now = returnClock(level, sim);
        for (City city : sim.cities()) {
            HuntCargo cargo = sim.civic().huntCargo(city.id);
            if (cargo == null || sim.relocating(city.id)) continue;
            Route route = check(sim, city, cargo, now);
            cargo = route.cargo;
            int entityId = sim.nearby().residentEntityId(cargo.worker());
            if (entityId == 0 && route.result == null && sim.usesPhysicalFood()) {
                advanceFar(level, sim, city, cargo, route, now);
                continue;
            }
            if (entityId == 0 || !(level.getEntity(entityId) instanceof AbstractResident worker)
                    || !worker.represents(sim.resident(cargo.worker()))) continue;
            if (route.result != null) {
                if (route.walking && headingTo(worker, route.feet)) worker.clearSimDestination();
                continue;
            }
            if (!worker.isAlive()) {
                fail(sim, city, cargo, route, "猎人已死亡");
                continue;
            }
            route.cargo = rememberGround(sim, cargo, worker);
        }
    }

    static long returnClock(ServerLevel level, SimControl sim) {
        return sim.usesPhysicalFood() && sim.trialTime() >= 0
                ? (long) sim.day() * SimControl.TRIAL_DAY_TICKS + sim.trialTime() : level.getGameTime();
    }

    private static void advanceFar(ServerLevel level, SimControl sim, City city, HuntCargo cargo, Route route, long now) {
        if (now < route.nextFarStep) return;
        route.nextFarStep = now + 8;
        var resident = sim.resident(cargo.worker());
        // 旧档无最后站位时不能把猎获当作已经回仓。等真身重新找到站位再继续。
        if (!Double.isFinite(cargo.lastX()) || !Double.isFinite(cargo.lastY()) || !Double.isFinite(cargo.lastZ())) return;
        var terrain = new HuntTerrain(level, sim, city);
        double x = cargo.lastX(), z = cargo.lastZ();
        BlockPos at = BlockPos.containing(x, cargo.lastY(), z);
        BlockPos depot = FarHunt.depot(level, city, resident.id, terrain, x, z);
        if (depot == null) return;
        if (depot.equals(at)) {
            arrive(sim, route);
            deliver(level, sim, city, null, route);
            return;
        }
        var path = terrain.route(x, z, depot);
        BlockPos step = path.isEmpty() ? depot : path.getFirst();
        if (path.isEmpty() && (step.getX() != at.getX() || step.getZ() != at.getZ()
                || Math.abs(step.getY() - at.getY()) > 1)) return;
        double nextX = step.getX() + 0.5, nextZ = step.getZ() + 0.5;
        if (!sim.nearby().moveUnobservedResident(city, resident, nextX, step.getY(), nextZ, ResidentActivity.CARRYING)) return;
        var updated = new HuntCargo(cargo.cityId(), cargo.owner(), cargo.worker(), cargo.amount(), cargo.recalled(),
                nextX, step.getY(), nextZ, cargo.returnDeadline(), cargo.reachedDepot(), cargo.delivered());
        sim.civic().putHuntCargo(updated);
        route.cargo = updated;
    }

    private static Route check(SimControl sim, City city, HuntCargo cargo, long now) {
        if (cargo.returnDeadline() == 0) {
            // 旧存档此前未记录回仓期限。首次推进时补上，以后沿用该期限。
            cargo = new HuntCargo(cargo.cityId(), cargo.owner(), cargo.worker(), cargo.amount(), cargo.recalled(),
                    cargo.lastX(), cargo.lastY(), cargo.lastZ(), now + RETURN_TIMEOUT, cargo.reachedDepot(), cargo.delivered());
            sim.civic().putHuntCargo(cargo);
        }
        Route route = routes.get(city);
        if (route == null || route.result != null || route.worker != cargo.worker() || route.owner != cargo.owner()) {
            route = new Route(cargo);
            routes.put(city, route);
        }
        route.cargo = cargo;
        var carrier = sim.resident(cargo.worker());
        if (city.polityId != cargo.owner()) {
            fail(sim, city, cargo, route, "城池已易主");
        } else if (carrier == null) {
            fail(sim, city, cargo, route, "猎人已不在居民名册");
        } else if (carrier.cityId != city.id) {
            fail(sim, city, cargo, route, "猎人已离开本城名册");
        } else if (returnExpired(cargo, now)) {
            fail(sim, city, cargo, route, "猎人未能按时抵达交粮点");
        }
        return route;
    }

    static boolean returnExpired(HuntCargo cargo, long now) {
        return !cargo.reachedDepot() && cargo.returnDeadline() > 0 && now >= cargo.returnDeadline();
    }

    static void pause(City city, AbstractResident worker) {
        Route route = routes.get(city);
        if (route != null && route.worker == worker.getResidentId()) route.walking = false;
        worker.clearSimDestination();
    }

    static boolean advance(ServerLevel level, SimControl sim, City city, AbstractResident worker,
                           HuntCargo cargo, boolean safe) {
        if (sim.relocating(city.id)) return false;
        long now = returnClock(level, sim);
        Route route = check(sim, city, cargo, now);
        if (route.result != null) {
            if (safe) worker.clearSimDestination();
            return false;
        }
        if (!worker.represents(sim.resident(cargo.worker()))) return false;
        route.cargo = rememberGround(sim, route.cargo, worker);
        if (!safe || worker.isSleeping() || worker.isPassenger() || worker.onSiteDuty() || worker.onCivicDuty()
                || worker.getTarget() != null && worker.getTarget().isAlive()) return false;
        BlockPos feet = route.feet;
        if (feet != null && (!ResidentWorksites.standable(level, feet)
                || route.walking && !worker.hasSimTask() && !atDepot(worker, feet))) {
            route.blocked.add(feet);
            route.feet = null;
            route.walking = false;
            if (worker.hasSimTask()) worker.clearSimDestination();
        }
        if (route.feet == null && now >= route.retryAt) {
            route.feet = dropPoint(level, city, worker, route.blocked);
            if (route.feet == null) {
                route.blocked.clear();
                route.retryAt = now + ROUTE_RETRY;
            }
        }
        feet = route.feet;
        if (feet == null) return true;
        if (atDepot(worker, feet)) {
            arrive(sim, route);
            route.walking = false;
            if (worker.hasSimTask()) worker.clearSimDestination();
            if (now >= route.retryAt) {
                deliver(level, sim, city, worker, route);
                route.retryAt = now + ROUTE_RETRY;
            }
        } else if (!route.walking || !headingTo(worker, feet)) {
            worker.setWorkDestination(feet);
            route.walking = true;
        }
        return true;
    }

    private static boolean headingTo(AbstractResident worker, BlockPos feet) {
        return feet != null && worker.hasSimTask() && worker.simTargetX() == feet.getX() + 0.5
                && worker.simTargetZ() == feet.getZ() + 0.5;
    }

    private static boolean atDepot(AbstractResident worker, BlockPos feet) {
        return worker.onGround() && worker.distanceToSqr(feet.getX() + 0.5, feet.getY(), feet.getZ() + 0.5) <= 1;
    }

    private static void arrive(SimControl sim, Route route) {
        var cargo = route.cargo;
        if (cargo.reachedDepot()) return;
        route.cargo = new HuntCargo(cargo.cityId(), cargo.owner(), cargo.worker(), cargo.amount(), cargo.recalled(),
                cargo.lastX(), cargo.lastY(), cargo.lastZ(), cargo.returnDeadline(), true, cargo.delivered());
        sim.civic().putHuntCargo(route.cargo);
    }

    private static void deliver(ServerLevel level, SimControl sim, City city, AbstractResident worker, Route route) {
        var cargo = route.cargo;
        int stock = Math.max(0, city.food);
        int delivered = deposit(sim, city, cargo.amount());
        if (delivered == 0) return;
        var town = sim.civic().town(city.id);
        if (sim.usesPhysicalFood()) town = sim.civic().manage(city);
        if (town != null && town.owner == city.polityId) {
            town.game = (int) Math.min(Integer.MAX_VALUE, (long) town.game + delivered);
        }
        int total = cargo.delivered() + delivered;
        int remaining = cargo.amount() - delivered;
        WorldBoxMod.LOGGER.info("[worldbox] 猎获实际入库 城={} 国={} 居民={} 本次={} 库存前={} 库存后={} 在途={} 日={} 试玩刻={} 游戏刻={}",
                city.id, city.polityId, cargo.worker(), delivered, stock, city.food, remaining,
                sim.day(), sim.trialTime(), level.getGameTime());
        if (worker != null) worker.gesture(false);
        if (remaining > 0) {
            var remainder = new HuntCargo(cargo.cityId(), cargo.owner(), cargo.worker(), remaining,
                    cargo.recalled(), cargo.lastX(), cargo.lastY(), cargo.lastZ(), cargo.returnDeadline(), true, total);
            sim.civic().putHuntCargo(remainder);
            route.cargo = remainder;
            return;
        }
        if (!cargo.recalled()) sim.civic().sites.markDelivered(city.id, cargo.owner(), cargo.worker());
        finish(sim, city, route, "原猎人已回城交粮，实际入库 " + total + " 份。");
        if (worker != null) worker.rest(80);
    }

    private static HuntCargo atGround(HuntCargo cargo, AbstractResident worker) {
        if (!worker.isAlive() || worker.isRemoved() || !worker.onGround() || worker.isPassenger()
                || cargo.lastX() == worker.getX() && cargo.lastY() == worker.getY() && cargo.lastZ() == worker.getZ()) {
            return cargo;
        }
        return new HuntCargo(cargo.cityId(), cargo.owner(), cargo.worker(), cargo.amount(), cargo.recalled(),
                worker.getX(), worker.getY(), worker.getZ(), cargo.returnDeadline(), cargo.reachedDepot(), cargo.delivered());
    }

    private static HuntCargo rememberGround(SimControl sim, HuntCargo cargo, AbstractResident worker) {
        HuntCargo updated = atGround(cargo, worker);
        if (updated != cargo) sim.civic().putHuntCargo(updated);
        return updated;
    }

    static BlockPos dropPoint(ServerLevel level, City city, AbstractResident worker) {
        return dropPoint(level, city, worker, Set.of());
    }

    private static BlockPos dropPoint(ServerLevel level, City city, AbstractResident worker, Set<BlockPos> blocked) {
        var hearth = ResidentWorksites.hearth(level, city, worker.getResidentId(), false);
        if (hearth != null && !blocked.contains(hearth.feet())) return hearth.feet();
        BlockPos best = null;
        double distance = Double.POSITIVE_INFINITY;
        for (int dx = -4; dx <= 4; dx++) {
            for (int dz = -4; dz <= 4; dz++) {
                int x = city.x + dx;
                int z = city.z + dz;
                var chunk = level.getChunkSource().getChunkNow(x >> 4, z >> 4);
                if (chunk == null) continue;
                BlockPos feet = new BlockPos(x, chunk.getHeight(Heightmap.Types.WORLD_SURFACE, x & 15, z & 15) + 1, z);
                if (blocked.contains(feet) || !ResidentWorksites.standable(level, feet)) continue;
                double next = worker.distanceToSqr(x + 0.5, feet.getY(), z + 0.5);
                if (next >= distance) continue;
                best = feet;
                distance = next;
            }
        }
        return best;
    }

    private static int deposit(SimControl sim, City city, int amount) {
        int stock = Math.max(0, city.food);
        long limit = Math.min(Integer.MAX_VALUE, (long) city.population * SimRules.FOOD_STORE_MAX_DAYS);
        int accepted = (int) Math.min(amount, Math.max(0L, limit - stock));
        if (accepted == 0) return 0;
        if (sim.usesPhysicalFood()) return sim.deliverFood(city.id, accepted, true) ? Math.max(0, city.food - stock) : 0;
        city.food = stock + accepted;
        return accepted;
    }

    private static void fail(SimControl sim, City city, HuntCargo cargo, Route route, String reason) {
        HuntFollowUp.discardFailedCargo(sim, cargo, reason);
        finish(sim, city, route, reason + "，剩余 " + cargo.amount() + " 份猎获未入库。"
                + (cargo.delivered() > 0 ? "此前实际入库 " + cargo.delivered() + " 份。" : ""));
    }

    static String carryingReport(HuntCargo cargo) {
        String prefix = cargo.recalled() ? "已停猎。" : "已取得猎获。";
        if (cargo.reachedDepot()) {
            return prefix + "猎人已到交粮点，"
                    + (cargo.delivered() > 0 ? "已入库 " + cargo.delivered() + " 份，剩余 " : "粮仓暂未收下这批猎获，仍有 ")
                    + cargo.amount() + " 份待交。";
        }
        return prefix + "原猎人正带 " + cargo.amount() + " 份猎获回城，尚未入库。";
    }

    private static void finish(SimControl sim, City city, Route route, String result) {
        sim.civic().clearHuntCargo(city.id);
        var resident = sim.resident(route.worker);
        if (resident != null && resident.cityId == city.id) sim.nearby().finishUnobservedMovement(resident);
        route.result = result;
    }

    static boolean pending(City city) {
        Route route = routes.get(city);
        return route != null && route.owner == city.polityId && route.result == null;
    }

    static String report(City city) {
        Route route = routes.get(city);
        if (route == null || route.owner != city.polityId) return null;
        return route.result != null ? route.result : carryingReport(route.cargo);
    }

    static void clearReport(City city) {
        routes.remove(city);
    }
}
