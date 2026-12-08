# Item 144：hud 关掉后事件日志面板每 tick 重建

## 结论

- **病**：`/worldbox ui hud off` 之后，`AuiHud.tick()` 把事件日志文档从 AUI 文档树里拆掉，
  但 `EventLogPanel.tick()` 只看 `snapshot.log()` 位、不看 hud 位，于是**每个客户端 tick 都把裸文档重建一遍**
  （云端对照组实测 ≈17 次/秒）。修法是两道闸门：调用侧（`SandboxHud`）跟 `AuiHud` 同一条件先挡，面板侧（`EventLogTickGate`）再挡一次。
- **像素上没盖出来的原因**：对照组那 1557 次重建里有 1550 次 `paints=0`（首次合成被跳过），
  所以云端软件渲染这套帧率下裸文档没被真正画出来。**这是时序掩盖，不是没病** —— 掉帧一少就会盖。
  故本工单的验证以**结构读数**（文档创建次数 / paints）为主判据，像素读数只作旁证。
- **旧读 0.8679 的出处已订正**：那是 `docs/reports/visual-spike-cloud-runner.md:669` 记的**重拍前黑带帧**
  （重拍机制生效的证据），不是裸文档盖屏。本工单不能写成「0.8679 → 1.0000 证明修好了」。

## 根因（行号）

| 文件 | 位置 | 问题 |
|---|---|---|
| `src/main/java/com/yumo233/worldbox/client/ui/EventLogPanel.java` | `tick()` 里 `if (snapshot == null || !snapshot.log()) { detach(); return; }` | 只认日志开关位，hud 关着也继续往下走 `ensureDocument()` |
| `src/main/java/com/yumo233/worldbox/client/ui/AuiHud.java` | `tick()` 的 `if (snapshot == null || !snapshot.hud()) { remove(...); return; }`；`remove(String)` 开头就 `EventLogPanel.detach()` | hud 关 → 每 tick 拆一次文档 |
| `src/main/java/com/yumo233/worldbox/client/ui/SandboxHud.java` | `onClientTick` 里 `AuiHud.tick()` 紧跟无条件的 `EventLogPanel.tick()` | 拆完立刻又被建回来，一 tick 一个循环 |

`SimSyncService.Settings.log` 是**独立**开关（默认 `true`，`/worldbox ui log off` 才关），
`/worldbox ui hud off` 不动它 —— 所以「hud 关 + 日志开」是常态组合，不是边角。

## 改法

1. **调用侧闸门**（`SandboxHud.onClientTick`）：与 `AuiHud.tick()` 同一条件，
   `SimSnapshot snapshot = SimClientState.snapshot(); if (snapshot != null && snapshot.hud()) EventLogPanel.tick();`
   —— hud 关着一个 tick 都不进。`SelectionPanel.tick()` **不加**闸门（本工单只修事件日志）。
2. **面板侧防御**（`EventLogPanel`）：新增 `private static boolean attached`，
   每 tick 用 `doc != null && doc.isActive()` 现算（AUI 资源重载会把文档踢掉，只看 `doc != null` 会漏判），
   然后过 `EventLogTickGate.shouldTick(hudOn, attached)`：
   - hud 关 → `detach()`，一个 DOM 操作都不做（绝不在未挂载态重建 body/CSS）；
   - hud 开、未挂载 → 只 `ensureDocument()` 挂载，这一 tick 不写内容；
   - hud 开、已挂载 → 才 `LogClearPayload.consume()` + `update(snapshot)`。
   `detach()` 只在**真挂过**时记一行日志（hud 关着时它每 tick 都会被调到，否则刷屏）；`ensureDocument()` 成功/失败都同步 `attached`。
3. **判定抽成纯静态函数**：`src/main/java/com/yumo233/worldbox/client/ui/EventLogTickGate.java`，
   `public static boolean shouldTick(boolean hudOn, boolean attached) { return hudOn && attached; }`
   —— 不 import Minecraft / AUI，普通 JUnit 直接测（照 `AuiHudScale` 的路子）。
   单测 `src/test/java/com/yumo233/worldbox/client/ui/EventLogTickGateTest.java` 5 条：
   hud 关+未挂载 → false；hud 开+未挂载 → false（等挂载）；hud 开+已挂载 → true；hud 关+已挂载 → false；四组合单调性。
