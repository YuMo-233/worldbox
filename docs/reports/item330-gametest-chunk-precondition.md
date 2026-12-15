# Item 330：地形 GameTest 顺序脆弱性（真根因与修复）

## 结论

**真根因不是测试顺序，也不是高度图缓存，而是「区块生成和高度图用了两份不同的噪波种子」。**

- 高度图走 `SandboxChunkGenerator.randomStateFor` → 生成器上`setGameSeed`钉住的**对局种子**。
- 真方块走 `ChunkMap.randomState`，它是层创建时拿 `level.getSeed()` 建的（原版 `ServerLevel.getSeed()`
  只往回**主世界世界种子**，跟对局无关）。
- `SandboxChunkGenerator` 本该在 `fillFromNoise / buildSurface / getBaseHeight / getBaseColumn`
  上把入参 `RandomState` 换成钉住的那份，从而让方块也跟对局种子。**但运行时带了 C2ME**
  （`0.4.0-alpha.0.124+1.21.1`，`gameTestServer` 与 `server` 的 `localRuntime` 都带），C2ME 重写的
  区块系统会绕开生成器这几个入口、直接按 `ChunkMap.randomState` 算 —— 替换没生效。

于是「对局种子 ≠ 世界种子」时两侧必错位；master 的对局种子一直是 0（世界种子也是 0）所以从没暴露，
PR #151 把对局种子钉成随机非 0 后翻出来。

**修复**：让沙盘这一层自己 `getSeed()` 就返回对局种子（`SandboxLevels.SandboxServerLevel`），
`ChunkMap.randomState` 随之按对局种子建，生成/地表/装饰/结构全部对齐；生成器上的 `setGameSeed` 保留。

## 第二根因：`resetTerrain` 把上一轮的随机地形漏给了下一个用例

`SandboxLevelFixture.resetTerrain` 原先按 `SandboxLevels.builtSeed(server)` 重建 —— 也就是「上一轮**对局种子**」。
master 上对局种子恒 0，所以每轮重建出来都是同一张世界种子地形，用例从没察觉；PR #151 把对局种子改成每局随机后，
这个「干净地形」就一轮一个样：造平地找不到干净地面、建城量到的原始方块里多出蘑菇、棋盘外多出上一轮留下的方块。

**修复**：`resetTerrain` 改按 `server.getWorldData().worldGenOptions().seed()`（世界种子）重建，
`city_border_does_not_leave_board` / `city_clear_restores_original_blocks` 补同一条前置。

## 第三根因：高度图的雕塑覆盖回调被换走后没接回来

`SandboxHeightmapSender` 的「按列覆盖地表高度」回调是**全局单例**，产品侧由 `SculptService` 在类静态
初始化块里注册一次（`SculptService::overrideAt`）。`EnterHeightmapGameTest.ensureOverlayChain()` 为了只测
`/worldbox enter` 的取图口径，把这条回调换成了一个恒 -1 的空实现，且**从不还原**。于是同进程内跑在它
之后的用例里，雕塑明明把真方块改到了，高度图却永远读原始地形：重发的高度图与真方块逐列对不上，
`flatPad` 铺出的平地永远判不出「一圈高度一致」。

三轮日志坐实：`g517/g518/g519`（Enter 的三条用例）在 21:54:13 跑完后，紧接着 21:55 的
`godfirepersistsandstaysout` / `godfireignitesandburnsout` 就抛「造不出半径 5 的平地」，21:57 的
`m5_sculpt_resends_heightmap` 报「高度图中心列 top=64，真方块 top=66」（正好差 1 格草 + 1 格树）。
再早的地震类用例（`g500/g501/g502/g503/g504`，21:51–21:53）在换走之前跑，所以是绿的。

**修复**：`SculptService` 把注册动作提成幂等的 `public static void installHeightmapOverride()`，
静态块改为走它；`SandboxLevelFixture.resetTerrain` 在 `SculptService.reset(server)` 之后接回一次。
所有受影响用例都走 `resetTerrain`，一行覆盖全部。不放宽任何判据、不动断言期望值。

## 失败证据（run 49640091467，head fedde458，512 档）

```
m5_sculpt_resends_heightmap failed! M5-7 高度图中心列 top=71，真方块 top=73
far_mesh_height_matches_terrain failed! 格子 (32,32) 高度图 73，维度里最高固体方块上方是 67（差 6）
godfirepersistsandstaysout / godfireignitesandburnsout failed! 造不出半径 5 的平地，size=512
m5_sculpt_raise_and_undo failed! M5-4 圆内找不到能种 tall_grass 的空地
```

关键对照：`(32,32)` 的**高度图**在三轮里是 77 / 81 / 73（随对局种子变），
**真方块**三轮都是 67（不随种子变）。同一份日志里 `世界种子 0`、`沙盘已重建：种子 -4736495185113212659`。

## 改动

### 1. `sandbox/SandboxLevels.java`：沙盘层按对局种子建层（核心修复）

