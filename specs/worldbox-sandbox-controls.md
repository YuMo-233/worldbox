# 工单：沙盒操控（释放鼠标 / 滚轮升降 / 左键拖平移 / 右键拖转向 / 俯瞰锁 90°）

状态：待做（2026-12-05 由主人 grill 定案）
上游：`docs/adr/0013-sandbox-pointer-controls.md`、`docs/adr/0011-orthographic-sandbox-camera.md`、`docs/adr/0009-view-state-machine.md`
Item：64（同一个单子，接在正交相机之后）

## 0. 一句话

沙盒维度里把鼠标从准星放出来：滚轮抬高压低相机、左键拖平移地面、右键拖左右转朝向、
俯瞰段俯仰钉死 90°，点选城/军队仍然是左键单击（靠 4 像素位移阈值和拖拽区分）。

## 1. 硬约束

- 不引新依赖；不改 `SimSnapshot.VERSION`；服务端代码（`sim/`、`net/SimSnapshot`）一律不碰。
- 只改客户端：`client/**`、`mixin/**`、必要时 `WorldBoxModClient`。沙盒维度判定沿用 `com.yumo233.worldbox.sandbox.SandboxDimension.isSandbox(level)`。
- 不改 `SandboxPixelRenderer`、`FarSpriteRenderer`、`NameplateRenderer` 的绘制逻辑（那是 Item 69 和其他单子的地盘）；本单只动输入、相机与俯仰锁。
- 不许动 `src/main/java/com/yumo233/worldbox/client/ui/SandboxHud.java`（AUI HUD 归 Item 65）。HUD 本来就是鼠标穿透（不写 `aui-mouse-events` meta），本单不需要改它。
- 离开沙盒维度必须回到原版行为：鼠标重新被抓、准星回来、俯仰自由。
- 截图只存盘到 `docs/debug_shots/`，**不许 `Read` 回看图片**，也不要把图贴到 Item，交付只列路径（看图归监工）。
- 起任何 MC JVM 前必须 `C:\Users\Administrator\.orca\bots\bot\bin\mcgate.cmd acquire --holder "<名>" --kind visual|headless --hold <分钟>`，放 `finally` 里 `release`；客户端端口用 **25614**（25609 是别的工区遗留）。

## 2. 鼠标释放（把指针还给玩家）

- 进沙盒维度：`minecraft.mouseHandler.releaseMouse()`，并且**拦住原版「点一下又抓回去」**：
  在 `MouseHandler#grabMouse` 注入（`@Inject(at = @At("HEAD"), cancellable = true)`），沙盒维度里直接 cancel。
- 鼠标自由时准星不画（沙盒里没有「瞄准」这回事）。可以用 `Minecraft#options.hideGui` 之外的路径：
  推荐在 `client/ui/` 加一个「沙盒里不画准星」的层（GuiLayer 或 `RenderGuiEvent` mixin，哪个干净用哪个），
  **不许直接把 `hideGui` 打开**（会把 AUI HUD 一起关掉，那是 Item 65 的行为）。
- 鼠标自由时视角不能被鼠标自动带动：确认 `mouseHandler.isMouseGrabbed()==false` 时 `turnPlayer` 不再生效；
  若原版仍会累积 dx/dy，用 `setIgnoreFirstMove` 或每 tick 清增量兜住，别留下「自由鼠标还能转头」的残留。
- 退出沙盒维度：`grabMouse()` 恢复原版；`screen != null`（打开菜单/背包/AUI）时照旧允许抓取与释放。
- 调试口：`/worldbox view mouse` 打印 `grabbed=… sandbox=… pitch=… yaw=… 相机高度=…`，供门禁取证。

## 3. 滚轮 = 抬高压低相机

- 监听 `InputEvent.Mouse.Scrolling`（`@OnlyIn(Dist.CLIENT)`，`EventBusSubscriber` 现有风格）；
  沙盒维度 + `screen == null` 才处理，`event.setCanceled(true)` 防止原版把滚轮当快捷键。
- 一次滚轮（`scrollDelta` 的符号）升降一步：步长 = `max(0.5, 当前相机离地高度 × 0.08)` 格，向上加、向下减。
- 夹取：下限 `海平面 + 2` 格（保证还在沙盒里，不钻进地形），上限对应 ADR 0011 的正交视野上限
  `halfHeight ≤ 2048`：`halfHeight = (cameraY - seaLevel) * tan(fovY/2)`，反解 `cameraY = seaLevel + 2048 / tan(fovY/2)`。
