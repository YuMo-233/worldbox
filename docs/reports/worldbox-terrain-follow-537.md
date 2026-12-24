# worldbox 地形贴合（Item 537 续做）

## 背景
PR #327 把整城垫成一个连续平面，近景仍像大操场，地形起伏被抹平。Item 537 续做要求：城顺应真实自然地形，地形本身有起伏、城顺着它建，少削平、保留自然起伏，房屋/平台按自然坡度错落；不做硬分级台地 + 挡墙，也不做全城一刀削平。

## 结论
平台期望顶面直接取**原始地面**（`want = heights`），删除按 `TERRACE_RISE`/`MAX_TERRACES` 切硬分级台地的算法。坡度限幅只处理陡坎/单点噪声，平缓的自然起伏原样保留；填削仍夹在 ±`PLATFORM_DELTA_CAP` 内，最外 `PLATFORM_RAMP_RINGS` 圈接回原始地形。房屋沿用 per-cell 地面高度，自然按坡度错落。

## 改法（src/main/java/com/yumo233/worldbox/build/CityPlots.java）
1. `platform(tier, cx, cz, terrain, seaLevel)`：`heights = clampGround(terrain.groundY)`，`baseY` 取中位数；`want = heights`（原地面，不再分级）；`top = limitSlope(heights, …)` 只在陡坎处摊成缓坡；逐列 `delta = top - heights`，夹 ±`PLATFORM_DELTA_CAP` 并在 `clamped` 记 true；`ramp = hitCap || smoothed || cheb > maxRing`。
2. 删除 `TERRACE_RISE`、`MAX_TERRACES`、`terraceCount`、`terraceBands`、`terraceLevels`、`riseAxis`、`isCardinal`（硬分级台地专用，已无调用方）。
3. `PlatformSpec.levels` 恒为 `{baseY}`：自然贴合地形后没有硬分级台地，`terraces()` 恒为 1。
4. 房屋/平台沿用 `CityLayout` 的 per-cell ground（`floorFor` 取 footprint 内 ground 最大值），随自然坡度错落，不增加全城统一标高。

## 测试（src/test/java/com/yumo233/worldbox/build/CityPlotsTest.java）
- `cityPlatformFollowsNaturalTerrain`（替换原 `cityPlatformTerracesFollowTerrain`）：缓坡 ±8 逐列断言顶面 = 原地面、`delta = 0`、未触发 ±CAP、相邻列顶面差 ≤ `MAX_TOP_STEP`、平台顶面高度范围与原地面一致（不削峰、不填谷）。
- 未放松的既有判据：`city_clears_trees`（`CityBuildGameTest`）、`steepTerrainIsClampedAndRecorded`、`platformDeltaNeverExceedsCap`、`platformEdgeIsRamp`、`everyPlatformColumnHasATop`、`platformIsDeterministic`、`villagesHaveNoPlatform`。

## 门禁
`ci/visual/scenario/worldbox/terrain537-gate.sh` 对 `08-perspective-near-labels-off.png` 做地形语义门禁（`peaks_sig >= 3`、`ground_std >= 30`、`row_steps >= 2`、`ground_frac >= 0.30`），并要求纯平控制图判 FAIL 作为反例。具体指标见运行日志与 Item 537 评论，不在此固化。

## 验证
- 云端 Build & GameTest（sandbox=512）全绿（run 51473061793）。
- 云端 Visual（three-cities 场景 + terrain537-gate）见运行日志与近景图。
- PR #338 开而不合，近景图贴到 Item 537 评论，监工看图后合并。
