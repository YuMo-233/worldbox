# 玩法深度设计：合家欢向「AI 皇帝代理 + 派系博弈 + 因地制宜」

> 工单：Item 373「玩法深度设计」。范围：**只调研 + 出设计文档，不改 src、不改产品代码、不跑 gradle**。
> 目标：worldbox 模组（NeoForge 1.21.1；玩家进沙盘是旁观者/创造模式；已有 AI 参谋面板与个人（上帝）面板）出一份合家欢向策略玩法方案。
> 结构：0 一句话结论 · 1 现状盘点 · A 对标拆解 · B AI 皇帝代理面板（重点）· C 博弈与因地制宜 · D 合家欢难度曲线 · E 分阶段实施 · F 推荐 · 附录。

---

## 0. 一句话结论（大白话）

把「上帝视角摆弄沙盘」升级成「**当皇帝批奏折**」：AI 参谋当你的丞相，每天把国事写成一张**奏折**递上来，你只管**准奏 / 驳回 / 点个微操**；地图上开一张**战略图层**，把「这地方凭什么值得打」一眼标出来；再用**急报倒计时**制造抢占先机的紧张。默认全托管、看得懂、一分钟上手，想深挖再一层层打开。

**推荐先做 Phase 1「早朝奏折 + 全托管」**——这是唯一一个能在 5 分钟内演示、并且直接兑现「哇，我居然当上皇帝了」的核心循环。

---

## 1. 现状盘点（为什么这个方案贴着现有能力，不另起炉灶）

本方案不新造玩法，而是给**已有的模拟零件**装一块「仪表盘 + 一个总理」。关键复用点：

| 现有能力 | 代码位置 | 本设计怎么用 |
|---|---|---|
| AI 参谋聊天 + 局势上下文 | `advisor/AdvisorClient.java`（`YumoAi.setContextProvider`、`AdvisorContext.build`），世界内 V 键聊天 | 奏折的「国力概览」直接读这份上下文；自然语言下旨走这条通道 |
| 8 个 AI 工具（执行层） | `advisor/AdvisorTools.java`：`query_world / query_polity / set_city_policy / order_army / send_mail / read_mail / draft_mail / list_alliances` | 托管代理、准奏、急报出手，全部落在这 8 个工具上，不新增执行后门 |
| 计划确认（宣战/背叛不当场生效） | `advisor/PlanConfirm.java` + `submit_plan` 计划卡 | 「大动作必请示」的现成骨架 |
| 条件待办 | `advisor/PendingOrders.java`（`when_day` / `when_troops`，日结触发、过期作废、城易主/被毁自动撤单） | 「等兵≥N 再打」「第 30 天动手」这类免盯盘的微操 |
| 个人（上帝）面板动作 | `god/GodActionKind.java`：捏地形 `sculpt.raise/lower/flatten/undo`、`settle`、`order.expand/attack`、`disaster.fire/plague/quake`、`view.god_on/off`；`client/ui/GodPanel.java` + `pages/god.html` | 就是玩家「微操入口」，加两个 tab 即可当皇帝面板 |
| 城策 | `sim/CityPolicy.java`：`muster 征兵 / expand 扩张 / defend 守城` | 托管代理日常调的三档；奏折里「已替你办」的典型内容 |
| 外交 | `sim/MailType.java`（宣战/求和/结盟/解盟/背叛/附庸/威胁/解除附庸）、`sim/Stance.java`（和平/停战/同盟/紧张/战争/附庸）、`Alliance`/`AllianceBonuses`、`Polity.renown` | 派系博弈与「合纵连横」支点的底层 |
| 数值规则 | `sim/SimRules.java`：`AI_TENSION_TROOP_RATIO=1.4`、`WAR_RENOWN_MIN=50`、`WAR_PREP_DAYS` 3–7 天、`EXPAND_COOLDOWN_DAYS=200`、`EXPAND_RADIUS_FACTOR=3`、`terrainFoodYield(height)`、`WALL_DEFENSE_BONUS=0.3`、`GARRISON_PER_POPULATION=10`、`VASSAL_TRIBUTE_DAYS=30`、`VASSAL_STRENGTH_RATIO=0.5` | 「因地制宜」和「先机」的数值依据，全部真实存在 |
| 城市数据 | `sim/City.java`：`population/food/troops/happiness/tech/tier/walls/policy/territoryRadius()` | 战略价值（粮、兵、城防、疆域）直接从这些字段算 |
| 事件流 | `sim/SimEventKind.java`、`client/ui/EventLogPanel.java` | 奏折的「事项卡」复用它的样式与事件源 |
| 已有调研 | `docs/reports/mechanics-research.md`（原版 WorldBox）、`ai-advisor-wiring.md`、`conditional-orders.md`、`item300-game-pace.md`、`item301-economy.md`、`item302-ending.md` | 避免重复造轮子，也避免与既有结论打架 |

