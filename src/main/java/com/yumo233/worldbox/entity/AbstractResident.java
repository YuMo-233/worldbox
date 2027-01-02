package com.yumo233.worldbox.entity;

import org.jetbrains.annotations.Nullable;

import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sandbox.SandboxParams;
import com.yumo233.worldbox.sim.ResidentActivity;
import com.yumo233.worldbox.sim.ResidentAppearance;
import com.yumo233.worldbox.sim.ResidentDuty;
import com.yumo233.worldbox.sim.ResidentJob;
import com.yumo233.worldbox.sim.ResidentNameplate;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimHost;

import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.navigation.GroundPathNavigation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.Unbreakable;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** 模拟名册中的居民。近景行为持有目的地时，名册位置只作后备。 */
public abstract class AbstractResident extends SimAgentEntity implements SimAgentTarget {
    private static final String GUARD_ISSUED = "worldbox_guard_issued";
    private static final int CIVIC_BORDER_PAUSE_TICKS = SimControl.TRIAL_HOUR_TICKS;
    private static final int CIVIC_BORDER_REJECTION_GAP = 6;
    private Vec3 lastGrounded;
    private boolean lostFooting;
    private BlockPos civicBorderCell;
    private int civicBorderSince;
    private int civicBorderLast;

    @Override
    public void move(MoverType type, Vec3 movement) {
        if (level() instanceof ServerLevel level && SandboxDimension.isSandbox(level)) {
            var bounds = getBoundingBox();
            if (EntityActivation.withinBoard(bounds)) {
                int size = SandboxParams.get().size();
                double dx = Mth.clamp(movement.x, -bounds.minX, size - bounds.maxX);
                double dz = Mth.clamp(movement.z, -bounds.minZ, size - bounds.maxZ);
                if (dx != movement.x || dz != movement.z) movement = new Vec3(dx, movement.y, dz);
            }
            if (type == MoverType.SELF && (movement.x != 0 || movement.z != 0)
                    && !isPassenger() && hurtTime == 0 && !steppingOffHeat()
                    && !(behaviourDriving && hasSimTarget() && travelActivity == ResidentActivity.FLEEING)) {
                movement = limitCivicStep(level, movement);
            }
        }
        super.move(type, movement);
    }

    private Vec3 limitCivicStep(ServerLevel level, Vec3 movement) {
        int x = Mth.floor(getX()), z = Mth.floor(getZ());
        int nextX = Mth.floor(getX() + movement.x), nextZ = Mth.floor(getZ() + movement.z);
        if (x == nextX && z == nextZ) return movement;
        SimControl sim = SimHost.peek(level.getServer());
        var job = sim == null ? null : sim.civic().worker(getResidentId());
        var mealCity = job == null && sim != null && behaviour != null && behaviour.seekingMeal()
                ? sim.city(getCityId()) : null;
        if (job == null && mealCity == null) return movement;
        int owner = job == null ? mealCity.polityId : job.owner;

        // 碰墙时原版可能只沿一个轴滑动，因此也要检查单轴落脚。
        boolean xOpen = civicAxisOpen(sim, owner, x, z, nextX, z);
        boolean zOpen = civicAxisOpen(sim, owner, x, z, x, nextZ);
        if (xOpen && zOpen && (x == nextX || z == nextZ
                || civicDiagonalOpen(sim, owner, x, z, nextX, nextZ))) return movement;

        if (civicFoot != null) {
            BlockPos cell = blockPosition();
            if (!cell.equals(civicBorderCell) || tickCount - civicBorderLast > CIVIC_BORDER_REJECTION_GAP) {
                civicBorderCell = cell;
                civicBorderSince = tickCount;
            }
            civicBorderLast = tickCount;
        }
        if (xOpen && (!zOpen || Math.abs(movement.x) >= Math.abs(movement.z))) {
            return new Vec3(movement.x, movement.y, 0);
        }
        return new Vec3(0, movement.y, zOpen ? movement.z : 0);
    }

