# 沙盘与 3D 之间改成「视角状态机」（交付 B）

状态：等交付 A 合入 master 后派工
日期：2026-12-05
上游：主人「这个都到 3D 视角了地面上还有不干净的沙盘渲染……我感觉那个沙盘到 3D 的中间过渡应该改成一个时间性过渡加防抖，而不是距离过渡」
相关：[ADR 0009](../docs/adr/0009-view-state-machine.md)（**开工前先读这篇**）、[ADR 0008](../docs/adr/0008-ocean-and-lod-seam.md)、交付 A 工单 `specs/worldbox-voxel-far.md`

## 0. 一句话

把「按相机高度、屏幕 bpp、区块加载表连续算」的渲染档位，换成**俯瞰段 / 近景段两个状态的锁存 + 停留时间 + 渐变**：俯瞰段藏真方块、远景铺满整盘；近景段真方块全画、远景只在视距外出现；城市地坪进远景高度图（建筑与树走 ADR 0010 的像素精灵层，不进高度图）。

## 1. 要修的红圈（背景）

实机截图：相机已到 3D 视角，城市地面里还有方块状、深绿发亮的低分辨率沙盘斑块。查实是三层原因叠加：

1. 远景永远画满整盘，只靠「真方块区块加载了就整块让位」躲；
2. `FarTerrainClient.updateCulling` 只在相机跨区块时跑，慢飞/悬停时让位漏跑；
3. 补刀那一刻远景顶面与真方块顶面同高共面，像素层按像素块比深度，赢的那格把整块渍成低分辨率绿。

修法：让位不再看区块表，改由「距离 + 每格 hash 麻点」在 GPU 里算（交付 A 已实现 `SeamMask` + `far_voxel.vsh`），并把整条链改成状态驱动。**不要再引入任何 `hasChunk` 式的整块剔除。**

## 2. 视角状态机

### 2.1 判定

- 信号：相机相对海平面的高度。`SandboxParams.SEA_LEVEL = 66`。
- 候选**俯瞰段**：`cameraY > seaLevel + 120`；候选**近景段**：`cameraY < seaLevel + 80`；
  80–120 之间是缓冲带，保持当前状态。
- **停留**：候选条件连续成立 **400 ms** 才切状态。
- **渐变**：切换用 **300 ms** 的进度插值（0 = 近景段，1 = 俯瞰段）。
- **反向**：渐变中途条件翻回去，从**当前进度**往回走，不跳回起点；停留计时清零。
- 初始状态：进世界时按当前相机高度直接定，不播渐变。
- 预留给正交相机（Item 64）：状态判定收在一个纯 Java 类里，信号输入做成参数，以后把「投影模式」加进去，不改判定层。

实现建议：新建 `client/ViewState.java`（纯 Java，不引用 `net.minecraft` 之外的渲染类），
每帧 `update(cameraY, nowMillis)`，输出 `state()`、`progress()`、`transitioning()`。
阈值、停留、渐变时长都写成常量，允许系统属性覆盖（方便调试与门禁）。

### 2.2 一个进度值驱动所有

| 子系统 | 近景段（progress=0） | 俯瞰段（progress=1） |
|---|---|---|
| 像素风 scale | 1 | 4 |
| 像素风量化强度 | 0 | 1 |
| 远景 LOD | V=1（512×512 细层窗口） | V=4（全盘细层） |
| 接缝（啃格 + 下压） | 开 | 关 |
| 真方块地形层 | 画 | 不画 |

表中各值都从同一个 `progress` 派生，不许各自计时。可选的远景高度视差也用该进度判定：`progress > 0.5` 时才使用设置的强度，`progress <= 0.5` 时为 0，不随进度插值。

### 2.3 过渡期两层的先后（真方块层只能开关，不能半透明）

- **俯瞰→近景（往下飞）**：真方块层**立刻**全画出来，远景同时开始渐隐；渐变结束时远景已完全让位。
- **近景→俯瞰（往上飞）**：远景先淡入盖满整盘，**淡入完成后**才关真方块层。
- 等价判据：真方块层只在「完全处于俯瞰段（progress==1 且没有在渐变）」时隐藏。

### 2.4 换网格不黑屏

