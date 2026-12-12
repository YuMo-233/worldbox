# Item 225：远景（沙盒俯视）能看出灾害痕迹 —— 焦黑与病斑进远景调色板

## 结论

Item 217 在**方块层**把受灾地表换成了 `coal_block`（焦黑）/ `sculk`（病斑），近景真方块看得见；
但远景走的是另一套体素调色板（`VoxelBaseColors` 6 个地形基色 + 水，按「高度 + 生物群系」取色，
压根不看地表是什么方块），所以拉远（沙盒俯视）看不见焦黑/病斑。

本条给远景取色加一层**「地表方块覆盖色」**：服务端读每列地表那一格的方块状态，折成覆盖 id
随高度图下发；远景顶面取色时覆盖色优先。放完火，远景那片地变焦黑；下过瘟疫，远景那片地变病色。

| 灾 | 远景画面上留下什么 | 实现 |
|---|---|---|
| 火 | 地表整片变**焦黑**（量化到 Moss 最暗槽 0，近黑 `#0b1114`） | `VoxelSurfaceOverride.COAL` |
| 瘟疫 | 地表整片变**病色**（量化到 Moss 暗绿槽 1，`#1c3626`） | `VoxelSurfaceOverride.BLIGHT` |
| 地震 | **远景无建筑，不受影响**（ADR 0002：远景只画色块 + 旗子 + 浮空数字，房子看不见；建筑移除在远景不可见。地震的地形升降会改远景高度，但那是地形不是建筑） | 不涉及 |

## 改了哪些文件

| 文件 | 改了什么 |
|---|---|
| `src/main/java/com/yumo233/worldbox/far/VoxelSurfaceOverride.java`（新增） | 纯 Java 纯函数：地表方块覆盖 id → 远景覆盖色（`COAL`/`BLIGHT`/`NONE`）；不引用任何 `net.minecraft` 类型 |
| `src/main/java/com/yumo233/worldbox/far/VoxelStyle.java` | 加 `raw(packedColor, factor)`：覆盖色顶点色，**不走**受光窗口夹紧（覆盖色要很暗，夹回 0.62 就落不到暗槽） |
| `src/main/java/com/yumo233/worldbox/far/VoxelSurface.java` | 加 `overrideIndex(x,z)`：按格原点读覆盖 id（与 `colorIndex` 同口径） |
| `src/main/java/com/yumo233/worldbox/far/VoxelTerrainMap.java` | `emitLayer` 顶面取色：有覆盖色用 `VoxelStyle.raw(覆盖色)`，否则原 `VoxelStyle.of`；**只改顶面**，侧壁/水面/侧裙不动 |
| `src/main/java/com/yumo233/worldbox/sandbox/SandboxHeightmap.java` | 高度图格式升到**版本 2**：每列多一字节覆盖 id；解码兼容版本 1（旧图覆盖 id 全 NONE） |
| `src/main/java/com/yumo233/worldbox/far/SandboxHeightmapFactory.java` | 生成器地形覆盖 id 全 NONE（灾害换料后的覆盖 id 由 Sender 补） |
| `src/main/java/com/yumo233/worldbox/far/SandboxHeightmapSender.java` | `decorate`/`refreshColumns`/`prepare` 读地表真方块 → 覆盖 id（`coal_block`→COAL、`sculk`→BLIGHT、其余 NONE），随高度图下发；`refreshColumnsReported` 支持带时间预算的分批刷新 |
| `src/main/java/com/yumo233/worldbox/far/OverlayRefreshQueue.java`（新增） | 增量刷新队列：改方块的调用方只登记「哪几列/哪块矩形变了」，服务端 tick 按节拍（1 s）、按预算（单次 10 ms）分批落地，编码/压缩丢后台 |
| `src/main/java/com/yumo233/worldbox/god/DisasterService.java` | 五处改地表的点（火烧掉燃料 / 火换料 / 瘟疫换料 / 火烧到地形 / 地震落列）改为向 `OverlayRefreshQueue` 登记矩形或列，远景才跟着变。**不动 217 的方块层实现** |
| `src/main/java/com/yumo233/worldbox/client/pixel/SandboxPixelRenderer.java` | 加 `[far-view] mode=ortho dist=<d> band=<档> vhh=<半高>` 诊断行（每 5 秒一条），判据靠它确认是远景帧 |
| `src/test/java/com/yumo233/worldbox/far/VoxelSurfaceOverrideTest.java`（新增） | 纯数据单测（纯函数 / 默认不变 / 只改顶面 / 格式往返） |
| `tools/item225_far.py`（新增） | 判据读数工具：两帧 → `changed_ratio` / `mean_abs`，阈值写死（沿用 217 的 0.35 / 8.0） |
| `ci/visual/scenario/worldbox/prep-item225-far.sh`（新增） | 运行时准备（复用 217 prep） |
| `ci/visual/scenario/worldbox/item225-far.sh`（新增） | 远景正交机位造局、落机位、三灾各拍灾前/灾后（地震组只存盘并注明远景无建筑） |
| `ci/visual/scenario/worldbox/item225-far-gate.sh`（新增） | 判据薄壳：远景模式断言 / 受灾区 / 左缘对照 / 时间对照 / 改写读数，汇总 `verdict` |

