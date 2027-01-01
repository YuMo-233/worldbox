package com.yumo233.worldbox.entity;

import org.jetbrains.annotations.Nullable;

import com.yumo233.worldbox.Config;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.ResidentActivity;
import com.yumo233.worldbox.sim.ResidentJob;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimHost;
import com.yumo233.worldbox.sim.Stance;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.StairBlock;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;

/**
 * 居民行为层的实体侧执行器（ADR 0023 决定第 1–5 节）。
 *
 * <p>把纯 Java 的行为决策（{@link SimControl.ResidentBrain} 封装的决策 / 冷却 / IDLE）接到实体上：
 * 每 {@value #DECISION_INTERVAL_TICKS} 次目标更新推进当前工作或抽一条行为；两次决策之间只推进
 * IDLE 的位移 / 转身，不做状态轮询（ADR 0018 决定第 7 条）。</p>
 *
 * <p>一次决策只出一条行为；优先级层先于权重；随机源用 {@link SimControl.BehaviourRandom}（世界种子 + 居民 id +
 * 决策序号），不用 {@code Math.random()} / {@code new Random()}。</p>
 *
 * <p><b>近似判定</b>（A3 拿不到精确信号，报告里写明）：</p>
 * <ul>
 *   <li>战斗中 = {@code getTarget() != null}（有攻击目标）。</li>
 *   <li>有不可取消任务 = 模拟层目标还没走完（{@link SimAgentTarget#hasSimTask()}），<b>不读原版导航</b>。</li>
 *   <li>睡觉 = {@code isSleeping()}。</li>
 *   <li>震惊 = {@code hurtTime > 0}（原版受击闪红窗口）。</li>
 *   <li>饥饿 = 本类自带的 {@code hungerTicks} 计时（PathfinderMob 没有原版饥饿值）。</li>
 *   <li>威胁来自敌对野兽、原版怪物和处于交战状态的居民。</li>
 * </ul>
 *
 * <p>行为层下发坐标，原版地面导航负责绕路、避障和实际步进。</p>
 */
public class ResidentBehaviourGoal extends Goal {

    /** 决策间隔（tick）：每 4 tick 一次（ADR 0018 决定第 7 条）。 */
    static final int DECISION_INTERVAL_TICKS = 4;
    /** 饥饿计时达到这个值算「饿」（约 60 秒）。 */
    static final int HUNGER_THRESHOLD_TICKS = 1200;
    /** 进食后饥饿计时清零。 */
    static final int HUNGER_RESET_TICKS = 0;
    /** 威胁检测半径（格）。 */
    static final double THREAT_RADIUS = 12.0;
    /** 离家多远才算「离家够远」（格），回家才值得触发。 */
    static final double HOME_FAR_DISTANCE = 10.0;
    /** 走到锚点 / 逃命目标的寻路速度。 */
    static final double WALK_SPEED = 1.0;
    /** 逃命跑开的速度（比走路快）。 */
    static final double FLEE_SPEED = 1.4;
    /** 逃命跑开的距离（格）。 */
    static final double FLEE_DISTANCE = 12.0;

    private final AbstractResident resident;

    /** 行为门面：冷却 / IDLE 状态都在模拟层门面内部。 */
    private final SimControl.ResidentBrain brain;
    private int decisionSeq;
    private int tickCounter;
    private int hungerTicks;

    /** 当前正在执行的行为（诊断 / 测试用）。 */
    @Nullable
    private SimControl.Behaviour current;
    private boolean travelling;
    private SimControl.Point destination;
    private ResidentWork work;

    public ResidentBehaviourGoal(AbstractResident resident) {
        this.resident = resident;
        this.setFlags(java.util.EnumSet.of(Goal.Flag.MOVE, Goal.Flag.LOOK));
        this.brain = new SimControl.ResidentBrain(
                Config.IDLE_MOVE_INTERVAL_MIN.get(), Config.IDLE_MOVE_INTERVAL_MAX.get(),
                Config.IDLE_MOVE_MAX_DISTANCE.get(),
                Config.IDLE_TURN_INTERVAL_MIN.get(), Config.IDLE_TURN_INTERVAL_MAX.get(),
                com.yumo233.worldbox.sandbox.SandboxParams.get().size());
    }

    @Override
    public boolean canUse() {
        // 居民永远「想」跑行为层：没有别的 goal 抢占时它接管。
        return this.resident.isAlive();
    }

    @Override
    public boolean canContinueToUse() {
        return this.resident.isAlive();
    }

    @Override
    public void start() {
        resident.dailyRoutine(true);
        resident.rest(Math.floorMod(resident.getResidentId() * 37, 100));
        this.tickCounter = 0;
        this.current = null;
    }

