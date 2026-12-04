# 远景改体素渲染（进像素管线）

状态：交付 A 待派工 ｜ 交付 B 等 M4 合入 master
日期：2026-12-04
上游：主人 m09003「那个沙盒渲染我要换个方向，之前说的是 3D 坡面渲染然后进像素管线，现在我想了想感觉还是改成体素渲染然后进像素管线吧」

---

## 0. 一句话

现在远景是「相邻四列取平均高度 → 一张张斜面」，看着像光滑的山坡。改成**一格一块平顶 + 只在邻居更矮时才画侧壁**的体素台阶，一格就是一格（Minecraft 的方块尺度），然后整条路仍然走进现有的像素管线（低分辨率渲染 → 最近邻放大 → 调色板量化 → 抖动）。

现成的平滑斜面实现**直接删掉**，不留 `/worldbox far smooth|voxel` 之类的开关。

## 1. 为什么改

- 平滑斜面把整格 45° 台阶放大成硬边条纹（`FarTerrainMap.shadeNodes` 里 `float factor = 0.62f + 0.48f * diff;`），远看像塑料坡，不像沙盘。
- 体素台阶天然对齐方块网格：远景的一个体素 = 真方块的一块，跨距离换层时形不变，只换细节量。这才是「同一块地，两套画法」该有的样子。
- 像素管线只认平色块 + 明暗档，斜面生成的连续渐变本来就被量化掉，白算。

## 2. 必须改的三件事（渲染层，不只是几何）

写完体素还不够，主人 m08569 明确要求：**沙盘的渲染得不受视距影响，也没有空气透视，不然一远就看不到**。这三条是硬约束，不是优化项。

### 2.1 远裁剪面随视距缩水 —— 这是一远就看不到的真正原因

`GameRenderer.java:995` `public float getDepthFar() { return this.renderDistance * 4.0F; }`，而 `GameRenderer.java:1248` `this.renderDistance = (float)(this.minecraft.options.getEffectiveRenderDistance() * 16);`

→ 视距 8 区块时远裁剪面只有 **512 格**；视距 12 时 768 格。1024 沙盘从一角到对角 1448 格，从中间往边 512 格，所以**视距低的时候沙盘边角直接被裁掉**（不是雾，雾已经在像素路径关了）。

所以画远景体素前必须自己换一个够远的投影：

```java
float fovY = (float) (2.0 * Math.atan(1.0 / event.getProjectionMatrix().m11()));
float far  = Math.max(2048.0f, size * 1.6f + 512.0f);
Matrix4f proj = new Matrix4f().perspective(fovY, aspect, 0.05f, far);
RenderSystem.setProjectionMatrix(proj, VertexSorting.DISTANCE_TO_ORIGIN);
// ...画完 Restore 成 event.getProjectionMatrix()
```

`m11() = 1 / tan(fovY / 2)`，用反解就不用碰 `GameRenderer.getFov`（它是 private）。画完必须恢复原投影，否则后面的像素合成和手部渲染会歪。

### 2.2 空气透视（雾）

像素路径（`SandboxPixelRenderer`）已经 `RenderSystem.setShaderFogStart(1.0E7F)` / `setShaderFogEnd(1.0E7F + 1.0F)` 关了雾。但**像素路径被 `-Dworldbox.sandboxPixelLook.off=true` 或条件不满足时走老路径 `FarTerrainClient.draw(event)`，那条路没关雾**。两条路都要在沙盘维度内关雾、画完恢复。

### 2.3 随视距变化的「细致圈」

`FarTerrainClient.updateCulling` 现在是 `int radius = Math.max(2, minecraft.options.getEffectiveRenderDistance());`，距离内查 `hasChunk` → 高空俯瞰会出现一圈跟着视距大小变来变去的细腻区域。

**远景体素层不参与任何基于视距的剔除**：可见性只按「视锥 + 距离 > far + 过渡带（3.10）」判，`renderDistance` 不参与；**也不再按「区块是否已加载」剔**（那条 `!hasChunk` 一并去掉，永远画满整盘）。真方块遮挡远景本来就靠深度测试（`FarTerrainRenderer` 类注释写的就是这个机制），不需要再按区块剔。