**没改**：Item 217 的方块层实现（`DisasterVisuals`、`DisasterService` 的换料逻辑一字未动，只加了登记刷新队列的调用）；
shader（`sandbox_post.fsh`/`.json`）、`SandboxPixelLook`、调色板数据 —— 见下节「为什么不改 shader」。

## 为什么不改 shader uniform 数组长度（覆盖色怎么落槽）

217 的报告里写过：「想让它显示焦黑/病斑，得往调色板加色号——那要同时改 `sandbox_post.json` 的
uniform 数组长度（`TerrainColors[21]`、`TerrainSlots[7]`、`SeaIndex`）、`sandbox_post.fsh` 的数组声明、
`SandboxPixelLook.TERRAIN_SLOTS/SLOT_LO/SLOT_HI`，等于新增一层渲染约定」。

本条**没有走那条路**，所以 **shader uniform 数组长度一个都没动**（`TerrainColors` 仍 `[21]`、
`TerrainSlots`/`TerrainSlotLo`/`TerrainSlotHi` 仍 `[7]`、`SeaIndex` 仍 6、`MAX_TERRAIN` 仍 7）。

原因：像素管线按**颜色方向**把顶点色归类到最近的基色、再按长度比落槽。焦黑/病斑这类暗色，
方向必然贴着某个既有基色（纯灰黑贴岩石、暗绿贴森林），**加新基色反而会和岩石/雪撞方向**
（217 报告原话：「新增基色的方向会和岩石/雪撞，会把整片岩石判成烧痕」）。所以本条反过来：
**给覆盖色挑一个「方向贴既有基色、但长度压得很低」的颜色**，让它量化后落进最暗的槽：

| 覆盖色 | 打包 RGB | 方向贴的基色 | 长度比 | 量化落槽 |
|---|---|---|---|---|
| 焦黑 `COAL_COLOR` | (8,48,39) | 海床 SEABED (141,144,158) | 62/256 ≈ 0.24 | 海床槽 1 + 0 − 1 = **槽 0**（近黑 `#0b1114`） |
| 病斑 `BLIGHT_COLOR` | (0,45,0) | 森林 FOREST (0,106,0) | 45/106 ≈ 0.42 | 森林槽 2 + 0 − 1 = **槽 1**（暗绿 `#1c3626`） |

受光系数远低于 `ShadeMin=0.62`，量化时 `value=0`、`step=0`，落槽 = 基色槽 − 1（再被窗口夹住）。
所以焦黑是「近黑」、病斑是「暗绿」，两者区分得开，且和 217 近景的焦黑（coal_block）/ 病色（sculk）
色系协调（不要求逐像素一致）。这条「覆盖色 → 槽位」的分配写在这里，代码里 `VoxelSurfaceOverride`
的常量注释也写了一遍。

### 焦黑方向不能贴岩石（踩过的坑）

中性灰黑（如 `(45,42,40)`）**不会**贴海床：中和色方向对「岩石」基色 `(96,96,96)` 的 dot 是 0.9988，
对海床基色只有 0.9954 —— 岩石赢。而岩石槽是 3、`TerrainSlotLo` 下限夹到 2，量化结果是
**中绿 `(53,107,54)`**，和草地明暗几乎分不出来，远景根本看不出烧过（实测该档 `changed_ratio=0.2924` 不过线）。

