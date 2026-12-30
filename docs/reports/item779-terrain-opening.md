# 779 下沉交接的真实开口

**缺口留在下沉专项。** 已到达的开口和待到达的地形可以给远景交接提供完全相同的输入。区块缓存能查出所在区块是否有数据，现成的区段编译状态也只能说明曾经有过构建结果。交接缺少与当前世界、地形更新和本帧覆盖对应的开口标记。着色器对照补丁仅供离屏诊断，随外部附证保存。

## 基线与复现

核验基线为 `3f14ee45e740c125957bd61e110c85e0d7d384c9`。离屏基准 `fd6598643bec78f98ed88ba5685bc3366b731b88` 早于核验基线七个提交。基准清单中的 34 份文件逐一核对 SHA-256、两端 Git blob 和换行统一后的工作树内容，全部一致。高度图发送与更新按 `3f14ee45` 的实际代码核对。

外部附证包含同级的 `depth758/`（原始资料）和 `opening758/`（复跑与诊断）。以下脚本、数表、图像和诊断补丁均在附证中，复现时将 `EVIDENCE_ROOT` 设为这两个目录的父目录。

从核验基线 `3f14ee45` 的仓库根目录运行以下命令。脚本要求 34 份源码与基准一致，复制原始材料，依次在自己的 `replay/` 内执行 `python -B verify.py`、`python -B cave.py`、`python -B opening_probe.py`。依赖为 Windows WGL、Python 3.12.10、NumPy 2.5.5 和 Pillow 13.0.0。本次 WGL 为 Intel UHD 770，OpenGL 4.6.0，驱动 32.0.101.5972。

```bash
python -B "$EVIDENCE_ROOT/opening758/reproduce.py"
```

复跑的 `cave.csv`、`backface.csv`、`flags.csv`、`sequence.csv` 和 `coverage.csv` 均与原表逐字节相同。新增脚本逐像素比对 `empty`、`open`、`bottom` 的输入和未改着色器输出，包括 RGBA 与 D32F。各路径的原始帧在 `replay/frames/`，原始数组在 `replay/samples/`。

## 最小反例与像素对照

同机位 640×360，过渡进度为 0，原用例的旧地表在 y=71，开口列为 x=499–507、z=516–525，低处实面在 y=65。原基准选出旧地表覆盖范围内的 7,703 个开口像素。直画和固定 ×4 画布使用同一个输入与选区。近景自动倍率在该端点为 ×1。

| 输入 | 开口选区中深度为 1 | 开口选区中已有实面深度 | 旧地表像素，直画 / ×4 | 给定开口标记后，直画 / ×4 |
| --- | ---: | ---: | ---: | ---: |
| `empty`，近景缺席 | 7,703 | 0 | 7,703 / 7,703 | 7,703 / 7,703 |
| `partial`，只缺包含开口的区块 (31, 32) | 7,703 | 0 | 7,703 / 7,703 | 7,703 / 7,703 |
| `open`，已知开口，无后景 | 7,703 | 0 | 7,703 / 7,703 | 0 / 0 |
| `pending_floor`，后方实面待上传 | 7,703 | 0 | 7,703 / 7,703 | 7,703 / 7,703 |
| `bottom`，低处实面已提交 | 3,003 | 4,700 | 3,003 / 3,003 | 0 / 0 |

`empty` 和 `open` 在这 7,703 个像素里 RGBA 与深度逐值相同。`pending_floor` 与 `open` 的整帧输入及未改输出逐值相同，构造时分别为同一组已画几何指定后方实面待上传和已知开口两种状态。两条路径中 `bottom` 的 4,700 个实面像素均保留原色和原深度。例点 (237,195) 的低处地板深度是 0.9985632300，缺席时直画的旧地表深度是 0.9982234240。实面仍保留，尽管它在旧地表后面。