4. **顺带修好的链路断点**：`ci/visual/scenario/worldbox/prep-yumoai.sh` 的 `YUMOAI_REF` / `YUMOAI_VERSION`
   还停在 1.1.2 / `f997189c…`（item 120 只同步了 `build.gradle` 与 `.github/workflows/build.yml`），
   云端 visual 因 `Could not find com.yumo233:yumoai:1.1.3` 直接失败（run 47874479574）。已对齐到 `309026ef929cb8f9d0ef481811c2a340796cfdc8` / 1.1.3。

## 「hud 关期间不 tick 会不会丢历史事件」——不丢

`SimSnapshot.eventsOf(view)` 每份快照都带**最近 60 条整份列表**（`MAX_EVENTS_IN_SNAPSHOT = 60`），
按正序、带绝对序号 `seq`，与 hud/log 显示开关**无关**；`log()` 只是快照里的显示布尔位。
所以 hud 关期间客户端不刷新面板，重开时 `update(snapshot)` 会从头渲染当前整份列表（`ensureDocument()` 里
`highestSeenSeq = max(highestSeenSeq, newestSeq(...))` 只是让重开时这 12 行不闪，不动数据）。
会丢的只有两类，均属预期：① 超出最近 60 条的更旧事件（服务端环形缓冲本就只留 60，与开关无关）；
② hud 关期间的高亮动画（`highlightUntil` 在 `detach()` 里被清，重开不再补闪）。

## 验证

### 本地（rebase 到 `8f267c7` 之后复跑）

- `./gradlew build test --no-build-cache --rerun-tasks`：**BUILD SUCCESSFUL**，
  `files=66 tests=456 failures=0 errors=0 skipped=0`（含新增 `EventLogTickGateTest` 5 条）。
- `SandboxSimTest.perf()`（断言 64 城 8 军队 1000 tick 平均 < 2ms）在别的 worker 的构建同时占满 CPU 时会飘红
  （见过 2.752 / 2.974 / 2.540 / **2.106 ms**，阈值卡 2ms 太紧），单独跑该类必过；干净 worktree（origin/master `9df338d`）全量跑读数 1.842 ms 绿。
  → 既有**环境敏感**性能用例，与本改动无关（改的是客户端 UI 类，该测试不加载）。

### 云端

命令：`gh workflow run visual.yml -R YuMo-233/worldbox --ref YuMo-233/fix-eventlog-rebuild-hud -f scene=worldbox/three-cities -f gate_script=ci/visual/scenario/worldbox/g167-gate.sh -f seed=20261206`

| 组 | run | artifact | 01-clean nonblack | 判据脚本 exit |
|---|---|---|---|---|
| 修复后（rebase 后，**权威**） | `48023469274` success | `visual-worldbox-32` | **1.0000**（brightness 111.99） | **0** |
| 修复后（rebase 前，历史） | `47875984459` success | `visual-worldbox-25` | 1.0000（brightness 111.99） | 0 |
| 对照组（回退本改动，历史） | `47877205922` success | `visual-worldbox-26` | 1.0000（brightness 112.00） | 0 |

rebase 后的权威轮读数：01-clean **1.0000** / 111.99，01-full 1.0000 / 94.44；`eventlog.html` 整轮创建 **7** 次（每次 `ui hud on` 一次）、六个 hud-off 窗口全 **0** 次，
7/7 次加载 `paints≥1`；挂载日志 7 条、拆下日志 6 条。`g167-summary.md`：01-透视 / 02-正交 / 02b-正交只关hud / 05-透视重拍 / 06-透视关像素风 **PASS（exit=0）**，
07 / 08（诊断）与 09（已知差异）`exit=4`（G258 既有口径，非回归）；判据脚本本身 `exit 0`。

**rebase 说明**：PR #30 原本在 `ci/visual/scenario/worldbox/prep-yumoai.sh` 上与 master **冲突**（本分支硬写 `YUMOAI_REF=309026ef…` / `YUMOAI_VERSION=1.1.3`）。
master 的 #33「云端视觉修通」已把该脚本改成**从 `build.gradle` 抠版本号、从 `.github/workflows/build.yml` 取 ref、发布后校验 m2** —— 再钉死一份版本，
等于把刚修好的断链退回去。故 rebase 到 `8f267c7` 时该文件**整段取 master 版**、承载那处改动的提交直接丢弃。
最终 diff 只剩五个文件：`EventLogPanel.java`、`EventLogTickGate.java`、`SandboxHud.java`、`EventLogTickGateTest.java`、本报告。

