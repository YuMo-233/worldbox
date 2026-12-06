# 「能玩」第一批报告：事件日志 / 信息面板 / 战争结束条件

- 日期：2026-12-06
- 分支：`YuMo-233/yumo-234-event-log`（工单写的是 `YuMo-233/playability-batch1`，实际工作区建的是前者，未改名、未 push）
- 跟踪：item 97 / 98 / 99
- 基线：master（合并时的 master 已远超建 worktree 时的 `b0fe9ee`，见「偏差」）

## 一、做了什么

### A. 事件日志（item 97）

**sim 侧（不依赖 Minecraft）**

- 新增 `sim/SimEvent.java`：不可变记录 `(day, kind, polityId, otherPolityId, x, z, messageKey, params)`，参数只收 `Object...`，`stableKey()` 供确定性测试逐条比对。
- 新增 `sim/SimEventKind.java`：`CITY_FOUNDED`、`CITY_CAPTURED`、`CITY_DESTROYED`、`WAR_DECLARED`、`WAR_ENDED`、`ALLIANCE_FORMED`、`ALLIANCE_LEVEL_UP`、`POLITY_DESTROYED`、`POPULATION_MILESTONE`。
- 新增 `sim/EventLog.java`：环形缓冲，`MAX_EVENTS = 200`，满了丢最旧；`recent(n)` 按时间正序返回（最旧在前），`addedCount()` 单调递增（给客户端做去重/水位线）。
- 事件全部在 `SandboxSim` 既有 tick 路径里派生，没有新线程、没有额外全表遍历：
  - 建城 → `CITY_FOUNDED`；
  - `resolveBattle` 城破 → `CITY_CAPTURED`（`polityId` 攻方、`otherPolityId` 守方）；
  - 宣战 / 停战 / 灭国 → `WAR_DECLARED` / `WAR_ENDED`；
  - `setStance(ALLIANCE)` → `DiplomacyOffice.formAlliance` + `ALLIANCE_FORMED`；
  - 灭国 → `POLITY_DESTROYED`；
  - 城市人口跨过 100 / 500 / 1000 → `POPULATION_MILESTONE`。
- 确定性：所有事件只由 seed、tick 序号和既有状态决定，没有 `System.currentTimeMillis()`、没有无参 `Random`。

**同步**

- `SimSnapshot.VERSION` 从 4 升到 5，顶层加 `events` 列表，只带最近 `MAX_EVENTS_IN_SNAPSHOT = 60` 条；同时加了 `panel` / `log` 两个开关位和 `marchSpeed`。
- `SimSyncService.Settings` 新增 `panel = true`、`log = true`，`/worldbox ui panel on|off` 与 `/worldbox log on|off` 都写这里；快照里同时带 `territoryBeam`（master 已有）与这两个新开关。

**客户端面板**

- 新增 `client/ui/EventLogPanel.java`：右下浮层，12 行，格式「第 N 天 一句话」，文案全走语言文件；新事件行高亮 1.5 秒（加/摘 `wb-log-new` 类，AUI 不做动画）；不抢焦点、不拦输入。
- 新增 `client/ui/SelectionPanel.java`：选中城市/军队的信息面板，见 B。
- `AuiHud.remove()` 里一并 detach 两块浮层；`SandboxHud.onClientTick` 每 tick 驱动。
- 资源：`worldbox/pages/hud/eventlog.html`、`panel.html`、`hud.css` 追加 `.wb-log*` / `.wb-sel*` 样式，`HudResources.UI_VERSION` 升到 `2`。
- 语言文件 `zh_cn.json` / `en_us.json` 补齐日志与面板全部 key。

**指令**

- 新增 `command/EventLogCommands.java`，挂在 `/worldbox log`：
  - `on|off`：面板显示开关（走快照开关，服务端权威）；
  - `latest [n]`：聊天栏打印最近 n 条（默认 10，服务端权威）；
  - `clear`：只清客户端列表（`clearedSeq` 推到当前水位），服务端日志不动。

### B. 选中信息面板（item 98）

- `client/ui/SelectionPanel.java`，纯读 AUI 平面文档，不穿透、不拦输入：
  - 城市：城名、所属政体、人口 / 容量、驻军、墙壁数、粮食、联盟等级（无联盟显示「无」）；
  - 军队：所属政体、兵力、来源城、目标城（无目标显示「驻扎」）、每步行进格数；
  - 没选中不画（`SELECT_NONE` 直接 detach）。
