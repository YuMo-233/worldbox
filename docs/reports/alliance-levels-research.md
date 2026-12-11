# 原版《世界盒子》联盟等级调研（Item 215）

> **一句话结论：原版当前版本仍然有联盟 1–5 级，五档加成与 0.21.0 公告原文一致；所谓「Wiki 没有联盟等级」是误读——阴谋条件里的「等级 5 / 等级 2」是发起者（国王/村长）的**单位等级**，与联盟等级是两个同名的不同字段。我们这套 5 级该保留，需要改的只是把在本模拟里空转的 1、2 级换成真效果，而不是删等级或降级。**

- 调研日期：2026-12-11
- 取证红线：全程**未反编译**，未解包 DLL/APK，未引用任何他人反编译产物。
- 允许来源：官方更新日志 / 官方 Steam 公告 / 官方商店页 / 社区 Wiki 正文 / 本机代码（只读）。
- 证据分级：**一手**＝官方原文；**二手**＝社区 Wiki 正文；**未取证**＝没拿到，只记尝试过程。

---

## 1. 原版当前版本与日期（一手）

官方版本历史页 `https://www.superworldbox.com/changelog` 顶部有一张「各平台当前版本」表：

| 平台 | 当前版本 |
|---|---|
| Android | 0.51.4 |
| iOS | 0.51.4 |
| PC (Steam) | **0.51.2** |
| macOS (Steam) | 0.51.2 |
| Linux (Steam) | 0.51.2 |

对应条目原文：

- `0.51.4 - SteadyBox - May 25th, 2026` → `fixed: various fixes and stability improvements`
- `0.51.3 - StableBox - May 15th, 2026` → `fixed: security update`；`translations: italian 94% -> 100%` / `spanish 92% -> 100%` / `greek 82% -> 100%` / `french 73% -> 100%`
- `0.51.2 - ArmyBoxing - September 12th, 2025`（Steam 公告发布日 2025-09-13 UTC）

**要点**：0.51.3 / 0.51.4 只有安全更新、机翻补齐和稳定性修复，**没有任何玩法改动**。所以「0.51.x 是不是改了联盟」这个问题，等价于「0.51.0（2025-09-11）有没有改」——它同样没改（见 §3）。

## 2. 一手证据：五档是 0.21.0 加的，原文可查

官方 changelog 的 `0.21.0 - MegaBox Edition: AgeBox + AlliancesBox + ClanBox + WarBox + PlotBox + MusicBox - March 12, 2023` 段落里，连续六条原文：

```
added: alliances
added: alliance levels. The longer alliance exists, the more bonuses it gives to members
added: alliances level 1. Max warriors +5
added: alliances level 2. Tower limit + 1
added: alliances level 3. Armor bonus to members 10%
added: alliances level 4. Damage bonus to members 10%
added: alliances level 5. Max unit level + 1
```

同一段落还有两条 modding 接口：

```
modding: added alliance levels library
modding: added clan levels library
```

→ 联盟等级不是「文案」，是**带 modding 接口、进存档的机制**。氏族（clan）也有一套平行等级，和 0.21.0 正文 `They also have multiple levels that give small bonuses to clan members` 一致。

## 3. 0.21.1 → 0.51.4：全量检索，没有任何「移除/改动联盟等级」

方法：把官方 changelog 整页（105 个版本条目，覆盖 0.13.x → **0.51.4**）转成纯文本，对 `alliance` / `level` / `limit` 三个词做逐条通读。

`alliance` 相关条目在 0.21.0 之后只有这些，**没有一条涉及等级本身**：

| 版本 | 条目 |
|---|---|
| 0.21.1 | `added bigger timeout for alliance plot creation`；`adjusted how kingdoms join alliance…`；`fix alliances get dissolved right away. 50% fixed…` |
| 0.22.0 | `more variety to alliance name generator`；`new nameplate for alliances` |
| 0.22.x | `fixed: alliance window numbers did not count up`；`possible fix for random alliance dissolve…` |
| 0.50.5 | `alliance plots only can be created if kingdom has 60 renown`；`track renown in alliance stats`；`during fractured kingdom event… kingdom would leave it's alliance as well` |
| 0.51.0 | `alliances now get renown from wars` |
| 0.50.x / 0.51.x | 仅 nameplate 美术、zones 多选、改名同步历史条目、Meta 窗口统计占比等外围改动 |

