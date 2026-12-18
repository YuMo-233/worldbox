# 工单：领土显示对齐原版（领土色 + 边界 + 城市光束，进像素网格）

- 分支：`YuMo-233/territory-display`
- 基线：M4 的 `TerritoryClaim` + `TerritoryOverlayRenderer`（`TERRITORY_FILL` 默认开）
- 目标：把原版远景的「领土色 + 边界 + 城市竖直光束」补齐并画进 art RT（ADR 0012 的同一套艺术像素网格）
- 参考：`docs/reports/visuals-research.md` §0 第 5 条 / §6 / §7 **P1-1**

---

## 1. 三条改动的 before / after

| 参数 | before | after | 判据 |
|---|---|---|---|
| `BORDER_WIDTH` | `0.6F` | `1.4F` | 报告 §7 P1-1：「原版用的是**浅色窄带**不是纯白细线」 |
| `BORDER_ALPHA` | `140` | `190` | 同上，原边界太暗扫不到 |
| 边界颜色 | `baseColor`（原色） | `baseColor*0.45 + 255*0.55` 再 `×1.35`，逐通道 `clampBorderChannel` 到 **[1, 250]** | 同上；**不许纯白**：报告实测原版 `min(RGB)>200` 只占 0.01% 像素 |
| `ALPHA`（领土填充） | `77`（0.30） | `77`（**未动**） | 我们没有 kingdom 染色面积真值，改浓度是纯手感活；等真机截图量过再调 |
| 光束 | **不存在** | `TerritoryBeam.build(...)`，每城 1 个四边形 | 原版远景「一眼数出有几座城」的主要手段（蒸汽-04 亮度 0.61% 峰） |

`ALPHA` 上加了一行注释：`原版蒸汽-08 王国染色占 6.6% 像素，见 docs/reports/visuals-research.md §7 P1-1；浓度先沿用 0.30，等实测再调`。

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


---

# 第二期返工：俯瞰段领土看不见（2026-12-06）

> 第一期交活后监工看图：**光束合格**（04/05/07/09 有，06 关掉就没有），**但领土填充和边界在俯瞰段完全看不见**。
> 本期先取证再改：同机位 `off → fill → outline → off` 三连拍 + 逐对像素差分，确认「领土根本没到屏幕」，
> 再按三条根因返工。分支仍是 `YuMo-233/territory-display`，不 push、不开 PR。

## 10. 取证：三连拍与差分（先证明病在哪）

机位：`/tp @s 512.5 188 512.5 0 90` + `/worldbox view force overview` + `/worldbox pixel on`。
y=188 是刻意选的：云层在 y≈192，`ViewState` 的俯瞰判据是 `cameraY > sea+120`，所以 184 < y < 192 是
「既在俯瞰段（量化 q≈1、正交权重高）、又没有云夹在镜头和棋盘之间」的唯一干净窗口。

| 对 | 差分像素 | 占比 | 说明 |
|---|---|---|---|
| `g1-off → g2-fill` | 56312 | 13.74% | 填充确实改了画面 |
| `g2-fill → g3-outline` | 54508 | 13.30% | 填充与边界是两套几何 |
| `g3-outline → g4-off` | 3332 | 0.81% | 边界本身只占这么点（细窄带） |
| `g1-off → g4-off`（首尾闭合） | **0** | **0.00%** | **场景逐像素稳定，差分可信** |

颜色方向也对得上：差分 top deltas `(38,-22,-2)` 是粉王国 `0xFFFF4FA3` 叠亮地、`(7,16,59)`/`(8,18,61)` 是蓝王国
`0xFF6B4AFF`、`(61,1,7)` 是红王国 `0xFFC35959`，与 `0.30 × (王国色 − 量化基色)` 逐通道吻合。

> 教训：第一轮取证时同机位连拍噪声高达 3.4%~17%，一度以为「差分不可用」。真因是**云层漂移**（相机 y=260 在云上方）
> 加上一次意外的窗口 resize。换到 y=188 之后首尾闭合 0 px。

## 11. 三条根因（每条都有实测）

### 11.1 画领土用错了着色器（决定性）

`TerritoryArtLayer.drawGeometry` 和旧路径 `TerritoryOverlayRenderer.draw` 都用 `RenderSystem.getShader()` 取
「上一个渲染步骤遗留」的 shader。领土几何只有 Position + Color 两个属性、`CellHash = -1`，交给地形类着色器后
被当成「无格心、非海洋」的几何刷成一片平色（实测出现浅海蓝 `(181,209,255)`、海面 dither 色 `(55,55,220)`/`(197,204,248)`）。
这就是俯瞰段领土「完全看不见」的真因。

