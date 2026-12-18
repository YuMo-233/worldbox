# 坏档救援交付报告（worldbox_sim.dat 解析失败留底 + 提示）

工单：坏档救援。分支 `YuMo-233/chimaera`，提交 `66cde2af`。
云端实测 run **49865787032**（`workflow_dispatch`，两个 job 全 `success`）。

## 结论

模拟存档解析失败时，先把 `data/worldbox_sim.dat` **原样复制**成同目录的
`worldbox_sim.dat.bad-<UTC时间戳>`，再给操作者一句人话（日志 + 广播 / 下次登录补发），
再尝试从 `data/worldbox_sim.state` 恢复模拟状态。副本缺失或校验失败时会尝试 `worldbox_sim.state.bak`；
只有读到通过校验且能解码的状态才回滚，否则按空存档自动开局。回滚成功时，提示会在原有「按空存档自动开局」文案后另加一行「已从最后一份完整副本 … 回滚」，有这一行就以回滚提示为准。
备份留底时原档不改名、不删除、不改写；同一秒连续坏两次也不覆盖旧备份；
备份失败时文案直说「备份失败」，不假装成功。sim 层 `SimStore` 端口（save/load/hasState/clear）一字未动。

## 改了什么

- `sandbox/SimSaveRecovery.java`（新，纯 Java，不引 `net.minecraft`）：`recover()` 复制留底、
  `uniqueBackup()` 撞名加后缀、`notice()` 拼提示。
- `sandbox/SimSavedData.java`：`load()` 记下 `corrupt` 标记；`get()` 触发 `recoverIfCorrupt`（一次性守卫）；
  `salvage()` 备份坏档后尝试读取副本，`announce()` / `flushPendingNotice()` 走既有 `broadcastSystemMessage` 通道。
- `sandbox/SandboxSimStore.java`：写模拟存档时用 `AtomicSave` 同步写带 CRC 校验的副本；清档时也清理副本和 `.bak`。
- `sim/SimHost.java`：`restoreOrCreate` 的 catch 文案改明确（坏档已在存档层备份，此处只退回自动开局）。
- `sandbox/SetupSyncService.java`：`onPlayerLoggedIn` 补一行 `flushPendingNotice`，把启动阶段攒的提示补发。

## 云端实测读数（run 49865787032）

**W1 备份留底**：单测 6 条全 PASSED——

```
SimSaveRecoveryTest > recoverKeepsTheBrokenFileAndCopiesIt(Path) PASSED
SimSaveRecoveryTest > secondRecoveryInTheSameSecondDoesNotOverwriteTheFirst(Path) PASSED
SimSaveRecoveryTest > missingFileIsReportedNotThrown(Path) PASSED
SimSaveRecoveryTest > noticeSaysWhatHappenedWhereItWentAndWhatHappensNext(Path) PASSED
SimSaveRecoveryTest > stampIsFilenameSafe() PASSED
SimSaveRecoveryTest > recoveryOnlyLeavesFilesBesideTheSave(Path) PASSED
```

断言覆盖：备份文件存在、内容与原档逐字节相同、原档未被覆盖/改名/删除（`recoverKeepsTheBrokenFileAndCopiesIt`）。

**W2 不许静默**：GameTest 端到端在真服务端上打出这句（512 档原文，`18:05:41`）——

```
[worldbox] [worldbox] 模拟存档损坏，读不出来；旧档已备份到 data/worldbox_sim.dat.bad-20261216-180541；本次已按空存档自动开局（新建世界），旧档没有被删除。
```

1024 档同样打出（`18:28:41`，备份名 `...bad-20261216-182841`）。
GameTest 两条用例 `sim_save_recovery_decode` / `sim_save_recovery_backup` 均通过（备份存在、逐字节副本、原档未动、提示含备份文件名）。

**W3 云端全绿**：build job `BUILD SUCCESSFUL`，game-test job 两个尺寸都打出字面量——

```
========= 141 GAME TESTS COMPLETE IN 8.692 min ======================
All 141 required tests passed :)
========= 141 GAME TESTS COMPLETE IN 33.78 min ======================
All 141 required tests passed :)
```

## 没验的

- GameTest 里坏档备份是「往真档位写垃圾 → 调同一救援入口」，没起第二次服务器验证「重启后自动读坏档并备份」——
  GameTest 起不到第二个 server 实例，这条路径由加载期 `SimSavedData.get` 走同一份 `salvage` 实现，代码一致。
- 真机人眼观感（提示在聊天栏的显示效果）不在本轮范围。