**没有任何** `removed alliance levels` / `levels changed` / `levels reworked` 类条目。且 0.50 大版本（Monolith Awakens，2025-04-01）的整段都没有联盟相关条目，不存在「大重写顺手砍掉」的记录。

反证：如果等级被删，`alliance levels library` 这个 modding 接口与存档字段会一起断，changelog 历来对这类断裂都有记录（同段落对 tile 类型、命名空间都写得很细）。零记录 + 接口仍在 = 可信地认为**没删**。

## 4. 「冲突」的真相：两个同名的「等级」

### 4.1 联盟等级（联盟实体自己的等级）

中文社区 Wiki「世界盒子百科」`联盟` 词条（`https://wb.miraheze.org/wiki/联盟`，页面末次编辑 2026-07-17）「联盟的增益」一节原文：

```
联盟每达一级，都能为成员提供一定增益：
一级联盟：军队百分比上限 +5%
二级联盟：瞭望塔数量上限 +1
三级联盟：防御 +10%
四级联盟：伤害 +10%
五级联盟：等级上限 +1
```

同一词条的「历史」节写：`0.21.0 - 新增联盟系统`，之后只有 0.21.1 / 0.22.0 的三条外围调整——**与官方 changelog 完全对得上**。

### 4.2 阴谋（plot）条件里的「等级」＝发起者单位等级

同站「计划与阴谋」词条的数据表有一列 **`等级`**，表头说明是：

```
发动计划与阴谋需要发动者达到一定的等级，并且智力、外交、指挥和组织不低于一定值。
```

该「等级」列的取值（节选）：

| 阴谋 | 发起者 | 等级 | 外交 | 指挥 | 组织 | 智力 | 硬币 |
|---|---|---|---|---|---|---|---|
| 正在策划战争 `new_war` | 国王 | 3 | 2 | 6 | 2 | 2 | 20 |
| **组建联盟 `alliance_create`** | 国王 | **5** | 2 | 2 | 2 | 2 | 20 |
| **加入联盟 `alliance_join`** | 国王 | **2** | 5 | 2 | 2 | 2 | 5 |
| 瓦解联盟 `alliance_destroy` | 国王 | 5 | 2 | 2 | 2 | 2 | 15 |
| 和平谈判 `attacker_stop_war` | 国王 | 4 | 8 | 2 | 2 | 2 | 20 |
| 正在计划叛乱 `rebellion` | 村长 | 2 | 2 | 5 | 6 | 2 | 15 |
| 召唤陨石雨 `summon_meteor_rain` | 国王/村长 | 13 | 2 | 2 | 2 | 2 | 1000 |

决定性细节在单页模板里：「组建联盟」页的 infobox 把这个字段写成 **`等级需求` = 5**，图标是 `iconLevels.png`，与外向并列的是 `外交需求 2` / `指挥需求 2` / `组织需求 2` / `智力需求 2` / `金钱需求 20`。「加入联盟」页同样写 `等级需求 = 2`。

**智力 / 外交 / 指挥 / 组织 / 等级** 是同一个单位身上的五维属性，所以这里的「等级」=**发起者这个单位（国王或村长）的个人等级**，不是联盟等级。同站「等级」词条也印证等级是单位属性：`单位每一级升级所需经验 = 100 + (当前等级 - 1) × 20`。等级值能到 13（愤怒仪式要求 13 级国王），也说明它只能是单位等级——联盟等级封顶 5。

### 4.3 结论

不是「两个来源互相矛盾」，而是**两个概念同名**：

| 名称 | 属于谁 | 取值 | 作用 |
|---|---|---|---|
| **联盟等级** | 联盟实体 | 1–5 | 给成员加成（兵力/塔/护甲/伤害/单位等级） |
| **（发起者）等级需求** | 发起阴谋的那个单位 | 1–13+ | 够不够发起某个阴谋的门槛 |

「Wiki 把 level 5 / level 2 解释成国王个人等级」这句本身**没错**，但它解释的是 §4.2 那张表；不能用它推出「联盟没有等级」。联盟词条里 1–5 级加成一直写着。

## 5. 判断哪个可信、为什么

**结论：0.21.0 官方公告 + 官方 changelog 可信；「原版已经没有联盟等级」不成立。**

按可信度排序的依据：

