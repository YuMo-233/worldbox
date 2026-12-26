# Item 428 实现报告：Iris 光影下棋盘外环带铺原版海水（N=32 区块）

> **Item 705 修订（2026-12-27）**：本报告「只在光影启用时才铺环带海水」的拍板口径已被 Item 705 取代——环带海水现在**无条件生成**（近景一律原版水方块），自绘 LOD 水在渲染距离之内整块挖掉（海环与盘内湖同口径）；挖除条件从「光影启用」扩展为「光影启用或近景真方块可见」，俯瞰/沙盘档自绘水照画。`OceanGenGate` 生成侧闸门已停用（类保留）。最新口径见 ADR 0008 §一 与本报告续篇 `item705-near-view-water.md`。

日期：2026-12-19。分支 `item-428/iris-water-band`，PR #266。云端判据，本机零 JVM。

## 拍板口径

郁酱拍板：Iris 光影生效时，棋盘外**环带**改由原版海水方块铺（水面吃 Iris 水体着色）；非光影保持自绘 `OceanPlane` 不变；`PostFxLayer` 零改动。

## 改了什么

| 文件 | 改动 |
|---|---|
| `sandbox/OceanGenGate.java` | 新增：纯 Java 静态开关，客户端把光影状态同步给同进程专用服务端（`OceanGenGate.setShadersActive/active`） |
| `worldgen/SandboxChunkGenerator.java` | `fillFromNoise` 后：光影在用时，环带区块填原版水（最底基岩一层 + 水到 y=65）；`inOceanBand/oceanRingWidth/chunkTouchesOceanBand` |
| `client/IrisCompat.java` | 刷新时把 `IrisApi.isShaderPackInUse()` 同步给 `OceanGenGate` |
| `far/OceanPlane.java` | 新增 `build(seaLevel, size, drop)` 带下压量的海面几何（光影 LOD 用 drop=0，与非光影自绘面互不影响） |
| `client/FarTerrainClient.java` | 光影下上传 `irisOceanHandle`（drop=0 海面）、只画渲染距离之外（`OceanInner` 挖洞）、画 LOD 留痕日志 |
| `client/postfx/PostFxLayer.java` | 仅光影下照常跑（零逻辑改动） |
| `ci/visual/scenario/worldbox/iris-water-gate.sh` / `iris_water_gate.py` / `prep-iris-probe.sh` | 新增：Item 428 判据（见下） |
| `docs/adr/0008-ocean-and-lod-seam.md` / `docs/reports/iris-compat-research.md` / `specs/worldbox-voxel-far.md` | 文档 |
| `tools/iris_scene.py` | 远海机位 + `iris-far.png` |

## 环带 N 是多少、为什么

N = **32 区块 = 512 格**（棋盘边长一半，每边多出一半）。理由：
- 棋盘 1024 → 环带 512 格是报告推荐值：近处吃到原版水光影，远处受原版渲染距离限制，不承诺海铺到天边；
- 刻意从 `SandboxParams.size() / 2` 推导（`oceanRingWidth()`）而非写死：Item 424 落地后世界域外沿是 `center + size`，两边自动对齐；
- 水面 y=66（水方块顶面 66，水方块到 65），最底一层基岩兜底，其余全水；只填环带区块、只在光影在用时走。

## 判据原文（`iris_water_gate.py`）

1. 日志有 `[worldbox-ocean] 环带海水已生成 ... 环带宽 512 格（32 区块）...水面 y=66` —— 服务端真铺了环带海水且 N=32；
2. 日志有 `[worldbox-postfx] post chain 载入` 且至少有 n=1 与 n>=100 两条 `frame n=` —— 后处理链在光影下仍在每帧跑；
3. 三张图探针洋红 `magenta_frac ∈ [0.15, 0.40]` —— 后处理 pass 真写到主帧上；
4. `iris-sea.png` 去洋红后 `water_frac >= 0.25` 且 `sea_lum_std >= 2.0` —— 环带海水被原版/Iris 水体管线渲染出来；
5. 无光影失败/崩溃标记。

