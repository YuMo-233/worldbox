# 原版野兽 / 怪物事件调研（Item 211 · 2026-12-11）

## 本文补的是哪一块

`docs/reports/mechanics-research.md` §2 把「生物与怪物」判为**完全没有**，原文「世界里除了人什么都没有」；
`npc-behaviour-research.md` 补的是居民**行为**，不涉及非居民生物。**没有一份文档回答「原版的野兽是什么、怪物事件怎么发生」。**
本文补这块，并按新规矩逐条标可信度、写清缺什么。

> **红线（先说）**：本文不含任何反编译内容，也没有引用他人上传的反编译产物。
> 特别声明：`KhromeHearts/MainModdingWorkspacee` 那类仓库禁止 clone / 下载 / 引用。
> 本仓库既有的 `docs/reports/worldbox-god-panel-research.md` 里有一部分数字
> （「Creatures tab 117 个 power」）来自社区 mod 框架源码与一份反编译 API 笔记，**按新规矩降级**，
> 本文只在 §5 引用其「数量级」并明确标注来源等级，不当事实用。

---

## 0. 取证说明

| 来源 | 拿到什么 | 可信度 |
|---|---|---|
| **Steam 官方补丁说明 API** `api.steampowered.com/ISteamNews/GetNewsForApp/v2/?appid=1206560&count=200`（66 篇，2021-09 → 2026-06） | 怪物 / 灾害 / 生态相关的改动原文，开发者亲笔 | **公开资料（一手描述）** |
| 已写结论：`mechanics-research.md` §1.x（怪物数值样例）、§3 P2-2 | 少量怪物数值，来自同一批补丁说明 | **公开资料（一手描述）**，已交叉对上 |
| 已写结论：`worldbox-god-panel-research.md` §4.2 生物名单 | 生物名字清单 | **降级**：混了 mod 框架源码与反编译笔记，只取「名字」不取「数量与结构」，见 §5 |
| 世界盒子中文百科 `wb.miraheze.org` | 本次**全部取不到**：`web_fetch` 与站内 API 一律 HTTP 403（Cloudflare 人机校验页），
  真浏览器（ego-browser）在本机起不来（relay 需要非提权终端，本机 Explorer 不在中完整性级别） | **未取证** |

**取不到的（逐条记，不编）**：

| 想查什么 | 试了什么 | 结果 |
|---|---|---|
| 生物/动物/怪物的 wiki 词条正文 | `web_fetch` 两个 URL + MediaWiki `api.php` + 真浏览器 | 403 / 浏览器起不来。**未取证** |
| 「袭城事件」的官方定义与清单 | 补丁说明全量关键词扫描（`invasion`/`disaster`/`siege`/`raid`） | 补丁只按「disaster」口径写，**没有「袭城」这个词**。见 §5 |
| 怪物的 AI 频率、单位硬上限、是否按距离降频 | 补丁说明 | 只有定性优化描述，**无任何数字** |
| 动物的具体食性表、每个物种的数值 | 补丁说明 | 只有零散条目（谁吃谁、谁怕谁），**无完整表** |

**来源等级口径**（与 `npc-behaviour-research.md` §11 一致）：
**公开资料**＝官方补丁说明 / 官方商店页 / 社区维护但整理游戏内可见事实的 wiki；
**社区二手**＝他人观察或转述；**未取证**＝按允许的来源查不到。

---

## 1. 一句话结论

原版把「和平期也有事发生」拆成**两套东西**，且两套的触发方式完全不同：

1. **常态生物**（原版旧称 `beasts`，0.22.0 起界面里改叫 `mobs`）：羊、狼、熊、鸡、兔……自己觅食、繁殖、互相捕食，
   属于**世界的背景生态**，一直都在。
2. **事件型怪物**：巨龙、强盗、外星人、月之恐怖等，属于 **disaster（灾害）**，**什么时候来由纪元（Ages）决定**——
   0.21.0 补丁原文：`disasters chances changed and now fully depends on a world age`。

对我们的直接含义：**不能把两者混成一套做**。野兽层（常态生态）与袭城事件（定时/条件触发的危机）是两条不同的线，
只是可以共用同一张「生物表」与同一套伤害路径。

---

## 2. 名称：原版叫什么

| 事实 | 出处 | 可信度 |
|---|---|---|
| 界面里原来的 `beasts` 在 0.22.0 改名为 `mobs`（原文：`Renamed beasts to mobs for bottom mini world info`） | 0.22.0 补丁说明（2023-06-05） | 公开资料 |
| 生物与文明单位在统计里分开列（`mob` / `unit` 两套词） | 0.50.3 `save window tooltip was counting mob civs as mobs`、0.22.0 `Tooltip for map slots not displaying the number of mobs` | 公开资料 |

