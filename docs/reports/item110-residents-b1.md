# Item 110 · B1 居民真实体化：实体注册与原版外观

* 分支 `YuMo-233/item110-b1-entities`（基线 `origin/master` a511599 + 方案文档 cherry-pick 54fbfb2）
* 方案依据 `docs/reports/item110-real-entities-plan.md` §2 / §3 / §4 / §6 / §11-B1
* 门禁 `GATES.md` §`居民真实体化（Item 110 三轮）· G211-x`，本期只动 G211-1 / G211-2 / G211-3

## 结论

居民从「纸片渲染」变成**真实体**：`worldbox:human_resident` / `worldbox:zombie_resident` /
`worldbox:skeleton_resident` 三条 `EntityType` 已注册，召唤出来是 `PathfinderMob` 的后代，
有血量（20）、有自己的存档字段、能被 `/data get entity` 读到、能被 `/worldbox residents list`
按 `residentId` 查到；外观直接烘原版模型层（player / zombie / skeleton）+ 原版贴图，没有自己拼模型。
B1 不挂任何原版 goal，AI 留到 B2。

G211-1 与 G211-2 已实测通过（读数见下）。G211-3 的**画面**部分见文中状态说明。

## 交付物

| 文件 | 职责 |
|---|---|
| `entity/AbstractResident.java` | 居民公共父类，`extends PathfinderMob`；4 个字段 `residentId`(int) / `cityId`(int) / `duty`(String) / `raceKey`(String) 走 `SynchedEntityData` + NBT；`registerGoals()` 空 |
| `entity/HumanResident.java` / `ZombieResident.java` / `SkeletonResident.java` | 三个种族子类，只负责「出生时把 raceKey 写成自己的」 |
| `entity/RaceProfile.java` | 种族表：key / entityId / 血量 / 速度 / 攻击 / 尺寸 / 追踪距离 / 模型层 / 贴图 / 是否僵尸手臂；`ALL` 三条，`byKey` 未知键回落 human |
| `entity/ResidentEntityTypes.java` | 三条 `EntityType.Builder.of(...).sized(...).clientTrackingRange(...).build(...)`；`typeFor(key)` 走表 |
| `entity/ResidentAttributes.java` | `EntityAttributeCreationEvent` 里遍历种族表 `event.put(...)`；数值全部来自表 |
| `client/render/ResidentMobRenderer.java` | `LivingEntityRenderer<AbstractResident, HumanoidModel<AbstractResident>>`；贴图按表取；B3 的盔甲层位置留了注释 |
| `client/render/ResidentHumanoidModel.java` | `HumanoidModel<AbstractResident>`；`zombieArms` 时调 `AnimationUtils.animateZombieArms`（原版僵尸手臂前伸） |
| `client/render/ResidentEntityRenderers.java` | `EntityRenderersEvent.RegisterRenderers` 遍历种族表批量注册 |
| `gametest/ResidentEntityGameTest.java` | G211-2 的自动化：召唤 → 存在的实体 → `data get` → `residents list` 对账 |
| `WorldBoxMod.java`（改） | 新增 `DeferredRegister<EntityType<?>> ENTITY_TYPES` + `register(modEventBus)`；构造器里提前触发实体类型类初始化；挂属性事件 |
| `WorldBoxModClient.java`（改） | 构造器挂 `ResidentEntityRenderers.register(container.getEventBus())` |
| `command/WorldBoxCommands.java`（改） | 新增顶层 `/worldbox residents list`：扫 `ServerLevel.getAllEntities()` 的 `AbstractResident`，按 residentId 升序逐行 `describe()` |

`ResidentRenderer.java`（A2 纸片层）**没动**，`SimSnapshot` VERSION 没动，模拟层规则没动。

## 设计决策与踩到的坑

1. **不继承原版 `Zombie`**：Java 单继承。三个种族要共用一个抽象父类，只能从 `PathfinderMob` 起；
   原版僵尸的 `ZombieAttackGoal` / 晒太阳着火 / 村民转化本来也不是居民要的。代价是不能直接用
   `ZombieModel<T extends Zombie>`——但它的渲染逻辑只是「`HumanoidModel` + `animateZombieArms`」，
   这一层自己写 10 行就能复刻，模型层本身仍是原版 `ModelLayers.ZOMBIE`，外观不打折。
