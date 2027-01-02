package com.yumo233.worldbox.entity;

import java.util.ArrayDeque;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.function.BiPredicate;
import java.util.function.Predicate;

import com.yumo233.worldbox.build.CityBuilder;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.CivicJob;
import com.yumo233.worldbox.sim.Resident;
import com.yumo233.worldbox.sim.ResidentActivity;
import com.yumo233.worldbox.sim.SimControl;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.pathfinder.NodeEvaluator;
import net.minecraft.world.phys.Vec3;

/** 农务真身和远景名册共用地面路径，读档后从保留的脚位重新找路。 */
final class CivicRemoteRoute {
    private static final int SEARCH_LIMIT = 4096;
    private static final int GROUND_LOOKDOWN = 3;
    private static final int FARM_LEG_LENGTH = 6;
    private static final int FARM_LEG_STALL_TICKS = 60;
    private static final int[] STEP_HEIGHTS = {0, 1, -1};
    private static final Map<CivicJob, Route> ROUTES = new WeakHashMap<>();

    private record Node(BlockPos feet, int cost, int estimate) {}
    private static final class Route {
        final BlockPos target;
        final Deque<BlockPos> steps;
        BlockPos waypoint;
        double progressDistanceSq;
        int progressTick;

        Route(BlockPos target, Deque<BlockPos> steps) {
            this.target = target;
            this.steps = steps;
        }
    }
    record DepotRoute(BlockPos target, Deque<BlockPos> steps) {}

    enum Movement { ARRIVED, MOVED, WAITING, BLOCKED }

    private CivicRemoteRoute() {}

    static BlockPos departure(ServerLevel level, SimControl sim, City city, Resident person) {
        double x = sim.nearby().residentX(city, person);
        double z = sim.nearby().residentZ(city, person);
        double y = sim.nearby().residentFeet(person);
        if (Double.isFinite(y)) {
            BlockPos saved = BlockPos.containing(x, y + 0.125, z);
            for (int dy : STEP_HEIGHTS) {
                BlockPos feet = saved.above(dy);
                if (open(level, sim, city, feet)) return feet;
            }
        }
        return groundNear(level, sim, city, (int) Math.floor(x), (int) Math.floor(z), 2);
    }

    static BlockPos depot(ServerLevel level, SimControl sim, City city, Resident person, CivicJob job) {
        var route = depotRoute(level, sim, city, person.id, savedFoot(job));
        if (route == null) return null;
        ROUTES.put(job, new Route(route.target(), route.steps()));
        return route.target();
    }

    static DepotRoute depotRoute(ServerLevel level, SimControl sim, City city, int workerId, BlockPos start) {
        // 城心常被正在修建的台阶、围栏分成几片，允许走到广场任一可达脚位。
        var hearth = ResidentWorksites.hearth(level, city, workerId, false);
        var center = hearth == null ? groundNear(level, sim, city, city.x, city.z, 4) : hearth.feet();
        if (center == null) return null;
        Predicate<BlockPos> atDepot = pos -> Math.abs(pos.getX() - city.x) <= 4
                && Math.abs(pos.getZ() - city.z) <= 4 && Math.abs(pos.getY() - center.getY()) <= 2;
        if (atDepot.test(start) && open(level, sim, city, start)) return new DepotRoute(start, new ArrayDeque<>());
        // 一次搜索内，相邻节点可能反复核对同一个脚位或净空。下次重试重新读地形。
        Map<BlockPos, Boolean> footing = new HashMap<>();
        Map<BlockPos, Boolean> headroom = new HashMap<>();
        var path = findPath(start, center,
                pos -> footing.computeIfAbsent(pos, key -> open(level, sim, city, key)),
                pos -> headroom.computeIfAbsent(pos, key -> headClear(level, key)), atDepot);
        if (path.isEmpty()) return null;
        return new DepotRoute(path.getLast(), path);
    }

