# Item 166 国土显示样式调研（原版对照 + 改法建议）

> 类型：调研报告（本轮**不改代码**，只出结论与方案）
> 触发：Item 104 评论里主人的三条反馈
> 素材：原版 WorldBox 反编译源码（build 719，未混淆）+ 官方商店实机截图 + 本仓库代码与历史读数

## 0. 一句话结论

**我们的国土比原版「细 16 倍、还带噪声」**：原版每个 8×8 方块的领地是**一整块纯色**、边界只有 **1 格宽**的一条线；
我们是**每 2 方块一格、逐格各自取色、边界还叠 ±18% 噪声**，在俯瞰段一个采样格只占 **1.15 个艺术像素**（1080p），
于是「逐格抖动 + 噪声 + 亚像素」三者叠在一起，就成了主人看到的「坑坑洼洼」。

绿色国土难辨认是**量化管线的必然结果**：俯瞰段地形被量化成 Moss 调色板，绿色槽 `#82b552` 与我们王国绿 `#59C36A`
叠 0.55 alpha 后 **色差 dE76=10.9、亮度只差 +1.3、对比度 1.04**（橙红同底是 49.7，差 4.6 倍）。

行军虚线看不见是**算术问题**：线宽 2 方块 ≈ **1.15 个艺术像素**，颜色**就是该王国自己的领土色**、alpha 还和填充一样是 140，
压在自家领土上等于「同色叠同色」——理论上完全不可见。

---

## 1. 先对齐名词：本仓库里「世界上」和「沙盒地图」各是哪条代码路径

| 主人的说法 | 本仓库的实际路径 | 判定条件 | 画在哪 |
|---|---|---|---|
| **沙盒地图**（俯瞰、拉远） | 正交俯瞰的**像素艺术路径** | `ViewState.get().progress() >= 0.5F` | `SandboxPixelRenderer` 的领土缓冲（art RT）→ 量化后叠回主画面 |
| **世界上**（近景、3D） | **旧路径**（主帧缓冲） | `progress() < 0.5F` | `RenderLevelStageEvent.Stage.AFTER_LEVEL` 直接画主画面 |

两条路径**用同一份几何**（都调 `TerritoryClaim.build(...)` / `geometry()`），**只有 alpha 不同**：

- `src/main/java/com/yumo233/worldbox/client/ui/TerritoryClaim.java:44` `ALPHA = 77`（0.30，近景）
- `src/main/java/com/yumo233/worldbox/client/ui/TerritoryClaim.java:52` `ART_ALPHA = 140`（0.55，俯瞰）
- 近景调用：`src/main/java/com/yumo233/worldbox/client/ui/TerritoryOverlayRenderer.java:202-205`（重建 + 取几何）→ `:133-152` 绘制
- 俯瞰调用：`src/main/java/com/yumo233/worldbox/client/pixel/SandboxPixelRenderer.java:202` → `:245 drawTerritory` → `:257 TerritoryArtLayer.render` → `src/main/java/com/yumo233/worldbox/client/pixel/TerritoryArtLayer.java:247-253`（重建 + 取几何）→ `:217-240` 绘制
- **高度采样（两条路径 + 战争层，三处都是 raw 高度图）**：`TerritoryOverlayRenderer.java:203`、`TerritoryArtLayer.java:248`、`WarArtLayer.java:98` 与 `:154`，
  传的都是 `(x, z) -> FarTerrainClient.surfaceYAt(x, z)`（`TerritoryArtLayer.java:191` 的城市地面高度同）

> ⚠️ 这条「同一份几何」正是问题的根：**原版在这两个视图里画的根本不是同一套东西**（见 §2.4）。
> 下面第 3 条反馈（绿色）和第 2 条（坑洼）都跟「俯瞰段分辨率」直接相关，近景段并不是主战场。

---

## 2. 原版 WorldBox 怎么做（逐条带来源）

