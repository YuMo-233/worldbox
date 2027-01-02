package com.yumo233.worldbox.entity;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.jetbrains.annotations.Nullable;

import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.Resident;
import com.yumo233.worldbox.sim.CivicJob;
import com.yumo233.worldbox.sim.ResidentActivity;
import com.yumo233.worldbox.sim.ResidentDuty;
import com.yumo233.worldbox.sim.ResidentJob;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimHost;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

/** 居民选单与近景移动。派工、进度及交付由工单驱动。 */
final class CivicLabour {
    private CivicLabour() {}

    static final int ENTITY_PROBES = 3;
    static final int ROSTER_PROBES = 4;

    /** 同一张工单的重试只排除已试过的人。只保留前几名，避免每次换人都重扫全城。 */
    static final class Candidates<T> {
        private final List<T> workers;
        private final int[] ids;
        private final double[] costs;

        Candidates(int limit) {
            workers = new ArrayList<>(limit);
            ids = new int[limit];
            costs = new double[limit];
        }

        void offer(T worker, int id, double cost) {
            if (!Double.isFinite(cost)) return;
            int index = 0;
            while (index < workers.size() && (costs[index] < cost
                    || costs[index] == cost && ids[index] < id)) index++;
            if (index == ids.length) return;
            if (workers.size() == ids.length) workers.removeLast();
            for (int i = workers.size(); i > index; i--) {
                costs[i] = costs[i - 1];
                ids[i] = ids[i - 1];
            }
            costs[index] = cost;
            ids[index] = id;
            workers.add(index, worker);
        }

        List<T> workers() { return workers; }
    }

    /** 规划阶段没有班次，仅探查是否有人可用，首个合格者即可结束。 */
    static List<AbstractResident> localCandidates(ServerLevel level, SimControl sim, City city, CivicJob job,
                                                  Set<Integer> excluded, @Nullable CivicShift shift) {
        if (job.cityId != city.id || job.owner != city.polityId) return List.of();
        var observers = CivicPresence.observers(level);
        if (observers.centers().isEmpty()) return List.of();
        var best = new Candidates<AbstractResident>(ENTITY_PROBES);
        var feet = new BlockPos(job.footX, job.footY, job.footZ);
        for (var entity : level.getAllEntities()) {
            if (!(entity instanceof AbstractResident resident) || resident.isRemoved()) continue;
            if (excluded.contains(resident.getResidentId()) || resident.getCityId() != city.id
                    || job.kind == CivicJob.Kind.FARM && !resident.onGround()
                    || resident.resting() || resident.fleeing()
                    || resident.onCivicDuty() || resident.onSiteDuty() || assigned(sim, resident)
                    || ConstructionCrew.employs(level, resident)
                    || MineLabour.reserved(sim, resident.getResidentId())) continue;
            if (CivicPresence.find(level, resident.getResidentId()) != resident
                    || !observers.near(resident.getX(), resident.getZ())) continue;
            var person = sim.resident(resident.getResidentId());
            if (!eligible(sim, city, person)) continue;
            var behaviour = resident.behaviourGoal();
            if (behaviour == null || !behaviour.canAcceptCivicWork() || !fit(resident, level, sim)) continue;
            if (shift == null) return List.of(resident);
            double cost = shift.score(person, resident.getX(), resident.getZ(), feet, true);
            if (!Double.isFinite(cost)) {
                if (job.kind != CivicJob.Kind.FARM) continue;
                cost = Math.sqrt(resident.distanceToSqr(job.x + 0.5, resident.getY(), job.z + 0.5)) + 64;
            }
            if (person.job != CivicShift.vocation(job)) cost += 12;
            if (resident.hasSimTarget()) cost += 20;
            if (job.failures > 0 && job.lastWorker == person.id) cost += 64;
            best.offer(resident, person.id, cost);
        }
        return best.workers();
    }

