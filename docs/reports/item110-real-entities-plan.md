# Item 110 三轮 · 居民真实体化方案

- 状态：调研与设计（不含代码改动）
- 前置：ADR `0018-resident-individuals.md`、`0019-population-capacity.md`；报告 `units-research.md`、`item110-residents-a1.md`、`item110-residents-a2.md`
- 关联服务端源码：Minecraft 1.21.1 + NeoForge 21.1.268（本文所有 `file:line` 均指这两份源码，取自体工区 `~/.gradle/caches/neoformruntime/` 与 `neoforge-21.1.268-sources.jar`）
- 本单产出：本文件 + `worldfall-npc-research.md` + `GATES.md` 的 G211-x 草稿

---

## 0. 一句话结论

**新建 `EntityType<? extends AbstractResident>`，`AbstractResident` 继承 `PathfinderMob` 并持有城市/名字/职责/血量/等级；种族差异只体现在「实体子类 + 渲染器 + 属性」三处，不体现在 AI 分支；AI 由模拟层下指令、实体用自定义 Goal 执行，不注册任何原版 goal；模型几何直接 bake 原版 `ModelLayers.ZOMBIE` / `SKELETON` / `PLAYER`，姿态调用原版 `AnimationUtils`；实体默认 20 血（原版基准），死亡由原版伤害系统负责，模拟层通过 `LivingDeathEvent` 记账。**

一句话说人话：**造一个我们自己的「居民」生物类，长什么样照抄原版，脑子是我们自己的，血和死法用原版那套。**

---

## 1. 主人定案（本方案不可偏离的五条）

> 不是直接用原版僵尸，我举例比如僵尸王国的居民那就是创建一个新实体，ai我们自己写，模型和动画继承原版僵尸，然后我们弄一个居民抽象类，所有居民都是一等公民

拆成技术要求：

| # | 要求 | 本方案落点 |
|---|---|---|
| 1 | 每种居民新建自己的 `EntityType`，不是 `new Zombie()` | §2 |
| 2 | 模型与动画继承原版（不手写骨骼） | §3 |
| 3 | AI 自己写，不走原版「追玩家、砸门」 | §4 |
| 4 | 一个居民抽象类，村民与士兵是同一种东西的不同职责 | §2.3 |
| 5 | 种族维度留扩展位，不写死枚举分支 | §2.4 |

---

## 2. 实体选型与类层次

### 2.1 为什么必须自建 `EntityType`

直接 `EntityType.ZOMBIE.create(level)` 挂到世界上，实体身上只有原版 `Zombie` 的字段。要带我们的 `cityId` / `residentId` / `duty` / `等级`，只有两条路：

| 路子 | 做法 | 代价 |
|---|---|---|
| A. 原版实体 + 侧表 | `Map<UUID, ResidentId>` 放 `SavedData`，实体只当演员 | 存档要自己维护一致性；实体被原版逻辑移除（`checkDespawn`、和平模式、`/kill`）时侧表会漏账；换维度/重进世界要重建；实体本身查不到自己的城 |
| B. 自建 `EntityType` | `AbstractResident` 自带字段 + `addAdditionalSaveData` 落盘 | 多写一个 `DeferredRegister<EntityType<?>>`、一个属性注册事件、一个渲染器注册；换来实体自己知道「我是谁、我属于哪」 |

**选 B。** 理由是实体自己带身份，任何销毁路径（原版 `discard()`、`checkDespawn()`、玩家 `/kill`）都不会让模拟层漏账——实体的 `removalReason` 和 `LivingDeathEvent` 都能拿到 `AbstractResident` 本身。A 路在「城被灭、区块卸载、玩家杀怪」三处都要额外补丁，长期更贵。

### 2.2 注册三步（NeoForge 21.1.268 实证）

1. **`EntityType` 注册**（common，`WorldBoxMod` 构造期）
   - 现有 `WorldBoxMod.java:52-56` 已有 `BLOCKS` / `ITEMS` / `CREATIVE_MODE_TABS` 三个 `DeferredRegister`，**没有实体注册器**，需新增：
     `public static final DeferredRegister<EntityType<?>> ENTITY_TYPES = DeferredRegister.create(Registries.ENTITY_TYPE, MODID);` 并 `ENTITY_TYPES.register(modEventBus)`
   - 每个种族一条：`EntityType.Builder.of(ZombieResident::new, MobCategory.MONSTER).sized(0.6F, 1.95F).clientTrackingRange(10).build("zombie_resident")`
     - `EntityType.java:1281` `sized(float width, float height)`、`:1359` `clientTrackingRange(int)`、`:1389` `build(String key)`
     - 原版对照：`EntityType.java:767` `public static final EntityType<Zombie> ZOMBIE = register(...)`
   - 生成：`EntityType.java:1099` `public T create(Level level)`

2. **属性注册**（common，mod bus）
   - `EntityAttributeCreationEvent.put(EntityType<? extends LivingEntity>, AttributeSupplier)`（`EntityAttributeCreationEvent.java:30`，`IModBusEvent`，类在 `:23`）
   - 漏了这一步的后果：实体创建即 NPE（`DefaultAttributes` 查不到 supplier）

3. **渲染器注册**（client，mod bus）
   - `EntityRenderersEvent.RegisterRenderers.registerEntityRenderer(EntityType<? extends T>, EntityRendererProvider<T>)`（`EntityRenderersEvent.java:99`）
   - 几何层若自定义才需要 `EntityRenderersEvent.RegisterLayerDefinitions.registerLayerDefinition(ModelLayerLocation, Supplier<LayerDefinition>)`（`:75`）；**本方案复用原版模型层，不需要自定义 layer**

