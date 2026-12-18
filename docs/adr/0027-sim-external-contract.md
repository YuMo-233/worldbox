# 0027 sim 对外契约：三扇门加端口化反向依赖

## 状态

反向依赖已收口：`reverse_edge_count: 0`，`sim_production_outbound_file_count: 0`。`SandboxSim` 等实现已迁入 `sim.internal`，但 GameTest 仍有直接引用内部类型的例外。下文保留设计时的基线与分阶段验收目标。

## 背景

`sim` 包（`com.yumo233.worldbox.sim`）对外不是一个入口，而是一大片。脚本实测：外部 **14** 个包 import sim，sim 又反向 import 其中 **7** 个，形成 **7** 条双向环（`reverse_edge_count: 7`）。sim 的公开面也宽：**40** 个公开类型、**406** 个公开方法被包外引用（生产侧 69 个类型、401 个方法）。

ADR 0001 定过「模拟核心纯 Java、不碰 `net.minecraft`」。核心确实守得住，但适配层为了取配置、读对局规则、取地形、发事件、同步包体，把外部包反向 import 回来，环就是这么来的。0001 也预告过「要写一层投影/适配」，本文就是给这层定对外契约。

设计时基线（全部来自 `tools/sim_surface_report.py` 原始输出，贴在 `docs/reports/item234-sim-contract.md`）：

- sim 生产代码里带出边的只有 **2** 个文件：
  - `SimHost.java`：`Config`、`advisor.AiActionService`/`PendingOrders`、`far.SandboxHeightmapFactory`、`game.GameService`/`GameRules`、`sandbox.SandboxDimension`/`SandboxHeightmap`/`SandboxParams`/`SimSavedData`、`worldgen.SandboxChunkGenerator`；
  - `SimSyncService.java`：`game.GameSavedData`/`GameService`、`god.GodPermissions`、`net.SimSnapshot`/`SimSnapshotPayload`、`sandbox.SandboxDimension`。
- **7** 条反向边各自的包外调用文件，见脚本「反向边」段：advisor（8 文件）、far（1）、game（1）、god（7）、net（3）、sandbox（2）、根目录（1）。
- GameTest 侧：**34** 个类、**107** 条 sim import，是最大越界者，import **26** 个 sim 类型。

> 口径对齐：工单背景写的是「32 个 GameTest 类 / 94 条 sim import」，脚本实测为 **34 / 107**。以脚本为准：脚本扫 **454** 个 java 文件，按 `src/main` 下带 `@GameTest` 注册注解的文件计类，按 sim 的 import 语句条数计。

## 决定

### 1. 对外只有三扇门，其余降为内部

**门面（唯一入口，外部只准从这里进）**

- **`SimHost`** —— 宿主 / 生命周期：取实例（`get` / `peep`）、推进（`advance` / `onServerTick`）、存盘（`saveNow` / `savedState` / `clearSaved`）、跳转（`jump`）、开世界（`startEmpty` / `spawnWildPolities`）、取只读视图（`view`）。它是 sim 里唯一碰 `net.minecraft` 的类。
- **`SimView`** —— 只读快照：读天、读城、读军、读王国、读事件、读速度，`snapshot()` 供同步取一份不可变快照。**先取快照再读**，不把可变引用漏出去。
- **`SimControl`** —— 写入指令，只在主线程用：建城 / 建国、下攻击与扩张指令、改城策、调速度、重置、恢复状态。

**契约数据（跨边界的只读值，外部可读不可改）**

- 事件词汇：`SimEvent`、`SimEventKind`。
- 由 `SimView` 吐出、由 `SimControl` 接收的值类型：`Alliance`、`AllianceBonuses`、`Army`、`Battle`、`City`、`CityPolicy`、`Creature`、`CreatureRaid`、`CreatureSpecies`、`CreatureState`、`DiplomacyMail`、`MailStatus`、`MailType`、`Polity`、`PolityPalette`、`Resident`、`ResidentDuty`、`ResidentNameplate`、`Stance`。
- 纯函数工具：`SimRules`（无状态、只算）；接口 `SimTerrain`（`allLand`）。

