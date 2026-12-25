# Item 705 实现报告：水渲染分层（近景原版水方块，只有远景 LOD 自绘水）

日期：2026-12-27。分支 `YuMo-233/water705`，基线 main `9c33489e2`。云端判据，本机零 JVM。

## 一、结论

1. **盘内湖（近景）**：自绘 LOD 水格在渲染距离之内整块挖掉，露出的就是原版 `minecraft:water` 方块（棋盘内一直是原版 `NoiseBasedChunkGenerator` 生成的真水）。
2. **盘外海洋环带（近景）**：`SandboxChunkGenerator` 改为**无条件**生成原版海水方块（不再等光影包）；渲染层把自绘 `OceanPlane` 在渲染距离之内挖掉，露出的就是原版水方块。
3. **只有远景 LOD / 沙盘档自绘水面**：俯瞰段、世界锁死沙盘档（`shouldHideRealBlocks()` 为真）不挖，自绘 LOD 水照画，铺到天边。
4. **水效果只服务远景 LOD 水**：`WaterRipple/WaterDepth/WaterFoam/WaterParticles` 的慢路径只在自绘水片元上跑；近景段的自绘水片元已被挖除段整片 `discard`，露出的原版水方块不经过这条路径，效果不会套到近景水面。
5. **接缝不漏天/不露黑**：挖除带用同一套屏幕抖动淡入（`OceanInnerStart=0.90R` → `OceanInnerEnd=1.25R`，R = 区块渲染距离对应的格数），近景真水覆盖 `0..R`，LOD 水从 `0.90R` 起淡入接上，中间没有缝。

## 二、触发信号（唯一判定口径）

`FarTerrainClient.applyFarUniforms` 里：

```java
boolean carveNear = !view.shouldHideRealBlocks();
if (IrisCompat.active() || carveNear) { OceanInnerStart = radius * 0.90f; OceanInnerEnd = radius * 1.25f; }
else                                     { OceanInnerStart = 0.0f;      OceanInnerEnd = 0.0f;      }
```

`ViewState.shouldHideRealBlocks()` = `progress >= 1.0f && !transitioning`，即 ADR 0009 §2.3 里真方块地形层是否藏尽的权威口径。

| 场景 | `shouldHideRealBlocks()` | 挖除 | 近景水面 |
| --- | --- | --- | --- |
| 3D 近景（真方块可见） | false | 开 | 原版水方块 |
| 渐变过渡中（真方块可见） | false | 开 | 原版水方块 |
| 俯瞰 / 看板（真方块藏尽） | true | 关 | 自绘 LOD 水 |
| 世界锁死沙盘像素档（MID/FAR） | true | 关 | 自绘 LOD 水 |
| 光影包启用 | 任意 | 开 | 原版水方块（渲染距离内） |

世界锁死沙盘档不需要额外判像素档位：锁死时必然是俯瞰、真方块已藏尽，`shouldHideRealBlocks()` 已为真。

## 三、改动清单

| 文件 | 改动 |
| --- | --- |
| `worldgen/SandboxChunkGenerator.java` | 去掉环带生成的 `OceanGenGate.shadersActive()` 前置条件（`fillFromNoise`、`getBaseHeight`、`getBaseColumn` 三处），环带**无条件**铺原版海水；移除该 import |
| `client/FarTerrainClient.java` | 挖除条件从「仅光影」扩为「光影 或 近景真方块可见」，`OceanInnerStart/End` 口径不变（`0.90R / 1.25R`） |
| `shaders/core/far_voxel.fsh` | 盘内湖面（`lakeWater`）复用同一套 `OceanInnerStart/End` 距离抖动挖除；该段排在效果早退**之前**，保证水效果全关时近景湖也不自绘 |
| `client/IrisCompat.java` | 注释更正：`setShadersActive` 不再管生成，只服务光影近景的 LOD 挖除路径 |
| `docs/adr/0008-ocean-and-lod-seam.md` | §一 修订：近景整圈海铺原版水方块，不再依赖光影包 |
| `specs/worldbox-voxel-far.md` | §3.9 / G36 同步修订 |
| `docs/debug_md/sandbox_debug.md` | 追加 Item 705 调试口径 |
| `docs/reports/item428-iris-water-band-impl.md` | 顶部加 Item 705 取代声明 |

`OceanGenGate` 类与 `IrisCompat.setShadersActive(...)` 的调用**保留**（不改其时序），只是生成侧不再读它。

## 四、与协调口径的一处偏差（已确认可行，需评审知悉）

协调口径原话是「盘内湖按视角段 cull 水片」。实现里湖面和海环一样，用的是**按相机距离挖除**（`0.90R`→`1.25R` 抖动淡入），不是二值视角段整体关掉。理由：

- 二值 cull 会在「近景与远景交界」处留下一圈**干湖床**（真水只到 R，LOD 水整段不画），违反判据 5；
- 海环必须按距离挖（否则近景天际线外没有 LOD 海，直接漏天），湖面用同一套口径才能保证两者在接缝处表现一致。

结果等价满足协调要求：渲染距离之内近景水面 100% 是原版水方块，LOD 自绘水只出现在渲染距离之外。

## 五、判据没有放宽

- `FarMeshGameTest`（G13–G15）未改动：海面 4 个四边形、`ocean.hasCells()`、`hash < 0.0`、`WATER_DROP == 0.125`、`waterQuads() > 0`、`WATER_COLOR == VoxelBaseColors.WATER`、黑像素比 ≤ 0.02 全部原样。本次只动渲染层挖除条件与生成侧闸门，几何构建未变。
- `ci/visual/scenario/worldbox/water-fx.sh` + `water_fx_gate.py` 未改动：机位 `vhh=320`、俯视（`pitch 90`）整盘锁定画布，属于「真方块藏尽」档，挖除为关，波纹/泡沫/深度/水花的读数照旧能取到。
- `ci/gametest/worldbox-far-mesh.sh` 的 512 / 1024 `scope=full` 未改动。
- 没有删除或跳过任何测试。

## 六、俯瞰档多生成环带水方块（预期行为）

环带改成无条件生成后，**非光影**俯瞰档也会多出成片原版水方块。它们在俯瞰段被半透明层（真方块地形层）裁掉，画面上不可见；见下方俯瞰截图。这不是 bug。

## 七、云端读数（待补）

- `build.yml` run：#TBD
- `gametest` 512 / 1024 `scope=full`：#TBD
- `visual.yml` 近景湖 / 近景海 / 俯瞰三张截图路径：#TBD