**一句话**：皇帝代理 = 在 advisor 上「加一层编排」（每日奏折 + 托管），不是重做问答；个人面板 = 已有 god actions 已经就是微操清单；博弈与地理 = terrain/城策/外交/renown 的数值早就有，缺的只是把「价值」显性化。

---

## A. 对标拆解（7 款策略/帝国/文明游戏）

选型原则：覆盖「文明运营 / 人物叙事 / 战争策略 / 生存叙事 / 太空大战略 / 即时战略 / 沙盒观察箱」七种不同的深度来源，方便对照我们要哪一口。

### A.1 逐款拆解

| 游戏 | 策略深度从哪来 | 为什么新手也能乐 | 对本模组的启示 |
|---|---|---|---|
| **文明 6（Civilization VI）** | 科技/文化双线 + 地形与城区选址 + 外交/宗教多目标；一局有明确胜利条件 | 8 档难度 Settler→Deity（thegamer / pcgamesn）；科技有「尤里卡」、市政有「鼓舞」这类历史时刻加速，玩家抓一条主线也能推进；顾问与教程提示密集 | 抄：难度分档、地形选址应有看得见的产出差（我们已有 `terrainFoodYield`）、把「加速捷径/机会」显性化（≈急报）。**不抄**：双树科技 + 政策卡组合矩阵、城区相邻加成表（要背表，合家欢杀手） |
| **十字军之王 3（CK3）** | 人物驱动 + 事件 + 阴谋/继承/派系；深度在「关系网与故事」而非数值最优 | 2024 官方「New Introductions」新手引导（Paradox 新闻稿 2024-04-03）；角色为中心、事件叙事强，玩家只盯一个角色也能玩出故事（Tom’s Guide 称之为 story generator） | 抄：**奏折/事件流就是 CK3 式叙事驱动**——把复杂系统藏进事件卡片；顾问给建议。**不抄**：血脉/基因/宗教教义/继承法全套（本仓 `mechanics-research.md` 已定不做全量个体模拟，最多每个王国 3 个关键个体） |
| **全面战争（Total War）** | 战役地图（战略层）+ 战术战斗（实时层）双层深度 | **自动结算（auto-resolve）**：简单/普通难度下基本靠自动结算过关，新手不必手打每场仗（Steam 社区讨论） | 抄：**「手动/自动」双档**——玩家可亲自指挥关键战役（御驾亲征），其余交给 AI 自动结算。这正好就是「人类管大局 vs 微操」的答案。**不抄**：实时战术操作、兵种相克表 |
| **RimWorld** | 叙事者 AI + 工作优先级 + 随机事件；深度在「管理一个会自己运转的小社会」 | 三档叙事者 `Cassandra Classic / Phoebe Chillax / Randy Random`（rimworldwiki）控制节奏松紧；工作优先级让小人自己干活，玩家只管大局；有新手教程 | 抄：**「叙事者人格」= 我们的国策人格 + 难度档**；工作优先级 = 托管（城/居民自己运转）；事件流。**不抄**：逐个居民微观管理、饥饿/心情/健康全套模拟 |
| **群星（Stellaris）** | 探索/扩张/科研/外交多线 + 巨型结构长线目标 | 难度与 AI 侵略性可调；**部门自动化（sector automation）** 可把细碎管理交给 AI，随时接管；有新手向导 | 抄：**自动化开关**（把内政/军事/外交的日常交给 AI，随时接管）；难度与侵略性可调。**不抄**：科技树/飞升天赋组合、舰队配装表 |
| **帝国时代 2（AoE2）** | 经济—军事节奏（build order）+ 兵种克制 | 官方学习战役 **William Wallace**：官方手册原话大意是「上手最省事的办法，是先打 William Wallace 学习战役，掌握 basics」；一关一小段、边玩边教 | 抄：**战役化剧本做新手关**、一局一小段的引导。**不抄**：APM 微操、开局 build order 记忆 |
| **世界盒子（WorldBox 本家）** | 观察箱 + 工具链 + 世界法则；深度在「世界自己会跑，玩家调速/插手/看结果」 | 零成本 power、调速看文明兴衰（本仓 `mechanics-research.md` 结论 1/2：卖的是「可放大的观察箱」） | 抄：**观察箱 + 调速 + 插手**——我们是把「旁观者」升级成「有代理的皇帝」。**不抄**：纯沙盒无目标（我们要策略向，必须有目标与张力） |

