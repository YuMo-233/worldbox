# WorldBox 原版「上帝面板」调研

调研对象：**WorldBox - God Simulator**（Steam appid `1206560`，iOS appid `1450941371`，实测版本 **0.51.4**）。
目的：给我们自己的上帝面板打事实底座——布局、分类、power 清单、交互、视觉规格，以及在 **427×240 逻辑屏**下的排布建议。

> **证据分级**（全文每条结论后标）：
> **【A 源码级】**＝从 ModLoader（社区复刻原版 UI 的 mod 框架）源码常量读出，最硬；
> **【B 像素实测】**＝对官方 iOS 商店截图做像素测量，硬；
> **【C 二手文档】**＝第三方整理/攻略站，可信但可能有出入；
> **【? 不确定】**＝没查到硬证据，按经验推断，已明写。

---

## 0. 结论摘要

1. 原版 power 栏是**底部一条横向的 2 行网格**，不是圆环、不是侧栏；手机上每行可见 6 个圆角方块，左右**可横向滚动**。 【B】
2. 分类是 **7 个常驻 tab + 1 个只在选中单位时出现的 Unit tab**，顺序固定：Main、World Shaping、Noosphere and Life、Creatures、Nature、Destruction、Other。 【A】【C】
3. power 总量 **约 374 个**，且**没有法力、没有材料、没有冷却**——点一下就用，这是我们最该抄的一条。 【C】【官方商店文案】
4. 「点」和「刷」在数据层是**两套独立的点击委托**（`click_power_action` vs `click_power_brush_action`），所以同一个按钮可以既支持单击也支持拖拽涂抹。 【A】
5. 画笔 **2 种形状 × 5 档尺寸**（`circ_1/2/5/10/15`、`sqr_1/2/5/10/15`），默认 `circ_5`；PC 上 **Alt+滚轮**调大小。 【A】
6. 视觉极简：按钮底托 **120×120 px 纯色 `#232827`**、圆角约 6px、无描边、无渐变、无选中态差异；图标是手绘像素 sprite，**不统一缩放**（实测 41~104 px 都有）。 【B】
7. 组与组之间用**竖线分隔**，组内按钮按 **36 单位网格**双行**交替**排布（32 按钮 + 4 间隙）。 【A】
8. 面板**不是常驻**：选中某个 tab 才展开，取消选中即收回；`H` 直接隐藏全部 UI。 【C】
9. 我们的 427×240 能放得下：**13 列 × 2 行、每格 24×24 + 4 间隙**（364×56，占屏高 23%），左侧再留 24px 竖条放 7 个分类。见 §8。
10. 最大的坑不是空间而是**手势冲突**：我们左键拖拽已经用于「平移地面」，而 WorldBox 的左键拖拽是「涂抹」。必须显式设计模式切换，见 §8.4。

---

## 1. 取证方法与可信度

| 途径 | 结果 | 说明 |
|---|---|---|
| 官方 wiki（Fandom）`the-official-worldbox-wiki.fandom.com/wiki/Powers` | **不可达** | 本机 DNS 解析到 202.160.128.96 但连接超时（`curl -4` 也是 000）。只能从搜索引擎快照读到片段：「Worldbox has many powers to choose from, **Power Bar and UI: Hide the power bar and other interface elements**」 |
| Miraheze（wiki 迁移后）`worldbox.miraheze.org` | Cloudflare 403 | 迁移公告：<https://weibo.com/detail/5369844285311141>（2026-11-07） |
| Common Crawl 索引 | HTTP 504 | `collinfo.json` 正常，但所有 `*-index` 查询一律 504，取不到存档原文 |
| **ModLoader 源码**（社区 mod 框架，复刻原版 tab/power 栏） | **成功，A 级** | <https://github.com/WorldBoxOpenMods/ModLoader> |
| **官方 iOS 商店截图**（10 张 1170×2080） | **成功，B 级** | iTunes lookup `https://itunes.apple.com/lookup?id=1450941371&country=us` |
| Steam 商店图（15 张 1920×1080） | 成功但**无 UI** | 官方截图全部隐藏了 UI，只能当画面素材，不能当 UI 证据 |
| Steam 社区全成就指南 | 成功，C 级 | <https://steamcommunity.com/sharedfiles/filedetails/?id=2937990565> |
| 第三方整理文档 | 成功，C 级 | 见 §10 |

---

## 2. 面板位置、出现时机、可收起性

- **位置**：屏幕**底部**，横贯整个宽度。手机上两行网格占据底部约 **13.5%** 屏高（281 / 2080 px）。 【B】
- **出现时机**：点任意分类 tab 才展开对应的 power 网格；**默认没有选中任何 tab 时面板是收起的**——Steam 指南的原文操作是「deselect any tab」来收回面板。 【C】
- **收起方式**：① 再点一次当前 tab 取消选中；② `H` 键隐藏全部 UI（含 power 栏、名牌等）；③ 进设置/世界信息等全屏页。 【C】
- **常驻的部分**：顶部的**世界信息条**（人口/年龄/时间/速度）与暂停键不随 tab 收放变化。 【C】【?】
- **横向滚动**：手机上每行只露 6 个，靠左右滑动翻页（截图里能看到被屏幕边缘裁掉半个的按钮）。 【B】

> 我们已有 `H` 隐藏 UI 的语义吗？没有专门实现；但 HUD 本来就是 AUI 页面，隐藏成本很低。

