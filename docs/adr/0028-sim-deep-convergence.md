# 0028 sim 纵深收口：门面迁移、接口瘦身、SandboxSim 拆分

## 状态

部分落地：`SandboxSim` 和居民行为实现分别位于 `sim.internal` 和 `sim.internal.behaviour`；接口瘦身仍以 §3.3 为目标。第 1、2 节保留设计时的基线。

前置：ADR 0001（模拟核心纯 Java）、ADR 0023（居民行为层）、ADR 0027（sim 对外契约：三扇门 + 端口化）。
0027 的阶段 0–4 已合入（#168、#173），公开面从 40 涨到 **53**——因为 0027 只断了反向边、把 GameTest 挪到门面，没动「外部直接 import sim 内部类型」。本条处理的就是剩下的三件事。

## 1. 背景与目标

0027 定的门面已经存在（`SimHost` / `SimView` / `SimControl`），但**门面只是并列选项，不是唯一入口**：

- 8 个生产包仍在直接 `import com.yumo233.worldbox.sim.SandboxSim;`，把 `SandboxSim` 当 God object 用；
- `SandboxSim` 同时 `implements` 两个门面接口，于是**每个契方法在接口和实现类上各声明一次**，脚本按调用点归属统计，接口上的那份就变成「没人用的候选可收口」；
- `SandboxSim.java` 已经涨到 **3505 行**，一个类压着配置/状态/视图/控制/选址/存档/名册/野兽/tick/日结/军队/外交/出兵/快照 十四件事。

目标三件，按依赖顺序执行：

1. **门面迁移**：8 个生产包 26 个文件从 `SandboxSim` 迁到 `SimHost`/`SimView`/`SimControl`，`sim_public_type_count` 从 53 收到 **38**（契约层）。
2. **接口瘦身**：删/移 `SimView`/`SimControl`/`SimTerrain` 上 19 个没有外部调用方的真方法，把重复声明收成一处；`候选可收口` 清零。
3. **SandboxSim 拆分**：拆成 12 个新内部类（并复用已有 `DiplomacyOffice`/`EventLog`/`CreatureLedger`），单类最大 ~600 行，内部类迁 `sim.internal` 并收紧可见性。

三件必须按 1 → 2 的顺序：先让外部调用点落到接口类型上，脚本才能把方法记为「接口被用」，接口瘦身才有准确依据；拆分放最后，因为它只改 sim 内部结构，对外读数不该再变。

## 2. 设计时基线（`python tools/sim_surface_report.py` 实跑）

### 2.1 头部读数

```
repo_root: C:\Users\Administrator\orca\workspaces\小游戏mod\snaggletooth
scanned_java_files: 575
sim_package: com.yumo233.worldbox.sim
sim_type_count: 126
sim_production_type_count: 95
sim_production_public_method_count: 434
sim_public_type_count: 53
sim_public_method_count: 441
external_package_count: 14
reverse_edge_count: 0
reverse_edge_count_all: 4
reverse_edge_count_test_only: 4
gametest_class_count: 40
gametest_sim_import_count: 120
fqn_reference_count: 1
fqn_javadoc_reference_count: 2
reverse_edge_count_fqn_inclusive: 4
sim_production_outbound_file_count: 0
```

两个可以直接读出来的事实：

- `reverse_edge_count: 0` 且 `sim_production_outbound_file_count: 0`：sim 生产代码已经**一条外部 import 都没有**，0027 的反向边目标达成。剩下的 4 条 `reverse_edge_count_all` 全部是 `reverse_edge_count_test_only`（`client.ui`、`god`、`net`、`sandbox` 由 sim 自己的测试 import 诱导），不在本条射程。
- `sim_public_type_count: 53` 是「被包外 import 到的 sim 类型数」，**不是** sim 的公开类型总数。53 里只有 38 个该留在契约层，另外 15 个是内部实现类漏出去了。

### 2.2 53 个公开类型的构成：15 个内部 + 38 个契约

用报告同一份 import 归属表分类（分类规则见 3.1）。**内部 15 个**：

| sim 类型 | 包外 import 它的包 |
|---|---|
| `SandboxSim` | advisor, build, command, entity, game, god, net, sandbox |
| `CreatureLedger` | command, entity, net |
| `DiplomacyOffice` | advisor, command, net |
| `EventLog` | command |
| `ResidentPlacement` | net |
| `behaviour.BehaviourCooldowns` | entity |
| `behaviour.BehaviourPlan` | entity |
| `behaviour.BehaviourRandom` | entity |
| `behaviour.IdleMotion` | entity |
| `behaviour.ResidentAnchors` | entity |
| `behaviour.ResidentBehaviour` | entity |
| `behaviour.ResidentBehaviourSelector` | entity |
| `behaviour.ResidentBehaviourState` | entity |
| `behaviour.SimPathFollower` | entity |
| `behaviour.SimPathGrid` | entity |

