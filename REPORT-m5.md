# M5 神级干预 · 施工报告

工单：`specs/worldbox-m5-god-tools.md`（定案，未改动）
分支：`YuMo/sanddab-m5-god`（从 `master` / `ebdc12c` 开，未合 master、未开 PR）
日期：2026-12-04

## 1. 一句话

上帝视角现在真能伸手：一片一片把地形捏高捏低压平（有城的列不碰、撤得回来）、往地上放一批移民立刻长出一座城、
对着某座城下令扩张或出兵；这些操作只有裁判（permission ≥ 2）能动，普通玩家换来的是一句「只有裁判能动这个世界」，
且世界一个方块都不会变。

## 2. 交付物

### 2.1 新包 `com.yumo233.worldbox.god`（世界层干预）

| 文件 | 行数 | 干什么 |
| --- | --- | --- |
| `SculptPlan.java` | 196 | 纯地形规划内核。给定中心、半径、模式、量、允许区间、禁改列集合，算出每列地表新高度（`List<ColumnChange>`），外加 `apply` / `undo` 两个高度数组算子。**不引用任何 `net.minecraft` 类型**，单测随便喂 |
| `SculptService.java` | 492 | 服务端执行器：规划 → 分帧落方块（按 `build.tickBudgetMillis` 的时间预算，单次上限 20000 列）→ 改完立刻重发高度图 → 整列旧方块进撤销栈 |
| `SculptUndoStack.java` | 44 | 撤销栈，深 8，超了丢最旧并写日志 |
| `SettleService.java` | 143 | 放移民建城：归玩家自己的王国（没有就 `foundPolity` 新开一个），建完立刻踢 `CityBuilder` 铺第一版房屋 |
| `OrderService.java` | 97 | 对城下令 expand / attack，只走 `SimControl`，sim 包的数学一行没动 |
| `GodTools.java` | 96 | 权限纯判定 `allowed(int)`、拒绝文本、状态行拼装、王国调色板选色 |
| `GodPermissions.java` | 18 | `allowed(CommandSourceStack)` = 非空且 `hasPermission(2)` |
| `SandboxGodCommands.java` | 177 | 指令层：`sculpt` / `settle` / `order` / `god status` 四棵子树 |

### 2.2 改到的已有文件（改动都很小）

- `command/WorldBoxCommands.java`：`onRegisterCommands` 链上加了四个 `.then(...)`（`node()` / `settleNode()` /
  `orderNode()` / `statusNode()`），位置在 `build` 段之后。`pixel` / `sim` / `build` / `ui` 四段一行没动。
- `Config.java`：新增 `sandbox.minSurfaceY`（默认 40）、`sandbox.maxSurfaceY`（默认 95），范围都是 1~250。
- `build/CityBuilder.java`：新增 `invalidateTerrain(MinecraftServer)` —— 地形被捏过之后把整盘高度图和每座城的地形采样缓存作废，
  下一 tick 城按新地形重新规划（否则房屋会悬空或被埋）。
- `far/SandboxHeightmapSender.java`：新增「地形改造补丁」层。`setColumnOverride` 注册一个按列覆盖地表高度的回调，
  `bumpOverlayVersion()` 让装饰过的地图作废重算；`/worldbox enter`、捏完立即重发、城市建造器读高度图都会走这层覆盖，
  不会退回生成器原高度。

### 2.3 测试

- 纯逻辑单测 `src/test/java/com/yumo233/worldbox/god/`：`SculptPlanTest` 10 条 + `GodToolsTest` 3 条。
- GameTest `src/main/java/com/yumo233/worldbox/gametest/M5GameTest.java`（606 行）：5 条，并入原有 15 条共 20 条。

## 3. 三招怎么落地的

### 3.1 捏地形

`SculptPlan.plan(size, centerX, centerZ, radius, mode, amount, minTop, maxTop, heightAt, forbidden)` 是纯函数：

