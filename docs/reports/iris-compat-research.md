# Iris 光影兼容性调研 + 光影包选型 + 云端验证链路

调研日期 2026-12-18。范围：Iris 在 NeoForge 1.21.1 的版本与 API、worldbox 现有自绘渲染盘点、光影包启用后的预期行为、改造方案、云端 visual CI 可行性、光影包选型、风险与分期。只读调研，不改 `src/` 与 `.github/workflows/`。

引用约定：Iris 源码行号取自 GitHub `IrisShaders/Iris` 分支 `1.21.1`（2026-12 快照），链接前缀 `https://github.com/IrisShaders/Iris/blob/1.21.1/`；worldbox 源码写仓库内相对路径 `path:line`。

## 1. Iris 在 NeoForge 1.21.1 的版本与依赖

| 项目 | 结论 | 依据 |
|---|---|---|
| Iris 版本 | `1.8.14-beta.1+1.21.1-neoforge`（Modrinth version id `KduFYu4t`，2026-06-13 发布，标注 release 类型） | https://api.modrinth.com/v2/project/iris/version?game_versions=["1.21.1"]&loaders=["neoforge"] ，页面 https://modrinth.com/mod/iris |
| 发布文件 | `iris-neoforge-1.8.14-beta.1+mc1.21.1.jar`（2.54 MB，client_only） | https://cdn.modrinth.com/data/YL57xq9U/versions/KduFYu4t/iris-neoforge-1.8.14-beta.1%2Bmc1.21.1.jar |
| 必需依赖 | **Sodium `mc1.21.1-0.8.13-neoforge`**（Modrinth version id `uMOpc5uV`，文件 `sodium-neoforge-0.8.13+mc1.21.1.jar`）；Iris 1.8.14 的 changelog 原文「Updates to Sodium 0.8」 | https://api.modrinth.com/v2/version/uMOpc5uV ；Iris 版本条目 dependencies: project `AANobbMI`（=Sodium）required |
| 与 worldbox 的关系 | worldbox 已把 Sodium 钉在 `mc1.21.1-0.8.13-neoforge`（`gradle.properties:48`，经 `build.gradle:290` 的 `clientAdditionalRuntimeClasspath` 进 `runClient`），与 Iris 1.8.14 的要求**完全对上**，客户端只需额外放 Iris 一个 jar | `gradle.properties:48`、`build.gradle:289-291` |
| 不能用的旧版 | `1.8.12+1.21.1-neoforge`（id `t3ruzodq`）必需依赖是 Sodium `mc1.21.1-0.6.13-neoforge`，与 worldbox 钉的 0.8.13 不兼容 | https://api.modrinth.com/v2/version/Pb3OXVqC |
| NeoForge 加载器 | Iris 是 multiloader，`1.21.1` 分支含 `neoforge/` 源码树（`neoforge/src/main/java/net/irisshaders/iris/platform/IrisForgeMod.java`），通过 NeoForge `IEventBus` 注册按键事件 | https://github.com/IrisShaders/Iris/blob/1.21.1/neoforge/src/main/java/net/irisshaders/iris/platform/IrisForgeMod.java |
| Iris 许可 | LGPL-3.0（GitHub 仓库许可证） | https://github.com/IrisShaders/Iris |

结论：客户端环境 = Sodium 0.8.13（已有）+ Iris `1.8.14-beta.1+1.21.1-neoforge`（新增一个 jar）。不要选 1.8.12 及更早（依赖 Sodium 0.6.x）。

## 2. Iris 对外 API

### 2.1 能被第三方 mod 调用，入口是 `IrisApi.getInstance()`

- API 包 `net.irisshaders.iris.api.v0` 在 Iris 源码的独立源集 `common/src/api/java/`，随 mod jar 一起发布（Modrinth Maven 可解析 `maven.modrinth:iris:1.8.14-beta.1+1.21.1-neoforge`，无单独 api 制品）。
- `IrisApi.getInstance()` 是接口静态方法（`IrisApi.java:13-15`），底层通过 `Class.forName("net.irisshaders.iris.apiimpl.IrisApiV0Impl")` 反射取单例（`IrisApiInternal.java:8-17`）。
- 方法清单（`IrisApi.java`）：
  - `int getMinorApiRevision()`（当前 2）
  - `boolean isShaderPackInUse()` —— **检测「光影正开着」的官方方法**：无包/包编译失败都返回 false（`IrisApiV0Impl.java:27-35` 判 `pipeline != null && !(pipeline instanceof VanillaRenderingPipeline)`）
  - `boolean isRenderingShadowPass()` —— 当前是否在光影阴影通道（`IrisApiV0Impl.java:38-40` → `ShadowRenderingState.areShadowsCurrentlyBeingRendered()`）
  - `Object openMainIrisScreenObj(Object parent)`、`String getMainScreenLanguageKey()`
  - `IrisApiConfig getConfig()` → `areShadersEnabled()` / `setShadersEnabledAndApply(boolean)`（`IrisApiConfig.java`）
  - `IrisTextVertexSink createTextVertexSink(int maxQuadCount, IntFunction<ByteBuffer> bufferProvider)`（给自定义文字渲染用，需配合 Iris 的 text 程序）
  - `float getSunPathRotation()`
