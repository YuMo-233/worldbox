# 沙盘正交相机（俯瞰段纯正交、固定 90° 正俯）

状态：待派工（前置 Item 65 / Item 68 已合入 master）
日期：2026-12-05
上游：主人 e396「现在不是有3级吗，3D一级，其他两级都是沙盒，沙盒模式纯正交，但是3D时候已经过渡时候沙盒会充当LOD的作用，这个时候变成透视的」
相关：**开工前先读** [ADR 0011](../docs/adr/0011-orthographic-sandbox-camera.md)、[ADR 0009](../docs/adr/0009-view-state-machine.md)、[ADR 0002](../docs/adr/0002-one-world-two-look.md)（「移动与缩放」已被 0011 修订）

## 0. 一句话

把沙盘的投影方式接进 `ViewState`：**近景段透视、俯瞰段正交**，俯瞰段相机固定在 90° 正俯、飞高飞低改变正交视野宽度，过渡段两块投影矩阵插值不硬切；配套修好正交下的点选和远景投影。

> 工单中的 90° 正俯是原始验收基线。俯瞰锁定期间，近段（视野半高 ≤ `sandbox.pixelBandNearMax`）与中远/最远（世界锁死画布）三档都应用倾角（Item 437 起）；MID/FAR 的世界锁死画布按相机 pitch 做反向映射，倾角为 0 时逐像素回到原正北朝上的 90° 正俯采样。

`worldbox-common.toml`（COMMON）中的两项角度可独立配置并热重载：

- `sandbox.overviewTiltPitch`：从 90° 正俯抬头的角度，默认 15°（相机 pitch 为 75°），范围 0–60°。
- `sandbox.overviewTiltYaw`：叠加在锁定 yaw 上的偏移，默认 -10°，范围 -180–180°；从上方看正值顺时针（向右），负值逆时针（向左）。

两项都设为 0 时，回到 90° 正俯和原锁定 yaw；倾角只改视角矩阵，不改正交投影。

## 1. 先看现状（别重复造轮子）

- `src/main/java/com/yumo233/worldbox/client/ViewState.java`：只有 NEAR/OVERVIEW 两态 + `progress`（0 近景 → 1 俯瞰）。它就是唯一的状态来源，**不许再起第二套俯瞰判定**。
- `src/main/java/com/yumo233/worldbox/client/ViewStateClient.java`：每帧 `onRenderLevelStage`（AFTER_SKY）里 `ViewState.get().update(...)`；`/worldbox view info|force overview|near|auto|mixin on|off` 在 `ViewCommands`。
- `src/main/java/com/yumo233/worldbox/client/FarTerrainClient.java:133` 用 `event.getProjectionMatrix()`；`:302 fovY()` 从投影矩阵 m11 反解；`:316 farProjection(base, boardSize, aspect)` 用 `new Matrix4f().perspective(...)` 重建小近裁剪大远裁剪；`:349 draw(event)` 从 `event.getModelViewMatrix()` 自己补 `-cameraPos`。**正交下 `fovY()` 反解会失效，必须一起改。**
- `src/main/java/com/yumo233/worldbox/client/ui/ScreenProjector.java`：`Camera` record 只有透视参数；`project()` 用 `depth * tanHalf`；`src/main/java/com/yumo233/worldbox/client/setup/ScreenRay.java:directionOf()` 也是透视射线。正交下这两处都会算错。
- `src/main/java/com/yumo233/worldbox/client/ui/NameplateRenderer.java` + `NameplateLayout.java`：已经自带 `PERSPECTIVE / ORTHO` 两套牌面朝向（Item 65），按俯角切换。**本单不许改名牌逻辑**，只需保证正交相机落地后自动切过去。
- `src/main/java/com/yumo233/worldbox/client/pixel/SandboxPixelRenderer.java:169` 也调 `FarTerrainClient.drawMeshes(modelView, event.getProjectionMatrix())`。
- 全库没有滚轮缩放（`git grep -n "mouseScrolled"` 零命中），缩放一直就是飞高飞低。**本单不引入滚轮缩放。**