- 修：两条路径都钉死 `ShaderInstance shader = GameRenderer.getPositionColorShader();` + `RenderSystem.setShader(GameRenderer::getPositionColorShader);`
- 旁证：`/worldbox pixel off`（走旧路径、主帧缓冲）时，近景 fill vs off 差分 **57616 px (14.06%)** 完全正常 —— 同一批几何，
  只有俯瞰/正交段失效，指向投影与 shader 而不是几何本身。

### 11.2 30% 半透明色被量化吞掉 + alpha 二次衰减

`sandbox_post.fsh` 末尾原来是 `fragColor = vec4(mix(color, tone, q), 1.0)`：q=1 时直接输出调色板色，
先混进 art RT 的 30% 王国色在量化阶段被「归到最近的槽」重新算一遍，等于没画。

诊断代码（临时，已删）读回领土 RT 左下 128×128：**alpha>0 3389 px / alpha>128 199 px** —— 几何确实画进去了，
问题在合成。进一步：领土 RT 是透明缓冲，`defaultBlendFunc()` 让 alpha 也乘 `SRC_ALPHA`，0.30 落盘成 **0.09**；
shader 再按非预乘公式 `mix(base, territory.rgb, territory.a)` 用一次 → 覆盖度平方，0.30 → 0.09 → ≈0。

- 修 1（写）：`RenderSystem.blendFuncSeparate(SRC_ALPHA, ONE_MINUS_SRC_ALPHA, ONE, ONE_MINUS_SRC_ALPHA)` —— 颜色照常插值，**alpha 直通**。
- 修 2（读）：`sandbox_post.fsh` 改成**量化之后**按预乘 alpha 合成：

```
vec3 base     = mix(color, tone, q);              // 远景地形照旧量化
vec4 territory = texture(TerritoryColor, vUv);    // 领土独立 RT
fragColor      = vec4(territory.rgb + base * (1.0 - territory.a), 1.0);
```

  对应单测 `TerritoryPipelineTest.postShaderCompositesTerritoryAfterQuantize` 断言 `texture(TerritoryColor, vUv)`
  的索引位置**在** `mix(color, tone, q)` **之后**（防止以后有人把叠层挪回量化之前）。

### 11.3 `FILL_MAX_CITIES = 32` 把常态 42 城整天降级

本盘常态 25~42 城，32 的阈值等于「绝大多数时候只有边界线」。改为 **64**，并补第二道按遮挡成本的闸
`FILL_MAX_CELLS = 64_000`（采样格预算，比城数更贴近真实开销）。两道闸都放在 `TerritoryClaim`（纯 Java，单测可加载），
由 `cityBudgetExceeded(int)` / `fillBudgetExceeded(int)` 暴露。

## 12. 管线改造 before / after

| 项 | before（第一期） | after（第二期） |
|---|---|---|
| 领土画在哪 | 直接画进 art RT（和地形同一张） | **独立 `RenderTarget territory`**（`TextureTarget(w,h,true,ON_OSX)`，尺寸变则 `resize`） |
| 深度 | art RT 自身深度 | `territory.copyDepthFrom(artTarget)` 复制地形深度，领土被地形正确遮挡 |
| 合成时机 | 量化之前（被吃掉） | **量化之后**，`sandbox_post.fsh` 预乘 alpha 叠加；新增 sampler `TerritoryColor` |
| 着色器 | `RenderSystem.getShader()`（残留） | `GameRenderer.getPositionColorShader()`（钉死） |
| 近景 | 也走 art RT → 深度对不上、整片被拒（读回 alpha 全 0、fill 差分 0 px） | `fillInArtPath()` = `artPathActive() && ViewState.get().progress() >= 0.5F`，**近景交回旧路径**（主帧缓冲真实深度，实测 14.06% 正常）；光束仍始终由 art RT 画 |
| `FILL_MAX_CITIES` | `32` | `64` + 新增 `FILL_MAX_CELLS = 64_000` |
| `Quantize` | 0（精灵层规则） | 0（未动） |

不走 Iris 屏幕层时，`TerritoryArtLayer.fillInArtPath()` 是 art RT 与主帧缓冲之间的判据，旧路径 `TerritoryOverlayRenderer` 的守门也读它 —— **两条路径绝不重叠**：
俯瞰段 art RT 画、近景段主帧缓冲画（art 路径启用时）。

