# M6 三国开局 / 选点 / 存档 · 施工报告

工单：`specs/worldbox-m6-three-kingdoms.md`（按 M3b 改写过的版本，未改动）
分支：`YuMo/sanddab-m6-setup`（从 `master` / `b450848`（基线 `e063f20` + 工单改写）开，未合 master、未开 PR）
实现提交：`452c7e0`（主体）、`90f6f22`（实跑收尾：save 挂回根链、渲染节流、会话状态恢复、门禁原文）
日期：2026-12-05

## 1. 一句话

打开世界不再是「一座玩家城 + 一圈 AI 城」：可以用 `/worldbox setup three` 直接摆出三家各一座 2 级城（人口 60、间距 100 格、
方块当场铺完），也可以 `/worldbox setup start` 让所有人自己在绿/红格子里挑地方放部落；模拟状态能写进存档，
退出世界再进接着跑，`/worldbox save info|now` 随时看/随时存。

## 2. 交付物

### 2.1 新文件

| 文件 | 行数 | 干什么 |
| --- | --- | --- |
| `sandbox/SetupSites.java` | 293 | 选点纯逻辑（**不引用任何 `net.minecraft` 类型**）：出界 / 水里 / 坡太陡 / 离城太近四种原因、每 8 格采样的 `byte[]` 栅格、`planTriangle` 最远点采样选三座城 |
| `sandbox/SetupService.java` | 299 | 服务端动作层：`start` / `three` / `go` / `reset` / `status` / `placeTribe`，指令与 GameTest 共用 |
| `sandbox/SetupSession.java` | 106 | 本局进度（`PAUSED/RUNNING` × `MANUAL/THREE`、已投过的玩家、种子），`IdentityHashMap` 按服务器存 |
| `sandbox/SetupSyncService.java` | 98 | 把选点栅格推给客户端（进维度 / 登录 / 状态变化时补推），关服清 session |
| `sandbox/SimSavedData.java` | 90 | 模拟状态存档（SavedData，`worldbox_sim`，**挂 overworld**，理由见 §4.4） |
| `sandbox/SandboxHygiene.java` | 80 | 清掉棋盘外贴边漏出的方块（流体从边界缝里流出去时兜底） |
| `net/SimStateRecord.java` | 248 | 存档内容 + 自写字节流（`dataVersion = 1`，魔数、长度上限、版本不认就抛而不是崩） |
| `net/SetupGridPayload.java` | 81 | 栅格下发包（`selecting` + size + step + 间距 + `byte[]`） |
| `net/PlaceTribePayload.java` | 43 | 「我要在这儿放部落」上行包（x / z / 名字） |
| `net/SetupGridInbox.java` | 29 | 客户端收包暂存（照 `SimSnapshotInbox` 的样子） |
| `command/HostGate.java` | 36 | 房主判定纯函数（`isHost(permissionLevel, isFirstOp)`）+ 拒绝文案常量 |
| `command/HostCheck.java` | 58 | MC 侧适配（`CommandSourceStack` 只能问「够不够某等级」，所以把 `hasPermission(2)` 折成等级 2） |
| `command/SandboxSetupCommands.java` | 146 | 指令树：`setup start|three [seed]|go|reset|status` + `save info|now` |
| `client/setup/PlacementOverlay.java` | 361 | 贴地绿/红高亮 + 33×33 预览框 + 底部提示（`LayeredDraw.Layer` + `AFTER_LEVEL` 几何） |
| `client/setup/ScreenRay.java` | 109 | 屏幕坐标 → 地面格（纯数学，不碰 MC） |
| `client/setup/SetupClientState.java` | 94 | 客户端选点状态（栅格、悬停格、提示文案） |
| `client/setup/PlacementInput.java` | 48 | 选点模式下左键发 `PlaceTribePayload` |
| `build/ReplanRotation.java` | 48 | 重规划轮转游标的纯逻辑（窗口 + 前进），给单测用 |
| `gametest/M6GameTest.java` | 582 | M6-4 / M6-5 / M6-6 三条 GameTest |

单测：`SetupSitesTest` 199 行 14 条、`SimStateRecordTest` 158 行 9 条、`RestoreStateTest` 187 行 7 条、
`HostGateTest` 44 行 5 条、`ReplanRotationTest` 71 行 5 条（共 40 条新用例）。

### 2.2 改到的已有文件（都很小）

