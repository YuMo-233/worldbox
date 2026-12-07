# Item 104 补丁：修掉「第一场战斗被水位线吞掉」+ 门禁量法改成差分

日期：2026-12-07　分支：`YuMo/war-visuals`（`0db0f6a` 之后接着做，未动 master、未开 PR）
涉及文件：`WarArtLayer.java`（改）、`WarTraceBook.java`（新）、`WarTraceBookTest.java`（新）、
`tools/war_shot_stats.py`（改）、`GATES.md`（补 G168 ~ G172 与 G104F-1 ~ 4）

## 一句话

进世界后的第一条快照只要一条事件都没有，`seqInitialized` 就没落下标记，于是**接下来那场真正的战斗
被当成首帧只记成水位线**，血迹与破城火焰永远画不出来（实机 5 张图血迹 0 px、火焰 0 px）。
本批把痕迹状态机抽成纯逻辑类 `WarTraceBook`、把「收到过快照」的标记提到空事件返回之前，并用 6 条单测
把三条水位线路径钉死；同时把截图取证脚本从「单图数精确色值」改成「战斗前后两帧做差、只在差异像素里分色带」。

## 一、根因（代码事实）

修之前 `WarArtLayer.harvest(SimSnapshot)` 是这么写的：

```java
long maxSeq = Long.MIN_VALUE;
for (SimSnapshot.EventInfo event : snapshot.events()) { if (event.seq() > maxSeq) maxSeq = event.seq(); }
if (maxSeq == Long.MIN_VALUE) {
    return;                       // ← 事件为空直接返回，seqInitialized 保持 false
}
if (!seqInitialized) {
    seqInitialized = true;        // ← 于是下一个"有事件"的快照被当成首帧
    lastSeq = maxSeq;             // ← 里面那场战斗只被记成水位线，痕迹永远不生成
    return;
}
```

于是只要「第一条快照的事件列表为空」——新开沙盒第 1 天、或者刚好没有事件——下面这条链就断了：

1. 空快照 → 提前 `return`，`seqInitialized` 还是 `false`；
2. 第一场战斗进快照 → 走进 `!seqInitialized` 分支 → 只把 `lastSeq = maxSeq` 记成水位线；
3. 这批 BATTLE 事件**一条都没进痕迹表**，血迹 0 px、破城火焰 0 px（实机 5 张图就是这个现象）；
4. 之后每一场战斗都能正常入表，所以这个 bug 只在「进世界后的第一场战斗」上发作，极难在看图时归因。

## 二、修法

### 2.1 标记的时机（真正的修复）

「已经收到过快照」这件事与「这一帧有没有事件」无关，所以 `!seqInitialized` 分支必须排在空事件返回**之前**：

```java
if (!seqInitialized) {
    // 进世界第一条快照：只记水位线，不给历史战斗补一堆血迹。
    // 注意这一句必须在「空事件提前返回」之前：空快照也要落下「收到过快照」的标记，
    // 否则下一场真实战斗会被当成首帧只记成水位线，血迹与破城火焰永远画不出来。
    seqInitialized = true;
    lastSeq = maxSeq;   // 空快照时 maxSeq 仍是 Long.MIN_VALUE，水位线保持最小，不吞后续事件
    return;
}
if (maxSeq == Long.MIN_VALUE) {
    // 空快照：没有新事件，水位线不动
    return;
}
```

三条路径逐条复核（也逐条写了单测）：

| 路径 | 行为 | 单测 |
| --- | --- | --- |
| 第一条快照事件为空 | 落标记、水位线 `Long.MIN_VALUE`，不返回痕迹；下一场战斗正常入表 | `emptyFirstSnapshotThenBattleKeepsTrace` |
| 第一条快照就有历史战斗 | 只记水位线，**不补历史血迹**（这条语义原样保留） | `firstNonEmptySnapshotOnlySetsWatermark` |
| 之后的战斗 | `seq > lastSeq` 且 `eventKind() == BATTLE` 才入表；同一份快照重复喂不重复 | `sameSnapshotTwiceNoDuplicate` |