LOD 变化时：后台线程建新网格，旧网格继续照画；新网格建好后在主线程换 handle，换的瞬间由 300 ms 渐变盖过去。**不许在换网格时清空画面或丢掉远景。**

### 2.5 LOD 细则

- **近景段**：V=1，细层窗口 512×512，窗口原点按 **128 格步长**对齐并跟随相机（飞过 128 格才需要重建一次），窗口外一律 V=8 粗层。
- **俯瞰段**：V=4，细层铺满整盘（细层窗口 = 整盘）。
- 删除 `VoxelLod.byCameraHeight` 与 `VoxelLod.byBlocksPerPixel` 两条距离判据；`VoxelLod.choose` 改成直接接收状态给的格宽。滞回机制可以保留用于「窗口漂移」，但不再用于高度/bpp 判档。
- `FarTerrainClient.updateLod` 改成从 `ViewState` 取目标格宽。

## 3. 俯瞰段藏真方块（项目第一个 mixin）

- 目标方法：`net.minecraft.client.renderer.LevelRenderer#renderSectionLayer(RenderType, double, double, double, Matrix4f, Matrix4f)`（1.21.1 / NeoForge 21.1.268，`LevelRenderer.java:1280`）。
- 用 `@Inject(method = "renderSectionLayer", at = @At("HEAD"), cancellable = true)`，俯瞰段（`ViewState.hideRealBlocks()`）直接 `ci.cancel()`。
- **不许用 `@Overwrite`**：Sodium 0.8.13 已经 `@Overwrite` 了同一个方法（`net.caffeinemc.mods.sodium.mixin.core.render.world.LevelRendererMixin`），两个 Overwrite 会打架。用 `@Inject` 并且把 mixin 优先级调到**晚于** Sodium 应用（Sodium 默认 1000；先试 1500，**实机同时验证装 Sodium 与不装 Sodium 两种情况**，以实际生效为准）。
- 范围：**只藏地形方块层**（solid / cutoutMipped / cutout / translucent / tripwire）。实体、方块实体（箱子、告示牌等）、天气、粒子照常。
- 需要新建：
  - `src/main/resources/worldbox.mixins.json`（`package: com.yumo233.worldbox.mixin`，`compatibilityLevel: JAVA_21`，`minVersion: 0.8`，`refmap: worldbox.refmap.json`）
  - `src/main/java/com/yumo233/worldbox/mixin/LevelRendererMixin.java`
  - `src/main/templates/META-INF/neoforge.mods.toml` 里被注释的 `[[mixins]] config="${mod_id}.mixins.json"` 打开（注意模板变量替换）
  - 如 `build.gradle` 需要 mixin 配置（ModDevGradle 2.0.149 自带支持），按需补。
- mixin 里读的客户端状态必须是一个静态、无 MC 依赖的布尔/枚举（由 `ViewState` 每帧写），不要在 mixin 里做重活。

## 4. 接缝：只留撒麻点，只在近景段

- 远景**不查区块加载表、永远画满整盘**。`FarTerrainClient.updateCulling` 若还在，删掉；`FarTerrainMap.updateVisibility` / `FarRegionMesh.updateVisibility` 只在 GameTest 与旧 API 里保留，不许接回渲染路径。
- 啃格方向保持交付 A 的实现：`eat = 1 - p`，视距 60% 以内整片啃光（露出真方块），60%→100% 按每格固定 hash 越往外保留越多，视距线外全保留。
- 带内下压 `SeamMask.SINK_DEPTH = 0.15` 格，让同高度真方块在深度上稳赢。
- **俯瞰段关闭接缝**：`far_voxel.vsh` 的 `SeamStart` 传一个极大负值（使 `p` 恒为 1、`eat` 恒为 0），`SinkDepth` 传 0；近景段恢复 `SeamMask.fadeStart(radius)` / `SeamMask.SINK_DEPTH`。
- 接缝开关也跟 `progress` 走：过渡时 `SinkDepth` 与 `SeamStart` 平顺插值，不许突变。

## 5. 城的体量进远景（2026-12-05 改：建筑不进地图取色）

目标：俯瞰段能看见城（用像素精灵，不用体素建筑、不取 MapColor），近景段视距外的城也能看见图标。