### A.2 该抄什么 / 不该抄什么（红线）

**该抄（合家欢的底层手艺）**
- **难度人格 + 档位**：像 RimWorld 叙事者、Civ6 八档——一个旋钮控制「AI 兜底多少」和「对手多凶」，默认最软档。
- **自动结算双档**：像全面战争——关键仗可亲征，其余自动，绝不逼玩家每场手打。
- **事件驱动叙事**：像 CK3——把「该做什么」包装成一张张有温度的事件/奏折卡，而不是一张报表。
- **托管自动化**：像 Stellaris 部门自动化——日常交给 AI，随时接管。
- **把机会显性化**：把「现在动手更划算」变成地图上的急报与倒计时，而不是让玩家自己算。
- **观察箱调速**：像 WorldBox——加速/跳年，让兴衰看得见（`item300-game-pace.md` 已有节奏结论）。

**不该抄（「太专业 / 像上班」的雷区）**
- ❌ 科技树 + 政策卡组合矩阵（Civ6 那种要背表的最优解空间）。
- ❌ 逐个居民微观管理、饥饿/心情/健康全套模拟（RimWorld 硬核向）。
- ❌ 实时战术 APM、兵种克制表（全面战争操作层）。
- ❌ 多资源长链条（我们只有粮/兵/声望/幸福/科技五个数，不引入新资源堆）。
- ❌ 「最优 build order」式的做题感——本作要的是「当皇帝」，不是「考算法」。

---

## B. AI 皇帝代理面板设计（重点）

### B.1 三种交互形态与场景分工

| 形态 | 长什么样 | 什么时候用 | 落在哪 |
|---|---|---|---|
| **自然语言下令** | 世界里按 V 说人话：「帮我稳住北边，别让他们打过来」 | 战略意图、含糊需求、不想点按钮时 | 现有 `AdvisorClient` → 8 个工具，由 AI 拆解成具体动作 |
| **结构化指令** | 个人面板里点选精确参数：给哪座城改哪档城策、哪支军打哪座城 | 精确微操、需要确定参数时 | 现有 `GodActionKind` 面板 + `MailType` 外交 |
| **快捷按钮** | 奏折卡上的「准奏 / 驳回 / 改一改」，急报卡上的「打 / 缓」 | 日常批阅、机会窗口 | 新增（复用 `panel.html` / `eventlog.html` 的卡样式） |

**分工口诀**：**含糊 → 说人话；精确 → 点面板；日常 → 一键批。** 三者都通到同一套工具，不出现「两套世界」。

### B.2 「日理万机」怎么造（核心体验）

**① 早朝奏折 feed（每日 / 每 N 天一张）**
- 头一行：`第 N 天 · 国事摘要` + 三句国力概览（几城、总兵、总粮、对外关系一句话）。这行直接由 `AdvisorContext.build` 的局势文本改写成「皇帝视角」。
- 中间 3–6 张**事项卡**，每卡：类别徽章（军 / 政 / 交 / 灾 / 机）+ 一句「发生了什么」+ 一句「参谋建议（含推荐）」+ 三个按钮 `[准奏] [驳回] [改一改]`。
- 卡底一行「**已替你办**：…」汇总琐事（内侍回禀感），默认折叠细节，点开才见数字。
- **空朝也出**：「今日无事，已替你加固北城城防」，让玩家每天有「上朝」的仪式感，而不是没事可干就冷场。

**② AI 主动汇报**：复用 `AdvisorEventSink` / `MailWatch` 的主动上行通道，扩成三类主动消息——**战报**（谁打谁、战果）、**灾情**（火/疫/震波及）、**急报**（见 C 节的机会窗口）。

