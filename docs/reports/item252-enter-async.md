# Item 252：enter 不再读世界

## 结论

- `/worldbox enter` 与 `SetupService.gridOf` 改走 `SandboxHeightmapSender.mapWithoutWorldReads`：
  地形高度与色号算全（雕塑 / 城市地坪两条链都在内存数组上算），**覆盖色（焦黑 / 病斑）不读世界**，
  只抄覆盖色缓存里的旧值，没算过就是 `NONE`。
- `map()` 语义未变：仍然按线程身份（`isSameThread()`）决定要不要真读，后台重发线程 `prepare`
  拿 `CACHE_LOCK` 去读方块会死锁，那条约束还在。
- 覆盖色仍由灾害发生时的 `markRect` / `markColumns` 增量补；`OverlayRefreshQueue` 的刷新逻辑、
  三个常量与 `tick` 的判定顺序**一行未动**。

## 为什么不是 `markAll()`

`markAll()` 置 `allDirty`，`tick()` 里随即 `bumpOverlayVersion()`，等价于「下次取图整图重算」——
同一个 bug 只是延后一两个 tick 发作。`markRect(0, 0, size-1, size-1)` 也不行：整图一个矩形必然超过
`FALLBACK_COLUMN_RATIO`（0.30），`collapse()` 会把它退回 `markAll()`。所以 enter **什么都不登记**。

## 已核：enter 路径上的两处覆盖层都不读方块

- `ColumnOverride.topSolid` = `SculptService.overrideAt`：纯内存
  `STATES.get(server).overrides.get(columnKey(x, z))`，不碰 `ServerLevel` 的方块表。
- `ColumnPlate.topDelta` = `CityPlateOverlay.topDelta` → `HeightmapOverlay.topDelta`：纯 Java 静态数组
  查表（`HeightmapOverlay` 不引任何 `net.minecraft` 类型）。

结论：**已核，这两条都不读世界**，enter 路径读方块的唯一来源就是覆盖色那一项。

## 已知限制（有意取舍，不加持久化）

覆盖色（焦黑 / 病斑）只存在内存静态数组（`overrideIds` / `overrideComputed`）里，服务器重启后清空。
多人服重启后，玩家在远景上看不到上次烧过的地面，直到那片被新灾害重新标记。

这是有意的取舍，**不在本次修复里加持久化** —— 那要动 `SimSavedData` 的存档格式，属独立设计改动。
同一进程内重进世界不受影响：第一帧远景就带着已有的覆盖色（由 G518 钉着）。


## 装饰层静止信号（G5）

- `/worldbox far status` → 一行严格 JSON，走指令回话通道（和 `/worldbox enter` 同一条路），
  512 档实测：`{"pending":0,"busy":false,"refreshes":8,"maxStepMillis":2710,"lastStepMillis":0}`
  （五个字段全对应 `OverlayRefreshQueue` 现成的只读访问器，一个不多造。）
- 每刷完一轮的日志行：
  `[worldbox] [far-overlay] settled pending=… busy=… refreshes=… fallbacks=… lastStepMs=… maxStepMs=…`

两个出口都只抄静态计数，不碰世界、不加锁。画面侧场景脚本读那个 JSON，判「都 false 了才截图」。
`EnterHeightmapGameTest#farStatusIsMachineReadable`（batch `g519`）走指令通道真跑一次 `/worldbox far status`，
把回话收回来逐字段比对：一行 JSON、五个键齐全、值与 `OverlayRefreshQueue` 的只读访问器逐一相等。

## 验证

本机一个 JVM 都不起，全部走 GitHub Actions（`Build & GameTest`，512 / 1024 两档）：门禁命令与原始输出见 PR。

- `EnterHeightmapGameTest#enterMapSkipsWorldReadsButKeepsHeights`（batch `g517`，G3）：不读世界口径在
  焦黑列报 `NONE`、真读路径报 `COAL`、`map()` 仍认得出、两条口径的 `topSolid` 逐列相同。
- `EnterHeightmapGameTest#reenterKeepsOverlay`（batch `g518`，G6）：先进一次世界 → 某列真读记成 `COAL` →
  作废整图缓存后按重进世界取图，那一列立刻就是 `COAL`。
- `EnterHeightmapGameTest#farStatusIsMachineReadable`（batch `g519`，G5）：指令通道回一行严格 JSON，
  五个字段值与 `OverlayRefreshQueue` 的只读访问器逐一相等。
- G6 反证：把 `decorate` 不读世界那一支改成一律 `NONE`，`reenterKeepsOverlay` 必须红；改回来必须绿。

