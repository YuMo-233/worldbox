# 玩法深度设计：君主一句话，AI 去办 —— 合家欢向治理设计（Item 373）

> 工单：Item 373「玩法深度设计」。范围：**只调研 + 设计文档，不改 src、不改产品代码、不跑 gradle**。
> 本稿已是按郁酱 3 轮反馈重写后的版本：①否掉「当皇帝批奏折」，改成**模糊指令 → AI 精确执行**；②加**君主代入感（而不是神明俯视）**，且**不做战争迷雾**；③复杂度必须压到看不见。
> 结构：0 结论与红线 · 1 现状盘点 · A 对标拆解 · B 模糊指令→AI 精确执行（重点）· C 君主代入感 · D 博弈与因地制宜 · E 合家欢难度曲线 · F 分阶段实施 · G 推荐 · 附录。

---

## 0. 一句话结论（大白话）

**玩家是君主，说一句人话；AI 是幕僚，自己去搞清楚、自己办掉、回来禀一句。**

- 玩家说「我要打下东南那个城」→ AI 自己去查那是哪座城、查兵力够不够、不够就先征兵/调兵、够了就出兵、事后禀报「拿下了，损兵 20」。玩家**只打一句话**。
- 玩家拍一张照 / 圈一片地 → AI 把画面锚成世界坐标，「这块地」就有了准确位置。
- 玩家不是神：有王座、有国号、有臣属跟你说话、王国会对你的决定有反应——**世界不是哑的**。
- 但**绝不做**：批奏折、待办列表、逐条审批、战争迷雾。

**推荐先做 Phase 1：模糊指令 → AI 执行的最小闭环 + 拍照定位**。这是唯一能 5 分钟演示、并且一句话说完就能看到「我说了，它真做了」的核心循环。

---

## 0.1 红线：我们不做这些（以后别再绕回来）

| 不做 | 为什么 |
|---|---|
| ❌ **战争迷雾 / 视野遮蔽 / 看不到对手在干嘛** | 郁酱原话：玩起来要有互动性，联机就得知道朋友在干什么、看他发展、有比较感——**这是乐趣来源**。对手国家有事你也该知道。 |
| ❌ 情报延迟、情报偏差、有限全知 | 同上，整条作废；真实感从**君主身份/宫廷/世界回应/战役演出**找（见 C）。 |
| ❌ 把敌方兵力写成「大约多少」的遮蔽式模糊 | 玩家该直接看得到数字、看得到能不能赢。唯一允许的克制模糊只有「对方具体资源库存不必逐项公开」。 |
| ❌ 批奏折 / 待办审批列表 / 每条都要点准奏 | 郁酱原话：批奏折太繁琐，有上班的感觉，绝对不要。 |
| ❌ 科技树、兵种克制表、逐居民微观管理 | 「太专业 / 像上班」的雷区（详见 A.2）。 |

---

## 1. 现状盘点（设计贴着的现有能力，不另起炉灶）

本方案不新造玩法，是给已有模拟零件装一块**命令总线 + 一个办事的幕僚**。关键复用点：

| 现有能力 | 代码位置 | 本设计怎么用 |
|---|---|---|
| AI 参谋聊天 + 局势上下文 | `advisor/AdvisorClient.java`（`YumoAi.registerContextSource`、`AdvisorContext.build`），世界内 V 键聊天 | 「一句话下令」就是这个入口；上下文给 AI 查数 |
| 8 个 AI 工具（执行层） | `advisor/AdvisorTools.java`：`query_world / query_polity / set_city_policy / order_army / send_mail / read_mail / draft_mail / list_alliances` | AI 办的每件事都落在这 8 个工具上，**不新增执行后门** |
| 计划确认（宣战/背叛不当场生效） | `advisor/PlanConfirm.java` + `submit_plan` 计划卡 | 大动作**只问一次**的现成骨架 |
| 条件待办 | `advisor/PendingOrders.java`（`when_day` / `when_troops`，日结触发、过期作废、城易主/被毁自动撤单） | 「等兵≥N 再打」「第 30 天动手」——AI 跨日办事的脚 |
| 个人（上帝）面板动作 | `god/GodActionKind.java`：捏地形 `sculpt.raise/lower/flatten/undo`、`settle`、`order.expand/attack`、`disaster.fire/plague/quake`、`view.god_on/off`；`client/ui/GodPanel.java` + `pages/god.html` | 玩家想亲手时的精确入口，**收进「王权」抽屉**（见 C.3） |
| 权限 | `god/GodPermissions.java`（`GodAccess.allowed`：房主/op 规则）、`advisor/AiActionService.java`（AI 动作也走校验） | 人与 AI 的动作在服务端过同一道闸 |
| 城策 | `sim/CityPolicy.java`：`muster 征兵 / expand 扩张 / defend 守城` | AI 办「先征兵」「先守城」的操作口 |
| 外交 | `sim/MailType.java`（宣战/求和/结盟/解盟/背叛/附庸/威胁/解除附庸）、`sim/Stance.java`、`Alliance`/`AllianceBonuses`、`Polity.renown` | 外交类指令的底层 |
| 数值规则 | `sim/SimRules.java`：`AI_WAR_FORCE_RATIO=1.0`（基础值，受难度和攻方国策修正）、`WAR_RENOWN_MIN=50`、`WAR_PREP_DAYS` 3–7 天、`EXPAND_COOLDOWN_DAYS=200`（基础值）、`EXPAND_RADIUS_FACTOR=3`、`terrainFoodYield(height)`、`WALL_DEFENSE_BONUS=0.3`、`GARRISON_PER_POPULATION=10`、`VASSAL_TRIBUTE_DAYS=30`、`VASSAL_STRENGTH_RATIO=0.5` | 「因地制宜」「先机」的数值依据，全部真实存在 |
| 城市/军队/国家数据 | `sim/SimSnapshot`：`CityInfo(id,polityId,name,x,z,population,food,troops,happiness,tech,tier,walls,territoryRadius,policy)`、`ArmyInfo(id,polityId,homeCityId,x,z,strength,targetCityId,marching)`、`PolityInfo(...,capitalCityId,cityCount,totalTroops,allyPolityIds,allianceLevel,vassalOf,allianceId)` | **定位**（坐标/名字/方位）与**可行性判断**（兵力/粮/城防）全靠它 |
| **拍照 / 取景坐标** | `client/chat/WorldInfoSource.java`（`aimForPhoto()`、`lastAim`）、`client/chat/WorldInfo.java`（`pickAim` 四级、`aimText`）、`yumoai` 的 `ChatTurn` / `PhotoAim`（`block` / `flat` / `none` / `hasPoint` / `text()`） | **「拍张照说打它」就是目标定位的锚**（见 B.3） |
| **屏幕点 → 世界坐标** | `client/ScreenRay.java`（`pick(camera, mouseX, mouseY, height)` → 沙盘格 `[x,z]`）、`client/ScreenProjector.java`（`pick(candidates, mouseX, mouseY, maxPixels)` → 选中的城/军） | 圈选区域、光标指认的底层能力 |
| 事件流 | `sim/SimEventKind.java`、`client/ui/EventLogPanel.java` | **世界对君主的回应**用它的样式与事件源（见 C.3） |
| 已有调研 | `mechanics-research.md`、`ai-advisor-wiring.md`、`conditional-orders.md`、`item300-game-pace.md`、`item301-economy.md`、`item302-ending.md` | 避免与既有结论打架 |