- 数据只读 `SimClientState` / 快照；没有为面板改 sim 逻辑。`SimSnapshot.PolityInfo` 补了只读字段 `allianceLevel`，快照版本随 A 一起升到 5；**没有升 `SimStateRecord.DATA_VERSION`**（存档结构没动）。
- `/worldbox ui panel on|off` 控制显示，默认开。
- 中英文案齐全。

### C. 战争结束条件（item 99）

- **灭国结算**：`SandboxSim.captureCity` 发现旧主城市集合清空 → 记 `pendingEliminations`；tick 内 `flushEliminations()`：
  - 解散该国全部军队；
  - 清掉涉及它的 `stances`（正在 WAR 的补 `WAR_ENDED`）；
  - `DiplomacyOffice.clearTrucesFor` + `removePolity`：从所有联盟成员表摘掉，联盟不足 2 人整个解散，清贡赋/停战/开战记录；
  - 清玩家绑定与 AI 计时；
  - 从 `polities` 移除，派 `POLITY_DESTROYED`；
  - `nextCityId` / `nextPolityId` 只增不减。
- **停战 TRUCE**：`resolveBattle` 末尾无论城破与否都 `startTruceBetween`，写 `DiplomacyOffice.peaceCooldownUntil = day + PEACE_COOLDOWN_DAYS(10)` 并把 stance 置 `TRUCE`；到期由 `updateTruces()` 回 `PEACE`。
  - 停战期间 `canDeclareWar` / `declareWar` / `orderAttack` 全部拦截，出兵抛「还在停战期（第 N 天才结束），不能出兵」；
  - `Stance.java` 里「v0 只占位，不会主动进这个状态」的注释已改。
- **对局侧**：`GameService.announceDestructions` 只把新出现的 `POLITY_DESTROYED` 广播成一条全服日志（含灭国者名字），**不结束对局、不改 phase**。
- **无战争路径不变**：`WarBaselineUnchangedTest` 把改动前的 200 天基线逐城钉死。

## 二、偏差与合并说明

1. **分支名**：工单写 `YuMo-233/playability-batch1`，实际 worktree 建出来是 `YuMo-233/yumo-234-event-log`，未改名。
2. **基线错位**：建 worktree 时基线是 `b0fe9ee`，但 master 已经往前走了很多（外交办公室、联盟、声望、备战期、城市光束等）。工单点名的 `DiplomacyOffice` / `Alliance` / `PEACE_COOLDOWN_DAYS` / `WAR_RENOWN_MIN` 在旧基线上完全不存在，G141 的 284 基线也达不到。因此中段把 master 合进本分支（commit `95acda6`），冲突键逐个手工合并：
   - `SimSnapshot`：master 的 `territoryBeam`（v4）与本批的 `panel/log/events/marchSpeed` 合并为 **v5**；
   - `SimSyncService.Settings`：`territoryBeam` + `panel` + `log` 三个开关共存；
   - `SandboxUiCommands.status()`：`beam` + `panel` + `log` + `events` 都输出；
   - `GameService`：`PARTICIPANTS` / `PREVIOUS_MODES` 与 `DESTROYED_WATERMARK` 共存；
   - `DiplomacyOffice` / `Alliance` 取 master 完整实现，本批在其上补 `formAlliance` / `raiseAllianceLevel` / `startTruce` / `inTruce` / `truceUntilDay` / `takeExpiredTruces` / `clearTrucesFor` / `removePolity` / `allianceLevel`。
3. **`PEACE_COOLDOWN_DAYS` 复用**：master 的 `accept(PEACE)` 已经写 `peaceCooldownUntil`，本批的 TRUCE 直接复用它，没新增存档字段 → **`DATA_VERSION` 保持 2**。

## 三、门禁读数

