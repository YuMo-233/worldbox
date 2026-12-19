# 沙盒俯瞰视角画面质感调研（Item 384 R4–R7）

> 只调研出文档，不改代码。基准 `origin/master`（2d88225e）。以下每条结论都带 `path:line` 或外部来源 URL，行号对应本基线。第 0–6 节的现状、参数与门禁方案保留作基线调研记录；Phase A、B、C、D 的实际配置与门禁见第 7、8 节。

## 0. 结论摘要（先看这段）

1. **俯瞰段「平」是几何决定的**：投影是纯正交（`GameRendererMixin.java:69`，`ProjectionMorph.java:41`），俯角锁死 90°（`SandboxCameraController.java:59/117`），所以高度差不产生任何屏幕位移，必须人为注入。
2. **最容易出效果的三件事**（按性价比排序）：① 轻量高度视差（伪 2D 立体感，改 1 个顶点偏移项）；② 海面着色（现在是一块纯色，见 `OceanPlane.java:11`）——正俯视下菲涅尔的 N·V 恒定，必须靠**扰动法线 + 太阳高光闪烁**才看得出来；③ 后处理补 tonemap 与轻度移轴景深（现有 `sandbox_fx.fsh` 单 pass 只做了 bloom/对比/暖调/暗角）。
3. **最容易踩的坑**：雾在远景片元里被显式关掉（`VoxelFarPlane.java:17` FOG_OFF=1e7），原因是「雾会把颜色往雾色混，量化就认错基色」（`far_voxel.fsh:3`）。**任何大气效果都必须做在量化之后**（`sandbox_fx.fsh` 这一层），不能加在远景片元里。
4. **性能红线**：worldbox 硬指标 ≥30fps（`docs/reports/visual-quality-research.md:85`，33.3ms/帧），性能读数有现成诊断行 `ViewCommands.java:593`（`fps=%d frameMs=%.2f`）。新增视觉一律走既有单 pass 加项，不新增渲染目标。
5. **门禁可复用**：云端已有一整套可量像素的门禁脚本（`ci/visual/scenario/worldbox/*gate*.py`，详见第 1.6 节），新特性照 `pixel-bands-gate.py` 的裸 PNG 解析套路写同类脚本即可。

## 1. 现状盘点

### 1.1 相机与投影

| 项 | 现状 | 依据 |
|---|---|---|
| 投影 | 正交 | `GameRendererMixin.java:47` 注入 getProjectionMatrix；`:69` 调 `ortho(left,right,bottom,top,...)` |
| 近/远裁剪 | 0.05 / 4096 | `GameRendererMixin.java:39`、`:41` |
| 正交权重 | 0→1 随视角状态渐变，默认 1.0 | `GameRendererMixin.java:56`（`ViewState.orthoWeight()`）、`ViewState.java:266`、`ProjectionMorph.java:58`、`:84` |
| 视野半高 | `viewHalfHeight = max(8, (camY-seaLevel)*tan(fov/2))`，上限 2048 | `ProjectionMorph.java:19/21/69-75` |
| 俯角 | **锁死 90°** | `SandboxCameraController.java:59` 常量 `LOCKED_PITCH=90.0F`、`:117` 每帧写回、`:309-310` 强制 `setXRot(90)` |
| 相机最低高度 | 海平面上 2.0 | `SandboxCameraController.java:53`、`:189` clamp |
| FOV | 取 `minecraft.options.fov()`，兜底 70 | `LiveFov.java:57`、`:31` |
| 俯瞰门槛 | 相机高于海平面 120 格进俯瞰，80 格退近景，300ms 渐变 | `ViewState.java:65-68` `overviewAbove=120/nearBelow=80/fadeMillis=300` |
| 像素 `scale` | 近景 1 → 俯瞰 4，按 `progress` 插值 | `ViewState.java:37` `OVERVIEW_GRID=4`、`:45` `SCALE_OVERVIEW=4`、`:320-321` |
| 像素带 | 近/中/远三段，阈值 240/400 格、迟滞 0.08 | `Config.java:87`、`:95`、`:101`；实现 `SandboxPixelRenderer.java:272/436/554` |
| 世界锁画布 | 中远段画布一格一像素、正北朝上，按相机 yaw 采回地图 uv | `sandbox_post.fsh:20-30`、`:86-102` |
| 变更入口 | 投影：`ProjectionMorph.java:41`（`ortho()`）；俯角：`SandboxCameraController.java:59`；FOV：`LiveFov.java:57`；窗口：`GameRendererMixin.java:69` | 同左 |
| 正交开关 | 系统属性 `worldbox.view.ortho.off` 可关掉正交（调试用） | `ProjectionMorph.java:24` |

**结论**：想加「伪 2D 视差」不用改相机，只需要往远景顶点着色器加一个「按高度缩放裁剪空间 xy」的偏移项（见第 2 节），或者按 `worldbox.view.ortho.off` 的套路加开关。

### 1.2 远景 LOD 网格：雾 / 深度 / 高度色

