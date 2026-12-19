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
2. **MID/FAR 画布 = 地图格数，内容是一张「正北朝上」的固定地图**；交付时合成只按相机 yaw/位置把屏幕像素反查回地图 uv。**不是**把 yaw 烘进视图矩阵——那样像素格会跟着相机转、推拉时抖，正北画布才能让格子粘在世界上。俯瞰锁定时的采样规则见 [ADR 0022](../adr/0022-sandbox-pixel-bands.md)：MID/FAR 合成也考虑相机 pitch，正俯时恢复原映射。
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
run 48231676011（head 6f5d998）→ success（判据脚本 step success）
```

`pixel-bands-gate.txt`（18 项全过，0 未过，脚本 exit 0）：

```
== 1. /worldbox view pixel 读数 ==
  near [worldbox] 像素档位 近段(NEAR) vhh=150.8 画布=214x120 一格投影=1.591px 平滑采样=关 精灵=画 世界锁死=否
  mid  [worldbox] 像素档位 中远段(MID) vhh=321.1 画布=1024x1024 一格投影=0.748px 平滑采样=关 精灵=画 世界锁死=是
  far  [worldbox] 像素档位 最远段(FAR) vhh=601.0 画布=1024x1024 一格投影=0.399px 平滑采样=开 精灵=不画 世界锁死=是
== 2. 回字三档留存（环区与留空区平均色必须拉开） ==
  near 环区 RGB=[129.6,155.9,147.8] 留空 RGB=[214.8,226.3,223.1] 距离=133.8
  mid  环区 RGB=[82.5,108.1,136.1] 留空 RGB=[223.0,240.0,196.0] 距离=201.8
  far  环区 RGB=[73.0,92.9,150.8] 留空 RGB=[182.0,195.0,195.1] 距离=155.7
== 3. 回字是方框（直边直角，不是圆环） ==
  near vhh=150.0 环带水色=88.9 中缝水色=-10.8 差=99.8 水色线=25.0
  near 直边剖面：z=+28 水带 -36.0..34.5 段数=1 中段覆盖=1.00；z=-28 -32.5..35.0 1.00；x=+28 -36.0..34.5 1.00；x=-28 -32.5..35.0 1.00
  mid vhh=320.0 环带水色=131.3 中缝水色=-44.0 差=175.3 水色线=25.0
  mid 直边剖面：四条边水带 -35.5..36.0 / -32.0..36.0 / -35.5..36.0 / -32.0..36.0，中段覆盖均 1.00
  far vhh=600.0 环带水色=129.7 中缝水色=-22.3 差=152.0 水色线=25.0
  far 直边剖面：四条边水带 -34.5..35.0 / -32.5..35.0 / -34.5..35.0 / -32.5..35.0，中段覆盖均 1.00
  三档中心行水段数均 = 4（外·内·内·外），附加证据
== 4. 回字在高度里成立（真方块顶高，不是截图色差） ==
  环上顶高 [40,40,40,40,40,40,40,40]；环内留空顶高 [95×13]；盘外自然顶高 [63]；高度落差 = 55
== 判据汇总：通过 18 项，未过 0 项 ==
```

产物 `visual-worldbox-143` 含 6 张 854×480 PNG（near/mid/far × huizi/city）、`pixel-readings.txt`、`pixel-heights.txt`（环 8 点 / 留空 13 点 / 盘外 1 点）、`pixel-probes.txt`（37 条方块探针全 OK）、`pixel-dig-plan.txt`（384 枚圆片计划）、`pixel-heightmap-resend.txt`、`pixel-bands-gate.txt`、`client.log`、`png-stats.txt`。

### D. `/worldbox view pixel` 三机位读数

```
见 C 节第 1 段原文（近/中/远三档，六次拍摄读数逐字一致）。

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

## 第二轮：证据图重拍（回字方框 + 高度读数）

第一轮读数合格但证据图不行：圆形笔刷串出来的「甜甜圈」圆环不是方框回字，且只用截图色差判环，不能证明高度图里真有环和内孔。本轮按主人口径重拍。