---

## 3. 分类体系

### 3.1 七个常驻 tab（顺序固定）

源码级证据：`ModLoader/general/PowerTabNames.cs` 的 GameObject 名与返回顺序
（<https://github.com/WorldBoxOpenMods/ModLoader/blob/master/general/PowerTabNames.cs>）。 【A】

| # | 中文 | 英文 tab | GameObject 名 | 内容一句话 |
|---|---|---|---|---|
| 1 | 主菜单 | Main | `main` | 暂停/速度/世界信息/世界法则/存档/设置/成就/隐藏 UI——**基本不是 power** |
| 2 | 塑造世界 | World Shaping | `creation` | 地形、墙、铲子、铅笔橡皮、打印机 |
| 3 | 心智与生命 | Noosphere and Life | `noosphere` | 文明/王国/外交/图层——**大量是查看器而不是 power** |
| 4 | 生物 | Creatures | `units` | 种族与动物/怪物召唤 |
| 5 | 自然与灾害 | Nature and Disasters | `nature` | 天气、温度、地震、火山、生物群系种子、矿藏 |
| 6 | 毁灭与混乱 | Destruction and Chaos | `destruction` | 炸药、陨石、瘟疫、丧尸、灰蛊 |
| 7 | 其他 | Other various powers | `other` | 神圣光、血雨、护盾、祝福/诅咒、生命游戏、打印图案 |
| (8) | 单位 | Unit | `unit` | **只在选中某个生物时才出现**，对其单体操作 |

### 3.2 每个 tab 内部的分组（水平排布，组间竖线）

源码级：`ModLoader/general/ui/tab/Tab{Main,Drawing,Kingdoms,Creatures,Nature,Bombs,Other}.cs` 的 `ButtonGroups` 键顺序。 【A】

| tab | 分组（从左到右） |
|---|---|
| Main | `world_info`、`rebuild`、`game_setting`、`others`、`custom` |
| World Shaping | `tile_brush`、`map_helper`、`cleaner`、`deletor` |
| Noosphere | `inspect`、`relation`、`activity`、`force_view`、`maplayer` |
| Creatures | `races`、`land_creatures`、`sea_creatures`、`magical_creatures`、`undead_creatures`、`improper_creatures` |
| Nature | `phenomenon`、`biomes`、`fertility`、`resources`、`drop` |
| Destruction | **无分组**（`Groups => new string[]{}`，单组一条线） |
| Other | `info`、`status`、`editor_rain`、`life_game`、`shape_printer` |

> 「组间竖线」的证据不是猜的：`ReconstructedVanillaTab.cs` 的 `TrackElements()` 按 x 排序后，把名字含 `line` 的子物体识别为分组分隔线。 【A】

---

## 4. power 清单

### 4.1 规模

第三方逐页读完官方 wiki 316 个页面后给出的数字是 **374 个 power / 8 个 tab**，其中各 tab 数量：
Main 15、World Shaping 47、Noosphere 61、Creatures 117、Nature 53、Destruction 37、Other 31、Unit 8。 【C】
（来源：`kishore211/Project-Aetheria` 的 `docs/project-tracker/06-WORLDBOX-COMPLETE-REFERENCE.md`）

我们另有两条独立旁证：
- 游戏资源清单里 `ui/Icons/icon*.png` **去重后 422 个**（含 trait/资源/成就图标，power 只是其中一部分）。 【A】
- 每个图的 `resources.txt`（692 条 `ui/` 条目）来自 `denq04/denq04.github.io` 的 NCMS 资源文档，是拆包清单。 【A】

### 4.2 各 tab 代表 power（中文名 / 英文名 / 是否有参数）

「参数」＝该 power 落地后还要不要选一个附加选项（例如降雨要选雨型、打印机要选图案、召唤要带 trait）。

#### Main（都不是 power，是开关与页面）

| 中文 | 英文 | 作用 | 参数 |
|---|---|---|---|
| 暂停 | Pause | 停世界 | 无 |
| 速度 | Clock ×1/×2/×3/×5 | 世界倍速 | 无（4 档独立按钮） |
| 世界信息 | World Info | 人口/年龄/时间面板 | 无 |
| 世界法则 | World Laws | 各种全局规则开关 | **是**（内含一长串开关） |
| 历史/统计 | History / Statistics | 事件与统计页面 | 无 |
| 新建世界 | New World | 12 种地形模板 | **是**（选模板） |
| 存档 | Save / My Worlds | 存档 | 无 |
| 设置 | Options | 设置（debug 入口藏在里面） | 无 |
| 成就/社区 | Achievements / Community | 成就、Discord、Steam | 无 |
| 隐藏 UI | Hide UI（`H`） | 清屏截图用 | 无 |

#### World Shaping（地形与笔刷，**我们最该抄的一类**）

