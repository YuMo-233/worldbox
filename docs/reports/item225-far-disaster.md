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
| `src/main/java/com/yumo233/worldbox/far/SandboxHeightmapSender.java` | `decorate`/`refreshColumns`/`prepare` 读地表真方块 → 覆盖 id（`coal_block`→COAL、`sculk`→BLIGHT、其余 NONE），随高度图下发 |
| `src/main/java/com/yumo233/worldbox/god/DisasterService.java` | 火/瘟疫换料后重发高度图（`notifyExternalTerrainChange`），远景才跟着变。**只加重发调用，不动 217 的方块层实现** |
| `src/main/java/com/yumo233/worldbox/client/pixel/SandboxPixelRenderer.java` | 加 `[far-view] mode=ortho dist=<d> band=<档> vhh=<半高>` 诊断行（每 5 秒一条），判据靠它确认是远景帧 |
| `src/test/java/com/yumo233/worldbox/far/VoxelSurfaceOverrideTest.java`（新增） | 纯数据单测（纯函数 / 默认不变 / 只改顶面 / 格式往返） |
| `tools/item225_far.py`（新增） | 判据读数工具：两帧 → `changed_ratio` / `mean_abs`，阈值写死（沿用 217 的 0.35 / 8.0） |
| `ci/visual/scenario/worldbox/prep-item225-far.sh`（新增） | 运行时准备（复用 217 prep） |
| `ci/visual/scenario/worldbox/item225-far.sh`（新增） | 远景正交机位造局、落机位、三灾各拍灾前/灾后（地震组只存盘并注明远景无建筑） |
| `ci/visual/scenario/worldbox/item225-far-gate.sh`（新增） | 判据薄壳：远景模式断言 / 受灾区 / 左缘对照 / 时间对照 / 改写读数，汇总 `verdict` |

**没改**：Item 217 的方块层实现（`DisasterVisuals`、`DisasterService` 的换料逻辑一字未动，只加了重发调用）；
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
| 焦黑 `COAL_COLOR` | (45,42,40) | 海床 SEABED (158,144,141) | 73/256 ≈ 0.29 | 海床槽 1 + 0 − 1 = **槽 0**（近黑 `#0b1114`） |
| 病斑 `BLIGHT_COLOR` | (0,45,0) | 森林 FOREST (0,106,0) | 45/106 ≈ 0.42 | 森林槽 2 + 0 − 1 = **槽 1**（暗绿 `#1c3626`） |

受光系数远低于 `ShadeMin=0.62`，量化时 `value=0`、`step=0`，落槽 = 基色槽 − 1（再被窗口夹住）。
所以焦黑是「近黑」、病斑是「暗绿」，两者区分得开，且和 217 近景的焦黑（coal_block）/ 病色（sculk）
色系协调（不要求逐像素一致）。这条「覆盖色 → 槽位」的分配写在这里，代码里 `VoxelSurfaceOverride`
的常量注释也写了一遍。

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
  -f timeout_minutes=90
```

场景做法：
- 世界种子 `20261206`，`/worldbox setup three` 造三国开局（三座城）。
- **机位是远景 / 正交**：相机在目标城正上方、离地 `CAM_Y=240`、pitch 89（近乎正俯）。
  sea=66 时 `cameraY-sea=174 > overviewAbove(120)`，落在 `ViewState` 的 OVERVIEW 段（正交远景），
  画的是远景体素网格、不是近景真方块。正交视野半高 ≈ 174 × tan(35°) ≈ 122 格，纵向约 244 格，
  半径 40 的灾变圆盘（直径 80 格）占屏幕纵向约 33%、落在画面中央。
- **一灾一座城**（同 217）：火用城 #1、瘟疫用城 #2（痕迹写进方块不还原，同块地放完火再放瘟疫染不上）。
  灾害圆心夹到盘内（`setup three` 有两座城在角上）。
- 落位后先连拍两帧热身丢掉（llvmpipe 流式加载）。
- 每对拍四帧：`before` / `before-dup`（隔 8 s）/ 放灾 / `after` / `after-dup`。
- 地震组只拍灾前/灾后存盘作证据，判据不拿它当焦黑/病斑那一档（远景无建筑）。

判据（`tools/item225_far.py` + `item225-far-gate.sh`，阈值写死，**沿用 217 不放宽**）：

| 判据 | 阈值 | 说明 |
|---|---|---|
| 远景模式 | 诊断行必须 `[far-view] mode=ortho` | 证明这一帧确实是远景/正交，不是拿近景帧冒充 |
| 受灾区 `changed_ratio` | ≥ **0.35** | 受灾区 = 画面 30%~70% × 30%~70%（灾变圆盘落画面中央） |
| 受灾区 `mean_abs` | ≥ **8.0** | 逐通道绝对差均值 |
| 左缘对照 `changed_ratio` | ≤ **0.10** | 画面 2%~12% × 35%~65%，离城心 90 格开外 |
| 时间对照 `changed_ratio` | ≤ **0.10** | 不放灾、只等同样长的时间与加载 |
| 噪声基线 `changed_ratio` | ≤ **0.10** | 同状态连拍两帧，整幅 |
| 火-焦黑格 | ≥ **1000** | 服务端回执里的实际换料格数 |
| 瘟疫-病斑格 | ≥ **1000** | 同上 |

### 读数（run `48765265816`）

> 见下方「实测读数」节（CI 跑完后填入）。

## 对照（改前的产物）

分支 `YuMo-233/item225-far-before` = 基线 `item217-disaster-visual` + 只 cherry-pick 场景/判据/工具
（**不含任何 Java 改动**，即没有远景覆盖色）。同一套场景、同一套判据（run `48766002023`）。

> 见下方「改前对照读数」节（CI 跑完后填入）。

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