诊断补丁在 `far_voxel` 直画和 `sandbox_post` 地形合成的交接判断处各加一个条件，屏幕像素已有明确开口标记时丢弃旧地表。掩码由离屏已知几何和原用例选区构造，在 `open` 与 `bottom` 开启，在缺块和待上传分支关闭。选区以外的 RGBA 和深度零差异。复跑 `empty → partial → open → pending_floor → bottom → partial_again → unload → next_level_same_xy` 时，撤回标记后的补地逐像素回到相同的缺块输入结果。卸载和新世界在实验里由外部关闭标记模拟，生产触发依据见下节。

下表列出外部附证 `opening758/` 内的相对位置。

| 材料 | 附证内位置 |
| --- | --- |
| 原数表副本与对照数表 | `reference/cave.csv`、`reference/backface.csv`、`comparison/opening_comparison.csv`、`comparison/opening_points.csv` |
| 主帧前后与原始数组 | `comparison/{empty,open,bottom}_{direct,x4}_{before,known}.png`、`comparison/{empty,open,bottom}_{direct,x4}.npz`、`comparison/{empty,open,bottom}_input.png` |
| 开口特写 | `comparison/opening_detail.png`。从上到下是 `empty`、`open`、`bottom`。从左到右是近景输入、直画原样、直画给定标记、×4 原样、×4 给定标记。原图裁剪框 `[177,133,297,257)`，最近邻放大两倍 |
| 背面特写 | `comparison/underside_detail.png`。从上到下进度为 0、0.25、0.5，从左到右为直画、×4。原图裁剪框 `[150,85,490,305)` |
| 补丁 | `comparison/diagnostic-only.patch` 为离屏 GLSL 对照。`report-commit.patch` 对应原始报告 `201b0833` |

## 核验基线的生产取数、更新和释放