代码量估计：注册与骨架约 **120~180 行**（`entity/` 包 6~8 个新文件）。

### 2.3 类层次：一个居民抽象类

```
PathfinderMob                      (net.minecraft.world.entity)
  └─ AbstractResident              (我们的基类，一等公民)
       ├─ HumanResident            (人类王国：玩家模型 + 玩家皮肤)
       ├─ ZombieResident           (僵尸王国)
       ├─ SkeletonResident         (骷髅王国)
       └─ PillagerResident         (掠夺者王国)
```

`AbstractResident` 的字段（全部 `addAdditionalSaveData` / `readAdditionalSaveData` 落盘）：

| 字段 | 类型 | 说明 |
|---|---|---|
| `residentId` | `int` | 模拟层 `Resident.id`，世界生命周期内唯一，实体与数据的唯一绑定键 |
| `cityId` | `int` | 所属城 |
| `polityId` | `int` | 所属王国（城可能被换手，王国要独立记） |
| `residentName` | `String` | 名字，落盘（不用 `setCustomName`，那是显示名，会被玩家改名污染） |
| `duty` | `byte` | 职责枚举序号（村民 / 士兵 / 国王 /  builder …），与快照 `ResidentInfo.duty` 同源 |
| `rank` | `byte` | 等级（用于血量与装备档） |
| `raceKey` | `String` | 种族键，`"human"` / `"zombie"` / `"skeleton"` / `"pillager"`，与 `Polity.RACE_HUMAN`（`Polity.java:40`）和 `SimHost.java:520` 的 `AI_RACES` 一致 |

**村民与士兵不分家**：两者都是 `AbstractResident`，只有 `duty` 不同。士兵不是另一种类，而是「同一套居民的 soldier 职责 + 额外装备」。这样「同一个人从村民转士兵」只是改 `duty` 和装备，不用销毁重建实体，战功与名字都还在。

**为什么职责当属性而不是子类**：职责会变（征召、退伍、升职），子类不能变；种族不会变（除非转化，那是特例，用「销毁 + 重建」处理，正好符合原版僵尸转化语义）。

### 2.4 种族维度扩展位（不写死枚举分支）

三条纪律：

1. **种族不写 `switch`**。新增种族只加三样东西：一个 `EntityType` 注册行、一个渲染器注册行、一条属性表登记。基类与 AI 代码零改动。
2. **种族能力差异走数据表**，不走进代码分支：
   ```java
   record RaceProfile(String key, EntityType<? extends AbstractResident> type,
                      float maxHealth, float moveSpeed, float attackDamage,
                      ModelLayerLocation layer, ResourceLocation texture) {}
   ```
   注册时塞进 `Map<String, RaceProfile>`，渲染器与属性注册都遍历这张表。
3. **`AbstractResident` 的子类只放该种族特有的原版行为钩子**（例如 `ZombieResident` 的「被阳光点燃」），不放通用居民逻辑。

### 2.5 种族字符串 → 原版实体映射（先读代码确认过）

模拟层现有 race 字符串（硬证据）：

- `Polity.java:40` `public static final String RACE_HUMAN = "human";` —— **只有 human 一个常量**
- `Polity.java:31` `public String race = RACE_HUMAN;`（字段默认值）
- `SimHost.java:519-521` `AI_RACES = { Polity.RACE_HUMAN, "zombie", "skeleton", "pillager" }` —— 其余三个种族**是字面量，没有常量**（`SimHost.java:520`）
- `SimSnapshot.java:119` `record PolityInfo(int id, String name, int colorArgb, int capitalCityId, ...)`，其中 race 字段在 `:119-121` 区间；`:115` 注释说明 `playerUuid` 空串 = 没有

**只有四个值：`human` / `zombie` / `skeleton` / `pillager`。** 顺带一条改进建议（不在本单范围）：把 `"zombie"` / `"skeleton"` / `"pillager"` 提成 `Polity.RACE_*` 常量，实体层注册时才好引用而不用抄字面量。

| `race` 字符串 | 我们的实体 | 原版参照 | 模型层 | 原版血量 | 说明 |
|---|---|---|---|---|---|
| `"human"` | `HumanResident` | `Player`（不是 `Villager`） | `PLAYER`（`:113`）/ `PLAYER_SLIM`（`:117`） | 20 | 玩家王国臣民用玩家模型 + 玩家皮肤（§7） |
| `"zombie"` | `ZombieResident` | `Zombie` | `ZOMBIE`（`:178`） | 20 | 僵尸王国 |
| `"skeleton"` | `SkeletonResident` | `Skeleton` | `SKELETON`（`:134`） | 20 | 骷髅王国 |
| `"pillager"` | `PillagerResident` | `Pillager` | `PILLAGER`（`:112`） | **24** | 掠夺者王国；模型非 `HumanoidModel`，见 §3.2 表注 |

映射表的落地形式：`RaceProfile` 表（§2.4）的 `key` 字段直接用这四个字符串，**等于模拟层的 race 值，不另造枚举**。新增种族（精灵、兽人、亡灵等）时，模拟层加字符串、实体层加一行注册即可。

---

## 3. 模型与动画继承原版（关键取舍）

### 3.1 硬事实：原版模型类的泛型限定

