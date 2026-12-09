# item167 沙盒像素三档（正交视野 240 / 400）交付报告

## 顶部

> 范围：沙盒俯瞰（正交）按正交视野半高 `viewHalfHeight` 分 NEAR / MID / FAR 三档，切点照原版 WorldBox 的 240 / 400；MID/FAR 画布跟世界锁死（宽高 = 地图格数、一格 = 一个艺术像素），FAR 不画精灵、一格投影 < 1 屏幕像素时改平滑采样。
> 分支：`YuMo/sandbox-pixel-bands`（commit `d653824` 像素三档落地、`17f6c04` 修世界锁死 uniform）
> PR：https://github.com/YuMo-233/worldbox/pull/51

## 改动清单

| 文件 | 改动 | 为什么 |
|---|---|---|
| `src/main/java/com/yumo233/worldbox/client/pixel/PixelBand.java`（新） | 纯 Java 档位函数：`raw()` / `resolve()`（迟滞）/ `worldLockedCanvas()` / `screenCanvas()` / `pixelsPerCell()` / `smooth()` / `spritesVisible()` / `worldLocked()`，内部 `Tracker` 记上一帧档位 | 工单第 1 条：档位判定必须是可单测的纯函数，不带 GL / Minecraft 依赖 |
| `src/test/java/com/yumo233/worldbox/client/pixel/PixelBandTest.java`（新） | 25 例：239/240/241、399/400/401 六切点；迟滞上下沿；±3 格抖 200 帧不翻档；150→320→600→320→150 来回；`hysteresis=0` 退化；迟滞夹 0.5；1024/512/2048 画布；一格投影；平滑与精灵开关；默认值 240/400 | 验收 A 的六个边界 + 迟滞不抖 + 1024 地图画布 |
| `src/main/java/com/yumo233/worldbox/Config.java` | COMMON 新增 `sandbox.pixelBandNearMax`（240.0，8~2048）、`sandbox.pixelBandMidMax`（400.0，8~2048）、`sandbox.pixelBandHysteresis`（0.08，0~0.5），带中英双注释 | 工单要求参数进 `worldbox-common.toml` 且每项带中文说明 |
| `src/main/java/com/yumo233/worldbox/client/pixel/SandboxPixelRenderer.java` | 渲染主流程按 `PixelBand` 切画布：NEAR 沿用 `screenCanvas()`（屏幕÷幅率），MID/FAR 用 `worldLockedCanvas(boardSize)`；新增 `Readout` 读数、`LockedUv` 映射参数、`applySmooth()` 纹理过滤切换；MID/FAR 用 `FarTerrainClient.boardView/boardProjection` 渲染正北朝上的整盘画布，合成时按相机 yaw/位置反查 uv；FAR 跳过精灵层 | 工单第 2、3 条 |
| `src/main/java/com/yumo233/worldbox/client/FarTerrainClient.java` | `orthoHalfHeight` → `public static viewHalfHeight(Minecraft)`；新增 `boardSize()` / `boardView()` / `boardProjection()`；`drawMeshes` 拆出 `drawMeshesWith(modelView, wide, withOcean, withTerrain)`、`drawBoardTerrain()`、`drawOceanOnly()`；地形 LOD 两处 `gridWidth()` → `terrainGridWidth()` | 画布要跟世界锁死；地形密度和像素档解耦（工单第 4 条） |
| `src/main/java/com/yumo233/worldbox/client/ViewState.java` | 新增 `terrainGridWidth()`（现等于 `gridWidth()`，作为地形 LOD 唯一入口）；`gridWidth()` 语义不动 | `ViewStateGameTest` 还断言近景 1 / 俯瞰 4，不能改它的值 |
| `src/main/resources/assets/worldbox/shaders/core/sandbox_post.fsh` | 新增 7 个世界锁死 uniform 与 `uv` 反查：`WorldLocked=0` 时 `uv=vUv`（旧路径），`=1` 时把屏幕 ndc 经相机 yaw/位置映射回地图 uv，出界 `discard` 让主画面海面露出来；后续采样全部改用 `uv`，量化/抖动逻辑一字未动 | 画布内容不再等于屏幕，合成必须按世界坐标采样 |
| `src/main/resources/assets/worldbox/shaders/core/sandbox_post.json` | `uniforms` 数组补 7 个声明：`WorldLocked` / `CanvasOrigin` / `CanvasSpan` / `CameraXZ` / `YawCS` / `HalfHeight` / `Aspect`（默认 `WorldLocked=0`） | **关键修复**：`ShaderInstance` 只给 JSON 里声明过的名字建 `Uniform` 对象，GLSL 单方面声明会静默拿 `DUMMY_UNIFORM`（详见「事故与修复」） |
| `src/test/java/com/yumo233/worldbox/client/pixel/ShaderUniformDeclarationTest.java`（新） | 扫全部 shader 对，断言 GLSL 里每个 uniform 都在同名 JSON 里声明过 | 防同类静默失效复现 |
| `src/main/java/com/yumo233/worldbox/client/render/FarSpriteRenderer.java` | `frame(...)` 新增重载，可传 `yawDegrees` 与 `pixelsPerBlockOverride`；旧签名委托新重载（`camera.getYRot()`、`NaN`） | MID 画布是正北朝上地图，精灵必须按 yaw=180 画进去，否则合成时会被再转一次；ppb 要按正交口径给 |
| `src/main/java/com/yumo233/worldbox/client/ViewCommands.java` | `/worldbox view pixel`：打印 `像素档位 …(NEAR) vhh=… 画布=…x… 一格投影=…px 平滑采样=… 精灵=… 世界锁死=…` | 工单第 3 条读数 |
| `ci/visual/scenario/worldbox/pixel-bands.sh`（新） | 云端场景：建 1024 世界 → `worldbox enter` → `worldbox setup three` → 捏「回」字（`/worldbox sculpt` 铺亮板 + 沿内外框下挖海床）→ 三档 × 回字/城市各 6 张干净帧，每机位先打 `/worldbox view pixel` 再拍 | 验收 C |
| `ci/visual/scenario/worldbox/pixel-bands-gate.py`（新） | 判 3 组：6 图存在且非黑 ≥ 0.9；三档读数（近段 vhh∈[145,155] 且画布≠1024²、中远段 [315,325] 且画布=1024²、最远段 [595,605] 且画布=1024² 且一格投影<1）；回字环区 vs 留空色差 ≥ 25 | 验收 C/D |
| `ci/visual/scenario/worldbox/pixel-bands-gate.sh`（新） | 薄壳：装 numpy/pillow/scipy，调 py，summary 写 `$GITHUB_STEP_SUMMARY`，透传退出码 | 同上 |
| `docs/adr/0022-sandbox-pixel-bands.md`（新） | ADR：为什么切 240/400（原版 QualityChanger.cs 取证）、为什么中远段画布跟世界锁死（正北朝上固定地图 + 合成时旋转采样）、为什么近段保留像素风、为什么 FAR 关精灵 + 平滑、地形 LOD 解耦理由、拒绝方案 | 工单第 6 条 |
| `CONTEXT.md` | 「艺术像素」词条按三档重写（近段屏幕÷4、中远段一格=一艺术像素、最远段精灵不画+平滑），只改定义 | 工单第 5 条 |

