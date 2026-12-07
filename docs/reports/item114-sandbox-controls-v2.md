# 沙盒操控第二轮（Item 114）：按视角段分层 + 滚轮方向对调

> 工单：Item 114（`specs/worldbox-sandbox-controls-v2.md`）。ADR 0016 修订 0013 §1/§5。
> 分支 `YuMo/sandbox-controls-v2`，起点 `45e51ef`（origin/master，含 `bd104fa`）。
> 2026-12-07 10:42 二次 rebase 到 `origin/master` `5c688da`（AI 参谋接线合并后）：GATES.md 冲突一律取
> master 版（186 行，含 G256/G257），只在末尾追加本单门禁段（旧 G165–G178 历史段不带回）；
> rebase 后 HEAD `7ca88a9`。（首次 rebase 的基是 `0ffb293`、HEAD `0e2a4a9`，已随 master 前滚作废。）
> 本文每条门禁都附原始日志行或截图文件名；截图在 `docs/debug_shots/controls2/`。

## 0. 一句话结论

俯瞰段与近景段彻底分层：天上左键拖画面/短按点选、右键完全不拦；地面（近景段）抓鼠标、
画准星、左右键和抬头低头全交还原版；滚轮两段都能升降相机，且方向按拍板对调
（上滚 = 降低靠近、下滚 = 抬高拉远）。平移换算取活正交半高配活 fov（77°），
不再读配置 70°，200 px 的拖动就是 200 px 的地面位移。

## 1. 三条拍板怎么落的

| 拍板 | 落点 |
|---|---|
| 滚轮上滚 = 相机降低 | `SandboxCameraController.onMouseScrolling`：`scrollStep(delta > 0 ? -1 : +1)`；`scrollStep(+1)` 仍是抬高 |
| 俯瞰段右键不干任何事 | `SandboxInputHandler.onMouseButton` 只让左键进手势，右键 `return` 不 cancel，交还原版 |
| 近景段回原版 | `MouseHandlerMixin` 只在 `ViewPhase.overview` 拦 `grabMouse`；`GuiMixin` 只在俯瞰段拦准星；`SandboxInputHandler.gestureAllowed` 只认俯瞰段；`SandboxCameraController` 只在俯瞰段钉 yaw/90° |

视角段判定只有一处：`ViewPhase`（问 `ViewState.phase()`），三个文件都不写高度阈值。

## 2. 平移比例的坑（Item 64 的遗产）

旁观者飞行时活投影 fov 是 77°（原版把配置 70° 乘 1.1）。旧实现用配置值算
「一格像素多少世界」，拖 200 px 只走 176 px（差 1.14 倍）。本轮：

- `LiveFov` 订阅 `ViewportEvent.ComputeFov`，只认 `usedConfiguredFov()==true` 的世界投影事件，
  暴露当前活 fov；`GameRendererMixin` / `FarTerrainClient` / `NameplateRenderer` 一并改用。
- `SandboxCameraController.panPixels` 取 `ProjectionMorph.viewHalfHeight(eyeY, sea, LiveFov.fovY())`
  配屏幕高像素算 `worldPerPixel`，同时把活投影矩阵 `m11` 反解值打进日志做对照。
- 验收主证据用「拖前拖后同一参考点的屏幕投影」，相位相关与像素差只作辅助
  （近景正俯视地面接近纯色，像素差天然接近 0，不能单独当判据）。

## 3. 门禁读数

### 3.1 构建与自动化门禁（G114-1 ~ G114-4）

环境：headless 槽 `mcgate.cmd acquire --holder sandbox114 --kind headless --hold 30` →
`ACQUIRED slot=headless-1`，两轮 GameTest 跑完 `RELEASED slot=headless-1 holder=sandbox114`。

