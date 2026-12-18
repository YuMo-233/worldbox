# Item 428 调研：沙盘海水接入光影包水体渲染 + 保留自有后处理器

调研日期 2026-12-18。分支 `item-428/iris-water-probe`（只含探针，未动产品逻辑）。所有云端实测在 GitHub Actions `visual.yml`（场景 `worldbox/iris`，Iris 1.8.14-beta.1 + Sodium 0.8.13 + MakeUp-UltraFast-9.6b，llvmpipe 软件渲染），三轮 run：50381766922 / 50382789672 / 50383715128。

## 1. 后处理器在光影下还能不能用？——能，实测已通

探针做法：`PostFxLayer` 加帧计数日志 + `sandbox_fx.fsh` 加 `Probe` 均匀变量（>1.5 只染左上 1/4 象限、0.5~1.5 整屏洋红），`prep-iris-probe.sh` 在 `run/` 放 `worldbox-postfx-probe.flag` 触发。

日志证据（run 50382789672，`ci-visual-out/worldbox/iris/client.log`）：

```
[20:36:00] [Render thread/INFO] [worldbox-postfx] post chain 载入 worldbox:shaders/post/sandbox_post.json
[20:36:00] [Render thread/INFO] [worldbox-postfx] probe flag=true size=854x480
[20:36:00] [Render thread/INFO] [worldbox-postfx] frame n=1 probe=true size=854x480
[20:36:25] [Render thread/INFO] [worldbox-postfx] frame n=120 probe=true size=854x480
```

画面证据：

- `Probe=1`（run 50381766922）：两张图 `meanRGB=(254.05,0.58,254.13)`、`mean_lum≈105`（纯洋红理论亮度 105.3）→ `sandbox_fx` pass 真的写进了主帧。
- `Probe=2`（run 50382789672）象限统计（自算，逐像素）：俯瞰图 TR/BL/BR 洋红占比 0.000/0.011/0.013，独立色数 92/142/307，边缘密度 0.020/0.096/0.135；近景图 TR/BL/BR 独立色数 230/226/274，边缘密度 0.146/0.148/0.145 → 被染的 1/4 之外仍是光影地形（不是黑），说明 PostChain 采样到的基图就是 Iris 合成后的主帧，我们的输出又盖在其上。

机理（Iris 1.21.1 分支源码）：

- `IrisRenderingPipeline.shouldOverrideShaders()` = `isRenderingWorld && isMainBound`（`pipeline/IrisRenderingPipeline.java:1264-1266`）。PostChain 在自己的离屏 target 上 apply shader 时 `isMainBound=false`，`MixinShaderInstance.iris$shouldSkipThis()`（`mixin/MixinShaderInstance.java:96-118`）因此返回 false → 不会被 `allowUnknownShaders=false` 的未知 shader 遮罩（depth/color 仍开着）。
- Iris 的 `finalizeLevelRendering` 注入在 `LevelRenderer.renderLevel` RETURN 之前（`mixin/MixinLevelRenderer.java:129-135`），我们的 `AFTER_LEVEL` 排在它之后 → 后处理输出就是最终一帧，不会被光影合成顶掉。

结论：**`PostFxLayer` / `PostChain` 零改动即可在光影下工作**，后处理器保留这件事已经成立；不需要 `allowUnknownShaders`。

## 2. 沙盘海面现在由谁画、为什么吃不到光影

| 部位 | 谁画 | 关键位置 | 阶段 | 材质 |
|---|---|---|---|---|
| 盘外海环（棋盘外 4096 格回字） | 自绘 `OceanPlane.build(seaLevel-0.5=65.5, 4096)` 四块大 quad | `src/main/java/com/yumo233/worldbox/far/OceanPlane.java:18,61`；网格 `far/VoxelTerrainMap.java:127`；上传 `client/FarTerrainClient.java:711`；绘制 `client/FarTerrainClient.java:565-566` | `RenderLevelStageEvent.Stage.AFTER_ENTITIES`（`client/FarTerrainRenderer.java:28`）；像素风路径 `client/pixel/SandboxPixelRenderer.java:400` 调 `drawOceanOnly`（`FarTerrainClient.java:526`） | `RenderType.debugQuads()` 状态壳（`FarTerrainClient.java:550-551`）+ 自建 `worldbox:far_voxel` ShaderInstance（`client/FarVoxelShaders.java:25,44`） |
| 盘内低地水（海平面以下） | 同一张 `far_voxel` 网格的水 quad（`waterY = seaLevel - 0.125`） | `far/VoxelTerrainMap.java:152,209-212` | 同上 | 同上 |
| 盘内真水方块（原版） | 原版区块半透明管线 | `worldgen/SandboxChunkGenerator` + `data/worldbox/worldgen/noise_settings/sandbox.json`（`sea_level: 66`、`default_fluid: minecraft:water`） | 原版 `LevelRenderer` | 原版 `RenderType.translucent` → Iris 接管 |

为什么吃不到：

