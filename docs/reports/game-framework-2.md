# worldbox 对局框架第二批报告（G120 ~ G129）

日期：2026-12-06　分支：`YuMo-233/game-framework-2`　提交：`c22333e`（对局框架第二批）

## 一句话

`/worldbox game start` 现在是真的开局：全员传进沙盘高空俯瞰、点一格立国，全员选完自动开跑；
`/worldbox game next` 按种子重建整层沙盘回选点。门禁 G120 ~ G129 全部自测通过。

## 做了什么

### 1. `/worldbox game start` 真流程

- 权限沿用第一批：指令执行器里判 `HostCheck.requireHostOrGod`（op 或 `god` 标签），
  文案不变（G129 锁住）。
- `GameService.start` 现在做四件事：定本局种子 →（规则指定且与场上层不符才）重建沙盘 →
  **复用** `SetupService.start(server)`（`SimHost.startEmpty` + `CityBuilder.clearAll` + 速度 0 +
  `SetupSession.reset(PAUSED, MANUAL)`）→ 阶段切 `PLACING`、暂停时间、存盘。
- 传送：`GameService.sendToOverview` 把所有参与者用
  `player.teleportTo(sandbox, centerX, min(maxBuildHeight-4, 200), centerZ)` 送到棋盘中心高空，
  非创造/旁观者先记下原游戏模式再切 `SPECTATOR`、开飞行、清下落速度和 deltaMovement；同时给每人补推
  一份高度图（`SandboxHeightmapSender.send`）并私聊一条「左键点地图 / `/worldbox game place` 立国」提示。
- 全服公告一句话：还没人时「还没有玩家在线，等人进来再选」，有人时「每人点一格地图立国，投完自动开跑」。

### 2. 选点：点击 + 指令双通道

- 服务端唯一入口 `GameService.placePlayer(ServerPlayer, x, z)`：非 `PLACING` 拒绝、已选过拒绝
  （「你已经选过落点了；想换点只能重开一局」）、其余全交给 `SetupService.placeTribe` ——
  水 / 陡坡 / 离已有城太近的拒绝和 `SetupSites.hint()` 原文提示都从这一条链路出来。
- 指令：`/worldbox game place <x> <z>`，无参时用玩家脚下方块（`source.getPlayer().blockPosition()`）。
- 点击：**没有改任何客户端渲染/输入文件**。第一批的 `client/setup/PlacementInput.java` 在
  `SetupClientState.selecting()` 时就会发 `PlaceTribePayload(hoverX, hoverZ, name)`；
  `SetupService.start` 把 `SetupSession` 置成 `PAUSED + MANUAL`，选点阶段它天然为真。
  服务端 `WorldBoxNetwork.handlePlaceTribe` 改调 `GameService.placeFromClient`，
  由 `PlacementChannels.channelFor(phase)` 分流：`PLACING` → `GameService.placePlayer`，
  其它阶段退回 `SetupService.placeTribe`（第一批 setup 流程不断）。
- 多人：`SetupService.placeTribe` 成功后新增 `sim.bindPlayerPolity(uuid, polityId)`，
  每个玩家各有自己的王国；`SetupSession.markPlaced(uuid)` 记谁选完了。
- 中途加入：`participants(server)` 每次现算在线非旁观玩家，新进服务器的玩家会传送到沙盘并计入总数，
  没选就不开跑。

### 3. 全员选完自动 RUNNING

- `allPlaced` = 所有在线非 `SPECTATOR` 玩家都在 `SetupSession.placed` 里（空集合返回 false，
  0 人在线时停留在 `PLACING`）。
- `beginRunning`：切 `RUNNING`、记开始时间、按 `GameRules.wildAiPolities()` 撒野生 AI 王国、
  恢复 `GameRules.globalSpeed()`、把选点时的旁观/飞行模式还回去、全服公告
  「所有人都已落子，第 N 局开始（X× 速度）」。
