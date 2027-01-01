package com.yumo233.worldbox.entity;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.Creature;
import com.yumo233.worldbox.sim.Resident;
import com.yumo233.worldbox.sim.ResidentActivity;
import com.yumo233.worldbox.sim.ResidentDuty;
import com.yumo233.worldbox.sim.ResidentJob;
import com.yumo233.worldbox.sim.SimControl;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

/** 无旁观者时继续推进同一名册居民和猎物。猎物被击毙后沿用在途猎获。 */
final class FarHunt {
    private static final int STEP_TICKS = 8;
    private static final int AIM_TICKS = 12;
    static final int TIMEOUT = 2 * SimControl.TRIAL_DAY_TICKS;
    private static final double SHOT_DISTANCE = 4;
    private static final Map<City, FarHunt> orders = new WeakHashMap<>();

    private final Resident worker;
    private final int owner;
    private final long deadline;
    private Creature prey;
    private boolean recalled;
    private String result;
    private long nextStep;
    private long aimAt;
    private ResidentWork visibleShot;

    private FarHunt(Resident worker, City city, Creature prey, long deadline) {
        this.worker = worker;
        this.owner = city.polityId;
        this.prey = prey;
        this.deadline = deadline;
    }

    static int dispatch(ServerLevel level, SimControl sim, City city) {
        List<Resident> candidates = sim.residentsOf(city.id).stream()
                .filter(resident -> available(sim, city, resident) && !FoodOrder.busyHunter(sim, resident.id))
                .sorted(Comparator.comparing((Resident resident) -> resident.job != ResidentJob.HUNTER)
                        .thenComparingInt(resident -> resident.id)).toList();
        if (candidates.isEmpty()) return 0;
        var terrain = new HuntTerrain(level, sim, city);
        for (Resident worker : candidates) {
            double x = sim.nearby().residentX(city, worker), z = sim.nearby().residentZ(city, worker);
            var entity = entity(level, sim, worker);
            if (entity != null && (entity.behaviourGoal() == null || !entity.behaviourGoal().canOrderHunt(level, sim))) continue;
            if (terrain.feet(cell(x), cell(z)) == null) continue;
            Creature prey = findPrey(sim, city, terrain, x, z, null, null);
            if (prey == null) continue;
            orders.put(city, new FarHunt(worker, city, prey, HuntReturn.returnClock(level, sim) + TIMEOUT));
            return worker.id;
        }
        return 0;
    }

    static boolean resume(ServerLevel level, SimControl sim, City city, Resident worker, Creature prey) {
        return resume(level, sim, city, worker, prey, HuntReturn.returnClock(level, sim) + TIMEOUT);
    }

    static boolean resume(ServerLevel level, SimControl sim, City city, Resident worker, Creature prey, long deadline) {
        if (deadline <= HuntReturn.returnClock(level, sim) || !available(sim, city, worker)
                || !HuntReturn.canCarry(sim, city, worker) || !validPrey(sim, city, prey, worker)) return false;
        orders.put(city, new FarHunt(worker, city, prey, deadline));
        return true;
    }

    private static boolean available(SimControl sim, City city, Resident resident) {
        return resident != null && sim.resident(resident.id) == resident && resident.cityId == city.id
                && resident.duty == ResidentDuty.CITIZEN && resident.job != ResidentJob.CHILD
                && !resident.childAt(sim.day()) && sim.civic().worker(resident.id) == null
                && !MineLabour.reserved(sim, resident.id)
                && !sim.relocating(city.id);
    }

    private static FarHunt active(City city) {
        FarHunt order = orders.get(city);
        return order != null && order.owner == city.polityId && order.result == null ? order : null;
    }

    static boolean pending(City city) { return active(city) != null; }

    static FoodOrder.ActiveHunt activeHunt(City city) {
        FarHunt order = active(city);
        return order == null || order.recalled || order.prey == null ? null
                : new FoodOrder.ActiveHunt(order.worker.id, order.prey.id, order.deadline);
    }

    static boolean workerBusy(City city, int id) {
        FarHunt order = active(city);
        return order != null && order.worker.id == id;
    }

    static boolean reserved(SimControl sim, Creature prey, Resident worker) {
        if (prey == null) return false;
        for (City city : sim.cities()) {
            FarHunt order = active(city);
            if (order != null && order.prey == prey && order.worker != worker) return true;
            var wait = sim.civic().sites.waiting(city.id);
            if (wait != null && !wait.delivered && wait.owner == city.polityId && wait.prey == prey.id
                    && (worker == null || wait.worker != worker.id) && sim.civic().huntCargo(city.id) == null) return true;
        }
        return false;
    }