    static List<Resident> rosterCandidates(ServerLevel level, SimControl sim, City city, CivicJob job,
                                           Set<Integer> excluded, @Nullable CivicShift shift) {
        if (job.cityId != city.id || job.owner != city.polityId) return List.of();
        var metrics = ResidentTickMetrics.current();
        long start = metrics == null ? 0 : System.nanoTime();
        int visits = 0;
        var best = new Candidates<Resident>(ROSTER_PROBES);
        var observers = CivicPresence.observers(level);
        var feet = new BlockPos(job.footX, job.footY, job.footZ);
        for (Resident resident : shift == null ? sim.residentsOf(city.id) : shift.roster()) {
            visits++;
            if (excluded.contains(resident.id) || !eligible(sim, city, resident) || CivicPresence.assigned(sim, resident.id)
                    || FoodOrder.busyHunter(sim, resident.id) || MineLabour.reserved(sim, resident.id)) continue;
            if (job.kind == CivicJob.Kind.FARM && sim.nearby().hasResident(resident.id)) continue;
            AbstractResident entity = CivicPresence.live(level, sim, resident);
            if (entity != null && (!fit(entity, level, sim) || entity.resting() || entity.fleeing()
                    || entity.onCivicDuty() || ConstructionCrew.employs(level, entity)
                    || !entity.behaviourGoal().canAcceptCivicWork())) continue;
            double x = sim.nearby().residentX(city, resident);
            double z = sim.nearby().residentZ(city, resident);
            if (observers.near(x, z)) continue;
            if (shift == null) {
                if (!Double.isFinite(x) || !Double.isFinite(z)) continue;
                best.offer(resident, resident.id, 0);
                break;
            }
            double cost = shift.score(resident, x, z, feet, false);
            if (!Double.isFinite(cost)) {
                if (job.kind != CivicJob.Kind.FARM) continue;
                // 农务按真正可达的脚位复核班次。
                cost = Math.hypot(x - job.x, z - job.z) + 64;
            }
            if (resident.job != CivicShift.vocation(job)) cost += 12;
            if (job.failures > 0 && resident.id == job.lastWorker) cost += 64;
            best.offer(resident, resident.id, cost);
        }
        if (metrics != null) metrics.roster(System.nanoTime() - start, visits);
        return best.workers();
    }

    static boolean eligible(SimControl sim, City city, @Nullable Resident resident) {
        return resident != null && resident.cityId == city.id && resident.duty == ResidentDuty.CITIZEN
                && resident.hazardHealth > 0 && !resident.childAt(sim.day()) && resident.job != ResidentJob.CHILD
                && resident.job != ResidentJob.WARRIOR;
    }

    static boolean fit(AbstractResident resident) {
        return resident.level() instanceof ServerLevel level
                && fit(resident, level, SimHost.peek(level.getServer()));
    }

    private static boolean fit(AbstractResident resident, ServerLevel level, @Nullable SimControl sim) {
        if (!resident.isAlive() || resident.isRemoved() || resident.isNoAi() || resident.isSleeping()
                || resident.isPassenger() || resident.hurtTime > 0 || resident.getTarget() != null
                || resident.onSiteDuty() || resident.getDuty() != ResidentDuty.CITIZEN
                || resident.getJob() == ResidentJob.CHILD || resident.getJob() == ResidentJob.WARRIOR
                || FoodOrder.busyHunter(resident)) return false;
        var behaviour = resident.behaviourGoal();
        return behaviour != null && !behaviour.hasOrderedHunt() && behaviour.nearestThreat(level, sim) == null;
    }

    static void move(AbstractResident resident, BlockPos foot, boolean axe) {
        if (!(resident.level() instanceof ServerLevel level)) return;
        SimControl sim = SimHost.peek(level.getServer());
        CivicJob job = sim == null ? null : sim.civic().worker(resident.getResidentId());
        if (job == null) return;
        ResidentActivity activity = switch (job.stage) {
            case OUTBOUND -> ResidentActivity.SEEKING_WORK;
            case WORKING -> switch (job.kind) {
                case WOOD -> ResidentActivity.WOODCUTTING;
                case ORE, STONE -> ResidentActivity.MINING;
                case FARM -> ResidentActivity.FARMING;
            };
            case RETURNING -> job.hasCargo() ? ResidentActivity.CARRYING : ResidentActivity.GOING_HOME;
            default -> ResidentActivity.WORKING;
        };
        boolean usingTool = job.kind != CivicJob.Kind.FARM && job.stage != CivicJob.Stage.RETURNING;
        var load = activity != ResidentActivity.CARRYING ? AbstractResident.Load.NONE : switch (job.kind) {
            case FARM -> AbstractResident.Load.GRAIN;
            case WOOD -> AbstractResident.Load.TIMBER;
            case STONE -> AbstractResident.Load.STONE;
            case ORE -> switch (job.item) {
                case "IRON" -> AbstractResident.Load.IRON;
                case "COAL" -> AbstractResident.Load.COAL;
                case "DIAMOND" -> AbstractResident.Load.DIAMOND;
                case null, default -> AbstractResident.Load.NONE;
            };
        };
        resident.setCivicDestination(foot, activity, axe, usingTool, load);
    }

    static void release(AbstractResident resident) {
        resident.clearCivicDestination();
    }

    static boolean assigned(AbstractResident resident) {
        return resident.level() instanceof ServerLevel level
                && assigned(SimHost.peek(level.getServer()), resident);
    }

    static boolean assigned(@Nullable SimControl sim, AbstractResident resident) {
        return sim != null && sim.civic().worker(resident.getResidentId()) != null;
    }
}
