# Item 308 色盲辅助线型

## 结论

疆域在现有绘制路径上多叠一层**不依赖色相**的线型，用线型而不是颜色回答「这两块是谁的」：

- 入盟政体按联盟序号取 **实线 / 虚线 / 点线** 三选一（同联盟同线型、异联盟异线型）；
- 不入盟的独立王国一律 **双线**；
- 每种线型都**自带近白（`AID_LIGHT` 240）与近黑（`AID_DARK` 16）两种亮度**（亮主线 + 贴内侧近黑衬线；
  双线则是两条近黑中间补一条近白芯），不是只有亮线：亮地形上纯白线会糊掉，两种亮度叠着才在
  **灰度化、protan / deutan / tritan 模拟下都还在**——这是它和「只改色相」的根本区别，也是判据能判红的地方。

开关：`/worldbox view colorblind [on|off]`（不带参数只报当前状态），默认开。

## 落点

| 位置 | 作用 |
| --- | --- |
| `src/main/java/com/yumo233/worldbox/client/ui/ColorBlindAid.java:20` | `LineStyle` 枚举（`NONE/SOLID/DASHED/DOTTED/DOUBLE`，带 id / 中文名 / 字形） |
| `.../ColorBlindAid.java:52` | `ALLIANCE_STYLES`（实线 / 虚线 / 点线）、`INDEPENDENT_STYLE`（双线） |
| `.../ColorBlindAid.java:70` | `styleOf(polityId, snapshot)`：关掉一律 `NONE`，否则按联盟分派 |
| `.../ColorBlindAid.java:123` | `probeLine(snapshot)`：`[colorblind] enabled=… polity=… alliance=… line=… label=…` 诊断行 |
| `.../TerritoryClaim.java:179` | 每格线型数组（`int[] lineStyles`），`build` 里按 `polityId` 填 |
| `.../TerritoryClaim.java:719` | 边界几何之后叠 `emitAidPatterns`（唯一接入点，填充 / 边界逻辑一字未动） |
| `.../TerritoryClaim.java:1020` | `emitAidSide`：四邻判边界，逐段决定「画多厚、画在哪」 |
| `.../TerritoryClaim.java:1071` | `emitAidBars`：按「离边界多少、多厚、什么亮度」铺平行条 |
| `.../MapLayerLegend.java:38` | 图例行多带一个 `lineStyle` 字段 |
| `.../MapLayerHud.java:171` | 图例行尾加线型样本 span（`data-line` + 字形），`...:222` 逐行打 `legend-line` 读数 |
| `src/main/resources/worldbox/pages/hud/hud.css:1255` | 图例线型样本样式 |
| `.../ViewCommands.java:148` | `/worldbox view colorblind [on|off]` |
| `.../pixel/TerritoryArtLayer.java:258`、`.../ui/TerritoryOverlayRenderer.java:248` | 重建时打探针；`...:291` / `...:202` 把开关并进重建签名 |

为什么叠在几何层而不是做后处理：疆域填充色由联盟 / 王国色决定，色盲玩家看不出差别；边界几何本来就是
逐格四邻判出来的，线型顺着同一条边界画即可，不用第二套遮挡 / 采样逻辑，也不会被地形穿插。

## 判据（`ci/visual/scenario/worldbox/item308-gate.sh` → `tools/item308_colorblind.py`）

阈值写死在工具里（`MIN_PATTERN_PX=300`、`EXTREME_FRACTION=0.15`、`OFF_RATIO=1.5`、`DIFF_TAU=12`），
门禁脚本不放宽。五条：

1. **相邻疆域灰度上仍有图案差异**：同机位开 / 关两张差分圈出图案像素，灰度上近白（≥200）与近黑（≤60）
   各占 ≥15%，且开时的极端像素 ≥ 关时的 1.5 倍（证明图案来自辅助线型，不是世界本身）。
2. **线型分配规则**：同联盟线型一致、不同联盟线型不撞车、独立王国 = 双线（读 `[colorblind]` 探针）。
3. **图例带线型**：每行有名字、有中文线型名、预览块真的画了，且线型与探针里该联盟逐字一致——
   图例和地图不许各说各话。
4. **关掉回到「无」**：最后一条 `enabled=off` 探针全 `line=none`，图例也出现 `line=none`。
5. **色盲模拟**：protan / deutan / tritan 三套矩阵 + 全色盲（灰度）下判据 1 仍成立。