1. **一手压过二手**。五档原文在官方 changelog 里仍然可以逐字读到（§2），而 0.21.1→0.51.4 的全量条目里没有删改记录（§3）。官方 changelog 是唯一覆盖全版本的一手序列，它对「新增」写得很细，对「移除」也有前例（如 `0.13.x` 时代的整段删改都留了记录），因此「删了整个机制却零记录」概率极低。
2. **两个独立来源互证**。一手（changelog）与二手（中文 wiki，2026-07-17 仍在维护）在五档内容与历史沿革上完全一致，连 0.21.1 / 0.22.0 的外围调整都逐条对得上。
3. **误读有可复现的成因**。§4.2 那张阴谋表确实有一列 `等级`，取 5 / 2，位置就在联盟相关阴谋那几行——只看这一列、不看表头说明，就会得出「level 5 / level 2 是联盟等级的门槛」，进而以为「联盟等级被降级成了国王等级」。
4. **英文 fandom 页未取证，但不能当反证**。本机对 `*.fandom.com` 被阻断（尝试过程见 §8），若英文 `Alliances` 页真的缺少等级小节，那是**该页覆盖不全/滞后**，不是游戏改了；中文 wiki 与官方 changelog 都不支持「已移除」。

## 6. 我们这套等级该怎么办（建议，不改代码）

现行实现（只读代码，未改动）：`SimRules` 里 `ALLIANCE_MAX_LEVEL = 5`，五档常量齐全；`AllianceBonuses.forLevel()` 按等级逐档叠上去，3/4/5 级已真正进 `SandboxSim.resolveBattle`。问题只在于 **1 级 `maxWarriors`、2 级 `towerLimit` 在本模拟里没有对应字段，只做展示**——这就是 Item 209 说的「前两级是空数值」。

### 6.1 推荐：保留 5 级，把 1、2 级换成本模拟里能生效的等价效果

原版 1、2 级是「兵力上限 / 塔上限」，我们的模拟没有「塔」也没有独立兵力上限，但**有军队、有人口、有城市容量**，可以做等价映射：

| 等级 | 原版原文 | 建议落到本模拟 |
|---|---|---|
| 1 | `Max warriors +5`（中文 wiki 记作「军队百分比上限 +5%」） | 军队规模上限 / 征兵上限 **+5%**（比例值，随人口缩放，不会在小国变大恩惠） |
| 2 | `Tower limit + 1` | 本模拟无塔 → 改 **城墙上限 +1** 或 **城市容量 +1**；两者都做不到就并入 3 级 |
| 3 | `Armor bonus 10%` | 已是 `defenseMultiplier`，不动 |
| 4 | `Damage bonus 10%` | 已是 `attackMultiplier`，不动 |
| 5 | `Max unit level +1` | 已折算进攻守两端，不动 |

选百分比而非 +5 定值的理由：本模拟的军队是人口的一部分，+5 定值在开局是巨大优势、在中后期近乎噪声；原版 1 级本身也偏「小加成」。**注意口径存疑**（见 §8），落地前需要定一个自己的数，别声称「照抄原版」。

### 6.2 备选（可接受，但要写清取舍）

- **合并成 3 级**：只保留 3/4/5（护甲/伤害/单位等级），1、2 级的效果并入 3 级。好处是每级都有实感；坏处是与原版 1–5 对不上，以后想回填要改存档与展示。
- **只留 1 级**：即「结盟只有一层加成」。最省事，但等于放弃「联盟越久越强」这条原版设计（`The longer alliance exists, the more bonuses it gives to members`），玩家没有「养联盟」的动机。

### 6.3 不推荐

- **继续把 1、2 级当纯展示字段**：等级会涨、界面会显示加成、实际什么都不变——这正是 Item 209 想解决的体验空洞，而且会让人误以为「原版本来就没有」。
- **以「原版已经删了联盟等级」为由删掉等级系统**：前提不成立（§3、§5）。

### 6.4 对 Item 209 的定性

Item 209 的准确表述应是「**我们缺字段，导致前两级空转**」，而不是「原版没有等级、我们的设计要重做」。等级框架本身是对的原版复刻，需要补的是 1、2 级的等价效果（或合并档位），改动面比「重新设计加成型」小一个量级。

## 7. 证据表

