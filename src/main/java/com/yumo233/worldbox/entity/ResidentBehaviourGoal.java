package com.yumo233.worldbox.entity;

import org.jetbrains.annotations.Nullable;

import com.yumo233.worldbox.Config;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.Resident;
import com.yumo233.worldbox.sim.ResidentActivity;
import com.yumo233.worldbox.sim.ResidentJob;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimHost;
import com.yumo233.worldbox.sim.Stance;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.pathfinder.Path;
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
 *   <li>饥饿 = 名册上距离上一次真实进食的模拟日数。</li>
 *   <li>威胁来自敌对野兽、原版怪物和处于交战状态的居民。</li>
 * </ul>
 *
 * <p>行为层下发坐标，原版地面导航负责绕路、避障和实际步进。</p>
 */
public class ResidentBehaviourGoal extends Goal {

    /** 决策间隔（tick）：每 4 tick 一次（ADR 0018 决定第 7 条）。 */
    static final int DECISION_INTERVAL_TICKS = 4;
    private static final int MEAL_RETRY_TICKS = 100;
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
    private static final double[] ESCAPE_ANGLES = {0, 45, -45, 90, -90, 135, -135, 180};
    private static final int[] ESCAPE_HEIGHTS = {0, 1, -1, 2, -2};
    private static final int ESCAPE_RETRY_TICKS = 24;
    private static final int ESCAPE_STALL_TICKS = 48;
    private static final int HELP_RETRY_TICKS = 20 * 60;
    private static final double HELP_RADIUS_SQ = 24 * 24;

    private final AbstractResident resident;
    private final ResidentSelfDefense defense;

    /** 行为门面：冷却 / IDLE 状态都在模拟层门面内部。 */
    private final SimControl.ResidentBrain brain;
    private int decisionSeq;
    private int tickCounter;

    /** 当前正在执行的行为（诊断 / 测试用）。 */
    @Nullable
    private SimControl.Behaviour current;
    private boolean travelling;
    private ResidentMeal meal;
    private long nextMealSearch;
    private ResidentWork work;
    private BlockPos escapeTarget;
    private BlockPos escapeProgress;
    private long escapeProgressAt;
    private long nextEscapeSearch;
    private long nextEscapeHelp;
    private long nextMealHelp;

    public ResidentBehaviourGoal(AbstractResident resident) {
        this.resident = resident;
        this.defense = new ResidentSelfDefense(resident);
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
        this.nextMealSearch = resident.level().getGameTime() + Math.floorMod(resident.getResidentId(), 40);
    }

    @Override
    public void stop() {
        resident.dailyRoutine(false);
        defense.disengage();
        this.resident.clearSimDestination();
        this.current = null;
        this.work = null;
        this.meal = null;
        this.escapeTarget = null;
        this.nextEscapeSearch = 0;
        this.travelling = false;
    }