| 门禁 | 命令 | 实测 |
| --- | --- | --- |
| G140 | `./gradlew build --console=plain` | `BUILD SUCCESSFUL in 13s` |
| G141 | `./gradlew test --rerun-tasks --console=plain` | `BUILD SUCCESSFUL in 22s`；聚合 41 个 XML：**tests=291 failures=0 errors=0 skipped=0**（master 基线 284） |
| G142 | `./gradlew runGameTestServer --console=plain > build/gametest.log 2>&1` | `All 75 required tests passed :)`；`failed at` 计数 **0**；退出码 0（master 基线 70 + 本批 5） |
| G143 | `EventLogDeterminismTest` | 同 seed 200 天两次，事件序列逐条相同；不同 seed 可不同 |
| G144 | `EventLogCapacityTest` | 加 500 条后 size=200、首条 day=300、尾条 day=499、严格递增；`recent` 边界与 clear 语义均通过 |
| G145 | `event_log_records_war_and_capture` | PASS（日志里同时有 `WAR_DECLARED` 与 `CITY_CAPTURED`，攻守 id 正确） |
| G146 | `war_truce_blocks_redeclare` | PASS（TRUCE、`canDeclareWar=false`、`orderAttack` 抛「停战」、外交层拒绝含「停战」） |
| G147 | `war_truce_expires_to_peace` | PASS（到期日当天仍 TRUCE，次日 PEACE，再宣战成功） |
| G148 | `polity_destroyed_removes_entity_and_alliance` | PASS（政体/城/军/联盟条目全清，`snapshot()` 不 NPE） |
| G149 | `polity_destroyed_keeps_id_monotonic` | PASS（灭国后 id 不回退，新国/新城拿更大号） |
| G150 | `WarBaselineUnchangedTest` | PASS（无战争 200 天：4 城 / 2 政体 / 0 军 / 0 战斗；赤 91 兵、蓝 92 兵；逐城 pop/food/troops/hap/tech/tier/walls 与改动前基线一致） |
| G151 | `grep -rn "import net.minecraft"` on 新增 `sim/*.java` | 无命中（`SimEvent` / `SimEventKind` / `EventLog`） |
| G152 | 真客户端截图 | `docs/debug_shots/playability/01-eventlog.png`、`02-panel-city.png`、`03-panel-army.png` |

## 四、已知限制

1. **历史只有 200 条 / 快照只带 60 条 / 面板只显示 12 行**：翻不到更早的战报；`/worldbox log clear` 只清本地视图，重进世界会重新拉回服务端最近的 60 条，客户端「已清空」状态不持久。
2. **TRUCE 只拦「再宣战 / 再出兵」**：已经在外面的军队不会自动撤回；停战状态不单独进 `stances` 存档（沿用 `peaceCooldownUntil`），读档后靠它恢复，旧档没有这条记录的世界会直接是 PEACE。
3. **信息面板的容量是「默认地形满产」**：用的是 `SimRules.capacityFor(1.0)`（1200），不按城所在地块的实际食物产出折算；军队行进格数显示全局 `marchSpeed`，单军覆写值没有单独暴露。
4. **截图门禁依赖 GUI 客户端**：本机同一时间只允许一个客户端，和另一路工人的客户端抢过机器锁；三张图是在另一客户端退出后补拍的（见 §五 记录）。

## 五、下一步建议

1. 给事件加「分类过滤」（战争 / 人口 / 外交），以及 `/worldbox log latest` 支持按类别筛。
2. 把 TRUCE 做成真正的 `stances` 条目落档，或至少在 `SimStateRecord` 里显式记录停战到期日，避免依赖「冷却」语义。
3. 信息面板补「地形食物产出」「单军速度覆写」「城墙加成百分比」，让数字能直接解释战斗结果。
4. 事件日志接战报：点击一条 `CITY_CAPTURED` 能把镜头/选中跳到那座城。
## 六、G152 实机截图记录（旧一轮，已被 §七 重拍替换）

三张图都用 `mcadb.cmd launch --project <工作区>` 起的真客户端截的（1.21.1 + Sodium，窗口模式），不是示意图；`docs/debug_shots/` 被 `.gitignore:57` 忽略，所以只落在本机磁盘，不进仓库。

| 文件 | 字节 | 世界状态 | 怎么造的 |
| --- | --- | --- | --- |
| `01-eventlog.png` | 356998 | 第 138 天、64 城、3 政体、事件 79 条 | `/worldbox setup three` → 多次 `/worldbox sim tick` → `log on` |
| `02-panel-city.png` | 356969 | 同上，选中 #1 铁炉港1（国1 @744,408，人口 231 / 兵 23 / 墙 2） | `/worldbox ui select "city:1"` |
| `03-panel-army.png` | 354397 | 同上 + 军#2（国3 家#4 @124,24，兵力 16，目标 #12） | `/worldbox sim attack 4 12` → `/worldbox ui select "army:2"` |