- `sim/SimControl.java`：**只加三个方法** —— `restoreState(SimStateRecord)` / `resetToEmpty()` / `currentState()`。
- `sim/SimView.java`：加三个只读 id 探针（`nextCityId / nextArmyId / nextPolityId`，`default` 返回 0，别的实现不用改）。
- `sim/SandboxSim.java`：实现上面三方法 + 三个探针。`restoreState` 里 `new City(...)` 之后**手动覆盖** `troops / tier / walls`
  （构造函数会按人口重算这三样，存档值必须赢），`next*Id` 取 `max(存档值, 现有最大 id + 1)`。sim 的数学一行没动。
- `sim/SimHost.java`：`get()` 改成「有存档先恢复，否则自动开局」；空局存档（没王国没城）回退到自动开局；
  新增 `startEmpty` / `shell` / `saveNow` / `savedState` / `clearSaved` / `seedOf`；`onServerTick` 每 30 天自动存档；
  `onServerStopping` 退出前落盘；`deriveSeed` 从 private 改 public（`setup three` 省略 seed 时复用）。
- `build/CityBuilder.java`：`reconcile` 改轮转游标（见 §3.3），新增 `allCitiesPlanned(server)`。
- `worldgen/SandboxChunkGenerator.java`：新增 `sealEdgeColumns`（区块生成期就把边界列封死，见 §3.4）。
- `sandbox/SandboxChunkManager.java`：镶边改成「登记过的区块同一 tick 全铺完」，`placeBorderColumn` 把边界列从底到墙顶
  的非实心格一起填实（只放顶上一格砖挡不住流体）。
- `far/WorldBoxNetwork.java`：`VERSION` `"2"` → `"3"`，注册两个新包。
- `command/WorldBoxCommands.java`：根链加一行 `.then(SandboxSetupCommands.node())`；`sim speed` 补房主判定。
- `WorldBoxMod` / `WorldBoxModClient`：注册 `SetupSyncService` 与 `PlacementOverlay`。
- `client/ui/SandboxInputHandler.java`：选点模式下左键让给 `PlacementInput`，不在这里点城。

## 3. 关键做法与理由

### 3.1 初始城一律 tier2

`SetupService.SETUP_POPULATION = 60`，落在 tier2 区间 `[50, 200)`，于是 `CityPlots` 给出：`buildRadius = 16`（33×33）、
一圈城墙（圆石基座 1 格 + 木栅栏 2 格）、`filledPlots(2, 60) = 5` 栋宅基地、4 块固定农田、`plazaHalf = 3`；
**tier2 不垫平台**（`CityPlots.platform(tier, ...)` 对 `tier < 3` 直接返回 null），也没有王宫 —— 这些都由 M3b 的表决定，
M6 只是把「新开局的城都是 tier2 + 人口 60」这件事钉住，没有自己发明任何布局。

### 3.2 选点合法性抽成纯逻辑

`SetupSites.classify(x, z, size, seaLevel, settleMinDistance, height, cities)` 的判定顺序：出界 → 低于海平面（水）→
四邻高差 `> MAX_SLOPE_STEP`（**正好等于算合法**，工单 M6-3 口径）→ 离最近城的平方距离 `< minDistance²`（正好等于算合法）。
高度用一个 `interface Height { int at(int x, int z); }` 注进来，所以 JUnit 里随便喂数组，一个 MC 类都不碰。

生产侧两处专门处理：
- `SimHost.HeightmapTerrain.isSettleable` 的历史口径是「高差 **≥ 3** 判陡」（M5 门禁依赖它，工单要求不动），
  与 `SetupSites` 的「> 3」差一档。所以**服务端真落城时再用 `sim.isSettleable` 复核一遍**，两边任何一边说不行就不建，
  避免「界面上绿的、落下去被 sim 拒绝」或者反过来。
- `SandboxHeightmap.topSolidAt` 越界会直接抛 `ArrayIndexOutOfBoundsException`（不是返回 -1）。所以 `classify` 的四邻循环
  先判边界再采样（这条是跑 GameTest 时被 `Index -496 out of bounds for length 262144` 打出来的）。

### 3.3 三座城怎么摆：最远点采样，种子决定

`SetupSites.planTriangle(seed, grid, count, minDistance, margin)`：全盘扫出所有合法格 → 第一座取「朝种子派生方向、
离棋盘中心 0.25 盘面最近」的合法格 → 之后每座取「离已选点最近距离最大」的格（最远点采样）。
同种子两次调用逐坐标相同（有单测钉住），7 个种子跑下来两两都 ≥100 格。`margin = buildRadius(2) + 2 = 18`，
防止 33×33 的城被棋盘边切掉 —— 这条也是踩出来的：512 盘时第一版把城锚到了 (16, 0) / (0, 504)，城被切掉一半，
平台抽查因此误报。

