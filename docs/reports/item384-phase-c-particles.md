# Item 384 Phase C：粒子层（浪缘水花 / 浮尘 / 交战火花）+ 体积光

## 结论

- PR [#264](https://github.com/YuMo-233/worldbox/pull/264)（base master），分支 `phase-c-particles`，head `16979089`。
- 云端视觉 run [`50379498644`](https://github.com/YuMo-233/worldbox/actions/runs/50379498644)：`particles_gate verdict=PASS`，35 条判据 + 2 条反例自检全 PASS。
- 截图在 artifact `visual-worldbox-*` 的 `worldbox/particles/shots/`（8 张，只存盘不回看）。

## 改了什么

- `Config.java`：4 个开关，全部默认 false —— `sandbox.waterParticles` / `sandbox.dustParticles` / `sandbox.sparkParticles` / `sandbox.godRays`。
- `ViewFx.java`：对应 4 个 override 读取口 + 两个验证口 `setShockTest`，`statusLine()` 追加 `pwater/pdust/pspark/rays`（云端拍图靠这行核对开关真生效）。
- `ViewCommands.java`：`/worldbox view fx particles water|dust|spark|rays on|off`、`particles spark burst [x z]`（验证口：把火花定格 20s）、`shock on|off`（验证口：单独拍白色暗角）。
- `PostFxState.java`：火花时间轴 `SPARK_DELAY_MILLIS=320 / SPARK_MILLIS=260 / SPARK_HOLD_MILLIS=20000`，交战事件里记命中锚点；320ms > 白色暗角 SHOCK_MILLIS=300，两个亮效不叠。
- `PostFxLayer.java`：把 `DustParticles / GodRays / FxTime` 喂给 post chain。
- `FarTerrainClient.java`：喂 `WaterParticles`。
- `SandboxPixelRenderer.java`：喂 `SparkParticles / Spark / SparkXZ`。
- `far_voxel.fsh`：浪缘水花（贴岸一圈水面、8 世界格一格最多一粒、短寿命循环）；**早退条件也带上了 `WaterParticles`**，关着就仍走原样直出的快路径。
- `sandbox_fx.fsh`：浮尘微粒（屏幕空间稀疏格点缓漂，约 12% 的格一粒、峰值 +0.13）+ 体积光（右上角固定方向弱光柱，峰值 +0.09）。两者都是 Hoskins 纯乘加哈希，不调 sin、不采纹理。
- `sandbox_post.fsh`：交战命中火花（世界锁死段、6 个固定方向暖点 + 中心核，随 Spark 半径 3~8 像素，`mix` 到 `vec3(1.0,0.82,0.42)`）。
- 三个 `.json`：新 uniform 全部进声明表（`WaterParticles` / `DustParticles` / `GodRays` / `FxTime` / `SparkParticles` / `Spark` / `SparkXZ`）。
- `HudResources.java`：`UI_VERSION` 29→30（本次没改 HUD 页面，按规矩仍升版本戳）。
- `ci/visual/scenario/worldbox/particles.sh` + `particles-gate.sh` / `particles_gate.py`：视觉场景与门禁。

## 视觉读数原文（run 50379498644）

```
particles_gate verdict=PASS
PASS 图片齐全: 8 张
PASS 尺寸一致: 854x480
PASS 基线非黑: 非黑=1.000
PASS 读数 pwater=1 / pdust=1 / pspark=1 / rays=1（fx-readings 全含）
PASS 收尾读数全关: end 行=... pwater=0 pdust=0 pspark=0 rays=0
PASS 全关=基线逐像素: maxAbsDiff=0（容差 0：同机位同冻结时间、四个开关全关时像素路径与 Phase B 一致）
PASS 水花 水面掩膜: water px=66384 (0.162)
PASS 水花 只在靠岸水面改像素: 水面改像素占比=0.0046 水面外=0.0000
PASS 水花 不改陆地: 水面外改像素占比=0.0000
PASS 水花 是提亮（白水花）: 水面改动处平均 Δluma=+57.61
PASS 浮尘 改像素占比（密度上限）: 占比=0.00122 峰值Δ=32.0
PASS 浮尘 很淡（单点提亮有上限）: 峰值 Δluma=32.0
PASS 浮尘 铺满全屏（不是一坨）: 64px 块命中=65
PASS 火花 中心亮暖点数（有上限）: spark px=6 基线=0
PASS 火花 基线没有这种点: 基线亮暖点=0
PASS 火花 不叠白色暗角: 四角平均 Δluma=+0.00
PASS 体积光 整屏轻抬且不发白: 全屏平均 Δluma=+1.58
PASS 体积光 是条纹不是均匀提亮: Δluma 标准差=3.90
PASS 体积光 光源侧更亮: 近光源 Δ=+2.10 远光源 Δ=+1.02
PASS 暗角 四角提亮: 四角平均 Δluma=+21.61
PASS 暗角 与火花可分（无亮暖点）: 亮暖点=0
PASS 全开 四路都在: 水=0.0993 尘=0.15499 火=7 光=+1.67
PASS fps 开销可控: off=50.58ms all=47.41ms 增量=-3.17ms 上限=15.00ms（llvmpipe 854x480 实测）
PASS 默认关 sandbox.waterParticles / dustParticles / sparkParticles / godRays（Config.java 里 = false）
PASS 门控 dust / rays（sandbox_fx.fsh）、spark（sandbox_post.fsh）、water（far_voxel.fsh）
PASS 早退条件含水花: far_voxel.fsh 关着水花时仍走原样直出的快路径
PASS 反例A 全关但误开: 判红判据=浮尘 改像素占比（密度上限）,浮尘 铺满全屏（不是一坨）
PASS 反例B 超密度: 判红判据=浮尘 改像素占比（密度上限）
```

帧时间：off 50.58ms / all 47.41ms，全开相对全关增量 -3.17ms（软件渲染 3 次取最小，波动就有 ±3ms，所以这条只能当「量级正确」的哨兵，不能当精确开销读数；真要量开销得看 GPU 侧）。

## 踩到的坑（第一次 run 50376869562 崩在这里）

**uniform 的 int 重载在 float 上直接空指针**：`PostFxState.sparkX()/sparkZ()` 返回 int，`shader.safeGetUniform("SparkXZ").set(int, int)` 就落到 `Uniform.set(int, int)`（`Uniform.java:231`），那个重载走 `intValues` 缓冲，而 `SparkXZ` 在 JSON 里是 float → 缓冲是 null → 渲染线程崩：

```
at com.mojang.blaze3d.shaders.Uniform.set(Uniform.java:231)
at com.yumo233.worldbox.client.pixel.SandboxPixelRenderer.composite(SandboxPixelRenderer.java:656)
```

改成返回 float 后过。经验：**给 shader 传世界坐标时 getter 必须 float**，`set(float, float)` 与 `set(int, int)` 的缓冲区不是一回事。

## 判据口径（数字写死在 `particles_gate.py`，改数字要先改代码常量）

1. 8 张图齐 / 尺寸一致 / 基线非黑 ≥0.9
2. 读数含 `pwater=1 pdust=1 pspark=1 rays=1`，收尾行四个都 =0
3. 全关 = Phase B 基线：`particles-off.png` vs `particles-off-end.png` 逐像素 0 差
4. 浪缘水花：只在水面掩膜（`(b-r)>30 & b>100`）上改 0.2%~6.0%，水面外改动 ≤1.0%
5. 浮尘：改像素占比 0.02%~1.0%，峰值 Δluma ≤60，64px 块命中 ≥20
6. 火花：中心亮暖点（`r≥225 & g≥185 & b≤175 & r-b≥85`）5~400 个，基线 ≤2，四角 Δluma ≤2
7. 体积光：整屏平均 Δluma 0.3~5.0，Δluma 标准差 ≥0.4，近光源侧比远光源侧亮 ≥0.2
8. 白色暗角对照帧：四角 Δluma ≥4 且中心亮暖点 ≤2 → 两个亮效可分开看
9. 全开帧：四路信号同时仍在
10. 帧时间：全开 min frameMs − 全关 min frameMs ≤ 15.0ms
11. 关态源码守卫：Config 四键 = false、四个分支门控存在、`far_voxel` 早退条件含水花
12. 反例自检（`--selftest`）：「全关但误开」「超密度（合成 40% 像素提亮）」两条都必须判红

## 剩下什么

- 4 个开关默认关，Phase D 若要把其中某个转默认可见，先改 `Config.java` 的 `define(..., true)` 并在门禁里把对应判据从「关」翻到「开」。
- 浮尘目前是屏幕空间缓漂（跟相机走）；要世界锚定的话得挪到 `sandbox_post.fsh` 的世界锁分支里算。