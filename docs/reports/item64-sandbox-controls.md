# Item 64 沙盘鼠标操控 报告

- 分支：`YuMo/sandbox-controls`（fork 点 `ae7ef22`，之后合并 master `fa1933a`，提交 `b432bc0`）
- 功能提交：`2f6b415`（`沙盒鼠标控制`，主体）+ `e9a0483`（`沙盒退出还原朝向`，二次修订与退出还原）+ `b432bc0`（合并最新 master：对局框架第二批、联盟加成）+ 文档提交（GATES / 报告）
- 工作目录：`C:\Users\Administrator\orca\workspaces\小游戏mod\sandbox-controls`
- 环境：MC 1.21.1 / NeoForge 21.1.268 / Java 21（`C:/Program Files/Java/jdk-21.0.11`）
- 实机门禁 holder：`item64-controls`；客户端调试端口 `25614`（aiscaffold 实例 `Dev`）
- 沙盘参数：海平面 `SEA_LEVEL=66`，棋盘 1024（门禁另一档 512）

工单：`specs/worldbox-sandbox-controls.md`；ADR：`docs/adr/0013-sandbox-pointer-controls.md`、`docs/adr/0011-orthographic-sandbox-camera.md`、`0009-view-state-machine.md`。

## 1. 四件事各自落在哪

| 工单要求 | 落点 |
| --- | --- |
| ① 沙盘里释放鼠标、并且不许再抓回去 | `src/main/java/com/yumo233/worldbox/mixin/MouseHandlerMixin.java:27` `@Inject(method = "grabMouse", at = @At("HEAD"), cancellable = true)`，沙盘维度 `ci.cancel()`；只拦「抓回」，`releaseMouse()` 一个字没动；`src/main/java/com/yumo233/worldbox/client/ui/SandboxCameraController.java:95` `onRenderFramePre` 里兜底 `releaseMouse()` |
| ① 准星不画但不许开 hideGui | `src/main/java/com/yumo233/worldbox/mixin/GuiMixin.java:28` `@Inject(method = "renderCrosshair", at = @At("HEAD"), cancellable = true)`；`options.hideGui` 全程没碰（AUI 顶部条、左上选中面板照常画） |
| ② 滚轮改相机离地高度 | `SandboxCameraController.java:147` `onMouseScrolling`（`screen == null` 且沙盘才吃，`setCanceled(true)`）→ `:178` `scrollStep`：`step = max(0.5, 相对高度 × 0.08)`，`target = clampCameraY(eyeY ± step)`，`player.setPos(..., y, ...)`；fov 只读不写 |
| ② 高度夹取 | `SandboxCameraController.java:202` `minCameraY = sea + 2`、`:207` `maxCameraY = sea + 2048 / tan(fov/2)`、`:213` `clampCameraY`（先保证 max ≥ min 再夹） |
| ② 新高度喂给既有判定 | `SandboxCameraController.java:233` `feedImmediatePhase`：只按 `ViewState` 已有的 `overviewAbove` / `nearBelow` 阈值算该在 OVERVIEW 还是 NEAR，再用 `force()` 送到目标段；状态机的阈值、停留时间、渐变时长一行没改 |
| ③ 按下-拖动-松开状态机 | `src/main/java/com/yumo233/worldbox/client/ui/SandboxInputHandler.java:88` `onMouseButton`（PRESS→`beginPress`、RELEASE→`finishGesture`）、`:190` `extend`（每帧 `RenderFrameEvent.Pre` 推进）、`:218` `finishGesture` |
| ③ 位移 < 4 px 算点击 | `CameraDragMath.java:37` `CLICK_PIXEL_THRESHOLD = 4.0`、`:125` `isDrag`（`hypot(dx, dy) >= 4.0`）；阈值只按「按下到松开的总位移」判，跨过阈值那一刻把整段位移一次性补上，之后逐帧增量 |
| ③ 左键拖平移 / 右键拖只转 yaw → **二次修订后左右键都只平移** | `SandboxInputHandler.java:225` `applyDrag` → `SandboxCameraController.java:268` `panPixels`（取主相机高度算 halfHeight、焦距算每像素格数，只写 XZ）；yaw 的旋转换算已从 `CameraDragMath` 删除 |
| ③ 左键点击点城、右键点击交原版 | `SandboxInputHandler.java:254` `pickAt`（窗口像素 → GUI 坐标 → `ScreenProjector.pick(..., 40.0)` → `SimSelectPayload`），没命中就 `SELECT_NONE`；右键点击不拦，`releaseVanillaKey` 把原版按键状态放掉 |
| ④ 俯瞰段俯仰钉死 90° | `SandboxCameraController.java:130` `onComputeCameraAngles`（`ViewportEvent.ComputeCameraAngles`，在 `Camera#setup` 里、所有角度来源都得过这一关）：`event.setPitch(90)`、`event.setYaw(lockedYaw)`、`event.setRoll(0)`；`:300` 同时把玩家实体 `setXRot(90)` 钉住，旁观者飞行方向才跟着正 |
| ⑤ 换算收进纯函数 | `src/main/java/com/yumo233/worldbox/client/ui/CameraDragMath.java`：`worldDelta`、`worldPerPixel`、`focusDistance`、`isDrag`、`windowToGui`、`guiToWindow`，无 Minecraft 依赖 |
| 调试口 | `src/main/java/com/yumo233/worldbox/client/ViewCommands.java` 的 `view` 树：`info` / `picktest` / `force` / `mixin` / `ortho` / `mouse` / `grab` / `pitch` / `yaw` / `wheel` / `drag` / `click` / `candidates` |
| 实机取证脚本 | `tools/sandbox_controls_shots.sh`（`health` / `up` / `world` / `enter` / `mouse` / `grab` / `wheel` / `sweep` / `dragpan` / `dragright` / `click5` / `pitchtest` / `locktest` / `shots8` / `leave`） |