- LOD：`VoxelLod.java:12` `MIN_LOD=1`、`:14` `OVERVIEW_LOD=4`、`:15` `HYSTERESIS_FRAMES=10`、`:18` `FINE_SPAN_NEAR=512`。
- 顶点色直出、**不接光照也不接雾**：`far_voxel.fsh:3` 注明「雾会把颜色往雾色混，量化就认错基色」；`:28` `fragColor = vColor`。
- 雾被显式关掉：`FarTerrainClient.java:72` 注释 `FOG_OFF`、`:536-537` 把 `ShaderFogStart/End` 设成 `FOG_OFF`（`VoxelFarPlane.java:17` 定义为 `1.0E7F`）；`FarTerrainClient.java:526` `drawMeshesWith` 统一走这套。
- 深度：远景片元把自己的深度写进主深度缓冲交给真方块遮挡（`sandbox_post.fsh:110-111` `gl_FragDepth`），顶点里做「接缝啃边 + 下压」（`far_voxel.vsh:24-42`）。
- 高度色（受光系数）来自整体明暗，不是按温度/高度做蓝调：`VoxelStyle.java:14-16` `SHADE_MIN=0.62/SHADE_MAX=1.61`、`:20/22/24` 顶面/侧面系数 `TOP=1.00 / SIDE_Z=0.82 / SIDE_X=0.70`、`:29/31` `SUN_MIN=0.88 / SUN_MAX=1.12`、`:145` 太阳因子按 16 格哈希。也就是说**目前没有「高海拔偏冷/偏低温度」这类高度色**，可以做，但必须写进顶点色（不能写进片元雾）。
- 海面淡出：`far_voxel.fsh:21-26` 只在盘外海（`vOcean>0.5`）按距离抖动淡出，参数 `OceanFadeStart=far*0.55 / OceanFadeEnd=far*0.92`（`FarTerrainClient.java:591-592`）。
- 一切进入量化之后的颜色才给人看（`sandbox_post.fsh:104` 采样艺术缓冲，`:199-206` 海面直出，其余走基色归类 + 抖动，见 1.4）。

### 1.3 水体画法

- 盘外海：`OceanPlane.java:11` 注释直接写明「**不做波浪、花纹、法线明暗，一块纯色**，交给像素后处理去抖色阶」；`:20` `DROP=0.5f`，`:26` `EXTENT=4096f`，`:44` `build` 只造 4 个四边形（`:50-55`），顶点色单一 `VoxelFarColors.water()`（`:61`）。
- 盘内湖面：`VoxelTerrainMap.java:142` `waterY = seaLevel - WATER_DROP`（`:21` 常量 0.125）、`:186-188` 每个低于海平面的格子加一块水面 quad，颜色同样是**单一** `waterBase`（`:144`）。
- 近乎刻意对齐：`VoxelTerrainMap.java:181-185` 注释说明「盘内湖面与盘外海环必须同一种风格……让盘内也走同一个基色直出」，所以**任何给水加深浅/岸线的改动，都要同时处理盘外海环，否则在棋盘边界会重新出现明暗断口**。这条是 297 ③-3 的门禁前提。
- 后处理里海面走特例分支：`sandbox_post.fsh:64-69` 说明「水不进调色板，直接用原版地图水色的两档蓝」；`:199-206` `best == SeaIndex` 时直接 `fragColor = vec4(color,1.0)` 原样直出。**这是利好**：水像素不过基色归类，往水上加着色不会被量化抹掉。

### 1.4 后处理：`sandbox_post.fsh` 与 `sandbox_fx.fsh` 分工

**A. `shaders/core/sandbox_post.fsh`（像素风量化，非全屏泛用后期）**

| 阶段 | 作用 | 行 |
|---|---|---|
| 世界锁采样 | 把屏幕像素换算回地图 uv | `:82-102` |
| 深度写回 | `gl_FragDepth` 交给主画面遮挡 | `:110-111` |
| 精灵层特例 | `SpritePass==1` 原色直出，只叠领土 | `:132-138` |
| 地形基色归类 | 按颜色方向找最像的基色（9 个） | `:150-162` |
| 受光系数还原 | 用向量长度比还原 shade，窗口 0.62–1.61 | `:164-167` |
| 阶梯 + 4x4 拜耳抖动 | `toneIndex` 三步 + 抖动 | `:170-186`、`:113-114` bayer 表 |
| 海面特例 | 直出，不做量化 | `:199-206` |
| 槽位夹取 | 只在本类地形窗口内抖 | `:209-214` |
| 俯瞰段原样输出 | `avg = color`，保留逐格群系 tint | `:228-239` |
| 领土层最后叠 | 预乘 alpha 混在地形之上 | `:240-246` |
| 调试口 | DebugMode 1/2/3/4/5 | `:125-129/188-197/216-227` |

**B. `shaders/program/sandbox_fx.fsh`（Item 372 P4 全屏质感层，单 pass）**

| pass | 作用 | 行 |
|---|---|---|
| 亮部泛光 | 阈值 0.75，9 方向模糊，`bloom*0.55` | `:22-33`（`:24` radius 7.0） |
| 对比 + 暖沙调 | `(c-0.5)*1.08+0.5` 后乘 `(1.04,1.0,0.94)` | `:36-37` |
| 暗角 | 中心到四角压到约 55% | `:39-43` |
| 交战脉冲（#217 相关） | 白色暗角，峰值 0.13，`Shock` uniform | `:45-52`，驱动见 `PostFxState.java:27/30/77/79/89`、`PostFxLayer.java:16-17/23/45/55` |
| 接地 | 只有 clamp，**没有 tonemap** | `:54` |