    @Override
    public void stop() {
        resident.dailyRoutine(false);
        this.resident.clearSimDestination();
        this.current = null;
        this.work = null;
        this.destination = null;
        this.travelling = false;
    }

    @Override
    public void tick() {
        Level level = this.resident.level();
        if (!(level instanceof ServerLevel serverLevel)) {
            return;
        }
        long nowTick = level.getGameTime();

        // 饥饿计时：每 tick +1，进食后归零。
        if (this.hungerTicks < Integer.MAX_VALUE) {
            this.hungerTicks++;
        }

        // 每 4 tick 做一次决策。
        if (this.tickCounter++ % DECISION_INTERVAL_TICKS == 0) {
            this.brain.configureIdle(nowTick, Config.IDLE_MOVE_INTERVAL_MIN.getAsInt(),
                    Config.IDLE_MOVE_INTERVAL_MAX.getAsInt(), Config.IDLE_MOVE_MAX_DISTANCE.getAsInt(),
                    Config.IDLE_TURN_INTERVAL_MIN.getAsInt(), Config.IDLE_TURN_INTERVAL_MAX.getAsInt());
            decide(serverLevel, nowTick);
        }

        // 两次决策之间：IDLE 防站桩（低频位移 + 随机转身）。
        idleTick(nowTick);
    }

    /** 一次决策：收集状态 → 抽一条 → 执行。 */
    private void decide(ServerLevel level, long nowTick) {
        decide(level, SimHost.peek(level.getServer()), nowTick);
    }

    void decide(ServerLevel level, @Nullable SimControl sim, long nowTick) {
        LivingEntity threat = nearestThreat(level, sim);
        if (sim != null && sim.usesPhysicalFood()
                && FoodOrder.advanceCargo(level, sim, resident, threat == null && resident.hurtTime == 0)) {
            return;
        }
        City base = returningHunt == null || sim == null ? null : sim.city(resident.getCityId());
        if (returningHunt != null && (base == null || base.id != returningHunt.cityId
                || base.polityId != returningHunt.owner || resident.onSiteDuty() || nowTick > returningHunt.deadline)) {
            returningHunt.interrupted = true;
            returningHunt = null;
        }
        if (threat == null && resident.hurtTime == 0 && returningHunt != null) {
            if (checkHome(base)) return;
            if (!resident.hasSimTask() && !resident.onSiteDuty()) {
                goTo(returningHunt.home.x(), returningHunt.home.z(), WALK_SPEED, ResidentActivity.GOING_HOME);
            }
            return;
        }
        if (threat != null || resident.hurtTime > 0) {
            if (work != null) resident.clearSimDestination();
            work = null;
            resident.interruptConstruction();
            resident.clearCivicDestination();
            destination = null;
            travelling = false;
        } else if (resident.onSiteDuty() || resident.onCivicDuty() || CivicLabour.assigned(sim, resident)) {
            work = null;
            destination = null;
            travelling = false;
            return;
        } else if (ConstructionCrew.stepAside(level, resident)) {
            if (!hasOrderedHunt()) work = null;
            destination = null;
            travelling = true;
            return;
        } else if (work != null) {
            boolean canContinue = !resident.isSleeping() && !resident.isPassenger()
                    && (resident.getTarget() == null || !resident.getTarget().isAlive());
            if (canContinue && work.advance(level, sim, nowTick)) return;
            work = null;
            resident.rest(55 + resident.getRandom().nextInt(46));
            return;
        } else if (resident.resting()) {
            return;
        } else if (destination != null && !resident.hasSimTask()) {
            if (resident.distanceToSqr(destination.x(), resident.getY(), destination.z()) < 2.25) {
                resident.gesture(true);
                hungerTicks = HUNGER_RESET_TICKS;
                resident.rest(90);
                travelling = false;
                destination = null;
                return;
            }
            destination = null;
        }
        if (threat == null && resident.hurtTime == 0 && travelling && !resident.hasSimTask()) {
            travelling = false;
            resident.rest(55 + resident.getRandom().nextInt(126));
            return;
        }
        SimControl.BehaviourState state = snapshot(sim, threat != null);
        SimControl.BehaviourRandom random = new SimControl.BehaviourRandom(
                sim == null ? 0L : sim.seed(),
                this.resident.getResidentId(), this.decisionSeq++);
        SimControl.Behaviour picked = this.brain.select(state, nowTick, random);
        this.current = picked;
        if (picked == null) {
            return;
        }
        this.brain.markUsed(picked, nowTick);
        execute(level, picked, threat, sim, nowTick, random);
    }