    static void recall(City city) {
        FarHunt order = active(city);
        if (order != null) {
            order.recalled = true;
            order.prey = null;
            order.visibleShot = null;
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
            FarHunt order = orders.get(city);
            if (order == null || order.result != null) continue;
            if (order.owner != city.polityId || !available(sim, city, order.worker)
                    || sim.civic().huntCargo(city.id) != null || now >= order.deadline) {
                order.finish(sim, "本次出猎已结束，没有猎获入库。");
            } else if (sim.nearby().residentEntityId(order.worker.id) == 0) {
                order.visibleShot = null;
                order.advance(level, sim, city, null, now);
            }
        }
    }

    static boolean advanceVisible(ServerLevel level, SimControl sim, City city, AbstractResident body, boolean safe) {
        FarHunt order = active(city);
        if (order == null || !body.represents(order.worker)) return false;
        if (!available(sim, city, order.worker) || body.onSiteDuty() || body.onCivicDuty()) {
            order.finish(sim, "原猎人已离开猎场，本次没有猎获入库。");
            return false;
        }
        if (!safe || body.isSleeping() || body.isPassenger() || body.getTarget() != null && body.getTarget().isAlive()) {
            order.aimAt = 0;
            order.visibleShot = null;
            return false;
        }
        order.advance(level, sim, city, body, HuntReturn.returnClock(level, sim));
        return true;
    }

    private void advance(ServerLevel level, SimControl sim, City city, AbstractResident body, long now) {
        double x = body == null ? sim.nearby().residentX(city, worker) : body.getX();
        double z = body == null ? sim.nearby().residentZ(city, worker) : body.getZ();
        if (now < nextStep || !HuntReturn.canCarry(sim, city, worker)) return;
        nextStep = now + STEP_TICKS;
        var terrain = new HuntTerrain(level, sim, city);
        if (recalled) {
            if (Math.abs(x - city.x - 0.5) <= 4 && Math.abs(z - city.z - 0.5) <= 4) {
                if (body != null) body.clearSimDestination();
                finish(sim, "已召回，猎人已回到城内，本次没有猎获入库。");
                return;
            }
            move(sim, city, terrain, body, x, z, depot(level, city, worker.id, terrain, x, z), ResidentActivity.GOING_HOME);
            return;
        }
        boolean bound = HuntFollowUp.boundPrey(sim, city, worker.id) != 0;
        if (!validPrey(sim, city, prey, worker)) {
            if (bound) {
                finish(sim, "原猎物已不可追猎，本次没有猎获入库。");
                return;
            }
            prey = findPrey(sim, city, terrain, x, z, worker, null);
            aimAt = 0;
            visibleShot = null;
        }
        if (prey == null) {
            finish(sim, "眼下没有可追猎的动物，本次没有猎获入库。");
            return;
        }
        var preyBody = body == null ? null : visiblePrey(level, body, prey);
        if (preyBody != null && body.distanceToSqr(preyBody) <= SHOT_DISTANCE * SHOT_DISTANCE && body.hasLineOfSight(preyBody)) {
            aimAt = 0;
            if (visibleShot == null) visibleShot = ResidentWork.forPrey(body, city, now, preyBody);
            if (!visibleShot.advance(level, sim, now)) visibleShot = null;
            if (sim.civic().huntCargo(city.id) != null) finish(sim, "已取得猎获。");
            return;
        }
        visibleShot = null;
        var target = terrain.feet(cell(prey.x), cell(prey.z));
        var footing = terrain.feet(cell(x), cell(z));
        boolean inRange = footing != null && target != null && Math.hypot(prey.x - x, prey.z - z) <= SHOT_DISTANCE
                && terrain.lineOpen(footing, target);
        if (inRange && !sim.nearby().hasCreature(prey)
                && (body == null || body.onGround() && HuntReturn.canCarry(sim, city, body))) {
            if (body != null && body.hasSimTask()) body.clearSimDestination();
            if (aimAt == 0) aimAt = now + AIM_TICKS;
            else if (now >= aimAt) {
                shoot(level, sim, city, body, footing);
                aimAt = 0;
            }
            return;
        }
        aimAt = 0;
        if (target == null || !move(sim, city, terrain, body, x, z, target, ResidentActivity.HUNTING) && !inRange) {
            if (bound) return;
            prey = findPrey(sim, city, terrain, x, z, worker, prey);
            if (prey == null) finish(sim, "猎场没有可达的猎物，本次没有猎获入库。");
        }
    }