### 3.4 棋盘封边挪进区块生成期

贴边城建起来会扰动边界那一列的海水/岩浆，它们会顺着「棋盘外是空气」这个出口流出去，M3 的
`city_border_does_not_leave_board`（扫棋盘外 3 格带有没有方块）就红了，报
`棋盘外扫描带非空42格（应为 0），种类: {Block{minecraft:lava}=11, Block{minecraft:water}=31}`。
原来只在区块加载后往边界列顶上放一格石砖，两个问题：① 挡不住流体；② 区块是按需加载的，镶边排队摊到每 tick 4 个区块，
城市先施工就会在墙还没铺上时漏出去（实测漏过 794 格）。
最终做法：`SandboxChunkGenerator.applyBiomeDecoration` 末尾 `sealEdgeColumns(chunk)` —— 边界列从 `minBuildHeight` 到
`max(地面+1, 海平面)` 的**空气和流体**一律换成石砖（`setBlockState(..., false)`，不发邻接更新，此时还没有流体来得及流动），
再补顶上一格。区块加载后的镶边保留（现在改成同一 tick 全部铺完）作为第二道保险，`SetupService` 铺完城再跑一次
`SandboxHygiene.clearOutsideBand` 清掉可能已经漏出去的方块。

## 4. 踩到的坑（都写进代码注释了）

1. **第三座城永远没方块**：`CityBuilder.reconcile` 每 tick 最多重规划 `MAX_REPLANS_PER_TICK = 2` 座城，而重规划只在城被标脏
   时发生 —— 第三座城这一 tick 被 `continue` 跳过之后，再没有任何东西会标脏它，它永远拿不到 plan，一个方块都不铺。
   改成持久轮转游标（`State.nextCityIndex` + `ReplanRotation.window/advance`）：3 座城最多 2 个 tick 就全 plan 完。
   **预算一个没动**（`MAX_REPLANS_PER_TICK = 2`、`MAX_BLOCKS_PER_TICK = 6000`、8 ms 时间预算照旧），M3b 的「最慢 tick
   `applyPlan + drain` < 60 ms」不受影响。
2. **`alive` 集合把城拆了**：同一处 `reconcile` 里 `alive` 原来只装「本 tick 真扫到的城」，时间预算耗尽 `break` 之后剩下的城
   不在 `alive` 里，被下面的 `if (!alive.contains(id)) gone.add(id)` 当成「城没了」，整座拆掉并往队列塞还原方块 ——
   覆盖捏地形结果、把水和岩浆写到棋盘外。改成循环前按全量 `cities` 预填。
3. **`setup start` 之后退出世界会存下空局**，下次进来接着摆空棋盘等于死局。`SimHost.restoreOrCreate` 里加了一条：
   存档里既没王国也没城 → 记日志「存档是空局（没王国没城），改走自动开局」并重新自动开局。
4. **模拟存档挂 overworld 的理由**（工单要求写进 `docs/debug_md/sandbox_debug.md`，已写 §7.3）：
   ① 模拟核心每服务器只有一份、不属于任何维度，挂沙盘会在「沙盘还没加载」时读不到，而恢复恰恰发生在服务器刚起来时；
   ② overworld 一定存在且先加载；③ 与建城账本 `CityBuildSavedData` 同一个 `overworld().getDataStorage()`，两份档同生共死；
   ④ 沙盘维度卸载/重建不影响存档。
5. **高度图与真实地表差 0~1 格**：`SandboxHeightmapFactory` 是从密度函数插值算的 `ceil(y*) - 1`，静止地形上基本一致，
   但城内外有装饰物（树冠、干草垛、台阶）时会差几格。所以「脚下有没有垫平台」不能拿高度图当基准 —— 改成**建城前后对照**：
   建城前把城周围半径 24~28 一圈（扣掉墙内与 4 块农田槽位）每列地面高度抄下来，建完逐列比。512/1024 两档实测
   8/8/6 列与 8/8/6 列，**地面被改 0 列**。
6. **M5-4 假失败**：三个 M6 GameTest 会把整个模拟核心换掉（清空王国与城），GameTest 同批用例是并行跑的，
   跟别的用例同批会把对方世界的城一起清掉 —— M5-4 的捏地形落点因此退让到角落里种着树、装饰物高过高度图的位置，
   报「中心高度应为 83，实际 75」。给三个 M6 用例各自挂独立 `batch`（`m6a`/`m6b`/`m6c`）后，1024 档连跑两轮、
   512 档连跑两轮全绿。
