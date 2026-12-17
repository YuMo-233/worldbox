# Item 373 Phase 1 · 活 B：定位三路第一版 + whoAt 补全 + 回报句

一句话：给 `OrderInterpreter` 备好「它指的是谁」的三条独立证据——拍照取点 / 当前选中或光标（`ScreenProjector.pick`）/ 文字方位（以玩家都城为原点八向筛最近非友城），纯函数不碰 Minecraft 与 yumoai；拍照轮 `WorldInfo` 补一句取景处的 `whoAt(snapshot, x, z)`，并给出「一句人话 + 已做的动作」的回报句文本。

## 一、交付的纯函数

### 1. `advisor/WhoAt.java`

- `WhoAt.whoAt(SimSnapshot snapshot, int x, int z)`：只在城的 `territoryRadius` 内找归属——筛 `d² ≤ territoryRadius²` 的城，取最近（平手 id 小者），报 `Kind.CITY` + `cityId` / `cityName` / `polityId` / `polityName`；否则 `UNCLAIMED`。重叠疆域取最近者，不会因为最近城半径小就掉到更远城的圈里。
- `WhoAt.whoAt(snapshot, x, z, Terrain terrain, int seaLevel)`：不在任何城疆域内时用 `Terrain.surfaceY(x, z)`（函数式接口 `int surfaceY(int x, int z)`）：
  - `surfaceY < 0`（未知）→ `UNCLAIMED`；
  - `surfaceY ≤ seaLevel` → `Kind.WATER`（水面）；
  - `surfaceY - seaLevel > WhoAt.MOUNTAIN_ABOVE_SEA`（40，对齐 `SimRules.terrainFoodYield` 的山地档）→ `Kind.MOUNTAIN`（山）；
  - 其余 → `UNCLAIMED`（无主格）。
- `Result.text()`：城 `城「赤岸城」（北国，#10）`（城名 + 归属国 + cityId，模型可把「打它」落到具体城），非城 `水面` / `山` / `无主格`。
- 客户端接线：`WorldInfoSource` 用 `FarTerrainClient::surfaceYAt` 与 `FarTerrainClient.seaLevel()`，**在主线程 capture/aimForPhoto 时预计算成字符串**，请求线程只读字符串，不在后台线程碰客户端地形。

### 2. 文字方位（`advisor/Direction.java` + `advisor/TargetLocator.java`）

- `Direction.Dir` 八向：东 / 东南 / 南 / 西南 / 西 / 西北 / 北 / 东北。`Direction.parse(text)` 先匹配两字再单字，无方位词返回 `null`；`Direction.of(dx, dz)` 以 +x 东、+z 南，`atan2(dz, dx)` 分 45° 扇区，原点返回 `null`。
- `TargetLocator.locateByDirection(snapshot, selfPolityId, dir)` / `locateByText(snapshot, selfPolityId, text)`：
  - 原点 = `selfPolity.capitalCityId` 指向的都城（缺都城/无政体返回空候选）；
  - 候选 = 非本国、非 `allyPolityIds` 盟友的城，且相对都城的 `Direction.of(c - capital) == dir`；
  - 按距离升序（平手 id 小者）；最近两城距离比 `≤ TargetLocator.AMBIGUITY_RATIO`（1.15）判 `ambiguous`：`target()` 返回空、候选留前两名给上层反问「你说的是哪个城」。
- `TargetLocator.locate(snapshot, selfPolityId, photoAim, selection, text)`：三路合流，优先级 **拍照取点 → 当前选中/光标 → 文字方位**；返回 `Resolution(source, target, ambiguous, options)`，`source` 为 `PHOTO_AIM / SELECTION / DIRECTION / NONE`。不明确时 `target` 为空、`options` 供提问，**不猜**。

### 3. 当前选中 / 光标补齐

