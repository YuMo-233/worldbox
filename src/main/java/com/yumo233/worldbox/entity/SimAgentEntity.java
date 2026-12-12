package com.yumo233.worldbox.entity;

import net.minecraft.util.Mth;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * 「模拟层给坐标」的真身共用父类：居民与野兽都是这一档。
 *
 * <p>为什么要有这一层：模拟层（{@code SandboxSim} / {@code CreatureLedger}）是位置的<b>唯一权威</b>，
 * 实体层只是把模拟坐标<b>追</b>到画面上。这件事对人和兽是同一套写法，各写一遍必然走样——
 * 事实上走样已经发生过两次：野兽那边每 20 tick 用 {@code moveTo} 硬摆一次（腿不摆），
 * 居民那边干脆一次都不摆（生成时 {@code moveTo} 随机朝向后就永远站着）。</p>
 *
 * <p><b>这一层只管三件事：坐标、朝向、走路动画。</b>两边的差异（居民有名册 / 职责 / 皮肤，
 * 野兽有物种 / 袭城）一概不进这里，留在各自子类。</p>
 *
 * <h2>为什么追坐标必须写在 {@code aiStep} 里</h2>
 *
 * <p>原版 {@code LivingEntity.travel(Vec3)} 结尾会调 {@code calculateEntityAnimation}，
 * 它把 {@code getX() - xo} 当作「这一 tick 走了多远」，再经 {@code updateWalkAnimation}
 * 喂给 {@code walkAnimation}；{@code walkAnimation.position()} 就是四条腿的摆幅来源。
 * 而 {@code xo} 只有 {@code setOldPosAndRot()} 会写，偏偏 {@code moveTo(...)} 内部就调了它。</p>
 *
 * <p>所以从外面 {@code moveTo} 摆位的后果是：{@code xo} 被同步成 {@code x}，
 * {@code x - xo} 恒为 0，{@code walkAnimation} 一辈子不前进——<b>这就是「腿不摆」的根因</b>。
 * 而 {@code Entity.baseTick()} 并不刷新 {@code xo}，本类因此在
 * {@link #aiStep()} 开头自己调一次 {@link #setOldPosAndRot()}</p>，
 * 把 {@code xo} 对齐到「本 tick 开始时的位置」，于是 {@code x - xo} 正好等于这一 tick 的真实位移。
 *
 * <p><b>由此得到的取舍：不要在这里手工调 {@code walkAnimation.update(...)}。</b>
 * 位移已经由原版 {@code travel} 按真实距离喂进去了，再喂一次会让摆幅按两倍速推进
 * （{@code update} 是累加 {@code position += speed}，不是覆盖）。所以「腿在摆」的
 * 正确做法是<b>让 {@code xo} 对齐</b>，而不是自己驱动动画。</p>
 *
 * <h2>朝向：只动 {@code yRot}</h2>
 *
 * <p>原版 {@code LivingEntity.tick()} 在 {@code aiStep()} 之后已经拿「本 tick 位移」算出一个
 * 朝向（{@code atan2(dz, dx) - 90}），交给 {@code tickHeadTurn} 去把 {@code yBodyRot}
 * 平滑转过去。本类只要把 {@code yRot} 对齐到同一个方向，身体自然跟上。</p>
 *
 * <p><b>所以这里绝不碰 {@code yBodyRot} / {@code yHeadRot}</b>：{@code tickHeadTurn} 跑在
 * {@code aiStep()} 之后，在这里硬写会被它再改一遍，两下打架。</p>
 *
 * <p>反过来说，不设 {@code yRot} 的后果正是「朝向永久固定」：{@code yRot} 停在生成时的随机角，
 * {@code tickHeadTurn} 发现 {@code yRot} 与身体差超过 50 度就把身体也拽回去，于是整个身体冻住。</p>
 */
public abstract class SimAgentEntity extends PathfinderMob {

    /** 每 tick 朝模拟坐标最多挪这么多格（约 6 格/秒）。够跟上模拟层的游走，又不至于瞬移。 */
    public static final double MAX_STEP_PER_TICK = 0.3d;

    /**
     * 与模拟坐标差超过这个距离就直接硬摆过去。
     *
     * <p>出现这种情况只有两种：刚生成，或者被回收后又走回半径边上重新生成。让它慢慢走过去
     * 会看到一个真身横穿半个视野，不如直接落位。</p>
     */
    public static final double SNAP_DISTANCE = 8.0d;

    /** 每 tick 最多转这么多度（约 2 秒转半圈）。限速是为了不抽搐，不是为了跟得慢。 */
    public static final float MAX_TURN_PER_TICK = 12.0f;

    /** 距离小于这个值就当「已经站到目标上」。 */
    private static final double ARRIVE_EPSILON = 1.0e-4d;

    /** 模拟层给的目标坐标；{@link Double#NaN} 表示还没被摆过。 */
    private double simTargetX = Double.NaN;
    private double simTargetZ = Double.NaN;

    /** 模拟层显式指定的朝向（度）；{@link Float#NaN} 表示「按自己的移动方向算」。 */
    private float simTargetYaw = Float.NaN;

    protected SimAgentEntity(EntityType<? extends SimAgentEntity> type, Level level) {
        super(type, level);
    }

    /**
     * 每 tick 先追一步模拟坐标，再交给原版。
     *
     * <p>{@code setOldPosAndRot()} 必须在最前面：它把 {@code xo} 钉到本 tick 开始时位置，
     * 于是本 tick 的位移是干净的，原版 {@code travel} 里的 {@code calculateEntityAnimation}
     * 才能算出正确的走路速度。</p>
     */
    @Override
    public void aiStep() {
        this.setOldPosAndRot();
        if (this.hasSimTarget()) {
            this.applySimTransform(this.simTargetX, this.simTargetZ, this.simTargetYaw, 1.0f);
        }
        super.aiStep();
    }

    // ------------------------------------------------------------ 目标（模拟层下发）

    /**
     * 设定模拟层给的目标坐标，朝向由本类按移动方向自己算。
     *
     * <p>位置权威仍在模拟层：本类只是追这个目标，追到了就停。</p>
     */
    public final void setSimTarget(double x, double z) {
        this.simTargetX = x;
        this.simTargetZ = z;
        this.simTargetYaw = Float.NaN;
    }

    /**
     * 设定模拟层给的目标坐标与朝向。
     *
     * <p>显式朝向<b>优先于</b>移动方向：模拟层说面向哪就面向哪（比如居民干活要朝着工作面），
     * 而不是「走到哪算哪」。</p>
     */
    public final void setSimTarget(double x, double z, float yaw) {
        this.simTargetX = x;
        this.simTargetZ = z;
        this.simTargetYaw = yaw;
    }

    public final boolean hasSimTarget() {
        return !Double.isNaN(this.simTargetX);
    }

    public final double simTargetX() {
        return this.simTargetX;
    }

    public final double simTargetZ() {
        return this.simTargetZ;
    }

    public final float simTargetYaw() {
        return this.simTargetYaw;
    }

    // ------------------------------------------------------------ 每 tick 的推进

    /**
     * 把真身朝 {@code (tx, tz)} 推进本 tick 应走的一段，并摆正朝向。
     *
     * <p>这是「连续逼近」而不是「一秒一跳」：每 tick 最多走
     * {@link #MAX_STEP_PER_TICK} × {@code partialTick} 格，所以客户端看到的是平滑位移，
     * 原版据此算出的走路速度也才是连续的，腿才会一路摆。</p>
     *
     * <p>竖直方向永远贴地（这一档的真身都不飞）：按 {@code MOTION_BLOCKING_NO_LEAVES}
     * 高度图取脚下地面。</p>
     *
     * @param tx          目标 X（模拟层权威值，本方法不改它）
     * @param tz          目标 Z（同上）
     * @param targetYaw   显式目标朝向（度）；{@link Float#NaN} 表示按移动方向自己算
     * @param partialTick 本 tick 的插值系数，正常 tick 传 1.0
     */
    public void applySimTransform(double tx, double tz, float targetYaw, float partialTick) {
        double dx = tx - this.getX();
        double dz = tz - this.getZ();
        double dist = Math.sqrt(dx * dx + dz * dz);
        boolean hasYaw = !Float.isNaN(targetYaw);

        if (dist < ARRIVE_EPSILON) {
            // 已经站在目标上。只有模拟层显式给了朝向才转——「静止保持上一次朝向」，
            // 不会因为目标是脚下这点就原地乱转。
            if (hasYaw) {
                this.turnToward(targetYaw, partialTick);
            }
            return;
        }

        // 朝向：显式朝向优先，否则跟着走的方向。
        float desired = hasYaw ? targetYaw : yawToward(dx, dz);
        this.turnToward(desired, partialTick);

        double nx;
        double nz;
        if (dist > SNAP_DISTANCE) {
            // 差得太远（刚生成 / 被回收后在半径边上重新生成）：直接落位，别横穿视野走过去。
            nx = tx;
            nz = tz;
        } else {
            double step = Math.min(dist, MAX_STEP_PER_TICK * partialTick);
            nx = this.getX() + dx / dist * step;
            nz = this.getZ() + dz / dist * step;
        }

        int bx = Mth.floor(nx);
        int bz = Mth.floor(nz);
        int by = this.level().getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, bx, bz);
        double ny = Math.max(by, this.level().getMinBuildHeight() + 1);

        if (dist > SNAP_DISTANCE) {
            // 落位走 moveTo（它内部会 setOldPosAndRot，本 tick 的位移因此为 0，腿不摆是正确的：
            // 瞬移不该配走路动画）。下一 tick 起就是正常连续推进。
            this.moveTo(nx, ny, nz, this.getYRot(), this.getXRot());
        } else {
            // 迈步只改坐标，不推进动量：位置完全由模拟层决定，留残余动量反而会和模拟层错位。
            this.setPos(nx, ny, nz);
        }
    }

    /**
     * 把 {@code yRot} 朝 {@code desired} 转，每 tick 最多 {@link #MAX_TURN_PER_TICK} 度。
     *
     * <p>只动 {@code yRot}，理由见类注释：{@code yBodyRot} 归原版 {@code tickHeadTurn} 管。</p>
     */
    private void turnToward(float desired, float partialTick) {
        float current = this.getYRot();
        float delta = Mth.wrapDegrees(desired - current);
        float limit = MAX_TURN_PER_TICK * partialTick;
        if (delta > limit) {
            delta = limit;
        } else if (delta < -limit) {
            delta = -limit;
        }
        this.setYRot(current + delta);
    }

    /**
     * 用位移算朝向，口径与原版一致：{@code atan2(dz, dx)} 换成角度再减 90
     * （{@code yRot} 的 0 度面向 +Z）。
     */
    private static float yawToward(double dx, double dz) {
        return (float) (Mth.atan2(dz, dx) * (180.0d / Math.PI)) - 90.0f;
    }
}