2. **类初始化是懒的，会炸注册**：`ResidentEntityTypes` 的静态登记如果第一次被访问是在
   `EntityAttributeCreationEvent`（`ResidentAttributes` 里 `typeFor(...)`），那时 `RegisterEvent` 已经烧完，
   `DeferredRegister.register` 抛 `IllegalStateException: Cannot register new entries to DeferredRegister after RegisterEvent has been fired`，
   表现为模组加载失败。修法：`WorldBoxMod` 构造器里 `ResidentEntityTypes.bootstrap()` 显式触发类初始化。
   注释写在两个类里，谁再加实体都不会再踩。
3. **`persistenceRequired` 会被读档覆盖**：构造函数里 `setPersistenceRequired()` 设了 true，但
   `Mob.readAdditionalSaveData` 会按 NBT 的 `PersistenceRequired` 覆盖，`/summon` 的 NBT 通常不带这个键 → 变 false。
   居民的死活归模拟层（B4 活跃集）管，不能被原版距离 despawn 悄悄收走，所以 `readAdditionalSaveData`
   读完 super 后无条件重新钉住。
4. **`/data get` 的 `attributes` 是空表**：`AttributeMap` 的属性实例懒建，`getValue()` 只查 supplier 不建实例，
   而 `AttributeMap#save()` 只写已建实例。于是实力满血 20 却读不到 `max_health` 基准值（2026-12-08 实测 `attributes: []`）。
   修法：`AbstractResident` 构造器里对 `MAX_HEALTH` / `MOVEMENT_SPEED` / `ATTACK_DAMAGE` 各 `getInstance(...)` 一次，
   只「读一次」不写数字，数值仍全部来自 `ResidentAttributes`。
5. **掠夺者晚一期**：`Pillager` 走 `IllagerModel`，和 `HumanoidModel` 不同源，硬塞进同一渲染器会得到错位的长袍/鼻子。
   B1 只做人类 / 僵尸 / 骷髅三族（都走 `HumanoidModel`），掠夺者另开一条（可继续用 `IllagerModel`，表里加模型工厂字段即可，见「给 B2」）。

## 门禁读数

### G211-1 实体类型注册齐（静态，不占槽）

命令与**真实输出**：

```
$ grep -rn "ENTITY_TYPES\|EntityType.Builder.of" src/main/java/com/yumo233/worldbox/entity/
src/main/java/com/yumo233/worldbox/entity/ResidentEntityTypes.java:29:            WorldBoxMod.ENTITY_TYPES.register(RaceProfile.HUMAN.entityId(),
src/main/java/com/yumo233/worldbox/entity/ResidentEntityTypes.java:30:                    () -> EntityType.Builder.of(HumanResident::new, MobCategory.CREATURE)
src/main/java/com/yumo233/worldbox/entity/ResidentEntityTypes.java:37:            WorldBoxMod.ENTITY_TYPES.register(RaceProfile.ZOMBIE.entityId(),
src/main/java/com/yumo233/worldbox/entity/ResidentEntityTypes.java:38:                    () -> EntityType.Builder.of(ZombieResident::new, MobCategory.CREATURE)
src/main/java/com/yumo233/worldbox/entity/ResidentEntityTypes.java:45:            WorldBoxMod.ENTITY_TYPES.register(RaceProfile.SKELETON.entityId(),
src/main/java/com/yumo233/worldbox/entity/ResidentEntityTypes.java:46:                    () -> EntityType.Builder.of(SkeletonResident::new, MobCategory.CREATURE)

$ grep -n "ENTITY_TYPES" src/main/java/com/yumo233/worldbox/WorldBoxMod.java
59:    public static final DeferredRegister<EntityType<?>> ENTITY_TYPES = DeferredRegister.create(Registries.ENTITY_TYPE, MODID);
93:        ENTITY_TYPES.register(modEventBus);
```