`src/main/resources/worldbox.mixins.json` 的 `client` 列表加入 `MouseHandlerMixin` / `GuiMixin`（客户端类，不能放服务端 `mixins` 列表）。

## 2. 纯函数与单测

`CameraDragMath`（`src/main/java/com/yumo233/worldbox/client/ui/CameraDragMath.java`）：

- `worldDelta(dxPixels, dyPixels, guiScale, halfHeight, pitchDegrees, yawDegrees, distanceToFocus, screenHeightGui, fovYDegrees, ortho)` → `record GroundDelta(double dx, double dz, double worldPerPixel)`：纯正交时按 `2 × halfHeight / 屏幕高` 折算，透视时按 `2 × 距离 × tan(fov/2) / 屏幕高`；纵向按 `1 / max(0.2, |sin pitch|)` 拉伸（俯视时地面在屏幕上被压扁）。
- `windowToGui` / `guiToWindow`：窗口物理像素 ↔ GUI 缩放坐标，窗口尺寸 ≤ 0 时原样返回（最小化时不会把点击乘成 0）。
- `isDrag`：`hypot >= 4.0`。

单测：

- `src/test/java/com/yumo233/worldbox/client/ui/CameraDragMathTest.java` — 23 条（正交 yaw 0/45/90、纵向 `1/sin` 拉伸、pitch 退化夹取、符号方向、透视距离与 fov 正比、GUI 缩放还原、屏高翻倍、退化输入有限、`focusDistance`、`isDrag` 4.0 阈值两侧、斜拖两轴合成、平移不碰高度、左右键同一个公式、没有转 yaw 的换算）
- `src/test/java/com/yumo233/worldbox/client/ui/SandboxPickMathTest.java` — 8 条（正交相机 + 已知屏幕点 → 期望世界点/命中城，用实机同一组数：相机 `(512.5, 901.62, 512.5)`、`halfHeight=585.11`、GUI 427×240、海平面 66 → 城 `(512.5, 72, 512.5)` 落在 `(213.5, 120.0)`；40 px 阈值两侧；深度 0 与相机背后的点都被跳过；正交下同 XZ 不同高度投影位置相同）

读数：`CameraDragMathTest` `tests="23" failures="0" errors="0"`，`SandboxPickMathTest` `tests="8"` 同上，`ScreenProjectorTest` `tests="6"` 同上。

## 3. 门禁原始读数

完整门禁表见 `GATES.md` 的「沙盒鼠标控制门禁（G64-71 ~ G64-80，2026-12-06）」小节（编号加 `G64-` 前缀是为了躲开「对局框架门禁」已占用的 G80–G91）。

