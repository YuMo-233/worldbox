package com.yumo233.worldbox.entity;

import org.jetbrains.annotations.Nullable;

import com.yumo233.worldbox.build.CityBuilder;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.CivicArea;
import com.yumo233.worldbox.sim.Creature;
import com.yumo233.worldbox.sim.CreatureSpecies;
import com.yumo233.worldbox.sim.ResidentActivity;
import com.yumo233.worldbox.sim.ResidentDuty;
import com.yumo233.worldbox.sim.ResidentJob;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimRules;
import com.yumo233.worldbox.sim.internal.ResidentSociety;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;

/** 一次近景工作或玩耍。只在行为层决策点推进，威胁或施工可以随时接管。 */
final class ResidentWork {
    static final double HUNT_SEARCH = 18;
    static final double HUNT_PURSUIT_SPEED = 1.55;
    static final int HUNT_WINDUP = 6;
    static final int HUNT_COOLDOWN = 16;
    static final int HUNT_DAMAGE = 8;
    private static final int SHEEP_HUNT_FOOD = 16;
    private static final int RAT_HUNT_FOOD = 2;
    private static final int WORK_TIMEOUT = 320;
    private static final int ACTION_WINDUP = 12;

    private final AbstractResident worker;
    private final ResidentJob job;
    private final ResidentJob regularJob;
    private final boolean orderedHunt;
    private final int cityId;
    private final int polityId;
    private final long deadline;
    private ResidentWorksites.Site site;
    private SimControl.Point destination;
    private CreatureEntity prey;
    private CivicArea huntingArea;
    private long nextPursuit;
    private long nextStrike;
    private long actionAt;
    private boolean pausedHuntApproach;

    private ResidentWork(AbstractResident worker, City city, long now, boolean orderedHunt) {
        this.worker = worker;
        this.regularJob = worker.getJob();
        this.job = orderedHunt ? ResidentJob.HUNTER : regularJob;
        this.orderedHunt = orderedHunt;
        this.cityId = city.id;
        this.polityId = city.polityId;
        this.deadline = now + WORK_TIMEOUT;
    }

    @Nullable
    static ResidentWork start(ServerLevel level, AbstractResident worker, SimControl sim, City city,
                              SimControl.Point lookout, long now, SimControl.BehaviourRandom random) {
        ResidentWork work = new ResidentWork(worker, city, now, false);
        switch (work.job) {
            case HUNTER -> {
                // 近远景都由本城统一分配猎人，出现真身不额外派猎。
                if (sim.usesPhysicalFood()) return null;
                work.prey = work.findPrey(level, sim, city);
                if (work.prey == null) work.walkTo(lookout);
                return work;
            }
            case CHILD -> {
                work.walkTo(lookout);
                return work;
            }
            case FARMER -> {
                if (sim.usesPhysicalFood() || sim.civic().managed(city.id)) return null;
                var plan = CityBuilder.planOf(level.getServer(), city.id);
                if (plan == null) return null;
                work.site = ResidentWorksites.farm(level, plan, worker, random.nextInt(4096));
            }
            case COOK -> {
                if (!ResidentWorksites.hasCookingGrain(city)) return null;
                work.site = ResidentWorksites.hearth(level, city, worker.getResidentId(), true);
            }
            case MAGE -> work.site = ResidentWorksites.hearth(level, city, worker.getResidentId(), false);
            default -> { return null; }
        }
        if (work.site == null) return null;
        worker.setWorkDestination(work.site.feet());
        return work;
    }

    static ResidentWork prepareHunt(ServerLevel level, AbstractResident worker, SimControl sim, City city) {
        return prepareHunt(level, worker, sim, city, null);
    }

    static ResidentWork prepareHunt(ServerLevel level, AbstractResident worker, SimControl sim, City city, CivicArea area) {
        ResidentWork work = new ResidentWork(worker, city, HuntReturn.returnClock(level, sim), true);
        work.huntingArea = area;
        work.prey = work.findPrey(level, sim, city);
        return work;
    }

    static ResidentWork forPrey(AbstractResident worker, City city, long now, CreatureEntity prey) {
        ResidentWork work = new ResidentWork(worker, city, now, true);
        work.prey = prey;
        return work;
    }

