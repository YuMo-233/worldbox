# 两条墙钟计时门禁去掉假红

- 日期：2026-12-09
- 分支：`YuMo-233/flaky-gates`（rebase 到 `origin/master` = `13c3e4d`，PR #45 未合）
- 工单：`specs/worldbox-flaky-wallclock-gates.md`
- 范围：只改测试。业务代码（`CityPlateRefresher.java`、`SandboxHeightmapSender.java` 等）一行未动。

## 1. 改动前的基线

**分支起点 `origin/master` = `6ac6f50` 上的基线**，`./gradlew test --rerun-tasks`（本机空载，JDK 21，20 核）：

```
files=73 tests=505 failures=1 errors=0 skipped=0
```

唯一红的就是本研究要修的那条：

```
[perf] 64 城 / 8 军队，1000 tick 平均 2.436 ms，最慢 77.464 ms（期间城数最多 64，军队最多 8）
AssertionFailedError: 平均 tick() 2.436 ms，必须 < 2ms
```

**这条红跟本次改动无关**——它就是 `origin/master` 的原样行为，本机空载自己跑都会红。

### 基线自己跑 5 轮（同一台机器、同一份未改代码）

另起一个 worktree 检出 `origin/master`，连跑 5 轮 `./gradlew test --tests '*SandboxSimTest*' --rerun-tasks`：

| 轮次 | 退出码 | failures | 平均 tick (ms) | 最慢 (ms) | 旧阈值 2ms 判定 |
|---|---|---|---|---|---|
| 1 | 0 | 0 | 1.796 | 6.496 | 绿 |
| 2 | 0 | 0 | 1.541 | 6.225 | 绿 |
| 3 | 1 | 1 | 2.081 | 18.818 | **红** |
| 4 | 1 | 1 | 2.435 | 13.563 | **红** |
| 5 | 1 | 1 | 2.354 | 7.671 | **红** |

**5 轮里 3 轮红**，而且是在「本机空载、没跑别的 MC 实例」的条件下。同一份代码、同一台机器、
没有任何改动，红绿由墙钟抖动决定——这就是工单说的假红，也是把绝对阈值换掉的直接依据。

### rebase 后的基线

分支中途 `origin/master` 前进到 `42078a6`（合了 PR #42 / #44），rebase 后 master 自带测试数变成：

```
files=78 tests=531 failures=0 errors=0 skipped=0
```

G-FLAKY-02 的「总数不少于改动前基线」按 rebase 后的 `78 / 531` 判，实测就是 `78 / 531`，一条没少。

之后 `origin/master` 又前进到 `13c3e4d`（合 PR #41，只动视觉场景脚本与一份报告，`src/` 零改动），
分支再次 rebase；三处测试代码逐字节没变，全量测试总数仍是 `78 / 531`。

## 2. A 项：`SandboxSimTest.perf()` 改成相对基线

### 改了什么

`src/test/java/com/yumo233/worldbox/sim/SandboxSimTest.java`：

- 删掉 `assertTrue(averageMillis < 2.0d, ...)` 这个墙钟绝对阈值。
- 新增 `calibrationBaselineMillis()`：在同一 JVM、同一线程里跑一段固定校准负载，先预热两轮
  让 JIT 编译好，再取 5 次样本的中位数，得到 `baseMillis`。
- 断言改成 `averageMillis <= baseMillis * PERF_RATIO_LIMIT`，`PERF_RATIO_LIMIT = 4.0d`。
- 断言信息与 `[perf]` 日志都打印 `actual` / `base` / `K`。
- 原有覆盖一条不少：64 城 / 8 军队的规模断言、200 tick 预热、1000 tick 测量、最慢单 tick
  耗时统计全部保留，`perf()` 名字也保留。

### 为什么选相对基线而不是拆独立 Gradle 基准任务

拆成独立 task 的代价是：`./gradlew build` 就不再覆盖性能了，得另外有人记得跑那个 task。
相对基线让 `test` 一次跑完既是正确性又是性能，不增加新的「要记得跑」的门禁——而工单的痛点
恰恰是「门禁要真跑真判」。

### 校准负载为什么这么设计