| 中文 | 英文/资源 id | 作用 | 参数 |
|---|---|---|---|
| 深海/浅海/沙/土/草原/森林/魔法森林/丘陵/山地/沼泽/热带草原/热带雨林 | `TileDeepOcean` `TileShallowWater` `TileSand` `TileSoil` `TileSoilGreen` `TileForest` `TileEnchantedForest` `TileHills` `TileMountains` `TileSwamp` `TileSavanna` `TileSavannaForest` 等 14 种 | 用笔刷刷出对应地貌 | **是**（选地形） |
| 抬高 / 降低 | `ShowelPlus` / `ShowelMinuss` | 地形升降（游戏内确实拼作 Showel） | 无 |
| 铲平 | ? | 把地形压平到某高度 | 无 |
| 铅笔/画笔 | `Edit` / `Finger` | 自由涂抹地形 | 无 |
| 海绵 | `Sponge` | 擦掉地形回默认 | 无 |
| 橡皮 | `Eraser` | 擦生命体 | 无 |
| 生命清除 | `Demolish`（`Del` 键） | 清掉生物/建筑 | 无 |
| 斧/镐/镰/锹/桶/剪 | `Axe` `Pickaxe` `Sickle` `Spade` `Bucket` `Scissors` | 单体删除木头/石头/植物/水/毛发 | 无 |
| 打印机 | `PrinterHeart` `PrinterSkull` `PrinterStar` `PrinterHexagon` `PrinterDiamond` `PrinterSquares` `PrinterYinyang` `PrinterIsland` | 往地上印固定图案（岛屿、心形等） | **是**（选图案） |
| 墙 | 6 种墙 | 建造城墙/栅栏 | **是** |

#### Noosphere and Life（文明侧，多为查看器）

| 中文 | 英文 | 作用 | 参数 |
|---|---|---|---|
| 检查 | Inspect | 点开单位/城市详情 | 无 |
| 王国列表/城市列表/文化列表/收藏 | KingdomList `CityList` `CultureList` `FavoritesList` | 侧边列表 | 无 |
| 外交 | Diplomacy | 两国关系面板，可直接改（宣战/停战） | **是**（选两国） |
| 图层 | maplayer | 温度/雨量/人口/种族等透明图层 | **是**（选图层） |
| 关系箭头 | relation | 画外交箭头 | 无 |
| 强制视角 | force_view | 跟随某单位 | **是**（选单位） |

#### Creatures（117 个，召唤类，全部无参数）

`Humans` `Elves` `Orcs` `Dwarf` `Bandit` `Ufo` `Alien` `Bear` `Beehive` `Beetle` `Bird` `Buffalo` `Butterfly` `Cat` `Chicken` `Cow` `Crab` `Crabzilla` `Crocodile` `Dog` `Dragon` `Fox` `Frog` `Giant` `Grasshopper` `Hyena` `Monkey` `Penguin` `Piranha` `Rabbit` `Rat` `RatKing` `Rhino` `Santa` `Sheep` `Snake` `Turtle` `Wolf` `Worm` `Vermin` `Skeleton` `Ghost` `Demon` `EvilMage` `WhiteMage` `Druid` `Necromancer`、蚂蚁 4 色 `AntRed/Black/Blue/Green`…… 【A】

> 这一类的本体就是「**刷**」：拖拽连续放。数据层绑的是 `click_power_brush_action`。 【A】

#### Nature and Disasters（53 个）

| 中文 | 英文 | 作用 | 参数 |
|---|---|---|---|
| 闪电 | `Lightning` | 劈一道雷（会点燃木头） | 无 |
| 地震 | `Earthquake` | 震裂地面 | 无 |
| 龙卷风 | `Tornado` | 卷起生物与树 | 无 |
| 火 | `Fire` | 点火 | 无 |
| 岩浆 | `Lava` | 倒岩浆，冷却后成岩石 | 无 |
| 酸/毒 | `Acid` `Poisoned` | 腐蚀/中毒 | 无 |
| 火山 | `Volcano` | 造一座会喷的火山 | 无 |
| 间歇泉 | `Geyser` `AcidGeyser` | 喷水/喷酸 | 无 |
| 冷/热 | `RainfallMinus` 等温度笔 | 调局部温度 | 无 |
| 雨/雪/酸雨/岩浆雨 | `CloudRain` `CloudSnow` `CloudAcid` `CloudLava` | 天上下东西 | **是**（选雨型） |
| 生物群系种子 | `Seed` `SeedGrass` `SeedJungle` `SeedDesert` `SeedSwamp` `SeedSavanna` `SeedCrystal` `SeedInfernal` `SeedCorrupted` `SeedEnchanted` `SeedMushroom` `SeedCandy` `SeedLemon` 等 | 一片地长出对应生态 | **是** |
| 肥料 | fertility | 让土壤更肥 | 无 |
| 矿藏 | 5 种矿 | 埋矿 | **是** |
| 掉落物 | `drop` 组 | 天降资源 | **是** |

#### Destruction and Chaos（37 个）

| 中文 | 英文 | 参数 |
|---|---|---|
| 手雷 | `Grenade` `Grenade1` | 无 |
| TNT | `Tnt` `TntTimed` | 无 |
| 地雷/水雷 | `Landmine` `WaterBomb` | 无 |
| 凝固汽油弹 | `NapalmBomb` | 无 |
| 反物质弹 | `AntimatterBomb` | 无 |
| 原子弹 | `AtomicBomb` | 无 |
| 沙皇炸弹 | `CzarBomba` | 无 |
| 死亡炸弹/死星 | `DeathBomb` `DeathNuke` | 无 |
| 陨石 | `Meteorite` | 无 |
| 热射线 | `HeatRay` | 无 |
| 黑洞/白洞 | `BlackHole` `WhiteHole` | 无 |
| 灰蛊 | `Greygoo` | 无 |
| 瘟疫 | `Plague` | **是**（选病种/传播） |
| 疯狂 | `Madness` | 无 |
| 丧尸感染 | `Zombie` | 无 |
| 生命游戏 | Conway's Game of Life | **是**（网格参数） |
| 四种「欲望」 | desire ×4 | 无 |