- 本条只做**地形**：服务端高度图把城市地坪**整平后的高度**算进去（`SandboxHeightmapFactory` 现在只有生成器地形）。**建筑体积和建筑顶面的 MapColor 一律不进高度图**——改走独立的像素精灵层，见 [ADR 0010](../docs/adr/0010-pixel-sprites-for-buildings-and-trees.md) 与 `specs/worldbox-pixel-sprites.md`。
- 与现有 `SandboxHeightmapSender.ColumnOverride`（雕塑服务）**可组合**：不要用新 override 覆盖掉雕塑的那一条。做成一个有序链或合并器，先问雕塑、再问城市。
- 刷新节奏：
  - 城市铺完**一批**方块后打脏标（不要每放一个方块就打）；
  - 一个服务端 tick 钩子处理脏标，**两次广播之间至少隔 5 秒**；
  - 重建放后台线程，主线程只换结果；服务端线程单次处理预算 ≤ 10 ms，超了必须改成只更新变化列，不许整图 1024×1024 每次重算。
- 高度图重发后客户端照旧 `acceptCompressedHeightmap`，远景在后台重建，主线程换网格。

## 6. 像素风参数化

- `SandboxPixelRenderer.scale` 的 clamp 从 `2..6` 改成 `1..6`。
- `sandbox_post.fsh` 加一个 `Quantize`（0..1）uniform：0 = 不量化（直出原色），1 = 现有完整调色板量化 + 抖动；中间值线性收窄抖动阈值/降低槽位偏移。具体做法工人定，但**端点必须与现在完全一致**（俯瞰段观感不许变）。
- 同一帧内 scale 与 Quantize 都从 `ViewState.progress()` 派生。
- 离线缓冲的尺寸随 scale 变化时允许重建纹理，但不要每帧重建。

## 7. 调试命令

新增 `/worldbox view`（客户端指令，挂到现有 `/worldbox` 根下）：

- `/worldbox view info`：打印状态、progress、停留计时、目标格宽、像素 scale/quantize、接缝 uniform、真方块层是否隐藏。
- `/worldbox view force overview|near|auto`：强制状态（门禁与截图用；`auto` 恢复自动）。
- `/worldbox view fx parallax off|<数值>`：设远景高度视差强度，范围 `0..0.002`，`off` 等于 `0`。
- `/worldbox view fx water ripple|depth|foam on|off`：分别开关水面波纹与高光、深浅着色、岸线泡沫。
- `/worldbox view fx water waterfall-particles on|off`：开关世界域边缘瀑布的落点水花、水雾和丝状水束。`sandbox.waterfallParticles` 默认开启，但只在水幕开启时绘制。
- `/worldbox view fx quality low|mid|high`：设质量档；波纹需 `mid` 及以上，泡沫需 `high`，质量档不自动打开效果。默认 `mid`，高度视差和三项水体效果默认全关。
- `/worldbox view fx particles water|dust|spark on|off`：分别开关浪缘水花、屏幕空间浮尘和交战命中火花；火花只在世界锁画布生效。
- `/worldbox view fx rays on|off`（也可用 `/worldbox view fx particles rays on|off`）：开关体积光。三项粒子效果和体积光默认全关，不受质量档限制。
- `/worldbox view fx particles spark burst [x z]`：在指定世界坐标（省略时用玩家脚下）定格火花 20 秒，用于截图验证；需另开 `spark`。
- `/worldbox view fx shock on|off`：截图验证时强制开启或关闭白色冲击暗角，覆盖交战事件驱动的强度。
- `/worldbox view fx status`：打印质量档、设置的视差强度及应用质量档限制后的水体开关，并以 `pwater`、`pdust`、`pspark`、`rays` 分别显示四项效果的开关读数（`0`/`1`）。`wpart` 显示瀑布粒子层自身的开关读数（`0`/`1`），不受水幕开关影响。`fx` 设置仅覆盖客户端运行期的配置值，不写回配置文件。
- `/worldbox far lod` / `/worldbox far info` 保留，读数接到新状态。

## 8. 门禁（G40–G49）

