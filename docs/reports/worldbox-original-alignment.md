# 与原版《世界盒子》逐项对齐：联盟 / 附庸 / 殖民地 / 野兽 / 自然灾害

适用范围：本文是这五块机制的**对齐基准**。任何设计、实现、文案在此之前先查这里，别凭印象写「原版就是这样」。

取证口径：只读本项目代码与公开资料（官方公告、官方商店 API、官方站点、官方 Wiki）。
**未做反编译、解包或提取原版资源**；本文所有原版侧陈述都来自公开可点资料。

---

## 一、证据分级（写文档、评审、派活都必须照此标注）

| 等级 | 定义 | 可用性 |
|---|---|---|
| **一手** | Steam 官方公告原文、官方商店 API / 官网原文，**附可点 URL** | 可直接当基准 |
| **二手** | 官方 Wiki 页面，或本项目调研文档的转述，未与实机核对 | 只能写「据 Wiki / 据调研」，**不得写成「原版就是这样」** |
| **待核** | 未能核实（网络不可达、来源冲突、只有索引片段、或纯属归纳） | 不得据以下结论，不得据此派活 |

补充两条硬约束：

1. **负证据也算一手，但要说清口径**：说「原版没有 X」必须写明查的是哪一批原文（例：66 篇官方公告全文 `vassal` 零命中，语料来源为 Steam News API，见 §七 A）。
2. **二手不能升格**：Wiki 上读到的、调研文档里转述的、配图里看出来的，写着写着都不能变成「原版事实」。

---

## 二、联盟（Alliance）

| 项 | 原版事实 | 证据等级 | 我们现状 | 判定 |
|---|---|---|---|---|
| 实体性 | 联盟是独立实体：自带生成的旗帜与地图颜色、成员表、格言、名字生成器 | **一手** — 2023-02-09 Alliances 公告：`Each alliance will have its own generated banner and color on the map`；0.22.0 公告：`More variety to alliance name generator`（URL 见 §七 B、C） | `sim/Alliance.java`：id / 名字 / 旗色 / 成员表 | **部分覆盖**，实体层齐、表现层缺 |
| 等级体系 | 0.21.0 公告写明联盟 1–5 级，各级加成不同，且 `The longer alliance exists, the more bonuses it gives to members`；但 0.51.x 的 Wiki 说联盟无等级、并把门槛里的「level 5 / level 2」解释为国王个人等级 | **一手（0.21.0）与二手（Wiki）互相冲突** → 联盟「现在还有没有等级」整体标 **待核** | 1–5 级，按存在天数涨（20 天/级），封顶 5 | **对齐性存疑，暂不下结论**；已单独立调研项（Item 215）。代码照 0.21.0 公告抄，所以下表按 0.21.0 口径描述 |
| 1–2 级加成内容 | `level 1. Max warriors +5`、`level 2. Tower limit +1` | **一手** — 0.21.0 公告（§七 C） | 这两项在本模拟 N/A（没有兵力上限、没有塔实体），首次真收益在 3 级（+10% 护甲） | **自洽性问题，不是对齐问题**：面板/指令列了不生效的加成，属信息误导。别写成「比原版差」 |
| 结盟门槛 | `alliance plots only can be created if kingdom has 60 renown` | **一手** — 0.50.5 公告（§七 D） | 邮件提案需双方同意，发起方 renown ≥60 | **覆盖** |
| 共同参战 / 占领归属 | 联盟可作为一个战争方；同侧有多个盟友时，占领的城归「主阵营」（接壤前提）：`when a city is captured in a war that has multiple allies on the same side. City would be given to a main side of a war, if they are sharing borders` | **一手** — 0.21.0 公告（§七 C） | 只按各成员自己联盟等级算战斗加成；无共同参战、无占领归属 | **成立（证据最硬的一条）** |
| 资源共享 | 明文无资源共享：「王国之间不存在资源交换，即使有联盟也不存在」 | **二手** — 官方 Wiki Alliances 页 | 无资源互通 | **成立**，但原版侧只有二手，写文档时标 Wiki |
| 改名入口 | 联盟名可编辑（30 字符上限，改名有发光反馈） | **二手** — 官方 Wiki Alliances 页 | 注释记为「本批没有改名入口」 | **成立**，低优先级 |
| 地图名牌 | `New nameplate for cultures, alliances, cities, capitals, and clans` | **一手** — 0.22.0 公告（§七 E） | 同盟拼图只画真人玩家的盟友，AI 王国结盟在名牌上零变化 | **成立（一手）**，真差距 |
| 面板信息量 | 联盟窗口是完整列表 + 统计卡（Age / Level / Warriors / Population / Buildings / Zones） | **二手** — 公告内嵌配图，非实机核对 | 外交面板固定 3 行，无滚动 | **成立**，低优先级 |