| 门禁 | 命令 | 原始读数 |
|---|---|---|
| G114-1 | `./gradlew build --console=plain` | `BUILD SUCCESSFUL in 11s`，`7 actionable tasks: 3 executed, 4 up-to-date` |
| G114-2 | `./gradlew test --no-build-cache --rerun-tasks --console=plain` | `BUILD SUCCESSFUL in 13s`；`build/test-results/test/*.xml` 汇总 44 个套件 `tests=341 failures=0 errors=0 skipped=0`（含 `CameraDragMathTest` 16 例）。修完 §5 第 3 条后重跑：`BUILD SUCCESSFUL in 14s`，45 个套件 `tests=347 failures=0 errors=0 skipped=0`（多了 `OverviewOrientationTest` 6 例） |
| G114-3 | `./gradlew runGameTestServer --console=plain`（1024） | `.tmp-g114/gametest-1024.log` 末行 `All 81 required tests passed :)`，`BUILD SUCCESSFUL in 1m 34s` |
| G114-4 | `size` 改 512 后同上 | 改前 `sed -n '19p'` → `	size = 512`；`.tmp-g114/gametest-512.log` 末行 `All 81 required tests passed :)`，`BUILD SUCCESSFUL in 49s`；跑完还原 `	size = 1024` |

### 3.1.1 rebase 后复跑（2026-12-07 10:42 ~ 10:45，基 `5c688da`，HEAD `7ca88a9`）

| 门禁 | 命令 | 读数 |
|---|---|---|
| G114-1 | `./gradlew build --console=plain` | `BUILD SUCCESSFUL in 16s`，`7 actionable tasks: 4 executed, 3 up-to-date`（日志 `.tmp-sandboxv2/build2.log`） |
| G114-2 | `./gradlew test --no-build-cache --rerun-tasks --console=plain` | `BUILD SUCCESSFUL in 15s`；`build/test-results/test/*.xml` 汇总 50 个套件 `tests=370 failures=0 errors=0 skipped=0`（比首次 rebase 后多 2 个套件 11 例，来自 master 侧 advisor 接线；`CameraDragMathTest` 16、`OverviewOrientationTest` 6 仍全过；日志 `.tmp-sandboxv2/test2.log`） |
| G114-3 | 1024 档 GameTest | **本机未复跑**（visual 槽被扩容任务独占、空余内存一度只有 0.8 GB，低于「headless 起 JVM 前 ≥ 2 GB」），改由 PR 的 CI `game-test` job 覆盖：run 47738139173（HEAD 9b5b845）`game-test` 3m7s `pass`，日志 `[02:53:08] ========= 86 GAME TESTS COMPLETE IN 1.238 min`、`All 86 required tests passed :)` |
| G114-4 | 512 档 GameTest | `sed -n '19p'` 改前 `	size = 1024` → `	size = 512`；日志 `.tmp-sandboxv2/gametest-512-r2.log` 含 `========= 86 GAME TESTS COMPLETE IN 29.23 s`、`All 86 required tests passed :)`，`BUILD SUCCESSFUL in 49s`；跑完还原 `	sed -n '19p'` = `	size = 1024` |

环境：headless 槽 `mcgate.cmd acquire --holder sandbox-v2-headless --kind headless` →
`ACQUIRED slot=headless-1 holder=sandbox-v2-headless hold=40min`，512 档跑完
`mcgate.cmd release --holder sandbox-v2-headless --kind headless` → `RELEASED slot=headless-1 holder=sandbox-v2-headless`。
近景段两条真窗口门禁（§5 第 1 条与新增的「滚轮不切物品栏」）本轮没拍：协调方 2026-12-07 10:27 指示本机
visual 槽归视觉槽扩容任务独占（`holder=visual-spike-nodp`），本线停止抢槽、不做假读数，等对方喊槽空了再补。

### 3.2 滚轮方向（G114-5）