验证依据（没在会话里 Read 图片，按纪律人眼复核交给主人）：

- `/worldbox log latest 15` 在服务端控制台回读到 `[127天] 云杉堡2 was captured by 云杉王国 (defender 青石部落)`，另有 `CITY_FOUNDED`（如 `[138天] 铜锣港3 passed 100 people` 属 `POPULATION_MILESTONE`）等，说明日志面板拿得到真实事件流。
- 客户端日志有 `[AUI Open] ... path=worldbox/hud/eventlog.html ... stage=READY_PAINT`（40 元素、`resourceFailures=0`）和 `path=worldbox/hud/panel.html ... stage=READY_PAINT`，两张 AUI 文档确实加载并完成首帧。
- `/worldbox ui status` 回读 `panel=on log=on`，选中项分别为 `city:1` / `army:2`。

### 踩到的坑（下次直接用）

1. **`/worldbox ui select` 的 target 是 Brigadier `string()` 参数，`city:1` 不带引号解析失败**。解析失败时 Brigadier 只打错误、不触发 `withCallback`，aiscaffold 的 `mc.runCommand` 就等满 10 秒报 `command timed out after 10s`，看起来像服务端卡死。正确写法 `/worldbox ui select "city:1"`、`"army:1"`（`none` 是 literal，不用引号）。同一现象也出现在越界的整型参数上，例如 `sim march 64`（上限 32）。
2. **`mcadb launch` 与手工持槽互斥**：手动 `mcgate acquire --kind visual` 期间再让 `mcadb launch` 自己抢槽会双向等待卡死，要 `--no-gate` 起；收工 `mcadb stop` + `mcgate release --kind visual`。
3. **客户端 `run/mods` 缺 aiscaffold jar 时没有 HTTP 接口**：日志只有一句「没安装 aiscaffold」，`mcadb devices` 里看不到实例；从已有客户端实例拷 `aiscaffold-1.0.0.jar` 过去再重启即可。
4. 服务端过载时（`Can't keep up! ... 199 ticks behind`）指令回调也会变慢，截图前先 `/worldbox speed 0` 停自动模拟，用 `sim tick N` 手工推进，读数更稳。

## 七、选中面板去重 + 日志挪位（item 98 复查，2026-12-06 第二轮）

主人复看第一轮证据时发现：选中一座城/一支军队后，屏幕左上角旧 `AuiHud` 的 `selection.html` 选中框（`#panel`）和右上角新 `SelectionPanel` 的 `panel.html` 同时出现，两套面板数字重复；事件日志面板压得太低，挤到聊天栏上沿。本轮只处理这两件事。

### 做了什么

1. **旧选中框让位**（`src/main/java/com/yumo233/worldbox/client/ui/AuiHud.java`）：加 `private static boolean oldPanelYielded`，在 `updateSelection(...)` 里「新面板开着（`snapshot.panel()`）且当前选中是城市或军队（`SELECT_CITY` / `SELECT_ARMY`）」时调 `setOldPanelYielded(true)`，只对 `selectionDoc.getElementById("panel")` 加 `wb-hidden` 类（`hud.css:106` 已是 `display:none`），**不改数值、不删元素**。取消选中、切到 `SELECT_NONE`、或 `/worldbox ui panel off` 时 `setOldPanelYielded(false)`，旧面板原样恢复；选中目标 generation 变化时先把标志复位，避免上一轮的隐藏状态粘住。
2. **日志挪到左侧中部**（`src/main/resources/worldbox/pages/hud/hud.css` `.wb-log`）：`bottom: 8px` 改成 `top: calc(50% - 150px)`，`left: 8px`、`width: 320px` 不变。854×480 下聊天栏首行在 y≈296，面板底边落在 y≈282，留约 14px 空隙；面板不再压聊天栏，也不顶到顶部状态条。
3. **`HudResources.UI_VERSION` 从 `"2"` 提到 `"4"`**：页面/CSS 改过，老客户端本地拷贝的 hud 资源要重拷，否则看不到新布局。
4. **新增两个像素门禁工具**（`tools/g163_panel_diff.py`、`tools/g164_log_layout.py`），把「双面板没了」「日志在左侧中部」变成可复跑的自动判据，不靠人眼看图。

### 门禁读数（2026-12-06，本轮实跑）