- 另一个扩展点：`net.irisshaders.iris.api.v0.item.IrisItemLightProvider`（物品/手持光照，被 Iris 的 `MixinItem` 与 `IdMapUniforms` 使用），与 worldbox 无关。
- 调用方式建议：`ModList.get().isLoaded("iris")` 守住再调 `IrisApi.getInstance()`，避免硬依赖；`isShaderPackInUse()` 是 API 文档里明确写「需要为光影做特殊兼容的 mod 应该用这个方法」。

### 2.2 没有的东西

- **没有对外事件总线**：NeoForge 侧 Iris 只注册了 `RegisterKeyMappingsEvent`（`neoforge/.../IrisForgeMod.java:19-25`），没有 `shaderpack loaded` 之类的公开事件。
- **没有自定义 uniform / shaderpack 变量注入 API**：API v0 里没有任何「给光影包传 uniform」的方法；shaderpack 的 uniform 只由包自己（shader 文件 + pack options）决定。mod 能送进管线的只有顶点属性与 `IrisItemLightProvider`/`IrisTextVertexSink` 这两处。
- 内部类（`Iris.getIrisConfig()`、`Iris.getPipelineManager()`、`Iris.isPackInUseQuick()`）是 public 但不在 `api` 包，随版本可变，不建议依赖。

## 3. worldbox 现有自绘渲染盘点

### 3.1 自建 `ShaderInstance` 一览（全部经 `RegisterShadersEvent` 注册）

| 名字（ResourceLocation） | 注册类:行 | 顶点格式 | 绘制方:行 | 备注 |
|---|---|---|---|---|
| `worldbox:far_voxel` | `src/main/java/com/yumo233/worldbox/client/FarVoxelShaders.java:25,43` | `FarVoxelFormat.FORMAT`（POSITION+COLOR+自定义 CELL_CENTER/CELL_HASH，`FarVoxelFormat.java:39-47`） | `FarTerrainClient.java:549-570`（`VertexBuffer.drawWithShader(modelView, projection, shader)`）；`applyFarUniforms` | 远景地形/海 LOD 体素网格；`FarTerrainClient.java:536-537` 关雾；`:542` 借用 `RenderType.debugQuads()` 只做状态壳 |
| `worldbox:sprite` | `src/main/java/com/yumo233/worldbox/client/render/SpriteShaders.java:26,66` | `SpriteFormat.FORMAT`（POSITION+UV0+自定义 ANCHOR，`SpriteFormat.java:37-44`） | `FarSpriteRenderer.java:373,1155`（图标/精灵批）、`ResidentRenderer.java:513,1022`（居民中档纸片） | 后两者都在 `AFTER_ENTITIES` 阶段（`FarTerrainRenderer.java:27`） |
| `worldbox:sprite_dot` | `SpriteShaders.java:29,57`（`dotShader()`） | `DotFormat.FORMAT`（POSITION+COLOR+ANCHOR，`DotFormat.java:38-45`） | `FarSpriteRenderer.java:949,1334` | 树点/像素点批 |
| `worldbox:banner` | `src/main/java/com/yumo233/worldbox/client/render/BannerShaders.java:25,43` | `BannerFormat.FORMAT`（POSITION+COLOR+UV0，`BannerFormat.java:17-23`） | `BuildGrowthLayer.java:114,144`（`debugQuads()` 状态壳 + `drawWithShader`，:124） | 建城/成长贴地层 |
| `worldbox:sandbox_post` | `src/main/java/com/yumo233/worldbox/client/pixel/SandboxPixelShaders.java:25,41-54` | `DefaultVertexFormat.POSITION` | `SandboxPixelRenderer.java:192,574-579`（`shader.apply()` + `BufferUploader.draw`） | 画进世界绘制（`AFTER_ENTITIES`，`:190`）的像素风/抖动全屏程序；采样 ArtColor/ArtDepth/TerritoryColor |
| `worldbox:view_fade` | `src/main/java/com/yumo233/worldbox/client/render/ViewFadeShaders.java:23,41-43` | `DefaultVertexFormat.POSITION` | `ViewTransition.java:292-322`（`GameRenderer.render` TAIL，`GameRendererMixin.java:89-92`） | 视界过渡：采样 OldFrame 全屏淡入，`ViewFadeShaders` 在 `GameRenderer` 尾画全屏 quad |