→ 术语：我们自己的术语表用**野兽**（见 `CONTEXT.md`），对应原版的 mob / 旧称 beast。
**不要**把它和 `wildAiPolities`（野外部落）混为一谈——后者是 N 个普通 AI 人国，见 `sim/SimHost.java:506-533`。

---

## 3. 常态生态：补丁说明能证实的机制

以下全部来自 Steam 官方补丁说明原文，**公开资料（一手描述）**。

| # | 机制 | 原文 | 版本 / 日期 |
|---|---|---|---|
| 1 | 动物不再直接吃地块，改为吃长在地块上的植物与草药 | `animals won't eat tiles themselves anymore, instead they will eat plants and herbs that grow on them` | 0.14.0 / 2022-05-25 |
| 2 | 动物不饿才繁殖 | `animals will make babies only if not hungry` | 0.14.0 / 2022-05-25 |
| 3 | 动物出生时带一点饥饿 | `animals will spawn a bit hungry` | 0.14.0 / 2022-05-25 |
| 4 | 草食动物进食恢复更多饥饿值 | `herbivore animals get less hungry ( restore more "hunger" ) after eating` | 0.14.0 / 2022-05-25 |
| 5 | 动物不吃花 | `animals don't eat flowers` | 0.14.0 / 2022-05-25 |
| 6 | 有「开关动物人口增长」的世界法则 | `new world law - enable/disable population growth for animals` | 0.14.0 / 2022-05-25 |
| 7 | **饥饿时才打斗，且不止狼** | `All cannibalistic creatures will now fight when hungry, not just wolves` | 0.50.4 / 2025-04-14 |
| 8 | 食肉/杂食动物吃城里的鱼 | `carnivores and omnivores didn't eat fish from city stock`（修复项，说明原本就吃） | 0.50.2 / 2025-04-05 |
| 9 | 从动物与击杀身上取到的资源（肉、骨）按**体重**折算 | `resources (like meat and bones) received from animals and kills will be proportional to unit's weight` | 0.50.2 / 2025-04-05 |
| 10 | 食肉动物自建文明会猎杀**自己王国**的单位（曾是一个 bug） | `carnivorous animal civs were hunting units from their own kingdom` | 0.50.3 / 2025-04-07 |
| 11 | 存在「僵尸动物」：瘟疫能蔓延到动物 | `New zombie animals! Let the zombie plague spread! To all the new animals` | 0.13.0 / 2021-12-18 |
| 12 | 动物有「小宝宝」状态与世界法则 | `world law animal babies didn't work` | 0.50.5 / 2025-06-12 |
| 13 | 狼可以成群被「玩」（后续版本的方向说明） | `You can play as a pack of wolves.` | Dev Update 2026-06-07 |
| 14 | 有大量动物音效 | `tons of new sounds for animals` | 0.21.0 / 2023-03-12 |

**读出来的三条对我们有用的结论**：

1. **捕食是「饥饿驱动」，不是「物种驱动」**——原版把「饿了才打」做成通用规则，而不是给狼写死一个「追羊」的脚本。
   这支持我们把野兽的攻击也挂在「饥饿/目标在视野内」这类状态上，而不是写死物种对。
2. **存在「动物人口」这个概念**，还带世界法则开关。说明原版把野兽当**成规模种群**管，不是零星几只。
   我们的取舍相反：第一批只做成规模的**下限**（上限封顶、每天补种），不做真繁殖链（见 ADR 0024 第 5 节第 2 条）。
3. **动物产出资源按体重折算**——这条与「居民有猎人岗位」咬合。我们没有资源经济，第一批不做。

---

## 4. 事件型怪物：0.21.0 那一批

0.21.0 MegaBox（2023-03-12）是一次**集中上线怪物灾害**的版本。补丁原文里明确写
`new disaster - …` 的共 **9 条**，其中 6 条会生成敌对生物：

| # | 灾害名（原文） | 形态 | 可信度 |
|---|---|---|---|
| 1 | `new disaster - dragon from far lands` | 巨龙，从远方飞来 | 公开资料 |
| 2 | `new disaster - ash bandits` | 灰烬强盗，人形 | 公开资料 |
| 3 | `new disaster - alien invasion` | 外星入侵 | 公开资料 |
| 4 | `new disaster - moon horrors` | 月之恐怖 | 公开资料 |
| 5 | `new disaster - ice ones from dreams` | 梦境冰妖 | 公开资料 |
| 6 | `new disaster - sudden tired snowman` | 突然疲惫的雪人 | 公开资料 |
| 7 | `new disaster - garden surprise` | 花园惊喜（生成植物类，不是敌对生物） | 公开资料 |
| 8 | `new disaster - biomass monstrosity` | 生物质怪（形态不明） | 公开资料 |
| 9 | `new disaster - heatwave` | 热浪（天气类，不生成生物） | 公开资料 |

