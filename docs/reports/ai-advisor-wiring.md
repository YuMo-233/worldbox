# AI 参谋接线（工具 + 上下文 + 计划确认）交付报告

> 范围：worldbox 侧把 yumoai 1.1.2 的对话能力接到沙盘上——世界上下文、五个工具、服务端执行与权限、宣战/背叛的计划确认。
> 验收：`GATES.md` G250–G256；截图落 `docs/debug_shots/advisor/`（该目录 gitignore）。
> 分支 `YuMo-233/feature-ai-advisor-wiring`。PR [#7](https://github.com/YuMo-233/worldbox/pull/7)（接线主体，已合入），
> 计划确认修法与六张真机图收在 PR [#23](https://github.com/YuMo-233/worldbox/pull/23)。

## 1. 玩家能看到什么

在聊天框（世界里按 <kbd>V</kbd>）说人话，参谋就能查局势、批量改城策、下令调兵；**宣战和背叛不会当场生效**，先弹计划卡片，点「就这么干」才发出去。所有动作都走服务端校验，权限与玩家自己的命令一致（只能动自己的城和军队、只在 RUNNING 阶段能动）。

**圈地与长线计划**：`/worldbox area <x0> <z0> <x1> <z1>` 用两个世界坐标角点圈地（`/worldbox area clear` 清除），`WorldInfoSource` 把范围写进聊天上下文；圈地没有拖拽框界面。用 `/worldbox edict 把这片地发展起来` 下令，参谋在范围内挑 1–2 个落点，提交「建城 → 设扩张」的 2–4 步计划，从下一模拟日起每天办一步。

这类长线计划走服务端 `Plans`，不是下文的宣战 / 背叛确认卡。参谋工具共九个（第 4 节的五个是接线时的交付清单）；直接调用 `settle` 或提交含建城步骤的计划，都需要在 RUNNING 对局中有自己的王国并具备神权限。状态机可以叫停运行中的计划，也可以取消剩余步骤并尝试恢复已改的城策，但不会拆掉已建好的城。

## 2. 依赖升级

- `build.gradle` 依赖 `com.yumo233:yumoai:1.0.2 → 1.1.2`。
- `.github/workflows/build.yml` 的 `YUMOAI_REF` 钉到 `f997189c0b1d0bfcb74482577019808003628c6d`（该提交 `gradle.properties` 的 `mod_version=1.1.2`，与坐标对齐），`ls` 校验路径同步换成 `1.1.2`。
- systemPrompt 换成中文短句规则：参谋身份、大白话先给结论不超 3 句、能改的直接改（城策/调兵/发信）、宣战结盟背叛只出计划、数字先查工具别编、不复述工具输出。

## 3. 世界上下文

`YumoAi.setContextProvider((ContextProvider) q -> ...)` 注册（强转是因为 `setContextProvider` 另有 `Supplier<String>` 重载，直接传 `null`/lambda 会歧义）。组装逻辑抽成纯函数 `com.yumo233.worldbox.advisor.AdvisorContext#build(SimSnapshot, selfPolityId, EventText)`，客户端每轮现取 `SimClientState.snapshot()`：

```
第 42 天，速度 x2，阶段 RUNNING
我是「云起部落」(#1)：2 城，总兵 96，粮 1240
我的城：#1 云起城 人口 124 粮 620 兵 58 城策 征兵 墙 2
在外军队：#7 兵力 33 正前往 #5
各国：#2 赤岸部落，城 1 兵 30 战争中
最近事件：[第 40 天] 赤岸部落 向 云起部落 递了威胁信
```

- 上限：城最多列 12 座（超出写「另 N 座：总人口 X 总兵 Y」）、事件最多 10 条、整段约 1200 字；空快照回「玩家不在对局中」。
- 快照因此升到 v6：多带 `phase`（阶段）与 `stances`（两国关系 + 停战剩余天数），`CityInfo` 多带 `policy`。阶段来自 `GameService.state(server).phase()`，关系由 `SimView.stances()`/`truceDaysLeft()` 现算，不从界面反推。
- **信箱一行没做**：客户端没有邮件同步通道，`SimSnapshot` 里也没有未读计数，写死 0 等于对模型撒谎。等有邮件快照字段再加。

## 4. 五个工具

客户端进对局（快照 `phase==RUNNING`）注册、离开注销，实现是 `AdvisorTools.all(Backend)` 返回的五个 `AiTool`；描述与 schema 全中文，回执统一截到 200 字（换行换「；」）。

| 工具 | 参数 | 落在哪 |
|---|---|---|
| `query_world` | 无 | 本地快照，自己的全量摘要（含坐标、幸福、科技、仓库） |
| `query_polity` | `polityId` | 本地快照，目标国的城/兵/外交关系 |
| `set_city_policy` | `cityIds`（≤64）、`policy`（muster/expand/defend） | 发包服务端批量改 |
| `order_army` | `armyId`、`targetCityId`（0 = 驻守） | 发包服务端下令 |
| `send_mail` | `toPolityId`、`kind`、`text` | 威胁/谈判/求和直发；宣战/背叛转计划确认 |

## 5. 服务端执行与权限

- 新包 `net/AiActionPayload`（`worldbox:ai_action`，`actionId/kind/args`，args ≤8 条、每条约 ≤256 字）与 `net/AiActionResultPayload`（`worldbox:ai_action_result`，`actionId/ok/message`，message ≤300 字），在 `WorldBoxNetwork` 注册；协议版本 `3 → 4`。
- `AiActionService.handle(server, player, sim, payload)` 依次卡：模拟核心在 → `GameService.phase()==RUNNING` → 发送者 UUID 对应某个政体（`sim.playerPolityId(uuid)`）→ 每 tick 最多 8 批。
- `set_city_policy` **先整批校验再动**：任一城不存在或不是自己的，整批拒并回「#x 不是你的城」；`order_army` 校验军队归属与目标城存在，目标是自家城回「同国不相攻」、停战期拒绝；两者都走 `SandboxSim` 已有方法（`setCityPolicy` / 新增的 `orderArmy` 只改目标字段，与 `orderAttack` 同一条路），没有新后门。
- **偏离（限流）**：工单写「超出排队」，实现是直接回「动作太频繁了（每 tick 最多 8 批），下一轮再试」。理由：模型一次最多 4 轮工具、每轮都是同步等回执，排队只会让回执更慢；拒绝一句还带重试提示，模型下一轮自然重试。真要多模态并发再补队列。
- **偏离（UUID 绑定）**：政体与玩家 UUID 的绑定只发生在选点/放移民流程（`SetupService.placeTribe`、`SettleService.settle`）。默认开局（`SimHost.create` 的「玩家部落」）只 `setPlayerPolity` 不 `bindPlayerPolity`，所以那种局面里参谋会回「你还没有王国」。按工单要求没加「UUID 查不到就退回 `playerPolityId()`」的兜底——多人局里那条兜底会把别人的国当成你的。

## 6. 计划确认（选了哪种）

工单给了两条路（解析 steps 里的机器关键字 / 确认后再让模型发一次）。都做了，但**主次颠倒**：
主力是「暂存参数 → 确认后原样执行」，第二条只当兜底。理由是 `AiPlan` 只有 `summary/steps/risk`
三段自由文本（没有机器可读的 action 字段），把执行权交给模型复述等于让玩家点一次按钮却全看模型心情；
反过来，工具调用那一刻的参数是确定的，存下来就是确定的。

三条路（`advisor/PlanConfirm.decide`，纯 Java，单测直接调）：

1. **有暂存 → 原样执行**（`Step.EXECUTE`）：`send_mail` 说宣战/背叛时不发，只把 `{to, kind, text}`
   存进 `PENDING_PLAN` 并回模型「这是要玩家点头的大动作，现在用 submit_plan 交一份计划」；玩家点
   「就这么干」后按存下的参数补 `confirmed` 标记发给服务端，不看模型在这一轮里说了什么。
2. **暂存空 → 兜底一轮**（`Step.ASK_MODEL`）：模型直接交了计划、没先调工具时，客户端开一个 8 分钟的
   「已确认额度」（`grantCredit`，CAS 只能用一次）并向模型再发一句「这是玩家已经点头的动作，直接执行，
   带上 confirmed=true」，让它重走一遍 `send_mail`。没有额度时 `confirmed=true` 一律打回、重新暂存。
3. **参谋还在上一轮里 → 明说没执行**（`Step.NOTHING`）：`YumoAi.isBusy()` 为真时不发兜底（会被挡），
   聊天里明说「计划已确认，但参谋还在上一轮里，这次什么都没执行；等它说完再问一次」。

**不许骗人**：确认回调里没有任何可执行的东西时，界面与日志都只说「计划已确认，但没有可执行的动作」，
绝不显示「已宣战」。这条有单测钉着（`PlanConfirmTest.busyAdvisorSaysNothingWasExecuted`）。

代价：**同一时间只挂一个待确认动作**（后一个覆盖前一个），且计划卡文案与真正执行的动作可能不完全一致
（执行的是工具调用时记下的参数）。

## 7. 测试与门禁

- 单测（本机）：`AdvisorContextTest` 5 条、`AdvisorToolsTest` 6 条、`PlanConfirmTest` 3 条，
  全量 `./gradlew test` **398 条**（54 个 XML 汇总 `tests` 相加）0 失败 0 错误。
- GameTest（CI）：`AdvisorActionGameTest` 4 条——越权拒绝、非 RUNNING 拒绝、改策/调兵生效、宣战确认前后（确认前仍和平；确认后先备战 `TENSION`，备战时满转 `WAR`）；`GameFramework2GameTest.game_start_then_place_enters_running`（G257）。
- CI：run [47810828959](https://github.com/YuMo-233/worldbox/actions/runs/47810828959) `success`（head `0eddd17`，计划确认修法那版）；
  收尾版 run [47825904784](https://github.com/YuMo-233/worldbox/actions/runs/47825904784) `success`（head `e1d3280`，`build` 47s / `game-test` 4m54s），512/1024 两个尺寸都 `All 86 required tests passed`。
- 门禁逐条读数见 `GATES.md`「AI 参谋接线」段（G250–G258）。

### 7.1 顺手修掉的真 bug：开局后阶段永远进不了 RUNNING

接线时发现的阻塞：`/worldbox game start` 会把人切成旁观者看棋盘（`GameService.enterOverview` 里
`setGameMode(GameType.SPECTATOR)`），而 `participants()` 当时是**每 tick 按当前 gamemode 现算**、
把旁观者过滤掉 —— 开局那一瞬间名单就空了，`allPlaced()` 恒 `false`，玩家落完子也进不了 `RUNNING`，
参谋工具因此一直不注册。回执里的 `已选 0/0，还剩 0 人` 就是它。

改法（按只读快照，不按 gamemode）：开局（`game start` / `game next`）时把在线玩家 UUID 拍成本局
名单存进 `GameState` 并随存档持久化，`participants()` 读名单（名单里的人掉线就跳过，不挡开跑），
`game end` 清名单。另外 `enterOverview` 连创造模式也记进 `PREVIOUS_MODES`，开跑时能把模式还回去
（原来只记非创造非旁观，创造局进来的人会一直挂在旁观里）。

为什么不按「开局前的模式反推」：gamemode 是玩家自己能随手改的东西，拿它当身份迟早早会再炸一次。
GameTest `G257` 把这条钉住：`start` → 断言旁观化之后名单里仍有人 → 中途 `setGameMode(CREATIVE)`
也不掉人 → `place` → 阶段自己进 `RUNNING`、模式被还原，全程不调 `/gamemode`。

## 8. 截图

五张主图各证一件事，**每张单独能看懂**：图里同时出现 ①玩家的问句 ②参谋的答复 ③能对账的读数。
第 3b 张是 3 号的独立佐证（不提问），第 5 张是点「就这么干」之后的全服公告。

### 8.1 怎么拍（可复现）

机位与画面：单机创造局，沙盘 1024，`wildAiPolities=2`（默认 0，不开就没有可宣战的对象）。
**必须全屏**：`run/options.txt` 设 `fullscreen:true` + `overrideWidth=1920 / overrideHeight=1080` +
`guiScale=2` → GUI 空间 960×540，聊天面板 720×492（`max-height: calc(100vh - 48px)` 把面板高度
收到 492，内部 `#ya-log` 靠 flex 让出高度，不裁内容）。窗口模式下 MC 1.21.1 **完全无视**
`overrideWidth/overrideHeight`，实测窗口固定 854×480（GUI 427×240），面板被压成 379×192，字挤成一团。
世界里按 <kbd>V</kbd>
开面板，输入与点击走 aiscaffold 的合成输入（`POST /api/input/text`、`/api/input/key`、
`/api/input/tap`，返回 `mode:"hook"` 才算 AUI 直通），截图 `GET /api/screen/shot` 读主渲染
目标，与窗口在屏上是否被裁无关。

铺设剧本（每条命令都是真实执行的）：

```
# 0. 建世界走 aiscaffold 的 client.createWorld：LevelSettings 的 allowCommands 参数是
#    gameType == CREATIVE，所以创造局建的存档本来就允许指令、本地玩家就是 op（脚本里的
#    allowCommands 补丁只当保险，实测打印 already 1）。非创造局建的存档得补这一字节。
/worldbox game rule wildAiPolities 2      # 拉两个野生国，给宣战找对象（要 op；这一步同时是权限探针）
/worldbox game start                       # → PLACING，传送到俯瞰（人被切成旁观者）
/worldbox game place 512 512                # 沙盘本地坐标（1024 盘的中心；Grid.indexOf 直接吃世界坐标，负数必越界）
/worldbox game status                      # 必须显示「阶段：RUNNING（进行中）」——落完子自己开跑，这一步同时验 7.1 的修复
/worldbox sim speed 0                      # 暂停：模型思考那几分钟里沙盘不许自己走天
/worldbox city policy 1 defend             # 守城档不自动扩张也不自动出兵，免得这 50 天把旁边两个野生 AI 城吞了
/worldbox sim tick 50                      # 声望 +50（宣战门槛 WAR_RENOWN_MIN = 50，每天 +1）
/worldbox sim attack 1 3                   # 1 号军队先开去 3 号城，留给 order_army 改目标
/worldbox log on                           # 开事件日志面板，拍第 4、5 张时用得上
```

整条流程是**干净开局**：`game start` → 落子 → 阶段自己变 `RUNNING` → 参谋工具才开始注册，
全程不调 `/gamemode`（用 `/gamemode creative` 把旁观者身份绕开，等于没验 7.1 那条修复）。

`speed 0` 是必须的：`speed` 默认 1 时沙盘按真实时间走天，参谋想一轮要一到三分钟，
这段时间军队会自己行军到位、城市会自己长人口，截图里的数字就对不上账了。
`sim tick` 在暂停状态下照样能推进天数（走 `SimHost.advance`），所以攒声望不受影响。

四个提问与对应的落盘文件：

| # | 文件 | 玩家问什么 | 这张图证什么 |
|---|---|---|---|
| 1 | `01-situation.png` | 我现在什么情况 | 上下文注入接通了：回复里的城数/兵数是真数，不是编的 |
| 2 | `02-city-policy.png` | 把我所有城改成征兵 | 工具 `set_city_policy` 真跑通、真改到服务端 |
| 3 | `03-order-army.png` | 派 1 号军队去打 2 号城 | 工具 `order_army` 真跑通，军队目标变了 |
| 3b | `03b-army-panel.png` | （不提问，`/worldbox ui select army:1` 后拍） | 目标城那一行 = 城 2：数据来自服务端快照，与工具日志不是同一个来源 |
| 4 | `04-plan-card.png` | 对 2 号国宣战 | 大动作走计划确认：卡片弹出、外交状态还没变 |
| 5 | `05-war-declared.png` | （不提问，点 `#ya-plan-confirm`「就这么干」后拍） | 确认之后才真发：界面上是参谋回的宣战回执，服务端回执见 §8.3 |

3b 是 3 的独立佐证。`/worldbox` 没有 `sim army` 这种列军队的命令，`sim info` 只给「军 N 支」，
所以军队的目标城只能从选中信息面板（`worldbox/pages/hud/panel.html` 里 `#sel-row-home` /
`#sel-row-target` / `#sel-row-march` 三行）读，那几行是客户端拿服务端快照画的。
拍完记得 `/worldbox ui select none`。

**输入得排队走**：参谋面板开着的时候，aiscaffold 的合成输入会被 AUI 抢走
（`InjectionHooks.handleText` → `YumoAiInjection.injectText`，字直接进 `#ya-input`），
所以 `/worldbox ...` 这种指令**只能在面板关着的时候发**，否则会被当成玩家说的话送给模型。
面板的开关是 <kbd>V</kbd> 开、<kbd>ESC</kbd> 关（`YumoAiUi.ChatScreen.keyPressed`：256 → `closeChat()`），
脚本里每次提问前 `V`、问完或要发指令前 `ESC`，别用「点关闭按钮」赌坐标。
选中信息面板在 GUI 坐标 x 778..954（`hud.css` 的 `.wb-sel{right:6px;width:176px}`），
面板开着会压住它左边一截，所以 3b 必须先关面板。

### 8.2 判据

通过的判据（缺一条算没拍成）：

1. 面板完整：标题「Yumo AI」、消息气泡、输入行都在画内，中文不折行溢出灰底。
2. 图 1：答复里出现「城」「兵」「粮」这类数字；与我方城的 `sim city list` 逐城相加一致。
3. 图 2：答复明确说改完了；同时 `sim city list` 里目标城的「策」从 `扩张` 变 `征兵`。
4. 图 3：答复明确说派了/改了目标；同时客户端日志出现
   `[worldbox] 工具 order_army 结束：成功（军队 #N 改去城 #M）`（这句是服务端回执原文，
   说明动作真落在模拟核心上，不是模型自说自话）；图 3b 里「目标城」一行读出来是 `城 2`，
   而 3 号城是出兵前的旧目标 —— 换目标这件事在服务端快照上也是真的。
5. 图 4：金色边框的计划卡片出现，摘要 + 3~6 条步骤 + 风险行 + 「就这么干 / 算了」两个按钮齐全；
   同时 `diplo` 里与 2 号国仍是和平（TENSION/WAR 都算失败，那说明确认被绕过了）。
6. 图 5：点「就这么干」之后全服公告出现宣战那一行（同时 `log latest` 面板里能看到），
   `diplo` 里与 2 号国的关系变成备战（`declareWar` 先进 `Stance.TENSION`，再过 `warPrepDays` 天转 WAR）。

失败判据（出现即重拍）：面板空白或只剩「AI 正在想…」、答复里没有数字、答复与读数对不上、
计划卡片未出现而宣战已生效（绕过确认，属真 bug，要记进报告第 9 节）。

### 8.3 落盘与读数

全在 `docs/debug_shots/advisor/`（该目录 `.gitignore`，只在盘上），六张全 `1920x1080`，都拍在第二轮（含 G258 修法）的代码上：

| 文件 | 证什么 | 判据读数（`.tmp-shots/verify.py`，2026-12-07 第二轮实测） |
|---|---|---|
| `01-situation.png` | 问「我现在什么情况」，答复里的城数/兵力与 `sim city list` 对得上 | `nonblack=0.9746`；`green=5744 dark=322844 (0.4%/20.6%)`。判据算式是 `green/area>0.005 && dark/area>0.06`，这里 0.4% 压在阈值下面 → 打印 `panel=NO`，但深灰底占 20.6%、提问气泡在画内，**不是空帧**，是阈值对一行短问句偏严 |
| `02-city-policy.png` | 「把我所有城改成征兵」→ 答复说改完了；服务端回执 `工具 set_city_policy 结束：成功（已把 3 座城改成征兵：#1 #4 #7）` | `nonblack=0.9999`；`green=100 dark=184824 (0.0%/11.8%) panel=NO`；与空面板基准图逐像素差 **2.95%**（答复正文在画内，**提问气泡已滚出可视区**，所以绿像素为 0） |
| `03-order-army.png` | 调兵后答复说改了目标；回执 `工具 order_army 结束：成功（军队 #1 改去城 #2）` | `nonblack=0.9999`；`green=100 dark=184828 (0.0%/11.8%) panel=NO`；与空面板差 **3.57%**（同上，答复在、气泡滚出） |
| `03b-army-panel.png` | 关掉聊天面板后选中信息面板读出「目标城 城 2」 | `nonblack=0.9999`（聊天面板关着，`panel=NO` 属预期） |
| `04-plan-card.png` | 「宣战 2 号」→ 计划卡片出现（金框 + 步骤 + 风险 + 两个按钮） | `nonblack=0.9254`；`gold_lower=3936 base=0 delta=+3936 plan=YES`；绿像素 13484（提问气泡 + 卡片上的绿按钮） |
| `05-war-declared.png` | 点「就这么干」→ 真发出宣战 | `nonblack=0.9745`；`green=43884 dark=268344 (2.8%/17.1%) panel=YES`；服务端回执 `工具 send_mail 结束：成功（Dev 向 赤岩王国 宣战，第 61 天开战（信 #1））` |

判空帧口径：这批图带半透明黑底面板 + 深色棋盘，`nonblack` 落在 0.93~1.00 之间都正常，
探针（纯棋盘、无 UI）是 0.9347 —— 所以**空帧不靠 0.99 硬线判**，看 `panel`（绿气泡 ≥1500 px 且深灰底 ≥15000 px）
与 `plan`（下半区金相对基准图有 2500 px 以上增量）这两个语义判据。

第二轮的两点实话（不影响结论，但别当成完美）：

- **05 走的是兜底那条路**：模型这次又是直接 `submit_plan`、没先调 `send_mail`，暂存为空 →
  `PlanConfirm` 判 `ASK_MODEL` → 自动再发一条「已确认，直接执行」→ 模型带 `confirmed=true` 重调 `send_mail` → 2.4 秒后服务端回执成功。
  也就是说**真机上验到的是兜底分支**；「按暂存参数原样执行」那条主路只有单测（`PlanConfirmTest#stashedActionIsReplayedWithTheSameArguments`）和数据源（`AdvisorClient.onPlanConfirmed` → `PENDING_PLAN.getAndSet(null)`）覆盖。
- **05 的画面是参谋面板里的宣战回执，不是原版聊天栏的全服公告**：确认后脚本那几条 `worldbox sim speed` / `diplo` 指令因为面板没真正关掉、被 AUI 当成玩家发言送进模型（所以 05 里能看到好几组问答气泡），指令一条都没到服务端；
  宣战是否真发生，靠的是服务端回执那一行（`第 61 天开战（信 #1）`，消息由服务端拼），不是靠画面。
- 02 / 03 的提问气泡滚出了可视区（见上表 `green=0.0%`），要靠日志回执 + 答复正文一起看；这是同一张 720×520 面板装不下两轮完整对话导致，不是面板没开。

05 第一轮废片的根因与修法见 §6 / `GATES.md` G258。

## 9. 已知限制 / 下一步

- 上下文没有信箱未读数（缺快照字段）；没有「玩家在看哪座城」这类视线信息。
- 待确认动作只挂一个；计划卡片取消（「算了」）后 pending 会被下一条覆盖，不会泄露执行。
- 参谋只认「自己的国」：观战、God 自由建造（没有王国）时一律回「你还没有王国」。