**还没有的**：色调映射（无 ACES/Reinhard）、景深/移轴、色彩分级 LUT、FXAA/TAA、云影、任何粒子层内的顺序依赖。

### 1.5 现有粒子

- 只有两种自定义粒子：`WorldBoxParticles.java:24-25` `DUST`、`:28-29` `DEBRIS`。
- 生成策略：`BattleAtmosphere.java:41` `SITE_LIFETIME_NANOS=20s`、`:43` `MAX_SITES=24`、`:45` `MAX_EMIT_PER_TICK=12`；`:137/172/179` 在交战点喷；`:94` **俯瞰相位直接跳过**（俯瞰段现在一颗粒子都没有）。
- 没有：炊烟、鸟群、萤火虫、落叶。

### 1.6 云端视觉场景与门禁脚本清单（可量像素的）

`ci/visual.yml:10-37`：`workflow_dispatch` 传入 `scene`、`seed`、`gate_script`、`prep_script`、`scaffold_ref`；场景脚本在 `ci/visual/scenario/worldbox/`。

**现成可量像素的判据脚本**（写新门禁照抄这套骨架：裸 PNG 解码 + 区域均值/像素计数，无第三方库）：

| 脚本 | 判据 | 关键行 |
|---|---|---|
| `ci/visual/scenario/worldbox/post_fx_gate.py` | 暗角：四角 8×8 ≤ 中心 40×40 的 85%；交战帧中心 ≤ +5%、四角 +10%~30%、整屏 ≤ +12% | 文件头 `:1-11` |
| `ci/visual/scenario/worldbox/pixel-bands-gate.py` | 像素带环区 vs 留空区 RGB 距离 ≥ 25；水面色阈值 `WATER_LEVEL=25` | `:33-47`、`:154-157` |
| `ci/visual/scenario/worldbox/item297_gate.py` | 最远段居民点/城市点计数、屏幕亮像素下限、UI 边距 | `:22-36` |
| `ci/visual/scenario/worldbox/battle-dust-gate.py` | 破城帧尘埃喷出数 ≥ 20、尘土像素 ≥ 10、火焰/血迹以外变化像素 | `:6-8`、`:86`、`:97` |
| `ci/visual/scenario/worldbox/occlusion_gate.py`、`far-tint-gate.sh`、`g167-gate.sh`、`a3_behaviour_gate.py` 等 | 地形遮挡 / 远景色调 / 名牌基线 / 行为层 | 目录内 |
| `tools/` 下同族脚本 | 同源备份 | — |

**场景脚本**（同一目录，`.sh`）：`three-cities.sh`、`post-fx`、`pixel-bands`、`item297`、`item291-far`、`item225-far`、`far-tint`、`terrain-occlusion`、`battle-dust`、`item217-disaster`、`item193-shadercolor`、`a3-behaviour`、`g167` 系列、`god-aim`、`sandbox-probe` 等（完整列表见该目录）。分辨率别名 `options-854x480*.txt`、`options-1280x720*.txt`、`options-1536x864*.txt`。

## 2. 俯瞰「视差伪 2D」方案（推荐 1 个）

**背景**：俯瞰段是正俯视正交投影，世界锁画布一格一像素（`sandbox_post.fsh:84-85`）。要做「像素独立游戏的立体感」，可用的手段只有给**高度**一个可见的屏幕位移。

### 方案 A（推荐）：按高度缩放裁剪空间 xy ——「假透视抬升」

**做法**：在 `far_voxel.vsh:46` 求 `gl_Position` 之后加两行：

```glsl
float lift = ViewParallax * max(pos.y - SeaLevel, 0.0);   // ViewParallax 默认 0.00088 / 格
gl_Position.xy *= 1.0 + lift;                              // 以屏幕中心为原点径向放大
```

- 改一个顶点着色器即可，**不动投影矩阵、不动相机、不动世界锁画布**（世界锁只采样画布 uv，顶点几何在进画布之前就已经被抬过）。
- 屏幕位移量：`Δpx = lift × r_ndc × (H/2)`，`r_ndc` 是屏幕中心到该点的 ndc 半径（中心 0，边缘 1）。

**量化约束（写进配置上限，可测）**：

| 参数 | 默认 | 范围 | 约束 |
|---|---|---|---|
| `sandbox.viewParallax` | 0.00088（每格） | 0 ~ 0.0020 | 高度差 24 格（典型山体：海平面 66，最高 95，净高 29 格，`SandboxParams.java:20` `SEA_LEVEL=66`）时，屏幕边缘位移 5.0 px @480p（`24×0.00088×240 = 5.06`）；最大 0.0020 时 11.5 px 封顶 |
| 换算口径 | 屏幕高度比例 | — | `Δpx / H ≤ 1.1%`（24 格）；`≤ 2.4%` 硬上限；**中心 0px** |
| 作用范围 | 仅俯瞰（`progress > 0.5`） | — | 近景保持 0，避免近景真方块和远景错位 |

