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

全在云端 CI 跑（本机不起 JVM）。PR #338 head `9b5a3f23d`，base 已 rebase 到 `bcc82ff19`。

### 绿的部分

- **build / javap / perf-bench / game-test(sandbox=512)**：run `51485463494`（手动强制 full 档）全绿。`build` 跑 `./gradlew build` 含单测，CityPlotsTest 通过；512 档 27 条 GameTest（含 CityBuildGameTest 立树/清树、M5 捏地形）全过。
- **Visual + 地形语义门禁**：run `51485469159`（three-cities 场景）success，`terrain537-gate` 对近景帧 `08-perspective-near-labels-off.png` 判 **PASS**：`ground_std=86.31`（阈 ≥30）、`peaks_sig=4`（≥3）、`row_steps=13`（≥2）、`ground_frac=0.769`（≥0.30）；纯平控制图判 FAIL 作反例。

### 近景图 → 证明点（监工看图核验）

| 图 | 证明 |
| --- | --- |
| `08-perspective-near-labels-off.png`（门禁帧） | 城平台贴着自然地形起伏：地面亮度 std 86（自然丘陵，不是一块平操场）；4 个显著亮度峰、间距不等 = 多处自然岗地，不是等距台地级；13 道行阶是自然等高线，不是硬分级台地 + 挡墙的整齐条带。 |
| `09-perspective-groundlevel-*.png` | 贴地近景：房屋/平台随坡度错落，地面连续起伏，没有被一刀削平。 |
| `07-perspective-mid*.png` | 中景：城整体坐在起伏地形上，边界接回原地形，无突兀台地棱线。 |
| `01/02-city-and-army-*` | 全景：城与 armies 落在同一自然地形上，地形未被整平。 |

判据对应：`ground_std` 高 → 没削平；`peaks_sig` 多处且不等距 → 没做硬分级台地；`row_steps` 为自然等高 → 城顺着真实地形。

### 未绿 / 既有问题（不在本次地形改动范围）

- **game-test(sandbox=1024)**：run `51485463494` 该档红 2 条，均与 CityPlots 地形改动无关：
  - `m5_sculpt_resends_heightmap`：走 `far/SandboxHeightmapSender` + `SculptService`，1024 档高度图中心列 off-by-1（map=75 / 实方块=76），不碰 CityPlots。
  - `city_clears_trees_inside_and_restores_on_removal`：CityBuilder 清树，**main 512（`bcc82ff19`，无本改动）同样红**（run `51472466723`，位置 x=386,z=387），是既有时序/位置相关红。
- 本改动只碰 `build/CityPlots.java`（有单测包），ci-scope 常规判 **scoped（只跑 512）**；1024 是手动强制 full 才跑出来，上述两条属 1024 档既有问题。
- **注意**：main 头 `bcc82ff19` 的 512 run（`51472466723`）本身红在 `city_clears_trees`，与「main 已绿」的前提不符，需监工知悉。

- PR #338 开而不合，近景图贴 Item 537，监工看图后定夺。