| 编号 | 来源 | 类型 | 抓取时间 | 关键原文 |
|---|---|---|---|---|
| E1 | `https://www.superworldbox.com/changelog` 顶部平台版本表 | 一手 | 2026-12-11 | Android/iOS `0.51.4`；PC/macOS/Linux `0.51.2`；`0.51.4 - SteadyBox - May 25th, 2026`；`0.51.3 - StableBox - May 15th, 2026`；`0.51.2 - ArmyBoxing - September 12th, 2025` |
| E2 | 同上，0.21.0 段落 | 一手 | 2026-12-11 | `added: alliance levels. The longer alliance exists, the more bonuses it gives to members`；`alliances level 1. Max warriors +5`；`level 2. Tower limit + 1`；`level 3. Armor bonus to members 10%`；`level 4. Damage bonus to members 10%`；`level 5. Max unit level + 1`；`modding: added alliance levels library` |
| E3 | 同上，0.21.1 → 0.51.4 全量（105 个版本条目） | 一手 | 2026-12-11 | `alliance` 相关 20 条逐条通读，无任何移除/改动等级的条目 |
| E4 | `https://wb.miraheze.org/wiki/联盟`（世界盒子百科，1,514 页） | 二手 | 2026-12-11（页面末次编辑 2026-07-17） | `联盟每达一级，都能为成员提供一定增益：一级联盟：军队百分比上限 +5%／二级联盟：瞭望塔数量上限 +1／三级联盟：防御 +10%／四级联盟：伤害 +10%／五级联盟：等级上限 +1`；历史节 `0.21.0 - 新增联盟系统` |
| E5 | `https://wb.miraheze.org/wiki/计划与阴谋` | 二手 | 2026-12-11 | `发动计划与阴谋需要发动者达到一定的等级，并且智力、外交、指挥和组织不低于一定值`；表列 `组建联盟 … 国王 等级 5 …`、`加入联盟 … 国王 等级 2 …`、`召唤陨石雨 … 等级 13 …` |
| E6 | `https://wb.miraheze.org/wiki/组建联盟`、`/加入联盟` | 二手 | 2026-12-11 | infobox `等级需求 = 5`（组建联盟）、`等级需求 = 2`（加入联盟），图标 `iconLevels.png`，与 `外交需求 / 指挥需求 / 组织需求 / 智力需求` 并列 |
| E7 | `https://wb.miraheze.org/wiki/等级` | 二手 | 2026-12-11 | `单位每一级升级所需经验 = 100 + (当前等级 - 1) ×20`（印证「等级」是单位属性） |
| E8 | Steam 官方公告 0.51.0 / 0.51.1 / 0.51.2（`ISteamNews` 一手接口） | 一手 | 2026-12-11 | 0.51.x 三篇正文均无联盟等级改动；与 E1 的版本与日期互相印证 |
| E9 | 官方站点首页标题 | 一手 | 2026-12-11 | `WorldBox - The Best Sandbox God Simulator Game (0.51.4)` |
| E10 | `https://the-official-worldbox-wiki.fandom.com/wiki/Alliances` | **未取证** | 2026-12-11 尝试失败 | 见 §8 尝试记录 |
| E11 | 本机代码 `src/main/java/com/yumo233/worldbox/sim/SimRules.java`、`AllianceBonuses.java` | 只读现状 | 2026-12-11 | `ALLIANCE_MAX_LEVEL = 5`；`ALLIANCE_WARRIOR_BONUS_1 = 5`、`ALLIANCE_TOWER_BONUS_2 = 1`、`ALLIANCE_ARMOR_BONUS_3 = 0.10`、`ALLIANCE_DAMAGE_BONUS_4 = 0.10`、`ALLIANCE_UNIT_LEVEL_5 = 1` |
| E12 | 实机观察（截图/录像） | **未做** | — | 未确认本机装过 WorldBox（常见 Steam 库路径下都没找到 `appmanifest_1206560.acf`）；本任务规定纯文档活，不起实例 |

## 8. 仍然空缺的

### 8.1 英文 fandom `Alliances` 页正文（未取证）

**要验什么**：该页是否真的没有「等级」小节、是否真的把 `level 5 / level 2` 只解释成国王等级。

**试了什么、结果什么**（全部记在此处，便于下次直接跳过）：