- 作用域是圆：`dx² + dz² <= radius²`；
- `raise` / `lower` 在原地表高度上 ±`amount`；`flatten` 整片压到**中心列当前高度**；
- 新高度夹进 `[minTop, maxTop]`，被夹的列数记在 `Result.clamped()`；
- 盘外和「有城的列」（`Forbidden` 判定，服务层给的是每座城向外扩一圈的方形足迹）一律不动，记在 `Result.skipped()`。

`SculptService` 拿到 `Result` 后按列铺：`SET_FLAGS = 2`（只发客户端通知，不触发邻块更新），单次最多 `20000` 列，
超过就按 `CityBuilder.tickBudgetMillis()` 的时间预算分帧，`flush(server, 轮数)` 可以在测试里一口气跑完。
每一列**先把 `oldTop..新高度` 整列原方块读进 `BlockState[]`，再整列写**——这一点是踩坑换来的，见 §5。
铺完调 `CityBuilder.invalidateTerrain(server)` + `SandboxHeightmapSender.bumpOverlayVersion()` + 重发高度图，
`resendSeq` +1，回话里报 `重发高度图 seq=N`。

撤销：`/worldbox sculpt undo` 把栈顶那次记录的整列旧方块写回去，写完同样重发高度图。栈深 8，丢最旧的写 INFO 日志。

### 3.2 放移民建城

`SettleService.settle(source, x, z, name, polityId)`：不给 `polityId` 就取 `sim.playerPolityId()`，
没有（0）就 `foundPolity("<玩家名>的国", GodTools.nextPolityColor(sim))` 再 `setPlayerPolity`。
位置非法时把 `IllegalArgumentException` 原文翻成一行大白话回话（原文进日志），不崩。
建完立刻循环踢 `CityBuilder.tick` + `flush`（最多 512 轮）直到这座城的规划铺完，回话报城 id、坐标、人口、王国。

### 3.3 对城下令

`OrderService.expand` / `attack` → `SimControl.orderExpand` / `orderAttack`，sim 包的 `SimRules` / `CityGrowth` / `Battle`
一个数没动。回话带城 id，attack 还带兵力数字。城不存在、target 不存在、出兵不足都翻成一行大白话。

### 3.4 权限

- `/worldbox` 整根原本就是 `hasPermission(2)`，权限层没改。
- 额外一层显式判定：`GodTools.allowed(int permissionLevel)` 是纯函数（`>= 2`），`GodPermissions.allowed(CommandSourceStack)`
  包一层（非空 + `hasPermission(2)`），指令层和服务层都判一次。
- 拒绝文本 `GodTools.DENY_MESSAGE = "只有裁判能动这个世界"`，单测里精确比对这个字符串。

## 4. 门禁实测原文

全部是最终代码版跑出来的。日志在项目根 `.tmp-m5-*.log`（Windows GBK，读取要
`sed 's/\x1b\[[0-9;]*m//g' <log> | iconv -f GBK -t UTF-8`），门禁条目已追加到 `GATES.md` 末尾 `## M5` 一节。

### M5-1 编译

```
$ ./gradlew build --console=plain
BUILD SUCCESSFUL in 1s
7 actionable tasks: 1 executed, 6 up-to-date
```

### M5-2 数据生成

```
$ ./gradlew runData --console=plain
BUILD SUCCESSFUL in 22s
8 actionable tasks: 1 executed, 7 up-to-date
```

### M5-3 纯逻辑单测

```
$ ./gradlew test --rerun-tasks --console=plain
BUILD SUCCESSFUL in 7s
6 actionable tasks: 6 executed
```