**契约 38 个**（保留）：门面 3（`SimHost`、`SimView`、`SimControl`）、端口 9（`SimSettings`、`SimTerrainSource`、`SimTerrain`、`SimHeightmap`、`SimRuleSet`、`SimEnvironment`、`SimStore`、`SimEventSink`）、纯工具 `SimRules`、存档 `SimStateRecord`、契约数据 24（`SimEvent`、`SimEventKind`、`SimNotice`、`SimEnding`、`SimAchievement`、`Alliance`、`AllianceBonuses`、`AlliancePalette`、`Army`、`Battle`、`City`、`CityPolicy`、`Creature`、`CreatureRaid`、`CreatureSpecies`、`CreatureState`、`DiplomacyMail`、`MailStatus`、`MailType`、`Polity`、`PolityPalette`、`Resident`、`ResidentDuty`、`ResidentNameplate`、`Stance`）。

> 38 是脚本读数的减法：53 − 15。第 5 节每步都重新跑脚本核这个数，不靠这张表背。

### 2.3 各生产包对 sim 的 import 清单（按包分组，带文件路径）

只列还在 import 内部类型的文件——迁移要动的就是这些。

**build（1 个文件）**

```
src/main/java/com/yumo233/worldbox/build/CityBuilder.java            -> SandboxSim
```

**game（1 个文件）**

```
src/main/java/com/yumo233/worldbox/game/GameService.java             -> SandboxSim
```

**sandbox（2 个文件）**

```
src/main/java/com/yumo233/worldbox/sandbox/SetupService.java         -> SandboxSim
src/main/java/com/yumo233/worldbox/sandbox/SetupSyncService.java     -> SandboxSim
```

**god（6 个文件）**

```
src/main/java/com/yumo233/worldbox/god/DisasterService.java         -> SandboxSim
src/main/java/com/yumo233/worldbox/god/GodActionService.java         -> SandboxSim
src/main/java/com/yumo233/worldbox/god/GodTarget.java                -> SandboxSim
src/main/java/com/yumo233/worldbox/god/OrderService.java             -> SandboxSim
src/main/java/com/yumo233/worldbox/god/SculptService.java            -> SandboxSim
src/main/java/com/yumo233/worldbox/god/SettleService.java            -> SandboxSim
```

**advisor（3 个文件）**

```
src/main/java/com/yumo233/worldbox/advisor/AdvisorEventSink.java     -> SandboxSim
src/main/java/com/yumo233/worldbox/advisor/AiActionService.java      -> DiplomacyOffice, SandboxSim
src/main/java/com/yumo233/worldbox/advisor/PendingOrders.java        -> SandboxSim
```

**net（2 个文件）**

```
src/main/java/com/yumo233/worldbox/net/DiplomacyService.java         -> DiplomacyOffice, SandboxSim
src/main/java/com/yumo233/worldbox/net/SimSyncService.java           -> CreatureLedger, ResidentPlacement, SandboxSim
```

**command（6 个文件）**

```
src/main/java/com/yumo233/worldbox/command/CityPolicyCommands.java   -> SandboxSim
src/main/java/com/yumo233/worldbox/command/DiplomacyCommands.java    -> DiplomacyOffice, SandboxSim
src/main/java/com/yumo233/worldbox/command/EnterSpeedPolicy.java     -> SandboxSim
src/main/java/com/yumo233/worldbox/command/EventLogCommands.java     -> EventLog
src/main/java/com/yumo233/worldbox/command/TreeCommands.java         -> SandboxSim
src/main/java/com/yumo233/worldbox/command/WorldBoxCommands.java     -> CreatureLedger, SandboxSim
```

**entity（5 个文件，12 个内部类型）**

```
src/main/java/com/yumo233/worldbox/entity/AbstractResident.java        -> SimPathFollower, SimPathGrid
src/main/java/com/yumo233/worldbox/entity/CreatureEntityService.java   -> CreatureLedger, SandboxSim
src/main/java/com/yumo233/worldbox/entity/ResidentBehaviourGoal.java   -> BehaviourCooldowns, BehaviourPlan,
                                                                          BehaviourRandom, IdleMotion, ResidentAnchors,
                                                                          ResidentBehaviour, ResidentBehaviourSelector,
                                                                          ResidentBehaviourState, SandboxSim, SimPathGrid
src/main/java/com/yumo233/worldbox/entity/ResidentDeathHandler.java   -> SandboxSim
src/main/java/com/yumo233/worldbox/entity/ResidentEntityService.java   -> SandboxSim
```

合计：**8 个生产包、26 个文件**还在 import 至少一个内部类型。其中直接 `import ...sim.SandboxSim;` 的生产文件 **24 个**；报告给 `SandboxSim` 的 `importer_files` 是 **27**，差额 3 个是 `src/test`（advisor / god / net 各一）。工单写的「约 27 个调用点」对应 27（含测试），生产口径是 24 / 26。