- GameTest 的假玩家不在 `PlayerList` / `Level.players` 里，所以 `GameService` 提供
  `setParticipantsForTesting(server, players)` 覆盖参与者集合（生产路径不用它）。

### 4. `end` / `next`

- `end`：进 `ENDED`、暂停、**不传送走玩家**（留在沙盘看结果），公告提示 `/worldbox leave` / `game next`。
- `next`：允许 `ENDED` 和 `IDLE`；`PLACING` / `RUNNING` 仍回原文案
  「只有已结束的对局才能开下一局（当前 …）」（G126 锁住）。
  流程：定种子 → 先把玩家请回主世界出生点 → 重建沙盘层 → `SetupService.start` 清空模拟与铺过的方块 →
  回合 +1、`PLACING`、暂停、存盘 → 重新传送俯瞰 → 公告并补推栅格。
- 种子口径：`GameRules.worldSeed()==0` 表示随机，`next` 每局掷一个新随机种子并**写回规则**
  （`GameState.randomSeed` 标记来源），`/worldbox game status` 能看到本局种子；玩家显式改过
  `worldSeed` 就用玩家的值。`start` 不换图，沿用场上这层实际地形种子（随机换图是 `next` 的活）。
- `worldSeed` / `worldSize` 的 mapLocked 语义没动：局中不许热改；`next` 走「重建」让新种子生效。

### 5. 野生 AI 王国

- 从 `SimHost.create` 里把撒野生 AI 的环抽成 `SimHost.spawnWildPolities(sim, seed, count, pop)`：
  `settleMinDistance` 的环形搜索 + 12 个方向环 + `SimRules.polityName(seed, n)`，`foundCityForce`。
- `beginRunning` 时按 `rules.wildAiPolities()` 调用；放不下只 `LOGGER.warn`，不阻断开局。
- `SimHost.deriveSeed(ServerLevel)` 改为
  `SimRules.mix(SandboxChunkGenerator.effectiveSeed(level), 0x57424D32L, 0, 0)`，
  所以重建后 AI 名/色也跟着换。

### 6. `status` 增补

`/worldbox game status` 现在有：阶段、`第 N 局 · 第 D 天 · 模拟速度 S×（规则全局速度 G×）`、
`本局种子：X（随机）/（规则指定）/未定`、`世界尺寸：W×W（沙盘实际 P×P）`、
`选点进度：已选 d/t（还剩 r 人）`、`王国：N 个（野生 AI W 个）`、规则摘要。
`brief` 也带上「第 N 局」。

## `next` 重建地形到底怎么实现的（关键技术路径）

核心结论：**换 `ServerLevel` 也换不了地形**。`ServerLevel.getSeed()` 恒返回
`server.getWorldData().worldGenOptions().seed()`（`net/minecraft/server/level/ServerLevel.java:1551`），
`ChunkMap` 在构造时用它建 `RandomState` 且字段是 `final`（`ChunkMap.java:123/172`）。
所以要换地形只能「自建 RandomState」+「让旧区块彻底消失」。

`SandboxLevels.rebuild(server, seed)` 的实际步骤：

1. 旧层还活着就先摘表 + 丢弃式关闭：`server.forgeGetWorldMap().remove(SandboxDimension.KEY)`
   （避免 tick 到正在关的层）→ `discard(old)`（`old.noSave = true`，遍历棋盘范围内的
   `chunkSource.getChunkNow(cx, cz)` 把脏区块 `setUnsaved(false)`，日志
   「拆沙盘：N 个区块按丢弃处理（不落盘）」）→ `old.close()`。
   目录反正要删，没必要让 `ServerChunkCache.close()` 里的 `save(true)` 去刷盘 —— 那正是
   生产环境里 Windows 上 `fsync` 卡住 20 分钟的那一步（见「遗留风险」）。
