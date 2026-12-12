# 城市联盟图标审查 + 原版联盟表现调研（Item 236）

> 纯审查 + 调研。不改任何 Java / 资源 / 配置，不动渲染实现；不做设计判断，不评选图标好坏、不画新方案。

## 一句话结论

联盟在这套 UI 里有五个出口，但没有一个能在**城牌**上读出"这个城属于哪个联盟"；`ally.png` 资源存在、登记在拷贝名单里，却零引用。
原版把联盟当成**独立 meta**：自己的旗、自己的色、自己的牌、自己的图层（一手，见 §4.1）；原版城牌上挂的是该城所属王国的旗与城主脸，不是联盟（一手，见 §4.4）。

## 二、本条要查的点 → 已有结论 / 空缺

| 本条要查的点 | 已有结论（引用文件:行） | 空缺 / 需补 |
|---|---|---|
| 1. 联盟信息在 UI 里有几个出口 | 五个：①名牌头像格 `NameplateRenderer.java:1527-1543` ②选中城面板 `SelectionPanel.java:227-233` ③外交面板 `DiplomacyScreen.java:528-534` ④地图联盟图层 `MapLayerColors.java:117-127` ⑤AI 顾问工具 `advisor/MailDigest.java:116-127`（玩家看不到） | 无 |
| 2. 联盟名 / 等级在**城牌**上有没有 | 没有。城牌只画头像格，没有联盟名、没有等级、没有联盟色（`NameplateRenderer.java:1463-1465` 传给 Plate 的只有 `cityCells` / `cityVassals`） | 无 |
| 3. `ally.png` 这个图标有没有被用 | **零引用**：java `icon("ally")` 0 命中、html `icons/ally.png` 0 命中；但登记在拷贝名单 `HudResources.java:63-65` | 无（这是本条最硬的一条事实） |
| 4. 名牌上盟友格画什么颜色 | 画**该盟国自己的王国色**（`NameplateRenderer.java:1541-1542`），不是联盟色 | 无 |
| 5. 联盟自己的颜色有没有传到客户端 | 没有。`DiplomacyViewPayload.java:62` 的 `AllianceView` 只有 `id/name/level/foundedDay/members`，无颜色字段 | 无 |
| 6. 地图联盟图层的颜色来源 | 不是 `Alliance.colorArgb`，是 3 个写死的假色按**分组序号**取：`MapLayerColors.java:41-43` + `:121` | 无 |
| 7. 图层怎么切、有没有键 / 指示 / 图例 | 只有命令 `/worldbox view maplayer`（`ViewCommands.java:97-108`）；无键（全仓 `GLFW_KEY_X` 0 命中）；HUD 无当前图层指示；全仓 legend/图例 0 命中 | 原版 0.21.0 就给了 `[X]` 键（一手，见 §4.1），我们没做 |
| 8. 一层名牌上会不会混两种来源的头像 | 会。城主格是皮肤头、AI 盟友格是王国色纹章，等大、紧贴、只共用一圈外轮廓（`NameplateLayout.java:106-147` 格类型定义，`:149-159` 等大紧贴注释） | 无 |
| 9. 普通城（非首都）有没有"这是谁家的城"锚点 | 没有。城主格只在首都 / 军牌出现（`NameplateRenderer.java:1269` `wearsAvatar` = `KIND_ARMY || capital`；`:1463` `capital = polity.capitalCityId() == city.id()`） | 无 |
| 10. 联盟成员关系与"同一玩家多城"能不能分开 | 不能。盟友格只按 `allyPolityIds()` 画（`NameplateRenderer.java:1537`），与"同政体的另一座城"在牌上无差别 | 无 |
| 11. 原版在**单个城市/城牌**这一级怎么标联盟 | 不标。原版城牌挂的是该城所属王国的旗 + 城名 + 人口，0.22.0 起加城主脸；联盟信息在联盟自己的牌上（一手，见 §4.4） | 无 |
| 12. 原版联盟是不是独立实体、有自己旗色 | 是。一手：官方公告原文「Each alliance will have its own generated banner and color on the map」，截图里联盟有独立的 `Customize Alliance Banner`（背景/图标/颜色三行） | 无 |
| 13. 前报告「联盟成员城/旗为粉紫色」能否作结论 | **不能**。该句挂在 `[D7]`（0.21.0 公告）名下，但该公告原文没有这句；所引截图 `assets/worldbox-diplomacy/` 在本 worktree 已不存在 | 判为**二手/未取证**，且与一手截图 `alliance_3.png`（成员城仍用自己的王国 pin）矛盾 |
| 14. 原版有没有"联盟成员城整体染色/高亮"这种弱形式 | 未确认。官方 changelog 全表 `(?i)pink\|purple\|tint` 无相关行、`(?i)banner` 无相关行 | **未取证**（既无一手支持，也无一手否定） |
| 15. 原版联盟等级 1-5 的加成 | 已有前报告 `docs/reports/alliance-levels-research.md`（一手 0.21.0 公告块），本条不重复取证 | 前报告 §8.2 的 `+5` 与 `+5%` 冲突仍未闭合，沿用「未确认」 |

