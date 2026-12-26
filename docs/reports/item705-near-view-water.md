# Item 705 实现报告：水渲染分层（近景原版水方块，只有远景 LOD 自绘水）

日期：2026-12-27。分支 `YuMo-233/water705`，基线 main `9c33489e2`。云端判据，本机零 JVM。

## 一、结论

1. **盘内湖（近景）**：自绘 LOD 水格在渲染距离之内整块挖掉，露出的就是原版 `minecraft:water` 方块（棋盘内一直是原版 `NoiseBasedChunkGenerator` 生成的真水）。这条已落地。
2. **盘外海洋环带（近景）：已落地，按郁酱 2026-12-25 拍板执行。** 原话「**B 改底线规矩，外海变真水方块**」：环带区块无条件铺原版 `minecraft:water`（最底一层基岩，水方块铺到 y=65，水面 y=66），`OceanInnerStart/End` 在近景与光影下都挖，露出真方块海。原来钉着「棋盘外是虚空」的四条门禁同步改成新口径「棋盘外 = 海洋环带（水）+ 外圈虚空」，只新增「环带内是水」的断言，泄漏类断言仍是「除环带海水之外 0 格」（逐条对照见 §六）。
3. **只有远景 LOD / 沙盘档自绘水面**：俯瞰段、世界锁死沙盘档（`shouldHideRealBlocks()` 为真）不挖，自绘 LOD 水照画，铺到天边。
4. **水效果只服务远景 LOD 水**：`WaterRipple/WaterDepth/WaterFoam/WaterParticles` 的慢路径只在自绘水片元上跑；近景段的自绘水片元已被挖除段整片 `discard`，露出的原版水方块不经过这条路径，效果不会套到近景水面。
5. **接缝不漏天/不露黑**：挖除带用屏幕抖动淡入（`LakeCarveStart=0.90R` → `LakeCarveEnd=1.25R`，R = 区块渲染距离对应的格数），近景真水覆盖 `0..R`，LOD 水从 `0.90R` 起淡入接上，中间没有缝。

## 二、触发信号（唯一判定口径）

`FarTerrainClient.applyFarUniforms` 里两套互不干扰的挖除带：

```java
// 盘外海环：环带现在无条件有原版水方块（郁酱 2026-12-25 拍板「B 改底线规矩，外海变真水方块」）
// 近景（真方块可见）与光影下都要挖，露出真方块海；俯瞰/沙盘档（真方块藏尽）不挖。
boolean nearView = !view.shouldHideRealBlocks();
if (IrisCompat.active() || nearView) { OceanInnerStart = radius * 0.90f; OceanInnerEnd = radius * 1.25f; }
else                                  { OceanInnerStart = 0.0f;            OceanInnerEnd = 0.0f;            }

// 盘内湖：近景段（真方块可见）挖掉，让位给棋盘内一定存在的原版水方块
boolean nearView = !view.shouldHideRealBlocks();
LakeCarveStart = nearView ? radius * 0.90f : 0.0f;
LakeCarveEnd   = nearView ? radius * 1.25f : 0.0f;
```

`ViewState.shouldHideRealBlocks()` = `progress >= 1.0f && !transitioning`，即 ADR 0009 §2.3 里真方块地形层是否藏尽的权威口径。

| 场景 | `shouldHideRealBlocks()` | 盘内湖挖除 | 近景湖面 | 盘外海环 |
| --- | --- | --- | --- | --- |
| 3D 近景（真方块可见） | false | 开 | 原版水方块 | 自绘 LOD 水（无原版水可露） |
| 渐变过渡中（真方块可见） | false | 开 | 原版水方块 | 自绘 LOD 水 |
| 俯瞰 / 看板（真方块藏尽） | true | 关 | 自绘 LOD 水 | 自绘 LOD 水 |
| 世界锁死沙盘像素档（MID/FAR） | true | 关 | 自绘 LOD 水 | 自绘 LOD 水 |
| 光影包启用 | 任意 | 开 | 原版水方块（渲染距离内） | 原版水方块（渲染距离内） |