未列入的 5 个包（`client.ui` 7 文件、`client.render` 3、`client.pixel` 2、`far` 1、`根目录` 2）只 import 契约类型，已经是目标形态，不作迁移对象。

### 2.4 候选可收口：131 条，按成因拆开

报告的「候选可收口」段共 **131** 条（31 个类型）。按成因分：

| 成因 | 条数 | 处理 |
|---|---|---|
| `SimView` / `SimControl` / `SimTerrain` 上声明的条目 | 21 | 第 2.5 节逐条定性（13 + 5 + 3） |
| 内部实现类的公开方法/嵌套成员 | 96 | 随内部类迁 `sim.internal` + 收紧可见性后**不再算公开面** |
| 契约层自身（`SimHost` / `SimStateRecord`） | 7 | 见 2.4.1 |
| `src/test` 里 sim 包下的探针/测试类 | 7 | 测试代码，不进公开面口径 |

**131 = 21 + 96 + 7 + 7**（同一份段内逐行数出来的）。

内部 96 条按归属：`SandboxSim`（含嵌套 `Snap` 23、`ColonyChoice` 1）**55**、`DiplomacyOffice`（含 `Result` 2）**18**、`behaviour.*` **12**、`CreatureLedger` **3**、`WeightedDraw` **2**、`EventLog` **2**、`CityGrowth`/`ResidentNames`/`ResidentPlacement`/`SimRandom` 各 **1**。

第一行 21 条里，`SimView.War`、`SimView.AllianceColor` 是 `record` 声明被误算成方法，所以**真方法 19 条**。

#### 2.4.1 契约层的 7 条

```
SimHost.onServerStopping                 @SubscribeEvent，Forge 调
SimHost.HeightmapTerrain.foodYield       SimTerrain 端口在 SimHost 内嵌实现
SimHost.HeightmapTerrain.isSettleable    同上
SimStateRecord.CityRecord                record 声明行
SimStateRecord.CityRecord.policyId       record 访问器
SimStateRecord.MailRecord                record 声明行
SimStateRecord.summary                   待 Step 0 实跑核对是否真无外部调用
```

除 `summary` 外都是口径假阳性（record / 框架回调）；`summary` 定性留 Step 0 的实跑结论。

### 2.5 三个契约接口上的 21 条候选（19 条真方法），逐条定性

判据：在 `src/main` 里 grep 方法名的调用点，看调用方是**包外生产代码**、**sim 内部协作类**、还是**只有测试**。

| 接口 | 方法 | 外部调用证据 | 定性 |
|---|---|---|---|
| `SimControl` | `emitCreatureKilled` | `command/WorldBoxCommands.java:973` | 对外保留（调试指令杀野兽） |
| `SimControl` | `lastColonyRejectDay` | `command/WorldBoxCommands.java:1489`（现经 `SandboxSim` 调） | 提到门面保留 |
| `SimControl` | `biteResident` | `sim/CreatureLedger.java:646,825` | 内部协作，移出门面 |
| `SimControl` | `killSoldier` | `sim/CreatureLedger.java:665,831` | 内部协作，移出门面 |
| `SimControl` | `emitRaidStarted` | `sim/CreatureLedger.java:764` | 内部协作，移出门面 |
| `SimControl` | `emitRaidEnded` / `emitRaidResidentKilled` | 无外部调用，sim 内部 | 删 |
| `SimControl` | `emitCreatureSpawned` / `emitCreatureKilledResident` | 无外部调用，sim 内部 | 删 |
| `SimControl` | `drainGrowth` | 无外部调用，tick 内部 | 删 |
| `SimControl` | `nearestCity` | 无外部调用，选址内部 | 删 |
| `SimControl` | `recordAllianceFormed` | 无外部调用，`DiplomacyOffice` 内部 | 删 |
| `SimControl` | `resetToEmpty` | 无外部调用，`SimHost` 内部 | 移出接口，留包内 |
| `SimView` | `nextCityId` / `nextArmyId` / `nextPolityId` | 无外部调用，`snapshot`/`Army` 内部 | 从接口删，留实现类包内 |
| `SimTerrain` | `foodYield` / `isSettleable` | `SimHost.HeightmapTerrain` 实现、选址内部消费 | 留在端口（`SimHost` 内嵌实现需要） |
| `SimTerrain` | `allLand` | 无任何调用 | 删 |
| `SimView` | `War` / `AllianceColor` | `snapshot` 用的 record 声明，非方法 | Step 0 口径修掉（假阳性） |