负载是定长数组（4096 个 int）上的 xorshift 混合 + 读改写，跟 tick 一样吃整数运算和缓存命中。
选数组而不是纯寄存器循环，是为了让两者对缓存压力也有类似的响应；机器忙 / CPU 降频 / 换台机器
时，校准负载和 tick 一起变慢，**比值基本不变**，红绿不再由负载决定。

迭代数 `CALIBRATION_ITERATIONS = 480_000` 是实测调出来的：最初用 1_600_000，本机量到
`base ≈ 7.75 ms`，比 64 城一 tick 的 `2.3 ms` 大 3 倍多，比值的分母过大、灵敏度太低。
降到 480_000 后 `base` 落在 2.2–2.4 ms，跟 tick 同量级。校准结果写进 `volatile long
calibrationSink`，防止 JIT 把整段当死代码优化掉。

## 3. B 项：`cityPlateRefreshStepStaysWithinBudget` 改放宽到 40ms 粗保护

### 为什么 10ms 不是物理上界

`SandboxHeightmapSender.refreshColumns`（`src/main/java/com/yumo233/worldbox/far/SandboxHeightmapSender.java:261`）
按行（z）循环，**每啃完一行才看一次 deadline**，所以单次处理的真实耗时天然等于
「10ms + 最后一行的耗时」，取决于这一行有多宽、方块读取有多快。10ms 是**切片目标**，不是墙钟上界。

叠加机器因素：历史实测超标到 13 ms（`docs/reports/nameplate-hd.md:292` 另记了冷 JVM 首刷 26 ms）。
拿 10ms 当断言，等于要求「切片目标必须被精确命中外加机器不能有任何抖动」，那必然假红。

### 改了什么

`src/main/java/com/yumo233/worldbox/gametest/CityPlateGameTest.java`：

- 新增常量 `STEP_CEILING_MILLIS = 40L`，注释里写清「这是防跑飞的粗保护，真性能判据不在这里」，
  并把上面「切片目标 vs 物理上界」的理由与实测数字写进去。
- 循环内断言与尾部 `worst` 断言都从 `10L` 改成 `STEP_CEILING_MILLIS`。
- `LOGGER.info` 的文案从「预算 10 ms」改成「防跑飞上限 40 ms」，免得日志继续误导。
- 正确性断言一条没动：`!dirty()`、`steps >= 1`、`after == baseBefore + 3` 全部保留。

40ms 取的是预算的 4 倍，在实测抖动上界（26 ms）之外，同时仍能抓住「整图像素级重算」这种
几百毫秒到秒级的真跑飞——粗保护该干的事它还能干。

### 为什么这里不用相对基线

这条用例的单次耗时几乎全花在世界方块读取上，不读世界的校准负载跟它没有可比性；而读世界的
校准（先刷一遍量基准）又会把被测行为本身先跑一遍，脏标、缓存状态全都变了，量出来的基准不干净。
这种「耗时由 I/O 主导、没有一个便宜且同构的替代负载」的场景，放宽绝对上限 + 注释写清语义
比硬凑一个不可靠的相对比更诚实。

### 关于工单里 `src/main` 零改动那条

工单第 25 行要求改 `cityPlateRefreshStepStaysWithinBudget`，第 29 行和 G-FLAKY-06 又要求
`src/main` 零改动，这两条互斥：这个 GameTest **物理上就住在 `src/main/java/com/yumo233/worldbox/gametest/`**。
NeoForge 的 GameTest 必须注册进 mod 源集才会被 `runGameTestServer` 收集，挪到 `src/test` 就不注册、
根本不跑。所以按「不改业务代码」的本意执行，经 coordinator 确认后口径定为：

> `src/main/**` 只许出现 `CityPlateGameTest.java` 一个文件，且只许动测试断言与注释；
> 业务代码一行不动。

G-FLAKY-06 按这个口径判。

## 4. 抖动实测数据

### 4.1 A 项：空载连跑 5 轮（改后，终版代码）

命令：`./gradlew test --tests '*SandboxSimTest*' --rerun-tasks --console=plain`，每轮退出码 0。