对照组分支 `YuMo-233/item144-control-prefix` = rebase 前的 HEAD 后**只**把 `EventLogPanel.java` / `SandboxHud.java`
回退到当时的 origin/master、删掉 `EventLogTickGate(.Test).java`，保留 `prep-yumoai.sh` 的 1.1.3（否则那一轮云端装不上依赖，跑不起来）。

**工单要求核的三件事**

| 判定 | 读数 | 结论 |
|---|---|---|
| ① hud off 帧 nonblack ≥ 0.99 | 修复后 01-clean **1.0000**（`48023469274` 与 `47875984459` 两轮同值）；02 / 02b / 05 / 06 全 1.0000 | 达标（旧记的 0.8679 是重拍黑带帧，见「结论」第三点） |
| ② 该帧不再有裸 Event Log 文档 | **结构**：`eventlog.html` 文档创建次数，对照组整轮 **1557**（每个 hud-off 窗口 12~15s 内 **219 / 220 / 240 / 240 / 260 / 262**，≈17 次/秒），修复后 `47875984459` 整轮 **7**、`48023469274` 整轮 **7**（每次 `ui hud on` 恰好 1 次），hud-off 窗口 **0**。paints 分布：对照组 1550/1557 次 `paints=0`；修复后 7/7 次 `paints≥1` | 成立：修复后 hud 关期间一次都不建 |
| ③ hud on 帧里日志照常显示 | 每次 `ui hud on` 恰好 1 次创建且 `paints≥1`；面板区像素（见下）hud 关 brightness 101.6 → hud 开 51.1，近黑像素 30939 → 58979 | 成立：暗底 + 高对比文字正常画出来 |

**面板区像素探针**（自写脚本，未入库）：云端 `guiScale:0`（auto）在 854×480 窗口下是 427×240 GUI 档，
`hud.css` 的 `vw<540` 矮档分支把日志还原成 `left:8 / top:26 / width:176`，屏幕像素约 `(16,52)-(368,452)`。读数（两组数值一致）：

| 区域 | 01-clean（hud 关） | 01-full（hud 开） |
|---|---|---|
| 面板区 `(16,52,368,400)` 亮度 / 近黑占比 | 101.6 / 0.2526 | 51.1 / 0.4815 |
| 左上 `(0,0,420,170)` 亮度 / 近黑像素数 | 171.0 / 131 | 112.8 / 1026 |

左上角两组都只有百来个近黑像素（无文字块），与「对照组也没把裸文档画出来」一致；
hud 开时面板区整体压暗、近黑像素翻倍，就是半透明暗底 + 文字的效果。

**门禁**（`ci/visual/scenario/worldbox/g167-gate.sh`，两组同结果）：01-透视 / 02-正交 / 02b-正交只关hud / 05-透视重拍 / 06-透视关像素风 **PASS**；
07 / 08（诊断）与 09（已知差异）RED，属既有口径（`GATES.md` G258：像素级门禁只认透视干净帧 01 / 05 / 06），非本次回归。
02b（只关 hud）帧与 02 完全相同（`unique=245`）——本场景下 hud 开关不改变画面，进一步说明对照组的症状只能从结构读数上看。

**PR 门禁**：PR #30 的 `Build & GameTest` 云端 run `47882325880` **success**。

**客户端日志旁证**：修复后 `ui hud off` 每条恰好对应一条「事件日志面板已拆下」、`ui hud on` 每条恰好一条「已挂载」，
全程 7 挂 / 6 拆，跨 57 秒 hud-off 窗口无重复重建。

## 边界（不归本仓库 / 不在本工单）

- **yumoai 的底部提示条**：属 yumoai 引擎侧 UI，不归 worldbox。**已知、不归本仓库**，本次不动。
- **`SelectionPanel` 同类隐患**：`tick()` 也是「`snapshot.panel()` 一关就 detach」，共用 `AuiHud` 的拆除路径，
  结构同构但本次**不改**（工单只修事件日志）。视觉场景拍图时选中恒为 `none`，暂未暴露；
  若要根治，照 `EventLogTickGate` 加同一道闸门即可。
- `GATES.md` 未改（本 worktree 内也没有该文件；本轮不新增门禁，读数靠 `g167-gate.sh` 与结构日志）。

## 指针

- 调试入口：`docs/debug_md/INDEX.md`；云端拍图口径见项目 `CLAUDE.md`「云端拍图」一节。
- 临时产物（截图、日志、探针脚本 `.tmp-item144/`、对照组 worktree）均未入库，可按本节 run 号重新下载。