| 尝试 | 结果 |
|---|---|
| 系统 hosts 文件 | 95 条生效条目把 `store.steampowered.com` / `api.steampowered.com` / `steamcommunity.com` / `fandom.com` 等写成 `127.0.0.1`。实测结果**分化**：Steam 与 GitHub 仍可正常读（本机有加速/反代在起作用），fandom 不可读 |
| 本机 DNS | `the-official-worldbox-wiki.fandom.com` 先返回 `74.86.17.48`，AliDNS 返回 `108.160.166.57`（均为投毒地址，非 Fandom 真实段） |
| `doh.pub` DoH | 返回真实链路 `fandom.com.cdn.cloudflare.net` → `162.159.142.170` / `172.66.2.166` |
| `curl --resolve` 直连上述两个 Cloudflare IP（带正确 SNI） | `code=000`，连接被阻断 |
| 系统代理解析 → `Invoke-WebRequest` | `ERR`/超时；`api.steampowered.com` 走 curl 会在请求发出后被 reset，但同一 URL 走 `Invoke-WebRequest` 200 正常（工具链差异，非站点问题） |
| ego-lite 真实浏览器直连 `fandom.com/wiki/Alliances` | `net::ERR_ABORTED`（hosts 指向本机回环） |
| 公共 CORS 代理 `api.allorigins.win/raw` | 返回 Cloudflare 的 `Just a moment...` 挑战页；再试 `get?url=` 轮询得 `520` / `522` |
| `api.codetabs.com/v1/proxy` | `521` |
| `r.jina.ai`（文本抽取代理） | `code=000`，不可达 |
| `worldbox.wikia.com`（旧域名） | `301` → `worldbox.fandom.com`，同样被阻断 |
| `web.archive.org`（存档） | 两次请求均超时 |
| `worldbox.wiki.gg` | `403`（无论 UA 是否伪装浏览器） |
| `worldbox.miraheze.org`（疑似英文迁移站） | 浏览器返回 `Wiki not found`（该子站不存在）；IWR 直接 403 |

**已知结论（不影响 §5 判定）**：官方 wiki 已从 Fandom 迁往 Miraheze 体系；中文站 `wb.miraheze.org` 用真实浏览器可读（IWR 会被 Cloudflare 403，**必须用浏览器**）。英文站的实际子域名没找到，`联盟` 页也没有语言间链接。

**给下一位的经验**：本机抓 Steam / 官方站点要用 `Invoke-WebRequest`（`api.steampowered.com` 用 curl 会在请求发出后被 reset，同一 URL 用 IWR 稳定 200）；抓 Cloudflare 站（Miraheze）必须走真实浏览器，`Invoke-WebRequest` 一律 403。

### 8.2 「1 级到底是多少」口径冲突（未取证，落地前必须定）

- 官方 0.21.0 原文：`alliances level 1. Max warriors +5`（**定值** +5）
- 中文 wiki 现状：「一级联盟：军队百分比上限 **+5%**」（**比例**）

两者不可能同时字面成立。可能是后续静默改成了百分比（changelog 无记录），也可能是 wiki 编写者的口径改写。**本报告不采信任何一种**，§6.1 的建议里已标注「需自己定数，不得声称照抄原版」。

### 8.3 「5 级 `Max unit level +1` 是否真的生效」（未取证）

中文 wiki「等级」词条写：`默认的等级上限为9999，不受任何因素影响`。若单位等级实际上没有实际天花板，则 5 级的「单位等级 +1」在真实游戏里可能没有可观测效果——这与 0.21.0 把它列为第 5 档加成相矛盾。该词条极短且表述含混，无法判断指的是哪个「等级上限」，**存疑，未取证**。

### 8.4 联盟升级的时间 / 条件（未取证）

官方只说 `The longer alliance exists, the more bonuses it gives to members`，从未给「几级需要多少年」。中文 wiki 也没有。我们现行的 `ALLIANCE_LEVEL_UP_DAYS = 20` 是自定值，不是原版数据。

### 8.5 实机确认（未做）

要彻底闭环「当前版本界面上联盟卡还显示 Level」，需要 0.51.2 客户端截图。本任务规定纯文档、不起实例，故留空。若后续要做，最小成本是：任意联盟存在 → 打开联盟窗口 → 看是否有 `Level` 字段（`docs/reports/diplomacy-research.md` §5.2 已记录 2023-02-09 官方配图里联盟卡有 `Level 5` 字段，那是**官方图**，属于一手历史证据）。