判据**没有放宽**（`water_frac` 从 0.12 收紧到 0.25：环带实测 0.7270，旧对照实测 0.1278，阈值卡在中间）。`iris-far.png` 远海地平线带只记录、不断言（见下方路线分析）。

## run 链接与 verdict

| 用途 | run | verdict |
|---|---|---|
| 本 PR（tighten 判据）visual iris | [50412459814](https://github.com/YuMo-233/worldbox/actions/runs/50412459814) | **PASS**（water_gate 15 条全过） |
| build & game-test（PR 触发，含 1024 档） | [50413591298](https://github.com/YuMo-233/worldbox/actions/runs/50413591298) | **PASS**（build / game-test 512 / game-test 1024 全 success） |
| 本 PR 非光影回归 water-fx | [50404440072](https://github.com/YuMo-233/worldbox/actions/runs/50404440072) | **PASS**（8 条全过） |
| 旧对照（无环带海水）visual iris | [50410000513](https://github.com/YuMo-233/worldbox/actions/runs/50410000513) | **FAIL**（环带/环带宽度/水面 y 三条日志判红） |
| 早期允许未知 shader 探针 | [50397053215](https://github.com/YuMo-233/worldbox/actions/runs/50397053215) | FAIL（已 revert） |

旧对照分支 `item-428/iris-water-negctl` @ `38f84c5c` 原本没有判据文件，证据不成立；已把最新判据补到该分支（`277bf65e`）重跑，判红成立。

关键读数：环带 `water_frac=0.7270 blue_mean=114.2`；旧对照 `water_frac=0.1278`（自绘 OceanPlane 残影，远低于 0.25）。

## 衔接阈值与实测

- 海面 LOD 用 `OceanPlane.build(SEA_LEVEL, size, 0.0f)`：与原版水方块顶面**同高**（实测 y=66.0，日志 `高度差=0.0`）；
- LOD 内沿挖洞 `OceanInnerStart=radius*0.90 / OceanInnerEnd=radius*1.25`，只在渲染距离**之外**画，不与环带原版水重叠；
- 色调：LOD 水面取 `VoxelFarColors.water()`，与环带原版水同色，不另调。

## LOD 在 Iris 下的渲染路线（当前真实状态）

远景 LOD 海面是**自绘几何 + 自有 `worldbox:far_voxel` ShaderInstance**，不是原版渲染类型。Iris 的 `MixinShaderInstance.iris$shouldSkipThis()` 在光影生效且 `allowUnknownShaders=false` 时，会把一切非 `ExtendedShader/FallbackShader` 的自定义 ShaderInstance 跳过（源码 `common/.../mixin/MixinShaderInstance.java`，`else` 分支 `return !(... instanceof ExtendedShader || ... instanceof FallbackShader || !shouldOverrideShaders())`）。因此：
- 现状：光影下 `drawMeshesWith(..., withOcean=true, withTerrain=false)` 直接 `return`（`FarTerrainClient.java:534`），LOD 海面不画；自绘远海被 Iris 程序遮罩；
- 已证伪近路：(1) `allowUnknownShaders=true` 放行 → 帧近乎黑（主帧合成被打断），已 revert；(2) 强开自定义 shader 被 `iris$shouldSkipThis` 跳过；
- 真兼容需照 Distant Horizons / Voxy 的路子：让 LOD 程序成为光影包程序集的一部分（Iris 的 `ShaderPack.getProgramSet` / `ProgramSource` 路径，新 mixin 挂 `worldbox.mixins.json`），按 Iris uniform 体系绑定、写 Iris gbuffer，而不是离屏贴图绕路。该路线尚未实现，故 `iris-far.png` 远海带暂只记录（`water_frac=0.4539` 等）不写断言。

## 结论

环带铺原版海水 + 后处理保留 + 非光影回归 + 旧对照判红，四项全部云端验证通过；三档 CI（build / game-test 512 / game-test 1024）+ visual iris + visual water-fx 全绿。LOD 在 Iris 下真兼容（接光影包程序）是下一步，本报告已写清路线与证伪证据；iris-far.png 远海带目前只记录、不写断言。