**一句话**：模糊指令 = 给 advisor 加一层**编排**（解析 → 定位 → 规划 → 执行 → 回报），不是重做问答；个人面板 = god actions 本来就是精确指令清单；地理博弈 = terrain/城策/外交/renown 的数值早就有，缺的只是把「价值」显性化。

---

## A. 对标拆解（7 款 + 1 个直接对标）

选型覆盖「文明运营 / 人物叙事 / 战争策略 / 生存叙事 / 太空大战略 / 即时战略 / 沙盒观察箱」，外加一款最接近「一句话 → AI 去办」的经典。

### A.1 逐款拆解

| 游戏 | 策略深度从哪来 | 为什么新手也能乐 | 对本模组的启示 |
|---|---|---|---|
| **文明 6（Civilization VI）** | 科技/文化双线 + 地形与城区选址 + 外交/宗教多目标，一局有明确胜利条件 | 8 档难度 Settler→Deity（thegamer / pcgamesn）；科技「尤里卡」、市政「鼓舞」把最优解变成「历史时刻」的抓机会；顾问提示密集 | 抄：难度分档、地形选址有看得见产出差（`terrainFoodYield` 已有）、把机会显性化（≈急报）。**不抄**：双树科技 + 政策卡组合矩阵、城区相邻加成表（要背表）。 |
| **十字军之王 3（CK3）** | 人物驱动 + 事件 + 阴谋/继承/派系，深度在「关系网与故事」不在数值最优 | 2024 官方「New Introductions」新手引导（Paradox 新闻稿，2024-04-03）；Tom's Guide 评它为 story generator——玩家盯一个角色也能玩出故事 | 抄：**事件叙事驱动**、顾问给建议、把系统藏进「一句话事件」。**不抄**：血脉/宗教教义/继承法全套（本仓已定不做全量个体模拟）。 |
| **全面战争（Total War）** | 战役地图（战略层）+ 战术战斗（实时层）两级深度 | **自动结算（auto-resolve）**：简单/普通难度下基本自动过关，新手不必每场手打（Steam 讨论） | 抄：**「亲征 / 交给 AI 自动」双档**——关键仗可亲手，其余交 AI。**不抄**：实时操作、兵种相克表。 |
| **RimWorld** | 叙事者 AI + 工作优先级 + 随机事件，深度在「管理一个自己运转的小社会」 | 三档叙事者 `Cassandra Classic / Phoebe Chillax / Randy Random`（rimworldwiki）控节奏松紧；工作优先级让小人自己干活 | 抄：**叙事者人格 = 国策人格 + 难度档**；**工作优先级 = 托管**（城/军自己运转）。**不抄**：逐居民管理、饥饿/心情/健康全套。 |
| **群星（Stellaris）** | 探索/扩张/科研/外交多线 + 巨型结构长线 | 难度与 AI 侵略性可调；**部门自动化（sector automation）** 把细碎管理交给 AI、随时接管；有新手向导 | 抄：**自动化开关**（日常交 AI，随时接管）、难度与侵略性可调。**不抄**：科技树/飞升组合、舰队配装表。 |
| **帝国时代 2（AoE2）** | 经济—军事节奏（build order）+ 兵种克制 | 官方手册让新手先打 **William Wallace 学习战役**（ageofempires.com 官方「Learn to Play」/ 手册 PDF），一关一小段、边玩边教 | 抄：**战役化剧本做新手关**、一小段一小段教。**不抄**：APM 微操、开局 build order 记忆。 |
| **世界盒子（WorldBox 本家）** | 观察箱 + 工具链 + 世界法则，深度在「世界自己会跑，玩家调速/插手/看结果」 | 零成本神力、调速看文明兴衰（本地 `mechanics-research.md` 结论 1/2：卖的是「可放大的观察箱」） | 抄：**观察箱 + 调速 + 插手**。**不抄**：纯沙盒无目标（我们要策略向，必须有目标与张力）。 |

**补充直接对标：Majesty（王权，2000，间接控制 RTS）**——玩家**不能直接指挥单位**，只能下**悬赏**（「悬赏 200 金打掉那座巢」），英雄自己判断、自己去干、自己回来交账；玩家的角色是**发号施令的君主**而不是操作员。这正是我们要的「**一句话 → AI 替你办**」，而且市场验证过「玩家会为此上瘾」。**抄它对的核心**：只下一句意图 + 奖励/结果反馈；**不抄**：它靠悬赏金币的博弈与单位 AI 的随机性。

### A.2 该抄什么 / 不该抄什么（红线）

**该抄**：难度人格与档位（RimWorld / Civ6）· 自动结算双档（全战）· 事件叙事（CK3）· 自动化开关（Stellaris）· 机会显性化 · 观察箱调速 · **间接控制（Majesty）**。

**不该抄**：❌ 科技树 + 政策卡矩阵 · ❌ 逐居民微观管理 · ❌ 实时 APM / 兵种克制表 · ❌ 多资源长链条（我们只有粮/兵/声望/幸福/科技）· ❌ 最优 build order 的做题感 · ❌ 任何「先填表再行动」的界面。

---

## B. 模糊指令 → AI 精确执行：一套严格的「思维范式」（重点）

### B.1 设计立场（先否掉一个方向）

- **玩家永远只说一句人话**（或拍一张照 / 圈一片地）。不点逐条审批、不看奏折列表、不填表单。
- **AI 内部消化复杂性**：玩家说的「模糊/不准确」是常态，不是错误——AI 负责把它变成准确的游戏行动。
- **玩家只看结果**，偶尔补一句微调（「先别打北边」）。
- 「批奏折」这套**已废弃**：它把复杂性推回给玩家，就是上班感。

### B.2 五段管线（这条流水线就是「思维范式」的骨架）

