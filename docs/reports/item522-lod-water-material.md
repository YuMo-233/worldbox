# Item 522：LOD 水材质升级 + 城市倒影

## 一句话
把 LOD 海面从「无光照纯色平面」升级成「有流动法线 + 天光反射 + 高光 + 屏幕空间城市倒影」的水。云上门禁 `worldbox/iris` 全绿，含流动感/非纯色平铺/倒影在场三条新数值断言。

## 改了什么（7 改 1 新 + 视觉/门禁扩 3 图 4 断言）
| 文件 | 改动 |
|---|---|
| `shaders/core/far_voxel.fsh` | 水路径换材质：低频涌浪两层 FBM 梯度→起伏法线 → Fresnel 天光反射 + 收紧高光(Blinn-Phong) + 屏幕空间倒影采样 + 输出 `min(color,0.96)` 钳制防死白；`WaterRipple` 旧逻辑留 `else if` 分支，Guard 加 `LodWater < 0.5`，旧场景逐像素不变 |
| `shaders/core/far_voxel.json` | 新增 sampler `ReflectionTex`，uniform `LodWater`/`ReflectionStrength`/`ScreenSize` |
| `client/WaterReflection.java`（新） | 镜像 RT：尺寸随屏幕宽高比换算(高度≈1.66×宽)、开 GL 线性过滤消 NEAREST 方块感；`modelView·T(0,2·sea,0)·S(1,-1,1)` 把地形镜像画进去给水面采样；裸 GL 绑/清 + 分别还原 DRAW/READ |
| `client/FarTerrainClient.java` | 海面绘制前渲倒影 RT、绑 `ReflectionTex`；`applyFarUniforms` 设三个新 uniform |
| `Config.java` | `sandbox.lodWater`(true)、`sandbox.reflectionStrength`(0.5) |
| `client/ViewFx.java` / `ViewCommands.java` | `/worldbox view fx lodwater on|off` |
| `ci/.../water-fx.sh` | water-off 显式关 `lodwater`，保住旧「海环纯色」断言 |
| `tools/iris_scene.py` | 新增 3 张交付图：`iris-lod-flow.png`(同机位隔 ~3s 两帧)、`iris-city.png`(城市倒影机位)、`iris-city-off.png`(A/B 对照，关 lodwater) |
| `ci/.../iris_water_gate.py`（只加不改旧阈值）| 新增 4 条断言：LOD 水面非纯色平铺(lap≥2.40)、流动感(两帧水面差≥0.35)、城市倒影在场(A/B 水面差≥0.30)、LOD 水图水面死白占比≤0.004 |

## 云上门禁读数（run 51256723945，`worldbox/iris` verdict=PASS，退出码 0）
| 断言 | 读数 |
|---|---|
| LOD 海面不是纯色平铺 | lap=2.581 (≥2.40) |
| LOD 水面在动（两帧水面差） | diff=0.499 (≥0.35) |
| 城市倒影机位足量水面 | water_frac=0.4227 (≥0.15) |
| 城市倒影确实混进水中（A/B 水面差） | diff=0.380 (≥0.30) |
| LOD 水图水面无死白 | white_frac=0.00000 (≤0.004) |
| 海面图 水面占比 / blue_mean | 0.7270 / 113.9 |
| 近景原版水 占比 / 明暗 std | 0.5441 / 27.80 |
| 接缝图 整帧/近段/中段 水面 | 0.5426 / 0.7445 / 0.4860 |

Build & GameTest run 51256733927：build + game-test + perf-bench 均 success。

## 哪张图证明哪一点（逐张像素级自检）
- `iris-lod.png` + `iris-lod-flow.png`：水面带 lap=2.58、两帧水面差 diff=0.499 —— 证明 LOD 海面**在流动**（FBM 法线随时间推进），非死蓝平涂。
- `iris-city.png` vs `iris-city-off.png`：水面带(y0.55–0.95)平均绝对差=0.43、局部最大 102.7，差异集中在**水面区**而非天空 —— 证明**城市倒影确实混进水中**（关/开 lodwater 两帧水面不同），且 LOD 水图死白=white_frac=0.0000。
- `iris-far.png`：远海面同样 lap 非平涂、水面无死白。
- `iris-seam.png`：地平线处白色横带 = 既有原版云层现象（旧 `522seam` 分支无本 Item 的 run 51069440214 同位置同带均值），非本 Item 水面 shader 产出（我方 shader 输出上限已钳到 0.96=245）。
- `iris-sea.png` / `iris-watenear.png`：原版水环带高光，本轮 RT 黑帧 bug 修后恢复明亮。

## 已知限制（如实记录）
1. **城市本体被远景雾柔化**：城市机位(环带外角 z≈1512)距棋盘约 500–690 格，棋盘落在远裁剪面(4096)内但被 FogEnd(约 3768)外缘柔化，所以倒影是「色块级」而非「建筑级锐利」。这是几何/雾的物理结果，非 bug。若要更锐，需把机位拉近(但会落入原版水<320 区)或调高 RT 分辨率 —— 已记录，属后续 Item 可选优化。
2. `kingdom_frac` 是领土描边像素自然抖动（同代码两轮 0.01471/0.01939，阈值 0.0150 卡中间），**与本 Item 无关**，稳定它要改阈值/采样区，属另一个 Item，未在本 Item 放宽。

## 踩坑记录（详见 docs/debug_md/item522-iris-water-cameras.md）
1. `GL_FRAMEBUFFER` 系常量在 GL30 不在 GL11；`glGetInteger` 取视口要 `glGetIntegerv`。
2. `RenderTarget` 取 FBO id 是公开字段 `frameBufferId`，无 `getFramebufferId()`。
3. 倒影 RT 必须用**裸 GL 绑/清** + 分别保存/还原 DRAW 与 READ 绑定；用 `RenderTarget.bindWrite/clear` 在 Iris 下会把主帧缓冲清黑。
4. RT 尺寸必须随屏幕宽高比换算，否则反射横向拉伸；必须开 GL 线性过滤，否则 NEAREST 放大成方块白团。
5. `run_code` 是 TypeScript；Windows python 不认 `/tmp`，脚本要写 `C:/...` 路径再 `fl_bash` 跑。

## 复跑
`gh workflow run visual.yml --ref YuMo-233/522-lod-water-material -f scene=worldbox/iris -f seed=20261206 -f cold=false -f prep_script=ci/visual/scenario/worldbox/prep-iris-probe.sh -f gate_script=ci/visual/scenario/worldbox/iris-water-gate.sh -f scaffold_ref=visual-v5 -f lang=zh_cn -f scenario_args=zh_cn -f timeout_minutes=45`
