# Item 432：重连 / 反复进出沙盘的首包同步

> 只做 432：玩家登出重连、反复进出沙盘后，状态快照首包必须重新发送，且对局数据不丢、不重复落城。
> 崩服重开与模式持久化归 433，本单不动。
> 分支：`item432-reconnect-consistency`；PR：#274。

## 一句话结论
修掉了 Item 430 报告的 S5：`SimSyncService` 的按 UUID 发包签名以前只在 `onServerStopped` 清，玩家登出或进出沙盘维度后签名残留，状态未变时重连首包会被跳过。现在登出与沙盘维度进出都会作废签名，`/worldbox enter`、`/worldbox leave` 传送后也显式清一次。云端 512 / 1024 两档 GameTest 全绿，三条新判据在旧代码对照上均按预期判红。

## 改动文件

| 文件 | 改动 |
|---|---|
| `src/main/java/com/yumo233/worldbox/net/SimSyncService.java` | 新增 `PlayerLoggedOutEvent` 监听（`:541-544`），登出时 `forgetSentSignature`；新增 `PlayerChangedDimensionEvent` 监听（`:547-551`），沙盘维度进出时作废签名；新增 `forgetSentSignature(Player)`（`:554-566`），只清 `lastSentSignature`，不动个人设置与模拟状态。 |
| `src/main/java/com/yumo233/worldbox/command/WorldBoxCommands.java` | `/worldbox enter` 传送后调用 `forgetSentSignature(player)`（`:546`）；`/worldbox leave` 传送后调用同一段（`:656`），双保险。 |
| `src/main/java/com/yumo233/worldbox/gametest/Item432ReconnectGameTest.java` | 新增三条云端 GameTest 判据。 |

## 判据（GameTest）

| 用例 | batch | 判据要点 | 读数（512） | 读数（1024） |
|---|---|---|---|---|
| `item432_logout_then_login_resends_first_snapshot` | `item432-logout` | 首 tick 记签名 → 登出后签名表必须不含该 UUID → 同 UUID 重连后首 tick 必须重新写回 | `sig=-7432188814627792241 reconnected_day=0` | `sig=3782403608232182883 reconnected_day=0` |
| `item432_dimension_change_resends_first_snapshot` | `item432-dim` | 离开沙盘维度、再进入沙盘维度各一次，两次签名都必须作废 → 重进后首 tick 重新写回 | `sig_after=-7432188814627792241` | `sig_after=3782403608232182883` |
| `item432_repeated_enter_leave_keeps_state_and_resends` | `item432-cycle` | `/worldbox leave` → `/worldbox enter` 两轮：签名作废、首包重发；对局阶段仍 RUNNING、回合不变、参与者仍原玩家；模拟天数/速度、城数/王国数/军队数、首城名/人口/疆域均不变；RUNNING 再落子应拒绝且不增城 | `round=1 day=0 cities=4 pop=20 radius=40` | `round=1 day=0 cities=4 pop=20 radius=40` |

判据用反射读取旧代码同样存在的 `SimSyncService.STATES` / `ServerState.lastSentSignature`，因此旧对照分支只放判据、不改造产品代码即可编译并跑红。

## 云端门禁结果（本分支）

PR 自动触发的 `Build & GameTest`：**三档全绿**（build + 512 + 1024）。本机不跑 JVM，编译、单测、GameTest 全部在云端。

| 矩阵 | 结果 | 用时 | 链接 |
|---|---|---|---|
| build（编译 + 单测 + 打包） | **pass** | 1m40s | <https://github.com/YuMo-233/worldbox/actions/runs/50405732189/job/155519419864> |
| game-test（sandbox=512） | **pass** | 12m13s | <https://github.com/YuMo-233/worldbox/actions/runs/50405732189/job/155520417896> |
| game-test（sandbox=1024） | **pass** | 29m34s | <https://github.com/YuMo-233/worldbox/actions/runs/50405732189/job/155520417883> |

- 整体 run：<https://github.com/YuMo-233/worldbox/actions/runs/50405732189>；PR：<https://github.com/YuMo-233/worldbox/pull/274>。
- 日志中三条判据均出现且通过：`[g211] item432.logout_login: ...`、`[g211] item432.dimension_change: ...`、`[g211] item432.repeated_enter_leave: ...`。
- `item432-cycle` 日志里两次高度图告警（`Item432ReconnectGameTest.java:168`、`:213`）来自 GameTest 假连接没有协商 `worldbox:sandbox_heightmap` 通道：传送与签名作废已发生，高度图发送被吞掉。这是本判据刻意保留的旁路，不作为失败。

## 旧对照（无修复）判红

对照分支 `item432-control` 只含 `Item432ReconnectGameTest.java`，产品代码回到 `origin/master`（`6e1d2541`）。手动 `workflow_dispatch` 触发 `Build & GameTest`，整体 **failure**，build 仍成功，512 / 1024 两套 GameTest 均红。

| 矩阵 | 结果 | 链接 |
|---|---|---|
| build | success | <https://github.com/YuMo-233/worldbox/actions/runs/50405689167/job/155519181185> |
| game-test（sandbox=512） | **failure** | <https://github.com/YuMo-233/worldbox/actions/runs/50405689167/job/155519953808> |
| game-test（sandbox=1024） | **failure** | <https://github.com/YuMo-233/worldbox/actions/runs/50405689167/job/155519953797> |

- 整体 run：<https://github.com/YuMo-233/worldbox/actions/runs/50405689167>。
- 512 与 1024 的三条判据都按预期命中真断言，红在旧代码的残留签名：
  - `item432_logout_then_login_resends_first_snapshot`：`玩家登出后仍留着旧发包签名，重连首包会被跳过`；
  - `item432_dimension_change_resends_first_snapshot`：`离开沙盘后旧签名应作废，否则再进沙盘会跳过首包`；
  - `item432_repeated_enter_leave_keeps_state_and_resends`：`第 1 次 leave 后旧签名应作废，否则再进会跳过首包`。
- 两条维度事件用例与 `item432-cycle` 在 512 / 1024 均红；对照只放判据、未带任何修复，符合「旧对照必须判红」的要求。

## 未做 / 边界

- **不处理 433**：崩服重开后的原游戏模式恢复、账本与模拟存档时机对齐，均未动。
- 只覆盖登出重连与进出沙盘维度两条入口；玩家改名 / 换 UUID 不适用同一签名记录。
- `onServerStopped` 保留：服务端关闭仍按原逻辑清状态，新增的两处只做用户可见的进出点。
- 本单未合并 PR，分支与 PR 留待 review；未在本机启动 JVM，编译与 GameTest 结果全部来自云端。
