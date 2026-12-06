# REPORT · 人口承载上限（G-POP-1 ~ G-POP-6）

- 分支：`YuMo-233/pop-cap`（从 `master` 的 `2c1bdc7` 起）
- 日期：2026-12-05
- 工单：`C:/Users/Administrator/.orca/bots/bot/specs/worldbox-population-cap.md`（看板 Item #74）
- 同轮追加：Item #72 的内存门禁调整（客户端堆 2G → 3G）

## 一句话

给人口加了「承载上限 + logistic 增长」，给粮库加了「30 天口粮」上限。1500 天 1024 沙盘从改前的
全图 1.98 亿 / 单城 756 万，压到 108 城 / 总人口 129,600 / 单城最高 1,200；60 人长到 800 用 305 天，
曲线手感还在，饥荒照旧掉人，确定性和既有门禁一条没退。

## 改前 / 改后关键数字

| 指标 | 改前（M6-9 十分钟自跑） | 改后（1024 沙盘 1500 天） |
|---|---|---|
| 单城最高人口 | 7,562,068 | **1,200**（正好等于承载） |
| 全图总人口 | 198,570,061 | **129,600** |
| 城数 | 98（第 1154 天） | 108（上限 128） |
| 单城粮库上限 | 无上限，净结余恒正 | `人口 × 30`，实测最大 36,000 |
| 60 → 800（tier4） | 无承载概念，人口一直指数涨 | **305 天**（60→200 用 96 天，tier3→tier4 209 天） |

改前数据来自 `GATES.md` M6-9 的实测日志（第 1154 天）。改后用 GameTest
`population_cap_long_run` 和单测 `PopulationCapTest` 实测，日志原文：

```
[worldbox-gametest] G-POP-2 1024 沙盘 1500 天：108 城（上限 128），总人口 129600（理论上限 153600），最大单城 1200，最大粮库 36000
[pop-cap] 60 → 200：96 天；60 → 800：305 天（tier3→tier4 209 天）
```

全图整数校验：`129,600 = 108 × 1,200`；理论上限 `128 × 1,200 = 153,600`，实际严格小于。

## 改了什么

### 1. `SimRules`：新增承载/粮库常量与 `capacityFor`

`src/main/java/com/yumo233/worldbox/sim/SimRules.java`

```java
public static final int CAPACITY_BASE = 1200;
public static final int CAPACITY_MIN = 200;
public static final int FOOD_STORE_MAX_DAYS = 30;
public static final double OVERCAPACITY_SHRINK = 0.02d;

public static int capacityFor(double yield) {
    // round(CAPACITY_BASE × yield)，再夹在 [CAPACITY_MIN, CAPACITY_BASE × 2]
    // yield <= 0 或 NaN 一律返回 CAPACITY_MIN
}
```

### 2. `SandboxSim.updateCityDaily`：logistic 增长 + 超载回流 + 粮库封顶

`src/main/java/com/yumo233/worldbox/sim/SandboxSim.java`

- 增长：`room = 1 - population / capacity`，`gain = ceil(population × GROWTH_RATE × happiness / 100 × room)`，
  `room <= 0` 时 `gain = 0`。
- 超载：`population > capacity` 时每天回落 `max(1, ceil(超载量 × 0.02))`，放在增长之后、tier 重算之前。
- 粮库：`food += produced - consumed` 后按 `population × 30` 封顶；`population` 用当日更新后的值，
  `food` 仍可为负，饥荒逻辑没动。

tier / 兵力 / 扩张 / 存档格式（`SimStateRecord`、`dataVersion`）全部没动。人口读取方的口径
（`recomputePolityTroops`、`EXPAND_MIN_POPULATION`、`tierForPopulation`）也没改。没有发现需要修的
int 溢出或除零：增长量在承载附近最多几十人，回流量有 `max(1, ...)` 兜底；粮库累加沿用原有的
long 中转 + int 夹紧。

### 3. 测试