```java
// net/minecraft/client/model/ZombieModel.java:9
public class ZombieModel<T extends Zombie> extends AbstractZombieModel<T> {
    public ZombieModel(ModelPart root) { super(root); }
    public boolean isAggressive(T entity) { return entity.isAggressive(); }
}
```

`ZombieModel` 的 `T` **必须 `extends Zombie`**。我们的 `ZombieResident extends AbstractResident` 不是 `Zombie`，所以**不能直接把 `ZombieModel<ZombieResident>` 塞进渲染器**。这是「模型继承原版」最容易被低估的坑。

它的父类同样有界限，且**不是** `Zombie`：

```java
// net/minecraft/client/model/AbstractZombieModel.java:9
public abstract class AbstractZombieModel<T extends Monster> extends HumanoidModel<T> {
```

也就是说想复用 `AbstractZombieModel` 就必须 `extends Monster`，而 `Monster` 会带进「和平模式自动消失」等敌对语义（`Mob.shouldDespawnInPeaceful()`，`Mob.java:740`），与居民要常驻的目标冲突。**结论不变：模型直接从 `HumanoidModel` 起，只借原版的一行姿态调用。**

顺带说明为什么「继承 `Zombie` 当基类」这条路走不通：Java 单继承，`ZombieResident extends Zombie` 就无法再 `extends AbstractResident`，主人要的「一个居民抽象类、所有居民一等公民」直接破产。**所以居民基类必须是我们自己的。**

### 3.2 正确落地：几何直接 bake 原版模型层 + 姿态调原版工具类

原版僵尸的动画只有两件事：
- **走路摆臂**：`HumanoidModel.setupAnim(...)` 里的通用人形步态
- **手臂前伸**：`AbstractZombieModel.setupAnim` 追加一行

```java
// net/minecraft/client/model/AbstractZombieModel.java:17-20
public void setupAnim(T entity, float limbSwing, float limbSwingAmount, float ageInTicks, float netHeadYaw, float headPitch) {
    super.setupAnim(entity, limbSwing, limbSwingAmount, ageInTicks, netHeadYaw, headPitch);
    AnimationUtils.animateZombieArms(this.leftArm, this.rightArm, this.isAggressive(entity), this.attackTime, ageInTicks);
}
public abstract boolean isAggressive(T entity);
```

所以「继承原版僵尸模型与动画」= **三行代码**：

```java
public class ZombieResidentModel extends HumanoidModel<AbstractResident> {
    public ZombieResidentModel(ModelPart root) { super(root); }

    @Override
    public void setupAnim(AbstractResident e, float limbSwing, float limbSwingAmount,
                          float ageInTicks, float netHeadYaw, float headPitch) {
        super.setupAnim(e, limbSwing, limbSwingAmount, ageInTicks, netHeadYaw, headPitch);
        AnimationUtils.animateZombieArms(this.leftArm, this.rightArm, e.isAggressive(), 0f, ageInTicks);
    }
}
```

- 几何来源：`ModelLayers.ZOMBIE`（`ModelLayers.java:178`）—— 直接把原版僵尸的部件尺寸/位置 bake 出来，**不复制任何模型 JSON**
- 走路数据来源：`LivingEntity.java:200` `public final WalkAnimationState walkAnimation`；`WalkAnimationState.update(newSpeed, partialTick)` / `speed(partialTick)` / `position()`（`WalkAnimationState.java`）—— 原版 `LivingEntityRenderer` 就是拿它喂 `limbSwing`/`limbSwingAmount`，我们不改

同理：

| 种族 | 模型层常量（已核实行号） | 姿态来源 |
|---|---|---|
| 僵尸 | `ModelLayers.ZOMBIE`（`ModelLayers.java:178`） | `AnimationUtils.animateZombieArms` |
| 骷髅 | `ModelLayers.SKELETON`（`:134`） | `HumanoidModel.setupAnim` 默认（骷髅就是普通人形步态 + 持弓姿态） |
| 人类（玩家王国） | `ModelLayers.PLAYER`（`:113`）/ `PLAYER_SLIM`（`:117`） | `HumanoidModel.setupAnim` 默认；宽/细手臂按 `PlayerSkin.Model` 选（`PlayerSkin.java:16` `SLIM("slim")` / `WIDE("default")`） |
| 掠夺者 | `ModelLayers.PILLAGER`（`:112`）**存在** | 但原版 `Pillager` 用的是 `IllagerModel`，**不是 `HumanoidModel` 子类**；若照抄其几何，渲染器基类要换成原版 `IllagerRenderer` 的路子，或退一步用 `VILLAGER` 层（`:162`）做近似 |

**关于掠夺者（已核实，不再是风险）**：`ModelLayers.PILLAGER` 常量确实存在（`ModelLayers.java:112`），所以「拿不到模型层」这个担心不成立。真正的麻烦是 `IllagerModel` 与 `HumanoidModel` 不同源，`setupAnim` 参数语义也不同。**建议 B1 先做僵尸/骷髅/人类三族**（三者都走 `HumanoidModel`，一套渲染器代码通吃），掠夺者单独排一期。

### 3.3 三步注册的代码落点与行数

| 步骤 | 文件 | 内容 | 约行数 |
|---|---|---|---|
| ① `EntityType` 注册 | `WorldBoxMod.java`（加 `ENTITY_TYPES`）+ 新文件 `entity/ResidentEntityTypes.java` | 4 个 `EntityType.Builder…build()` | 40 |
| ② 属性注册 | 新文件 `entity/ResidentAttributes.java`，`@SubscribeEvent` 收 `EntityAttributeCreationEvent` | 每族一条 `AttributeSupplier` | 30 |
| ③ 渲染器注册 | `client/render/ResidentEntityRenderers.java`，收 `EntityRenderersEvent.RegisterRenderers` | 4 条 `registerEntityRenderer` + 4 个 `EntityRenderer` 子类 | 90~120 |

