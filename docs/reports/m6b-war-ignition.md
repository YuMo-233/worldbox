# M6b 报告：让三国开局真的打起来

日期：2026-12-05
分支：`YuMo-233/war-ignition`（基于 `YuMo-233/m6b-war`）
工单：item 42 / 答问 e541「两个都做：开局三城故意不等 + 门槛降到 1.4 倍」

## 结论

三国开局现在真的会打：固定 seed 12345 下，纯 JUnit 300 天内第 210 天进 TENSION、第 215 天宣战、
第 245 天出兵；真世界 GameTest 512 档第 100 / 105 / 150 天，1024 档第 185 / 200 / 230 天。
512 与 1024 两档 GameTest 都是 `All 32 required tests passed :)`（改动前 31 条，新增 1 条 M6b）。
`./gradlew build` 成功，`./gradlew test --rerun-tasks` 151 条全绿（0 失败 0 错误 0 跳过）。

## 根因（开工前已定位，未重查）

`SetupService.three` 三城都用 `SETUP_POPULATION = 60`，驻军 = 人口 / 10 → 三城都是 6 兵，兵力比恒 1.0，
`AI_TENSION_TROOP_RATIO = 2.0` 永远过不去；即使宣战，`AI_ATTACK_MIN_TROOPS = 10` 也让 6 兵国出不了门。
不是漏跑，是规则死锁。

## 改动

| 文件 | 改动 |
|---|---|
| `src/main/java/com/yumo233/worldbox/sim/SimRules.java` | `AI_TENSION_TROOP_RATIO` 2.0 → **1.4**；新增 `setupThreePopulations(seed)`：58 / 124 / 191 三档各 ±8 抖动，按种子在「中强弱 / 强弱中」两种循环里挑一种（纯 `mix`，可复现）；更新相关注释 |
| `src/main/java/com/yumo233/worldbox/sandbox/SetupService.java` | `three(...)` 改用 `setupThreePopulations(seed)`；`start` / `placeTribe` 仍用 `SETUP_POPULATION = 60`，没动 |
| `src/main/java/com/yumo233/worldbox/sim/SandboxSim.java` | `tick()` 末尾补一次粮库收口：战斗平民伤亡（③）与自动分城迁出（④）都在城市日结算之后改人口，补压一次 `food <= population × 30`，否则 `G-POP-2` 在开战当天会瞬破；判定规则本身没改 |
| `src/main/java/com/yumo233/worldbox/sim/Stance.java` | 注释 2 倍 → 1.4 倍 |
| `src/main/java/com/yumo233/worldbox/gametest/M6GameTest.java` | M6-4 / M6-6 不再写死 60/61，改为读 `setupThreePopulations(THREE_SEED)` 的实际值；新增 `m6b_war_breaks_out_in_real_world` GameTest |
| `src/test/java/com/yumo233/worldbox/sim/WarIgnitionTest.java` | 新增纯 JUnit 门禁 M6b-1..4 + 三城人口约束（1000 个种子） |
| `GATES.md` | 追加 M6b 门禁段 |
| `docs/adr/0020-war-ignition.md` | 新增 ADR（工单写 0009，但 `0009-view-state-machine.md` 与 `0010-pixel-sprites...` 已存在，顺延为 0011） |

## 实测数据

### 纯 JUnit（`WarIgnitionTest`，seed 12345，512 全陆平面）

- 三城人口：**`[192, 62, 127]`** → 驻军（人口/10 向下取整）：**`[19, 6, 12]`**
- 第 **210** 天：王国 **1 vs 2** 进 `TENSION`
- 第 **215** 天：王国 **1 vs 3** 进 `WAR`（当时全国 **25** 城）
- 第 **245** 天：王国 **3** 第一次出兵，目标城 **14**，兵力 **64**
- 同种子重跑 trace：`210:1-2|215:1-3|245:3->14x64`（两次逐字相同）

### 真世界 GameTest（真实服务器 + `SetupService.three` 真铺城，手动驱动模拟 tick）

| 棋盘 | 三城落点 | 两两距离 | 人口 / 兵力 | TENSION | WAR | 第一次出兵 |
|---|---|---|---|---|---|---|
| 512 | `[[376,288],[32,32],[24,488]]` | 405 / 429 / 456 | `[192,62,127]` / `[19,6,12]` | 第 **100** 天（2 vs 3） | 第 **105** 天（2 vs 3） | 第 **150** 天（王国 2 → 城 17，28 兵） |
| 1024 | `[[760,584],[32,32],[24,1000]]` | 845 / 914 / 968 | `[192,62,127]` / `[19,6,12]` | 第 **185** 天（1 vs 3） | 第 **200** 天（1 vs 3） | 第 **230** 天（王国 1 → 城 62，54 兵） |

512 档宣战时 23 城、跑完 24 城；1024 档宣战时 89 城、跑完 91 城（真实地形扩张快，战争规模大）。

### 两档 GameTest 通过条数

- `./gradlew runGameTestServer -Dsandbox.size=512`：**All 32 required tests passed :)**
- `./gradlew runGameTestServer`（默认 1024）：**All 32 required tests passed :)**
- 改动前 31 条，新增 `m6b_war_breaks_out_in_real_world` 一条。

### 构建与单测

- `./gradlew build`：`BUILD SUCCESSFUL in 9s`（7 tasks）
- `./gradlew test --rerun-tasks`：`BUILD SUCCESSFUL in 14s`，`build/test-results/test/*.xml` 汇总 **tests=151 failures=0 errors=0 skipped=0**

## 说明与取舍

- **为什么不选无条件互殴**：会废掉「接壤 + 兵力差」两条 AI 判断，隔着小半个地图也宣战，玩家看不到铺城过程；详见 `docs/adr/0020-war-ignition.md`。
- **1.4 怎么来的**：三城驻军 5 / 12 / 19；1.4 让中等国对最弱也够格（12 ≥ 5 × 1.4 = 7），2.0 时只有最强打最弱够格。再低（1.2）几乎接壤就开战，失去「强国欺负弱国」的选择性。
- **58 / 124 / 191**：几何级差，抖 ±8 后最弱 50 正好 tier2 下限、最强 199 正好不到 tier3，三城都是 tier2；驻军 5 / 12 / 19 至少差 2 兵，没有「人不一样兵一样」的假不等。
- **只抽两种排列**：实测「弱中强」排列（弱国占 1 号落点、强国占 2 号落点）300 天一次都不打；另外两种 200 个种子全部打起来。
- **粮库收口**：不是改松 G-POP-2，而是把它本来就在城市日结算末尾执行的「最多 30 天口粮」挪到整 tick 末尾再压一次；否则战斗平民伤亡会让 `food` 相对存活人口短暂超限，属于开战后才暴露的既有缺口。G-POP-2 的判据与 30 天常量一个字没动。
- **没动的**：`AI_WAR_DELAY_*`、`AI_ATTACK_MIN_TROOPS`、`GROWTH_RATE`、`capacityFor`、`FOOD_STORE_MAX_DAYS`、`OVERCAPACITY_SHRINK`、`setup start` / `SetupSites` / 玩家投落全部原样。

## 验收对照

- [x] `./gradlew build` BUILD SUCCESSFUL
- [x] `./gradlew test --rerun-tasks` 全绿（151 条，含 M6b）
- [x] `./gradlew runGameTestServer` 512 与 1024 两档都绿（各 32 条）
- [x] `docs/reports/m6b-war-ignition.md`（本文件）
- [x] `docs/adr/0020-war-ignition.md`
- [x] 分支 `YuMo-233/war-ignition`，提交后再自测并报