- `src/test/java/com/yumo233/worldbox/sim/PopulationCapTest.java`（6 条）：
  - `capacityForScalesWithYieldAndClamps`（G-POP-1）
  - `overCapacityPopulationShrinksDaily`（G-POP-1：5000 → 4924 → 600 天内 ≤1200）
  - `longRunStaysBounded`（G-POP-2 的纯数据版：1024 沙盘 1500 天）
  - `sixtyGrowsToTier4InReasonableTime`（G-POP-3：305 天）
  - `famineStillKills`（G-POP-4）
  - `determinismOver2000Ticks`（G-POP-5：两次 `SimSnapshot.encode()` 逐字相同）
- `src/main/java/com/yumo233/worldbox/gametest/PopulationCapGameTest.java`（1 条）：
  `population_cap_long_run`，在真实 GameTestServer JVM 里跑 1024 沙盘 1500 天（G-POP-2）。
  纯 `SandboxSim`，不碰真实方块，放在自己的 `popcap` 批次，不影响别的用例。

### 4. 文档

- `GATES.md` 新增 `## 人口承载门禁（G-POP-1 ~ G-POP-6，2026-12-05）`，每条都有判据、CHECK、EXPECT 和实测数字。
- `docs/adr/0019-population-capacity.md`：为什么选 logistic + 承载上限而不是硬砍人口，以及
  1200 / 200 / 30 / 2% 四个数值的理由。
  **注意**：仓库里 `0008` 已被 `0008-ocean-and-lod-seam.md` 占用，本文件按工单指定文件名落盘，
  合入时请统一改号（例如 0011）。
- 本报告。

## 为什么选 1200

- tier4 门槛是 800，`1200 = 800 × 1.5`：大城升到 4 级后还有 50% 的增长空间，不会一升到 4 级就顶死。
- 1024 棋盘 `maxCities() = 128`，全图理论上限 `128 × 1200 = 153,600`，比改前的 1.98 亿小三个数量级，
  长跑不会再把内存、存档和网络快照撑爆。
- 1200 与 800 的差足够让 logistic 曲线在后期明显放缓但不折线：60 → 800 用 305 天，
  仍在工单要求的 150–600 天窗口内；tier3(200) → tier4(800) 用 209 天，高于 100 天下限。
- 承载下限 200 正好是 tier3 门槛，不产粮的荒漠也能养一个城邦据点，但长不成大城。

## 饥荒测试那条 449 → 436

一开始断言「总降幅正好等于 `pop/50`」，实测 449 → 436 掉了 13 人，对不上 8。查下来同一 tick 只跑了
一次 `tick()`，不是多跑：多出来的 5 人来自**超承载回流**。旱地 `yield = 0` → `capacityFor(0) = 200`，
饥荒掉 8 人后仍有 441 人，超载 241，`ceil(241 × 0.02) = 5`，所以 441 → 436。

断言已按协调者口径改成「下降量 ≥ `max(1, pop/FAMINE_DIVISOR)` 且事后人口 ≥ 1，饥荒日绝不增长」，
并在 GATES.md / 本报告里写清 8 + 5 的归因。

## 确定性（G-POP-5）

- 同 seed、同指令跑两次 2000 tick，`SimSnapshot.encode()` 的 `byte[]` 用 `assertArrayEquals` 比较，逐字相同。
- `grep -rn "Math.random" src/main/java/com/yumo233/worldbox/sim/` 无输出（0 条）。
- `System.nanoTime` 只剩 `SimHost.java:393-395` 给高度图生成计时打日志，不进入任何模拟判定。
- `SimHost` 里原有的 `System.currentTimeMillis` 只给界面倒计时，同样不参与判定。

## Item #72：客户端堆 2G → 3G

M6-9 在 2G 堆下日志有 6 条
`java.lang.OutOfMemoryError: Java heap space`（线程 `worldbox_sandbox - Light`），
本轮把 `build.gradle` 的 `runs.client` 改成：

