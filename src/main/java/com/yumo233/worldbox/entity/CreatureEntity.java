package com.yumo233.worldbox.entity;

import com.yumo233.worldbox.sim.Creature;
import com.yumo233.worldbox.sim.CreatureSpecies;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.CreatureState;
import com.yumo233.worldbox.sim.ResidentDuty;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.Level;

/** 近景野兽由原版处理寻路、接敌和受伤，并与模拟名册同步位置、血量和死亡。 */
public abstract class CreatureEntity extends SimAgentEntity {
    private static final byte ATTACK_HIT_EVENT = -63;
    private final WildlifeContact contact = new WildlifeContact(this);
    private SimControl.Point previousIntent;
    private SimControl simulation;
    private int attackStart = -100;

    boolean claim(SimControl sim, Creature source) {
        if (!isAlive() || source.isDead() || sim.creatureById(getCreatureId()) != source) return false;
        if (hasOwner() && (simulation != sim || !represents(source))) return false;
        var nearby = sim.nearby();
        int owner = getId();
        if (!nearby.trackCreature(source, owner, getX(), getY(), getZ(), getYRot())) return false;
        if (!hasOwner()) {
            simulation = sim;
            super.setHealth(source.health);
            setStateName(source.state.name());
            bindPosition(source, () -> currentCreature() == source && nearby.trackCreature(source, owner,
                    getX(), getY(), getZ(), getYRot()), () -> {
                nearby.releaseCreature(source.id, owner);
                simulation = null;
            });
        }
        return true;
    }

    // 重开后可能重用编号，旧实体不能改写新一局的同号动物。
    Creature currentCreature() {
        if (simulation == null) return null;
        Creature source = simulation.creatureById(getCreatureId());
        return represents(source) ? source : null;
    }

    private void refreshHealth() {
        Creature source = currentCreature();
        if (source != null && !source.isDead() && isAlive() && source.health != getHealth()) {
            super.setHealth(source.health);
        }
    }

    @Override public void tick() {
        refreshHealth();
        super.tick();
    }

    @Override
    protected void customServerAiStep() {
        Creature source = currentCreature();
        if (source != null && isAlive()) {
            if (simulation.speed() <= 0) {
                contact.stop();
                previousIntent = null;
                if (hasSimTarget()) endTrip();
            } else if (contact.drive(source)) {
                previousIntent = null;
            } else {
                followIntent(source, simulation.nearby().destination(source));
            }
        }
        super.customServerAiStep();
    }

    /** 猎人追击中刷新威胁，羊鼠会在已加载地形上另找安全路线。 */
    public boolean fleeFrom(LivingEntity threat) {
        return !level().isClientSide && currentCreature() != null
                && WildlifeContact.isSmallPrey(getSpecies()) && contact.fleeFrom(threat);
    }

    @Override public boolean hurt(DamageSource cause, float amount) {
        refreshHealth();
        boolean hit = super.hurt(cause, amount);
        if (hit && !level().isClientSide && isAlive() && currentCreature() != null
                && cause.getEntity() instanceof LivingEntity attacker) contact.hurtBy(attacker);
        return hit;
    }

    void animateAttack() {
        swing(InteractionHand.MAIN_HAND);
        level().broadcastEntityEvent(this, ATTACK_HIT_EVENT);
    }

    @Override public void handleEntityEvent(byte event) {
        if (event == ATTACK_HIT_EVENT) attackStart = tickCount;
        else super.handleEntityEvent(event);
    }

    /** 客户端以此渲染短时扑咬、冲撞或挥击。 */
    public float attackAge(float age) {
        return age - attackStart;
    }

    @Override public void setHealth(float value) {
        super.setHealth(value);
        Creature source = currentCreature();
        // 零血之后仍可能触发不死图腾或取消死亡，等原版确认再摘除。
        if (source != null && !source.isDead() && getHealth() > 0) simulation.creatures().setHealth(source, getHealth());
    }

    @Override public void die(DamageSource cause) {
        super.die(cause);
        if (!dead) return;
        Creature source = currentCreature();
        if (source == null) return;
        String reason = deathReason(cause, source);
        if (simulation.removeCreature(source.id, reason)) {
            source.health = 0;
            simulation.emitCreatureKilled(source, reason, getX(), getZ());
        }
    }

    private String deathReason(DamageSource cause, Creature source) {
        if (cause.is(DamageTypeTags.IS_FIRE)) return "worldbox.log.cause.fire";
        if (cause.getEntity() instanceof CreatureEntity predator
                && predator.getSpecies().prey().contains(source.species.key())) {
            return "worldbox.log.cause.eaten_by." + predator.getSpeciesKey();
        }
        if (cause.getEntity() instanceof RealmSoldier) return "worldbox.log.cause.soldier";
        if (cause.getEntity() instanceof AbstractResident resident) {
            if (resident.getDuty() == ResidentDuty.SOLDIER) return "worldbox.log.cause.soldier";
            if (resident.getTarget() != this) return "worldbox.log.cause.hunted";
        }
        return "worldbox.log.cause.world";
    }

    void followIntent(Creature source, SimControl.Point goal) {
        setStateName(source.state.name());
        if (goal == previousIntent) return;
        previousIntent = goal;
        if (goal == null || distanceToSqr(goal.x(), getY(), goal.z()) < 0.18) {
            setSimTarget(Double.NaN, Double.NaN);
        } else {
            setSimTarget(goal.x(), goal.z());
        }
    }