只有**海床**基色的槽窗口下限是 0（另一个下限为 0 的是水面，但它会进 shader 的「海面分支」被涂成蓝色，
不能用）。所以焦黑必须贴着海床的**偏蓝**方向、且压得够暗。`(8,48,39)` 对海床 dot 0.8893、对岩石 0.8795，
余量 0.0099（比 float32 噪声大 5 个数量级）。**别把蓝调再抬高**：b 一高就翻到雪基色（槽 4 米白）。

## 单测

`./gradlew build`（GitHub Actions `build` job）**SUCCESS**，`VoxelSurfaceOverrideTest` 全绿。
测试覆盖工单验收 A 三条：

| 验收 | 断言 | 结果 |
|---|---|---|
| A.1 纯函数 | `coal_block` 有覆盖色、`sculk` 有覆盖色、两者不同；草地/泥土（NONE）无覆盖色；不认识 id 当 NONE | PASS |
| A.1 补 | 覆盖色是「暗」的：焦黑长度 < 海床基色 0.5、病斑长度 < 森林基色 0.6（才落得到暗槽） | PASS |
| A.2 默认不变 | 无灾害（全 NONE）的网格顶点色与「不带覆盖段」的旧图**逐字节相等**（岩壁 + 每个区域） | PASS |
| A.3 只改顶面 | 覆盖色不改地形高度（顶点位置逐项相等）、不改面数；只有被覆盖的格顶面颜色变了，其余不变 | PASS |
| 格式往返 | 覆盖 id 随高度图编码/解码一致；版本 1 旧图解出来覆盖 id 全 NONE | PASS |

## 云端画面

跑法（`visual.yml`，`worldbox/item225-far` 场景）：

```
gh workflow run visual.yml -R YuMo-233/worldbox --ref YuMo-233/item225-far-disaster \
  -f scene=worldbox/item225-far -f seed=20261206 \
  -f prep_script=ci/visual/scenario/worldbox/prep-item225-far.sh \
  -f gate_script=ci/visual/scenario/worldbox/item225-far-gate.sh \
  -f timeout_minutes=90 -f lang=en_us
```

场景做法：
- 世界种子 `20261206`，`/worldbox setup three` 造三国开局（三座城）。
- **机位是远景 / 正交**：相机在目标城正上方、`CAM_Y=430`、pitch 89（近乎正俯）。
  sea=66 时 `cameraY-sea=364 > overviewAbove(120)`，落在 `ViewState` 的 OVERVIEW 段（正交远景），
  画的是远景体素网格、不是近景真方块。`dist=364` 时像素档落 **MID**（世界锁定取样，
  整幅不会随时间漂，否则「只等时间」的对照组会被抖动顶红）。
- **采样区不写死，由程序投影给**：放灾时服务端把圆心 + 半径投到屏幕，打一行
  `[disaster-region] … screen_rect=x,y,w,h 屏=WxH 模式=远景`，判据拿这条的 `screen_rect` 当采样区
  （本轮 99×99 @ 377,190）。以前写死的 342×192 大框把大片没变的地面也算进去，读数会被稀释。
- **一灾一座城**（同 217）：火用城 #1、瘟疫用城 #2（痕迹写进方块不还原，同块地放完火再放瘟疫染不上）。
  灾害圆心夹到盘内（`setup three` 有两座城在角上）。
- 落位后先连拍两帧热身丢掉（llvmpipe 流式加载）。
- 每对拍四帧：`before` / `before-dup`（隔 8 s）/ 放灾 / `after` / `after-dup`。
- 地震组只拍灾前/灾后存盘作证据，判据不拿它当焦黑/病斑那一档（远景无建筑）。

判据（`tools/item225_far.py` + `item225-far-gate.sh`，阈值写死，**沿用 217 不放宽**）：

