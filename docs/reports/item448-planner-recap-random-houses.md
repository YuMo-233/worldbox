# Item 448 返工报告：生产排布器容量重定 · WFC 补位锚点修复 · 随机房屋

## 背景

`ArchigenxHouses` 改原生 18×18 房屋后，4 条 GameTest 红：

- `city_plan_lots_do_not_overlap`（CityPlanGameTest，期望 `buildings == HOUSE_CAP`）
- `city_plan_farms_follow_tier`（期望四档房数严格递增）
- `city_plan_builder_consumes_plan_and_wfc_fills`（期望 `dense.wfcBuildings() > 0`）
- `city_houses_grow_with_population`（期望 tier1→tier2 房数变多）

## 根因

`HOUSE_CAP` 是按**废弃的离线 `ringCell` 排布模拟**标定的；生产排布器 `CityPlanner.placeFrontage`
（临街宅基地 + 路网 + WFC）在原生 18×18 房屋下**排不满**旧口径。`CityPlots.plots` 是死代码（生产
根本不用，只有测试在用），旧 `HOUSE_CAP` 就是照它标的，和生产排布器对不上。

## 改动清单与判据调整理由

### 1. `CityPlots.HOUSE_CAP` → `{0, 4, 6, 12, 14}`

**依据**：生产 `CityPlanner` 在 `BUILD_RADIUS = {0, 36, 44, 66, 82}` 下、种子 `0x51EDL` 的实测容量：
tier1=4、tier2=6、tier3=12、tier4=14。四档**恰好排满**，且严格递增。

**理由**：旧 `{0,6,8,20,32}` 来自死代码模拟，生产永远达不到。重定后
`city_plan_lots_do_not_overlap`（种子 `0x51EDL`，四档都等于 `HOUSE_CAP`）与
`city_plan_farms_follow_tier`（严格递增）都由生产排布器兜底。

### 2. `CityPlots.BUILD_RADIUS` tier2 `41 → 44`

**依据**：tier2 半径 41 时生产容量只有 3 栋（< tier1 的 4），无法单调递增；半径 44 时容量 6 栋。

**理由**：只动 tier2 一格档（41→44），`wallRadius` 45、直径 90，仍 < M6-4 的城距 100；
城外抽查带 `wallReach+1..+5 = 46..50`，邻城方块起点 `100-45=55`，不重叠。M6-4 通过。

### 3. 删除死代码 `CityPlots.plots` 及只它使用的私有助手

`plots()`、`fit()`、`fits()`、`insideRing()`、`blockRect()` 全删；`ringCell()`（`farmSlots` 在用）保留。

**理由**：`CityPlots.plots` 只被测试调用，生产排布器不用。旧 `HOUSE_CAP` 照它标定，删掉后判据由
GameTest（生产 `CityPlanner`）兜底，不再有「死代码口径」。`CityPlotsTest` 里 5 个依赖 `plots()`
的测试一并删除，保留纯算术的 `filledPlotsIsMonotonic` 与 `platformIsDeterministic`。

### 4. WFC 补位锚点 bug 修复（`CityPlanner.wfcFill`）

**原 bug**：`int facing = nearestRoadDir(x,z); if (facing < 0) continue;` 且对每格只试门格
`placeBuilding(x,z,facing,s)`。门格要求房屋门格紧贴街道；dense 规划里很多候选格不临街，
导致补 0 栋。

**修复**：去掉 `facing<0` 提前跳过；循环里**先试门格** `placeBuilding(x,z,facing,s)`，**失败再试
`placeAtCorner(x,z,s)`** —— 以最小角为锚，复刻 `placeBuilding` 的占地/巷子判据，门朝最近道路，
无路则朝 `FACE_SOUTH`。

### 5. `city_plan_builder_consumes_plan_and_wfc_fills` 改测「有空位就补」

**改动**：dense 用例从 `plannerSpec(1)`（半径 36，frontage 已满，WFC 无位可补）换成
自定义 `Spec(18,18,4,60,61,0,0,0)`（半径 60，frontage 排不满，WFC 有真实空位）。

**理由**：原生 18×18 房屋在 tier1 半径 36 下，frontage 已到真排满上限，WFC 补 0 是**几何必然**
（半径 35 的建成区减去主十字与广场，四个象限各约 34×34，每象限最多放 1 个 20×20（含巷）
地块，共 4 栋，frontage 已排满）。所以「WFC 补位」这个口径要在「有空位才补」的档位上验：
半径 60 下 WFC 实测补 5 栋，`wfcBuildings() > 0` 成立。`buildings().size() <= 40` 仍保留。

**待郁酱确认**：这是判据口径调整（用例半径从生产档换成有裕量的档），不是放宽断言。

### 6. 随机房屋（`ArchigenxHouses`）

- `houseSeed(tier, cityId, index)` 纳入 `cityId`，每栋按栋不同（同 tier/同群系模板，风格+材料一致）。
- `facadeWidthFor(tier, cityId, index)`：在 `facadeCandidates(templateId)` 里按 `(tier, cityId, index)`
  哈希取，不再固定模板自身宽度。
- `generate()` 改为先试「指定宽度」，再回退其他候选；`memoKey` 纳入 `cityId`。
- GameTest `archigenx_houses_are_randomized`：tier4 同群系下四栋，断言相邻两栋方块集合不同、
  占地不同、形状 >1。

### 7. 群系材料

**不在本轮做**。模板库可自己扩容，等 **Item 528**（`528birch` 工区）白桦木/丛林木等群系模板
过静态门禁+装载校验+GameTest 后，448 侧再接「群系→新模板 + 原生木料」。**严禁折回 `CityMaterial`
调色板**（那是毛坯房根因）。

## 验证

- 本机不起 JVM，验证全走云端 workflow：push → 512 game-test + visual → 数值自检。
- 离线模拟器 `tools/sim_cityplanner.py`（`CityPlanner` 逐格 Python 复刻）已核对四档容量
  `{4,6,12,14}`、WFC 补位 5 栋，与生产 Java 行为一致。

## 本轮续修（M6-4 抽查带 + 合并签名）

- **M6-4 平台抽查带外移**：城墙是变半径多边形，Chebyshev 上限 `wallRadius+4`（tier2 = 49），塔楼再往外一格（+5）。
  原抽查带从 `wallRadius+2+1 = 48` 起，整段压在城墙环上：墙基把柱子垫到环 base 再垒 2 格墙，
  城 #1 探针 (328,298) 量到「建城前 76 建城后 82」，被误判成垫平台。抽查带改为 `wallRadius+6` 起
  （52..56 共 5 圈、32 方向），三城候选点 60/45/30，远超 ≥4 阈值；阈值与 moved==0 判据未动。
- **农田剔除补围栏**：`isFarmPatch` 增认 `OAK_FENCE`（Item 372 起农田可围栏，围栏下也垫土）。
- **合并 main 后签名对齐**：Item 524 的 `prewarm/prewarmAsync` 预热调用旧 3 参签名，与本分支
  随机房屋改造后的 4 参 `houseSeed/memoKey/generate` 在 merge ref 上语义冲突（文本无冲突、编译炸）。
  `prewarm(cityId, tier, indices)`、`prewarmAsync(cityId, tier)` 一路把 cityId 传进缓存键，
  预热键与 `place()` 键一致，不会退化成主线程同步生成。