    @Override
    public void tick() {
        Level level = this.resident.level();
        if (!(level instanceof ServerLevel serverLevel)) {
            return;
        }
        long nowTick = level.getGameTime();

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
        boolean danger = threat != null || resident.hurtTime > 0;
        if (danger && sim != null && sim.speed() > 0 && sim.usesPhysicalFood()) {
            FoodOrder.advanceCargo(level, sim, resident, false);
        }
        City home = sim == null ? null : sim.city(resident.getCityId());
        boolean guard = defense.isGuard();
        if (guard && threat != null) {
            LivingEntity attacker = defense.emergency(level, other -> threatens(other, sim, home));
            if (attacker != null) {
                stopMeal();
                resident.interruptConstruction();
                resident.clearCivicDestination();
                if (resident.isSleeping()) resident.stopSleeping();
                current = null;
                work = null;
                travelling = false;
                escapeTarget = null;
                nextEscapeSearch = 0;
                defense.advance(attacker, nowTick, true);
                return;
            }
        }
        if (danger) {
            if (guard) defense.disengage();
            retreat(level, threat, sim, nowTick);
            if (!guard && escapeTarget == null && defense.canDefend()) {
                LivingEntity attacker = defense.recentAttacker(resident, other -> threatens(other, sim, home));
                if (attacker != null && defense.canLandHit(attacker)) {
                    defense.advance(attacker, nowTick, false);
                    return;
                }
            }
            defense.disengage();
            return;
        }
        defense.disengage();
        if (headingToEscape()) return;
        escapeTarget = null;
        nextEscapeSearch = 0;
        if (current == SimControl.Behaviour.FLEE) current = null;

        boolean fighting = resident.getTarget() != null && resident.getTarget().isAlive();
        if (fighting || resident.isSleeping() || resident.isPassenger()
                || meal != null && FoodOrder.busyHunter(sim, resident.getResidentId())) stopMeal();
        if (sim != null && sim.usesPhysicalFood() && FoodOrder.advanceCargo(level, sim, resident, !fighting)) return;
        City base = returningHunt == null || sim == null ? null : sim.city(resident.getCityId());
        if (returningHunt != null && (base == null || base.id != returningHunt.cityId
                || base.polityId != returningHunt.owner || resident.onSiteDuty() || nowTick > returningHunt.deadline)) {
            returningHunt.interrupted = true;
            returningHunt = null;
        }
        if (!fighting && returningHunt != null) {
            if (checkHome(base)) return;
            if (!resident.hasSimTask() && !resident.onSiteDuty()) {
                goTo(returningHunt.home.x(), returningHunt.home.z(), WALK_SPEED, ResidentActivity.GOING_HOME);
            }
            return;
        }
        if (resident.onSiteDuty() || resident.onCivicDuty() || CivicLabour.assigned(sim, resident)) {
            stopMeal();
            work = null;
            travelling = false;
            return;
        } else if (!fighting && !hasOrderedHunt() && advanceMeal(level, sim, nowTick)) {
            return;
        } else if (ConstructionCrew.stepAside(level, resident)) {
            if (!hasOrderedHunt()) work = null;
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
        }
        if (travelling && !resident.hasSimTask()) {
            travelling = false;
            resident.rest(55 + resident.getRandom().nextInt(126));
            return;
        }
        SimControl.BehaviourState state = snapshot(sim);
        SimControl.BehaviourRandom random = new SimControl.BehaviourRandom(
                sim == null ? 0L : sim.seed(),
                this.resident.getResidentId(), this.decisionSeq++);
        SimControl.Behaviour picked = this.brain.select(state, nowTick, random);
        this.current = picked;
        if (picked == null) {
            return;
        }
        this.brain.markUsed(picked, nowTick);
        execute(level, picked, sim, nowTick, random);
    }

    private boolean advanceMeal(ServerLevel level, @Nullable SimControl sim, long now) {
        if (meal == null && now < nextMealSearch) return false;
        if (meal == null) nextMealSearch = now + MEAL_RETRY_TICKS + Math.floorMod(resident.getResidentId(), 40);
        Resident person = sim == null ? null : sim.resident(resident.getResidentId());
        City city = sim == null ? null : sim.city(resident.getCityId());
        if (city == null || person == null || person.cityId != city.id || !resident.represents(person)
                || sim.relocating(city.id) || sim.speed() <= 0 || resident.isSleeping() || resident.isPassenger()
                || !person.hungry(sim.day()) || FoodOrder.busyHunter(sim, person.id)) {
            stopMeal();
            return false;
        }
        if (meal != null) {
            if (now <= meal.deadline() && meal.available(level, sim, city, person)) {
                if (meal.arrive(level, sim, city, person, resident)) {
                    stopMeal();
                    current = SimControl.Behaviour.EAT;
                    resident.gesture(true);
                    resident.rest(34);
                    return true;
                }
                if (resident.hasSimTask() && !ResidentMeal.atFeet(resident, meal.feet())) return true;
            }
            stopMeal();
            nextMealSearch = now + MEAL_RETRY_TICKS;
            return false;
        }
        if (!resident.onGround()) return false;
        meal = ResidentMeal.find(level, sim, city, person, resident, now);
        if (meal == null) {
            if (sim.usesPhysicalFood() && person.childAt(sim.day()) && person.daysWithoutMeal(sim.day()) >= 3) {
                nextMealHelp = requestHelp(level, now, nextMealHelp, person.hasRation(sim.day())
                        ? "我饿了，找不到去领口粮的路！" : "我饿了，附近找不到食物！");
            }
            return false;
        }
        work = null;
        resident.clearSimDestination();
        travelling = false;
        current = SimControl.Behaviour.EAT;
        resident.setGroundDestination(meal.feet(), ResidentActivity.SEEKING_FOOD);
        if (!resident.hasSimTask() && !ResidentMeal.atFeet(resident, meal.feet())) {
            stopMeal();
            return false;
        }
        return true;
    }

