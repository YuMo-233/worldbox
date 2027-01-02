package com.yumo233.worldbox.entity;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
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
        BlockPos returnBank;
        BlockPos feet;
        boolean walking;
        BlockPos walkingTo;
        Deque<BlockPos> approach;
        long retryAt;
        long nextFarStep;
        CivicRemoteRoute.DepotRoute farRoute;
        BlockPos walkingFrom;
        long lastProgress;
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

    static boolean recordFish(ServerLevel level, SimControl sim, City city, Resident worker, int amount,
                              double x, BlockPos water, double z, BlockPos bank) {
        if (amount <= 0 || !canCarry(sim, city, worker)) return false;
        var cargo = new HuntCargo(city.id, city.polityId, worker.id, amount, false,
                x, water.getY(), z, returnClock(level, sim) + RETURN_TIMEOUT, false, 0);
        sim.civic().putHuntCargo(cargo);
        if (!cargo.equals(sim.civic().huntCargo(city.id))) return false;
        var route = new Route(cargo);
        route.returnBank = bank;
        routes.put(city, route);
        if (!sim.nearby().hasResident(worker.id)) sim.nearby().restoreHuntCarrier(city, worker, cargo);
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
                if (route.walking && headingTo(worker, route.walkingTo)) worker.clearSimDestination();
                continue;
            }
            if (!worker.isAlive()) {
                fail(sim, city, cargo, route, "猎人已死亡");
                continue;
            }
            route.cargo = rememberPosition(level, sim, cargo, worker);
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
        BlockPos water = FishingTrip.shallowFeet(level, x, cargo.lastY(), z);
        if (water != null) {
            if (FishingTrip.nearCamera(level, x, z)) return;
            BlockPos bank = FishingTrip.exitBank(level, sim, city, water, route.returnBank);
            if (bank != null) moveFar(sim, city, resident, route, bank);
            return;
        }
        BlockPos at = terrain.footing(x, cargo.lastY(), z);
        if (at == null) return;
        route.walking = false;
        var selected = route.farRoute;
        if (selected == null || !selected.target().equals(at) && (selected.steps().isEmpty()
                || !CivicRemoteRoute.adjacent(level, sim, city, at, selected.steps().peek()))) {
            selected = CivicRemoteRoute.depotRoute(level, sim, city, resident.id, at);
            route.farRoute = selected;
        }
        var depot = selected == null ? FarHunt.depot(level, city, resident.id, terrain, x, z) : selected.target();
        if (depot == null) return;
        if (depot.equals(at)) {
            if (!terrain.standable(at)) {
                route.farRoute = null;
                return;
            }
            arrive(sim, route);
            deliver(level, sim, city, null, route);
            return;
        }
        if (selected == null && !at.equals(terrain.feet(at.getX(), at.getZ()))) return;
        var path = selected == null ? terrain.route(x, z, depot) : selected.steps();
        if (path.isEmpty()) return;
        if (moveFar(sim, city, resident, route, path.getFirst()) && selected != null) selected.steps().removeFirst();
    }

    private static boolean moveFar(SimControl sim, City city, Resident resident, Route route, BlockPos step) {
        var cargo = route.cargo;
        double nextX = step.getX() + 0.5, nextZ = step.getZ() + 0.5;
        if (!sim.nearby().moveUnobservedResident(city, resident, nextX, step.getY(), nextZ, ResidentActivity.CARRYING)) {
            return false;
        }
        var updated = new HuntCargo(cargo.cityId(), cargo.owner(), cargo.worker(), cargo.amount(), cargo.recalled(),
                nextX, step.getY(), nextZ, cargo.returnDeadline(), cargo.reachedDepot(), cargo.delivered());
        sim.civic().putHuntCargo(updated);
        route.cargo = updated;
        return true;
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
        route.cargo = rememberPosition(level, sim, route.cargo, worker);
        if (!safe || worker.isSleeping() || worker.isPassenger() || worker.onSiteDuty() || worker.onCivicDuty()
                || worker.getTarget() != null && worker.getTarget().isAlive()) return false;
        BlockPos water = FishingTrip.shallowFeet(level, worker.getX(), worker.getY(), worker.getZ());
        if (water != null) {
            BlockPos bank = FishingTrip.exitBank(level, sim, city, water, route.returnBank);
            if (bank != null) FishingTrip.driveEdge(worker, bank);
            return true;
        }
        if (!worker.onGround() && FishingTrip.shallowFeet(level, route.cargo.lastX(),
                route.cargo.lastY(), route.cargo.lastZ()) != null) return true;
        BlockPos feet = route.feet;
        BlockPos here = BlockPos.containing(worker.getX(), worker.getY() + 0.125, worker.getZ());
        if (!here.equals(route.walkingFrom)) {
            route.walkingFrom = here;
            route.lastProgress = now;
        }
        boolean completedLeg = route.walkingTo != null && reachedStep(worker, route.walkingTo);
        if (feet != null && (!ResidentWorksites.standable(level, feet)
                || route.walking && !completedLeg && (!worker.hasSimTask() || now - route.lastProgress >= 80)
                && !atDepot(worker, feet))) {
            route.blocked.add(feet);
            route.feet = null;
            route.walking = false;
            route.walkingTo = null;
            route.approach = null;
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
        } else if (!route.walking || completedLeg || !headingTo(worker, route.walkingTo)) {
            BlockPos target = approach(level, sim, city, worker, route);
            worker.setGroundDestination(target, ResidentActivity.CARRYING);
            route.walking = true;
            route.walkingTo = target;
            route.lastProgress = now;
        }
        return true;
    }

    private static BlockPos approach(ServerLevel level, SimControl sim, City city, AbstractResident worker, Route route) {
        if (worker.distanceToSqr(route.feet.getX() + 0.5, route.feet.getY(), route.feet.getZ() + 0.5) <= 12 * 12) {
            return route.feet;
        }
        var terrain = new HuntTerrain(level, sim, city);
        var at = terrain.footing(worker.getX(), worker.getY(), worker.getZ());
        if (at == null) return route.feet;
        if (route.approach != null) {
            while (!route.approach.isEmpty() && reachedStep(worker, route.approach.peek())) route.approach.removeFirst();
        }
        if (route.approach == null || route.approach.isEmpty()
                || !CivicRemoteRoute.adjacent(level, sim, city, at, route.approach.peek())) {
            route.approach = CivicRemoteRoute.walkPath(level, sim, city, at, route.feet);
        }
        return route.approach.isEmpty() ? route.feet : route.approach.peek();
    }

    private static boolean reachedStep(AbstractResident worker, BlockPos feet) {
        double dx = worker.getX() - feet.getX() - 0.5, dz = worker.getZ() - feet.getZ() - 0.5;
        return worker.onGround() && Math.abs(worker.getY() - feet.getY()) <= 0.75 && dx * dx + dz * dz <= 0.55 * 0.55;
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

    private static HuntCargo rememberPosition(ServerLevel level, SimControl sim, HuntCargo cargo, AbstractResident worker) {
        BlockPos wet = FishingTrip.shallowFeet(level, worker.getX(), worker.getY(), worker.getZ());
        HuntCargo updated = wet == null ? atGround(cargo, worker) : new HuntCargo(cargo.cityId(), cargo.owner(),
                cargo.worker(), cargo.amount(), cargo.recalled(), worker.getX(), wet.getY(), worker.getZ(),
                cargo.returnDeadline(), cargo.reachedDepot(), cargo.delivered());
        if (!updated.equals(cargo)) sim.civic().putHuntCargo(updated);
        return updated;
    }

    static BlockPos dropPoint(ServerLevel level, City city, AbstractResident worker) {
        return dropPoint(level, city, worker, Set.of());
    }

    static BlockPos dropPoint(ServerLevel level, City city, AbstractResident worker, Set<BlockPos> blocked) {
        var hearth = ResidentWorksites.hearth(level, city, worker.getResidentId(), false);
        if (hearth != null && !blocked.contains(hearth.feet()) && canReach(worker, hearth.feet())) return hearth.feet();
        var candidates = new ArrayList<BlockPos>();
        for (int dx = -4; dx <= 4; dx++) {
            for (int dz = -4; dz <= 4; dz++) {
                int x = city.x + dx;
                int z = city.z + dz;
                var chunk = level.getChunkSource().getChunkNow(x >> 4, z >> 4);
                if (chunk == null) continue;
                BlockPos feet = new BlockPos(x, chunk.getHeight(Heightmap.Types.WORLD_SURFACE, x & 15, z & 15) + 1, z);
                if (blocked.contains(feet) || !ResidentWorksites.standable(level, feet)) continue;
                candidates.add(feet);
            }
        }
        candidates.sort(Comparator.comparingDouble(feet -> worker.distanceToSqr(
                feet.getX() + 0.5, feet.getY(), feet.getZ() + 0.5)));
        for (BlockPos candidate : candidates) {
            if (canReach(worker, candidate)) return candidate;
        }
        return null;
    }

    private static boolean canReach(AbstractResident worker, BlockPos feet) {
        if (atDepot(worker, feet)) return true;
        // 长距离先走已核对的路段，到城边后再由原版导航核对最后几格。
        // 超出导航搜索预算时，不能把未搜索到的炉位当作不可达而另找仓位。
        double range = Math.min(24.0, worker.getAttributeValue(net.minecraft.world.entity.ai.attributes.Attributes.FOLLOW_RANGE));
        if (worker.blockPosition().distManhattan(feet) >= range) return true;
        var path = worker.getNavigation().createPath(feet, 0);
        return path != null && path.canReach();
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