7. **M6-9 十分钟自跑把客户端 2G 堆打爆**（`java.lang.OutOfMemoryError: Java heap space` @
   `TerritoryClaim$Builder.vertex` → `TerritoryOverlayRenderer.rebuild`）：speed 4 挂十分钟，城从 3 座涨到 60~100 座，
   疆域逐格填充的顶点数按采样格算（66 城时 50 万+ 顶点、每次重建几十 MB 临时数组），而城每多一座签名就变一次，
   重建几乎停不下来。两处修（都在 `client/ui/TerritoryOverlayRenderer.java`）：
   ① 重建节流从固定 500 ms 改成**按上次耗时自适应** `max(500, min(5000, lastMillis * 8))`（城少时重建几毫秒不受影响，
   城多时把重建 CPU 压在 12% 以内，否则渲染线程 96% 在重建、连客户端指令都超时）；
   ② 城数 > `FILL_MAX_CITIES = 32` 自动降成只画王国轮廓（与「相机离地 > 600 格降 outline」同一条思路），顶点量降一个数量级。
   实测同一台机器、同样 2G 堆，改前 2 分半钟 OOM，改后跑满 10 分钟不崩（数字见 GATES 的 M6-9）。
8. **重进世界后开局会话还停在「手动选点」**：`SetupSession` 是内存态、不进存档，恢复后默认 PAUSED/MANUAL，
   客户端会在已有城的世界里继续画选点网格、还能再投部落。加 `SetupSession.restoreFromSaved(hasCities, running)`：
   有城 → `mode=three`，模拟在跑 → `phase=running`，选点记录清空；`SimHost.restoreOrCreate` 恢复模拟后调用。
   GameTest M6-6 加了 `phase=running mode=three` 的断言。

## 5. 门禁结果（原文见 `GATES.md` 的 `## M6` 一节）

| 门禁 | 结果 |
| --- | --- |
| M6-1 `cleanTest build` | BUILD SUCCESSFUL，112 条单测全绿（M6 新增 40 条） |
| M6-2 `runData` | BUILD SUCCESSFUL in 14s |
| M6-3 纯逻辑单测 | SetupSitesTest 14 / SimStateRecordTest 9 / RestoreStateTest 7 / HostGateTest 5 / ReplanRotationTest 5 |
| M6-4 GameTest 512 | `M6-4 计划落点：[[376, 288], [32, 32], [24, 488]]`，三城城墙方块 124/121/121、城内非空气 121、城外 0 列被改，PASS |
| M6-4 GameTest 1024 | `M6-4 计划落点：[[760, 584], [32, 32], [24, 1000]]`，三城城墙方块 121/121/124、城内非空气 121、城外 0 列被改，PASS |
| M6-5 | `PASS m6_setup_start_pauses_and_only_host_can_go speed=1`（两档都是） |
| M6-6 | `M6-6 存档往返：day 40 speed 1 城 9 军队 0 nextCityId 10` + PASS（两档都是） |
| 稳定性 | 512 连跑 2 轮、1024 连跑 2 轮，每轮 `24 GAME TESTS COMPLETE`、`failed at` 0 条 |
| M6-7 | 已跑（2026-12-05 09:11，真客户端）：`推送选点栅格：128×128 格（步长 8），合法 14949/16384`，三城 `@760,584 / @24,24 / @24,1000`；截图 10 张存 `docs/debug_shots/m6-*.png`（`m6-placement.png` 677382 B、`m6-three-wide.png` 150210 B 等，原文见 GATES） |
| M6-8 | 已跑（2026-12-05 11:13~11:16，真存档往返）：`save now` → 退到标题界面 → 重进，`day=10 cities=6 armies=0 version=1`、`setup status phase=paused mode=three players=0 cities=6 day=10`、六城 `人口 61/61/61/17/16/15`（合计 231）**逐字相同**；原文见 GATES |
| M6-9 | 已跑（2026-12-05 11:17~11:28，真客户端 `-Xmx3g`）：城数 `3 → 42 → 95 → 98`（第 352 天后不再长），第 1154 天；客户端日志 `OutOfMemory` / `Exception in thread` / `Undeliverable` / `[com.yumo233` ERROR 全 0 条；人口见 §6 第 2 条 |

`run/config/worldbox-common.toml` 的 `[sandbox] size` 全程保持 **1024**（512 档是用 `-Dsandbox.size=512` 覆盖跑的，没改配置文件）。

