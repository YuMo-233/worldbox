package com.yumo233.worldbox.entity;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.WeakHashMap;

import org.jetbrains.annotations.Nullable;

import com.yumo233.worldbox.Config;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.FishingOrder;
import com.yumo233.worldbox.sim.Resident;
import com.yumo233.worldbox.sim.ResidentActivity;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimHost;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** 同一个居民经过真实陆路和浅水脚位，抓住选定的活鱼后改走猎获回仓流程。 */
final class FishingTrip {
    private static final int FISH_FOOD = 8;
    private static final int FAR_STEP_TICKS = 8;
    private static final int WINDUP_INTERVAL = 4;
    private static final int WINDUP_STEPS = 3;
    private static final int BLOCKED_TICKS = 80;
    private static final int LAND_DETOUR_TICKS = 24;
    private static final int MAX_LAND_LEG = 6;
    private static final double REACH_SQ = 2 * 2;
    private static final double FOOT_RADIUS = 0.55;
    private static final double FOOT_HEIGHT = 0.75;
    private static final double EDGE_RADIUS = 0.28;
    private static final Map<City, Progress> PROGRESS = new WeakHashMap<>();
    private static final Map<City, Exit> EXITS = new WeakHashMap<>();
    private static final Map<AbstractResident, EdgeMotion> EDGES = new WeakHashMap<>();

    private static final class Progress {
        final FishingOrder start;
        final Deque<BlockPos> road = new ArrayDeque<>();
        final CatchWindow catchWindow = new CatchWindow();
        BlockPos lastFoot;
        BlockPos landTarget;
        long lastProgress;
        long nextDetour;
        long nextFarStep;
        boolean enteringWater;

        Progress(FishingOrder start, long now) {
            this.start = start;
            this.lastProgress = now;
        }
    }

    static final class CatchWindow {
        private long nextStep;
        private long missingSince = -1;

        boolean waitExpired(long now) {
            if (missingSince < 0) missingSince = now;
            return now - missingSince >= BLOCKED_TICKS;
        }

        void resetWait() {
            missingSince = -1;
        }

        boolean advance(long now) {
            if (now < nextStep) return false;
            nextStep = now + WINDUP_INTERVAL;
            return true;
        }
    }

    private record Exit(FishingOrder order, BlockPos landTarget) {}

    private record EdgeMotion(BlockPos target, int until, boolean wading) {}

    private FishingTrip() {}