| 判据 | 阈值 | 说明 |
|---|---|---|
| 远景模式 | 诊断行必须 `[far-view] mode=ortho` | 证明这一帧确实是远景/正交，不是拿近景帧冒充 |
| 受灾区 `changed_ratio` | ≥ **0.35** | 采样区 = `[disaster-region]` 的 `screen_rect`（程序投影，本轮 99×99） |
| 受灾区 `mean_abs` | ≥ **8.0** | 逐通道绝对差均值 |
| 左缘对照 `changed_ratio` | ≤ **0.10** | 同一对帧里画面左上角 `2,2,14,14`，离灾变圆心 90 格开外 |
| 时间对照 `changed_ratio` | ≤ **0.10** | 不放灾、只等同样长的时间与加载 |
| 噪声基线 `changed_ratio` | ≤ **0.10** | 同状态连拍两帧，整幅 |
| 火-焦黑格 | ≥ **1000** | 服务端回执里的实际换料格数 |
| 瘟疫-病斑格 | ≥ **1000** | 同上 |

### 读数（run `49025327613`）

```
label=火-基线 region=(0, 0, 100, 100) pixels=10000 changed_pixels=0 changed_ratio=0.0000 mean_abs=0.00 max_abs=0 verdict=PASS
label=瘟疫-基线 region=(0, 0, 100, 100) pixels=10000 changed_pixels=0 changed_ratio=0.0000 mean_abs=0.00 max_abs=0 verdict=PASS
label=火-受灾区 region=(377, 190, 99, 99) pixels=9801 changed_pixels=3760 changed_ratio=0.3836 mean_abs=29.78 max_abs=207 verdict=PASS
label=瘟疫-受灾区 region=(377, 190, 99, 99) pixels=9801 changed_pixels=4003 changed_ratio=0.4084 mean_abs=25.11 max_abs=127 verdict=PASS
label=火-左缘 region=(2, 2, 14, 14) pixels=196 changed_pixels=0 changed_ratio=0.0000 mean_abs=0.00 max_abs=0 verdict=PASS
label=瘟疫-左缘 region=(2, 2, 14, 14) pixels=196 changed_pixels=0 changed_ratio=0.0000 mean_abs=0.00 max_abs=0 verdict=PASS
label=时间对照 region=(2, 2, 14, 14) pixels=196 changed_pixels=0 changed_ratio=0.0000 mean_abs=0.00 max_abs=0 verdict=PASS
label=火-焦黑格 读数=11288 下限=1000 verdict=PASS
label=瘟疫-病斑格 读数=11289 下限=1000 verdict=PASS
label=瘟疫-枯死格 读数=224 下限=0 verdict=PASS
  → 确认是远景帧、采样区由程序投影给出 verdict=PASS
  → 刷新发生在放灾之后、截图之前，且未重新进沙盘 verdict=PASS
verdict=GREEN
```

## 云端 GameTest 读数（run `49023135345`，`bf9ab004`）

两种沙盘尺寸各跑一遍，`] FAIL ` 一行都没有：

```
sandbox.size=512 ：========= 121 GAME TESTS COMPLETE IN 2.798 min ======================
sandbox.size=512 ：All 121 required tests passed :)
sandbox.size=1024：========= 121 GAME TESTS COMPLETE IN 7.776 min ======================
sandbox.size=1024：All 121 required tests passed :)
```

跟按列缓存直接相关的两条用例（读数是缓存命中之后的量级，不是整块真读）：

```
512 ：地坪增量刷新：170×170，1 次处理，最慢 7 ms（防跑飞上限 40 ms），城心 topSolid 78 → 81
512 ：地坪重发节流：广播 2 次，最近间隔 5000 ms
1024：地坪增量刷新：300×300，8 次处理，最慢 10 ms（防跑飞上限 40 ms），城心 topSolid 67 → 70
1024：地坪重发节流：广播 2 次，最近间隔 5000 ms
```

## 对照（改前的产物）

分支 `YuMo-233/item225-far-before` = 基线 `item217-disaster-visual` + 只 cherry-pick 场景/判据/工具
（**不含任何 Java 改动**，即没有远景覆盖色）。同一套场景、同一套判据（run `48766002023`）。

同一份判据在基线分支上是 RED：受灾区 `changed_ratio` 0.0876 / 0.0834（阈值 0.35），
免灾前后画面几乎没变；左缘对照还因当时采样框是大框而误动。证明这条门禁认得出「没远景覆盖色」与「有」的差别。

## 归因边界：这条 GREEN 证明不了 `(8,48,39)` 起了作用

`verdict=GREEN` 只证明「远景帧里受灾区的画面变了、且远离灾害的地方没变」。它**不能**把
`changed_ratio` 的上涨归给覆盖色，因为两次 run 之间采样方式同时变了三处：

