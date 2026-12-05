# Item 69 交付报告：远景建筑与树改像素精灵层

分支 `YuMo/pixel-sprites`（基线 master，含 87e7f3b 远景体素交付 A）。收尾提交 `f736ff9` / `cc87f93`。

## 一、做了什么

- 新客户端渲染层 `client/render/FarSpriteRenderer`：贴地四边形像素精灵，三批 draw call（城堡 / 房子 / 树），
  挂 `RenderLevelStageEvent.Stage.AFTER_PARTICLES`，吃主帧缓冲深度。
- `client/sprite/`：`SpriteAssets`（城堡 32×32/20 格、房子 16×16/10 格、树 16×16/4–6 格，`blur=false/mipmap=false`）、
  `SpriteMath`（LOD 48 px ±10% 迟滞、房子 `min(48, 4+tier*8+pop/120)`、城市面盘 hash 散布、树 `hash<1/6` 且只 FOREST）。
- 着色器 `assets/worldbox/shaders/core/sprite.{json,vsh,fsh}` + 三张 PNG 与 `.mcmeta`。
- 配置 `worldbox-client.toml` 的 `farSprites`；调试 `/worldbox sprite on|off|info|debug ...`，读数进 `FarDebugStats`。
- 贴地高度改用 `far/VoxelSurface.renderedTopY`（按远景网格真正画出的顶面），而不是逐列地面高度。

## 二、工单 §7 门禁（命令与输出原文）

G50 / G51（建筑不进高度图、城地坪平整）——由 master 交付 B 的 G46 承担，本单未另写：

```
$ ./gradlew runGameTestServer --console=plain --no-daemon      # size=1024
[worldbox-gametest] 城#10 地坪进高度图：取样 441 列，高度不符 0 列，颜色不符 0 列，地坪上方有建筑 126 列；城心 (640,96) 地坪高 69
[worldbox-gametest] 地坪增量刷新：300×300，2 次处理，最慢 10 ms（预算 10 ms），城心 topSolid 67 → 70
[worldbox-gametest] 地坪重发节流：广播 2 次，最近间隔 5000 ms
========= 36 GAME TESTS COMPLETE IN 45.75 s ======================
All 36 required tests passed :)
```

G52–G55（资产 / LOD 阈值 / 房子散布 / 树落点）——纯单测：

```
$ ./gradlew test --tests "com.yumo233.worldbox.client.sprite.*" --rerun-tasks --console=plain
SpriteAssetTest > threePngsExistWithExpectedSizeAndAlpha() PASSED
SpriteAssetTest > iconWorldWidthsMatchAdr() PASSED
SpriteAssetTest > textureMetadataDisablesBlurAndMipmap() PASSED
SpriteMathTest > lodThresholdsMatchSpec() PASSED
SpriteMathTest > lodHysteresisHoldsPreviousInsideBand() PASSED
SpriteMathTest > capitalAndHighTierUseCastle() PASSED
SpriteMathTest > houseScatterIsDeterministicAndCitySpecific() PASSED
SpriteMathTest > houseCountCappedAndInsideRadius() PASSED
SpriteMathTest > houseCountGrowsWithTierAndPopulation() PASSED
SpriteMathTest > treesOnlyOnForestAndDeterministic() PASSED
SpriteMathTest > treeSizesStayInRange() PASSED
SpriteMathTest > pixelsPerBlockMatchesPerspectiveProjection() PASSED
BUILD SUCCESSFUL in 9s
```

G56 / G57（近景不抢真方块、像素不糊）——截图 + 贴图原色命中数（`docs/debug_shots/`，只存盘未回看）：

| 文件 | 机位 (x y z yaw pitch) | 原色命中 |
| --- | --- | --- |
| `sprites-overview-1.png` | 512.5 900 512.5 0 90 | 城堡蓝 2 / 城堡石 6 / 房米黄 38 / 树绿 6655 / 树干 907 |
| `sprites-overview-2.png` | 456.5 260 456.5 0 90 | 房米黄 568 / 树绿 50714 / 树干 9830 |
| `sprites-city-1.png` | 456.5 96 668.5 180 10 | 房米黄 23 / 树绿 1220 / 树干 112 |
| `sprites-forest-1.png` | 600.5 190 400.5 0 90 | 树绿 53980 / 树深绿 8510 / 树干 8759 |
| `sprites-seam-1.png` | 448.5 140 96.5 0 3 | 树绿 2327 / 树干 344 |
| `sprites-compare-1.png` | 同 overview-1，`farSprites = false` | 全 0 |

