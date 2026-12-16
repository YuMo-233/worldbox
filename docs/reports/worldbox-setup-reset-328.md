# 报告：setup「清空重来」二次确认（Item 328）

PR：<https://github.com/YuMo-233/worldbox/pull/161>（分支 `YuMo-233/item328-setup-reset-confirm`）

## 结论

- setup 界面新增「清空重来」按钮 `ui-reset`，点一次只把按钮变红并挂出提示行，5 秒窗口内再点一次才真的清空；窗口过期或点了别的按钮都回到待确认，绝不误清。
- 确认闸门做在**服务端**：`GameSetupService.reset(player, token)` 先判房主/上帝，再比对协议常量 `GameSetupActionPayload.RESET_TOKEN`，token 不对一律拒且任何状态不动。界面那两下只是防手滑，拦不住手搓的包。
- 判据落在两处：纯 JVM 单测 `SetupResetConfirmTest`（未确认配置不变 / 确认后恰好清一次 / 过期重确认 / 取消不解出清空）；GameTest `G296`（未带串被拒且已投名单不动、串不对被拒、普通玩家带串也拒、房主带串才清空）。

## 前提偏差（如实记录）

- **代码里原本没有 setup reset 按钮**。全分支 grep `ui-reset` / `setup-reset` 零命中，setup 页只有 `ui-start/next/end/pause/resume` 与预设/规则按钮；唯一的 reset 是命令 `/worldbox setup reset`（`SandboxSetupCommands#reset` → `SetupService#reset`，房主专用，清已投名单 + 丢存档）。
- 因此本单按意图实现：新增 `ui-reset` 入口 + 复用外交宣战那套「二次点击确认」通道（不新建弹窗系统），服务端补真闸门。验收 W1 的「未确认配置不变、确认后才清空」正好落在新增的确认状态机与服务端 token 闸门上。

## 改动清单

- `client/ui/SetupResetConfirm.java`（新增）：纯 JVM 二次确认状态机，不引任何 `net.minecraft` 类型；窗口 5000 ms（对应外交 100 tick @20 tps），但用墙钟毫秒而非 `level.getGameTime()`——setup 界面常停暂停态，游戏时间是冻的，照抄 gameTime 会让窗口恒为 0、把很久之后的误点当成确认。
- `client/ui/SetupButtons.java`：新增常量 `RESET = "ui-reset"`，只进 `CLICKABLE_IDS`，**不进** `ACTION_IDS`（避免 `paintButtons` 的 `default ->` 把它当成 resume）。
- `client/ui/GameSetupScreen.java`：`activate` 拦截 `ui-reset` 走 `clickReset()`；确认态进 `painted` 签名以触发重绘；`paintResetButton` 按确认态切 `wb-btn-bad` 并显隐 `ui-reset-confirm` 提示行；点任何别的按钮都 `resetConfirm.cancel()`。
- `net/GameSetupActionPayload.java`：新增 `ACTION_RESET = "reset"` 与协议常量 `RESET_TOKEN = "reset-confirm"`；`VERSION` 保持 "1"、`ACTION_LIMIT` 保持 16（新增 action 常量不改线结构）。
- `net/GameSetupNetwork.java`：dispatch 新增 `ACTION_RESET -> GameSetupService.reset(player, payload.value())`。
- `game/GameSetupService.java`：新增 `reset(ServerPlayer, String token)`——房主/上帝闸门在前、token 闸门在后，通过才调 `SetupService.reset(server)` 并把 `SetupService.Outcome` 桥接成 `GameService.Outcome`。
- `resources/worldbox/pages/hud/setup.html`：高级区操作行加 `ui-reset` 按钮与 `ui-reset-confirm` 提示行（均在 `ui-advanced` 之后，不落入简单档检查区）。
- `resources/assets/worldbox/lang/{zh_cn,en_us}.json`：新增 `worldbox.hud.setup.reset` 与 `worldbox.hud.setup.reset_confirm`，两份同步。
- `client/ui/HudResources.java`：`UI_VERSION` 25 → 26（setup.html 内容变了，需重解包）。
- 测试：新增 `client/ui/SetupResetConfirmTest.java`（6 条）；`gametest/GameSetupUiGameTest.java` 新增 G296。