（`ResidentEntityTypes.java:25` 是一条提到 `ENTITY_TYPES` 的注释，未列；`EntityType.Builder.of` 命中 3 条，
`RaceProfile.ALL = List.of(HUMAN, ZOMBIE, SKELETON)` 也是 3 条，数目对得上。）

### G211-2 生成即成为真实体

`runGameTestServer`，全部 88 条 GameTest 通过：

```
[17:48:06] [Server thread/INFO] [minecraft/GameTestServer]: ========= 88 GAME TESTS COMPLETE IN 1.714 min ======================
[17:48:06] [Server thread/INFO] [minecraft/GameTestServer]: All 88 required tests passed :)
BUILD SUCCESSFUL in 2m 28s
```

新增用例 `g211_zombie_resident_is_real_entity` 的原文读数（日志为 GBK，下面已转 UTF-8）：

```
[g211] summon: Summoned new entity.worldbox.zombie_resident
[g211] spawned: uuid=a68f7be9-3749-4713-8b11-56c9a09b47ac pos=(-9557278.5, -58.5, -6485901.5)
[g211] data get entity: entity.worldbox.zombie_resident has the following entity data: {... Health: 20.0f, ... PersistenceRequired: 1b,
        raceKey: "zombie", ..., duty: "SOLDIER",
        attributes: [{id: "minecraft:generic.movement_speed", base: 0.23000000417232513d},
                     {id: "minecraft:generic.max_health", base: 20.0d},
                     {id: "minecraft:generic.attack_damage", base: 3.0d}],
        cityId: 7, ..., residentId: 4242, ...}
[g211] worldbox residents list: 实体居民 1 人 · minecraft:overworld
[g211] worldbox residents list: #4242 zombie 城7 SOLDIER @-9557278.5,-58.5,-6485901.5
[g211] data get residentId: entity.worldbox.zombie_resident has the following entity data: 4242
[worldbox-gametest] PASS g211_zombie_resident_is_real_entity
```

用例断言的每一项（任何一项失败都抛 `AssertionError`，不会走到 PASS）：实体数 1、类型 id `worldbox:zombie_resident`、
`getHealth()==20.0F`、`getMaxHealth()==20.0F`、`residentId=4242`、`cityId=7`、`duty=SOLDIER`、`raceKey=zombie`、
`PersistenceRequired=1b`；`data get` 里 `Health: 20.0f` / `generic.max_health` + `base: 20.0` / 四个字段；
`/worldbox residents list` 里同一条 `#4242`；再单查 `data get entity <uuid> residentId` 得 `4242`。

> 与 GATES.md 草稿 EXPECT 的两处偏差（**不改草稿原文，按实测为准**）：
> 1. 1.21.1 的 pretty-print 是 `attributes: [{id: "...", base: 20.0d}]`，不是草稿里的 `Attributes:[{Name:"...",Base:20.0}]`；
> 2. `data get` 的顶层键是小写 `attributes`，`Health` 仍是大写 `Health`。
> 用例里两种写法都认（大小写不敏感匹配），免得版本升级后误红。

### G211-3 外观沿用原版模型

**状态：未执行·等槽。** 视觉槽 `visual-1` 全程被 `handfish` 持有（`mcgate status` 读数：BUSY holder=handfish
pid=43296 client=35268 alive），本机 free 内存 1.7GB；`mcadb launch` 按唯一客户端保护直接拒绝
（`another Minecraft client is already running (pid 35268...)`）。按工单要求记「未执行·等槽」，没有抢槽、
也没有拿无窗口读数冒充截图。

已做的是**代码侧**的保证与静态核对，不能替代画面：

* 模型不自定义：三个种族分别烘 `ModelLayers.PLAYER` / `ZOMBIE` / `SKELETON`（原版模型层定义，含 64×64 皮肤与 64×32 骷髅 UV）；
* 贴图是原版文件：`textures/entity/player/wide/steve.png`、`textures/entity/zombie/zombie.png`、`textures/entity/skeleton/skeleton.png`；
* 僵尸手臂姿态调 `AnimationUtils.animateZombieArms(...)`（与原版 `AbstractZombieModel.setupAnim` 同一函数）；
* 渲染器注册走 `EntityRenderersEvent.RegisterRenderers.registerEntityRenderer`，`LivingEntityRenderer` 基类会处理
  `getTextureLocation` 与 `setupAnim`，没有手写顶点。