    /** 从实体 + 模拟层收集状态快照。 */
    private SimControl.BehaviourState snapshot(@Nullable SimControl sim, boolean threatNear) {
        City city = sim == null ? null : sim.city(this.resident.getCityId());
        boolean hasHome = city != null;
        boolean homeFar = false;
        if (city != null) {
            SimControl.Point home = home(sim, city);
            homeFar = this.resident.distanceToSqr(home.x(), this.resident.getY(), home.z())
                    > HOME_FAR_DISTANCE * HOME_FAR_DISTANCE;
        }
        // SEEK_WORK 也负责前往日常工位，儿童只在住处附近玩耍。
        boolean hasJob = this.resident.getDuty() != com.yumo233.worldbox.sim.ResidentDuty.CITIZEN;
        boolean jobAvailable = city != null && resident.getJob() != ResidentJob.CHILD;
        boolean hungry = this.hungerTicks >= HUNGER_THRESHOLD_TICKS;
        boolean inCombat = this.resident.getTarget() != null && this.resident.getTarget().isAlive();
        boolean hasUncancellableTask = this.resident.hasSimTask();
        boolean sleeping = this.resident.isSleeping();
        boolean shocked = this.resident.hurtTime > 0;
        return new SimControl.BehaviourState(hasHome, homeFar, hasJob, jobAvailable, hungry, threatNear,
                inCombat, hasUncancellableTask, sleeping, shocked);
    }

    /** 选择行为与逃跑方向共用同一位威胁来源。 */
    private boolean threatens(LivingEntity other, @Nullable SimControl sim, @Nullable City home) {
        if (other == resident || !other.isAlive()) return false;
        if (other instanceof AbstractResident visitor) {
            if (sim == null || home == null || visitor.getCityId() == home.id) return false;
            City from = sim.city(visitor.getCityId());
            return from != null && sim.stance(home.polityId, from.polityId) == Stance.WAR;
        }
        if (other instanceof CreatureEntity beast) {
            var species = beast.getSpecies();
            return species != null && species.hostile();
        }
        return VanillaThreats.isThreat(other);
    }
    private void execute(ServerLevel level, SimControl.Behaviour behaviour, @Nullable LivingEntity threat,
                         @Nullable SimControl sim, long nowTick, SimControl.BehaviourRandom random) {
        City city = sim == null ? null : sim.city(this.resident.getCityId());
        switch (behaviour) {
            case WANDER -> {
                // 随机移动：在城内随机挑一个点走过去（用 IDLE 的位移目标即可）。
                this.brain.consumeMove();
                if (city != null && resident.getJob() == ResidentJob.CHILD) {
                    var door = home(sim, city);
                    var yard = station(door);
                    work = ResidentWork.start(level, resident, sim, city, yard, nowTick, random);
                } else stepRandomly(random);
            }
            case GO_HOME -> {
                if (city != null) {
                    SimControl.Point home = home(sim, city);
                    goTo(home.x(), home.z(), WALK_SPEED, ResidentActivity.GOING_HOME);
                }
            }
            case SEEK_WORK -> {
                if (city != null) {
                    ResidentJob job = resident.getJob();
                    if (ResidentWork.hasWork(job)) {
                        var lookout = job == ResidentJob.HUNTER ? station(huntingGround(city)) : null;
                        work = ResidentWork.start(level, resident, sim, city, lookout, nowTick, random);
                    } else {
                        var station = station(sim.workAnchor(city));
                        goTo(station.x(), station.z(), WALK_SPEED, ResidentActivity.SEEKING_WORK);
                    }
                }
            }
            case EAT -> {
                if (city != null) {
                    destination = station(sim.foodAnchor(city));
                    goTo(destination.x(), destination.z(), WALK_SPEED, ResidentActivity.SEEKING_FOOD);
                }
            }
            case FLEE -> flee(threat, random);
        }
    }

    private SimControl.Point huntingGround(City city) {
        double angle = resident.getResidentId() * 2.39996;
        double radius = Math.min(20, city.territoryRadius());
        return new SimControl.Point(city.x + Math.cos(angle) * radius, city.z + Math.sin(angle) * radius);
    }

    private SimControl.Point home(SimControl sim, City city) {
        var plan = com.yumo233.worldbox.build.CityBuilder.planOf(resident.level().getServer(), city.id);
        int id = resident.getResidentId();
        if (resident.getJob() == ResidentJob.CHILD) {
            var child = sim.resident(id);
            if (child != null) {
                var parent = sim.resident(child.parentA);
                if (parent == null || parent.cityId != city.id) parent = sim.resident(child.parentB);
                if (parent != null && parent.cityId == city.id) id = parent.id;
            }
        }
        var house = ConstructionCrew.homeOf(plan, id);
        if (house == null) return sim.residentHomeAnchor(city, id);
        return new SimControl.Point(house.doorX() + 0.5 + house.doorFacing().getStepX() * 2,
                house.doorZ() + 0.5 + house.doorFacing().getStepZ() * 2);
    }