**内部（包外不许直接 new、不许直接调）**

`SandboxSim`、`DiplomacyOffice`、`CreatureLedger`、`EventLog`、`SimSyncService`、`SimRandom`、`WeightedDraw`、`ResidentNames`、`ResidentPlacement`、`CityGrowth`、`SimHost.HeightmapTerrain`、`SandboxSim.Snap`、`behaviour.*`。实体层与模拟层之间的协作已由 [ADR 0025](0025-shared-entity-and-movement-layers.md) 定过接缝，本文不重设。

落地手段：把 sim 的内部实现迁入 `com.yumo233.worldbox.sim.internal` 子包，并通过可见性约束外部调用。包名本身不禁止 import：`Item310WarRoundsGameTest` 仍直接 import `sim.internal.WarState`。

### 2. 7 条反向依赖改端口，sim 不再 import 外部包

先做最大的一刀：**把 `SimSyncService` 从 sim 迁出**。它是包同步驱动，本质是 net 侧的事——构造 `SimSnapshot`、发 `SimSnapshotPayload`、查 `GodPermissions`、读 `GameSavedData`。迁到 `net`（`net.SimSyncService`）之后，`net`、`god` 两条反向边直接消失，且不新增任何端口。

迁出后 sim 只剩 `SimHost.java` 带出边，逐个反转为「sim 定义接口、外部实现」的端口：

| 外部包 | sim 现在 import | 改为 sim 定义的端口 | 谁实现 / 谁改 | 顺序 |
|---|---|---|---|---|
| 根目录 | `Config`（`SIM_*`） | `SimSettings`（按类型取配置值） | 根目录 `Config` 适配，`WorldBoxMod` 注入 | 1 |
| far | `SandboxHeightmapFactory`（建高度图） | `SimTerrainSource`（`buildHeightmap`） | far 实现 | 2 |
| game | `GameRules`、`GameService.state(server).rules()` | `SimRuleSet`（读对局规则） | game 适配 | 3 |
| sandbox | `SandboxDimension.KEY`、`SandboxParams`、`SandboxHeightmap`、`SimSavedData` | `SimEnvironment`（参数 / 种子；维度不进端口，由 `SimHost` 直接持有）、`SimStore`（存取盘） | sandbox 实现 | 4 |
| advisor | `AiActionService`、`PendingOrders`（按天执行待办） | `SimEventSink`（`onDayTick` 等 sim 事件回调） | advisor 实现 | 5 |
| worldgen | `SandboxChunkGenerator.effectiveSeed` | 收进 `SimEnvironment`（可选） | worldgen 实现 | 5（可选） |

顺序理由：先迁包（一刀断 net/god，无接口成本），再按「纯取值 → 地形 → 规则 → 环境 / 盘 → 事件回调」由易到难。`SimEventSink` 放最后，因为它要等事件词汇（`SimEventKind`）与调用点都稳定。

### 3. GameTest 迁移：107 条 sim import 改走三扇门

GameTest 在 `src/main`，是最大越界者。按它 import 的 sim 类型成四批，每批只改 gametest 文件、不改 sim：

| 批 | 目标类型 | 改法 | 验收 |
|---|---|---|---|
| A 只读断言 | `SimView`、`SimEvent`、`SimEventKind`、`SimRules` | 断言只读 `SimView` | 批内文件对这 4 类的 import = 0，GameTest 全绿 |
| B 写入操作 | `SimControl`（原直接调 `SandboxSim` 的写方法） | 写操作只走 `SimControl` | 批内文件的写路径全部经 `SimControl` |
| C 契约数据 | `Army` / `City` / `Polity` / `Alliance` / `CityPolicy` / `MailType` / `MailStatus` / `Stance` / `Creature*` / `Battle` / `AllianceBonuses` / `ResidentDuty` / `DiplomacyMail` | 断言只用契约数据类型 | 批内文件对这批类型的 import = 0（改经 `SimView` 返回值拿） |
| D 直连核心 | `SandboxSim`、`DiplomacyOffice`、`CreatureLedger`、`EventLog`、`SimSyncService`、`SimTerrain` | 改 `SimHost` / `SimView` / `SimControl`；`SimSyncService` 换新包名 | 批内文件对 `SandboxSim` / `DiplomacyOffice` 等内部类型的 import = 0 |

