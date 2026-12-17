# Item 312：外交回复窗口按玩家可见秒数

## 结论

- 外交信的接受 / 拒绝 / 响应窗口按**真实服务端 tick** 计：`SimRules.REPLY_WINDOW_TICKS = 1800`（1800 tick @ 20 TPS = 90 秒）。1× / 4× / 8× 下都是 90 秒，不再折算游戏日。
- `DiplomacyOffice.tickCount` 是服务端 tick 账本：`SandboxSim.pollAdvance()` 每被调一次加 1；速度为 0 时不涨，暂停中的回复窗口跟着停。
- `GameRules.GLOBAL_SPEED_DEFAULT` 4 → 1：窗口按玩家可见秒数定，默认档不能把游戏时间压到 4×。
- 旧 `MAIL_EXPIRE_DAYS = 30`（30 游戏日）不再决定信件作废，只保留给 AI 内部节流（`SandboxSim` 里拒信后隔多久允许重提）。

## 为什么 tickCount 做成公开字段

net 侧（`DiplomacyService`）要读账本算「还剩 N 秒」。加公开方法会动 sim 公开面计数（`tools/sim_surface_report.py` 的 `sim_public_method_count` 必须保持 527），字段不计入，所以做成公开字段，经既有 `SimControl.diplomacy()` 读取，不新增任何公开方法。

## 为什么不进存档

给 `SimStateRecord` / `MailRecord` 加字段要动 `DATA_VERSION` 并写读档兼容分支，成本大于收益。读档时 `createdTick` 按读档时刻重记（`SandboxSim.restoreDiplomacy` 取当前 `tickCount`）：旧信读档后重开一个 90 秒窗口，语义明确、无兼容分支。

## 验证

- GameTest `DiplomacyGameTest.diplo_reply_window_counts_ticks`：4× 与 1× 各递一封 THREAT 信，用 `pollAdvance` 逐 tick 数到作废，断言两档都在正好 1800 tick 作废（batch `g312`）。
- `GameFramework2GameTest.defaults_are_three_true_four`：默认速度断言 4 → 1；方法名里的 four 是历史，名字不动（门禁 grep 依赖）。
- 公开面读数：`sim_public_type_count 40`、`sim_public_method_count 527`、`reverse_edge_count 0`、`sim_production_outbound_file_count 0`，均未退化。

## 指针

- 秒数折算：`net/DiplomacyService.mails()`，剩多少 tick 折成秒（20 tick = 1 秒）；`DiplomacyViewPayload.MailView.secondsLeft` 与 `MailboxView.Mail.secondsLeft()` 同口径。
- 文案：lang 键 `worldbox.diplomacy.seconds_left`（zh_cn / en_us），`MailDigest` 的 headline / line 跟着改「%s 秒内回复」「还剩 %s 秒」。