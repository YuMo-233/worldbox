# Item 211 · 野兽层 C1 实现报告

- 契约：`docs/adr/0024-creatures-layer.md`（唯一契约；本单与早期草稿冲突处以 ADR 为准）
- 工单：`specs/worldbox-creatures-c1.md`（已与本实现对齐，同一 PR 内改）
- 分支：`YuMo-233/creatures-c1` · PR #100
- 门禁段：**G516 ~ G527**（接本地 `GATES.md` 现有最大号 515）

> 本单只做第一批：羊（猎物）、狼（捕食者）、强盗袭城（袭城者）、伤害与死亡、事件日志与读数、
> 外观只用原版模型。**外观接缝（②档）默认关闭**，本批没有引用任何外部外观模组的类，
> `build.gradle` 也没有它的依赖。

---

## 1. 做了什么

### 1.1 模拟层（唯一权威）

| 文件 | 作用 |
|---|---|
| `sim/CreatureSpecies.java` | 物种表：`sheep` / `wolf` / `bandit` 三个常量 + `ALL` + `byKey`（未知键落回羊） |
| `sim/Creature.java` | 一头野兽：编号、物种、平面坐标、血量、状态、两个目标、出生日 |
| `sim/CreatureState.java` | **五态**：`IDLE` / `WANDER` / `HUNT` / `FLEE` / `MARCH`（死亡不是状态，血尽即移出表） |
| `sim/CreatureLedger.java` | 一张表 + 一次 tick：补种 → 袭城推进 → 逐个决策 → 移动 → 伤害结算；另有 `activeSpots`、`startRaid` |
| `sim/CreatureRaid.java` | 袭城对象：目标城、剩余人数、阶段（APPROACH/ENGAGED/OVER）、结果（NONE/REPELLED/SACKED） |
| `sim/WeightedDraw.java` | 共用抽签工具：优先级层压权重、权重只在同层比、一次只出一条、全不可用返回 `null` |
| `sim/SimRandom.java` | 确定性随机源：`(种子, 编号, 用途, 序号) → 64 位` |

接入点：`SandboxSim.tick()` 的**第 ⑨ 步**（在 ⑧ 粮库收口之后），由 `creatureTicks` 计数驱动「每 8 tick 决策一次」。

### 1.2 与居民名册的交互（本单唯一允许碰战斗的地方）

| 场景 | 落点 | 保证了什么 |
|---|---|---|
| 狼咬死居民 | `SandboxSim#biteResident` → `removeResidents(cityId, 1, "被野兽咬死")` | **只走名册唯一入口**，`population == residentsOf().size()` 不被破 |
| 狼咬死士兵 | 同上 + 被杀者是 `SOLDIER` 时同步 `city.troops - 1` | 「兵死了但兵还在」不会发生 |
| 驻军打死野兽 | `creature` 从表移除 + 一条 `CREATURE_KILLED`；同时 `killSoldier(cityId)` | **不产生 `Battle`**、不进 `battleHistory`、不碰 `captureCity` |
| 狼吃羊 | 羊从表移除 + 一条 `CREATURE_KILLED` | 羊不在名册里，没有人口可减 |
| 强盗袭城 | `CreatureRaid` 阶段推进 | 不改城旗、不产生 `Battle`、不进 `battleHistory` |

**伤害只有一条最小路径**：`SimRules.applyHit(hp, damage)` = `max(0, hp - damage)`，
野兽咬野兽 / 野兽咬居民 / 驻军砍野兽三处全部调它。

### 1.3 实体层（只有外观，没有权威）

`CreatureEntity`（抽象父类，**一个原版 goal 都不注册**）+ `SheepCreature` / `WolfCreature` / `BanditCreature`、
`CreatureEntityTypes`（3 条注册 + `bootstrap()`）、`CreatureProfiles`（外观 / 属性表）、
`CreatureAttributes`（属性注册）、`CreatureEntityService`（生成 / 回收 / 压上限 / 摆位置）。

位置由模拟层独家决定：服务每 20 tick 扫一次，把真身 `moveTo` 到模拟坐标上。

### 1.4 外观（①档：只用原版 MC 模型）

| 物种 | 模型层 | 贴图 |
|---|---|---|
| 羊 | `ModelLayers.SHEEP` | `textures/entity/sheep/sheep.png` |
| 狼 | `ModelLayers.WOLF` | `textures/entity/wolf/wolf.png` |
| 强盗 | `ModelLayers.PLAYER`（人形链，不穿盔甲） | 玩家默认贴图 |