    static void tick(ServerLevel level, SimControl sim, City city, FishingOrder order,
                     @Nullable AbstractResident body, boolean safe) {
        if (!order.equals(sim.civic().fishingOrder(city.id))) return;
        Resident worker = sim.resident(order.worker());
        if (city.polityId != order.owner() || sim.relocating(city.id) || worker == null || worker.cityId != city.id) {
            finish(sim, city, order, "原捕鱼居民已离开本城，未取得渔获。");
            return;
        }
        long now = HuntReturn.returnClock(level, sim);
        if (now >= order.deadline()) {
            finish(sim, city, order, "捕鱼超时，未取得渔获。");
            return;
        }
        if (body != null && !body.represents(worker)) return;
        if (body == null && (sim.nearby().hasResident(worker.id) || nearCamera(level, order.lastX(), order.lastZ()))) return;
        if (!safe || body != null && (body.isSleeping() || body.isPassenger() || body.hurtTime > 0
                || body.getTarget() != null && body.getTarget().isAlive())) {
            if (body != null) EDGES.remove(body);
            remember(sim, order, null, 0);
            return;
        }
        if (!HuntReturn.canCarry(sim, city, worker) || body != null && !HuntReturn.canCarry(sim, city, body)) {
            finish(sim, city, order, "原捕鱼居民无法继续搬运，未取得渔获。");
            return;
        }
        var progress = PROGRESS.get(city);
        if (progress == null || !sameTrip(progress.start, order)) {
            progress = new Progress(order, now);
            PROGRESS.put(city, progress);
        }
        if (body == null) {
            if (now < progress.nextFarStep) return;
            progress.nextFarStep = now + FAR_STEP_TICKS;
        }

        BlockPos bank = bank(order);
        BlockPos water = shallows(order);
        Vec3 position = body == null ? new Vec3(order.lastX(), order.lastY(), order.lastZ()) : body.position();
        BlockPos currentWater = shallowFeet(level, position.x, position.y, position.z);
        if (body != null && currentWater != null && body.isInWater()) {
            order = remember(sim, order, new Vec3(position.x, currentWater.getY(), position.z), order.windup());
        }
        if (!level.hasChunkAt(bank) || !level.hasChunkAt(water)) return;
        var site = new FishingShore.Site(order.fish(), bank, water);
        BlockPos approach = FishingShore.approach(level, sim, city, site);
        if (!allowed(sim, city, bank) || !allowed(sim, city, water) || approach == null) {
            finish(sim, city, order, "原来的水岸已经受阻，未取得渔获。");
            return;
        }
        Entity fish = level.getEntity(order.fish());
        if (fish == null || !RiverFish.edible(fish) || !fish.isAlive() || !allowed(sim, city, fish.blockPosition())
                || !ResidentWork.allowedHuntingGround(sim, city, fish.getX(), fish.getZ())) {
            finish(sim, city, order, "原来那条活鱼已经离开可捕鱼水域，未取得渔获。");
            return;
        }

        if (currentWater != null && (!water.equals(currentWater) || body != null && !body.isInWater())) {
            if (!water.equals(currentWater)) finish(sim, city, order, "居民偏离原先的浅水脚位，未取得渔获。");
            else remember(sim, order, null, 0);
            return;
        }
        if (currentWater != null) {
            Vec3 wet = new Vec3(position.x, water.getY(), position.z);
            noteProgress(progress, water, now);
            if (body != null) {
                wade(body, water);
                if (!atFoot(wet, water)) {
                    remember(sim, order, wet, 0);
                    return;
                }
            }
            aimAndCatch(level, sim, city, order, worker, body, fish, water, wet, now, progress);
            return;
        }

        if (order.windup() > 0) order = remember(sim, order, null, 0);
        BlockPos feet = landFoot(level, position);
        if (body == null || body.onGround()) {
            noteProgress(progress, feet, now);
            if (feet != null) order = remember(sim, order, position, 0);
        }

        if (now - progress.lastProgress >= BLOCKED_TICKS) {
            finish(sim, city, order, "原捕鱼居民走不到浅水，未取得渔获。");
            return;
        }
        // 削坡后鞋底仍可能搭在邻格上。先走进台阶中央，让碰撞与重力完成下落。
        if (feet == null && approach.equals(bank)
                && bank.above().equals(BlockPos.containing(position.x, position.y + 0.125, position.z))) {
            if (body == null) moveFar(sim, city, order, worker, bank);
            else if (body.onGround()) driveEdge(body, bank);
            return;
        }
        if (body != null && progress.enteringWater) {
            if (bank.equals(feet) || feet == null) {
                wade(body, water);
                return;
            }
            progress.enteringWater = false;
        }
        if (feet == null) return;
        if (!approach.equals(bank)) {
            if (!feet.equals(approach)) {
                walkToBank(level, sim, city, order, worker, body, progress, feet, approach, now);
            } else if (body == null && FishingShore.prepareBank(level, sim, city, site, position)) {
                progress.road.clear();
                moveFar(sim, city, order, worker, bank);
            } else if (body != null && body.onGround() && !atFoot(position, approach, EDGE_RADIUS)) {
                driveEdge(body, approach);
            } else if (body != null && FishingShore.prepareBank(level, sim, city, site, body)) {
                progress.road.clear();
                progress.lastProgress = now;
                EDGES.remove(body);
                body.clearSimDestination();
            }
            return;
        }
        if (feet.equals(bank) && (body == null || body.onGround() && atFoot(position, bank))) {
            if (body == null) moveFar(sim, city, order, worker, water);
            else {
                progress.enteringWater = true;
                progress.landTarget = null;
                wade(body, water);
            }
            return;
        }
        walkToBank(level, sim, city, order, worker, body, progress, feet, bank, now);
    }

    private static void walkToBank(ServerLevel level, SimControl sim, City city, FishingOrder order, Resident worker,
                                   @Nullable AbstractResident body, Progress progress, BlockPos feet, BlockPos bank,
                                   long now) {
        if (feet.equals(bank)) {
            walkLand(body, progress, bank);
            return;
        }
        if (feet.equals(progress.road.peekFirst())) progress.road.removeFirst();
        var next = progress.road.peekFirst();
        if (next == null || !CivicRemoteRoute.adjacent(level, sim, city, feet, next)) {
            progress.road.clear();
            progress.road.addAll(CivicRemoteRoute.walkPath(level, sim, city, feet, bank));
            next = progress.road.peekFirst();
        }
        if (next == null) return;
        if (body == null) {
            moveFar(sim, city, order, worker, next);
            return;
        }
        if (now >= progress.nextDetour && now - progress.lastProgress >= LAND_DETOUR_TICKS) {
            progress.nextDetour = now + LAND_DETOUR_TICKS;
            var detour = detour(level, sim, city, body, feet, next, bank);
            if (detour != null) {
                body.clearSimDestination();
                progress.road.clear();
                progress.road.addAll(detour);
            }
        }
        walkLand(body, progress, landLeg(level, sim, city, progress, feet));
    }