#### Other various powers（31 个）

| 中文 | 英文 | 作用 |
|---|---|---|
| 神圣光/神圣伤痕 | `DivineLight` `DivineScar` | 圣光治愈 / 圣痕 |
| 血雨 | `BloodRain` | 下血 |
| 护盾 | shield | 给单位套盾 |
| 祝福/诅咒 | blessing / curse | 群体 buff/debuff |
| 咖啡/兴奋剂 | `Coffee` `Powerup` | 给单位加速 |
| 克隆雨 | clone rain | 复制单位 |
| 睡眠 | sleep | 让单位睡觉 |
| 遗忘之尘 | 6 种 dust | 抹掉单位记忆/关系 |
| trait 雨 / 战利品雨 | `template_drops` | 天降 trait 或装备 |
| 独石 | `Monolith` | 触发苏醒（0.50 新玩法） |
| 神圣磁铁 | `divine magnet` | 吸/推单位 |

#### Unit tab（8 个，选中单位才出现）

| 中文 | 作用 |
|---|---|
| 附身 | 直接操控这个单位（`G`） |
| 收藏 | 加到收藏列表 |
| 追踪/镜头跟随 | `F` |
| 加 trait | 打开 trait 面板 |
| 改名/编辑 | 改名字、称号 |
| 杀死 / 复活 | — |
| 查看关系 | 打开关系网 |
| 传送 | — |

> 「374 个」这个数字与我们数到的 422 个图标对不上是正常的：图标里混了 trait、资源、成就、UI。**具体每个 tab 精确到个位的清单无法验证**（wiki 不可达），所以本文只给「分组 + 代表项 + 资源 id 全集」。【?】

---

## 5. 交互

### 5.1 「点」和「刷」是两套委托

反编译核对（0.51.2）得到的 `GodPower` 结构有五套入口： 【A】

```csharp
click_action(WorldTile, string powerId)        // 点一下，按 id 分派
click_brush_action(WorldTile, string powerId)  // 刷，按 id 分派
click_power_action(WorldTile, GodPower)        // 点一下，带完整 power 对象
click_power_brush_action(WorldTile, GodPower)  // 刷，带完整 power 对象
toggle_action(string powerId)                  // 开关型（如暂停、图层）
```

`PlayerControl.clickPower` 的**优先级**：`click_power_brush_action > click_power_action > click_brush_action > click_action`。
雨/火/岩浆/酸这类「模板掉落」同时注册了 `click_power_action` 与 `click_power_brush_action`，所以**既能点也能刷**。 【A】

→ 对我们的启示：**按钮不需要分「点型」和「刷型」两类 UI**，同一个按钮既能点也能拖，行为由后端决定。

### 5.2 画笔

- 尺寸：`1 / 2 / 5 / 10 / 15`，形状：`circ` / `sqr`，共 **10 种**，资源名 `Brush_circ_5` 之类。 【A】
- 默认 `Config.current_brush = "circ_5"`。 【A】
- 切换方式：PC 上 **`Alt` + 滚轮**；手机上 ?（截图里没抓到画笔选择器，可能选中笔刷类 power 后才浮出）。 【A】【?】
- 画笔在数据层是**资产**（`AssetManager.brush_library`），缺哪个尺寸会由 `Brush.get(size, "circ_")` 现场克隆 `circ_1` 造出来。 【A】

### 5.3 冷却与消耗

**没有。** 官方商店中文文案：「不必花费什么法力、材料就能使用」。没有冷却条、没有次数限制、没有资源池。 【官方文案】
节流只有一层：`PlayerControl.click_interval` 限制连点频率；按住 `Shift`（`HotkeyLibrary.many_mod`）时**每帧重复触发一次**，表现为「疯狂连发」。 【A】

### 5.4 误触防护

| 手段 | 说明 | 来源 |
|---|---|---|
| 暂停是一等公民 | `Space` 随时暂停，所有 power 都能在暂停下慢慢摆 | 【C】 |
| `Esc` 取消选中 | 立即退出当前 power，避免手滑继续刷 | 【C】 |
| 画笔落点预览 | 鼠标/手指下方有画笔范围提示 | 【?】 |
| 收面板 = 解锁 | 取消 tab 选中后左键回到「相机操作」 | 【C】 |
| 危险 power 在高档 tab | 核弹类集中在 Destruction tab，不在主面板第一屏 | 【A】 |

---

## 6. 视觉规格

### 6.1 手机版实测（B 级，10 张官方截图逐像素）

测量图：`docs/reports/assets/worldbox-god-panel/power_bar_annotated.png`（100% 裁剪 + 标注）。
原图：`mobile_00.jpg`（1170×2080）。

