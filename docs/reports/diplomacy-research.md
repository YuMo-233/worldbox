# WorldBox 原版外交系统调研（深挖）

> 范围：Steam 正式版 0.51.x（2025-09）为主，向前追到 0.14（2022-05）的外交行为，向后收录 2026-06 已公布未发布的 Dev Update。
> 方法：官方 Steam 更新公告 66 篇全文检索 + 官方 FAQ + Steam 商店 API + 官方功能配图/商店截图 + Wiki 索引片段 + 玩家讨论片段。
> 上一份 `mechanics-research.md` 已确认过「宣战 renown ≥ 50、联盟阴谋 ≥ 60、联盟 3 级 +10% 护甲 / 4 级 +10% 伤害」，本文不重复这些基础事实，只把它们放进完整链条。
> 局限：`*.fandom.com` 本机被 SNI 层阻断，wiki 正文拿不到，凡标 `[Wiki索引]` 的都是搜索引擎索引片段，不是原文；所有估算值标「估」。

## 0. TL;DR（规则 → 我们怎么抄）

1. 原版只有三种真实外交态：**和平（默认）/ 战争（独立实体，有名字、阵营、伤亡）/ 联盟（独立实体，有等级、旗帜）**。没有「紧张」，没有「停战」，没有「附庸」——66 篇官方公告全文检索 `vassal / truce / ceasefire / armistice` 零命中 [D3–D14]。→ 我们的 `TENSION` 是自创的过渡态，`TRUCE`、`VASSAL` 更得自创规则，别指望从原版抄到数值。
2. 宣战 = 王室氏族成员发起 **war plot**，进度条走完才真正开战，世界日志公告 [D6][D7][Wiki索引]。→ `TENSION` 可以保留，但本质应改成「公开的备战进度条」，而不是隐藏的随机倒计时。
3. 开战硬门槛 **renown ≥ 50**；联盟 plot **≥ 60 renown** [D11]。→ 直接抄成国力门槛，专治开局乱打。
4. **没有固定「准备期天数」**。准备期就是 plot 进度（随机、随版本调），plot 完成后军队还得凑到满编 **80%** 才出击 [D3]。→ 多人必须给一个确定的、双方可见的倒计时（建议 3–7 天可配置），原版没有可抄的数字。
5. 和平 = **「结束战争的 plot」（treaty）**，不是无条件停火；敌方没国王、国王有 evil/bloodlust 且兵力更大、敌军还在城里打，都和谈不了 [D3][D12]。→ 和谈要有条件表，不能双方点一下就停。
6. 联盟是独立实体，名字/旗帜/颜色/**等级 1–5**，等级随时间涨：1 级 +5 兵力上限、2 级 +1 塔、3 级 +10% 护甲、4 级 +10% 伤害、5 级 +1 单位等级 [D7]。→ 联盟要做成「实体 + 等级 + 共同参战」，不能只是一个 stance 枚举值。
7. 联盟会作为一方参战；同侧多盟友时，占领的城归「主阵营」（若接壤）[D7]；叛乱时盟友只在好感够时才参战 [D7]。→ 多人里盟友参战规则和占领归属必须显式定义。
8. 攻城结果分**占领 / 毁灭**：只有排外文化屠城毁城，其他文化占领；城里没兵又无法占领时城市直接被摧毁 [D7][D10]。→ 我们至少要有「占领 vs 毁灭」两条分支。
9. 玩家**不能**在王国面板点「宣战 / 结盟 / 停战」；只能通过「plot 编辑器」强制/干预 plot（不可能的先灰掉），或用 Whisper of War / Spite / Friendship 这类神力 [D24][D7][D18]。→ 多人必须补一套玩家对玩家的外交 UI，原版没有可抄的。
10. 战争窗口是**只读列表**：战争名、双方旗帜、时长、伤亡、军队规模、renown，可按 renown/时长/军队/人口排序；联盟卡显示 Age / Level / Warriors / Population / Buildings / Zones [D10][D16]。→ 我们的外交面板照这个字段做，信息密度够且不用交互。
11. **世界日志（world log）**承担公告：开战、plot、历史条目都进日志，可筛选 [D7][D12][D13]。→ 多人用全服公告/聊天复刻，宣战必须有全服可见公告。
12. 原版**没有「只剩一个王国」的胜利界面**；Spite 的全球战争以「只剩该国」为停止条件，说明游戏只是继续跑 [D7]。→ 多人必须自己定胜负条件（最后存活/积分/时限），原版无可抄。

## 1. 关系状态机

原版没有一个叫「关系状态」的枚举，实际由三套东西叠出来：

- **opinion（好感，连续值）**：决定开战/结盟/参战倾向，不是状态。
- **war（战争实体）**：带唯一名字、双方阵营、参战方列表、伤亡、时长、renown。
- **alliance（联盟实体）**：带名字、旗帜、颜色、等级、成员列表。
- **和平**：没有战争、没有联盟时的默认态，没有单独实体。

| 状态 | 进入条件 | 退出条件 | 效果 | 证据 |
|---|---|---|---|---|
| 和平（默认） | 开局；战争结束；联盟解散后 | 开战 plot 完成；被 Spite/Whisper 拖入战争 | 无军事效果；好感照常计算；边境/氏族/物种修正持续影响 | [D3][D7] |
| 战争 | 开战 plot 完成（renown ≥ 50、双方已「相遇」）；神力强行开战；盟友被拖入 | 主阵营被击败；treaty plot 完成；玩家用 Friendship 等干预 | 军队互相进攻、攻城、占领/毁城；累计伤亡与 renown；联盟可作为一方参战 | [D4][D7][D11][D14] |
| 联盟 | 联盟 plot 完成（renown ≥ 60、好感够、小国需边境无其他国家） | 破盟 plot；fractured kingdom 事件；联盟解散 | 成员获得等级加成；共同参战；联盟累计 renown；地图显示联盟旗帜/区域 | [D5][D7][D8][D11] |
| 紧张（TENSION） | **原版不存在** | — | — | [D3–D14] 零命中 |
| 停战（TRUCE） | **原版不存在**；和平 plot 直接结束战争，没有冷却计时器证据 | — | — | [D3–D14] 零命中 |
| 附庸（VASSAL） | **原版不存在**；战败国被灭或直接被占城，没有附庸关系 | — | — | [D3–D14] 零命中；[D20][D21] 是社区 mod/玩家设想 |
| 叛乱/内战（相邻机制） | 城市 loyalty 低到阈值；王国城市数超过统治能力；城市有军队且没在打仗；只能邻村加入；单次不超过全国城市数的 1/3（0.14.1 从 1/2 下调） | 叛乱被镇压；新王国被灭 | 叛城成立新王国，可能与原国开战；盟友按好感决定是否参战 | [D3][D7][D8] |

### 1.1 好感（opinion）的可见修正

官方在 0.21.1 直接给过一串数值 [D8]：

| 因素 | 修正 |
|---|---|
| 同一氏族（clans） | +40（0.21.1 从 +30 上调） |
| 同物种 | +15（从 +5 上调） |
| 不同物种 | −50（从 −20 下调；人类也讨厌 orc） |
| 边境接壤（close borders） | −25（从 −50 上调，即没那么恨） |
| 远离边境（far borders） | +25（从 +35 下调） |
| 远方的土地（无接壤，0.14.0） | +35；同一座岛 +60 |

→ 对我们的意义：原版的「打不打」主要由好感 + 国力 + 距离决定，而不是一个简单的兵力比。我们现在的 `AI_TENSION_TROOP_RATIO=1.4` 只是其中一小块。

## 2. 宣战与战争流程

### 2.1 时间线

```
[条件满足] → [王室成员创建 war plot] → [plot 进度条走完] → [战争实体创建 + 世界日志公告]
→ [双方军队集结到 ≥80% 满编] → [村庄领袖选目标、先拆塔] → [攻城/野战/占领/毁城]
→ [主阵营被击败 或 treaty plot 完成 或 玩家干预] → [战争结束，结算伤亡/时长/renown]
```

### 2.2 每一步的规则

**① 条件**

- renown ≥ 50 才能开新战 [D11]。
- 2026-06 Dev Update：fog of war 影响外交，「王国必须先互相发现才能开战」[D14]。这条**尚未发布**，但方向明确：未探索到的国家不能隔空宣战。
- 好感低、国力差距、国王性格（diplomatic 性格会让世界长期和平）、世界早期地多时不容易开战 [D3]。
- 距离/接壤：远方的土地好感更高；同一座岛好感更高 [D3]。

**② 发起**

- 不是国王拍脑袋，是**王室氏族成员**创建 plot（plan），类型包括：开战、缔约、结盟/破盟、煽动叛乱 [D6]。
- plot 需要时间才「结果」，玩家能在 plots 列表里追踪进度，tooltip 显示完成百分比 [D6][D11]。
- plot 可以被打断：杀掉 plotter 即可 [D6]。
- 0.51.0 把「开战 plot」触发频率调高了 [D13]，说明此前开战偏少。

**③ 开战**

- plot 完成 → 创建 war 实体：唯一名字、对立阵营（sides）、参战方列表 [D4]。
- 世界日志公告开战；小地图用连线和图标显示谁打谁 [D4][Wiki索引]。
- 战争有类型，包括 Spite 引发的全球战争 [D4]。

**④ 出兵**

- 每座城有自己的军队，军队满编的 **80%** 才出击 [D3]。
- 目标不再由国王统一指定，而是**村庄领袖**各自决定打哪 [D3]。
- 带队领袖会先拆塔，才能开始攻城 [D3]。
- 被围攻的城不能补兵（即使还没被占领）[D3]。
- 攻城有占领计时（capture timer）；占领后控制区（zones）以扩散动画展开 [D7][Wiki索引]。

**⑤ 结束**

- 官方定义：主阵营被击败、外交手段解决、或玩家干预 [D4]。
- treaty（结束战争的 plot）存在；0.50.6 修过「plot to end war」相关 soft crash [D12]。
- 和谈的硬条件（0.14.0 原文）[D3]：
  - 国王有 evil 或 bloodlust 特性且兵力更大 → 永不和谈；
  - 敌方王国没有国王 → 不会和谈；
  - 敌军还在敌方城里作战 → 不会触发和平事件。
- Friendship 神力可以**立即**强制和平，没有准备期 [D18]。

**⑥ 结算**

- 战争累计 renown（按战争中发生的事）[D10]；0.51.0 联盟也能从战争拿 renown [D13]。
- 战争时长（duration）和开始时间（age）分开显示；列表可按 renown/时长/军队/人口排序 [D10]。
- 胜方/败方会显示在王国旗帜上 [D11]。

### 2.3 「准备期」到底是什么

- **没有固定天数**。官方从未给出「宣战到出兵 N 天」这类数值。
- 准备期 = plot 进度（随机时长，0.50.1 还「增加了 plot 完成所需进度」[D24]，0.51.0 又调高开战 plot 频率 [D13]）。
- plot 完成后还有第二段准备：军队要凑到 80% 满编才动 [D3]。
- 所以原版的节奏是「**一段不公开的进度条 + 一段军队集结期**」，不是文明那种「宣战 → 固定 N 回合后开打」。
- 对我们的多人设计：这个不透明正是要改的地方——玩家对玩家必须知道「还有几天开打」，否则没法约架/备战。

## 3. 联盟与附庸

### 3.1 联盟怎么形成

- 联盟 = 两个或更多王国组成的互助集团，用来对抗更强国家 [D5][Wiki索引]。
- 通过 **alliance plot** 形成，需要 renown ≥ 60 [D11]。
- 好感是前提；某国过强时，其他国王更愿意结盟一起打它 [D5]。
- 小国加入规则（0.21.1）：小国只能加入「不接壤的联盟」，且自己边境没有其他国家，以减少 border gore [D8]。
- 联盟 plot 创建有超时（0.21.1 加长）[D8]。

### 3.2 等级与效果

官方 0.21.0 原文 [D7]：

| 等级 | 效果 |
|---|---|
| 1 | Max warriors +5（兵力上限 +5） |
| 2 | Tower limit +1（塔上限 +1） |
| 3 | Armor bonus to members 10%（成员护甲 +10%） |
| 4 | Damage bonus to members 10%（成员伤害 +10%） |
| 5 | Max unit level +1（单位等级上限 +1） |

- 升级条件：**联盟存在越久，加成越多** [D7]。具体每级需要多少年，官方没写，未查到。
- 联盟有独立名字生成器、旗帜、地图颜色、区域图层（X 键选择联盟区域）[D7][D9]。
- 联盟统计里有 renown [D11]；0.51.0 起联盟从战争获得 renown [D13]。

### 3.3 共同参战与背叛

- 联盟让文明「联合起来对抗共同敌人」[D7]；联盟会作为战争的一方出现 [D7][D10]。
- 叛乱战争中，盟友**只在好感足够时**才参战（0.21.0 改的，之前无条件参战）[D7]。
- 同一场战争里有多个盟友在同一侧时，占领的城市归「主阵营」（main side），前提是接壤 [D7]。
- 破盟：存在「forming/breaking an alliance」plot [D6]；fractured kingdom 事件会让王国退出联盟 [D11]。
- 联盟会解散：0.21.1 修过「alliances get dissolved right away」的 bug（50% fixed）[D8]。

### 3.4 附庸：原版没有

- 66 篇官方公告里 `vassal` 零命中；所有战败处理都是「城被占 / 国被灭」，没有交税、供兵、自治的附庸关系。
- 社区 mod 在补：Steam Workshop「Diplomacy Overhaul」描述 `adds politics, vassals and warfare to WorldBox that run on their own` [D20]；GameBanana「Manage Kingdom!」提到 `turn the enemy into a vassal` [D20]。
- Reddit「Vassal kingdoms」帖是玩家设想（交税、供兵），不是原版机制 [D21]。
- → 我们如果要做附庸，是纯自创，得自己定：交多少、能不能叛乱、宗主能不能征兵、外交权归谁。

## 4. 玩家可干预的操作清单

原版玩家是「神」，不是「国王」。能做的事：

| 操作 | 怎么做 | 限制 | 证据 |
|---|---|---|---|
| 看战争列表 | 点战争图标/窗口 | 只读，无按钮 | [D10][D16] |
| 看联盟列表/联盟卡 | 联盟窗口、联盟图层 | 只读 | [D7][D16] |
| 看 plots | plots 列表 / 地图 plot 图标 | 只读 + 进度百分比 | [D11][D7] |
| 强制 plot | 「plot 编辑器 / plot 菜单」 | 不可能的条件会灰掉；部分 plot 可强制 | [D24] |
| 强制叛乱 plot | 玩家强制 | 忽略 loyalty 检查 | [D10] |
| Whisper of War | 神力，煽动某国打指定目标 | 需要目标 | [D4] |
| Spite | 神力，让目标国对全世界发动总体战 | 直到只剩该国或被 Friendship 停止 | [D7] |
| Friendship | 神力，把王国从战争中移除/强制和平 | 立即生效，无准备期 | [D7][D18] |
| Rite of Rebellion | 仪式/plot，可让敌方首都叛乱 | 需 plot 完成 | [D13] |
| 杀 plotter | 用任意杀伤力量点掉发起人 | 直接打断 plot | [D6] |
| 外交世界法则 | 世界法则里的 diplomacy 开关（0.51 改名） | 全局 | [D13] |

**不能做的事（重要）**：没有发现任何「在王国面板点宣战 / 结盟 / 停战」的按钮；战争窗口和联盟窗口都是只读统计 [D16]。玩家对外交的直接控制只有「神力 + plot 编辑器 + 杀 plotter」这三类。

→ 对我们的多人版：这是最大的空白。玩家对玩家必须有：宣战按钮、结盟提案、和谈提案、投降、附庸提案，以及接受/拒绝/倒计时。原版一套都没有。

## 5. 界面与通知

### 5.1 战争窗口（Wars）

官方 2023-01-30 配图特写 [D17]（`assets/worldbox-diplomacy/n2023-01-30-wars-6.png`）：

- 标题 `Wars`（橙色），右上角红 X 关闭。
- 每行一场战争：左侧大号阵营旗 + 战争图标（红色愤怒头盔），中间战争名（如 `Screaming Grudge`），右侧对方阵营的小旗（多国/联盟）。
- 下方四个数值 chip：沙漏 = 持续时长；交叉双剑 = 伤亡；盾牌 = 军队规模；铁砧/锤 = 另一项统计（按 Wiki 索引，战争统计里 Duration 和 Instigator 之间还有一项，疑为 renown；**估**）。
- 0.50.4 起：列表元素信息更多、可按 renown/时长/军队/人口排序、结束的战争按结束时间排、窗口 header 重做、新图标 [D10]。
- 0.22.0：数字按优势方着色 [D9]。
- 0.50.5：死亡/离开的王国也显示旗帜；胜败方显示在王国旗帜上 [D11]。

### 5.2 联盟窗口（Alliance）

官方 2023-02-09 配图 [D17]（`assets/worldbox-diplomacy/n2023-02-09-alliances-3.png`）：

- 标题 `Alliance`，副标题联盟名（`Alliance of Strong`）。
- 描述行（如 `Mind of stone`）。
- 两列字段：`Age 74`、`Level 5`、`Warriors 813`、`Population 1733`、`Warlord 13`（字段名辨识度一般，**估**为军事相关）、`Buildings 484`、`Zones 1704`。
- 地图上联盟成员城/旗为粉紫色，联盟旗带小徽章；联盟区域可单独开图层 [D7]。

### 5.3 Plots 窗口

- 列出进行中的 plot（开战、缔约、结盟/破盟、叛乱等），tooltip 显示完成百分比 [D11]。
- 0.50.6：「counters won't show in plots window」[D12]——说明之前有计数器，后来隐藏。
- 地图上有 plot 图标图层 [D7]。

### 5.4 地图上的战争可视化

- 战争箭头/目标线：细红线指向敌方城市，跨大陆；0.22.9 修过平滑动画和首都无 zone 时箭头跳角落的 bug [D26]。
- 多条红色粗箭头 = 一国同时打多方（Spite 全球战争）[D17]（`n2023-01-30-wars-7.png`）。
- 战争区域图层（war zones）、联盟区域图层（alliance zones）[D7]。

### 5.5 世界日志与通知

- 世界日志记录：开战、plot 结果、历史条目（创建者、战争参与者、联盟、宗教等）[D7][D13]。
- 0.50.6 加了世界历史筛选按钮 [D12]。
- 0.51.0：用 Spite 发动的战争会进世界日志 [D13]。
- 改名会同步更新 wars / alliances / plots 等历史条目 [D13]。
- **没有找到全屏弹窗/中央公告**的证据；战争开始更像「日志 + 地图箭头 + 列表新增」而不是文明那种「XX 对你宣战」弹窗。标「估」：原版通知偏弱，靠日志和地图。

### 5.6 截图清单

| 文件 | 内容 |
|---|---|
| `assets/worldbox-diplomacy/n2023-01-30-wars-6.png` | 战争列表窗口特写（字段最全） |
| `assets/worldbox-diplomacy/n2023-01-30-wars-7.png` | 一国多线作战/全球战争箭头 |
| `assets/worldbox-diplomacy/n2023-02-09-alliances-3.png` | 联盟信息卡（Age/Level/Warriors/...） |
| `assets/worldbox-diplomacy/n2023-02-09-alliances-1.png` | 联盟地图旗帜/区域 |
| `assets/worldbox-diplomacy/n2023-02-20-plots-4.png` | plot 相关的王国/军队图标 |
| `assets/worldbox-diplomacy/app-screenshot-*.jpg` | Steam 商店截图 15 张（整体画面/UI 风格） |

## 6. 与我们现有实现的对照

本地代码事实（worktree `YuMo-233/diplomacy-research`）：

- `src/main/java/com/yumo233/worldbox/sim/Stance.java`：`PEACE, TRUCE, ALLIANCE, TENSION, WAR, VASSAL`。当时注释只把 `TRUCE`/`VASSAL` 记为「v0 只占位」；两者后来都实现了，`VASSAL` 那段注释已按实现重写，`TRUCE` 现由 `SandboxSim` 写入。
- `SimRules.java:185`：`AI_TENSION_TROOP_RATIO = 1.4d`；`:191` `AI_ATTACK_MIN_TROOPS = 10`；`:194/:197` `AI_WAR_DELAY_MIN=3`、`AI_WAR_DELAY_RANGE=12`（实际 3–14 天）；`:200` `AI_ATTACK_COOLDOWN_DAYS=30`。
- `SandboxSim.java:1077` `updateAiDiplomacy()`：跳过玩家王国；WAR/ALLIANCE/VASSAL 直接 continue；TENSION 到 `day - since >= delay` 变 WAR，并给双方 `lastAttackDay = day`（宣战当天不出兵）；PEACE/TRUCE 需双方有城、接壤、兵力强/弱 ≥ 1.4 才进 TENSION。
- ~~全仓库没有任何代码写入 `TRUCE` 或 `VASSAL`；`stances.put` 只有 PEACE 初始化、TENSION、WAR。**没有 WAR → PEACE/TRUCE 的路径**，战争只能靠灭国自然消失。~~
  **该结论已被后续实现取代，不再成立**：`SandboxSim` 会写入 `Stance.TRUCE`（攻城结束后自动停战，到期回 PEACE），`DiplomacyOffice` 会写入 `Stance.VASSAL`（附庸成立 / 造反脱离）。当前状态见 `docs/reports/worldbox-original-alignment.md` 与代码本身；本文其余段落的历史结论按当时快照读，不要当现状引用。

**现行 AI 判据**：`DiplomacyAI.canPressWar` 不用两国总兵力比。最强可出征驻军（乘攻方联盟伤害加成）须达到至少一座目标城的估算防御乘门槛。门槛 = `AI_WAR_FORCE_RATIO`（1.0）× 难度系数（太平 / 争雄 / 乱世：1 / 0.75 / 0.5）× 攻方国策系数（仁君 / 霸主 / 守成 / 外交家：1 / 0.8 / 1.25 / 1.2）。自动进入 `TENSION` 后仍按 3–14 天倒计时，到期复核兵力门槛。

下表是当时的对照快照（「战争没有结束路径」「附庸=占位」等已被后续实现取代）：现状以上述说明与代码为准，原版侧口径见 `docs/reports/worldbox-original-alignment.md`。

| 维度 | 原版 WorldBox | 我们 | 差距 / 建议 |
|---|---|---|---|
| 状态集合 | 和平 / 战争 / 联盟（+ 叛乱） | PEACE / TENSION / WAR / ALLIANCE / VASSAL / TRUCE | 我们的 TENSION 是自创；TRUCE/VASSAL 无原版依据；先明确哪些 v0 真用 |
| 宣战发起 | 王室成员 plot，renown ≥ 50，世界日志公告 | 兵力比 ≥1.4 + 接壤 → TENSION → 3–14 天随机转 WAR，无公告 | 加公开倒计时 + 全服公告；加国力门槛；TENSION 应可见 |
| 准备期 | plot 进度（不透明）+ 军队 80% 满编 | 3–14 天随机，玩家不可见 | 多人要确定、可见、可配置；建议 3–7 天 |
| 战争结束 | 主阵营被击败 / treaty plot / 玩家神力 | **没有结束路径** | P0：加和谈 + 投降 + 停战冷却 |
| 联盟 | 独立实体，plot 形成，等级 1–5，共同参战 | 仅 `stance(a,a)=ALLIANCE` 与快照判断，无形成/等级/参战 | P0：联盟实体化；等级效果可照抄 1–5 |
| 附庸 | 不存在 | 占位 | 自创规则；不要声称「按原版」 |
| 攻城结果 | 占领（zone 扩散）/ 毁灭（排外文化）/ 无法占领则毁城 | 需核对现有攻城实现 | 至少两分支；占领归属按接壤/主阵营 |
| 玩家干预 | 神力 + plot 编辑器 + 杀 plotter，无外交按钮 | 玩家王国豁免 AI 宣战，无外交操作 | 多人必须做玩家外交 UI（原版空白） |
| 面板 | 战争列表 / 联盟卡 / plots 列表 / 世界日志 | 未做 | 照字段做只读面板 + 公告 |
| 胜负 | 无胜利界面；Spite 以「只剩一国」为停止条件 | 无 | 多人自定义胜负条件 |

## 7. 建议我们抄什么、不抄什么

### P0（多人对局上线前必须有）

1. **公开宣战倒计时**：保留 TENSION，但改成全服可见的「备战 N 天」，倒计时结束自动开战；N 可配置（默认 3–5 天）。原版 plot 不透明，这一点**不抄**。
2. **和谈/投降/停战**：战争必须有出口。参考原版条件做「和谈可行性」：敌方无主、敌军在城内、国王性格；加停战冷却（我们自己的 TRUCE，原版没有）。
3. **联盟实体化**：联盟表（成员、等级、创建时间、旗帜/颜色），等级 1–5 效果照抄；形成需要双方同意 + renown 门槛（60）；共同参战规则显式化。
4. **占领规则**：攻城计时、占领区扩散、城归属（接壤的主阵营）、占领后军队解散、毁灭 vs 占领分支。
5. **玩家外交 UI**：宣战、结盟、和谈、投降、附庸（若做）五个提案入口；对方接受/拒绝/超时；AI 用好感 + 国力评估。
6. **全服公告 + 事件日志**：宣战、开战、停战、联盟成立/破裂、灭国、称霸，全部进日志并在聊天/顶部横幅提示。原版只有 world log，多人要更强的通知。

### P1（有余力再做）

7. **renown 门槛**：开战 50、联盟 60；可随时代/局内时间缩放，防止开局乱打。
8. **AI 的「备战 plot」可见化**：让玩家提前看到 AI 在准备打谁，复刻原版 plots 列表的「情报」价值。
9. **好感矩阵**：氏族/物种/边境/距离修正，照抄 0.21.1 的数值做 AI 倾向；多人里主要用于 AI 判断。
10. **附庸**：原版没有，纯自创；若做，先定「交税/供兵/外交权/叛乱」四件事，别做成换皮联盟。
11. **胜利条件**：原版没有；多人建议「最后存活」或「时限积分」，并在达成时全服公告 + 结算界面。
12. **战争统计**：时长、伤亡、renown、参战方、胜负，照抄战争列表字段，做战后结算。

### 不抄

- **不透明 plot 进度**：多人对局需要确定性，不能学原版「随机时长 + 不显示天数」。
- **没有和谈出口的长期战争**：原版可以拖到灭国，多人会把人拖退。
- **「玩家是神不是国王」的交互模型**：原版没有玩家外交按钮，这套不能用于多人。
- **附庸/停战当原版机制宣传**：原版没有，别在文档/UI 里写「原版规则」。

## 8. 来源清单

| 编号 | 来源 | URL | 抓取时间 | 关键原文/说明 |
|---|---|---|---|---|
| D1 | Steam 商店 API appdetails（appid 1206560） | `https://store.steampowered.com/api/appdetails?appids=1206560&l=english&cc=us` | 2026-12-05 | `categories` 仅 Single-player / Steam Workshop / Steam Cloud / Includes level editor / Family Sharing；`about_the_game`：`Diplomacy system . Kingdoms will fight with each other. Towns will rebel. Empires will fall.`；发售 2021-12-02 |
| D2 | 官方 FAQ | `https://superworldbox.com/faq` | 2026-12-05 | `Super WorldBox was designed as a single-player experience and there are no plans to extend it to include multiplayer at this time.`；另官方推荐 namu.wiki 为韩文 wiki |
| D3 | 0.14.0 EverythingBox 公告（2022-05-25） | Steam News API: `https://api.steampowered.com/ISteamNews/GetNewsForApp/v2/?appid=1206560&count=100`（条目 URL `https://steamstore-a.akamaihd.net/news/externalpost/steam_community_announcements/4437747060823575903`） | 2026-12-05 | `if king has evil or bloodlust trait they will never go for peace if they have a bigger army`；`if enemy kingdom doesn't have a king - a peace deal won't happen`；`a peace event won't be possible while an army is fighting in an enemy city`；`armies attack only if they have at least 80% of max units`；`instead of kingdom sending all armies to one target, the decision would be made by village leaders`；`group leader would seek to destroy towers, to be able to start a conquest of a city`；`city won't revolt if their army is already fighting somewhere`；`rebellions only happen if the kingdom has more cities than it can hold!`；`when revolt happens - only neighbor villages can join the new revolted kingdom`；`sometimes the world where all kings had diplomatic personalities was "stuck" in eternal peace` |
| D4 | 2023-01-30 Expanded Wars | `https://steamstore-a.akamaihd.net/news/externalpost/steam_community_announcements/5035622109523994184` | 2026-12-05 | `each war will have a unique name and opposing sides`；`The war will come to an end when the main sides are defeated, or if the conflict is resolved through diplomatic means or player intervention`；`number of casualties and its duration`；`Whisper of War. With this ability, players can incite a kingdom to wage war against their desired target.` |
| D5 | 2023-02-09 Alliances | `https://steamstore-a.akamaihd.net/news/externalpost/steam_community_announcements/5036749277230113481` | 2026-12-05 | `Alliances offer a way for kingdoms to come together and form non-aggression pacts`；`population of these kingdoms will receive a boost to their stats and may also build more towers on higher alliance levels`；`If one kingdom becomes too dominant, other kings will have a greater chance to form alliances and fight together`；`Each alliance will have its own generated banner and color on the map` |
| D6 | 2023-02-20 Diplomacy is changing | `https://steamstore-a.akamaihd.net/news/externalpost/steam_community_announcements/5059268099252346646` | 2026-12-05 | `royal clan members will first create a plan before making any major moves`；`These plans will take time to come to fruition, and players will be able to track their progress`；plot 类型 `starting a war, creating a treaty, forming/breaking an alliance and inciting rebellion`；`Prior to this update, diplomacy was happening behind the scenes` |
| D7 | 0.21.0 MegaBox（2023-03-12） | `https://steamstore-a.akamaihd.net/news/externalpost/steam_community_announcements/5070528810303194318` | 2026-12-05 | `alliances level 1. Max warriors +5` / `level 2. Tower limit + 1` / `level 3. Armor bonus to members 10%` / `level 4. Damage bonus to members 10%` / `level 5. Max unit level + 1`；`The longer alliance exists, the more bonuses it gives to members`；`when a city is captured in a war that has multiple allies on the same side. City would be given to a main side of a war, if they are sharing borders`；`when a city is captured, captured zones effect would be shown as spreading`；`alliance members will now only join the war against the rebels if they have a good opinion`；`spite power ... hateful total war against every other kingdom, which won't stop until only this kingdom is left in the world or you would stop it by using friendship`；`One drop of friendship now removes kingdom from random war` |
| D8 | 0.21.1 Picking Eggshells（2023-03-21） | `https://steamstore-a.akamaihd.net/news/externalpost/steam_community_announcements/5125698536870542917` | 2026-12-05 | `added bigger timeout for alliance plot creation`；`small kingdoms would join non connected border alliance, only if they don't have any other kingdoms at their borders`；`opinion because of clans changed from 30 to 40`；`different species changed from -20 to -50`；`same species bonus changed from 5 to 15`；`close borders changed from -50 to -25`；`far borders changed from 35 to 25`；`alliances get dissolved right away. 50% fixed` |
| D9 | 0.22.0 Memorybox（2023-06-05） | `https://steamstore-a.akamaihd.net/news/externalpost/steam_community_announcements/5151601211239911327` | 2026-12-05 | `War window will now color numbers based on which party has an advantage`；`New nameplate for cultures, alliances, cities, capitals, and clans`；`More variety to alliance name generator` |
| D10 | 0.50.4 Metalith（2025-04-14） | `https://steamstore-a.akamaihd.net/news/externalpost/steam_community_announcements/1796631172372502` | 2026-12-05 | `Wars now accumulate renown based on what happens during the war`；`Split war duration (how long it lasted) and age (how long ago it started)`；`More info in war list elements`；`Sort wars by renown` / `by duration` / `by army size` / `by population`；`A city will be destroyed if no units are inside its borders when it’s attacked and can't be captured`；`Player-forced rebellion plots will also ignore loyalty checks` |
| D11 | 0.50.5 Monoliths（2025-06-12） | `https://steamstore-a.akamaihd.net/news/externalpost/steam_community_announcements/1802354289564347` | 2026-12-05 | `alliance plots only can be created if kingdom has 60 renown`；`new wars can only happen if kingdom has at least 50 renown`；`war winners and losers are now shown in kingdom banners`；`plot progress tooltip now shows percentage of completion`；`during fractured kingdom event due to ruling clan death - kingdom would leave it's alliance as well`；`track renown in alliance stats` |
| D12 | 0.50.6 Stone Polishing（2025-07-01） | `https://steamstore-a.akamaihd.net/news/externalpost/steam_community_announcements/1803527891656340` | 2026-12-05 | `soft crash related to plot to end war`；`counters won't show in plots window`；`world history filter buttons` |
| D13 | 0.51.0 ArmyBox（2025-09-11） | `https://steamstore-a.akamaihd.net/news/externalpost/steam_community_announcements/1810503566418247` | 2026-12-05 | `alliances now get renown from wars`；`renamed diplomacy world law`；`rite of rebellion can cause enemy capital to rebel if by the end of the plot it becomes one`；`adjusted plots that start wars to happen more often`；`world log for wars started using the spite power`；`kings will attempt to flee a city before it's taken over` |
| D14 | 2026-06-07 Dev Update: Meta Control and ChessBox | `https://steamstore-a.akamaihd.net/news/externalpost/steam_community_announcements/1834602721196557` | 2026-12-05 | `Fog of war now affects diplomacy too. Kingdoms need to meet each other first before they can start wars.`（未发布） |
| D15 | Fandom Wiki 索引片段（War / Plots / Alliances / Armies） | `https://the-official-worldbox-wiki.fandom.com/wiki/War` 等（本机 SNI 阻断，仅索引片段） | 2026-12-05 | `Diplomacy Plots ... War Effect: Starts a war between two kingdoms and/or alliances. A world log announce when this happens.`；`Alliances are groups of two or more kingdoms formed to support the mutual defense...`；`The game will check each kingdom in the world until one best meets the following conditions. This stat for wars will appear between Duration and Instigator` `[Wiki索引]` |
| D16 | Steam 商店截图 15 张 | `https://store.steampowered.com/app/1206560/`（`appdetails.json` 的 `screenshots[].path_full`） | 2026-12-05 | 存于 `assets/worldbox-diplomacy/app-screenshot-*.jpg`；含整体 UI/画面，不含专门的战争窗口特写 |
| D17 | 官方功能配图（Expanded Wars / Alliances / Plots） | Steam 公告内嵌图 `https://clan.akamai.steamstatic.com/images/39496096/<hash>.png`，取自 D4/D5/D6 公告 | 2026-12-05 | `n2023-01-30-wars-6/7.png`、`n2023-02-09-alliances-1/3.png`、`n2023-02-20-plots-*.png` 等，存于 `assets/worldbox-diplomacy/` |
| D18 | namu.wiki 索引片段（官方 FAQ 推荐的韩文 wiki） | `https://namu.wiki/w/WorldBox`（本机不可达，仅索引片段） | 2026-12-05 | `When used on a kingdom at war, it forces a peace agreement. The peace agreement takes effect immediately, without any preparation period.`（指 Friendship 类力量）`[namu索引]` |
| D19 | 社区多人 mod | `https://steamcommunity.com/sharedfiles/filedetails/?id=3804340693`；`https://gamebanana.com/mods/656965` | 2026-12-05 | Workshop 描述：`Online multiplayer with room codes`、`Each player claims one race`、`Your kingdoms are protected from other players`、`Everyone sees the same live world`、`Chat, and LAN mode`，需 NeoModLoader + Experimental；GameBanana MultiplayerBox：1 host + 7 clients，host 共享屏幕，client 只发鼠标输入 |
| D20 | 社区附庸 mod | `https://steamcommunity.com/sharedfiles/filedetails/?id=3817246294`；`https://gamebanana.com/mods/741939` | 2026-12-05 | Diplomacy Overhaul：`adds politics, vassals and warfare to WorldBox that run on their own`；Manage Kingdom!：`turn the enemy into a vassal` |
| D21 | Reddit「Vassal kingdoms」帖 | `https://www.reddit.com/r/Worldbox/comments/1gjcvez/vassal_kingdoms` | 2026-12-05 | 玩家设想：附庸交税、供兵；非原版机制 |
| D22 | 本地代码 | `src/main/java/com/yumo233/worldbox/sim/Stance.java:15-22`、`SimRules.java:178-200`、`SandboxSim.java:1077-1132` | 2026-12-05 | 见第 6 节 |
| D23 | 0.50.1 when when（2025-04-04） | `https://steamstore-a.akamaihd.net/news/externalpost/steam_community_announcements/1795917897368332` | 2026-12-05 | `adjusted plot editor buttons' look`；`some plot order in plot menu`；`plots that are not possible to start will be greyed out`；`adjusted when you can force some of the plots`；`increased amount of progress needed for plots to finish` |
| D24 | 0.50.3 Xenolith（2025-04-07） | `https://steamstore-a.akamaihd.net/news/externalpost/steam_community_announcements/1795917897466251` | 2026-12-05 | `only xenophobic cultures will kill other species and destroy cities; others will capture cities instead. Or try` |
| D25 | 0.14.1 公告（2022-06-17） | `https://steamstore-a.akamaihd.net/news/externalpost/steam_community_announcements/6214419130143046312` | 2026-12-05 | `when city gets conquered - their current army gets disbanded`；`when revolt happens, maximum amount of cities that could join revolt changed from 50% -> 33%`；`time before next revolt check is longer, the bigger is last revolt was` |
| D26 | 0.22.9 Memorybox boatfixes（2023-06-22） | `https://steamstore-a.akamaihd.net/news/externalpost/steam_community_announcements/5124581515255642919` | 2026-12-05 | 战争/军队目标线动画平滑；`war arrow` 在目标首都无 zone 时跳到角落的修复 |

> D3–D14、D23–D25 的抓取方式相同：`ISteamNews/GetNewsForApp` 一次拿 66 篇（2022-03-06 → 2026-06-07），本地全文检索后按条目 URL 引用。时间均为 UTC 日期。

## 9. 没查到 / 存疑

| 项 | 状态 | 原因 |
|---|---|---|
| plot 的具体时长（几天/几年） | **未查到** | 官方只说「需要时间」「进度百分比」，从未给数值；游戏内时间换算也无法从公告反推 |
| 联盟每级升级所需时间 | **未查到** | 官方只说「存在越久加成越多」 |
| 开战 plot 的成功率公式 | **未查到** | 只知受好感/性格/国力影响，官方未公开权重 |
| 和谈 plot 的完整条件表 | **部分** | 只有 0.14.0 的三条硬条件；0.21+ 的 plot 版本条件未公开 |
| 世界日志的具体 UI 形态 | **未确认** | 公告只提「world log」「filter buttons」，无截图；标「估」 |
| 宣战是否有全屏弹窗 | **未找到** | 无任何公告/截图证据；倾向上没有，只有日志 + 地图箭头 |
| 「只剩一个王国」的胜利界面 | **未找到** | 无公告/截图；Spite 的停止条件暗示没有胜利 UI |
| 原版附庸 | **确认不存在**（负证据） | 66 篇公告零命中；社区 mod 才加 |
| 原版停战/冷却 | **确认不存在**（负证据） | 同上；treaty 是 plot，不是状态 |
| 多人 mod 的实际外交权限 | **未验证** | 只有 mod 描述页，没能进游戏验证；可靠度低 |
| Wiki 正文 | **拿不到** | `*.fandom.com` SNI 阻断，archive/proxy 全失败；只能引索引片段 |
| 搜索补充 | **失败** | anysearch 持续 HTTP 402，bing/duckduckgo/brave 超时，so360 对英文长尾无结果；已改用官方公告全文 + 已有索引片段 |

### 9.1 对「估」的说明

- 战争窗口第四个 chip（铁砧/锤）标「估」为 renown：依据是 0.50.4「Wars now accumulate renown」+ Wiki 索引「Duration 和 Instigator 之间还有一项统计」，但没有清晰截图能确认图标语义。
- 联盟卡里的 `Warlord 13` 字段名辨识度低，可能是「军事相关统计」而非字面 Warlord，标「估」。
- 「没有全屏宣战弹窗」是负证据推断，不是官方明说。

---

**一句话结论**：原版外交的核心不是「状态机」，而是「**好感 + 国力门槛 + 可见 plot + 独立战争/联盟实体 + 世界日志**」；它没有玩家对玩家的外交操作，也没有停战/附庸/胜利条件——这四块正是我们多人版必须自创的部分。
