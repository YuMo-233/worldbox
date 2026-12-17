# Item 310 战争多回合与代价

需求一句话：战争只有一仗且攻方零代价 —— 停战无条件、次日按人口 1/10 免费回满。本单让战争有过程、有代价。

## 做了什么

- 战争不再是「一场攻城打完就进 10 天停战」：只有战争真的结束（四个结束条件之一）才进停战。
- 兵的阵亡不再次日按人口白捡回满：阵亡记成「兵力欠账」，每天只补满编的 8%（至少 1 人），欠账最多压掉满编 50%。
- 战败方要赔款：粮食、兵、幸福都掉；胜方涨幸福。

## 结束条件（`sim/WarState.java` `Outcome`）

| 结局 | 触发 | 胜方 |
|---|---|---|
| `CONQUEST` | 攻方拿下攻城目标 | 攻方 |
| `SURRENDER` | 守方累计战损 >= 开战兵力 x 150% | 攻方 |
| `ATTACKER_BROKEN` | 攻方累计战损 >= 开战兵力 x 120% | 守方（攻方赔款） |
| `STALEMATE` | 过了 120 天，或打满 6 仗还没分胜负 | 无（谁都不赔） |

## 改了哪些文件

| 文件 | 改动 |
|---|---|
| `sim/WarState.java`（新） | 一场战争的进程账：开战兵力基准、累计战损、仗数、结局、结束日、赔款额 |
| `sim/SandboxSim.java` | `resolveBattle` 末尾的无条件 `startTruceBetween` 换成 `settleBattleWar`；新增 `manpowerDebt` 欠账、`replenishTroops`、`addManpowerDebt`、`beginWarLedger`、`settleBattleWar`、`endWar`、`settleReparations`、`expireWars`、`warState`、`manpowerDebtOf`；`tick()` ② 的驻军改走 `replenishTroops`；重置 / 读档 / 灭国 / 停战到期时清理新状态 |
| `sim/SimRules.java` | 新增本单常量：`WAR_ATTACKER_BREAK_PERCENT` 120、`WAR_SURRENDER_PERCENT` 150、`WAR_MAX_DAYS` 120、`WAR_MAX_BATTLES` 6、`WAR_REPARATION_FOOD_PERCENT` 20、`WAR_REPARATION_TROOP_PERCENT` 25、`WAR_REPARATION_HAPPINESS_LOSS` 10、`WAR_VICTORY_HAPPINESS_GAIN` 5、`MANPOWER_RECOVERY_PERCENT` 8、`MANPOWER_DEBT_CAP_PERCENT` 50 |
| `sim/SimControl.java` | 新增 `default` 方法 `warState(int,int)`、`manpowerDebtOf(int)` |
| `gametest/Item310WarRoundsGameTest.java`（新） | 两条用例：`war_continues_after_one_battle`、`conquest_ends_war_and_loser_pays` |
| `test/.../GamePaceProbeTest.java` | 节奏探针五个定点读数按 item 310 生效后的实测重定（见下），断言强度不变 |

存档格式没动：新状态只在内存 Map（`warStates` / `manpowerDebt`），读档即清空。

## 判据逐条实测值（云端 CI run 49980933785，head 834825343d）

| 判据 | 实测 |
|---|---|
| 一仗打完还在打 | `resolveBattle` 里不再有 `startTruceBetween`；`Item310WarRoundsGameTest#war_continues_after_one_battle` 在 512 / 1024 两档都 PASS（战后 `Stance.WAR`、`WarState` 仍 ongoing） |
| 次日不再免费回满 | 同上用例在战后第二天断言守城驻军 < 战前满编、`manpowerDebtOf(城) > 0` |
| 胜败有赔款 | `conquest_ends_war_and_loser_pays` 两档 PASS：破城 → `Outcome.CONQUEST`、胜方为攻方、当天结束、进 `Stance.TRUCE`、`reparationsTroops > 0` 且等于败方余城的兵力欠账 |
| 战争有超时兜底 | `expireWars` 在 tick 0 按 `WAR_MAX_DAYS = 120` 收场为 `STALEMATE`；`warStates` 在灭国 / 停战到期时清理 |
| 存档格式未变 | `SimStateRecord` 无字段变化，无 DATA_VERSION 变更 |

## 云端测试原文

- build job：`1105 PASSED` / `0 FAILED`，`BUILD SUCCESSFUL`。
- game-test (sandbox=512)：`All 158 required tests passed :)`
- game-test (sandbox=1024)：`All 158 required tests passed :)`
- `] FAIL` 计数：两档各 1 条，逐行核对都是 CI 自己的 grep 命令行回显（命令行里含 `] FAIL `），排除后真实失败 0。

## 节奏探针重定（`GamePaceProbeTest#growthFillsTheWholeMatch`）

item 310 让战争长期化并有代价，同一世界的定点读数整体下移，按实测重测（断言强度不变：城数/人口写死整数、幸福 ±0.05、科技 ±0.005）：

| 天 | 城数 | 总人口（旧 -> 新） | 平均幸福（旧 -> 新） | 平均科技（旧 -> 新） |
|---|---|---|---|---|
| 50 | 6 | 210 -> 210 | 76.0 -> 76.0 | 1.00 -> 1.00 |
| 500 | 71 | 5547 -> 5505 | 79.4 -> 75.7 | 7.39 -> 7.35 |
| 1500 | 110 | 78431 -> 61628 | 99.4 -> 85.3 | 48.69 -> 41.25 |
| 3000 | 111 | 129955 -> 126656 | 100.0 -> 94.7 | 99.19 -> 93.53 |
| 5000 | 111 | 131855 -> 131316 | 100.0 -> 83.5 | 100.00 -> 100.00 |

结构性判据仍绿：科技到顶第 2174 天（窗口 1800~2200）；第 5000 天 131316 到第 7200 天 131012，末段未再暴涨（贴住承载）。

## 没做的

- 本机没起过 JVM，全部在 GitHub Actions 上跑。
- PR 没有自己合并，等监工核。