沙盘内启用 Iris 光影包时，像素管线停用，`IrisTerritoryOverlay` 默认接管领土绘制，旧世界层让位。GUI shader 用主帧深度判遮挡，俯瞰画填色与边界、近景只画边界。`client.irisTerritoryScreenSpace=false` 可让光影下的领土仍走旧世界层；`client.irisTerritoryGlow` 控制屏幕层边界发光（0–1，默认 0.25）。详见 [光影领土屏幕层](item384-phase-d.md)。

## 13. 门禁读数（第二期）

- `./gradlew build --console=plain` → `BUILD SUCCESSFUL in 10s`
- `./gradlew test --rerun-tasks --console=plain` → 聚合 **tests=228 failures=0 errors=0 skipped=0**（本期新增 6 个 `TerritoryPipelineTest`）
- `./gradlew runGameTestServer` → `[07:38:55] [Server thread/INFO] [minecraft/GameTestServer]: All 47 required tests passed :)`
- **G111**：见第 10 节三连拍（首尾闭合 0 px）
- **G112**：俯瞰 fill on/off 差分 **13.72%（266687 px，1898×1024，y=300 正交，25 城）**、另一机位 13.74%（854×480，y=188，20 城）≥ 5% 达标；预乘签名 `0.30×(王国色−基色)` 命中：蓝 25317 px（tol 26）/ 8077 px（tol 20），红 31397 / 18082 px
- **G113**：`FILL_MAX_CITIES` 32→64；真机 25 城实测 **31217 采样格 / 34138 四边形 / 136552 顶点 / 30 ms**，线性外推 42 城 ≈ 5.2 万格 < 6.4 万闸值 → 仍走 fill；42 城一档由单测 `fortyTwoCitiesStillFill` 覆盖（真机构造不出：建城要求间距 ≥100 格且地形可建，64 个候选点多数被拒，最多到 25 城）
- **G114**：outline vs off = **3332 px (0.81%)**，32×18 密度图上是零散细长条；top deltas `(165,146,143)`/`(146,106,134)`/`(89,51,112)` 全为「变亮」方向 = 浅色窄带，不是纯白细线
- **光束**（第二期复核）：`05-beam-on-far` vs `06-beam-off-far` = **5407 px (1.32%)**，同状态重复拍摄（`05b`）只 **360 px (0.088%)**，信噪比 15×；差分集中在 x≈427~433 / 533~536 的竖直列，每列 40~50 px 高

## 14. 真机截图清单（第二期重拍，`docs/debug_shots/territory/`）

| # | 文件 | 机位/状态 | 想证明什么 |
|---|---|---|---|
| 1 | `01-ortho-overview-fill.png` | `/tp @s 512.5 300 512.5 0 90` + overview，fill | 俯瞰段王国领土色成片可见（1898×1024） |
| 1b | `01b-overview-off.png` | 同机位，`territory mode off` | G112 对照帧（与 01 差 13.72%） |
| 2 | `02-near-perspective-fill.png` | `/tp @s 512.5 92 470 0 0` + near，fill | 近景 q≈0 是半透明染色、不是硬色块 |
| 3 | `03-far-perspective-fill.png` | `/tp @s 512.5 150 760 180 12` + near，fill | 远景透视下领土色与边界仍在 |
| 4 | `04-cities-25-overview.png` | `/tp @s 512.5 300 780 180 55` + overview，fill | 25 城斜俯瞰，无降级、无 OOM |
| 5 | `05-beam-on-far.png` | `/tp @s 512.5 110 900 180 12` + near，beam on | 城市竖直光束（淡入后的远景） |
| 5b | `05b-beam-on-repeat.png` | 同 5，重复拍 | 噪声对照（差 0.088%） |
| 6 | `06-beam-off-far.png` | 同 5，`territory beam off` | 光束对照（与 5 差 1.32%） |
| 7 | `07-in-sandbox-near.png` | `/tp @s 400.5 85 400.5 270 25` + near | 沙盘内部：art RT 与主帧缓冲切换不错位 |
| 8 | `08-outside-sandbox.png` | `/tp @s 1200.5 150 1200.5 135 25` + near | 沙盘外回望：远景降级不崩 |
| 9 | `09-edge-overview.png` | `/tp @s 900.5 300 900.5 315 45` + overview | 棋盘边缘高空大角度 |
| 10 | `10-resize.png` | Win32 `MoveWindow` 拉到 1280×720 后截图 | 窗口尺寸变化后领土层不错位（1898×1024） |