入口：`mcadb call client.control state=ai` → `call client.createWorld name=g114 seed=114
gamemode=creative` → `call mc.runCommand command="execute as Dev run worldbox enter"` → 切
`client.control state=human` 后，用 `.tmp-g114/wheel.ps1 -ProcId <pid> -Delta ±120 -Count N`
往窗口发 `WM_MOUSEWHEEL`（`wParam` 高位是带符号的 `delta`：`-Delta +120` = 上滚、`-120` =
下滚；`-Mode post` 走 `PostMessage`）。判据只认 `run/logs/latest.log`（GBK，须 `iconv -f GBK
-t UTF-8`）里 `SandboxCameraController` 的 `滚轮 dir=… 相机高度=… 离海平面=…` 两行
（`dir=-1` = 上滚 = 降低、`dir=+1` = 下滚 = 抬高）。

| 动作 | 读数（`run/logs/latest.log` 原文） | 期望 |
|---|---|---|
| 基线 | `[worldbox] 操控 视角段=NEAR 相机高度=81.16 离海平面=15.16 鼠标grab=true 锁yaw=null 手势=空闲` | — |
| 上滚 1 格 | `[worldbox] 滚轮 dir=-1 相机高度=79.94 离海平面=13.94 步长=1.21 fov=77.00 视角段=NEAR` | 变小 ✔ |
| 下滚 1 格 | `[worldbox] 滚轮 dir=1 相机高度=81.06 离海平面=15.06 步长=1.12 fov=77.00 视角段=NEAR` | 变大 ✔ |
| 贴地下界 | `[worldbox] 滚轮 dir=-1 相机高度=68.00 离海平面=2.00 步长=1.95 fov=77.00 视角段=NEAR` | clamp 住 ✔ |

截图无独立证据（纯数值）；`fov=77.00` 全程不变，与 §2 一致。

### 3.3 天上右键不拖（G114-6）

命令 `mcadb call mc.runCommand command="execute as Dev run worldbox view drag gesture right
200 0"`，前后各拍一张 `docs/debug_shots/controls2/g114-6-right-before.png` /
`g114-6-right-after.png`；`PHASE_SHIFT` 用 `.tmp-g114/shift.py`（cv2 相位相关，裁掉上下
15%、左右 5% 避开 HUD）。

| 判据 | 读数 | 期望 |
|---|---|---|
| 日志 | `[worldbox] 拖拽手势 button=1 未接管（不是左键，交还原版）` | 相机 `相机XZ` 前后不变 |
| 日志 | `[worldbox] 拖拽手势 side=right 位移=(200.0,0.0) 被接管=false 相机XZ (512.500,512.500)→(512.500,512.500) 位移=(0.000,0.000) 视角段=OVERVIEW` | 同上 ✔ |
| 相位相关 | `PHASE_SHIFT dx=0.000 dy=0.000 response=1.0000` / `PIXEL_DIFF mean=0.000 max=0 changed_gt2=0.00%` | 位移 ≈ 0 px ✔ |

`response=1.0000` + `PIXEL_DIFF max=0` 就是逐像素全等（同图），比「≈ 0」更硬。

### 3.4 天上左键照旧拖（G114-7）

命令 `mcadb call mc.runCommand command="execute as Dev run worldbox view drag gesture left
200 0"`，前后各拍 `g114-7-left-before.png` / `g114-7-left-after.png`。**主证据**（同一点
世界坐标前后一致）：拖前 `picktest 213 120` → `ground=(514,512)`，拖后 `picktest 313 120` →
`ground=(514,512)`；两个落点屏幕坐标差 100 GUI px（200 窗口 px ÷ guiScale 2），正好落在
同一世界点上 —— 说明 200 px 的拖动 = 200 px 的地面位移，1:1。辅助：`PHASE_SHIFT dx=199.576`
（≈200 px，dy 因近景俯视地面大面积纯色、response 只有 0.0378 不可信，只当辅助）。