`EntityRenderer` 的基类用原版 `LivingEntityRenderer<T extends LivingEntity, M extends EntityModel<T>>`（`net/minecraft/client/renderer/entity/LivingEntityRenderer.java:31`，已解压核实），继承它直接白拿：阴影、`walkAnimation` 喂参、`getRenderType`、nameplate 挂点。

### 3.4 盔甲：走原版装备槽，不走渲染层贴图

**结论：士兵穿盔甲用原版 `ArmorItem` 装备槽 + 原版 `HumanoidArmorLayer`，不做渲染层假贴图。**

三条硬理由：

1. **盔甲模型层原版已经备齐**（全部已核实行号，`ModelLayers.java`）：

   | 种族 | 内层 | 外层 |
   |---|---|---|
   | 人类 | `PLAYER_INNER_ARMOR`（`:115`） | `PLAYER_OUTER_ARMOR`（`:116`） |
   | 人类（细臂） | `PLAYER_SLIM_INNER_ARMOR`（`:118`） | `PLAYER_SLIM_OUTER_ARMOR`（`:119`） |
   | 僵尸 | `ZOMBIE_INNER_ARMOR`（`:181`） | `ZOMBIE_OUTER_ARMOR`（`:182`） |
   | 骷髅 | `SKELETON_INNER_ARMOR`（`:136`） | `SKELETON_OUTER_ARMOR`（`:137`） |

2. **装备槽是实体数据，渲染层是像素**。走装备槽，盔甲会跟着实体走、会随死亡掉落、能被玩家扒走、能参与原版附魔与耐久；渲染层贴图三样全没有，还要为每个实体维护一份贴图状态。
3. **与「真实体」这条主线一致**。盔甲一旦走渲染层，士兵就退回「画出来的」那一档，主人的验收口径直接打回。

落地方式：

- 实体不需要自己实现装备能力：原版 `Mob` 已自带 —— `getArmorSlots()`（`Mob.java:922`）、`getItemBySlot(EquipmentSlot)`（`:953`）、`setItemSlot(EquipmentSlot, ItemStack)`（`:962`）、`setItemSlotAndDropWhenKilled(...)`（`:635`，死亡掉落）
- 渲染器加一层：`addLayer(new HumanoidArmorLayer<>(this, new HumanoidModel<>(bakeLayer(族.INNER)), new HumanoidModel<>(bakeLayer(族.OUTER)), modelManager))`
- 士兵装备由模拟层决定（等级 → 护甲档），生成时 `setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.IRON_HELMET))` 之类
- **不要**自己算「穿没穿盔甲」来决定要不要隐藏头发——原版 `HumanoidArmorLayer` + `HumanoidModel` 的 `hat` 可见性已经处理

---

## 4. AI：我们自己写

### 4.1 为什么不能用原版 goal

原版僵尸注册的 goal（`Zombie.java:102-119`）全部与我们冲突：

```java
// Zombie.java:102
protected void registerGoals() {
    this.goalSelector.addGoal(4, new Zombie.ZombieAttackTurtleEggGoal(this, 1.0, 3));
    this.goalSelector.addGoal(8, new LookAtPlayerGoal(this, Player.class, 8.0F));
    this.goalSelector.addGoal(8, new RandomLookAroundGoal(this));
    this.addBehaviourGoals();
}
// Zombie.java:109
protected void addBehaviourGoals() {
    this.goalSelector.addGoal(2, new ZombieAttackGoal(this, 1.0, false));
    this.goalSelector.addGoal(6, new MoveThroughVillageGoal(this, 1.0, true, 4, this::canBreakDoors));
    this.goalSelector.addGoal(7, new WaterAvoidingRandomStrollGoal(this, 1.0));
    this.targetSelector.addGoal(1, new HurtByTargetGoal(this).setAlertOthers(ZombifiedPiglin.class));
    this.targetSelector.addGoal(2, new NearestAttackableTargetGoal<>(this, Player.class, true));
    ...
}
```

「追最近的玩家」「砸门」「 HurtByTargetGoal 呼叫同类」都是沙盘玩法里不该有的。

### 4.2 继承哪个基类

**`AbstractResident extends PathfinderMob`**（`PathfinderMob.java` 已解压核实）。

- 选 `PathfinderMob` 而不是 `Mob`：我们需要原版寻路（`GroundPathNavigation`），否则自己写 A* 是重复造轮子；`PathfinderMob` 只比 `Mob` 多一个 `getNavigation()` 和移动控制，**不带任何 goal**
- 不选 `Monster`：`Monster` 会带 `shouldDespawnInPeaceful()` 等敌对生物语义，而且它继承链上没有任何我们需要的
- **`registerGoals()` 完全不 `@Override` 调用 `super`**：父类 `Mob.registerGoals()` 是空实现，不注册任何东西

核实：`Mob.registerGoals()` 是空方法（`Mob.java:156-157`，方法体只有一个空行），所以 `AbstractResident` 从零注册自己的 goal 集。原版 `Pillager.java:62-63` 也调 `super.registerGoals()`，那是因为 `Raider` 父类有内容，我们的父类没有。

### 4.3 行为最小集合（MVP）

模拟层下指令，实体执行。指令用一个字段承载：