**合并 master 后的一行小结：** `build` 14s 绿；`test --no-build-cache --rerun-tasks` **315 条全绿（0 failures / 0 errors / 0 skipped）**；GameTest 1024 档 `70 GAME TESTS COMPLETE IN 1.005 min` / `All 70 required tests passed :)`；GameTest 512 档 `70 GAME TESTS COMPLETE IN 30.42 s` / `3 required tests failed :(` —— 这三条红全是 master 第二批 `GameFramework2GameTest` 的既有问题（干净 master `fa1933a` 单独跑同样红，详见 §4.2）。

### G64-80 全量回归（构建 / 单测 / GameTest 两档，2026-12-06 合并 master 后复跑）

分支先并入最新 master（本地 master 尖端 `fa1933a`：对局框架第二批 + 联盟加成；合并提交 `b432bc0`）。`origin/master` 当时停在 `b0fe9ee`（对局框架第一批），已在本分支早先的 `ba6b6b4` 合并里，所以这次多合进来的是 `fc5a8b4` 的第二批与 `7895ada` 的联盟加成。

```
./gradlew build --console=plain
BUILD SUCCESSFUL in 14s

./gradlew test --no-build-cache --rerun-tasks --console=plain
BUILD SUCCESSFUL in 13s
build/test-results/test 合计 315 tests / 0 failures / 0 errors / 0 skipped（40 个测试类）
（其中本单新增 CameraDragMathTest 23 条、SandboxPickMathTest 8 条）
```

GameTest 1024 档（`run/config/worldbox-common.toml` 第 19 行 `size = 1024`）：

```
========= 70 GAME TESTS COMPLETE IN 1.005 min ======================
All 70 required tests passed :)
BUILD SUCCESSFUL in 1m 26s
```

GameTest 512 档（第 19 行改 `size = 512`，跑完还原 1024）：

```
========= 70 GAME TESTS COMPLETE IN 30.42 s ======================
3 required tests failed :(
BUILD FAILED in 54s
```

云端复核：同一份 master `fa1933a` 推到临时分支 `tmp/master-check-fa1933a`、用同一个 workflow 跑了一遍（run `47626508452`），build 绿、1024 档 `All 70 required tests passed`；512 档内部同样这 3 条红（`game_place_rejects_bad_spot` 等），`3 required tests failed :(`、`BUILD FAILED in 1m 34s`。但要小心：`.github/workflows/build.yml` 里 `./gradlew runGameTestServer ... | tee` 没有 `set -o pipefail`，gradle 的失败码被 `tee` 吞掉，所以这个 run 的结论仍是 success —— 云端「绿」不构成 512 全绿的证据。

512 的三条红全部来自 master 第二批新增的 `GameFramework2GameTest`（`game_place_rejects_bad_spot` / `game_place_two_players_starts_running` / `game_place_command_and_click_payload`），失败原因都是「玩家 A 落子应成功，实际：不可建立：水里」。已把同一份 master（`fa1933a`）单独检出到临时 worktree、`-Dsandbox.size=512` 跑了一遍，同样 3 条红（`70 GAME TESTS COMPLETE IN 40.37 s` / `3 required tests failed :(` / `BUILD FAILED in 1m 6s`），证明是 master 自带的、与本单无关；详见 §4。

### G64-79 既有画面不回退（静态证据）

```
git diff --stat ba6b6b4 -- '*SandboxPixelRenderer.java' '*FarSpriteRenderer.java' '*NameplateRenderer.java' '*ui/SandboxHud.java'
（输出为空；基准用本分支起点 `ba6b6b4`，因为本地 `master` 在我们建分支后又被别人合了 `fa1933a`，拿它对比会把别人的改动算到我们头上）
```

同命令对 `far/`、`gametest/`、`sandbox/`、`sim/`、`net/` 五个包也是空输出：本单一行都没碰。
`SimSnapshot.java`、`build.gradle`、`gradle.properties` 相对 `ba6b6b4` 的 `git diff` 同样是空（没动版本号、没引依赖）。

## 4. 512 档 GameTest 的两处既有问题（都不是本单代码，本单不修）

### 4.1 `city_build_only_touches_sandbox` 与 `far_mesh_height_matches_terrain` 的顺序耦合（偶发红）