| 轮次 | actual (ms) | base (ms) | 比值 | K | 最慢单 tick (ms) | 新门禁 | 旧 2ms 阈值 |
|---|---|---|---|---|---|---|---|
| 1 | 1.684 | 2.334 | 0.721 | 4.0 | 7.059 | 绿 | 绿 |
| 2 | 2.664 | 2.582 | 1.032 | 4.0 | 33.838 | 绿 | **红** |
| 3 | 1.992 | 2.421 | 0.823 | 4.0 | 31.841 | 绿 | 绿（贴边） |
| 4 | 1.851 | 2.633 | 0.703 | 4.0 | 11.629 | 绿 | 绿 |
| 5 | 2.862 | 2.399 | 1.193 | 4.0 | 18.250 | 绿 | **红** |

每轮都是 `tests=8 failures=0 errors=0 skipped=0`。

**比值区间 0.703–1.193**，K=4.0 有 3.4 倍余量。而**这 5 轮里有 2 轮用旧的 2ms 阈值会红**
（第 2 轮 2.664 ms、第 5 轮 2.862 ms），第 3 轮 1.992 ms 贴边——同一份代码、同一台机器，
红绿完全由抖动决定，对比之下新门禁 5 轮全绿。

补充：这批是 rebase 到 `42078a6` 之后跑的。rebase 前从 `6ac6f50` 切出的初版分支上另跑过 5 轮，
比值 0.706 / 0.906 / 0.848 / 0.787 / 0.769，同样全绿，其中第 2 轮 actual 2.097 ms 旧阈值也会红。

### 4.2 A 项：加载态

负载：4 个 Python 满核忙循环（本机 20 核），同时另起一个 worktree 检出同一 HEAD 并行跑
`test --tests '*SandboxSimTest*' --rerun-tasks`，本机同时跑 `runGameTestServer -Dsandbox.size=512`。

```
tests=8 failures=0 errors=0
[perf] 64 城 / 8 军队，1000 tick 平均 2.238 ms，最慢 25.995 ms（期间城数最多 64，军队最多 8）
[perf] 实际 2.238 ms / 基准 2.430 ms = 0.921 倍（上限 K=4.0，校准负载 480000 次迭代）
```

最慢单 tick 从空载的 7–34 ms 涨到 25.995 ms，但**比值 0.921 仍落在空载区间内**——校准基线
跟着一起变慢了（2.430 ms vs 空载 2.3–2.6 ms），这正是设计意图。

补充：rebase 前用 6 个忙循环 + `./gradlew build` 另测过一轮，比值 0.804（actual 1.798 / base 2.237，
最慢 13.496 ms），同样绿。

### 4.3 B 项：GameTest 两档 + 加载态

命令：`./gradlew runGameTestServer -Dsandbox.size=<512|1024> --console=plain`（rebase 后终版代码）。

| 场景 | 地坪尺寸 | 处理次数 | 最慢单次 (ms) | 上限 (ms) | 城心 topSolid | 结论 |
|---|---|---|---|---|---|---|
| 512 空载 | 170×170 | 1 | 0 | 40 | 78 → 81 | 绿 |
| 1024 空载 | 300×300 | 1 | 2 | 40 | 67 → 70 | 绿 |
| 512 加载态（见 §5.4） | 170×170 | 1 | 0 | 40 | 78 → 81 | 绿 |

三档都是 `All 98 required tests passed :)`（rebase 前是 94 条，master 带进来 4 条）。
`lastStepMillis()` 是整数毫秒，不足 1 ms 报 0，所以显示 0 ms 属正常。

## 5. G-FLAKY-01..06 复跑输出

### G-FLAKY-01 `./gradlew build`

```
BUILD SUCCESSFUL in 3s
7 actionable tasks: 1 executed, 1 from cache, 5 up-to-date
```

退出码 0（rebase 后终版复跑；rebase 前那次是 `BUILD SUCCESSFUL in 32s`）。

### G-FLAKY-02 `./gradlew test --rerun-tasks`

退出码 0，`BUILD SUCCESSFUL`。数 `build/test-results/test/*.xml`（rebase 后终版）：

```
files=78 tests=531 failures=0 errors=0 skipped=0
```

对比 rebase 后基线 `files=78 tests=531`（master 自带，见 §1）：**总数没少，failures=0**。
分支起点 `6ac6f50` 上的改动前基线是 `files=73 tests=505 failures=1`，多出来的 5 个文件 / 26 条
是 rebase 带进来的 master 新测试，不是本次新增。