21 条全 PASSED：GodToolsTest 3 条（`statusLineMatchesGateFormat` / `onlyPermissionTwoAndAboveMayTouchTheWorld` /
`denyMessageIsExact`），SculptPlanTest 10 条（`lowerIsClampedAtMin` / `undoStackKeepsDepthEightAndDropsOldest` /
`raiseIsClampedAtMaxWithCorrectCount` / `forbiddenColumnsAndOutsideBoardAreSkipped` / `modeParseIsCaseInsensitive` /
`radiusShapeIsACircleWithinTenPercent` / `flattenUsesCenterHeight` / `undoStackPopOnEmptyReturnsNullAndClearWorks` /
`applyThenUndoRestoresEveryCell` / `invalidArgumentsThrow`），SandboxSimTest 8 条（原有）。

### M5-4 ~ M5-7、M5-9 GameTest

```
$ ./gradlew runGameTestServer --console=plain
========= 20 GAME TESTS COMPLETE IN 1.565 min ======================
All 20 required tests passed :)
BUILD SUCCESSFUL in 1m 57s
```

五条 M5 用例的日志原文：

```
M5-4 捏地形选址 x=512 z=64 top=65 cities={#1@(512,512)t1, #2@(612,512)t1, #3@(612,612)t1, #4@(256,768)t3, #5@(4,4)t3, #6@(256,256)t3}
M5-4 抬高后中心=73 半径外=62 改了 197 列
PASS m5_sculpt_raise_and_undo

M5-7 重发 seq=1 高度图中心=67 真方块=67
PASS m5_sculpt_resends_heightmap

M5-5 建城选址 (464,96) 现有城 6 座，玩家王国 #1
M5-5 城 #7「M5新城」@(464,96) 国#1 人口20
M5-5 铺完 709 格，plan 键位非空气 657 格
PASS m5_settle_founds_city

M5-6 攻方 #9 @(864,96) 兵30 → 守方 #2 @(612,512)
M5-6 tick=0 军 #1 兵力30 目标#2 行军中
PASS m5_order_attack_creates_marching_army

M5-9 四个入口都回了「只有裁判能动这个世界」，世界无变化
PASS m5_non_op_cannot_touch_world
```

各条断言口径：

- **M5-4**：工单写的是 `sculpt at 512 <中心z>`，但开局玩家城可能就压在 (512,512)，所以沿 x=512 找一块离所有城建筑足迹最远的空地再捏，
  日志把当时六座城坐标一起打出来方便复现。断言：中心列 `+8`、半径外列前后高度相同、`clamped==0`、`pending==0`、
  重发序号 +1、撤销栈 1→`undo` 后 0，且圆内每一列 `oldTop..oldTop+8` 共 9 格在 undo 后逐格 `BlockState` 相等。
- **M5-5**：`sim.cities().size()` +1，新城 `polityId == sim.playerPolityId()` 且不为 0；建造器跑到铺完后取
  `CityLayout.Plan.blocks()` 的键位集合，数世界里现在的非空气方块（657 ≥ 100），并逐格断言属于该城 tier 的材质族。
- **M5-6**：逐 tick 找（最多 21 次）`army.homeCityId == 攻方 && army.targetCityId == 守方 && army.marching`，实际 tick=0 就看到；
  回执里的兵力数字必须 > 0。
- **M5-7**：半径 4、抬高 2 的小改动，断言重发序号 +1、重发高度图尺寸 = 沙盘尺寸、`mapTop == realTop == oldTop + 2`。
  用例末尾补了 `undo` + flush，免得 +2 格地形残留影响后续用例（GameTest 共用一个沙盘维度）。
- **M5-9**：用 `server.createCommandSourceStack().withPermission(0).withSuppressedOutput()` 的假 source 直接打四个服务层入口，
  断言每个都 `ok()==false` 且 `message()` 精确等于 `GodTools.DENY_MESSAGE`，之后高度、城市数、军队数、撤销栈都没变。

### M5-8 实跑截图

见 §6，目前状态是「等 mcgate 的 visual 槽」——同一时间另一个工人在同一台机器上跑 M4 的客户端截图，机器只允许一个 MC 窗口。
拿到槽之后的步骤已经备好：`run/mods/aiscaffold-1.0.0.jar` 已就位，`run/config/aiscaffold-common.toml` 的 `[http] port` 改成 25609。

