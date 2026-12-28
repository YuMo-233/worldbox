package com.yumo233.worldbox.entity;

import java.util.List;

import org.jetbrains.annotations.Nullable;

import com.yumo233.worldbox.Config;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimHost;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;

/**
 * 居民行为层的实体侧执行器（ADR 0023 决定第 1–5 节）。
 *
 * <p>把纯 Java 的行为决策（{@link SimControl.ResidentBrain} 封装的决策 / 冷却 / IDLE）接到实体上：
 * 每 {@value #DECISION_INTERVAL_TICKS} tick 收集一次状态快照、抽一条行为、执行；两次决策之间只推进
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
 *   <li>威胁 = 附近有敌对怪，或附近有别的城的居民。</li>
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
        this.tickCounter = 0;
        this.current = null;
    }

    @Override
    public void stop() {
        this.resident.clearSimDestination();
        this.current = null;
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
            decide(serverLevel, nowTick);
        }

        // 两次决策之间：IDLE 防站桩（低频位移 + 随机转身）。
        idleTick(nowTick);
    }

    /** 一次决策：收集状态 → 抽一条 → 执行。 */
    private void decide(ServerLevel level, long nowTick) {
        SimControl sim = SimHost.peek(level.getServer());
        SimControl.BehaviourState state = snapshot(level, sim);
        SimControl.BehaviourRandom random = new SimControl.BehaviourRandom(
                sim == null ? 0L : sim.seed(),
                this.resident.getResidentId(), this.decisionSeq++);
        SimControl.Behaviour picked = this.brain.select(state, nowTick, random);
        this.current = picked;
        if (picked == null) {
            return;
        }
        this.brain.markUsed(picked, nowTick);
        execute(picked, level, sim, random);
    }

    /** 从实体 + 模拟层收集状态快照。 */
    private SimControl.BehaviourState snapshot(ServerLevel level, @Nullable SimControl sim) {
        City city = sim == null ? null : sim.city(this.resident.getCityId());
        boolean hasHome = city != null;
        boolean homeFar = false;
        if (city != null) {
            SimControl.Point home = sim.residentHomeAnchor(city, this.resident.getResidentId());
            homeFar = this.resident.distanceToSqr(home.x(), this.resident.getY(), home.z())
                    > HOME_FAR_DISTANCE * HOME_FAR_DISTANCE;
        }
        // 近似：职业非平民算「已有工作」；城存在就算「有空位可求职」。
        boolean hasJob = this.resident.getDuty() != com.yumo233.worldbox.sim.ResidentDuty.CITIZEN;
        boolean jobAvailable = city != null;
        boolean hungry = this.hungerTicks >= HUNGER_THRESHOLD_TICKS;
        boolean threatNear = threatNear(level);
        boolean inCombat = this.resident.getTarget() != null && this.resident.getTarget().isAlive();
        boolean hasUncancellableTask = this.resident.hasSimTask();
        boolean sleeping = this.resident.isSleeping();
        boolean shocked = this.resident.hurtTime > 0;
        return new SimControl.BehaviourState(hasHome, homeFar, hasJob, jobAvailable, hungry, threatNear,
                inCombat, hasUncancellableTask, sleeping, shocked);
    }

    /** 近似威胁判定：附近有敌对怪，或附近有别的城的居民。 */
    private boolean threatNear(ServerLevel level) {
        AABB box = this.resident.getBoundingBox().inflate(THREAT_RADIUS);
        List<LivingEntity> threats = level.getEntitiesOfClass(LivingEntity.class, box,
                VanillaThreats::isThreat);
        if (!threats.isEmpty()) {
            return true;
        }
        for (AbstractResident other : level.getEntitiesOfClass(AbstractResident.class, box)) {
            if (other != this.resident && other.getCityId() != this.resident.getCityId()) {
                return true;
            }
        }
        return false;
    }

    /** 执行一条行为。 */
    private void execute(SimControl.Behaviour behaviour, ServerLevel level, @Nullable SimControl sim,
                         SimControl.BehaviourRandom random) {
        City city = sim == null ? null : sim.city(this.resident.getCityId());
        switch (behaviour) {
            case WANDER -> {
                // 随机移动：在城内随机挑一个点走过去（用 IDLE 的位移目标即可）。
                this.brain.consumeMove();
                stepRandomly(random);
            }
            case GO_HOME -> {
                if (city != null) {
                    SimControl.Point home = sim.residentHomeAnchor(city, this.resident.getResidentId());
                    goTo(home.x(), home.z(), WALK_SPEED);
                }
            }
            case SEEK_WORK -> {
                if (city != null) {
                    SimControl.Point work = workStation(sim.workAnchor(city), resident.getResidentId());
                    goTo(work.x(), work.z(), WALK_SPEED);
                }
            }
            case EAT -> {
                if (city != null) {
                    SimControl.Point food = workStation(sim.foodAnchor(city), resident.getResidentId());
                    goTo(food.x(), food.z(), WALK_SPEED);
                    // 近似：走到食物点附近就算吃到，重置饥饿计时。
                    if (this.resident.distanceToSqr(food.x(), this.resident.getY(), food.z()) < 4.0) {
                        this.hungerTicks = HUNGER_RESET_TICKS;
                    }
                }
            }
            case FLEE -> flee(level, random);
        }
    }

    /** 相邻编号分散到工作点周围七格见方的区域。 */
    static SimControl.Point workStation(SimControl.Point center, int residentId) {
        int slot = Math.floorMod(residentId * 17L, 49);
        return new SimControl.Point(Math.floor(center.x()) + slot % 7 - 2.5,
                Math.floor(center.z()) + slot / 7 - 2.5);
    }

    /** 逃命：朝背离威胁的方向跑开一段。 */
    private void flee(ServerLevel level, SimControl.BehaviourRandom random) {
        LivingEntity threat = nearestThreat(level);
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
        goTo(tx, tz, FLEE_SPEED);
    }

    @Nullable
    private LivingEntity nearestThreat(ServerLevel level) {
        AABB box = this.resident.getBoundingBox().inflate(THREAT_RADIUS);
        LivingEntity best = null;
        double bestSq = Double.MAX_VALUE;
        for (LivingEntity threat : level.getEntitiesOfClass(LivingEntity.class, box,
                VanillaThreats::isThreat)) {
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
        if (resident.hasSimTask() || resident.isSleeping() || !resident.getNavigation().isDone()) return;
        if (this.brain.shouldTurn(nowTick, random)) {
            float newYaw = this.resident.getYRot() + (float) ((random.nextDouble() - 0.5d) * 180.0d);
            double angle = Math.toRadians(newYaw);
            resident.getLookControl().setLookAt(resident.getX() - Math.sin(angle) * 3,
                    resident.getEyeY(), resident.getZ() + Math.cos(angle) * 3, 12, 15);
        }
        // 低频随机位移（几格内的短途寻路）。
        if (this.brain.shouldStep(nowTick, random)) {
            double tx = this.resident.getX() + this.brain.pendingDx();
            double tz = this.resident.getZ() + this.brain.pendingDz();
            this.resident.setSimDestination(tx, tz, List.of(), WALK_SPEED);
            this.brain.consumeMove();
        }
    }

    /** 随机移动：挑一个附近点走过去（确定性随机，重放一致）。 */
    private void stepRandomly(SimControl.BehaviourRandom random) {
        double angle = random.nextDouble() * Math.PI * 2.0;
        double dist = 2.0 + random.nextDouble() * Config.IDLE_MOVE_MAX_DISTANCE.get();
        double tx = this.resident.getX() + Math.cos(angle) * dist;
        double tz = this.resident.getZ() + Math.sin(angle) * dist;
        goTo(tx, tz, WALK_SPEED);
    }

    private void goTo(double x, double z, double speed) {
        resident.setSimDestination(x, z, List.of(), speed);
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