### 3.2 其余自绘/渲染入口

- **远景调度**：`SandboxPixelRenderer.render(RenderLevelStageEvent)`（`:190`，AFTER_ENTITIES）→ 像素风开着走离屏画布（`:303-305` `FarTerrainClient.drawBoardTerrain/drawMeshes`），关掉/着色器缺走老路径直画（`:196-206` `FarTerrainClient.draw(event)` → `FarTerrainClient.java:475,504`，`drawOceanOnly` `:522,392`）。
- **居民**：`ResidentRenderer.java` 中档用自建 `sprite` 着色器（`:513,1022`），近景模型用**原版** `RenderType.entityCutoutNoCull` / `armorCutoutNoCull` 绘制（`:601-619`）。
- **像素点层**：`PixelDotLayer.java:213-216` 用 `RenderType.debugQuads()` + **原版** `GameRenderer::getPositionColorShader`（不是自建着色器）。
- **沙盒相机**：`SandboxCameraController.java:59` `LOCKED_PITCH = 90.0F`（正俯 90°），`:97-117` 锁 yaw+pitch；`ViewState.java:271` 仅在纯俯瞰段生效。投影：`GameRendererMixin.java:46-72` 包 `GameRenderer.getProjectionMatrix(double)` 的返回值，按 `ProjectionMorph` 混合正交/透视，正交近远面 `ORTHO_NEAR/ORTHO_FAR`。
- **后处理链**：`PostFxLayer.java:22-24` 指向 `assets/worldbox/shaders/post/sandbox_post.json`，在 `AFTER_LEVEL`（`:34-36`）`new PostChain(...)`（`:45`）→ `chain.process(...)`（`:55-56`）；该 json 的第二个 pass 是自建程序 `worldbox:sandbox_fx`（`assets/worldbox/shaders/program/sandbox_fx.{json,vsh,fsh}`，uniform `Shock`）。
- **名牌**：`NameplateRenderer.java:293` 挂 `AFTER_LEVEL`；用**自建 RenderType + 原版 shader shard**：贴图牌 `worldbox_plate_textured`（`:1809-1827`，`POSITION_COLOR_TEX_LIGHTMAP` + `RenderStateShard.RENDERTYPE_TEXT_SHADER` + `NO_DEPTH_TEST`/`COLOR_WRITE`），纯色牌 `worldbox_plate_solid`（`:2170-2186`，`POSITION_COLOR` + `RenderStateShard.POSITION_COLOR_SHADER`）。
- **屏蔽原版地形**：`LevelRendererMixin.java:35-54`（priority 1500）在 `renderSectionLayer` HEAD 取消 `solid/cutoutMipped/cutout/translucent/tripwire` 五档（沙盘俯瞰且 `ViewState.HIDE_REAL_BLOCKS` 时）；`IrisCompat.active()` 为 true 时放行，`ViewState.HIDE_REAL_BLOCKS` 不再隐藏这些地形层。

## 4. 光影包启用后的预期行为（源码级依据）

本节说明 Iris 对原版与自建渲染路径的处理；worldbox 在光影包启用时实际走的回落路径见 §5 方案 A。

### 4.1 Iris 会替换原版 core shader

Iris 用 `@Inject(... HEAD, cancellable=true)` 拦截 `GameRenderer.getPositionShader/getPositionColorShader/getRendertypeSolidShader/getRendertypeCutoutShader/getRendertypeTranslucentShader/getRendertypeEntityCutoutShader/getRendertypeTextShader/getRendertypeTextSeeThroughShader ...` 等一整套方法，返回包的程序（`common/src/main/java/net/irisshaders/iris/mixin/MixinGameRenderer.java:44-380`，实际替换逻辑在 `override(ShaderKey, cir)` `:448-466`；文本在 `:348-380`，地形 `:112-151`，实体 `:155-232`）。加 `ref-` 之外还有若干 TODO：`getPositionColorLightmapShader`（`:153`）与 `getPositionTexLightmapColorShader`（`:179`）**没被覆盖**。