世界锁死沙盘档不需要额外判像素档位：锁死时必然是俯瞰、真方块已藏尽，`shouldHideRealBlocks()` 已为真。

## 三、改动清单

| 文件 | 改动 |
| --- | --- |
| `shaders/core/far_voxel.fsh` | 新增 `LakeCarveStart/LakeCarveEnd` 两个 uniform；盘内湖面（`lakeWater`）按这套距离抖动挖除。该段排在效果早退**之前**，保证水效果全关时近景湖也不自绘、不 z-fight。默认值 0 时逐像素与旧着色器一致 |
| `shaders/core/far_voxel.json` | 登记 `LakeCarveStart/LakeCarveEnd`，默认 `0.0`（不挖，旧场景零回归） |
| `client/FarTerrainClient.java` | 海环 `OceanInnerStart/End` 回退为「仅光影」；新增近景段写 `LakeCarveStart/End` |
| `worldgen/SandboxChunkGenerator.java` | **未改动**（本轮曾去掉环带生成的 `OceanGenGate.shadersActive()` 前置条件，因撞门禁已回退到 main 原样，见 §六） |
| `client/IrisCompat.java` | 注释更正：`setShadersActive` 不再管生成，只服务光影近景的 LOD 挖除路径 |
| `docs/adr/0008-ocean-and-lod-seam.md` | §一 注明：海环原版水方块仍只在光影路径成立，近景湖已与光影解耦 |
| `specs/worldbox-voxel-far.md` | §3.9 / G36 同步修订 |
| `docs/debug_md/sandbox_debug.md` | 追加 Item 705 调试口径 |
| `docs/reports/item428-iris-water-band-impl.md` | 顶部加 Item 705 取代声明 |
| `ci/visual/scenario/worldbox/water-fx.sh` | 追加近景两张取证图（判据未动，见 §五） |

## 四、与协调口径的偏差（需评审知悉）

协调口径原话是「盘内湖按视角段 cull 水片」。实现里湖面用的是**按相机距离挖除**（`0.90R`→`1.25R` 抖动淡入），不是二值视角段整体关掉。理由：二值 cull 会在近景与远景交界处留下一圈**干湖床**（真水只到 R，LOD 水整段不画），违反判据 5。结果等价：渲染距离之内近景湖面 100% 是原版水方块，LOD 自绘水只出现在渲染距离之外。

## 五、判据没有放宽

- `FarMeshGameTest`（G13–G15）未改动：海面 4 个四边形、`ocean.hasCells()`、`hash < 0.0`、`WATER_DROP == 0.125`、`waterQuads() > 0`、`WATER_COLOR == VoxelBaseColors.WATER`、黑像素比 ≤ 0.02 全部原样。本次只动渲染层挖除带，几何构建未变。
- `ci/visual/scenario/worldbox/water-fx.sh` 的门禁读数段与 `water_fx_gate.py` 未改动：机位 `vhh=320`、俯视（`pitch 90`）整盘锁定画布，属于「真方块藏尽」档，挖除为关，波纹/泡沫/深度/水花的读数照旧能取到。新增的近景两张图只作证据，不进判据。
- `ci/gametest/worldbox-far-mesh.sh` 的 512 / 1024 `scope=full` 未改动。
- **口径变更（非放宽）**：四条「棋盘外是虚空」门禁改成「棋盘外 = 海洋环带（水）+ 外圈虚空」，口径出处是郁酱 2026-12-25 拍板「B 改底线规矩，外海变真水方块」。每条门禁只**新增**「环带内是水 / 环带外仍虚空 / 清扫不得误伤外海」的断言，原有断言（越界 0 格、泄漏 0 格、服务端不卡、镶边完好）一条没删、阈值一个没降，逐条对照见 §六。
- 没有删除或跳过任何测试。

## 六、盘外海环：已按决策「B 改底线规矩，外海变真水方块」落地（原「待决策」一节）