```java
public enum ResidentCommand { IDLE, WORK, GOTO, FIGHT, FLEE, GOHOME, MIGRATE }
private ResidentCommand command = ResidentCommand.IDLE;
private BlockPos commandTarget;      // GOTO / FIGHT / WORK 的目标
private int commandTtl;              // 指令有效期（tick），过期自动回 IDLE
```

对应的 goal（自写，约 6 个类、每个 20~40 行）：

| Goal | 触发条件 | 行为 | 优先级 |
|---|---|---|---|
| `ResidentFollowCommandGoal` | `command == GOTO \|\| FIGHT \|\| WORK` 且有 `commandTarget` | `getNavigation().moveTo(x,y,z, speed)`，到点后通知模拟层 | 1 |
| `ResidentFleeGoal` | `command == FLEE` | 朝背离威胁点方向跑，`setSprinting(true)` | 0（最高） |
| `ResidentAttackGoal` | `command == FIGHT` 且目标在 `attackReach` 内 | 原版 `MeleeAttackGoal` 逻辑的子集：`doHurtTarget()` + 挥臂 | 2 |
| `ResidentGoHomeGoal` | `command == GOHOME` | 走回城的中心点 | 3 |
| `ResidentIdleStrollGoal` | `command == IDLE` | 城内随机游走（`RandomStrollGoal` 的城域限制版） | 8 |
| `ResidentLookGoal` | 始终 | 看向最近的玩家或对话对象 | 9 |

**关键点：goal 不自己决策。** 目标从哪来（去哪里上班、打谁、要不要逃）由模拟层算，实体只负责「走过去、打、跑」。这样沙盘层的规则（饥荒、征兵、战争）改动不需要碰实体代码。

### 4.4 模拟层与实体的指令通道

- 实体每 `20` tick 向模拟层「报到」一次（`ResidentCommandBus.poll(this)`），拿新指令；平时零开销
- 模拟层只在**活跃集**（ADR 0018 的 256 人上限）里给实体下指令，名册里其余的人没有实体
- 指令过期（`commandTtl == 0`）自动回 `IDLE`，防止模拟层卡死时实体永久执行旧命令

---

## 5. 数据挂载与同步：谁是权威

**权威在模拟层（`SimHost` 的 `Resident` 名册），实体是表现。** 这条不能反，否则存档、战争结算、人口统计会出现两套真相。

### 5.1 五条同步路径

| 事件 | 触发方 | 动作 | 落点 |
|---|---|---|---|
| **出生** | 模拟层（`Births` / 人口增长） | 名册加一条 `Resident` → 若在活跃集半径内，`EntityType.create(level)` + `setResidentId(...)` + `level.addFreshEntity(e)`（`ServerLevel.java:896`） | `sim/` → `entity/` |
| **死亡（原版杀死）** | 原版伤害系统 | `LivingDeathEvent`（`LivingDeathEvent.java:34`）监听 → 用 `entity.getResidentId()` 回查名册 → 标 `died`、人口 -1、军队减员 | `LivingEntity.java:1408 die()` |
| **移动** | 实体自己走 | 每 20 tick 把 `position()` 回写到名册的粗略坐标（只在活跃集内） | 实体 → `sim/` |
| **迁徙** | 模拟层（换城/换王国） | 改 `cityId` / `polityId` 字段并落盘，不销毁实体 | `AbstractResident` 字段写入 |
| **城被灭 / 居民迁出活跃集** | 模拟层 | `entity.discard()`（`Entity.java:358` 的 `remove(RemovalReason.DISCARDED)` 快捷方式）；名册保留（不删数据） | `entity/` → `sim/` |

### 5.2 三个必须守住的不变量

1. **一个 `residentId` 同时最多一个实体。** 用 `Map<Integer, AbstractResident>` 反查表维持；重复生成前先查表。
2. **实体被任何路径移除都要记账。** 覆盖 `Entity.remove(RemovalReason)` 的重写点，或用 NeoForge 的实体离开世界事件（**待核实事件名**，见 §10 风险 R2）。
3. **名册不因实体消失而丢人。** 实体只是「这个人现在有没有被画出来」，名册才是人口。

### 5.3 存档

- 实体数据：`addAdditionalSaveData` / `readAdditionalSaveData` 写 `residentId` / `cityId` / `polityId` / `residentName` / `duty` / `rank` / `raceKey`
- 名册数据：仍走 `SimStateRecord`（ADR 0018 §6），A1 已落地
- **两份各自落盘，加载时以名册为准重建实体**：读档时若名册里的人不在活跃集，不生成实体；在活跃集但没有实体，下一 tick 补生成

---

## 6. 血量

### 6.1 原版基准（实证）

| 实体 | 最大血量 | 出处 |
|---|---|---|
| 僵尸 `Zombie` | 20 | `Zombie.java:120-126` 的 `createAttributes()` **未覆盖** `MAX_HEALTH`，取 `Monster.createMonsterAttributes()`（`Monster.java:127`）→ `Mob.createMobAttributes()`（`Mob.java:159`）→ `LivingEntity.createLivingAttributes()`（`LivingEntity.java:321`）→ `Attributes.MAX_HEALTH` 默认 20 |
| 骷髅 `Skeleton` | 20 | `AbstractSkeleton.java:83-85`，同样未覆盖 |
| 村民 `Villager` | 20 | `Villager.java:269-271` |
| 掠夺者 `Pillager` | **24** | `Pillager.java:76-79` `.add(Attributes.MAX_HEALTH, 24.0)` 显式 |

