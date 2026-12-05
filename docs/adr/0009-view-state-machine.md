# ADR 0009 · 沙盘与 3D 之间按「视角状态」切换，不按距离连续过渡

- 状态：已采纳 2026-12-05（主人 grill 逐条敲定）
- 相关：[0002](0002-one-world-two-look.md)（一世界两画法）、[0008](0008-ocean-and-lod-seam.md)（接缝毛边；本条把它的适用范围收紧到近景段）、工单 `specs/worldbox-view-state.md`（交付 B）、`specs/worldbox-voxel-far.md`（交付 A）
- 上下文文件：`client/FarTerrainClient.java`、`client/pixel/SandboxPixelRenderer.java`、`client/pixel/SandboxPixelLook.java`、`far/VoxelLod.java`、`far/SeamMask.java`、`shaders/core/far_voxel.vsh`、`shaders/core/sandbox_post.fsh`、`sandbox/SandboxHeightmapSender.java`、`build/CityBuilder.java`

## 背景

实机截图里，相机已经飞到 3D 视角，城市地面里还残留低分辨率绿色沙盘斑块（方块状、深绿发亮、边界方正），观感很脏。

查实的原因有三层：

1. **远景永远画满整盘**，从不按距离剔除，全靠「真方块区块加载了就整块让位」来躲。
2. **让位检查漏跑**：`FarTerrainClient.updateCulling` 以「相机跨没跨 16×16 区块」为触发条件，悬停或慢飞时周边区块陆续加载，但让位检查不再跑；等相机跨进下一个区块才补一刀。
3. **补刀那一刻两者共面打架**：远景顶面 y = `surfaceY` = 最高固体方块 + 1 = 空气最底层，与真方块顶面完全同高，一起画时靠深度比较；像素层又是 1/3 分辨率、按像素块比深度，赢的那格把整块渍成低分辨率绿。

更根本的问题是：整条渲染链的档位（LOD 粗细、像素风开关、远景显隐、接缝开关）都由连续距离量（相机高度、屏幕 bpp、相机区块号）决定，系统里根本没有「现在是哪种视角」这件事。主人要求改成**时间性过渡 + 防抖**。

## 决定

### 一、两个视角段，有状态、带停留时间

- **俯瞰段 / 近景段**两个状态，取代「按距离连续过渡」。
- 判定信号：**相机相对海平面的高度**（`SandboxParams.SEA_LEVEL = 66`）。
  - 高于海平面 **120 格** → 候选俯瞰段；低于海平面 **80 格** → 候选近景段。
  - 80–120 格之间是缓冲带，保持当前状态，不切换。
  - 以后正交相机（Item 64）落地，把「投影模式」接进同一个状态判定，判定层不重写。
  - **2026-12-05 已接入**：俯瞰段正交、近景段透视，见 [ADR 0011](0011-orthographic-sandbox-camera.md)；`ViewState` 只多派生一个 `orthoWeight`，判定层没改。
- **停留时间**：候选条件连续成立 **400 ms** 才真正切换（防抖）。
- **渐变**：切换用 **300 ms** 的连续渐变，不是一刀切。
- **中途反向**：渐变进行中条件反过来，从当前进度往回走，不跳回起点；停留计时清零。

### 二、一个进度值驱动所有

0 = 近景段，1 = 俯瞰段。像素风强度、LOD 目标、接缝开关、真方块层显隐全部跟同一个进度走，不各自为政。

- **像素风**：俯瞰段 scale 4、量化强度 1；近景段 scale 1、量化强度 0。整条管线两个端点，渐变时两个值一起插值，不切渲染路径。
- **LOD**：俯瞰段 V=4 铺满整盘；近景段 V=1 铺 512×512 细层窗口，窗口按 **128 格步长**跟随相机，窗口外 V=8 粗层。
- **LOD 不再由距离决定**：删掉 `VoxelLod.byCameraHeight` / `byBlocksPerPixel` 两条判据，由状态直接给目标格宽。
- **换网格不黑屏**：新格宽的后台网格建好才换，旧网格照画，换的瞬间由渐变盖过去。