玩家一句话 → `OrderInterpreter`（新增编排层，纯 Java，可单测）→ 逐段产出结构化中间结果 → 落到现有 8 工具 / god actions → 回报。

```
① 意图解析 Intent  → ② 目标定位 Locate → ③ 行动规划 Plan → ④ 执行 Execute → ⑤ 回报 Report
        ↑______________________ 失败/被拒 → 重规划或问一句 ______________________|
```

**① 意图解析（玩家说了什么）**
- 输入：玩家原话（可带拍照取景 / 当前选中 / 光标位置）。
- 产出：`{动作类型, 目标指称, 约束, 期望}`。动作类型**只能**落在既有能力域：
  - 军事 `order_army`（攻/守/驻）、内政 `set_city_policy`（征兵/扩张/守城）、外交 `send_mail`（宣战/求和/结盟/附庸/威胁）、侦察 `query_world`/`query_polity`、临时:`list_alliances`。
  - `settle` 建城 / `sculpt.*` 地形 / `disaster.*` 仍在 `GodActionKind`（属个人面板动作）——见 B.8 缺口。
- 约束：`when_day` / `when_troops`（现成的 `PendingOrders` 条件），以及「别动某国」「优先保北」这类偏好。
- 模型实现：`LlmPort.parseOrder(text, ctx)`（生产实现走 `YumoAi.chat`，单测塞假实现）；**解析不出动作类型就如实说“没听懂，你是想…吗？”并给 2–3 个可点选项**。

**② 目标定位（是地图上哪块地 / 哪个势力）**
- 产出：`target = {cityId}` 或 `{polityId}` 或 `{cell x,z}` 或 `{area bbox}`。**必须是 snapshot 里真实存在的 id**，不许模型造 id。
- 三路输入，优先级从高到低：
  1. **拍照 / 圈框**（见 B.3）——玩家刚拍的照片取景坐标 `PhotoAim`，或圈出的区域；
  2. **当前选中 / 光标**——`ScreenProjector.pick` 命中的城/军，`ScreenRay.pick` 命中的格；
  3. **文字方位**——「东南那个城」：在 `CityInfo` 里按 `x,z` 相对玩家都城算方向、取最近/最大则选；多个候选就给一句「你是指赤岸城还是青石城？」（见 B.5）。
- 交叉验证：文字方位与拍照 aim 冲突时**以拍照为准**（玩家亲手指的）；仍不确定就问一句。

**③ 行动规划（派兵/建设/外交/调兵，映射到真能力）**
- 先查数（`query_world` / `query_polity`）：目标城 `troops/walls/tier/territoryRadius`、我总兵、缺不缺粮、外交 `Stance`、是否在 `EXPAND_COOLDOWN_DAYS` 冷却内、`WAR_RENOWN_MIN=50` 够不够开战。
- 判断可行性，**不够就分步**：
  - 兵不够 → 先 `set_city_policy(cityIds, muster)` 征兵；或 `order_army(armyId, targetCityId, when_troops=N, ...)` 挂条件待办，等够了自己打。
  - 打不了（停战期 / 关系不够 / 无军队）→ **如实回报「现在打不了，因为…；我建议先…，要不要办？」**，不空放炸弹。
- 产出：动作序列 `[{tool, args}]`，每条都带 `when_day`/`when_troops`（跨日则进 PendingOrders），大动作标记需 `PlanConfirm`。
- 多步长线（「把这片地发展起来」）→ 生成 2–4 步的**计划**并记在编排层，日结时续跑（缺口见 B.8）。

**④ 执行（放进 sim tick / PendingOrders）**
- 立即动作：`Backend` → `AiActionService`（权限/phase 校验）→ `SandboxSim`（现有链路不变）。
- 跨日动作：`PendingOrders`（`when_day` / `when_troops`），日结触发，城易主/被毁自动撤单。
- 大动作（宣战 / 背叛）：走现成 `PlanConfirm` 计划卡，**只问一次**，玩家一句「准」即执行。
- 失败：把服务端拒绝原因（文字）交回 AI → 走 ⑤ 的「重规划」。

**⑤ 回报（人话告诉玩家做成了什么）**
- 成功：「办妥了——东南的赤岸城拿下了，损兵 20、缴粮 300；回头让北城补兵。」
- 进行中：「兵还差 40，我先在北城征兵，约 4 天后开打。」
- 失败：「打不了：这城兵 200、墙 3 级，我们才 90。要不要先跟东邻结盟再动手？」
- 全程**玩家不点任何按钮**——需要选择时才给 2–3 个可点选项（这一步也不是必须的，回复一句话即可）。

### B.3 目标定位的关键机制：拍照 / 截图 / 圈区 → 世界坐标

**现状（已具备，可直接用）**
- **拍照轮**：`yumoai` 把玩家刚拍的截图当图片输入（`ChatTurn.isPhoto()`），同时 `WorldInfoSource.aimForPhoto()` 取景坐标、`WorldInfo.text(photo)` 把取景写成一行给她。
- **取点四级**（`WorldInfo.pickAim`，纯函数、可单测）：近景真方块 `PhotoAim.block(x,y,z)` > 屏幕射线打到的沙盘平面 `PhotoAim.flat(x,y,z)` > 光标指着的城/军队所在格 > 都没有就 `PhotoAim.none()`（**绝不拿 (0,0) 兜底**——(0,0) 是真实一格）。
- **非拍照轮也记得**：`WorldInfoSource.lastAim` 保存「最近一次拍照对准」，普通轮的 `WorldInfo.aimText` 会带上它——所以**拍完照再补一句「打它」也定位得到**。
- **屏幕 → 世界**：`ScreenRay.pick(camera, mouseX, mouseY, height)` 打到沙盘格 `[x,z]`；`ScreenProjector.pick(candidates, mouseX, mouseY, maxPixels)` 命中城/军。

**要加的机制（明确指认，别含糊）**
1. **「拍哪儿打哪儿」**：玩家拍照时若光标/画面中心落在一座城（`ScreenProjector.pick` 命中 `Candidate`），该轮的 `WorldInfo` 就把「画面中央这座城是 #id 赤岸城」写进上下文（现在只写取景坐标，缺这一句）→ 模型不必「猜」图上那座城是哪座。
2. **圈一片地 → 区域目标**：玩家拖一个矩形框（或抹一笔），把两角用 `ScreenRay.pick` 反投影成世界格 → 生成 `area = {x0,z0,x1,z1}` 写进该轮上下文，作为「目标指称」的 `area`。→ 支撑「把**这片**地发展起来」「这一片都征兵」。
3. **取景点只有坐标没有「是谁」的补全**：`PhotoAim` 现在只有 x/z → 编排层加一个纯函数 `whoAt(snapshot, x, z)`：落在某城 `territoryRadius` 内 → 报城名 + 归属国；否则报「无主格 / 水面 / 山」。**这是让「打它」能落到具体 `cityId` 的那一步。**

