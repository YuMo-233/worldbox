package com.yumo233.worldbox.entity;

import org.jetbrains.annotations.Nullable;

import com.yumo233.worldbox.sim.ResidentDuty;
import com.yumo233.worldbox.sim.ResidentNameplate;
import com.yumo233.worldbox.sim.behaviour.SimPathFollower;
import com.yumo233.worldbox.sim.behaviour.SimPathGrid;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.Level;

/**
 * 居民实体的公共父类（Item 110 B1）。
 *
 * <p>为什么是 {@code PathfinderMob} 而不是继承原版 {@code Zombie}：Java 单继承，僵尸 / 骷髅 / 人类
 * 要共用一个抽象父类，只能从 {@code PathfinderMob} 这一层起。原版僵尸的 AI（{@code ZombieAttackGoal}、
 * 晒太阳着火、村民转化）本来也不是居民要的——居民的 AI 由模拟层下指令、我们自己写（B2 起），
 * 所以这里<b>一个原版 goal 都不注册</b>，见 {@link #registerGoals()}。</p>
 *
 * <p>四个字段是「模拟名册 ↔ 实体」的对账键：{@code residentId} 是模拟层
 * {@code Resident.id}，{@code cityId} 是 {@code Resident.cityId}，{@code duty} 是
 * {@code ResidentDuty}，{@code raceKey} 是种族表 {@link RaceProfile} 的键。四个都走
 * {@code SynchedEntityData} 同步、都落 NBT，所以 {@code /data get entity} 能直接读出来，
 * 重启存档也不会丢。</p>
 *
 * <p>B1 不挂任何 goal，实体召唤后只会原地站着（重力 / 碰撞还是原版的）；移动、寻路、战斗是 B2。</p>
 *
 * <p>「追模拟坐标 + 摆腿 + 转身」这套写法与野兽完全一样，已经上提到
 * {@link SimAgentEntity}；本类只留居民自己的名册 / 职责 / 种族字段。
 * 真正让居民动起来的是 {@link ResidentEntityService} 每轮把模拟坐标经
 * {@link SimAgentEntity#setSimTarget} 下发进来（之前它只补生成、从不摆已在场的人，
 * 于是居民生成后永远站着——那是「居民站桩」的根因）。</p>
 */
public abstract class AbstractResident extends SimAgentEntity implements SimAgentTarget {

    public static final String TAG_RESIDENT_ID = "residentId";
    public static final String TAG_CITY_ID = "cityId";
    public static final String TAG_DUTY = "duty";
    public static final String TAG_RACE_KEY = "raceKey";
    public static final String TAG_OWNER_UUID = "ownerUuid";
    /** 居民名（{@code ResidentNames.name(...)} 生成的确定性中文名）；空串表示没起名，回退原版名字。 */
    public static final String TAG_RESIDENT_NAME = "residentName";