| 判据 | 读数（`run/logs/latest.log` 原文） | 期望 |
|---|---|---|
| 日志（平移换算） | `[worldbox] 拖拽平移 dx=200.0 dy=0.0 worldPerPixel=1.5931 m11反解=0.5000 半高=382.35 fov=77.00 世界位移=(318.62,0.00) 相机XZ=(831.12,512.50) 视角段=OVERVIEW` | `worldPerPixel` 用活 fov 77 算 ✔ |
| 日志（手势） | `[worldbox] 拖拽手势 side=left 位移=(200.0,0.0) 被接管=true 相机XZ (512.500,512.500)→(831.124,512.500) 位移=(318.624,0.000) 视角段=OVERVIEW` | 被接管 = true ✔ |
| picktest 主证据 | `点选测试 screen=(213,120) hit=city:1 ground=(514,512) halfHeight=382.35`（拖前）；`点选测试 screen=(313,120) hit=city:1 ground=(514,512) halfHeight=382.35`（拖后） | 同一世界 (514,512) ✔ |
| 相位相关 | `PHASE_SHIFT dx=199.576 dy=-54.113 response=0.0378` | dx ≈ 200 px ✔ |

`worldPerPixel=1.5931` 与 `m11反解=0.5000` 差 3.19 倍，查清了：**不是比例定义不同，是那一次
读到的矩阵不是世界投影**。离线探针（临时 JUnit，跑完已删）用同一个半高 382.35、aspect
854/480、窗口高 480 算：

```text
PROBE ortho m00=0.0014700167 m11=0.0026154048 m22=-4.8828725E-4 m23=0.0 m33=1.0
PROBE worldPerPixel=1.5931250254313152 m11反解=1.5931249713272415
PROBE persp m11=1.2571723 反解=0.0033143161950248213 fovY反解=76.9999979041587
PROBE blend(0.614) m11=0.4868744 反解=0.008557990835492774
```

纯正交时 `worldPerPixelFromM11` 与 `worldPerPixel` **逐位相等（1.5931250）**，所以两者定义
本来就是一致的。`0.5000` 只在 `|m11| = 2/240` 时出现 —— 也就是高度按 **GUI 尺度（240）** 打出
来的那张正交矩阵，再乘上窗口像素高 480 得到的 0.5。客户端指令是从聊天里发出的、跑在渲染之后，
`RenderSystem.getProjectionMatrix()` 那时已经被后一趟 GUI 绘制的矩阵覆盖掉，所以这一格读到的是
GUI 投影而不是世界投影。结论：平移实际用的是 `viewHalfHeight` + `LiveFov`（工单要的「活 fov」
那条路），1:1 由 picktest 主证据坐实；`m11反解` 这一格只当反向自查用，读数为 0.5 属正常现象，
不是缺陷。建议（留给下一轮）把它改名为 `m11反解(非世界投影,仅参考)` 或直接删掉，别让后人再对一次。

### 3.5 近景段回原版（G114-8）

把相机降到 `离海平面` < 80（`view info` 的 `视角段=NEAR`），切 human 后截图
`g114-8-near.png`，准星用 `.tmp-g114/cross.py`（PIL 数，不看图）。准星检测改成「中心轴像素
与 16 px 外环中位数差 > 40」，因为原版准星是 `Gui.renderCrosshair` 的反色混合（blend），
不是纯白：

| 判据 | 读数 | 期望 |
|---|---|---|
| 准星 | `g114-8-near.png: size=854x480 bg=(79,124,34) cross_px=22 bbox=(426, 230, 441, 247)`（中心十字，纵向 18 px、横向 20 px）；对照 `g114-6-right-before.png: cross_px=0 bbox=None` | 近景段有准星 ✔ |
| 视角段 | `[worldbox] 操控 视角段=NEAR 相机高度=142.77 离海平面=76.77 鼠标grab=true 锁yaw=null 手势=空闲` | `NEAR` ✔ |
| 鼠标 | 同上，`鼠标grab=true`（`近景段抓回鼠标 grabbed=true` 在 05:36:04.542 也打了） | `true` ✔ |
| 投影 | `[worldbox] 投影 PERSPECTIVE weight=0.00 halfHeight=61.07 pitch=90.0 yaw=0.0 active=true fov=77.00（活）` | `PERSPECTIVE`（正交权重 0）✔ |
| 朝向 | 05:36:04.537 `[worldbox] 沙盒相机放开朝向 yaw=0.0 pitch=90.0（近景段交还原版）`；`onComputeCameraAngles` 之后不再钉，抬头低头交还原版（0011 §5 的「渐变一开始就不钉俯仰」也满足） | 不再钉 yaw ✔ |