**定位优先级（写死，免得模型乱猜）**：圈框/拍照 aim > 当前选中 > 文字方位。冲突以玩家亲手指的为准；两张证据都不确定 → 一句话反问（见 B.5）。

### B.4 两个完整走查（照着做就能落地）

**例 1：玩家说「我要打下东南那个城」**
1. **解析**：动作=军事攻占（`order_army`），目标指称=「东南那个城」，约束=无。
2. **定位**：从玩家都城 (x0,z0) 算方向，在 `CityInfo` 里筛「东南象限」的**敌国城**最近者 → 目标 `cityId=12 赤岸城`（若正巧刚拍过照，aim 命中的也是它，交叉验证通过）。
3. **规划**：`query_world` 查城 12：`troops=80, walls=1, tier=2`；我方可用 `ArmyInfo` 3 支共 150，且 `renown≥WAR_RENOWN_MIN`、关系为和平/紧张 → 可行。→ 下达 `order_army(armyId=7, targetCityId=12)`。
4. **执行**：走 AiActionService；城若远，先 `order_army(7, 12, when_troops=...)` 或先 `set_city_policy(muster)` 补兵再打。
5. **回报**：「收到，东南是赤岸城（兵力 80、墙 1 级）。我的兵 150，稳。已让第 7 军出发，大约 3 天到。」→ 3 天后：「赤岸城拿下了，损兵 20，缴粮 300。」

**例 2：玩家说「帮我把这片地发展起来」**（圈了一片地 / 拍了一张图）
1. **解析**：动作=发展（`settle` 建城 + `set_city_policy`），目标指称=「这片地」→ `area`。
2. **定位**：`area` 内的世界格 → 查 `terrainFoodYield(height)` / 是否可建城 → 挑出最高分的候选点 2 处。
3. **规划**：`settle` 建城 → `set_city_policy(cityIds, expand)`（扩张优先）；若粮不足 → 先说「现在粮不够，要先…」。
4. **执行**：settle 属 god action（见 B.8 缺口：要开给 AI 或走 GodActionService 通道）；城策走现成 `set_city_policy`。
5. **回报**：「在这片地北头建了 1 座城，已设扩张，大约 20 天会往外推一圈。」

### B.5 什么时候才「问」玩家（不是审批，是一次澄清）

**只有两种情况会打断你**：
1. **定位有歧义**：两个候选城 → 「你是指赤岸城还是青石城？」（`[赤岸城] [青石城] [都不是]`，点一下或回句话都行）。
2. **大动作**：宣战 / 背叛 → `PlanConfirm` 计划卡（现有机制），**只问一次**，问完绝不再追。

**以下一律不问**：征兵、调兵、改城策、扩张、外交例行回信、小灾重建、守城——全部 AI 直接办，事后一句回报。**没有待批列表、没有「下一步」按钮、没有第二条确认。**

**微调**：玩家追一句「别打东边了，先守北边」→ AI 重新规划（在编排层记下偏好，本轮与后续都照它）。

### B.6 与现有 AI 面板 / 参谋 / 个人面板的衔接（复用，不另起炉灶）

- **入口就是现有 V 键聊天**（`AdvisorClient`）——不新开第二个聊天框。
- **上下文层**：直接复用 `AdvisorContext.build`（phase、城、军、关系、最近事件）；拍照轮的上文由 `WorldInfo` 提供（见 B.3）。
- **执行层**：复用 8 个工具；新增的只是**编排层**（`OrderInterpreter`）——不新增执行后门。
- **两种节奏**：需点头 → `PlanConfirm`；需等待 → `PendingOrders`。
- **精确入口**：复用 `GodPanel` + `god.html` 做「王权」抽屉（地形/建城/天灾/视角）+ 外交/军令；**主界面不再以它为主**（见 C.3）。
- **事件样式**：复用 `EventLogPanel` 的事件流（世界回应也走它）。
- **UI 规范**：配色只用 `docs/ui/design-language.md` 的 `--wb-color-*` token，不新增字面色值；点击目标 ≥24×24、字号/状态可见性按规范。

### B.7 与 AI core mod（yumoai）的低耦合边界

**定位**：聊天/LLM 面板就是 AI core mod —— `com.yumo233:yumoai`（本仓 `build.gradle` 依赖 1.2.0，自带 AUI 渲染），**是我们自己的模组**。它是「引擎 + 面板」，我们是「玩法」。两者靠**接口 / 事件 / 消息**咬合：**不把玩法塞进面板，也不让面板反向依赖 sim/gameplay 内部类型。**

**① 依赖方向（单向，铁律）**
- `worldbox` 依赖 `yumoai`（`implementation`）；**反向零依赖**：yumoai 产物里不出现任何 `com.yumo233.worldbox.*` 类型。它只对外给四个口子：`ApiTool`（模型可调工具）、`ContextSource`（每轮拼提示词）、`ApiPlan` / `PlanConfirmHandler`（计划确认）、`ApiToolObserver`（工具调用观测）。
- 现有代码已经这么走：`AdvisorTools` 只**声明** `ApiTool` 并转发给 `Backend` 接口；`AdvisorToolSync` 把「挂/摘工具」抽成 `ToolSink`（生产实现才调 `YumoAi.registerTool`）；`AdvisorContext.build` 输入纯 `SimSnapshot`、输出纯文本。**新增的编排层不许打破。**
- 反过来：`sim/`、`god/` 包**一行都不许 import `com.yumo233.yumoai.*`**。玩法不认识 LLM；想调模型只能经 `LlmPort`（见 ③）。

**② 数据怎么流（两条向下环，在 `Backend` 合流）**
- **上行（世界 → 模型）**：`SandboxSim` → `SimSnapshot` → `AdvisorContext.build()`（纯函数产文本）→ `ContextSource` → yumoai 拼进提示词；拍照轮另加 `PhotoAim` / 框选 `area`。
- **下行（模型 → 世界）**：模型 → `ApiTool` → `Backend` 实现 → `AiActionPayload` 网络包 → 服务端 `AiActionService` → `SandboxSim`。
- **下行人入口（人 → 世界）**：个人面板 / 快捷按钮 → `EmperorCommand`（纯 record：`kind`+参数）→ 同一个 `Backend` → 同一个 `AiActionService`。
- 关键：**「人说」和「AI 说」走同一套执行与校验**，绝不出现面板一条后门、模型一条后门。

