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

## 交付读数

<!-- READINGS -->

## 受控边界

本轮除 `sandbox/SandboxLevels.java`（在允许改动的 sandbox 包内）外的产品代码未改动；
sim / SimRules / SimHost / GameService / GameRules / SandboxSim / CreatureLedger / GodPanel / god.html /
SandboxInputHandler / SandboxCameraController 均未碰。本机未起 JVM，验证全在云端。