- **实际交接。** `FarTerrainRenderer` 从 `AFTER_ENTITIES` 进像素或直画入口，当时原版不透明方块层已过，半透明层在后。顶点着色器以距离、固定格子散列和视角权重标记交接面。直画只从独立的主深度副本读取，交接面在已有深度时丢弃。画布在 alpha 写交接位，合成对交接像素输出深度 1，用 `LEQUAL` 保护已写深度。两者均可在深度仍为 1 时补地。该处缺少区块和区段就绪输入。稳定俯瞰并有当前世界远景网格时，`LevelRendererMixin` 才主动跳过原版地形层。 [渲染入口](../../src/main/java/com/yumo233/worldbox/client/FarTerrainRenderer.java) · [直画](../../src/main/java/com/yumo233/worldbox/client/FarTerrainClient.java) · [顶点标记](../../src/main/resources/assets/worldbox/shaders/core/far_voxel.vsh) · [画布合成](../../src/main/resources/assets/worldbox/shaders/core/sandbox_post.fsh) · [地形层控制](../../src/main/java/com/yumo233/worldbox/mixin/LevelRendererMixin.java)
- **到达与部分到达。** `getChunkNow` 或 `getChunk(FULL, false)` 能用真实缓存条目区分整块未到与已有本地块数据。默认区块读取允许返回 `EmptyLevelChunk`，编译区域里的占位块可读成空气。整区块包一次读取所有纵向区段，光照启用、邻接区块到达、网格编译上传各有阶段。靠近相机时 `hasAllNeighbors` 直接通过，之外只查四个横向相邻区块。即使开口所在列有数据，斜视射线还可穿过其他区段或区块。已编译的区段还要进入可见列表，并在相关渲染层有网格才能画到当帧。源码见本机 NeoForge 21.1.268 缓存的 `ClientChunkCache.java:61–81,103–128`、`LevelChunk.java:489–503`、`RenderChunk.java:31–43,67–69`、`ClientPacketListener.java:747–759,804–814`、`SectionRenderDispatcher.java:323–336` 与 `LevelRenderer.java:1312–1338`。
- **方块更新。** 单方块和批量方块包提交本地状态，渲染失效按区段及邻边处理。区段进入异步重建队列时 `setNotDirty` 就会执行，旧 `compiled` 仍可保留，上传结束才替换。`isSectionCompiled` 对任何已有编译结果返回真，`EMPTY` 也会通过。于是 A 的空区段已经正确编译，B 在同一空区段收到新增低处实面的更新并排队。两者都可同时有 `FULL`、`isSectionCompiled=true`、`dirty=false` 及清屏深度。只读这些信号会给真实开口和待上传后景同一个答案。依据为 `ClientPacketListener.java:741–759,846–849`、`ClientLevel.java:672–682`、`LevelRenderer.java:1972–2008,2500–2508,3643–3647`、`SectionRenderDispatcher.java:386–395,545–589`。
- **Sodium 0.8.13。** 已缓存 NeoForge 发行包的内部 JAR 中，`LevelRendererMixin.isSectionCompiled` 调用 `SodiumWorldRenderer.isSectionReady`，再到 `RenderSectionManager.isSectionBuilt` 和 `RenderSection.built`。空区段可安装 `BuiltSectionInfo.EMPTY`。`scheduleRebuild` 作废克隆区段缓存并排队，查询使用的仍是 `built`。区块移除经 `onChunkRemoved` 逐纵区段删除，换 `ClientLevel` 走 `unloadLevel` 并销毁旧 `RenderSectionManager`。复查时将本机 Gradle 缓存中 `maven.modrinth/sodium` 的实际目录作为参数传给外部附证 `opening758/inspect_sodium.py`。
- **远景更新。** 服务端高度图用生成器地面高度加受管理的雕塑、城市地坪等覆盖。客户端接收完整高度图后后台解包和重建，在完成时才替换已上传网格。方块更新、近景区段上传和远景更新缺少共享的版本凭证。高度图每列一个表面高度，粗格还取足迹里的最高点。原用例的无后景模型也省略了棋盘生成器向下填实的几何，7,703 只描述受控取景。 [高度图发送](../../src/main/java/com/yumo233/worldbox/far/SandboxHeightmapSender.java) · [雕塑更新](../../src/main/java/com/yumo233/worldbox/god/SculptService.java) · [客户端发布](../../src/main/java/com/yumo233/worldbox/client/FarTerrainClient.java) · [远景格取高](../../src/main/java/com/yumo233/worldbox/far/VoxelSurface.java) · [棋盘生成](../../src/main/java/com/yumo233/worldbox/worldgen/SandboxChunkGenerator.java)
- **卸载与切局。** 处理忘记区块包时 `ClientChunkCache.drop` 先发卸载事件再清槽，包处理随后排队撤光照。槽被别的区块替换、存储窗口移动及视距改变也会改变有效性，单靠事件累计区块坐标会留下失效窗口。原版区段槽移动时 `reset` 取消任务并把编译状态设回 `UNCOMPILED`，释放缓冲循同一路径。换局或退出时 `Minecraft` 发布旧 `ClientLevel` 的卸载事件，`LevelRenderer.setLevel/allChanged` 释放视区并重建或处置调度器。项目的卸载回调会清待收完整图、解除解包与构建任务引用、释放远景网格及深度副本，同时销毁画布，兜底绑定按 `ClientLevel` 对象比较。源位置见 `ClientPacketListener.java:818–839`、`ClientChunkCache.java:61–81,136–160,197–219`、`SectionRenderDispatcher.java:347–379`、`Minecraft.java:2125–2129,2170–2190` 和 `LevelRenderer.java:683–747`。 [客户端卸载订阅](../../src/main/java/com/yumo233/worldbox/client/ViewStateClient.java) · [远景绑定](../../src/main/java/com/yumo233/worldbox/client/FarTerrainClient.java) · [远景释放](../../src/main/java/com/yumo233/worldbox/client/FarTerrainClient.java) · [画布释放](../../src/main/java/com/yumo233/worldbox/client/pixel/SandboxPixelRenderer.java)
- **背面。** 两条远景路径使用 `RenderType.debugQuads()`，精确版本的 `DEBUG_QUADS` 设置 `NO_CULL`，对应 `CullStateShard` 绘制前关闭硬件剔除、清理时开启。画布合成本身也显式关闭和恢复剔除。让交接地表背面消失的是 `far_voxel.fsh` 的 `handoff && !gl_FrontFacing`。原样复跑中，进度 0 从下方看两条路径均为 0 个旧地表像素，从上方分别为 156,070 和 156,272。下方进度 0.25 时分别有 42,581 和 42,704 个，进度 0.5 为 85,997 和 85,968 个，来自尚未标成交接的面。WGL 同样关闭了硬件背面剔除。依赖源码定位于 `RenderType.java:656–667`、`RenderStateShard.java:409–419`。 [远景绘制状态](../../src/main/java/com/yumo233/worldbox/client/FarTerrainClient.java) · [背面判断](../../src/main/resources/assets/worldbox/shaders/core/far_voxel.fsh) · [合成状态](../../src/main/java/com/yumo233/worldbox/client/pixel/SandboxPixelRenderer.java)