## 三、现状：联盟这套东西在我们 UI 里到底有几个出口

### 3.1 出口清单（全部代码取证）

| 出口 | 在哪 | 给出什么 | 玩家要不要额外操作 |
|---|---|---|---|
| 名牌头像格 | 世界内城牌 / 军牌左端 | 一排等大方格（城主 + 盟友），无文字 | 不用，抬眼就见 |
| 选中城面板 | HUD `panel.html:37-40` | `联盟等级` → `第 N 级` 或 `无`；**没有联盟名** | 必须先选中城 |
| 外交面板（`B` 键） | `DiplomacyScreen.java:528-534` | `「联盟名」N 级，成员 甲、乙`，最多 3 行 | 必须开面板，且只列**自己所在**的联盟 |
| 地图联盟图层 | `MapLayerColors.java:117-127` | 同联盟政体同色（3 色循环） | 必须敲命令，且无图例 |
| AI 顾问工具 | `advisor/MailDigest.java:116-127` | 同上文本 | 玩家不可见，只给 AI |

### 3.2 名牌上的联盟：只有头像格，没有字

- 联盟在名牌上的唯一入口是 `allyCells(...)`（`NameplateRenderer.java:1527`），产出内容只有两类格：城主格 `AllyCell.leader(ownerUuid(self), self.colorArgb())`（`:1534`）、盟友格 `AllyCell.ally(ownerUuid(ally), color)`（`:1542`）。
- 该块的容量上限 `MAX_ALLY_CELLS = 5`（`NameplateLayout.java:156`），占地 `2 × 18 = 36` 牌面像素（`:153`），超出的折成「+N」角标。**没有为"联盟名/联盟等级/联盟旗"留任何位置。**
- 唯一进到牌面文字层的联盟痕迹是**附庸**前缀：`vassalMarkedName()` 返回 `"附庸·" + name`（`NameplateRenderer.java:1506-1511`）。联盟没有对等物。

### 3.3 盟格的颜色：是各国的王国色，不是联盟色

```
NameplateRenderer.java:1541   int color = ally == null ? 0 : ally.colorArgb();
NameplateRenderer.java:1542   cells.add(NameplateLayout.AllyCell.ally(ownerUuid(ally), color));
```

所以同一联盟的盟友格是**花色的**——每格一个盟国的颜色。屏幕上没有任何"我们同属一个联盟"的统一标识（无联盟色、无联盟旗、无联盟名）。
配套地，联盟自己的 `colorArgb`（`sim/Alliance.java:24`）在客户端从来没有被读过：`client` 包里 `sim.Alliance` 命中 0，载荷 `AllianceView` 无颜色字段（`DiplomacyViewPayload.java:62`）。

### 3.4 附庸两条通道，联盟一条通道

| | 文字标记 | 结构标记 | 代码 |
|---|---|---|---|
| 附庸 | 名字前缀「附庸·」 | 独立一档，边长缩到盟友格 2/3，挂在盟友块下方，中间画「└」连线 | `NameplateRenderer.java:1506-1511`、`:1553`、`:1206`；`NameplateLayout.java:172` |
| 联盟 | 无 | 只有盟友格本身（与城主格等大、紧贴、共用外轮廓） | `NameplateRenderer.java:1527-1543`；`NameplateLayout.java:106-147` |

结果：一块牌上有附庸，玩家读得出来；一块牌属于某个联盟，玩家读不出来——尤其当这块牌是**普通城**（无城主格）时，玩家连"这是谁家的城"都没有锚点。

### 3.5 一块牌上混两种来源的头像

`AllyCell` 只有四种 kind（`NameplateLayout.java:106-147`）：LEADER `:109` / PLAYER `:111` / AI `:113` / VASSAL `:115`。
- `AllyCell.leader(...)` 与 `AllyCell.ally(uuid≠空, ...)` → 画**玩家皮肤头**；
- `AllyCell.ally(uuid为空, ...)`（AI 王国，主人 2026-12-11 拍板不按 `playerUuid` 过滤）与 `AllyCell.vassal(...)` → 画**纯色王国纹章**（`AllyCell.crest()` = `kind == AI || kind == VASSAL`）。

四种格**等大、紧贴无缝、只共用一圈外轮廓**（`NameplateLayout.java:153-159` 及 `MAX_ALLY_CELLS` 注释）。于是首都牌上会同时出现：1 张人脸（城主）+ 若干张人脸（有主的盟国）+ 若干纯色方块（无主的盟国）——三种东西排成一行。

### 3.6 地图联盟图层：假色、按序号取、与实体无关

```
MapLayerColors.java:41-43   ALLIANCE_COLORS = { 0xFF2A6BFF, 0xFF9CFF00, 0xFF00FFC8 }   // 只有 3 个
MapLayerColors.java:121     groupColor[g] = ALLIANCE_COLORS[g % ALLIANCE_COLORS.length];
```