### G-FLAKY-03 连跑 5 轮 `SandboxSimTest`

5 轮退出码全部为 0，读数见 §4.1 的表。

### G-FLAKY-04 加载态

负载：4 个满核 Python 忙循环，同时另起一个 worktree 检出同一 HEAD 并行跑 `SandboxSimTest`，
本机同时跑 `runGameTestServer -Dsandbox.size=512`。两个 gradle 进程退出码都是 0：

- perf：`实际 2.238 ms / 基准 2.430 ms = 0.921 倍`，`tests=8 failures=0 errors=0`（读数见 §4.2）
- cityPlate：`最慢 0 ms（防跑飞上限 40 ms）`，`All 98 required tests passed :)`（读数见 §4.3）

两者都绿。

### G-FLAKY-05 变异验证

把 `PERF_RATIO_LIMIT` 临时改成 `0.0001d`：

```
$ ./gradlew test --tests '*SandboxSimTest*' --rerun-tasks --console=plain
EXIT=1
BUILD FAILED in 15s
tests=8 failures=1 errors=0
FAILURE: org.opentest4j.AssertionFailedError: 平均 tick() 1.627 ms 超过同机校准基线的 0.0 倍：
  实际 1.627 ms / 基准 2.343 ms = 0.694 倍，上限 0.0 倍 ==> expected: <true> but was: <false>
```

改回 `4.0d`：

```
$ ./gradlew test --tests '*SandboxSimTest*' --rerun-tasks --console=plain
EXIT=0
tests=8 failures=0 errors=0 skipped=0
[perf] 实际 1.999 ms / 基准 2.296 ms = 0.871 倍（上限 K=4.0，校准负载 480000 次迭代）
```

**变异版真红、原版真绿**，说明这条门禁确实在判、不是摆设。

### G-FLAKY-06 改动范围

```
$ git diff --stat origin/master...HEAD
 docs/reports/flaky-wallclock-gates.md              | 271 +++++++++++++++++++++
 .../worldbox/gametest/CityPlateGameTest.java       |  30 ++-
 .../com/yumo233/worldbox/sim/SandboxSimTest.java   |  79 +++++++-
 3 files changed, 371 insertions(+), 9 deletions(-)
```

`src/main/**` 下只有 `CityPlateGameTest.java` 一个文件（该文件是 GameTest，属测试代码，理由见 §3），
业务代码零改动。`SandboxSimTest.java` 在 `src/test/**`，报告在 `docs/reports/**`。`build.gradle` 未改
（A 项选了相对基线而不是拆独立基准任务，不需要新 task）。

`GATES.md` 是 gitignore 掉的本地文件，不在版本控制里，所以不出现在 diff 里。按项目规则给这次去假红
追加了一条 **G324**（现有最大号 G323 + 1），记录两条门禁的新断言口径与实测读数，便于下次准入时查。

## 6. 结论

两条墙钟门禁都不再靠「机器此刻有多快」决定红绿：

- A 项把绝对阈值换成同机校准基线的 4 倍，空载实测比值 0.703–1.193、加载态 0.921，K=4.0 余量 3.4 倍。
  同一台机器上，旧阈值 5 轮里有 2 轮会红（rebase 后 2.664 / 2.862 ms，rebase 前 2.097 ms），新门禁 5 轮全绿。
- B 项把 10ms 这个「切片目标」误当墙钟上界的问题改成 40ms 防跑飞粗保护，实测最慢 0–2 ms，
  真性能由 `SandboxSimTest.perf()` 的相对基线门禁负责。

零 `@Disabled`、零 `assumeTrue`、零删断言；五轮连跑、加载态、GameTest 512/1024 两档全绿，
变异验证确认门禁真判。`origin/master...HEAD` 的 `src/main/**` 里只有 `CityPlateGameTest.java` 一个文件。

PR #45 云端 CI 多次双绿，其中 run 48164533821：`build` pass 49s、`game-test` pass 4m43s；每次 push 后 CI 都全绿。
具体 run 号另见 `GATES.md` 的 G324（该文件 gitignore 掉，不随版本走）。