推论：凡是用原版 shader shard 的 RenderType（含 worldbox 自建 RenderType 但 shard 指向 `RENDERTYPE_TEXT_SHADER`/`POSITION_COLOR_SHADER`）以及原版 RenderType（`ResidentRenderer` 的 `entityCutoutNoCull` 等）都会被包接管、进包的光照/雾/后处理；用**自建 ShaderStateShard（自建 ShaderInstance）**的 RenderType 不在这个名单里。

### 4.2 自建 ShaderInstance 的绘制在光影下会被「遮罩」（最关键的一条）

- `MixinShaderInstance.iris$shouldSkipThis()`（`common/src/main/java/net/irisshaders/iris/mixin/MixinShaderInstance.java:92-104`）：`allowUnknownShaders` 默认 `false`（`IrisConfig.java:59`，读配置文件 `:174`），于是凡不是 `ExtendedShader`/`FallbackShader` 且光影在跑（`shouldOverrideShaders()`）的 `ShaderInstance` 都返回 `true`。
- `apply()` TAIL（`:159-177`）里走 `DepthColorStorage.disableDepthColor()`（`common/src/main/java/net/irisshaders/iris/gl/blending/DepthColorStorage.java:22-31`），它把 GL 的 `depthMask` 与 `colorMask` 全部置 false 并上锁；锁住期间 `GlStateManager` 的 `_colorMask/_depthMask` 被 mixin 改成只记账不下发（`common/src/main/java/net/irisshaders/iris/mixin/MixinGlStateManager_DepthColorOverride.java:15-29`），直到 `clear()` 才 `unlockDepthColor()`（`MixinShaderInstance.java:179-198`）。
- 结论：**光影包启用（`shouldOverrideShaders()==true`）时，worldbox 六个自建着色器的绘制不写颜色也不写深度，等于不出现**：远景地形/海（far_voxel）、精灵与居民纸片（sprite）、树点（sprite_dot）、村镇旗帜（banner）、像素风全屏（sandbox_post）、视界过渡（view_fade）。
- 放行开关：`config/iris.properties` 写 `allowUnknownShaders=true`（`IrisConfig.java:174,214`）后，`iris$shouldSkipThis()` 走另一支（`MixinShaderInstance.java:93-102`），自建 shader 正常画进主颜色纹理；但**仍然不参与包的 gbuffer 光照/雾，也不进阴影**（没有任何 `bindDefault()`/`override` 分支，`apply()` TAIL `:161-170`）。
- 阴影通道里还有硬短路：`allowUnknownShaders==true` 且 `ShadowRenderer.ACTIVE` 时 `iris$shouldSkipThis()` 直接返回 true（`:94`）→ 自建着色器在阴影通道照样被遮罩。
- 格式不兼容：包的程序用的是 Iris 扩展顶点格式 `IrisVertexFormats.TERRAIN/ENTITY/GLYPH`（`common/src/main/java/net/irisshaders/iris/vertices/IrisVertexFormats.java:33-80`，在 vanilla 基础上追加 `mc_Entity/mc_midTexCoord/at_tangent/iris_Entity` 等属性）；worldbox 的 `FarVoxelFormat/SpriteFormat/DotFormat/BannerFormat` 是私有自定义 `VertexFormatElement`，属性名与 stride 都对不上，包 GLSL 读不到 iris_* 属性（只会拿到默认值/垃圾值），而 Iris 也不会为 modded ShaderInstance 去改属性绑定（`iris$redirectBindAttributeLocation` 只对 `ExtendedShader` 生效，`MixinShaderInstance.java:136-144`）。

### 4.3 阴影通道不含自绘几何

- `ShadowRenderer.renderShadows`（`common/src/main/java/net/irisshaders/iris/shadows/ShadowRenderer.java:363-592`）只画：区块层 `RenderType.solid()/cutout()/cutoutMipped()`（`:470-472`）与 `translucent()`（`:551`）、实体（`:514` `renderEntities`）、方块实体（`:528-530` `ShadowRenderingState.renderBlockEntities`）。整条路径**不调用 `LevelRenderer.renderLevel`**，因此 NeoForge `RenderLevelStageEvent` 的各个阶段（worldbox 的 AFTER_SKY/AFTER_ENTITIES/AFTER_LEVEL 全部依赖它）在阴影通道不会触发。
- 唯一例外：NeoForge 侧 Iris 为了 Immersive Engineering 硬编码补发**一条**合成 `AFTER_BLOCK_ENTITIES` 事件（`neoforge/src/main/java/net/irisshaders/iris/mixin/forge/MixinShadowRenderer.java:39-50`），worldbox 不受影响，但也说明监听 `AFTER_BLOCK_ENTITIES` 的 mod 在阴影通道会被多调一次。
- 如果仍按非兼容路径取消原版地形层，`ShadowRenderer` 走的 `levelRenderer.invokeRenderSectionLayer(...)` 也会受影响：沙盘俯瞰 `HIDE_REAL_BLOCKS=true` 期间，**连原版地形都不进 shadow map**。方案 A 在光影包在用时放行原版地形，并关闭远景 LOD，避免两套地形双画。
- 结论：自绘几何（远景/精灵/点/旗帜/像素层/过渡/名牌）**不进 shadow map**，也不写包的任何 gbuffer（depth/color 被 mask）；只有原版 `RenderType`（近景居民模型、原版地形在沙盘关闭时）会投影。

