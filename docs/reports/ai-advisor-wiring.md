# AI 参谋接线（工具 + 上下文 + 计划确认）交付报告

> 范围：worldbox 侧把 yumoai 1.1.2 的对话能力接到沙盘上——世界上下文、五个工具、服务端执行与权限、宣战/背叛的计划确认。
> 验收：`GATES.md` G250–G256；截图落 `docs/debug_shots/advisor/`（该目录 gitignore）。
> 分支 `YuMo-233/feature-ai-advisor-wiring`，PR [#7](https://github.com/YuMo-233/worldbox/pull/7)。

## 1. 玩家能看到什么

在聊天框（世界里按 <kbd>V</kbd>）说人话，参谋就能查局势、批量改城策、下令调兵；**宣战和背叛不会当场生效**，先弹计划卡片，点「就这么干」才发出去。所有动作都走服务端校验，权限与玩家自己的命令一致（只能动自己的城和军队、只在 RUNNING 阶段能动）。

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

工单给了两条路（解析 steps 里的机器关键字 / 确认后再让模型发一次）。实现选了**第二条的确定性变体**：

1. `send_mail` 遇到宣战/背叛时不发，只把请求存进客户端的 pending 槽（`{to, kind, text}`），回模型「这是要玩家点头的大动作，现在用 submit_plan 交一份计划」；
2. 模型调 `submit_plan` → yumoai 的计划卡片（`#ya-plan`，按钮「就这么干」）自动弹出；
3. `YumoAi.setPlanConfirmHandler` 拿到确认后，把 pending 原样补上 `confirmed` 标记发给服务端执行。

这样不依赖 `AiPlan.steps` 的文本格式（它只有 `title/detail`，没有机器可读的 action 字段），也不要求模型在确认后再走一轮。代价：**同一时间只挂一个待确认动作**（后一个覆盖前一个），且计划文本与真正执行的动作可能不完全一致（执行的是工具调用时记下的参数，不是卡片文案）。

## 7. 测试与门禁

- 单测（本机）：`AdvisorContextTest` 5 条、`AdvisorToolsTest` 6 条，全量 `./gradlew test` 336 条 0 失败。
- GameTest（CI）：`AdvisorActionGameTest` 4 条——越权拒绝、非 RUNNING 拒绝、改策/调兵生效、宣战确认前后（确认前仍和平；确认后先备战 `TENSION`，备战时满转 `WAR`）。
- CI：run [47683119586](https://github.com/YuMo-233/worldbox/actions/runs/47683119586) `success`，512/1024 两个尺寸都 `All 85 required tests passed`。
- 门禁逐条读数见 `GATES.md` G250–G256。

## 8. 截图

<!--SHOTS-->

## 9. 已知限制 / 下一步

- 上下文没有信箱未读数（缺快照字段）；没有「玩家在看哪座城」这类视线信息。
- 待确认动作只挂一个；计划卡片取消（「算了」）后 pending 会被下一条覆盖，不会泄露执行。
- 参谋只认「自己的国」：观战、God 自由建造（没有王国）时一律回「你还没有王国」。
