# WORLD FAR VOXEL v2 交活报告

分支 `YuMo/feat-voxel-distant-view`（worktree `sole`）。把原来的平滑斜面远景网格换成体素台阶，
并按追加需求做了「盘外是海」与「接缝毛边」。树与建筑不在本单（ADR 0010 改成像素精灵层）。

## 一、交付范围

- §2 远裁剪面 / 关雾 / 去掉视距剔除
- §3.1–3.8 地形体素 + 水面（§3.6 树已移出本单）
- §3.9 盘外海（取代黑虚空）
- §3.10 接缝毛边（GPU 里啃格 + 下压）
- §4 删平滑斜面
- 门禁 G25–G39 + 九张截图

## 二、新增文件（`src/main/java/com/yumo233/worldbox/`）

- `far/VoxelStyle.java`：面光三档（顶 1.00 / ±Z 0.82 / ±X 0.70）× 太阳因子 [0.88, 1.12]，
  把 f 夹在 [0.62, 1.61]；`color()` 用「长度比回验 + 最亮通道 ±2 微调」保证整数量化后仍在射线上。
- `far/VoxelBaseColors.java`：6 个地形基色的原版地图取色常量（CLAY / SAND / GRASS / PLANT / STONE / ICE）+ 水色。
- `far/VoxelLod.java`：`byCameraHeight`（600/300/100 三档）+ `blocksPerPixel` 取大者，10 帧滞回。
- `far/VoxelSurface.java`：细层窗口（V=1 周边 256、V=2 周边 512、V≥4 全盘）+ 固定 8 格粗层兜底。
- `far/VoxelTerrainMap.java`：台阶顶面 / 侧壁 / 水面 / 细层边界侧裙 / 岩壁 / 底锥，全部逐格生成。
- `far/VoxelMeshBuilder.java`：按 256 区域分桶累加四边形，顺带写每顶点的格心与伪随机值。
- `far/OceanPlane.java`：一张 8192×8192 的四边形，y = `seaLevel - 0.5`，纯色水，建在原点由客户端每帧平移到相机脚下。
- `far/SeamMask.java`：`radiusInBlocks(视距)`、`progress()`、`cellHash()`（splitmix64，确定性）、`eaten()`、`culled()`。
- `far/SeamStability.java`：接缝稳定性探针，按「同一格有没有从啃变不啃再变啃」计数翻转。
- `far/FarDebugStats.java`：`/worldbox far lod|info` 的跨线程数据源。
- `client/FarVoxelFormat.java`：自定义 `VertexFormat`（Position / Color / CellCenter / CellHash，28 字节）。
- `client/FarVoxelShaders.java` + `shaders/core/far_voxel.{vsh,fsh,json}`：远景专用着色器。
- `gametest/VoxelBaseColorGameTest.java`：活体比对基色常量与原版 `MapColor`。
- `src/test/java/.../far/VoxelFarTest.java`：13 条单测。

## 三、改了哪些现有文件

- `far/FarGeometry.java`：加 `cellCenters` / `cellHashes` 两个可选数组与 `hasCells()`。
- `far/FarRegionMesh.java`、`far/FarTerrainMap.java`、`far/FarTerrainRasterizer.java`：跟进新构造与「虚空 → 海面」。
- `far/VoxelTerrainMap` 里删掉的：`buildNodes` 四列平均、`shadeNodes` 法线明暗、`buildVoidPlane`、树相关整段。
- `client/FarTerrainClient.java`：远裁剪面换成 `max(2048, size*1.6+512)` 并用 `m11()` 反解 fovY；
  删掉按区块剔除的 `updateCulling`；每帧按相机位置平移海面；整套 draw 走自定义着色器（拿不到就退回原版）。
- `client/VanillaMeshUploader.java`：顶点从 16 字节改成 28 字节，多写格心与伪随机值。
- `client/pixel/SandboxPixelLook.java` + `shaders/core/sandbox_post.{fsh,json}`：地形基色 6 → 7（多一个「海」），
  海不进球调色板，走 `SeaLight` / `SeaDark` 两档蓝 + 同一套 bayer 阈值抖动。
- `command/WorldBoxCommands.java`：加 `/worldbox far lod`、`/worldbox far info`。
- `gametest/FarMeshGameTest.java`、`gametest/SandboxGameTest.java`：断言改成体素口径。

## 四、实测数据

- `./gradlew test --rerun-tasks`：21 条全绿（`VoxelFarTest` 13 + `SandboxSimTest` 8）。
- `./gradlew runGameTestServer`：1024² 与 512² 都 `All 16 required tests passed :)`。
  - 1024 盘 V=4：16 区域，132536 四边形（平顶 65536 / 侧壁 61232 / 水面 4206），530144 顶点，57 ms，10 MB。
  - 512 盘 V=4：4 区域，35716 四边形（16384 / 15601 / 2937），142864 顶点，42 ms，2 MB。
- 真机 1024 盘：`/worldbox far info` → 远裁剪面 2150 格，135237 四边形，540948 顶点，
  建网格 74 ms，每帧绘制 0.056 ms，10.8 MB，雾起 10000000，接缝翻转 0 次。
- 视距 4 vs 12 同机位：差 >12 的像素 **0 / 409920 = 0.00%**。
- 构建：`worldbox-1.0.0.jar` 269263 字节，`META-INF/jarjar/` 计数 0。

## 五、与工单字面的一处偏差（需要知道）

工单 §3.10 写「`p(d) > hashValue` 的格被啃掉」「`y -= 0.15 * p(d)`」。照字面实现后实机俯瞰时整盘被啃光只剩海
（相机离盘心 700+ 格，全盘 `d > 视距线`，`p` 全为 1）。ADR 0008 的目标描述是「啃掉的地方露出真方块地面、
视距线外不漏风」，两者方向相反。

实现取的是目标：`eat = 1 - p`，相机脚下全让给真方块，越往外啃得越少，视距线外一个不啃，
下压同步改成 `y -= 0.15 * eat`。单测、稳定性探针、G38/G39 都按这个方向判。

## 六、截图（都在 `docs/debug_shots/`，该目录 gitignore）

- `voxel-far-1.png` 远景俯瞰（RD=8，机位 512/560/1250）
- `voxel-far-2.png` 中景过渡（512/130/900）
- `voxel-far-3.png` 贴地近景 V=1（512/92/470）
- `voxel-far-4.png` 视距 4 俯瞰（同一机位）
- `ocean-1.png` 高空俯瞰，海铺到画面四边
- `ocean-2.png` 低空斜看岛侧壁插进海里
- `lod-seam-1.png` 贴视距线平视（RD=8）
- `lod-seam-2.png` 斜俯近视距线
- `lod-seam-3.png` 视距 4 对照

## 七、还剩什么

- §5 交付 B（房子 / 城墙 / 塔楼）没做：按 ADR 0010 已作废，改到像素精灵层那张单。
- `voxel-far-5.png`（树与地形）不需要了，树移出本单。
- 台阶观感、麻点接缝手感、V 切换是否突兀，只能人眼看，已写进 `GATES.md` 的「只能人工看的」。