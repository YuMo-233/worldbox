package com.yumo233.worldbox.entity;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.CivicArea;
import com.yumo233.worldbox.sim.Creature;
import com.yumo233.worldbox.sim.HuntPursuit;
import com.yumo233.worldbox.sim.Resident;
import com.yumo233.worldbox.sim.ResidentActivity;
import com.yumo233.worldbox.sim.ResidentDuty;
import com.yumo233.worldbox.sim.ResidentJob;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.internal.behaviour.SimPathGrid;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.AABB;

/** 无旁观者时继续推进同一名册居民和猎物。猎物被击毙后沿用在途猎获。 */
final class FarHunt {
    private static final int STEP_TICKS = 8;
    private static final int FLEE_STEP_TICKS = 2 * STEP_TICKS;
    private static final double FLEE_RADIUS = 8;
    static final int TIMEOUT = 2 * SimControl.TRIAL_DAY_TICKS;
    private static final double REMOTE_CONTACT_RADIUS = 0.8;
    private static final int DEPOT_REACHABILITY_LIMIT = 4096;
    private static final Map<City, FarHunt> orders = new WeakHashMap<>();

    private final Resident worker;
    private final int owner;
    private final long deadline;
    private final boolean ordered;
    private final boolean fixedPrey;
    private Creature prey;
    private boolean recalled;
    private String result;
    private long nextStep;
    private long aimAt;
    private long nextStrike;
    private long nextFlee;
    private long blockedSince = -1;
    private ResidentWork visibleChase;
    private HuntPursuit saved;

    private FarHunt(Resident worker, Creature prey, HuntPursuit saved) {
        this.worker = worker;
        this.owner = saved.owner();
        this.prey = prey;
        this.deadline = saved.deadline();
        this.ordered = saved.ordered();
        this.fixedPrey = saved.fixedPrey();
        this.recalled = saved.recalled();
        this.saved = saved;
    }

    static int dispatch(ServerLevel level, SimControl sim, City city, CivicArea area, boolean ordered) {
        double radius = city.territoryRadius() + ResidentWork.HUNT_SEARCH;
        var region = new AABB(city.x - radius, level.getMinBuildHeight(), city.z - radius,
                city.x + radius + 1, level.getMaxBuildHeight(), city.z + radius + 1);
        var bodies = level.getEntitiesOfClass(AbstractResident.class, region, body -> body.getCityId() == city.id
                && body.represents(sim.resident(body.getResidentId()))).stream()
                .collect(java.util.stream.Collectors.toMap(AbstractResident::getResidentId, body -> body,
                        (left, right) -> left.getId() < right.getId() ? left : right));
        List<Resident> candidates = sim.residentsOf(city.id).stream()
                .filter(resident -> available(sim, city, resident) && !FoodOrder.busyHunter(sim, resident.id))
                .sorted(Comparator.comparing((Resident resident) -> !trained(resident, bodies.get(resident.id)))
                        .thenComparingInt(resident -> resident.id)).toList();
        var terrain = new HuntTerrain(level, sim, city);
        for (Resident worker : candidates) {
            var body = bodies.get(worker.id);
            if (body != null && (body.behaviourGoal() == null || !body.behaviourGoal().canOrderHunt(level, sim))) continue;
            if (begin(level, sim, city, worker, body, terrain, area, ordered)) return worker.id;
        }
        return 0;
    }

    private static boolean trained(Resident worker, AbstractResident body) {
        return (body == null ? worker.job : body.getJob()) == ResidentJob.HUNTER;
    }