一句话结论：19 条真方法里，2 条是「重复声明」该收到门面（`emitCreatureKilled`、`lastColonyRejectDay`），1 条 `resetToEmpty` 移出接口留包内，2 条 `foodYield`/`isSettleable` 留在端口，**14 条该从门面删除**（`SimControl` 10 + `SimView` 3 + `SimTerrain` 1）。删掉的都只是「包外没人调」，sim 内部仍在用——所以必须先拆分、把内部协作改成包内调用，才能删（顺序见第 5 节）。

## 3. 决定

### 3.1 目标形态与口径

**目标形态**（三类，边界用包 + 可见性守）：

```
com.yumo233.worldbox.sim              ← 契约层（外部唯一可 import 的包）
  SimHost / SimView / SimControl        门面
  SimSettings / SimTerrainSource / SimTerrain / SimHeightmap
  SimRuleSet / SimEnvironment / SimStore / SimEventSink      端口
  SimStateRecord / SimEvent / SimEventKind / ...             契约数据
  SimRules                                                   纯工具

com.yumo233.worldbox.sim.internal     ← 实现层（外部 import 视为缺陷）
  SandboxSim（薄壳：持有状态、串 tick、实现两扇门）
  SimState / SimConfig / SimSnapshot
  ResidentRoster / CreatureService / SiteSelector / SimStateCodec
  SimLoop / DailySettlement / ArmyService / ExpansionScheduler
  DiplomacyOffice / DiplomacyAI / EventLog
  SimRandom / WeightedDraw / ResidentNames / ResidentPlacement / CityGrowth
  behaviour.*（整包迁入）
```

`SimHost` 仍在契约包（它要碰 `net.minecraft`，是适配器），`SandboxSim` 及以下全部进 `internal`。

**口径（必须先扩，否则「清零」不可测）**。当前脚本把 sim 所有子包都算公开面，且把 `record X(...)` 声明行误当成方法，也不认 `@SubscribeEvent`。第 5 节 Step 0 出一份**只改 `tools/`** 的口径补丁（不动 `src/`），三处：

1. `sim.internal.*` 从「公开面」和「候选可收口」两段排除（与 `sim` 约定一致：内部包不算对外表面）；
2. `src/test` 下的类型不进这两段（测试不是对外表面）；
3. `record`/`enum`/`interface` 声明行不算方法（修 `War`、`AllianceColor`、`CityRecord`、`MailRecord`、`ColonyTarget`、`ResidentSpot`、`Point`、`Candidate`、`CreatureSpot`、`Result` 这 10 条假阳性）；
4. `@SubscribeEvent` 标注的方法算「框架驱动」，不算候选（修 `SimHost.onServerStopping`）。

补丁落地后，公开面 = 契约层被外部 import 的类型，候选 = 契约层上没被外部调用的方法。这样「候选 = 0」才有唯一含义：**契约层没有一个方法是没有外部调用方的**。

> 不改口径的替代方案是把内部类全做成 package-private、方法去掉 `public`。**不可行**：`SimHost`（契约包）要驱动 `internal.SandboxSim`，跨包必须 `public`；而 `SandboxSim implements SimControl` 的方法按 Java 规定必须是 `public`。硬要 package-private 只能把 `SimHost` 也塞进 `internal`，那门面就没了。所以口径扩是必需的，不是偷懒。

**目标读数**：

| 指标 | 现在 | 目标 |
|---|---|---|
| `sim_public_type_count` | 53 | **38** |
| 候选可收口 | 131（当前口径） | **0**（口径补丁后，只剩契约层真方法） |
| 8 个生产包 import 内部类型的文件数 | 26 | **0** |
| `SandboxSim.java` 行数 | 3505 | **≤ 400**（薄壳） |
| `sim_production_outbound_file_count` | 0 | 0（不许回退） |
| `reverse_edge_count` | 0 | 0（不许回退） |

### 3.2 门面迁移（#1）

**难点由易到难** = 要动的文件数 × 内部类型数 × 是否要改契约签名：

| 顺序 | 包 | 文件 | 内部类型 | 难在哪 |
|---|---|---|---|---|
| 1 | build | 1 | SandboxSim | 单文件、单类型，`CityBuilder` 只读状态 + 下单 |
| 2 | game | 1 | SandboxSim | 单文件，`GameService` 只取只读数据 |
| 3 | sandbox | 2 | SandboxSim | 要区分「开局建 sim」的写路径与「同步」的读路径 |
| 4 | god | 6 | SandboxSim | 全是 `SandboxSim sim` 参数传递，需逐个改签名 |
| 5 | advisor | 3 | SandboxSim, DiplomacyOffice | `AiActionService` 还要 `DiplomacyOffice`，得先给门面开外交查询 |
| 6 | command | 6 | SandboxSim, CreatureLedger, DiplomacyOffice, EventLog | 调试指令要写路径（`emitCreatureKilled`、`lastColonyRejectDay`），得先把这俩提到门面 |
| 7 | net | 2 | SandboxSim, CreatureLedger, DiplomacyOffice, ResidentPlacement | `SimSyncService` 要 `CreatureLedger`/`ResidentPlacement` 的内部结构，需门面出投影 |
| 8 | entity | 5 | 12 个（含 10 个 `behaviour.*`） | 行为层当前由 entity 驱动，迁移等于把行为驱动搬回 sim tick（ADR 0023 的接缝）——最难，放最后 |