### 6.2 我们要不要按等级改血量

**要，但只改倍率，不改基准语义。**

```java
// ResidentAttributes.java
public static AttributeSupplier.Builder zombieResident() {
    return PathfinderMob.createMobAttributes()   // 默认 20 血
        .add(Attributes.MAX_HEALTH, 20.0)
        .add(Attributes.MOVEMENT_SPEED, 0.23)    // 对齐原版僵尸
        .add(Attributes.ATTACK_DAMAGE, 3.0)
        .add(Attributes.ARMOR, 2.0)
        .add(Attributes.FOLLOW_RANGE, 35.0);
}
```

等级加成在实体生成后一次性写：
```java
entity.getAttribute(Attributes.MAX_HEALTH).setBaseValue(base * rankMultiplier(rank));
entity.setHealth(entity.getMaxHealth());   // LivingEntity.java:1130 setHealth
```
`rankMultiplier`：村民 1.0 / 士兵 1.5 / 精英 2.0 / 国王 3.0。具体数值等数值策划定，本方案只固定「基准 = 原版 20，倍率另算」这个结构。

### 6.3 死亡记账

`LivingDeathEvent`（`LivingDeathEvent.java:34`，`ICancellableEvent`）在服务端触发，能拿到 `LivingEntity` 与 `DamageSource`：

- 取 `((AbstractResident) entity).getResidentId()` → 名册标死
- `entity.getLastHurtByMob()` 记凶手（用于战功）
- `DamageSource` 判死因（火/摔/怪/玩家），写进名册的 `deathCause` 字段
- **不要取消事件**：原版死亡流程（倒地动画 `deathTime`、掉落物、经验）就是我们要的

原版死亡动画时长：`LivingEntity.deathTime` 走 20 tick 后实体被移除，这段时间尸体还在，不需要我们额外做「尸体实体」。

---

## 7. 玩家皮肤（服务端拿不到的硬限制）

### 7.1 坐实限制

`PlayerSkin` 是**纯客户端**类型：

```java
// net/minecraft/client/resources/PlayerSkin.java:8-15
@OnlyIn(Dist.CLIENT)
public record PlayerSkin(
    ResourceLocation texture, @Nullable String textureUrl,
    @Nullable ResourceLocation capeTexture, @Nullable ResourceLocation elytraTexture,
    PlayerSkin.Model model, boolean secure) {}
```

`SkinManager` 同样 `@OnlyIn(Dist.CLIENT)`，取皮肤只有两个入口：

```java
// net/minecraft/client/resources/SkinManager.java:74
public PlayerSkin getInsecureSkin(GameProfile profile)
// :79
public CompletableFuture<PlayerSkin> getOrLoad(GameProfile profile)
```

**结论：服务端永远不知道玩家长什么样。** 服务端能拿到的只有 `GameProfile`（UUID + 名字），而且离线模式下 `textures` 属性为空，连客户端也拉不到正版皮肤，只能落 `DefaultPlayerSkin.getDefaultTexture()`。

### 7.2 方案：皮肤在渲染层按 UUID 查（现有代码已经这么干了）

`ResidentRenderer.java:448` 已有可用路径：

```java
PlayerSkin skin = minecraft.getSkinManager().getInsecureSkin(new GameProfile(uuid, ""));
boolean real = !skin.texture().equals(DefaultPlayerSkin.getDefaultTexture());
boolean slim  = skin.model() == PlayerSkin.Model.SLIM;
```

真实体化以后，把这段搬进 `HumanResidentRenderer`：

1. **同步 UUID 到客户端**：`PolityInfo.playerUuid()`（`SimSnapshot.java:119-121`，空串表示没有）已经在快照里下发了，实体只需带 `polityId`，渲染器查快照拿 UUID
2. **异步加载**：`getOrLoad(profile)` 返回 `CompletableFuture<PlayerSkin>`（`SkinManager.java:79`），加载完成前用 `DefaultPlayerSkin.getDefaultTexture()` 顶着，加载完自动换
3. **宽/细臂**：`PlayerSkin.Model.SLIM` → `ModelLayers.PLAYER_SLIM`（`ModelLayers.java:117`），`WIDE` → `ModelLayers.PLAYER`（`:113`）。**两套模型都要 bake**，现有 `ResidentRenderer.java:531-532` 已经 bake 了这两层
4. **缓存**：`Map<UUID, PlayerSkin>` 客户端缓存，避免每个实体每帧查 `SkinManager`

### 7.3 三条备选（按推荐度）

| 方案 | 做法 | 评价 |
|---|---|---|
| **A（推荐）** | 渲染层按 UUID 查 `SkinManager.getOrLoad`，缺失落默认皮肤 | 与现有代码一致，零服务端成本，正版/离线都能跑 |
| B | 服务端下发「皮肤 URL（texture 属性）」 | 离线模式没有；且把皮肤数据塞进实体 NBT 会随存档膨胀，不推荐 |
| C | 玩家王国居民统一用固定皮肤（如 Steve） | 最省事，但主人明确要「玩家皮肤」，只在 A 完全失败时兜底 |

---

## 8. 数量与性能预算

### 8.1 现有上限

- ADR 0018：活跃集上限 **256 人**，活跃半径 **96 格**
- 全盘名册可达上万人（`docs/adr/0019-population-capacity.md`）

### 8.2 真实体只给活跃集，且按距离分两级