## 关键决策（为什么这么做）

1. **切点用 `viewHalfHeight`（正交半高）**，与 Unity `orthographicSize` 同口径；240 = 原版桌面 `_main_zoom`、400 = `BOUND_STRATOSPHERE_ORTHOGRAPHIC`。迟滞 ±8%（可配），避免边界抖动。
2. **MID/FAR 画布 = 地图格数，内容是一张「正北朝上」的固定地图**；合成时按相机 yaw/位置把屏幕像素反查回地图 uv。**不是**把 yaw 烘进视图矩阵——那样像素格会跟着相机转、推拉时抖，正北画布才能让格子粘在世界上。
3. **MID 精灵按 yaw=180、`pixelsPerBlock = 相机离地高度` 画**：精灵着色器 `px = Anchor.w * PixelsPerBlock / dist` 是透视形；正交画布上填「相机离地高度」后，棋盘中心一格的屏幕像素刚好等于画布像素。最初填 `artWidth/(2*vhh)` 会让房子算出几千格、全被抬成巨物，已修正。
4. **地形 LOD 数值不动**（近景 `V=1` / 俯瞰 `V=4`），只把概念拆成 `terrainGridWidth()`。原因：1024 盘 `V=1` 实测 1,166,279 四边形 / 建网格 157~214 ms（`docs/reports/far-mesh-v1.md`），为进俯瞰重建百万面网格不值。
5. **FAR 平滑采样** = 一格投影 < 1 屏幕像素时把 art/territory 纹理的 MIN/MAG 过滤切成 `GL_LINEAR`（否则 `GL_NEAREST`），离开 FAR 再切回最近邻。
6. **棋盘外海面不进画布**：画布只有棋盘大，外圈「回」字形的海环由主画面 `drawOceanOnly()` 直接画，代价是海面保持平滑观感（有意取舍）。
7. **3D 近景 `Phase.NEAR` 与精灵三档阈值常量（ADR 0012）未改**；`ViewStateGameTest` 对 `gridWidth()` 的断言仍绿。

