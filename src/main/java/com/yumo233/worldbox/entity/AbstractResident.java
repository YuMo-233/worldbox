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

    // ---- 目标 setter 与跟随（ADR 0025；SimAgentEntity 落地后整段删掉、改继承）----

    /** 走路基准速度（格 / tick）：1.2 m/s ≈ 0.06 格/tick；行为层传的是倍率。 */
    private static final double BASE_BLOCKS_PER_TICK = 0.06d;

    /** 沿路径推进的位置产出点；{@code null} = 没任务。 */
    @Nullable
    private SimPathFollower follower;
    /** 行为层想要的朝向；{@code null} = 没指定，静止时保持上一帧朝向。 */
    @Nullable
    private Float desiredYaw;

    @Override
    public void setSimDestination(double x, double z,
                                  java.util.List<SimPathGrid.Point> path, double speed) {
        java.util.List<SimPathGrid.Point> points;
        if (path.size() <= 1) {
            // 空路径（IDLE 微动）或「已经在目标格里」：走两点直线，不建搜索结构
            // （ADR 0025 决定第 2 条）。也顺手把终点落到精确坐标，而不是格心。
            points = SimPathFollower.straightLine(this.getX(), this.getZ(), x, z);
        } else {
            // 网格路径的首点是出发格的格心，先把「实体此刻的精确位置」接上去，
            // 免得第一拍被拽回格心（ADR 0025 决定第 1 条：连续推进、不瞬移）。
            points = new java.util.ArrayList<>(path.size() + 1);
            points.add(new SimPathGrid.Point(this.getX(), this.getZ()));
            points.addAll(path);
        }
        this.follower = new SimPathFollower(points, BASE_BLOCKS_PER_TICK * speed);
    }

    @Override
    public void setSimFacing(float yaw) {
        this.desiredYaw = yaw;
    }

    @Override
    public boolean hasSimTask() {
        return this.follower != null && !this.follower.done();
    }

    @Override
    public void clearSimDestination() {
        this.follower = null;
    }

    /** 每个服务端 tick 把模拟层算出的位置推给 {@link #applySimTransform}。 */
    @Override
    public void aiStep() {
        super.aiStep();
        if (this.level().isClientSide()) {
            return;
        }
        // 死后模拟层必须收手：不再 setPos、不推进路径、不喂走路动画、不转朝向。
        // 死亡时 LivingEntity.isImmobile() 就是 isDeadOrDying()，于是 LivingEntity.aiStep() 走
        // isImmobile 那一支、根本不调 serverAiStep()，goalSelector 也不 tick：行为层 goal 的
        // canContinueToUse() 不会被问、stop() 不会被调，follower 不会被清。不在这里拦，尸体就会
        // 顺着剩余路径每 tick 被 setPos 挪一段、腿也继续摆。
        if (this.isDeadOrDying()) {
            return;
        }
        boolean walking = this.follower != null && !this.follower.done();
        // 朝向可以脱离位移单独生效：IDLE 关掉微动、只留转身时走这条
        // （ADR 0023「转身仍可用，即使位移关掉」）。既没位移也没朝向就什么都不做。
        if (!walking && this.desiredYaw == null) {
            return;
        }
        // 过渡实现用 setPos 硬摆位置，会把垂直下落一起吃掉（摔落测试踩到：空中每 tick 被摆回原 Y，
        // 掉 4 格就冻住）。所以离地时不跟随、也不推进路径，等落地再续；空中只保留朝向。
        // 真正的 SimAgentEntity 按位移推进、不瞬移，不会有这个问题，这段随过渡实现一起删。
        boolean airborne = walking && !this.onGround();
        if (walking && !airborne) {
            this.follower.tick();
        }
        boolean follow = walking && !airborne;
        this.applySimTransform(follow ? this.follower.x() : this.getX(),
                follow ? this.follower.z() : this.getZ(),
                this.desiredYaw == null ? this.getYRot() : this.desiredYaw, 1.0f);
    }

    /**
     * 把实体推到模拟层给的位置并转身（ADR 0025 决定第 1 条）。
     *
     * <p><b>只做三件事</b>：推进位置、喂走路动画、按移动方向设 yaw。不选目标、不算路径、
     * 不读世界状态、不掷随机数。</p>
     *
     * <p>这是 {@code SimAgentEntity} 落地前的过渡实现：签名与语义照 ADR 0025 写死，
     * 基类合入后删掉本方法、改为继承，行为层与模拟层都不用改。</p>
     *
     * @param tx          模拟层给的目标 x
     * @param tz          模拟层给的目标 z
     * @param targetYaw   模拟层给的目标朝向；静止时传上一帧朝向，保持不抖
     * @param partialTick 插值用
     */
    protected void applySimTransform(double tx, double tz, float targetYaw, float partialTick) {
        double fromX = this.getX();
        double fromZ = this.getZ();
        double dx = tx - fromX;
        double dz = tz - fromZ;
        double dist = Math.sqrt(dx * dx + dz * dz);

        if (dist > 1e-6d) {
            this.setPos(tx, this.getY(), tz);
            // 有位移：朝向位移方向（MC yaw：0 = +Z，-90 = +X），归一到 [-180, 180)。
            this.setYRot(net.minecraft.util.Mth.wrapDegrees(
                    (float) (Math.atan2(dz, dx) * 180.0d / Math.PI) - 90.0f));
        } else {
            // 静止：用模拟层给的朝向（IDLE 随机转身走这条），不归零、不抖。
            this.setYRot(net.minecraft.util.Mth.wrapDegrees(targetYaw));
        }
        this.setYHeadRot(this.getYRot());
        this.yBodyRot = this.getYRot();
        // 喂走路动画：没位移就归零，别原地蹬腿。
        this.walkAnimation.update(dist > 1e-6d ? (float) (dist * 20.0d) : 0.0f, partialTick);
    }
}