| 门禁 | 命令 | 读数 |
| --- | --- | --- |
| G140 | `./gradlew build --console=plain` | `BUILD SUCCESSFUL in 33s`（7 tasks: 2 executed, 5 up-to-date） |
| G141 | `./gradlew test --rerun-tasks --console=plain` + 聚合 42 个 XML | `tests=309 failures=0 errors=0 skipped=0`（= master 基线 309） |
| G142 | `./gradlew runGameTestServer --console=plain > build/gametest.log 2>&1` | 退出码 0，`All 80 required tests passed :)`，`grep -ac "failed at"` = 0（= master 基线 80） |
| G162 | 四张实机截图 | 全部落盘，两两像素差 10671–46946，每张状态不同（见 §七 截图表） |
| G163 | `python tools/g163_panel_diff.py 02-select-city.png 04-deselect.png` | `G163 PASS`：`changed=44309 bbox=(4,24,849,282)`，`select_left=0.005 select_right=0.553 deselect_left=0.249 deselect_right=0.000`；`03 vs 04` 同样 PASS（`changed=46946`、`0.005 / 0.423 / 0.249 / 0.000`） |
| G164 | `python tools/g164_log_layout.py 01-eventlog.png 04-deselect.png` | `G164 PASS`：日志差分 `bbox=(4,157,192,282)`，宽 189px、高 126px，`x1=192<285`、`y0=157>=120`、`y1=282<=298` |

工具判据：G163 把左上旧面板区 `(4,30,220,150)`、右上新面板区 `(700,24,854,140)` 分别求「暗色底像素占比」，要求选中态左上 ≤0.05（旧框消失）、右上 ≥0.30（新面板在场），取消选中后反过来（左上 ≥0.15、右上 ≤0.05）；G164 只有「开/关日志」一个变量，要求差分落在左半屏、宽 ≥150px、高 ≥80px、不出屏、y0 ≥ 25% 屏高、y1 ≤ 62% 屏高（聊天栏之上）。

### 截图（重拍，只存盘不入库）

`docs/debug_shots/playability/`，854×480，真客户端（aiscaffold 25690）截屏；世界 `p2`（seed 3600154337992885270 / normal / creative / 玩家 `Dev`），沙盘 `setup three` + `sim tick 60`（day=60、19 城、19 条事件）后 `speed 0` 冻结，关昼夜/天气循环并 `time set noon`，`tp Dev 416 150 272 0 90` 固定机位。

| 文件 | 字节 | 状态 | 怎么造 |
| --- | --- | --- | --- |
| `01-eventlog.png` | 787566 | 无选中、`log on`，事件日志在左侧中部（19 条） | 直接截 |
| `02-select-city.png` | 788155 | 选中 #1 黄沙集9（国1 白鹭联盟），只剩右上信息面板 | `/worldbox ui select 'city:1'` |
| `03-select-army.png` | 788511 | 选中军#1（国1 家#1 @416,272 兵力 21 目标#2 行军中），只剩右上信息面板 | `/worldbox sim attack 1 2` → `/worldbox ui select 'army:1'` |
| `04-deselect.png` | 788161 | 取消选中 + `log off`：旧左上选中框恢复、右上新面板消失 | `/worldbox ui select none` → `/worldbox log off` |

四张两两像素差（thr>20，854×480）：01vs02=20858、01vs03=23497、01vs04=23451、02vs03=10671、02vs04=44309、03vs04=46946。上一轮 `01-vs-02` 只有几百像素、看起来像同一张的问题不存在了。

### 已知限制（本轮新增）

1. 旧左上选中框只是 `display:none`，元素和数值刷新照旧，DOM 里仍有两套节点；彻底合一要等 `AuiHud` 的 `selection.html` 退役（有别的工人在改 `Nameplate*`/`Territory*`，本轮按约束不碰）。
2. `top: calc(50% - 150px)` 是按 854×480 估的；窗口更矮（<420px）时面板可能压到顶部状态条，没做响应式夹紧。
3. G163/G164 靠固定像素框判位置，窗口尺寸/UI 缩放变了要同步改 `LEFT_BOX`/`RIGHT_BOX`/屏高比例；它们是「本轮这台机器这个分辨率」的证据门禁，不是跨分辨率通用视觉回归。
4. 客户端 `run/options.txt` 是 `lang:zh_cn`，但 AUI 页仍可能按 `en_us` 兜底渲染；文案本身全走 lang key（`worldbox.panel.*`、`worldbox.log.*`），没硬编码。