## 可行改法与验收边界

| 方案 | 能解决的范围与成本 |
| --- | --- |
| 给交接输入明确的开口标记 | 优先验证能定位的旧地表撤除。只为受影响格及依赖邻区维护数据，将当前 `ClientLevel`、本地方块更新轮次、真实网格上传轮次和对应旧远景网格绑定。在变更、区块掉出缓存、区段重用或世界切换时把相关标记恢复为未知，拒绝发布过期结果。直画和 ×4 合成消费同一个主画面坐标系的开口标记，采样仅影响交接片元。倾斜视线下确认后方覆盖仍要考虑邻区和下层。成本是需要原版和 Sodium 的发布边界接线。离屏诊断只验证消费端。 |
| 利用已有高度图重发更新远景 | 能缩短已登记地形编辑留下旧表面的时间，适合能表达成单列顶高变化的场景。仍要支持近景未到时的补地。单列高度图无法表达洞内多层、横向开口和本帧缺席的后景，且现有重发与实际近景上传各自完成。 |

专项下一步先确定可被事件定位的开口及其依赖区段，证明标记能随更新、卸载和换局失效，再接两条交接路径。测试应同时覆盖缺块、邻块未到或当前结果未上传、真实空洞、低处实面、背面与同坐标换局。深度、距离、固定计时、`FULL` 或 `isSectionCompiled` 单独使用都无法满足这个条件。离屏对比在 WGL 中读回像素。候选方案只在局部变更与近景提交时更新标记，由 GPU 在绘制时采样，按此设计可以避开生产路径的同步读回、全图扫描、主线程等待以及扩展网络和存档。

范围止于离屏几何和本机依赖的静态追踪。真实游戏中的无后景开口、实际事件顺序及 Sodium/Iris 当帧画面尚待验证。两条路径的其他深度和水面问题归相邻分工。若后续有 JVM 名额，Windows PowerShell 在依赖已缓存的独立工作区可运行以下两个现有回归，预期检查交接着色器接线和过渡反转。它们无法代验新标记的失效，后者需随专项实现加入定向用例。

```powershell
.\gradlew.bat --offline --no-daemon test --tests com.yumo233.worldbox.client.pixel.PixelPostFxWiringTest.terrainLightAndDepthBelongToTheTerrainPass --tests com.yumo233.worldbox.client.ViewStateTest.handoffFollowsDescentAndReversalWithoutInterpolatingTheOffSentinel
```

离线依赖为 JDK 21、已缓存的 Gradle 9.2.1 包、ModDevGradle 2.0.149、NeoForge 21.1.268 / Minecraft 1.21.1、JUnit Jupiter 5.10.2、项目 Gradle 依赖缓存、本地 `com.yumo233:yumoai:1.2.0`、`com.sighs:ApricityUI-neoforge-1.21.1:1.3.2` 及现有 `libs/archigenx-1.7.0-release-mc1.21.1-neoforge-stripped.jar`。本轮未运行 JVM 或游戏。
