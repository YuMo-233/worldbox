# Item 146：俯瞰段脱离鼠标 / 近景段交还原版（一次性切换）

## 结论

沙盘两段的鼠标交接从「每帧对账 + 每帧重试抓放」改成「只在段切换那一帧各做一次」。
每帧先问纯逻辑类 `MouseHandoff.onPhaseChange(prev, now, inSandbox, screenOpen, grabbed)`，
拿到 `NONE` 就一个光标读写都不做。

| 场景 | 改前（master 2b9f89f） | 改后 |
|---|---|---|
| 俯瞰段普通帧 | 每帧问一次 `isMouseGrabbed()`（且看到「没抓」就置 `releasedBySandbox = true`，把玩家自己按 Esc 也算成「我放的」）；已放开后每帧空转一次判定 | 0 次光标操作（`NONE` 直接 return，不读也不写） |
| 近景段普通帧 | 每帧 `isMouseGrabbed()` + 只要 `releasedBySandbox` 就每帧重试 `grabMouse()` | 0 次光标操作 |
| 段切 NEAR→OVERVIEW 那一帧 | 同一帧内仍走每帧路径 | 恰好 1 次 `releaseMouse()` |
| 段切 OVERVIEW→NEAR 那一帧 | 同一帧内重试 grab | 恰好 1 次 `grabMouse()`（交还原版的那一下） |
| 离开沙盘 | 若 `releasedBySandbox` 则 `grabMouse()` | 0 次，交还原版（见下） |

## 近景段谁负责抓

**结论：切段那一帧由我们补一次 `grabMouse()`，之后全归原版，不再重试。**

依据是原版 1.21.1 的字节码（`minecraft-merged-mojang-patched.jar` 反汇编）：`MouseHandler.grabMouse()`
的调用点只有三处——

1. `Minecraft.setScreen(null)`：关界面 / 进世界的 screen==null 分支（`Minecraft.class` 中编号 289 的
   `invokevirtual MouseHandler.grabMouse`）。
2. `MouseHandler.onPress`：`screen == null && !mouseGrabbed && 按下` 时才抓（点一下才恢复跟手）。
3. `PauseScreen` 的「回到游戏」按钮。

视角段切换只改状态机 `phase`，**不经过 `setScreen`**，所以原版在切段那一刻不会自己抓；
不补这一下，玩家从俯瞰滚回近景后鼠标不跟手，得先点一下才恢复，这是体验回退。
补的仍然只是「交还原版」那一下：近景段后续帧我方一个光标操作都不发，抓没抓、什么时候抓全归原版。

`grabMouse()` 自身带 `isWindowActive()` 与 `mouseGrabbed` 两道守卫，且会 `setScreen(null)`；
因为 `screenOpen` 时 `MouseHandoff` 一律返回 `NONE`，不存在「补抓把界面关掉」的路径。

离开沙盘时不再抓回：能出现「离开时鼠标是自由的」只有俯瞰段，而俯瞰段结束后（无论换维度还是关界面）
原版都会在 `setScreen(null)` 或第一次点击时抓回去（上面第 1、2 条），所以这一段直接删掉。

## 开关界面时的段切换

`screenOpen → NONE`。开界面时原版 `setScreen(非 null)` 必调 `releaseMouse()`，所以「开着界面」
与「鼠标抓着」不会同时成立；关界面走 `setScreen(null)` → `grabMouse()`，`MouseHandlerMixin`
只在俯瞰段拦它、近景段放行，正好是两段各自要的结果。

## 代码层凭证

`grep -n "grabMouse()\|releaseMouse()\|isMouseGrabbed()" src/main/java/com/yumo233/worldbox/client/ui/SandboxCameraController.java`：

```
327:                minecraft.mouseHandler.isMouseGrabbed());
332:            minecraft.mouseHandler.releaseMouse();
334:            minecraft.mouseHandler.grabMouse();
337:                minecraft.mouseHandler.isMouseGrabbed());
```

全部落在 `handoffMouse(...)`（切换帧唯一入口）里；`onRenderFramePre` 只剩
`handoffMouse(minecraft)` 一行调用，本身不含任何光标读写；`leaveSandbox` 已无光标操作。

日志格式（每次真正 grab/release 打一行，便于实机数「只发生一次」）：

```
[worldbox] 鼠标交接 段=NEAR→OVERVIEW 动作=RELEASE_ONCE grabbed=false
[worldbox] 鼠标交接 段=OVERVIEW→NEAR 动作=GRAB_ONCE grabbed=true
```

## 测试

`./gradlew test --no-build-cache --rerun-tasks`：432 例全绿（改前 419，新增 13）。

`src/test/java/com/yumo233/worldbox/client/ui/MouseHandoffTest.java`：

1. 连续 100 帧同段（OVERVIEW）：全部 `NONE`
2. 连续 100 帧同段（NEAR，鼠标自由）：全部 `NONE`，不重试 grab
3. 连续 100 帧同段（NEAR，鼠标已抓）：全部 `NONE`
4. NEAR→OVERVIEW 且鼠标被抓：切换帧恰好一次 `RELEASE_ONCE`，之后同段帧不再放
5. NEAR→OVERVIEW 但鼠标已自由：`NONE`（不重复放）
6. OVERVIEW→NEAR 且鼠标自由：切换帧恰好一次 `GRAB_ONCE`
7. OVERVIEW→NEAR 但鼠标已抓：`NONE`（不重复抓）
8. 开界面时切换帧：`NONE`
9. 不在沙盘：切换帧也 `NONE`
10. 第一帧（`prev == null`）：`NONE`，进沙盘不抢光标
11. `now == null`（离开沙盘）：`NONE`
12. 一轮完整流程：100 帧俯瞰 + 切近景 + 100 帧近景 = 全程恰好 1 次动作
13. 抖动：来回切 5 次 = 5 次放 + 5 次抓，同段帧无动作

## 边界

未改 `ViewState` 阈值/渐变时长、`OverviewCameraLock`、`MouseHandlerMixin` 的 `onMove` 拦截、
`GATES.md`、`SimSnapshot`；`SandboxInputHandler.gestureAllowed` 只问 `ViewPhase.overview`，
与光标无关，未改。