    private static boolean civicDiagonalOpen(SimControl sim, int owner, int x, int z, int endX, int endZ) {
        // 两轴都跨格时，先动的轴可能被地形截短，另一轴从该格继续滑动。
        int dx = Integer.compare(endX, x), dz = Integer.compare(endZ, z);
        for (int column = x + dx; column != endX + dx; column += dx) {
            if (!civicAxisOpen(sim, owner, column, z, column, endZ)) return false;
        }
        for (int row = z + dz; row != endZ + dz; row += dz) {
            if (!civicAxisOpen(sim, owner, x, row, endX, row)) return false;
        }
        return true;
    }

    private static boolean civicAxisOpen(SimControl sim, int owner, int x, int z, int endX, int endZ) {
        int dx = Integer.compare(endX, x), dz = Integer.compare(endZ, z);
        while (x != endX || z != endZ) {
            int nextX = x + dx, nextZ = z + dz;
            if (sim.entersForeignProtection(owner, x, z, nextX, nextZ)) return false;
            x = nextX;
            z = nextZ;
        }
        return true;
    }

    @Override
    protected void settlePosition() {
        if (!(level() instanceof ServerLevel level) || !SandboxDimension.isSandbox(level) || isPassenger()) return;
        if (!EntityActivation.withinBoard(getBoundingBox()) || getY() < level.getMinBuildHeight()
                || (fallDistance > 3.0f && EntityActivation.overVoid(level, getBoundingBox()))) {
            if (CivicPresence.assigned(level, getResidentId())) {
                // 工单工人的落点由在途记录恢复，防止坠落直接跳过回仓路程。
                lostFooting = true;
                discard();
                return;
            }
            EntityActivation activation = new EntityActivation(level, null);
            var landing = lastGrounded == null ? null
                    : activation.resume(this, lastGrounded.x, lastGrounded.y, lastGrounded.z);
            if (landing == null) landing = activation.residentLanding(this, getX(), getZ(), true);
            if (landing == null) {
                lostFooting = true;
                discard();
                return;
            }
            clearConstructionDestination();
            endTrip();
            setPos(landing.x(), landing.y(), landing.z());
            setDeltaMovement(Vec3.ZERO);
            fallDistance = 0.0f;
        }
        if (onGround()) lastGrounded = position();
    }

    boolean lostFooting() { return lostFooting; }

    // 仅短时动作使用实体事件，未旁观的客户端无需补播。
    private static final int MEAL_TICKS = 28;
    private static final byte MEAL = -61, WORK = -62, HOE = -64, BUILD = -65, CHOP = -66, MINE = -67;
    private int mealStart = -100, workStart = -100;
    private ResidentActivity workAction = ResidentActivity.UNKNOWN;

    static final class WorkEvent {
        private WorkEvent() {}

        static byte encode(@Nullable ResidentActivity civic, boolean onSite, int held) {
            if (civic != null) return switch (civic) {
                case FARMING -> HOE;
                case WOODCUTTING -> CHOP;
                case MINING -> MINE;
                default -> WORK;
            };
            if (!onSite) return WORK;
            // 采集与施工共用工地脚位。收工时手持槽会被清空，发事件时就要区分工具。
            return switch (held) {
                case -1 -> CHOP;
                case -2 -> MINE;
                default -> BUILD;
            };
        }

        @Nullable static ResidentActivity decode(byte event) {
            return switch (event) {
                case HOE -> ResidentActivity.FARMING;
                case BUILD -> ResidentActivity.BUILDING;
                case CHOP -> ResidentActivity.WOODCUTTING;
                case MINE -> ResidentActivity.MINING;
                case WORK -> ResidentActivity.UNKNOWN;
                default -> null;
            };
        }
    }

    void gesture(boolean eating) {
        byte event = eating ? MEAL : WorkEvent.encode(onCivicDuty() ? civicActivity : null,
                onSiteDuty(), entityData.get(DATA_CONSTRUCTION_BLOCK));
        handleEntityEvent(event);
        level().broadcastEntityEvent(this, event);
    }