    private ResidentWork.HuntReceipt returningHunt;

    boolean recallHunt(SimControl sim, City city, ResidentWork order) {
        if (!tracking(order) || !hasOrderedHunt() || resident.getCityId() != city.id) return false;
        resident.clearSimDestination();
        work = null;
        destination = null;
        travelling = false;
        returningHunt = order.receipt;
        returningHunt.recalled = true;
        returningHunt.cityId = city.id;
        returningHunt.owner = city.polityId;
        returningHunt.home = home(sim, city);
        returningHunt.deadline = resident.level().getGameTime() + 1200;
        if (!checkHome(city)) {
            current = SimControl.Behaviour.GO_HOME;
            goTo(returningHunt.home.x(), returningHunt.home.z(), WALK_SPEED, ResidentActivity.GOING_HOME);
        }
        return true;
    }

    private boolean checkHome(City city) {
        if (returningHunt == null || city == null) return false;
        var target = returningHunt.home;
        boolean atDoor = resident.distanceToSqr(target.x(), resident.getY(), target.z()) <= 4;
        int range = com.yumo233.worldbox.build.CityLayout.buildRadius(city.tier);
        int offset = Math.max(Math.abs(resident.getBlockX() - city.x), Math.abs(resident.getBlockZ() - city.z));
        if (!atDoor && offset > range) return false;
        returningHunt.arrived = atDoor;
        returningHunt.inTown = offset <= range;
        com.mojang.logging.LogUtils.getLogger().info("[worldbox] 停猎核实 城{} 居民{} 位置({},{}) 距城心{} 城区半径{} 到家{}",
                city.id, resident.getResidentId(), resident.getBlockX(), resident.getBlockZ(), offset, range, atDoor);
        resident.clearSimDestination();
        returningHunt = null;
        travelling = false;
        resident.rest(80);
        return true;
    }

    // 回程仍占用这位居民，不能在路上把他临时分给施工队。
    boolean hasOrderedHunt() { return returningHunt != null || work != null && work.isOrderedHunt(); }
    boolean tracking(ResidentWork order) { return work == order && resident.isAlive() && !resident.isRemoved(); }

    boolean canOrderHunt(ServerLevel level, SimControl sim) {
        return !hasOrderedHunt() && resident.canWorkConstruction() && !resident.onSiteDuty() && !resident.isNoAi()
                && nearestThreat(level, sim) == null;
    }

    boolean orderHunt(ServerLevel level, SimControl sim, City city, ResidentWork hunt) {
        resident.clearSimDestination();
        work = null;
        destination = null;
        travelling = false;
        if (!hunt.startHunt(level, sim, city, station(huntingGround(city)))) return false;
        work = hunt;
        current = SimControl.Behaviour.SEEK_WORK;
        return true;
    }

    // 在工位周围挑一块能容下身体的地面，不把楼梯、门槛和别人的站位当作终点。
    private SimControl.Point station(SimControl.Point center) {
        int id = resident.getResidentId();
        Level level = resident.level();
        SimControl.Point first = workStation(center, id);
        if (resident.distanceToSqr(first.x(), resident.getY(), first.z()) > 144) return first;
        for (int i = 0; i < 7; i++) {
            SimControl.Point spot = workStation(center, id + i);
            BlockPos base = BlockPos.containing(spot.x(), resident.getY(), spot.z());
            if (!level.hasChunkAt(base)) continue;
            for (int h = 0; h <= 2; h++) {
                BlockPos feet = h == 0 ? base : h == 1 ? base.above() : base.below();
                BlockPos floor = feet.below();
                var ground = level.getBlockState(floor);
                if (ground.getBlock() instanceof StairBlock || !ground.isFaceSturdy(level, floor, Direction.UP)
                        || !level.getFluidState(feet).isEmpty()) continue;
                AABB body = resident.getBoundingBox().move(spot.x() - resident.getX(),
                        feet.getY() - resident.getY(), spot.z() - resident.getZ());
                if (level.noCollision(resident, body) && level.getEntities(resident, body.inflate(0.13, 0, 0.13),
                        other -> other instanceof LivingEntity && other.isAlive()).isEmpty()) return spot;
            }
        }
        return first;
    }