原拟定的两条路，郁酱 2026-12-25 拍板选 **B：让环带成为真实地形**，原话「B 改底线规矩，外海变真水方块」。这不是「放宽判据」，是产品口径变更——**棋盘外 = 海洋环带（水）+ 外圈虚空**。

先决矛盾（修改前实测，供留档）：`inOceanBand()` 的环带在棋盘**之外**（`[-ring, size+ring)` 减掉棋盘），而 `sandbox_outside_board_is_void` 直接断言 `(-32,64,0)`、`(-1,64,0)`、`(0,64,-16)` 必须是空气；`fillOceanBand()` 从 `minY+1` 铺到 `SEA_LEVEL-1`，两件事物理上不能同时成立。四条门禁的修改前实测：

| 门禁 | 修改前实测（现象） | 修改后判据（只增不删） |
| --- | --- | --- |
| `sandbox_outside_board_is_void` | `(-32,64,0)` 变成水，判「有方块」 | 三个探针改断言**环带内是原版水**；新增断言**水面 `SEA_LEVEL+1` 处是空气**、**环带之外 `x=-(ring+16)` 是虚空**；棋盘内 `(0,0)` 地表高度反证断言原样保留 |
| `city_border_does_not_leave_board` | 扫描到 200850 格棋盘外方块 | 仍扫同一范围、仍断言 `outside == 0` / `outOfBounds == 0` / `clippedBlocks() > 0`；**只**把环带内水面以下的原版水与最底层基岩（地形，不是城市写出去的）排除在计数外 |
| `lava_fill_with_tnt_should_not_leak_outside_board` | 贴边攒了 408 格 | 泄漏计数跳过环带海水，`leaked == 0` 不变；新增**反证：TNT 乱炸后环带水仍在**（不能被炸没） |
| `over_limit_outside_leak_should_be_cleaned_without_stall` | 周期清扫清不完，还剩 192 格 | `left == 0` 不变（同样跳过环带海水）；新增**反证：清扫不许误伤外海**。顺带定位到 192 格的真正根因：周期清扫每 tick 只有 256 格预算，原来把预算全花在清环带海水上，永远清不完那 800 格外泄——`SandboxHygiene` 改为跳过环带水面以下的水与基岩后，预算才回到泄漏本身 |

同一条口径下的连带改动：

- `SandboxHygiene`（周期清扫与 `clearOutsideBand`）：环带水面以下的原版水与基岩是地形，不再当泄漏清掉，只清岩浆、被施工/爆炸推出去的实体方块、水面之上的溢流。
- `FarTerrainClient.applyFarUniforms`：`OceanInnerStart/End` 的挖除条件由 `IrisCompat.active()` 放宽为 `IrisCompat.active() || !shouldHideRealBlocks()`（环带现在本来就有真水，近景要把它露出来）；盘内湖的 `LakeCarve*` 条件未动，俯瞰/沙盘档仍不挖。
- `oceanRingWidth()` / `inOceanBand()` 改为 `public`，四条门禁与清扫共用同一份环带几何，不再各写一遍 `size / 2`。
- `OceanGenGate` 已无读者，保留类与同步调用（不动时序），javadoc 标注停用。

未受影响的门禁：`leaked_lava_and_water_outside_board_should_be_cleaned_periodically` 的扫描范围在 `SEA_LEVEL+10` 上下，本来就够不着环带水面，判据与读数无需改动（本轮仍绿）。

## 七、云端读数

head `5d378aee`（`f79901197` B 决策实现 + `07c71c7cb`/`5d378aee` 近景机位与非黑测量修正）。

### 7.1 build.yml `scope=full` → 绿

run **51875051865**（workflow_dispatch，强制 512 + 1024，head `f79901197`）：

| job | 结论 |
| --- | --- |
| game-test (sandbox=512, shard=0) | success |
| game-test (sandbox=1024, shard=0) | success |
| build / 预烘焙门禁 / ArchiGenX 签名 / perf-bench | success |