## 2. 硬约束

1. 不改 `ViewState` 的判定层（阈值、停留、渐变逻辑一个字都不动），只在它上面派生新值；不许新建第二套「什么时候进俯瞰」的状态机。
2. 服务端代码不许 import 任何客户端类。
3. 不引新依赖，不动 `build.gradle` 的依赖块（JOML 已在 classpath）。
4. `sandbox_post.fsh` / 像素后处理 / 接缝 shader 一律不碰。
5. 所有门禁必须 512 与 1024 两种沙盘尺寸各跑一遍（改 `run/config/worldbox-common.toml` 第 19 行 `size`，跑完还原 1024）。
6. 实机截图只存 `docs/debug_shots/`，**不许 `Read` 回看图片、不许把图贴到 Item**（看图归监工）。
7. 起任何 MC JVM 前必须 `C:\Users\Administrator\.orca\bots\bot\bin\mcgate.cmd acquire --holder "<名>" --kind visual|headless --hold <分钟>` 拿槽，`finally` 里 `release`；拿不到就等，不许硬起。全机只允许一个窗口实例。
8. 不碰 `docs/adr/`、`CONTEXT.md`（已由监工写好）；工单、GATES.md、代码、报告是你的地盘。

## 3. 投影：ProjectionMorph（纯数学，可单测）

新建 `src/main/java/com/yumo233/worldbox/client/ProjectionMorph.java`（纯 Java + JOML，不引用 `net.minecraft` 渲染类）：

- `public static Matrix4f ortho(float halfHeight, float aspect, float near, float far)`
  - 半宽 = `halfHeight * aspect`；标准 `Matrix4f.ortho(-halfW, halfW, -halfHeight, halfHeight, near, far)`。
- `public static Matrix4f blend(Matrix4f perspective, float weight, float halfHeight, float aspect, float near, float far)`
  - `weight <= 0` 原样返回 `new Matrix4f(perspective)`（逐位等于原版，G60 用）。
  - `weight >= 1` 返回纯正交。
  - 中间：两条矩阵逐元素线性插值（`m00/m11/m22/m23/m32/m33` 都会变；透视矩阵 m23=-1、m33=0，正交 m23=0、m33=1，插值后仍是合法投影）。
- `public static float viewHalfHeight(double cameraY, int seaLevel, double fovYDegrees)`
  - `(cameraY - seaLevel) * tan(fovY/2)`，夹在 `[8, 2048]` 格。
- `public static float orthoWeight(float progress)`：`progress <= 0 → 0`；`>= 1 → 1`；中间用 `progress * progress * (3 - 2 * progress)`（smoothstep），仅用于视觉平滑，**不改变 ViewState 的 progress**。

在 `ViewState` 加只读派生：
- `public float orthoWeight()` = `ProjectionMorph.orthoWeight(progress())`。
- `public boolean overviewCameraLocked()` = `phase() == OVERVIEW && !transitioning()`。

## 4. 投影接管（mixin）

新建 `src/main/java/com/yumo233/worldbox/mixin/GameRendererMixin.java`：

```java
@Mixin(net.minecraft.client.renderer.GameRenderer.class)
public class GameRendererMixin {
    @ModifyReturnValue(method = "getProjectionMatrix(D)Lorg/joml/Matrix4f;", at = @At("RETURN"))
    private Matrix4f worldbox$orthoProjection(Matrix4f original) { ... }
}
```