- 第 4 个联盟与第 1 个联盟**必然同色**（`g % 3`）。
- 这个颜色与外交面板里那个联盟**没有任何数据联系**，玩家无法把地图色对上某个具体联盟。
- 落单政体（联盟成员 < 2 的连通块）直接退回王国色（`MapLayerColors.java:174` 的 `size() < 2` 跳过分组；`:125` 未入组的政体 `colors[i] = kingdom.get(ids[i])`）。

### 3.7 图标资源盘点（本条的名字来源）

`src/main/resources/assets/worldbox/textures/gui/icons/` 共 **16 个 PNG**。逐个数引用（java `icon("名")` / 页面 `icons/名.png`）：

| icon | java | html | 备注 |
|---|---|---|---|
| **ally** | **0** | **0** | 有资源、登记在 `HudResources.java:63-65` 拷贝名单，**全仓零引用** |
| army | 1 | 2 | `NameplateOverlay.java:61` |
| city | 1 | 2 | |
| crown | 1 | 2 | `NameplateOverlay.java:60` |
| clock / day / food / happiness / population / speed / target / tech / tier / troops / walls | 0 | 各 1 | 全在 `selection.html` / `status.html` 的行首 |
| territory | 0 | 2 | |

补充：`NameplateOverlay.java` 只有两个图标常量 `ICON_CROWN`（`:60`）、`ICON_ARMY`（`:61`）；`HudResources.ICON_NAMES`（`:63-65`）登记了 16 个名字含 `"ally"`。即：**这个图标当初被留了口子，接线的另一端没接上。**

## 四、原版取证（只补空缺）

分级：**一手** = 官方 Steam 公告原文 / 官网 changelog 原文 / 官方公告内嵌截图，附 URL 与取回日期；**二手** = 社区维基、他人整理，永不升级为结论；**未取证** = 没拿到。

### 4.1 一手：0.21.0（MegaBox，2023-03-12）起，联盟是独立 meta

Official changelog `https://superworldbox.com/changelog`（取回 2026-12-11，全文 4292 行，行号为该文本行号）：

- `1449-1452`：`added: [UI] kingdom names on map now show banner` / `culture …` / `clan …` / **`alliances names on map will show their banners`**
- `1474`：`added: [PC/UI] added tooltip for enabled alliance zone layer`
- `1488`：`added: [PC/UI] hotkey to select alliance zones on [X]`（同段 `[Z]` 文化 `1487`、`[C]` 王国 `1489`、`[V]` 村庄 `1490`、`[B]` 氏族 `1491`）
- `1367-1368`：`added: new power: show alliance list` / `show alliance zones`
- `1373-1379`：联盟 + 五级（`alliance level 1. Max warriors +5` … `level 5. Max unit level +1`）
- `1385`：`new window for culture logo and color customization`（**全表没有对应的"联盟颜色自定义"行**，但截图里确有，见 4.3）
- `1525`：`added: a few more darker color sets for kingdoms(alliances and clans as well)`

Steam 公告 **2023-02-09「Upcoming new mechanic: Alliances」**（`https://steamstore-a.akamaihd.net/news/externalpost/steam_community_announcements/5036749277230113481`，取回 2026-12-11）原文：

> Alliances offer a way for kingdoms to come together and form non-aggression pacts. … **Each alliance will have its own generated banner and color on the map.** And to make navigating the all these layers(including cultures, kingdoms, cities and clans) simpler, we have added shortcuts for switching between map layers.

→ **联盟 = 有自己旗、自己地图色、自己图层、自己快捷键的独立 meta；成员国保留自己的旗和色。**

### 4.2 一手：0.22.0（The Grand NK-86 Memorybox，2023-06-05）给联盟加了名牌

- Official changelog `1177-1181`：`added: new nameplate for cultures` / `alliances` / `cities` / `capitals` / `clans`（五项分列）
- Steam 公告 0.22.0 原文（同期）合成一条：`New nameplate for cultures, alliances, cities, capitals, and clans`；同版还有 `Removed transparency from nameplates`、`Shadow for nameplate text`、**`Leader face of city reflects city's mood`**、`Revamped the color sets for better distinguishability`、`Increased total number of color sets to 88 instead of 83`、`New capital icon`、`More variety to alliance name generator`
- `1127` @ 0.22.6：`changes: banner for kingdom nameplate is a bit smaller now`

→ 0.22.0 起原版**有"联盟牌"这一级**，且城牌上的"脸"是**城主的脸（随心情变）**，不是联盟标记。

### 4.3 一手：官方公告内嵌截图（已下载并逐张读像素）

URL 形如 `https://clan.akamai.steamstatic.com/images/39496096/<hash>.png`（0.21.0 / 0.22.0 公告内嵌，取回 2026-12-11）：