    int huntPreyId() { return prey == null ? 0 : prey.getCreatureId(); }
    long huntDeadline() { return deadline; }

    // 每次派猎的独立收据。不会把别的猎人或麦田的收成归给这次行动。
    static final class HuntReceipt {
        int delivered;
        boolean recalled, arrived, inTown;
        int cityId, owner;
        SimControl.Point home;
        long deadline;
        boolean interrupted;
    }
    final HuntReceipt receipt = new HuntReceipt();
    boolean hasHuntPrey() { return prey != null; }

    boolean isOrderedHunt() { return orderedHunt; }

    boolean startHunt(ServerLevel level, SimControl sim, City city, SimControl.Point lookout) {
        if (prey == null) {
            walkTo(lookout);
            return worker.hasSimTask();
        }
        return hunt(level, sim, city, HuntReturn.returnClock(level, sim));
    }

    static boolean hasWork(ResidentJob job) {
        return job == ResidentJob.HUNTER || job == ResidentJob.FARMER || job == ResidentJob.COOK || job == ResidentJob.MAGE;
    }

    ResidentActivity activity() {
        if (site != null && worker.hasSimTask()) return ResidentActivity.SEEKING_WORK;
        return switch (job) {
            case HUNTER -> ResidentActivity.HUNTING;
            case FARMER -> ResidentActivity.FARMING;
            case COOK -> ResidentActivity.COOKING;
            case MAGE -> ResidentActivity.CASTING;
            case CHILD -> ResidentActivity.PLAYING;
            default -> ResidentActivity.WORKING;
        };
    }

    /** 返回是否仍占用行为目标。完成、寻路失败和过期都由调用方收回导航。 */
    boolean advance(ServerLevel level, @Nullable SimControl sim, long now) {
        if (sim == null || worker.getCityId() != cityId || worker.getJob() != regularJob) return false;
        if (job == ResidentJob.HUNTER && sim.usesPhysicalFood()) now = HuntReturn.returnClock(level, sim);
        if (now >= deadline) return false;
        City city = sim.city(cityId);
        if (city == null || orderedHunt && (worker.getDuty() != ResidentDuty.CITIZEN || city.polityId != polityId)) return false;
        return switch (job) {
            case HUNTER -> hunt(level, sim, city, now);
            case CHILD -> play(level, now);
            default -> workAtSite(level, sim, city, now);
        };
    }

    private boolean workAtSite(ServerLevel level, SimControl sim, City city, long now) {
        BlockPos feet = site.feet();
        if (worker.hasSimTask()) return true;
        if (!worker.onGround() || worker.distanceToSqr(feet.getX() + 0.5, feet.getY(), feet.getZ() + 0.5) > 1
                || !ResidentWorksites.standable(level, feet)) return false;
        BlockPos focus = site.focus();
        if (job == ResidentJob.FARMER && (sim.civic().managed(city.id)
                || !ResidentWorksites.canHarvest(level, focus))) return false;
        if (job == ResidentJob.MAGE && !ResidentWorksites.hearthPresent(level, focus, false)) return false;
        lookAt(focus);
        if (actionAt == 0) {
            if (job == ResidentJob.COOK && !ResidentWorksites.canCook(level, city, site)) return false;
            worker.gesture(false);
            actionAt = now + ResidentSociety.workTicks(worker.residentSource(), job, ACTION_WINDUP);
            return true;
        }
        if (now < actionAt) return true;
        switch (job) {
            case FARMER -> {
                if (!sim.usesPhysicalFood()) ResidentWorksites.harvest(level, focus);
            }
            case COOK -> ResidentWorksites.cook(level, city, site);
            case MAGE -> cast(level, city);
            default -> throw new IllegalStateException("Unexpected resident work: " + job);
        }
        return false;
    }