**③ 编排层是唯一交汇点（新增的只有这一层）**
- 新增 `OrderInterpreter`（名字示意）：**只依赖纯数据和接口**——读 `SimSnapshot` / `SimEvent`，产出 `Order`（`{action, target, whenDay, whenTroops}`，纯 record）与 `EmperorCommand`，由它去调 `Backend`。
- 它**不 import** `com.yumo233.yumoai.*`；需要模型解析/措辞时，经 `LlmPort`（`parseOrder(text, ctx)` / `polish(text)`）反转依赖，生产实现才在 advisor 侧接 `YumoAi.chat`，单测塞假实现。
- 面板、世界回应句、战略图层是 **gameplay 侧自己的 UI**，只订阅 `Order` / 事件、只发 `EmperorCommand`；它们看不到 `YumoAi` 这个类名。

**④ 失败降级（AI 不可用时，玩家照样能玩）**
- **规则优先**：定位与可行性判断（方位/最近城、兵力对比、粮够不够）**全部可由规则算**（读 snapshot 的数值阈值），LLM 只负责「把玩家一句话解析成 Order」和「把结果说得像人话」。模型离线/超时/额度用尽 → **关掉自然语言入口的解析，直接给 2–3 个可点选项让玩家指认** + 规则照算；精确面板与快捷按钮**完全不经过 LLM**。
- **状态可见**：`YumoAi.isBusy()`、超时、无工具回执 → 面板一行状态（「参谋暂时联系不上，先用按钮指挥」），**不许静默装作 AI 说了话**（沿用 `PlanConfirm` 的「不骗人」原则）。
- **降级分级**：`AI 在线` → 一句话直接办；`AI 慢/忙` → 提示忙、改用按钮；`AI 不可用` → 纯面板 + 规则托管，功能不缺，只是少「说人话」。
- **单步不可回退**：任何 AI 发出的动作都留日志，玩家可复盘（复用事件日志）。

**⑤ 守边界的验收（可加静态门禁）**
- `grep -r "com.yumo233.yumoai" src/main/java/com/yumo233/worldbox/{sim,god}` **零命中**。
- 编排层单测**不加载 Minecraft / yumoai** 即可跑（纯 record + 假 `Backend` + 假 `LlmPort`），与 `AdvisorToolSync` / `PlanConfirm` 同一种「纯 Java 可单测」待遇。

### B.8 落不到的缺口（写清楚，不假装有）

| 缺口 | 现状 | 需要的改动 | 放在哪期 |
|---|---|---|---|
| **区域框选 → 世界坐标** | 只有单点 `PhotoAim` / `ScreenRay.pick` | 两角反投影成 bbox 的 `area` + 圈选 UI | Phase 5 |
| **「画面中央那座城是谁」** | 拍照轮只给取景坐标，没写城名 | 在 `WorldInfo` 补一句 `whoAt(snapshot, x, z)` 结果 | Phase 1 |
| **建城 `settle` 不在 8 工具里** | 属 `GodActionKind`（god action） | 要么给 AI 开一个 `settle` 工具（走同样权限校验），要么编排层走 `GodActionService` 通道；**先做前者里最窄的一条** | Phase 5 或 Phase 4 |
| **「征多少天兵」没有直接工具** | `set_city_policy(muster)` 只是切城策，不是定量征兵 | 回报说清「已把 X 城改成征兵」，不谎报「征了 40 兵」 | Phase 1 如实措辞 |
| **跨日多步计划状态机** | `PendingOrders` 只挂**单个**条件动作（when_day/when_troops） | 需要「计划」概念：日结续跑下一步（2–4 步） | Phase 5（长线指令） |
| **多军协同打一城** | `order_army(armyId, targetCityId)` 一次一支军 | 编排层循环发多条 `order_army`（可做，纯编排） | Phase 1 可做 |
| **「东南那个城」的方位词能力** | 没有现成方位解析 | 纯函数：按 `x,z` 相对玩家都城算象限+最近，可单测 | Phase 1 |
| 拍照轮模型读坐标的稳定性 / 成本 | 需实测（模型看图+坐标） | Phase 1 验收要量：定位正确率、延迟 | Phase 1 |

---

## C. 君主代入感：消除「神明隔阂」

### C.1 诊断：为什么策略游戏让人觉得自己是「神」而不是「君主」

| 隔阂来源 | 常见策略游戏的样子 | 结果 |
|---|---|---|
| **身份真空** | 你不在世界里——你不是任何人的谁，没有人对你说话 | 你只是光标 |
| **全知全能** | 看到全图、随手改地形、随时降灾（我们的上帝面板就是这样） | 这是「神的手」 |
| **世界不回应** | 你做的事只改数字，没人有意见、没人感谢、没人恨你 | 世界是哑的 → 下棋感 |

所以才有「我在下棋/玩玩具」而不是「我在治理王国」的感觉。**这三条要逐条拆掉**——但**不靠信息遮蔽**（见 0.1：不做战争迷雾）。

### C.2 目标代入感

玩家是**一个真实君主在治理一个王国**——西方国王（King / Your Majesty）或东方帝王（陛下 / 朕）都行，开局选一次皮肤。要的感觉是：**有人对我说话、有人靠我活着、我的决定会被记住。**

### C.3 四条可实施机制（都不加操作负担）

**① 君主身份 + 王座（把「神的手」收起来）**
- 开局给一个身份：国号、年号（如「承平元年」）、称号、都城（`Polity.capitalCityId`）。
- 个人面板顶栏＝**王座**：国号 + 在位天数 + **三样**东西：兵、粮、民心。
- 上帝工具条（`GodActionKind` 那套）**收进「王权」抽屉**，不再占主界面——这一下就把「神感」换成「君感」。
- 落地：纯客户端呈现 + 一点纯数据（国号/年号字符串、在位天数 = `day - 开局day`）；零新 sim 逻辑。称号/国王名可用现有关键个体或居民名牌。
- 玩家要管：**0**。

**② 世界用「人话」对君主说话（世界回应，不是奏折）**
- 你的每个决定会被写成**人的反应**，不是数值提示：
  - 加税/征兵 → 民心降 → 第 3 天一句「西城百姓怨声渐起，市集冷清」；
  - 打胜仗 → 民心/声望涨 → 一句「边城百姓自发放灯，城门口的人喊着你的年号」；
  - 邻国来信（`MailType`）→ 以使节口吻一句「东邻派使臣来，说要么结盟要么翻脸」。