**③ AI 自动处理琐事并告知**：托管代理（规则驱动，见 E·Phase1）把「日常 → AI、异常 → 玩家」制度化。它做的每件事都写一条「已替你办」，玩家可点开复盘、可撤销。

**④ 批准 / 否决 / 微调**：大动作走现成的 `PlanConfirm` 计划卡；「等条件」走 `PendingOrders`；「微调」= 点卡上的「改一改」跳进对应结构化面板改参数后重发。

**⑤ 关键原则**：奏折是「**摘要 + 建议 + 一键**」，不是报表。信息分层——卡面只给结论与推荐，数字点开才有。这是「合家欢」和「像上班」的分水岭。

### B.3 人类管大局 vs 微操的边界

| 默认 AI 做（托管，不让玩家操心） | 玩家拍板（必请示 / 可插手） |
|---|---|
| 城策日常（缺粮转守、兵少转征、其余扩张） | **大动作**：宣战 / 背叛 / 结盟 / 附庸 / 解附（走计划确认） |
| 常规征兵、驻军分配 | **国策/战略方向**：主攻方向、优先粮 vs 兵、对外姿态 |
| 按国策方向自动扩张 / 集结 | **关键战机**（急报）是否出手 |
| 外交例行应答（求和/威胁/结盟邀请初判） | **亲征某战役**（手动结算）还是交给 AI 自动结算 |
| 小灾后自动重建、遇袭自动求援 | **终局目标 / 特殊大动作**（迁都、倾国一战） |

**个人面板可塞的指令清单（全部映射现有能力，不是空谈）**：
- **外交**：宣战 / 求和 / 结盟 / 解盟 / 附庸 / 解除附庸 / 威胁 —— `MailType` 全覆盖。
- **军事**：调兵（目标城 / 驻守 / 带条件 `when_day` 或 `when_troops`）/ 批量改城策 / 指定主攻方向。
- **内政**：单城或批量城策（`CityPolicy`）、开关各类自动托管。
- **地理**：捏地形（`sculpt.raise/lower/flatten/undo`）造关隘 / 填渡口、`settle` 建城。
- **天灾**：火 / 瘟疫 / 地震（合家欢默认关，仅「天罚」剧本开）。
- **视角**：旁观 / 创造切换（`view.god_on/off`）。
- **「下旨」自然语言入口**：一句话 → AI 拆成上面这些工具。

### B.4 与现有 AI / 参谋面板的衔接（复用，不另起炉灶）
- **上下文层**：直接复用 `AdvisorContext.build`（已含 phase、城、军、关系、最近事件），奏折的国力概览读它。
- **执行层**：复用 8 个工具；新增的只是**编排层**——奏折生成器 + 托管代理 + 国策记忆，**不新增执行后门**。
- **两种节奏**：需要点头 → `PlanConfirm`；需要等待 → `PendingOrders`。
- **结构化入口**：复用 `GodPanel` + `god.html` 作微操面板，加两个 tab：『奏折』『国策』。
- **事件样式**：复用 `EventLogPanel` 的事件流。
- **UI 规范**：所有配色只用 `docs/ui/design-language.md` 的 `--wb-color-*` token，**不新增字面色值**；点击目标、字号、状态可见性按该规范执行。

### B.5 面板信息架构（个人面板 tab 建议）
1. **奏折（默认首页）**：早朝 feed + 急报卡。
2. **国策**：战略方向 / 姿态 / 各类托管开关。
3. **微操**：现有 god actions 分组（地形 / 文明 / 天灾 / 视角）+ 外交 / 军令。
4. **情报**：战略图层开关 + 各国实力模糊条（可花声望买精确，见 D）。
5. **回话**：自然语言下旨入口（沿用 V 键聊天或内嵌）。

### B.6 与 AI core mod 的低耦合边界（LLM 面板 = yumoai，也是我们的模组）

**定位先说清**：聊天/LLM 面板就是 AI core mod —— `com.yumo233:yumoai`（本仓 `build.gradle` 依赖 1.2.0，自带 AUI 渲染），**是我们自己的模组**。它是「引擎 + 面板」，我们是「玩法」。两者必须靠**接口 / 事件 / 消息**咬合，**不把玩法塞进面板，也不让面板反向依赖 sim / gameplay 内部类型**。