### 4.4 后处理链与名牌

- `PostFxLayer` 在沙盘的 `AFTER_LEVEL` 阶段照常执行 `PostChain`，不因 Iris 光影启用而跳过（`PostFxLayer.java:39-51,71-78`）。这条链的 `sandbox_fx` → `blit` 与 §4.2 的像素风 core shader 不是同一路径。Iris 自己在 `renderLevel` 末尾做最终合成（`MixinGameRenderer.java` 的 `@Inject(method="renderLevel", at=TAIL)` → `finalizeGameRendering`）；链执行不等于结果一定留在最终画面，是否写入主帧由 §6 的象限探针验证。
- `view_fade` 也是自建（`ViewFadeShaders.java:41-43`、`ViewTransition.java:292-322`）→ 光影下被 mask，过渡等于直切（不崩）。
- 名牌 `worldbox_plate_textured/solid` 用的是原版 shard（`RENDERTYPE_TEXT_SHADER`/`POSITION_COLOR_SHADER`）→ Iris 会替换成包的 text/basic 程序（§4.1）。顶点格式仍是 vanilla 的 `POSITION_COLOR_TEX_LIGHTMAP`/`POSITION_COLOR`（`NameplateRenderer.java:1809-1827,2170-2186`），缺少包的扩展属性，GL 属性按 mesh 格式绑定，额外属性只会取默认值，不崩但拿不到 midTexCoord 等数据；且名牌在 AFTER_LEVEL 绘制，不在阴影通道（无投影）。

## 5. 改造方案（至少 2 条）

### 方案 A：`IrisApi.isShaderPackInUse()` 时切 fallback

`IrisCompat` 用 `ModList.get().isLoaded("iris")` 守住 `IrisApi.getInstance().isShaderPackInUse()`，在 `ClientTickEvent.Post` 每 20 tick 刷新缓存。未装 Iris 或探测异常时走普通渲染；关闭光影包后，下次刷新恢复本模自绘，无需重启。`build.gradle` 只在编译期依赖 Iris API（`compileOnly`）。光影在用时：
- 关闭像素风/视界过渡（`SandboxPixelRenderer.disabled()` 退回直画路径，`ViewTransition` 不抓帧、不画全屏 fade）；
- 不画远景地形/自绘海面、自绘精灵、生长动画和点层（`FarTerrainClient`、`FarSpriteRenderer`、`BuildGrowthLayer`、`PixelDotLayer`）；`ResidentRenderer` 只跳过中档纸片，近景模型照常渲染；
- `LevelRendererMixin` **不 cancel** `renderSectionLayer`，让原版方块地形交给 Iris 受光与投影；`ViewState.HIDE_REAL_BLOCKS` 在该分支不生效；
- `IrisCompat` 刷新时把光影状态同步给同进程集成服务端的 `OceanGenGate`。光影在用时，`SandboxChunkGenerator` 在新生成的棋盘外环带区块填原版海水，交给 Iris 的水体管线；环带宽为棋盘边长的一半（至少一个区块，默认 512 格 = 32 区块），水面 y=66。关闭光影后不再生成环带海水，不会回改已生成的区块。
- 名牌不走回落守卫，仍用原版 shader shard，观感可能受光影包影响（见 §4.4）。
- 领土在沙盘维度由 `client/ui/IrisTerritoryOverlay.java` 接管：`AFTER_LEVEL` 取投影矩阵与主帧深度，GUI 层用不被 Iris 接管的原版 GUI shader 绘制，并按主帧深度判遮挡。俯瞰画填色与边界，近景只画边界。`client.irisTerritoryScreenSpace` 默认 `true`，设为 `false` 则交回旧世界层路径；`client.irisTerritoryGlow` 控制屏幕层边界发光（0–1，默认 0.25）。未启用光影包时不走屏幕层。