2. **每局换一个新存档目录** `<世界>/worldbox-sandbox/round-N`：`LevelStorageSource.createDefault(root)`
   + `createAccess("round-N")`，并先把上一局的 access / 目录记进 `STALE` 待删。
   不能复用 `server.storageSource`（即 `dimensions/worldbox/sandbox`）——C2ME 的存储线程按目录缓存，
   同一个目录 close 之后线程被取消，新层从同目录读区块会抛 `CancellationException`，
   区块 future 永不完成、主线程 `managedBlock` 死等（实测卡死，堆栈见「遗留风险」）。
3. 按 `LevelStem`（`FixedBiomeSource(plains)` + `SandboxChunkGenerator` + 注册表里的
   `dimension_type` / `noise_settings`）新建 `ServerLevel`，用
   `Util.backgroundExecutor()` 当 dispatcher —— 必须是真的线程池，传 `server` 会活锁
   （第一批 `SandboxLevelFixture` 踩过的坑）。`new DerivedLevelData(...)` 包世界数据。
   这里的 `FixedBiomeSource(plains)` 是本报告实测用的群系源；沙盘重建使用
   `SandboxBiomeSources.create(...)`，从原版主世界的 multi-noise 预设里只保留平原、森林、沙漠。
4. `generator.setGameSeed(seed, registries)`：`SandboxChunkGenerator` 自建
   `RandomState.create(noiseSettings.value(), registryAccess.lookupOrThrow(NOISE), seed)`，
   并在 `fillFromNoise` / `buildSurface` / `getBaseHeight` / `getBaseColumn` 里把调用方传进来的
   `RandomState` 换成这个——这样真实区块是按对局种子生成的。
   **地形种子的唯一事实来源就是生成器自己**（`SandboxChunkGenerator.effectiveSeed(level)` /
   `randomStateFor(level, fallback)`），不再有第二来源的静态表：早先版本另存了一份
   `SandboxTerrainSeed`，结果区块按对局种子、高度图按世界种子，出现
   「高度图 73 而真实方块 63」的错位。
5. 新层放回 `forgeGetWorldMap()` + `markWorldsDirty()`，`BUILT` 记下本层实际种子；
   `far/SandboxHeightmapFactory.build` 走 `SandboxChunkGenerator.randomStateFor(level, …)`，
   覆盖层 / 模拟核心和真实区块必然同源。
6. 模拟核心：`SetupService.start` → `SimHost.startEmpty`；尺寸和种子一致时**原地** `resetToEmpty`
   并复用同一个 `SandboxSim` 实例（第一批的 GameTest 抓着旧引用读状态），否则重建壳。
7. 上一层留下的目录在本次重建的最后统一递归删（`wipeStale`）；`SandboxLevels.clear`
   在服务器停机时关掉自建 access 并删根目录。

## 怎么验证的

- `./gradlew build --console=plain`、`./gradlew test --rerun-tasks --console=plain`：两次 BUILD SUCCESSFUL，
  单测 **212 tests / 0 failures / 0 errors / 0 skipped**（基线 210 + 本单 `PlacementChannelsTest` 2 条）。
- `./gradlew runGameTestServer --console=plain`（2026-12-06 09:20:31 起，1m 8s，退出码 0）：
  **`All 63 required tests passed :)`**（基线 55 + 本单 8），日志里 `failed at` 计数 **0**，
  `Running test batch` 37 批。八条新用例的 PASS 行（`[worldbox-gametest] PASS …`）：
  `game_wild_ai_spawns_per_rule`、`game_next_rejects_while_running`、
  `game_next_rebuilds_and_back_to_placing`、`game_place_rejects_bad_spot`、
  `game_place_two_players_starts_running`、`game_start_enters_placing_and_teleports`、
  `game_start_requires_op_or_god`、`game_place_command_and_click_payload`（09:20:53 ~ 09:21:14）。
- 全量跑之前为这条链路排掉过三个 C2ME 相关的卡死/崩溃（见「遗留风险」第 6 条），
  这三处在第 1~4 轮实测里都复现过并有堆栈；最终跑法下不再出现。
