package com.yumo233.worldbox.entity;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.sim.Polity;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimHost;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.goal.FloatGoal;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.DyedItemColor;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.entity.EntityAttributeCreationEvent;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.registries.DeferredHolder;
import org.jetbrains.annotations.Nullable;

/** 战场在近景临时生成的战兵，战场负责发令和回收。 */
public final class RealmSoldier extends PathfinderMob {
    private static final String ENTITY_ID = "realm_soldier";
    public static final DeferredHolder<EntityType<?>, EntityType<RealmSoldier>> TYPE =
            WorldBoxMod.ENTITY_TYPES.register(ENTITY_ID,
                    () -> EntityType.Builder.of(RealmSoldier::new, MobCategory.MISC)
                            .sized(0.6f, 1.8f).clientTrackingRange(12).noSave().noSummon().build(ENTITY_ID));

    private static final EntityDataAccessor<Integer> UNITS =
            SynchedEntityData.defineId(RealmSoldier.class, EntityDataSerializers.INT);
    private static final int SWING_INTERVAL = 20;
    private static final int ROUTE_INTERVAL = 12;
    private static final double CHARGE_SPEED = 1.15;
    private static final int[][] ROUTE_OFFSETS = {
            {2, 0}, {2, 2}, {0, 2}, {-2, 2}, {-2, 0}, {-2, -2}, {0, -2}, {2, -2}
    };

    private long battleId;
    private int polityId;
    private int casualties;
    private int nextSwing;
    private int nextRoute;
    private int routeOffset;
    private double healthScale = 1.0;
    private Vec3 destination;
    private Vec3 routeStart;
    private BlockPos routedTo;
    private LivingEntity enemy;

    private RealmSoldier(EntityType<? extends RealmSoldier> type, Level level) {
        super(type, level);
        setPersistenceRequired();
    }

    /** 在模组注册实体类型前触发本类初始化。 */
    public static void bootstrap() {}

    public static void onAttributes(EntityAttributeCreationEvent event) {
        event.put(TYPE.get(), createMobAttributes()
                .add(Attributes.MAX_HEALTH, RealmSoldierStrength.HEALTH_PER_UNIT)
                .add(Attributes.MOVEMENT_SPEED, 0.28)
                .add(Attributes.FOLLOW_RANGE, 40).build());
    }

    /** 保留超出原版血量属性上限的战力，仍经由同一条原版受伤/死亡路径。 */
    @SubscribeEvent
    public static void onIncomingDamage(LivingDamageEvent.Pre event) {
        if (event.getEntity() instanceof RealmSoldier soldier && soldier.healthScale < 1.0) {
            event.setNewDamage((float) (event.getNewDamage() * soldier.healthScale));
        }
    }