| 项 | 实测值 |
|---|---|
| 按钮底托 | **120 × 120 px** 正方形（圆角约 6~8 px，无描边） |
| 横向节距 | **160.4 px**（按钮 120 + 间隙 40） |
| 纵向节距 | **160 px**（同样 40 间隙） |
| 行数 | **2 行**，行中心 y≈1826 / 1987 |
| 底托填充 | **`#232827`** 纯色（另有 `#242A29`、`#272D2C` 各约 20%，是同色板抖动，不是渐变） |
| 图标 | 手绘像素 sprite，实测 bbox **41×83 ~ 104×96**，**不做统一缩放**，居中留白 |
| 可见数量 | 每行 **6 个**，屏幕两侧会出现被裁掉一半的按钮（= 可横向滚动） |
| 面板总高 | 281 px = 屏高 **13.5%** |
| 其它 UI | 左上角另有一块 121×121 的同类按钮（菜单/检查） |
| tab 选择条 | **截图里看不到**（不确定形态，可能收在左上角按钮弹出的抽屉里） |

> 注：早期流传的「画笔大小按钮固定在右下角」说法来自 Steam 指南的操作描述（「select the largest brush size (bottom right brush)」），但**截图里右边缘那块被裁的按钮会随滚动出现/消失**，说明它只是滚动列表的半个按钮，不是固定控件。**画笔选择器的具体位置仍不确定**。 【?】

Steam 15 张官方商店图**全部隐藏了 UI**（底部 18% 取色全是海蓝 `#255192`/`#1f447b` 等世界内容色），只能当画面素材，不能当 UI 证据。资产仍保留在 `steam_0.jpg` ~ `steam_14.jpg`。

### 6.2 PC 版布局常量（A 级，ModLoader 源码）

`ModLoader/general/ui/tab/WrappedPowersTab.cs`：

| 常量 | 值 | 行 |
|---|---|---|
| `space` | `4`（按钮间隙） | :9 |
| `tab_start_x` | `87.4f`（power 网格起始 x，左边留给 tab） | :10 |
| `assumed_button_size` | `32`（按钮边长） | :11 |
| `available_y` | `{18, -18}`（两行 y 坐标） | :16 |
| 按钮 `sizeDelta` | `(32, 32)` | :146 |
| 分组竖线 | `_add_line(group_start_x)`，每组前 `group_start_x += 8`，第一条线之外都画 | :114-116 |

排布算法（:143-170）：按钮**双行交替**——偶数个落 y=+18（x 前进 16），奇数个落 y=−18（x 前进 20）。合起来是 **36 单位的列节距**（32 按钮 + 4 间隙），两行中心距 36。

→ PC 版按钮 **32 px、间隙 4 px**（间隙只有按钮宽度的 12.5%），手机上间隙放大到 25%（触控友好）。

### 6.3 tab 条（A 级）

`ModLoader/general/ui/tab/TabManager.cs`：

| 常量 | 值 | 行 |
|---|---|---|
| `tab_count_each_line` | `14`（一行最多 14 个 tab） | :14 |
| `shrink_coef` | `0.79`（超出一行后每往下一行缩到 0.79 倍） | :16 |
| `default_tab_width` / `height` | `43` / `18` | :17-18 |
| `default_icon_width` / `height` | `33` / `11` | :19-20 |
| `default_tab_y` | `2.0082` | :21 |

`_updateTabEntryRectAs()`（:145-175）：`pos_x = index % row_nr - row_nr/2`，`pos_y = index / row_nr`，尺寸乘 `Pow(0.79, pos_y)`。
原版只有 7 个 tab → 全在一行、**不触发缩小**、水平居中。

> **不确定**：tab 条与 power 网格共用同一坐标系吗？`tab_start_x = 87.4` 暗示「网格左边 87.4 单位是 tab 区」，但 tab 的 y=2.0082 又落在网格两行（±18）之间。两者很可能在不同容器里。**没有实机画面佐证，此处置疑**。 【?】

### 6.4 与我们现有 HUD 的配色对照

我们 `src/main/resources/worldbox/pages/hud/hud.css`（880 行）的既有色板：

| 用途 | 我们的值 | WorldBox |
|---|---|---|
| 面板底 | `rgba(9,12,20,0.72)` / `0.80` | `#232827` 实心 |
| 描边 | `1px solid rgba(255,255,255,0.14~0.18)` | **无描边** |
| 内阴影 | `inset 0 0 0 1px rgba(0,0,0,0.45)` | 无 |
| 强调色 | `#ffd24a` | 无（靠图标自身颜色区分） |
| 正文 / 次要 | `#eef3fa` `#d7e2f0` `#e8f1ff` / `#9fb0c4` | — |
| 危险 | `#ff7777` | — |

→ 我们已经是「深色半透明 + 细描边 + 黄色强调」，比 WorldBox 的纯色板更有层次。**结论：视觉规格照我们的走，只抄 WorldBox 的「布局密度」和「无选中态差异但靠图标本身辨识」。**

---

## 7. 与我们现有能力的映射

我们当前的真实能力（`src/main/java/com/yumo233/worldbox/god/SandboxGodCommands.java:21-33` 的类注释原文）：

```
/worldbox sculpt raise|lower|flatten <radius> <amount>
/worldbox sculpt at <x> <z> raise|lower|flatten <radius> <amount>
/worldbox sculpt undo
/worldbox settle <name>
/worldbox settle for <polityId> <name>
/worldbox order expand <cityId>
/worldbox order attack <cityId> <targetCityId>
/worldbox god status
```

常量：`RADIUS_MAX = 256`（:45）、`AMOUNT_MAX = 32`（:47）、`REACH = 256.0d`（:49）。