## 3. 几何：体素怎么建

### 3.1 数据源

`sandbox/SandboxHeightmap`（客户端已有，M4 在 `FarTerrainClient` 暴露了 `surfaceYAt/surfaceY/hasMesh`）：

- `surfaceY(x, z)` = 最高固体方块 + 1（地表上表面，等于第一个空气格的 y）。
- `colorAt(x, z)` = 色号 0..5，见 `TerrainPalette`（`SEABED=0 SAND=1 GRASS=2 FOREST=3 ROCK=4 SNOW=5`）。
- `seaLevel()` 水线。

### 3.2 平顶 + 只画看得见的侧壁

一格（体素）的顶面 = 一个水平四边形，y = `surfaceY`，覆盖 `[x, x+V] × [z, z+V]`。

侧壁**只看正四邻**（-X/+X/-Z/+Z），邻居地表 `surfaceY` 比自己低才画那一面，高度从 `自己.surfaceY` 到 `邻居.surfaceY`；邻格 ≥ 自己 → 不画。这样一条台阶只出现该出现的那几面，100 万格的盘平顶 100 万 + 侧壁 30~60 万，而不是 6 面全画。

> `RenderType.debugQuads()`（`RenderType.java:656`）是 `NO_CULL`，背面也会画，所以**不需要额外的背面剔除逻辑**；但侧壁数量仍然要按上面判据省，否则顶点数翻几倍。

棋盘外的邻格按 `seaLevel` 参与比较（和 `CityBuilder.CachedTerrain.sample` 的口径一致），这样沙盘边缘会自然落一圈侧壁，接现有岩壁/底锥（`FarTerrainMap.buildSolidSkirt`，`WALL_DEPTH = 24f`），底锥也改成体素台阶面，不再用斜面。

### 3.3 粒度：一个艺术像素 = 一个体素

体素边长 `V`（每体素多少个方块）是 2 的幂：`V ∈ {1, 2, 4, 8}`。

选法（每帧算，带滞回）：

```
bpp  = 2 * distanceToSandboxCenter * tan(fovY / 2) / artHeight   // 每个艺术像素覆盖多少方块
V    = clamp(2^floor(log2(bpp)), 1, 8)                            // 不超过 bpp 的最大 2 的幂
```

再按相机离海平面高度兜底（相机贴地时 bpp 已经很小，这条只防手调视距造成的极端值）：

| 相机高度 | V |
|---|---|
| ≥ 600 | 8 |
| 300–600 | 4 |
| 100–300 | 2 |
| < 100 | 1 |

**滞回**：V 要连续 10 帧算出同一个值才真正切换（切换 = 整盘重建，不能抖）。

### 3.4 细层 + 粗层双层（预算约束）

全盘 V=1 是 1024×1024 ≈ 105 万格，顶点撑不住。所以细网格只覆盖相机附近一块**格数固定**的方形区域：

| 细层 V | 细层覆盖 | 细层格数 |
|---|---|---|
| 8 | 全盘 | 128×128 = 16,384 |
| 4 | 全盘（1024 盘 = 256×256） | 65,536 |
| 2 | 相机周边 512 格 | 65,536 |
| 1 | 相机周边 256 格 | 65,536 |

细层之外的剩余区域用**固定的粗层 V=8** 补上（粗层永远全盘）。

- 粗层在细层覆盖的方形区域内**不生成四边形**（按范围裁剪）。
- 粗层贴在细层边界外的那一圈，高度取「该粗格覆盖的所有细格里 `surfaceY` 的最大值」→ 粗层顶面不会低于细层顶面，不会露出空洞。
- 边界一圈的所有体素额外向下拉 **16 格侧裙**（skirt）兜底盖缝，侧裙颜色用该格基色的 0.72 倍。

预算（1024 盘、V=4 保守档）：细层约 6.5 万平顶 + 约 12 万侧壁 ≈ 18 万四边形 / 72 万顶点；粗层（细层覆盖全盘时不生成）0。V=1 时细层同样 6.5 万平顶，粗层 V=8 全盘 1.6 万平顶。内存量级约 20–40 MB，可接受，但**要在报告里写出实际数字**。

