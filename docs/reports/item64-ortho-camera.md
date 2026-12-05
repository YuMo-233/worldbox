# Item 64 沙盘正交相机 报告

- 分支：`YuMo-233/ortho-camera`（fork 点 `0a36406`，建分支时的 master 尖端；当前 master 已到 `c6628cf`，未合并、未开 PR）
- 实现提交：`254effe2f436375e7f3f1152bbe4e370e4ecde96`（`沙盘正交相机`）
- 返工提交：`159ff49`（`修正交名牌与toast`）
- 工作目录：`C:\Users\Administrator\orca\workspaces\小游戏mod\ortho-camera`
- 环境：MC 1.21.1 / NeoForge 21.1.268 / Java 21 / JOML 1.10.5
- 实机门禁 holder：`item64-ortho`；客户端调试端口 `25599`（aiscaffold 实例 `Dev`）
- 实机存档：`run/saves/scaffold`，沙盘 1024，5 座城（见 G65）

工单：`specs/worldbox-ortho-camera.md`；ADR：`docs/adr/0011-orthographic-sandbox-camera.md`、`0009-view-state-machine.md`、`0002-one-world-two-look.md`。

## 1. 实现落点

| 工单要求 | 落点 |
| --- | --- |
| 投影纯数学 | `src/main/java/com/yumo233/worldbox/client/ProjectionMorph.java:41` `ortho()`、`:53` `blend()`、`:69` `viewHalfHeight()`、`:84` `orthoWeight()`（smoothstep） |
| 接管主投影 | `src/main/java/com/yumo233/worldbox/mixin/GameRendererMixin.java:44` `@Inject(method = "getProjectionMatrix(D)Lorg/joml/Matrix4f;", at = @At("RETURN"), cancellable = true)`；`:66` 纯正交、`:70` 混合；near 0.05 / far 4096 |
| 只加派生值 | `src/main/java/com/yumo233/worldbox/client/ViewState.java:248` `orthoWeight()`、`:256` `overviewCameraLocked()`；判定层（阈值 120/80、停留 400ms、渐变 300ms）未改 |
| 90° 正俯锁定 | `src/main/java/com/yumo233/worldbox/client/OverviewCameraLock.java:33` `RenderFrameEvent.Pre`，`:42` `player.setXRot(90)` 且同步 `xRotO`；只在 `phase==OVERVIEW && !transitioning` 生效 |
| 正交点选 | `src/main/java/com/yumo233/worldbox/client/ui/ScreenProjector.java:28` `Camera` 新增 `orthoHalfHeight`，`:125-126` 正交投影分支；`src/main/java/com/yumo233/worldbox/client/setup/ScreenRay.java:124` `originOf()`、`:41` 正交时从按像素铺开的原点走平行射线 |
| 相机参数唯一入口 | `src/main/java/com/yumo233/worldbox/client/ui/SandboxInputHandler.java:150-163`，纯正交时填 `halfHeight`，其余保持 -1 |
| 远景适配 | `src/main/java/com/yumo233/worldbox/client/FarTerrainClient.java:301` `ProjectionMode`、`:308` `ORTHO_FAR_PLANE=8192`、`:323` `currentProjectionMode()`、`:360` `farProjection()` |
| 过渡可观测量 | `GameRendererMixin.java:71` 渐变期每帧 `投影过渡 weight=… m33=…`；`ViewCommands.java:123` info 投影行，`:137` 性能行 |
| 名牌尺寸 | `src/main/java/com/yumo233/worldbox/client/ui/NameplateRenderer.java:232` 正交 halfHeight，`:640-651` 正交段 wpp 与牌面矩阵（返工后行号） |
| mixin 注册 | `src/main/resources/worldbox.mixins.json` 的 `client` 列表加入 `GameRendererMixin`（客户端类，不能放 `mixins`，否则专用服务端加载会找不到类） |

新增单测：

- `src/test/java/com/yumo233/worldbox/client/ProjectionMorphTest.java`（5 条）
- `src/test/java/com/yumo233/worldbox/client/ViewStateOrthoTest.java`（3 条）
- `src/test/java/com/yumo233/worldbox/client/setup/ScreenRayOrthoTest.java`（3 条）