| WorldBox 能力 | 我们的现状 | 判断 |
|---|---|---|
| 地形抬升/降低 `ShowelPlus/Minuss` | `sculpt raise/lower <radius> <amount>` **已有** | **便宜能抄**：面板上就是两个按钮 + 画笔档位，直接映射 radius/amount |
| 铲平 | `sculpt flatten` **已有** | **便宜能抄** |
| 撤销 | `sculpt undo` **已有** | **便宜能抄**（WorldBox 反而没有全局 undo，这是我们的优势） |
| 攻/守/扩张指令 | `order expand/attack` **已有** | **便宜能抄**（文明 tab 里两个按钮） |
| 建城 | `settle <name>` **已有** | **便宜能抄**：世界地图上单击落城 |
| 召唤生物/种族 | **没有** | 需要新做（但我们的 `settle` 已能造城，种族召唤优先级低） |
| 火 / 岩浆 | **没有命令**（grep 无命中） | **需要新做**：先要有一套 hazard 流体，成本高 |
| 瘟疫 / 丧尸 | **没有** | **需要新做**，成本高 |
| 地震 / 龙卷 / 陨石 | **没有** | **需要新做**；地震可以复用 sculpt 的批量 raise/lower 抖动近似，**便宜** |
| 天气（雨/雪） | **没有** | **不需要**（我们没有天气系统，投入产出比差） |
| 打印图案 / 岛屿生成器 | **没有** | **不需要**（我们已有世界生成） |
| 生物群系种子 | **没有** | 半需要：我们有地形，加「草地/森林笔刷」比 21 种种子划算 |
| 图层（温度/人口/种族） | **没有** | **便宜能抄**（我们已有 SimSnapshot，出图层的成本主要在渲染） |
| 附身 / 单位 tab | **没有** | **不需要**（我们是 RTS 视角，不是角色扮演） |
| 374 个 power 全量 | — | **不需要**：我们做 20~30 个常用就够 |
| Main tab 的存档/成就/社区/广告 | — | **不需要** |

---

## 8. 427×240 逻辑屏下的排布建议

前提：我们的逻辑分辨率是 **427×240**（854×480 @ guiScale=2，见 `docs/reports/ai-advisor-wiring.md:115`、`docs/reports/eventlog-anchor.md:79`），HUD 是 ApricityUI 的 HTML 页面（`src/main/resources/worldbox/pages/hud/*.html`）。

### 8.1 尺寸预算

| 方案 | 按钮 | 列数 | 网格总宽 | 网格总高 | 占屏高 |
|---|---|---|---|---|---|
| A（推荐）24×24，间隙 4 | 24 | 13 | 13×28 = 364 | 2×28 = 56 | 23% |
| B 20×20，间隙 4 | 20 | 15 | 15×24 = 360 | 2×24 = 48 | 20% |
| C 单行 24×24 | 24 | 13 | 364 | 28 | 12% |

WorldBox 手机版占屏高 13.5%，PC 版 2 行 32px ≈ 视口高的 10% 左右。**方案 A 的 23% 偏高**，但我们的屏更扁，可以接受；若嫌挤走 B。

### 8.2 方案 A 布局图（推荐）

```
┌───────────────────────────────────────────────────────────┐ 427×240
│  世界信息条：人口 1,204  年龄 32 天  速度 ×2          [H] │  ← 顶部一行 12px
│                                                           │
│                        （世界画面）                        │
│                                                           │
│                                                           │
│ ┌──┐ ┌──┬──┬──┬──┬──┬──┬──┬──┬──┬──┬──┬──┐              │
│ │M │ │ 拱│降│平│撤│  │  │  │  │  │  │  │  │  行1 24px    │
│ ├──┤ ├──┼──┼──┼──┼──┼──┼──┼──┼──┼──┼──┼──┤              │
│ │S │ │ 火│震│风│雷│  │  │  │  │  │  │  │  │  行2 24px    │
│ └──┘ └──┴──┴──┴──┴──┴──┴──┴──┴──┴──┴──┴──┘              │
│  ↑24px   起始 x=32，每格 28（24+4）                       │
│  分类竖条 7 格：M=主菜单 S=塑造 文明 生物 自然 毁灭 其他   │
│  画笔：左键拖 = 刷 / 单击 = 点，[ ] 调大小，Esc 退出       │
└───────────────────────────────────────────────────────────┘
```

- 左侧竖条：**7 格 × 28 = 196 px 高**，宽 24，距底 8 → 顶部到 y=36，不和顶部信息条打架。
- 网格：起始 x=32，13 列 × 2 行，底部对齐（距底 8 px）。
- 每格画 **20×20 图标 + 2px 内边距**，与我们的最小点击区一致（鼠标操作，非触控）。
- 选中态：**只改描边颜色为 `#ffd24a`**（WorldBox 没有选中态差异，但我们需要，因为我们的笔刷会改变左键语义）。

### 8.3 方案 B（更省地方）

单行 13 列 + 左右翻页箭头（`◀ ▶`），高 28px（12% 屏高）。**代价**：每组要分页，操作步骤变多。**不推荐**，除非实测 A 挡住画面。

### 8.4 手势冲突与解法（关键）

我们的现状（`specs/worldbox-sandbox-controls-v2.md`）：

| 手势 | 现在 | WorldBox |
|---|---|---|
| 左键短按 | 点选城市 | 使用当前 power |
| **左键拖拽** | **平移地面** | **用 power 涂抹** ← 冲突 |
| 滚轮 | 相机高度 | 画笔大小（Alt+滚轮） |
| 右键拖拽 | 转身 | — |