**每包的标准做法**（同一套，只是量不同）：

1. `SimHost.get/peek/startEmpty` 的返回类型从 `SandboxSim` 改成 `SimControl`（写）/ `SimView`（读）；
2. 变量声明从 `SandboxSim sim` 改成 `SimControl sim` 或 `SimView sim`；
3. 消失的写方法按 3.3 加到 `SimControl`（如 `emitCreatureKilled`、`lastColonyRejectDay`）；
4. 消失的读投影按 3.3 加到 `SimView`（如 `CreatureLedger` → `List<Creature>` / `creatureCount()`）；
5. 删掉 `import com.yumo233.worldbox.sim.SandboxSim;` 及同类 import。

**每步的证明命令**（两条，都跑真输出）：

```bash
# ① 该包不再 import 任何内部类型（期望：无输出）
grep -rn --include=*.java \
  -e 'import com\.yumo233\.worldbox\.sim\.SandboxSim;' \
  -e 'import com\.yumo233\.worldbox\.sim\.CreatureLedger;' \
  -e 'import com\.yumo233\.worldbox\.sim\.DiplomacyOffice;' \
  -e 'import com\.yumo233\.worldbox\.sim\.EventLog;' \
  -e 'import com\.yumo233\.worldbox\.sim\.ResidentPlacement;' \
  -e 'import com\.yumo233\.worldbox\.sim\.behaviour\.' \
  src/main/java/com/yumo233/worldbox/<pkg>

# ② 脚本里该包那行的 sim_types_imported 只剩契约类型
python -X utf8 tools/sim_surface_report.py | sed -n '/外部包对 sim 的直接导入/,/test 侧/p'
```

**每步期望读数**（`sim_public_type_count` 逐包下降，因为该包不再 import 内部类型；若一个内部类型已无任何外部 import，就从 53 里掉出去）：

| 完成到 | `sim_public_type_count` 期望 |
|---|---|
| 起点 | 53（实跑读数） |
| + build / game / sandbox / god / advisor | 仍是 53：这些包迁完后，它们用到的内部类型都还有别的包在用，不掉 |
| + command | 视 `EventLog` 是否只剩 sim 内部而定：掉则减 1 |
| + net | 视 `CreatureLedger` / `ResidentPlacement` 的最后一个 importer 是否在 net 而定 |
| + entity | **38**（`SandboxSim` + 10 个 `behaviour.*` 的最后 importer 都在 entity；`CreatureLedger`/`DiplomacyOffice` 在前面掉完） |

> 中间那几行的具体数字不要背：`sim_public_type_count` 是「被 import 的类型去重后计数」，只有当某个内部类型**最后一个**外部 importer 消失时才掉。验收一律以「该包 grep 无输出 + 最终 38」为准，中间读数按实跑记录在本步 PR 描述里。

### 3.3 接口瘦身（#2）

三件事：删、收、提。

**删（14 条，包外确实没人调）**：`SimControl` 的 `biteResident`、`killSoldier`、`emitRaidStarted`、`emitRaidEnded`、`emitRaidResidentKilled`、`emitCreatureSpawned`、`emitCreatureKilledResident`、`drainGrowth`、`nearestCity`、`recordAllianceFormed`；`SimView` 的 `nextCityId`、`nextArmyId`、`nextPolityId`；`SimTerrain` 的 `allLand`。

删得掉的前提：这些方法的调用方（`CreatureLedger` 5 处：`biteResident`×2、`killSoldier`×2、`emitRaidStarted`×1；另有 `DiplomacyOffice`、`Snap`/`Army`）在拆分后是 `internal` 包内的同包协作，直接调内部类，不经过门面。**所以「删」必须在拆分之后**——这是第 5 节把拆分排在接口瘦身之后的原因；两者在同一步里落地（Step 9）也可以。

**收（4 条，重复声明收到门面）**：`emitCreatureKilled`、`lastColonyRejectDay` 从「只在 `SandboxSim` 上能用」改成「`SimControl` 上声明并实现一次」。这需要连带把 `SandboxSim` 上多余的公开副本去掉，否则脚本会把两份都记成候选。

**提（契约类型提升）**。`SimControl`/`SimView` 的签名引用内部类型；迁入 `internal` 后仍可引用可见类型，但这不等于把实现类型从契约中移除：