    /** 合并同高、同向的干路，拐弯和台阶仍逐段交给地面导航。 */
    private static BlockPos landLeg(ServerLevel level, SimControl sim, City city, Progress progress, BlockPos feet) {
        BlockPos first = progress.road.getFirst();
        if (first.getY() != feet.getY()) return first;
        BlockPos offset = first.subtract(feet);
        BlockPos end = feet;
        for (BlockPos step : progress.road) {
            if (!step.equals(end.offset(offset)) || !CivicRemoteRoute.adjacent(level, sim, city, end, step)) break;
            end = step;
            if (end.equals(progress.landTarget) || end.distManhattan(feet) >= MAX_LAND_LEG) break;
        }
        return end;
    }

    /** 原路持续走不动时，尝试从另一格绕开；单格窄岸仍等待通行。 */
    private static @Nullable Deque<BlockPos> detour(ServerLevel level, SimControl sim, City city, AbstractResident body,
                                                   BlockPos feet, BlockPos blocked, BlockPos bank) {
        Deque<BlockPos> best = null;
        for (Direction side : Direction.Plane.HORIZONTAL) {
            for (int dy = -1; dy <= 1; dy++) {
                BlockPos step = feet.relative(side).above(dy);
                if (step.equals(blocked) || !CivicRemoteRoute.adjacent(level, sim, city, feet, step)
                        || !level.getEntitiesOfClass(AbstractResident.class, new AABB(step),
                                resident -> resident != body && resident.isAlive()).isEmpty()) continue;
                var onward = CivicRemoteRoute.walkPath(level, sim, city, step, bank);
                if (!step.equals(bank) && onward.isEmpty() || onward.contains(feet) || onward.contains(blocked)) continue;
                onward.addFirst(step);
                if (best == null || onward.size() < best.size()) best = onward;
            }
        }
        return best;
    }

    private static void walkLand(@Nullable AbstractResident body, Progress progress, BlockPos target) {
        if (body == null) return;
        progress.landTarget = target;
        if (!headingTo(body, target)) body.setGroundDestination(target, ResidentActivity.FISHING);
    }

    private static void moveFar(SimControl sim, City city, FishingOrder order, Resident worker, BlockPos step) {
        Vec3 p = Vec3.atBottomCenterOf(step);
        if (sim.nearby().moveUnobservedResident(city, worker, p.x, p.y, p.z, ResidentActivity.FISHING)) {
            remember(sim, order, p, 0);
        }
    }

    private static void aimAndCatch(ServerLevel level, SimControl sim, City city, FishingOrder order, Resident worker,
                                    @Nullable AbstractResident body, Entity fish, BlockPos water, Vec3 wet,
                                    long now, Progress progress) {
        Vec3 origin = body == null ? wet : body.position();
        Vec3 eyes = body == null ? wet.add(0, 1.5, 0) : body.getEyePosition();
        if (body == null && (sim.creatures().isObserved(wet.x, wet.z)
                || sim.creatures().isObserved(fish.getX(), fish.getZ()) || nearCamera(level, fish.getX(), fish.getZ()))) {
            remember(sim, order, wet, 0);
            progress.catchWindow.resetWait();
            return;
        }
        if (!fish.isInWater() || origin.distanceToSqr(fish.position()) > REACH_SQ
                || !CivicRemoteRoute.clearLine(level, eyes, fish.getBoundingBox().getCenter())
                || body != null && !body.hasLineOfSight(fish)) {
            order = remember(sim, order, wet, 0);
            if (progress.catchWindow.waitExpired(now)) {
                finish(sim, city, order, "活鱼游离浅水范围或被挡住，未取得渔获。");
            }
            return;
        }
        progress.catchWindow.resetWait();
        if (body != null) body.getLookControl().setLookAt(fish, 30.0F, 30.0F);
        if (!progress.catchWindow.advance(now)) {
            remember(sim, order, wet, order.windup());
            return;
        }
        if (order.windup() < WINDUP_STEPS) {
            if (body != null && order.windup() == 0) body.gesture(false);
            remember(sim, order, wet, order.windup() + 1);
            return;
        }
        if (!HuntReturn.recordFish(level, sim, city, worker, FISH_FOOD, wet.x, water, wet.z, bank(order))) return;
        // 同一服务端刻里先登记在途货物，再移除该实体。走丢、死亡或被捕过的鱼无法再入账。
        fish.discard();
        if (body != null) {
            EDGES.remove(body);
            body.swing(InteractionHand.MAIN_HAND);
        }
        sim.civic().clearFishingOrder(city.id);
        PROGRESS.remove(city);
        FoodOrder.fishingResult(city, "已捕到活鱼，原人正带着渔获回仓。");
    }