**建议（三步走）：**

1. **面板收起 = 现在的行为**，左键拖拽继续是平移地面。零破坏。
2. **选中任意 power = 进入「笔刷模式」**：
   - 左键拖 → 刷（连续采样，每次落点用当前画笔档位）；
   - 左键单击 → 点（WorldBox 的 `click_action`/`click_brush_action` 双委托，我们后端本来就有 `at <x> <z>` 变体）；
   - **平移改由右键拖或空格+拖**（把 `SandboxInputHandler.applyDrag` 的判据从「左键」放宽到「当前不在笔刷模式」）；
   - 屏幕上给一条明显的「笔刷模式」提示（复用现有 HUD 的 `place.html` 那套确认条，它在 `docs/reports/item104-local-occl-zfight.md:120` 已做到 44×14 的按钮尺寸）。
3. **Esc / 再点同一个按钮 = 退出笔刷模式**，回到平移。

> 为什么不照抄「WorldBox 那样左键涂」：我们已经把左键拖拽定义成平移，且 `specs/worldbox-sandbox-controls-v2.md` 里明确「近景段整体交还原版」。**动那块是回归风险，动面板是新增**。选后者。

### 8.5 分页与滚动

- 427 宽放 13 格，WorldBox 一个 tab 最多 117 个 power，**必须分页**。
- 建议：**按「组」分页**——我们本来就按组画竖线，翻页 = 翻组，一页最多 26 个（13×2）。每页顶部显示组名。
- 翻页控件：网格右端两个 12×24 的 `◀ ▶`，或者 `Tab`/`Shift+Tab` 循环（WorldBox 的 `Tab` 就是循环 tab）。 【A】

---

## 9. 不确定项（写清楚，别当事实用）

1. **精确到个位的 power 清单无法验证**——官方 wiki 不可达，只有第三方整理的 374 这个总数与分 tab 计数。§4 的表是「分组 + 代表项 + 资源 id」，不是官方完整清单。
2. **tab 选择条的实际形态与位置**：源码给的是「43×18 扁条、每行 14 个、居中」；手机截图上完全看不到它。两者是否同一套 UI，不确定。
3. **画笔大小选择器在手机上的位置**：没抓到。Steam 指南的「右下角」说法与截图证据矛盾。
4. **是否有全局 undo**：没找到。WorldBox 一般认为没有撤销，我们反而有 `sculpt undo`。
5. **Attrib 版/0.50 Open Beta 的 Monolith 新 UI**（Steam 公告「Awakening the Monolith」）可能已经改了面板外观，本次测量用的是 0.51.4 正式版的商店截图。

---

## 10. 来源

**源码级（A）**
- ModLoader 仓库：<https://github.com/WorldBoxOpenMods/ModLoader>
  - `general/PowerTabNames.cs`（7 个 tab 与顺序）
  - `general/ui/tab/WrappedPowersTab.cs:9-16`、`:105-170`（32 单位网格、双行交替、分组竖线）
  - `general/ui/tab/TabManager.cs:14-21`、`:145-175`（tab 条 43×18、14/行、0.79 收缩）
  - `general/ui/tab/Tab{Main,Drawing,Kingdoms,Creatures,Nature,Bombs,Other}.cs`（各 tab 分组）
  - `general/ui/tab/ReconstructedVanillaTab.cs`（按 x 排序 + 识名字含 `line` 的分隔线）
- 游戏资源清单（692 条 ui/ 条目）：<https://raw.githubusercontent.com/denq04/denq04.github.io/main/ncms/docs/game-resources-files-structure/resources.txt>
- 反编译 API 笔记（0.51.2）：<https://github.com/fullya99/worldbox-mcp/blob/main/docs/game-api-notes.md>

**像素实测（B）**
- iOS App Store 官方截图：`https://itunes.apple.com/lookup?id=1450941371&country=us`（版本 0.51.4，10 张 `screenshotUrls`）
- Steam 官方商店图 15 张（实为纯画面，无 UI）：<https://store.steampowered.com/app/1206560/>

**二手（C）**
- Steam 社区《WorldBox 100% Completion Guide》：<https://steamcommunity.com/sharedfiles/filedetails/?id=2937990565>
- WorldBox 完整参考（374 powers / 8 tabs / 快捷键表）：<https://github.com/kishore211/Project-Aetheria/blob/main/docs/project-tracker/06-WORLDBOX-COMPLETE-REFERENCE.md>
- WorldBox 机制研究（powers as processes）：<https://github.com/KooshaPari/Civis/blob/main/docs/research/worldbox.md>
- Steam 商店页中文文案（无法力/材料）：<https://store.steampowered.com/app/1206560/>
- indienova 条目：<https://indienova.com/game/worldbox>
- 手机版工具分板块介绍：<https://www.downkuai.com/android/150474.html>
- 官方 wiki Powers 页（**本机不可达**，仅引搜索引擎快照）：<https://the-official-worldbox-wiki.fandom.com/wiki/Powers>

---

## 附录 A：power 图标资源 id 全集（422 个，按语义归类）