    private boolean hunt(ServerLevel level, SimControl sim, City city, long now) {
        if (sim.relocating(city.id)) return false;
        if (sim.usesPhysicalFood() && sim.speed() <= 0) {
            actionAt = 0;
            pausedHuntApproach |= worker.hasSimTask();
            worker.clearSimDestination();
            return true;
        }
        if (pausedHuntApproach) {
            if (prey == null && destination != null) walkTo(destination);
            pausedHuntApproach = false;
        }
        boolean trial = sim.usesPhysicalFood();
        if (trial && (sim.civic().fishingOrder(city.id) != null || !HuntReturn.canCarry(sim, city, worker)
                || !orderedHunt && autonomousHuntingPaused(sim, city)
                || !allowedHuntingGround(sim, city, worker.getX(), worker.getZ()))) return false;
        if (prey == null) {
            if (worker.hasSimTask()) return true;
            if (!arrivedAtDestination()) return false;
            prey = findPrey(level, sim, city);
            if (prey == null) return false;
        }
        Creature source = sim.creatureById(prey.getCreatureId());
        double distance = worker.distanceToSqr(prey);
        if (!isHuntable(prey, source, sim.usesPhysicalFood()) || prey.level() != level
                || trial && FarHunt.reserved(sim, source, sim.resident(worker.getResidentId()))
                || distance > HUNT_SEARCH * HUNT_SEARCH || !inHuntingGround(sim, city, prey)) return false;
        boolean clear = worker.hasLineOfSight(prey);
        if (clear) {
            prey.fleeFrom(worker);
            worker.getLookControl().setLookAt(prey);
        }
        var hunterBox = worker.getBoundingBox();
        var preyBox = prey.getBoundingBox();
        double bodyRadius = (worker.getBbWidth() + prey.getBbWidth()) * 0.5;
        double heightGap = Math.max(hunterBox.minY - preyBox.maxY, preyBox.minY - hunterBox.maxY);
        boolean inReach = worker.onGround() && clear && HuntReach.inContact(
                worker.getX() - prey.getX(), worker.getZ() - prey.getZ(), heightGap, bodyRadius)
                && CivicRemoteRoute.clearLine(level, hunterBox.getCenter(), preyBox.getCenter());
        if (inReach && now >= nextStrike) {
            if (actionAt == 0) {
                worker.gesture(false);
                actionAt = now + ResidentSociety.workTicks(worker.residentSource(), job, HUNT_WINDUP);
            } else if (now >= actionAt) {
                actionAt = 0;
                nextStrike = now + HUNT_COOLDOWN;
                if (strike(level, sim, city, source)) return false;
            }
        } else {
            actionAt = 0;
        }
        if (now >= nextPursuit || !worker.hasSimTask() && !inReach) {
            worker.setSimDestination(prey.getX(), prey.getZ(), HUNT_PURSUIT_SPEED, ResidentActivity.HUNTING);
            nextPursuit = now + 4;
        }
        return true;
    }

    @Nullable
    private CreatureEntity findPrey(ServerLevel level, SimControl sim, City city) {
        CreatureEntity nearest = null;
        double best = HUNT_SEARCH * HUNT_SEARCH;
        boolean physicalFood = sim.usesPhysicalFood();
        for (CreatureEntity candidate : level.getEntitiesOfClass(CreatureEntity.class,
                worker.getBoundingBox().inflate(HUNT_SEARCH, 5, HUNT_SEARCH),
                beast -> inHuntingGround(sim, city, beast)
                        && FarHunt.matchesArea(huntingArea, beast.getX(), beast.getZ())
                        && isHuntable(beast, sim.creatureById(beast.getCreatureId()), physicalFood)
                        && (!physicalFood || !FarHunt.reserved(sim, sim.creatureById(beast.getCreatureId()),
                                sim.resident(worker.getResidentId()))))) {
            double distance = worker.distanceToSqr(candidate);
            if (distance < best) {
                nearest = candidate;
                best = distance;
            }
        }
        return nearest;
    }

    private static boolean isHuntable(CreatureEntity beast, @Nullable Creature source, boolean physicalFood) {
        return huntable(source, physicalFood) && beast.isAlive() && beast.represents(source) && beast.getSpecies() == source.species;
    }

    static boolean huntable(@Nullable Creature source, boolean physicalFood) {
        return source != null && !source.isDead()
                && (source.species == CreatureSpecies.SHEEP || physicalFood && source.species == CreatureSpecies.RAT);
    }

    private static boolean autonomousHuntingPaused(SimControl sim, City city) {
        var town = sim.civic().town(city.id);
        return town != null && town.owner == city.polityId && town.stopHunt || FoodOrder.huntingOrder(city);
    }

    private static boolean inHuntingGround(SimControl sim, City city, CreatureEntity beast) {
        return inHuntingGround(sim, city, beast.getX(), beast.getZ());
    }