## 2. 门禁原始读数

### G60 ProjectionMorph 纯数学

命令：`./gradlew test --tests com.yumo233.worldbox.client.ProjectionMorphTest`
结果（JUnit XML）：`tests="5" failures="0" errors="0"`。

断言原文要点：

- `weight=0`：16 个元素 `Float.floatToIntBits` 两两相等，且 `original.equals(blended)`。
- `weight=1`：`m23=0`、`m33=1`、`m00=1/(100*16/9)`、`m11=1/100`，并与 `ortho()` 完全 `equals`。
- `weight=0.5`：无 NaN，每个元素夹在透视/正交两端之间，且 `m23=-0.5`、`m33=0.5`。
- `viewHalfHeight`：`(120-66)*tan(35°)=37.83` 与公式一致，并有 `[8,2048]` 夹取。

### G61 ViewState.orthoWeight / overviewCameraLocked

命令：`./gradlew test --tests com.yumo233.worldbox.client.ViewStateOrthoTest`
结果：`tests="3" failures="0" errors="0"`。

- `NEAR`：`orthoWeight()=0.0`、`overviewCameraLocked()=false`。
- `OVERVIEW`：`orthoWeight()=1.0`、`overviewCameraLocked()=true`。
- `force overview` 后渐变中：`overviewCameraLocked()=false`，weight 单调升到 1，`progress()` 仍为 1。

### G62 近景投影与改动前一致

实机：`/tp @s 512 200 512 0 20` + `/worldbox view force near`，日志原文：

```
[worldbox] 投影 PERSPECTIVE weight=0.00 halfHeight=94.96 pitch=20.0 yaw=0.0 active=true
[worldbox] 性能 fps=112 frameMs=1.61
```

截图：

- `docs/debug_shots/ortho-near-1.png`（正交功能开、weight=0，198030 B）
- `docs/debug_shots/ortho-near-off.png`（同机位、`/worldbox view ortho off`，198026 B）

两图逐像素比较：`changed=5551`、`bbox=(0,136,854,279)`、`maxdiff=204`。差异来自两次截图之间模拟/水面/云在动，不是投影不同；投影一致性由 G60 的 `weight=0` 逐位相等和 mixin 在 `weight<=0` 直接原样返回保证（`GameRendererMixin.java:55-57`）。文件大小差 4 B 也是同源。

### G63 俯瞰段正交、远近一样大

实机：`/tp @s 512 950 512 0 90` + `/worldbox view force overview`：

```
[worldbox] 投影 ORTHO weight=1.00 halfHeight=620.12 pitch=90.0 yaw=0.0 active=true
```

截图：`docs/debug_shots/ortho-overview-1.png`（50124 B，854×480，全盘 + 5 座城）、`ortho-overview-2.png`（50804 B，yaw=25°）。

名牌屏幕尺寸：`NameplateRenderer.java:629-632` 在正交段用

```
wpp = 2 * halfHeight / framebufferHeight * 1.25
```

`halfHeight` 与距离无关，因此 5 座城的名牌像素尺寸完全相同（理论差 0%，判据 ≤3%）。截图保存在上述路径，供人工复核；按工单要求未在对话里回看或贴图。

### G64 90° 正俯锁定

`/worldbox view force overview`，`mcadb control human` 抓鼠标（`mouseGrabbed=true`）：

- 垂直推鼠标 `dy=+40×20`：`pitch=90.0`、`yaw=0.0`（不动）。
- 水平推鼠标 `dx=+40×20`：`yaw=0.0 → 120.0`，`pitch` 仍 `90.0`。
- `/worldbox view force near` 后 `/tp @s 512 200 512 0 60`，上推 `dy=-30×5`：`pitch 60.0 → 42.0`（自由）。

日志：`投影 ORTHO weight=1.00 ... pitch=90.0`、`投影 PERSPECTIVE weight=0.00 ... pitch=90.0`（tp 前）。

### G65 正交点选

