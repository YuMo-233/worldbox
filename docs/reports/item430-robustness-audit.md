# Item 430：世界鲁棒性盘点与复现（431–435）

> 只做盘点 + 复现，**不改产品代码**。
> 复现测试：`src/main/java/com/yumo233/worldbox/gametest/Item430RobustnessGameTest.java`（6 条，仅测试）。
> 分支：`item430-robustness-audit`。

## 一句话结论
五项里 **435 模拟语义** 与 **432/433 崩溃恢复** 有明确硬伤，**431 原版实体** 是零接入，**434** 乱炸不崩但会炸穿镶边且不走账本。复现测试 4 红 2 绿（红＝缺陷复现，512/1024 一致；1024 另复现既有 `cityplateentersheightmapasgroundnotroof` 红，见云端门禁结果）。

## 结论（按严重度）

- **S1｜435｜寻路不认岩浆/水/危险格，居民会直接走进岩浆。** `SimPathGrid` 的默认构造就是「全都走得通」（`sim/internal/behaviour/SimPathGrid.java:41-47`，传 `(gx, gz) -> true`）；`SimControl` 的 `ResidentBrain` 用的正是这个默认实例（`sim/SimControl.java:574`，转发 `:615`）。`ResidentBehaviourGoal.goTo`（`:300`）只调 `brain.findPath`，路径全程不查方块 → 岩浆、水、悬崖一视同仁。复现：`pathfinding_should_avoid_lava`。
- **S2｜435｜模拟核心不读方块，居民不会因岩浆/火掉血。** `sim/` 包内没有任何 lava/火/环境伤害建模；居民死亡只由原版伤害链驱动（`entity/ResidentDeathHandler.java` 监听 `LivingDeathEvent`）。模拟人口是抽象名册、不绑方块 → 把居民城整片铺岩浆再推进 3 天，名册人数不变，「人进岩浆该烧死」不成立。复现：`lava_should_kill_residents_in_sim`。
- **S3｜431｜原版实体零接入。** 全仓 `Wither` / `ender_dragon` / `ENDERMAN` 零命中；模拟核心认知的生物只有 `CreatureSpecies.ALL`（羊/狼/土匪）。召唤凋零/末影龙不会进模拟层，也不受 `ResidentEntityService` 的数量上限/回收管（原版实体不走那套）。`ResidentBehaviourGoal` 的威胁扫描只认 `Monster.class`（`:253`），末影龙（`EnderDragon extends Mob`）连威胁都算不上 → 凋零打居民无模拟层反馈；末影龙压过来居民无反应。复现：`wither_near_residents_should_produce_feedback`、`ender_dragon_summon_should_not_break_server`（绿＝不崩不卡）。
- **S4｜432/433｜玩家原游戏模式只存内存，崩溃重开后恢复不了，玩家永久挂旁观。** `GameService.PREVIOUS_MODES` 是纯内存 `HashMap`（`game/GameService.java:77`），不落盘。`enterOverview` 进俯瞰前记一下（`:608`），`restoreModes` 开跑时还原（`:653-660`），`restoreMode` 找不到记录就直接 return（`:662-670`）。崩溃重开进程内存清空、盘上对局状态还在（PLACING）、玩家 `.dat` 里是旁观 → 开跑还原不了。复现：`restart_during_placing_should_restore_player_mode`。
- **S5｜432｜重连后第一包状态快照可能不发。** `SimSyncService`（`net/SimSyncService.java:84`）按 UUID 记 `lastSentSignature`，签名不变就 `continue` 不发（`:394-399`）；只在 `onServerStopped` 清（`:534`），没有 `PlayerLoggedOutEvent` 清理。玩家掉线重连、世界状态没变时旧签名残留 → 重连首包被跳过，客户端 HUD 空白或陈旧。（代码级发现；测试里 detached 玩家无真实 channel，`sendSnapshot` 跳过发送但 `lastSentSignature.put` 仍执行，GameTest 不易观察。）
- **S6｜434｜TNT 乱炸不崩服，但会炸穿镶边、且不走账本、无周期性外泄清理。** 棋盘镶边由 `SandboxChunkManager.placeBorder`（`:285-317`）画 1 格高石砖；`onBlockBreak`（`:150`）不拦爆炸。`SandboxHygiene` 只在 `SetupService` 开局/投部落两处调（`:138`/`:348`），炸穿镶边后岩浆/水外流没有周期性清理、会一直留着；TNT 爆炸也不经 `CityBuilder` 账本。复现：`tnt_barrage_should_not_crash_or_stall`（绿＝不崩不卡）。
- **S7｜433｜账本存档与模拟存档周期不同，崩溃后可能对不上。** `CityBuilder.SAVE_PERIOD_TICKS=1200`（`build/CityBuilder.java:91`）与 `SimHost.autosave` 是两套时机；崩服后「方块账本」与「模拟人口/城市」可能差一截。`SimSaveRecovery` 只覆盖「模拟存档解析失败」。

## 复现测试（仅测试，不改产品代码）

文件：`src/main/java/com/yumo233/worldbox/gametest/Item430RobustnessGameTest.java`