- 落地：复用 `SimEventKind` / `EventLogPanel` / `MailType` / `City.happiness`、`Polity.renown` 的变化；新增**规则驱动反应句模板**（事件类型 + 数值方向 + 城名填句），LLM 只做可选润色。
- **关键：一次只来 0~1 句，不要你「批」**——和「批奏折」的区别就在这：它是世界对你说的话，不是等你干活的清单。
- 玩家要管：**0**（读一句，想回应就一句话）。

**③ 仪式感的节点（加冕 / 改元 / 战报）**
- 开局一场**加冕**（3 秒：王座、王冠、国号落印 + 一句「承平元年，你即位」）——这是「我当上君主了」的第一印象。
- 每胜一场战役一份**战报**（出征与归家的兵对比，`ArmyInfo.strength` 变化）——这是「我在治理一个王国」的证据。
- 多年之后一段**史官实录**一行（「承平十二年，北原三城归附」），用 `SimEventKind` 的历史生成。
- 落地：客户端演出（`client/ui/` 已有面板与 `panel.html` 动画），纯表现层，不改 sim。
- 玩家要管：**0**。

**④ 君臣关系（最便宜、最有效的一条）**
- 同一个 `AdvisorClient`，把「参谋」的措辞换成**臣属**：「臣以为」「陛下」；玩家称「陛下」。
- 落地：改 system prompt 的措辞层 + 面板标题，**零逻辑改动**；可选「东/西」两套称谓皮肤。
- 玩家要管：**0**。

**整合主线**：玩家以**君主**身份下一句模糊命令（B 节管线）→ AI 以**臣属/幕僚**身份去办 → 世界以**王国**的方式回应（本节）。**身份给意义，指令管线给操作，博弈地理（D）给张力**——三者是一条线。

### C.4 复杂度下限（可量化，验收照这个量）

| 指标 | 上限 |
|---|---|
| 常驻常看数字 | **≤3**：兵、粮、民心 |
| 屏幕常驻信息块 | **≤4**：王座栏、地图、一句世界回应、输入框 |
| 一次决策的操作 | **≤1 句话 / 1 次点击**；不需要第二步确认（大动作问 1 次） |
| 5 分钟上手 | 不看说明也能玩（第一句提示是「陛下，说句话就行」+ 3 条可点的示例） |
| 新增专有名词 | **≤5 个**（兵、粮、民心、声望、年号）；其余全用日常汉语 |
| 玩家永远不需要 | 批列表、维护队列、背阈值、记公式、读表格 |

### C.5 我们不做什么（红线，别再绕回来）
- ❌ **不做战争迷雾、不做视野遮蔽、不做「看不到对面在干什么」**——玩家必须能看见对手的行动与发展；联机时能互相看、互相比较，这是乐趣来源；对手国家有事你也该知道。
- ❌ 不做情报延迟 / 情报偏差 / 有限全知。
- ❌ 不把敌方兵力写成「大约多少」——直接给数字、直接说能不能赢。
- 唯一允许的克制信息差：**对方具体资源库存（如粮仓余量）不必逐项公开**——但不影响你看懂它在做什么、往哪发展。
- ❌ 不做批奏折 / 待办审批列表（见 B.1）。
- ❌ 不做科技树、兵种克制表、逐居民微观管理。

---

## D. 博弈与因地制宜设计

### D.1 抢占先机（三路先手，全部公开可见——不做雾）

1. **扩张先手**：无主肥地，谁先 `settle`/`expand` 谁得。`EXPAND_COOLDOWN_DAYS=200` 是自动分城的基础冷却，实际按城策、国策与难度计算；AI 按国策盯着空地并报「北原那片还没人占」。
2. **战机窗口（急报倒计时）**：敌城 `walls` 低 / `troops` 少 / 刚战损时，来一张**急报**，倒计时取 `WAR_PREP_DAYS`（3–7 天）或数天。**早打 = 少伤亡 + 拿城 + 回补声望；晚打 = 对方补墙、援军到。** 你能看见对手在补墙（这就是「看得到对面在干嘛」的乐趣）。
3. **外交先手**：弱国将被吞并 / 结盟时，急报「X 或于数日内附庸于 Y」。玩家抢先用更优条件附庸 / 结盟——`VASSAL_STRENGTH_RATIO=0.5`（对方兵力≤我方一半才可提附庸）。

**先手怎么体现（不是喊口号）**：拿城后 `territoryRadius` 随 `tier` 前推，纵深远了；首胜给声望（`WAR_RENOWN_MIN=50` 是开战门槛，胜利回补形成正循环）；战场被推到对方腹地，下一波边线更有利。

### D.2 优势地域（让「这地方值得夺」一眼看懂）
- **已有可挂的独特价值**：`terrainFoodYield(height)`（粮产）、水/山不可通行（天然屏障）、`City.tier`→`territoryRadius`（疆域）、`walls`→`WALL_DEFENSE_BONUS=0.3`（城防）、`marchSpeed`（投送速度）。
- **战略图层**（新增 overlay，复用 `maplayer.html` / `MapLayerOverlay`）：粮产热力、前线接壤、隘口、都城、可夺性价比（收益/成本）。
- **每个支点在图上给一枚徽章 + 悬停一句人话**（例：「良田：拿下降全国粮 +X%」），不点开明细也能看懂。
- **AI 在「定位」环节就用得上这张表**：玩家说「打哪儿好」→ AI 直接报「东南赤岸城是良田、守军 80，最值；要打就说一声」。

### D.3 五个战略支点点子（每个：玩家看到什么 / 怎么决策 / AI 如何参与）

**支点 1 · 天府粮仓（高产连片平原）**
- 玩家看到：overlay 上一片绿热力 + 徽章「占全国粮 X%」。
- 怎么决策：先取粮仓（滚雪球）还是先固边防（稳）？
- AI 参与：报「北原三城连片肥力最高」，给行军计划，或挂条件待办「等兵≥N 再取」。

**支点 2 · 一夫当关（山地/窄地峡隘口）**
- 玩家看到：隘口徽章 + 「敌军必经此口」。
- 怎么决策：派军扼守，还是抢先占关？
- AI 参与：按「固守」国策自动驻军；敌在该口集结时主动报一句。

**支点 3 · 渡口 / 海岸桥头堡（水隔两岸）**
- 玩家看到：渡口徽章 + 「控制后可快速增援」。
- 怎么决策：抢登陆点，还是绕行？
- AI 参与：报「敌在对岸集结」提前备兵；拿下后自动把增援路线改走此口。