    private static BlockPos groundNear(ServerLevel level, SimControl sim, City city, int x, int z, int radius) {
        BlockPos best = null;
        int nearest = Integer.MAX_VALUE;
        var plan = CityBuilder.planOf(level.getServer(), city.id);
        var platform = plan == null ? null : plan.platform();
        var source = level.getChunkSource();
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                int distance = dx * dx + dz * dz;
                if (distance >= nearest) continue;
                int columnX = x + dx;
                int columnZ = z + dz;
                var chunk = source.getChunkNow(columnX >> 4, columnZ >> 4);
                if (chunk == null) continue;
                int natural = source.getGenerator().getBaseHeight(columnX, columnZ, Heightmap.Types.OCEAN_FLOOR_WG,
                        level, source.randomState());
                int built = natural;
                if (platform != null) {
                    int[][] delta = platform.columnDelta();
                    int localX = columnX - city.x + delta.length / 2;
                    int localZ = columnZ - city.z + delta.length / 2;
                    if (localX >= 0 && localX < delta.length && localZ >= 0 && localZ < delta.length) {
                        built += Math.max(0, delta[localZ][localX]);
                    }
                }
                int top = Math.min(built, chunk.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, columnX & 15, columnZ & 15));
                for (int dy = 1; dy >= -GROUND_LOOKDOWN; dy--) {
                    var feet = new BlockPos(columnX, top + dy, columnZ);
                    if (!open(level, sim, city, feet)) continue;
                    best = feet;
                    nearest = distance;
                    break;
                }
            }
        }
        return best;
    }

    static Movement move(ServerLevel level, SimControl sim, City city, Resident person, CivicJob job,
                         BlockPos target, ResidentActivity activity, int ticks) {
        BlockPos feet = savedFoot(job);
        if (!level.hasChunkAt(feet) || !level.hasChunkAt(target)) return Movement.WAITING;
        if (feet.equals(target)) return open(level, sim, city, target) ? Movement.ARRIVED : Movement.BLOCKED;
        int steps = walkSteps(sim.trialTime(), ticks);
        if (steps == 0) return Movement.WAITING;

        Route route = routeFrom(level, sim, city, job, feet, target);
        if (route == null) return Movement.BLOCKED;
        route.waypoint = null;
        boolean moved = false;
        while (steps-- > 0 && !route.steps.isEmpty()) {
            BlockPos next = route.steps.peek();
            if (!adjacent(level, sim, city, feet, next)) {
                ROUTES.remove(job);
                break;
            }
            if (!place(sim, city, person, job, next, activity)) return Movement.WAITING;
            feet = route.steps.remove();
            moved = true;
            // 下一刻改由同一居民真身从这里接管，避免一刻跨过镜头边缘。
            if (CivicPresence.nearPlayer(level, job.lastX, job.lastZ)) return Movement.MOVED;
        }
        return feet.equals(target) ? Movement.ARRIVED : moved ? Movement.MOVED : Movement.BLOCKED;
    }

    static Movement moveFarm(ServerLevel level, SimControl sim, City city, CivicJob job,
                             AbstractResident worker, BlockPos target, boolean moved) {
        if (!worker.onGround()) return Movement.WAITING;
        if (reached(worker, target)) {
            return open(level, sim, city, target) ? Movement.ARRIVED : stopFarmRoute(job, worker);
        }
        BlockPos feet = BlockPos.containing(worker.getX(), worker.getY() + 0.125, worker.getZ());
        Route route = ROUTES.get(job);
        if (route != null && route.target.equals(target) && route.waypoint != null) {
            if (reached(worker, route.waypoint)) {
                discardThrough(route.steps, route.waypoint);
                route.waypoint = null;
            } else {
                double distanceSq = worker.distanceToSqr(Vec3.atBottomCenterOf(route.waypoint));
                if (distanceSq + 0.25 < route.progressDistanceSq) {
                    route.progressDistanceSq = distanceSq;
                    route.progressTick = worker.tickCount;
                }
                if (worker.tickCount - route.progressTick >= FARM_LEG_STALL_TICKS
                        || worker.civicRouteBlocked(route.waypoint) || !open(level, sim, city, route.waypoint)) {
                    return stopFarmRoute(job, worker);
                }
                CivicLabour.move(worker, route.waypoint, false);
                return moved ? Movement.MOVED : Movement.WAITING;
            }
        }
        if (feet.equals(target) && open(level, sim, city, target)) {
            CivicLabour.move(worker, target, false);
            return moved ? Movement.MOVED : Movement.WAITING;
        }
        route = routeFrom(level, sim, city, job, feet, target);
        if (route == null) return stopFarmRoute(job, worker);
        route.waypoint = nextFarmWaypoint(feet, route.steps, (from, to) -> adjacent(level, sim, city, from, to));
        if (route.waypoint == null) return stopFarmRoute(job, worker);
        route.progressDistanceSq = worker.distanceToSqr(Vec3.atBottomCenterOf(route.waypoint));
        route.progressTick = worker.tickCount;
        CivicLabour.move(worker, route.waypoint, false);
        return moved ? Movement.MOVED : Movement.WAITING;
    }

    private static Movement stopFarmRoute(CivicJob job, AbstractResident worker) {
        ROUTES.remove(job);
        CivicLabour.release(worker);
        return Movement.BLOCKED;
    }

    private static boolean reached(AbstractResident worker, BlockPos feet) {
        double dx = worker.getX() - feet.getX() - 0.5;
        double dz = worker.getZ() - feet.getZ() - 0.5;
        return Math.abs(worker.getY() - feet.getY()) <= 0.75 && dx * dx + dz * dz <= 0.49 * 0.49;
    }

    private static Route routeFrom(ServerLevel level, SimControl sim, City city, CivicJob job,
                                   BlockPos feet, BlockPos target) {
        Route route = ROUTES.get(job);
        if (route != null && route.target.equals(target)) {
            // 镜头切换时真身可能已经走到短段中途，继续使用当前脚位之后的路径。
            if (route.waypoint != null) discardThrough(route.steps, feet);
            if (!route.steps.isEmpty() && adjacent(level, sim, city, feet, route.steps.peek())) return route;
        }
        Deque<BlockPos> steps = walkPath(level, sim, city, feet, target);
        if (steps.isEmpty()) return null;
        route = new Route(target, steps);
        ROUTES.put(job, route);
        return route;
    }

    private static void discardThrough(Deque<BlockPos> steps, BlockPos feet) {
        if (!steps.contains(feet)) return;
        BlockPos visited;
        do {
            visited = steps.removeFirst();
        } while (!visited.equals(feet));
    }

    static BlockPos nextFarmWaypoint(BlockPos feet, Deque<BlockPos> steps,
                                     BiPredicate<BlockPos, BlockPos> traversable) {
        var following = steps.iterator();
        if (!following.hasNext()) return null;
        BlockPos first = following.next();
        if (!traversable.test(feet, first)) return null;
        if (first.getY() != feet.getY()) return first;
        // 相邻平地直走最多六格。转弯或换高度时，先到已核对的脚位。
        var direction = first.subtract(feet);
        BlockPos waypoint = first;
        for (int length = 1; length < FARM_LEG_LENGTH && following.hasNext(); length++) {
            BlockPos next = following.next();
            if (!next.subtract(waypoint).equals(direction) || !traversable.test(waypoint, next)) break;
            waypoint = next;
        }
        return waypoint;
    }

    static int walkSteps(int trialTime, int ticks) {
        return ticks <= 0 ? 0 : (ticks + Math.floorMod(trialTime - ticks, 2)) / 2;
    }

    static boolean place(SimControl sim, City city, Resident person, CivicJob job, BlockPos feet, ResidentActivity activity) {
        double x = feet.getX() + 0.5;
        double z = feet.getZ() + 0.5;
        if (!sim.nearby().moveUnobservedResident(city, person, x, feet.getY(), z, activity)) return false;
        job.lastX = x;
        job.lastY = feet.getY();
        job.lastZ = z;
        return true;
    }

    static void release(SimControl sim, CivicJob job) {
        ROUTES.remove(job);
        Resident person = sim.resident(job.worker);
        if (person != null && person.cityId == job.cityId) {
            sim.nearby().finishUnobservedMovement(person);
        }
    }

    static boolean adjacent(ServerLevel level, SimControl sim, City city, BlockPos from, BlockPos to) {
        int horizontal = Math.abs(from.getX() - to.getX()) + Math.abs(from.getZ() - to.getZ());
        return horizontal == 1 && Math.abs(from.getY() - to.getY()) <= 1 && open(level, sim, city, to)
                && (to.getY() <= from.getY() || headClear(level, from.above()))
                && (to.getY() >= from.getY() || headClear(level, to.above()));
    }

    private static BlockPos savedFoot(CivicJob job) {
        return BlockPos.containing(job.lastX, job.lastY + 0.125, job.lastZ);
    }

    static BlockPos selectWorkFoot(ServerLevel level, SimControl sim, City city, CivicJob job,
                                   BlockPos start, BlockPos focus, Set<BlockPos> candidates) {
        // 先找可一次收完更多熟麦的脚位，不能一到田边就停下、只带一格麦回城。
        if (start.equals(focus) && open(level, sim, city, start)) return start;
        var path = walkPath(level, sim, city, start, focus);
        if (path.isEmpty()) {
            if (candidates.contains(start) && open(level, sim, city, start)) return start;
            path = findPath(start, focus, pos -> open(level, sim, city, pos),
                    pos -> headClear(level, pos), candidates::contains);
        }
        if (path.isEmpty()) return null;
        BlockPos target = path.getLast();
        ROUTES.put(job, new Route(target, path));
        return target;
    }

    static Deque<BlockPos> walkPath(ServerLevel level, SimControl sim, City city, BlockPos start, BlockPos target) {
        return findPath(start, target, pos -> open(level, sim, city, pos), pos -> headClear(level, pos));
    }

    static boolean clearLine(ServerLevel level, Vec3 from, Vec3 to) {
        return BlockGetter.traverseBlocks(from, to, level, (world, at) -> {
            var state = HarvestSite.state(world, at);
            return state == null || state.getCollisionShape(world, at).clip(from, to, at) != null ? Boolean.FALSE : null;
        }, world -> Boolean.TRUE);
    }

    private static boolean open(ServerLevel level, SimControl sim, City city, BlockPos feet) {
        if (Math.abs((long) feet.getX() - city.x) > HarvestSite.SEARCH_RADIUS + 1
                || Math.abs((long) feet.getZ() - city.z) > HarvestSite.SEARCH_RADIUS + 1
                || !(ResidentWorksites.standable(level, feet) || HarvestSite.standable(level, feet))
                || sim.foreignProtected(city.polityId, feet.getX(), feet.getZ())) return false;
        var foot = HarvestSite.state(level, feet);
        var ground = HarvestSite.state(level, feet.below());
        return foot != null && ground != null && !NodeEvaluator.isBurningBlock(foot)
                && !NodeEvaluator.isBurningBlock(ground);
    }

    private static boolean headClear(ServerLevel level, BlockPos feet) {
        var state = HarvestSite.state(level, feet.above());
        return state != null && state.isAir();
    }

    static Deque<BlockPos> findPath(BlockPos start, BlockPos target, Predicate<BlockPos> standable,
                                    Predicate<BlockPos> headClear) {
        if (!standable.test(target)) return new ArrayDeque<>();
        return findPath(start, target, standable, headClear, target::equals);
    }

    static Deque<BlockPos> findPath(BlockPos start, BlockPos target, Predicate<BlockPos> standable,
                                    Predicate<BlockPos> headClear, Predicate<BlockPos> reached) {
        Deque<BlockPos> path = new ArrayDeque<>();
        var frontier = new PriorityQueue<Node>(Comparator.comparingInt(Node::estimate)
                .thenComparing(Comparator.comparingInt(Node::cost).reversed()));
        Map<BlockPos, Integer> costs = new HashMap<>();
        Map<BlockPos, BlockPos> previous = new HashMap<>();
        frontier.add(new Node(start, 0, 2 * distance(start, target)));
        costs.put(start, 0);
        for (int examined = 0; examined < SEARCH_LIMIT && !frontier.isEmpty(); examined++) {
            Node node = frontier.remove();
            if (node.cost() != costs.get(node.feet())) continue;
            if (reached.test(node.feet()) && standable.test(node.feet())) {
                for (BlockPos pos = node.feet(); !pos.equals(start); pos = previous.get(pos)) path.addFirst(pos);
                return path;
            }
            for (Direction side : Direction.Plane.HORIZONTAL) {
                BlockPos across = node.feet().relative(side);
                for (int height : STEP_HEIGHTS) {
                    BlockPos next = across.above(height);
                    int cost = node.cost() + 1;
                    if (cost >= costs.getOrDefault(next, Integer.MAX_VALUE) || !standable.test(next)
                            || height > 0 && !headClear.test(node.feet().above())
                            || height < 0 && !headClear.test(next.above())) continue;
                    costs.put(next, cost);
                    previous.put(next, node.feet());
                    frontier.add(new Node(next, cost, cost + 2 * distance(next, target)));
                }
            }
        }
        return path;
    }

    private static int distance(BlockPos a, BlockPos b) {
        return Math.max(Math.abs(a.getY() - b.getY()), Math.abs(a.getX() - b.getX()) + Math.abs(a.getZ() - b.getZ()));
    }
}