**来源说明**：反编译仓库 [`KhromeHearts/MainModdingWorkspacee`](https://github.com/KhromeHearts/MainModdingWorkspacee)（默认分支 `master`），
路径 `Worldbox_code/Assembly-CSharp/<类名>.cs`；该仓库标注为 ilspycmd 9.1.0 对 `Assembly-CSharp.dll`（build 719）的反编译产物，
类名与方法体完整（未混淆）。下文凡标 `ZoneCalculator.cs:NNN` 者即此仓库文件，可直接用
`https://github.com/KhromeHearts/MainModdingWorkspacee/blob/master/Worldbox_code/Assembly-CSharp/ZoneCalculator.cs#L861` 复核。
**这是拆包/反编译参考，报告只引用结论，未下载任何游戏资源。**

### 2.1 填充：整块纯色，逐 tile 点色，无纹理、无渐变、无抖动

- 领土**不是多边形**，而是**一张与地图同尺寸的 `Texture2D` 逐像素点色**：
  `MapLayer.createTextureNew()`（`MapLayer.cs:66`）建 `Texture2D` + `SpriteRenderer`，
  分配 `Color32[width*height]`；`updatePixels()` 里 `texture.SetPixels32(this.pixels); texture.Apply();`。
- 纹理过滤是 **`FilterMode.Point`**（`Texture2DStorage`）→ 放大不插值，像素边缘是硬的。
- **归属粒度 = TileZone（8×8 tile）**，不是逐 tile：`MetaTypeLibrary.drawZonesForMeta(...)`（`MetaTypeLibrary.cs:2216`）
  对每个 `TileZone` 调一次 `zone_manager.drawZoneMeta(tZone, ...)`，**一个 zone 只问一次「这里归谁」**
  （`ZoneCalculator.drawZoneMeta(TileZone, MetaTypeAsset, MetaZoneGetMetaSimple)`，`ZoneCalculator.cs:353`）。
- **一个 zone 内部整块同色**：`ZoneCalculator.applyMetaColorsToZone(TileZone, ref inside, ref outside, up, down, left, right)`
  （`ZoneCalculator.cs:861`）遍历该 zone 全部 tile：
  ```csharp
  if (!tBorderData.border) { tPixels[tTileID] = pColorInside; }
  else if (pUp && tBorderData.border_up) { tPixels[tTileID] = pColorOutside; }
  ... // down/left/right 同理，都不中则回落到 pColorInside
  ```
  → **内部纯色，只有贴着 zone 外边界的那一圈 tile 用第二种颜色**。全程没有噪声、没有抖动、没有渐变。
- 另有 `applyMetaColorsToZoneFull(TileZone, ref Color32)`（`ZoneCalculator.cs:841`）：整块单色（fluid / 选中态用）。
- 尺寸口径：`MapBox.setMapSize`（`MapBox.cs:762-773`）`width = Config.ZONE_AMOUNT_X * 64`（默认 4×4 → **256×256 tile**）；
  `ZoneCalculator.generate()`（`ZoneCalculator.cs:57-80`）`zones_total_x = Config.ZONE_AMOUNT_X * 8`（=32）→ **每个 zone 8×8 tile**。

> **结论：原版的「一整块一整块」不是美术风格，是数据结构——领土在 8×8 的 zone 网格上量化，一个 zone 一个颜色，边界只占 1 tile 宽。**

### 2.2 边界：只有 1 tile 宽的一条，两层色，没有多层轮廓

- 边界数据在 `WorldTileZoneBorder`：`bool border, border_up/down/left/right, corner_*`，由 `TileZone` 在邻居 zone 归属不同时置位。
- 上色就靠 §2.1 那段 `pColorOutside`——**宽度恒为 1 tile**，没有内描边、没有外发光、没有双层轮廓。
- 两种颜色来自 `ColorAsset`：`drawZoneMeta(...)`（`ZoneCalculator.cs:391`）里
  `tColorBorder = tColorAsset.getColorMainSecond32(); tColorInside = tColorAsset.getColorBorderInsideAlpha32();`；
  城市模式（`drawZoneCity`，`ZoneCalculator.cs:431`）内外层**反过来**用。
- `ColorAsset.initColor()`（`ColorAsset.cs:93-126`）：
  - `_color_border_inside_alpha_32 = new Color(tColor.r, tColor.g, tColor.b); ... .a = 170;` → **填充本身就是半透明的（170/255 ≈ 0.67）**；
  - `Color32 tColorDarkVersion = new Color32(30, 30, 30, 255);`，`k_color_1..4 = Lerp(k_color_0, tColorDarkVersion, 0.13/0.35/0.51/0.66)`
    → 每国一套**向深灰渐变的色阶**（给 UI / 图标 / 单位 / 不同图层用），**不是**给领土填充用的；
  - `checkIfColorTooDark(Color32)`：`if (r < 128 && g < 128 && b < 128) { r += 50; g += 50; b += 50; }`
    → 只有 r、g、b **全**小于 128 才整体提亮 50（防深色看不清）。

### 2.3 颜色：从固定调色板里取，不是任意 RGB

- modding 文档 [`MarkamiBox/worldbox-modding-box`](https://github.com/MarkamiBox/worldbox-modding-box) 的
  `src/content/en/nml/28-kingdoms.md`：`default_kingdom_color` / `default_civ_color_index` = "The starting colour"；
  **`Colours | AssetManager.kingdom_colors_library | The palette kingdoms are assigned from`** → 原版有专门的王国配色库，新王国从里面取色。
- 旁证（第三方 mod，非原版实现，只采信其记录的**原版数值**）：
  [`Naftaliro/worldbox-suite`](https://github.com/Naftaliro/worldbox-suite) 的 `mods/VisualPolish/Code/KingdomColorAndBorderSystem.cs`
  通过 Harmony 改了两个原版字段：
  - `zc.border_brightness` 从原版 **1.0f** 提到 **1.65f**；
  - `zc.minimap_opacity` 记录原版 **0.78f**，增强到 `clamp(0.78 + 0.12, 0.72, 0.92)`；
  - 每 6 秒检查最多 64 个王国，RGB 欧氏距离 **< 95** 就把较小/较新的王国换成调色板里「离别人最远」的颜色。
  其 README 原文：「the game switches from sprites to its blocky pixel map when you zoom out」。

> **没查到**：`kingdom_colors_library` 的**具体色值表**（那是 Unity 资源里的 asset，反编译只有代码、没有资产内容）。
> **没查到**：`color_main` 与 `color_main_2`（填充色 vs 边界色）的**配对规则**。

### 2.4 地图 vs 世界：原版**在两个视图里画法不同**（这条最关键）

- `ZoneCalculator.shouldBeClearColor()`（`ZoneCalculator.cs:502-505`）：`return MapBox.isRenderGameplay();`
- `MapBox.isRenderGameplay()`（`MapBox.cs:2520-2523`）= `!quality_changer.isLowRes()`；`MapBox.isRenderMiniMap()`（`MapBox.cs:2513-2516`）= `quality_changer.isLowRes()`。
- 于是 `drawZoneMeta` 里：
  - **高分辨率 3D 世界视图（`isRenderGameplay` = true）→ 内部色置为 `_color_clear` → 世界里根本不填色，只画 1 tile 宽的边界线**；
  - **低分辨率像素地图模式（`isLowRes`）→ 才填内部色（0.67 alpha）**。
- 透明度**由整层统一控制，且随缩放自动加浓**：`getMapOpacity()`（`ZoneCalculator.cs:487-499`）
  ```csharp
  if (MapBox.isRenderMiniMap()) tAlpha = this.minimap_opacity;                 // 地图模式：固定 0.78
  else tAlpha = Mathf.Clamp(getCameraScaleZoom() * 0.3f, 0f, 0.78f);           // 世界视图：拉远自动加浓，上限 0.78
  return tAlpha * this._night_multiplier;
  ```
  其中 `getCameraScaleZoom()`（`ZoneCalculator.cs:279-282`）= `clamp(main_camera.orthographicSize / 20f, 1f, 30f)`。
- 整层的亮度/透明度是写在 `SpriteRenderer.color` 上的：`updateAnimationsAndSelections()`（`ZoneCalculator.cs:212`）
  `tColor.r = this.border_brightness; ... tColor.a = this._cached_map_opacity; this.sprRnd.color = tColor;`
- 选中/悬停：非选中对象 alpha ×0.6、非收藏 ×0.5；选中时边界色 Lerp 到黑色做脉冲（`updateOutlineAnimation`，2f/s）。

> **原版的设计是「世界里只画线，地图上才填色」**——这正是主人说的「世界上还行、地图上反而看不见」的反面。
> 我们的做法是「两个视图都填色，只是 alpha 不同」，方向恰好反了。见 §4.1。

### 2.5 行军 / 战争线：拉伸的贴图精灵，随缩放自动变粗

原版**没有逐点自绘的虚线多边形**。玩家能看到的「线」全在 QuantumSprite 精灵层：

| 资产 id | 预制体 | 关键参数 | 何时显示 |
|---|---|---|---|
| `arrows_unit_cursor_destination`（`QuantumSpriteLibrary.cs:33`） | `p_mapArrow_stroke` | `base_scale = 0.1`, `arrow_animation = true`, `color = (1,1,1,0.95)` **白** | `render_gameplay = true`（世界内） |
| `arrows_unit_cursor_destination_selected`（`:43`） | 同上 | `color = (0.3,1,1,0.7)` 青 | 同上 |
| `arrows_army_targets`（`:582`） | `p_mapArrow_stroke` | `base_scale = 0.3`, `arrow_animation`, `selected_city_scale` | `render_map = true`（**只在像素地图模式**） |
| `wars_lines`（`:456`） | `p_mapArrow_arrows` | **`line_width = 5`, `line_height = 7`**, `arrow_animation` | `render_map = true` |

- 画法：`drawArrowQuantumSprite(QuantumSpriteAsset, Vector3 start, Vector3 end, ref Color, City)`（`QuantumSpriteLibrary.cs:3608-3661`）
  —— 把**头 / 中 / 尾三个 SpriteRenderer** 沿线段拉伸旋转：`spriteArrowMiddle.size = new Vector2(tSizeMiddle, pAsset.line_height)`、
  `transform.rotation = Quaternion.Euler(0,0,tAngle)`、`localScale = (tScale,tScale,1)`；
  中段的 `spriteArrowMiddle` 位置由 `QuantumSpriteManager.arrow_middle_current` 驱动 → **沿线的流动动画**。
  虚线/点状的**外观来自预制体贴图本身**，不是代码算出来的。
- **线宽随相机拉远线性变粗**：`getCameraScaleZoomMultiplier(pAsset)`（`QuantumSpriteLibrary.cs:3714-3717`）
  `clamp(main_camera.orthographicSize / 30f, add_camera_zoom_multiplier_min(=1), max(=8))` → **最多 8 倍**。
  这是原版「拉到全图还能看见细线」的核心机制。
- 颜色：`drawWars(...)`（`QuantumSpriteLibrary.cs:3191-3257`）用 `tMainAttacker.getColor().getColorMainSecond()`
  —— **主色之外的第二种颜色**，不是填充色本身。

> **没查到**：`p_mapArrow_stroke` / `p_mapArrow_arrows` 的贴图实际尺寸与虚线节拍（Unity 资源未开源，代码侧只有 `line_width/line_height` 的数值）。
> **没查到**：`color_main_2` 的具体色值。

### 2.6 实机截图（目测，用于交叉验证上面的代码结论）

| # | 链接 | 看到什么 |
|---|---|---|
| s0 | [`.../Purple113/v4/c3/08/8f/c3088fad-.../1000x0w.png`](https://is1-ssl.mzstatic.com/image/thumb/Purple113/v4/c3/08/8f/c3088fad-ade5-e39f-93c6-129d7f2817b1/pr_source.png/1000x0w.png) | 俯瞰群岛，绿色王国整块半透明覆盖地形，紫色王国是几个方块簇；**深色点状链斜穿绿地**（行军线） |
| s2 | [`.../Purple123/v4/be/0a/98/be0a98c8-.../1000x0w.png`](https://is1-ssl.mzstatic.com/image/thumb/Purple123/v4/be/0a/98/be0a98c8-b45f-74cd-fda9-98f07c86f4bc/pr_source.png/1000x0w.png) | 同上，放大可见：**边界 1 格宽深色、内部纯色无纹理**；行军线是**方形暗块链**（≈1 格长、≈1 格间隔） |
| s3/s6 | 同批 App Store 截图 | 拉远到全岛：国土整块半透明压在量化地形上，边界 1 格深色，**仍无纹理** |
| 蒸汽-0 | [`ss_54c925a4...1920x1080.jpg`](https://shared.akamai.steamstatic.com/store_item_assets/steam/apps/1206560/ss_54c925a46d6b769b22fdde20c88b61f7e4a4d426.1920x1080.jpg) | **1920×1080 世界视图：完全没有国土填充与边界**，只有名牌（`Greg 1` 紫红、`Dragon Leg 44` 绿）+ 一块选中高亮区 |
| 蒸汽-1 | [`ss_c8308f95...1920x1080.jpg`](https://shared.akamai.steamstatic.com/store_item_assets/steam/apps/1206560/ss_c8308f959146715491fa734ade1a708392c080e8.1920x1080.jpg) | 远景岛屿，同样无领土色 |

> 蒸汽-0 与 §2.4 的 `shouldBeClearColor() = isRenderGameplay()` **完全吻合**：世界视图只画线不填色。

---

## 3. 我们的现状（带文件:行号）

### 3.1 填充与边界的几何

`src/main/java/com/yumo233/worldbox/client/ui/TerritoryClaim.java`（546 行）

| 常量 / 行为 | 位置 | 值 |
|---|---|---|
| 采样格边长 | `:33` | `CELL = 2`（方块）→ 1024 棋盘 = 512×512 采样格 |
| 填充离地 | `:35` | `LIFT = 0.08F` |
| 边界离地 | `:37` | `BORDER_LIFT = 0.10F` |
| 近景 alpha | `:44` | `ALPHA = 77`（0.30） |
| 俯瞰 alpha | `:52` | `ART_ALPHA = 140`（0.55） |
| 边界 alpha / 宽度 | `:54` `:56` | `BORDER_ALPHA = 190`、`BORDER_WIDTH = 1.4F`（=2.8 方块） |
| 边界提亮 | `:58` `:60` `:68` | `BORDER_WHITE_MIX = 0.55F`、`BORDER_BRIGHTEN = 1.35F`、`BORDER_CHANNEL_CEIL = 250` |
| 逐格抖动幅度 | `:80` | `JITTER_AMPLITUDE = 0.04F`（每格 ±4% 亮度） |
| 边界噪声 | `:76` `:78` | `NOISE_LATTICE = 4`（4 格 = 8 方块周期）、`NOISE_AMPLITUDE = 0.18F`（半径 ±18%） |
| 陡坡阻断 | `:72` | `STEEP_STEP = 3` |
| 兜底高度 | `:74` | `FALLBACK_Y = 100` |

- **归属 = 最近城 Voronoi + 噪声半径**：`build(...)`（`:123-190`）每格找最近城（`:150-158`），
  `double limit = radius[best] * (1.0 + NOISE_AMPLITUDE * valueNoise(gx, gz, polity[best]));`（`:173-174`）。
- **格内像素色**：`fillColor(..., int alpha)`（`:236-241`）`float jitter = 1.0F + jitterStep(cellX, cellZ, polityId) * JITTER_AMPLITUDE / 4.0F;`（`:237`）
  —— **逐格独立取色**，`jitterStep(...)`（`:281-287`）是 `cellX*31 + cellZ*17 + polityId` 的确定性哈希，输出 -4..4。
- **边界色**：`borderColor(...)`（`:251-259`）`factor = BORDER_BRIGHTEN * (1.0F + jitterStep(...) * JITTER_AMPLITUDE / 4.0F);`（`:252`），
  再 `whiteMix(c)`（`:261`）= `c*0.45 + 255*0.55` —— **提亮 + 掺白**，即边界是「同一个颜色的浅色版」。
- **几何**：`buildGeometry(mode, fillAlpha)`（`:361-427`）先算 `(grid+1)²` 个角高 `corners[]`（`:368-375`），
  **每个采样格一个 quad**（4 顶点同色，`:396-408`）；边界**只在右邻居（`:408`）或下邻居（`:416`）归属不同时**画 1.4 格宽窄条。
- `geometry()`（`:328`）/ `artGeometry()`（`:340`，俯瞰用，单独缓存约 2MB）/ `outlineGeometry()`（`:348`，只画轮廓不填内部）。

### 3.2 俯瞰段的分辨率（三个反馈共同的物理底座）

- `src/main/java/com/yumo233/worldbox/client/ViewState.java:44` `SCALE_OVERVIEW = 4`；`src/main/java/com/yumo233/worldbox/client/pixel/SandboxPixelRenderer.java:174-175`
  `artWidth = round(screenWidth / scale)`、`artHeight = round(screenHeight / scale)` → **1920×1080 时 art RT 只有 480×270**。
- 正交视野半高 `src/main/java/com/yumo233/worldbox/client/ProjectionMorph.java:69-71`
  `half = (cameraY - seaLevel) * tan(fov/2)`，夹 [8, 2048]；海平面 66、场景机位 `cam_y = 400`（`ci/visual/scenario/worldbox/three-cities.sh` 的 `ORTHO`）。

实测换算（脚本 `.tmp-166/verify166.py`，本地临时文件，不入库）：

| 屏幕 | 相机高度 / fov | 视野高 | 每艺术像素 | **一个采样格（2 方块）** |
|---|---|---|---|---|
| 1920×1080 | 400 / 70° | 468 格 | 1.73 格 | **1.15 艺术像素** |
| 1920×1080 | 400 / 77°（旁观者飞行实际） | 531 格 | 1.97 格 | **1.02 艺术像素** |
| 1920×1080 | 600 / 70° | 748 格 | 2.77 格 | **0.72 艺术像素** |
| 2560×1440 | 400 / 70° | 468 格 | 1.30 格 | 1.54 艺术像素 |
| 3840×2160 | 400 / 70° | 468 格 | 0.87 格 | 2.31 艺术像素 |

> **1080p 上「一格采样格 ≈ 1 个像素」**：这意味着我们逐格算出来的颜色差异、噪声边界，在屏幕上就是**逐像素的花**。

### 3.3 行军虚线

- 画在哪：`src/main/java/com/yumo233/worldbox/client/pixel/WarArtLayer.java`，**只在俯瞰段画**（`:96` 取 `overviewPhase()`，`:112-116` `if (!overview) { releaseFrontline(); releaseMarch(); return; }`），
  与领土同一张缓冲（`SandboxPixelRenderer.java:257/:259`），**量化之后**叠加。
  行军线几何：`WarArtLayer.java:136` 收集 → `:139 WarArtGeometry.marchLines(lines, height)` → `WarArtGeometry.java:255-290`。
- 参数：`src/main/java/com/yumo233/worldbox/client/pixel/WarArtGeometry.java`
  `MARCH_DASH = 4`（`:48`，=8 方块）、`MARCH_GAP = 3`（`:50`，=6 方块）、`MARCH_WIDTH = 1.0F`（`:52`，half=1 方块 → **线宽 2 方块**）、
  `MARCH_ALPHA = 140`（`:46`）、`MARCH_LIFT = 0.14F`（`:44`）、`MARCH_STEP = 2.0F`（`:54`）。
- 颜色：`WarArtLayer.marchLines(...)`（`:161-176`）取 `snapshot.polityColor(army.polityId())`
  —— **就是该王国领土的同一个 ARGB**，alpha 也是 140，**与俯瞰填充的 `ART_ALPHA = 140` 完全相同**。

### 3.4 王国配色

- `src/main/java/com/yumo233/worldbox/sim/SimHost.java:511-514` `AI_COLORS = {0xFFFF6B4A, 0xFF59C36A, 0xFFB06BFF, 0xFFFFC94A, 0xFF4AD9E0, 0xFFE04A8F, 0xFF8FD34A, 0xFFB0B0B0}`
- `src/main/java/com/yumo233/worldbox/sandbox/SetupService.java:41-43` `THREE_COLORS = {0xFFFF6B4A, 0xFF59C36A, 0xFFB06BFF}`（三国开局，注释「与 AI 王国同一套」）
- **两张表都是固定顺序取色，不查重、不看地形** → 表里有两个绿（`59C36A`、`8FD34A`）可能同时在场。

### 3.5 地形基色（俯瞰会被量化到 Moss 调色板）

- `src/main/resources/assets/worldbox/palette/sandbox.json` `palHex`：`#0b1114, #1c3626, #356b36, #82b552, #dff0c4`（Moss 的前 5 个绿阶，槽 0~4）
- `src/main/java/com/yumo233/worldbox/client/pixel/SandboxPixelLook.java:42` `TERRAIN_SLOTS = {1,4,3,2,3,4,0}`、`:59` `RAMP_MAX = 4`、`:77-78` `SHADE_MIN = 0.62`、`SHADE_MAX = 1.61`
  → 沙滩/雪 = 槽4 `#dff0c4`，草地/岩石 = 槽3 `#82b552`，森林 = 槽2 `#356b36`，海床 = 槽1 `#1c3626`。
- **注意：草地/岩石本身就在 2..3 两槽之间抖成棋盘格**（`SandboxPixelLook.java:53-54` `TERRAIN_SLOT_LO/HI`），
  所以「草地」的真实像素一半是 `#356b36`、一半是 `#82b552`，再乘 `SHADE_MIN..MAX` 的日照系数 → 底图本身就是花的。
  这会让下文 dE 计算里的「绿糊绿」在**最坏那一半像素**上比表里的 10.9 还要糟一点（表里 10.9 已是按最接近的 `#82b552` 算的最坏值）。
- **领土层不参与量化**：`src/main/resources/assets/worldbox/shaders/core/sandbox_post.fsh:172-173`
  `vec4 territory = texture(TerritoryColor, vUv); fragColor = vec4(territory.rgb + base * (1.0 - territory.a), 1.0);`

---

## 4. 逐条对照 + 改法

### 4.1 反馈②「国土填充坑坑洼洼，应该一整块一整块的」

#### 成因拆解（按影响从大到小）

**A. 归属精度比原版细 16 倍 + 叠了 ±18% 噪声（主因，宏观「坑洼」）**
原版 zone = 8×8 方块，一个 zone 一个颜色，边界是 8 方块级的整齐阶梯；
我们 `CELL = 2` + `NOISE_AMPLITUDE = 0.18` + `NOISE_LATTICE = 4`（周期 8 方块）：
tier1 城半径 40 格 → 半径在 **±7.2 方块**之间波动，周期 8 方块。
在 1080p 俯瞰（1 艺术像素 = 1.73 方块）上就是**周期 4.6 像素、振幅 ±4 像素的波浪边**——肉眼直接读成「坑坑洼洼的边」。

**B. 逐格独立取色（微观「花」）**
`fillColor` 每格 ±4% 亮度抖动（`TerritoryClaim.java:236-241` + `:80`）。原版**没有这个**。
在 1 采样格 ≈ 1 艺术像素的尺度上，±4% 的逐格差 = **逐像素的亮度噪点**，放大 4 倍后在屏幕上就是一层「脏」。

**C. 边界窄条只画右/下两侧，宽度 2.8 方块 ≈ 1.6 艺术像素**
`buildGeometry`（`:408-422`）只在右邻居 / 下邻居不同时出条，靠邻格补左/上。所以边界不是一条连续的线，
而是**一堆 1.6 像素宽的 L 形短条**，在亚像素尺度上拼出锯齿。

**D. 领地内部会出现「洞」**
`blockedByRidge(...)`（`:195-220`）从格沿直线 4 格步长采样到城，任一步高差 > `STEEP_STEP = 3` 就 `continue`（`:178`）——**该格直接不宣称**。
在丘陵/山地上，这会在领土内部留下**孤立的空洞**（不是边界内缩，是内部掉落），这是字面意义上的「坑」。
同理 `surface <= seaLevel`（`:169`）会在海岸线切出锯齿缺口（这条合理，原版也贴水）。

**E. 贴地高度用错了采样口径（推断，未实测，但仓库里已有同类教训）**
`TerritoryClaim.build(...)` 的高度 lambda 两条路径都传 `FarTerrainClient::surfaceYAt`
（`TerritoryOverlayRenderer.java:203`、`TerritoryArtLayer.java:248`；战争层 `WarArtLayer.java:98`、`:154` 同），
取的是 **raw 高度图 `map.surfaceY`**。
而俯瞰段地形网格是 **LOD 4 的平顶**：每 4×4 方块只按**格原点那一列**采一次高度，整格铺一块平顶
（`src/main/java/com/yumo233/worldbox/far/VoxelTerrainMap.java:132-165` 的 `emitLayer`：`int cell = fine ? surface.lod() : COARSE;`（`:137`）、
`int h = fine ? surface.fineHeight(x, z) : surface.coarseHeight(x, z);`（`:152`），再 `builder.quad(x, z, topFace(...))`（`:164`）；
`src/main/java/com/yumo233/worldbox/far/VoxelSurface.java:112` `fineHeight(x,z) = map.surfaceY(clamp(x), clamp(z))` 即**格原点列**）。
领土缓冲的深度是从地形缓冲拷过来的（`SandboxPixelRenderer.java:254` `layer.copyDepthFrom(artTarget)`），
所以**凡是真实地表低于那块平顶的填充格，都会被地形挡掉** → 逐格的隐形洞。
`LIFT = 0.08` 方块远小于地形起伏，救不了。
仓库自己已经把这个坑写进注释了：`src/main/java/com/yumo233/worldbox/client/FarTerrainClient.java:544-556`
（`renderedTopYAt` 的实现，`:552`）
「远景地形<b>画出来</b>的顶面在这根柱子上有多高（不是高度图里那一列的高度）……用 `map.surfaceY` 会站到格内低处被凸出来的地皮挡掉（Item 69 实机零像素就是这么来的）」。
`WarArtLayer.java:108-110` 的注释也留了同一句：「近景段 art RT 的深度来自远景网格那层壳，和真实地面差得远……领土填充就是因为这个改回主帧缓冲的」。

> **E 的作用范围**：近景 LOD = 1，`fineHeight(x,z)` 就是 `surfaceY(x,z)`，**完全一致，不触发**；
> 俯瞰 LOD = 4，**每 4×4 里有 3/4 的角点和地面平顶对不上**，才触发。
> 这与主人「地图上才坑洼」的观感吻合。**但这一条是机制推断，本轮没有实机验证**（§6 给了验证办法）。

#### 推荐改法（按性价比排序）

**改法 1（必做，零代价）：对齐原版的量化粒度 —— 把归属算到「块」上**
在 `TerritoryClaim.build` 之后加一层**量化 + 众数填充**：把 512×512 采样格按 `Q × Q`（建议 `Q = 8` 方块 = 4 采样格）聚成块，
每块取块内出现最多的王国（众数），整块统一归属；再对结果做一次 3×3 众数滤波抹掉孤立块。
- 效果：边界变成原版那种 **8 方块级整齐阶梯**；同时**天然消灭 C 的锯齿和 D 的内部洞**（洞只有 1-2 格宽，会被众数吃掉）。
- 代价：边界精度从 2 方块降到 8 方块（近景会显得方一点——但原版就是这么方的）；实现约 60~80 行；重建耗时几乎不变（多两遍数组扫描）。
- 若嫌 8 太粗，可用 `Q = 4`（4 方块，原版的一半精度），仍是 4 倍量化。

**改法 2（必做，零代价）：删掉逐格抖动**
`fillColor` 里 `jitter` 直接置 0（或 `JITTER_AMPLITUDE = 0`）。领土内部变成**严格单色**，与原版一致。
- 代价：0。副产物是几何可以合批（见改法 3）。

**改法 3（推荐，省顶点）：填充面积按行合并成大四边形**
现在每格一个 quad（实测 25 城 = **31217 采样格 / 34138 四边形 / 136552 顶点 / 30 ms**，见 `docs/reports/item86-territory-display.md:246`）。
删掉抖动后，同一王国在同一行的连续格颜色完全相同，可以**贪心合并成长条**（每行最多一段）。
- 效果：顶点数降一个量级（同色长条 ≈ 每行每国 1 个 quad），并**消灭格与格之间的一切缝**。
- 代价：`buildGeometry` 重写约 80 行；与 `asAnnotation()` 的单测要跟着改。

**改法 4（治 E，需实机验证）：贴地改用「网格画出来的顶面」**
把两条路径传的高度 lambda 从 `FarTerrainClient::surfaceYAt` 换成 `FarTerrainClient::renderedTopYAt`，
并把 `LIFT` 提到 `0.25~0.5` 方块（原版没有这个问题，它压根不用 3D 深度）。
- 效果：俯瞰段填充不再被 LOD 平顶挡掉，坑洞消失。
- 代价：几乎为 0（同一个类里已有的方法）；风险是**近景会不会被 M4 的真实方块顶面挡**——近景 LOD=1 时两者恒等，理论安全，但必须实机验证（§6）。
- 注意：`TerritoryClaim.build` 的 `Height` 同时用于「海平面剔除」和「角高」，换成 `renderedTopYAt` 会让海岸线判定也跟着变粗一格，需要确认可接受。

**改法 5（治 D，可选）：填掉内部孤洞**
在 `blockedByRidge` 之后加一步：**从棋盘边界泛洪**标出「外部未宣称区」，凡是被某一王国完全包围的内部未宣称格，强制归给包围它的王国。
- 效果：山地内部不再有零散空洞。
- 代价：一遍泛洪 + 一遍扫描，约 50 行；语义上「山脊不该被宣称」的设计意图会被改写，需要主人拍板。

#### 备选（不推荐）
- **只调 alpha**：把 `ART_ALPHA` 提到 0.7。能压住抖动与噪声的观感，但会把绿色糊得更厉害（§4.2），治标不治本。
- **只加模糊/后处理**：对领土缓冲做一次模糊。代价小但会把边界一起糊掉，与像素风冲突。

### 4.2 反馈③「绿色国土在地图上可辨认度更差」

#### 定量根因

复算（`.tmp-166/verify166.py`、`verify166b.py`、`verify166c.py`，CIE Lab dE76 + WCAG 对比度，`ART_ALPHA = 0.55`）：

| 王国色 | 叠在草地亮槽 `#82b552`（草地棋盘格的亮半边 = 最坏情况） | 叠在森林槽 `#356b36` | 叠在沙/雪槽 `#dff0c4` |
|---|---|---|---|
| 绿 `#59C36A` | **dE76 10.9 / ΔL* +1.3 / 对比度 1.04** | 21.4 / +17.2 / 1.85 | 25.6 / −12.2 / 1.40 |
| 黄绿 `#8FD34A` | **11.0** / +5.2 / 1.18 | 30.1 / +21.0 / 2.11 | 29.5 / −8.3 / 1.25 |
| 橙红 `#FF6B4A` | 49.7 / −5.4 / 1.19 | 50.0 / +10.0 / 1.44 | 41.6 / −17.8 / 1.65 |
| 紫 `#B06BFF` | 77.6 / −7.5 / 1.28 | 72.2 / +8.1 / 1.34 | 61.6 / −19.6 / 1.73 |
| 黄 `#FFC94A` | 26.3 / +8.0 / 1.27 | 39.1 / +23.6 / 2.29 | 29.1 / −5.3 / 1.15 |
| 青 `#4AD9E0` | 34.1 / +5.8 / 1.20 | 31.9 / +22.0 / 2.18 | 27.0 / −7.8 / 1.23 |
| 玫红 `#E04A8F` | 65.2 / −11.1 / 1.44 | 60.1 / +4.2 / 1.17 | 52.3 / −23.1 / 1.93 |
| 灰 `#B0B0B0` | 30.0 / +1.6 / **1.05** | 27.8 / +17.2 / 1.85 | 16.9 / −11.3 / 1.36 |

- **绿色是橙红可辨认度的 1/4.6**（10.9 vs 49.7），且**亮度几乎等同**（ΔL* 只有 +1.3）——这是「绿糊绿」的本质。
- 同一格绿还能撞上**另一个绿王国**：`AI_COLORS` 里同时有 `59C36A` 和 `8FD34A`，两者互叠 dE76 ≈ 10 级别。
- **现有边界也救不了它**：`borderColor` 是「提亮 1.35 + 掺白 55%」，在**沙/雪槽 `#dff0c4` 上 dE76 只有 11.1、对比度 1.03**——浅色边界压在浅色地面上同样消失；
  在草/岩槽上是 28.6（勉强），森林槽 41.2（够）。**「一律提亮」的策略只在暗底上有效。**
- 反向验证：改成「压暗 50% → `#1E1E1E`」后，深色边界在**森林槽上只剩 dE76 4**（暗压暗，同样消失）。
  → **任何单一方向的边界色都不行**，这解释了为什么原版用「内外两层色」（§2.2）：一层亮一层暗，总有一层能压住。

#### 方案

**方案 A（推荐）：照抄原版的双层边界 —— 内侧提亮 + 外侧压暗**
边界画成 **2 条窄带**：外圈用 `lerp(王国色, #1E1E1E, 0.5)`（压暗），内圈用 `whiteMix 0.55`（提亮）。
- 依据：原版 `drawZoneMeta` 用 `getColorBorderInsideAlpha32()`（填充色，0.67 alpha）+ `getColorMainSecond32()`（第二色）两条；我们的 `borderColor` 只有一条。
- 效果：浅底靠暗圈读、暗底靠亮圈读，绿色国土在草地/森林上都有轮廓。上面实测：压暗圈在草/岩 27、沙/雪 38；提亮圈在草/岩 28.6、森林 41.2 → **互补覆盖**。
- 代价：边界四边形 ×2（相对填充可忽略），`buildGeometry` 加约 30 行；视觉上边界会变「粗」（约 2.8+2.8 方块），俯瞰段更像原版。

**方案 B（推荐，与 A 并行）：给绿色王国换一个「离所有地形绿都远」的色**
候选实测（叠 0.55 后在 5 个地形槽上的**最小** dE76，越大越好）：

| 候选 | 最小 dE76 | 备注 |
|---|---|---|
| 现用 `#59C36A` | 10.9 | 基线 |
| 青绿 `#00A693` | **20.3** | 最好的绿系候选，仍偏青 |
| 蓝 `#0091EA` | **42.7** | 直接跳出绿色系 |
| `#3CB371` | 15.2 | 略好 |
| `#2E7D32` | 8.4 | 更差 |
| `#8BC34A` | 6.0 | 更差 |
| `#1B5E20` | 5.0 | 更差 |

- 结论：**在「绿」这个色相里换色，上限只有 dE76 ≈ 20**；要真正拉开必须跳到青色/蓝色系。
- 代价：改的是「旗色」，会连带改 UI、名牌、旗帜、地图图例；且 `AI_COLORS` 是固定表，需要保证同一局里不出现两个相近绿。
- 建议的最小动作：**把两个绿缩减成一个**（删掉 `#8FD34A`，换成 `#0091EA` 或 `#00A693`），并把绿色改到 `#00A693`。

**方案 C（不推荐）：给绿色国土加纹理/斜纹**
原版没有；且我们的领土层在量化**之后**叠加，纹理不会被调色板吃掉，技术上可行，但会与像素风和其他王国不一致，观感最脏。

#### 顺带（低成本、收益明确）
- **调色板层面的通用保险**：原版 `checkIfColorTooDark`（`ColorAsset.cs:163`）的思路可以借用——若某王国色在其领地的地形槽上 dE76 < 15，**自动把该色的明度推离地形**（往亮推或往暗推，取能达到目标 dE76 的方向）。
  我们有地形槽数据（`SandboxPixelLook`），做得到；代价是 `TerritoryClaim` 要能查到地形槽（新增一个 `IntBinaryOperator terrainSlotAt` 参数）。

### 4.3 反馈①「行军虚线在沙盒地图上几乎看不见」

#### 定量根因（算术层面就已经判死）

1. **线太细**：`MARCH_WIDTH = 1.0` 采样格 → half = 1 方块 → 线宽 **2 方块**；
   1080p 俯瞰 1 艺术像素 = 1.73 方块 → **线宽 ≈ 1.15 艺术像素**（放大 4 倍 = 屏幕上 4~5 像素，但**只有 1 个像素的信息量**）。
2. **颜色和底下的填充完全一样**：`WarArtLayer.marchLines` 取 `snapshot.polityColor(...)`，
   alpha 也是 `MARCH_ALPHA = 140`，**与 `ART_ALPHA = 140` 相同**。
   线压在自家领土上时 = 同色同 alpha 叠加 → **理论上零对比**；只有跨过别人领土或未宣称地时才看得见。
3. **虚线节拍相对分辨率太细**：dash 8 方块 ≈ 4.6 像素、gap 6 方块 ≈ 3.5 像素，在像素风下会跟地形噪点混在一起。
4. **不随缩放加粗**：原版 `getCameraScaleZoomMultiplier` 最多放大 8×（§2.5），我们的常量是固定的。

#### 方案

**方案 A（推荐）：换颜色 + 加粗 + 跟缩放联动**
- 颜色改为**与领土色明确区分的常量**：原版世界内移动线是**白色 0.95**（`arrows_unit_cursor_destination`），
  战争中线才用王国第二色。建议：主线用 `#FFFFFF`、alpha 220；若想保留王国归属感，用 `lerp(王国色, 白, 0.75)`。
- 宽度改为**按艺术像素反算**：`widthBlocks = max(2, 3 × blocksPerArtPixel)`，俯瞰段（1.73 方块/像素）→ 约 5.2 方块（≈3 像素）。
- alpha 提到 210~230，且**不随领土 alpha 变**。
- 代价：`WarArtGeometry` 改 3 个常量 + 新增一个「每艺术像素多少方块」的入参（`SandboxPixelRenderer` 已经知道 `artWidth`/`scale`，传下去即可）。

**方案 B（推荐，与 A 并行）：加一层「描边/暗边」**
在线两侧各画一条 1 像素宽的深色窄带（`#141414`, alpha 200），中间是亮色线。
- 效果：亮线在绿地上靠亮度读，暗边在亮地（沙/雪）上兜底 —— 与 §4.2 方案 A 同一个思路。
- 代价：四边形 ×3，但行军线数量少（每支行军军队 1 条），可忽略。

**方案 C（可选，最像原版）：用「流动」代替虚线**
原版中段纹理是流动的（`arrow_middle_current` 驱动的 `arrow_animation`）。我们可以在 `TerritoryClaim` 之外加一个随时间平移的 dash 相位
（把 dash 起点按 `time * speed mod (dash+gap)` 偏移），让线「动起来」。
- 效果：动态目标在静态底图上极易被眼睛捕捉，比单纯加粗更有效。
- 代价：每帧重建几何（现在是每帧重建，本来就有）＋ 重建结果不能按签名缓存；CPU 成本接近 0（线数量少）。

**方案 D（不推荐）：只把 alpha 调高到 255**
线宽仍是 1.15 像素、颜色仍与填充同色 → 只在跨别人领土时变明显，治不了主诉。

---

## 5. 需要主人拍板的点

| # | 问题 | 选项 | 我的倾向 |
|---|---|---|---|
| **P1** | 领土归属要不要**量化到大块**（原版是 8 方块一格） | (a) 量化到 8 方块，完全像原版 / (b) 量化到 4 方块，保留一点细节 / (c) 不量化，只删噪声和抖动 | (b)：原版是 8，但我们的城半径（tier1 = 40 格）比原版小，8 方块会显得太方 |
| **P2** | 量化后**内部孤洞**（山脊阻断造成的）填不填 | (a) 填掉，保证「一整块」 / (b) 保留，遵守「山脊不可宣称」的原设计 | (a)：主人明确说要「一整块」；山脊断崖可以在**边界**上体现，不该在内部打洞 |
| **P3** | 绿色王国怎么处理 | (a) 只改边界（双层亮/暗圈），保留 `#59C36A` / (b) 换色到 `#00A693` / (c) 换到蓝系 `#0091EA` / (d) a+b 都做 | (d)：边界是通用解，换色是针对性解；但换色要动 UI 与旗色，需主人点头 |
| **P4** | 要不要**缩减 AI 调色表里的绿**（现在有两个绿 `59C36A` / `8FD34A`） | (a) 减到一个 / (b) 保持 | (a)：同局出现两个绿是硬伤 |
| **P5** | 行军线的主色 | (a) 纯白（最像原版）/ (b) 王国色提亮 75% / (c) 王国色 + 白描边 | (b)+白暗描边：既保留归属感又能读 |
| **P6** | 近景（世界里）要不要也改成「原版那样只画边界不填色」 | (a) 改，世界里只画线 / (b) 保持现在的 0.30 填充 | 这条影响面最大，**建议先不动**，等地图上三条都修好再看 |
| **P7** | 是否允许**改高度采样口径**（`surfaceYAt` → `renderedTopYAt`） | 见 §4.1 改法 4 | 需要一次实机 A/B（§6）才能定 |

---

## 6. 下一轮验证计划（本轮不跑，供派单参考）

1. **确认 E（LOD 平顶遮挡）是否存在**：同一机位出两张图——现版本 vs 只把高度 lambda 换成 `renderedTopYAt` + `LIFT=0.4`。
   跑法：`gh workflow run visual.yml -R YuMo-233/worldbox --ref master -f scene=worldbox/three-cities`（本机拍图已停，只用云端）。
   判据：俯瞰段领土覆盖率（fill vs off 的像素差，沿用 item86 的 G112 口径）应显著上升，且**洞的数量下降**。
   注意：item86 G112 的基线机位是 **`y=300` 正交**（`docs/reports/item86-territory-display.md:245`），与 §3.2 用的 `y=400` 口径不同
   （y=300 时 1 艺术像素 ≈ 1.28 格），比对时必须同机位，否则百分比不可比。
2. **确认 A/B/C（量化 + 去抖动）的观感**：量化 Q=4 与 Q=8 各出一张俯瞰图，与主人对比。
3. **绿色可辨认度的验收口径**：沿用 item86 的「干净领土内部块数（64×64）」与「最优块色差」，目标把绿色王国的 dE76 从 10.9 推到 **≥ 20**（方案 B 的青绿正好 20.3）。
4. **行军线验收**：在 1080p 俯瞰下，线的**屏幕宽度应 ≥ 4 像素**（信息量 ≥ 3 艺术像素），且与所经地面的 dE76 ≥ 35。

---

## 7. 没查到 / 未能验证的（明确列出，不猜）

- **没查到**：`kingdom_colors_library` 的具体色值表（Unity 资产，反编译无法得到）。
- **没查到**：`color_main` 与 `color_main_2`（填充色与边界色）的配对规则与具体值。
- **没查到**：`p_mapArrow_stroke` / `p_mapArrow_arrows` 预制体的贴图尺寸、虚线节拍、圆角与否（资源未开源）。
- **没查到**：原版 zone 归属委托（`tile_get_metaobject_*`）的**具体实现细节**——只确认了「一个 zone 问一次归属」这个粒度，
  未确认它是「最近城」还是「城占了多少格」之类的规则。
- **未实测**：§4.1 成因 E（LOD 平顶遮挡）。本轮是机制推断，依据是仓库内已有注释（Item 69 教训）与代码路径，**没有实机读数**。
- **未实测**：绿色改动后的实际观感（只有数值推演，没有出图）。