# item 311：宣战判定改成「能派出去的兵 vs 目标城实际防御」

## 结论

AI 点火不再拿「两国总兵力比 1.4」拍板，改成方向性的可行性判定：把全王国最强的一支可出征兵力，
跟对方每一座城按 `resolveBattle` 同一口径算出的实际防御逐座比，只要有一座打得动就允许 TENSION；
一座都打不动就不宣战。结盟判定取同一条判据的反面，保持「想打就不结盟」的互斥。

选的是任务里的方案 A；没有做多城合力出兵（`MAX_ARMIES_PER_CITY`、出兵来源选择都没动）。

## 改动文件

| 文件 | 改动 |
| --- | --- |
| `src/main/java/com/yumo233/worldbox/sim/SimRules.java` | 新增 `AI_WAR_FORCE_RATIO = 1.0`；旧的 `AI_TENSION_TROOP_RATIO` 只留作历史文档引用，不再参与判定 |
| `src/main/java/com/yumo233/worldbox/sim/SandboxSim.java` | 新增 `dispatchableTroops` / `cityDefense` / `canPressWar` 三个私有 helper；TENSION 点火、备战倒计时到点前的复核、`tryFormAlliance` 都改用 `canPressWar` |
| `src/test/java/com/yumo233/worldbox/sim/WarFeasibilityTest.java` | 新增 3 条纯 Java 语义测试 |
| `src/main/java/com/yumo233/worldbox/gametest/WarFeasibilityGameTest.java` | 新增 2 条 GameTest（`g311a`/`g311b`） |
| `src/test/java/com/yumo233/worldbox/sim/GamePaceProbeTest.java` | 按新读数重钉五个定点快照（详见下节） |

## 判据与实测值

判定口径：

- 能派出的兵 = 全王国城中最强的 `city.troops`，且该城 `troops >= ATTACK_MIN_STRENGTH(5)`、
  `SimRules.allowsAutoAttack(policy)`、`countArmiesFrom(city) < MAX_ARMIES_PER_CITY(1)`；
  王国 `totalTroops() >= AI_ATTACK_MIN_TROOPS(10)`（与 `updateAiArmies` 的出兵门槛同口径）。
- 目标城实际防御 = `troops * (1 + WALL_DEFENSE_BONUS(0.3) * walls) * SimRules.defenseMultiplier(policy)`
  `* 守方 allianceBonuses().defenseMultiplier()`；攻方兵力再乘 `allianceBonuses().attackMultiplier()`；
  不含 `COMBAT_JITTER(±0.2)`，与 `resolveBattle` 的确定性部分一致。
- 判据：`attack >= defense * AI_WAR_FORCE_RATIO(1.0)` 即「打得动」。

逐条实测（`WarFeasibilityTest`，seed 20261206，512 全陆）：

| 场景 | 双方兵力/防御 | 结果 |
| --- | --- | --- |
| 三城分散 vs 一城（`dispersedTroopsDoNotCountAsAttackForce`） | 甲 3 城各 50 人 = 各 5 兵（总 15）；乙 60 人 = 6 兵 1 墙 = 防御 7.8 | 25 天全程 `PEACE`，无军队出门；同时断言旧口径 15 ≥ 6×1.4 确实成立 |
| 单城集中 vs 一城（`concentratedForceDeclaresWarWhenItBeatsDefense`） | 甲 150 人 = 15 兵；乙 50 人 = 5 兵 1 墙 = 防御 6.5 | 第 5 个外交日进 `TENSION`，30 天内进 `WAR` |
| 高墙挡住总兵力优势（`wallsBlockWarEvenWithTotalTroopEdge`） | 甲 290 人 = 29 兵 2 墙；乙 205 人 = 20 兵 2 墙 = 防御 32 | 25 天全程 `PEACE`；旧口径 29 ≥ 20×1.4 本会点火 |

GameTest（两档都跑，语义断言）：

- `war_ignition_requires_dispatchable_force`（g311a）：同场景在 512/1024 两档 25 天全程 `PEACE` 且 `armies()` 为空。
- `war_ignition_uses_force_vs_city_defense`（g311b）：先观测到 `TENSION`，再观测到 `WAR`（30 天内）。

## 节奏基线重定的原因

`GamePaceProbeTest`（3 城 1024、seed 13579）在新判据下第 240 天首次 TENSION、第 255 天首次 WAR，
旧口径是第 1305/1315 天——强城能压过邻国新建小城的实际城防，属本单要打开的行为，不是人口/成长公式被碰。
证据：第 50 天读数与旧基线完全一致（城 6 / 人口 210 / 幸福 76.0 / 科技 1.00），分叉只发生在开战之后；
item 311 的 diff 只动 AI 外交，没有人口、粮食、幸福、科技公式。

按实测重钉后的五点（断言强度不变：城数、总人口写死；幸福 ±0.05、科技 ±0.005）：

| 天 | 城数 | 总人口 | 平均幸福 | 平均科技 |
| --- | --- | --- | --- | --- |
| 50 | 6 | 210 | 76.0 | 1.00 |
| 500 | 71 | 5547 | 79.4 | 7.39 |
| 1500 | 110 | 78431 | 99.4 | 48.69 |
| 3000 | 111 | 129955 | 100.0 | 99.19 |
| 5000 | 111 | 131855 | 100.0 | 100.00 |

同一脚本仍满足原有口径：科技第 2000 天到顶（要求 1800~2200）、第 5000 天总人口 131855 贴住承载（第 7200 天 131830）。

## 验收

```
gh pr checks 187
build / game-test (sandbox=512) / game-test (sandbox=1024) 全 pass
```

- build：`1078 PASSED`、`0 FAILED`；其中 `WarFeasibilityTest` 3 条、`GamePaceProbeTest` 1 条均 PASSED。
- 512 档原文：`[Server thread/INFO] [minecraft/GameTestServer]: All 154 required tests passed :)`
- 1024 档原文：`[Server thread/INFO] [minecraft/GameTestServer]: All 154 required tests passed :)`
- 两档 `] FAIL` 计数均为 1，逐行核对后唯一命中是 CI 自己的 grep 回显（命令行里含 `"] FAIL "`），真实失败 0。

运行链接：<https://github.com/YuMo-233/worldbox/actions/runs/49965631018>

## 没做 / 风险

- 没做多城合力出兵：任务给的是「或」，本单取方案 A；`updateAiArmies` 的出兵来源与目标选择未改。
- 玩家手动宣战（`DiplomacyOffice.declareWar`，只卡威望）不受影响，避免把玩家外交一起锁死。
- 宣战会在双方接壤后按「打不打得动目标城」提前发生，节奏比旧口径快；这是本单行为的直接后果，已在节奏探针里按实测重钉并留证。