**坑（已实证）**：反编译 1.21.11 `Gui.renderCrosshair` 开头先判相机视角（非第一人称直接
return），再判 `GameType.SPECTATOR`——是旁观者时必须 `canRenderCrosshairForSpectator(
hitResult)` 为真才画。`/worldbox enter` 把玩家切了旁观者且 `canHurtPlayer()` 为 false，
**旁观者模式下原版自己就不画准星**；G114-8 拍图前（05:36:05）先 `mc.runCommand
command="gamemode creative Dev"` 再降近景段，否则会把「旁观者不画准星」误判成「GuiMixin
在拦」。`mcadb call mc.runCommand command="..."` 走服务器控制台等级 4 执行，是唯一能打服务端
指令的口子（`worldbox enter` 在客户端 `/worldbox` 树里没有，用 `mcadb command` 会直接
`unknown_command`）。

### 3.6 近景段滚轮仍升降（G114-9）

近景段 `.tmp-g114/wheel.ps1` 朝抬高方向（下滚 `-Delta -120`）滚 12 格，逐条记
`SandboxCameraController` 的 `滚轮` 日志（`run/logs/latest.log`）：

| 判据 | 读数 | 期望 |
|---|---|---|
| 单调 | 12 行 `相机高度` `148.91→155.54→162.71→170.44→178.80→187.82→197.57→208.09→219.46→231.74→245.00→259.32`，`离海平面` 同步 `82.91→193.32` | 单调变大 ✔ |
| 视角段 | 前 6 行 `NEAR`、第 7 行 `NEAR(渐变中)`、第 8 行起 `OVERVIEW` | 最终进 OVERVIEW ✔ |
| fov | 12 行全 `fov=77.00` | 全程不变（77）✔ |

（原工单写「上滚 12 格」，按协调方 05:44 的口径修正为「朝抬高方向滚（下滚）」，拍板 1
与 ADR 0016 §1 为准。）

**「滚轮不切物品栏」这一条只有代码级证据（待补：需窗口）**：`onMouseScrolling` 在 `scrollStep` 之前
无条件 `event.setCanceled(true)`，原版 `MouseHandler.onScroll` 见 canceled 即不再走物品栏切换，
所以滚轮在两段都只动相机。本轮没有留「滚前/滚后 `点选 selected` 一致」的实测读数，列为待补
（判据：`view info` 打两行 `点选 selected=%s:%d`，12 格前后相等）。

## 5. 未覆盖 / 存疑（如实记）

1. **「近景段左键整段不接管」没有客户端实证（待补：本机视觉槽被扩容任务独占）。** 05:40 那次客户端在
   最后一条滚轮日志后消失（`run/logs/latest.log` 停在 `[worldbox] 滚轮 dir=-1 相机高度=126.16
   离海平面=60.16`，无 `crash-report`，进程不在表里；当时全机可用内存掉到 0.8 GB、`visual` 槽被别人
   占着 —— 判为抢槽 / 内存压力杀掉）。rebase 后仍拍不了：协调方 2026-12-07 10:27 下令本机 visual 槽
   归视觉槽扩容任务独占（`holder=visual-spike-nodp`，pid 25476），本线不许起客户端、不许排队。这条目前
   只有代码证据：`SandboxInputHandler.gestureAllowed = screen==null && level!=null
   && ViewPhase.overview(minecraft) && !ViewTransition.active()`（过渡拦截是 rebase 时并进来的），
   近景段 PRESS/RELEASE/帧轮询三处都从这里放行，且 `onRenderFramePre` 里 `!gestureAllowed`
   直接 `reset()`；`debugGesture` 撞上它时打 `拖拽手势 button=0 未接管（NEAR）` 并返回 `false`。
   要补实测就等对方喊槽空（判据：`view drag gesture left 200 0` → `被接管=false 视角段=NEAR`）。
   「近景段滚轮不切物品栏」同批待补（判据：近景滚 12 格前后 `view info` 的 `点选 selected=` 相等）。