### 3.5 水面

保留现有做法：水下格子上加一张 y = `seaLevel - 0.125` 的平面，体素化后水面按 V 合并成大四边形（3.4 的细层/粗层各按自己的 V 合并），不要一格一张。

**颜色改成本模组统一的水色** `VoxelBaseColors.WATER`（原版地图水方块的取色，跟 [ADR 0008](../docs/adr/0008-ocean-and-lod-seam.md) 里棋盘外的海同一个色），不再用旧的 `TerrainPalette.pack(58,110,165)`。棋盘内的湖与盘外的海必须是同一个颜色。

### 3.6 树（程序化，仓库里没有树数据）

仓库里没有任何自定义树：`worldgen/SandboxChunkGenerator.applyCarvers` 空实现、`createStructures`/`createReferences` 空、`applyBiomeDecoration` 直接 `super`（草原 biome 撒草，树极少）。

所以体素层的树**程序化放**：

- 只在 `colorAt(x, z) == FOREST` 的格上长；可放概率用 `hash(seed, x, z) < 1/6` 判定（确定性，不用 `Math.random`）。
- 一棵树 = 1 格宽的树干柱（高 3–5 体素，`hash` 定）+ 树冠 2–3 层盒子（半径 1–2 体素）。
- 颜色：树干 `FOREST` 基色 × 0.85，树冠 `FOREST` 基色 × 1.0（顶面 1.0、侧面按 3.7 的三档）。
- **只在距离相机 > 128 格时画**（再近就是真方块的地盘，体素树会和真方块打架）。

### 3.7 面光：三档 + 太阳

一个体素顶面/侧面的最终明暗系数 `f`：

| 面 | 档 | 说明 |
|---|---|---|
| 顶面 | 1.00 | |
| 南北侧壁（±Z） | 0.82 | |
| 东西侧壁（±X） | 0.70 | |

再乘太阳方向因子 `s`，**`s` 的取值范围收窄到 `[0.88, 1.12]`**（现有 `shadeNodes` 用的是 0.62~1.10，太宽，见下面硬约束）。

`f = 档 × s`，且 **`f` 必须落在 `[0.62, 1.61]`**。

> 为什么必须落在 [0.62, 1.61]：`assets/worldbox/shaders/core/sandbox_post.fsh` 用 `shade = (len / length(base) - ShadeMin) / (ShadeMax - ShadeMin)` 算明暗档，`SandboxPixelLook.SHADE_MIN = 0.62f`、`SHADE_MAX = 1.61f`（源码注释写「标定过的，不是 shadeNodes 的 1.10」）。`f < 0.62` 会被压到最暗一档、`f > 1.61` 到最亮一档，三档面光就退化成一片平色，立体感全丢。

### 3.8 颜色：只能用 6 个基色的倍数

`sandbox_post.fsh` **按颜色方向（`dir = color / length(color)`）归类到 6 个地形基色**，不看亮度。所以体素顶点色必须是

```
color = TerrainPalette.pack(r, g, b) × f        // (r,g,b) 取 6 个基色之一，f ∈ [0.62, 1.61]
```

**不许用任意 RGB**，否则量化会认错基色、整片掉档或串色。

- 地形：`colorAt(x, z)` 直接给基色。
- 树：`FOREST` 基色。
- 会掉到 `SAND` / `FOREST` / `ROCK` 三个基色上，靠 `f` 的明暗档和地形区分。

### 3.9 盘外海（取代黑虚空）

见 [ADR 0008](../docs/adr/0008-ocean-and-lod-seam.md)。**`FarTerrainMap.buildVoidPlane` 整段删掉**，`VOID_COLOR` 一起删。