    static void recall(SimControl sim, City city, FishingOrder order) {
        finish(sim, city, order, "已召回原捕鱼居民，未取得渔获。");
    }

    static @Nullable FishingOrder exitingOrder(SimControl sim, City city) {
        Exit exit = EXITS.get(city);
        if (exit == null || !exitValid(sim, city, exit)) return null;
        FishingOrder order = exit.order();
        BlockPos position = BlockPos.containing(order.lastX(), order.lastY(), order.lastZ());
        return position.equals(shallows(order)) ? order : null;
    }

    private static void finish(SimControl sim, City city, FishingOrder order, String detail) {
        if (!order.equals(sim.civic().fishingOrder(city.id))) return;
        sim.civic().clearFishingOrder(city.id);
        Progress progress = PROGRESS.remove(city);
        if (order.owner() == city.polityId && !sim.relocating(city.id)) {
            EXITS.put(city, new Exit(order, progress == null ? null : progress.landTarget));
            FoodOrder.fishingResult(city, detail);
        }
    }

    static boolean advanceExit(ServerLevel level, SimControl sim, City city, AbstractResident body, boolean safe) {
        Exit exit = EXITS.get(city);
        if (exit == null || exit.order().worker() != body.getResidentId()) return false;
        if (!exitValid(sim, city, exit) || !body.isAlive() || !body.represents(sim.resident(exit.order().worker()))) {
            EDGES.remove(body);
            EXITS.remove(city);
            return false;
        }
        if (!safe || body.isSleeping() || body.isPassenger() || body.onSiteDuty() || body.onCivicDuty()
                || body.getTarget() != null && body.getTarget().isAlive()) return false;
        BlockPos water = shallowFeet(level, body.getX(), body.getY(), body.getZ());
        if (water == null) {
            if (!body.onGround() && EDGES.containsKey(body)) return true;
            EDGES.remove(body);
            if (headingTo(body, exit.landTarget())) body.clearSimDestination();
            finishExit(sim, city, exit);
            return false;
        }
        var dry = exitBank(level, sim, city, water, bank(exit.order()));
        if (dry == null) return false;
        driveEdge(body, dry);
        return true;
    }

    static void tickExits(ServerLevel level, SimControl sim) {
        for (City city : sim.cities()) {
            Exit exit = EXITS.get(city);
            if (exit == null) continue;
            if (!exitValid(sim, city, exit)) {
                EXITS.remove(city);
                continue;
            }
            FishingOrder order = exit.order();
            if (sim.nearby().hasResident(order.worker()) || nearCamera(level, order.lastX(), order.lastZ())) continue;
            var worker = sim.resident(order.worker());
            BlockPos feet = BlockPos.containing(order.lastX(), order.lastY(), order.lastZ());
            if (!level.hasChunkAt(feet)) continue;
            BlockPos water = shallowFeet(level, order.lastX(), order.lastY(), order.lastZ());
            if (water != null) {
                var dry = exitBank(level, sim, city, water, bank(order));
                if (dry == null || !sim.nearby().moveUnobservedResident(city, worker, dry.getX() + 0.5,
                        dry.getY(), dry.getZ() + 0.5, ResidentActivity.GOING_HOME)) continue;
            }
            finishExit(sim, city, exit);
        }
    }

    private static boolean exitValid(SimControl sim, City city, Exit exit) {
        FishingOrder order = exit.order();
        var worker = sim.resident(order.worker());
        return order.owner() == city.polityId && worker != null && worker.cityId == city.id
                && !sim.relocating(city.id) && sim.civic().fishingOrder(city.id) == null
                && sim.civic().huntCargo(city.id) == null;
    }

