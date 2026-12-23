## Item 522 调试地图：环带水体机位 / 判据（雾假阳性复盘）

### 结论先说
- 世界域只有 2048×2048 格（x,z ∈ [-512, 1536]），海洋环带宽 512 格（32 区块），水面 y=66。
  旧 far(2112,200) 与 lod(1900,250) 两个机位停在世界域之外（x > 1536），那里一滴水都没有，画面是纯灰白雾/天。
  旧水判据 `b>=r+12 & b>=g+4` 把浅蓝雾当水，两张图「PASS」是纯假阳性。
- 两步修正：① 机位挪进环带拍真水；② 判据收紧成「蓝色水体」（雾/天空判红）。
- 收紧后的判据在旧雾图上立即把 far/lod 判红（蓝水占比 0.0000），新图全部带余量通过。

### 相机约定（实测，别再猜）
- 命令 yaw 与实际朝向差 180°：命令 yaw 90 实际朝 +X（背离棋盘），270 朝 -X（对着棋盘）。
  沿环带长轴（Z）拍水一律用 yaw 0/180 —— 两种约定下都安全。
- pitch 正数＝俯角（往下），实测生效；负数（-14 / -55）实测被钳到 0，画面变平视。
- 竖直 FOV 约 70°（480 行 ⇒ 6.857 行/度），地平线落在行号 `(35 - pitch) * 480/70`。
- 世界域最高 y=255（dimension 高度 256），y=250 的 tp 不是失败，只是站在域外拍雾。
- LOD 海面＝环带整块 4 个平四边形、无波浪无光照，每帧无条件画，可见到渲染距离（≈320 格）为止；
  原版水方块只在已生成区块内。

### 七张图机位与画面
| 图 | 机位 (x,y,z) | yaw/pitch | 画面 | 判据 |
|---|---|---|---|---|
| iris-overview | (512,230,518.77) | 180/89 | 俯瞰棋盘＋环带（探针图） | 探针 0.15~0.40 |
| iris-near | (512,120,512) | 180/70 | 近景棋盘地形/阴影（Item 384） | 探针 |
| iris-sea | (1200,100,512) | 90/75 | 俯拍环带水，整幅蓝色水体 | ≥0.25，blue_mean 60~170 |
| iris-far | (1288,100,32) | 180/8 | 环带长轴平视：上半天、下半幅整片水体 | 整帧≥0.15、下半幅≥0.25、blue_mean 60~170、蓝水/松判据≥0.5 |
| iris-seam | (1200,86,512) | 180/0 | 接缝：近处原版水方块＋远处 LOD 海面条带 | 整帧≥0.25、近段≥0.15、中段≥0.02、blue_mean 60~170 |
| iris-lod | (1288,150,32) | 180/22 | 高处看 LOD 海面：中段平水带＋下半幅近处水 | 整帧≥0.15、下半幅≥0.25、blue_mean 60~170、比值≥0.5 |
| iris-watenear | (1200,78,512) | 0/75 | 贴水俯拍原版水方块纹理 | ≥0.25，lum_std≥2.0 |

### 判据收紧（iris_water_gate.py）
- 旧判据保留为「松判据」（只作参考值）。
- 新增 `water_mask = 松判据 AND (b-r)/b >= 0.25`：要求像素本身有蓝色饱和度。
  浅蓝雾 0.13、灰白天空 0.19、蓝天空 0.40；真水 0.39~0.52。
- 新增 `blue_mean ∈ [60,170]`（0 = 一像素都没有）。
- 新增下半幅（0.55~1.0）蓝水占比下限：far/lod 上半幅可能含天，下半幅朝水才是铁证。
- 新增 `蓝水占比 >= 松判据 * 0.5`（防止「全是雾但雾恰好过饱和度阈值」）。
- far 从「只记录不断言」改为真断言（旧版以「Iris 会遮 LOD」为理由不查，已不成立）。

### 数值对照（同一套判据跑两批图）
| 图 | 旧批次（域外雾） | 新批次（环带内） |
|---|---|---|
| iris-far | tight 0.0000 / lower 0.0000 / blue_mean 0.0 | tight 0.6847 / lower 0.6500 / blue_mean 121.4 |
| iris-lod | tight 0.0000 / lower 0.0000 / blue_mean 0.0 | tight 0.3502 / lower 0.5187 / blue_mean 95.0 |
| iris-seam | tight 0.4854 / lower 0.9020 / blue_mean 107.5 | tight 0.7447 / lower 0.7051 / blue_mean 119.0 |
| iris-sea | tight 0.9357 / lower 0.8588 / blue_mean 117.2 | tight 0.9397 / lower 0.8679 / blue_mean 116.5 |
| iris-watenear | tight 0.8197 / lower 0.5993 / blue_mean 136.3 | tight 0.9415 / lower 0.9029 / blue_mean 116.0 |