复现方式：把 `run/config/worldbox-common.toml` 第 19 行改成 `size = 512`，反复跑 `./gradlew runGameTestServer --console=plain`。同一个 batch（`defaultBatch`）里用例顺序每次不一样，只要 `city_build_only_touches_sandbox` 排在 `far_mesh_height_matches_terrain` 前面就可能红（早期连续 5 次红，唯一失败项固定）：

```
far_mesh_height_matches_terrain failed at <随机坐标>, -60, <随机>!
高度图和真方块对不上：格子 (112,176) 高度图 70，维度里最高固体方块上方是 66（差 4）
```

- 512 下采样点 `(112,176)` 恰好落在 `city_build_only_touches_sandbox` 建的城 #4（`(128,128)`，t3）的地坪范围内；这个用例跑完不复原地形（复原是另一个用例 `city_clear_restores_original_blocks` 干的）。
- 涉及代码 `src/main/java/com/yumo233/worldbox/gametest/FarMeshGameTest.java:71`、`CityBuildGameTest.java:224`、`SandboxHeightmapFactory`，与本单 `git diff` 全空；`GATES.md` 的旧记录里也有同一格 `70 vs 66`。
- 建议修法（给另开的单子）：① `city_build_only_touches_sandbox` 在 `finally` 里把建过的地块还原（复用 `city_clear_restores_original_blocks` 那条复原路径）；② 或让两条用例各用互不相交的固定坐标（`far_mesh_height_matches_terrain` 的采样点不要落在任何建城用例的地坪半径内）；③ 最稳的是给每条写地形的用例单独 batch，跑完强制重建沙盘。

### 4.2 `GameFramework2GameTest` 三条用例在 512 档必红（master 第二批自带）

复现方式：任意 master（`fa1933a`）工作区，`./gradlew runGameTestServer -Dsandbox.size=512 --console=plain`（或把 `worldbox-common.toml` 第 19 行改 512）；1024 档全绿，512 档固定这三条红：

```
game_place_rejects_bad_spot failed at <随机坐标>, -60, <随机>! 玩家 A 落子应成功
game_place_two_players_starts_running failed at <随机坐标>, -60, <随机>! 玩家 A 落子应成功，实际：不可建立：水里
game_place_command_and_click_payload failed at <随机坐标>, -60, <随机>! 指令落子后应算一个人选过，实际：0
```

- 根因在用例取点方式：`src/main/java/com/yumo233/worldbox/gametest/GameFramework2GameTest.java:394` 的 `settleableSpot(sim, sim.size()/4, sim.size()/4, null)` 只在 `SandboxSim` 的空壳地形上判可建；512 档它给出 `(128,132)`，而真实沙盘维度该格是水，`GameService.placePlayer` 按真实地形拒掉，于是「玩家 A 落子应成功」直接红。1024 档四分之一点 `(256,256)` 刚好是陆地，所以一直绿。
- 云端同样复现：把 master `fa1933a` 单独推到临时分支 `tmp/master-check-fa1933a` 跑 workflow（run `47626508452`），512 档 `3 required tests failed :(`、1024 档全绿；说明这 3 条红与我们的单子完全无关，是 `c22333e 对局框架第二批` 自带的用例地盘问题。另外该 workflow 把 gradle 输出 `| tee` 而没有 `set -o pipefail`，gradle 的失败码被吞，run 结论仍是 success —— 云端「绿」不能当 512 全绿的证据，验收要看 512 档内部的 `GAME TESTS COMPLETE` / `required tests` 行。
- 这属于 `c22333e 对局框架第二批` 的用例，不在本单地盘；本单未改一行（`git diff ba6b6b4 1070028 -- src/main/java/com/yumo233/worldbox/gametest/GameFramework2GameTest.java` 为空）。
- 建议修法（给另开的单子）：`settleableSpot` 不要只看 `SandboxSim` 的空壳地形，改为查询真实沙盘维度的 `SandboxHeightmapFactory`/`level.getBlockState`；或把坐标按尺寸换算出确实的陆地（如从棋盘中心向外扫真实高度图）；或给这三条用例显式限制只跑 1024。

（实机部分见下节。）
## 5. 实机取证（2026-12-06 14:25–14:44，客户端 PID 19416，端口 25614）

