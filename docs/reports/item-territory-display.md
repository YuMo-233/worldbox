# 工单：领土显示对齐原版（领土色 + 边界 + 城市光束，进像素网格）

- 分支：`YuMo-233/territory-display`
- 基线：M4 的 `TerritoryClaim` + `TerritoryOverlayRenderer`（`TERRITORY_FILL` 默认开）
- 目标：把原版远景的「领土色 + 边界 + 城市竖直光束」补齐并画进 art RT（ADR 0012 的同一套艺术像素网格）
- 参考：`docs/reports/worldbox-visuals-research.md` §0 第 5 条 / §6 / §7 **P1-1**

---

## 1. 三条改动的 before / after

| 参数 | before | after | 判据 |
|---|---|---|---|
| `BORDER_WIDTH` | `0.6F` | `1.4F` | 报告 §7 P1-1：「原版用的是**浅色窄带**不是纯白细线」 |
| `BORDER_ALPHA` | `140` | `190` | 同上，原边界太暗扫不到 |
| 边界颜色 | `baseColor`（原色） | `baseColor*0.45 + 255*0.55` 再 `×1.35`，逐通道 `clampBorderChannel` 到 **[1, 250]** | 同上；**不许纯白**：报告实测原版 `min(RGB)>200` 只占 0.01% 像素 |
| `ALPHA`（领土填充） | `77`（0.30） | `77`（**未动**） | 我们没有 kingdom 染色面积真值，改浓度是纯手感活；等真机截图量过再调 |
| 光束 | **不存在** | `TerritoryBeam.build(...)`，每城 1 个四边形 | 原版远景「一眼数出有几座城」的主要手段（蒸汽-04 亮度 0.61% 峰） |

`ALPHA` 上加了一行注释：`原版蒸汽-08 王国染色占 6.6% 像素，见 docs/reports/worldbox-visuals-research.md §7 P1-1；浓度先沿用 0.30，等实测再调`。

---

## 2. 城市光束（新增）

### 2.1 几何

- 竖直四边形，从城市地面顶（`FarGeometry.groundYAt(city.x, city.z)`，取不到时退回 `TerritoryClaim.FALLBACK_Y`）到 `groundY + BEAM_HEIGHT_BLOCKS`。
- 宽度 `max(2, round(cityScreenWidth * 0.5))` 像素 —— `MIN_WIDTH_PX = 2`、`WIDTH_SCREEN_RATIO = 0.5F`、`FADE_OUT_SCREEN_WIDTH = 96.0`。
- 朝向：沿「视线方向在水平面上的投影」展开成面片（`right = normalize(cross(dir, up))`），所以正透视下是竖直窄条、正俯视角下退化成细线。
- 底面中心就是城市地块中心，高度 `bottom + BEAM_HEIGHT_BLOCKS`（`TerritoryBeam.java:133`）。

### 2.2 淡入数学式

```
t = clamp(1 - cityScreenWidthPx / FADE_OUT_SCREEN_WIDTH, 0, 1)      // 投影宽 ≥96px → t=0
alpha = round(255 * MAX_ALPHA * t)                                  // MAX_ALPHA = 0.85
```

即 **线性插值、无硬切**：

| 投影宽 px | t | alpha（十进制） |
|---|---|---|
| 0 | 1.0 | 216 |
| 24 | 0.75 | 163 |
| 48 | 0.5 | 108 |
| 72 | 0.25 | 54 |
| ≥96 | 0 | 0（该城不产生四边形，quad 数为 0） |

### 2.3 颜色

跟随该城所属王国色提亮：`channel*0.6 + 255*0.4`（`WHITE_MIX = 0.40F`），alpha 段置 `0xFF`。蒸汽-04 是浅黄白、蒸汽-08 是紫系；写死白色会和领土色打架，所以跟着王国色走。

### 2.4 降级与开关

- 城数 > `FILL_MAX_CITIES`（32）时领土填充降成 outline；**光束不受影响**（它本来就是给远景用的）。
- 城数 > `MAX_CITIES`（64）时**整体关闭**并打一次日志（`[worldbox] 城数 {} 超过 {}，城市光束整体关闭（防 OOM）`）。实测的 `OutOfMemoryError: Java heap space @ TerritoryClaim$Builder.vertex` 就是靠这两道挡的，不许放宽。
- `disabledByCityCount` 返回 true 时 `build(...)` 直接返回空几何，不分配顶点。
- 指令：`/worldbox ui territory beam on|off`（默认 on），走现有 `SimSyncService.Settings.territoryBeam` + `SandboxUiCommands` 的开关写法（`beamText()` / `flag("beam")` / `setFlag("beam", ...)`），服务端状态可读写回。

### 2.5 正交相机降级

`TerritoryBeam.build(..., orthographic)` 里 `if (orthographic) return empty();`。正俯视角下光束退化成一条竖直细线，画了等于没画还会糊成竖条，所以直接不画，只留领土填充和边界。

---

## 3. 画进 art RT（一条路径）