| 项 | 老 run `48765265816` | 新 run `49025327613` |
|---|---|---|
| `[far-view]` | `mode=ortho dist=174.0 band=NEAR vhh=139.7` | `mode=ortho dist=364.0 band=MID vhh=290.8` |
| 采样框 | **写死** `342×192` = 65664 px（`region=(256,144,342,192)`） | **程序投影** `99×99` = 9801 px（`region=(377,190,99,99)`） |
| 火-受灾区 `changed_ratio` | **0.2197** | **0.3836** |
| 瘟疫-受灾区 `changed_ratio` | **0.2589** | **0.4084** |
| 火-焦黑格 | 5025 | 11288 |
| `verdict` | **RED** | **GREEN** |

相机从 `dist=174/NEAR` 拉到 `dist=364/MID`，同一个灾害半径在屏上只剩 99 px 见方；框跟着收到灾害本体上，
没被灾及的地面不再摊进来稀释。**框更紧 + 拉更远，本身就会把 `changed_ratio` 顶上去**，
所以 `0.2197 → 0.3836` 里「覆盖色真的变暗了」与「采样框换成紧框」的贡献分不开。
`焦黑格 5025 → 11288` 同理：那是 `[disaster-region]` 报的换料格数，跟像素判据不是一回事（换料本来就有，只是远景以前看不见）。

颜色这条主张只能落在下面两组证据上 —— 它们都不经过帧比对：

1. 三行 `[far-palette]`（同一 run 的 `client.log`，`Render thread` 打的调色板量化读数）：

```
[worldbox] [far-palette] 原地形 方块色=6D9930 rgb=109,153,48 量化槽=3 远景rgb=130,181,82
[worldbox] [far-palette] 烧后 方块色=083027 rgb=8,48,39 量化槽=0 远景rgb=11,17,20
[worldbox] [far-palette] 病后 方块色=002D00 rgb=0,45,0 量化槽=1 远景rgb=28,54,38
```

   `(8,48,39)` 落槽 0 → 远景 `(11,17,20)`（近黑），`(0,45,0)` 落槽 1 → `(28,54,38)`（暗绿），
   两者与原地形 `(130,181,82)` 拉得很开；这就是「远景能看出焦黑与病斑」的**直接**证据。
2. 单测 `VoxelSurfaceOverrideTest.overrideColorsAreDark()`（单测表 A.1）：覆盖色长度必须压到基色槽窗口下限以下，
   否则量化时落不到暗槽（方向那一半见上面 §焦黑方向不能贴岩石）。

要把「颜色」和「采样框」真正分开，得在**同一机位、同一采样框**下跑一次「有覆盖色 / 无覆盖色」两帧对拍。
本轮没做，所以这条报告的结论只到「远景帧里灾区变了、颜色映射读数对」为止，
不宣称 `changed_ratio` 的涨幅归因于颜色。

## 为什么要动 `SculptService`（远景色与「重发序号」的归属）

远景色重算写在 `SandboxHeightmapSender`，但「远景被要求刷了一轮」这件事的**可观测点**只有一个：
`SculptService.resendSeq(server)`。GameTest 用 `>`（变大了）与 `= 前值 + 1`（捏地形精确一次）两种写法断言它。

灾害改地表不走捏地形那条路（它要过 `OverlayRefreshQueue` 的 1 s 节拍，`prepare` 还在后台线程压），
序号不能跟着拖到下一轮，所以加了一个入口 `SculptService.noteFarViewRefresh(server)`：

- 一场改动记**一次**，**不按列记**。按列记（一个矩形几百列）会把序号顶飞，捏地形那条「精确 +1」的断言会破。
- 服务端没有状态时走 `state(server)` 现建（`computeIfAbsent`），不会 NPE。
- 捏地形自己的 `resend(...)` 里的自增没动。

## 为什么不按列读世界（覆盖 id 的缓存）

覆盖 id 一开始是「整图重算时每列 `getBlockState` 读一格地表方块」。功能对，但代价是**按列读世界**，
而远景取图**整图重算的频率等于捏地形的重发频率**（捏一次 `bumpOverlayVersion()` 一次 → 整图重建一次）。

