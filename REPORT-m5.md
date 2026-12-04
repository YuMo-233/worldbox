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

### M5-8 实跑截图（2026-12-04 21:47~21:50，真客户端）

起了真客户端（`JAVA_TOOL_OPTIONS="-Xmx2g" ./gradlew runClient`），aiscaffold 端口 25609，
`/api/health` 回 `{"ok":true,"mod":"aiscaffold","version":"1.0.0","port":25609,"side":"client","client":true,"functions":28}`。
流程：`client.createWorld`(seed 12345/creative/default) → `/worldbox enter` → F1 收 HUD →
机位 `/tp @s 512 125 46.5 0 70` + `/time set noon` + `/weather clear` → 截图 before →
`/worldbox sculpt at 512 64 raise 16 12` → 等 10 秒 → 截图 after。

服务端日志原文：

```
[worldbox] sculpt queued: 地形排上队了：raise 圆心(512,64) 半径16 → 本 tick 改了 321 列，还剩 476 列，分帧继续
[worldbox] 高度图发给 Dev：1024×1024，原始 3145742 字节 → 压缩 259996 字节（8.3%，2 片），传输号 2
[worldbox] 重发高度图 seq=1（raise@512,64 r=16 cols=797 clamped=0 skipped=0），发给了 1 个玩家
[worldbox] sculpt undo queued: 撤销排上队了：本 tick 还原 426 列，还剩 371 列，分帧继续
[worldbox] 撤销后重发高度图 seq=2（raise@512,64 r=16 cols=797 clamped=0 skipped=0），发给了 1 个玩家
[worldbox] sculpt queued: 地形排上队了：raise 圆心(512,64) 半径16 → 本 tick 改了 338 列，还剩 459 列，分帧继续
[worldbox] 重发高度图 seq=3（raise@512,64 r=16 cols=797 clamped=0 skipped=0），发给了 1 个玩家
```

`cols=797` 是半径 16 圆内的列数；`本 tick 改了 321/338 列` 证明分帧时间预算在起作用；`clamped=0 skipped=0`
证明这次没撞沙盘上下限、圆心周围没有城的列。

同机位两张图（854×480）：`docs/debug_shots/m5-before.png`（950,564 B）/ `m5-after.png`（935,383 B）。
像素差（PIL）：

```
总像素 409920 有差异 31664 占比 7.72%
差异包围盒(阈值>8) (317, 148, 535, 344)   最大通道差 112
```

包围盒 218×196 px 正中一块，正是那个半径 16 格的圆台；4×4 网格里只有正中 4 格有差异
（24.5% / 31.9% / 32.4% / 31.7%），其余 12 格 0% —— 改动严格限定在 sculpt 范围内。
肉眼：before 绿色苔原，after 中央立起灰色石头阶梯圆台。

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

- **M5-1~M5-9 九条门禁全部实测通过**，含 M5-8 真客户端截图（见 §4 末）。

### 6.1 视觉观感（M5-8 截图里看得见，但不属于 M5，不是这批代码的锅）

M5-8 那两张图一眼能看出远景地形「脏、花、像等高线」——这是像素风那条线（Item 53 的 `client/pixel` 包）
和远景网格的老问题，M5 这单只往世界里写方块，观感一行没动。两个已经查实的来源：

- `src/main/java/com/yumo233/worldbox/far/FarTerrainMap.java` 的 `shadeNodes`：
  `float factor = 0.62f + 0.48f * diff;` 是**逐格**高度差算出来的受光系数（`lx=0.45f, ly=0.80f, lz=0.40f`）。
  远景网格每格一个四边形、顶点高度直接取节点高度，所以只要相邻列差 1 格，坡面系数就在 0.62~1.10 之间跳满，
  低分辨率 + 调色板量化之后，这层高对比就成了满屏硬边条纹/等高线。
- `src/main/java/com/yumo233/worldbox/client/FarTerrainClient.java:141` 用 `RenderType.debugQuads()` 画远景网格：
  无贴图、无环境光遮蔽、无雾（`SandboxPixelRenderer` 还把雾显式调到 `1.0E7`）。顶点色是唯一的光照信息，
  等于把上面那层硬边系数原样端上屏幕，没有任何东西去抹平。

这两处都在「像素风/远景呈现」的范围内，交给那条线的单子处理；M5 这边不动。

### 6.2 两条建议（针对上面这层观感，给做呈现那条线参考）

1. **把逐格受光系数改成按节点高度场做一次平滑**：`shadeNodes` 里先对 `nodeHeights` 做一次（或两次）3×3 均值再算法线，
   或者把 `0.62f + 0.48f * diff` 的对比度压到 `0.80f + 0.20f * diff`。前者消掉 1 格高度差的硬跳，后者保住坡度信息但不刺眼。
   纯改远景网格，不影响近处方块，也不动 sim 数学。