环境：NeoForge 1.21.1 客户端 + aiscaffold（HTTP 25614），世界 `viewstate-2`，玩家 `Dev`（spectator），棋盘 3 城（玩家城 #1 `512,512`、AI 城 #2 `612,512`、#3 `612,612`），海平面 `SEA_LEVEL=66`。
取证脚本 `tools/sandbox_controls_shots.sh`（runbook `.tmp-gate/live-run.sh`，原始输出 `.tmp-gate/live2.out`）；截图全部只落盘、未在会话里 Read。

### G64-71 沙盒里鼠标自由

```
[worldbox] 鼠标 grabbed=false sandbox=true pitch=90.0 yaw=0.0 相机高度=68.00 离海平面=2.00 相机XZ=(512.50,512.50) 相机角=(0.00,90.00) 锁定yaw=0.00 拖动=false 按着=-1 阈值=4.0
[worldbox] 抓取测试 调 grabMouse() 之后 grabbed=false        ← 沙盘里调原版 grabMouse()，mixin 拦下
```

退出侧：`[worldbox] 沙盒相机解锁 yaw=0.0`；`leaveSandbox()` 会调 `mouseHandler.grabMouse()`，mixin 已放行。本机窗口焦点会被 Orca 抢走，
`isWindowActive()=false` 时原版自己不抓（`grabbed=false`）；把窗口抢到前台（`.tmp-gate/focus.ps1`）后读到 `抓取测试 调 grabMouse() 之后 grabbed=true`（14:33:24、14:38:03 两次），
证明退出路径没有本单造成的拦截。

### G64-72 准星不画、HUD 不关

`GuiMixin` 只 cancel `Gui#renderCrosshair`，`hideGui` 全程 false；截图 `docs/debug_shots/sandbox-mouse-1.png`（45 622 B，14:29）。

### G64-73 滚轮改高度、不改 fov

```
[worldbox] 滚轮 dir=1 steps=1 相机高度 68.00 → 68.50 fov=70.00
[worldbox] 滚轮 dir=1 steps=1 相机高度 68.50 → 69.00 fov=70.00
[worldbox] 滚轮 dir=1 steps=1 相机高度 69.00 → 69.50 fov=70.00
[worldbox] 滚轮 dir=1 steps=1 相机高度 69.50 → 70.00 fov=70.00
[worldbox] 滚轮 dir=1 steps=1 相机高度 70.00 → 70.50 fov=70.00
```

### G64-74 滚到底 / 滚回顶

```
底（下 ×72）：[worldbox] 滚轮 dir=-1 steps=1 相机高度 68.00 → 68.00 fov=70.00
              [worldbox] 投影 PERSPECTIVE weight=0.00 halfHeight=8.00 pitch=90.0 yaw=0.0 active=false
              [worldbox] 视角状态：NEAR（progress=0.000，静止）
顶（上 ×72）：[worldbox] 滚轮 dir=1 steps=1 相机高度 833.69 → 895.11 fov=70.00
              [worldbox] 投影 ORTHO weight=1.00 halfHeight=580.55 pitch=90.0 yaw=0.0 active=false
              [worldbox] 视角状态：OVERVIEW（progress=1.000，静止）
上限：[worldbox] 鼠标 … 相机高度=2990.85 离海平面=2924.85 …   ← 66 + 2048/tan(35°)，不再涨
```

### G64-75 / G64-76 拖拽只平移、朝向不动

```
左键横拖 200 px：相机XZ=(512.50,512.50) → (996.29,512.50)   相机角=(0.00,90.00) → (0.00,90.00)
右键横拖 200 px：相机XZ=(996.29,512.50) → (1480.08,512.50)  相机角=(0.00,90.00) → (0.00,90.00)
右键纵拖 200 px：相机XZ=(1480.08,512.50) → (1480.08,996.29) 相机角=(0.00,90.00) → (0.00,90.00)
```

+483.79 格 / 200 px = `2×580.55/480`，与 `CameraDragMath.worldPerPixel` 的正交公式逐位对上（物理屏高 480）。

### G64-77 点击与拖拽不打架