    private static final EntityDataAccessor<Integer> DATA_RESIDENT_ID =
            SynchedEntityData.defineId(AbstractResident.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Integer> DATA_CITY_ID =
            SynchedEntityData.defineId(AbstractResident.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<String> DATA_DUTY =
            SynchedEntityData.defineId(AbstractResident.class, EntityDataSerializers.STRING);
    private static final EntityDataAccessor<String> DATA_RACE_KEY =
            SynchedEntityData.defineId(AbstractResident.class, EntityDataSerializers.STRING);
    private static final EntityDataAccessor<String> DATA_OWNER_UUID =
            SynchedEntityData.defineId(AbstractResident.class, EntityDataSerializers.STRING);
    private static final EntityDataAccessor<String> DATA_RESIDENT_NAME =
            SynchedEntityData.defineId(AbstractResident.class, EntityDataSerializers.STRING);

    protected AbstractResident(EntityType<? extends AbstractResident> type, Level level) {
        super(type, level);
        // 居民是模拟名册的一等公民，不能因为离玩家远就被原版 despawn 掉；
        // 回收只归模拟层（B4 的活跃集），不归原版的 removeWhenFarAway。
        this.setPersistenceRequired();
        this.materializeBaseAttributes();
    }

    /**
     * 把基础属性实例化出来，让 {@code /data get entity} 的 {@code attributes} 列表非空。
     *
     * <p>{@code AttributeMap} 的属性实例是<b>懒建</b>的：{@code getValue(...)} 在实例不存在时
     * 直接查 {@code AttributeSupplier}，不会在 map 里留实例；而 {@code AttributeMap#save()}
     * 只写已经建出来的实例。所以不显式建一次的话，{@code data get} 会看到
     * {@code attributes: []}（2026-12-08 实测），玩家和门禁都读不到 {@code max_health} 的基准值。</p>
     *
     * <p>数值仍然全部来自 {@link ResidentAttributes} 注册的 supplier，这里只是「读一次」，
     * 不写任何数字。</p>
     */
    private void materializeBaseAttributes() {
        this.getAttributes().getInstance(Attributes.MAX_HEALTH);
        this.getAttributes().getInstance(Attributes.MOVEMENT_SPEED);
        this.getAttributes().getInstance(Attributes.ATTACK_DAMAGE);
    }

    /**
     * 注册居民行为层（ADR 0023，A3）。
     *
     * <p>只挂一个自定义 {@link ResidentBehaviourGoal}：它每 4 tick 抽一条行为（随机移动 / 回家 / 求职 /
     * 进食 / 逃命），两次决策之间做 IDLE 防站桩（低频位移 + 随机转身）。不挂任何原版 {@code Zombie} /
     * {@code Villager} 的 goal——居民的 AI 由模拟层下指令、我们自己写。</p>
     *
     * <p>注意：{@code Mob} 的构造器会在字段初始化之前调到这里，所以 goal 的构造器不许读本类字段；
     * {@link ResidentBehaviourGoal} 只存 {@code this} 引用，字段都在 {@code tick()} 里才读。</p>
     */
    @Override
    protected void registerGoals() {
        this.goalSelector.addGoal(0, new ResidentBehaviourGoal(this));
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
        super.defineSynchedData(builder);
        builder.define(DATA_RESIDENT_ID, 0);
        builder.define(DATA_CITY_ID, 0);
        builder.define(DATA_DUTY, ResidentDuty.CITIZEN.name());
        builder.define(DATA_RACE_KEY, "");
        builder.define(DATA_OWNER_UUID, "");
        builder.define(DATA_RESIDENT_NAME, "");
    }

    @Override
    public void readAdditionalSaveData(CompoundTag tag) {
        super.readAdditionalSaveData(tag);
        // 原版 Mob.readAdditionalSaveData 会按 "PersistenceRequired" 覆盖构造函数里设的 true，
        // 而 /summon 的 NBT 通常不带这个键 → 默认 false。居民的死活归模拟层管（B4 活跃集），
        // 不能被原版距离 despawn 悄悄回收，所以读档后无条件重新钉住。
        this.setPersistenceRequired();
        this.setResidentId(tag.getInt(TAG_RESIDENT_ID));
        this.setCityId(tag.getInt(TAG_CITY_ID));
        this.setDuty(parseDuty(tag.getString(TAG_DUTY)));
        // 老档没有 raceKey 时保留子类构造器写进去的默认值，别写成空串。
        if (tag.contains(TAG_RACE_KEY)) {
            this.setRaceKey(tag.getString(TAG_RACE_KEY));
        }
        if (tag.contains(TAG_OWNER_UUID)) {
            this.setOwnerUuid(tag.getString(TAG_OWNER_UUID));
        }
        this.setResidentName(tag.getString(TAG_RESIDENT_NAME));
    }

    @Override
    public void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        tag.putInt(TAG_RESIDENT_ID, this.getResidentId());
        tag.putInt(TAG_CITY_ID, this.getCityId());
        tag.putString(TAG_DUTY, this.getDuty().name());
        tag.putString(TAG_RACE_KEY, this.getRaceKey());
        tag.putString(TAG_OWNER_UUID, this.getOwnerUuid());
        tag.putString(TAG_RESIDENT_NAME, this.getResidentName());
    }

    // ---------------------------------------------------------------- 字段

    public int getResidentId() {
        return this.entityData.get(DATA_RESIDENT_ID);
    }

    public void setResidentId(int residentId) {
        this.entityData.set(DATA_RESIDENT_ID, residentId);
    }

    public int getCityId() {
        return this.entityData.get(DATA_CITY_ID);
    }

    public void setCityId(int cityId) {
        this.entityData.set(DATA_CITY_ID, cityId);
    }

    public ResidentDuty getDuty() {
        return parseDuty(this.entityData.get(DATA_DUTY));
    }

    public void setDuty(ResidentDuty duty) {
        this.entityData.set(DATA_DUTY, (duty == null ? ResidentDuty.CITIZEN : duty).name());
    }

    public String getRaceKey() {
        return this.entityData.get(DATA_RACE_KEY);
    }

    public void setRaceKey(String raceKey) {
        this.entityData.set(DATA_RACE_KEY, raceKey == null ? "" : raceKey);
    }

    /** 居民名；空串表示没起名（老档 / 未走命名路径的召唤），显示时回退到原版名字。 */
    public String getResidentName() {
        return this.entityData.get(DATA_RESIDENT_NAME);
    }

    public void setResidentName(String residentName) {
        this.entityData.set(DATA_RESIDENT_NAME, residentName == null ? "" : residentName);
    }

    /**
     * 显示名：居民名非空就用它，否则回退到 {@code super.getName()}。
     *
     * <p>只覆写 {@code getName()}、不碰 {@code setCustomName}：自定义名是玩家可改的显示名，会污染存档
     * （见 {@code docs/reports/item110-real-entities-plan.md}）；居民名是模拟层生成、跟着实体同步的字段。</p>
     */
    @Override
    public Component getName() {
        return ResidentNameplate.hasName(this.getResidentName())
                ? Component.literal(this.getResidentName())
                : super.getName();
    }

    /**
     * 实体层名牌开关：只有国王 / 首领该挂。
     *
     * <p>注意真正决定 {@code LivingEntityRenderer} 画不画的是渲染器自己的 {@code shouldShowName(T)}
     * （{@code LivingEntityRenderer.java} 覆写了它且完全不看本方法），所以
     * {@code ResidentMobRenderer} 也要覆写同名方法；这里保留一份是为了语义完整、防别的渲染路径回归。</p>
     */
    @Override
    public boolean shouldShowName() {
        return ResidentNameplate.shouldShowName(this.getDuty());
    }

    /** 这个居民的外形 / 属性表项；未知键落回人类（{@link RaceProfile#byKey(String)}）。 */
    public RaceProfile getRaceProfile() {
        return RaceProfile.byKey(this.getRaceKey());
    }

    /**
     * 所属人类王国的主人 UUID（36 位字符串，空串 = 没有）。<b>只给客户端查皮肤用</b>，
     * 服务端逻辑一律不看它。
     *
     * <p>{@code PlayerSkin} 是 {@code @OnlyIn(Dist.CLIENT)}，服务端拿不到皮肤；服务端只把这个 UUID
     * 同步下去，由渲染层拿它去 {@code SkinManager} 换贴图（G211-7）。离线 UUID 查不到正版皮肤时
     * 渲染层落原版默认皮，这是预期行为，不是失败。</p>
     */
    public String getOwnerUuid() {
        return this.entityData.get(DATA_OWNER_UUID);
    }

    public void setOwnerUuid(String ownerUuid) {
        this.entityData.set(DATA_OWNER_UUID, ownerUuid == null ? "" : ownerUuid);
    }

    /** 一行诊断文本，给 {@code /worldbox residents list} 和日志用。 */
    public String describe() {
        return "#" + this.getResidentId()
                + " " + (this.getRaceKey().isEmpty() ? "?" : this.getRaceKey())
                + " 城" + this.getCityId()
                + " " + this.getDuty().name()
                + " @" + String.format(java.util.Locale.ROOT, "%.1f,%.1f,%.1f",
                        this.getX(), this.getY(), this.getZ());
    }

    /** 手改档里写了未知职业名时落回 {@link ResidentDuty#CITIZEN}，不让整个存档读崩。 */
    private static ResidentDuty parseDuty(@Nullable String name) {
        if (name == null || name.isEmpty()) {
            return ResidentDuty.CITIZEN;
        }
        try {
            return ResidentDuty.valueOf(name);
        } catch (IllegalArgumentException ignored) {
            return ResidentDuty.CITIZEN;
        }
    }

    /** 行为层是否正握着位移目标：{@code setSimDestination} 置位、{@code clearSimDestination} 清零。 */
    private boolean behaviourDriving;
    // ---- 目标 setter（ADR 0025）：位置 / 朝向 / 走路动画由 SimAgentEntity 唯一负责 ----
    //
    // 本类只留一层转接：行为层经 SimAgentTarget 说「去哪、朝哪」，具体怎么推进由基类
    // 按位移连续逼近。原先的 BASE_BLOCKS_PER_TICK / follower / applySimTransform
    // 那套过渡实现已随基类落地删除。

    @Override
    public void setSimDestination(double x, double z,
                                  java.util.List<SimPathGrid.Point> path, double speed) {
        // 基类只吃单个目标点，自己按位移连续逼近；路径点序列（网格 A*）留在模拟层。
        this.behaviourDriving = true;
        this.setSimTarget(x, z);
    }

    @Override
    public void setSimFacing(float yaw) {
        // 目标点就设在脚下：位移为 0，基类只会转身，不挪窝。
        this.setSimTarget(this.getX(), this.getZ(), yaw);
    }

    @Override
    public boolean hasSimTask() {
        return this.hasSimTarget();
    }

    @Override
    public void clearSimDestination() {
        // 基类用 NaN 表示「没有目标」（hasSimTarget 判的就是这个）。
        this.behaviourDriving = false;
        this.setSimTarget(Double.NaN, Double.NaN);
    }

    /**
     * 模拟层兜底：行为层没握位移目标时，才把放置点写进去。
     *
     * <p>行为层每几个 tick 给一次目的地，模拟层每 {@code SCAN_INTERVAL_TICKS} 用确定性放置点
     * （{@code ResidentPlacement.x/.z}，同一个城同一个人永远是同一个点）往回拽；两边写同一个
     * sim 目标字段，谁后写谁赢。让模拟层无条件写，真机上就是每 20 tick 把人拽回原地，走路永远
     * 走不到三步。</p>
     *
     * <p>归行为层，模拟层只在它闲着（没给点、没给路径）时兜底：城搬了、人掉队了、行为层这轮
     * 没决策，还得靠放置点把人收回城里。</p>
     */
    public void setFallbackTargetIfIdle(double x, double z) {
        if (this.behaviourDriving) {
            return;
        }
        this.setSimTarget(x, z);
    }

    /**
     * 死亡守卫：死后不再追模拟坐标。
     *
     * <p>死亡时 {@code LivingEntity.isImmobile()} 就是 {@code isDeadOrDying()}，于是
     * {@code LivingEntity.aiStep()} 走 {@code isImmobile} 那一支、根本不调 {@code serverAiStep()}，
     * {@code goalSelector} 也不 tick：行为层 goal 的 {@code canContinueToUse()} 不会被问、
     * {@code stop()} 不会被调，模拟层目标不会被清。不在这里拦，尸体就会顺着剩余目标每 tick
     * 被 {@code setPos} 挪一段、腿也继续摆。</p>
     *
     * <p>拦在 {@code applySimTransform} 而没拦整个 {@code aiStep}：原版物理照旧跑，
     * 尸体该掉就掉，只停掉「追模拟目标」这一件事。</p>
     *
     * <p>离地守卫：基类落位会把 Y 直接贴到地形高度（{@code MOTION_BLOCKING_NO_LEAVES}），
     * 不管实体是高是低。居民一旦在空中还有目标，就会被每 tick 拉回地面、垂直运动被吃干净，
     * 格石摔下来也不掉血。所以离地时不下发位置，落地再续。</p>
     */
    @Override
    public void applySimTransform(double tx, double tz, float targetYaw, float partialTick) {
        if (this.isDeadOrDying()) {
            return;
        }
        if (!this.onGround()) {
            return;
        }
        super.applySimTransform(tx, tz, targetYaw, partialTick);
    }
}