## 6. 遗留 / 已知现象

- **棋盘外虚空里有晶洞溢出的方块**：`smooth_basalt` 这类晶洞方块会在区块生成时被写到棋盘外（实测 512 盘 794 格、
  1024 盘 635 格，都在边界外 4 格内），由 `SandboxHygiene.clearOutsideBand` 在开局/铺城后清掉；M3 的 `city_border`
  扫描带（棋盘外 3 格）实测 0 格，`sandbox_outside_board_is_void` 也过。属既有世界生成行为，M6 没改生成器的晶洞逻辑。
- **M6-7 ~ M6-9 都已跑完**（2026-12-05 上午，真客户端 + aiscaffold HTTP）：截图 10 张在 `docs/debug_shots/m6-*.png`，
  存档往返与十分钟自跑的门禁原文都在 `GATES.md` 的 `## M6` 一节。下面几条是这轮跑出来的现象。
- **人口会指数爆炸（既有 sim 数学，M6 没动）**：`SandboxSim.updateCityDaily` 在 `food > 0` 时做
  `population += ceil(population * GROWTH_RATE(0.01) * happiness/100)`，粮产又跟人口成正比，于是只要不闹饥荒就是
  「每天 +1%」的正反馈、没有任何承载上限。`sim speed 4` 跑十分钟 = 第 1154 天，单城 `430562 ~ 7562068`、98 城合计
  `198570061`（`60 × 1.01^1154 ≈ 6.2M`，与实测吻合）。M6 按约束不动 sim 算法，建议单独开一条：
  人口上限跟粮食库存/农田数挂钩（比如 `capacity = 农田数 × 常数`，接近上限时增长率衰减）。
- **全程 `军0支`**：十分钟自跑和 M6-8 的存档快照里军队数都是 0，这一版 sim 没触发过出兵；属既有行为，留给战争那条线。
- **2G 堆撑不住上百座城的领土填充**：2G 客户端跑十分钟时没崩，但日志里有 6 条
  `Exception in thread "worldbox_sandbox - Light" java.lang.OutOfMemoryError: Java heap space`
  （`SkyLightSectionStorage$SkyDataLayerStorageMap.copy`）和 `c2me-worker-2` 的 `UndeliverableException`
  （`PalettedContainer.pack`）。这一轮补了两处：`TerritoryOverlayRenderer` 的重建间隔改成自适应
  （`lastBuildMillis * 8`，夹在 500~5000 ms），以及城数超过 `FILL_MAX_CITIES = 32` 只画描边不画填充；
  3G 下重跑十分钟 0 异常。自跑/演示建议 `-Xmx3g`。
- **`/worldbox save info` 原先挂错了层**：`saveNode()` 被塞在 `setup` 子树里，实际路径是
  `/worldbox setup save info`，客户端敲 `/worldbox save info` 报 `Incorrect argument for command`。
  现在 `Save` 与 `setup` 在 `/worldbox` 下平级（`WorldBoxCommands` 根链仍是
  `.then(SandboxSetupCommands.node()).then(SandboxSetupCommands.saveNode())` 一行）。
- **重进存档后 `setup status` 会退回 `mode=manual`**：`SetupSession` 只活在内存里。已加
  `SetupSession.restoreFromSaved(boolean hasCities, boolean running)`，由 `SimHost.restoreOrCreate` 恢复成功后调用，
  现在重进是 `phase=paused mode=three`（M6-6 也加了这条断言）。
- **GameTest 两档原先不 hermetic（已修）**：GameTest 的沙盘世界就在 `run/world`，和手动开的世界共用一份存档，上一轮测试收尾留下的
  自动开局会被下一轮当成玩家存档恢复。1024 那轮就恢复出了 512 盘留下的城，`city_build_only_touches_sandbox`
  在自己要建的位置撞上 `(256,256) 已经有城 #1`。修法是 `SimHost.dropGameTestLeftovers`：测试服务器第一次拿模拟核心时
  丢掉盘上存档（只清第一次，M6-6 的「save now → reset → get 恢复」仍然照原路走）。修完两档都是
  `PASS 24 / failed at 0`，`run/config/worldbox-common.toml` 的 `sandbox.size` 保持 1024。
- `ScreenRay`（屏幕 → 地面反投影）目前只有 GameTest 之外的人工验证渠道，没写单测；如果后续要动选点手感，
  建议先给它补一条纯数学单测（相机在原点、屏幕中心应命中正前方那一格）。