边界：沙盘俯瞰改用原版方块地形，失去 LOD 与像素风，自绘几何不接入 Iris 管线。方案 A 不依赖 `allowUnknownShaders`。Sodium 0.8.13 + Iris 下的画面与 `LevelRendererMixin`（priority 1500）放行效果仍需实测（Iris 也 mixin `LevelRenderer.renderSectionLayer`：`common/src/main/java/net/irisshaders/iris/mixin/MixinLevelRenderer.java`）。守卫位置见 [Iris 光影兼容实现报告](iris-compat-p1.md)。

### 方案 B：把自绘几何改挂 Iris 能接管的 RenderType / vanilla core shader 命名

做法（两条路，可只做远景）：
- B1（轻）：自建 `ShaderInstance` 取消，改用原版 shader shard 的 `RenderType`（如 `RenderType.text(...)` / `position_color` / `entityCutoutNoCull` 等），顶点格式换成 vanilla `BLOCK`/`POSITION_COLOR_LIGHTMAP` 或 Iris 扩展格式 `IrisVertexFormats.TERRAIN/ENTITY`，让 `MixinGameRenderer` 的 override 生效；同时 GLSL 改写为读 iris 的 `iris_Entity/mc_Entity` 等属性。工作量：中–大（4–8 人日，6 个 shader + 4 个顶点格式 + 精灵/地形两套批处理都要改）；风险：高（改 `FarVoxelFormat/SpriteFormat/DotFormat/BannerFormat` 与全部 Builder 的写入，`drawWithShader` 路径：Iris 只对 vanilla `RenderType` 的 shader 方法做替换，`fix` 后仍要验证扩展属性在非 Sodium/有 Sodium 两种情况下都对；且 Iris 1.21.1 分支对 `getPositionColorLightmapShader` 等没覆盖（`MixinGameRenderer.java:153,179`））。
- B2（重）：让自绘几何进 shadow map / gbuffer——需要向 Iris 提交兼容或另写 Iris 管线混入，超出 mod 侧可控范围，不建议本周期做。

### 方案 C（仅用于观察）：`allowUnknownShaders=true`

在 `config/iris.properties` 设 `allowUnknownShaders=true`（`IrisConfig.java:174`）只会解除 Iris 对未知 shader 的颜色/深度遮罩（见 §4.2），不会绕过方案 A 的绘制守卫，也不会让自绘层参与包的光照/雾/阴影。不推荐日常使用。

## 6. 云端 visual CI 能不能挂 Iris + 光影包

结论：**能，且不用改任何 workflow 文件**——通过 `visual.yml` 的现有输入选用光影 prep、场景和结构判据。