---

## 三、附庸（Vassal）

> **总口径：原版没有附庸。这是本项目自创机制，任何文档、UI、文案都不许写「按原版」。**

| 项 | 原版事实 | 证据等级 | 我们现状 | 判定 |
|---|---|---|---|---|
| 附庸是否存在 | 原版无附庸关系；战败处理只有「城被占 / 国被灭」，没有交税、供兵、自治的附庸 | **一手（负证据）**：66 篇官方公告全文 `vassal` 零命中（语料来源 §七 A）；**二手**：官方 Wiki 无 Vassal 页 | 已实现并用 `Stance.VASSAL` 落库 | **自创，与原版无关**。对齐性上无从比较 |
| 成立条件 | 无对应机制 | — | 目标兵力 ≤ 我方 50%（`SimRules.VASSAL_STRENGTH_RATIO = 0.5`）才可提出；对方同意后成立 | 自创规则；不要声称有原版依据 |
| 上缴 | 无对应机制 | — | 每 30 天上缴：粮 20%、兵 10%（`VASSAL_TRIBUTE_DAYS / _FOOD_PERCENT / _TROOPS_PERCENT`） | 自创；**粮是真扣，兵次日回补**（驻军按人口每天重算），代码注释自述「只有当天可见」 |
| 附庸不能宣战 | 无对应机制 | — | 已实现，附庸主动宣战被拦并给出原因 | 自创，闭环 |
| 宗主开战附庸跟进 | 无对应机制 | — | 已实现：宗主备战/开战时，其附庸一同进入对该敌国的敌对态并有公告 | 自创，闭环 |
| 造反退出 | 原版有叛乱，但触发条件是「城多于能守」：`rebellions only happen if the kingdom has more cities than it can hold!` | **一手** — 0.14.0 公告（§七 F） | 已实现：附庸可造反脱离，当场开战 + 声望惩罚；**这是目前唯一的退出路径**，没有和平分手，宗主侧也没有「解放附庸」 | 造反本身成立；**缺和平退出 = 自创机制自身没打磨完**，与「对齐原版」无关 |
| 可见性 | — | — | 外交面板无附庸栏；地图名牌明确排除附庸；唯一查询入口是 `/worldbox diplo vassal list` | **自身打磨未完成**。别把「面板少一栏」当成「比原版少一栏」——原版没有可比对象 |

---

## 四、殖民地（Colony）

> **措辞红线：原版是「殖民之实、无殖民之名」。不许写「原版有殖民地系统」。**

| 项 | 原版事实 | 证据等级 | 我们现状 | 判定 |
|---|---|---|---|---|
| 殖民行为 | 王国会派人建新村庄，且会跨海远航：`Races will form kingdoms, colonize new lands and will sail to far continents` | **一手** — Steam 商店 `about_the_game` 原文（§七 G） | 源码 `colony` / `殖民` **零命中** | **成立（一手）**：原版确有跨海殖民行为 |
| 殖民编成 | 成熟村庄派 6–12 名定居者 + 家属建新村庄；同岛没地就派运输船跨海 | **二手** — 官方 Wiki Villages 页 | 无船、无海路、无定居者单位 | **成立**，但人数/船细节只有二手 |
| 「殖民地」术语 | 原版没有「殖民地」这个概念与独立的殖民地系统 | **二手**（Wiki 无 Colony 页）+ **本项目调研转述**，非一手负证据 | — | 只能说「无殖民之名」，不要断言「原版没有殖民」 |
| 过度扩张制衡 | 超过最大村庄数时，每超 1 村全国 -25 忠诚 | **二手** — 官方 Wiki Villages 页 | 无对应惩罚；扩张完全由自动分城驱动 | **成立**，原版侧标 Wiki |
| 扩张主动性 | 玩家通过神力干预；王国自行扩张 | **二手**（Wiki + 公告配图） | 最接近的是**自动分城**：人口达标 + 冷却 + 搜索半径 = 疆域×3，全自动，玩家不能指定方向、不能选点、不能阻止 | **成立**：玩家缺「经营版图」的操作感 |

---

## 五、野兽（Creatures）