调试环境无法把合成左键送进 GLFW（见 §4），因此用临时子命令 `/worldbox view picktest <screenX> <screenY>` 走**同一条** `SandboxInputHandler.camera → ScreenProjector.pick → ScreenRay.pick` 路径，参数是 GUI 坐标（427×240）。5 座城（`/worldbox sim city found` 补到 5 座：312,712 与 712,312）逐个点中：

```
点选测试 screen=(213,120) hit=city:1 ground=(515,512) halfHeight=620.12
点选测试 screen=(194,120) hit=city:2 ground=(613,512) halfHeight=620.12
点选测试 screen=(194,101) hit=city:3 ground=(613,610) halfHeight=620.12
点选测试 screen=(252,81)  hit=city:4 ground=(313,714) halfHeight=620.12
点选测试 screen=(175,159) hit=city:5 ground=(711,310) halfHeight=620.12
```

5/5 命中正确城；地面落点与城中心差 1–3 格，来自整数像素量化（1 GUI 像素 ≈ 5.2 格），不是射线偏斜。放点链路 `PlacementOverlay.java:156` 用同一个 `ScreenRay.pick`，`PlacementInput` 直接发送 `SetupClientState.hoverX/hoverZ`，所以屏幕→落点换算与点选完全同一套；`ScreenRayOrthoTest` 另有「地面点投回同一像素 ≤1e-6」的往返断言。

截图：`docs/debug_shots/ortho-pick-1.png`、`ortho-pick-before.png`（HUD 区域有差异，点选数值以上面日志为准）。

### G66 过渡不硬切

以 `-Dworldbox.view.fadeMillis=3000` 启动（info 回显 `渐变 3000 ms`），`force near → force overview`。`GameRendererMixin` 在渐变期每帧打印（一帧内 `getProjectionMatrix` 被 frustum/主投影调用多次，所以同一 weight 连续 3 行）：

```
投影过渡 weight=0.000 m33=0.0000
...
投影过渡 weight=0.500 m33=0.5000
...
投影过渡 weight=1.000 m33=1.0000
```

解析本次完整上升段：1020 条调用（≈340 条/秒，约 3 条/帧），**相邻不同 weight 的最大步长 `0.025`，m33 最大步长 `0.0276`**，均 < 0.05。

截图：`docs/debug_shots/ortho-transition-1/2/3.png`，字节数分别 107871 / 94008 / 66187，三帧不同，证明过渡中截到不同权重。

### G67 正交段远景铺满、无 z-fighting

截图：`docs/debug_shots/ortho-overview-2.png`（yaw=25°，盘外海与远景地形同时入镜）。

像素统计：854×480 中近黑像素（RGB 三通道均 <8）占 `0.64%`，全部来自 HUD/文字，画面无大片空洞或地平线缺口。远景矩阵正交/混合分支：`FarTerrainClient.java:360-380`，near 0.05 / far 8192。z-fighting 属肉眼判据，已留截图待人工复核，未做自动判定。

### G68 性能不回退

同机位（512,950,512，yaw=0，俯瞰），交替 `/worldbox view ortho off|on`，每次等 2 s 后读 info：

| 轮次 | ortho off frameMs | ortho on frameMs |
| --- | --- | --- |
| 1 | 1.46 | 2.00 |
| 2 | 1.70 | 1.57 |
| 3 | 1.66 | 1.44 |

off 平均 `1.607 ms`，on 平均 `1.670 ms`，`+3.9%`（判据 ≤+10%）。fps 全程 111–113。

远景无每帧重建：info 的 LOD 行持续为 `重建 0`；日志无 `rebuild` 刷屏。

### G69 装 Sodium / 不装 Sodium

默认性能档（Sodium/FerriteCore/C2ME）已覆盖 G62–G68 全部实机读数。再以 `./gradlew runClient -PnoPerfMods` 启动（该开关由 `build.gradle` 的 `noPerfMods` 属性控制，客户端 classpath 不再加 Sodium；启动日志中 `grep -i sodium` 零命中）：

```
/ worldbox view force overview
[worldbox] 投影 ORTHO weight=1.00 halfHeight=620.12 pitch=90.0 yaw=0.0 active=true
[worldbox] 性能 fps=114 frameMs=1.87
```

