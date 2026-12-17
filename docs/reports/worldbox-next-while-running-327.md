# 报告：RUNNING 下 `/worldbox game next` 给明确提示（Item 327）

分支 `item327-next-running`。

## 结论

- `/worldbox game next` 在 RUNNING 阶段不再只回「只有已结束的对局才能开下一局」，而是回一句能照做的提示：先 `/worldbox game end` 结束本局（时间暂停、人留沙盘看结果），再 `/worldbox game next` 重开新的一局。
- 提示文案走既有 lang key 体系：新增 `worldbox.game.next.running`，`zh_cn.json` 与 `en_us.json` 各一份，键集合保持一致（`LangKeysTest` 的双向比对自动覆盖）。
- 选的是「给提示」而不是「直接重开」：只拦一句话，阶段、沙盘、天数一律不动，重开那一步仍要玩家自己敲一遍。其余阶段（IDLE / PLACING / ENDED）照旧交给 `GameService.next`，行为与文案完全不变——已结束（ENDED）时重开保持现状。

## 改动清单

- `command/GameCommands.java`：`next(...)` 在 `HostCheck.requireHostOrGod` 通过后先查 `GameService.phase`，RUNNING 单独回 `Component.translatable("worldbox.game.next.running")` 并返回 0；其余阶段原样转交 `GameService.next`。新增 `import ...GamePhase`。
- `resources/assets/worldbox/lang/{zh_cn,en_us}.json`：各追加一条 `worldbox.game.next.running`，两份同步。
- `gametest/GameFramework2GameTest.java`：新增 G327（batch `item327`）。
- 没动 `sim/`、没动存档格式、没动任何画面文件（`hud.css` / `*.html` / 渲染器）；`GameService` 一行没改。

## 为什么不在 GameService 里改文案

`GameService.next` 的门槛文案同时被界面那条路用（`GameSetupService.next(player)`：AUI 按钮 → 回执给点按钮的人）。命令层单独拦 RUNNING，界面那条路的文案就不跟着动：改动面最小、风险最低，也正好是 Item 327「只改命令层的进入条件与反馈」的口径。命令层一拦，`GameService.next` 里 RUNNING 那条分支就只服务界面路；G126 断言的「RUNNING 中 next 被拒」仍然成立（它直接调 `GameService.next`，不经命令层）。

## 判据

- G327（`item327` batch）：`game start` → `GameService.beginRunning` → 敲 `worldbox game next`，钉四件事：① 必须有回执（`!out.isBlank()`），不许静默无反应；② 回执里含 `/worldbox game end`（翻出来的字）或 `worldbox.game.next.running`（服务端语言表没加载到模组那份时原样打键名），两种都算有提示；③ 被拒后阶段仍是 RUNNING；④ 被拒后局号没变。
- 既有 G88 / G125 / G126 / G294 的断言口径都不受影响：PLACING 与 ENDED 仍走 `GameService.next`，文案「只有已结束的对局才能开下一局」「已重置天数和王国」原样保留。

## 验证

- 本机未起任何 JVM（约束：构建与测试全在云端 GitHub Actions）。
- 静态核对：新 lang key 写在 `translatable(...)` 语句内，`LangKeysTest` 会识别为「已引用」，不进未用键告警；两份语言文件 JSON 合法、键集合逐条相同（node 校验：各 442 个键，onlyZh / onlyEn 均为空）。
- 云端 build + game-test 三档结果见本 PR 的 Actions 记录（`build` / `game-test (sandbox=512)` / `game-test (sandbox=1024)`）。