    @Nullable
    public static RealmSoldier spawn(ServerLevel level, Vec3 point, long battleId, int polityId, int unitCount) {
        if (unitCount < 1 || !EntityActivation.entityTicking(level, point.x, point.z)) return null;
        RealmSoldier soldier = new RealmSoldier(TYPE.get(), level);
        var activation = new EntityActivation(level, null);
        var landing = activation.resume(soldier, point.x, point.y, point.z);
        if (landing == null) landing = activation.landing(soldier, point.x, point.z, true);
        if (landing == null || !EntityActivation.entityTicking(level, landing.x(), landing.z())) return null;

        soldier.battleId = battleId;
        soldier.polityId = polityId;
        soldier.setUnitCount(unitCount);
        soldier.moveTo(landing.x(), landing.y(), landing.z(), 0.0f, 0.0f);
        soldier.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.IRON_SWORD));
        soldier.setDropChance(EquipmentSlot.MAINHAND, 0.0f);
        SimControl sim = SimHost.peek(level.getServer());
        Polity polity = sim == null ? null : sim.polity(polityId);
        if (polity != null) {
            ItemStack tunic = new ItemStack(Items.LEATHER_CHESTPLATE);
            tunic.set(DataComponents.DYED_COLOR, new DyedItemColor(polity.colorArgb & 0xFFFFFF, false));
            soldier.setItemSlot(EquipmentSlot.CHEST, tunic);
            soldier.setDropChance(EquipmentSlot.CHEST, 0.0f);
        }
        return level.addFreshEntity(soldier) ? soldier : null;
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
        super.defineSynchedData(builder);
        builder.define(UNITS, 1);
    }

    @Override
    protected void registerGoals() {
        goalSelector.addGoal(0, new FloatGoal(this));
    }

    public long battleId() { return battleId; }

    public int polityId() { return polityId; }

    /** 仍能作战的代表人数，客户端使用同一份同步读数。 */
    public int unitCount() { return entityData.get(UNITS); }

    /** 读取并清空伤亡增量，实体死亡或移除后也可以收账。 */
    public int drainCasualties() {
        int result = casualties;
        casualties = 0;
        return result;
    }

    /** 阵型补充或拆分保持首名伤兵的受伤进度。 */
    void setUnitCount(int units) {
        if (units < 1) throw new IllegalArgumentException("战兵代表人数至少为一");
        if (isDeadOrDying() || unitCount() == units) return;
        double health = RealmSoldierStrength.resizeHealth(getHealth() / healthScale, unitCount(), units);
        setStrength(units, health);
    }

    private void setStrength(int units, double health) {
        healthScale = RealmSoldierStrength.healthScale(units);
        getAttribute(Attributes.MAX_HEALTH).setBaseValue(RealmSoldierStrength.capacity(units) * healthScale);
        setHealth((float) (health * healthScale));
        entityData.set(UNITS, units);
    }

    @Override
    public boolean hurt(DamageSource source, float damage) {
        if (!source.is(DamageTypes.MOB_ATTACK) || !(source.getDirectEntity() instanceof RealmSoldier attacker)
                || attacker.enemy != this || !isOpposingSoldier(attacker) || !attacker.canLandHit(this)) return false;
        boolean result = super.hurt(source, damage);
        if (result && !level().isClientSide) recordCasualties();
        return result;
    }

    private void recordCasualties() {
        int before = unitCount();
        double health = getHealth() / healthScale;
        int remaining = isDeadOrDying() ? 0 : RealmSoldierStrength.survivors(health, before);
        if (remaining >= before) return;
        casualties += before - remaining;
        if (remaining > 0) setStrength(remaining, health);
        else entityData.set(UNITS, 0);
    }

    @Override
    public Component getDisplayName() {
        return unitCount() > 1 ? Component.literal("×" + unitCount()) : super.getDisplayName();
    }

    /** 指定唯一攻打对象。重复下令沿用已有路线和冷却。 */
    public void engage(LivingEntity target) {
        if (!validEnemy(target)) return;
        if (enemy == target) return;
        enemy = target;
        destination = null;
        resetRoute();
    }

    /** 走向阵位。头排以外的战兵由场景选择何时接敌。 */
    public void advanceTo(Vec3 point) {
        if (!Double.isFinite(point.x) || !Double.isFinite(point.y) || !Double.isFinite(point.z)) return;
        if (point.equals(destination) && enemy == null) return;
        enemy = null;
        boolean changedCell = destination == null || !BlockPos.containing(destination).equals(BlockPos.containing(point));
        destination = point;
        if (changedCell) resetRoute();
    }

    public void disengage() {
        if (enemy == null && destination == null) return;
        enemy = null;
        destination = null;
        resetRoute();
    }

    private boolean validEnemy(@Nullable LivingEntity candidate) {
        return candidate instanceof RealmSoldier other && isOpposingSoldier(other) && canAttack(other);
    }

    private boolean isOpposingSoldier(RealmSoldier other) {
        return other.isAlive() && other.level() == level() && other.battleId == battleId && other.polityId != polityId;
    }

    @Override
    protected void customServerAiStep() {
        super.customServerAiStep();
        if (enemy != null && !validEnemy(enemy)) disengage();
        if (enemy != null) {
            getLookControl().setLookAt(enemy, 30.0f, 30.0f);
            if (canLandHit(enemy)) {
                getNavigation().stop();
                routeStart = null;
                if (tickCount >= nextSwing) swingAt(enemy);
                return;
            }
            followRoute(enemy.blockPosition());
        } else if (destination != null) {
            if (distanceToSqr(destination) <= 0.65 * 0.65) {
                getNavigation().stop();
                routeStart = null;
            } else {
                getLookControl().setLookAt(destination.x, destination.y + getEyeHeight(), destination.z, 25.0f, 25.0f);
                followRoute(BlockPos.containing(destination));
            }
        }
    }

    private boolean canLandHit(LivingEntity target) {
        return isWithinMeleeAttackRange(target) && hasLineOfSight(target);
    }

    private void swingAt(LivingEntity target) {
        nextSwing = tickCount + SWING_INTERVAL;
        float yaw = (float) Math.toDegrees(Math.atan2(getX() - target.getX(), target.getZ() - getZ()));
        setYRot(yaw);
        setYBodyRot(yaw);
        swing(InteractionHand.MAIN_HAND);
        target.hurt(damageSources().mobAttack(this), RealmSoldierStrength.attackDamage(unitCount()));
    }

    private void resetRoute() {
        getNavigation().stop();
        routeStart = null;
        routedTo = null;
        nextRoute = tickCount + Math.floorMod(getId(), 4);
    }

    private void followRoute(BlockPos goal) {
        if (tickCount < nextRoute) return;
        nextRoute = tickCount + ROUTE_INTERVAL;
        var navigation = getNavigation();
        boolean stalled = routeStart != null && position().distanceToSqr(routeStart) < 0.16;
        routeStart = position();
        if (!stalled && goal.equals(routedTo) && !navigation.isDone()) return;
        routedTo = goal;
        if (stalled) navigation.stop();

        if (!stalled && tryRoute(goal)) return;
        // 直路走不通时轮换侧翼，每轮只试一个侧翼，错开同队的路径计算。
        int side = Math.floorMod(getId() + routeOffset++, ROUTE_OFFSETS.length);
        int[] offset = ROUTE_OFFSETS[side];
        BlockPos flank = goal.offset(offset[0], 0, offset[1]);
        if (!tryRoute(flank) && stalled) tryRoute(goal);
    }

    private boolean tryRoute(BlockPos goal) {
        var navigation = getNavigation();
        Path path = navigation.createPath(goal, 0);
        return path != null && path.canReach() && navigation.moveTo(path, CHARGE_SPEED);
    }
}