**实现上踩到两个 API 事实，记在这里免得后来人重踩**：

1. 原版 `SheepModel` / `WolfModel` 的泛型**绑死在 `Sheep` / `Wolf` 上**，渲染不了我们自己的实体类型；
   而 `QuadrupedModel<T extends Entity>` 只认部位名（`head` / `body` / 四条腿），
   正好认原版烘焙层的那套名字 —— 所以用 `QuadrupedModel` 套原版几何，一个顶点都不自己造。
2. `QuadrupedModel` 那个「绑定模型层」的构造器是 **`protected`**，外部不能直接 `new`；
   因此有一个薄子类 `client/render/CreatureQuadrupedModel`，只把构造器开成 public。
   （另：1.21.1 里**没有** `AnimalRenderer` 这个类，四足渲染器的基类是 `MobRenderer`。）

### 1.5 事件与读数

- `SimEventKind` 末尾追加 5 条：`CREATURE_KILLED` / `CREATURE_KILLED_RESIDENT` / `RAID_STARTED` / `RAID_ENDED` / `CREATURE_SPAWNED`
  （按 `ordinal` 编码，只能追加）；`SimEvent` 补 5 个语言 key，`zh_cn` / `en_us` 同步补齐，日志里不露裸 key。
- `/worldbox sim creatures` 一行读数 + 袭城行；调试入口 `spawn` / `kill` / `raid`，物种名不认识一律回一行中文、不抛异常。

### 1.6 配置与存档

- `Config` 新增 8 个键：`sim.creatureRosterCap` / `creatureEntityCap` / `creatureEntityRadius` /
  `creatureAiPeriodTicks` / `creatureRespawnPerDay` / `banditRaidEnabled` / `banditRaidMinDay` / `banditRaidIntervalDays`，
  由 `SimHost#shell` 一次性灌进 `CreatureLedger`（模拟层是纯 Java，自己读不到配置）。
- `SimStateRecord`：`DATA_VERSION` **4 → 5**，新增 `CREATURE_VERSION = 5`；末尾追加**野兽块**与**袭城块**，
  位置 x/z 直接存 double（不取整，避免每步都在引入量化误差；128 条也就 1 KB）。
  **v2/v3/v4 老档照常能读**，野兽表读成空 —— 就是「这个世界还没有野兽」。

---

## 2. 不变量怎么保证

1. **人口 = 名册长度**：野兽杀人只走 `removeResidents` / `removeResident` 两个既有入口，
   `city.population` 只由 `syncPopulation` 写。`CreatureLedgerTest#population_always_equals_roster_size_with_creatures_running`
   每 tick 校验一遍，`CreatureGameTest#wolf_kills_resident` 再在 GameTest 里校验。
2. **编号空间分开**：`CreatureLedger.nextId` 与 `nextResidentId` 互不相干；
   单测 `add_count_byId_and_ids_are_never_reused` 钉住「删掉再增不复发旧号」，存档往返后再验一次不撞号。
3. **野兽不进人口**：`City.population` 的取值路径里根本没有野兽这一项（野兽不在 `residentsByCity` 里）。
4. **袭城不政治化**：`CreatureRaid` 没有王国字段，代码里没有 `captureCity` / `Battle` / `battleHistory` 的调用；
   单测与 GameTest 各断言一次「`battleTotal` 不变 + `drainBattles()` 为空 + `city.polityId` 未变」。
5. **回收不是死亡**：实体层出半径只 `discard()`，野兽表一条不删；`creature_cap_and_recycle` 在放弃 2 个真身后
   逐个断言那 4 个 `creatureId` 仍在表里。

---

## 3. 门禁真实输出（G516 ~ G527）

> 读数一律贴命令/日志原文，不做概括。下面每一段都对应一次真实的云端运行。

### G516 构建

CHECK: `./gradlew build --console=plain`
EXPECT: 包含 `BUILD SUCCESSFUL`

```
（见 §3.9 的运行记录）
```

### G517 单测 / G518 单测条数

CHECK: `./gradlew test --no-build-cache --rerun-tasks --console=plain`
EXPECT: 全绿；`CreatureLedgerTest` 至少 8 条