云端 1024 阶段直接因此超时：`The action 'GameTest sandbox.size=1024' has timed out after 20 minutes.`
1024 是一百万列，一轮用例里重发上千次，读方块把整个步骤预算吃光（512 只是四分之一列数，所以只慢 1.6 倍，
小尺寸看不出来）。

改法：

| 点 | 做法 |
|---|---|
| 整图重算（`decorate`） | 抄按列缓存；**只看「这列算过没有」**，没算过才真读一格 |
| 增量刷新（`refreshColumnsReported`） | 同一条判据：算过抄缓存，没算过真读。第一块脏标落在没算过的列上照旧读、照旧广播 |
| 作废 | `OverlayRefreshQueue.markRect/markAll` 登记时就地把那片缓存作废（它才知道哪片变了） |

**判据只能是「算过没有」，不能拿高度当判据**：焦黑是把地表那一格换成 `coal_block`，高度根本不变，
按高度判就永远看不到焦黑；反过来城市地坪抬高会让整片矩形的高度全变，按高度判就变成每次全读，
预算（单次 10 ms 切片）立刻破。谁真改了地表方块，由 `invalidateSurfaceOverrides` 显式作废。

**「第一次脏标必发」靠什么保证**：`refreshColumns` 只有把本批矩形啃完才返回 `done=true`；
`CityPlateRefresher.tick` 见到 `done=false` 就直接 return，广播计数器不动、脏标留到下一 tick。
所以「缓存是空的」这件事本身不会吞掉广播 —— 会吞的是「判据写错 → 第一次 tick 要真读一大片 → 把 10 ms 切片啃穿」，
那一轮 run `48922145121` 两条用例就是一起红的：`第 1 次处理花了 669 ms，超过防跑飞上限 40 ms` 与
`第一次脏标没广播出去：0`。判据换成「算过没有」之后，第一次 tick 走「算过就抄」，`done=true`，广播照发；
上面那组读数（广播 2 次 / 间隔 5000 ms、最慢 7–10 ms）就是它现在的样子。

**已知边界**：缓存不感知「大面积换世界」——同尺寸重建地形（如 SimHost 重开一局）不经过 markRect，
缓存里的「算过」会跟到新世界。以后要治，在重建地形那里补一次 `invalidateSurfaceOverrides(全图)`。

**后台线程不许读方块**：`getBlockState` 会同步等区块加载（`ServerChunkCache.getChunk → join`），而区块加载得靠服务端线程推进；
后台重发线程（`prepare`）若拿着 `CACHE_LOCK` 去读，就会和「在 `OverlayRefreshQueue`/`CityPlateRefresher` 里等这把锁的服务端线程」互相等死。
所以 `decorate` 只在服务端线程真读；后台线程一律用缓存旧值（作废只清「算过没」，旧值仍在），漏的列由服务端线程下次刷新补。

## 已知边界

- **地震在远景不可见**：远景不画建筑（ADR 0002），建筑移除在远景没有对应像素；地震的地形升降会改
  远景高度，但那是地形不是「建筑被移除」。所以远景这一条只做火（焦黑）/ 瘟疫（病斑）两档，地震组只存盘。
- **覆盖色只影响地表那一层**：侧壁 / 水面 / 侧裙 / 地形高度都不动（单测 A.3 断言）。
- **粗层格覆盖**：远景俯瞰段用 V=4 粗格，一格 4×4 方块只按格原点那一列的地表方块取覆盖色，
  所以焦黑/病斑区的边缘是 4 格一块的方块边（远景本来就这粒度）。
- **高度图格式升版本 2**：每列多一字节覆盖 id，压缩后体积略增（1024² 多 1 MB 原始、压缩后远小于 1 MB 预算）；
  版本 1 旧图仍能解码（覆盖 id 全 NONE）。

## 截图

云端产物在 workflow artifact `ci-visual-out/` 下，路径：

```
ci-visual-out/worldbox/item225-far/shots/
  warmup-a.png / warmup-b.png              （落位热身帧，丢掉不用）
  01-fire-before.png   / -before-dup.png   / 01-fire-after.png   / -after-dup.png
  02-plague-before.png / -before-dup.png   / 02-plague-after.png / -after-dup.png
  03-quake-before.png  / 03-quake-after.png（远景无建筑，只存盘作证据）
  04-control-before.png / 04-control-after.png
```

截图只存盘，没有 Read 回看（人眼核图由主人这边做）。
