# Item 495 交付报告：参谋上下文补军情 + 调兵/改城策确认闸门

> 分支 `item495-advisor-context-preview`，PR #294（base=master）。构建与测试全部走云端 GitHub Actions（build.yml：build + game-test 512/1024 两档），本机不起 JVM。
> `GATES.md` 已被移出 git（`.gitignore` 第 73 行）且本机/仓库都没有该文件，门禁条目按 item291 / item303 的先例记在这份报告里，编号顺延 **G179**（CLAUDE.md 记的当前最大号是 G178）。

## 一、大白话结论

参谋现在能看见军情了：哪支军队在外头、坐标和目的地、离目标多远、还要走几天、敌人正扑咱哪座城、最近打了几仗各损多少兵 —— 这些全部从快照直出，不编数据。

调兵和改城策变成了「先斩后奏要经你点头」：模型调 order_army / set_city_policy 时只照实记下参数、给出人话预览，一个字节都不改；沙盘命令（打/驻守/改城策）从 DONE 改成 NEED_CONFIRM，交一张计划卡；玩家在计划卡上点「就这么干」后，系统才带着 confirmed 按记下的参数原样重放。没点头之前，任何回报都不会说「已经出兵/已经改了」。

## 二、改动清单

### 1. AdvisorContext：军队军情一节（只吃快照数据）

- `armyLine`：在外军队逐条列出 id、兵力、坐标、目的地城（含名字与坐标）、直线距离与预计天数（chebyshev / 行军速度，向上取整）；停着的写「驻守」，目标城在快照里找不到就只写 `前往 #id`，绝不编坐标距离。
- `enemyIntentLines`：他国军队正扑我方城市的动向，最多 4 条（`MAX_ENEMY_INTENT_LINES`），带敌方兵力、扑向的城、距离与预计天数。
- `battleLossLine`：扫最近 `MAX_BATTLE_EVENTS=10` 条 `BATTLE` 事件，params[0]=攻方损、params[1]=守方损，按 polityId 是不是自己记两边账；没有战斗就不出这行。

### 2. 确认闸门：order_army / set_city_policy / 沙盘命令

- `PlanConfirm`：sealed Stashed（SendMail / ReplyMail / SetCityPolicy / OrderArmy / Orders），纯 Java 暂存（`stash`/`takeStash`），OrderInterpreter 也能用而不必依赖 MC 侧的 AdvisorClient；每类都有人话标签（如「把城 #2、#7 的城策改成征兵（第 10 天以后）」「派军队 #8 攻打城 #22（第 5 天以后、兵至少 200）」）。
- `AiActionService`：缺 `confirmed` 的 set_city_policy / order_army 调用直接拒绝，不碰任何状态，消息里要求玩家先确认；执行与重放路径自动补 confirmed；`when:` 条件尾巴原样保留。
- `AdvisorClient`：9 处确认点全部改走 PlanConfirm.stash/takeStash；玩家在计划卡上点头后按暂存参数原样执行。
- `OrderInterpreter`：attack / hold / cityPolicy 改 `confirmGated` —— 整批命令暂存 + 交计划卡，返回 NEED_CONFIRM；未确认时如实说「还没真的动兵/改」；`declareWar/betray` 走计划卡不变。
- `EmperorCommand`：新增 `confirmed()` 工厂与 `plainArgs()`/`withoutConfirmed()`；后端 `setCityPolicy`/`orderArmy` 签名加 `boolean confirmed`。
- `AdvisorTools`：两个工具描述接上 `CONFIRM_DESC`（调用后只记预览、等玩家确认）；`AdvisorToolArgs.confirmed` 通用解析。

### 3. 测试（语义从严）

- `AdvisorContextTest`：armyLine 精确文本（坐标、距离 76 格、19 天）、敌方动向行、目标城缺失不编距离、战况损兵分账。
- `PlanConfirmTest`：SetCityPolicy / OrderArmy / Orders 暂存标签与 takeStash 语义。
- `OrderInterpreterTest`：FakeBackend 记录 confirmed 旗标；attack / hold / cityPolicy / 兵不够分支全部断言 NEED_CONFIRM + `confirmed=false` 的命令记录 + 「还没真的动兵」话术；和平信 / 侦察 / 总览不受闸门影响仍 DONE。
- `AdvisorActionGameTest`：G254 重写 —— 未确认调用 `!ok` + 消息含「确认」+ 世界零变化；带 confirmed 才真执行；G253 归属检查用例补 confirmed 旗标。
- `OrderFlowGameTest`：新增 `city_policy_waits_for_the_player` —— MUSTER 意图 → NEED_CONFIRM，后端收到不带 confirmed 的调用，城策仍是原值；`cmd.confirmed().run(backend)` 重放后才变 MUSTER。
- `AdvisorMailGameTest`、`AdvisorToolsTest`、`ToolRegistryTest`、`AdvisorToolSyncTest`、`PlanFlowGameTest`：签名与话术同步。
- `advisor-context-golden.txt`：基准文本同步新军情行。

## 三、门禁 G179（云端实跑，本地禁 JVM）

- **命令**：推分支 `item495-advisor-context-preview`（head `d074c2e6`），由 PR #294 的 `pull_request` 事件触发；本地不起 JVM / 不跑 gradle。
- **运行**：https://github.com/YuMo-233/worldbox/actions/runs/50575691029 （run 1745），结论 **success**。
- **build**（含全部单测）：`BUILD SUCCESSFUL in 1m 4s`，`:test` 无失败。
- **game-test sandbox=512**：`214 GAME TESTS COMPLETE IN 12.53 min`、`All 214 required tests passed :)`、`BUILD SUCCESSFUL in 13m 28s`，真实 FAIL 为 0。
- **game-test sandbox=1024**：`214 GAME TESTS COMPLETE IN 35.81 min`、`All 214 required tests passed :)`。
- 本分支上此前两轮红（run 1734 未闭合字符串、run 1735 重复声明 `confirmed`）与一轮单测红（4 处断言、run 1737 宣战确认被闸门误拦）均已修复，最终全绿。
- **全绿实跑（run 1755，head `0fb7c97c`，https://github.com/YuMo-233/worldbox/actions/runs/50586435894）**：build ✓、game-test 512 ✓ `217 GAME TESTS COMPLETE IN 12.83 min` `All 217 required tests passed :)`、game-test 1024 ✓，四项检查全 SUCCESS，`mergeable=MERGEABLE / mergeStateStatus=CLEAN`。本报告其后仅做 docs-only 措辞微调，不改任何代码。
- **说明（仓库级环境抖动，非本 PR 引入）**：该头前的 512/1024 多次被**与本改动无关的既有 flake** 打断——`Item432ReconnectGameTest` 崩 `worldbox:sandbox_heightmap may not be sent to the client`，以及 `cityplateresendisthrottledtofiveseconds` 时序竞态（“4 秒就发了广播，应隔 ≥5 秒”）。同一 `sandbox_heightmap` 签名在 **master 自己的 run 1749（item494，完全不含本改动）也红**，可确证是仓库级环境抖动。重跑后本 PR 全部转绿；本改动自身逻辑在 run 1745（head `d074c2e6`）已全绿（214 用例）。

## 四、不变量自查

- `SimSnapshot` 线格式未动（不重排、不升 VERSION）；`SimEventKind` 只增不改序号。
- 确认前任何路径零副作用：AiActionService 闸门在所有权检查之前就拦，命令只暂存不执行。
- 回报话术不谎报：未点头的调用一律「还没真的动兵/还没真的改」，点头后由重放路径带 confirmed 执行。
- 只动 item-495 相关文件；配置文件未触碰。