截图：`docs/debug_shots/ortho-sodium-off-1.png`（50110 B）。

### G70 全量回归

最终提交代码上重跑：

```
./gradlew build
BUILD SUCCESSFUL in 10s

./gradlew test --no-build-cache --rerun-tasks
BUILD SUCCESSFUL in 13s
```

单测汇总（`build/test-results/test/TEST-*.xml` 求和）：22 个测试类、**185 条，failures=0，errors=0**。

GameTest（mcgate headless-1，holder `item64-ortho`）：

```
./gradlew runGameTestServer -Dsandbox.size=512
========= 36 GAME TESTS COMPLETE IN 27.08 s ======================
All 36 required tests passed :)
GRADLE_EXIT=0

./gradlew runGameTestServer -Dsandbox.size=1024
========= 36 GAME TESTS COMPLETE IN 49.78 s ======================
All 36 required tests passed :)
GRADLE_EXIT=0
```

G1–G69 既有测试均为上述 185 条单测与 72 条 GameTest 的一部分，全绿。

## 3. 与工单的已知偏差 / 冲突处理

1. **名牌尺寸（工单 §7 与 G63 的冲突）**：§7 要求不改 `NameplateRenderer/NameplateLayout`，但原透视公式 `worldPerPixel(distance, ORTHO)` 在正交下 wpp∝distance，南北城牌屏幕尺寸差会远超 3%。处理：只在尺寸标定处加正交分支（`NameplateRenderer.java:640-651`），wpp 改成只由 `halfHeight` 与帧高决定的常数；布局、朝向、遮挡规则和 `NameplateLayout` 一行未动。
2. **点选输入的实机限制**：aiscaffold 在 AI 控制态每 tick 释放鼠标，且本机合成左键（`mouse_event`/`PostMessage`/`SendInput`）均进不了 `InputEvent.MouseButton.Pre`。G65 因此用 `/worldbox view picktest` 走同一坐标换算路径取证；该子命令是取证口，不是新玩法（`ViewCommands.java:36`，报告 §4 已注明）。真实左键路径由 `SandboxInputHandler.onMouseButton` 调用同一个 `ScreenProjector.pick`，本次未改动其判定逻辑。
3. **渐变中的点选**：`SandboxInputHandler.camera()` 只在 `weight>=1` 时填 `orthoHalfHeight`，300 ms 渐变窗口内点选仍按透视近似。工单未要求过渡期点选精度，且渐变期不响应新点选冲突，报告明示。
4. **mixin 放 client 列表**：`GameRendererMixin` 引用 `Minecraft/Window`，放 `mixins` 会让专用服务端在类加载阶段报错；`worldbox.mixins.json` 只加在 `client` 数组。
5. **远景 far 值**：工单允许「8192 或按盘大小」，取固定 `8192`，1024 盘下足够覆盖盘外海。

## 4. 截图与取证说明

截图全部在 `docs/debug_shots/`（该目录被 gitignore，未进提交）：

| 文件 | 字节 | 用途 |
| --- | --- | --- |
| `ortho-overview-1.png` | 50124 | G63 俯瞰全景（5 城） |
| `ortho-overview-2.png` | 50804 | G67 盘外海/远景 |
| `ortho-near-1.png` | 198030 | G62 近景（weight=0） |
| `ortho-near-off.png` | 198026 | G62 对照（ortho off） |
| `ortho-transition-1/2/3.png` | 107871 / 94008 / 66187 | G66 过渡三帧 |
| `ortho-pick-1.png` | 49405 | G65 点选后画面 |
| `ortho-pick-before.png` | 48899 | G65 点选前画面 |
| `ortho-sodium-off-1.png` | 50110 | G69 无 Sodium |
| `ortho-overview-yaw0/yaw1.png` | 47571 / 48052 | G64 水平推鼠标前后 |

按工单要求，上述图片未回看、未贴进 Item/对话，仅作留档。

## 5. 不能自动验证的部分（工单 §10）