**更早的怪物/灾害条目**（同一批补丁说明）：

| 条目 | 原文 | 版本 |
|---|---|---|
| 地狱产物 | `hellspawn only can spawn in age of chaos` / `hellspawn disaster only can happen in age of chaos` | 0.21.0 |
| 疯狂思绪 | `mad thoughts disaster won't happen in age of hope and wonders` | 0.21.0 |
| 野法师 | `wild mage won't spawn in age of hope anymore` | 0.21.0 |
| Greg（彩蛋生物） | `greg can only spawn at age of nightmares` | 0.21.0 |
| UFO 灾害 | `ufo disaster changed to appear only at age of moon` | 0.21.1 / 2023-03-21 |
| 丧尸感染 | `chance to get infected by zombie on attack 30% -> 50%` | 0.14.1 / 2022-06-17 |
| 鼠疫 | `changed plague start requirement from 10 rats nearby to 20`、`plague from rats won't start if natural disasters are off` | 0.50.1 / 2025-04-04 |
| 肿瘤怪 | `Tumor monsters!`、`tumor monsters could get pyromaniac trait when they grow up` | 0.9.0 / 0.50.6 |
| 螃蟹怪 Crabzilla | `more hp for crabzilla`、`exploding crabzilla will spawn greater crabs` | 0.21.1 / 0.14.0 |
| 灰蛊 Greygoo | `gray goo damage to units 50 -> 200` | 0.21.0 |

### 4.1 两条机制性发现（比清单本身更有用）

1. **「鼠口阈值 → 触发事件」是被官方证实过的设计**：鼠疫要**附近有 20 只老鼠**才开始，且关掉「自然灾害」就不触发。
   这是「野兽数量累积到阈值 → 抛出一个事件」的原版先例，对我们「强盗袭城怎么触发」是最直接的参照。
2. **灾害会被写进世界历史**：0.50.5 有一条修复 `disasters weren't shown in world history logs`——
   说明**灾害理应有历史记录**。我们的对应物是 `sim/EventLog`，所以「袭城事件必须落一条事件」不是我们发明的，是原版也这么做的。

---

## 5. 关于「118 种生物 + 18 种怪物袭城事件」

任务说明里给了这两个数字。逐条核查结论：

| 数字 | 核查结果 | 等级 |
|---|---|---|
| **118 种生物** | **量级可信，逐项未取证。** 最接近的可查数字是「生物 tab 117 个召唤项」——但该数字出自第三方整理，且原始文档自己声明「精确到个位的清单无法验证」。0.22.0 补丁把 `beasts` 改名为 `mobs`，也说明这一类是**成规模的物种集合**而不是十几条。**没有拿到官方逐物种清单。** | **近似 / 部分未取证** |
| **18 种怪物袭城事件** | **未取证，且口径存疑。** 补丁说明里**没有「袭城」这个词**，官方口径是 `disaster`。0.21.0 新增 9 条灾害，加更早的地狱产物、疯狂思绪、野法师、Greg、UFO、丧尸感染、鼠疫、肿瘤怪、螃蟹怪、灰蛊，**数量上「十几条」量级说得通**；但没有官方说法是 18，也没有任何材料说「这些全都以攻城为目标」。多数灾害是**玩家手动放的 power**，自动触发的只有挂在纪元上的那一部分。 | **未取证** |

**写进 ADR 时的处理**：ADR 0024 不引用这两个数字作为设计依据，只用「两套机制各取一个最小样本」这条结构性理由。
若后续要补，正确做法是拿到官方 wiki 的物种页与纪元页（本机被 403 挡住）或逐版本补丁的完整灾害表。

---

## 6. 纪元（Ages）：怪物「什么时候来」

| 事实 | 原文 | 版本 |
|---|---|---|
| 纪元是「持续很多年的季节」，给世界带来灾害或繁荣 | `Ages - seasons that last for many years and bring disasters or prosperity to the world` | 0.21.0 |
| 灾害概率**完全取决于纪元** | `disasters chances changed and now fully depends on a world age` | 0.21.0 |
| 灾害按纪元分配（举例） | 龙卷风只能出现在 tears / ash / chaos / wonders / moon；陨石与地震不出现于 hope 与 sun；地狱产物只在 chaos；Greg 只在 nightmares；UFO 灾害只在 moon | 0.21.0 / 0.21.1 |
| 已知纪元名 | dark / hope（默认）/ sun / tears / moon / chaos / wonders / ice / ash / despair / nightmares | 0.21.0 |
| 纪元可以像季节一样拖拽排序 | `World Ages can now be arranged like seasons` | 0.50 预告 / 0.50.5 |