## 门禁读数（逐条 exit 码）

### A. 档位纯函数单测

```
$ ./gradlew test --no-build-cache --rerun-tasks --tests '*PixelBand*'
BUILD SUCCESSFUL in 11s
25 PASSED
EXIT=0
```

覆盖：`nearBoundary239/240/241`、`midBoundary399/400/401`、`hysteresisHolds*`、`jitterAround*`（±3 格 200 帧不翻档）、`trackerStillFollowsRealZoomOut`（150→320→600→320→150）、`zeroHysteresis`、`hysteresisIsClampedToHalf`、`midAndFarCanvasFollowBoardSize`（1024→1024、512→512、2048→2048）、`nearCanvasIsScreenOverScale`（1920/4=480、1080/4=270）、`pixelsPerCellMatchesOrthoSpan`（1080/270=2.0、1080/600=0.9）、`farBandGoesSmoothWhenCellSmallerThanPixel`、`defaultsMatchOriginalWorldBox`。

### B. 全量回归

```
$ ./gradlew build test --no-build-cache --rerun-tasks
BUILD SUCCESSFUL in 32s
XML=80 files tests=557 failures=0 errors=0 skipped=0
EXIT=0
```

首跑曾红一次且只有 `SandboxSimTest.perf()`：`平均 tick() 2.197 ms，必须 < 2ms`（墙钟断言，工单允许重跑一次原样报读数）。单跑该用例：`[perf] 64 城 / 8 军队，1000 tick 平均 1.677 ms，最慢 5.367 ms` → PASSED；随后全量复跑 `BUILD SUCCESSFUL` EXIT=0（557 例 0 失败）。

### C. 云端截图 + 回字判据

```
$ gh workflow run visual.yml -R YuMo-233/worldbox --ref YuMo/sandbox-pixel-bands \
    -f scene=worldbox/pixel-bands -f gate_script=ci/visual/scenario/worldbox/pixel-bands-gate.sh
run 48194225025 → success（判据脚本 step success）
```

`pixel-bands-gate.txt`（11 项全过，0 未过，脚本 exit 0）：

```
== 0. 图片存在与非黑比例 ==
  [ OK ] near near-vhh150-huizi-clean.png 854x480 非黑比例 1.0000
  [ OK ] mid mid-vhh320-huizi-clean.png 854x480 非黑比例 1.0000
  [ OK ] far far-vhh600-huizi-clean.png 854x480 非黑比例 1.0000
  [ OK ] near-city / mid-city / far-city 同 854x480 非黑比例 1.0000
== 2. 回字三档留存（环区与留空区平均色必须拉开） ==
  near vhh=150.0 环区 RGB=[119.1,138.9,140.3] 留空 RGB=[223.0,240.0,196.0] 距离=155.3
  mid  vhh=320.0 环区 RGB=[92.5,109.2,148.8] 留空 RGB=[223.0,240.0,196.0] 距离=190.7
  far  vhh=600.0 环区 RGB=[76.7,90.2,155.8] 留空 RGB=[223.0,240.0,196.0] 距离=213.2
== 判据汇总：通过 11 项，未过 0 项 ==
```