| 截图 | 内容（逐字读数） |
|---|---|
| `alliance_1.png` | **联盟窗口**：标题栏 `Alliance of Strong`；左上大联盟旗 + 编辑铅笔；`Founders×2 / Founder Kingdoms×2 / Founded 0, 1 of Crabuary`；数值行 沙漏`74` `Lv 5` 剑`385` 房`455` / 火`4` 刺`19` 人`1761` 区域`1695`；格言 `Mind of stone`；进度条 `150/150`；**底部一排 4 面成员王国旗，4 种各自不同的颜色**（洋红 / 蓝 / 淡紫 / 橙） |
| `alliance_2.png` | **`Customize Alliance Banner`** 面板，三行：`Banner background 10/17`、`Alliance Icon 2/15`、`Alliance Color 1/83` |
| `alliance_3.png` | **开着联盟图层的地图**：一块横向联盟牌居中压在领地上，读作 `🛡 Alliance of Strong 1732 🛡`（左盾徽 + 联盟名 + 人口 + 右联盟旗）；成员城仍是**自己的**王国 pin（灰白盾 + 编号 114/99/31/21/38/28/34/32/1/36/64/101/32 与粉色单位 pin），没有被涂成一个颜色；另有一块独立的城牌 `🛡 Nedouz 492 🩷5`；右下角联盟 tooltip 卡 `Alliance / Alliance of Strong / Mind of stone / Age 74 / Level 5 / Warriors 813 / Population 1732 / Kingdoms 4 / Buildings 484 / Zones 1704` |

→ **联盟的颜色/图标/底纹是"联盟这一级"的资产**（`Alliance Color 1/83`），不是给成员城换皮。

### 4.4 一手：原版在"单个城市 / 城牌"这一级怎么标联盟 → 不标

把 4.1–4.3 拼起来，能直接读出的原版结构是：

- 联盟身份挂在**联盟自己**：自己的旗、自己的色、自己的牌（`alliance_3.png` 的 `Alliance of Strong 1732` 牌）、自己的图层（`[X]`）、自己的窗口（`alliance_1.png`）。
- 成员城/成员国**保留自己的旗和色**（`alliance_1.png` 底部 4 面不同色的王国旗；`alliance_3.png` 里成员城是自己的王国 pin）。
- 城牌这一级的内容是：该城所属**王国**的旗 + 城名 + 人口，0.22.0 起加**城主的脸**（`Leader face of city reflects city's mood`）。**城牌上没有联盟字段。**

→ 答案：原版是"**联盟级一个标识**"，不是"每个城牌都挂一串联盟人头"。我们的现状（§三）恰好反过来。

### 4.5 一手：0.50.x / 0.51.x 后续改动（说明原版一直在强化"联盟这一级"）

- `0.50.1`（changelog `963-964`）：`added: can open meta window by clicking on nameplates`；`added: new map zones button toggle. Now you can turn on/off meta names and zones separately`
- `0.50.4`（`788`）：`Meta windows now show the number and % of different subspecies for kingdoms, cities, alliances, languages, cultures, and religions`
- `0.50.5`（`584`）：`added: when you hover over nameplate with disabled zones view - king/leader/armies icons would highlight`
- `0.51.0 – ArmyBox`（2025-09-11，changelog `350`）：`changes: changed nameplate art for alliances`；同版 `252-254`、`289-290`、`311`：`multi toggle for zones! … For alliances, kingdoms, cities, religions, cultures, languages, subspecies, clans, and families`、`you can now select meta objects from the map!`、`new power tabs for all meta objects`、`meta pins will now show for units of selected meta`、`[PC] Hotkeys [C] and [Ctrl+C] to toggle multi toggles for zones`
- 0.51.0 Steam 公告原文另有一条：`you can now toggle banner mode: full (like before) or minimal (banner only)`

### 4.6 二手与未取证

| 事项 | 判定 | 依据 |
|---|---|---|
| 前报告 `diplomacy-research.md:204`「地图上联盟成员城/旗为粉紫色，联盟旗带小徽章；联盟区域可单独开图层」 | **二手 / 不可引用为结论** | 该句挂 `[D7]`（0.21.0 公告），但公告原文无「粉紫」字样；所引截图 `assets/worldbox-diplomacy/n2023-02-09-alliances-1/3.png` 在本 worktree 已不存在（目录不存）；且与一手 `alliance_3.png`（成员城=自己的王国 pin）矛盾 |
| 原版"联盟成员城整体染色/高亮"的弱形式 | **未取证** | changelog 全表 `(?i)pink\|purple\|tint` 只命中 `2435: fixed: living houses were sometimes pink`、`3222: … special worldbox cursor with working pinkie(!)`；`(?i)banner` 无相关行 |
| 原版联盟是否存在"联盟成员城"的统一 pin | **未取证** | 只有 0.51.0 的 `meta pins will now show for units of selected meta`（讲的是**选中 meta 的单位**显示 pin），未说明"城牌上加联盟标记" |
| 社区维基 | **未取证** | `https://wb.miraheze.org/wiki/Alliance` → HTTP 403（带 Chrome UA、danger-full-access 仍 403）；`https://worldbox.fandom.com/wiki/Alliance` → 连接超时 |
| 站内/通用搜索 | **未取证** | `web_search` → `DeepSeek API error (HTTP 402): Insufficient Balance`；`web_fetch` → `TypeError: fetch failed`；`duckduckgo.com/html` → 超时；`superworldbox.com/wiki` 与首页 MD5 完全相同（不存在独立 wiki） |
| 原版联盟成立耗时 / 升级耗时 / 战争策划公式 | 沿用前报告 | `docs/reports/diplomacy-research.md` §9 已列"未查到"，本条不重复取证 |

