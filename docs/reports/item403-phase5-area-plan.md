# Item 403 Phase 5：圈选区域与长线多步计划

## 结论

Phase 5 的三个缺口已补齐：左键拖拽圈地 UI、圈地/长线计划的新事件与两条新成就、以及非 god 的 `settle` / 含 `settle` 的 `plan` 拒绝测试。

- 分支：`item403-phase5`，PR [#250](https://github.com/YuMo-233/worldbox/pull/250)（保持 **OPEN**，未合并）。
 - 代码与合并提交：`1fe65362`（合入 `origin/master` 的 `0fd257c2` S9 收口与 `4dc3fc9d` Item 412；此前含场景修复 `b84ded3e`、`4971fbd5`、编译修复 `d5696a85`、初版 `176941d9`）；随后补死锁修复 `3b9bff44`（见下），再合入 `origin/master` Item 409 的 `9d76a32a`（见下）。
 - 云端视觉门禁：run [`50316662937`](https://github.com/YuMo-233/worldbox/actions/runs/50316662937)，head `1fe65362`，结论 **success**；13/13 条断言 PASS，预览截图 132218 字节（合并前 `b84ded3e` 的 run `50311134622` 也为 13/13 通过）。
 - 预览截图（本地产物；`docs/debug_shots/` 按仓库 `.gitignore` 规则不入库）：`docs/debug_shots/cloud-item403/01-area-drag-preview.png`；云端产物在 run `50316662937` 的 artifact 内。
- CI：最终 head 的三档结果以 PR #250 checks 为准（`build`、`game-test (sandbox=512)`、`game-test (sandbox=1024)`；本报告与截图提交为 docs-only，仍会重新触发同一套 CI）。

## 做了什么

### 1. 圈地拖拽 UI 与输入路径

- 新增 `client/ui/AreaSelectOverlay.java`：左键按下、移动越过 4 GUI 像素阈值、松手落定的状态机；含样式令牌与 `begin/move/finish/cancel/render`；`finish` 调用 `ScreenArea.box` 把屏幕框换算成世界坐标外接盒，再写入 `WorldInfoSource.setArea`。日志覆盖 `圈选 开始/完成/取消/未落定`。
- `SandboxInputHandler.java`：左键拖框、右键/Esc 取消、`reset()` 清理；调试口 `debugAreaDragStart/Move/End/Cancel` 与真实鼠标走同一套 `beginGesture / dragTo / finishGesture` 状态机；修复了合并后缺失的 `SetupClientState` import 与 `InputEvent.Key` 上无效的 `setCanceled` 调用。
- `ViewCommands.java`：调试命令 `/worldbox view drag area start|move|end|cancel`，日志前缀 `圈选调试 步骤=...`，并报告 end 前后区域是否变化。
- `SandboxHud.java`：接入选框渲染。
- 网络：新增 `net/AreaSelectPayload.java`（4 个 varint 坐标）；`far/WorldBoxNetwork.java` 协议版本升到 `"8"` 并注册包；服务端 handler 调 `SimHost.peek(server).recordAreaSelection(...)`。
- 信息面：`PlayerOrderCommand` 新增 `/worldbox area info`；`WorldInfoSource.areaContextLine()` 在提示词里给出 `玩家刚圈了一片地：(x0,z0) 到 (x1,z1)（共 WxH 格）...`。

### 2. 事件、史官日志与成就

- `SimEventKind` 追加 `AREA_SELECTED`、`PLAN_STARTED`、`PLAN_COMPLETED`；`SimEvent` 增加 `KEY_AREA_SELECTED / KEY_PLAN_STARTED / KEY_PLAN_COMPLETED` 及事件坐标与 params。同步 `origin/master` 时保留了 Item 402 的 `CAPITAL_FALL` 枚举、常量、switch 分支与语言文案。
 - `SandboxSim`（合入 master 后位于 `sim/internal/SandboxSim.java`）新增 `recordAreaSelection/recordPlanStarted/recordPlanCompleted`；`Plans.start/tickDay` 发出计划起止事件；`SimControl` 提供默认 no-op 方法。
- `SimAchievement` 新增 `land_surveyor`、`plan_finisher`，`COUNT=7`；同步 `AchievementCatalog`、中英文语言、`achievements.html` 与 `Item304EndingTest` 的 7 项断言。
- 中英文语言文件加入圈地/计划事件文案；合并冲突按双方保留处理，JSON 可解析、无重复 key。

### 3. 非 god 拒绝路径

- `AdvisorActionGameTest.non_god_settle_and_plan_rejected`：非 god 玩家调用 `settle` 与含 `settle` 的单步 `plan` 均被拒绝，分别命中 `GodTools.DENY_MESSAGE` / `HOST_ONLY_MESSAGE`，且世界与待办计划保持不变。
- `PlanFlowGameTest` 新增 `area_selection_records_event_and_unlocks_achievement`，并断言计划开始/完成事件与 `plan_finisher` 解锁。

### 4. 视觉门禁

- 场景脚本 `ci/visual/scenario/worldbox/area-drag.sh`，判据脚本 `ci/visual/scenario/worldbox/area-drag-gate.sh`。
- 场景先 `setup three` 关闭新世界默认的手动选点态（否则 `SetupClientState.selecting()` 为真，圈地调试口会被「瞄准态或布线态」拒绝），再 `setup go` 并压回模拟速度 0。
- 13 条断言：`00-overview`、`01-baseline-clear`、`02-start-accepted`、`03-drag-begin`、`04-preview-shot`、`05-finish-log`、`06-finish-box`、`07-info-matches`、`08-context`、`09-cancel-log`、`10-cancel-keeps-area`、`11-cancel-no-write`、`12-end-change`。
 - 云端运行 `50316662937`（`lang=zh_cn`、`seed=20261206`、head `1fe65362`）全过：完成区域 `(508,508)-(518,514)`、尺寸 `11x7`，与 `area info` 一致；取消后区域不变且没有新的完成日志。
- 证据文件在 `VB_OUT_DIR`：`area-drag-assertions.tsv`、`area-drag-evidence.txt`、`area-drag-client.log`、`area-drag-verdict.txt`；云端产物含截图与客户端日志。

### 5. 合入 master 的 S9 收口

- master 的 S9 收口（`0fd257c2`）把原 `sim/SandboxSim.java` 删除并迁到 `sim/internal/SandboxSim.java`；冲突按新结构解决：删除旧文件，把 `recordAreaSelection` / `recordPlanStarted` / `recordPlanCompleted` 三个方法迁入新的 `sim/internal/SandboxSim.java`，并更新 `PlansTest` 的 import。
- 保留 master 合入的 Item 412 控制条改动与 `CAPITAL_FALL` 事件；合并后视觉门禁已在新 head `1fe65362` 重跑并通过。

### 6. 512 世界 g293 死锁修复

- 合并 master 后的首个最终候选 head `19ee68f0` 上，CI run `50317657029` 的 `build` 通过、`game-test (sandbox=1024)` 通过，但 `game-test (sandbox=512)` 在 `g293`（`GameSetupUiGameTest.g293_ui_rule_change_is_hot`）卡满 15 分钟超时。
- 云端线程栈显示 Server 线程停在 `SandboxTreeIndex.isLeafAt` → `Level.getChunk` → `ServerChunkCache.getChunk` → `waitForTasks`：邻区块 `hasChunk` 为真但尚未升到 FULL 时，同步 `getChunk` 会等主线程生成，反过来卡死服务器线程。
- 修复 `SandboxTreeIndex`：`processPending`、`refreshIndexedNeighbors`、`isLeafAt` 改用 `level.getChunkSource().getChunkNow(...)` 只读已加载 FULL 区块，不再触发同步加载；提交 `3b9bff44`。
- 修复后会重新跑最终 head 的 `visual.yml` 与 `Build & GameTest` 三档；最终 head 与逐档读数见 PR #250 checks / 交付说明。

### 7. 再次同步 master 的 Item 409

- master 的 Item 409（`0e2356b5`）在 `SandboxInputHandler.onKey` 与圈选 Esc 取消同位置冲突；按双方保留解决：先处理 `Esc` 取消圈选并 `reset()`，再走 master 的 `P` 切换上帝面板固定焦点与 `Enter/KP_Enter/Space` 激活逻辑。
- 合并提交 `9d76a32a`；合并后视觉门禁与三档 CI 在最终 head 重跑，结果见交付说明 / PR #250 checks。

## 残余缺口

- 云端视觉门禁只跑了 `zh_cn`；`en_us` 文案已补并做 JSON 解析检查，但未单独跑英文视觉门禁。
- Xvfb 无真实鼠标拖拽 API，视觉门禁通过 `/worldbox view drag area` 调试口驱动，和真实鼠标共用同一条状态机；真实硬件鼠标手感（DPI、系统缩放）不在云端门禁覆盖内。
- `Plans` 仍为进程内静态状态，换存档/换 `SandboxSim` 依赖 `Plans.clear()`；跨重启持久化不在 Phase 5 范围。

## 主要改动文件

- `src/main/java/com/yumo233/worldbox/client/ui/AreaSelectOverlay.java`（新增）
- `src/main/java/com/yumo233/worldbox/client/ui/SandboxInputHandler.java`
- `src/main/java/com/yumo233/worldbox/client/ui/SandboxHud.java`
- `src/main/java/com/yumo233/worldbox/client/ViewCommands.java`
- `src/main/java/com/yumo233/worldbox/client/chat/WorldInfoSource.java`
- `src/main/java/com/yumo233/worldbox/net/AreaSelectPayload.java`（新增）
- `src/main/java/com/yumo233/worldbox/far/WorldBoxNetwork.java`
 - `src/main/java/com/yumo233/worldbox/sim/SimEvent.java` / `SimEventKind.java` / `SimAchievement.java` / `internal/SandboxSim.java`（S9 迁移后的新位置）/ `Plans.java` / `SimControl.java`
- `src/main/java/com/yumo233/worldbox/command/PlayerOrderCommand.java`
- `src/test/java/com/yumo233/worldbox/gametest/AdvisorActionGameTest.java` / `PlanFlowGameTest.java` / `Item304EndingTest.java`
- `ci/visual/scenario/worldbox/area-drag.sh` / `area-drag-gate.sh`
- `docs/debug_shots/cloud-item403/01-area-drag-preview.png`（本地证据产物，gitignored）