依据：
- worldbox `.github/workflows/visual.yml` 是薄壳，`jobs.shot.uses: YuMo-233/mc-adb/.github/workflows/visual-shot.yml@visual-v4`（`.github/workflows/visual.yml:49-70`），只传了 `scene/scenario/prep_script/gate_script/scenario_args/seed/cold/java_version/mc_major/scaffold_ref/timeout_minutes`；reusable workflow 的输入（`visual-shot.yml` 的 `workflow_call.inputs`，本仓库可读取其 `visual-v4` 版本）**没有** extra mods / shaderpack 任何注入口径。
- 但 `visual-shot.yml` 的 env 把运行目录固定为 `VB_RUN_DIR=\${{ github.workspace }}/run`，并且 `prep_script` 在 checkout 之后、构建客户端之前直接执行（步骤「准备脚本（调用方）：`bash ${{ inputs.prep_script }}`」），执行时 `VB_RUN_DIR/mods` 已由 workflow 建好（第一步 `mkdir -p ... "$VB_RUN_DIR/mods"`）。worldbox 的 `runClient` 默认 gameDirectory 就是 `./run`（`build.gradle:97-109` 未改 gameDirectory；现有 `ci/visual/scenario/worldbox/prep-yumoai.sh` 已经往 `$VB_RUN_DIR/options.txt` 写文件，证明这个目录就是游戏运行目录）。
- `ci/visual/scenario/worldbox/prep-iris.sh` 复用 `prep-yumoai.sh`，从 Modrinth CDN 下载 Iris jar 到 `$VB_RUN_DIR/mods`、MakeUp zip 到 `$VB_RUN_DIR/shaderpacks`，并写入 `config/iris.properties`（`enableShaders=true`、`shaderPack=MakeUp-UltraFast-9.6b.zip`，不写 `allowUnknownShaders`）。Sodium 由 `build.gradle` 的 `clientAdditionalRuntimeClasspath` 带进 `runClient`。
- `visual.yml` 输入：`scene=worldbox/iris`、`prep_script=ci/visual/scenario/worldbox/prep-iris.sh`、`gate_script=ci/visual/scenario/worldbox/iris-gate.sh`、`timeout_minutes=90`。
- `iris.sh` 调 `tools/iris_scene.py` 拍 `iris-overview.png`、`iris-near.png`，环带海水场景另拍环带上空俯视的 `iris-sea.png`。结构判据检查日志里的 `[iris-compat] ... active=true`、`Using shaderpack: ... MakeUp`、`terrain pass-through`，拒绝光影管线失败/禁用和崩溃标记，并检查图的非黑比例和平均亮度。`iris_gate.py` 还要求 `[iris-territory] screen=true`，并检查俯瞰帧的 `kingdom_frac ≥ 0.015`、`kingdom_lum_mean ≥ 70`、`claimed_frac ≥ 0.015`。`iris-control-gate.sh` 用关闭屏幕层的对照帧验证边界与填色判据均判红，且屏幕层日志缺席。详见 [Phase D 验证报告](item384-phase-d.md)。
- 验证环带海水和后处理时，改用 `prep_script=ci/visual/scenario/worldbox/prep-iris-probe.sh`、`gate_script=ci/visual/scenario/worldbox/iris-water-gate.sh`。探针 prep 在运行目录放 `worldbox-postfx-probe.flag`，后处理把左上象限染成洋红。water gate 保留原结构判据，并检查环带生成日志（512 格 / 32 区块、水面 y=66）、后处理链载入及首帧和后续帧日志、三张截图的洋红占比，以及海面图去除探针像素干扰后的 `water_frac`（阈值 0.25）和 `sea_lum_std`。
- 云端风险：`visual-shot.yml` 用 Xvfb + Mesa llvmpipe（env / headless 步骤），Iris 需要 GL 3.2+（llvmpipe 4.5 可满足）但光影包 shader 编译 + 每帧成本很高，一轮 45 分钟可能不够（`timeout_minutes` 可调到 90 或先用最轻的 MakeUp/Sildur Fast）；普通冒烟用「加载成功 + 非黑 + 不崩」结构判据；海水探针用区域统计，不做逐像素比图（与 AGENTS.md 的云端只跑软件渲染、不代表最终画面的口径一致）。

## 7. 光影包选型

| 候选 | Modrinth | 1.21.1 / Iris | 许可与再分发 | 默认开销 | 备注 |
|---|---|---|---|---|---|
| **Complementary Reimagined** r5.10.1 | https://modrinth.com/shader/complementary-reimagined （version id `fokAwHpM`，文件 `ComplementaryReimagined_r5.10.1.zip`） | 支持 1.21.1；Iris/OptiFine | Complementary License Agreement 1.8 §1.2：允许进整合包，但必须经 Modrinth/CurseForge 系统添加，**禁止直接文件上传再分发**；§1.2c 不得改包内容 | 默认中高，包内自带多档配置（可切低配/性能档） | 76M 下载，Iris 生态最成熟；推荐 |
| **Sildur's Enhanced Default** | https://modrinth.com/shader/sildurs-enhanced-default-shaders | 支持 1.21.1；Iris+OptiFine | Modrinth 标 All Rights Reserved（不可再分发 zip） | 低（自带 Fast / Fancy 档，Fast 明显更快，官方描述「even the worst potato」） | 保 vanilla 观感 + 影子/反射/godrays |
| **BSL Shaders** 10.1.9 | https://modrinth.com/shader/bsl-shaders （version id `UOovZBcu`） | 支持 1.21.1 | All Rights Reserved；正文明确「Redistribute the shaderpack without my permission」不允许 | 默认中高（realtime shadows / volumetric light / bloom / AA） | 经典炫，低配不要默认档 |
| **MakeUp - Ultra Fast** 9.6b | https://modrinth.com/shader/makeup-ultra-fast-shaders （version id `lmC9ppNR`，`MakeUp-UltraFast-9.6b.zip`） | 支持 1.21.1 | **LGPL-3.0-or-later**（允许再分发） | 默认最低（所有效果可选，按需开） | 低配/CI 首选；许可最友好 |
| （备选）Photon v1.4 | https://modrinth.com/shader/photon-shader （version id `BnGklH5y`） | 支持 1.21.1 | 自定义许可：允许随（商业）整合包再分发，禁止他人拿到 Modrinth/CurseForge 这类有收益的平台二次分发 | 默认中高，画面偏写实 | 视觉炫的备选 |