| 现在签名 | 问题 | 提成 |
|---|---|---|
| `SimControl.colonyTarget()` → `SandboxSim.ColonyTarget` | 内部嵌套 record 漏到契约 | 顶层 `ColonyTarget` 契约 record |
| `SimControl.setColonyTarget(...)` 收 `SandboxSim.ColonyChoice` | 同上 | 顶层 `ColonyChoice`，或收 `int x, int z` |
| `SimControl.activeResidentSpots()` / `boardResidentSpots()` → `SandboxSim.Spot` / `ResidentSpot` | 同上 | 顶层 `ResidentSpot` / `BoardSpot` 契约 record |
| `SimControl.creatures()` → `CreatureLedger` | 内部台账整对象外泄 | `List<Creature> creatures()` 或 `CreatureView` 只读投影 |
| `SimControl.diplomacy()` → `DiplomacyOffice` | 同上 | `DiplomacyView`（查关系/邮件/宣战冷却的只读面）+ 写方法收进 `SimControl` |

> 这一格是本条风险最高的设计点：`DiplomacyOffice` 被 advisor/command/net 三个包 import、`CreatureLedger` 被 command/entity/net 三个包 import，整对象换成投影会改这三对包里的全部调用点（候选段里它俩尚属「内部实现」的条目分别 18 / 3 条）。方案二选一：(a) 出 `DiplomacyView`/`CreatureView` 只读接口，内部类实现它；(b) 保留 `DiplomacyOffice`/`CreatureLedger` 为契约类型（那 `sim_public_type_count` 目标就从 38 调到 40，且 96 条内部候选里少 21 条：`DiplomacyOffice` 18 + `CreatureLedger` 3）。**建议 (a)**，与本条「契约层只放数据与门面」一致；实施前请主人拍这一条。

**瘦身后 `SimControl` 的公开面**（只留外部实调的方法，`SimTerrain` 的 `foodYield`/`isSettleable` 保留）：读类（`creatures`、`residentsOf`、`resident`、`residentCount`、`maxResidentId`、`nearestResident`、`currentState`、`achievements`、`ending`、`battleTotal`、`foodYieldAt`、`isSettleable`、`maxCities`、`maxGameDays`、`playerPolityId`、`seed`、`settleMinDistance`、`pendingJumpDays`、`lastColonyReject`、`lastColonyRejectDay`、`colonyTarget`、`lastExpansionChoice`、`isInTruce`、`canDeclareWar`、`diplomacy`）+ 写类（`tick`、`pollAdvance`、`setSpeed`、`setStance`、`setCityPolicy`、`setMaxGameDays`、`setPlayerPolity`、`bindPlayerPolity`、`setSettleMinDistance`、`setColonyTarget`、`declareWar`、`formAlliance`、`orderArmy`、`orderAttack`、`orderExpand`、`spawnArmy`、`foundCity`、`foundCityForce`、`restoreState`、`drainBattles`、`emitCreatureKilled`、`activeResidentSpots`）+ 端口（`achievements`、`ending` 已含）。

### 3.4 SandboxSim 拆分（#3）

现状 3505 行，区段与目标类映射（行号是 `SandboxSim.java` 的分节注释行，实读）：

| 区段（行） | 行数 | 内容 | 目标类 |
|---|---|---|---|
| 36–41 配置 | 6 | seed/size/terrain/rules 等不可变 | `SimConfig` |
| 42–243 状态 | 202 | 城市/军队/政体/立场/事件/成就/队列/居民表/野兽/殖民地 | `SimState` |
| 244–276 构造 | 33 | 建 state、绑规则、种随机 | `SandboxSim`（薄壳） |
| 277–471 视图 + 只读探针 + 终局成就 | 195 | `SimView` 实现、`recentEvents`、`allianceLevel`、`ending`、`achievements` | `SimSnapshot`（+ 薄壳委托） |
| 472–492 控制 | 21 | `foundPolity`/`foundCity`/`orderExpand` 委托 | `SandboxSim`（薄壳） |
| 493–716 殖民落点 | 224 | 选点、扩张记录、拒绝原因、`setCityPolicy` | `SiteSelector` |
| 717–1329 存档 | 613 | `resetToEmpty`、`restoreState`、`currentState`、终局/殖民地/外交/野兽导出还原 | `SimStateCodec` |
| 1330–1714 名册 | 385 | `Spot`/`ResidentSpot`、`residentsOf`、生成/移除、`activeResidentSpots` | `ResidentRoster` |
| 1715–1930 野兽层 | 216 | `creatures()`、野兽 tick、`biteResident`、`killSoldier`、raid 事件 | `CreatureService` |
| 1931–2158 契约外小工具 | 228 | `setStance`、`settleMinDistance`、`marchSpeed`、`seed`、`pollAdvance` 等访问器 | `SandboxSim`（薄壳）/ `SimConfig` |
| 2159–2238 主循环 | 80 | `tick()`、日切、`pollAdvance` 主体 | `SimLoop` |
| 2239–2357 ①城市日常 | 119 | 人口/成长/饥饿/饥荒 | `DailySettlement` |
| 2358–2554 ③军队 | 197 | 行军、遭遇、战斗结算 | `ArmyService` |
| 2555–2703 ④自动分城 | 149 | AI 自动扩张决策 | `ExpansionScheduler` |
| 2704–2894 ⑤AI 外交 | 191 | 结盟/宣战/停战决策 | `DiplomacyAI` |
| 2895–2962 ⑥AI 出兵 | 68 | AI 军队指令 | `DiplomacyAI` |
| 2963–3059 内部工具 | 97 | `recomputePolityTroops`、`isAtWar`、`requireCity` | 各归属类 |
| 3060–3317 外交实现 + 内部 | 258 | `formAlliance`、`declareWar`、停战、淘汰、事件发射 | `DiplomacyOffice`（已有，接收） |
| 3318–3505 快照 | 188 | `Snap implements SimView`（不可变） | `SimSnapshot` |