### 2.2 状态机抽成纯逻辑类

`harvest / prune` 原来埋在渲染器里（静态字段 + 私有方法），没法单测。现在抽成
`com.yumo233.worldbox.client.pixel.WarTraceBook`：不碰 GL、不碰 `Minecraft`、不 import `net.minecraft`，
输入是「一帧事件列表 + `System.nanoTime()`」，输出是痕迹列表。

| API | 语义 |
| --- | --- |
| `void harvest(List<SimSnapshot.EventInfo> events, long nowNanos)` | 收一帧；新痕迹以 `nowNanos` 为出生时刻；末尾按上限裁一次 |
| `void prune(long nowNanos)` | 丢掉 `bornNanos < now - TRACE_LIFETIME_NANOS` 的，再按上限裁 |
| `List<WarArtGeometry.Trace> traces()` | 只读副本（`List.copyOf`），渲染每帧取一次 |
| `int size()` / `void clear()` | 诊断用 / 世界卸载时连带水位线一起作废 |
| `TRACE_LIFETIME_NANOS = 10_000_000_000L`、`MAX_TRACES = 64` | 常量从 `WarArtLayer` 搬过来，单测直接引用，不再两处各写一份 |

`WarArtLayer` 的改动：

- 删掉 `traces` / `lastSeq` / `seqInitialized` 三个静态字段与 `TRACE_LIFETIME_NANOS` / `MAX_TRACES` 两个常量，换成
  `private static final WarTraceBook traceBook = new WarTraceBook();`
- `render(...)` 里改成
  `long now = System.nanoTime(); traceBook.harvest(snapshot.events(), now); traceBook.prune(now);`
  血迹调用改成 `WarArtGeometry.blood(traceBook.traces(), now, WarTraceBook.TRACE_LIFETIME_NANOS, height)`；
- `diagnosticsLine()` / `liveTraces()` / `release()` 改走 `traceBook.size()` / `traceBook.traces()` / `traceBook.clear()`；
- 删掉原来的 `harvest()` / `prune()` 私有方法与不再用的 `Iterator` import。
- 行为不变的地方：痕迹仍是「插入序 = 年龄序、超 64 丢最旧、10 秒墙钟过期、快照重置（`maxSeq < lastSeq`）
  时全部作废」，只是 `bornNanos` 由方法内 `System.nanoTime()` 改成调用方传进来的 `now`（同一帧同一个值）。

## 三、单测读数（6 条）

`src/test/java/com/yumo233/worldbox/client/pixel/WarTraceBookTest.java`，纯 JUnit 5，无 Mock、无 GL：

| 用例 | 断言 | 补丁前 | 补丁后 |
| --- | --- | --- | --- |
| `emptyFirstSnapshotThenBattleKeepsTrace` | 空帧 → BATTLE(seq=5) → 痕迹 1 条、seq=5 | **FAILED**（expected: `<1>` but was: `<0>`） | PASSED |
| `firstNonEmptySnapshotOnlySetsWatermark` | 首帧 BATTLE(seq=3) → 0 条；再喂 seq=4 → 1 条 | PASSED | PASSED |
| `sameSnapshotTwiceNoDuplicate` | 同一份快照连喂两次 → 仍是 1 条 | PASSED | PASSED |
| `capturedFlagPropagates` | params 第三位 `"1"`→`captured()` true；`"0"` / 缺参 → false | **FAILED**（expected: `<3>` but was: `<0>`） | PASSED |
| `pruneAfterLifetime` | `now-9s` 保留、`now-10s-1ns` 清空 | **FAILED**（expected: `<1>` but was: `<0>`） | PASSED |
| `maxTracesDropsOldest` | 65 条 → 留 64 条，头是 seq=2、尾是 seq=65 | **FAILED**（expected: `<64>` but was: `<0>`） | PASSED |

