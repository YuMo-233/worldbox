package com.yumo233.worldbox.entity;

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

    @Nullable
    static AbstractResident choose(ServerLevel level, SimControl sim, City city, CivicJob job,
                                   @Nullable BlockPos target, Set<Integer> excluded) {
        return choose(level, sim, city, job, target, excluded, null);
    }

    @Nullable
    static AbstractResident choose(ServerLevel level, SimControl sim, City city, CivicJob job,
                                   @Nullable BlockPos target, Set<Integer> excluded, @Nullable CivicShift shift) {
        if (job.cityId != city.id || job.owner != city.polityId) return null;
        ResidentJob vocation = CivicShift.vocation(job);
        var feet = new BlockPos(job.footX, job.footY, job.footZ);
        double x = city.x + 0.5;
        double z = city.z + 0.5;
        if (target != null) {
            x = target.getX() + 0.5;
            z = target.getZ() + 0.5;
        } else if (job.locked) {
            x = job.x + 0.5;
            z = job.z + 0.5;
        } else if (job.area != null && !"NEAR".equals(job.area.source())) {
            x = ((double) job.area.x0() + job.area.x1()) / 2 + 0.5;
            z = ((double) job.area.z0() + job.area.z1()) / 2 + 0.5;
        }
        AbstractResident best = null;
        double bestCost = Double.POSITIVE_INFINITY;
        for (AbstractResident resident : ResidentEntityService.residentsIn(level)) {
            if (excluded.contains(resident.getResidentId()) || resident.getCityId() != city.id
                    || job.kind == CivicJob.Kind.FARM && !resident.onGround()
                    || resident.resting() || resident.fleeing()
                    || resident.onCivicDuty() || resident.onSiteDuty() || assigned(sim, resident)
                    || ConstructionCrew.employs(level, resident)
                    || MineLabour.reserved(sim, resident.getResidentId())) continue;
            if (CivicPresence.find(level, resident.getResidentId()) != resident
                    || !CivicPresence.nearPlayer(level, resident.getX(), resident.getZ())) continue;
            var person = sim.resident(resident.getResidentId());
            if (!eligible(sim, city, person)) continue;
            var behaviour = resident.behaviourGoal();
            if (behaviour == null || !behaviour.canAcceptCivicWork() || !fit(resident, level, sim)) continue;
            double distance = Math.sqrt(resident.distanceToSqr(x, resident.getY(), z));
            double cost = shift == null ? distance
                    : shift.score(person, resident.getX(), resident.getZ(), feet, true);
            if (!Double.isFinite(cost)) {
                if (job.kind != CivicJob.Kind.FARM) continue;
                cost = distance + 64; // 农务按真正可达的脚位复核班次。
            }
            if (person.job != vocation) cost += 12;
            if (resident.hasSimTarget()) cost += 20;
            if (job.failures > 0 && job.lastWorker == person.id) cost += 64;
            if (cost < bestCost || (cost == bestCost && best != null
                    && resident.getResidentId() < best.getResidentId())) {
                best = resident;
                bestCost = cost;
            }
        }
        return best;
    }

    @Nullable
    static Resident chooseFromRoster(ServerLevel level, SimControl sim, City city, CivicJob job,
                                     @Nullable BlockPos target, Set<Integer> excluded) {
        return chooseFromRoster(level, sim, city, job, target, excluded, null);
    }

    @Nullable
    static Resident chooseFromRoster(ServerLevel level, SimControl sim, City city, CivicJob job,
                                     @Nullable BlockPos target, Set<Integer> excluded, @Nullable CivicShift shift) {
        if (job.cityId != city.id || job.owner != city.polityId) return null;
        ResidentJob vocation = CivicShift.vocation(job);
        var feet = new BlockPos(job.footX, job.footY, job.footZ);
        Resident best = null;
        double bestCost = Double.POSITIVE_INFINITY;
        for (Resident resident : sim.residentsOf(city.id)) {
            if (excluded.contains(resident.id) || !eligible(sim, city, resident) || CivicPresence.assigned(sim, resident.id)
                    || FoodOrder.busyHunter(sim, resident.id) || MineLabour.reserved(sim, resident.id)) continue;
            if (job.kind == CivicJob.Kind.FARM && sim.nearby().hasResident(resident.id)) continue;
            AbstractResident entity = CivicPresence.live(level, sim, resident);
            if (entity != null && (!fit(entity, level, sim) || entity.resting() || entity.fleeing()
                    || entity.onCivicDuty() || ConstructionCrew.employs(level, entity)
                    || !entity.behaviourGoal().canAcceptCivicWork())) continue;
            double x = sim.nearby().residentX(city, resident);
            double z = sim.nearby().residentZ(city, resident);
            if (CivicPresence.nearPlayer(level, x, z)) continue;
            int targetX = target != null ? target.getX() : job.locked ? job.x : city.x;
            int targetZ = target != null ? target.getZ() : job.locked ? job.z : city.z;
            double distance = Math.hypot(x - targetX, z - targetZ);
            double cost = shift == null ? distance : shift.score(resident, x, z, feet, false);
            if (!Double.isFinite(cost)) {
                if (job.kind != CivicJob.Kind.FARM) continue;
                cost = distance + 64; // 农务按真正可达的脚位复核班次。
            }
            if (resident.job != vocation) cost += 12;
            if (job.failures > 0 && resident.id == job.lastWorker) cost += 64;
            if (cost < bestCost || (cost == bestCost && best != null && resident.id < best.id)) {
                best = resident;
                bestCost = cost;
            }
        }
        return best;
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