**① 依赖方向（单向，铁律）**
- `worldbox` 依赖 `yumoai`（`implementation`），**反向零依赖**：yumoai 的编译产物里不出现任何 `com.yumo233.worldbox.*` 类型。它只对外暴露四个口子：`ApiTool`（模型可调的工具）、`ContextSource`（每轮拼进提示词）、`ApiPlan` / `PlanConfirmHandler`（计划确认）、`ApiToolObserver`（工具调用观测）。
- 现有代码已经照这条走：`AdvisorTools` 只**声明** `ApiTool` 并转发给一个 `Backend` 接口；`AdvisorToolSync` 把「挂 / 摘工具」抽成 `ToolSink`（生产实现才 new 一个调 `YumoAi.registerTool`）；`AdvisorContext.build` 输入是纯 `SimSnapshot`、输出是纯文本。**新增的奏折 / 托管 / 国策不许打破这一点。**
- 反过来：`sim/`、`god/` 包**一行都不许 import `com.yumo233.yumoai.*`**。玩法不认识 LLM 的存在；谁想调模型，只能经编排队列（见 ③）。

**② 数据怎么流（两条环，不交叉）**
- **上行（世界 → 模型）**：`SandboxSim` → `SimSnapshot` → `AdvisorContext.build()`（纯函数，产文本）→ `ContextSource` → yumoai 拼进系统提示词。
- **下行（模型 → 世界）**：模型 → `ApiTool` 调用 → `Backend` 实现 → `AiActionPayload` 网络包 → 服务端 `AiActionService`（权限 / phase 校验）→ `SandboxSim`。
- **面板侧（人 → 世界，另一条环）**：皇帝面板（gameplay 自己的 UI，**不是** yumoai 的聊天面板）→ 统一的 `EmperorCommand`（纯 Java record：`kind` + 参数）→ 编排队列 → 同一个 `Backend` / `AiActionService`。
- 关键：**两条下行环在 `Backend` 这一层合流**，所以「人说」和「AI 说」走同一套执行与校验，绝不出现「面板一条后门、模型一条后门」。

**③ 编排层是唯一交汇点（新增的只有这一层）**
- 新增 `EmperorOrchestrator`（名字示意）：**只依赖纯数据和接口**——读 `SimSnapshot` / `SimEvent`，产出 `Dossier`（奏折，纯 record）与 `EmperorCommand`（命令，纯 record），由它去调 `Backend`。
- 它**不 import** `com.yumo233.yumoai.*`；需要模型润色 / 自然语言拆解时，通过一个 `LlmPort` 接口（`polish(text)` / `parseOrder(text)`）反转依赖，生产实现才在 advisor 侧接 `YumoAi.chat`，单测塞假实现。
- 奏折卡、国策页、战略图层是 **gameplay 侧自己的 UI**，只订阅 `Dossier` / 事件、只发 `EmperorCommand`；它们看不到 `YumoAi` 这个类名。

**④ 失败降级（AI 不可用时，玩家照样能玩）**
- **规则优先**：奏折的「事项 + 建议 + 准奏动作」全部由**规则模板**生成（读 snapshot 的城 / 兵 / 粮 / 关系阈值），LLM 只负责**把话说得像人话、把玩家一句话拆成命令**。模型离线 / 超时 / 额度用尽 → 关掉润色，奏折照出、准奏照生效、托管照跑。
- **状态可见**：`YumoAi.isBusy()`、请求超时、无工具回执 都要变成面板上一行明确状态（「参谋暂时联系不上，已切规则托管」），**不许静默装作 AI 说了话**（沿用 `PlanConfirm` 那条「不骗人」原则）。
- **纯人工兜底**：结构化微操面板（god actions + 外交 + 军令）与「快捷按钮」完全不经过 LLM，AI 挂了也能一条龙操作。
- **降级分级**：`AI 在线` → 润色 + 自然语言下旨；`AI 慢 / 忙` → 只用规则奏折、自然语言入口提示忙；`AI 不可用` → 纯面板 + 规则托管，功能不缺，只是少「说人话」。