```groovy
jvmArguments = ['-Xmx3G', '-Xms512M']
```

`G-MEM-1` 判据同步改为「长跑期间日志 0 条 `OutOfMemoryError`」，实机期望值改为
`-XX:MaxHeapSize=3221225472`，门禁没删。静态验证：

```
# User JVM Arguments
-Xmx3G
-Xms512M
```

实机客户端验证这次没跑（visual 槽一直被占，空闲内存不够），G-MEM-1-live 仍保持未勾选，
等下一次有窗口时按 GATES.md 里的步骤补。GameTestServer 两档日志的 `OutOfMemoryError` 都是 0 条。

## 门禁实跑（命令输出最后 5 行）

### `./gradlew build --console=plain`

```
[Incubating] Problems report is available at: file:///C:/Users/Administrator/orca/workspaces/%E5%B0%8F%E6%B8%B8%E6%88%8Fmod/ballyhoo/build/reports/problems/problems-report.html

BUILD SUCCESSFUL in 4s
7 actionable tasks: 1 executed, 6 up-to-date
Configuration cache entry reused.
```

### `./gradlew test --rerun-tasks --console=plain`

```
[Incubating] Problems report is available at: file:///C:/Users/Administrator/orca/workspaces/%E5%B0%8F%E6%B8%B8%E6%88%8Fmod/ballyhoo/build/reports/problems/problems-report.html

BUILD SUCCESSFUL in 13s
6 actionable tasks: 6 executed
Configuration cache entry reused.
```

### `./gradlew runGameTestServer -Dsandbox.size=512 --console=plain`

```
For more on this, please refer to https://docs.gradle.org/9.2.1/userguide/command_line_interface.html#sec:command_line_warnings in the Gradle documentation.

BUILD SUCCESSFUL in 54s
8 actionable tasks: 3 executed, 5 up-to-date
Configuration cache entry stored.
```

日志关键行：`All 31 required tests passed :)`（改动前 30 条，新增 `population_cap_long_run`），
`OutOfMemoryError` 0 条。

### `./gradlew runGameTestServer -Dsandbox.size=1024 --console=plain`

```
For more on this, please refer to https://docs.gradle.org/9.2.1/userguide/command_line_interface.html#sec:command_line_warnings in the Gradle documentation.

BUILD SUCCESSFUL in 1m 25s
8 actionable tasks: 2 executed, 6 up-to-date
Configuration cache entry stored.
```

日志关键行：`All 31 required tests passed :)`，`OutOfMemoryError` 0 条。

两档 GameTest 都通过 `mcgate.cmd` 的 `headless` 槽串行跑，跑完 `release`；没有同时起两个 MC JVM。

## jar 与打包自检

- `build/libs/worldbox-1.0.0.jar` 正常产出，522,195 字节。
- `unzip -l build/libs/worldbox-1.0.0.jar | grep -c "META-INF/jarjar/"` → `0`。
- `run/config/worldbox-common.toml` 的 `sandbox.size` 保持 1024。

## 没动的东西

- 没改其他 specs，没放宽 M1–M6 任何门禁，没修改已有 ADR（只新增了本工单要求的 ADR 文件）。
- 没动 `SimStateRecord` / `dataVersion`，没加 `sim.capacityBase` 配置项（工单标为可选）。
- 没改 tier / 兵力 / 扩张 / 战斗的判定口径。

## 后续建议

- 如果以后要让科技、粮库存或战争影响人口上限，在 `capacityFor(yield)` 的调用点加参数即可，
  不要把状态写进 `SimRules`。
- 旧存档第一次载入时会有几百万人的城，靠每天 2% 的超载回流平滑回落；如果嫌慢，可以调
  `OVERCAPACITY_SHRINK`，但不建议直接腰斩，避免读档瞬间人口曲线断崖。
- ADR 编号冲突（0008 已被海洋/LOD 接缝占用）在合入时统一处理。