- 只在 `Minecraft.getInstance().level != null && SandboxDimension.isSandbox(level)` 且 `ViewState.get().orthoWeight() > 0` 时替换；否则原样返回。
- 用 `Minecraft.getInstance().getWindow().getWidth()/getHeight()` 算 aspect；fov 用 `Minecraft.getInstance().options.fov().get()`（度）。
- `near = 0.05F`、`far = 4096.0F`；`halfHeight = ProjectionMorph.viewHalfHeight(cameraY, SandboxParams.get().seaLevel(), fov)`。
- `cameraY` 用 `Minecraft.getInstance().gameRenderer.getMainCamera().getPosition().y`（1.21.1 API 名以实际编译为准）。
- add to `src/main/resources/worldbox.mixins.json` 的 `mixins` 列表（文件已存在，Item 68/65 建的）。
- **mixin 优先级必须与 Sodium 共存**：GameRenderer 的 `getProjectionMatrix` 不被 Sodium 覆盖，但仍要在装 Sodium 的默认性能档下实机验证一次（G69）。
- `getProjectionMatrix(double)` 返回后 GameRenderer 会 `RenderSystem.setProjectionMatrix`，所以世界里所有东西（地形、实体、粒子、天空）都走正交；GUI 不受影响。

## 5. 90° 正俯锁定

新建/修改客户端事件（建议放 `ViewStateClient` 或新 `OverviewCameraLock.java`）：

- `overviewCameraLocked()` 为真时，每帧 `RenderFrameEvent.Pre` 把 `minecraft.player.setXRot(90.0F)`，并同时把 `player.xRotO = 90.0F`（防插值抖动）。Yaw 不动，鼠标横向照常转地图。
- 从俯瞰段往回切时（progress < 1 或不再 locked）：**立刻停止强制**，不强行把玩家视角改回去；玩家可以自由抬头。俯仰从 90° 开始是允许的。
- 不改 `options.hideGui`、不改游戏模式、不动鼠标灵敏度设置。
- 正交段内如果玩家用 F5 切视角/坐船等，不影响锁定逻辑；如果 `player == null` 直接跳过。

## 6. 点选与屏幕投影（正交分支）

`ScreenProjector.Camera` 增加一个字段 `double orthoHalfHeight`（`<= 0` 表示透视，保持旧行为）：

- `project()`：`orthoHalfHeight > 0` 时 `ndcX = camX / (orthoHalfHeight * aspect)`、`ndcY = camY / orthoHalfHeight`，**不除以 depth**；深度仍返回 `dot(delta, forward)` 用于排序/遮挡。
- `ScreenRay.directionOf()`：正交时返回相机 forward（平行射线），不按屏幕点偏转；新增 `ScreenRay.originOf(camera, mouseX, mouseY)` 返回 `camera + right * ndcX * halfWidth + up * ndcY * halfHeight`。`pick()` 在正交时从 `originOf` 开始走。
- 所有构造 `ScreenProjector.Camera` 的地方都要填对：`SandboxInputHandler`（点城/军队）、`client/setup/*`（放城/放人/地形工具）、名牌剔除（如果用了）。**不许留 `0` 导致正交下还在用透视。**
- 纯数学单测覆盖：
  - 正交：给定格 (x,z)，`project()` 得到的屏幕坐标再 `ScreenRay.pick()` 必须回到同一格（误差 ≤ 1 格）。
  - 透视：老用例全部原样全绿。
  - 正交下屏幕中心点 = 相机正下方那格。

## 7. 远景投影与其它渲染

- `FarTerrainClient`：
  - `fovY()` 反解在正交下会得到垃圾值 → 新增 `currentProjectionMode()`；正交时直接用 `ProjectionMorph.ortho(...)` 生成 `farProjection`（同一 halfHeight/aspect，near 0.05 / far 8192 或按盘大小算）。
  - `drawMeshes(modelView, projection)` 的调用点全部换成当前帧投影（`RenderLevelStageEvent.getProjectionMatrix()` 拿到的已经是 mixin 替换后的矩阵，直接用它最稳）。
  - 不许改顶点格式、不碰 `far_voxel.vsh`。
- `SandboxPixelRenderer.java:169` 直接用 event 投影即可，不用特殊处理。
- 正交下名牌走 Item 65 已有的 ORTHO 分支（俯角 90° 自动满足），**不改** `NameplateRenderer/NameplateLayout`。
- 正交下实体/粒子会被压平——这是预期，别特意去关。

## 8. 调试与可观测