- `TargetLocator.fromSelection(snapshot, kind, id)`：支持 `SELECT_CITY` / `SELECT_ARMY`，城给 label `城「甲城」（北国）`，军给 `军队#id`；不存在的 id 返回 `Target.none()`。
- `TargetLocator.fromCursor(snapshot, ScreenProjector.Candidate)`：把 `ScreenProjector.pick` 命中的 `Candidate(kind, id)` 转成同一个 `Target`。
- `TargetLocator.current(snapshot, selectedKind, selectedId, cursor)`：选中有效用选中，否则退光标命中；`current(snapshot, selectedKind, selectedId, cursorKind, cursorId)` 的纯数据重载不依赖 `ScreenProjector.Candidate`，可直接单测。
- `TargetLocator.fromPoint(snapshot, x, z, terrain, seaLevel)`：把取景/光标世界点转 `Target`——落在城里给 `KIND_CITY` + 城坐标，否则给 `KIND_CELL` + 原坐标与 whoAt 文案（水面/山/无主格也保留坐标）。
- `WorldInfoSource.currentTarget(Minecraft)`：主线程现成接线，`SimClientState` 选中 + `cursorCandidate`（`ScreenProjector.pick`）→ `TargetLocator.current(...)`。

### 4. 拍照轮 `WorldInfo` 补句

- `WorldInfo` 加两个字段 `aimWho`（当前取景坐标的 whoAt 文案）与 `lastAimWho`（最近一次拍照对准的 whoAt 文案），保留旧 12 参构造（补空串）以兼容已有调用与单测。
- 拍照轮：`- 取景：...` 之后加 `- 取景处：<whoAt 文案>`（如 `- 取景处：城「赤岸城」（北国，#10）`）；`迷路/无点` 等无坐标时不加。
- 普通轮拍完照后：`- 最近一次拍照对准：...` 之后加 `- 最近一次拍照对准处：<whoAt 文案>`，让下一句话「打它」能落到那一瞬对准的城/格。
- `WorldInfoSource.whoAtText(snapshot, aim)` 主线程生成文案；`hasPoint()` 判定复用现有 `PhotoAim` 语义。

### 5. 回报句（`advisor/OrderReport.java`）

- `OrderReport(headline, actions)`，`DoneAction(tool, summary)`；工厂 `done / pending / failed(headline, actions)` 与 `action(tool, summary)`。
- `text()` = 一句人话 + 换行 + `已做的动作：工具A：结果；工具B：结果`（无动作时 `已做的动作：无`）。**纯文本，不产出按钮/选项列表**，供复盘。

## 二、与活 A `OrderInterpreter` 的接口对齐

远程仓库没有找到活 A 的现成分支（`git branch -r` 查过 order / whoat / phase1 / 373 均无），因此按设计文档 B.7 的 `LlmPort` / `OrderInterpreter` 形状写清我这边**直接可用的签名**与**需要活 A 提供的入口**，落码时不需再改我这边的类：

活 B 已提供、`OrderInterpreter` 可直接调用：

```java
WhoAt.Result WhoAt.whoAt(SimSnapshot snapshot, int x, int z);
WhoAt.Result WhoAt.whoAt(SimSnapshot snapshot, int x, int z, WhoAt.Terrain terrain, int seaLevel);

Direction.Dir Direction.parse(String text);
Direction.Dir Direction.of(int dx, int dz);

TargetLocator.Target TargetLocator.fromPoint(SimSnapshot snapshot, int x, int z,
                                             WhoAt.Terrain terrain, int seaLevel);
TargetLocator.Target TargetLocator.fromSelection(SimSnapshot snapshot, int kind, int id);
TargetLocator.Target TargetLocator.fromCursor(SimSnapshot snapshot, ScreenProjector.Candidate c);
TargetLocator.Target TargetLocator.current(SimSnapshot snapshot, int selectedKind, int selectedId,
                                           ScreenProjector.Candidate cursor);
TargetLocator.Directional TargetLocator.locateByDirection(SimSnapshot snapshot, int selfPolityId, Direction.Dir dir);
TargetLocator.Directional TargetLocator.locateByText(SimSnapshot snapshot, int selfPolityId, String text);
TargetLocator.Resolution TargetLocator.locate(SimSnapshot snapshot, int selfPolityId,
                                              TargetLocator.Target photoAim,
                                              TargetLocator.Target selection, String text);

OrderReport.OrderReport.done(String headline, List<OrderReport.DoneAction> actions);
OrderReport.OrderReport.pending(String headline, List<OrderReport.DoneAction> actions);
OrderReport.OrderReport.failed(String headline, List<OrderReport.DoneAction> actions);
OrderReport.DoneAction OrderReport.action(String tool, String summary);
String OrderReport.text();
```