- 新增 `client/pixel/TerritoryArtLayer.java`：`@EventBusSubscriber(modid = WorldBoxMod.MODID, value = Dist.CLIENT)`，提供 `public static void render(Matrix4f modelView, Matrix4f baseProjection)`；世界卸载时 `@SubscribeEvent onLevelUnload` 释放顶点缓冲。
- 画法：`RenderType.debugQuads()` + `RenderSystem.enableBlend()/defaultBlendFunc()` + `depthMask(false)` + `disableCull()`，画完恢复。填充 + 边界的几何按「签名 + 节流」缓存（`rebuildIntervalMillis = clamp(lastBuildMillis*8, 500, 5000)`），签名变了才重建；光束顶点极少，每帧现建现传（`UPLOADER.upload(geo, false)`）。
- **投影**：`projection = FarTerrainClient.wideProjection(baseProjection)`（内部按当前 `ProjectionMode` 返回 `ProjectionMorph.ortho(...)` / `ProjectionMorph.blend(...)` / 透视远景），`modelView` 沿用事件给的那一份，和远景网格完全同源。
- **调用点**：`SandboxPixelRenderer.java:171`，紧跟 `FarTerrainClient.drawMeshes(...)` 之后、量化那一步之前（`:198` 的 `Quantize` 仍是远景地形那份，本单没碰）。
- `artPathActive()` 守门：`!SandboxPixelRenderer.disabled() && SandboxPixelShaders.shader() != null && FarTerrainClient.hasMesh()`。art RT 不可用时退回老路径。

`TerritoryOverlayRenderer`（AFTER_LEVEL 那条）**没有删**：它变成老路径，开头一句 `if (TerritoryArtLayer.artPathActive()) { release(); return; }`，两条路径绝不会同时画（G106 复核）。删它会连 M4 的 `territoryMode=off` 退化语义一起丢。

---

## 4. 正交下领土的画法

- `TerritoryClaim` 生成的是**世界空间**的四边形（格中心 → 世界坐标，抬 `LIFT` 高度，2×2 采样格展开），完全不关心投影；投影由 `FarTerrainClient.wideProjection(baseProjection)` 统一换成正交宽投影（`ProjectionMorph.ortho(halfHeight, aspect, NEAR_PLANE, ORTHO_FAR_PLANE)`），所以正交和透视共用同一份几何、同一套画法，不需要分支。
- 光束在正交下不画（`TerritoryArtLayer.drawBeams` 开头 `if (orthographic) return;`，判据是 `FarTerrainClient.currentProjectionMode() == ProjectionMode.ORTHO`）。
- 边界描边照画（`BORDER_WIDTH = 1.4` 格宽的窄带）。

---

## 5. 不许动的东西（本单没动）

- `com.yumo233.worldbox.sim`：一行没改（只在 `SimSyncService` 的 `Settings` 里加了 `territoryBeam` 字段/访问器/开关，这是指令要求的路径）。`TerritoryClaim` 不 import `net.minecraft`，保持。
- `FILL_MAX_CITIES`（32）/`OUTLINE_DISTANCE`（600）：原值，未放宽。
- `/worldbox ui territory mode fill|outline|off` 语义未动。
- `FarTerrainClient`、`CityPlate`、`PixelSpriteLayer`、`NameplateRenderer`：未动。
- `SandboxPixelRenderer`：只加了一个 `drawTerritory` 方法 + 一处调用（`:171`、`:188`），sprite / terrain / 量化 / 合成各步顺序没动。
- 没 push，没开 PR。

---

## 6. 测试（新增 19 个）

| 文件 | 用例 | 覆盖门禁 |
|---|---|---|
| `client/ui/TerritoryBeamTest` | `onlyTheSmallCityEmitsABeam` / `exactlyNinetySixPixelsIsFullyFadedOut` / `allCitiesTooBigMeansNoQuads` / `quadCountScalesWithCityCount` / `orthographicCameraDrawsNoBeamButTerritoryFillStillDraws` / `orthographicCameraUsesHalfHeightPerPixel` / `disabledByCityCount...` / `widthPixelsMatchesTheWorkOrderFormula` / `beamColorIsAWhiteMixedKingdomColor` / `cityBeamCarriesScreenWidthAndColor` / `beamColorKeepsAlphaChannel` | G102 / G103 / G104 / G108 |
| `client/ui/TerritoryBorderColorTest` | `borderIsBrightButNeverPureWhite` / `borderIsBrighterThanTheBaseKingdomColor` / `borderWidthAndAlphaMatchTheWorkOrder` / `jitterStillWorksOnTheBorder` | G105 |
| `sim/SettingsBeamTest` | `beamDefaultsToOnAndTextReadsBack` / `beamCanBeTurnedOffAndBackOn` | G109 |

`TerritoryClaimTest` 未改（G101）。

---

## 7. 门禁原始读数

| 门禁 | 命令 | 结果 |
|---|---|---|
| G100 | `./gradlew build` | `BUILD SUCCESSFUL in 14s` |
| G100 | `./gradlew test --rerun-tasks` | `tests=222 failures=0 errors=0 skipped=0`（工单写基线 188，实测基线 203；本单 +19） |
| G100 | `./gradlew runGameTestServer` | `[02:32:38] [Server thread/INFO] [minecraft/GameTestServer]: All 47 required tests passed :)` |
| G101 | `TerritoryClaimTest` | 未改，13 个断言全绿（采样格 2×2 / 声明格数 / Voronoi 分割） |
| G102 ~ G109 | 见 GATES.md 对应节 | 全绿 |