补跑命令（拿到槽后一条龙）：

```bash
"$MCADB" launch --project "$PWD" --hold 60          # 拿视觉槽 + 起客户端
"$MCADB" call mc.runCommand command="time set day"
"$MCADB" call mc.runCommand command="summon worldbox:zombie_resident ~ ~ ~3"
"$MCADB" call mc.runCommand command="data get entity @e[type=worldbox:zombie_resident,limit=1,sort=nearest] Pos"
"$MCADB" shot -o docs/debug_shots/item110-b1-zombie.png
```

> G211-3 草稿里还带着一条「`ResidentRenderer` 的 `grep -c "NEAR"` 读数下降」，**与本期工单冲突**
> （工单明令不许动 A2 纸片层的既有行为），按工单执行，该子项留给 B4 删纸片层时一起勾。

### 构建 / 单元测试

```
$ ./gradlew build --console=plain
> Task :check
> Task :build
BUILD SUCCESSFUL in 25s
7 actionable tasks: 2 executed, 5 up-to-date
EXIT=0
```

```
$ ./gradlew test --no-build-cache --rerun-tasks --console=plain   # 重跑，不吃缓存
BUILD SUCCESSFUL in 30s
6 actionable tasks: 6 executed
EXIT=0
# 聚合（解析 build/test-results/test/*.xml）：
files=65 tests=451 failures=0 errors=0 skipped=0
```

## 没做，以及为什么

* **掠夺者真实体**：`IllagerModel` 与 `HumanoidModel` 不同源，塞进同一渲染器会错位；表里留了扩展点，但 B1 不加。
* **盔甲 / 手持物**：B3。`ResidentMobRenderer` 构造器末尾留了 `HumanoidArmorLayer` / `ItemInHandLayer` 的落点注释。
* **玩家皮肤、血量分级、活跃集生成回收、AI**：B2~B4。`registerGoals()` 故意空，实体召唤后原地站着。
* **模拟名册 ↔ 实体绑定**：B2。`/worldbox residents list` 只报「有实体」的居民，和 `/worldbox sim residents`（模拟名册）分开。
* **`ResidentRenderer` 的近景纸片分支**：B4 删纸片层时一起处理，B1 不碰。

## 给 B2 的接口面

* 实体侧：`AbstractResident` 的 `getResidentId()/setResidentId(int)`、`getCityId()/setCityId(int)`、
  `getDuty()/setDuty(ResidentDuty)`、`getRaceKey()/setRaceKey(String)`；`describe()` 直接可做日志行。
* 生成：`ResidentEntityTypes.typeFor(raceKey)` 返回 `EntityType<? extends AbstractResident>`，配合
  `type.create(level)` 或 `new ZombieResident(type, level)` 都能出实体；`RaceProfile.byKey(key)` 拿该种族的尺寸 / 血量 / 速度。
* 行为：`registerGoals()` 是空的，B2 在这里挂自定义 `Goal`；不要 `super.registerGoals()` 之前调原版 `Mob` 的默认 goal（PathfinderMob 本来也没有）。
* 名册绑定：模拟层 `Resident.cityId` / `ResidentDuty` 与实体字段同名同义；`residentId` 直接用 `Resident.id` 即可对上。
  注意实体 `duty` 存的是 `ResidentDuty.name()`（`CITIZEN` / `SOLDIER` / `KING` / `LEADER`），大写。
* 渲染：新种族 = `RaceProfile` 加一行 + `ResidentEntityTypes` 加一条注册；若模型不是 `HumanoidModel`（如掠夺者），
  `RaceProfile` 需要再加「模型工厂 / 渲染器类型」字段，`ResidentEntityRenderers` 按字段分派。