## 五、玩家视角问题清单

只看"玩家在屏幕上会遇到什么"，不评价设计好坏，不给方案。

### P1 · 一块牌上一行头像，其实是三种东西 · 严重

- **场景**：玩家看一座**盟友首都**的城牌。
- **看到什么**：左端一行 3～5 个等大方格，紧贴、共用一圈外轮廓（`NameplateLayout.java:153-159`）。其中第 0 格是城主的脸，第 1 格可能是有主的盟国（也是人脸），第 2 格可能是无主的盟国（纯色方块），第 3 格可能是「+N」（`NameplateRenderer.java:1534` / `:1542`；`AllyCell.crest()`）。
- **为什么反直觉**：同一行、同尺寸、同间距、同外框 → 玩家必然读成"一类东西的几个成员"。实际是"一个人 + 若干国家"混排，且**有主的画脸、无主的画色块**，同一行的语义不统一。
- **代码位置**：`NameplateRenderer.java:1527-1543`、`NameplateLayout.java:128-159`

### P2 · 联盟格是花色的，读成"一堆不同国家"而不是"一个联盟" · 严重

- **场景**：玩家看一块属于某个联盟的城牌。
- **看到什么**：每个盟友格一个颜色，全是各盟国自己的王国色（`NameplateRenderer.java:1541-1542`）。整个屏幕上，这个联盟没有任何统一的颜色、旗帜或名字出现。
- **为什么反直觉**：玩家被要求"认出这是一个联盟"，但画面提供的唯一线索是一组**互不相同**的颜色——颜色在这里是"区分各国"的信号，不是"归为同一联盟"的信号。
- **加剧点**：联盟自己的颜色根本没传到客户端（`DiplomacyViewPayload.java:62` 无颜色字段；`client` 包引用 `sim.Alliance` 命中 0），所以想让画面出现联盟色，当前**数据链上就没有**。

### P3 · 想知道"这个城属于哪个联盟、几级"，要跨三个界面且都不完整 · 严重

- **场景**：玩家指着地图上一座城问"它是哪个联盟的、几级"。
- **看到什么**：
  1. 城牌：0 个字（§3.2）；
  2. 选中这座城，HUD 面板给 `联盟等级` → `第 3 级` 或 `无`（`SelectionPanel.java:227-233`、`panel.html:37-40`）——**有级无名**；
  3. 按 `B` 开外交面板，给 `「北方同盟」3 级，成员 甲、乙`（`DiplomacyScreen.java:532`）——**有名有级，但只列玩家自己所在的联盟**（`DiplomacyService.java:217` 的 `alliance.has(polityId)` 过滤）。
- **为什么反直觉**：玩家最自然的问法是"这块地上的城归谁"，答案被拆到两个面板，且第二个面板**结构上答不了第三方联盟**。若这座城属于两个 AI 王国的联盟，玩家永远查不到那个联盟叫什么。
- **附加缺口**：外交面板只显示 3 行（`ALLIANCE_ROWS = 3`，`DiplomacyScreen.java:52`），而载荷上限是 8（`ALLIANCE_LIMIT = 8`，`DiplomacyViewPayload.java:106`）——超过 3 个联盟时，第 4 个起在界面上不存在。

### P4 · 外交面板把「本作未实现」直接贴到联盟行尾 · 严重

- **场景**：玩家按 `B` 打开外交面板，看联盟那一栏。
- **看到什么**：`「北方同盟」1 级，成员 甲、乙 · 本作未实现`（`DiplomacyScreen.java:593-597` 拼接 `worldbox.diplomacy.alliance.na`，中文 `本作未实现` / 英文 `not implemented yet`，`lang/zh_cn.json:230`）。
- **为什么反直觉**：玩家读到的是"**结盟这件事**没做"，实际想表达的是"**这一级的加成**没实现"（`AllianceBonuses.hasImplementedEffect()`，`sim/AllianceBonuses.java:70`，只覆盖护甲/伤害/单位等级）。句子主语是"联盟"，尾巴却是"未实现"，玩家会把功能整体判死。
- **代码位置**：`DiplomacyScreen.java:593-597`

### P5 · 地图联盟图层：3 个假色循环，玩家对不上任何联盟 · 严重