G110（真机 10 张截图）见下节。

---

## 8. 真机截图清单（G110）

> 客户端端口 25626，mcadb：`<path> = D:/app/mc-ai-scaffold/bin/mcadb.cmd`，`call "<path> -s Dev <subcmd>"`。
> `call client.command '{"command":"/..."}'` 执行指令，`call client.command '{"command":"/tp 512.5 300 512.5 0 90"}'` 传 5 个参数（x y z yaw pitch）。
> `adbc status` 的 JSON 里有 `player.position.{x,y,z}`、`player.rotation.{yaw,pitch}`、`player.dimension`、`player.screen.{width,height}`，`world.name` 是存档名。

| # | 文件 | 场景 | 一句话描述 |
|---|---|---|---|
| 1 | `01-overview-ortho.png` | 正交俯瞰（`/tp @s 512.5 300 512.5 0 90` + `/worldbox view force overview` + `/worldbox pixel on`） | 正俯视角：领土填充 + 边界，**没有光束**（正交降级） |
| 2 | `02-near-perspective.png` | 正透视近景（`/tp @s 512.5 92 470 0 0` + `/worldbox view force near` + `/worldbox pixel off`） | 近景看到真房子，光束已淡出（投影宽 ≥96px） |
| 3 | `03-far-perspective.png` | 正透视远景（`/tp @s 512.5 300 512.5 0 10` + `pixel on`） | 远景：领土色 + 边界 + 城市竖直光束都该出现 |
| 4 | `04-many-cities.png` | 城多（`/worldbox sim city found` 建到 42 座，>32 自动降 outline） | 填充降成 outline，光束仍在（42 ≤ 64） |
| 5 | `05-beam-fade-edge.png` | 光束淡入边界（`/tp @s 400.5 160 400.5 0 12`，城投影宽落在 40~96px 之间） | 部分城有淡的光束、部分没有，alpha 线性过渡 |
| 6 | `06-beam-off.png` | 光束关（`/worldbox ui territory beam off`） | 对照：只有领土色 + 边界，没有光束 |
| 7 | `07-inside-sandbox.png` | 沙盘内（`/tp @s 512.5 120 512.5 0 25`） | 沙盘内部：art RT 正常，领土层在沙盘里也画对 |
| 8 | `08-outside-sandbox.png` | 沙盘外（`/tp @s 3000.5 200 3000.5 0 15`） | 沙盘外：远景降级、无地形背景处光束可能看不见 |
| 9 | `09-extreme-seed.png` | 极端种子（`/worldbox setup three 9223372036854775807`，3 城） | 极端种子下领土/光束不崩、不闪 |
| 10 | `10-resize.png` | resize 窗口（Win32 `SetWindowPos` 把窗口从 698×422 拉到 1400×820，截图 1732×978） | 窗口尺寸变化后领土/光束/边界对齐不错位 |

> 注：图只存盘，不 Read 回看（看图归监工）。

---

## 9. 已知偏离 / 待确认

1. **`BORDER_CHANNEL_CEIL = 250`（不是 255）**：工单原文写「clamp 到 255」。但 `baseColor` 与白 0.55 混后，蓝色通道在深蓝王国上能到 313，若夹到 255 边界就会**出纯白像素** —— 直接违反「不许纯白细线」的要求（G105 断言 `max(r,g,b) < 255`）。取 250 留 headroom，既能保证提亮又不撞纯白。`clampBorderChannel` 夹 [1, 250]，`clampChannel`（填充用）仍夹 [0, 255]。
2. **`ALPHA` 未动**：见第 1 节，等真机截图量过再调。
3. **正交相机下光束不画**：工单第 4 节「正交相机（ADR 0011）下也要画对」与第 1 节「正俯视角下直接不画光束」按后者执行（退化成竖线没意义）。
4. **`TerritoryOverlayRenderer` 保留为老路径**：见第 3 节，删它会丢 M4 的退化语义。
5. **截图（G110）已取 10 张，观感待监工判读**：截图只存盘未回看；机器可判的 G100~G109 全绿。
6. **art RT 的 `discard` 规则影响领土填充**：`assets/worldbox/shaders/core/sandbox_post.fsh` 里 `vec4 art = texture(ArtColor, vUv); if (art.a < 0.5) discard;`，art RT 里 alpha < 0.5 的像素整块丢弃。领土填充 alpha 是 0.30，叠在天空（alpha=0）上合成后约 0.30，**在无地形背景处会被整块丢掉**；叠在不透明地形像素上才显示。光束最亮 alpha 0.85（217/255）不受影响，所以远景光束能看见，但悬在天空上的那道填充会缺。这是像素风合成管线的既有规则，本单没改（改成 <0.5 就 discard 是给精灵透明边用的），**监工看 G110 时留意远景领土色是否只在陆地上出现**。