1. Plan A 在光影启用时直接关掉自绘层：`FarTerrainClient.draw` 的 `if (IrisCompat.active()) return;`（`client/FarTerrainClient.java:477`）和 `drawMeshesWith` 的同款 guard（`:532`，`drawOceanOnly` 走这条）；像素风路径的 `SandboxPixelRenderer.disabled()` 也含 `IrisCompat.active()`（`client/pixel/SandboxPixelRenderer.java:77-78`）。
2. 即使不关，自建 `ShaderInstance` 在 Iris 下会被「未知 shader」遮罩掉颜色/深度（`mixin/MixinShaderInstance.java:104` 分支）—— 后处理链是例外（见 §1），远景/精灵层不是。
3. 棋盘外本来就没有原版水体：`SandboxChunkGenerator.fillFromNoise` 对盘外区块直接 return（`worldgen/SandboxChunkGenerator.java:74`），`getBaseHeight` 返回最低建筑高（`:113`）、`getBaseColumn` 返回空列（`:121`）→ 盘外是纯虚空。

实测印证：run 50383715128 把机位移到棋盘外 `(1072, 140, 512)` 朝棋盘看，`iris-sea.png` `mean_lum=150.45`、`unique=18975`，除探针象限外全是天空与原版地形，没有任何「海平面」特征——盘外海环在光影下确实整层消失。

## 3. 改走原版水体的覆盖范围与代价（数字）

- 棋盘默认 1024 格 = 64×64 区块（`sandbox/SandboxParams.java:14,22,31`，clamp 128..2048 `:16,18`）。
- 原版水只画在「已加载区块」里：`renderDistance` 默认 12（`ci/visual/scenario/worldbox/options.txt:12` → 192 格 ≈ π·12²=452 区块）；`prep-iris.sh` 在探针场景提到 20（320 格 ≈ π·400=1257 区块）。
- 「整片海洋用原版水」= 棋盘 1024 + 外环 512 宽 = 2048² 格，需要 `renderDistance ≥ 128`（≈2048 格半径 ≈ π·128²=51472 区块），每区块按 `y=1..66` 填水要 16×16×66=16896 个方块 → 8.7 亿方块写入；原版 renderDistance 上限 32，**不可行**。
- 「盘外环带用原版水」可行：环带宽 N 区块（N=32 即 512 格）= (64+32)²×4−64²×4 = 12288 区块，但只在镜头靠近时流式生成，同时在内存的是相机周围 π·32²≈3217 区块。单区块填水可压到「基岩底 1 层 + 水 2 层 ≈ 768 方块」（不需要 66 层实心），生成成本远低于原版噪声地形区块。
- 自绘远景现状成本（云端 llvmpipe 实测日志）：`[worldbox] 远景网格上显卡：16 块区域 + 岩壁 + 海面，共 414621 四边形 / 1658484 顶点，上传 68–168 ms`（`client.log:4618`）——这是非光影模式盘外海环 + 远景的全部成本，光影模式下这 41 万四边形整层被跳过。

## 4. 推荐方案（等监工确认再实现）

**方案 1（推荐）**：`IrisCompat.active()` 时让 `SandboxChunkGenerator` 在棋盘外 N 区块环带生成原版海水（水面 y=66、底部 1 层基岩/沙），自绘 `OceanPlane` 与盘内水 quad 保持不变（非光影路径照旧走 Plan A）。

- 效果：光影开启时相机 renderDistance 内的海 = 原版水方块 → 吃光影包的波浪/反射/雾/水下雾；超出 renderDistance 的远景仍没有海环，与 Plan A 的地形行为一致（地形本来也只画 renderDistance）。
- 后处理器零改动（§1 已实测可用）。
- 要拍板的三个参数：环带宽度 N（建议 32 区块 = 512 格，或跟随 `renderDistance`）、盘外水底材质（沙/石/基岩）、非光影模式是否保留自绘海环（建议保留）。

**方案 2（否决）**：整片海洋原版水 → 需要 renderDistance ≥128，原版不支持（§3）。

**方案 3（不推荐）**：把自绘海环改成 Iris 能接管的 vanilla RenderType + 扩展顶点格式（`docs/reports/iris-compat-research.md` §5 方案 B1）→ 4–8 人日、顶点格式与 GLSL 全改、风险高，且不满足「像原版水」。

**方案 4（保底）**：只做「后处理器保留」（已完成，零改动），海环维持现状（光影下看不见海）。

## 5. 探针分支现状

- 分支 `item-428/iris-water-probe`（3 个 commit）：`PostFxLayer` 帧日志 + `sandbox_fx` `Probe` 均匀变量 + `prep-iris-probe.sh` + `tools/iris_scene.py` 采集 `[worldbox-postfx]` 行与第三张海面机位图。**未合并**，产品逻辑零改动。
- 云端三轮都跑通：run 50382789672 / 50383715128 `verdict=PASS`；50381766922 因整屏洋红导致 `edge_density`/`shadow_frac` 判据红（预期，探针图本来就不是正常画面）。
- 本次调研零本地 JVM，全部云端。