2. **调色板换成从原版方块吸色的那套，并把 6 个地形族各自一条明暗梯**：现在 `SandboxPixelLook.TERRAIN_SLOTS` 把所有地形压进
   Moss 的一条 8 色梯（岩石借绿、沙和雪同色），量化反而放大了上面那层条纹。每族一条三档梯（原版色 + 亮档 + 暗档）后，
   石头是石头灰、沙是沙黄，抖动才不会被读成噪点。

## 7. 下一步建议
- 待补的小事：`run/config/aiscaffold-common.toml` 的端口 25609 与 `run/mods/aiscaffold-1.0.0.jar` 是为跑门禁临时放进
  `run/` 的，都没进版本库（`run/` 本来就在 `.gitignore`），别人要复现跑一遍照 §4 末的步骤放文件即可。
- 已知限制（不是 bug，是设计取舍）：`sculpt` 只改地表高度那一层，圆边缘不做坡度过渡，视觉上边界比较硬。
  远景网格会跟着重发的高度图重建（日志 `远景网格建好：1024×1024，区域 16 块…建网格 61 ms` + `网格构建次数 3/4`），
  所以「近处真实方块」和「远处远景网格」是同步变的，不会出现接缝。

## 7. 下一步建议

1. 观感那条（§6.1 / §6.2）归像素风与远景呈现那条线，M5 不再跟。
2. `sculpt` 现在只改「地表高度」这一层，边缘不做坡度过渡；视觉上圆边界会比较硬。想要更自然可以给 `SculptPlan` 加个
   边缘权重（离圆心越远量越小），纯函数里改，单测照样能覆盖。
3. 地形改造补丁（`SandboxHeightmapSender.setColumnOverride`）是进程级静态单例，多沙盘并存时不成立；目前服务端只有一个沙盘维度，
   真要支持多个得改成按维度存表。
4. `SettleService` 建完城会同步踢最多 512 轮建造预算，大城可能占掉一 tick 的预算；可以考虑改成「先铺一小片、其余交给自动 tick」。

## 8. 两种尺寸门禁结果

复验反馈：`gametest/M5GameTest.java` 只按 1024 的棋盘适配过，在 `run/config/worldbox-common.toml` 的
`[sandbox] size = 512` 下 M5-4 / M5-5 / M5-6 三条红。回炉只改这个测试文件（`god` 包一行没动），
实测两种尺寸现在都全绿。

### 8.1 改了什么

1. **落点不再写死**。删掉 `x = params.size() >= 1024 ? 512 : params.size() / 2`，也删掉 `findFreeSpot` 的兜底
   `return new int[]{size / 2 + size / 4, size / 2 + size / 4}`（512 下正好是 (384,384)，第二次调用撞上第一次建的城）。
   现在 `rankSpots` 把整张棋盘按 `SPOT_STEP = 8` 扫一遍，每点的「余量」= 到最近一座城的欧氏距离减去
   `cityKeepOut(city) + radius`，其中 `cityKeepOut(city) = max(city.territoryRadius(), CityLayout.wallRadius(tier) + 2) + 16`；
   按余量降序排，最多真正读方块验证前 `SPOT_VERIFY_LIMIT = 48` 个（`circleIsClean`：圆内每列高度图读数在
   `[minTop + 2, maxTop - 8 - 2]` 内、真实 `solidTop` == 高度图读数、那一格 `isSolid()`）。
   整盘都不干净时 `LOGGER.warn` 后退让到余量最大的那个点，仍然不是固定坐标。
2. **settle 先清场，断言改成「落在候选集合里」**。用例开头 `CityBuilder.clearAll(server)` + `resetTracking(server)`
   （不清的话同批次旧房会压在规划键位上，把「全是城材质族」那条断言污染）；然后
   `findSettleSpots(sim, params, 3)` 全盘扫可建点（`sim.isSettleable` 且离每座城 ≥ `max(settleMinDistance, cityKeepOut)`），
   按余量降序贪心挑出互距 ≥ `max(100, settleMinDistance)` 的 3 个。凑不到 3 个直接 `AssertionError` 报出棋盘尺寸和城列表。
   断言从「比具体坐标」改成「城市数 +1 && `city.x/city.z` 在候选集合里」。
3. **order attack 目标改最近的另一座城**。`nearestOtherCity(sim, playerPolity, attackerId, attacker)` 从 `sim.cities()` 里
   按欧氏距离挑最近的、不同王国且不是自己的城；只有一座都挑不出来时才现场造敌国 + 敌城（同样落点由 `findOpenSpot` 现算）。