**支点 4 · 斩首都城（敌 `capitalCityId`）**
- 玩家看到：都城徽章 + 「陷落则全国动荡」。
- 怎么决策：是否倾国一搏？佯攻正面、主力偷袭？
- AI 参与：分兵建议、直接给结论（「能赢 / 悬 / 难」不藏数字）；玩家选「你看着办」→ AI 按评估办。

**支点 5 · 合纵连横（弱国将被吞并）**
- 玩家看到：该国实力条 + 「数日内或被他国附庸」。
- 怎么决策：抢先附庸 / 结盟 / 坐视？
- AI 参与：用 `draft_mail` 出谈判草稿（条件、措辞），玩家点一下即可发；或直接一句话「那你去谈」。

**（备选支点 6 · 飞地富城）** 高肥力但孤悬，易攻难守，考验补给线——给爱冒险的玩家一个高风险高回报选项。

---

## E. 合家欢难度曲线（围绕「一句话 → AI 办成」的爽感）

### E.1 默认档：AI 兜底多少（「保姆」到什么程度）
- **一句话就能成事**：你说「打下东南那个城」，AI 直接查、直接算、直接调兵、直接回报——**中间不需要你点任何东西**。
- **三类托管默认全开**：内政维持（粮少转守/兵少转征）、军事守备、外交例行回信。**你一句话不说，国家也在转。**
- **只有两种情况会问你**：定位有歧义（问一句候选项）、大动作（宣战/背叛，`PlanConfirm` 一次）。
- **数字直接给**（不做遮蔽式模糊）：兵 150 打 80，就直说「稳」。
- **难度档**：太平 / 争雄 / 乱世（对手侵略性、扩张速度、备战天数可调）；默认最软档。
- **目标**：进游戏 5 分钟不点，能看到国家自己在转；说一句话 → 5 分钟内看到那句话变成一场仗。

### E.2 进阶层（想深挖时逐层打开）
- **关托管**：手动城策 / 调兵 / 逐城运营。
- **亲征**：关键仗自己打（默认自动结算）。
- **难度档更硬**：争雄 / 乱世。
- **国策人格**：仁君 / 霸主 / 守成 / 外交家（决定 AI 自动策略的倾向与说话风格）。
- **看过程**：「参谋日志」可开，能看 AI 每一步查了什么、为什么这么判（默认不看）。
- **史官模式**：只观战 + 图表 + 成就。

### E.3 「像上班」的坑 & 避法

| 坑 | 表现 | 避法 |
|---|---|---|
| **审批流 / 奏折列表** | 每条都要你点「准/驳」 | **绝不做**；玩家只说一句，AI 直接办（B.1）。 |
| 信息过载 | 满屏数字、一堆待办 | 王座栏只 3 个数字；世界回应一次 0~1 句；细节想看再点开。 |
| 微操负担 | 每城每军都要手动 | 默认托管 + 批量城策 + 一句话代替逐城（`set_city_policy` 接受 cityIds 列表）。 |
| 数值背诵 | 要记阈值/公式 | 人话结论（「要断粮了」「这仗能赢」），AI 帮算。 |
| 等待空转 | 等兵攒够干瞪眼 | 条件待办（`when_troops`）+ 加速档 + 跳年。 |
| 选择瘫痪 | 选项太多不敢点 | 回答只给 1 个推荐 + 至多 2 个备选；默认高亮推荐。 |
| 一次失误全崩 | 惩罚过重 | 合家欢档兜底 + 灾害可挽回 + `sculpt` 撤销 + 存档。 |

---

## F. 分阶段实施建议（先做出「一句话 → AI 办成」的核心循环）

### Phase 1 · 模糊指令 → AI 执行 的最小闭环 + 拍照定位（唯一能 5 分钟演示的）
- **改哪些系统**：
  - 新增 `OrderInterpreter`（纯 Java、假 `LlmPort` 可单测）：`parseOrder` → `Intent` → `Locate` → `Plan` → 调现成 `Backend`。
  - 定位三路的第一版：**文字方位**（按 `x,z` 相对都城算象限）+ **当前选中**（`ScreenProjector.pick`）+ **拍照 aim**（`PhotoAim`），再加 `whoAt(snapshot, x, z)` 补「这坐标是哪座城」。
  - 执行复用 8 工具（`order_army` / `set_city_policy`）+ `PendingOrders`（when_troops/when_day）+ `PlanConfirm`（宣战/背叛）。
  - 回报：一句人话 + 「已做的动作」一行（供复盘）；**不做任何按钮列表**。
- **验收怎么看（演示路径）**：进游戏说一句「我要打下东南那个城」→ ① AI 报「是赤岸城」；② 兵够→ `order_army` 出发；③ 兵不够→ 先 `set_city_policy(muster)` 或 `order_army(..., when_troops=N)` 并把「还差多少、几天后打」说清；④ 打下来回一句战报。拍一张对准它的照 → 说「打它」→ 定位到同一座城。**全程玩家只打一句话**。
- **风险**：模型定位飘 → **硬约束**：`target` 只能取 snapshot 里真实 id（不许造）；不确定就反问（B.5）。延迟 → 先回一句「收到，我看看」再算；单次只 1 轮规划。成本 → 只在玩家说话时调用，不轮询。

### Phase 2 · 君主身份 / 王座 / 世界回应（代入感，几乎零 sim 风险）
- **改哪些系统**：王座顶栏（国号/年号/在位天数/兵粮民心）、加冕与战报演出、规则驱动反应句模板（读 `SimEventKind`/`happiness`/`renown`）、参谋 system prompt 换「臣属」措辞。
- **验收怎么看**：开局 3 秒加冕；做一件好事/坏事，3 天内看到世界一句人话反应；`grep` 确认反应句模板不依赖 LLM 也能出。
- **风险**：反应句写得太密 → **硬限制每 N 天最多 1 句**；措辞别变「提示卡」（不许带按钮）。

### Phase 3 · 战略图层 + 急报先机（「哪块地值得打」）
- **改哪些系统**：`MapLayerOverlay` 新图层（粮热力/前线/隘口/都城/性价比）+ 徽章；急报扫描器（弱城 / 无主肥地 / 临盟）+ 倒计时。AI 在定位环节引用「战略价值」。
- **验收怎么看**：overlay 一眼看出 ≥3 个值得夺的点；急报窗口内打比晚打省兵（可测）。
- **风险**：overlay 性能/遮挡 → 复用 maplayer 分层；急报刷屏 → 每 N 天最多 1 条 + 价值阈值。