| 用例 | batch | 归属 | 期望 | 说明 |
|---|---|---|---|---|
| `wither_near_residents_should_produce_feedback` | item430_wither | 431 | 红 | 城里放凋零跑 200 tick，名册人数该掉 |
| `ender_dragon_summon_should_not_break_server` | item430_dragon | 431 | 绿 | 召唤末影龙，服务端不崩不卡 |
| `pathfinding_should_avoid_lava` | item430_lava_path | 435 | 红 | 起点终点间横一道岩浆墙，路径不该穿 |
| `lava_should_kill_residents_in_sim` | item430_lava_kill | 435 | 红 | 城整片铺岩浆推进 3 天，名册人数该掉 |
| `tnt_barrage_should_not_crash_or_stall` | item430_tnt | 434 | 绿 | 连放多组 TNT，服务端存活、寻路仍可用 |
| `restart_during_placing_should_restore_player_mode` | item430_restart_mode | 432/433 | 红 | 选点阶段模拟崩服重开，玩家该恢复模式 |

## 云端门禁结果

复跑 run `50392896445`（commit `21134a64`，PR CI；`runGameTestServer` 两套沙箱各跑 197 条）：

| 矩阵 | 用时 | 本项 6 条 | 其他测试 |
|---|---|---|---|
| sandbox=512 | 9.71 min | **4 红 2 绿**：红＝restart / wither / lava_kill / pathfinding；绿＝ender_dragon / tnt | 全过 |
| sandbox=1024 | 24.58 min | 同上（4 红 2 绿） | `cityplateentersheightmapasgroundnotroof` 红（既有测试，非本项） |

- 4 条红全部命中真断言（缺陷复现）：
  - `restart_during_placing_should_restore_player_mode`：崩溃重开后玩家仍是旁观者（`PREVIOUS_MODES` 只存内存不落盘）。
  - `wither_near_residents_should_produce_feedback`：凋零在居民旁 200 tick，名册 20 -> 20，零反馈。
  - `lava_should_kill_residents_in_sim`：居民城铺满岩浆推进 3 天，名册 20 -> 23，没少人。
  - `pathfinding_should_avoid_lava`：路径直接穿过岩浆墙（512 在 x=194 列、1024 在 x=490 列）。
- 2 条绿为鲁棒性用例真通过：`ender_dragon_summon_should_not_break_server`、`tnt_barrage_should_not_crash_or_stall`（末影龙召唤、TNT 乱炸都不崩不卡）。
- **观察（既有测试，非本项）**：`cityplateentersheightmapasgroundnotroof`（`CityPlateGameTest`）在 1024 两次复跑都红（「有 22/24 列高度不对，例如 (25,25) 高度图 65 ≠ 地坪 62」），512 不红；master 基线 run `50390050188` 的 1024 是 191 条全绿。带本项测试后 1024 才稳定复现，疑与共用沙盘/捏地队列时序相关，未改它（本任务不改产品代码、不改判据），另立单排查。
- 首轮 `50385253392`（commit `b9d9729e`）里 `tnt_barrage` 曾在 setup 阶段红（`flatPad` 造不出平地）；已把 TNT 用例改为「干地取点」后复跑为绿，不再依赖捏地队列。
- 触发方式：推分支不触发 CI（workflow 只收 push master / pull_request / workflow_dispatch）；首轮用 `workflow_dispatch`，开 PR 后自动触发上面的 PR CI。

## 证据索引（file:line）

- 435 寻路全通：`sim/internal/behaviour/SimPathGrid.java:37-47`（`Passable` + 默认 `(gx,gz)->true`）、`sim/SimControl.java:574`（默认实例）、`:615`（转发 `findPath`）、`entity/ResidentBehaviourGoal.java:300`（`goTo`）。
- 435 无方块判读：`sim/` 包零 lava 命中；`entity/ResidentDeathHandler.java` 只监听 `LivingDeathEvent`。
- 431 零接入：全仓 `Wither`/`ender_dragon` 零命中；`sim/CreatureSpecies.java`（只有羊/狼/土匪）；`entity/ResidentEntityService.java`（只管己方实体）；`entity/ResidentBehaviourGoal.java:253`（只扫 `Monster`）。
- 432/433 模式不落盘：`game/GameService.java:77`、`:118`、`:126`、`:383`、`:409`、`:603`、`:608`、`:636`、`:653`。
- 432 重连同步：`net/SimSyncService.java:84`、`:394-399`、`:404`、`:517-522`、`:534`。
- 434 镶边与清理：`sandbox/SandboxChunkManager.java:150`、`:210`、`:270`、`:285-317`；`sandbox/SandboxHygiene.java`（仅 `SetupService` 调）。
- 433 账本时机：`build/CityBuilder.java:91`（`SAVE_PERIOD_TICKS=1200`）；`sandbox/SimSaveRecovery.java` + `gametest/SimSaveRecoveryGameTest.java`。

## 未覆盖 / 需产品拍板

- **431** 凋零/末影龙到底怎么接：是「原版实体照常行动 + 事件回灌模拟（死亡/城市反应）」，还是「连实体都接管」？现在零接入。
- **435** 寻路要不要建方块危险表（岩浆/水/悬崖/火），还是在模拟层标危险格。
- **433** 账本与模拟存档要不要统一落盘时机。
- **434** TNT 爆炸走不走账本、要不要拦爆炸改方块、要不要周期性清外泄。
- 本单不改产品代码，也不自行合并 PR。