```
[worldbox] 候选 共 3 个（城 3 / 军队 0）halfHeight=2048.00
点城 #1 (270.19,148.35) → [worldbox] 点击模拟 gui=(270.2,148.4) 选中=1:1
点城 #2 (264.33,148.35) → [worldbox] 点击模拟 gui=(264.3,148.4) 选中=1:2
点城 #3 (264.33,142.49) → [worldbox] 点击模拟 gui=(264.3,142.5) 选中=1:3
左键拖 200 px 后仍无新的点选日志（选中停在 1:3）
右键单击：[worldbox] 拖拽模拟 松开 button=1 位移=0.0 判定=点击（不进 pickAt，选中不变）
```

棋盘只有 3 座城，工单写的「连点 5 座」按 3/3 全中执行；`pickAt` 用的是正交 `halfHeight=2048` 全棋盘投影，坐标由 `view candidates` 现算，不偏。

### G64-78 / G64-LOCK 俯仰与朝向锁

```
G78 俯瞰段：[worldbox] 俯仰写入 pitch 90.0 → 20.0（沙盘里下一帧必须被按回 90.0）
           2 秒后：[worldbox] 鼠标 … pitch=90.0 … 相机角=(0.00,90.00)
G78b 近景段：相机高度=461.38 时写同样的值，随后读数仍 pitch=90.0、相机角=(0.00,90.00)
G-LOCK 前：相机角=(0.00,90.00) 锁定yaw=0.00 相机高度=461.38 相机XZ=(3186.74,996.29)
        写 yaw 0.0 → 45.0、pitch 90.0 → 20.0，左右各拖 200 px + 滚轮上下各 3 格
G-LOCK 后：相机角=(0.00,90.00) 锁定yaw=0.00 相机高度=453.83 相机XZ=(3417.45,1226.99)
```

朝向一字不差，只有位置动了。锁的主防线是实体层 `SandboxCameraController.lockPlayerRotation`（每帧 `setXRot(90)`），
相机层 `ComputeCameraAngles` 里的 `setPitch/setYaw` 是兜底；整轮 `[worldbox] 沙盒相机 trap:` 触发 **0 次**——实体层先钉住了，兜底按设计不出声。

### G64-79 性能

```
[worldbox] 性能 fps=114 frameMs=1.46
```

基线 `docs/reports/item64-ortho-camera.md` G68：ortho on 平均 1.670 ms / off 1.607 ms。本单远在 +10% 以内。

### 8 张截图

| 文件 | 大小 | 时间 |
|---|---|---|
| `docs/debug_shots/sandbox-mouse-1.png` | 45 622 B | 14:29 |
| `docs/debug_shots/sandbox-wheel-low-1.png` | 41 151 B | 14:29 |
| `docs/debug_shots/sandbox-wheel-high-1.png` | 48 483 B | 14:30 |
| `docs/debug_shots/sandbox-drag-pan-1.png` | 48 483 B | 14:30 |
| `docs/debug_shots/sandbox-drag-pan-2.png` | 44 666 B | 14:30 |
| `docs/debug_shots/sandbox-drag-yaw-1.png` | 44 666 B | 14:30 |
| `docs/debug_shots/sandbox-drag-yaw-2.png` | 44 668 B | 14:30 |
| `docs/debug_shots/sandbox-exit-1.png` | 368 251 B | 14:43 |

同尺寸的几张是同一机位连拍（滚轮顶与拖拽前、拖拽后与 yaw-1 同帧），内容本来就应该一样；全部只 `curl -o` 落盘，未在会话里回看。
取景位置如实记：`sandbox-mouse-1` 在进沙盒原位（`512.5,512.5`）；`wheel-low-1` 在近景 68.00；`wheel-high-1` / `drag-pan-1` 在滚到顶的 `3186.74,996.29`；拖拽四张是在高机位连拖两次 200 px 之后拍的，相机已经平移到棋盘外（`→4737.56→6057.40`），画面里只剩远景，挪动的量以 `G64-75/76` 的 `相机XZ` 读数为准。

## 6. 二次修订（msg_20af1a320982）与实机中修掉的两个问题