    private static boolean begin(ServerLevel level, SimControl sim, City city, Resident worker, AbstractResident body,
                                 HuntTerrain terrain, CivicArea area, boolean ordered) {
        if (sim.civic().fishingOrder(city.id) != null) return false;
        double x = body == null ? sim.nearby().residentX(city, worker) : body.getX();
        double z = body == null ? sim.nearby().residentZ(city, worker) : body.getZ();
        double y = body == null ? sim.nearby().residentFeet(worker) : body.getY();
        var feet = terrain.footing(x, y, z);
        if (feet == null || !HuntReturn.canCarry(sim, city, worker)) return false;
        Creature prey = findPrey(sim, city, terrain, feet, worker, null, area);
        if (prey == null) return false;
        long now = HuntReturn.returnClock(level, sim);
        var saved = new HuntPursuit(city.id, city.polityId, worker.id, prey.id, now + TIMEOUT,
                ordered, false, area != null, x, Double.isFinite(y) ? y : feet.getY(), z);
        var order = new FarHunt(worker, prey, saved);
        sim.civic().putHuntPursuit(saved);
        orders.put(city, order);
        if (body != null) {
            if (body.hasSimTask()) body.clearSimDestination();
            if (sim.speed() > 0) order.advance(level, sim, city, body, now);
        } else {
            order.restoreFoot(sim, city);
        }
        return true;
    }

    static boolean resume(ServerLevel level, SimControl sim, City city, Resident worker, Creature prey, long deadline) {
        if (sim.civic().fishingOrder(city.id) != null || sync(sim, city) != null) return false;
        if (deadline <= HuntReturn.returnClock(level, sim) || !available(sim, city, worker)
                || !HuntReturn.canCarry(sim, city, worker) || !validPrey(sim, city, prey, worker)) return false;
        var terrain = new HuntTerrain(level, sim, city);
        double x = sim.nearby().residentX(city, worker), z = sim.nearby().residentZ(city, worker);
        var feet = terrain.footing(x, sim.nearby().residentFeet(worker), z);
        if (feet == null) return false;
        var saved = new HuntPursuit(city.id, city.polityId, worker.id, prey.id, deadline,
                true, false, true, x, feet.getY(), z);
        sim.civic().putHuntPursuit(saved);
        var order = new FarHunt(worker, prey, saved);
        orders.put(city, order);
        order.restoreFoot(sim, city);
        return true;
    }

    static boolean available(SimControl sim, City city, Resident resident) {
        return resident != null && sim.resident(resident.id) == resident && resident.cityId == city.id
                && resident.duty == ResidentDuty.CITIZEN && resident.job != ResidentJob.CHILD && resident.job != ResidentJob.WARRIOR
                && resident.hazardHealth > 0 && !resident.childAt(sim.day()) && sim.civic().worker(resident.id) == null
                && !MineLabour.reserved(sim, resident.id)
                && !sim.relocating(city.id);
    }

    private static FarHunt active(City city) {
        FarHunt order = orders.get(city);
        return order != null && order.owner == city.polityId && order.result == null ? order : null;
    }

    static boolean pending(City city) { return active(city) != null; }

    static void restore(SimControl sim) {
        for (City city : sim.cities()) sync(sim, city);
    }

    private static FarHunt sync(SimControl sim, City city) {
        var saved = sim.civic().huntPursuit(city.id);
        FarHunt existing = orders.get(city);
        if (saved == null) {
            if (existing != null && existing.result == null) orders.remove(city);
            return null;
        }
        Resident worker = sim.resident(saved.worker());
        if (saved.owner() != city.polityId || !available(sim, city, worker)
                || sim.civic().huntCargo(city.id) != null || sim.civic().fishingOrder(city.id) != null) {
            sim.civic().clearHuntPursuit(city.id);
            orders.remove(city);
            return null;
        }
        if (existing != null && existing.saved == saved) return existing;
        FarHunt order = new FarHunt(worker, sim.creatureById(saved.prey()), saved);
        orders.put(city, order);
        order.restoreFoot(sim, city);
        return order;
    }

    private void restoreFoot(SimControl sim, City city) {
        sim.nearby().moveUnobservedResident(city, worker, saved.lastX(), saved.lastY(), saved.lastZ(),
                recalled ? ResidentActivity.GOING_HOME : ResidentActivity.HUNTING);
    }

