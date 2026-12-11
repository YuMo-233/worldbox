package com.yumo233.worldbox.entity;

import java.util.List;

import org.jetbrains.annotations.Nullable;

import com.yumo233.worldbox.Config;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.SandboxSim;
import com.yumo233.worldbox.sim.SimHost;
import com.yumo233.worldbox.sim.behaviour.BehaviourCooldowns;
import com.yumo233.worldbox.sim.behaviour.BehaviourPlan;
import com.yumo233.worldbox.sim.behaviour.BehaviourRandom;
import com.yumo233.worldbox.sim.behaviour.IdleMotion;
import com.yumo233.worldbox.sim.behaviour.ResidentAnchors;
import com.yumo233.worldbox.sim.behaviour.ResidentBehaviour;
import com.yumo233.worldbox.sim.behaviour.ResidentBehaviourSelector;
import com.yumo233.worldbox.sim.behaviour.ResidentBehaviourState;
import com.yumo233.worldbox.sim.behaviour.SimPathGrid;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;

/**
 * 居民行为层的实体侧执行器（ADR 0023 决定第 1–5 节）。
 *
 * <p>把纯 Java 的行为决策（{@link ResidentBehaviourSelector} / {@link IdleMotion}）接到实体上：
 * 每 {@value #DECISION_INTERVAL_TICKS} tick 收集一次状态快照、抽一条行为、执行；两次决策之间只推进
 * IDLE 的位移 / 转身，不做状态轮询（ADR 0018 决定第 7 条）。</p>
 *
 * <p>一次决策只出一条行为；优先级层先于权重；随机源用 {@link BehaviourRandom}（世界种子 + 居民 id +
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
 * <p><b>不碰位置与朝向的推进</b>：本类只产出「去哪、朝哪、走哪串点」，写进共用基类的目标 setter
 * （{@link SimAgentTarget}）；位置推进、朝向插值、走路动画归基类。路径由模拟层共用网格
 * {@link SimPathGrid} 计算，<b>不调原版 {@code getNavigation()}</b>（ADR 0023 第 105 行）。
 * </p>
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

    private final BehaviourCooldowns cooldowns = new BehaviourCooldowns();
    /** 模拟层共用网格寻路（ADR 0023 第 105 行）；同输入必得同一串路径点。 */
    private final SimPathGrid pathGrid = new SimPathGrid();
    private IdleMotion idle;
    private int decisionSeq;
    private int tickCounter;
    private int hungerTicks;

    /** 当前正在执行的行为（诊断 / 测试用）。 */
    @Nullable
    private ResidentBehaviour current;
    /** 最近一次下发的计划（诊断 / 测试用）。 */
    @Nullable
    private BehaviourPlan lastPlan;

    public ResidentBehaviourGoal(AbstractResident resident) {
        this.resident = resident;
        this.setFlags(java.util.EnumSet.of(Goal.Flag.MOVE, Goal.Flag.LOOK));
        this.idle = buildIdleMotion();
    }

    /** 从配置构造 IDLE 运动参数（改大更静止、改小更躁动）。 */
    private static IdleMotion buildIdleMotion() {
        return IdleMotion.fromConfig(
                Config.IDLE_MOVE_INTERVAL_MIN.get(), Config.IDLE_MOVE_INTERVAL_MAX.get(),
                Config.IDLE_MOVE_MAX_DISTANCE.get(),
                Config.IDLE_TURN_INTERVAL_MIN.get(), Config.IDLE_TURN_INTERVAL_MAX.get());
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
        SandboxSim sim = SimHost.peek(level.getServer());
        ResidentBehaviourState state = snapshot(level, sim);
        BehaviourRandom random = new BehaviourRandom(sim == null ? 0L : sim.seed(),
                this.resident.getResidentId(), this.decisionSeq++);
        ResidentBehaviour picked = ResidentBehaviourSelector.select(state, this.cooldowns, nowTick, random);
        this.current = picked;
        if (picked == null) {
            return;
        }
        this.cooldowns.markUsed(picked, nowTick);
        execute(picked, level, sim, random);
    }

    /** 从实体 + 模拟层收集状态快照。 */
    private ResidentBehaviourState snapshot(ServerLevel level, @Nullable SandboxSim sim) {
        City city = sim == null ? null : sim.city(this.resident.getCityId());
        boolean hasHome = city != null;
        boolean homeFar = false;
        if (city != null) {
            ResidentAnchors.Point home = ResidentAnchors.home(sim.seed(), city.id,
                    this.resident.getResidentId(), city.x, city.z, city.territoryRadius());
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
        return new ResidentBehaviourState(hasHome, homeFar, hasJob, jobAvailable, hungry, threatNear,
                inCombat, hasUncancellableTask, sleeping, shocked);
    }

    /** 近似威胁判定：附近有敌对怪，或附近有别的城的居民。 */
    private boolean threatNear(ServerLevel level) {
        AABB box = this.resident.getBoundingBox().inflate(THREAT_RADIUS);
        List<Monster> monsters = level.getEntitiesOfClass(Monster.class, box);
        if (!monsters.isEmpty()) {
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
    private void execute(ResidentBehaviour behaviour, ServerLevel level, @Nullable SandboxSim sim,
                         BehaviourRandom random) {
        City city = sim == null ? null : sim.city(this.resident.getCityId());
        switch (behaviour) {
            case WANDER -> {
                // 随机移动：在城内随机挑一个点走过去（用 IDLE 的位移目标即可）。
                this.idle.consumeMove();
                stepRandomly(random);
            }
            case GO_HOME -> {
                if (city != null) {
                    ResidentAnchors.Point home = ResidentAnchors.home(sim.seed(), city.id,
                            this.resident.getResidentId(), city.x, city.z, city.territoryRadius());
                    goTo(ResidentBehaviour.GO_HOME, home.x(), home.z(), WALK_SPEED);
                }
            }
            case SEEK_WORK -> {
                if (city != null) {
                    ResidentAnchors.Point work = ResidentAnchors.work(sim.seed(), city.id,
                            city.x, city.z, city.territoryRadius());
                    goTo(ResidentBehaviour.SEEK_WORK, work.x(), work.z(), WALK_SPEED);
                }
            }
            case EAT -> {
                if (city != null) {
                    ResidentAnchors.Point food = ResidentAnchors.food(sim.seed(), city.id,
                            city.x, city.z, city.territoryRadius());
                    goTo(ResidentBehaviour.EAT, food.x(), food.z(), WALK_SPEED);
                    // 近似：走到食物点附近就算吃到，重置饥饿计时。
                    if (this.resident.distanceToSqr(food.x(), this.resident.getY(), food.z()) < 4.0) {
                        this.hungerTicks = HUNGER_RESET_TICKS;
                    }
                }
            }
            case FLEE -> flee(level, random);
        }
    }

    /** 逃命：朝背离威胁的方向跑开一段。 */
    private void flee(ServerLevel level, BehaviourRandom random) {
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
        goTo(ResidentBehaviour.FLEE, tx, tz, FLEE_SPEED);
    }

    @Nullable
    private LivingEntity nearestThreat(ServerLevel level) {
        AABB box = this.resident.getBoundingBox().inflate(THREAT_RADIUS);
        LivingEntity best = null;
        double bestSq = Double.MAX_VALUE;
        for (Monster monster : level.getEntitiesOfClass(Monster.class, box)) {
            double d = this.resident.distanceToSqr(monster);
            if (d < bestSq) {
                bestSq = d;
                best = monster;
            }
        }
        return best;
    }

    /** IDLE：低频随机位移 + 随机转身。 */
    private void idleTick(long nowTick) {
        BehaviourRandom random = new BehaviourRandom(
                this.resident.getResidentId() * 0x9E3779B97F4A7C15L ^ nowTick);
        // 随机转身（不依赖移动）。
        if (this.idle.shouldTurn(nowTick, random)) {
            float newYaw = this.resident.getYRot() + (float) ((random.nextDouble() - 0.5d) * 180.0d);
            this.resident.setYRot(newYaw);
            this.resident.setYHeadRot(newYaw);
        }
        // 低频随机位移（几格内、不寻路、失败即放弃）。
        if (this.idle.shouldStep(nowTick, random)) {
            double tx = this.resident.getX() + this.idle.pendingDx();
            double tz = this.resident.getZ() + this.idle.pendingDz();
            // IDLE 微动不走寻路（ADR 0023 第 62 行）：几格内直接给一个短目标点，走不到就算了。
            this.resident.setSimDestination(tx, tz, List.of(), WALK_SPEED);
            this.idle.consumeMove();
        }
    }

    /** 随机移动：挑一个附近点走过去（确定性随机，重放一致）。 */
    private void stepRandomly(BehaviourRandom random) {
        double angle = random.nextDouble() * Math.PI * 2.0;
        double dist = 2.0 + random.nextDouble() * Config.IDLE_MOVE_MAX_DISTANCE.get();
        double tx = this.resident.getX() + Math.cos(angle) * dist;
        double tz = this.resident.getZ() + Math.sin(angle) * dist;
        goTo(ResidentBehaviour.WANDER, tx, tz, WALK_SPEED);
    }

    /**
     * 把「去 (x,z)」交给共用基类：路径由模拟层共用网格 A* 算，本类只下发目的地与路径点。
     *
     * @param x     目的地 x
     * @param z     目的地 z
     * @param speed 速度系数
     * @return 算出的计划（诊断 / 测试用）；无解时 {@link BehaviourPlan#routable()} 为 false
     */
    private BehaviourPlan goTo(ResidentBehaviour behaviour, double x, double z, double speed) {
        List<SimPathGrid.Point> path = this.pathGrid.find(
                this.resident.getX(), this.resident.getZ(), x, z);
        if (path.isEmpty()) {
            // 无解：不退回原版寻路，直接放弃本拍，等下一个决策窗口。
            this.resident.clearSimDestination();
            return BehaviourPlan.unroutable(behaviour, x, z);
        }
        this.resident.setSimDestination(x, z, path, speed);
        this.lastPlan = new BehaviourPlan(behaviour, x, z, path, null);
        return this.lastPlan;
    }

    /** 当前行为（诊断 / 测试用）。 */
    @Nullable
    public ResidentBehaviour currentBehaviour() {
        return this.current;
    }

    /** 最近一次下发的计划（诊断 / 测试用）。 */
    @Nullable
    public BehaviourPlan lastPlan() {
        return this.lastPlan;
    }

    /** 当前饥饿计时（诊断 / 测试用）。 */
    public int hungerTicks() {
        return this.hungerTicks;
    }
}