**推荐：Complementary Reimagined r5.10.1 + 包内低配/性能档**。理由：① 1.21.1 官方版本齐、Iris 兼容最成熟（下载量最高，踩坑概率最低）；② 自带低配档，低配也能压到 60 帧量级；③ 视觉（阴影/雾/色彩）符合「炫」；④ 许可允许随整合包（经 Modrinth 系统），CI 里从 Modrinth CDN 临时下载不构成再分发。**CI/llvmpipe 冒烟另用 MakeUp Ultra Fast 9.6b**（最轻 + LGPL 可直接下载），避免软件渲染 45 分钟超时。两者都不要把 zip 提交进仓库。

## 8. 风险清单 + 分期建议

| # | 风险 | 影响 | 缓解 |
|---|---|---|---|
| R1 | 默认配置下六个自建 ShaderInstance 被 `DepthColorStorage.disableDepthColor()` mask（`MixinShaderInstance.java:159-177`） | 光影一开远景/精灵/点/旗帜/像素风/过渡全部看不见 | 方案 A 主动跳过对应自绘层，不依赖 `allowUnknownShaders` |
| R2 | 阴影通道不含自绘几何（`ShadowRenderer.java:470-551`）；若沙盘俯瞰取消 `renderSectionLayer`，连原版地形也进不了 shadow map | 光影地形投影在沙盘 view 里没有来源，阴影/AO 不可见 | 方案 A 在光影启用时放行原版地形层并关闭远景 LOD |
| R3 | 顶点格式不兼容：Iris 扩展属性 `IrisVertexFormats.TERRAIN/ENTITY/GLYPH` vs worldbox 自建格式 | 方案 B 直接改 RenderType 会画错/读垃圾属性 | B 必须同时改格式与 GLSL |
| R4 | `view_fade` 在光影下跳过；`PostFxLayer` 虽执行，输出仍可能被 Iris 最终合成覆盖 | 过渡直切；不能只凭日志认定后处理可见 | 用洋红象限探针检查 `sandbox_fx` 是否写到最终截图（见 §6） |
| R5 | 名牌走原版 text/position_color shard 会被 Iris 接管（格式无 iris 扩展属性、`NO_DEPTH_TEST`） | 仍会画，但颜色/雾/位置可能被包改，缺 midTexCoord 数据 | P3 实拍验收；必要时把名牌也纳入 fallback（或改 Iris 扩展格式） |
| R6 | 版本绑定：Iris 1.8.14 依赖 Sodium 0.8.13（worldbox 已钉 `gradle.properties:48`） | 任一边升级会错配崩溃 | 升级 Sodium 时同步复核 Iris 依赖（Modrinth 版本 dependencies） |
| R7 | 云端 llvmpipe 跑光影编译慢/超时 | visual CI 红/超 45 分钟 | 先 MakeUp/Sildur Fast，调 `timeout_minutes`，只挂结构判据 |
| R8 | 许可：BSL / Sildur ED / Complementary 不许直接再分发 zip | 合进仓库/整合包分发违规 | zip 只从 Modrinth CDN 临时下载，不入库；发整合包按各包许可走 Modrinth 系统 |
| R9 | mixin 叠层：worldbox `LevelRendererMixin`（priority 1500）+ Sodium `LevelRendererMixin`（Overwrite）+ Iris `MixinLevelRenderer`（`renderSectionLayer`） | 顺序不同可能刷错 | 方案 A 的放行逻辑要在 Sodium+Iris 同时在时实测（本机人眼 + 云端结构判据） |
| R10 | Iris 在阴影通道给 NeoForge 补发一条合成 `AFTER_BLOCK_ENTITIES`（`neoforge/.../MixinShadowRenderer.java:39-50`） | 监听该阶段的 mod 会被多调一次 | worldbox 目前不监听该阶段；将来加监听要判 `isRenderingShadowPass()` |

**分期建议**：

1. **P0（文档）**：本报告与 README 的用户向说明（Iris / Sodium 搭配、自动回落的行为与边界）。
2. **P1（代码）**：`IrisApi` 探测 + 光影下 fallback 渲染（方案 A），配套云端 prep 和结构判据场景（见 §6）。
3. **P2（3–8 人日，可选）**：按方案 B1 把远景（far_voxel）改成 Iris 能接管的 vanilla RenderType + 扩展格式，评估真实投影；只做远景，不动精灵/名牌。
4. **P3（验收）**：本机单实例取槽进客户端，装 Complementary Reimagined（低配档）实拍人眼验收 + 与云端结构判据对照。

---

附：本次调研未起任何 JVM、未跑本地构建；Iris 源码仅只读拉取到临时目录用于定位行号。