**边界与风险**
- 近景/远景交界：远景被抬、真方块没抬 → 接缝带（`far_voxel.vsh:24-42` 的啃边 + 下压）会露错位。做法：抬升系数乘 `smoothstep(SeamStart, SeamStart+SeamSpan, d)`，接缝带内归零。
- 与像素带门禁冲突：`pixel-bands-gate.py` 判环带、`item297_gate.py` 判居民点像素计数，抬升会移动少量像素 → 新特性默认关闭（`worldbox.view.parallax.off` 或默认 0），只有新场景开启，旧场景零影响。

**视觉门禁断言（新场景 `worldbox/parallax`）**：固定种子 `20261206`，同机位拍 `parallax=0` 与 `parallax=1` 两张：
1. 已知高度标定点（Δh=24 格，放在屏幕边缘附近）质心位移 ∈ **[4, 7] px**（@854×480）；
2. 屏幕中心标定点位移 ≤ **1 px**（中心不动是「方位可辨」的底线）；
3. 位移随高度单调（对 3 个不同高度标定点排序检查）；
4. 海面像素（`sandbox_post.fsh:199` 的 `SeaIndex` 分支）位移 0 px（海在 seaLevel 以下，`max(h-sea,0)=0`）；
5. 旧场景 `worldbox/pixel-bands` 复跑仍绿（证明默认关闭时零回归）。

### 方案 B（备选）：后处理 uv 偏移

在 `sandbox_post.fsh:86-102` 的屏幕→地图 uv 换算之后，按 `ArtDepth`（`:104-111` 已经在读深度）反推高度，再把 uv 偏移一个 `p×(h-sea)` 的量。**优点**是改 1 个片元文件；**缺点**是多一次纹理采样、且必须把偏移量化到整像素（否则和一格一像素的世界锁画布打架出摩尔纹），不如方案 A 干净。作为方案 A 在性能不达标的退路。

### 方案 C（不推荐）：改相机做真透视

把 `ProjectionMorph.java:41` 的 `ortho()` 换成 `perspective()`，或者把 `LOCKED_PITCH=90`（`SandboxCameraController.java:59`）放宽。会直接推翻 ADR–0011 的正交约定，并且 `sandbox_post.fsh:87-97` 的世界锁 uv 换算（`HalfHeight`、`Aspect`、无倾斜假设）全部要重推导，`pixel-bands-gate.py`、`item297_gate.py` 两个门禁全部失效。**不值得**。

## 3. 水体

**现状**：一块纯色（第 1.3 节）。**利好**：水在 `sandbox_post.fsh:199-206` 原样直出、不过基色归类，所以**水面着色是整个管线里最不容易被量化抹掉的地方**。

### 3.1 菲涅尔反射（天光 / 太阳高光）—— 关键约束先说

正俯视正交下视线方向是常量 `(0,-1,0)`，**光滑水面的 N·V 恒为 1**，菲涅尔项会退化成一个常数（F0≈0.02），看上去等于「什么都没加」。所以必须：

1. 先给一个**扰动法线场**：`N = normalize(0,1,0 + drift×∇h)`，`h` 用 2–3 个滚动正弦（或值噪声），靠 `vWorld.xz` + `Time` 算，保证世界锁（相机移动时波纹粘在世界上）；
2. 天空反射色 = 用 `L = reflect(-V, N)` 的 y 分量在天空梯度里取色，再按菲涅尔 `F = F0 + (1-F0)·(1-N·V)^5` 混合——这时 `N·V` 随法线摆动，反射就活了；
3. 太阳高光用 Blinn-Phong：`spec = pow(max(dot(N,H),0), 80)`，H 由太阳方向和 V 算，给一个 3–5 级阶梯化的阈值（像素风：把高光当「闪点」而不是连续渐变，强度二阶量化）。

**参数**：波纹 2 层，波长 24 / 9 格，振幅比 1 : 0.55，速度 0.6 : 1.1 格/秒；高光指数 80；天空色 2 档（近天顶 / 近地平）。**性能**：纯片元算术，无额外采样，但只在 `vOcean>0.5` 分支里算（`far_voxel.fsh:21` 已有此分支）。

### 3.2 浅深水色渐变

现在水面按深度无差别（`VoxelTerrainMap.java:186-188` 统一 `waterBase`）。要按水深分层：在生成水面 quad 的时候，用 `seaLevel - terrainHeight`（`VoxelTerrainMap.java:180-186` 的 `h` 已经算出来了）把**三档深度色写进顶点色**（浅浅→深深）。

**约束**：`VoxelTerrainMap.java:181-185` 注释说盘内盘外必须同风格，否则棋盘边界出明暗断口——所以盘外 `OceanPlane.java:50-55` 的四条环带也得按「距棋盘边的距离」分档着色，不能只改盘内。门禁沿用 `pixel-bands-gate.py:154-157` 的水面判据（`WATER_LEVEL=25`），新增「深浅两档亮度差 ∈ [8, 30]」的断言。

### 3.3 岸线泡沫