    private void shoot(ServerLevel level, SimControl sim, City city, AbstractResident body, BlockPos footing) {
        if (sim.creatureById(prey.id) != prey || sim.nearby().hasCreature(prey)) return;
        if (prey.health > ResidentWork.HUNT_DAMAGE) {
            sim.creatures().setHealth(prey, prey.health - ResidentWork.HUNT_DAMAGE);
            return;
        }
        String cause = "worldbox.log.cause.hunted";
        if (!sim.removeCreature(prey.id, cause)) return;
        prey.health = 0;
        sim.emitCreatureKilled(prey, cause, prey.x, prey.z);
        int food = ResidentWork.huntFood(prey, true);
        if (body == null) HuntReturn.record(level, sim, city, worker, food, footing);
        else HuntReturn.record(level, sim, city, body, food);
        finish(sim, "已取得猎获。");
    }

    private boolean move(SimControl sim, City city, HuntTerrain terrain, AbstractResident body,
                         double x, double z, BlockPos target, ResidentActivity activity) {
        if (target == null) return false;
        var path = terrain.route(x, z, target);
        if (path.isEmpty()) return false;
        BlockPos step = path.getFirst();
        if (body == null) {
            return sim.nearby().moveUnobservedResident(city, worker, step.getX() + 0.5, step.getY(), step.getZ() + 0.5, activity);
        }
        if (!body.hasSimTask() || body.simTargetX() != step.getX() + 0.5 || body.simTargetZ() != step.getZ() + 0.5) {
            body.setSimDestination(step.getX() + 0.5, step.getZ() + 0.5, 1.0, activity);
        }
        return true;
    }

    private void finish(SimControl sim, String message) {
        var cargo = sim.civic().huntCargo(worker.cityId);
        if (cargo == null || cargo.worker() != worker.id) sim.nearby().finishUnobservedMovement(worker);
        this.visibleShot = null;
        this.result = message;
    }

    static BlockPos depot(ServerLevel level, City city, int residentId, HuntTerrain terrain, double x, double z) {
        var hearth = ResidentWorksites.hearth(level, city, residentId, false);
        if (hearth != null && reachable(terrain, x, z, hearth.feet())) return hearth.feet();
        var points = new ArrayList<BlockPos>();
        for (int dx = -4; dx <= 4; dx++) {
            for (int dz = -4; dz <= 4; dz++) {
                BlockPos feet = terrain.feet(city.x + dx, city.z + dz);
                if (feet != null) points.add(feet);
            }
        }
        points.sort(Comparator.comparingDouble(feet -> Math.hypot(feet.getX() + 0.5 - x, feet.getZ() + 0.5 - z)));
        for (BlockPos point : points) if (reachable(terrain, x, z, point)) return point;
        return null;
    }

    private static boolean reachable(HuntTerrain terrain, double x, double z, BlockPos target) {
        return target.equals(terrain.feet(target.getX(), target.getZ()))
                && (cell(x) == target.getX() && cell(z) == target.getZ() || !terrain.route(x, z, target).isEmpty());
    }

    private static Creature findPrey(SimControl sim, City city, HuntTerrain terrain, double x, double z,
                                     Resident worker, Creature ignored) {
        double radius = city.territoryRadius() + ResidentWork.HUNT_SEARCH;
        var center = new SimControl.Point(city.x + 0.5, city.z + 0.5);
        var candidates = sim.activeCreatureSpots(List.of(center), radius, sim.creatureRosterCap()).stream()
                .map(SimControl.CreatureSpotView::creature)
                .filter(prey -> ignored != prey && validPrey(sim, city, prey, worker))
                .sorted(Comparator.comparingDouble((Creature prey) -> Math.hypot(prey.x - x, prey.z - z))
                        .thenComparingInt(prey -> prey.id)).limit(12).toList();
        for (Creature prey : candidates) {
            BlockPos feet = terrain.feet(cell(prey.x), cell(prey.z));
            if (feet != null && reachable(terrain, x, z, feet)) return prey;
        }
        return null;
    }

    private static boolean validPrey(SimControl sim, City city, Creature prey, Resident worker) {
        return ResidentWork.huntable(prey, true) && sim.creatureById(prey.id) == prey
                && ResidentWork.inHuntingGround(sim, city, prey.x, prey.z) && !reserved(sim, prey, worker);
    }

    private static AbstractResident entity(ServerLevel level, SimControl sim, Resident worker) {
        int entityId = sim.nearby().residentEntityId(worker.id);
        return entityId != 0 && level.getEntity(entityId) instanceof AbstractResident body && body.represents(worker)
                ? body : null;
    }

    private static CreatureEntity visiblePrey(ServerLevel level, AbstractResident body, Creature prey) {
        return level.getEntitiesOfClass(CreatureEntity.class, body.getBoundingBox().inflate(ResidentWork.HUNT_SEARCH, 5, ResidentWork.HUNT_SEARCH),
                other -> other.isAlive() && other.represents(prey)).stream().findFirst().orElse(null);
    }

    private static int cell(double world) { return (int) Math.floor(world); }
}