    static SimControl.Point workStation(SimControl.Point center, int residentId) {
        int slot = Math.floorMod(residentId * 17L, 49);
        return new SimControl.Point(Math.floor(center.x()) + slot % 7 - 2.5,
                Math.floor(center.z()) + slot / 7 - 2.5);
    }

    /** 逃命：朝背离威胁的方向跑开一段。 */
    private void flee(@Nullable LivingEntity threat, SimControl.BehaviourRandom random) {
        double awayX;
        double awayZ;
        if (threat != null) {
            awayX = this.resident.getX() - threat.getX();
            awayZ = this.resident.getZ() - threat.getZ();
        } else {
            // 没锁定具体威胁：朝确定性随机方向跑。
            double angle = random.nextDouble() * Math.PI * 2.0;
            awayX = Math.cos(angle);
            awayZ = Math.sin(angle);
        }
        double len = Math.sqrt(awayX * awayX + awayZ * awayZ);
        if (len < 1e-6) {
            awayX = 1.0;
            awayZ = 0.0;
            len = 1.0;
        }
        double tx = this.resident.getX() + awayX / len * FLEE_DISTANCE;
        double tz = this.resident.getZ() + awayZ / len * FLEE_DISTANCE;
        goTo(tx, tz, FLEE_SPEED, ResidentActivity.FLEEING);
    }

    @Nullable
    LivingEntity nearestThreat(ServerLevel level, @Nullable SimControl sim) {
        City home = sim == null ? null : sim.city(resident.getCityId());
        AABB box = this.resident.getBoundingBox().inflate(THREAT_RADIUS);
        LivingEntity best = null;
        double bestSq = Double.MAX_VALUE;
        for (LivingEntity threat : level.getEntitiesOfClass(LivingEntity.class, box,
                other -> threatens(other, sim, home))) {
            double d = this.resident.distanceToSqr(threat);
            if (d < bestSq) {
                bestSq = d;
                best = threat;
            }
        }
        return best;
    }

    /** IDLE：低频随机位移 + 随机转身。 */
    private void idleTick(long nowTick) {
        SimControl.BehaviourRandom random = new SimControl.BehaviourRandom(
                this.resident.getResidentId() * 0x9E3779B97F4A7C15L ^ nowTick);
        // 随机转身（不依赖移动）。
        if (work != null || resident.resting() || resident.hasSimTask() || resident.isSleeping()
                || CivicLabour.assigned(resident) || !resident.getNavigation().isDone()) return;
        if (this.brain.shouldTurn(nowTick, random)) {
            float newYaw = this.resident.getYRot() + (float) ((random.nextDouble() - 0.5d) * 180.0d);
            double angle = Math.toRadians(newYaw);
            resident.getLookControl().setLookAt(resident.getX() - Math.sin(angle) * 3,
                    resident.getEyeY(), resident.getZ() + Math.cos(angle) * 3, 12, 15);
        }
        // 低频随机位移（几格内的短途寻路）。
        if (resident.getJob() != ResidentJob.CHILD && this.brain.shouldStep(nowTick, random)) {
            double tx = this.resident.getX() + this.brain.pendingDx();
            double tz = this.resident.getZ() + this.brain.pendingDz();
            goTo(tx, tz, WALK_SPEED, ResidentActivity.WANDERING);
            this.brain.consumeMove();
        }
    }

    /** 随机移动：挑一个附近点走过去（确定性随机，重放一致）。 */
    private void stepRandomly(SimControl.BehaviourRandom random) {
        double angle = random.nextDouble() * Math.PI * 2.0;
        double dist = 2.0 + random.nextDouble() * Config.IDLE_MOVE_MAX_DISTANCE.get();
        double tx = this.resident.getX() + Math.cos(angle) * dist;
        double tz = this.resident.getZ() + Math.sin(angle) * dist;
        goTo(tx, tz, WALK_SPEED, ResidentActivity.WANDERING);
    }

    private void goTo(double x, double z, double speed, ResidentActivity activity) {
        resident.setSimDestination(x, z, speed, activity);
        travelling = resident.hasSimTask();
    }

    @Nullable
    ResidentActivity workActivity() {
        return work == null ? null : work.activity();
    }

    boolean canAcceptCivicWork() {
        return work == null && destination == null && hungerTicks < HUNGER_THRESHOLD_TICKS;
    }

    /** 当前行为（诊断 / 测试用）。 */
    @Nullable
    public SimControl.Behaviour currentBehaviour() {
        return this.current;
    }

    /** 当前饥饿计时（诊断 / 测试用）。 */
    public int hungerTicks() {
        return this.hungerTicks;
    }
}
