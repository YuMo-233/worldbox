package com.yumo233.worldbox.entity;

import com.yumo233.worldbox.sim.Resident;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.goal.FloatGoal;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.pathfinder.NodeEvaluator;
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
    final Resident residentSource() { return positionSource instanceof Resident resident ? resident : null; }

    @Override public void tick() {
        super.tick();
        if (isAlive()) settlePosition();
        if (hasOwner() && isAlive() && !reportPosition.getAsBoolean()) discard();
    }

    protected void settlePosition() {}

    // 模拟存档已经持有名册和野兽坐标。区块里再留一份实体会在回访时复活旧位置。
    @Override public boolean shouldBeSaved() {
        return !hasOwner() && super.shouldBeSaved();
    }

    @Override public void remove(RemovalReason reason) {
        super.remove(reason);
        // 尚未被区块追踪的实体也能被显式移除，此时原版不会通知 onRemovedFromLevel。
        releasePositionBinding();
    }

    @Override public void onRemovedFromLevel() {
        releasePositionBinding();
        super.onRemovedFromLevel();
    }

    private void releasePositionBinding() {
        Runnable release = releasePosition;
        if (release == null) return;
        releasePosition = null;
        try {
            // 死亡记账要验证实体仍代表当前名册记录。
            release.run();
        } finally {
            positionSource = null;
            reportPosition = null;
        }
    }

    private static final double ARRIVAL_SQ = 0.42 * 0.42;
    private static final int RETRY_TICKS = 20;
    private double simTargetX = Double.NaN;
    private double simTargetY = Double.NaN;
    private double simTargetZ = Double.NaN;
    private float simTargetYaw = Float.NaN;
    private double pace = 1.0;
    private double plannedX = Double.NaN;
    private double plannedY = Double.NaN;
    private double plannedZ;
    private int nextAttempt;
    private int avoidUntil;
    private double blockedX, blockedY, blockedZ;
    private int stalledSince;
    private double lastProgressX;
    private double lastProgressY;
    private double lastProgressZ;
    private int heatEscapeTick = -1;

    protected SimAgentEntity(EntityType<? extends SimAgentEntity> type, Level level) {
        super(type, level);
        setPathfindingMalus(PathType.WATER, -1.0F);
        setPathfindingMalus(PathType.DAMAGE_FIRE, -1.0F);
        goalSelector.addGoal(0, new FloatGoal(this));
    }

    public final void setSimTarget(double x, double z) {
        setSimTarget(x, z, Float.NaN);
    }

    public final void setSimTarget(double x, double z, float yaw) {
        setSimTarget(x, Double.NaN, z, yaw);
    }

    protected final void setSimTarget(BlockPos feet) {
        setSimTarget(feet.getX() + 0.5d, feet.getY(), feet.getZ() + 0.5d, Float.NaN);
    }

    private void setSimTarget(double x, double y, double z, float yaw) {
        boolean valid = Double.isFinite(x) && Double.isFinite(z);
        // 反复收到同一不可达目标时留出让路的时间，移动目标和转向不受影响。
        if (valid && !Float.isFinite(yaw) && tickCount < avoidUntil
                && Double.compare(y, blockedY) == 0
                && Mth.square(x - blockedX) + Mth.square(z - blockedZ) < 1.0) return;
        simTargetX = valid ? x : Double.NaN;
        simTargetY = valid ? y : Double.NaN;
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
        if (!isAlive() || isPassenger() || isSleeping()) {
            if (!navigation.isDone()) stopRoute();
            return;
        }
        if (onGround() && stepOffHeat()) {
            heatEscapeTick = tickCount;
            return;
        }
        if (!hasSimTarget()) {
            if (!navigation.isDone()) stopRoute();
            return;
        }
        double dx = simTargetX - getX();
        double dz = simTargetZ - getZ();
        double distanceSq = dx * dx + dz * dz;
        boolean correctHeight = !Double.isFinite(simTargetY) || Math.abs(simTargetY - getY()) <= 0.75d;
        if (distanceSq <= ARRIVAL_SQ && correctHeight) {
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
        double progressSq = Mth.square(getX() - lastProgressX) + Mth.square(getZ() - lastProgressZ);
        if (Double.isFinite(simTargetY)) progressSq += Mth.square(getY() - lastProgressY);
        if (stalledSince == 0 || progressSq > 0.25) {
            stalledSince = tickCount;
            lastProgressX = getX();
            lastProgressY = getY();
            lastProgressZ = getZ();
        } else if (tickCount - stalledSince > RETRY_TICKS * 3) {
            blockedX = simTargetX;
            blockedY = simTargetY;
            blockedZ = simTargetZ;
            avoidUntil = tickCount + RETRY_TICKS * 4 + (getId() & 15);
            endTrip();
            return;
        }
        double speed = navigationSpeed() * Math.sqrt(pace);
        navigation.setSpeedModifier(speed);
        // 同一目标沿用路径。移动中的猎物也只在明显偏移后才重算。
        if (!navigation.isDone() && Double.compare(simTargetY, plannedY) == 0
                && Mth.square(simTargetX - plannedX) + Mth.square(simTargetZ - plannedZ) < 2.25) return;
        if (tickCount < nextAttempt) return;
        // 已验证的近距离三维脚位直接交给导航，避免截断到半山、屋内或墙角。
        int range = exactRouteRange();
        double fraction = Double.isFinite(simTargetY) && distanceSq <= range * range
                ? 1.0 : Math.min(1.0, 12.0 / Math.sqrt(distanceSq));
        double targetY = fraction == 1.0 && Double.isFinite(simTargetY) ? simTargetY : getY();
        BlockPos target = BlockPos.containing(getX() + dx * fraction, targetY, getZ() + dz * fraction);
        if (level().getWorldBorder().isWithinBounds(target) && level().hasChunkAt(target)
                && navigation.moveTo(range > 24 && fraction == 1.0 && Double.isFinite(simTargetY)
                        ? navigation.createPath(target, 0, range) : navigation.createPath(target, 0), speed)) {
            plannedX = simTargetX;
            plannedY = simTargetY;
            plannedZ = simTargetZ;
            nextAttempt = tickCount + 6 + (getId() & 3);
        } else {
            nextAttempt = tickCount + RETRY_TICKS + (getId() & 7);
        }
    }

    // 营火只高 7/16 格，站在顶面时脚仍在营火格内。边缘也要按碰撞箱判断。
    private boolean stepOffHeat() {
        var box = getBoundingBox().deflate(0.001);
        for (BlockPos pos : BlockPos.betweenClosed(Mth.floor(box.minX), Mth.floor(getY() - 0.001),
                Mth.floor(box.minZ), Mth.floor(box.maxX), Mth.floor(getY()), Mth.floor(box.maxZ))) {
            if (!level().hasChunkAt(pos) || !NodeEvaluator.isBurningBlock(level().getBlockState(pos))) continue;
            stopRoute();
            BlockPos best = null;
            double nearest = Double.POSITIVE_INFINITY;
            for (Direction side : Direction.Plane.HORIZONTAL) {
                BlockPos feet = pos.relative(side).atY(Mth.floor(getY()));
                if (!level().hasChunkAt(feet) || !level().getWorldBorder().isWithinBounds(feet)) continue;
                if (feet.getY() + 1 - getY() <= maxUpStep()
                        && level().getBlockState(feet).isFaceSturdy(level(), feet, Direction.UP)) {
                    feet = feet.above();
                }
                BlockPos below = feet.below();
                var floor = level().getBlockState(below);
                if (!floor.isFaceSturdy(level(), below, Direction.UP) || NodeEvaluator.isBurningBlock(floor)
                        || NodeEvaluator.isBurningBlock(level().getBlockState(feet))
                        || !level().getFluidState(feet).isEmpty()) continue;
                double dx = feet.getX() + 0.5 - getX(), dz = feet.getZ() + 0.5 - getZ();
                double distance = dx * dx + dz * dz;
                if (distance < nearest && level().noCollision(this, box.move(dx, feet.getY() - getY(), dz))) {
                    best = feet;
                    nearest = distance;
                }
            }
            if (best != null) {
                getMoveControl().setWantedPosition(best.getX() + 0.5, best.getY(), best.getZ() + 0.5,
                        navigationSpeed() * 1.25);
                return true;
            }
            return false;
        }
        return false;
    }

    protected int exactRouteRange() { return 24; }

    protected double navigationSpeed() { return 1.0; }

    protected final boolean steppingOffHeat() { return heatEscapeTick == tickCount; }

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
