package com.yumo233.worldbox.entity;

import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.goal.FloatGoal;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.pathfinder.PathType;

/** 远景给出意图，近景只把目的地交给服务端原版导航。物理、步幅和网络插值均走 Mob。 */
public abstract class SimAgentEntity extends PathfinderMob {
    // 仅由激活服务认领。测试生物和从旧区块加载的生物在认领前不能改写名册。
    private Object positionSource;
    private java.util.function.BooleanSupplier reportPosition;
    private Runnable releasePosition;

    final void bindPosition(Object source, java.util.function.BooleanSupplier update, Runnable release) {
        positionSource = source;
        reportPosition = update;
        releasePosition = release;
    }

    final boolean hasOwner() { return reportPosition != null; }
    final boolean represents(Object source) { return source != null && positionSource == source; }

    @Override public void tick() {
        super.tick();
        if (hasOwner() && isAlive() && !reportPosition.getAsBoolean()) discard();
    }

    // 模拟存档已经持有名册和野兽坐标。区块里再留一份实体会在回访时复活旧位置。
    @Override public boolean shouldBeSaved() {
        return !hasOwner() && super.shouldBeSaved();
    }

    @Override public void onRemovedFromLevel() {
        if (releasePosition != null) {
            releasePosition.run();
            positionSource = null;
            reportPosition = null;
            releasePosition = null;
        }
        super.onRemovedFromLevel();
    }

    private static final double ARRIVAL_SQ = 0.42 * 0.42;
    private static final int RETRY_TICKS = 20;
    private double simTargetX = Double.NaN;
    private double simTargetZ = Double.NaN;
    private float simTargetYaw = Float.NaN;
    private double pace = 1.0;
    private double plannedX = Double.NaN;
    private double plannedZ;
    private int nextAttempt;
    private int avoidUntil;
    private double blockedX, blockedZ;
    private int stalledSince;
    private double lastProgressX;
    private double lastProgressZ;

    protected SimAgentEntity(EntityType<? extends SimAgentEntity> type, Level level) {
        super(type, level);
        setPathfindingMalus(PathType.WATER, -1.0F);
        goalSelector.addGoal(0, new FloatGoal(this));
    }

    public final void setSimTarget(double x, double z) {
        setSimTarget(x, z, Float.NaN);
    }

    public final void setSimTarget(double x, double z, float yaw) {
        boolean valid = Double.isFinite(x) && Double.isFinite(z);
        // 反复收到同一不可达目标时留出让路的时间，移动目标和转向不受影响。
        if (valid && !Float.isFinite(yaw) && tickCount < avoidUntil
                && Mth.square(x - blockedX) + Mth.square(z - blockedZ) < 1.0) return;
        simTargetX = valid ? x : Double.NaN;
        simTargetZ = valid ? z : Double.NaN;
        simTargetYaw = Float.isFinite(yaw) ? yaw : Float.NaN;
        pace = 1.0;
        if (!valid || Float.isFinite(simTargetYaw)) stopRoute();
    }

    protected final void walkTo(double x, double z, double speed) {
        setSimTarget(x, z);
        pace = Double.isFinite(speed) ? Mth.clamp(speed, 0.3, 1.6) : 1.0;
    }

    public final boolean hasSimTarget() { return Double.isFinite(simTargetX); }
    public final double simTargetX() { return simTargetX; }
    public final double simTargetZ() { return simTargetZ; }
    public final float simTargetYaw() { return simTargetYaw; }

    /** 调用发生在原版导航更新之后、MoveControl 运行之前。寻路失败时绝不改写实体坐标。 */
    @Override
    protected void customServerAiStep() {
        super.customServerAiStep();
        if (!hasSimTarget() || !isAlive() || isPassenger() || isSleeping()) {
            if (!navigation.isDone()) stopRoute();
            return;
        }
        double dx = simTargetX - getX();
        double dz = simTargetZ - getZ();
        double distanceSq = dx * dx + dz * dz;
        if (distanceSq <= ARRIVAL_SQ) {
            if (!Double.isNaN(plannedX)) stopRoute();
            if (Float.isFinite(simTargetYaw)) {
                float facing = Mth.approachDegrees(getYRot(), simTargetYaw, 12.0F);
                setYRot(facing);
                setYHeadRot(facing);
                if (Math.abs(Mth.wrapDegrees(facing - simTargetYaw)) > 0.1F) return;
            }
            endTrip();
            return;
        }
        if (!onGround() && !isInWater()) return;
        if (stalledSince == 0 || Mth.square(getX() - lastProgressX) + Mth.square(getZ() - lastProgressZ) > 0.25) {
            stalledSince = tickCount;
            lastProgressX = getX();
            lastProgressZ = getZ();
        } else if (tickCount - stalledSince > RETRY_TICKS * 3) {
            blockedX = simTargetX;
            blockedZ = simTargetZ;
            avoidUntil = tickCount + RETRY_TICKS * 4 + (getId() & 15);
            endTrip();
            return;
        }
        double speed = navigationSpeed() * Math.sqrt(pace);
        navigation.setSpeedModifier(speed);
        // 同一目标沿用路径。移动中的猎物也只在明显偏移后才重算。
        if (!navigation.isDone() && Mth.square(simTargetX - plannedX) + Mth.square(simTargetZ - plannedZ) < 2.25) return;
        if (tickCount < nextAttempt) return;
        double fraction = Math.min(1.0, 12.0 / Math.sqrt(distanceSq));
        BlockPos target = BlockPos.containing(getX() + dx * fraction, getY(), getZ() + dz * fraction);
        if (level().getWorldBorder().isWithinBounds(target) && level().hasChunkAt(target)
                && navigation.moveTo(navigation.createPath(target, 0), speed)) {
            plannedX = simTargetX;
            plannedZ = simTargetZ;
            nextAttempt = tickCount + 6 + (getId() & 3);
        } else {
            nextAttempt = tickCount + RETRY_TICKS + (getId() & 7);
        }
    }

    protected double navigationSpeed() { return 1.0; }

    protected void endTrip() {
        setSimTarget(Double.NaN, Double.NaN);
    }

    private void stopRoute() {
        navigation.stop();
        if (getMoveControl().hasWanted()) getMoveControl().setWantedPosition(getX(), getY(), getZ(), 0);
        plannedX = Double.NaN;
        nextAttempt = 0;
        stalledSince = 0;
    }
}