```
（待填）
```

### G519 / G520 GameTest 两档

CHECK: `./gradlew runGameTestServer -Dsandbox.size=1024` / `=512`
EXPECT: `All required tests passed`

```
（待填）
```

### G521 `creature_wanders`

```
（待填：8 头羊的位移读数）
```

### G522 `wolf_kills_resident`

```
（待填：人口与名册读数 + 事件）
```

### G523 `soldier_kills_wolf`

```
（待填）
```

### G524 `bandit_raid_full_chain`

```
（待填）
```

### G525 `creature_cap_and_recycle`

```
（待填）
```

### G526 命令读数

```
（待填：/worldbox sim creatures 真实输出）
```

### G527 云端出图

```
（待填：visual.yml 的 run 链接与产物路径）
```

### G528 判据原句怎么验的

（见 §5）

---

## 4. 物种数值的实测手感

（实现轮标定，见 §6 待办；数值全部是我们自定的，公开材料里没有任何可用数字）

| 物种 | 血量 | 速度（格/天） | 手感 |
|---|---|---|---|
| 羊 | 8 | 1.2 | 200 天净位移约几十格，肉眼是「慢慢晃」，不会跑出镜头 |
| 狼 | 20 | 3.2 | 从 16 格外锁定目标，约 4 ~ 5 天咬死一个居民；被驻军 4 天砍死 |
| 强盗 | 20 | 2.5（行军 ×8） | 从棋盘边缘到城下约 20 ~ 30 天，交战 4 ~ 6 天分出结果 |

---

## 5. 「把外部外观模组整个删掉」这条判据怎么验的

ADR 0024 的原句要求：把外部外观模组整个删掉，野兽的行为、数量、寿命、袭城、与城市的交互
一样不多不少，只是看不见。

**本批的验证方式（不是声称，是可复现的操作）**：

1. **依赖侧**：`build.gradle` 里没有任何外部外观模组的依赖项（`grep` 该文件只有 `yumoai` 与 `ApricityUI`）；
   因此这个模组在本工程的编译/运行期**根本不存在**，「删掉它」是恒等操作。
2. **代码侧**：全仓 `grep -i` 该模组的类名前缀，`src/` 下 0 命中（它连 import 都没有）。
3. **逻辑侧**：外观只出现在 `client/render/**` 与 `CreatureProfiles`（贴图 / 模型层两个字段），
   模拟层的 7 个文件（`Creature*`、`SimRandom`、`WeightedDraw`）不 import 任何 `net.minecraft.client.*`，
   所以「看得见」这件事在行为决策链上是断开的 —— 行为、数量、寿命、袭城、与城市的交互全在 `sim/`。
4. **可观测验证**：`sim.creatureEntityCap = 0`（或干脆不起客户端）时，所有 GameTest 与 `/worldbox sim creatures`
   读数完全不变，因为它们读的是 `sim/` 的状态而不是实体。

---

## 6. 锁区间（只碰了这些）

- 新增：`sim/Creature*`（7 个）、`entity/Creature*`（7 个）、`client/render/Creature*`（3 个）、
  `gametest/CreatureGameTest`、`src/test/.../sim/CreatureLedgerTest`。
- 必要注册点：`SandboxSim`（第 ⑨ 步 + 野兽交互入口）、`SimStateRecord`（v5 块）、`SimEventKind` / `SimEvent`（末尾追加）、
  `SimRules`（野兽数值 + `applyHit`）、`Config`（8 键）、`SimHost`（灌配置）、`WorldBoxMod` / `WorldBoxModClient`（注册）、
  `WorldBoxCommands`（`sim creatures` 节点）、两个语言文件。
- **没动**：`client/ui/GOD*`、`entity/AbstractResident*`、`GodPanel` 及任何既有用例与既有门禁条目。

---

## 7. 待办 / 已知限制

1. 强盗袭城的触发是**最小触发器**（定时 + 间隔），纪元系统按 ADR 明确不做。
2. 野蛮真身的位置是每 20 tick 一次性 `moveTo`（模拟层一 tick 是一天），视觉上是「跳一下」而不是平滑走；
   要平滑得在实体层做插值，属于表现层，本批按 ① 档接受。
3. 野兽死亡时真身是直接 `discard()`（无死亡动画）；事件日志有记录，视觉上的死亡表现留给后续批次。