我需要的 `OrderInterpreter` 签名（名字可调，输入输出形状对齐即可）：

```java
public final class OrderInterpreter {
    // 文本 → Intent（含 targetText / 原话）；不得 import sim/god 之外的 yumoai 具体实现，模型经 LlmPort
    public Interpretation interpret(String text, OrderContext ctx);
}

public record OrderContext(SimSnapshot snapshot,
                           int selfPolityId,
                           PhotoAim photoAim,                  // 可 null；拍照轮/最近一次拍照
                           TargetLocator.Target selection,     // TargetLocator.current(...) 的结果，可 none()
                           WhoAt.Terrain terrain, int seaLevel) {}

public record Interpretation(ParsedOrder order, OrderReport report) {}
// 关键：Locate 一路我这边只消费 ctx 里的 snapshot / selfPolityId / photoAim / selection / 原话 text；
// 调 TargetLocator.locate(...) 得到 Resolution，ambiguity 为真时把 options 交给提问句，不直接执行。
// 执行层每做一步顺手记 OrderReport.action(toolName, 人类能懂的结果)，收尾用 OrderReport.done/pending/failed(...).text() 发回报句。
```

其中 `photoAim` 目标用 `TargetLocator.fromPoint(snapshot, aim.x(), aim.z(), terrain, seaLevel)` 生成；`selection` 用 `WorldInfoSource.currentTarget(minecraft)`（主线程）或已经拿到的 `SimClientState` 选中 + `ScreenProjector.pick` 转出。原话文本直接传给 `locate(..., text)`。

## 三、红线自查

- `sim` / `god` 零改动，未新增任何 `import com.yumo233.yumoai.*`（新纯函数只依赖 `net.SimSnapshot`、`client.ui.ScreenProjector` 与 JDK）；模型仍走 `LlmPort`。
- 未改 `sim` 数值 / 平衡；`MOUNTAIN_ABOVE_SEA=40` 只引用 `SimRules.terrainFoodYield` 既有山地档口径，未动 `SimRules`。
- 未碰 `sandbox` 包（360 门面迁移）与终局弹窗相关文件（369）；新文件全在 `advisor`、`client.chat` 与对应测试。
- 只开 PR，未合并：https://github.com/YuMo-233/worldbox/pull/196

## 四、验证

本机按规矩不跑 gradle（无本地 JVM 构建），全部验证走云端 `Build & GameTest`：run https://github.com/YuMo-233/worldbox/actions/runs/49975683501 （PR #196）。

### 1. 纯函数单测（`./gradlew build` 内的 test 任务）

新增 `WhoAtTest`（城内报城名+归属国+id、边界恰好半径、重叠取最近、水面/山/普通陆地/未知高度/空 snapshot、文案含无主格）、`DirectionTest`（单双字解析、八向扇区边界、原点 null）、`TargetLocatorTest`（选中/光标/点定位、首都方位筛非友城、歧义 1.15、三路优先级、`Resolution` 选项）、`OrderReportTest`（一句人话 + 已做的动作一行、无动作写「无」、无按钮列表），并在 `WorldInfoTest` 补拍照轮与普通轮两例 whoAt 文案。

CI build job 结果：`completed / success`（job: https://github.com/YuMo-233/worldbox/actions/runs/49975683501/job/154044412044 ），`./gradlew build` 编译与 test 全过，日志原文：