场景（`ci/visual/scenario/worldbox/item308.sh`）造 5 个政体：盟 A={#1,#2}、盟 B={#3,#4}、#5 独立；
北对取 #1(盟 A) 与 #3(盟 B)、南对取 #2(盟 A) 与 #5(独立)，两对各拍开 / 关同机位帧。
世界冻结（`sim speed 0` + 关昼夜 / 天气），两帧之间只有色盲辅助开关在变。

## 判红对照（关键）

工具出厂自检 `python tools/item308_colorblind.py --selftest`，用合成数据跑**同一套判据函数**：

```
== 自测（合成数据，判据函数与线上同一套） ==
PASS 带线型纹理应通过 — 图案 1600 px，近白 800 / 近黑 800，关时极端 0
PASS 只改色相不加纹理必须判红 — 图案判据 -> FAIL（图案像素 0 < 300）
PASS 只改色相的两块在灰度上几乎同亮 — 左 76.2 / 右 76.3
PASS 只改色相但加了线型应通过 — 图案 1600 px，近白 800 / 近黑 800，关时极端 0
PASS 日志样例（全绿）应通过 — 判据 2/3/4 全 PASS
PASS 坏日志样例必须判红 — FAIL 2 同联盟同线型 / 异联盟异线型 / 独立 = 双线 — 盟 7 的成员线型不一致 ['dashed', 'solid']；探针里没有独立王国（无法判「独立 = 双线」）; FAIL 3 图例每行带线型字段与名字 — 甲乙同盟 的预览块没画出来（preview=no）；甲乙同盟 图例线型 solid 与地图探针 dashed 不一致; FAIL 4 关掉后线型回到「无」 — 探针线型 ['solid']，图例 line=none 行 0 条（图例没有跟着回到「无」）

selftest=PASS
```

端到端（脏数据喂给完整的门禁）：北对用「只改色相、不加纹理」的红 / 绿两块（同亮度，灰色化后几乎同亮），
南对用同一组色相但加了线型：

```
FAIL 1 [north] 相邻疆域灰度上仍有图案差异 — 图案像素 0 < 300
FAIL 5 [north] protan 下仍可分辨 — 图案像素 0 < 300
FAIL 5 [north] deutan 下仍可分辨 — 图案像素 0 < 300
FAIL 5 [north] tritan 下仍可分辨 — 图案像素 0 < 300
FAIL 5 [north] achromat 下仍可分辨 — 图案像素 0 < 300
PASS 1 [south] 相邻疆域灰度上仍有图案差异 — 图案 1600 px，近白 800 / 近黑 800，关时极端 0
PASS 5 [south] protan / deutan / tritan / achromat 下仍可分辨 — 图案 1600 px，近白 800 / 近黑 800
verdict=FAIL
```

把北对也换成带线型的帧，同一份日志下 `verdict=PASS`——所以这条判据既不恒红也不恒绿。

## 单位测试

`src/test/java/com/yumo233/worldbox/client/ui/ColorBlindAidTest.java`：同联盟同线型、异联盟异线型、
独立 = 双线、关掉全 `NONE`（含图例 `Row`）、图例行带线型且名字 / 中文名非空、`probeLine` 内容、
`null` 快照不炸；以及几何侧 `aidLayerDrawsLuminousLinesOnBorders` —— 关 / 开各 build 一张再出几何
（线型在 `build` 那一刻按开关写进每格），开关时四边形更多、线型顶点抬 `AID_LIFT`、只用近白与近黑两种
线色、关掉后一个线型顶点都不剩。

`TerritoryClaimTest` 与 `TerritoryBorderColorTest` 的每个用例前后关 / 开辅助层：它们钉的是「填充 + 旧边界」
的契约（顶点数、层级正好两层、贴地高度），辅助线型是叠在上面的另一层几何（更高抬升 + 自己的线色），
它自己的契约在那条新用例里，不靠把旧等式放宽。

## 云端读数与修法（run 49574048976）

真实判据输出（`$VB_OUT_DIR/item308-gate.txt`）：

- `FAIL 1 [north] … — 近黑只占 0%（要 >= 15%）`，`FAIL 5 [north] …` 同因（protan / deutan / tritan / achromat）；
- `PASS 1 [south] … — 图案 648 px，近白 316 / 近黑 332，关时极端 85`（判据 5 南对四条同读数）；
- `PASS 2 … 盟→线型 {1: 'solid', 2: 'dashed'}，独立 = ['double']`；
- `PASS 3 … 4 行联盟图例都带线型、名字与探针一致`；
- `PASS 4 … 探针线型 ['none']，图例 line=none 行 4 条`。

即场景造局、探针、图例与关 / 开切换全部按预期落盘，唯一真失败是**北对（盟 A 实线 / 盟 B 虚线）没有近黑像素**：
当时只有独立国双线用 `AID_DARK`，三个联盟线型全用 `AID_LIGHT`，北对两个政体都是联盟成员，近黑自然 0%。
（日志里 `FAIL 2/3/4 … 盟 7 … 甲乙同盟` 那几行是 `--selftest` 的合成坏样例明细，不是线上读数；现在这些行带
`[自检合成]` 前缀，免得再被当成真读数。）

修法（阈值一字未改）：`emitAidSide` 改成每种线型都同时铺近白与近黑——
实线 / 虚线 = 近白 0.7 + 贴内侧近黑 0.3；点线 = 近白 0.9 + 近黑 0.35 方点；双线 = 两条近黑 0.35 之间补近白 0.5 芯。
白占约 70%、黑占约 30%，亮地形 / 暗地形上都留得住一边。单测新增 `everyLineStyleCarriesBothBrightAndDarkInk`：
四种线型各单独出几何，必须同时见 `AID_LIGHT` 与 `AID_DARK`。

修完再跑云端（run 49581594184，head `da965a62`）全部判据 PASS：

- `PASS 1 [north] … 图案 1113 px，近白 789 / 近黑 324，关时极端 50`（判据 5 北对四条同量级：近白约 789、近黑 324）；
- `PASS 1 [south] … 图案 1115 px，近白 532 / 近黑 583，关时极端 108`（判据 5 南对同量级）；
- 判据 2 / 3 / 4 仍按预期 PASS（探针两个联盟 + 独立国双线、图例 4 行带线型、关掉全 `line=none`）；
- `verdict=PASS`，工具退出码 0。

## 没验的

- 云端判据已验（见上一节 run 49581594184）；PR #150 的 build / game-test 连跑中，game-test 命中过两次与本单无关的
  仿真侧偶发用例（`resident_walks_and_turns`、`g211_tick_budget_with_64_entities`，都是时序/个体数抖动），重跑通过即可，
  不动本单的代码。
- 人眼观感（线型粗细 / 亮度在软件渲染与真机上是否一致）：只承诺判据读数，不承诺好看。
- 本检出里没有 `GATES.md`（`git ls-files` 无此文件），所以没往里追加条目；门禁命令就是上面那条
  `item308-gate.sh`，读数落在 `$VB_OUT_DIR/item308-gate.txt`。


## PR 150 评审处理（11 条线程）

两条 Major 是真缺陷，改代码不放宽阈值；Minor 能小改的都改了，只有 WAR 图例一条按架构改动说明后 resolve。

| # | 级别 | 问题 | 处理 |
| --- | --- | --- | --- |
| 1 | Major | 场景脚本靠累计日志行数判建城成功 | `city_rows` 只解析最后一条 `sim city list`；`found_for` 要求最新列表里真有该坐标 + 该政体的行，候选坐标重试保留；三国就绪计数同源 |
| 2 | Minor | 联盟变动不进重建签名 | 两处 `signature` 补 `polity.allianceId()` 与联盟成员表 |
| 3 | Minor | 图例预览块只有图形字符 | 补中文线型名，「无」保持空串 |
| 4 | Minor | WAR 图例没带双方线型 | 不改：`Row` 是单线型 schema，改成多值要连带改日志格式与判据解析，属架构改动，已回帖说明并留后续项 |
| 5 | Major | 判据 1 只看合并亮度占比，同图案两侧也能过 | 改两侧比较：8 邻域连通块切两侧，各算 bf/df/frag 签名，距离 `>= 0.25`；同图案两侧距离 0.00 判红 |
| 6 | Minor | 判据 3 不要求每个预期联盟都有图例行 | 按行号连续性切图例批，最后一批与「开着时最后一批」各查一遍：缺行、重复行、预览块、线型与探针一致 |
| 7 | Minor | 判据 4 只看最后一条 off 探针 | 倒序找任一条全 `none` 的 off 探针，其后的图例批全 `none` 即过；切换前的旧图例不计入 |
| 8 | Minor | 场景脚本不认截图目录参数 | `OUT` 支持第二个位置参数 |
| 9 | Minor | 线型带逐顶点插值，跨坡沉进地形 | `emitAidRect` 整条取本格四角最高再抬 `AID_LIFT`；新增 `aidStripClearsDownhillSteps`（100/96 台阶） |
| 10 | Minor | 判据 2 允许入盟政体拿 `double` | 入盟政体拿 `double` 直接判红 |
| 11 | Minor | 判据 2 缺样本量前提 | 要求入盟联盟 `>= 2` 个且至少一个 `>= 2` 成员，缺了判红并说明缺哪种 |

验证：`python -X utf8 tools/item308_colorblind.py --selftest` 全 PASS（含 5 个合成负样例）；
真实云端帧（run 49581594184）上五条判据全 PASS，两侧签名距离北对 3.81、南对 0.72。
判据工具的两侧比较在合成图上可判红（同图案两侧 = 0.00），不是恒绿。