近景段 `nearCull = SeamMask.fadeEnd(seamRadius) = 192` 格，192 格内的精灵整片剔除，
`sprites-city-1` 里真方块盖住的城中心一个精灵像素都没有。

G58（性能）——1024 全盘俯瞰，`worldbox sim city found` 摆到 20 座城：

```
[18:56:33] 像素精灵帧读数 ── 俯瞰段（全画）；四边形 74333（树 74115 / 城图标 2 / 散房 218），城 20 座；
           每帧 CPU 0.056 ms（G58 上限 3 ms），每格 301.7 px，近景剔除 -1 格；重建 34 次
[18:51:03] 像素精灵帧读数 ── 俯瞰段（全画）；四边形 74135（树 74115 / 城图标 20 / 散房 17），城 20 座；
           每帧 CPU 0.066 ms（G58 上限 3 ms），每格 301.7 px，近景剔除 -1 格；重建 24 次
```

G59（不回退）——两档棋盘 + build：

```
$ ./gradlew test --rerun-tasks --console=plain         → BUILD SUCCESSFUL in 14s（JUnit 182 条 0 失败）
$ ./gradlew runGameTestServer --no-daemon   # size=512  → 36 GAME TESTS COMPLETE IN 26.01 s / All 36 required tests passed :)
$ ./gradlew runGameTestServer --no-daemon   # size=1024 → 36 GAME TESTS COMPLETE IN 45.75 s / All 36 required tests passed :)
$ ./gradlew build --console=plain           → BUILD SUCCESSFUL；worldbox-1.0.0.jar 598346 字节 / 276 entries / META-INF/jarjar 0
```

## 三、没做到 / 需要人定的

- **城墙**：工单 §4.4 明说 v1 不做，本单没写（城堡图标自带城墙轮廓）。
- **图标偏小**：工单 §4.1 的 `d` 用 `territoryRadius`（半径 40 格、直径 80 格），城堡图标只有 20 格 ⇒
  图标态下城堡精灵只有 7–13 px，观感偏小。要不要吹大或换判据是产品决定，代码先按口径做。
- **G56 不是机器判定**：靠截图 + 原色命中数，没有自动化断言。城堡/房子/树的图标大小、LOD 切脸的突兀感、
  树密度像不像世界盒子，这三条（工单 §10）都要人看截图。
- 实机操作两个坑（下文「排查记录」有原文）：`/worldbox view force` 从 aiscaffold 的 `mc.runCommand` 发出去会
  10 s 超时且不生效（聊天栏发才行）；截图不要指望 force，相机抬到「海平面 + 120」以上自然进俯瞰段。

## 四、排查记录（两个真 bug）

1. **零像素根因不是贴地取错列，而是阶段不派发。** 精灵层原挂 `AFTER_TRANSLUCENT_BLOCKS`，实机一整局只收到
   `after_sky / after_entities / after_block_entities / after_particles / after_weather / after_level` 六个阶段——
   区块各层由 Sodium 渲染，NeoForge 的 solid/cutout/translucent 三个阶段压根不派发，`render()` 一帧都没进。
   改挂 `AFTER_PARTICLES` 后首帧即出图。贴地取错列（61% 的树会被地皮埋住）是真 bug、已修，但不是零像素的原因。
2. **城 LOD 距离口径错。** 原来只用水平距离，相机在高空时 dy 被丢掉、投影直径被高估，每座城永远判「散房」，
   图标一次都不出。改成三维距离后 20 座城「图标 20 / 散房 17」。

细节读数与离线回归（`VoxelSurfaceTopTest` 4 条）都记在 `GATES.md` 的「零像素的真根因」「城 LOD 的距离口径」
两小节里。