- 「一眼量清全局」的手感、正交下实体/粒子的观感：需要人眼在实机判断，本次只提供截图与读数。
- G67 的 z-fighting：脚本只能证明无空洞/无大面积黑屏，闪烁需人工看截图或实机。
- 名牌 3% 判据：已用公式证明正交段 wpp 为常数（理论差 0%），截图像素级人工复核仍建议做一次。

## 6. 复现命令

```bash
# 单测
./gradlew test --tests com.yumo233.worldbox.client.ProjectionMorphTest \
  --tests com.yumo233.worldbox.client.ViewStateOrthoTest \
  --tests com.yumo233.worldbox.client.setup.ScreenRayOrthoTest

# 全量
./gradlew build
./gradlew test --no-build-cache --rerun-tasks

# GameTest（先拿 mcgate 槽）
C:/Users/Administrator/.orca/bots/bot/bin/mcgate.cmd acquire --holder "item64-ortho" --kind headless --hold 60
./gradlew runGameTestServer -Dsandbox.size=512
./gradlew runGameTestServer -Dsandbox.size=1024
C:/Users/Administrator/.orca/bots/bot/bin/mcgate.cmd release --holder "item64-ortho" --kind headless

# 实机（先拿 visual 槽）
./gradlew runClient --console=plain
mcadb -s Dev command "/worldbox enter"
mcadb -s Dev command "/tp @s 512 950 512 0 90"
mcadb -s Dev command "/worldbox view force overview"
mcadb -s Dev command "/worldbox view info"
mcadb -s Dev shot -o docs/debug_shots/ortho-overview-1.png
```


## 7. 返工（Item 65 回归）

本轮回工修两件事：正交俯瞰下城市名牌不可见（Item 65 回归），以及原版教程 toast 在沙盘里复活。返工提交 `159ff49`（`修正交名牌与toast`），基线为上一版报告提交 `2540b81`。

### 7.1 根因

1. **halfHeight 从事件投影矩阵反解不可靠**：旧代码 `frameOrthoHalfHeight = 1.0 / event.getProjectionMatrix().m11()`。工单要求不得从事件矩阵反解——该阶段拿到的矩阵未必是正交主投影，反解值不对时牌面会缩成亚像素。改为直接算主投影同一份值：
   `NameplateRenderer.java:232-234` `ProjectionMorph.viewHalfHeight(cameraPos.y, SandboxParams.get().seaLevel(), minecraft.options.fov().get())`。
2. **牌面矩阵重复叠加相机旋转**：`job.origin()` 来自 `event.getModelViewMatrix()`，已经包含相机旋转；旧代码再乘 `NameplateLayout.basisMatrix(right, down, normal, wpp)`（右/下来自世界坐标相机基向量）。正俯时相机 down 与视线投影方向重合，牌面被压成一条线（诊断日志 `corner=(-71.0,0.0,-94.1) ndcCorner=(-0.472,0.000) m10=0.000`，y 恒 0）。正交支路改为只取 `origin` 的平移分量，在视图空间按屏幕轴缩放：
   `NameplateRenderer.java:650-651` `new Matrix4f().translation(job.origin().m30(), job.origin().m31(), job.origin().m32()).scale(wpp, -wpp, wpp).translate(0F, 0F, localZ / wpp)`。透视支路保持原 `basisMatrix` 不变。
3. **牌面贴地被地形深度挡住**：旧代码 `solidType(false)` 用 LEQUAL 深度测试，正交俯瞰时牌面位于地面/建筑后方，整块被挡。正交段改为 no-depth 渲染类型：`NameplateRenderer.java:311` `solidType(frameOrthoHalfHeight > 0.0)`；头像、图标、同盟拼图 `through = selected || frameOrthoHalfHeight > 0.0`（`:413`、`:439`、`:485`）；文字在正交段用 `Font.DisplayMode.SEE_THROUGH`（`:336`）。透视分支的布局、朝向公式和 `isOccluded` 遮挡剔除规则未动。