**依赖方向（单向，不许回头）**：

```
SimHost ──> SandboxSim（薄壳）──┬─> SimLoop ──┬─> DailySettlement ──> SimState
                              │            ├─> ArmyService ──────> SimState
                              │            └─> ExpansionScheduler ─> SiteSelector
                              ├─> SiteSelector / ResidentRoster / CreatureService
                              ├─> SimStateCodec ──> SimState（+ 端口 SimStore 做 I/O）
                              ├─> DiplomacyOffice ──> DiplomacyAI
                              └─> SimSnapshot（只读拷贝）
SimState / SimConfig / SimRandom / WeightedDraw / ResidentNames / EventLog：叶子，不依赖任何人
```

**拆分步骤**（每步一个可独立合入、行为不变的 PR；第 5 节给统一验收）：

| Step | 搬什么 | 手法 |
|---|---|---|
| S1 | 状态字段 → `SimState` | 字段整体搬，`SandboxSim` 留 `private final SimState state` 和同名字段访问改写；纯机械 |
| S2 | 配置 → `SimConfig` | 6 行不可变字段 + `seed()/size()/rules()` 访问器 |
| S3 | 快照 → `SimSnapshot` | `Snap` 类改名升级成顶层类，`implements SimView`；`snapshot()` 返回它 |
| S4 | 名册 → `ResidentRoster` | 迁 1330–1714；`SandboxSim` 的对应方法变一行委托 |
| S5 | 野兽 → `CreatureService` | 迁 1715–1930；`CreatureLedger` 依赖注入 |
| S6 | 选址 → `SiteSelector` | 迁 493–716；`foodYieldAt`/`isSettleable` 留 `SimTerrain` 实现 |
| S7 | 存档 → `SimStateCodec` | 迁 717–1329；纯函数式 `encode(state)` / `decode(record, state)` |
| S8 | 主循环/日结/军队/分城/外交 AI → `SimLoop` + `DailySettlement` + `ArmyService` + `ExpansionScheduler` + `DiplomacyAI` | 迁 2159–2962 + 2963–3059；**行为最敏感，一次只搬一个子系统**，S8a 主循环、S8b 日结、S8c 军队、S8d 分城、S8e 外交 AI |
| S9 | 收口 | 全部内部类迁 `sim.internal`；`SandboxSim` 删多余公开副本；`SimControl`/`SimView`/`SimTerrain` 按 3.3 瘦身；口径补丁（Step 0）已在，跑脚本核目标读数 |

S9 实测：`sim/internal/SandboxSim.java` 为 **340 行**（目标 ≤ 400），搬出的 43 个方法在 `SandboxSim` 中保留单行委托。`sim_public_type_count: 38`，`sim_production_outbound_file_count: 0`，`reverse_edge_count: 0`。这些读数不代表 §3.3 的接口瘦身或「候选可收口 = 0」已经验收。

## 4. 风险与不做的事

**风险**