    private void stopMeal() {
        if (meal == null) return;
        meal = null;
        if (current == SimControl.Behaviour.EAT) current = null;
        resident.clearSimDestination();
    }

    boolean seekingMeal() { return meal != null; }

    /** 从实体 + 模拟层收集状态快照。 */
    private SimControl.BehaviourState snapshot(@Nullable SimControl sim) {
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
        // 寻粮单独核验实物并推进。没有来源时继续选择其他行为。
        boolean hungry = false;
        boolean inCombat = this.resident.getTarget() != null && this.resident.getTarget().isAlive();
        boolean hasUncancellableTask = this.resident.hasSimTask();
        boolean sleeping = this.resident.isSleeping();
        boolean shocked = this.resident.hurtTime > 0;
        return new SimControl.BehaviourState(hasHome, homeFar, hasJob, jobAvailable, hungry, false,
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
    private void execute(ServerLevel level, SimControl.Behaviour behaviour, @Nullable SimControl sim,
                         long nowTick, SimControl.BehaviourRandom random) {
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
            case EAT -> advanceMeal(level, sim, nowTick);
            case FLEE -> retreat(level, null, sim, nowTick);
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
        stopMeal();
        resident.clearSimDestination();
        work = null;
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
        stopMeal();
        resident.clearSimDestination();
        work = null;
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

    /** 先停下眼前的任务。只有可达、远离威胁的路线才交给原版导航。 */
    private void retreat(ServerLevel level, @Nullable LivingEntity threat, @Nullable SimControl sim, long now) {
        stopMeal();
        resident.interruptConstruction();
        resident.clearCivicDestination();
        if (current != SimControl.Behaviour.FLEE) resident.clearSimDestination();
        work = null;
        travelling = false;
        current = SimControl.Behaviour.FLEE;
        if (resident.isSleeping()) resident.stopSleeping();
        if (resident.isPassenger()) {
            nextEscapeHelp = requestHelp(level, now, nextEscapeHelp, "遇险，暂时无法撤离！");
            return;
        }

        BlockPos here = resident.blockPosition();
        if (!here.equals(escapeProgress)) {
            escapeProgress = here;
            escapeProgressAt = now;
        }
        if (headingToEscape() && now - escapeProgressAt < ESCAPE_STALL_TICKS
                && increasesDistance(escapeTarget, threat)) return;
        if (now < nextEscapeSearch) return;
        nextEscapeSearch = now + ESCAPE_RETRY_TICKS + Math.floorMod(resident.getResidentId(), 8);
        BlockPos previous = escapeTarget;
        resident.clearSimDestination();
        escapeTarget = findEscape(level, threat, sim, previous);
        if (escapeTarget == null) {
            nextEscapeHelp = requestHelp(level, now, nextEscapeHelp, "遇险被困，找不到撤离的路！");
            return;
        }
        escapeProgressAt = now;
        if (escapeTarget.getY() == here.getY()) {
            resident.setSimDestination(escapeTarget.getX() + 0.5, escapeTarget.getZ() + 0.5,
                    FLEE_SPEED, ResidentActivity.FLEEING);
        } else {
            resident.setGroundDestination(escapeTarget, ResidentActivity.FLEEING);
        }
    }

    @Nullable
    private BlockPos findEscape(ServerLevel level, @Nullable LivingEntity threat, @Nullable SimControl sim,
                                @Nullable BlockPos previous) {
        double x = resident.getX();
        double y = resident.getY();
        double z = resident.getZ();
        double awayX = threat == null ? 0 : x - threat.getX();
        double awayZ = threat == null ? 0 : z - threat.getZ();
        var random = new SimControl.BehaviourRandom(sim == null ? 0L : sim.seed(), resident.getResidentId(), decisionSeq++);
        double facing = awayX == 0 && awayZ == 0 ? random.nextDouble() * 2 * Math.PI : Math.atan2(awayZ, awayX);
        for (double distance = FLEE_DISTANCE; distance >= 3; distance /= 2) {
            for (double offset : ESCAPE_ANGLES) {
                double angle = facing + Math.toRadians(offset);
                BlockPos at = BlockPos.containing(x + Math.cos(angle) * distance, y, z + Math.sin(angle) * distance);
                for (int dy : ESCAPE_HEIGHTS) {
                    BlockPos feet = at.offset(0, dy, 0);
                    if (feet.equals(previous) || !increasesDistance(feet, threat)
                            || !ResidentWorksites.standable(level, feet)) continue;
                    var path = resident.getNavigation().createPath(feet, 0);
                    if (path == null || !path.canReach()) continue;
                    if (threat == null || avoidsThreat(path, threat)) return feet;
                }
            }
        }
        return null;
    }

    private boolean headingToEscape() {
        return escapeTarget != null && resident.hasSimTask()
                && resident.simTargetX() == escapeTarget.getX() + 0.5
                && resident.simTargetZ() == escapeTarget.getZ() + 0.5;
    }

    private boolean increasesDistance(BlockPos feet, @Nullable LivingEntity threat) {
        return threat == null || threat.distanceToSqr(feet.getX() + 0.5, feet.getY(), feet.getZ() + 0.5)
                > resident.distanceToSqr(threat) + 1;
    }

    private boolean avoidsThreat(Path path, LivingEntity threat) {
        double minimumSq = Math.min(9, resident.distanceToSqr(threat));
        for (int i = 1; i < path.getNodeCount(); i++) {
            var node = path.getNode(i);
            if (threat.distanceToSqr(node.x + 0.5, node.y, node.z + 0.5) < minimumSq) return false;
        }
        return true;
    }

    private long requestHelp(ServerLevel level, long now, long nextCall, String trouble) {
        if (now < nextCall) return nextCall;
        BlockPos at = resident.blockPosition();
        String name = resident.getName().getString();
        var message = Component.literal(name + "（居民 #" + resident.getResidentId() + "）说：" + trouble
                + " 位置（" + at.getX() + "，" + at.getY() + "，" + at.getZ() + "）");
        resident.playSound(SoundEvents.VILLAGER_HURT, 1.0F, resident.getJob() == ResidentJob.CHILD ? 1.4F : 1.0F);
        for (var player : level.players()) {
            if (player.distanceToSqr(resident) <= HELP_RADIUS_SQ) player.sendSystemMessage(message);
        }
        return now + HELP_RETRY_TICKS;
    }

    @Nullable
    LivingEntity nearestThreat(ServerLevel level, @Nullable SimControl sim) {
        City home = sim == null ? null : sim.city(resident.getCityId());
        AABB box = this.resident.getBoundingBox().inflate(THREAT_RADIUS);
        LivingEntity best = null;
        double bestSq = THREAT_RADIUS * THREAT_RADIUS;
        for (LivingEntity threat : level.getEntitiesOfClass(LivingEntity.class, box,
                other -> threatens(other, sim, home))) {
            double d = this.resident.distanceToSqr(threat);
            if (d < bestSq || d == bestSq && (best == null || threat.getId() < best.getId())) {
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
        if (current == SimControl.Behaviour.FLEE || defense.hasOpponent() || work != null || seekingMeal() || resident.resting()
                || resident.hasSimTask() || resident.isSleeping()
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
        return current != SimControl.Behaviour.FLEE && !defense.hasOpponent() && work == null && !seekingMeal();
    }

    /** 当前行为（诊断 / 测试用）。 */
    @Nullable
    public SimControl.Behaviour currentBehaviour() {
        return this.current;
    }

    /** 距离上次真实进食的时间，按试玩日长度折算供诊断使用。 */
    public int hungerTicks() {
        if (!(resident.level() instanceof ServerLevel level)) return 0;
        var sim = SimHost.peek(level.getServer());
        var person = sim == null ? null : sim.resident(resident.getResidentId());
        return person == null ? 0 : (int) Math.min(Integer.MAX_VALUE,
                person.daysWithoutMeal(sim.day()) * SimControl.TRIAL_DAY_TICKS);
    }
}