- **场景**：玩家切到联盟图层看势力分布。
- **看到什么**：几片领地变成 `#2A6BFF` / `#9CFF00` / `#00FFC8` 之一（`MapLayerColors.java:41-43`）；第 4 个联盟与第 1 个**同色**（`:121` 的 `g % 3`）；这些颜色与外交面板里那个联盟**没有任何对应关系**。
- **为什么反直觉**：颜色的用途是"同一联盟=同色"，但只有 3 色 → 一旦场上联盟超过 3 个，"同色"这个信号就**同时表示"同一联盟"和"不同联盟"**，信息自相矛盾。而且没有图例，玩家不知道自己在看什么色。
- **同一处**：落单政体直接退回王国色（`MapLayerColors.java:174` 跳过 `size() < 2` 的分组，`:125` 回退王国色），于是图层上"没被涂色的领地"既可能是"没入盟"，也可能是"王国色恰好接近"，玩家分不清。

### P6 · 切图层只能敲命令，且切完没有任何指示 · 严重

- **场景**：玩家想用联盟图层。
- **看到什么**：必须敲 `/worldbox view maplayer alliance`（`ViewCommands.java:97-108`、`:418`）。没有键位（`DiplomacyKeys.java:39` 只有 `B`；全仓 `GLFW_KEY_X` 0 命中）。切完之后只有一条命令回显 `图层 alliance（联盟）`（`ViewCommands.java:421` / `:427`），HUD 上**没有常驻指示**（`MapLayerMode.label()` 只在命令回显里被调用），全仓 legend/图例 **0 命中**。
- **为什么反直觉**：图层是一个"持续生效的全局状态"，玩家可能切完就忘，然后对着变色地图猜；也没有任何东西告诉新玩家"这个模式存在"。原版 0.21.0 就给了 `[X]`（一手，§4.1），并配了 tooltip（`1474`）。
- **额外**：`B` 被外交面板占用（`DiplomacyKeys.java:39`），`L` 被进度占用，所以"联盟"这条线上目前没有任何键位入口。

### P7 · 附庸有两种可读标记，联盟一种都没有；可"平级"的联盟反而更难认 · 严重

- **场景**：玩家比较两块牌——一块有附庸，一块属于某联盟。
- **看到什么**：附庸牌上，名字多了「附庸·」前缀、下方多一档 2/3 尺寸的小格、中间一条「└」连线（`NameplateRenderer.java:1506-1511`、`:1206`、`:1553`；`NameplateLayout.java:172`）——**两条通道**。联盟牌上只有一排头像格，没有前缀、没有独立档、没有连线——**一条通道**。
- **为什么反直觉**：附庸是"下级关系"，玩家一眼能读出"这块牌有附庸"；联盟是"平级关系"，玩家读不出"这块牌属于某个联盟"。也就是说，**关系越强的标识挂在越弱的关系上**。
- **注**：这是现状陈述，不涉及该不该改。

### P8 · 一条联盟被画了 N 遍（N = 该联盟的城数）· 次要

- **场景**：一个 4 国联盟、每国 3 城，共 12 块城牌。
- **看到什么**：每块城牌的头像块都把自己的盟友各画一次（`NameplateRenderer.java:1463-1465` 每城独立调 `allyCells`），同几组头像在屏幕上重复 12 次。
- **为什么反直觉**：玩家看到的是"12 块牌都在说同一件事"，而这件事只需要说一次。原版是在**联盟自己那一块牌**上说一次（`alliance_3.png` 只有一块 `Alliance of Strong 1732`），我们这里没有"联盟牌"这个概念，只能靠逐城重复。
- **代码位置**：`NameplateRenderer.java:1441-1467`（`collect` 在 `:1447` / `:1455` 两轮 `for (CityInfo city ...)` 里逐城建牌）

### P9 · 「联盟」这个图标在任何界面上都不存在 · 次要

- **场景**：翻遍 HUD 面板（选城 / 状态 / 事件日志 / 外交 / 上帝 / 设置）。
- **看到什么**：联盟相关的行**一个图标都没有**。选城面板的 `联盟等级` 行是纯文字（`panel.html:37-40`，整份 `panel.html` 0 个 `<img>`）；外交面板整页 **0 个 `<img>`**（`diplomacy.html`）；`ally.png` 有 999 字节资源、登记在 `HudResources.java:63-65` 拷贝名单，但 java `icon("ally")` **0 命中**、html `icons/ally.png` **0 命中**。
- **为什么反直觉**：同类信息（人口 / 食物 / 兵力 / 城墙 /  territoire）在选城面板都有行首小图标（`selection.html:15-75`），唯独"联盟"这一行没有——玩家会以为这一行是次要字段。

### P10 · 联盟成立/升级事件在事件日志里没有专属呈现 · 次要

- **场景**：一个联盟成立或升到 3 级，玩家翻事件日志。
- **看到什么**：日志只有纯文本行（`worldbox.log.alliance_formed` / `worldbox.log.alliance_level_up`，`lang/zh_cn.json:21-22`），`eventlog.html` 里 `alliance` 命中 **0**，整页 `<img>` **0**。联盟与其他事件（战争、结盟信）混在同一个通用行池里。
- **为什么反直觉**：联盟升级是玩家应当被提醒的长期进度，纯文本混流里很容易被划过去。