批序 A → B → C → D：先让读路径走 `SimView`，再改写路径，最后收最大的 `SandboxSim` 直连。

### 4. 分阶段落地与每阶段验收

- **阶段 0（本工单）**：只加 `tools/sim_surface_report.py` 与设计文档，`src/` 零改动。验收 G1–G4，见 `docs/reports/item234-sim-contract.md`。
- **阶段 1 抽端口**：加 5 个端口接口 + 内部包收口，行为不变。验收：脚本「sim 向外导入（生产代码）」段只剩端口包；GameTest 全绿。
- **阶段 2 反转**：按上表顺序逐条断反向边（先迁 `SimSyncService`）。验收：`reverse_edge_count: 7` 逐条降到 `0`；每断一条跑一次脚本确认该包从反向边表消失，GameTest 全绿。
- **阶段 3 GameTest**：按批 A–D 迁移。验收：`gametest_sim_import_count` 中对内部类型的 import 归零，GameTest 全绿。
- **阶段 4 收口**：`sim_public_type_count: 40` 收敛到门面 + 契约数据；脚本「候选可收口」段列出的无外部调用方法下线。验收：脚本公开面表只剩契约层类型。

## 取舍与理由

- **为什么不把 40 个公开类型都当契约**：脚本「候选可收口」段列出的大量方法包外无人调用。全公开等于没有契约，边界由调用方各自决定，等于没有边界。
- **为什么迁 `SimSyncService` 而不是给它加端口**：它把 `SimSnapshot` / `SimSnapshotPayload` / `GodPermissions` / `GameSavedData` 揉在一起，是 net 侧职责；挪走一刀断两条边，且不需要新接口，比加端口更省。
- **为什么端口而不是「让外部别 import sim」**：sim 必须取配置、读规则、取地形、存盘、报事件，这些能力本来就该由外部提供。端口把依赖方向掉头，环自然断；外部从「别再调 sim」变成「实现 sim 的端口」。
- **为什么 `SimRules` 留在契约层**：它是无状态纯函数，外部要复用同一套规则。暴露它让规则只有一个来源，不是泄漏状态。
- **为什么不动 worldgen**：`SandboxChunkGenerator` 只被 sim 单向 import，worldgen 不回引 sim，不构成反向边，不为不存在的环付代价。只作为阶段 1 顺手收进 `SimEnvironment` 的可选项。
- **与 ADR 0001 的关系**：0001 定「模拟核心纯 Java」，本文定「适配层怎么对外」；0001 预告的投影/适配层就是 `SimHost` / `SimSyncService`，本文把它钉成三扇门 + 端口。
- **为什么维度不进 `SimEnvironment`**：维度键 `ResourceKey<Level>` 是 `net.minecraft` 类型，收进端口会把 sim 碰 `net.minecraft` 的文件从 2 个变成 3 个，破坏「`SimHost` 是唯一触及 `net.minecraft` 的 sim 类」，且 sim 内除 `SimHost` 外无人读维度，故维度归 `SimHost`。

## 验证

- 设计时基线计数来自 `tools/sim_surface_report.py` 原始输出（全文贴于 `docs/reports/item234-sim-contract.md`）：`scanned_java_files: 454`、`sim_type_count: 90`、`sim_production_type_count: 69`、`sim_production_public_method_count: 401`、`sim_public_type_count: 40`、`sim_public_method_count: 406`、`external_package_count: 14`、`reverse_edge_count: 7`、`reverse_edge_count_test_only: 0`、`gametest_class_count: 34`、`gametest_sim_import_count: 107`、`sim_production_outbound_file_count: 2`。
- 阶段 0 验收：G1–G4，见 `docs/reports/item234-sim-contract.md`，均为命令实跑并贴原始输出。
- 后续阶段每条验收都能用同一个脚本复跑复核（反向边 7 → 0、gametest 内部 import 归零、公开面收敛）。
