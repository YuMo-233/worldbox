# Item 705 实现报告：水渲染分层（近景原版水方块，只有远景 LOD 自绘水）

日期：2026-12-27。分支 `YuMo-233/water705`，基线 main `9c33489e2`。云端判据，本机零 JVM。

## 一、结论

1. **盘内湖（近景）**：自绘 LOD 水格在渲染距离之内整块挖掉，露出的就是原版 `minecraft:water` 方块（棋盘内一直是原版 `NoiseBasedChunkGenerator` 生成的真水）。这条已落地。
2. **盘外海洋环带（近景）：未落地，被门禁挡住，已上报待决策。** 让环带无条件铺原版海水会直接撞碎四条「棋盘外必须是虚空」的硬门禁（见 §六），需要协调/郁酱拍板后才能做。本轮保持环带生成的原有条件不变。
3. **只有远景 LOD / 沙盘档自绘水面**：俯瞰段、世界锁死沙盘档（`shouldHideRealBlocks()` 为真）不挖，自绘 LOD 水照画，铺到天边。
4. **水效果只服务远景 LOD 水**：`WaterRipple/WaterDepth/WaterFoam/WaterParticles` 的慢路径只在自绘水片元上跑；近景段的自绘水片元已被挖除段整片 `discard`，露出的原版水方块不经过这条路径，效果不会套到近景水面。
5. **接缝不漏天/不露黑**：挖除带用屏幕抖动淡入（`LakeCarveStart=0.90R` → `LakeCarveEnd=1.25R`，R = 区块渲染距离对应的格数），近景真水覆盖 `0..R`，LOD 水从 `0.90R` 起淡入接上，中间没有缝。

## 二、触发信号（唯一判定口径）

`FarTerrainClient.applyFarUniforms` 里两套互不干扰的挖除带：

```java
// 盘外海环：只服务光影路径（无光影时海环没有原版水方块，挖了会漏天）
if (IrisCompat.active()) { OceanInnerStart = radius * 0.90f; OceanInnerEnd = radius * 1.25f; }
else                     { OceanInnerStart = 0.0f;            OceanInnerEnd = 0.0f;            }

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
- 没有删除或跳过任何测试。

## 六、盘外海环为什么没做（撞门禁，待决策）

让 `SandboxChunkGenerator` 无条件在棋盘外铺原版海水，会同时撞碎四条钉着「棋盘外必须是虚空」的硬门禁：

| 门禁 | 失败现象（实测） |
| --- | --- |
| `sandbox_outside_board_is_void` | 棋盘外 `(-32, 64, 0)` 变成 `minecraft:water` |
| `city_border_does_not_leave_board` | 扫描到 200850 格棋盘外方块 |
| `lava_fill_with_tnt_should_not_leak_outside_board` | 贴边攒了 408 格泄漏方块 |
| `over_limit_outside_leak_should_be_cleaned_without_stall` | 周期清扫清不完，还剩 192 格 |

根因：`inOceanBand()` 的环带在棋盘**之外**（`[-ring, size+ring)` 减掉棋盘），而 `sandbox_outside_board_is_void` 直接断言 `(-32,64,0)`、`(-1,64,0)`、`(0,64,-16)` 必须是空气；`fillOceanBand()` 又会从 `minY+1` 铺到 `SEA_LEVEL-1`，两件事物理上不能同时成立。

这不是「放宽判据」能解决的——它改的是「棋盘浮在虚空里」这条底座不变量。两条路需要拍板：

1. **保持环带虚空**（当前实现）：近景海环只能继续自绘 LOD，满足不了郁酱「外面那圈海也用原版水方块」的字面要求。
2. **让环带成为真实地形**：同步修订上述四条门禁（属于产品口径变更，不是放宽），环带原版水 + 近景挖除一并落地。

## 七、云端读数

head `97bf90e3c`（+ 本条场景微调）。

### 7.1 build.yml `scope=full` → 绿

run **51862432866**（workflow_dispatch，强制 512 + 1024）：

| job | 结论 |
| --- | --- |
| game-test (sandbox=512, shard=0) | success |
| game-test (sandbox=1024, shard=0) | success |
| build / 预烘焙门禁 / ArchiGenX 签名 / perf-bench | success |

首次 PR 触发 run 51858684591（auto scope，只跑 512）失败的四条「棋盘外虚空」门禁，在回退生成侧改动后全部转绿。

### 7.2 visual.yml `scene=worldbox/water-fx` → 红，但**main 上本来就是红的**

| run | 分支 | 深浅分档差 | 边界断口最大通道差 | 岸线泡沫提亮占比 | verdict |
| --- | --- | --- | --- | --- | --- |
| 51862450080 | `YuMo-233/water705` | 2.2 | 9.04 | 0.000 | FAIL |
| 51865278292 | **`main`（未改动）** | 1.9 | 9.04 | 0.000 | FAIL |

三条失败项（`深浅分档亮度差 ∈ [8,30]`、`棋盘边界水域无断口`、`岸线泡沫白边可见`）在未改动的 main 上以同样数值复现，差值 2.2 vs 1.9 属渲染抖动噪声。**结论：这三条是 main 上已存在的红，不是 Item 705 引入的回归。**判据文件 `water-fx-gate.sh` / `water_fx_gate.py` 本轮未改动。

### 7.3 近景取证图（证据，不进判据）

run 51862450080 产出：

- `ci-visual-out/worldbox/water-fx/shots/water-near-lake.png`（盘内浅水盆 796,632，469 KB，unique=17627）
- `ci-visual-out/worldbox/water-fx/shots/water-near-sea.png`（盘边 0,512 朝西，641 KB，unique=13974）

两张图带天空（俯角 20–22°），过不了 `shot_valid` 的「非黑 ≥ 0.99」门槛，已改为只拍不校验（`shot`），不产生 `resample.tsv` 的「采样失败」噪声行，也不进 `water_fx_gate.py` 判据。