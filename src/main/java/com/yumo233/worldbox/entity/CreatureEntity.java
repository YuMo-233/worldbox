package com.yumo233.worldbox.entity;

import com.yumo233.worldbox.sim.CreatureSpecies;
import com.yumo233.worldbox.sim.CreatureState;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.Heightmap;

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
 */
public abstract class CreatureEntity extends PathfinderMob {

    public static final String TAG_CREATURE_ID = "creatureId";
    public static final String TAG_SPECIES_KEY = "speciesKey";
    public static final String TAG_CREATURE_STATE = "creatureState";

    private static final EntityDataAccessor<Integer> DATA_CREATURE_ID =
            SynchedEntityData.defineId(CreatureEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<String> DATA_SPECIES_KEY =
            SynchedEntityData.defineId(CreatureEntity.class, EntityDataSerializers.STRING);
    private static final EntityDataAccessor<String> DATA_STATE =
            SynchedEntityData.defineId(CreatureEntity.class, EntityDataSerializers.STRING);

    /** 每 tick 朝模拟坐标最多挪这么多格（约 6 格/秒）。够跟上模拟层的游走，又不至于瞬移。 */
    public static final double MAX_STEP_PER_TICK = 0.3d;

    /**
     * 与模拟坐标差超过这个距离就直接硬摆过去。
     *
     * <p>出现这种情况只有两种：刚生成，或者被回收后又走回半径边上重新生成。让它慢慢走过去
     * 会看到一头野兽横穿半个视野，不如直接落位。</p>
     */
    public static final double SNAP_DISTANCE = 8.0d;

    /** 模拟层给的目标坐标；{@link Double#NaN} 表示还没被摆过。 */
    private double simTargetX = Double.NaN;
    private double simTargetZ = Double.NaN;

    protected CreatureEntity(EntityType<? extends CreatureEntity> type, Level level) {
        super(type, level);
        // 野兽的存活归模拟层管：回收只归 CreatureEntityService，不能跟着原版距离 despawn 悄悄消失，
        // 否则画面和野兽表会长期对不上。
        this.setPersistenceRequired();
        this.materializeBaseAttributes();
    }

    /**
     * 每 tick 先朝模拟坐标迈一步，再交给原版。
     *
     * <p><b>为什么必须在这里迈、而不是在外面 moveTo</b>：原版 {@code LivingEntity.travel} 结尾调
     * {@code calculateEntityAnimation}，它取的是 {@code getX() - xo} 当作「这一 tick 走了多远」，
     * 再喂给 {@code walkAnimation}。而 {@code xo} 只有 {@code setOldPosAndRot()} 会写，
     * 偏偏 {@code moveTo(...)} 内部就调了它 —— 所以从外面 {@code moveTo} 摆位，
     * {@code x - xo} 恒为 0，四条腿永远站着。</p>
     *
     * <p>反过来 {@code baseTick} 并不刷新 {@code xo}，所以这里得自己把它对齐到「本 tick 开始时的位置」，
     * 位置差才是干净的「这一 tick 真的走了多远」。</p>
     *
     * <p>位置权威仍在模拟层：这里只是<b>追</b>模拟层给的目标，追到了就停。</p>
     */
    @Override
    public void aiStep() {
        this.setOldPosAndRot();
        this.stepTowardSimTarget();
        super.aiStep();
    }

    /** 模拟层下发的目标坐标（来自 {@code CreatureLedger}，一步都不改）。 */
    public void setSimTarget(double x, double z) {
        this.simTargetX = x;
        this.simTargetZ = z;
    }

    public boolean hasSimTarget() {
        return !Double.isNaN(this.simTargetX);
    }

    /**
     * 朝目标迈一小步；差得太远就直接落位。竖直方向永远贴地（野兽不飞、不游泳）。
     *
     * <p>落位走 {@link #moveTo}，迈步走 {@link #setPos} —— 两者都不推进动量，
     * 因为位置完全由模拟层决定，留一点残余动量反而会让画面和模拟层错位。</p>
     */
    private void stepTowardSimTarget() {
        if (!this.hasSimTarget()) {
            return;
        }
        double dx = this.simTargetX - this.getX();
        double dz = this.simTargetZ - this.getZ();
        double dist = Math.sqrt(dx * dx + dz * dz);
        if (dist < 1.0e-4d) {
            return;
        }
        double nx;
        double nz;
        if (dist > SNAP_DISTANCE) {
            nx = this.simTargetX;
            nz = this.simTargetZ;
        } else {
            double step = Math.min(dist, MAX_STEP_PER_TICK);
            nx = this.getX() + dx / dist * step;
            nz = this.getZ() + dz / dist * step;
        }
        int bx = Mth.floor(nx);
        int bz = Mth.floor(nz);
        int by = this.level().getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, bx, bz);
        double ny = Math.max(by, this.level().getMinBuildHeight() + 1);
        if (dist > SNAP_DISTANCE) {
            this.moveTo(nx, ny, nz, this.getYRot(), this.getXRot());
        } else {
            this.setPos(nx, ny, nz);
        }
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

    /** 故意留空：行为由模拟层下指令，不注册原版 goal。 */
    @Override
    protected void registerGoals() {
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