> 全部只存盘、未 Read 回看；观感判读归监工。G111 的三连拍在 `docs/debug_shots/territory2/g1-off.png` … `g4-off.png`。

## 15. 第二期已知偏离 / 待确认

1. **真机 42 城不可复现**：建城要求间距 ≥100 格且地形可建，本盘最多到 25 城。42 城一档只能由单测覆盖（见 G113）。
2. **临时诊断代码已删**：`TerritoryArtLayer.logTerritoryCoverage(RenderTarget)`、`coverageFrames` 字段、
   `SandboxPixelRenderer` 里的那一行调用与 `ByteBuffer/RenderTarget/GL11/MemoryUtil` import 全部移除，
   删后重新 `build` + `test` + `runGameTestServer` 全绿（第 13 节读数即删后读数）。
3. **近景走旧路径**：`ViewState.progress() < 0.5` 时领土填充/边界由 `TerritoryOverlayRenderer` 画在主帧缓冲。
   这不是「两条路径同时画」，而是同一判据下二选一；代价是近景段领土不落在艺术像素网格里（贴地时像素网格本来也不可见）。
4. **`art.a < 0.5 discard` 仍然作用在 ArtColor 上**（第一期已记）：领土填充现在走独立 RT、在量化后合成，
   不再受这条丢弃规则影响，但**地形**本身 art alpha 不足的地方照旧丢弃。

## 16. 第三期：只调浓度（俯瞰段加浓，近景不动）

> 工单：监工判读第二期「到屏幕了但浓度不够」，要求俯瞰段一眼分得出王国，近景保持淡度。
> 本期只改一个常量并让它只作用在 art RT 路径上。

### 16.1 改动（before / after）

| 项 | before | after | 依据 |
| --- | --- | --- | --- |
| 俯瞰填充 alpha | `TerritoryClaim.ALPHA = 77`（0.30）用于 art 路径 | art 路径改用 `TerritoryClaim.ART_ALPHA = 140`（0.55），近景 `ALPHA = 77` 不动 | 0.30 时 `sandbox_post.fsh` 把 7 色量化，半透明王国色只把基色向槽色推 30%，整屏看不出归属；0.55 让王国色主导 |
| 几何缓存 | `fillGeometry()` 一份 | `geometry()`（= `buildGeometry(FILL, 77)`，老路径用）与 `artGeometry()`（= `buildGeometry(FILL, 140)`，art 路径用）分开缓存 | 两条路径 alpha 不同，几何不能共用；各约 2 MB |
| 填充色生成 | `fillColor(argb, cellX, cellZ, polityId)` 用 `ALPHA` | 新增重载 `fillColor(argb, cellX, cellZ, polityId, alpha)`，`alpha == ALPHA` 时复用 `this.fills[idx]` 缓存 | 抖动（`jitterStep`）仍按 cell/polity 计算，只是 alpha 参数化 |
| 边界 / 光束 / 量化 / 精灵层 | — | **一律未动**（`BORDER_WIDTH=1.4`、`BORDER_ALPHA=190`、`BORDER_CHANNEL_CEIL=250`、`QUANTIZE=0.0F`） | 监工只说浓度 |

代码落点：`src/main/java/com/yumo233/worldbox/client/ui/TerritoryClaim.java:46`（`ART_ALPHA`）、`:66`（`artGeometry()`）、
`fillColor(...)` 两个重载；`src/main/java/com/yumo233/worldbox/client/pixel/TerritoryArtLayer.java:252`
（`mode ? claim.outlineGeometry() : claim.artGeometry()`）；老路径 `TerritoryOverlayRenderer.java:205`
仍是 `claim.geometry()`。

### 16.2 新单测（3 个，`TerritoryAlphaTest`）

1. `artAlphaIsHeavierWhileNearAlphaStaysPut`：`ALPHA == 77`、`ART_ALPHA == 140`、`ART_ALPHA > ALPHA`。
2. `artGeometryFillsWithArtAlphaAndNearGeometryKeepsAlpha`：两份几何四边形数相等（同一块领土）；art 填充面 alpha 全为 140、
   near 填充面 alpha 全为 77；无 alpha 0 或 255 的填充面；边界 alpha 仍为 190。