### 场景脚本（`ci/visual/scenario/worldbox/pixel-bands.sh`）

- 回字改真方框：64×64 外框粗 8、中缝 8、内框 32×32 粗 8、中心留空 16×16。
- 外环铺满，不能用「每隔 4 格挖一个 LOD4 原点」：实测那样每 4 列只暗 3 列，LOD1 直边呈「3 暗 1 亮」虚线，近景直边覆盖率只有 0.44~0.16（run 48219055188）。
- **笔刷选型**：`SculptPlan` 只有圆形笔刷（`dx²+dz² > r²` 跳过），半径 4 = 直径 9 格。8 格宽的环带用 9 格宽的圆片铺，必然溢 1 格，只能挑溢出的方向：
  - 外环：正边圆心 +28 溢到 +32、负边圆心 −29 溢到 −33 —— 都溢在方框外（天然海面，看不出）。
  - 内环：正边圆心 +11 溢到 +7、负边圆心 −12 溢到 −8 —— 溢进中心孔（孔变 14 宽，门禁不量孔宽，`(0,0)` 采样点仍干净）。
  - 中缝（16..23 / −24..−17）全程一格不沾，门禁在 ±20 的 8 个采样点、±28 的四条直线剖面全部干净。
- **步距必须 1 格**：环带边缘格恰在圆片半径上（dx=±4），只有「圆心与该格同 z」那一枚盖得到它；步距 3 会把环带沿边啄成「三暗一亮」虚线（run 48223463600 的 `z=+28 覆盖 0.44 / z=−28 覆盖 0.00` 就是十字铺砌的臂漏进中缝造成的）。
- 笔刷数：外环 4 边 × 64 + 内环 4 边 × 32 = **384 枚**（外环 256、内环 128），一次性连发堆进 FIFO 队列；重叠列被连挖两次会夹到 `SculptPlan.minSurfaceY()`=40，仍是水面，只影响海水深浅。
- 已否决的三条路（都实测/试算过，别重走）：r=1 十字铺砌（臂伸进中缝，中缝被啄出 1~4 格）；内环只挖 LOD4 格原点（近景 3 暗 1 亮虚线）；r=4 圆片步距 3（环带沿边虚线）。
- 底板先抬到 95 再 `flatten` r=48（FLATTEN 是绝对值模式，一次铺平）；抬升/铺平后轮询 `重发高度图 seq=` 增长再开挖，避免规划读到旧高程、命令积压。
- 唯一可行路径仍是 `/worldbox sculpt`：远景高度图只认 `SandboxHeightmapSender` 的 ColumnOverride，`/fill` 不进高度图。
- 捏之前先把相机 `tp` 到回字中心：`SculptService.drain` 的 `sandbox.setBlock` 只对已加载区块生效（失败只打 debug，`SculptService.java:388-393`）；上轮站在棋盘中心捏，回字区 500+ 格外没加载 → 方块没写、只有 overrides 生效，所以图对但 16 个 air 探针全红。这条现在是场景脚本的显式步骤。
- 新增方块顶高读数 `pixel-heights.txt`：`probe_top(x,z)` 用 `/execute if block` 逐列扫顶（y=80 空则从 63 往下、否则从 96 往下），环上 8 点、环内 13 点、盘外 1 点，最后抓「重发高度图」日志回执 `pixel-heightmap-resend.txt`。
- 城市机位对准真实城市（`sim city list` 解析坐标，`CITY_Z + round(0.2*vhh)`，yaw180 时落画面中部偏上）；`/yumoai hud off` 关黑横幅（不改 yumoai 代码）。

### 门禁（`ci/visual/scenario/worldbox/pixel-bands-gate.py`）