### 已知未解 / 越界观察（不属本次任务）
- `iris-gate` 的 `kingdom_frac=0.01507 ≥ 0.0150` 擦线通过，属抖动项，本次未动（不在任务范围）。
- ~~LOD 海面目前是无光照纯色平面、无波浪无反射~~ → 已做（见下节）。

### 复跑方式
```bash
gh workflow run visual.yml --ref <branch> \
  -f scene=worldbox/iris -f seed=20261206 -f cold=false \
  -f prep_script=ci/visual/scenario/worldbox/prep-iris-probe.sh \
  -f gate_script=ci/visual/scenario/worldbox/iris-water-gate.sh \
  -f scaffold_ref=visual-v5 -f lang=zh_cn -f scenario_args=zh_cn -f timeout_minutes=45
```
产物：`ci-visual` artifact → `worldbox/iris/`，`shots/`（探针图）、`shots/deliver/`（成品图）、
`readings.json`、`iris-water-gate.txt`、`scene-run.txt`（含机位留痕）、`client.log`。

## Item 522：LOD 水材质升级 + 城市倒影（2026-12-23 落地）

### 改了什么
- 着色器 `far_voxel.fsh`：水路径按 `LodWater` 分支换成新材质 —— 两层 FBM 梯度做起伏法线 → Fresnel 天光反射 + Blinn-Phong 高光 + 屏幕空间倒影采样。
  原 `WaterRipple` 逻辑原样保留在 `else if` 分支，Guard 追加 `&& LodWater < 0.5`，旧场景逐像素不变。
- `far_voxel.json`：新增 sampler `ReflectionTex`，uniform `LodWater`(默认1)/`ReflectionStrength`(默认0.5)/`ScreenSize`(vec2)。
- 新建 `client/WaterReflection.java`：256×256 `TextureTarget`，镜像矩阵 `modelView·T(0,2·sea,0)·S(1,-1,1)`，把地形+solid 画进 RT 给水面采样。
- `Config` 新增 `sandbox.lodWater`(默认 true) 与 `sandbox.reflectionStrength`(0~1 默认 0.5)；`/worldbox view fx lodwater on|off` 可切。
- `worldbox/water-fx.sh`：water-off 场景显式关 `lodwater`，保住 `water_fx_gate` 的「海环必须纯色」断言。

### 三个踩过的坑（都已在代码里修掉）
1. `GL_FRAMEBUFFER` / `GL_FRAMEBUFFER_BINDING` 常量在 **GL30** 不在 GL11；`glGetInteger` 取视口要 `glGetIntegerv`。
2. `RenderTarget` 取 FBO id 是**公开字段 `frameBufferId`**，没有 `getFramebufferId()`。
3. 倒影 RT 一律用**裸 GL 绑/清**（`GL30.glBindFramebuffer` + `glClearColor/glClear`），并**分别保存/还原 DRAW 与 READ 绑定**。
   用 `RenderTarget.bindWrite/clear` 在 Iris 下会把主帧缓冲清黑 —— 这一版曾让 iris-sea/watenear 整幅变黑（lum 83→6）。

### 门禁读数（run 51233151469，绿）
| 断言 | 读数 |
|---|---|
| 海面图水面占比 / blue_mean | 0.7268 / 115.2 |
| 接缝图 整帧 / 近段 / 中段 | 0.5435 / 0.7463 / 0.4855 |
| LOD 水体图 占比 / blue_mean | 0.3191 / 87.5 |
| 近景水 占比 / 明暗 std | 0.7404 / 12.69 |
| kingdom_frac | 0.01939 |

### 注意：kingdom_frac 是抖动项
同一份代码连跑两轮分别得 0.01471（红）/ 0.01939（绿），阈值 0.0150 正好卡在两者之间。
**它不是水面问题**，是领土描边像素在采样区的自然抖动；要稳定得改阈值或加宽采样区，属另一个 Item。