    static boolean inHuntingGround(SimControl sim, City city, double x, double z) {
        double range = city.territoryRadius() + HUNT_SEARCH;
        return Math.hypot(x - city.x - 0.5, z - city.z - 0.5) <= range
                && (!sim.usesPhysicalFood() || allowedHuntingGround(sim, city, x, z));
    }

    static boolean allowedHuntingGround(SimControl sim, City city, double x, double z) {
        for (City other : sim.cities()) {
            if (other.polityId == city.polityId) continue;
            double dx = x - other.x - 0.5;
            double dz = z - other.z - 0.5;
            double radius = other.territoryRadius();
            if (dx * dx + dz * dz <= radius * radius) return false;
        }
        return true;
    }

    private boolean strike(ServerLevel level, SimControl sim, City city, Creature source) {
        worker.swing(InteractionHand.MAIN_HAND);
        if (!prey.hurt(level.damageSources().mobAttack(worker), HUNT_DAMAGE)) return false;
        level.playSound(null, worker.blockPosition(), SoundEvents.PLAYER_ATTACK_STRONG, SoundSource.NEUTRAL, 0.65F, 1.0F);
        level.sendParticles(ParticleTypes.CRIT, prey.getX(), prey.getY() + 0.6, prey.getZ(),
                6, 0.2, 0.2, 0.2, 0.06);
        // 名册由真身确认死亡时统一摘除，猎人只领取这一击的猎获。
        if (!source.isDead() || prey.isAlive() || sim.creatureById(source.id) != null) return false;
        worker.clearSimDestination();
        if (sim.usesPhysicalFood()) {
            HuntReturn.record(level, sim, city, worker, huntFood(source, true));
        } else if (city.food < (long) city.population * SimRules.FOOD_STORE_MAX_DAYS && city.food < Integer.MAX_VALUE) {
            city.food++;
            receipt.delivered = 1;
        }
        return true;
    }

    static int huntFood(Creature source, boolean physicalFood) {
        return physicalFood ? (source.species == CreatureSpecies.SHEEP ? SHEEP_HUNT_FOOD : RAT_HUNT_FOOD) : 1;
    }

    private void cast(ServerLevel level, City city) {
        var center = worker.position().add(0, 0.8, 0);
        level.sendParticles(ParticleTypes.ENCHANT, center.x, center.y, center.z, 24, 1.1, 0.45, 1.1, 0.3);
        level.playSound(null, worker.blockPosition(), SoundEvents.EVOKER_CAST_SPELL, SoundSource.NEUTRAL, 0.45F, 1.35F);
        AbstractResident lowest = worker;
        for (AbstractResident other : level.getEntitiesOfClass(AbstractResident.class, worker.getBoundingBox().inflate(5, 2, 5),
                resident -> resident.isAlive() && resident.getCityId() == city.id)) {
            if (wounds(other) > wounds(lowest)) lowest = other;
        }
        if (wounds(lowest) > 0) {
            lowest.addEffect(new MobEffectInstance(MobEffects.REGENERATION, 70), worker);
        }
    }

    private static float wounds(AbstractResident resident) {
        return resident.getMaxHealth() - resident.getHealth();
    }

    private boolean play(ServerLevel level, long now) {
        if (worker.hasSimTask()) return true;
        if (actionAt != 0) return now < actionAt;
        if (!arrivedAtDestination() || !worker.onGround()) return false;
        worker.gesture(false);
        worker.getJumpControl().jump();
        level.sendParticles(ParticleTypes.HAPPY_VILLAGER, worker.getX(), worker.getY() + 0.8, worker.getZ(),
                4, 0.2, 0.15, 0.2, 0.01);
        actionAt = now + 20;
        return true;
    }

    private void walkTo(SimControl.Point point) {
        destination = point;
        worker.setSimDestination(point.x(), point.z(), ResidentBehaviourGoal.WALK_SPEED, activity());
    }

    private boolean arrivedAtDestination() {
        return destination != null && worker.distanceToSqr(destination.x(), worker.getY(), destination.z()) <= 2.25;
    }

    private void lookAt(BlockPos focus) {
        worker.getLookControl().setLookAt(focus.getX() + 0.5, focus.getY() + 0.5, focus.getZ() + 0.5);
    }
}