- **一张跟着相机走的大平面**：4096×4096 格量级，每帧把它的水平位置对齐到相机（`floor(cameraX)` / `floor(cameraZ)` 再减半边长），两个三角形，y = `seaLevel - 0.5`。
- 颜色 `VoxelBaseColors.WATER`，**一块纯色**：不加波浪、不加花纹、不加法线明暗，只让像素管线去抖色阶。
- **低半格**：`seaLevel - 0.5`。棋盘内的湖面仍 `seaLevel - 0.125`，同高会闪。
- 相机怎么飞都在它中间，海永远延伸出远裁剪面，天接海、没有尽头。**不要**做成固定铺在盘外那一圈的静态面（飞到另一侧就看见边了）。
- 天边：远处海面按距离用 3.10 同一套判定稀疏化、淡出到天空，不做硬地平线、不额外拉远裁剪面。天空（昼夜/天气/云）完全不动。
- **纯视觉**：不铺真水方块、不改碰撞、不改 `sim/`。玩家能飞过去、能穿过去。
- 底锥/侧裙仍可保留（被水面挡住看不见），不再为了遮虚空把海面压到 `lowest - 184`。
- 门禁 `gametest/FarMeshGameTest.java` 里 `terrain.voidPlane().quadCount() > 0` 那条改成断言**海面存在且 y = seaLevel - 0.5**。

### 3.10 接缝：远景高度不变，只在视距边啃成毛边

见 [ADR 0008](../docs/adr/0008-ocean-and-lod-seam.md)。**不改远景高度**，只在过渡带把一部分远景格「啃掉」，露出底下真方块的地面。

- **过渡带 = 视距的 60% → 100%**（`radiusInBlocks = max(2, getEffectiveRenderDistance()) * 16`；77 格开始淡，128 格处啃光）。留 40% 余量防飞太快、区块没加载漏风。
- **啃的依据是「每格一个固定伪随机值」**，不是严格屏幕 4×4 网点（主人明确：不闪优先，呈随机麻点）。建网格时给每格算 `hash(x, z)`（确定性，同一格永远同一个值），存进顶点属性。
- 判定：`p(d) = clamp((d - 0.6R) / (0.4R), 0, 1)`；`p(d) > hashValue` 的格被啃掉。每格只翻一次，来回推镜头不跳。
- **判定在显卡里**：新建一套远景专用 `RenderType` + 顶点着色器，多带两个顶点属性（格子中心 `vec2`、每格伪随机值 `float`），在 GPU 里算距离与啃除。**禁止 CPU 每隔一段重建网格**（六万五千格重建会卡）。CPU 只负责建网格时把这两个属性写进去。
- **重叠区让真方块稳赢**：带内远景整体下压 **0.15 格**（在顶点着色器里 `y -= 0.15 * p(d)`），同高度处真方块永远在深度上赢、不闪；没真方块的地方远景顶上、不漏空。
- **远景层彻底不按区块剔除**（`FarTerrainClient.updateCulling` 里那条 `!hasChunk` 也去掉），永远画满整盘；可见度只按距离算。
- **远景自己内部的细层/粗层交界走同一套判定**（同一个带、同一个伪随机值口径）。
- **啃不啃只看距离，不看投影**——正交相机上线时这里不用改。

## 4. 删掉什么

- `far/FarTerrainMap.buildNodes` 里「取四列地表 y 平均」的整段逻辑（javadoc 原文「所以网格面是斜的而不是台阶」）。
- `far/FarTerrainMap.shadeNodes` 里按法线算明暗的整段（`float factor = 0.62f + 0.48f * diff;`）。
- `far/FarRegionMesh` 里「地形四边形：每格一个，顶点高度取节点高度」那套。
- `FarTerrainMap` 的 `float[] nodeHeights` / `int[] nodeColors` 节点数组结构，改成体素结构（新增 `far/VoxelTerrainMap` 或就地重写）。

保留：`FarGeometry` 的顶点/颜色/索引布局（`quadVerts` 四顶点 + `buildIndices` 六下标、被剔除留 0）、`FarRegionMesh.REGION_BLOCKS = 256` 的分区上传、`MeshUploader`/`VanillaMeshUploader`、`FarTerrainInbox`/`SandboxHeightmapAssembly` 的分片传输。

## 5. 交付拆分

### 交付 A（本工单，现在就能派）：地形体素 + 树 + 渲染层修正