    private void remember(SimControl sim, double x, double y, double z) {
        int preyId = recalled ? 0 : prey == null ? saved.prey() : prey.id;
        if (saved.prey() == preyId && saved.recalled() == recalled
                && saved.lastX() == x && saved.lastY() == y && saved.lastZ() == z) return;
        saved = new HuntPursuit(saved.cityId(), owner, worker.id, preyId, deadline,
                ordered, recalled, fixedPrey, x, y, z);
        sim.civic().putHuntPursuit(saved);
    }

    static FoodOrder.ActiveHunt activeHunt(City city) {
        FarHunt order = active(city);
        return order == null || order.recalled || order.prey == null ? null
                : new FoodOrder.ActiveHunt(order.worker.id, order.prey.id, order.deadline);
    }

    static boolean reserved(SimControl sim, Creature prey, Resident worker) {
        if (prey == null) return false;
        for (City city : sim.cities()) {
            var order = sim.civic().huntPursuit(city.id);
            if (order != null && order.owner() == city.polityId && order.prey() == prey.id
                    && (worker == null || order.worker() != worker.id)) return true;
            var wait = sim.civic().sites.waiting(city.id);
            if (wait != null && !wait.delivered && wait.owner == city.polityId && wait.prey == prey.id
                    && (worker == null || wait.worker != worker.id) && sim.civic().huntCargo(city.id) == null) return true;
        }
        return false;
    }

    static void recall(SimControl sim, City city) {
        FarHunt order = sync(sim, city);
        if (order != null) {
            order.recalled = true;
            order.prey = null;
            order.visibleChase = null;
            order.aimAt = 0;
            order.nextStep = 0;
            order.remember(sim, order.saved.lastX(), order.saved.lastY(), order.saved.lastZ());
        }
    }

    static String report(City city) {
        FarHunt order = orders.get(city);
        if (order == null || order.owner != city.polityId) return null;
        if (order.result != null) return order.result;
        return order.recalled ? "已停猎，猎人正在空手回城。" : "已派出的居民还在打猎，尚未确认猎获。";
    }

    static void clearReport(City city) { orders.remove(city); }

    static void tick(ServerLevel level, SimControl sim) {
        long now = HuntReturn.returnClock(level, sim);
        for (City city : sim.cities()) {
            FarHunt order = sync(sim, city);
            if (order == null || order.result != null) continue;
            if (order.owner != city.polityId || !available(sim, city, order.worker)
                    || sim.civic().huntCargo(city.id) != null || now >= order.deadline) {
                var body = entity(level, sim, order.worker);
                if (body != null) body.clearSimDestination();
                order.finish(sim, "本次出猎已结束，没有猎获入库。");
            } else if (sim.nearby().residentEntityId(order.worker.id) == 0) {
                order.visibleChase = null;
                order.advance(level, sim, city, null, now);
            } else {
                var body = entity(level, sim, order.worker);
                if (body != null) observe(sim, body);
            }
        }
    }

    static void observe(SimControl sim, AbstractResident body) {
        if (!body.isAlive() || !body.onGround() || body.isPassenger()) return;
        City city = sim.city(body.getCityId());
        var order = city == null ? null : sync(sim, city);
        if (order != null && body.represents(order.worker)) {
            order.remember(sim, body.getX(), body.getY(), body.getZ());
        }
    }

    static boolean advanceVisible(ServerLevel level, SimControl sim, City city, AbstractResident body, boolean safe) {
        FarHunt order = sync(sim, city);
        if (order == null || !body.represents(order.worker)) return false;
        long now = HuntReturn.returnClock(level, sim);
        if (now >= order.deadline) {
            body.clearSimDestination();
            order.finish(sim, "本次出猎已结束，没有猎获入库。");
            return false;
        }
        if (!available(sim, city, order.worker) || body.onSiteDuty() || body.onCivicDuty()) {
            order.finish(sim, "原猎人已离开猎场，本次没有猎获入库。");
            return false;
        }
        if (!safe || body.isSleeping() || body.isPassenger() || body.getTarget() != null && body.getTarget().isAlive()) {
            order.aimAt = 0;
            order.visibleChase = null;
            return false;
        }
        observe(sim, body);
        order.advance(level, sim, city, body, now);
        return true;
    }