产物 `visual-worldbox-76` 含 6 张 854×480 PNG（near/mid/far × huizi/city）、`pixel-readings.txt`、`pixel-bands-gate.txt`、`client.log`、`png-stats.txt`。

### D. `/worldbox view pixel` 三机位读数

```
近段(NEAR) vhh=150.8 画布=214x120 一格投影=1.591px 平滑采样=关 精灵=画 世界锁死=否
中远段(MID) vhh=321.1 画布=1024x1024 一格投影=0.748px 平滑采样=关 精灵=画 世界锁死=是
最远段(FAR) vhh=601.0 画布=1024x1024 一格投影=0.399px 平滑采样=开 精灵=不画 世界锁死=是
```

城市区三机位读数与上表完全一致（`pixel-readings.txt` 六行）。中远段画布 = 1024×1024 ✓；最远段一格投影 0.399 < 1 ✓；最远段 `精灵=不画`、`平滑采样=开` ✓。

## 事故与修复（验收中暴露）

1. **世界锁死 uniform 静默失效（首轮云端红）**：首轮 run 48187404754 三机位读数全对，但 MID 回字判据距离只有 12.3（<25）。用 numpy 统计图上亮盘位置发现 MID/FAR 的画面是「整张 1024 画布被拉伸铺满屏幕」（亮盘落在 125,70，与 `vUv` 直通映射吻合），即 `WorldLocked` 恒 0。根因：`ShaderInstance` 的 `uniformMap` 只由 shader JSON 的 `uniforms` 数组建成（`parseUniformNode` → `updateLocations`），GLSL 里声明但 JSON 没声明的 uniform，`safeGetUniform()` 静默返回 `DUMMY_UNIFORM`（**不报警告**），`set()` 全是空操作 → 值恒为 GL 默认 0。修复：`sandbox_post.json` 补 7 个声明，并新增 `ShaderUniformDeclarationTest` 扫全部 shader 对防复发。复跑 run 48194225025：MID 距离 190.7、FAR 213.2，三档全过。
2. **精灵正交口径**：最初 `pixelsPerBlock = artWidth/(2*vhh)` 会让精灵着色器把房子算成几千格（正交画布上 `dist` 是相机离地高度，不是透视距离），改成传相机离地高度后正常。
3. **判据脚本自身 3 个 bug**：`cli '/worldbox view pixel'` 的 JSON 回显与日志行一起进 `$()` 导致读数解析成 None；回字采样键名写错（`near/mid/far` 而非 `*huizi`）；屏幕→世界 z 轴公式上下镜像（原式 `vhh*(1-(py+0.5)/h*2)`，正确 `vhh*((py+0.5)/h*2-1)`，靠回字对称才没早期暴露）。均已修。

## 编号冲突与偏离（工单 vs 实际）

- **GATES 号段**：工单说「从 G270 起（spec 称已查最大 G269）」，实际主检出 `/d/app/小游戏mod/GATES.md` 已被其它任务用到 **G356**，本轮新段从 **G357** 起（追加在文件末尾，不改已有条目）。
- **ADR 编号**：工单建议 `0018-sandbox-pixel-bands.md`，但 `0018-resident-individuals.md` 已占用；按项目规则「编号取目录现有最大号 +1」定为 `0022-sandbox-pixel-bands.md`（ADR 内已注明）。
- **回字测试**：工单写 `/fill` 铺 64×64 回字，但远景地形来自生成器密度函数（`SandboxHeightmapFactory` 探针 y=64/96，不读真实方块），`/fill` 不会进远景高度图。改用上帝捏地形 `/worldbox sculpt`：先 `flatten 56 0` + `raise 56 32` 铺 64×64 亮板（雪色），再沿外框（半边 28、环宽 8）与内框（半边 12、环宽 8）逐片 `lower 4 32` 下挖到海床色，形成「亮板 + 深色回字环」——判据用环区 vs 留空区色差代替像素级形状匹配。
- **GATES.md 不在 git 里**（历史 commit `79a2301` 把它移出仓库），所以只写主检出工作区文件，不进本 PR。

## 没做到的

无。六个条目全部落地；A/B/C/D 四项门禁全部 EXIT=0（B 仅 `SandboxSimTest.perf()` 墙钟抖，按工单重跑一次原样报读数）。