不碰 `net/`、`sim/`、`client/ui/`，与 M4 分支零冲突（唯一碰点是 `client/FarTerrainClient.java`，M4 那边只加了 heightmap 访问器，解起来是加法）。

内容 = §3.1–3.10（房子除外）+ §2 全部 + §4。

> 追加需求（2026-12-05 加，见 [ADR 0008](../docs/adr/0008-ocean-and-lod-seam.md)）：§3.9 盘外海取代黑虚空、§3.10 接缝毛边过渡。这两条改的是同一批文件（`FarTerrainMap` / `VoxelSurface` / `VoxelMeshBuilder` / `FarTerrainClient` / 新增远景着色器），所以并进本单，不另开单。

### 交付 B（等 M4 合入 master 再派）：房子、城墙、塔楼进体素

M4 的 `net/SimSnapshot.CityInfo(int id, int polityId, String name, int x, int z, int population, int food, int troops, int happiness, int tech, int tier, int walls, int territoryRadius)` 有 population/food/tier，**但没有 `seed`**，而客户端要复现房子必须调 `CityLayout.plan(seed, cityId, cityX, cityZ, tier, population, food, boardSize, seaLevel, terrain)`。

交付 B 要做：

1. `SimSnapshot` 加 `long seed`，`SimSnapshot.VERSION` 2 → 3。
2. 客户端实现 `CityLayout.TerrainHeight`：
   ```java
   final class HeightmapTerrain implements CityLayout.TerrainHeight {
       // 口径必须和服务端 CityBuilder.CachedTerrain 完全一致：
       //   棋盘外 → seaLevel
       //   clamp 到 [CityLayout.MIN_Y, CityLayout.MAX_Y - 1]
       //   surfaceY(x, z) = topSolidAt + 1
   }
   ```
3. 客户端按 `(cityId, Plan.fingerprint)` 缓存 `CityLayout.Plan`，只在 fingerprint 变时重算；把 `Plan.houses`（`record House(int index, int minX, int minZ, int size, int floorY, int doorX, int doorZ, Direction doorFacing)`）与 `Plan.rings`（`record WallRing(int radius, int height, int baseY, int gates, int towers)`）转成体素盒子。
4. 房子 = 边长 3–15 格、2–3 层的盒子，屋顶比墙浅一档；城墙 = 按 ring 的半径画一圈高 `ring.height` 的墙体，塔楼加高 3 格。
5. 颜色仍是 §3.8 的「基色 × f」，不许引新基色。

门禁见 §7.2。

## 6. 门禁（交付 A，G25–G35）