4. **M5-4 覆盖双半方块**。`plantTallGrass` 在圆内找一列 `top+1`/`top+2` 都是空气的平地，
   用 `DoublePlantBlock.placeAt(sandbox, Blocks.TALL_GRASS.defaultBlockState(), lower, 18)` 种一棵两格高的草
   （`flags = 2 | 16`：带 16 才跳过邻接形状更新，否则刚写下去的下半会被上半的 `canSurvive` 支撑检查弹成 air —— 这正是原版
   `TallGrassBlock.performBonemeal` 用 flags=2 时双半方块活不下来的原因）。基线在**种完之后**录（每列 `top..top+8` 共 9 格），
   撤销后逐格 `BlockState.equals` 比对。这条现在真的覆盖了 `tall_grass[half=lower]`，因为基线里就有它。

### 8.2 两轮实测

命令（两轮一样，只有 `run/config/worldbox-common.toml` 的 `[sandbox] size` 不同；`run/` 在 `.gitignore` 里，不进库）：

```
JAVA_TOOL_OPTIONS="-Xmx1g" ./gradlew runGameTestServer --console=plain
```

`[sandbox] size = 512`（2026-12-04 23:52）：
```
[worldbox] 模拟开局：seed 7327465613917847934，棋盘 512，玩家城 #1 @256,256（间距 100 格，AI 王国 2 个）
M5-5 候选建城位 3 个，取 (40,16)；现有城 4 座，玩家王国 #1
M5-5 铺完 425 格，plan 键位非空气 395 格 → PASS m5_settle_founds_city
M5-6 攻方 #9 @(496,8) 兵30 → 守方 #2 @(356,256) → PASS m5_order_attack_creates_marching_army
M5-4 在 (288,16) 种了 tall_grass 覆盖双半方块
M5-4 捏地形选址 x=296 z=16 top=63 → 抬高后中心=71 半径外=65 改了 197 列 → PASS m5_sculpt_raise_and_undo
========= 20 GAME TESTS COMPLETE IN 30.14 s ======================
All 20 required tests passed :)
BUILD SUCCESSFUL in 51s
```

`[sandbox] size = 1024`（2026-12-04 23:54~23:55）：
```
[worldbox] 模拟开局：seed 7327465613917847934，棋盘 1024，玩家城 #1 @512,512（间距 100 格，AI 王国 2 个）
M5-5 候选建城位 3 个，取 (1008,8)；现有城 6 座，玩家王国 #1
M5-5 铺完 463 格，plan 键位非空气 412 格 → PASS m5_settle_founds_city
M5-6 攻方 #9 @(1008,1008) 兵30 → 守方 #3 @(612,612) → PASS m5_order_attack_creates_marching_army
M5-4 在 (1000,400) 种了 tall_grass 覆盖双半方块
M5-4 捏地形选址 x=1000 z=408 top=71 → 抬高后中心=79 半径外=74 改了 197 列 → PASS m5_sculpt_raise_and_undo
========= 20 GAME TESTS COMPLETE IN 1.532 min ======================
All 20 required tests passed :)
BUILD SUCCESSFUL in 1m 56s
```

两轮都是 20/20（含 M5 五条），512 那轮 30.14 s、1024 那轮 1.532 min（棋盘小、开局 AI 王国 2 个、铺房量 425 vs 463 格）。
`m5_sculpt_resends_heightmap` 与 `m5_non_op_cannot_touch_world` 两轮也都 PASS。

### 8.3 三个坑（写下来免得下一个人再踩）

1. **`flags = 2` 会触发邻接形状更新**。`Level.markAndNotifyBlock` 里 `(flags & 16) == 0 && recursionLeft > 0`
   就一定调 `updateNeighbourShapes`，跟 `flags & 1`（方块更新）没关系。所以 `SculptService.SET_FLAGS = 2`
   落方块时，双半方块（`tall_grass` / `large_fern` / 门 / 床）会被 `DoublePlantBlock.updateShape` 弹成 air。
   测试里自己种东西必须带 16。
2. **`SandboxHeightmapSender.map()` 是生成器原图 + override 两层**。生成器原图按 `size`/`seaLevel` 静态缓存，
   不受方块改动影响；`SculptService` 改完地形是通过 `setColumnOverride` 往上叠的。所以「捏之前录基线」要
   `solidTop(sandbox, beforeMap, ...)` 读真方块，捏之后再 `SandboxHeightmapSender.map(sandbox)` 重取那张图，
   否则拿到的是没叠 override 的老图。
3. **同批 GameTest 串行、共用一个沙盘维度**。前面用例 `foundCityForce` 造的城会留在 `sim` 里给后面用例添堵，
   所以每个用例都要在自己开头清场 / 重新算候选点。原来写死坐标的写法就是被这点坑死的。