→ **这是原版「事件型怪物」的全部触发器**：纪元 → 灾害池 → 按概率抛。**没有独立于纪元的怪物事件系统。**

对我们的含义：完整抄纪元 = 十来个纪元 + 每个纪元的灾害池 + 季节推进，是一个独立大系统（ADR 0024 第 5 节把它列入「不做」）。
第一批用一个最小的触发器（定时 + 条件）代替纪元，只验证「世界会自己发起一次危机」这条链能跑通。

---

## 7. 性能口径

**结论：公开材料一条数字都没有。**

- 补丁说明里与性能相关的只有定性描述：`Significant code optimizations…`（0.22.0）、
  `optimizations for nameplate rendering and unit logic`（0.51.0）、`a single-thread random number generator was running during multi-thread[ing]`（0.51.1 修复项，间接说明主逻辑多线程）。
- **查不到**：AI 多久跑一次、野兽是否有独立上限、是否按距离降频、单位硬上限、批处理粒度。
- 唯一可借的间接证据（与 `npc-behaviour-research.md` §6 同一结论）：原版把节流放在**行为层**（每条神经元自带冷却）
  而不是模拟层。所以「每帧都在算」不等于「每帧都在做重决策」。

→ ADR 0024 的预算（表上限 128 / 同屏 48 / 每 8 tick）**全部是我们自定的**，不以原版为依据，校准靠本机实测。

---

## 8. 缺口清单（写清楚，别当事实用）

| # | 缺口 | 影响 | 建议怎么补 |
|---|---|---|---|
| 1 | 官方逐物种清单与数量（118 或 117 都未证实） | 低——ADR 只做 3 种 | 拿到 wiki 物种页或社区完整清单后补 |
| 2 | 「袭城事件」到底有没有独立概念、有没有 18 条 | 中——影响后续「事件型怪物」要不要单独立项 | 查 wiki 的 Disaster / Age 页；本机 403 |
| 3 | 每个灾害的具体表现（生成几只、从哪里来、走向哪） | 中——强盗袭城的具体节奏只能我们自己定 | 补丁说明不详；需实机观察（不许反编译） |
| 4 | 野兽 AI 频率、上限、降频 | 低——我们已自定预算并声明 | 无公开材料，接受自定 |
| 5 | 动物的完整食性表与数值 | 低——第一批不做资源经济 | 同上 |
| 6 | 中文 wiki 全站不可达 | 高——这是项目长期依赖的中文一手源 | 网络/人机校验问题，需换访问方式或镜像 |

---

## 9. 对设计的含义（短结论）

1. **两条线要分开做**：常态生态（野兽表）与事件型怪物（袭城）不是一回事，但可以共用一张表与一条伤害路径。
2. **捕食挂「饥饿 + 目标在视野」，不写死物种对**——这是原版的做法，也让加物种不用改规则。
3. **「数量累积到阈值 → 抛事件」有原版先例**（鼠疫 20 只鼠），强盗袭城的触发器可以照这个思路，
   但第一批先用最简单的定时触发，把链路跑通。
4. **灾害必须落历史记录**——原版把「灾害不进历史」当 bug 修，我们的 `EventLog` 同理，袭城要有事件条目。
5. **不做纪元**：它才是原版怪物事件的总开关，但那是一个独立大系统，第一批用一个最小触发器代替，并在 ADR 里写进「不做」。

---

## 附：本次用到的公开来源

| 编号 | URL | 访问日期 | 支撑 |
|---|---|---|---|
| C1 | `https://api.steampowered.com/ISteamNews/GetNewsForApp/v2/?appid=1206560&count=200` | 2026-12-11 | 66 篇官方补丁说明（2021-09 → 2026-06）。本文 §3、§4、§6 的全部原文引用均出自此处 |
| C2 | `https://store.steampowered.com/app/1206560/` | 既有报告已引（`mechanics-research.md` S5/S7） | 官方卖点：`Creatures have traits and needs`、`Animals will look for food` |
| C3 | 本仓库 `docs/reports/mechanics-research.md` §1.x | — | 怪物数值样例（UFO armor/health、灰蛊伤害），已与 C1 交叉对上 |
| C4 | 本仓库 `docs/reports/worldbox-god-panel-research.md` §4.2 | — | 仅取「生物名字清单」；其数量与结构来源已降级，见本文 §0 与 §5 |
| C5 | 世界盒子中文百科 `wb.miraheze.org` | 2026-12-11 | **不可达（403）**，未取到任何内容 |

> 说明：C1 经 PowerShell `Invoke-WebRequest` 取得（浏览器直连同样可用）。C5 的 403 是 Cloudflare 人机校验页，
> 换站内 API 与真浏览器两条路都未通过，故本文不引任何 wiki 正文。