| 编号 | 名称 | 判据 |
|---|---|---|
| G25 | 平滑斜面已删 | `grep -rn "nodeHeights\|shadeNodes" src/main/java/com/yumo233/worldbox/far/` 无命中；`grep -rn "0.62f + 0.48f" src/` 无命中 |
| G26 | 平顶体素数正确 | GameTest 断言：平顶四边形数 == 采样格总数；侧壁数在 [0.2, 0.8]×平顶数；同一格不会出现 6 个面全画 |
| G27 | 只画看得见的侧壁 | GameTest：取一块平地中间的格 → 0 个侧壁；取一格比四邻都高的 → 4 个侧壁；一格只比 +X 邻高 → 恰好 1 个侧壁且法线朝 +X |
| G28 | 颜色通道合法 | 单测遍历所有顶点色：`f = len(color) / len(最近基色)`，断言 `0.62 ≤ f ≤ 1.61` 且 `|color × 1/len - 基色 × 1/len(基色)| < 0.02`（方向一致） |
| G29 | 三级粒度 | `/worldbox far lod` 打印当前 V 与 bpp；高度 700 / 400 / 200 / 50 各一次，断言 V = 8/4/2/1；连续两帧 V 不同不切换（滞回生效） |
| G30 | 细层+粗层无缝 | 单测：细层覆盖区外的粗层顶面高度 ≥ 细层边界格高度；细层覆盖区内粗层不生成四边形 |
| G31 | 不受视距影响 | `getEffectiveRenderDistance` 设 4 与 12，同机位各截一张；远景可见范围一致，两图差 > 12 的像素 < 8%；`/worldbox far info` 打印实际 far 值（视距 4 时也必须 ≥ 2048） |
| G32 | 无空气透视 | 沙盘维度内画远景期间 `RenderSystem.getShaderFogStart()` 返回 1.0E7F（调试打印）；两张截图远处与近处同一地物的平均亮度差 < 8% |
| G33 | 确定性 | 同高度图连建两次，顶点缓冲逐字节相同（`Arrays.equals`） |
| G34 | 性能与预算 | 报告写数字：1024 盘 V=4 的四边形/顶点数、建网格 ms、每帧 `drawMeshes` ms；顶点数 ≤ 100 万 |
| G35 | 不回退 | G1–G24 全绿（M1 8 条 GameTest + M2 8 条单测 + M3 15 条 GameTest + Ink 像素风）；`./gradlew build` 出 jar，`META-INF/jarjar/` 计数 0 |
| G36 | 盘外是海 | 单测/GameTest：`voidPlane` 已不存在（源码里 grep 不到 `VOID_COLOR` / `buildVoidPlane`）；海面顶点 y 全等于 `seaLevel - 0.5`，颜色全为 `VoxelBaseColors.WATER`；湖面仍为 `seaLevel - 0.125` 且同色 |
| G37 | 海跟着相机 | 把相机 x/z 各平移 10000 格，海面平面中心始终等于相机水平位置（误差 < 1 格）；从任何机位截图里海都盖到画面边缘，看不到海的边 |
| G38 | 接缝是毛边不是刀切 | 截图 `lod-seam-1.png`（贴视距线平视）、`lod-seam-2.png`（斜俯近视距线）、`lod-seam-3.png`（视距 4 对照）：过渡带内远景呈随机麻点、逐级稀疏，**没有 ≥ 8 像素的直线硬边**；来回移动相机 20 秒同一格啃不啃不翻转（调试打印计数为 0） |
| G39 | 过渡带实心不漏风 | 视距 8，相机沿直线快速飞过过渡带，录 10 秒截图序列：**任何一帧都没有透出天空的洞**（每帧像素采样，天空色在过渡带区域的占比 = 0） |

截图（人工看，但必须交）：`docs/debug_shots/` 下

- `voxel-far-1.png` 远景俯瞰（能看到台阶纹理、圆盘不再光滑）
- `voxel-far-2.png` 中景过渡（远景体素 ↔ 真方块接缝处）
- `voxel-far-3.png` 贴地近景（V=1，台阶一格一格清楚）
- `voxel-far-4.png` 视距 4 的俯瞰（对照 G31）
- `voxel-far-5.png` 树与地形（森林格上的体素树冠）
- `ocean-1.png` 高空俯瞰：棋盘外是海，看不到海的边（对照 G36/G37）
- `ocean-2.png` 低空斜看岛的侧壁插进海里
- `lod-seam-1.png` / `lod-seam-2.png` / `lod-seam-3.png` 接缝毛边三张（对照 G38/G39）

## 7. 验证方式（工人必须照做）

1. 机器能判的全部先跑：`./gradlew test --rerun-tasks`、`./gradlew runGameTestServer`，两种沙盘尺寸（`run/config/worldbox-common.toml` 的 `size` 分别 512、1024）都要绿 —— M3-10 立过的规矩。
2. 截图走 `bin/mcgate.cmd acquire --holder voxel-far --kind visual --hold 20`，`release --kind visual` 放回；10 分钟拿不到槽就在报告里标「未做，卡在机器窗口槽位」。
3. 等世界加载要轮询（每 2 秒查维度非 null 且中心区块 `hasChunk`，最多 180 秒），不要固定 sleep。
4. **交接前必须 `worker_done`**，报告 ≤ 80 行，截图只写路径不要贴图。
5. 工具输出压到 50 行内，不要重读整个工单文件。

## 8. 已知不能自动验的

- 「台阶看着像不像沙盘」—— 主人看截图定。
- 体素树冠的形状好不好看。
- V 切换时的观感是否有跳变（滞回只能防抖，不能保证观感）。
