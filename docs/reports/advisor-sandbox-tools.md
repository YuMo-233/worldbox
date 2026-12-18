# 沙盘里参谋工具不注册 / 没王国时上下文整段消失（Item 190）

> 工单 `specs/worldbox-advisor-sandbox-tools.md`。分支 `YuMo-233/advisor-sandbox-tools`，基线 `5c096c8`（origin/master）。
> 门禁 G445 ~ G452 全部本机（build / 单测 / 静态 diff），**不起 MC 客户端、不跑 GameTest、不上云**。
> 交付：分支 `YuMo-233/advisor-sandbox-tools`，PR [#69](https://github.com/YuMo-233/worldbox/pull/69)，
> 门禁条目已追加到 `GATES.md` 末尾。

> 下文的八个工具与门禁读数是本工单的交付记录。`AdvisorTools.all` 的工具清单还包括 `settle`，共九个；挂载仍只看有没有快照。`settle` 能否执行另由服务端校验：需要对局处于 RUNNING、玩家有自己的王国并具备神权限。

## 结论

两处产品缺陷都修好了，八条门禁全过：

| 缺陷 | 改法 | 判据 |
|---|---|---|
| 沙盘（`phase == IDLE`）里参谋八个工具一个都没注册 —— 模型看不见城、出不了计划卡，G444 的 A2 八轮全红就是这个 | 挂载判据从「对局正在跑」改成「手上有快照」，判据与注册循环抽成纯类 `AdvisorToolSync` | G447 / G450 |
| 没有自己的王国（沙盘旁观 / 还没落座）时 `AdvisorContext` 与 `worldOverview` 整段回「玩家不在对局中」—— 人明明在世界里，看得见几十座城 | `self == null` 不再回 `NOT_IN_GAME`，改出「世界：共 N 座城、M 人、K 个国」+「你还没有自己的王国」+ 各国行 + 事件行 | G448 / G449 |

`NOT_IN_GAME` 语义收窄成「连快照都没有（没进世界 / 掉线）」，常量保留未删。

## 三处改动

### 1. 有快照就挂工具（`AdvisorClient` + 新增 `AdvisorToolSync`）

`AdvisorClient.onClientTick` 原来按阶段判：

```java
boolean inGame = snapshot != null && snapshot.phase() == SimSnapshot.PHASE_RUNNING;
```

`/worldbox setup three` 起的是沙盘，不碰 `GameService`，`phase` 恒 `IDLE` ⇒ 八个工具压根没注册给模型。
现在改走 `AdvisorToolSync.shouldMount(snapshot)` = `snapshot != null`，注册 / 注销循环也搬进这个纯类：

```java
switch (TOOLS.sync(AdvisorToolSync.shouldMount(snapshot),
        () -> AdvisorTools.all(new SnapshotBackend()), AdvisorToolSync.yumoAiSink())) {
    case MOUNTED -> LOGGER.info("[worldbox] 参谋工具已注册（8 个）");
    case UNMOUNTED -> { PENDING_PLAN.set(null); PlanConfirm.clearCredit(); MAIL_WATCH.reset(); … }
    case NONE -> { }
}
```

**为什么抽类**：`AdvisorClient` 依赖 Minecraft 客户端类，单测源集里加载不了（`compileTestJava` 连
`net.minecraft.server.MinecraftServer` 都找不到）。判据留在客户端里就只能测常量，测不到「真注册」。
抽出来以后单测驱动的是生产代码本身，落点就是真的 `YumoAi.registerTool` → `YumoAiTools`。

**写操作仍然挡住**：沙盘里 `set_city_policy` / `order_army` / `send_mail` 照样挂上，真走到服务端会被
`AiActionService` 的 phase 校验拒（「对局不在进行中（现在是 IDLE），参谋不能动手」）。这是本次的预期行为
（沙盘不是对局，参谋只能查询与出计划卡），`AiActionService.java` 一行没动。类注释与单测两处都写明了「不要再放开」。

### 2. 没有王国时照实描述世界（`AdvisorContext`）

- `build(...)`：`snapshot == null → NOT_IN_GAME`；`self == null → renderNoPolity(snapshot, resolver)`（原来回 `NOT_IN_GAME`）。
- 新增 `renderNoPolity`：①「世界：共 N 座城、M 人、K 个国」（沿用原世界行的口径，去掉「我占」段，因为还没有「我」）
  ②`NO_POLITY`（「你还没有自己的王国」）③各国行 `各国：#id 名，城 N，人 P，兵 K`（不带态度——算关系要先有自己）
  ④最近事件（仍只留最后 `MAX_EVENT_LINES` 条）→ `clamp` 到 `MAX_CHARS`。
- `worldOverview(snapshot, selfPolityId)`：`self == null` 时同样 `return renderNoPolity(snapshot, RAW)`。
- 新增 `noPolitySummary(snapshot)`：给 `query_world(scope=self)` 用的一句人话，见改动 3。

不写「我的城 / 在外军队 / 各国态度」三块：这些都要先有自己才能算，编不出来也不编。

### 3. `SnapshotBackend` 守卫收窄（`AdvisorClient`）

```java
public String worldSummary() {
    SimSnapshot snapshot = SimClientState.snapshot();
    if (snapshot == null) return AdvisorContext.NOT_IN_GAME;
    if (selfPolityId <= 0) return AdvisorContext.noPolitySummary(snapshot);   // ← 原来回 NOT_IN_GAME
    return AdvisorToolArgs.shorten(detailText(snapshot, selfPolityId), MAX_DETAIL_CHARS);
}

public String worldOverview() {
    SimSnapshot snapshot = SimClientState.snapshot();
    if (snapshot == null) return AdvisorContext.NOT_IN_GAME;                   // ← 去掉 selfPolityId <= 0
    return AdvisorContext.worldOverview(snapshot, selfPolityId);
}
```

`noPolitySummary` 输出：`你还没有自己的王国，目前世界有 N 座城、M 人 —— 看全局用 scope=world`。

## 门禁实测

全部在 `C:/Users/Administrator/orca/workspaces/小游戏mod/soldierfish` 下跑，逐条命令原文与读数：

### G445 `./gradlew build`

```
$ ./gradlew build
BUILD SUCCESSFUL in 18s
8 actionable tasks: 2 executed, 6 up-to-date
EXIT=0
```

### G446 `./gradlew test --rerun-tasks`

```
$ ./gradlew test --rerun-tasks
BUILD SUCCESSFUL in 24s
7 actionable tasks: 7 executed
EXIT=0

$ python -c "汇总 build/test-results/test/*.xml"
files 98 tests 668 failures 0 errors 0 skipped 0
```

基线对照（另开 detached worktree 到 `origin/master` = `5c096c8` 跑同一命令）：
`files 96 tests 656 failures 0 errors 0 skipped 0`。
本分支 **+2 文件 / +12 条**（`AdvisorToolSyncTest` 7 条、`AdvisorContextGoldenTest` 1 条、
`AdvisorContextTest` 由 11 → 15 条），失败与跳过都是 0。

### G447 沙盘 `phase=IDLE` + 有快照 ⇒ 8 工具全注册

`AdvisorToolSyncTest.sandboxSnapshotMountsAllEightTools`：

```java
SimSnapshot sandbox = snapshot(SimSnapshot.PHASE_IDLE);
assertEquals(SimSnapshot.PHASE_IDLE, sandbox.phase(), "前提：这是沙盘快照");
assertTrue(AdvisorToolSync.shouldMount(sandbox));
sync.sync(AdvisorToolSync.shouldMount(sandbox),
        () -> AdvisorTools.all(new QuietBackend()), AdvisorToolSync.yumoAiSink());
assertEquals(8, YumoAiTools.snapshot().size(), "沙盘里该挂 8 个工具");
for (String name : TOOL_NAMES) assertNotNull(YumoAiTools.find(name), "沙盘里缺工具：" + name);
```

不是断言常量：`yumoAiSink()` 就是生产落点（`YumoAi.registerTool`），断言读的是 `YumoAiTools.snapshot()` 全局表。
同一文件另有：`everyPhaseWithSnapshotMounts`（IDLE / PLACING / RUNNING / ENDED 四种阶段都挂）、
`losingTheSnapshotUnmountsEverything`（快照没了摘干净、`find` 为 null）、`steadyStateDoesNothing`（稳态不重复注册）、
`sinkSeesExactlyOneRegisterAndOneUnregisterPerTool`（8 挂 + 8 摘，中间那次不动）、
`clientTickCallsTheSyncSeam`（`AdvisorClient` 源码里出现 `shouldMount(snapshot)` 与 `TOOLS.sync(`，
且**不再出现** `SimSnapshot.PHASE_RUNNING` —— 退回去沙盘会重新变瞎）。

全部 PASSED。

### G448 沙盘 + 无王国 ⇒ 首行含「世界：共」与「N 座城」，不再等于 `NOT_IN_GAME`

- `AdvisorContextTest.noPolityStillDescribesTheWorld`：`build(快照有 1 个国 0 座城, SELF=1)` →
  `assertNotEquals(NOT_IN_GAME, text)`，逐行断言 `lines[0] == "世界：共 0 座城、0 人、1 个国"`、
  `lines[1] == "你还没有自己的王国"`、`lines[2] == "各国：#9 别人，城 1，人 0，兵 10"`。
- `AdvisorContextTest.noPolityKeepsRecentEventsButDropsMyCityLines`：16 条事件 → 含 `最近事件：[第45天] …`、
  不含 `[第35天]`、不含 `我的城：`，总长 ≤ `MAX_CHARS`。
- `AdvisorContextTest.worldOverviewWithoutPolityStillListsEveryCountry`：
  `worldOverview(快照无自己, SELF)` → `assertNotEquals(NOT_IN_GAME, text)` 且含
  `世界：共 1 座城、100 人、1 个国`、`你还没有自己的王国`、`各国：#9 别人，城 1，人 100，兵 10`。

全部 PASSED。

### G449 `worldSummary()` 无王国时人话；`snapshot == null` 才回 `NOT_IN_GAME`

`worldSummary()` 依赖 `SimClientState` + `detailText`（Minecraft 语言文件），单测加载不了，
所以钉两半：渲染文本在纯类里测，守卫分支在源码契约里测。

- `AdvisorContextTest.noPolitySummaryNamesWorldSizeAndPointsAtScopeWorld`：
  `AdvisorContext.noPolitySummary(2 城 120+80 人)` 逐字节等于
  `你还没有自己的王国，目前世界有 2 座城、200 人 —— 看全局用 scope=world`。
- `AdvisorToolSyncTest.clientTickCallsTheSyncSeam` 之外，`SnapshotBackend.worldSummary()` 的新守卫由
  `git diff` 直接可见（见下方 G452 段的 hunk 列表，两个方法各改一处）。
- `AdvisorContextTest.emptySnapshotSaysNotInGame` 与 `worldOverviewNeedsAGame` 仍断言
  `snapshot == null` → `NOT_IN_GAME`（`build(null, SELF)` / `worldOverview(null, SELF)`）。

全部 PASSED。

### G450 沙盘 IDLE 下三个写类工具被 `AiActionService` 拒

`AdvisorToolSyncTest.sandboxWriteToolsAreRejectedByPhaseCheck`：

```java
assertEquals(AiActionService.KIND_SET_CITY_POLICY, AdvisorTools.SET_CITY_POLICY);
assertEquals(AiActionService.KIND_ORDER_ARMY, AdvisorTools.ORDER_ARMY);
assertEquals(AiActionService.KIND_SEND_MAIL, AdvisorTools.SEND_MAIL);

String source = Files.readString(Path.of("src/main/java/com/yumo233/worldbox/advisor/AiActionService.java"), UTF_8);
int phaseCheck = source.indexOf("GameService.state(server).phase() != GamePhase.RUNNING");
int polityLookup = source.indexOf("sim.playerPolityId(player.getUUID().toString())");
assertTrue(phaseCheck > 0);
assertTrue(polityLookup > phaseCheck);      // phase 校验必须排在取王国之前
assertTrue(source.contains("对局不在进行中"));
```

**为什么是源码契约而不是运行期断言**：校验要真 `MinecraftServer`（`GameService.state(server)`），
单测源集里没有 Minecraft，`AiActionService` / `GameService` 都加载不了。运行期行为已有既有的
`AdvisorActionGameTest.rejected_when_game_not_running`（G253 之二）覆盖：`resetForTesting` 后断言 IDLE、
调 `AiActionService.handle(...)`、断言 `result.message().contains("对局不在进行中")` 且世界未被改。
本工单禁跑 GameTest，故本次只跑静态契约。源码读文件的写法仓内已有先例
（`DiplomacyKeyTest` / `OverlayBudgetMappingTest` / `LangKeysTest`）。

PASSED。

### G451 有王国且 `RUNNING` 时 `query_world(scope=self)` 输出逐字节不变

两步：

1. **改之前**先用临时探针（`GoldenProbeTest`，跑完已删）把 `AdvisorContext.build` 与
   `AdvisorContext.worldOverview` 的全文落到 `src/test/resources/advisor-context-golden.txt`（2171 字节，UTF-8）。
   基准世界：3 国（#1 我方 14 城 ally #3、#2 黄沙联盟 WAR、#3 北国 ALLIANCE）、22 城 3005 人、2 支在外军队、
   16 条事件、`PHASE_RUNNING`。
2. 改完后 `AdvisorContextGoldenTest.normalGameTextIsByteForByteUnchanged` 逐字节 `assertEquals`：
   `assertEquals(context, AdvisorContext.build(snap, 1))` 与
   `assertEquals(overview, AdvisorContext.worldOverview(snap, 1))`，两段都过。

**偏离说明**：工单写的是「`query_world(scope=self)` 输出逐字节一致」。`scope=self` 的路径是
`AdvisorTools` 的 `query_world` → `SnapshotBackend.worldSummary()` → `AdvisorClient.detailText(...)` →
`AdvisorToolArgs.shorten(..., MAX_DETAIL_CHARS=600)`。这段依赖 Minecraft 语言文件（`Component.translatable`），
单测源集加载不了，所以 golden 钉的是同一条链路上游的 `AdvisorContext` 两条渲染路径。
`detailText` 本身与 `AdvisorTools` 的 `query_world` 执行体**本次一行未改** —— 证据是
`git diff -U0 origin/master...HEAD -- src/main/java/com/yumo233/worldbox/advisor/AdvisorClient.java` 的 hunk 头只有
`@@ -35 / -51 / -95 / -126 / -132 / -152 / -302 / -304 / -311 / -314 @@` 十处，
`detailText`（现 `AdvisorClient.java:452`）不在任何 hunk 里；`AdvisorTools.java` 完全没进 diff。
新守卫下 `selfPolityId > 0` 时仍走原来的 `detailText`，`snapshot == null` 时仍回原 `NOT_IN_GAME`，
只有 `selfPolityId <= 0`（改之前也拿不到家底）这一条新分支换了文案。

### G452 `git diff --name-only origin/master...HEAD` 无禁区文件

```
$ git diff --name-only origin/master...HEAD
.gitattributes
docs/reports/advisor-sandbox-tools.md
src/main/java/com/yumo233/worldbox/advisor/AdvisorClient.java
src/main/java/com/yumo233/worldbox/advisor/AdvisorContext.java
src/main/java/com/yumo233/worldbox/advisor/AdvisorToolSync.java
src/test/java/com/yumo233/worldbox/advisor/AdvisorContextGoldenTest.java
src/test/java/com/yumo233/worldbox/advisor/AdvisorContextTest.java
src/test/java/com/yumo233/worldbox/advisor/AdvisorToolSyncTest.java
src/test/resources/advisor-context-golden.txt

$ git diff --name-only origin/master...HEAD | grep -E "AiActionService\.java|net/SimSnapshot\.java|ci/visual/"
NONE (good)
```

无 `AiActionService.java`、无 `net/SimSnapshot.java`、无 `ci/visual/` 下任何文件。

## 不做的事（工单红线，逐条确认）

- `advisor/AiActionService.java` 未改（不在 diff 里），phase 校验原样保留。
- `net/SimSnapshot.java` 未改。
- `query_world` 的 `scope` 语义未动：`self` 仍是默认、`world` 仍走 `MAX_BULK_REPLY_CHARS = 900`；
  `AdvisorTools.java` 不在 diff 里。
- `AdvisorContext.NOT_IN_GAME` 常量保留，只把注释收窄成「连快照都没有」。
- `ci/visual/**` 未改；未起客户端、未跑 GameTest、未上云。

## 后续（不在本工单范围）

G444（A2 世界数字）仍未勾：本分支只解决「工具没注册」这半个根因，需要合入 master 后用同一云端场景重跑一轮 4B，
模型真答出「18 座 / 1027 人」才能勾。无王国时的世界总览文案要多看几轮真机，确认模型不会把
「你还没有自己的王国」误读成「玩家不在世界里」。