- `/worldbox view info` 输出增加一行：`投影 PERSPECTIVE|BLEND|ORTHO weight=<0.00> halfHeight=<格> pitch=<度>`（weight 保留两位）。
- 加系统属性 `worldbox.view.ortho.off=true` 可强制关掉正交（回到纯透视），只给 G66 对照截图与排障用；默认关。
- 可选：`/worldbox view ortho on|off` 子命令（若 `ViewCommands` 已有类似结构就加，不强制）。

## 9. 门禁（全部要跑，编号接着 G49 往后）

| 编号 | 判据 | 怎么验 |
|---|---|---|
| G60 | `ProjectionMorph` 纯数学正确 | JUnit：weight=0 与原矩阵逐位相等；weight=1 时 m23≈0、m33≈1、m00=1/(halfHeight*aspect)；weight=0.5 无 NaN 且各元素介于两端 |
| G61 | `ViewState.orthoWeight()` 正确 | JUnit：NEAR=0、OVERVIEW=1、渐变单调；`overviewCameraLocked()` 只在纯俯瞰为 true |
| G62 | 近景段投影与改动前完全一致 | 实机：`/worldbox view force near` 截图 + 日志 `投影 PERSPECTIVE weight=0`；同一机位与 master 同角度截图肉眼比对（存 ortho-before/after-near.png） |
| G63 | 俯瞰段是正交 | 实机：`/worldbox view force overview` 日志 `投影 ORTHO weight=1 halfHeight=...`；截图 ortho-overview-1.png 全盘远近一样大（南北两座城牌/城图标屏幕上大小差 ≤ 3%） |
| G64 | 90° 正俯锁定 | 实机：force overview 后日志 pitch=90.0；上下推鼠标 2 秒后 `view info` 仍 90.0；左右推鼠标 yaw 变化；force near 后俯仰可自由变化 |
| G65 | 正交点选正确 | 实机：force overview 后左键点城/军队，选中的就是鼠标下那座（连续点 5 座不偏）；放城/放人工具点哪落哪（误差 ≤ 1 格）；JUnit 正交往返用例全绿 |
| G66 | 过渡不硬切 | 实机：从 near 飞到 overview，录制/截 3 张（weight≈0.2/0.5/0.9）或日志按帧打印 weight 与矩阵 m33，相邻帧 m33 变化 ≤ 0.05；画面无跳变 |
| G67 | 正交段远景铺满、无 z-fighting | 截图 ortho-overview-2.png：盘外海、远景地形、城市精灵、名牌都正常；无闪面、无地平线缺口 |
| G68 | 性能不回退 | 俯瞰段 F3 帧时间（或 FrameTimingHud）与改动前同机位相比 ≤ +10%；远景绘制无每帧重建（日志无 `rebuild` 刷屏） |
| G69 | 装 Sodium 与不装都能用 | 默认性能档（Sodium+FerriteCore+C2ME）跑一次 force overview 正常；再按 README 关 Sodium 跑一次，投影与画面一致 |
| G70 | 全量回归 | `./gradlew build` 绿；`./gradlew test --no-build-cache --rerun-tasks` 全绿；`runGameTestServer` 512/1024 各 36 条全绿；G1–G69 不红 |

额外要求：
- 截图清单：`ortho-overview-1.png`（全盘俯视，标尺用两座城）、`ortho-overview-2.png`（海/远景/精灵/名牌）、`ortho-near-1.png`（近景透视对照）、`ortho-transition-1/2/3.png`（weight 0.2/0.5/0.9）、`ortho-pick-1.png`（选中城高亮）、`ortho-sodium-off-1.png`。
- 报告 `docs/reports/item64-ortho-camera.md`：每条门禁的原始输出/读数、截图路径、commit 号、端口号、mcgate holder 名。

## 10. 不能自动验的（报告里明说）

- 「像世界盒子那样一眼量清全局」是手感，只能靠截图 + 监工自己进游戏看。
- 正交下实体/粒子观感是否可接受，监工看截图拍板。