| 层级 | 范围 | 形态 | 数量上限 |
|---|---|---|---|
| **实体层** | 玩家 ≤ 64 格（可调常量） | 真实体（`AbstractResident`） | 64 |
| **纸片层** | 64 ~ 视距 | 现有 A2 中景 billboard（`ResidentRenderer` MID 档） | 256 |
| **不画** | 视距外 / 俯瞰 | 只画国王图标（A2 远景档保留） | — |

**关键取舍：实体层上限 64，不是 256。** 理由见 8.3。

### 8.3 每 tick 预算

MC 服务端 20 TPS = **50 ms/tick**。一个 `PathfinderMob` 的 tick 成本分两段：

- **无寻路**（站着/闲逛）：`Mob.tick()` + `travel()` + 碰撞，量级 0.01~0.03 ms
- **有寻路**（`GroundPathNavigation` 在跑 A*）：量级 0.1~0.5 ms（路径长度与地形复杂度相关）

按最坏情况 0.3 ms/实体估算：

- 64 实体 = **19.2 ms/tick**，占 38% 预算 —— 已经是单人服务端能接受的上限
- 256 实体 = **76.8 ms/tick** —— 直接超预算，掉 TPS

**所以实体层硬上限 64，且寻路分散**：

1. **寻路错峰**：每实体 `repathCooldown = 20 + (residentId % 20)` tick，避免所有实体同 tick 重新寻路
2. **指令粗粒度**：指令目标是「城中心 / 敌人 / 工地」这种大点，不是逐格路径；`moveTo` 一次走到底，不每 tick 重算
3. **空闲实体降频**：`IDLE` 状态的实体 `noActionTime` 增长后跳过 `customServerAiStep`（原版 `Mob.java:772` 已有 `noActionTime` 字段可借用）
4. **实体层半径与上限做成配置**：`worldbox-common.toml` 里 `residentEntityRadius`（默认 64）、`residentEntityCap`（默认 64），服务器可按 CPU 调

### 8.4 远处怎么回收

**用原版 `checkDespawn()`，不自己写回收逻辑。**

```java
// Mob.java:745-772
public void checkDespawn() {
    if (EventHooks.checkMobDespawn(this)) return;
    if (level().getDifficulty() == PEACEFUL && shouldDespawnInPeaceful()) { discard(); }
    else if (!isPersistenceRequired() && !requiresCustomPersistence()) {
        Entity e = level().getNearestPlayer(this, -1.0);
        if (e != null) {
            double d0 = e.distanceToSqr(this);
            int i = getType().getCategory().getDespawnDistance(); int j = i * i;
            if (d0 > j && removeWhenFarAway(d0)) discard();
            ...
        }
    } else { noActionTime = 0; }
}
```

- `MobCategory.MONSTER` 的 `despawnDistance = 128`、`noDespawnDistance = 32`（`MobCategory.java:8` 枚举定义、`:22` 字段、`:54` `getDespawnDistance()`）
- **不要调 `setPersistenceRequired()`**（`Mob.java:1207`）—— 一调就永远不自动回收，256 个实体会一路跟着玩家跑到天涯海角
- 需要「这个实体必须留着」时（国王、正在打仗的士兵），临时 `setPersistenceRequired()`，任务结束手动 `discard()`

### 8.5 与 Worldfall 的对照（一句话）

Worldfall 也是「近处真模型、远处降级」，它的生物可见半径默认 60 格（`Renderer.MaxDistance = 60f`），超出改画平均色矩形。我们的 64 格实体层与它同量级，属于同类问题的同类解法。细节见 `worldfall-npc-research.md`。

---

## 9. 与现有 A2 渲染层的关系（去留）

现有 `ResidentRenderer.java`（763 行）的三档：

| 档 | 现状 | 真实体化后 | 处置 |
|---|---|---|---|
| **NEAR**（< 96 格，≥24 像素） | 手工拼 `HumanoidModel` / `PlayerModel` / `VillagerModel` 画顶点 | **废掉**，由真实体渲染器接管 | 删除近景分支与手工 bake 的模型装配 |
| **MID**（≥6 像素） | 皮肤纸片 billboard | **保留**，服务 64~视距 | 原样留用 |
| **FAR**（俯瞰） | 不画 | **保留** | 原样留用 |

**要废的**：`ResidentRenderer` 里「手工拼模型顶点 + 手算光照 + 手算朝向」那套近景代码（约 300 行）。
**要留的**：纸片档的贴图选取（`skin.texture()`）、`DefaultPlayerSkin` 兜底、`statPlayerSkin` 诊断计数。
**要搬的**：`ResidentRenderer.java:448` 的皮肤查询逻辑搬到 `HumanResidentRenderer`。

**快照 v7 的 `residents` 段要不要改**：**要，但只加字段，不删字段。**
- 现有 `ResidentInfo(int id, int cityId, byte duty, float x, float z)`（`SimSnapshot.java:192`）
- 加：`int polityId`（实体要知道自己属于哪个王国）、`byte rank`（血量倍率）
- 已有实体的人不必再走快照渲染，但纸片档仍需要 `x/z`，所以坐标字段保留

---

## 10. 风险清单

