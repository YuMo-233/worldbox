# 工单：沙盒操控第二轮（Item 114）

主人 2026-12-06 的三条拍板（原话在 Item 114 评论 e1012）：
1. 滚轮方向对调：往上滚 = 相机降低（靠近放大），往下滚 = 抬高（拉远）。
2. 天上（俯瞰段）右键不干任何事；「等回到地面变成 3D 后由 mc 原版逻辑接管左右键」。
3. 相机降到近景段就自动回归原版操作（抓鼠标 + 准星 + WASD）；滚轮依旧保持调整摄像机高度。

决策全文见 `docs/adr/0016-sandbox-controls-by-viewphase.md`（修订 0013 的 §1 与 §5）。

## 起点

- 这批功能现在在分支 `YuMo/sandbox-controls` 上，**还没合进 master**。
- 开工前先确认：`git log --oneline origin/master -1` 里应该有「拖拽平移慢 28 倍 + 状态机」那次修复的合并提交。**如果没有，先别动手，回报协调者等合并**（另一个工人正在改同一批文件）。
- 从那时最新的 master 开分支 `YuMo/sandbox-controls-v2`。

## 要改的

### 1. 滚轮方向对调（`client/ui/SandboxCameraController.java`）

`onMouseScrolling` 现在是 `scrollStep(delta > 0.0D ? 1.0D : -1.0D)`，而 `scrollStep` 的 `+1` 是抬高。
改成「往上滚（`delta > 0`）= `-1`」。同时改掉 `scrollStep` / `onMouseScrolling` 上那两句「工单 §3：滚轮上=升、下=降」的注释，别留反向说明。

### 2. 俯瞰段：右键彻底不参与

`client/ui/SandboxInputHandler.java` 的 `applyDrag` 选在注释里实现了「左右键同一个动作」。改成：

- 只有左键能进入「按下-拖动-松开」手势；右键按下直接不拦（交还原版，原版在天上也没有可用目标）。
- 左键短按（没越过 `CameraDragMath.CLICK_PIXEL_THRESHOLD`）= 点选；越过阈值 = 平移。
- `pickAt` 保持只认左键单击。

### 3. 近景段：整体交还原版

判断口径从「在不在沙盘维度」（`SandboxDimension.isSandbox`）改成「当前视角段是不是近景」：

- `mixin/MouseHandlerMixin.java`：只在**俯瞰段**取消 `grabMouse`；近景段放行（鼠标被抓回去）。
- `mixin/GuiMixin.java`：只在**俯瞰段**取消 `renderCrosshair`；近景段正常画准星。
- `SandboxInputHandler.onMouseButton`：近景段**整段不接管**左右键（原版挖/用照旧）；从俯瞰降到近景那一刻要 `reset()` 手势状态，别让按着的手拖到地面后补一段位移。
- `SandboxCameraController.lockPlayerRotation`：近景段不要再钉 `setXRot(90)` / 锁 yaw，交还原版的抬头低头（俯瞰段继续钉死，这是 0011 的要求）。
- 视角段的判定必须取**同一处**（视角状态机的 phase / `ViewState`），不要在三个文件里各写一套高度阈值。

### 4. 滚轮在两段都生效

滚轮升降相机在俯瞰段和近景段都要能用（这是从近景升回俯瞰的唯一入口）。近景段里滚轮**不**切物品栏。

## 不许做

- 不许动 `ProjectionMorph` 的插值时长、不许改视角状态机的阈值（0011 定的）。
- 不许给近景段加「鼠标模式」开关或快捷键。
- 不许开 PR；不许 `git push --force`。

## 门禁（写进 `GATES.md` 新节，编号 `G114-1` ~ `G114-9`）

| 编号 | 验什么 | 怎么验 | 期望 |
|---|---|---|---|
| G114-1 | 构建 | `./gradlew build --console=plain` | BUILD SUCCESSFUL |
| G114-2 | 单测 | `./gradlew test --no-build-cache --rerun-tasks --console=plain` | 0 failures 0 errors（不许用 `cleanTest test`，会吃缓存） |
| G114-3 | GameTest 1024 | `./gradlew runGameTestServer --console=plain` | 全过 |
| G114-4 | GameTest 512 | 把 `run/config/worldbox-common.toml` 的 `size` 改 512 再跑 | 全过，跑完还原 1024 |
| G114-5 | 滚轮方向 | `/worldbox view info` + 滚一格 | 往上滚：日志 `相机高度` 变小、`离海平面` 变小；往下滚变大 |
| G114-6 | 天上右键不拖 | 俯瞰段 `/worldbox view drag gesture right 200 0`，前后两张截图 | 相位相关位移 ≈ 0 px；相机位置一致 |
| G114-7 | 天上左键照旧拖 | `/worldbox view drag gesture left 200 0` | 屏幕位移 ≈ 200 px（1:1） |
| G114-8 | 近景段回原版 | 相机降到近景段后截图 + 日志 | 截图里有准星；`/worldbox view info` 显示 PERSPECTIVE/NEAR；鼠标 grab=true |
| G114-9 | 近景段滚轮仍升降 | 近景段滚轮往上滚 12 格 | 相机高度单调变大、最终进 OVERVIEW；fov 不变 |

截图放 `docs/debug_shots/controls2/`，`docs/reports/item114-sandbox-controls-v2.md` 写清每条门禁的原始读数（日志行原文 + 文件名）。**不许 Read 图片**，只许拍。

## 起客户端

只用 `D:/app/mc-ai-scaffold/bin/mcadb.cmd launch --project "<本工区>" --port <端口> --hold <分钟>`（内部先抢视觉槽再起客户端），收工 `mcadb.cmd stop`。禁手 `./gradlew runClient`。跑 GameTest 前用 `mcgate.cmd acquire --holder <名> --kind headless --hold 30`，完事 release。
机器只有 15.7GB、常年可用 2–4GB：visual 槽空 + 可用内存 ≥2GB 才起，起后 4 分钟进不去世界就杀进程并 release，然后回报。