## 关键取舍

- **确认串不是凭据**：客户端本来就能读到 `RESET_TOKEN`，它的作用只是让「一次点击」和「二次确认」在协议上是两个不同的包，服务端据此拒掉没走确认流程的请求。真正的权限闸门是房主/上帝判定，排在 token 判定之前。
- **按钮不按相位置灰**：`SetupService.reset` 只是重建空局 + 丢存档，没有相位前置条件，所以「能控制设置」就能点，避免「服务端明明能干、按钮却灰着」的错配。非房主的按钮由 `setEnabled` 置灰，DOM 不会触发点击。
- **不为老存档加兼容**：reset 与 `/worldbox setup reset` 同一条路径，只清沙盘和存档、不碰对局相位；G296 因此断言「清空不顺手改相位」。

## 验证

- 本机未跑 JVM（环境约束）；静态核对：新 id 双向落在 `SetupButtons.CLICKABLE_IDS` 与 `setup.html`，语言键两份齐备，`UI_VERSION` 升版，既有 `GameSetupPageTest` / `SetupSimpleModeTest` / `LangKeysTest` 的断言口径均不受影响。
- 云端 build + GameTest（W2）：PR #161，rebase 后最终 run `49881146243`（head `b2f75b6a`），`build=success`、`game-test=success`、`mergeable=MERGEABLE`。
  - W1 单测（build job，Gradle 真实输出）：`SetupResetConfirmTest > expiredWindowDoesNotConfirmButRearms() PASSED`、`cancelDropsPendingConfirm() PASSED`、`serverSideTokenIsTheOneTheScreenSends() PASSED`、`firstClickOnlyArmsAndLeavesConfigUntouched() PASSED`、`secondClickInsideWindowClearsExactlyOnce() PASSED`。
  - W2 GameTest（game-test job，两档各跑一遍）：`All 140 required tests passed :)`（512 档）、`All 140 required tests passed :)`（1024 档）。新增 G296 两档都实跑：`Running test batch 'g296:0' (1 tests)...`。
- **rebase 解冲突**：PR 期间 master 被 303（AI 宣战开关，commit `574dc2a5`）等推进，`SetupButtons.java` / `GameSetupScreen.java` 出现冲突。两边语义不同——303 加 `AI_WAR_IDS` + `aiCanDeclareWarOnPlayer` 规则字段 + `GameUiStatePayload.canControl`，328 加 `ui-reset` 按钮 + `SetupResetConfirm` 二次确认。按「两边都保留」合并（`resetConfirm.cancel()` 放在预设块之后、AI 宣战块之前，覆盖所有非 reset 点击；重绘签名里 `aiCanDeclareWarOnPlayer` 与 armed 态两个字段都在）。303/242 改动一行未删。
- 第一次跑（run `49864996644` attempt 1）1024 档红过 1 条：`cityplaterefreshstepstayswithinbudget`，失败原文「这台 JVM 拿不到线程 CPU 时间，G46-4 没法按预算量」。这是 G46-4 读线程 CPU 时间的**runner 计时故障**（同 run 的 512 档同一用例绿；master 同期 7 个 run 全绿；本次改动不碰 `CityPlateRefresher`/`CityBuilder`/任何计时代码）。`gh run rerun --failed` 换 runner 后两档全绿，与本次改动无关。

## 未验证 / 边界

- 仓库根无 `GATES.md`，无法登记新门禁编号，如实记录、未新建。
- 本机未起 MC 实例跑 `runGameTestServer`，GameTest 以云端为准。