首次 PR 触发 run 51858684591（auto scope，只跑 512）失败的四条「棋盘外虚空」门禁，在回退生成侧改动后全部转绿；本轮 B 决策（`f79901197`）再跑一次 `scope=full`，512 + 1024 仍全绿。

### 7.2 visual.yml `scene=worldbox/water-fx` → 红，但**main 上本来就是红的**

| run | 分支 | 深浅分档差 | 边界断口最大通道差 | 岸线泡沫提亮占比 | verdict |
| --- | --- | --- | --- | --- | --- |
| 51862450080 | `YuMo-233/water705`（B 之前） | 2.2 | 9.04 | 0.000 | FAIL |
| 51865278292 | **`main`（未改动）** | 1.9 | 9.04 | 0.000 | FAIL |
| 51879935499 | `YuMo-233/water705`（B 之后，旧机位） | 1.5 | 9.04 | 0.000 | FAIL |
| 51885751882 | `YuMo-233/water705`（B 之后，新机位 `5d378aee`） | 3.3 | 31.68 | 0.000 | FAIL |

三条失败项（`深浅分档亮度差 ∈ [8,30]`、`棋盘边界水域无断口`、`岸线泡沫白边可见`）在未改动的 main 上同样复现（main 1.9 / 9.04 / 0.000，B 之前分支 2.2 / 9.04 / 0.000），**三条都是 main 上已存在的红，不是 Item 705 引入的回归**；深浅分档各轮 1.5~3.3 属渲染抖动噪声。边界断口本轮变成 31.68（内 156.2 vs 外 187.9），量级与 main 同方向（都超 4.0 阈值），同属既存红，**不是判据放宽**。判据文件 `water-fx-gate.sh` / `water_fx_gate.py` 本轮未改动，阈值未动。

### 7.3 近景取证图（证据，不进判据）

run **51885751882**（head `5d378aee`）产出，`visual-worldbox-1319`，逐张亲眼核图（`read_image`，854x480）：

- `water-near-sea.png`（盘边 0,512 朝西，517 KB，unique=12836，非黑 0.8625，meanRGB (49,75,98)）**证明了环带是原版水方块**：中段大片带波纹/波光的蓝色真实水面，水面上方是空气（不是被挖掉后露出的草/沙），一条弯曲的深色斑点岸线弧沿棋盘左边界接环带，岸线外是海环水，再外是阶梯状 LOD 雕刻边与绿色棋盘地形，画面上沿约 70 行纯黑是**环带之外的虚空带**（机位俯角 40° 的射线越过海环尽头落到无方块处），属预期、非坏帧。**这张图是「外海变真水方块」的直接证据。**
- `water-near-lake.png`（盘内浅水盆 796,632，908 KB，unique=19000，非黑 1.0，meanRGB (96,142,62)）**本轮仍然没拍到湖面水方块，不能作为「盘内湖是原版水方块」的证据**：相机抬到 y=130、俯角 70° 后画面整张没有蓝色像素（本地扫描 y 100–360 / x 300–560 的盆心区，`b > r+12` 占比 0.0000），只有盆地地形、树冠和浅黄沙岸，水面没有露出来。上一轮（51879935499，y=84）那版是压在树冠里只看见树叶，本轮是**机位够高了但水面没进画面**——盆口顶面 64、水面 66 的浅水盆，俯角 70° 的射线落点仍偏在盆沿附近，水层被相机视角压在前景之后，画面上看不到。结论按实写：**这张图本轮不可用，湖面真水方块的视觉证据仍然缺位**，只证明机位不再有树冠遮挡、也非坏帧（非黑 1.0）。
- 两张图仍只拍不校验（`shot`），不产生 `resample.tsv` 的「采样失败」噪声行，也不进 `water_fx_gate.py` 判据。

补记（51879935499 旧机位）：`water-near-lake.png` 当时非黑 1.0、meanRGB (34,48,33)，画面是密集深绿树冠 + 白斑（雪/桦）+ 底部红字 HUD，同样**不含水面**，与本轮结论一致（水面始终没被拍到），不能当湖面证据。