    private void advance(ServerLevel level, SimControl sim, City city, AbstractResident body, long now) {
        if (!HuntReturn.canCarry(sim, city, worker)) return;
        var preyBody = recalled || body == null || prey == null ? null : visiblePrey(level, body, prey);
        if (body != null && preyBody == null) visibleChase = null;
        if (preyBody != null && validPrey(sim, city, prey, worker)
                && ResidentWork.inHuntingGround(sim, city, preyBody.getX(), preyBody.getZ())) {
            blockedSince = -1;
            aimAt = 0;
            if (visibleChase == null) visibleChase = ResidentWork.forPrey(body, city, now, preyBody);
            if (!visibleChase.advance(level, sim, now)) {
                visibleChase = null;
                if (sim.civic().huntCargo(city.id) != null) finish(sim, "已取得猎获。");
                else body.clearSimDestination();
            }
            return;
        }
        if (now < nextStep) return;
        nextStep = now + STEP_TICKS;
        double x = body == null ? saved.lastX() : body.getX();
        double y = body == null ? saved.lastY() : body.getY();
        double z = body == null ? saved.lastZ() : body.getZ();
        var terrain = new HuntTerrain(level, sim, city);
        var footing = terrain.footing(x, y, z);
        if (footing == null) return;
        if (recalled) {
            if (Math.abs(x - city.x - 0.5) <= 4 && Math.abs(z - city.z - 0.5) <= 4) {
                if (body != null) body.clearSimDestination();
                finish(sim, "已召回，猎人已回到城内，本次没有猎获入库。");
                return;
            }
            var route = CivicRemoteRoute.depotRoute(level, sim, city, worker.id, footing);
            if (route != null) {
                move(sim, city, terrain, body, footing, route.target(), ResidentActivity.GOING_HOME);
            } else {
                var fallback = depotRoute(level, city, worker.id, terrain, x, z);
                if (fallback == null) return;
                if (footing.equals(terrain.feet(footing.getX(), footing.getZ()))) {
                    if (!fallback.steps().isEmpty()) {
                        moveStep(sim, city, body, fallback.steps().getFirst(), ResidentActivity.GOING_HOME);
                    }
                } else {
                    move(sim, city, terrain, body, footing, fallback.target(), ResidentActivity.GOING_HOME);
                }
            }
            return;
        }
        boolean bound = fixedPrey || HuntFollowUp.boundPrey(sim, city, worker.id) != 0;
        if (!validPrey(sim, city, prey, worker)) {
            prey = bound ? null : findPrey(sim, city, terrain, footing, worker, null, null);
            aimAt = 0;
            blockedSince = -1;
            visibleChase = null;
            if (prey == null) {
                if (body != null) body.clearSimDestination();
                finish(sim, bound ? "原猎物已不可追猎，本次没有猎获入库。" : "眼下没有可追猎的动物，本次没有猎获入库。");
                return;
            }
            remember(sim, saved.lastX(), saved.lastY(), saved.lastZ());
        }
        boolean hunterUnobserved = body == null && !sim.creatures().isObserved(x, z);
        boolean preyUnobserved = !sim.nearby().hasCreature(prey) && !sim.creatures().isObserved(prey.x, prey.z);
        var target = terrain.footing(prey.x, sim.nearby().creatureFeet(prey), prey.z);
        boolean bothUnobserved = hunterUnobserved && preyUnobserved;
        if (bothUnobserved && target != null) target = flee(sim, city, terrain, footing, target, x, z, now);
        boolean inReach = target != null && remoteReach(terrain, footing, target, prey.x - x, prey.z - z);
        if (bothUnobserved && inReach && now >= nextStrike) {
            if (aimAt == 0) aimAt = now + ResidentWork.HUNT_WINDUP;
            else if (now >= aimAt) {
                strikeUnobserved(level, sim, city, footing);
                aimAt = 0;
                nextStrike = now + ResidentWork.HUNT_COOLDOWN;
                if (result != null) return;
            }
        } else {
            aimAt = 0;
        }
        // 有玩家观察而真身暂缺时，等到真身接管再出手。
        if ((inReach && footing.equals(target)) || (body == null && !hunterUnobserved)
                || move(sim, city, terrain, body, footing, target, ResidentActivity.HUNTING)) {
            blockedSince = -1;
            return;
        }
        if (bound) return;
        if (blockedSince < 0) blockedSince = now;
        if (now - blockedSince < 80) return;
        prey = findPrey(sim, city, terrain, footing, worker, prey, null);
        blockedSince = -1;
        if (prey == null) {
            if (body != null) body.clearSimDestination();
            finish(sim, "猎场没有可达的猎物，本次没有猎获入库。");
        } else {
            remember(sim, saved.lastX(), saved.lastY(), saved.lastZ());
        }
    }