补丁前红的 4 条是同一个根因的连带：`emptyFirstSnapshot…` 先喂一帧空快照，于是后面所有事件都被当成
首帧水位线吞掉，凡是「先空帧再打仗」的用例全都拿到 0 条痕迹。

### 3.1 补丁前（6 条里 4 条红）

```
$ ./gradlew test --tests "com.yumo233.worldbox.client.pixel.WarTraceBookTest" --console=plain
WarTraceBookTest > capturedFlagPropagates() FAILED
    org.opentest4j.AssertionFailedError: expected: <3> but was: <0>
WarTraceBookTest > emptyFirstSnapshotThenBattleKeepsTrace() FAILED
    org.opentest4j.AssertionFailedError: expected: <1> but was: <0>
WarTraceBookTest > maxTracesDropsOldest() FAILED
    org.opentest4j.AssertionFailedError: expected: <64> but was: <0>
WarTraceBookTest > sameSnapshotTwiceNoDuplicate() PASSED
WarTraceBookTest > firstNonEmptySnapshotOnlySetsWatermark() PASSED
WarTraceBookTest > pruneAfterLifetime() FAILED
    org.opentest4j.AssertionFailedError: expected: <1> but was: <0>
6 tests completed, 4 failed
BUILD FAILED in 7s
```

（本机控制台是 cp936，中文断言文案在控制台/XML 里会变乱码，`expected/was` 这些 ASCII 判据不受影响，
所以上面只贴了 ASCII 部分。）

### 3.2 补丁后（6 条全绿）

```
$ ./gradlew test --tests "com.yumo233.worldbox.client.pixel.WarTraceBookTest" --console=plain
WarTraceBookTest > capturedFlagPropagates() PASSED
WarTraceBookTest > emptyFirstSnapshotThenBattleKeepsTrace() PASSED
WarTraceBookTest > maxTracesDropsOldest() PASSED
WarTraceBookTest > sameSnapshotTwiceNoDuplicate() PASSED
WarTraceBookTest > firstNonEmptySnapshotOnlySetsWatermark() PASSED
WarTraceBookTest > pruneAfterLifetime() PASSED
BUILD SUCCESSFUL in 2s
```

## 四、门禁（G104F-1 ~ G104F-4）

### G104F-1 全量构建

```
$ ./gradlew build --console=plain
BUILD SUCCESSFUL          （退出码 0；build/build-g104f1.log）

# 再强制一遍，确保是真编译不是全 UP-TO-DATE：
$ ./gradlew build --console=plain --rerun-tasks
> Task :createMinecraftArtifacts
> Task :compileJava
> Task :compileTestJava
> Task :jar
> Task :test
> Task :build
BUILD SUCCESSFUL in 20s   （14 个任务无一 UP-TO-DATE）
```

### G104F-2 全量单测

```
$ ./gradlew test --no-build-cache --rerun-tasks --console=plain
BUILD SUCCESSFUL in 33s   （6 actionable tasks: 6 executed）

# 聚合 build/test-results/test/*.xml（44 个 XML）
tests=324 failures=0 errors=0 skipped=0
```

**324 = 基线 318 + 本批 6**，失败数 0、错误数 0。（没用 `cleanTest test`，那会从 build cache 秒还原。）

### G104F-3 新单测先红后绿

补丁前 `6 tests completed, 4 failed` / `BUILD FAILED in 7s`，补丁后 6 条全 PASSED / `BUILD SUCCESSFUL in 2s`；
两次输出全文见本文 §3.1 / §3.2。

### G104F-4 G168 ~ G172 维持未拍

`GATES.md` 里 G168 ~ G172 五条都是 `[ ]`，没有任何截图读数，每条原处只加了一句
「取证改为差分量法，见 `tools/war_shot_stats.py --before/--after`」。

需要说明一处事实：本批开工时 `GATES.md` 的「战争可视化门禁（G163 ~ G172）」节里**只有 G163 ~ G167**，
G168 ~ G172 五条压根没写。本次按 `specs/worldbox-war-visuals.md` §4 的定义把这五条补成 `[ ]` 未拍条目
（没有编造任何读数），并在报告里标明这一点。