**⑤ 守边界的验收（可加一条静态门禁）**
- `grep -r "com.yumo233.yumoai" src/main/java/com/yumo233/worldbox/{sim,god}` 必须**零命中**（玩法不依赖 LLM）。
- 新编排层单测**不加载 Minecraft / yumoai** 即可跑（纯 record + 假 `Backend` + 假 `LlmPort`），与 `AdvisorToolSync` / `PlanConfirm` 同一种「纯 Java 可单测」待遇。
- 反向依赖由 yumoai 工程自身保证；本仓 PR 只需保证「不新增对外暴露 worldbox 类型给 yumoai」。

---

## C. 博弈与因地制宜设计

### C.1 抢占先机（三种先手，都有真实数值支撑）

1. **扩张先手**：无主优质地块，谁先 `settle`/`expand` 谁得。`EXPAND_COOLDOWN_DAYS=200` 给了窗口；参谋「盯空地」，并按国策自动抢点。
2. **战机窗口（急报倒计时）**：敌城 `walls` 低 / `troops` 少 / 刚战损时，生成一张**急报**，倒计时取 `WAR_PREP_DAYS`（3–7 天）或数天。**早打 = 少伤亡 + 拿城 + 回补声望；晚打 = 对方补墙、援军到。**
3. **外交先手**：弱国将被吞并 / 结盟时，急报「X 或于数日内附庸于 Y」。玩家抢先用更优条件附庸 / 结盟——`VASSAL_STRENGTH_RATIO=0.5`（对方兵力≤我方一半才可提附庸）。

**先手怎么体现出来（不是喊口号）**：拿城后 `territoryRadius` 随 `tier` 前推，战略纵深变大；首胜给声望（`WAR_RENOWN_MIN=50` 是开战门槛，胜利回补形成正循环）；战场被推到对方腹地，下一波的边线更有利。

### C.2 优势地域（让「这地方值得夺」一眼看懂）
- **已有可挂的独特价值**：`terrainFoodYield(height)`（粮产）、水/山不可通行（天然屏障）、`City.tier`→`territoryRadius`（疆域）、`walls`→`WALL_DEFENSE_BONUS=0.3`（城防）、`marchSpeed`（投送速度）。
- **战略图层（新增 overlay，复用 `maplayer.html` / MapLayerOverlay）**：粮产热力、前线接壤、隘口、都城、可夺性价比（收益/成本）。
- **每个支点在图上给一枚徽章 + 悬停一句人话**（例：「良田：拿下降全国粮 +X%」），玩家不点开明细也能看懂。

### C.3 五个战略支点点子（每个：玩家看到什么 / 怎么决策 / AI 如何参与）

**支点 1 · 天府粮仓（高产连片平原）**
- 玩家看到：overlay 上一片绿热力 + 徽章「占全球粮 X%」。
- 怎么决策：先取粮仓（滚雪球）还是先固边防（稳）？
- AI 参与：参谋报「北原三城连片肥力最高」，给出「取粮仓」行军计划，或挂条件待办「等兵≥N 再取」。

**支点 2 · 一夫当关（山地/窄地峡隘口）**
- 玩家看到：隘口徽章 + 「敌军必经此口」。
- 怎么决策：派军扼守，还是抢先占关？
- AI 参与：按「固守」国策自动驻军；敌方在该口集结时主动报警。

**支点 3 · 渡口 / 海岸桥头堡（水隔两岸）**
- 玩家看到：渡口徽章 + 「控制后可快速增援」。
- 怎么决策：抢登陆点，还是绕行？
- AI 参与：报敌方集结于对岸，提前备兵；拿下后自动把增援路线改走此口。

**支点 4 · 斩首都城（敌 `capitalCityId`）**
- 玩家看到：都城徽章 + 「陷落则全国动荡」。
- 怎么决策：是否倾国一搏？佯攻正面、主力偷袭？
- AI 参与：分兵建议、胜率评估（默认模糊，可花声望买精确）；若玩家选「自动」，AI 按评估决定打不打。

**支点 5 · 合纵连横（弱国将被吞并）**
- 玩家看到：该国实力条 + 「数日内或被他国附庸」。
- 怎么决策：抢先附庸 / 结盟 / 坐视？
- AI 参与：用 `draft_mail` 出谈判草稿（条件、措辞），玩家一键发。

**（备选支点 6 · 飞地富城）** 高肥力但孤悬，易攻难守，考验补给线——给喜欢冒险的玩家一个高风险高回报选项。

---

## D. 合家欢难度曲线