| 项 | 原版事实 | 证据等级 | 我们现状 | 判定 |
|---|---|---|---|---|
| 野生动物存在 | 官方卖点明确列动物，且动物有自主行为：`Animals will look for food`、`Creatures have traits and needs`；官网举例可生成 sheep / wolves / dragons / UFO | **一手** — Steam 商店原文（§七 G）+ 官网（§七 H） | `entity/` 只有 `HumanResident / ZombieResident / SkeletonResident` 三种**居民**（城市人口的模型变体），没有任何野生动物或野怪实体 | **成立**，五块里最硬的一条 |
| 生物总规模 | 约 118 种生物（普通动物 / 进化形态 / 怪物亡灵 / 法师 / 地形改造类 / 建筑型生物）；狼、熊是捕食者 | **二手** — 官方 Wiki `Category:Creatures` | 无生物层 | **成立**，数字标 Wiki |
| 怪物袭城事件 | 「Other Disasters」共 18 种怪物事件：强盗 15–30、龙、恶魔 2–5、UFO 5–10、雪人 20–40、死灵法师 +16 骷髅等 | **二手** — 官方 Wiki `Disasters` | 无 | **成立**，明细标 Wiki |
| 世界「外部变量」 | 野兽与怪物事件是「和平期也有事发生」的主要来源 | **二手**（由上面两行归纳） | 世界只有「人打人」；玩家开一局看到的是三四个国家慢慢长大、偶尔打一仗 | **成立**：这是与原版落差最大的一处 |

**易混项（文案必须区分）**：`bigWorldAiPolities` / 「野外部落」是 **N 个普通 AI 人国**，不是野兽。任何面向玩家的文案都不许把它说成野外生物。

---

## 六、自然灾害（Disasters）

| 项 | 原版事实 | 证据等级 | 我们现状 | 判定 |
|---|---|---|---|---|
| 主入口 | 灾害的主入口就是 god 力量，玩家手动点放：官网 powers 举例 `fires / tornadoes / earthquakes / meteorites` | **一手** — 官网（§七 H）+ Steam 商店（§七 G） | 全部要玩家手动放 | **这一层我们没差**。「比原版少一个 god 手动放灾的入口」是伪差距 |
| 自发灾害层 | 世界法则里有「自然灾害 / 其它灾害」一类开关，开启后按 rate 入池 + chance 二次掷骰，并受人口 / 城市数 / 纪元 / 建筑门控 | **二手** — 官方 Wiki `Disasters` / `World_Laws`；今日网络受限未能二次复核 → **待核** | 无自然发生层 | **缺，但优先级低**：这层是可开关的，关掉照样是完整的 WorldBox。不许写成「世界自己会出事、我们少一半乐趣」 |
| 确有自发生成开关 | 世界法则含「奖励 / 强盗生成」这类自发生成开关 | **一手** — 0.50.x 之前公告原文（§七 A 语料） | 无 | 支撑「原版存在自发事件层」这件事本身 |
| 灾害种类规模 | 自然灾害 4 种（地震 / 热浪 / 陨石 / 龙卷风）+ Other Disasters 18 种 + 玩家可主动放的灾害类力量约 90 项；**玩家版永远比自然版更强** | **二手** — 官方 Wiki `Powers` / `Disasters` | `DisasterKind` 三种：火 / 瘟疫 / 地震 | **部分覆盖**。只做 3 种是**已拍板的范围决定**，验收口径是「能连锁」不是「特效多」，不算欠账 |
| 地震表现 | `earthquake removes buildings instead of making ruins` | **一手** — 0.21.1 公告（§七 I） | 地震只做地形抬压 + 震后重算建筑层 | **成立**：原版地震会移除建筑，这条有一手依据 |
| 灾害视觉形态 | 原版灾害是「整片规则色斑」铺开，冲击力来自色块本身 | **二手，且是调研文档的归纳，并非原版实机截图** → **待核** | 只有原版粒子（火方块 + 烟、喷嚏粒子） | **降级为待核**。拿它做画面对标时必须标「二手归纳，非实机」 |
| 世界日志 | 有世界历史记录并可筛选：`world history filter buttons` | **一手**（公告原文证明「有历史 + 可筛选」这一层） | 事件系统没有灾害条目，`DisasterService` 只打日志与指令回执 | **成立**：放完灾看不到后果。但「原版会记灾害」这一句只有 **二手**，写的时候要标 |
| 无冷却 / 无消耗 | powers 不耗法力或资源 | **一手** — Steam 商店（§七 G） | 无冷却、无消耗 | **对齐**，不算缺陷 |

**不许写进设计文档的三条**（均未核实）：原版有海啸、原版有干旱、原版有「酸雨」。能力清单与灾害清单里都没找到；与酸雨最近的是**酸云（Acid Cloud）**。等级：**待核**。