水与陆地高程差 ≤ 1 格的格子标成「岸线」：
- 生成期：`VoxelTerrainMap.java:180-186` 判 `seaLevel - h <= 1` → 顶点色打一个「泡沫」标记（比如把 alpha 通道当 flag，或用一个专用调色板哨兵，参考 `far_voxel.vsh:31` 已用 `CellHash >= 2.0` 当注记哨兵的做法）；
- 渲染期：`far_voxel.fsh` 里按 `fract(worldXZ·freq + Time·speed)` 生成 1–2 格宽的抖动白边，用屏幕像素抖动而不是平滑 alpha（保持像素风，且不做混合、无排序问题）。

**性能**：每像素 3 条指令内。

### 3.4 涟漪 / 雨滴（可选）

轻量做法：传入随机点 + 时间，在波纹项上叠加向外的环；只在 `Quality ≥ MID` 开。不计入 P1。

## 4. 大气

**前置红线（1.2 节已引）**：`far_voxel.fsh:3` 说雾会把颜色混走让量化认错基色，所以 `VoxelFarPlane.java:17` 把雾设成 1e7 关掉。**所有大气效果都放在 `sandbox_post.fsh` 量化之后 / `sandbox_fx.fsh` 这一层**，不许加在远景片元里。

| 效果 | 做法 | 参数 | 成本 | 放哪一层 |
|---|---|---|---|---|
| 距离雾（近地平化） | 屏幕空间：距屏幕中心归一化半径 `r` 大于阈值后往雾色混，用抖动而非平滑 alpha 保像素风 | 起始 0.55、终点 1.05、强度 0.35 | 常数 | `sandbox_fx.fsh`（在 bloom 之前） |
| 高度雾 | 直接做成调色板里的「高海拔偏冷」：在 `VoxelStyle.java:145` `sun()` 的同一层给高于 80 格的列乘一点冷色（`(0.94,0.98,1.06)`）；不在片元做，就不碰量化 | 阈值 80 格、坡度 20 格 | 0（生成期） | `VoxelStyle`（烘焙进顶点色） |
| 晨昏色调 | 把 `sandbox_fx.fsh:37` 固定乘向量 `(1.04,1.0,0.94)` 换成 uniform 时间表：三段（晨 / 昼 / 暮）线性插值 | 昼 `(1.0,1.0,1.0)`、暮 `(1.10,0.95,0.80)`、夜 `(0.74,0.82,1.10)` | 常数 | `sandbox_fx.fsh:37` |
| 云影 | 世界锁的 2D 值噪声（3 阶），对地图 uv 采样，乘 0.80~1.0 | 尺度 256 格、漂移 0.4 格/秒、覆盖 0.35 | 3 次噪声 ≈ 12 条指令 | `sandbox_post.fsh`，**必须在 `:162` 基色归类之后、`:239` 混色之前**施加，否则改分类结果 |
| cheap 体积光 | 朝太阳屏幕投影点做 6 次径向采样、只取亮部；`Quality ≥ HIGH` 才开 | 6 次采样、衰减 0.9、强度 0.18 | 6 次纹理采样 | 新 pass 或 `sandbox_fx.fsh` 内 |

**门禁断言**：`worldbox/atmos` 场景，固定种子、固定时间（`Time` 由场景注入，避免两次拍图的时间差把差异淹没——`AGENTS.md` 已提醒时间在走时差分 9~18%）：
1. 云影开/关两张：同一格像素亮度差 ≥ 6 且 ≤ 30（肉眼可辨但不是脏斑）；
2. 晨昏开/关：`sandbox_fx.fsh` 分级的 R/B 均值比偏移 ∈ [0.05, 0.25]；
3. 距离雾：屏幕外圈的像素方差下降 ≤ 40%（雾能压细节但不是抹平）；
4. `worldbox/pixel-bands` 旧场景复跑仍绿（量化不能被云影带偏）。

## 5. 后处理

| 项 | 现状 | 建议 | 依据 |
|---|---|---|---|
| 色调映射 | **没有**（只有 clamp） | 在 `sandbox_fx.fsh:54` 前插 ACES 近似或 Reinhard；注意它是像素风，tonemap 走线性段要保留硬边（建议只对高光段做软压缩，`x/(x+k)` 形式 k≈0.6），并且必须在 `sandbox_post.fsh:162` 之后——**量化在前、tonemap 在后**，否则调色板颜色被拉偏 | `sandbox_fx.fsh:54`；ACES 参考 https://knarkowicz.wordpress.com/2016/01/06/aces-filmic-tone-mapping-curve/ |
| Bloom | 已有（阈值 0.75，9 抽，×0.55） | 够用，不加抽 | `sandbox_fx.fsh:22-33` |
| 景深 / 移轴 | **没有** | 俯瞰最值得加：屏幕中心带清晰、上下边缘 4 抽模糊，半径 ≤ 1.5 px（像素风下模糊半径太大会秒变糊图）；仅 `Quality ≥ MID` | 新逻辑，放 `sandbox_fx.fsh`（已有 `InSize`）:7 |
| 暗角 | 已有：中心→四角约 55% | 不动（有现成门禁 `post_fx_gate.py:5-8`） | `sandbox_fx.fsh:39-43` |
| 色彩分级 | 已有：对比 1.08 + 暖沙调 | 扩成三段（第 4 节晨昏），保留 `post_fx_gate.py` 的差分判据 | `sandbox_fx.fsh:36-37` |
| 抗锯齿 | 无（自定义通道；世界锁像素风**不需要**） | **只对近景/非像素图层开 FXAA**，俯瞰段任何 AA 都会把一格一像素的硬边糊掉 | FXAA 白皮书 https://developer.download.nvidia.com/assets/gamedev/files/sdk/11/FXAA_WhitePaper.pdf |
| TAA | 无 | **不建议做**：需要历史缓冲 + 抖动相机，本仓库单 pass 且世界锁画布零抖动，收益小、成本和风险都大 | `sandbox_fx.fsh:4` 注明 insist 单 pass、不额外 target |