### D.1 默认「保姆」档：AI 兜底多少
- **三个托管开关默认全开**：内政 / 军事 / 外交例行。玩家什么都不点，国家也在运转。
- **只有两类事必请示**：大动作（宣战/背叛/结盟/附庸）、急报窗口（急报也可设「全权委托 AI」）。
- **信息默认模糊**：地图只显示兵 / 粮 / 关系箭头；奏折只给结论 + 推荐，数字点开才有。
- **合家欢档对手更保守**（对应 Civ6 Settler 思路）、玩家有隐性 buff（粮/兵产出 +X%）。
- **目标**：玩家 5 分钟不点，也能看到国家自己运转并「上朝」。

### D.2 进阶层（想深挖时逐层打开）
- **关托管**：手动城策 / 调兵 / 逐城运营。
- **硬核情报**：花声望买精确军力，否则只见范围（信息差本身成为玩法）。
- **难度档**：太平 / 争雄 / 乱世（对手侵略性、扩张速度、备战天数可调）。
- **人格预设**：仁君 / 霸主 / 守成 / 外交家（决定奏折倾向与 AI 自动策略）。
- **史官模式**：只观战 + 图表 + 成就。

### D.3 「像上班」的坑 & 避法

| 坑 | 表现 | 避法 |
|---|---|---|
| 信息过载 | 满屏数字、每条都请示 | 奏折摘要 + 分级 + 「只看大事」开关 + 数字点开才有 |
| 微操负担 | 每城每军都要手动 | 默认托管 + 批量城策 + 国策代替逐城 + 条件待办 |
| 数值背诵 | 要记阈值/公式 | 人话结论（「要断粮了」「这仗能赢」），AI 帮算 |
| 等待空转 | 等兵攒够干瞪眼 | 条件待办 + 加速档 + 跳年 + 奏折推进 |
| 选择瘫痪 | 选项太多不敢点 | 每事只给 1 推荐 + 2 备选，默认高亮推荐 |
| 一次失误全崩 | 惩罚过重 | 合家欢档兜底 + 灾害可挽回 + sculpt 撤销 + 存档 |

---

## E. 分阶段实施建议（按「先做出 1 个能演示的核心循环」排序）

### Phase 1 · 早朝奏折 + 全托管（核心爽点 demo）
- **改哪些系统**：新增 advisor 侧「奏折生成器 + 规则托管代理 + 国策记忆」；个人面板加『奏折』tab；执行复用 8 工具 / `PlanConfirm` / `PendingOrders`。
- **验收怎么看**：开局 5 分钟不点 → 每天一条早朝摘要；点「准奏」能真改城策/调兵；关托管后必须玩家点；托管每个决策都有日志可复盘。
- **风险**：AI 延迟/成本 → 奏折**用规则模板生成**、LLM 只润色且可关；托管误操作 → 白名单动作 + 可撤销 + 日志。

### Phase 2 · 战略图层 + 急报先机
- **改哪些系统**：`MapLayerOverlay` 新图层（粮热力/前线/隘口/都城/性价比）；急报扫描器（弱城 / 无主肥地 / 临盟）+ 倒计时卡。
- **验收怎么看**：overlay 一眼看出 ≥3 个值得夺的点；急报窗口内点「打」能比晚打少伤亡拿城。
- **风险**：overlay 性能/遮挡 → 复用 maplayer 分层；急报刷屏或太稀 → 每 N 天最多 1 条、按价值阈值触发。

### Phase 3 · 国策 / 战略方向 + 分类委托
- **改哪些系统**：国策枚举（姿态 × 主攻方向 × 优先粮/兵）+ AI 读取偏置自动策略；每类托管开关。
- **验收怎么看**：设「霸主 + 主攻北」后，AI 自动往北扩张/调兵，奏折风格随国策变化。
- **风险**：国策→行为映射需平衡，别让 AI 过强或过蠢（做成可调系数 + 单测钉几条典型决策）。

### Phase 4 · 地理支点深化 + 合家欢难度档
- **改哪些系统**：隘口识别 + 守关加成、都城陷落连锁（全国幸福/士气波动）、难度预设、硬核情报（战争迷雾式范围）。
- **验收怎么看**：守隘口能以少挡多；都城陷落触发全国事件；三档难度可切且差异可感。
- **风险**：动 sim 战斗/地形数值 → 回归风险，必须用 GameTest 钉死数值（本机禁起 JVM，走云端 workflow）。