- **不改 fov、不改正交视野参数**（ADR 0011：视野永远是相机高度的函数），滚轮只动相机高度。
- 相机高度变化必须走「视角状态机已有的输入」：`ViewState` 的俯瞰/近景判定继续用它原有的阈值，
  但阈值比较的左值从「固定高度」改成「当前相机高度」。**不改状态机内部判定逻辑**（那是 Item 68 的），
  只把新的高度喂进去；`ProjectionMorph.viewHalfHeight(cameraY, seaLevel, fovY)` 已有，直接复用。
- 视角状态机有「防抖/停留」的话，滚轮要能立刻生效（玩家滚到底必须马上从俯瞰落进近景），
  允许滚轮一路走到 `ViewState` 的 `forced` 之外——实在需要就给状态机一个「手动升降」输入位，写进报告说明。

## 4. 左键拖平移地面 / 右键拖左右转朝向

状态机放 `client/ui/SandboxInputHandler.java`（现在只有「左键 PRESS 点城」）：

- `InputEvent.MouseButton.Pre` 的 `PRESS`：记下按下按钮、按下屏幕坐标、置 `dragging = false`，
  **不立刻选城**（选城挪到松开时判）。
- `InputEvent.MouseButton.Pre` 的 `RELEASE`：
  - 位移 `< 4.0` 屏幕像素算点击：左键仍按原逻辑点城/取消选中（`PICK_RADIUS_PIXELS = 40.0` 不变），
    右键交给原版（不拦截）。
  - 位移 `≥ 4.0` 像素算拖拽，本单处理，`setCanceled(true)` 不让原版收到这次按下/松开。
- 拖拽中（`InputEvent.MouseButton` 之外用 `ClientTickEvent.Post` 或 `InputEvent.Mouse` 移动事件读 `mouseHandler.xpos()/ypos()`）：
  - 左键：地面跟着手走。屏幕位移 → 世界位移的换算收成一个纯函数
    `client/ui/CameraDragMath.java`：
    `worldDelta(double dxPixels, double dyPixels, double guiScale, double halfHeight, double pitchDegrees, double yawDegrees, double distanceToFocus)`
    - 正交段：`worldPerPixel = 2 * halfHeight / screenHeight`，方向按 `yaw` 旋转到世界 XZ（zyx 右手系，跟 `NameplateLayout` 用的那套一致）。
    - 透视段：`worldPerPixel = 2 * distanceToFocus * tan(fovY/2) / screenHeight`（`distanceToFocus` 取相机到地面交点的距离，取不到就用相机离地高度）。
    - 平移时相机 XZ 直接位移，**不改 yaw/pitch**。
  - 右键：只改 `yaw`，`yawDelta = -dxPixels * 0.15` 度（灵敏度系数做成常量 `DRAG_YAW_DEGREES_PER_PIXEL = 0.15`，可调）。
    **俯仰一律不改**。
- 视角应用方式：不要直接写 `camera.setRotation`；沙盒相机已有自己的来源（正交段在 `GameRendererMixin` / `ViewState` 侧）。
  统一在 `client/ui/SandboxCameraController.java` 里维护「沙盒相机姿态」（yaw、pitch、离地高度），
  由它每帧把结果喂给现有相机路径；`SandboxInputHandler` 只发「平移多少 / 转多少」的意图。纯函数写单测。

## 5. 俯瞰段俯仰钉死 90°，近景段自由

- 沙盒俯瞰段（`ViewState` 判为 OVERVIEW，或 `orthoWeight() >= 0.5`）：pitch 每帧强制 90.0，
  右键上下拖、原版抬头低头一律无效（`view info` 里始终 90.0）。
- 近景段：pitch 由玩家控制，范围 [-90, 90]。
- 过渡期间不额外做姿态动画，交给 ADR 0011 的 300 ms 权重插值。
- 调试口：`/worldbox view info` 已有 pitch/yaw 打印，沿用。

> 上面的 90° 锁定是原始工单要求。俯瞰锁定期间，仅在近段像素档（视野半高 ≤ `sandbox.pixelBandNearMax`）应用倾角。中远和最远像素档用正北朝上的世界锁定画布，保持 90° 正俯，不叠加偏航偏移。 鼠标纵向输入仍不调俯瞰俯仰；倾角由 `worldbox-common.toml` 的 `sandbox.overviewTiltPitch` 和 `sandbox.overviewTiltYaw` 控制，两项可热重载。近景段仍由玩家控制俯仰。参见[沙盘正交相机](worldbox-ortho-camera.md)。