| 编号 | 名称 | 判据 |
|---|---|---|
| G40 | 状态判定与防抖 | 纯 Java 单测：y=187 持续 399 ms 不切、400 ms 切俯瞰；y=100 在缓冲带保持；y=145 持续 400 ms 切近景；渐变 300 ms 内反向从当前进度回走且停留计时清零 |
| G41 | 一个进度驱动 | 单测/调试：渐变任意时刻，像素 scale、量化强度、目标格宽、接缝开关、真方块显隐都能由同一个 progress 复算出来，且与调试打印一致 |
| G42 | 俯瞰段真方块被拦 | 实机调试计数：俯瞰段静止 1 秒内 `renderSectionLayer` 被 cancel 次数 > 0；近景段静止 1 秒 == 0 |
| G43 | 近景段一切正常 | 近景段截图与交付 A 的 `voxel-far-3.png` 同机位观感一致；真方块、实体、方块实体（箱子/告示牌）都在 |
| G44 | LOD 状态驱动 | `/worldbox far lod`：俯瞰段 V=4 全盘；近景段 V=1、窗口 512、原点按 128 对齐；`/worldbox view force` 切换后 400 ms 内目标变化，`byCameraHeight`/`byBlocksPerPixel` 源码里 grep 不到 |
| G45 | 接缝只在近景段 | 调试打印：俯瞰段 `SeamStart <= -1e5`、`SinkDepth == 0`；近景段 `SeamStart == 0.6R`、`SinkDepth == 0.15` |
| G46 | 城地坪进远景 | 单测/GameTest：造一座城后，城占地内 `heightmap.topSolid` 等于该城**地坪**高度（不是屋顶高度）；城占地内不存在建筑方块颜色；注入时钟验证两次广播间隔 ≥ 5 s；服务端单次处理 ≤ 10 ms |
| G47 | 红圈消失 | 同一机位（原红圈截图）before/after 各一张：城中地面无低分辨率绿色斑块；我亲自看图 |
| G48 | 切换过程不黑屏 | 从 y=250 飞到 y=60 再飞回，全程录 10 秒截图序列：任何一帧远景都没有整屏缺失（远景像素占比 > 0），也没有突然跳变 |
| G49 | 不回退 | G1–G39 全绿（含交付 A 的 8 条 GameTest + 两种沙盘尺寸 512/1024）；`./gradlew build` 出 jar；`META-INF/jarjar/` 计数 0 |

截图（人工看，但必须交；**只存盘，不许 Read 回看**）：

- `view-overview-1.png` 高空俯瞰（城市、海、像素风）
- `view-overview-2.png` 俯瞰段真方块已藏（同机位，与近景段对比）
- `view-near-1.png` 贴地近景（真方块、像素风关）
- `view-transition-down-1.png` 往下飞渐变中（约 150 ms 处）
- `view-transition-up-1.png` 往上飞渐变中
- `view-seam-1.png` 近景段接缝麻点
- `view-city-far-1.png` 俯瞰段城市位置（城图标/房子精灵由 ADR 0010 的精灵层画，本单只保证地坪高度对）
- `view-redcircle-1.png` 原红圈机位复现

## 9. 验证方式（工人必须照做）

1. 开工前先读 `docs/adr/0009-view-state-machine.md` 与 `docs/adr/0008-ocean-and-lod-seam.md`，**不要重读整篇本工单**。
2. 机器能判的先跑：`./gradlew test --rerun-tasks`、`./gradlew runGameTestServer`，**两种沙盘尺寸（`run/config/worldbox-common.toml` 的 size = 512 与 1024）都要绿**。
3. 任何 MC 客户端/服务端 JVM 起之前先拿槽：
   `C:\Users\Administrator\.orca\bots\bot\bin\mcgate.cmd acquire --holder view-state --kind visual --hold 30`
   完事 `release --kind visual`（放 finally）；拿不到就等，不许硬起。全机只允许一个窗口实例。
4. 截图等世界加载用轮询（每 2 秒查维度非 null 且中心区块 `hasChunk`，最多 180 秒），不要固定 sleep。
5. **截图只存盘，不许用 Read 打开 png 回看**（会把会话撑爆；看图归监工）。
6. 交接前必须 `worker_done`，报告 ≤ 80 行，只写路径不贴图；工具输出压到 50 行内。

## 10. 已知不能自动验的

- 300 ms 渐变的观感是否顺、有没有闪。
- 麻点密度、下压 0.15 格的观感。
- 像素风开着好不好看。
- 缓冲区 80–120 格的手感（飞多快会误切）。