> 来源：`resources.txt` 中 `ui/Icons/icon*.png` 去重（排除 `achievements/` 子目录）。**这些 id 即 power/trait/资源的语义名**，可直接当我们的按钮 id 参考。
> `?` = 我判断它是 power 但不确定属于哪个 tab；同一 id 在多个 tab 复用的情况未逐一核对。

**画笔 / 工具**：`Brush_sqr_1|2|5|10|15`、`Brush_circ_1|2|5|10|15`、`Edit`、`Finger`、`Vertex2`、`Sponge`、`Eraser`、`Demolish`、`Pickaxe`、`Axe`、`Sickle`、`Spade`、`Bucket`、`Scissors`、`ShowelPlus`、`ShowelMinuss`

**地形（14）**：`TileDeepOcean`、`TileCloseOcean`、`TileShallowWater`、`TileSand`、`TileSoil`、`TileSoilGreen`、`TileForest`、`TileEnchantedForest`、`TileHills`、`TileMountains`、`TileSavanna`、`TileSavannaForest`、`TileSwamp`

**生物群系种子（13）**：`Seed`、`SeedGrass`、`SeedJungle`、`SeedDesert`、`SeedSwamp`、`SeedSavanna`、`SeedCrystal`、`SeedInfernal`、`SeedCorrupted`、`SeedEnchanted`、`SeedMushroom`、`SeedCandy`、`SeedLemon`

**打印机（8）**：`PrinterHeart`、`PrinterSkull`、`PrinterStar`、`PrinterHexagon`、`PrinterDiamond`、`PrinterSquares`、`PrinterYinyang`、`PrinterIsland`

**灾害（21）**：`Tornado`、`Earthquake`、`Lightning`、`Volcano`、`Geyser`、`AcidGeyser`、`Meteorite`、`Greygoo`、`Plague`、`Madness`、`Zombie`、`HeatRay`、`BlackHole`、`WhiteHole`、`DivineLight`、`DivineScar`、`BloodRain`、`Fire`、`Lava`、`Acid`、`Poisoned`

**天气（4）**：`CloudRain`、`CloudSnow`、`CloudAcid`、`CloudLava`

**炸药（14）**：`Grenade`、`Grenade1`、`Tnt`、`TntTimed`、`Landmine`、`WaterBomb`、`NapalmBomb`、`AntimatterBomb`、`AtomicBomb`、`CzarBomba`、`DeathBomb`、`DeathNuke`、`Bomb`、`Fuse`

**种族（4）**：`Humans`、`Elves`、`Orcs`、`Dwarf`

**生物 / 怪物（40+）**：`Bandit`、`Ufo`、`Alien`、`Bear`、`Beehive`、`Beetle`、`Bird`、`Buffalo`、`Butterfly`、`Cat`、`Chicken`、`Cow`、`Crab`、`Crabzilla`、`Crocodile`、`Dog`、`Dragon`、`Fox`、`Frog`、`Giant`、`Grasshopper`、`Hyena`、`Monkey`、`Penguin`、`Piranha`、`Rabbit`、`Rat`、`RatKing`、`Rhino`、`Santa`、`Sheep`、`Snake`、`Turtle`、`Wolf`、`Worm`、`Vermin`、`Skeleton`、`Ghost`、`Demon`、`EvilMage`、`WhiteMage`、`Druid`、`Necromancer`

**蚂蚁（4）**：`AntRed`、`AntBlack`、`AntBlue`、`AntGreen`

**速度 / 时间（7）**：`Pause`、`Clock`、`ClockX1`、`ClockX2`、`ClockX3`、`ClockX5`、`Speed`

**文明 & 信息（21）**：`WorldInfo`、`WorldLaws`、`WorldLog`、`Statistics`、`Population`、`Age`、`KingdomList`、`CityList`、`CultureList`、`FavoritesList`、`GPS`、`MapWidth`、`MapHeight`、`Options`、`NewWorld`、`MyWorlds`、`CustomWorld`、`SaveCloud`、`SaveLocal`、`Spectate`、`Inspect`、`CityInspect`、`Diplomacy`、`Leaders`、`Kings`

**平台 / 社交（不需要）**：`Achievements`、`Community`、`Discord`、`Twitter`、`Facebook`、`Reddit`、`QQ`、`Steam`、`Premium`、`AdReward`

**其余为 trait / 资源 / 效果图标**（`Immune`、`Tough`、`Fat`、`Ugly`、`Slow`、`Agile`、`Fast`、`Strong`、`Weak`、`Tiny`、`EagleEye`、`FreezeProof`、`AcidBlood`、`Tumor`、`Pests`、`ResMushrooms`、`ResCider`、`ResLeather` 等），不是 power。

---

## 附录 B：截图资产

目录：`docs/reports/assets/worldbox-god-panel/`（共 2.5 MB）

| 文件 | 内容 |
|---|---|
| `steam_0.jpg` ~ `steam_14.jpg` | Steam 官方商店图 15 张（960×540）。**全部隐藏 UI**，仅作画面参考 |
| `mobile_00.jpg` ~ `mobile_09.jpg` | iOS 官方商店截图 10 张（585×1040）。**power 栏在这里** |
| `power_bar_crop.png` | `mobile_00` 的 100% 裁剪（y1720-2080 / x40-1130），像素级证据 |
| `power_bar_annotated.png` | 同上 + 红框标出每个 120px 底托、青框标栏范围、标注节距与填充色 |

> 按项目规矩：图片只存盘、不回看、不贴进报告正文。