## 6. 门禁（写进 `GATES.md` 的 M6 节，编号 G71–G80）

| 编号 | 判据 | 怎么验 |
| --- | --- | --- |
| G71 | 沙盒里鼠标是自由的 | 实机：进沙盒后 `/worldbox view mouse` 打印 `grabbed=false`；点一下画面后仍是 `false`；退出沙盘维度后 `grabbed=true` |
| G72 | 准星不画、HUD 不被一起关掉 | 截图 `sandbox-mouse-1.png`：无准星，AUI 顶部条与左上选中面板都在 |
| G73 | 滚轮改的是相机高度不是 fov | 日志连续滚 5 格打印 `相机高度` 单调变化；`/worldbox view info` 里 fov 不变 |
| G74 | 滚轮能从俯瞰一路降到近景、也能升回俯瞰 | 日志：滚到底出现 `投影 PERSPECTIVE weight=0`，滚回顶出现 `投影 ORTHO weight=1`；无卡死、无抖动 |
| G75 | 左键拖平移地面 | 实机：按住左键横拖 200 px，地面横移、相机 yaw 不变；`CameraDragMathTest` 正交/透视两组单测（期望值手算 3 位小数） |
| G76 | 右键拖只转 yaw | 实机：按住右键横拖 200 px，yaw 变化约 `200×0.15=30°`（±3°）；上下拖 pitch 不变 |
| G77 | 点击与拖拽不打架 | 实机：左键单击仍选中鼠标下那座城（连续 5 座不偏）；左键拖 200 px 不改变选中；右键单击仍是原版使用物品 |
| G78 | 俯瞰段俯仰锁 90° | 实机：俯瞰时上下推鼠标 2 秒 `view info` 仍 `pitch=90.0`；降到近景后俯仰可自由变化 |
| G79 | 性能与既有画面不回退 | 俯瞰段帧时间与改动前同机位比 ≤ +10%；`SandboxPixelRenderer`、精灵、名牌三处代码 `git diff` 为空 |
| G80 | 全量回归 | `./gradlew build` 绿；`./gradlew test --no-build-cache --rerun-tasks` 全绿（禁止用 `cleanTest test`，会从 build cache 秒还原）；`runGameTestServer` 512/1024 各全绿（改 `run/config/worldbox-common.toml` 第 19 行 `size`，跑完还原 `size = 1024`）；G1–G70 不红 |

## 7. 截图清单（只存盘，不许 Read 回看）

`docs/debug_shots/` 下：

- `sandbox-mouse-1.png`：正交俯瞰，鼠标自由、无准星、AUI HUD 在
- `sandbox-wheel-low-1.png`：滚到底落到近景（真方块world）
- `sandbox-wheel-high-1.png`：滚回顶部全盘俯瞰
- `sandbox-drag-pan-1.png` / `sandbox-drag-pan-2.png`：左键拖前/拖后同一次拖拽（地面位移可见、朝向不变）
- `sandbox-drag-yaw-1.png` / `sandbox-drag-yaw-2.png`：右键拖前/拖后（朝向转了、俯仰不变）
- `sandbox-exit-1.png`：退出沙盘维度后（准星回来、鼠标被抓）

## 8. 不能自动验的部分

拖拽跟手感、滚轮步进顺不顺、右键转向灵敏度——这三条机器判不了，截图和日志只能证明「动了、动对了方向」，
手感归主人现场看。

## 9. 交付物

- 代码：`client/ui/SandboxInputHandler.java`（状态机）、`client/ui/SandboxCameraController.java`（相机姿态）、
  `client/ui/CameraDragMath.java`（纯函数换算）、mixin（`MouseHandler#grabMouse`、准星层）、必要时 `client/ViewCommands.java` 加 `view mouse`。
- 单测：`CameraDragMathTest`（正交/透视换算、yaw 旋转、阈值常量）。
- `GATES.md`：G71–G80 实测读数。
- 报告：`docs/reports/item64-sandbox-controls.md`（改了什么、每道门禁的原始输出、截图路径、没做的与为什么）。
- 提交：分支 `YuMo/sandbox-controls`（从 master 开），一个功能提交 + 一个报告提交。