    public static final String TAG_CREATURE_ID = "creatureId";
    public static final String TAG_SPECIES_KEY = "speciesKey";
    public static final String TAG_CREATURE_STATE = "creatureState";

    private static final EntityDataAccessor<Integer> DATA_CREATURE_ID =
            SynchedEntityData.defineId(CreatureEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<String> DATA_SPECIES_KEY =
            SynchedEntityData.defineId(CreatureEntity.class, EntityDataSerializers.STRING);
    private static final EntityDataAccessor<String> DATA_STATE =
            SynchedEntityData.defineId(CreatureEntity.class, EntityDataSerializers.STRING);

    protected CreatureEntity(EntityType<? extends CreatureEntity> type, Level level) {
        super(type, level);
        // 野兽的存活归模拟层管：回收只归 CreatureEntityService，不能跟着原版距离 despawn 悄悄消失，
        // 否则画面和野兽表会长期对不上。
        this.setPersistenceRequired();
        this.materializeBaseAttributes();
    }

    /**
     * 把基础属性实例化一次，让 {@code /data get entity} 的 {@code attributes} 列表非空。
     *
     * <p>理由同 {@code AbstractResident}：属性实例是懒建的，不显式读一次的话
     * {@code data get} 会看到空表，门禁读不到 {@code max_health} 的基准值。</p>
     */
    private void materializeBaseAttributes() {
        this.getAttributes().getInstance(Attributes.MAX_HEALTH);
        this.getAttributes().getInstance(Attributes.MOVEMENT_SPEED);
        this.getAttributes().getInstance(Attributes.ATTACK_DAMAGE);
    }

    @Override
    protected double navigationSpeed() {
        double base = Math.max(0.01, getAttributeValue(Attributes.MOVEMENT_SPEED));
        if (WildlifeContact.isSmallPrey(getSpecies())) {
            // 居民奔跑的有效移动属性为 0.255，猎物主动逃跑仍可以追上。
            return (CreatureState.FLEE.name().equals(getStateName()) ? 0.20 : 0.15) / base;
        }
        double walk = Math.min(0.33, 0.26 + base * 0.5);
        return switch (getStateName()) {
            case "HUNT", "FLEE" -> walk * 1.32 / base;
            case "MARCH" -> walk * 1.08 / base;
            default -> walk / base;
        };
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
        super.defineSynchedData(builder);
        builder.define(DATA_CREATURE_ID, 0);
        builder.define(DATA_SPECIES_KEY, "");
        builder.define(DATA_STATE, CreatureState.IDLE.name());
    }

    @Override
    public void readAdditionalSaveData(CompoundTag tag) {
        super.readAdditionalSaveData(tag);
        // 原版 Mob.readAdditionalSaveData 会按 NBT 里的 "PersistenceRequired" 覆盖构造器设的 true，
        // /summon 的 NBT 通常不带这个键 → 默认 false。读档后无条件重新钉住。
        this.setPersistenceRequired();
        this.setCreatureId(tag.getInt(TAG_CREATURE_ID));
        if (tag.contains(TAG_SPECIES_KEY)) {
            this.setSpeciesKey(tag.getString(TAG_SPECIES_KEY));
        }
        if (tag.contains(TAG_CREATURE_STATE)) {
            this.setStateName(tag.getString(TAG_CREATURE_STATE));
        }
    }

    @Override
    public void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        tag.putInt(TAG_CREATURE_ID, this.getCreatureId());
        tag.putString(TAG_SPECIES_KEY, this.getSpeciesKey());
        tag.putString(TAG_CREATURE_STATE, this.getStateName());
    }

    // ---------------------------------------------------------------- 字段

    public int getCreatureId() {
        return this.entityData.get(DATA_CREATURE_ID);
    }

    public void setCreatureId(int creatureId) {
        this.entityData.set(DATA_CREATURE_ID, creatureId);
    }

    public String getSpeciesKey() {
        return this.entityData.get(DATA_SPECIES_KEY);
    }

    public void setSpeciesKey(String speciesKey) {
        this.entityData.set(DATA_SPECIES_KEY, speciesKey == null ? "" : speciesKey);
    }

    /** 状态名（{@link CreatureState#name()}）。只是给读数与渲染看的展示值。 */
    public String getStateName() {
        return this.entityData.get(DATA_STATE);
    }

    public void setStateName(String state) {
        this.entityData.set(DATA_STATE, state == null || state.isEmpty()
                ? CreatureState.IDLE.name() : state);
    }

    /** 这个真身对应的物种表项；未知键落回羊（手改档 / 老档不炸）。 */
    public CreatureSpecies getSpecies() {
        return CreatureSpecies.byKey(this.getSpeciesKey());
    }

    /** 一行诊断文本，给 {@code /worldbox sim creatures} 与日志用。 */
    public String describe() {
        return "#" + this.getCreatureId()
                + " " + (this.getSpeciesKey().isEmpty() ? "?" : this.getSpeciesKey())
                + " " + this.getStateName()
                + " @" + String.format(java.util.Locale.ROOT, "%.1f,%.1f,%.1f",
                        this.getX(), this.getY(), this.getZ());
    }
}