## 5. 踩到的坑（写下来免得下一个人再踩）

1. **undo 复原不回去，小草变空气。** 第一次跑 M5-4 红在
   `M5-4 撤销后 (507,70,73) 没复原：原 Block{minecraft:short_grass}，现 Block{minecraft:air}`。
   根因：`SculptService` 原先「边读原方块边 `setBlock`」，flag=2 仍然会触发支撑/邻接检查，把上方的小草提前弹掉，
   于是存进撤销表的是 air 而不是 short_grass。改成两遍：先把整列原方块读进 `BlockState[] removed`，再整列写入。
2. **`CityLayout` 直接放的方块不在 `CityMaterial` 调色板里。** M5-5 统计「是否城材质族」时被农田、水、工作台、火把、
   红床这些直接放的方块绊住，调色板补了 FARMLAND / WHEAT / WATER / CRAFTING_TABLE / FURNACE / TORCH / WALL_TORCH /
   RED_WOOL / RED_CARPET / RED_BED。
3. **`runData` 会假死 20+ 分钟。** 主线程停在 `oshi.driver.windows.wmi.Win32Processor.queryProcessorId`
   ← `com.ishland.c2me.base.ModuleEntryPoint.tryFetchCoreCount0`，日志是
   `COM exception querying Win32_Processor ... Error was -2147217358: Failed to enumerate results.`。是这台机器 WMI 间歇性挂起，
   不是代码问题；WMI 缓过来后同一条命令 22 秒过。`wmic` / `Get-CimInstance` 在这台机器上同样会挂。
4. **内存不够 JVM 直接崩。** `Native memory allocation (mmap) failed to map 98566144 bytes for G1 virtual space` /
   `页面文件太小，无法完成操作`。本机常驻三个 `llama-server` 吃掉约 13GB，跑 Gradle 一律带 `JAVA_TOOL_OPTIONS="-Xmx1g"`。
5. **`taskkill //PID x //F` 在这台机器上常静默失败**（返回 0 但进程还在），改用
   `powershell -NoProfile -Command 'Stop-Process -Id <pid> -Force'`。
6. **`mcadb.cmd` 不能用 `powershell -File` 跑**（报「文件必须具有 .ps1 扩展名」），要 `cmd //c "bin\mcadb.cmd ..."`。

## 6. 没做到的 / 待补

- **M5-8 实跑截图未完成。** 需要独占 MC 客户端窗口（`mcgate` 的 `visual` 槽），而同一时间另一个工人在同机做 M4 的呈现与 HUD，
  一直占着这个槽（`[visual] BUSY holder=m4-hud ...`）。已按工单排队（`acquire --holder "m5-god" --kind visual`），
  拿到槽就补 `docs/debug_shots/m5-before.png` / `m5-after.png` 两张同机位截图和像素差数字，并在 `GATES.md` 的 M5-8 条目、
  本节同步补上。**所以在补完之前，M5-8 是「未验」状态，不算过。**
- 除 M5-8 外，M5-1~M5-7、M5-9 全部实测通过。

## 7. 下一步建议

1. 先把 M5-8 补完（等 M4 释放 `visual` 槽），补完这条门禁才算九条全绿。
2. `sculpt` 现在只改「地表高度」这一层，边缘不做坡度过渡；视觉上圆边界会比较硬。想要更自然可以给 `SculptPlan` 加个
   边缘权重（离圆心越远量越小），纯函数里改，单测照样能覆盖。
3. 地形改造补丁（`SandboxHeightmapSender.setColumnOverride`）是进程级静态单例，多沙盘并存时不成立；目前服务端只有一个沙盘维度，
   真要支持多个得改成按维度存表。
4. `SettleService` 建完城会同步踢最多 512 轮建造预算，大城可能占掉一 tick 的预算；可以考虑改成「先铺一小片、其余交给自动 tick」。