3. `heavierFillSeparatesKingdomsAndKeepsShading`：按 `sandbox_post.fsh` 的合成式离线算
   `out = kingdom*a + base*(1-a)`，两种基色（草地 (109,153,48) / 密林 (0,106,0)）× 两个王国（蓝 0xFF3366CC /
   红 0xFFCC6633）× a∈{0.30, 0.55}，断言 a=0.55 时同地形相邻两块色差 ≥40、两国间 ≥25、且 a=0.55 的色差是 a=0.30 的
   1.7~1.9 倍（线性），饱和度 `max-min ≥ 40`（不糊成灰）。

### 16.3 真机取证读数（第三期，2825×1480）

机位 `/tp @s 512.5 300 512.5 0 90` + `/worldbox view force overview` + `/worldbox pixel on`，
25 城（存档 viewstate / 世界 psprites），`gamerule doDaylightCycle false`、`sim speed 0`、`ui hud/labels/armies off`、
`mode fill`、`beam off`。

| 指标 | before（alpha 0.30） | after（alpha 0.55） | 判据 |
| --- | --- | --- | --- |
| 画面稳定性（fill vs fill 重复拍 mean|d| / share>20） | — | 4.58 / 2.69%（off 重复 4.90 / 2.75%） | 噪声 ≪ 信号 |
| G112 fill vs off 差分占比（阈值 8/通道） | 13.72%（1898×1024 机位） | **12.62%** | ≥5% |
| 单像素平均色偏（同机位） | 9.80 | **16.74** | — |
| 干净领土内部块数（64×64，块内 share(|Δ|>10) ≥ 0.9 且均值差 ≥40） | **0 / 15397** | **70** | ≥1 |
| 最优 64×64 块 fill vs off 色差 | 100.1（块内只 50% 像素变化，非干净内部） | **183.4**（fill (121,160,187) vs off (41,70,50)，share 0.96） | ≥40 |
| 相邻同地形两王国 fill 色差 | 0 个可用块（弱判据最好 26.6） | **50.0 / 46.8 / 41.1**（块心距 23~51 px，off 基差 8.8~20.2）；另一机位 61.0 / 54.0 / 52.2 | ≥25 |
| 领土内部饱和度（fill vs off） | — | 74.8 vs 46.6（不塌灰） | 不糊灰 |
| 领土内部近白像素占比（min>240） | — | 0.0000（off 同为 0.0000） | 不糊白 |
| 近景淡度（`02b-near` vs `02b-near-off` mean|d| / share>20） | — | 9.80 / 13.23%，1012 块 median 0.0 / p90 42.9 / p99 71.5 / max 146.7 | 保持淡度 |

差分占比从 13.72% 降到 12.62% 不是退步：浓度加浓后王国色更均匀，跨量化槽翻转的像素变少了（这正是「浓度够」的表现），
但每像素的平均色偏从 9.80 升到 16.74，两者都远高于 5% 线。

### 16.4 第三期截图清单（`docs/debug_shots/territory2/`，只存盘未回看）

| 文件 | 一句描述 |
| --- | --- |
| `01b2-overview-fill.png` | 加浓后俯瞰：正交 y=300，25 城，`mode fill`、`beam off`、`pixel on`，2825×1480 |
| `01b2b-fill-repeat.png` | 同状态再拍一张（稳定性基线） |
| `01b3-overview-off.png` | 同机位 `mode off` 对照 |
| `01b3b-off-repeat.png` | off 再拍一张（稳定性基线） |
| `04b-cities-25.png` | 加浓后俯瞰 + 光束开（覆盖旧 04） |
| `02b-near.png` | 近景 y=92 透视，`pixel off`（老路径），加浓后仍为淡染色 |
| `02b-near-off.png` | 近景 off 对照 |
| `05b-frontier-fill.png` / `05c-frontier-off.png` | 王国边界机位（340/480）fill/off，用于两王国色差 |
| `.tmp-cal-a.png` / `.tmp-cal-b.png` | 世界-屏幕比例标定试验（未解出有效位移，已废弃，未入 .gitignore 但为临时文件） |

第三期重跑了 G100 全部三条命令：`build` → `BUILD SUCCESSFUL in 4s`（缓存）；
`test --rerun-tasks` → 聚合 **tests=231 failures=0 errors=0 skipped=0**（第二期 228 + 3）；
`runGameTestServer` → `[08:21:55] [Server thread/INFO] [minecraft/GameTestServer]: All 47 required tests passed :)`。
G101~G114 未改代码路径故未复跑。观感判读归监工。