### 本条**没有**发现的东西（明说，避免误读）

- 没有发现"两个不同来源的头像在同一牌上**画不出来**"的技术故障——能画，问题是**画出来读起来像一套**（P1）。
- 没有发现联盟数据缺失（名/级/成员/成立日都在，`DiplomacyViewPayload.java:62`）——缺的是**颜色**和**面向上帝视角的第三方联盟查询**。
- 没有做任何"该用哪个图标 / 该怎么画"的判断，也没有产出任何图标方案。

## 附录：命令与原始输出

工作目录：`C:/Users/Administrator/orca/workspaces/小游戏mod/item236-alliance-visual`（Orca worktree）。
分支基线：`git ls-remote origin refs/heads/master` → `de3713151e6d8163678641b24c8cbfe6027af711  refs/heads/master`（与本地 HEAD 一致；`git fetch` 被沙箱管道拒绝，改用只读 ls-remote 核对）。

### A1 图标资源清单（16 个 PNG）

```
PS> Get-ChildItem '…/textures/gui/icons' -Filter *.png | % { "{0} {1}B" -f $_.Name,$_.Length }
ally 999B / army 384B / city 418B / clock 677B / crown 992B / day 530B / food 956B / happiness 796B /
population 696B / speed 613B / target 363B / tech 858B / territory 1253B / tier 494B / troops 1027B / walls 872B
```

### A2 逐图标引用计数

```
PS> # 逐图标：java 命中 icon("名")，页面命中 icons/名.png（295 java / 9 页面 / 16 PNG）
ally 0/0 · army 1/2 · city 1/2 · crown 1/2 · territory 0/2
clock day food happiness population speed target tech tier troops walls：java 0 / html 各 1
```

### A3 `ally` 零引用的两条独立取证

```
PS> (java | 'icon("ally")').Count → 0 ；(页面 html/css | 'icons/ally\.png').Count → 0
PS> Select-String …/HudResources.java -Pattern 'ally'
65: "tech", "tier", "walls", "territory", "troops", "target", "crown", "ally");
```

### A4 联盟在名牌上的入口（全部命中行）

```
PS> Select-String -Path 'src/main/java/com/yumo233/worldbox/client/ui/NameplateRenderer.java' -Pattern 'allyCells\(|AllyCell\.(leader|ally|vassal)\('
（其余 14 处均为读 plate.allyCells() 的绘制/测量点：396 477 513 559 597 625 667 986 1134 1147 1162 1215 1218 1288）
1463: List<AllyCell> cityCells = allyCells(polities, polity, capital);
1483: List<AllyCell> armyCells = allyCells(polities, polity, true);
1527: private static List<AllyCell> allyCells(Map<Integer, PolityInfo> polities,
1534: cells.add(AllyCell.leader(ownerUuid(self), self.colorArgb()));
1542: cells.add(AllyCell.ally(ownerUuid(ally), color));
1560: cells.add(AllyCell.vassal(vassal.colorArgb()));
```

→ 注意：`allyCells` 的产出只有 `leader` / `ally` / `vassal`，**没有任何一处往牌面写联盟名字或联盟等级**。

### A5 附庸的两条通道

```
PS> Select-String -Path 'src/main/java/com/yumo233/worldbox/client/ui/NameplateRenderer.java' -Pattern 'vassalMarkedName|vassalCells|drawVassalTier'
1460 vassalMarkedName(city.name(), polity) / 1464 cityVassals = vassalCells(...) / 1484 armyVassals = vassalCells(...)
1506 vassalMarkedName(...) 定义 / 1553 vassalCells(...) 定义 / 1206 drawVassalTier(...) 定义 / 1142 调用处
```

### A6 联盟色没传到客户端

```
PS> Select-String -Path 'src/main/java/com/yumo233/worldbox/net/DiplomacyViewPayload.java' -Pattern 'record AllianceView'
62: public record AllianceView(int id, String name, int level, long foundedDay, List<String> members)
PS> (Get-ChildItem -Recurse 'src/main/java/com/yumo233/worldbox/client' -Filter *.java | Select-String -Pattern 'sim\.Alliance\b' | Measure-Object).Count
0
```

### A7 地图联盟图层的取色

```
PS> Select-String -Path 'src/main/java/com/yumo233/worldbox/client/ui/MapLayerColors.java' -Pattern 'ALLIANCE_COLORS\[|ALLIANCE_COLORS = '
41: public static final int[] ALLIANCE_COLORS = {
121: groupColor[g] = ALLIANCE_COLORS[g % ALLIANCE_COLORS.length];
```

### A8 图层切换：只有命令，无键、无指示、无图例

```
PS> Select-String …/ViewCommands.java -Pattern 'literal\("maplayer"\)'
97: .then(Commands.literal("maplayer")
PS> (… 'GLFW_KEY_X').Count → 0 ；(… '(?i)legend|图例').Count → 0
PS> MapLayerMode.current() 调用点：ViewCommands.java:419 / TerritoryArtLayer.java:134 / TerritoryOverlayRenderer.java:132
```