### Phase 5（可选）· 进阶层 + 史官模式 + 成就联动
- **改哪些系统**：图表/回放/成就钩子（复用 `SimAchievement`）。
- **验收怎么看**：只观战也能看兴衰；成就按里程碑解锁。
- **风险**：低，纯增量。

**排序理由**：Phase 1 独自就能演示「当皇帝」，且几乎全在客户端/编排队列，**不动 sim 数值、回归风险最低**；Phase 2 提供「博弈张力」；Phase 3–4 才是深度；Phase 5 锦上添花。

---

## F. 推荐（我的判断）

1. **先做 Phase 1**，并把「早朝奏折」做成产品第一印象：**进游戏第一天就上朝**。
2. 三件必须同时到位的「爽点」：**奏折**（仪式感）、**准奏即生效**（掌控感）、**AI 替你把琐事办了并回禀**（省心感）。少一件，皇帝感就不成立。
3. **明确「不做」清单**：科技树 / 兵种克制表 / 逐个居民管理 / 实时战术——这是「不像上班」的红线。
4. **派工建议**：Phase 1 拆成 3 个可独立派的活——(a) 奏折生成器 + 规则托管（纯 Java 可单测）；(b) 奏折 UI + 准奏动作（UI 断言）；(c) 国策记忆 + 托管开关（配置 + 单测）。每活都能单独验收，不互相卡。

---

## 附录 A · 现有能力指针（派工前读源码即得）

| 文件 | 用途 |
|---|---|
| `advisor/AdvisorClient.java` | 参谋接线：上下文注册、8 工具注册、`submit_plan` 监听、主动回报 |
| `advisor/AdvisorContext.java` | 局势文本组装（奏折国力概览的数据源） |
| `advisor/AdvisorTools.java` | 8 个 AI 工具（执行层） |
| `advisor/PlanConfirm.java` | 宣战/背叛计划确认（大动作必请示） |
| `advisor/PendingOrders.java` | 条件待办（when_day / when_troops） |
| `advisor/AdvisorEventSink.java` / `MailWatch.java` / `MailboxView.java` / `MailDigest.java` | 主动汇报与信箱 |
| `god/GodActionKind.java` / `god/GodActionService.java` / `god/OrderService.java` | 个人面板动作与军令 |
| `sim/CityPolicy.java` / `sim/Stance.java` / `sim/MailType.java` / `sim/SimEventKind.java` | 城策、关系、信件、事件枚举 |
| `sim/SimRules.java` | 全部关键数值常量 |
| `client/ui/GodPanel.java` + `resources/worldbox/pages/god.html` | 个人（上帝）面板 UI |
| `client/ui/EventLogPanel.java` + `pages/eventlog.html` | 事件流样式 |
| `docs/ui/design-language.md` | UI 配色/字号/动效 token（唯一色彩来源） |

## 附录 B · 参考资料（外部，均为公开可查）
- Civilization VI 难度分档：thegamer.com《What Does Changing The Difficulty Do In Civilization 6?》；pcgamesn《Civ 6 difficulty settings explained》。
- Crusader Kings III 新手引导：Paradox Interactive 新闻稿《Crusader Kings III Welcomes New Players with New Introductions》(2024-04-03)；Tom’s Guide 评述（story generator）。
- RimWorld 叙事者：rimworldwiki.com《AI Storytellers》；ggtorch《Storytellers and difficulty》。
- Total War 自动结算：Steam 社区《Total War: WARHAMMER III》难度讨论（easy/normal 基本 auto-resolve）。
- Stellaris 新手与企业自动化：gamerofpassion《Stellaris Beginner Guide》；Paradox 论坛 sector settings 讨论。
- Age of Empires II 学习战役：ageofempires.com《Learn to Play》；官方 AOE2 手册 PDF（先打 William Wallace 学习战役上手）。
- 本仓已有调研：`docs/reports/mechanics-research.md`、`ai-advisor-wiring.md`、`conditional-orders.md`、`item300-game-pace.md`、`item301-economy.md`、`item302-ending.md`。

> 说明：外部机制引用仅用于「对标拆解」的判断依据，具体数值以本仓 `SimRules.java` 为准；本报告不改任何源码。