参考实现：`ToneMapper.cpp`（Filament）https://github.com/google/filament/blob/main/filament/src/ToneMapper.cpp；FXAA 3.11 说明 https://archive.docs.nvidia.com/gameworks/content/gameworkslibrary/graphicssamples/d3d_samples/fxaa311sample.htm。

## 6. 粒子

**现状**：只有 `DUST` / `DEBRIS` 两种（`WorldBoxParticles.java:24-29`），俯瞰相位直接跳过（`BattleAtmosphere.java:94`），上限 24 个喷点、每 tick 12 颗（`:43/45`）。**俯瞰段目前零粒子**，所以任何俯瞰粒子都是纯新增。

**像素单位注意**：俯瞰是「一格一像素」世界锁画布，粒子尺寸 ≤ 1 格时只剩 1 像素点。建议俯瞰粒子按**世界格尺寸**生成（2–3 格），由 `SpritePass` 走原色直出通道（`sandbox_post.fsh:132-138`），不被调色板量化吃掉。

| 粒子 | 触发条件 | 外观 / 尺寸 | 场景 |
|---|---|---|---|
| 炊烟 | 城市人口 > 阈值且为居住区中心；只在白天喷 | 白灰点列，2 格宽、向上 4~8 格、每 4 tick 1 颗 | 修 `city-plan` 或新 `ambient` 场景 |
| 鸟群 | 白天、森林/城市上空、无战争 | 3~7 只 V 形小点（1 像素），缓慢漂移 20 秒 | `ambient` |
| 萤火 | 夜晚、草地/森林、无战争 | 单像素明暗闪烁（正弦，周期 2~3 秒） | `ambient` |
| 落叶 | 森林、秋色/风大 | 1 格小片，斜飘，1~2 px | `ambient` |
| 战场尘埃 | 已有 `DUST`，**扩展成俯瞰段也喷**（`BattleAtmosphere.java:94` 现在的 `return` 改成按 `progress` 调低密度） | 沿用现有配色，俯瞰下放大到 2 格 | 现成 `battle-dust` |
| 行军尘土 | 军队移动路径 | 沿路径每 3 格喷 1 颗，寿命 2 秒 | `war` / `ambient` |

**门禁（照抄 + 扩展 `battle-dust-gate.py:6-8`）**：新场景 `worldbox/ambient`，判「固定种子固定时刻拍两张：开/关粒子，粒子区外像素变化 ≤ 2%、粒子区出现 ≥ 30 个亮点（luma ≥ 220 或 白点计数）」，且 `fps` 不跌（见第 7 节）。

## 7. config 开关、质量档与 ≥30fps 预算

**Phase A 实际配置**（`Config.java`、`ViewFx.java`）：`sandbox.viewParallax` 默认 0（关），范围 0 ~ 0.0020，推荐开启值仍为 0.00088；`sandbox.waterRipple`、`sandbox.waterDepth`、`sandbox.waterFoam` 默认均为 `false`。`sandbox.quality` 为 0 / 1 / 2（`LOW` / `MID` / `HIGH`），默认 `MID`。质量档不自动打开效果：波纹需 `MID` 及以上，泡沫需 `HIGH`，视差和深浅着色不受质量档限制。可用客户端 `/worldbox view fx` 临时覆盖配置，不写回配置文件。

**Phase B 实际配置**（`Config.java`、`ViewFx.java`）：`sandbox.atmosCloudShadow`、`sandbox.atmosTimeTint`、`sandbox.atmosHaze`、`sandbox.postTonemap`、`sandbox.postDof` 默认均为 `false`。云影和移轴景深需 `MID` 及以上，且云影只在世界锁画布生效；其余三项不受质量档限制。客户端命令 `/worldbox view fx atmos <cloud|tint|haze> <on|off>` 与 `/worldbox view fx post <tonemap|dof> <on|off>` 临时覆盖配置，不写回文件；`/worldbox view fx status` 显示 `haze`、`cloud`、`tint`、`tonemap`、`dof` 的读数。

**Phase C 实际配置**（`Config.java`、`ViewFx.java`）：`sandbox.waterParticles`、`sandbox.dustParticles`、`sandbox.sparkParticles`、`sandbox.godRays` 默认均为 `false`，不受质量档限制。客户端命令 `/worldbox view fx particles <water|dust|spark|rays> <on|off>`（体积光也可用 `/worldbox view fx rays <on|off>`）临时覆盖配置，不写回文件；`/worldbox view fx status` 显示 `pwater`、`pdust`、`pspark`、`rays` 的读数。