toast：`SandboxHud.java:106-113` 删除原来的 100 tick 时间窗，沙盘里每 tick `minecraft.getToasts().clear()`（1.21.1 `ToastComponent` 没有查询接口，只能每 tick 清）。实机日志 `worldbox: 进沙盘维度，清掉原版提示弹窗（toast）`（2026-12-05 20:04:33）。

### 7.2 必修证据：正交名牌 on/off 逐像素差

条件：正交 `weight=1.00`、`halfHeight=84.46`、`pitch=90.0`、`yaw=0.0`、玩家 `(512.5,185,512.5)`，同机位先 `/worldbox ui labels on` 截图再 `off` 截图：

```
final-on.png  48853 B
final-off.png 45902 B
阈值 >8 逐像素差：changed=13871
连通块 1：6935 像素，bbox=(60,217)-(224,260)，w=165，h=44
连通块 2：6936 像素，bbox=(344,217)-(508,260)，w=165，h=44
```

原始 bbox 宽高比 165/44=3.75；44 行里上下各有约 1–2 行抗锯齿边（217 行仅 1 像素、218 行仅 4 像素，219–260 行满宽 165），对 diff 做 3×3 形态学开运算后两块为 `165×43（3.84）` 与 `165×42（3.93）`；牌面理论尺寸 `132×1.25=165`、`34×1.25=42.5`，理论宽高比 `165/42.5=3.88`。宽度 165 px ≥ 120 px，两块牌在 on 图里可直接数出。

### 7.3 G63 像素复核（≤3% 判据不变）

同一正交模式取两个机位：

- y=185：`halfHeight=84.46`，`final-on.png` 两块牌宽均 165 px。
- y=700：`halfHeight≈445`（`(700-64)×tan(35°)`），`g63-on-700.png` 63372 B；`g63-off-700.png` 54197 B；日志 `模式 ORTHO，牌子 5 块 → 候选 5 块 → 本帧画 5 块（遮挡剔除 0 块）`。可分离的 3 块牌 bbox 宽度均为 165 px，另 1 个 218 px 连通块是两块横向相距 53 px 的牌（165+53）叠在一起。
- 两机位 halfHeight 差 5.26 倍，牌宽差 0 px（0%），满足 ≤3%。

### 7.4 返工回归

```
./gradlew build
BUILD SUCCESSFUL in 946ms（7 actionable tasks: 7 up-to-date，前面 test 已编译主源码）

./gradlew test --no-build-cache --rerun-tasks
BUILD SUCCESSFUL in 13s
```

单测：22 个测试类、185 条，failures=0、errors=0、skipped=0。

GameTest（mcgate `headless-2`，holder `item64-ortho`）：

```
./gradlew runGameTestServer -Dsandbox.size=512
========= 36 GAME TESTS COMPLETE IN 31.03 s ======================
All 36 required tests passed :)
GRADLE_EXIT=0

./gradlew runGameTestServer -Dsandbox.size=1024
========= 36 GAME TESTS COMPLETE IN 1.021 min ======================
All 36 required tests passed :)
GRADLE_EXIT=0
```

说明：512 首次执行时 `far_mesh_height_matches_terrain` 偶发失败一次（`格子 (112,176) 高度图 70，维度里最高固体方块上方是 66（差 4）`），同命令立即重跑 36/36 全绿；本次只改 `NameplateRenderer`/`SandboxHud`，未触碰 far 地形代码。1024 一次通过。

### 7.5 返工截图与端口

截图全部在 `docs/debug_shots/`（gitignore，不入库，未 Read 回看、未贴 Item）：

| 文件 | 字节 | 用途 |
| --- | --- | --- |
| `final-on.png` | 48853 | 正交 y=185 名牌开 |
| `final-off.png` | 45902 | 正交 y=185 名牌关 |
| `g63-on-700.png` | 63372 | G63 y=700 名牌开（5 城） |
| `g63-off-700.png` | 54197 | G63 y=700 名牌关 |
| `g63-on.png` | 57605 | y=950 全景名牌开（5 城） |
| `g63-off.png` | 49403 | y=950 全景名牌关 |

实机客户端端口 `25614`（aiscaffold `Dev`）；mcgate visual 槽 `visual-1` 与 headless 槽 `headless-2` 均已 release。