---

## 七、来源清单（一手可点）

| 代号 | URL | 支撑了什么 |
|---|---|---|
| A | `https://api.steampowered.com/ISteamNews/GetNewsForApp/v2/?appid=1206560&count=100` | 官方公告全文语料（含 0.14.0 / 0.21.x / 0.50.x / 0.51.x 各篇）。**「`vassal` 零命中」就是在这批原文里查的**；世界法则自发开关亦出于此 |
| B | `https://steamstore-a.akamaihd.net/news/externalpost/steam_community_announcements/5036749277230113481` | 2023-02-09 Alliances：联盟旗帜/地图颜色、非侵犯性、等级越高可建更多塔 |
| C | `https://steamstore-a.akamaihd.net/news/externalpost/steam_community_announcements/5070528810303194318` | 0.21.0 MegaBox：联盟 1–5 级五档加成原文、联盟存在越久加成越多、多盟友同侧占领城归主阵营（接壤前提） |
| D | `https://steamstore-a.akamaihd.net/news/externalpost/steam_community_announcements/1802354289564347` | 0.50.5：`alliance plots only can be created if kingdom has 60 renown`、新战争需 ≥50 renown |
| E | `https://steamstore-a.akamaihd.net/news/externalpost/steam_community_announcements/5151601211239911327` | 0.22.0 Memorybox：`New nameplate for cultures, alliances, cities, capitals, and clans`、联盟名字生成器扩充 |
| F | `https://steamstore-a.akamaihd.net/news/externalpost/steam_community_announcements/4437747060823575903` | 0.14.0 EverythingBox：`rebellions only happen if the kingdom has more cities than it can hold!` 等叛乱条件 |
| G | `https://store.steampowered.com/api/appdetails?appids=1206560&l=english&cc=us` | 商店 `about_the_game` 原文：`colonize new lands and will sail to far continents`、`Animals will look for food`、`Creatures have traits and needs`、powers 不耗 mana/资源 |
| H | `https://www.superworldbox.com/` | 官网 powers 举例 `fires / tornadoes / earthquakes / meteorites`；可生成 sheep / wolves / dragons / UFO |
| I | `https://steamstore-a.akamaihd.net/news/externalpost/steam_community_announcements/5125698536870542917` | 0.21.1 Picking Eggshells：`earthquake removes buildings instead of making ruins`、联盟 plot 超时与解散修正 |

二手来源（官方 Wiki）本次未能逐页复核，页面级引用以 `docs/reports/diplomacy-research.md`、`docs/reports/mechanics-research.md` 的来源表为准；这些引用一律按 **二手** 处理。

---

## 八、结论：能据此派活的硬结论

证据足够、可直接开工的：

1. **野兽全无** — 原版有自主活动的野兽与怪物袭城事件（一手 + 二手），我们只有居民实体。
2. **殖民地全无** — 原版有跨海殖民行为（一手卖点原文）与过度扩张制衡（二手），我们只有全自动分城。
3. **联盟无共同参战、无占领归属** — 0.21.0 公告原文（一手）。
4. **名牌画不出联盟** — 0.22.0 公告原文（一手）。
5. **附庸机制自身不闭环** — 自创机制：看不见、没有和平退出、上缴的兵次日回补。**这与「对齐原版」无关，别混谈。**
6. **灾害不进事件日志** — 放完灾玩家看不到后果（「原版记录灾害」那半句只有二手）。

必须先补证据再动的：

- **联盟到底还有没有 1–5 级**（0.21.0 公告与 0.51.x Wiki 冲突）——决定 1/2 级「空数值」这条的性质。
- **M 类二手细节**：联盟改名上限、村庄派 6–12 定居者、118 种生物、18 种怪物事件的逐项数字。
- **自发灾害层与灾害视觉**（整片色斑）：均为二手或归纳，不得据此写「原版就是 X」。
- **海啸 / 干旱 / 酸雨**：未核实，禁止当作原版既有灾害。

## 九、写作红线（评审与实现前先读这段）

1. 说「原版有 / 没有 X」必须紧跟证据等级；**二手不得升格为原版事实**。
2. 附庸是自创：不许写「按原版」「比原版差」，只能说「自创机制自身还没打磨完」。
3. 殖民地说「殖民之实、无殖民之名」，不许写「原版有殖民地系统」。
4. 灾害只说「原版主入口同样是手动放，我们缺可选的自动发生层」，不许写「原版会自己出灾、我们少一半乐趣」。
5. `bigWorldAiPolities` / 野外部落 ≠ 野兽。