### Phase 4 · 地理支点深化 + 难度档 + 国策人格
- **已落地（sim）**：
  - **隘口**：可建城格在横向或纵向被两侧不可建地形夹住时算作隘口；建城、读档时判定，战斗结算时守方防御 ×1.5。
  - **都城陷落**：旧主其余各城幸福一次性 -15，另发一条 `CAPITAL_FALL` 日志事件；都城迁往旧主剩余城市之一，无城则清空。
  - **难度**：`DiplomacyOffice.difficulty` 为太平 / 争雄 / 乱世（0 / 1 / 2，默认太平）。AI 开战兵力门槛与自动分城冷却分别乘 1 / 0.75 / 0.5；外交宣战备战期减 0 / 1 / 2 天（限制在 3–7 天，默认规则值下为 5 / 4 / 3 天）。
  - **国策**：`Polity.doctrine` 默认仁君。霸主降低开战门槛、加快分城；守成提高开战门槛、放慢分城；外交家提高开战门槛、降低 AI 结盟声望门槛。非仁君国策给外交宣战公告加对应前缀。
- **验收怎么看**：`Phase4DepthGameTest` 覆盖隘口战损、都城陷落级联、三档难度的备战期与 AI 紧张判定、分城节奏及国策差异。难度和国策在 sim 层设置，不包含游戏内切换入口；隘口与都城的图层展示仍归 Phase 3。
- **风险**：动 sim 战斗/地形数值 → 回归风险，**必须 GameTest 钉死数值**（本机禁起 JVM，走云端 workflow）。

### Phase 5（可选）· 圈选区域 + 长线多步计划 + 史官/成就
- **改哪些系统**：矩形/笔划圈选 → `area`（`ScreenRay.pick` 两角反投影）；跨日计划状态机（`PendingOrders` 之上加「计划」续跑）；`settle` 等 god action 开成 AI 工具；史官模式与成就钩子。
- **验收怎么看**：圈一片地说「把这片地发展起来」→ AI 自动建城 + 设扩张；一句长线指令能跨多天把 2–4 步办完。
- **风险**：低到中；计划状态机是唯一有状态的新东西，要可单测、可中断/撤销。

**排序理由**：Phase 1 独自就能演示「我说一句，它真办了」这个爽点，且**几乎全在客户端/编排层、不动 sim 数值、回归风险最低**；Phase 2 几乎零成本换来「君主感」；Phase 3 给张力；Phase 4–5 才是深度。

---

## G. 推荐（我的判断）

1. **先做 Phase 1**，把它做成产品的第一印象：**进游戏就能说一句「打下东南那个城」，然后它真去打了**。
2. 三件必须同时到位的「爽点」：**一句模糊话被听懂**（能力感）、**AI 自己去研究 + 去办**（省心感）、**回来用一句人话交代**（信任感）。少一件，君主感就不成立。
3. **把「君主代入感」放进 Phase 2 且只花很小的工**：王座顶栏 + 加冕 3 秒 + 世界一句回应 + 臣属称谓——这四样几乎零逻辑改动，却把「神明俯视」换成「治理王国」。
4. **明确红线**：不做战争迷雾、不做批奏折/审批列表、不做科技树与克制表。
5. **派工建议**：Phase 1 拆成 3 个可独立派的活——(a) `OrderInterpreter` 纯 Java 单测（假 `LlmPort`）；(b) 定位（`whoAt`/方位/拍照 aim 并线）+ 回报句；(c) 端到端演示脚本（说一句话 → 真 `order_army`）。互不卡。

---

## 附录 A · 现有能力指针（派工前读源码即得）

| 文件 | 用途 |
|---|---|
| `advisor/AdvisorClient.java` | 参谋接线：上下文注册、8 工具注册、`submit_plan` 监听 |
| `advisor/AdvisorContext.java` | 局势文本组装（上游数据源） |
| `advisor/AdvisorTools.java` | 8 个 AI 工具 + `Backend` 接口（**编排层就挂在这个接口上**） |
| `advisor/PlanConfirm.java` | 宣战/背叛计划确认 |
| `advisor/PendingOrders.java` | 条件待办（when_day / when_troops） |
| `advisor/AiActionService.java` | AI 动作的服务端校验与执行 |
| `god/GodActionKind.java` / `GodActionService.java` / `OrderService.java` / `GodPermissions.java` | 个人面板动作、军令、权限 |
| `sim/CityPolicy.java` / `Stance.java` / `MailType.java` / `SimEventKind.java` | 城策、关系、信件、事件枚举 |
| `sim/SimRules.java` | 全部关键数值常量 |
| `sim/SimSnapshot` | `CityInfo` / `ArmyInfo` / `PolityInfo`（定位与可行性判断的数据源） |
| `client/chat/WorldInfo.java` / `WorldInfoSource.java` | **拍照取景坐标、`PhotoAim` 四级取点** |
| `client/ScreenRay.java` / `ScreenProjector.java` | 屏幕点 → 世界格 / 命中城或军 |
| `client/ui/GodPanel.java` + `resources/worldbox/pages/god.html` | 个人面板（将收进「王权」抽屉） |
| `client/ui/EventLogPanel.java` + `pages/eventlog.html` | 事件流样式（世界回应用它） |
| `docs/ui/design-language.md` | UI 配色/字号/动效 token（唯一色彩来源） |

## 附录 B · 参考资料（外部，均为公开可查）
- Civilization VI 难度分档：thegamer.com《What Does Changing The Difficulty Do In Civilization 6?》；pcgamesn《Civ 6 difficulty settings explained》。
- Crusader Kings III 新手引导：Paradox Interactive 新闻稿《Crusader Kings III Welcomes New Players with New Introductions》(2024-04-03)；Tom's Guide 评述。
- RimWorld 叙事者：rimworldwiki.com《AI Storytellers》。
- Total War 自动结算：Steam 社区《Total War: WARHAMMER III》难度讨论。
- Stellaris 自动化与新手向导：Paradox 论坛 / gamerofpassion《Stellaris Beginner Guide》。
- Age of Empires II 学习战役：ageofempires.com《Learn to Play》/ 官方手册 PDF（先打 William Wallace）。
- Majesty（间接控制）：Gamasutra / Game Developer 关于「间接控制 / 悬赏机制」的讨论；Metacritic 评价；Steam 页面。
- 本仓已有调研：`docs/reports/mechanics-research.md`、`ai-advisor-wiring.md`、`conditional-orders.md`、`item300-game-pace.md`、`item301-economy.md`、`item302-ending.md`。

> 说明：外部机制引用仅用于对标判断，数值以本仓 `SimRules.java` 为准；本报告不改任何源码。
