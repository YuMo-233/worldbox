# Item 522：LOD 水材质升级 + 城市倒影

## 一句话
把 LOD 海面从「无光照纯色平面」升级成「有流动法线 + 天光反射 + 高光」的水，并加一块 256×256 镜像倒影 RT 给水面采城市倒影。云上门禁 `worldbox/iris` 全绿。

## 改了什么（7 改 1 新）
| 文件 | 改动 |
|---|---|
| `shaders/core/far_voxel.fsh` | 水路径换材质：两层 FBM 梯度→起伏法线 → Fresnel 天光反射 + Blinn-Phong 高光 + 屏幕空间倒影采样；`WaterRipple` 旧逻辑留 `else if` 分支，Guard 加 `LodWater < 0.5`，旧场景逐像素不变 |
| `shaders/core/far_voxel.json` | 新增 sampler `ReflectionTex`，uniform `LodWater`/`ReflectionStrength`/`ScreenSize` |
| `client/WaterReflection.java`（新） | 镜像 RT：`TextureTarget(256)`，`modelView·T(0,2·sea,0)·S(1,-1,1)` 把地形画进去给水面采样 |
| `client/FarTerrainClient.java` | 海面绘制前渲倒影 RT、绑 `ReflectionTex`；`applyFarUniforms` 设三个新 uniform |
| `Config.java` | `sandbox.lodWater`(true)、`sandbox.reflectionStrength`(0.5) |
| `client/ViewFx.java` / `ViewCommands.java` | `/worldbox view fx lodwater on|off` |
| `ci/.../water-fx.sh` | water-off 显式关 `lodwater`，保住旧「海环纯色」断言 |

## 云上门禁读数（run 51233151469，`worldbox/iris`，全绿）
| 断言 | 读数 |
|---|---|
| 海面图 水面占比 / blue_mean | 0.7268 / 115.2 |
| 接缝图 整帧 / 近段 / 中段 | 0.5435 / 0.7463 / 0.4855 |
| LOD 水体图 占比 / blue_mean | 0.3191 / 87.5 |
| 远海图 占比 / blue_mean | 0.5149 / 111.3 |
| 近景原版水 占比 / 明暗 std | 0.7404 / 12.69 |
| kingdom_frac | 0.01939 |

`iris_gate` 与 `iris_water_gate` 均 verdict=PASS，退出码 0。

## 截图自审
- `iris-lod.png` / `iris-far.png`：水面能看到法线起伏与天光反射亮带，不再是死蓝平涂 —— 这就是本次升级的主目标。
- `iris-seam.png`：近处原版水方块 + 远处 LOD 海面接缝自然，两者都是蓝水、blue_mean 达标。
- `iris-sea.png` / `iris-watenear.png`：本轮修掉 RT 黑帧 bug 后恢复明亮蓝水。
- 不满意处：城市倒影在低分辨率 + 远景下只是淡淡的色块，不够锐；倒影 RT 复用 far_voxel 接缝啃格会让反射缺格。属可接受，已在 debug 地图记录。

## 已知：kingdom_frac 是抖动项
同一份代码连跑两轮得 0.01471（红）/ 0.01939（绿），阈值 0.0150 卡在中间。**不是水面问题**，是领土描边像素自然抖动，稳定它要改阈值/采样区，属另一个 Item。

## 踩坑记录（详见 docs/debug_md/item522-iris-water-cameras.md）
1. `GL_FRAMEBUFFER` 系常量在 GL30 不在 GL11；`glGetInteger` 取视口要 `glGetIntegerv`。
2. `RenderTarget` 取 FBO id 是公开字段 `frameBufferId`，无 `getFramebufferId()`。
3. 倒影 RT 必须用**裸 GL 绑/清** + 分别保存/还原 DRAW 与 READ 绑定；用 `RenderTarget.bindWrite/clear` 在 Iris 下会把主帧缓冲清黑。

## 复跑
`gh workflow run visual.yml --ref YuMo-233/522-lod-water-material -f scene=worldbox/iris -f seed=20261206 -f cold=false -f prep_script=ci/visual/scenario/worldbox/prep-iris-probe.sh -f gate_script=ci/visual/scenario/worldbox/iris-water-gate.sh -f scaffold_ref=visual-v5 -f lang=zh_cn -f scenario_args=zh_cn -f timeout_minutes=45`