    @Override public void handleEntityEvent(byte event) {
        if (event == MEAL) {
            mealStart = tickCount;
            workStart = -100;
            return;
        }
        var action = WorkEvent.decode(event);
        if (action == null) {
            super.handleEntityEvent(event);
            return;
        }
        workStart = tickCount;
        mealStart = -100;
        workAction = action;
    }

    public ResidentActivity workAction() { return workAction; }
    public float mealAge(float age) { return age - mealStart; }
    public float workAge(float age) { return age - workStart; }

    public static final String TAG_RESIDENT_ID = "residentId";
    public static final String TAG_CITY_ID = "cityId";
    public static final String TAG_DUTY = "duty";
    public static final String TAG_RACE_KEY = "raceKey";
    public static final String TAG_OWNER_UUID = "ownerUuid";
    private static final String TAG_APPEARANCE = "appearance";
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
    private static final EntityDataAccessor<Integer> DATA_OUTFIT =
            SynchedEntityData.defineId(AbstractResident.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Integer> DATA_APPEARANCE =
            SynchedEntityData.defineId(AbstractResident.class, EntityDataSerializers.INT);
    /** 短时施工状态，只同步给客户端渲染，不写入居民存档或模拟库存。 */
    private static final EntityDataAccessor<Integer> DATA_CONSTRUCTION_BLOCK =
            SynchedEntityData.defineId(AbstractResident.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Byte> DATA_ACTIVITY =
            SynchedEntityData.defineId(AbstractResident.class, EntityDataSerializers.BYTE);

    protected AbstractResident(EntityType<? extends AbstractResident> type, Level level) {
        super(type, level);
        if (getNavigation() instanceof GroundPathNavigation ground) ground.setCanOpenDoors(true);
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


    ResidentBehaviourGoal behaviourGoal() { return behaviour; }

    /**
     * 注册居民行为层（ADR 0023，A3）。
     *
     * <p>{@link ResidentBehaviourGoal} 负责日常行为。居民通过原版木门目标出入住宅和工位。</p>
     *
     * <p>注意：{@code Mob} 的构造器会在字段初始化之前调到这里，所以 goal 的构造器不许读本类字段；
     * {@link ResidentBehaviourGoal} 只存 {@code this} 引用，字段都在 {@code tick()} 里才读。</p>
     */
    @Override
    protected void registerGoals() {
        behaviour = new ResidentBehaviourGoal(this);
        this.goalSelector.addGoal(0, behaviour);
    }

    private BlockPos residentOpenedDoor;

    /** 路线结束后仍逐刻检查门口，等身体完全离开再关门。 */
    private void tickWoodenDoor() {
        BlockPos approaching = approachingDoor();
        if (residentOpenedDoor != null && !residentOpenedDoor.equals(approaching)) {
            var door = residentOpenedDoor;
            var doorway = new AABB(door).expandTowards(0, 1, 0).inflate(0.08, 0, 0.08);
            if (getBoundingBox().intersects(doorway) || !level().getEntitiesOfClass(
                    LivingEntity.class, doorway, entity -> entity.isAlive() && !entity.isSpectator()).isEmpty()) return;
            setDoorOpen(door, false);
            residentOpenedDoor = null;
        }
        if (approaching != null && setDoorOpen(approaching, true)) residentOpenedDoor = approaching;
    }

    private boolean setDoorOpen(BlockPos door, boolean open) {
        var state = level().getBlockState(door);
        if (!(state.getBlock() instanceof DoorBlock block) || !DoorBlock.isWoodenDoor(state)
                || state.getValue(DoorBlock.POWERED) || state.getValue(DoorBlock.OPEN) == open) return false;
        block.setOpen(this, level(), state, door, open);
        return true;
    }

    @Nullable
    private BlockPos approachingDoor() {
        var path = getNavigation().getPath();
        if (path == null || path.isDone()) return null;
        int next = path.getNextNodeIndex();
        for (int i = next; i < Math.min(next + 2, path.getNodeCount()); i++) {
            var node = path.getNode(i);
            var pos = new BlockPos(node.x, node.y, node.z);
            if (distanceToSqr(node.x + 0.5, getY(), node.z + 0.5) > 4) continue;
            var state = level().getBlockState(pos);
            if (!DoorBlock.isWoodenDoor(state)) continue;
            return state.getValue(DoorBlock.HALF) == DoubleBlockHalf.UPPER ? pos.below() : pos;
        }
        return null;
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
        builder.define(DATA_CONSTRUCTION_BLOCK, 0);
        builder.define(DATA_OUTFIT, 0);
        builder.define(DATA_APPEARANCE, 0);
        builder.define(DATA_ACTIVITY, (byte) ResidentActivity.RESTING.ordinal());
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
        entityData.set(DATA_APPEARANCE, tag.getInt(TAG_APPEARANCE));
        setOutfit(ResidentJob.decode(tag.getInt("job")), tag.getInt("cityTier"));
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
        tag.putInt("job", entityData.get(DATA_OUTFIT) & 255);
        tag.putInt("cityTier", getCivilizationTier());
        tag.putInt(TAG_APPEARANCE, getAppearance().packed());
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

    public ResidentAppearance getAppearance() {
        return ResidentAppearance.decode(entityData.get(DATA_APPEARANCE), getResidentId());
    }

    public void setAppearance(ResidentAppearance appearance) {
        entityData.set(DATA_APPEARANCE, appearance.packed());
    }

    public int getCityId() {
        return this.entityData.get(DATA_CITY_ID);
    }

    public void setCityId(int cityId) {
        this.entityData.set(DATA_CITY_ID, cityId);
    }

    public ResidentJob getJob() {
        return switch (getDuty()) {
            case SOLDIER -> ResidentJob.WARRIOR;
            case KING, LEADER -> ResidentJob.NONE;
            case CITIZEN -> ResidentJob.decode(entityData.get(DATA_OUTFIT) & 255);
        };
    }

    public int getCivilizationTier() { return 1 + (entityData.get(DATA_OUTFIT) >>> 8); }

    boolean isChildResident() {
        return (entityData.get(DATA_OUTFIT) & 255) == ResidentJob.CHILD.ordinal();
    }

    public void setOutfit(ResidentJob job, int tier) {
        int outfit = ((Math.clamp(tier, 1, 4) - 1) << 8) | job.ordinal();
        if (entityData.get(DATA_OUTFIT) == outfit) return;
        boolean wasChild = isChildResident();
        entityData.set(DATA_OUTFIT, outfit);
        boolean small = job == ResidentJob.CHILD;
        if (wasChild != small) {
            if (getAttribute(Attributes.SCALE) != null) {
                getAttribute(Attributes.SCALE).setBaseValue(small ? 0.62 : 1.0);
                refreshDimensions();
            }
            updateGuardKit();
        }
    }

    public ResidentDuty getDuty() {
        return parseDuty(this.entityData.get(DATA_DUTY));
    }

    public void setDuty(ResidentDuty duty) {
        this.entityData.set(DATA_DUTY, (duty == null ? ResidentDuty.CITIZEN : duty).name());
        updateGuardKit();
    }

    private void updateGuardKit() {
        if (!(level() instanceof ServerLevel)) return;
        boolean serving = getDuty() == ResidentDuty.SOLDIER && !isChildResident();
        ResidentAttributes.updateGuardTraining(this, serving);
        updateIssuedSlot(EquipmentSlot.MAINHAND, Items.IRON_SWORD, serving);
        updateIssuedSlot(EquipmentSlot.CHEST, Items.LEATHER_CHESTPLATE, serving);
    }

    private void updateIssuedSlot(EquipmentSlot slot, Item item, boolean serving) {
        ItemStack equipped = getItemBySlot(slot);
        if (serving && equipped.isEmpty()) {
            ItemStack issued = new ItemStack(item);
            CompoundTag mark = new CompoundTag();
            mark.putBoolean(GUARD_ISSUED, true);
            issued.set(DataComponents.CUSTOM_DATA, CustomData.of(mark));
            issued.set(DataComponents.UNBREAKABLE, new Unbreakable(false));
            setItemSlot(slot, issued);
            setDropChance(slot, 0.0f);
        } else if (!serving && equipped.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).contains(GUARD_ISSUED)) {
            setItemSlot(slot, ItemStack.EMPTY);
            setDropChance(slot, 0.085f);
        }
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

    /** 设置施工工人当前要拿在主手上的方块。该字段是瞬时同步状态，不会进入居民持久化数据。 */
    public void setConstructionHeldState(BlockState state) {
        this.entityData.set(DATA_CONSTRUCTION_BLOCK, state == null || state.isAir() ? 0 : Block.getId(state));
    }

    /** 清掉施工手持状态。 */
    public void clearConstructionHeldState() {
        this.entityData.set(DATA_CONSTRUCTION_BLOCK, 0);
    }

    /** 客户端渲染器使用的瞬时施工方块状态。 */
    public BlockState getConstructionHeldState() {
        return Block.stateById(Math.max(0, entityData.get(DATA_CONSTRUCTION_BLOCK)));
    }

    /** 施工道具只用于表现，正式装备仍由原版装备槽供给。 */
    @Override
    public ItemStack getMainHandItem() {
        ItemStack equipped = super.getMainHandItem();
        if (!equipped.isEmpty()) return equipped;
        int held = entityData.get(DATA_CONSTRUCTION_BLOCK);
        if (held == -1) return new ItemStack(Items.STONE_AXE);
        if (held == -2) return new ItemStack(Items.STONE_PICKAXE);
        BlockState state = getConstructionHeldState();
        return state.isAir() || state.getBlock().asItem() == net.minecraft.world.item.Items.AIR
                ? ItemStack.EMPTY : new ItemStack(state.getBlock().asItem());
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
    private boolean dailyRoutine;
    private ResidentBehaviourGoal behaviour;
    private int restingUntil;
    private boolean fleeing;
    private ResidentActivity travelActivity = ResidentActivity.WANDERING;

    private int sleepChanged = -100;
    private float sleepFrom;

    @Override
    public void onSyncedDataUpdated(EntityDataAccessor<?> key) {
        super.onSyncedDataUpdated(key);
        if (key.equals(DATA_ACTIVITY) && level().isClientSide) {
            boolean asleep = getActivity() == ResidentActivity.SLEEPING;
            if (asleep != wasSleeping) {
                sleepFrom = sleepWeight(tickCount);
                sleepChanged = tickCount;
                wasSleeping = asleep;
            }
        }
    }

    private boolean wasSleeping;

    public float sleepWeight(float age) {
        float t = Mth.clamp((age - sleepChanged) / 7F, 0F, 1F);
        return Mth.lerp(t * t * (3F - 2F * t), sleepFrom, wasSleeping ? 1F : 0F);
    }

    public ResidentActivity getActivity() {
        return ResidentActivity.decode(entityData.get(DATA_ACTIVITY));
    }

    public boolean isSeekingMeal() {
        return getActivity() == ResidentActivity.SEEKING_FOOD;
    }

    @Override
    protected void customServerAiStep() {
        super.customServerAiStep();
        tickWoodenDoor();
        FishingTrip.continueEdge(this);
        entityData.set(DATA_ACTIVITY, (byte) currentActivity().ordinal());
    }

    private ResidentActivity currentActivity() {
        if (isSleeping() || behaviour != null && behaviour.restingAtHome()) return ResidentActivity.SLEEPING;
        if (!onSiteDuty() && hasSimTask() && travelActivity == ResidentActivity.FLEEING) return ResidentActivity.FLEEING;
        if (getTarget() != null && getTarget().isAlive()) return ResidentActivity.FIGHTING;
        if (civicFoot != null) return civicActivity;
        if (!onSiteDuty() && behaviour != null && behaviour.seekingMeal()) return ResidentActivity.SEEKING_FOOD;
        if (mealAge(tickCount) < MEAL_TICKS && mealStart >= workStart) return ResidentActivity.EATING;
        if (onSiteDuty()) {
            return switch (entityData.get(DATA_CONSTRUCTION_BLOCK)) {
                case -1 -> ResidentActivity.WOODCUTTING;
                case -2 -> ResidentActivity.MINING;
                case 0 -> workAge(tickCount) < 18 ? ResidentActivity.BUILDING : ResidentActivity.WORKING;
                default -> ConstructionCrewRules.arrived(getX() - constructionFoot.getX() - 0.5,
                        getY() - constructionFoot.getY(), getZ() - constructionFoot.getZ() - 0.5)
                        ? ResidentActivity.BUILDING : ResidentActivity.CARRYING;
            };
        }
        if (level() instanceof ServerLevel level) {
            var sim = SimHost.peek(level.getServer());
            if (sim != null && sim.usesPhysicalFood()) {
                var order = sim.civic().fishingOrder(getCityId());
                if (order != null && order.worker() == getResidentId() && represents(sim.resident(order.worker()))) {
                    return ResidentActivity.FISHING;
                }
            }
        }
        ResidentActivity work = behaviour == null ? null : behaviour.workActivity();
        if (work != null) return work;
        return hasSimTask() ? travelActivity : ResidentActivity.RESTING;
    }

    void dailyRoutine(boolean enabled) { dailyRoutine = enabled; }

    void rest(int ticks) {
        restingUntil = tickCount + ticks;
        clearSimDestination();
    }

    boolean resting() { return tickCount < restingUntil; }

    boolean onSiteDuty() { return constructionFoot != null; }
    boolean onCivicDuty() { return civicFoot != null; }
    boolean fleeing() { return fleeing && hasSimTask(); }

    void holdTool(boolean axe) {
        entityData.set(DATA_CONSTRUCTION_BLOCK, axe ? -1 : -2);
    }

    private boolean behaviourDriving;
    private BlockPos constructionFoot;
    private BlockPos civicFoot;
    private ResidentActivity civicActivity;
    private int constructionInterruptedUntil;

    boolean canWorkConstruction() {
        return canWorkConstruction(false);
    }

    boolean canWorkConstruction(boolean reassigningHunt) {
        return isAlive() && !isSleeping() && !isPassenger() && hurtTime == 0
                && (behaviour == null || !behaviour.restingAtHome())
                && getDuty() == ResidentDuty.CITIZEN && getJob() != ResidentJob.CHILD && getTarget() == null
                && tickCount >= constructionInterruptedUntil && (behaviour == null || !behaviour.hasOrderedHunt())
                && !onCivicDuty() && !CivicLabour.assigned(this)
                && (reassigningHunt || !FoodOrder.busyHunter(this));
    }

    void setConstructionDestination(BlockPos feet) {
        if (!feet.equals(constructionFoot)) {
            behaviourDriving = false;
            super.endTrip();
            constructionFoot = feet.immutable();
        }
        setSimTarget(feet);
    }

    void clearConstructionDestination() {
        clearConstructionHeldState();
        if (constructionFoot != null) {
            constructionFoot = null;
            super.endTrip();
        }
    }

    void interruptConstruction() {
        clearConstructionDestination();
        constructionInterruptedUntil = tickCount + 24;
    }

    /** 与施工方块共用瞬时显示槽。货物只在客户端显示，不放入装备栏或掉落物。 */
    public enum Load { NONE, GRAIN, TIMBER, STONE, IRON, COAL, DIAMOND }
    public Load carriedLoad() {
        return switch (entityData.get(DATA_CONSTRUCTION_BLOCK)) {
            case -3 -> Load.GRAIN;
            case -4 -> Load.TIMBER;
            case -5 -> Load.STONE;
            case -6 -> Load.IRON;
            case -7 -> Load.COAL;
            case -8 -> Load.DIAMOND;
            default -> Load.NONE;
        };
    }

    void setCivicDestination(BlockPos feet, ResidentActivity activity, boolean axe, boolean usingTool, Load load) {
        if (!feet.equals(civicFoot)) {
            behaviourDriving = false;
            super.endTrip();
            civicFoot = feet.immutable();
            civicBorderCell = null;
        }
        fleeing = false;
        civicActivity = activity;
        if (load != Load.NONE) entityData.set(DATA_CONSTRUCTION_BLOCK, -2 - load.ordinal());
        else if (usingTool) holdTool(axe);
        else clearConstructionHeldState();
        boolean atFeet = Math.abs(getY() - feet.getY()) <= 0.75
                && distanceToSqr(feet.getX() + 0.5, getY(), feet.getZ() + 0.5) <= 0.42 * 0.42;
        if (!atFeet && !hasSimTarget()) setSimTarget(feet);
    }

    void clearCivicDestination() {
        if (civicFoot == null) return;
        civicFoot = null;
        civicBorderCell = null;
        clearConstructionHeldState();
        super.endTrip();
    }

    boolean civicRouteBlocked(BlockPos foot) {
        return foot.equals(civicFoot) && blockPosition().equals(civicBorderCell)
                && tickCount - civicBorderLast <= CIVIC_BORDER_REJECTION_GAP
                && tickCount - civicBorderSince >= CIVIC_BORDER_PAUSE_TICKS;
    }

    @Override
    public void setSimDestination(double x, double z, java.util.List<SimControl.Point> path, double speed) {
        setSimDestination(x, z, speed, ResidentActivity.WANDERING);
    }

    void setSimDestination(double x, double z, double speed, ResidentActivity activity) {
        if (onSiteDuty() || onCivicDuty()) return;
        fleeing = speed > 1.2;
        travelActivity = activity;
        walkTo(x, z, speed);
        behaviourDriving = hasSimTarget();
    }

    void setWorkDestination(BlockPos feet) {
        setGroundDestination(feet, ResidentActivity.SEEKING_WORK);
    }

    void setGroundDestination(BlockPos feet, ResidentActivity activity) {
        if (onSiteDuty() || onCivicDuty()) return;
        fleeing = false;
        travelActivity = activity;
        setSimTarget(feet);
        behaviourDriving = hasSimTarget();
    }

    @Override
    public void setSimFacing(float yaw) {
        if (onSiteDuty() || onCivicDuty()) return;
        travelActivity = ResidentActivity.RESTING;
        behaviourDriving = true;
        setSimTarget(getX(), getZ(), yaw);
    }

    @Override
    public boolean hasSimTask() {
        return onSiteDuty() || onCivicDuty() || (behaviourDriving && hasSimTarget());
    }

    @Override
    public void clearSimDestination() {
        behaviourDriving = false;
        if (!onSiteDuty() && !onCivicDuty()) super.endTrip();
    }

    @Override
    protected int exactRouteRange() {
        return behaviourDriving && travelActivity == ResidentActivity.GOING_HOME ? 44 : super.exactRouteRange();
    }

    @Override
    protected double navigationSpeed() {
        // 民生运输走原版地面导航，采用和猎人相同的赶路速度，保留碰撞和坡道耗时。
        boolean provisioning = behaviourDriving && (travelActivity == ResidentActivity.FISHING
                || travelActivity == ResidentActivity.CARRYING);
        boolean commuting = behaviourDriving && (travelActivity == ResidentActivity.GOING_HOME
                || travelActivity == ResidentActivity.SEEKING_WORK);
        // 只在回住宅途中赶路，过门时恢复普通步速。
        boolean returning = commuting && behaviour != null && behaviour.returningToHouse();
        double pace = onCivicDuty() || fleeing || provisioning ? 0.255 : onSiteDuty() ? 0.163
                : returning ? 0.255 : commuting ? 0.22 : 0.136;
        return pace / getRaceProfile().movementSpeed();
    }

    @Override
    protected void endTrip() {
        behaviourDriving = false;
        super.endTrip();
    }

    public void setFallbackTargetIfIdle(double x, double z) {
        if (!dailyRoutine && !onSiteDuty() && !onCivicDuty() && !behaviourDriving) setSimTarget(x, z);
    }
}