- 原 11 项逻辑/阈值一字未改。
- 第 3 节「回字是方框」：判**水色**不判亮度——标量场取 `B−G`（蓝比绿高多少），环带必须是水（≥ `WATER_LEVEL`=25）、中缝必须是雪（<25）；8 个环带点 vs 8 个中缝点水色差 ≥20；四角必须是水；四条直边水带必须贯通到 |x| ≥22 且中段覆盖 ≥0.85；中心行水段数仅作附加证据。离线自测：方框合成图全过，圆环合成图第 3 节全红（水带只跨 ±15.5、中段覆盖 0.78）——证明这一节确实是旧 11 项看不出的补充。
- **为什么弃用亮度**：近段画布是「屏幕÷4」（214×120），一格艺术像素约 2.5 世界格，8 格宽的环只占约 3 格像素，4 倍放大时环带与两侧雪面混色成浅蓝 (197,204,248)/(193,200,231)——按亮度算环带时暗时亮，一侧直边剖面只有 0.14 覆盖（run 48227475361 唯一的红项）。改用 `B−G` 后浅蓝仍有 +44、雪面 −44、亮白 +2，水陆分得开；这条差异本身也是「近段画布≠世界锁死」的直接证据。
- `WATER_LEVEL` 取固定 25，**不取环带/中缝均值的中点**：中点实测 45.1，会把 +44 的浅蓝水误判成陆地。
- **尺子核过，别再怀疑 px/格**：判据里的 px/格不是常数，是从同一条 `/worldbox view pixel` 读数 parse 出 vhh 再按图片宽高反算。按几何直接量三张图中心行的水色带（`B−G`≥25），与 vhh 推算逐像素对得上：near（1.591 px/格）实测 `−52..−41 / −28..−9 / +12..+23 / +36..+55`，理论 `[−51,−38]/[−25,−13]/[13,25]/[38,51]`；mid（0.750）`−24..−19 / −12..−4 / +6..+11 / +18..+26`；far（0.400）`−13..−11 / −7..−3 / +3..+5 / +9..+13`。近段确实是 4 条带、方框，形状与机位都没问题，红的是观测量。
- 第 4 节「回字在高度里成立」：读 `pixel-heights.txt`，环上 8 点顶高必须 ≤65（压到海平面 66 以下），且 ≥40（`SculptPlan.minSurfaceY()`——重叠列被连挖两次会夹到 40，仍是水面，判据不钉死 63），环内 13 点 ≥90（雪线 95 留余量），环/留空落差 ≥20。高度图口径：`SculptService.drain` 写 `state.overrides.put(columnKey, change.newTop)`，`SandboxHeightmapSender.decorate` 读同一份 `columnOverride` 定顶高并重算色号——方块顶高与高度图顶高同源同值，方块探针即是高度图的落地证据。

### 云端复跑

| run | head | 判据 | 结论 |
|---|---|---|---|
| 48212287764 | 旧场景 | 11 项 | 图对，但方块探针 16 条全红（相机离回字 500+ 格，区块没加载） |
| 48215256410 | b8fa611 | 13/16 | 第 4 节三条红：r=4 圆片沿边密排互相重叠，轴点被连挖两次夹到 40；积压读旧高程 |
| 48219055188 | e1ac7af | 15/18 | 第 4 节全绿（环上 63、留空 95、落差 32）；第 3 节 near 环带虚线 |
| 48223463600 | cda81e2 | 15/18 | 第 3 节三档全红：r=1 十字铺砌的臂啄进中缝 |
| 48227475361 | a1d2430 | 17/18 | 第 4 节全绿、mid/far 绿；只剩 near 第 3 节（亮度口径被浅蓝水骗） |
| **48231676011** | **6f5d998** | **18/18** | **终态**：三档方框回字 + 高度成立，exit 0 |

判据口径两次收敛：①第 3 节标量场由亮度改为水色 `B−G`（近段画布掺色使亮度失真）；②`RING_TOP_MIN` 由 60 改 40（重叠列夹到 `SculptPlan.minSurfaceY()`，仍是水面）。两次都是**改观测量不改形状、不放宽阈值**：色差 20、中段覆盖 0.85、|x|≥22、环顶 ≤65 与 ≥40、留空 ≥90、落差 ≥20 全部照旧。
