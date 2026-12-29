package com.yumo233.worldbox.entity;

import com.yumo233.worldbox.sim.Creature;
import com.yumo233.worldbox.sim.CreatureSpecies;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.CreatureState;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.Level;

/**
 * 野兽真身的公共父类（ADR 0024 第 4 节的「近景活跃集」那一档）。
 *
 * <p><b>实体层只有外观，没有权威</b>：位置、血量、状态、目标全在模拟层的
 * {@code sim.CreatureLedger} 里，这里的两个同步字段只是「我是野兽表里的第几号、我是什么物种」，
 * 给渲染器挑模型、给 {@code /data get entity} 读数用。移动由
 * {@link CreatureEntityService} 按模拟坐标摆布，所以<b>一个原版 goal 都不注册</b>
 * （照 {@code AbstractResident} 的写法）。</p>
 *
 * <p>不注册原版 goal 的第二个理由：原版的浮水 / 随机游走 / 避让会让实体自己跑偏，
 * 于是画面上的位置和模拟层的位置越差越远，而模拟层才是「狼咬死谁」的判据。</p>
 *
 * <p>「追模拟坐标 + 摆腿 + 转身」这套写法与居民完全一样，已经上提到
 * {@link SimAgentEntity}；本类只留野兽自己的物种 / 状态字段。</p>
 */
public abstract class CreatureEntity extends SimAgentEntity {
    private SimControl.Point previousIntent;

    void followIntent(Creature source, SimControl.Point goal) {
        if (goal == previousIntent) return;
        previousIntent = goal;
        setStateName(source.state.name());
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