```
WhoAtTest > insideTerritoryReportsCityAndPolity() PASSED
WhoAtTest > terrainClassifiesWaterMountainAndOpenLand() PASSED
WhoAtTest > nearestContainingCityWins() PASSED
WhoAtTest > edgeOfTerritoryCountsInside() PASSED
WhoAtTest > ignoresNearerCityWhoseRadiusDoesNotReachThePoint() PASSED
WhoAtTest > cityCheckBeatsTerrain() PASSED
WhoAtTest > unknownHeightIsNotGuessedAsWaterOrMountain() PASSED
WhoAtTest > nullSnapshotIsUnclaimedNotCrash() PASSED
WhoAtTest > outsideAllTerritoriesIsUnclaimed() PASSED
DirectionTest > parsesEightChineseDirectionsLongestFirst() PASSED
DirectionTest > mapsOffsetToEightSectorsWithEastPlusXAndSouthPlusZ() PASSED
DirectionTest > locatesByText() PASSED
DirectionTest > picksNearestForeignCityInQuadrantExcludingAlliesAndSelf() PASSED
DirectionTest > closeCandidatesInSameQuadrantAreAmbiguous() PASSED
TargetLocatorTest > selectionResolvesCityAndArmyAndSkipsMissingIds() PASSED
TargetLocatorTest > currentPrefersSelectionThenFallsBackToCursor() PASSED
TargetLocatorTest > cursorPickFromScreenProjectorResolvesToTarget() PASSED
TargetLocatorTest > pointOnCityBecomesCityTargetOtherwiseCellTarget() PASSED
TargetLocatorTest > priorityIsPhotoAimThenSelectionThenTextDirection() PASSED
TargetLocatorTest > ambiguousDirectionAsksInsteadOfGuessing() PASSED
OrderReportTest > doneReportHasHeadlineAndActionLine() PASSED
OrderReportTest > pendingReportKeepsWhatAlreadyHappened() PASSED
OrderReportTest > emptyActionsStillSaysNoneInsteadOfBlank() PASSED
OrderReportTest > actionWithoutToolOrSummaryStillReadable() PASSED
WorldInfoTest > photoTurnSaysWhoOwnsTheAimPoint() PASSED
WorldInfoTest > chatTurnAfterAPhotoAlsoRemembersWhoWasThere() PASSED
BUILD SUCCESSFUL in 36s
```

### 2. game-test 两档（sandbox 512 / 1024）

- sandbox=512（https://github.com/YuMo-233/worldbox/actions/runs/49975683501/job/154044985735 ）：`completed / success`，日志原文 `[Server thread/INFO] [minecraft/GameTestServer]: All 155 required tests passed :)`（`BUILD SUCCESSFUL in 6m 17s`）。
- sandbox=1024（https://github.com/YuMo-233/worldbox/actions/runs/49975683501/job/154044985500 ）：`completed / success`，日志原文 `[Server thread/INFO] [minecraft/GameTestServer]: All 155 required tests passed :)`（`BUILD SUCCESSFUL in 25m 2s`）。
- 整轮 run：`completed / success`（https://github.com/YuMo-233/worldbox/actions/runs/49975683501 ），job 耗时 build 1m14s / 512 7m3s / 1024 25m29s。
- PR：https://github.com/YuMo-233/worldbox/pull/196 （OPEN，未合并，代码提交 `9c8e5093`）。

## 五、未做 / 已知边界

- `WhoAt` 的「水面/山」只按高度阈值判，不含 `TerritoryClaim` 的噪声/陡坡边界细节；城归属只按 `territoryRadius` 圆形，未复刻 `TerritoryClaim` 噪声。第一版，够模型听懂「那是水面/山/谁的城」。
- 方位只用玩家本国都城作原点；没有「按光标相对方位」或「地图上最近」以外的语义（按设计 B.4 第一版只做文字方位）。
- 歧义阈值 1.15 是启发式；实际模型提问/命中率仍需接上活 A 与真模型后实测（Phase 1 后续）。
- `WorldInfoSource.currentTarget(Minecraft)` 需要在主线程调用；尚未有 OrderInterpreter 调用方（等活 A 分支接）。