## 五、截图取证工具改成差分量法

`tools/war_shot_stats.py` 原来的单图精确色值判据不可用，两个根因：

1. **裸色在屏幕上不存在**。血迹 / 火焰的 alpha 起手是 220（`WarArtGeometry.blood` 里
   `Math.round(220.0F * life)`），永远跟地形混合再上屏，`#8E1414` / `#FFA000` 一个像素都不会出现，
   按精确色值数必然为 0（之前量出「火焰 0 px」其实连判据本身都是坏的）。
2. **静态 HUD 会被当成线索**。实测 `x=48..51, y=228..239` 那块 `(160,4,30)` 红块四张图一模一样，
   单图计数分不清「画上去的」和「本来就在那儿的」。

新用法固定为：

```
python tools/war_shot_stats.py --before A.png --after B.png [--diff 12] [--crop x,y,w,h] [--color NAME=RRGGBB ...] [--json]
```

- 逐像素求差，**任一通道差 > 12** 才算差异像素，先打印差异像素总数（分母）与 bbox；
- 只在差异像素里按混合后的色带分类：血迹 `R-G>55 & R>90 & B<75 & G<85`、
  火焰 `R>185 & 115<G<205 & B<80`、火焰黄 `R>195 & G>185 & 90<B<160`；
- 每种色带单独打印 count + bbox；全为 0 / 两帧完全一致时打印中文判读；
- `--color` 可选，用来数 alpha=1 的实色（如战线红 `D32F2F`），同样只数差异像素内的。

自测（合成两张 64×64 图，埋 100 个血迹、16 个火焰、12 个黄心、1 个「变了但不在任何色带」的像素）：

```
$ python tools/war_shot_stats.py --before .tmp-item104/syn_before.png --after .tmp-item104/syn_after.png --color frontline=D32F2F
size=64x64 pixels=4096 diff_threshold=12
diff       count=    129 bbox=[10, 10, 50, 50]   <- 差异像素总数（分母）
blood      count=    100 bbox=[10, 10, 19, 19]
flame      count=     16 bbox=[30, 30, 33, 33]
flame_hot  count=     12 bbox=[40, 40, 45, 41]
color_frontline count=      0 bbox=None   (差异像素里的实色)
判读：三种色带在差异里都有像素，血迹 / 火焰都画上去了
```

读数与埋点完全对上（100 + 16 + 12 + 1 = 129），判据没有串色。

用它回放 `docs/debug_shots/war/` 里那批既有截图（**只用来验证脚本，不当门禁证据**）：

```
02-blood-before.png → 02-blood-2s.png   size=854x480  diff=77208  blood=51  flame=6  flame_hot=3
03-fire-nosprite.png → 03-fire-nosprite-2s.png          diff=0     blood=0   flame=0  flame_hot=0
```

这批图不是严格同机位（diff 占 19% 的像素，地形本身在动），所以读数不能当门禁数用；
`03-fire-nosprite` 两帧完全一致，正好对应「火焰一个像素都没画」的现象。

**差分量法的前提**：两张图必须同机位、同尺寸，否则地形 / 镜头移动会全部进差异。判读时先看
`diff` 分母是否合理（同机位下通常只有 HUD 计时与战争元素在变），异常大的分母说明机位变了、重拍。
固定 HUD 用 `--crop` 裁掉更干净。

## 六、没做的事

- **截图门禁 G168 ~ G172 一条没拍**：按要求不起客户端、不碰 mcgate 槽，五条维持 `[ ]` 未拍。
- 工作区里 `scripts/`、`tools/war_art_stats.py`、`tools/war_line_stats.py` 是别的会话留下的未跟踪取证脚本，
  跟本批要动的文件零重叠，**原样没动、也没提交**。
- `.tmp-item104/`（合成图与两次测试日志）是本机临时产物，没提交。