- 新增 GameTest：`gametest/GameFramework2GameTest.java`（每用例独占 batch，`game_*` 命名与工单一致）。
- 新增单测：`src/test/java/com/yumo233/worldbox/game/PlacementChannelsTest.java`。

## 遗留风险 / 做不到的

1. **`worldSize` 改了仍不生效**：尺寸来自维度类型和 `SandboxParams`，改尺寸必须新建维度类型；
   本单的 `next` 是「同尺寸换种子重建」。要真改尺寸得再做一层「每局动态注册维度类型」，
   建议下一单做（技术路径同上，只是 `LevelStem` 的 dimension type 也要按规则现场造）。
2. **沙盘存档每局一个目录**：`<世界>/worldbox-sandbox/round-N`，上一局目录在下一局重建时删。
   好处是绕开了 C2ME 按目录缓存存储线程的坑（见第 6 条）；代价是旧版 `<世界>/dimensions/worldbox/sandbox`
   里的老沙盘不会被自动迁移（那里面本来也只是可重建的地形，没有要保的数据）。
3. **重建是同步的**：`next` 在主线程 close + 删目录 + 建层，会有一小段卡顿；没做异步。
   现在关层前先把区块按「丢弃」处理（`noSave` + `setUnsaved(false)`），省掉了整盘 `save(true)`。
4. **`next` 会把玩家送回主世界出生点**（原层要关），不是原位置；想留在原地需要先记录再还原。
5. **换点不做**：已选过的玩家再点只提示「想换点重开一局」（工单明确本单不做）。
6. **C2ME 与「运行时重建维度」的两个卡死点（本机实测，都有堆栈）**：
   - 关旧层时 `ServerChunkCache.close() → save(true) → RegionFile.flush → FileChannel.force0`
     在 Windows 上不返回（`C2ME Storage #N` 线程 RUNNABLE，`Server thread` 等 `flush()`）。
     对策：关层前把区块标成不脏，`saveAllChunks` 变空转。
   - 紧接着用**同一个存档目录**建新层：C2ME 的存储线程是按目录缓存的，旧层 close 后该目录的
     线程被取消，新层读区块抛 `CancellationException`，区块 future 永不完成，
     `Server thread` 卡在 `ServerChunkManager` 的 `managedBlock`。
     对策：每局换新目录 = 每局新存储线程。
   - 第三个坑：手动 `close()` 旧层不会触发 `LevelEvent.Unload`，`SandboxChunkManager` 的
     static `sandboxLevel` / `pendingRimChunks` 还指着已关闭的层；下一 tick 铺镶边时
     `placeBorderColumn → Level.getChunk` 撞上已取消的 C2ME 存储线程，抛
     `RxJavaUtils$StacklessRuntimeException: Max retries reached` 直接把服务器打崩
     （第 4 轮全量跑实测，0 条 `failed at` 但最后炸在 tick 里）。
     对策：`SandboxLevels.rebuild` 摘表后调 `SandboxChunkManager.onLevelReplaced()` 清 static 状态，
     另外 `placePendingRim` 每次先校验缓存层还是 `server.getLevel(KEY)`，不是就丢队列。
   三条都在全量 GameTest 里复现过并有完整堆栈，最终跑法（见下）已不再出现。
7. **旁观者不参与选点**：`GameMode.SPECTATOR` 玩家不计入总数，GM 掉线/死亡不影响阶段（第一批行为）。
8. **`GameRules.worldSize` 与沙盘实际尺寸可能不一致**：status 里分两处标注，没做自动对齐。
9. **GameTest 世界的世界种子是 0**：`SandboxLevels.rebuild` 早期版本把 0 当非法种子拒绝，导致
   用例里「重建回原样」静默失败；现在 0 是合法种子（表示跟服务器世界种子一致），
   `GameService.next` 自己保证随机种子非 0。