1. **朝向全程锁死（pitch=90、yaw=进沙盒朝向）**：`SandboxCameraController.lockPlayerRotation` 每帧写 `setYRot(lockedYaw)+setXRot(90)`；相机层 `onComputeCameraAngles` 再夹一遍（`setYaw(lockedYaw)/setPitch(90)/setRoll(0)`，偏离时每 1 s 打一次 `[worldbox] 沙盒相机 trap:`）。
2. **左右键拖拽统一平移**：`SandboxInputHandler.applyDrag` 只调 `SandboxCameraController.panPixels(dx,dy)`；`CameraDragMath` 删掉 `yawDelta`，`DRAG_YAW_DEGREES_PER_PIXEL` 一并删除，单测 `noYawRotationHelperExists` 反射扫方法名钉死。
3. **退出沙盒朝向还原（实机发现）**：第一轮取证退出后玩家还顶着 `pitch=90 yaw=0` 看脚尖。修法：进沙盒时记 `savedYaw/savedPitch`（`沙盒相机锁定 yaw=… pitch=…（进沙盘前朝向 yaw=… pitch=… 已记下）`），`leaveSandbox()` 里 `restoreRotation()` 写回并打 `[worldbox] 沙盒相机还原朝向 yaw=… pitch=…`。第二轮实测：`沙盒相机还原朝向 yaw=0.0 pitch=0.0` → 出沙盘 `pitch=-0.0 yaw=0.0 相机角=(0.00,0.00)`。
4. **滚轮 `f ! java.lang.Integer`（实机发现）**：`ViewCommands.wheel()` 的格式串把 `options.fov().get()` 的 `Integer` 当 `%f` 打，改 `(double)` 后消失；本轮滚轮日志全部正常。
5. **点选坐标换算（实机发现）**：`SandboxInputHandler.pickAt` 统一按 `getGuiScaledWidth()/getScreenWidth()` 把窗口物理像素换 GUI 坐标；正交 `halfHeight` 也用物理屏高算，3 城点击全部命中。

已知环境行为（非本单问题）：本机 Orca 会话会抢窗口焦点，MC 失焦时原版 `grabMouse()` 本身就不生效，所以「退出后 grabbed=true」必须在窗口真前台时读；沙盒内的 `grabbed=false` 与前台/后台无关，是 mixin 拦下的。

## 7. 交付物清单

| 类别 | 路径 | 状态 |
|---|---|---|
| 主代码 | `src/main/java/com/yumo233/worldbox/client/ui/CameraDragMath.java`（纯函数） | 已提交 `2f6b415` |
| 主代码 | `src/main/java/com/yumo233/worldbox/client/ui/SandboxCameraController.java`（滚轮高度、朝向锁、平移、退出还原） | 本提交（二次修订 + 退出还原） |
| 主代码 | `src/main/java/com/yumo233/worldbox/client/ui/SandboxInputHandler.java`（按下-拖动-松开状态机、点选） | 已提交 `2f6b415` |
| Mixin | `src/main/java/com/yumo233/worldbox/mixin/MouseHandlerMixin.java`、`GuiMixin.java` | 已提交（`grabMouse` 拦截 + 去掉临时诊断） |
| 调试口 | `src/main/java/com/yumo233/worldbox/client/ViewCommands.java` | 已提交 `2f6b415` |
| 单测 | `CameraDragMathTest`（23）、`SandboxPickMathTest`（8） | 已提交 `2f6b415` |
| 门禁表 | `GATES.md` 的 G64-71 ~ G64-80 + G64-LOCK | 本提交 |
| 报告 | `docs/reports/item64-sandbox-controls.md` | 已提交（含合并 master 后 §3/§4 的新读数与 512 档两处既有问题） |
| 截图 | `docs/debug_shots/sandbox-*.png` 8 张 | 只在本机（`docs/debug_shots/` 在 `.gitignore:56`，不入库） |
| 取证脚本 | `tools/sandbox_controls_shots.sh` | 本提交（开发用，不参与构建） |

硬约束核对：没加任何依赖（`build.gradle` / `gradle.properties` 零改动）；`SimSnapshot.VERSION` 没动；
`SandboxPixelRenderer.java` / `FarSpriteRenderer.java` / `NameplateRenderer.java` / `ui/SandboxHud.java` 相对本分支起点 `ba6b6b4` 的 `git diff --stat` 为空（见 §3）；
退出沙盒 `SandboxCameraController.restoreRotation` 把朝向还回进沙盒前的值（实测 `还原朝向 yaw=0.0 pitch=0.0` → 出沙盘 `相机角=(0.00,0.00)`）。
