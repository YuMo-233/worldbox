# Item 330：地形 GameTest 顺序脆弱性的根因与修复

## 结论

**不是测试顺序问题，是产品 bug：`SandboxLevels.rebuild` 换种子重建沙盘时，没有让高度图缓存失效。**

`SandboxHeightmapSender` 的高度图缓存只按「边长 + 海平面」两个键命中（`cacheGet`，`SandboxHeightmapSender.java:232`），
**不认地形种子**；而 `invalidateCache()` 在全项目里只有一个调用点——服务端启动时
（`SandboxChunkManager.onServerAboutToStart`，`SandboxChunkManager.java:59`）。

于是「重建沙盘」这条路上换掉了地形，缓存却还留着上一张图：远景网格、模拟地形肥力、
建城落点、捏地形复核全都读到旧高度，而真方块已经是新地形。

## 失败证据

### 改前（run 49579349933，game-test job 152682662745，512 档）

```
godfirepersistsandstaysout failed at -99917, -60, -8560303! 造不出半径 5 的平地，size=512
godfireignitesandburnsout failed at -99935, -60, -8560296! 造不出半径 5 的平地，size=512
m5_sculpt_resends_heightmap failed at -99923, -60, -8560268! M5-7 高度图中心列 top=64，真方块 top=66
far_mesh_height_matches_terrain failed at -99899, -60, -8560261! 高度图和真方块对不上：格子 (32,32) 高度图 71，维度里最高固体方块上方是 67（差 4）
```

结尾：`139 GAME TESTS COMPLETE IN 6.191 min` + `4 required tests failed :(`

### 第一次尝试（run 49605738827，head f44e7909，512 档）

补了「区块预热」后不但没修好，失败反而从 4 条涨到 7 条：

```
godfireignitesandburnsout failed at 4946470, -60, 11849398! 造不出半径 5 的平地，size=512
diplo_vassal_rules failed at 4946512, -60, 11849412! 附庸城所在格承载应为 1380（1.15 档），实际 1200，肥力 1.0
m5_sculpt_resends_heightmap failed at 4946482, -60, 11849426! M5-7 高度图中心列 top=64，真方块 top=66
far_mesh_height_matches_terrain failed at 4946506, -60, 11849433! 高度图和真方块对不上：格子 (32,32) 高度图 75，维度里最高固体方块上方是 67（差 8）
far_mesh_shots_and_colors failed at 4946482, -60, 11849440! 棋盘内的湖面没生成
diplo_vassal_tribute_persists failed at 4946488, -60, 11849447! 附庸城所在格承载应为 1380（1.15 档），实际 1200，肥力 1.0
```

结尾：`139 GAME TESTS COMPLETE IN 5.801 min` + `7 required tests failed :(`

## 根因证据

### 1. 预热方向是错的（已被排除）

原先假设「`SculptService.set` 的 `setBlock` 因区块未加载静默返回 false」。日志里 39339 次
`sculpt setBlock 没生效` 看似支持这个假设，但补预热后落空坐标依旧遍布整个棋盘（x 覆盖 2..504，
z 覆盖 17..504），数量没降——说明 `setBlock` 返回 false 的原因是「该位置方块状态本来就没变」，
不是「区块没加载」。

而且预热里的 `getChunkSource().tick(() -> true, true)` 会推进水与随机刻，
把原本通过的 `far_mesh_shots_and_colors`（湖面）、`diplo_vassal_rules` / `diplo_vassal_tribute_persists`
（承载）弄失败。**该方向已撤销。**

### 2. 时间戳把失败钉在「重建」之后

新 run 日志里只有一次沙盘重建：

```
17:50:06.700  [worldbox] 沙盘已重建：种子 840027583815854219，目录 ./world/./worldbox-sandbox/round-10/
17:50:06.701  第 2 局开始（种子 840027583815854219）：沙盘已重建，每人点一格地图立国，投完自动开跑。
```

而 5 条失败的报错时间全部排在它之后：

```
17:50:09  diplo_vassal_rules failed
17:50:19  m5_sculpt_resends_heightmap failed
17:50:25  far_mesh_height_matches_terrain failed
17:50:29  far_mesh_shots_and_colors failed
17:50:34  diplo_vassal_tribute_persists failed
```

（`godfireignitesandburnsout` 在 17:50:05 失败，排在这次重建之前——它踩的是**上一次**重建留下的旧图：
前面某条用例 `cleanup` 里也调了 `SandboxLevels.rebuild`，那次同样没清缓存。同一条根因。）

### 3. 缓存键不认种子

`SandboxHeightmapSender.cacheGet`（`:232`）只比 `size` 与 `seaLevel`：

```java
if (cached != null && cachedSize == size && cachedSeaLevel == seaLevel) {
    return cached;
}
```

### 4. 重建路径没清缓存

`SandboxLevels.rebuild`（`:141`）换层换种子时只调了 `SandboxChunkManager.onLevelReplaced()`，
那函数只清 `sandboxLevel` / `pendingRimChunks` / `rimPlacedChunks` 三个静态字段，**没碰高度图缓存**。
而 `invalidateCache()` 全项目只有 `SandboxChunkManager.java:59`（服务启动）一个调用点。

### 5. 每条失败都接到这条链上

| 失败用例 | 读的是哪张旧图 |
|---|---|
| `m5_sculpt_resends_heightmap` | `SculptService.lastHeightmap`（重发时按 `SandboxHeightmapSender.map()` 拿缓存）vs 真方块 |
| `far_mesh_height_matches_terrain` | `map.surfaceY` vs `realSurfaceY`（真方块） |
| `far_mesh_shots_and_colors` | 湖面网格按高度图裁剪，旧图上没有湖 |
| `diplo_vassal_*` | `SimHost.buildTerrain` → `HeightmapTerrainSource.buildHeightmap` → `SandboxHeightmapFactory.build`（同一份缓存）→ `foodYield` 按 `map.topSolidAt(x,z) - seaLevel` 分档，旧图高度落在低档 → 肥力 1.0 而非 1.15 → 承载 1200 而非 1380 |

## 改动

### 1. `SandboxLevels.java:225`（核心修复）

```java
BUILT.put(server, seed);
// 换了一层新地形：高度图缓存只按边长/海平面记，不认种子，不清就会把上一张图的
// 高度当成这一张（远景网格、模拟地形、建城点全跟着错）。缓存只在服务启动时清过，
// 重建这条路必须自己清。
SandboxHeightmapSender.invalidateCache();
```

`invalidateCache()` 一次清掉 base 缓存、装饰层（`decorated*`）与覆盖 id 缓存（`clearOverrideCache()`），
覆盖上面 5 条失败的读数来源。

### 2. `SimSyncTickGateGameTest.java:115`

teleport 进沙盘的 `ServerPlayer` 改为在 `finally` 里 `discard()`，
并在 finally 末尾 `SimSyncService.resetSnapshotAssemblies()`，避免用例给后面的用例留残留。

## 交付读数

<!-- READINGS -->

## 受控边界

本轮只碰了 `SandboxLevels.rebuild` 与 `SimSyncTickGateGameTest`；
sim / SimRules / SimHost / GameService / GameRules / SandboxSim / CreatureLedger / GodPanel / god.html /
SandboxInputHandler / SandboxCameraController 未改动。
本机未起 JVM 实例，验证全部在云端完成。