2. **`m11反解` 那格日志的读数不可当世界比例用**（见 §3.4）。`worldPerPixelFromM11` 本身没
   错（离线探针：纯正交时与 `worldPerPixel` 逐位相等 1.5931250），错在取值时机 ——
   `RenderSystem.getProjectionMatrix()` 在客户端指令执行时返回的是后一趟 GUI 绘制的矩阵。
   不属于本单门禁，但日志容易误读，**已按协调方 2026-12-07 06:03 拍板改名**为
   `m11反解(非世界投影,仅参考)=`，`SandboxCameraController` 类注释与 `panPixels` 的
   javadoc 同步改口径；§3.4 抄的原始日志行是改名前的，字段位置不变。
3. **进俯瞰时把 90° 存进 `savedPitch`（已修）**：进俯瞰前玩家视角是 `-0.0`，但 05:36:04
   `放开朝向 pitch=90.0` 说明 `savedPitch` 存进去的是 90。根因不在 `enterOverview` 的语句
   顺序，而在 `client/OverviewCameraLock.java` —— 它用
   `NeoForge.EVENT_BUS.register(...)` 在 `WorldBoxModClient` 构造里**手工**注册，比
   `SandboxCameraController` 的 `@EventBusSubscriber` 自动注册更早进总线，于是同一帧它先把
   `xRot` 写成 90，控制器再读 `getXRot()` 就拿到 90。修法（协调方拍板）：
   - 朝向存档抽成纯类 `client/ui/OverviewOrientation.java`（`enter` 只在第一次进入时存档、
     重复调用不覆盖，`exit` 交还并清空，`clear` 直接丢），控制器持有一个实例；
   - `enterOverview` 先存档再 `lockPlayerRotation`，日志多打一格
     `存档 yaw=%.1f pitch=%.1f`；
   - **删掉 `client/OverviewCameraLock.java`** 及 `WorldBoxModClient` 里的注册行 —— 它是
     第二个写 `xRot=90°` 的地方，俯瞰段钉死由 `lockPlayerRotation`（每帧
     `overviewCameraLocked()` 时）唯一承担，覆盖面不变；
   - 新增单测 `OverviewOrientationTest` 6 例，钉住「进俯瞰再回近景 pitch 与进入前同值」
     「重复 `enter` 不覆盖存档」等。
   判据 `./gradlew test --no-build-cache --rerun-tasks`：45 套件 `tests=347 failures=0
   errors=0 skipped=0`（比 §3.1 的 341 多这 6 例）。

## 6. 复现步骤

```text
D:/app/mc-ai-scaffold/bin/mcgate.cmd acquire --holder sandbox114 --kind headless --hold 30   # 自动化门禁
D:/app/mc-ai-scaffold/bin/mcadb.cmd launch --project <工区> --port 25599 --hold 60         # 客户端
D:/app/mc-ai-scaffold/bin/mcadb.cmd stop  --project <工区> --port 25599
```

收工说明：本轮客户端（pid 35596，world `g114`）在 05:40:45 后自行消失，没有走到
`mcadb.cmd stop`；之后 `mcadb devices` 里同一 serial `Dev` / 端口 25599 已被别的工区
（world `uiscale`）复用，**别照抄 `stop --port 25599` 去收工**，先 `mcadb devices` 看
`WORLD` 这一列是不是自己的再停。

补拍两条近景段门禁时注意：视觉槽是全机唯一，先 `mcgate.cmd acquire --holder <名字> --kind visual
--hold 30 --run-dir <工区>\run` 拿槽（visual 槽**必须**给 `--run-dir`，否则 mcgate 拒绝），拿到后
`mcadb.cmd launch --project <工区> --port 25640 --hold 30 --timeout 900 --no-gate --gate-holder <名字>`
（已经自己持槽时加 `--no-gate --gate-holder`，别让它再抢一次）。