1. **行为漂移**。S8 搬的是 tick 主链，`SandboxSim` 里字段和方法高度互引（`states`、`notifiedDeaths`、`pendingBattles` 之类），机械搬迁容易把「读旧值/写新值」的时序搬错。缓解：S8 按子系统拆 5 个 PR，每个 PR 只做「方法体原样搬 + 参数显式化」，不重写逻辑；验收跑 GameTest 全量子集（sim 相关 40 类）。
2. **契约投影方案未拍板**。3.3 的 `DiplomacyView`/`CreatureView` 两种取舍影响 `sim_public_type_count` 目标（38 或 40），并牵动 advisor/command/net 三个包对 `DiplomacyOffice`、`CreatureLedger` 的全部调用点。**实施前要主人拍这一条**。
3. **口径补丁会改历史报告数字**。`docs/reports/item234-sim-contract.md`、`item253-fqn-metric.md` 里贴的是旧口径原始输出；补丁合并后旧报告数字会与脚本不符。处置：旧报告**不改**（它们是历史快照），新 ADR 与本条 Step 0 的 PR 描述里注明「口径版本 v2，旧报告为 v1 快照」。不新增强制校验脚本去比旧报告，避免假红。
4. **`sim_production_outbound_file_count` 回退**。拆 `SimStateCodec`/`SimStore` 时容易把 `net.minecraft` 或外部包拖回 sim。红线：sim 生产代码外部 import 数必须保持 **0**，每步都跑脚本核。
5. **entity 迁移牵扯 ADR 0023 接缝**。`behaviour.*` 从 entity 搬回 sim，等于把「居民行为由谁驱动」翻过来。若主人不愿动这条接缝，退路：`behaviour.*` 留 `sim.behaviour` 作为**受控契约子包**（外部可 import，但只允许 entity），此时 `sim_public_type_count` 目标是 **48**（38 + 10），候选相应多 12 条内部类候选——需要在 ADR 里显式降级目标。

**不做的事（与 0001 / 0023 / 0027 一致）**

- 不碰 `worldgen`（`SandboxChunkGenerator` 的地形生成逻辑一行不动）。
- 不改 murmur 哈希与任何存档格式语义：`SimStateRecord` 的字段顺序/编码不变，`SimStateCodec` 只搬代码不改字节。存档兼容由现有 `SimStore` v1/v2 迁移逻辑负责。
- 不改 `SimRules` 的任何常量与数值平衡。
- 不动 `net` 的包体格式（`SimSnapshotPayload`/`SimSnapshot` 字段集合不变）。
- 不顺手重构 `gametest`（0027 阶段 3 已完成，120 条 import 全是契约类型，不在本条射程）。
- 不为了「单类行数」强拆：拆分只按职责边界，不按行数切。
- 本 ADR 不开实现 PR；实现按第 5 节逐 PR 走，每个 PR 自带脚本读数。

## 5. 分步落地与验收

顺序与依赖（每步一个 PR，`docs/` 或 `src/` 各自独立）：

| 步 | 内容 | 改动面 | 验收命令 | 期望读数 |
|---|---|---|---|---|
| Step 0 | 报告口径 v2（排除 `sim.internal`/`src/test`、修 record 假阳性、认 `@SubscribeEvent`） | `tools/sim_surface_report.py` | `python -X utf8 tools/sim_surface_report.py` | 头部读数**全部不变**（575/126/95/434/53/441/0/4/40/120）；候选段只余契约层条目——即上面 21（三接口）+ 7（SimHost / SimStateRecord）两组中被判定为真方法的那些，`type.method` 列表里不再出现任何 `sim.internal`、`behaviour.*`、`*Test` 条目。**具体条数以该 PR 里贴的原始输出为准，本文不预设数字**（口径改的是分母，不是把 131 减去一个我手算的差） |
| Step 1–8 | 门面迁移，逐包（3.2 表） | 1–6 个外部文件/包 | `grep` 该包无内部 import；`py -X utf8 tools/sim_surface_report.py` | 该包 `sim_types_imported` 不含内部类型；`sim_public_type_count` 只在该类型最后一个 importer 消失时下降；entity 完成后 **38** |
| Step 9 | 接口瘦身 + 内部类迁 `sim.internal` + `SandboxSim` 收薄 | `sim` 包 | `python -X utf8 tools/sim_surface_report.py` + 云端 CI（本机不起 JVM） | `sim_public_type_count: 38`；候选可收口 **0**；`SandboxSim.java` ≤ 400 行；`sim_production_outbound_file_count: 0`；`reverse_edge_count: 0` |

**构建与测试不在本机跑**（本机不起 JVM）。每步的编译 + GameTest 走云端 workflow，PR 必须绿；本机只跑 `tools/sim_surface_report.py` 这类纯静态脚本。

**回归红线**（每步都核，任一破了就退回）：

```bash
python -X utf8 tools/sim_surface_report.py | grep -E 'sim_production_outbound_file_count|reverse_edge_count:|sim_public_type_count'
# 期望：sim_production_outbound_file_count: 0 / reverse_edge_count: 0 / sim_public_type_count 单调不增
```

## 6. 数字出处

本文所有读数来自一次实跑：

```bash
python -X utf8 tools/sim_surface_report.py
```

输出 539 行，头部读数见 2.1，候选可收口段 131 行见 2.4 的分类，per-package import 清单见 2.3、2.5（`src/main` 下真实文件路径）。`SandboxSim.java` 3505 行来自 `wc -l`，分节行号来自对同一文件的 `grep -nE '// -{6,}'`。没有手算数字；3.1 表格区分设计时基线与目标，S9 的实测读数见 3.4。