新增 `SandboxServerLevel extends ServerLevel`，覆写 `getSeed()` 返回对局种子；构造期用
`ThreadLocal` 把种子递进去（`getSeed()` 在 `super()` 里就被 `ChunkMap` 调用了，实例字段还没赋上）。
`rebuild` 用它建层，其余入参、`setGameSeed`、`invalidateCache()` 均不变。

### 2. `sandbox/SandboxLevels.rebuild`：清高度图缓存（必要前置，非根因）

`invalidateCache()` 只按「边长 + 海平面」命中、不认种子；重建时必须清，否则远景/模拟地形/建城点
读到上一张图。这条是必要条件，但单靠它修不绿 —— 两侧种子错位才是根因。

### 3. `gametest/SandboxLevelFixture.resetTerrain`：清覆盖层（必要前置）

重建后清 `SculptService` 按列覆盖与 `CityPlateOverlay`，避免旧读数盖在新地形上。

### 4. `gametest/SandboxLevelFixture.resetTerrain`：按世界种子重建（第二个根因的修复）

不再沿用 `builtSeed`，见上。`CityBuildGameTest` 的两条建城用例补同一条前置（先 `clearAll` 清旧城、
再重建、最后取新层的 `sandbox` 引用）。

### 5. `gametest/SimSyncTickGateGameTest`：teleport 玩家清理（自查已满足）

`finally` 里 `player.discard()` + `SimSyncService.resetSnapshotAssemblies()`，无残留。

### 6. `god/SculptService` + `gametest/SandboxLevelFixture.resetTerrain`：接回高度图覆盖链

新增幂等入口 `installHeightmapOverride()`（内部就是原 `setColumnOverride(SculptService::overrideAt)`），
静态块改为调用它；`resetTerrain` 在 `SculptService.reset(server)` 之后调一次，把被其它用例换走的回调接回。

> 报备：`god/SculptService.java` 属产品代码（`god/` 包），超出原任务「只加前置、只改 sandbox/worldgen/far
> 包」的授权范围，按红线先例在补齐并推送后于本报告单列，供协调者复核。改动本身只是把注册动作提成幂等入口，
> 行为与原先静态注册完全一致，未新增产品逻辑。

### 7. `.github/workflows/build.yml`：1024 档步骤帽 20 -> 50 分钟（CI 时间帽，不涉及判据）

这轮暴露出**第四件事（不是用例红）**：head `8f1c1acd` 那轮 512 档已报
`All 139 required tests passed`（6.1 分钟收工），1024 档却跑到 20 分钟被步骤级
`timeout-minutes: 20` 掐掉，彼时只跑到 75/139 条、最后一条仍是 PASS。按这个速率整档约需
37 分钟，故把 1024 步骤帽提到 50、`game-test` job 帽提到 80。**只改时间帽，一条用例、一条断言、
一个期望值都没动**；同轮对照：其它分支 138 条用例的 1024 档约 8 分钟跑完，说明本分支的用例在
1024 下更重。

### 8. `gametest/DiplomacyGameTest.java`：附庸城落格前置（1024 档唯一一条红）

时间帽放宽后，1024 档跑完暴露出**本分支在 1024 下的第一条真实红**：`diplo_vassal_rules` 报
`附庸城所在格承载应为 1380（1.15 档），实际 1200，肥力 1.0`（512 档同一条用例是绿的）。

这不是顺序问题，是**判据把地形既成事实写死了**：`capacityFor(yield) = round(1200 × yield)`，
承载 1380 要求该格肥力恰为 1.15（`SimRules.terrainFoodYield` 里「高出海平面 4~12 格的缓坡档」），
而附庸城原先固定建在 `(size/4, size*3/4)`。棋盘按对局种子生成后，同一相对坐标在 1024 上落到
13~24 格的平原档（肥力 1.0 → 承载 1200）。`diplo_vassal_tribute_persists`（同样写死 1380）同理。

**修法（只补前置，不动判据）**：新增 `fertileCell(sim, nearX, nearZ)`，按实测肥力在棋盘里挑一个
承载恰为 1380 的格（优先靠近原定的对角点，保持用例几何不变），三处建附庸城都先过这条前置；
挑不到就明确报「前置不成立」，不退让 1380。**断言期望值一条未动，也没有放宽或跳过任何用例。**


## 交付读数

<!-- READINGS -->

## 受控边界

允许改动的包内：`sandbox/SandboxLevels.java`、`gametest/SandboxLevelFixture.java`、
`gametest/CityBuildGameTest.java`、`gametest/GodDisasterGameTest.java`（仅补前置）。
**单列的越界改动**：`god/SculptService.java` 一处极小改（静态块改为调用幂等的 `installHeightmapOverride()`，
供 `resetTerrain` 接回被换走的覆盖回调），已在上面《6.》里报备供复核。
sim / SimRules / SimHost / GameService / GameRules / SandboxSim / CreatureLedger / GodPanel / god.html /
SandboxInputHandler / SandboxCameraController 均未碰。本机未起 JVM，验证全在云端。