### 三、过渡期两层的先后（真方块层只能开关，不能半透明）

- **俯瞰→近景（往下飞）**：真方块层立刻全画出来，远景同时开始渐隐；渐变结束时远景已让位。
- **近景→俯瞰（往上飞）**：远景先淡入盖满整盘，真方块层等淡入完成再关。

### 四、俯瞰段不画真方块地形

- 项目第一个 mixin：在 `LevelRenderer.renderSectionLayer(RenderType, double, double, double, Matrix4f, Matrix4f)` 的 HEAD 注入、`cancellable = true`；俯瞰段直接 cancel。
- **只藏地形方块层**（solid / cutoutMipped / cutout / translucent / tripwire），实体、方块实体、天气照常。
- Sodium 也 `@Overwrite` 了同一个方法（`SodiumWorldRenderer.drawChunkLayer`），所以必须用 `@Inject` 而不是 `@Overwrite`；mixin 优先级设 **1500**（高于 Sodium 的默认 1000），原版与 Sodium 两条路径都生效。
- 需要新增 mixins json，并把 `src/main/templates/META-INF/neoforge.mods.toml` 里注释掉的 `[[mixins]]` 打开。
- 否决：远景整体抬高半格靠深度压过（房子和树比地形高，会戳出来）；把这件事并到正交相机一起做（红圈只能修一半）。

### 五、接缝只留「撒麻点」一套，只在近景段

- 远景**不再看区块加载表、永远画满整盘**，只按距离算：
  - 视距 60% 以内整片啃光，露出真方块；
  - 60% → 100% 按每格固定 hash 随机撒麻点，越往外保留得越多；
  - 视距线及以外全保留（那里区块没加载，远景必须顶上，不然漏出天空）。
- 判定照旧在 GPU（`far_voxel.vsh` 的 `eat = 1 - p`），CPU 一个网格只建一次，不定期重建。
- 带内整体**下压 0.15 格**，让同高度的真方块在深度上稳赢，修掉共面打架。
- **俯瞰段关闭接缝**（远景盖满整盘，没有交界，不需要啃也不需要下压）。
- 废弃旧方案「真方块区块加载了就整块拿掉」：边界是刀切直边，而且它会把撒麻点的区域整块拿空，两套互相抵消。

### 六、城的体量进远景（2026-12-05 改）

- **建筑和树不再进地图取色、不体素化**：改用像素精灵层，见 [ADR 0010](0010-pixel-sprites-for-buildings-and-trees.md)。本条原先「城那几列取最顶上那方块的 MapColor」作废。
- 服务端高度图只负责**地形**：生成器地形 + 城市地坪整平后的高度（那是地面，不是建筑顶面）。
- 刷新节奏不变：**攒够一波再发，两次重发之间至少隔 5 秒**；重建在后台线程，主线程只换网格。

## 后果

- `FarTerrainClient.updateCulling` 的区块让位逻辑彻底删除（交付 A 已按 ADR 0008 删过一次，本条确认不再恢复）。
- `VoxelLod` 的距离判据删除，改为状态驱动；`SandboxPixelRenderer.scale()` 的 clamp 从 `2..6` 改成 `1..6`。
- 像素后处理要加「量化强度」uniform（0..1），`sandbox_post.fsh` 的量化插值跟它走。
- 新增项目第一个 mixin 基础设施（mixins json、mods.toml、build.gradle）。
- 服务端高度图多一条城市地坪的 decorate/刷新链（每 5 秒最多一次广播）；建筑与树走 ADR 0010 的像素精灵层，不进高度图。
- 交接：**交付 A**（`specs/worldbox-voxel-far.md`，Item 61）只做体素远景本体、海、接缝毛边；**交付 B**（`specs/worldbox-view-state.md`）做本条 ADR 的状态机、mixin、城体量。两条都合入后才是完整效果。
- 与正交相机（Item 64）的关系：本条的判定信号先用相机高度，正交相机上线后把投影模式加进同一状态机，不推翻本条。
