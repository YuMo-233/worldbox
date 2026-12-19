# Item 433 崩溃恢复交付报告

分支 `item433-crash-recovery`，PR #275（只推分支开 PR，未合并）。
提交：`2c327df0`（判据）/ `b88d3212`（S4 选点模式落盘）/ `bee600c6`（S7 落盘统一 + 原子写回滚）/ `46046fae`（CRC 判据补备份前提）。
云端 run：**50406499357**（build + game-test 512 + game-test 1024）。

## 结论

- S4：进选点前被切成旁观者的玩家，原游戏模式现在写进 `GameSavedData`（`data/worldbox_game.dat`）；崩服重开后 `restoreModes` 内存里找不到时回落读盘，玩家在进入「进行中」时拿回原模式，不再永久挂旁观。
- S7：模拟存档每次落盘（自动存档 / `/worldbox save now` / 服务器 stopping）通过注入的钩子同一刻把方块账本也写下去；账本每 1200 tick 的周期点反过来调 `SimHost.saveNowIfLoaded`。每次模拟落盘另写一份带 CRC32 的原子副本 `data/worldbox_sim.state`（先 `.tmp` + fsync、留 `.bak`、再 ATOMIC_MOVE）；主档读不出时 `salvage` 先试副本，校验通过就回滚并在提示里明说。

## 改了哪些文件

S4（`b88d3212`）：
- `game/GameSavedData.java`：`previousModes` 落盘（`{id, mode}` 复合标签，坏条 try/catch 跳过并 warn）。
- `game/GameService.java`：`enterOverview` 记原模式；`restoreMode(server, player)` 内存 miss 回落盘；`restoreModes` 清账；`resetForTesting` 清 `previousModes`；`onServerStopped` 只清内存（盘上记录留给重开）。

判据（`2c327df0`）：
- `gametest/Item433CrashRecoveryGameTest.java`：`restart_during_placing_should_restore_player_mode`，断言与 helper 从 Item 430 原文逐字搬。

S7（`bee600c6` + `46046fae`）：
- `sandbox/AtomicSave.java`（新，纯 Java）：魔数 + 长度 + CRC32 信封，`.tmp` → fsync → `.bak` 轮转 → `ATOMIC_MOVE`（不支持时退化普通移动）；`readChecked` 主档坏了自动从 `.bak` 回滚并把好的挪回主档位。
- `sandbox/SimSaveRecovery.java`：新增 `MIRROR_FILE_NAME = "worldbox_sim.state"` / `mirrorFile(worldRoot)`；既有 `recover()`/`notice()` 行为未动。
- `sandbox/SandboxSimStore.java`：每次 `save` 同时原子写副本；`clear` 时删副本和 `.bak`。
- `sandbox/SimSavedData.java`：`salvage` 备份坏档后先试副本（`AtomicSave.read` + `decodeOrNull`），成功则 `setState` 并在提示末尾追加「已从最后一份完整副本 … 回滚（CRC 校验通过）」，失败仍按原逻辑空档开局。
- `sim/SimHost.java`：新增 `setLedgerSaveHook` + 内部 `syncLedgerSave`；`writeState` / `saveNow` / 新增的 `saveNowIfLoaded` 每次落盘后同步账本。
- `build/CityBuilder.java`：新增 `saveLedgerNow(server)`（未开启持久化 / 未读档 / 不脏时返回 false，try/catch 兜底）；1200 tick 周期点加 `SimHost.saveNowIfLoaded(server)`；`ledgerSyncCount()` / `ledgerSaveCount()` 测试读数。
- `WorldBoxMod.java`：初始化时 `SimHost.setLedgerSaveHook(CityBuilder::saveLedgerNow)`。
- `src/test/java/.../sandbox/AtomicSaveTest.java`（新）：6 条单测（往返一致、每次留上一份好档、截断回滚、CRC 篡改回滚、CRC 篡改且无备份必须抛错、主档不存在/不是本模组文件必须抛错）。
- `gametest/Item433CrashRecoveryGameTest.java`：新增 `sim_save_is_atomic_and_flushes_ledger`：`saveNow` 必须触发账本钩子、副本与内存档同代（day 一致）、主档写坏后 `salvage` 提示含「回滚」。

## 判据原文

`restart_during_placing_should_restore_player_mode`（从 Item 430 原文搬，未改松）：

```java
GameTestSupport.check(GameService.state(server).phase() == GamePhase.PLACING, "开局后应进入选点阶段，实际 " + GameService.state(server).phase());
GameTestSupport.check(a.gameMode.getGameModeForPlayer() == GameType.SPECTATOR, "选点阶段玩家应是旁观者，实际 " + a.gameMode.getGameModeForPlayer());
GameTestSupport.check(GameService.state(server).phase() == GamePhase.PLACING, "重开后应仍是选点阶段，实际 " + GameService.state(server).phase());
GameTestSupport.check(running.ok(), "重开后开跑应成功，回了：" + running.message());
GameTestSupport.check(mode != GameType.SPECTATOR, "崩溃重开后玩家应恢复游戏模式，实际仍是旁观者 —— PREVIOUS_MODES 只存内存不落盘，432/433 要求的「重开后能正常恢复」不成立");
```

`sim_save_is_atomic_and_flushes_ledger`（S7 新判据）：

```java
GameTestSupport.check(CityBuilder.ledgerSyncCount() > syncBefore, "模拟落盘没有触发账本统一落盘 —— SimHost 的账本钩子没接上，崩服后两份存档会错位");
GameTestSupport.check(!read.rolledBack(), "刚写完的原子副本不该回滚");
GameTestSupport.check(fromMirror.day == saved.day, "原子副本和内存档不是同一代：day " + fromMirror.day + " vs " + saved.day);
GameTestSupport.check(notice.contains("回滚"), "主存档坏了应先从原子副本回滚，实际提示：" + notice);
```

## 云端读数

- run 50406499357：`build` success 1m27s；`game-test (sandbox=512)` success 8m35s；`game-test (sandbox=1024)` 见 PR checks。
- 旧对照（本分支前两个 commit 之前）会红在 `restart_during_placing_should_restore_player_mode`（Item 430 盘点已记录：重启后玩家仍是旁观者）；S7 的钩子计数在无改动时恒为 0，`salvage` 提示不含「回滚」。

## 没验的 / 已知边界

- 「真实断电」造不出来：原子性/回滚是按「写一半的截断文件 + CRC 篡改」验的，不是真断电。
- `CityBuilder` 1200 tick 周期点反向带模拟落盘这一方向没有专门用例（等 1200 tick 太贵）：靠 `saveNowIfLoaded` 用 `SIMS.get` 判空、不顺手初始化来兜底。
- 两份存档（模拟 + 账本）是**同一 tick 对齐写**，不是一次跨文件原子事务；极端情况下账本已写、模拟写失败，仍可能差一拍。
- 按任务约束只推分支开 PR，未自行合并。