| # | 风险 | 触发条件 | 缓解 |
|---|---|---|---|
| **R1** | `ZombieModel<T extends Zombie>` 泛型限定 | 直接套 `ZombieModel` 编译不过 | 用 `HumanoidModel<AbstractResident>` + `AnimationUtils.animateZombieArms`（§3.2，已验证可行） |
| **R2** | 实体被移除时不触发死亡事件 | 区块卸载、`/kill`、`discard()`、和平模式 | 覆写 `Entity.remove(RemovalReason)`；**NeoForge 是否有「实体离开世界」事件待核实**（本单未查证，写进 G211 前必须补） |
| **R3** | 属性注册漏了 | `EntityAttributeCreationEvent` 没登记某族 | 启动即 NPE；注册表驱动（§2.4）避免漏 |
| **R4** | 掠夺者的模型类不同源 | `ModelLayers.PILLAGER` 存在（`:112`），但原版用 `IllagerModel`，不是 `HumanoidModel` 子类，`setupAnim` 参数语义不同 | 先做僵尸/骷髅/人类三族（同源 `HumanoidModel`），掠夺者单独一期或退用 `VILLAGER` 层近似 |
| **R5** | 实体与名册双写不一致 | 存档中途崩溃、实体被外部清空 | 加载时以名册为准重建（§5.3）；加 `/worldbox residents verify` 诊断命令比对人册与实体 |
| **R6** | 64 实体仍超预算（弱机/整合包） | 服务器 CPU 差 | 半径/上限进配置（§8.3） |
| **R7** | 玩家王国皮肤加载慢 | 正版皮肤 API 超时 | `CompletableFuture` 非阻塞 + 默认皮肤兜底（§7.2） |
| **R8** | 原版 Mob 的 `checkDespawn` 在 `PEACEFUL` 把居民清空 | 服务器和平难度 | `shouldDespawnInPeaceful()` 覆写返回 `false`（`Mob.java:740`） |
| **R9** | 沙盘地形不是 MC 地形，实体寻路可能无路可走 | 沙盘地面是模拟层按世界盒生成的方块，可能不是连续可走表面 | 实体生成时校验脚下有实体方块，没有则垫一块；`ResidentFleeGoal` 里寻路失败要兜底直接位移；B1 就要验「居民能走到城中心」这条（对应 G211-2） |
| **R10** | 沙盘时间（F7）与 MC 昼夜/天气不对齐 | 沙盘自己 20 分钟一天，光照/天黑判定用 MC 世界时间 | B1 期把 MC 世界时间绑到沙盘时间（已有昼夜循环就复用），不要各走各的 |

---

## 11. 分期

| 期 | 内容 | 验收 |
|---|---|---|
| **B1** | `AbstractResident` + 3 个种族子类 + EntityType/属性/渲染器注册；僵尸王国居民能生成、能走、能用原版僵尸外观 | G211-1 ~ G211-3 |
| **B2** | 血量、等级倍率、`LivingDeathEvent` 记账；原版伤害能杀死居民 | G211-4 ~ G211-6 |
| **B3** | 玩家王国 `HumanResident` + 玩家皮肤 + 宽/细臂；士兵装备槽 | G211-7 ~ G211-8 |
| **B4** | 活跃集生成/回收、64 上限、寻路错峰、`ResidentRenderer` 近景废弃 | G211-9 ~ G211-10 |

---

## 12. 查不到 / 未核实（明确列出，不补脑）

正文里带行号的结论**都已在本机解压的 MC 1.21.1 + NeoForge 21.1.268 源码上逐条核过**（解压目录 `.tmp-mc-src/`，323 个 `.java`）。以下是确实没核到的：

1. **NeoForge 是否有「实体离开世界」事件**（用于 R2 的兜底记账）—— 只解压并核实了 `LivingDeathEvent.java:34`、`EntityAttributeCreationEvent.java:30`、`EntityRenderersEvent.java:75/:99` 三个，未全量翻 `net/neoforged/neoforge/event/` 整包
2. **`Attributes.MAX_HEALTH` 的默认值 20** —— `Attributes.java` 不在已解压的 323 个文件里，20 这个数是按继承链推的（`LivingEntity.createLivingAttributes()`（`LivingEntity.java:321`）里没有对 `MAX_HEALTH` 赋值，`Zombie.createAttributes()`（`Zombie.java:120`）也没覆盖）
3. **`GroundPathNavigation` 的类定义行号** —— 文件不在已解压集合里；`PathfinderMob`（`PathfinderMob.java:13`）确实继承 `Mob`，但它的 `getNavigation()` 返回什么具体类型未在本机源码中读到
4. **`MeleeAttackGoal` 的伤害结算入口**（`doHurtTarget` 的准确签名与行号）—— 未核实
5. **`EntityType.Builder.build(String)` 是否会因 `DataFixer` 版本报错** —— 未核实，`build` 方法体在 `EntityType.java:1389`，未逐行读
6. **原版 `LivingEntityRenderer` 对非 `Player` 实体的 nametag 渲染条件** —— 未核实，影响名牌是否要另做
7. **`IllagerModel` 与 `HumanoidModel` 的具体差异** —— 只确认了「不是同源」，未读 `IllagerModel.java`

**已核实并已从旧版风险表移除的两条**（避免后续重复怀疑）：
- `ModelLayers.PILLAGER` **存在**（`ModelLayers.java:112`）
- 各族内外盔甲层**全部存在**：`PLAYER_INNER_ARMOR`/`PLAYER_OUTER_ARMOR`（`:115`/`:116`）、`PLAYER_SLIM_INNER_ARMOR`/`PLAYER_SLIM_OUTER_ARMOR`（`:118`/`:119`）、`SKELETON_INNER_ARMOR`/`SKELETON_OUTER_ARMOR`（`:136`/`:137`）、`ZOMBIE_INNER_ARMOR`/`ZOMBIE_OUTER_ARMOR`（`:181`/`:182`）、`VILLAGER`（`:162`）