**瀑布粒子实际配置**（`Config.java`、`ViewFx.java`）：`sandbox.waterfallParticles` 默认 `true`，仅在世界域边缘水幕开启时绘制落点水花、水雾和丝状水束。客户端命令 `/worldbox view fx water waterfall-particles <on|off>` 临时覆盖配置，不写回文件；`/worldbox view fx status` 的 `wpart` 显示粒子开关本身，不受水幕开关影响。

**Phase D 实际配置**（`Config.java`）：`client.irisTerritoryScreenSpace` 默认 `true`，仅当沙盘内有 Iris 光影包在用时切到领土屏幕层；设为 `false` 则保留旧世界层画法。`client.irisTerritoryGlow` 范围 0–1，默认 0.25，仅控制屏幕层边界发光。

**基线调研建议（非实际默认值）**：键前缀 `sandbox.`（`Config.java:87`/`:95`/`:101`）。建议命名：

| 键 | 默认 | 质量档 | 估算 GPU 成本 | 依据 |
|---|---|---|---|---|
| `sandbox.viewParallax` | 0.00088 | 全档 | 0（顶点，+2 乘加） | 2 节 |
| `sandbox.waterRipple` | 0（开=1） | MID+ | 片元 ~20 条指令，只在水像素 | 3.1 |
| `sandbox.waterDepth` | true | 全档 | 0（生成期烘焙） | 3.2 |
| `sandbox.waterFoam` | false | HIGH | 片元 ~5 条指令 | 3.3 |
| `sandbox.atmosHaze` | true | 全档 | 每像素 +3 指令（`sandbox_fx` 已全屏） | 4 |
| `sandbox.atmosCloudShadow` | true | MID+ | 约 12 指令 / 像素 | 4 |
| `sandbox.atmosTimeTint` | true | 全档 | 常数 | 4 |
| `sandbox.atmosGodRay` | false | HIGH | 6 次纹理采样 / 像素 | 4 |
| `sandbox.postTonemap` | true | 全档 | 常数 | 5 |
| `sandbox.postDof` | false | MID+ | 4 次采样 / 像素 | 5 |
| `sandbox.postFxaa` | false | 近景 only | 单 pass | 5 |
| `sandbox.ambientParticles` | true | MID+ | 24 喷点以内（已有上限） | 6 |

**建议的质量档定义**：`LOW` = 默认 + 关掉 `waterRipple` / `atmosCloudShadow` / `postDof` / `ambientParticles`；`MID`（默认）= 上表「MID+」全开；`HIGH` = 再开 `waterFoam` / `atmosGodRay`。开关全部塞进 `Config.java`（基准 `:87` 的位置）。

**基线调研帧预算**：硬指标 ≥30fps（33.3ms/帧，`docs/reports/visual-quality-research.md:85`）。分配口径：

| 层 | 预算 | 说明 |
|---|---|---|
| 现基准 | 待实测 | 用 `ViewCommands.java:593` 的诊断行读 `fps=%d frameMs=%.2f` |
| 新增后处理后段 | ≤ 4ms | `sandbox_fx.fsh` 全部新增项合计（单 pass 内加指令） |
| 新增水面着色 | ≤ 1.5ms | 只算水像素（分支已在 `far_voxel.fsh:21`） |
| 新增粒子 | ≤ 1ms | 喷点上限 24 已定（`BattleAtmosphere.java:43`） |
| 新增几何 | ≤ 0.5ms | 高度抬升是顶点乘加，几乎免费 |
| **新增合计** | **≤ 7ms** | 留足余量；每加一项都要在 `worldbox/post-fx` 场景里读一次 fps 行写进 GATES |

**验收口径**：本机不起 JVM（`AGENTS.md` 已定），fps 读数靠云端 `visual.yml` 的日志抓 `ViewCommands.java:593` 那行格式；软件渲染（Xvfb + llvmpipe）**不代表真机帧率**，只能做相对回归（加新效果前后 `frameMs` 增量 ≤ 30%）。

## 8. 分期路线（每阶段一个可验证云端视觉门禁 + 场景名）

### Phase A · 视差 + 水的基础着色（已实现）
- 内容：`far_voxel.vsh` 在 `progress > 0.5` 时按高出海平面的高度径向抬升顶点，接缝带乘过渡系数；`far_voxel.fsh` 支持波纹与太阳高光、三档深浅水色和岸线泡沫。盘内水面顶点 alpha 编码深度档与岸线，盘外海按离棋盘边的距离分档，两侧贴边处用同一浅水档。视差及三项水体效果默认全关，保留旧场景画面。
- 视觉门禁：`ci/visual/scenario/worldbox/parallax.sh` + `parallax_gate.py`（对比 0 与 0.00088，检查平台顶面径向位移、位移随高度递增、中心不动与纯水环不变）；同目录的 `water-fx.sh` + `water_fx_gate.py`（检查波纹高光、深浅档亮度差 ∈ [8,30]、边界水色衔接、岸线泡沫和全开差异）。