    private static void finishExit(SimControl sim, City city, Exit exit) {
        EXITS.remove(city);
        var worker = sim.resident(exit.order().worker());
        if (worker != null && worker.cityId == city.id) sim.nearby().finishUnobservedMovement(worker);
    }

    static BlockPos shallowFeet(ServerLevel level, double x, double y, double z) {
        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) return null;
        BlockPos at = BlockPos.containing(x, y + 0.001, z);
        if (FishingShore.shallow(level, at)) return at;
        return y - at.getY() <= 0.25 && FishingShore.shallow(level, at.below()) ? at.below() : null;
    }

    static BlockPos exitBank(ServerLevel level, SimControl sim, City city, BlockPos water, @Nullable BlockPos preferred) {
        if (preferred != null && allowed(sim, city, preferred) && FishingShore.valid(level, preferred, water)) {
            return preferred;
        }
        for (Direction side : Direction.Plane.HORIZONTAL) {
            BlockPos across = water.relative(side);
            for (int dy = -1; dy <= 1; dy++) {
                BlockPos dry = across.above(dy);
                if (allowed(sim, city, dry) && FishingShore.valid(level, dry, water)) return dry;
            }
        }
        return null;
    }

    static void driveEdge(AbstractResident body, BlockPos target) {
        if (body.hasSimTarget()) body.clearSimDestination();
        EDGES.put(body, new EdgeMotion(target, body.tickCount + 20, false));
        steer(body, target);
    }

    private static void wade(AbstractResident body, BlockPos water) {
        if (body.hasSimTarget()) body.clearSimDestination();
        EDGES.put(body, new EdgeMotion(water, body.tickCount + 20, true));
    }

    /** 地面导航避开水；此处只续走前一决策已经核对的相邻岸水格。 */
    static void continueEdge(AbstractResident body) {
        EdgeMotion edge = EDGES.get(body);
        if (edge == null) return;
        if (!(body.level() instanceof ServerLevel level)) return;
        var sim = SimHost.peek(level.getServer());
        if (body.tickCount >= edge.until() || sim == null || sim.speed() <= 0 || !body.isAlive()
                || body.isSleeping() || body.isPassenger() || body.onSiteDuty() || body.onCivicDuty()
                || body.hurtTime > 0 || body.steppingOffHeat()
                || body.getTarget() != null && body.getTarget().isAlive()
                || !edgeAssigned(level, sim, body, edge)) {
            EDGES.remove(body);
            return;
        }
        if (edge.wading() && body.isInWater() && edge.target().equals(shallowFeet(level, body.getX(), body.getY(), body.getZ()))) {
            holdShallows(body, edge.target());
            return;
        }
        if (body.hasSimTarget() || atFoot(body.position(), edge.target(), EDGE_RADIUS)) {
            EDGES.remove(body);
            return;
        }
        steer(body, edge.target());
    }

    private static boolean edgeAssigned(ServerLevel level, SimControl sim, AbstractResident body, EdgeMotion edge) {
        City city = sim.city(body.getCityId());
        if (city == null || sim.relocating(city.id)) return false;
        int worker = body.getResidentId();
        BlockPos target = edge.target();
        var order = sim.civic().fishingOrder(city.id);
        if (order != null) {
            if (order.owner() != city.polityId || order.worker() != worker || !body.represents(sim.resident(worker))) return false;
            BlockPos bank = bank(order);
            if (!edge.wading()) return target.equals(bank) || target.equals(bank.above());
            return !body.fleeing() && target.equals(shallows(order)) && allowed(sim, city, target) && allowed(sim, city, bank)
                    && (sameColumn(body.blockPosition(), target) || sameColumn(body.blockPosition(), bank))
                    && FishingShore.valid(level, bank, target);
        }
        if (edge.wading()) return false;
        var cargo = sim.civic().huntCargo(city.id);
        if (cargo != null) return cargo.owner() == city.polityId && cargo.worker() == worker;
        Exit exit = EXITS.get(city);
        return exit != null && exit.order().worker() == worker && !target.equals(shallows(exit.order()));
    }

    private static boolean sameColumn(BlockPos first, BlockPos second) {
        return first.getX() == second.getX() && first.getZ() == second.getZ();
    }

    /** 浅水有底，逐刻压住横向漂移，纵向仍由重力和方块碰撞决定。 */
    private static void holdShallows(AbstractResident body, BlockPos target) {
        if (body.hasSimTarget()) body.clearSimDestination();
        body.getMoveControl().setWantedPosition(body.getX(), body.getY(), body.getZ(), 0.0);
        // 消耗原版浮水目标排队的跳跃，随后原版控制器会把跳跃标志清掉。
        body.getJumpControl().tick();
        Vec3 center = Vec3.atBottomCenterOf(target);
        double centering = 0.25;
        body.setDeltaMovement((center.x - body.getX()) * centering, body.getDeltaMovement().y,
                (center.z - body.getZ()) * centering);
    }

    private static void steer(AbstractResident body, BlockPos target) {
        Vec3 step = Vec3.atBottomCenterOf(target);
        body.getMoveControl().setWantedPosition(step.x, step.y, step.z, body.navigationSpeed());
        if (body.isInWater() && step.y > body.getY()) {
            // 原版浮水跳只维持水面高度，登一格高的岸需要朝岸向上划水。
            Vec3 towardBank = step.subtract(body.position()).multiply(1, 0, 1).normalize().scale(0.16);
            double ascent = Math.max(body.getDeltaMovement().y, 0.18);
            body.setDeltaMovement(towardBank.x, ascent, towardBank.z);
        }
        if (step.y > body.getY() + 0.25) body.getJumpControl().jump();
    }

    private static BlockPos landFoot(ServerLevel level, Vec3 position) {
        BlockPos feet = BlockPos.containing(position.x, position.y + 0.125, position.z);
        if (ResidentWorksites.standable(level, feet) || HarvestSite.standable(level, feet)) return feet;
        BlockPos above = feet.above();
        return position.y - feet.getY() >= 0.45 && (ResidentWorksites.standable(level, above)
                || HarvestSite.standable(level, above)) ? above : null;
    }

    private static boolean headingTo(AbstractResident body, @Nullable BlockPos feet) {
        return feet != null && body.hasSimTask() && body.simTargetX() == feet.getX() + 0.5
                && body.simTargetZ() == feet.getZ() + 0.5;
    }

    private static boolean atFoot(Vec3 position, BlockPos feet) {
        return atFoot(position, feet, FOOT_RADIUS);
    }

    private static boolean atFoot(Vec3 position, BlockPos feet, double radius) {
        Vec3 target = Vec3.atBottomCenterOf(feet);
        double dx = position.x - target.x, dz = position.z - target.z;
        return dx * dx + dz * dz <= radius * radius && Math.abs(position.y - target.y) <= FOOT_HEIGHT;
    }

    static boolean nearCamera(ServerLevel level, double x, double z) {
        double radius = Config.RESIDENT_ENTITY_RADIUS.get() + EntityActivation.RECYCLE_MARGIN;
        for (var player : EntityActivation.centers(level)) {
            double dx = player.x() - x, dz = player.z() - z;
            if (dx * dx + dz * dz <= radius * radius) return true;
        }
        return false;
    }

    private static boolean allowed(SimControl sim, City city, BlockPos feet) {
        int x = feet.getX(), z = feet.getZ();
        return x >= 0 && z >= 0 && x < sim.size() && z < sim.size() && !sim.foreignProtected(city.polityId, x, z);
    }

    private static void noteProgress(Progress progress, @Nullable BlockPos feet, long now) {
        if (feet != null && !feet.equals(progress.lastFoot)) {
            progress.lastFoot = feet;
            progress.lastProgress = now;
        }
    }

    private static boolean sameTrip(FishingOrder first, FishingOrder other) {
        return first.owner() == other.owner() && first.worker() == other.worker() && first.deadline() == other.deadline()
                && first.fish().equals(other.fish());
    }

    private static BlockPos bank(FishingOrder order) {
        return new BlockPos(order.bankX(), order.bankY(), order.bankZ());
    }

    private static BlockPos shallows(FishingOrder order) {
        return new BlockPos(order.waterX(), order.waterY(), order.waterZ());
    }

    private static FishingOrder remember(SimControl sim, FishingOrder order, @Nullable Vec3 position, int windup) {
        double x = position == null ? order.lastX() : position.x;
        double y = position == null ? order.lastY() : position.y;
        double z = position == null ? order.lastZ() : position.z;
        if (order.lastX() == x && order.lastY() == y && order.lastZ() == z && order.windup() == windup) return order;
        var updated = new FishingOrder(order.cityId(), order.owner(), order.worker(), order.fish(),
                order.bankX(), order.bankY(), order.bankZ(), order.waterX(), order.waterY(), order.waterZ(),
                order.deadline(), order.ordered(), x, y, z, windup);
        sim.civic().putFishingOrder(updated);
        return updated;
    }
}