### A9 外交面板的联盟行与「本作未实现」

```
PS> Select-String …/DiplomacyScreen.java -Pattern 'ALLIANCE_ROWS =|alliance\.row|alliance\.na'
52: ALLIANCE_ROWS = 3 / 532: text("worldbox.diplomacy.alliance.row", alliance.name(), / 597: line + " · " + text("worldbox.diplomacy.alliance.na")
PS> Select-String …/DiplomacyViewPayload.java -Pattern 'ALLIANCE_LIMIT =|MEMBER_LIMIT ='
106: ALLIANCE_LIMIT = 8 / 110: MEMBER_LIMIT = 16
PS> Select-String …/lang/zh_cn.json -Pattern 'alliance'
21 log.alliance_formed / 22 log.alliance_level_up / 34 panel.alliance「联盟等级」/ 41 panel.alliance_level「第 %s 级」/ 190 diplomacy.alliances「联盟」
229 diplomacy.alliance.row「「%s」%s 级，成员 %s」/ 230 diplomacy.alliance.na「本作未实现」
（240 kind.alliance / 241 kind.break_alliance / 253 verb.alliance / 254 verb.alliance_break 为命令回显用）
```

### A10 联盟名在客户端只被外交面板与 AI 顾问读到

```
PS> Select-String … 'alliance\.name\(\)'
advisor/MailDigest.java:126 / DiplomacyScreen.java:532
```

### A11 选城面板的联盟行

```
PS> Select-String …/panel.html -Pattern 'alliance|<img'
37: <div class="wb-row wb-selcity" id="sel-row-alliance"> / 38: lb-alliance = worldbox.panel.alliance / 39: sel-alliance / 40: </div>
（同命令里 <img> 命中 0 —— 整份 panel.html 没有图标）
PS> (…/diplomacy.html -Pattern '<img').Count → 0 ；(…/eventlog.html -Pattern 'alliance').Count → 0
```

### A12 关键常量与上限

```
PS> Select-String -Path …/NameplateLayout.java / …/SimRules.java / …/AllianceBonuses.java -Pattern '常量名'
NameplateLayout.java: 50 PLATE_HEIGHT=20 / 56 CREST_RADIUS=11 / 64 AVATAR_SIZE=18 / 153 ALLY_BLOCK_BOX=2*18 / 156 MAX_ALLY_CELLS=5 / 159 ALLY_BLOCK_TEXT_GAP=4 / 172 VASSAL_TIER_MAX_CELLS=3
SimRules.java:271 ALLIANCE_LEVEL_UP_DAYS=20
AllianceBonuses.java:70 hasImplementedEffect()
```

### A13 一手取证的两条命令（网络直取）

```
PS> Invoke-WebRequest -UseBasicParsing -Uri 'https://superworldbox.com/changelog' -Headers @{'User-Agent'='Mozilla/5.0 … Chrome/120'} -OutFile .tmp-review/tmp_changelog.txt
PS> (Get-Content .tmp-review/tmp_changelog.txt).Count  →  4292
PS> Invoke-WebRequest -UseBasicParsing -Uri 'https://api.steampowered.com/ISteamNews/GetNewsForApp/v2/?appid=1206560&count=150&maxlength=0' -OutFile .tmp-review/steamnews.json
PS> $j = Get-Content .tmp-review/steamnews.json -Raw | ConvertFrom-Json; $j.appnews.newsitems.Count  →  66
```

（两条命令均在 `sandbox_permissions: danger-full-access` 下执行；workspace-write 下 `Invoke-WebRequest` 所有 TLS 请求报 `System.ComponentModel.Win32Exception: 安全包中没有可用的凭证`，`curl.exe` 被沙箱直接拒绝。）

### A14 未取证的失败路径（原样记录）

```
https://wb.miraheze.org/wiki/Alliance        → HTTP 403 Forbidden（Chrome UA + danger-full-access 仍 403）
https://worldbox.fandom.com/wiki/Alliance     → 连接超时
https://duckduckgo.com/html/?q=worldbox+alliance → 超时
https://superworldbox.com/wiki                → 与首页 MD5 完全相同（无独立 wiki）
web_search                                    → DeepSeek API error (HTTP 402): Insufficient Balance
web_fetch                                     → TypeError: fetch failed
```

## 附：本条未做的取证（供后续接手的边界）

- 原版联盟"成员城是否被染成联盟色"的**弱形式**（高亮、描边、pin 换色）无法用一手材料确认或否认；已知 0.51.0 的 `meta pins will now show for units of selected meta` 指的是**选中联盟后其单位显示 pin**，不是城牌加联盟标记。
- 前报告 `docs/reports/diplomacy-research.md` §9 的未查项（联盟成立耗时、升级耗时、战争策划公式、世界日志 UI）本条不重复；其中「原版无附庸」「原版无停战期」两条沿用前报告结论。