    private static boolean remoteReach(HuntTerrain terrain, BlockPos hunter, BlockPos animal, double dx, double dz) {
        return Math.abs(hunter.getX() - animal.getX()) <= 1 && Math.abs(hunter.getZ() - animal.getZ()) <= 1
                && HuntReach.inContact(dx, dz, Math.abs(hunter.getY() - animal.getY()) - 1, REMOTE_CONTACT_RADIUS)
                && terrain.lineOpen(hunter, animal)
                && (hunter.equals(animal) || terrain.stepOk(hunter.getX(), hunter.getZ(), animal.getX(), animal.getZ()));
    }

    private BlockPos flee(SimControl sim, City city, HuntTerrain terrain, BlockPos hunter, BlockPos target,
                          double hunterX, double hunterZ, long now) {
        if (now < nextFlee) return target;
        double bestDistance = Math.hypot(prey.x - hunterX, prey.z - hunterZ);
        if (bestDistance > FLEE_RADIUS || !terrain.lineOpen(hunter, target)) return target;
        nextFlee = now + FLEE_STEP_TICKS;
        BlockPos best = target;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (dx == 0 && dz == 0) continue;
                int x = target.getX() + dx, z = target.getZ() + dz;
                double candidateX = x + 0.5, candidateZ = z + 0.5;
                double distance = Math.hypot(candidateX - hunterX, candidateZ - hunterZ);
                if (distance <= bestDistance || !ResidentWork.inHuntingGround(sim, city, candidateX, candidateZ)
                        || sim.creatures().isObserved(candidateX, candidateZ)) continue;
                var feet = terrain.feet(x, z);
                if (feet == null || !terrain.stepOk(target.getX(), target.getZ(), x, z)
                        || !terrain.lineOpen(target, feet)) continue;
                best = feet;
                bestDistance = distance;
            }
        }
        return !best.equals(target) && sim.creatures().moveUnobserved(sim, prey, best.getX() + 0.5, best.getZ() + 0.5)
                ? best : target;
    }

    private void strikeUnobserved(ServerLevel level, SimControl sim, City city, BlockPos footing) {
        if (sim.creatureById(prey.id) != prey || sim.nearby().hasCreature(prey)
                || sim.nearby().residentEntityId(worker.id) != 0 || sim.creatures().isObserved(prey.x, prey.z)
                || sim.creatures().isObserved(saved.lastX(), saved.lastZ()) || !HuntReturn.canCarry(sim, city, worker)) return;
        if (prey.health > ResidentWork.HUNT_DAMAGE) {
            sim.creatures().setHealth(prey, prey.health - ResidentWork.HUNT_DAMAGE);
            return;
        }
        String cause = "worldbox.log.cause.hunted";
        if (!sim.removeCreature(prey.id, cause)) return;
        prey.health = 0;
        sim.emitCreatureKilled(prey, cause, prey.x, prey.z);
        HuntReturn.record(level, sim, city, worker, ResidentWork.huntFood(prey, true), footing);
        finish(sim, "已取得猎获。");
    }

    private boolean move(SimControl sim, City city, HuntTerrain terrain, AbstractResident body,
                         BlockPos from, BlockPos target, ResidentActivity activity) {
        if (target == null) return false;
        var path = terrain.route(from, target);
        return !path.isEmpty() && moveStep(sim, city, body, path.getFirst(), activity);
    }

    private boolean moveStep(SimControl sim, City city, AbstractResident body, BlockPos step, ResidentActivity activity) {
        if (body == null) {
            double nextX = step.getX() + 0.5, nextZ = step.getZ() + 0.5;
            if (!sim.nearby().moveUnobservedResident(city, worker, nextX, step.getY(), nextZ, activity)) return false;
            remember(sim, nextX, step.getY(), nextZ);
            return true;
        }
        if (!body.hasSimTask() || body.simTargetX() != step.getX() + 0.5 || body.simTargetZ() != step.getZ() + 0.5) {
            body.setGroundDestination(step, activity);
        }
        return true;
    }

    private void finish(SimControl sim, String message) {
        if (sim.civic().huntPursuit(saved.cityId()) == saved) sim.civic().clearHuntPursuit(saved.cityId());
        var cargo = sim.civic().huntCargo(saved.cityId());
        if (cargo == null || cargo.worker() != worker.id) sim.nearby().finishUnobservedMovement(worker);
        this.visibleChase = null;
        this.result = message;
    }

    static CivicRemoteRoute.DepotRoute depotRoute(ServerLevel level, City city, int residentId,
                                                 HuntTerrain terrain, double x, double z) {
        int startX = cell(x);
        int startZ = cell(z);
        if (terrain.feet(startX, startZ) == null) return null;
        var hearth = ResidentWorksites.hearth(level, city, residentId, false);
        BlockPos preferred = hearth == null ? null : hearth.feet();
        if (preferred != null && !preferred.equals(terrain.feet(preferred.getX(), preferred.getZ()))) preferred = null;
        if (preferred != null) {
            var route = depotPath(terrain, x, z, preferred);
            if (route != null) return route;
        }
        var points = new ArrayList<BlockPos>();
        for (int dx = -4; dx <= 4; dx++) {
            for (int dz = -4; dz <= 4; dz++) {
                BlockPos feet = terrain.feet(city.x + dx, city.z + dz);
                if (feet != null && !feet.equals(preferred)) points.add(feet);
            }
        }
        points.sort(Comparator.comparingDouble(feet -> Math.hypot(feet.getX() + 0.5 - x, feet.getZ() + 0.5 - z)));
        // 优先目标失败后才探测连通区域。超过上限时，继续按原顺序逐点寻路。
        boolean tried = preferred != null;
        boolean checkedRegion = false;
        Set<BlockPos> reachable = null;
        for (BlockPos point : points) {
            if (tried && !checkedRegion) {
                reachable = reachableDepotColumns(terrain, startX, startZ);
                checkedRegion = true;
            }
            if (reachable != null && !reachable.contains(point.atY(0))) continue;
            var route = depotPath(terrain, x, z, point);
            if (route != null) return route;
            tried = true;
        }
        return null;
    }

    private static CivicRemoteRoute.DepotRoute depotPath(HuntTerrain terrain, double x, double z, BlockPos target) {
        if (cell(x) == target.getX() && cell(z) == target.getZ()) {
            return new CivicRemoteRoute.DepotRoute(target, new ArrayDeque<>());
        }
        var path = terrain.route(x, z, target);
        return path.isEmpty() ? null : new CivicRemoteRoute.DepotRoute(target, new ArrayDeque<>(path));
    }

    static Set<BlockPos> reachableDepotColumns(SimPathGrid.Passable terrain, int startX, int startZ) {
        var start = new BlockPos(startX, 0, startZ);
        var reachable = new HashSet<BlockPos>();
        var pending = new ArrayDeque<BlockPos>();
        reachable.add(start);
        pending.add(start);
        while (!pending.isEmpty()) {
            var from = pending.removeFirst();
            for (int dx = -SimPathGrid.CELL; dx <= SimPathGrid.CELL; dx += SimPathGrid.CELL) {
                for (int dz = -SimPathGrid.CELL; dz <= SimPathGrid.CELL; dz += SimPathGrid.CELL) {
                    var next = from.offset(dx, 0, dz);
                    if (reachable.contains(next) || !terrain.passable(next.getX(), next.getZ())
                            || !terrain.stepOk(from.getX(), from.getZ(), next.getX(), next.getZ())) continue;
                    if (reachable.size() >= DEPOT_REACHABILITY_LIMIT) return null;
                    reachable.add(next);
                    pending.addLast(next);
                }
            }
        }
        return reachable;
    }

    private static Creature findPrey(SimControl sim, City city, HuntTerrain terrain, BlockPos start,
                                     Resident worker, Creature ignored, CivicArea area) {
        double radius = city.territoryRadius() + ResidentWork.HUNT_SEARCH;
        var center = new SimControl.Point(city.x + 0.5, city.z + 0.5);
        var candidates = sim.activeCreatureSpots(List.of(center), radius, sim.creatureRosterCap()).stream()
                .map(SimControl.CreatureSpotView::creature)
                .filter(prey -> ignored != prey && matchesArea(area, prey.x, prey.z) && validPrey(sim, city, prey, worker))
                .sorted(Comparator.comparingDouble((Creature prey) -> Math.hypot(
                                prey.x - start.getX() - 0.5, prey.z - start.getZ() - 0.5))
                        .thenComparingInt(prey -> prey.id)).limit(12).toList();
        for (Creature prey : candidates) {
            BlockPos feet = terrain.footing(prey.x, sim.nearby().creatureFeet(prey), prey.z);
            if (feet != null && (start.equals(feet) || !terrain.route(start, feet).isEmpty())) return prey;
        }
        return null;
    }

    static boolean matchesArea(CivicArea area, double x, double z) {
        if (area == null) return true;
        if (!area.point()) return area.contains(cell(x), cell(z));
        return Math.hypot(x - area.x0() - 0.5, z - area.z0() - 0.5) <= 6;
    }

    private static boolean validPrey(SimControl sim, City city, Creature prey, Resident worker) {
        return ResidentWork.huntable(prey, true) && sim.creatureById(prey.id) == prey
                && ResidentWork.inHuntingGround(sim, city, prey.x, prey.z) && !reserved(sim, prey, worker);
    }

    static AbstractResident entity(ServerLevel level, SimControl sim, Resident worker) {
        int entityId = sim.nearby().residentEntityId(worker.id);
        return entityId != 0 && level.getEntity(entityId) instanceof AbstractResident body && body.represents(worker)
                ? body : null;
    }

    private static CreatureEntity visiblePrey(ServerLevel level, AbstractResident body, Creature prey) {
        return level.getEntitiesOfClass(CreatureEntity.class, body.getBoundingBox().inflate(ResidentWork.HUNT_SEARCH, 5, ResidentWork.HUNT_SEARCH),
                other -> other.isAlive() && other.represents(prey)
                        && body.distanceToSqr(other) <= ResidentWork.HUNT_SEARCH * ResidentWork.HUNT_SEARCH)
                .stream().findFirst().orElse(null);
    }

    private static int cell(double world) { return (int) Math.floor(world); }
}