### Phase B · 大气 + 后处理（已实现）
- 内容：`sandbox_post.fsh` 在地形量化之后、领土合成之前按地图 uv 叠云影，单次采样由 `SandboxPixelRenderer.java` 烘焙的 512×512 可平铺云图。`sandbox_fx.fsh` 在 bloom 前做径向抖动距离雾和移轴景深（中心带清晰、上下边缘 4 抽模糊，半径 ≤ 1.5 px），在对比调整后按世界昼夜时间（24000 tick 一循环）插值昼/暮/夜色调，并只对高光做软压缩 `x/(x+k)`。五项默认全关，关闭晨昏色调时保留原固定暖调。
- 视觉门禁：`ci/visual/scenario/worldbox/atmos.sh` + `atmos-gate.sh` + `atmos_gate.py`，固定机位与世界时间，逐项对比开启与全关画面。检查云影压暗分布、晨昏红蓝比偏移、雾改外圈不改中心、高光峰值下降且保留硬边、景深降低上下带方差且中心清晰；用 `frameMs` 检查单项最大增量 ≤ max(全关帧时间 × 30%, 8ms)。实测与旧门禁基线见 [Phase B 验证报告](item384-phase-b-atmos.md)。

### Phase C · 粒子 + 体积光（已实现）
- 内容：`far_voxel.fsh` 在贴岸浅水叠随浪漂移的世界锚定水花，水花关闭且其他水体效果全关时保留原样直出。`sandbox_fx.fsh` 叠屏幕空间稀疏浮尘（一格最多一粒）和从右上角斜照的固定方向弱光柱（不做纹理采样）。`sandbox_post.fsh` 仅在世界锁画布上于量化后、领土合成前叠命中火花（六个暖点加中心核）；`PostFxState.java` 在交战后 320ms 起、260ms 内衰减，避开同次交战的白色暗角。
- 视觉门禁：`ci/visual/scenario/worldbox/particles.sh` + `particles-gate.sh` + `particles_gate.py`。固定机位与世界时间，检查逐项效果与全开画面、白色暗角与火花分离，以及首尾全关帧逐像素一致。用 `/worldbox view fx particles spark burst [x z]` 定格火花 20 秒、`/worldbox view fx shock <on|off>` 拍暗角对照帧；在 llvmpipe 854×480 下，全开与全关的最小 `frameMs` 之差须 ≤ 15ms。

### Phase D · 光影下的领土屏幕层（已实现）
- 内容：光影启用时，领土不经过 `sandbox_post.fsh` 合成；`IrisTerritoryOverlay.java` 用原版 GUI shader 绘制俯瞰填色和边界、近景边界，并以主帧深度判遮挡。无光影时屏幕层不激活。
- 视觉门禁：`ci/visual/scenario/worldbox/iris_gate.py` 检查屏幕层日志与俯瞰帧的边界、填色像素；关闭屏幕层的对照帧须使两项领土像素判据判红，无光影场景另做画面对比。详见 [Phase D 验证报告](item384-phase-d.md)。

### 阶段依赖与回退
- A 的着色改动在 `far_voxel`，不改 `sandbox_fx.fsh`；C 独立。
- 每个开关都有独立 config（第 7 节），任一阶段失败可立刻单独关掉而不用回退其他。

## 9. 参考链接

- FXAA 3.11 白皮书：https://developer.download.nvidia.com/assets/gamedev/files/sdk/11/FXAA_WhitePaper.pdf
- FXAA 3.11 Sample：https://archive.docs.nvidia.com/gameworks/content/gameworkslibrary/graphicssamples/d3d_samples/fxaa311sample.htm
- ACES Filmic 曲线近似（Narkowicz）：https://knarkowicz.wordpress.com/2016/01/06/aces-filmic-tone-mapping-curve/
- Filament ToneMapper 实现：https://github.com/google/filament/blob/main/filament/src/ToneMapper.cpp
- OpenGL Water Tutorial（水面法线 / 反射做法参考）：https://bonzaisoftware.com/tnp/gl-water-tutorial/
- Water-Fire-Sky 预览：https://blog.bonzaisoftware.com/gldemos/water-fire-sky/
- Iris Shader（光影包兼容面）：https://modrinth.com/mod/iris

## 10. 未决 / 后续

- **FOV 换算口径**：`LiveFov.java:57` 读的是玩家 FOV 选项，测试实测守卫值 `pixel-bands-gate.py:34` 用的 `TAN_HALF=0.7954`（实 fov 77°）与 `LiveFov.java:31` 兜底 70° 不一致 → 视差/水门禁算像素位移时**必须用 `TAN_HALF` 那一套实测值**，不要用兜底值。
- **世界锁画布与抬升的顺序**：抬升在远景顶点里做，进画布前生效，画布仍然「一格一像素、正北朝上」（`sandbox_post.fsh:84-85`），所以要确认抬升后画布里地形像素不会位移到别的格（这决定「方位可辨」是否被破坏）→ Phase A 第 2 条断言（中心 ≤1px）就是干这个的。
- **云端渲染差异**：Xvfb + llvmpipe 走软件光栅，水面着色与云影这类片元效果在云端可能偏差，按 `AGENTS.md` 的「30 分钟排查上限」记「云端已知差异」改结构判据，不为软件渲染改产品。
