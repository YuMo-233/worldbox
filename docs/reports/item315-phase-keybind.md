# Item 315：键位按视角段接管，还原换手持物入口

## 结论

上帝快捷栏（数字键 1~9）与相机滚轮现在**只在俯瞰段**由模组接管；近景段（相机贴地、能走路的 3D 段）
两者整段交还原版 —— 原版「数字键选格 / 滚轮切格」两个换手持物入口回来了。

判据只有一处：`client/ui/ViewPhaseKeys`（`godHotbar` / `cameraWheel`），内部一律是
「在沙盘 + 没开界面 + `ViewPhase#overview`」。它在调用点用 `ViewPhase` / `Minecraft` 现读视角段，
**只读不写**，不碰 `ViewState`、不碰 sim、不动数值与存档格式。

## 判定点（两个接管口）

| 文件 | 原行为 | 现行为 |
|---|---|---|
| `client/ui/SandboxInputHandler#godHotbarKey` | 沙盘里数字键 1~9 无条件喂给上帝快捷栏（`GodPanel.selectSlot`），近景段也被吃掉 | 只在俯瞰段喂；近景段返回 `false`，原版 `key.hotbar` 那 9 个键位照常选格 |
| `client/ui/SandboxCameraController#onMouseScrolling` | 沙盘里滚轮无条件 `cancel` 并改相机高度（ADR 0016 §1 为「回俯瞰只有滚轮一条路」定的） | 只在俯瞰段 `cancel` + `scrollStep`；近景段既不拦也不 `cancel`，滚轮走原版快捷栏切格。选中面板滚轮翻页（item 258）仍在俯瞰段生效 |

**回俯瞰的路**：不再靠滚轮，靠**飞高跨过段阈值**（旁观者上升 / 创造飞行，相机 Y 越过 `overviewAbove`
即切段，判定仍由 `ViewState` 自己算）。`docs/adr/0016-sandbox-controls-by-viewphase.md` §1 与 §3 已补修订说明。

## 单测

`src/test/java/com/yumo233/worldbox/client/ui/ViewPhaseKeysTest.java`（新增 5 条）：

- 俯瞰 + 沙盘 + 没界面 → 数字键与滚轮都归模组；
- 近景 + 沙盘 + 没界面 → 两者都交还原版；
- 开界面（两段各一遍）→ 都不接管；
- 出沙盘（两段各一遍）→ 都不接管；
- 真值表逐条：8 种组合里**只有 1 种**归模组。

既有断言一条没改（`MouseHandoffTest` / `CameraDragMathTest` 等原样通过）。

## 云端验收（本机一个 JVM 都没起）

PR：https://github.com/YuMo-233/worldbox/pull/174 ，run `49932936996`。

| job | 结论 | 读数 |
|---|---|---|
| build | success | `ViewPhaseKeysTest` 5 条全 PASSED，`BUILD SUCCESSFUL` |
| game-test (sandbox=512) | success | `All 149 required tests passed :)` |
| game-test (sandbox=1024) | success | `All 149 required tests passed :)` |

`] FAIL ` 原始命中 = **2**，两条都是 CI 自己那行 grep 命令回显（job 日志 21833 / 47719 行的
`grep -aE "GAME TESTS COMPLETE|required tests passed|] FAIL "`），**真实失败命中 = 0**。

## 边界

- 不碰 `src/main/java/com/yumo233/worldbox/sim/**`（PR #173 的可见性收口在那一片）。
- 不改 sim 逻辑、不改数值、不动存档格式；视角段只读。
- 本轮没往 `GATES.md` 追加条目：验收按任务给的三档云端 run 走，没有新增本机门禁命令。

