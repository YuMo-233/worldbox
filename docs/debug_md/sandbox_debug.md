# 沙盘 · 世界盒子调试手册（M1 沙盘 / M3 城市建造）

> 模块范围：沙盘维度（`worldbox:sandbox`）、上帝相机、`/worldbox enter|leave|god on|off|info`，
> 以及 M3 的城市建造器（造城 / 长大 / 升级 / 拆城）。
> 基线：M1、M2 已合入；M3 施工中（工单 `specs/worldbox-m3-city-builder.md`）。
> 通用方法（环境准备 / 观察闭环 / 卡住判定）见 `common_debug.md`。

> 本文件 §1–§5 是 M1 的锚点（已实测）；§6 是 M3 新增的造城/长大/升级操作。

---

## 1. 入口

| 入口 | 路径 |
|---|---|
| 进沙盘世界 | 标题界面 → 单人游戏 → `_debug_sandbox`（M1 交付时按约定建的调试世界）；或用指令 `/worldbox enter`（待核实是否已实现为自动建世界） |
| 离开沙盘 | `/worldbox leave`（回到上一个世界 / 标题界面） |
| 上帝相机开关 | `/worldbox god on` / `god off`；`god on` 时打开世界地图界面，鼠标控制沙盘视角 |

## 2. 锚点

### 2.1 指令（工单约定，未实测）
- `/worldbox enter` `/worldbox leave`
- `/worldbox god on` `/worldbox god off` `/worldbox info`
- 权限等级 2（普通玩家默认不可用；调试时先 op 自己）

### 2.2 界面锚点
- 世界地图界面（`god on` 打开）是模组自定义 Screen：按钮文本以合入后的 `/api/screen/ui` dump 为准。
- 沙盘内可见：1 格 = 1 方块；默认棋盘 512×512（配置 `sandbox.size`，只在新建世界生效）。

## 3. 关键行为（流程级，工单约定）

- 沙盘是独立维度 `worldbox:sandbox`；进沙盘时自动分帧强制加载（每 tick ≤32 区块），日志打 `[worldbox] sandbox chunks force-loaded: <n>`。
- 地形垂直压缩：山不超 y=95，水面约 y=66，地表 60–100（G5 采样验收依据）。
- 边界外是虚空，边缘 1 格石砖镶边；踩出边界应掉入虚空（待核实是否按预期处理）。
- 上帝相机下不能操作游戏本身（鼠标只控视角）——这是设计约束，不是 bug。

### 3.0 帮助面板通道（Item 651 / B2 相关）

- `/worldbox help` 不再走回执队列（回执只留最后 3 行、6.8 秒淡出，判据见 `CommandReceiptLines`）。
- 服务端在沙盘且通道已协商时发 `HelpPayload`（`playToClient`，VERSION="1"，编解码仿 `CommandReceiptPayload`）；客户端 `HelpNetwork.handleHelp` 用 `enqueueWork` 调 `HelpPanel.open`。
- `HelpPanel` 是纯 vanilla `Screen`（非 ApricityUI）：滚轮滚动（四参数 `mouseScrolled`，来自 `GuiEventListener` 默认实现）、`isPauseScreen()` 返回 false（沙盘服务器不停）、Esc 关闭，滚动偏移经 `HelpPanelLayout.clampScroll` 夹紧、读区用 `enableScissor` 裁剪、正文 ≤39 行时内容高 429px。
- 通道缺失（GameTest 假玩家、老客户端）退回逐行 `sendSuccess`，行为与返回值与之前一致，GameTest 钉的是这条回落路径的**全文输出**。

### 3.1 俯瞰倾角与像素档（Item 423 / 437）

- 俯瞰锁定后默认叠加倾角（`sandbox.overviewTiltPitch=15` / `overviewTiltYaw=-10`）：相机读数应为 `俯仰75° 偏航170°`；两项都改 0 后热重载，应回到 `俯仰90° 偏航180°`。
- 三档像素画布（NEAR / MID / FAR）都吃倾角；MID/FAR 是世界锁死画布，读数里要能看到 `世界锁死=是`，倾斜时画布不能和相机错位。
- `/worldbox view pixel` 的读数是排障入口：档位、vhh、画布宽高、一格投影像素数、`世界锁死=` 全在同一行。
- 进世界后先等 `trap 俯瞰段` 日志出现再截图；热重载等日志里的 `pitch 75.0→90.0` / `90.0→75.0`，不要按固定秒数猜。
- 视觉取证：`overview-tilt.sh`（NEAR）、`overview-tilt-mid.sh` / `overview-tilt-far.sh`（MID/FAR），每对都是「默认倾角 vs 倾角 0」。

## 4. 缺口 TODO（合入后补）

- [ ] 实测 `/worldbox enter` / `leave` / `god on|off` / `info` 的真实行为与返回
- [ ] 世界地图界面的按钮锚点文本与坐标采样值（GUI 缩放 2、窗口 1280×720 下）
- [ ] 边界掉落行为验证（掉下去会不会死、怎么回来）
- [ ] `sandbox.size` 改配置后重新建世界，棋盘实际尺寸与区块数
- [ ] GameTest 用例清单（维度非 null / 中心地表高度 / 8 点采样高差 ≥3）

## 5. 卡住判定

见 `common_debug.md` §4。沙盘特有：
- 进沙盘后 `run/logs/latest.log` 没有 `force-loaded` 行 → 强制加载没生效。
- 玩家位置超出 `sandbox.size` 对应的区块范围 → 检查世界尺寸配置。
- `god on` 后鼠标点界面没反应 → 先确认当前 Screen 是不是世界地图界面（`/api/state.screen`）。

---

## 6. 城市建造（M3）

> 一句话：模拟核心只算数字，建造器每 tick 把「城里该有什么」变成真方块；人口/等级变了就补差，城没了就全拆。
> 建造只发生在沙盘维度；离开沙盘会把这座城市铺过的方块按建城前的样子逐格还原。

### 6.1 造一座城（最短路径）

1. 进沙盘（调试存档按约定命名 `_debug_city`）。
2. 用「模拟 → 城 → 建城」在棋盘中央附近放一座城：给 x、z（方块坐标，不是区块），可选人口（默认 20，范围 1–100000）。
   人口决定等级：50 升 2 级、200 升 3 级、800 升 4 级。
3. 用「建造 → 强制开」让建造器在没玩家盯着的时候也跑（平时跟着玩家进出自动开关）。
4. 「建造 → 刷完」可以不等 tick 直接把排队方块铺完（截图/验收用）；「建造 → 状态」看排队多少格、上一 tick 铺了多少格、花了多少毫秒。
5. 「建造 → 信息 城号」看这座城规划了几栋房、几道门几个塔几块田、总方块数，以及首栋房的坐标和门朝向——要进屋看就从这里拿坐标。

### 6.2 怎么让它长大 / 升级

- 长大只由人口驱动：建城时给个人口，或者让它自己跑（`sim tick 天数` 推进模拟，人口随粮食涨）。
- 每涨一档等级，建造器下一 tick 自动重算布局：房更多更大；2 级起立第一道墙和城门，3 级起第二道墙，4 级三道墙。
- 想直接看高级城：建城时人口直接给 250（3 级）或 900（4 级），等几秒让它铺完。
- 人口回落（饥荒/战败）会拆掉多出来的房子；城从列表里消失会把整座城拆干净。

### 6.3 怎么看布局 / 进屋

- 远看：上帝视角拉高看轮廓——1 级是一圈茅屋，2 级起能看到城墙和门洞，3 级是双墙加塔楼。
- 近看：关掉上帝视角落在城里地面；「建造 → 信息」给的首栋房坐标就是最近的一栋，门朝方向也会标出来。
- 进屋：门是能开的木门/活板门，屋内净高至少 3 格，有床、桌、椅、火把或炉子。
- 拆掉重来：「建造 → 清空」等同于离开沙盘时的清理，全部按原样还原。

### 6.4 常见异常

- 城只立了几根柱子/一片地基：建造器被单 tick 时间预算卡着排队，等几秒或「建造 → 刷完」；「建造 → 状态」里的排队数会往下走。
  一座 tier4 大城约 6~7 万格，8 ms/帧的预算下要 40~55 帧（约 2 秒）才长满，属正常。
- 想让城长得更快 / 更省帧：改 `run/config/worldbox-common.toml` 里 `[build] tickBudgetMillis`（默认 8，范围 1~50）。
  调大＝一帧多铺一些、但单帧更久；调小＝更顺但长得慢。超过 50 没得配，是故意的（单帧预算给到 50 ms 已经会影响手感）。
- 刚建城没反应：城里没人（人口 0）不会排建造；或者建造器没开（沙盘里没玩家时自动关），先「建造 → 强制开」或进沙盘里站着。
- 靠近边界建的城缺一角：这是边界截断，故意不生成到棋盘外；换到离边界远一点的地方重建。
- 离开再进来城的样子变了：正常应「先还原、再按同一布局重铺」，和第一次完全一样；不一样就看日志里「拆除城#…：还原账本」那行有没有报错。
- 城里某格有半截高草/花残留：双格植物被城市覆盖时会连上下两半一起记账、清理时一起还原；看到残留就报 bug。

## 7. 三国开局 / 选点 / 存档（M6）

> M6 新增：`/worldbox setup …` 五个动作、鼠标选点界面、模拟状态存档（`/worldbox save …`）。
> 代码入口：`sandbox/SetupService`（动作）、`sandbox/SetupSites`（选点纯逻辑）、`sandbox/SetupSession`（本局进度）、
> `sandbox/SimSavedData`（存档）、`net/SimStateRecord`（存档字节流）、`client/setup/*`（界面）、
> `command/SandboxSetupCommands`（指令树）。

### 7.1 最短路径

1. `/worldbox setup three` —— 三家 AI 王国各一座 tier2 城、人口 60、两两 ≥100 格，方块当场铺完，然后 `/worldbox setup go` 开跑。
2. `/worldbox setup start` —— 世界清空进「选点模式」：屏幕底部一行提示，地上绿/红格子标出能不能建；鼠标左键放下自己的部落（每人一次）。
3. `/worldbox setup status` —— 一行 `phase=… mode=… players=… cities=… day=…`。
4. `/worldbox setup reset` —— 回到选点模式重来（房主才能用，会连存档一起清掉）。
5. `/worldbox save info` / `/worldbox save now` —— 看/立刻写模拟存档（平时每 30 天自动存一次，退出世界前也会存；账本周期存档时，已加载的模拟也会一起存）。

### 7.2 锚点

| 想改什么 | 看哪里 |
|---|---|
| 选点合不合法（水/坡/离城太近/出界） | `sandbox/SetupSites.classify`，栅格 `buildGrid` 每 8 格采样 |
| 三座城怎么挑位置 | `sandbox/SetupSites.planTriangle`（最远点采样，种子决定，无随机数） |
| 开局都干了什么 | `sandbox/SetupService.start / three / go / reset / placeTribe` |
| 客户端高亮与提示 | `client/setup/PlacementOverlay`（贴地绿红格 + 83×83 预览框 + 底部文案） |
| 鼠标点到哪一格 | `client/setup/ScreenRay.pick`（屏幕 → 地面反投影） |
| 谁能改时间/重置 | `host/HostGate.isHost`（纯判定）+ `host/HostCheck`（MC 适配）；两个包都别往 `command` 里塞，业务层要判房主就得反向 import 命令树（Item 235） |
| 存档写了什么 | `net/SimStateRecord`（`dataVersion = 1`，带 `nextCityId/nextArmyId/nextPolityId`） |
| 存档存哪 | `sandbox/SimSavedData`（`worldbox_sim`，挂 overworld）；`sandbox/SandboxSimStore` 另写带 CRC 校验的 `data/worldbox_sim.state`，清档时也清理该副本及其 `.bak` |

### 7.3 为什么模拟存档挂在 overworld（不是沙盘维度）

1. 模拟核心每服务器只有一份，它不属于任何一个维度；挂沙盘维度会在「沙盘还没加载」时读不到，而自动开局/恢复恰恰发生在服务器刚起来的时候。
2. overworld 一定存在、一定先加载，`server.overworld().getDataStorage()` 随时可读可写。
3. 建城账本 `CityBuildSavedData` 也挂在 `overworld().getDataStorage()`。模拟存档时会同步保存已加载且有改动的账本；账本每 1200 tick 的存档点也会保存已加载的模拟。两份档对齐保存时机，但不是一次原子写入。
4. 沙盘维度被卸载/重建、或换维度进出，都不影响这份档。

### 7.4 常见异常

- **`/worldbox save info` 报 `Incorrect argument for command`（`worldbox save info<--[HERE]`）**：`save` 在 `/worldbox` 根链平级，
  别再往 `setup` 后面挂；`setup` 子树只认 `start|three|go|reset|status`。挂在 `setup` 下面时客户端实际输入的是
  `/worldbox setup save info`，会当成参数校验失败。
- **城一多就卡、最后 OOM**：领土填充是按采样格算顶点的，几十座城时一次重建几十万顶点 + 几十 MB 临时数组。
  `TerritoryOverlayRenderer` 把重建间隔自适应成 `lastBuildMillis * 8`（夹在 `MIN_REBUILD_INTERVAL_MS=500` /
  `MAX_REBUILD_INTERVAL_MS=5000`），并且城数超过 `FILL_MAX_CITIES=32` 就只画描边、不画填充。
  2G 堆在城数上百时会 OOM（light 引擎和 `c2me-worker` 线程都会抛），10 分钟自跑建议 `-Xmx3g`。
- **提示模拟存档损坏**：先看提示里的 `worldbox_sim.dat.bad-…` 留底文件名（或备份失败提示）。即使前一行说「按空存档自动开局」，只要后面跟着「已从最后一份完整副本 … 回滚」，就是从 `data/worldbox_sim.state`（必要时用其 `.bak`）恢复；没有可用副本才走空档开局。
- **进世界发现城没了 / 只有一座城**：看日志有没有 `[worldbox] 模拟从存档恢复：seed …`。选点进度只在内存，
  `setup start` 之后直接退出世界会存下空局；下次进来会打 `[worldbox] 存档是空局（没王国没城），改走自动开局` 并重新自动开局（不然就是死局）。
- **选点界面没有绿红格子**：栅格只在「沙盘维度里有玩家 + 处于选点模式」时下发；先 `/worldbox setup start` 再进沙盘。
- **左键点了没反应**：只有在选点模式、鼠标悬停在格子上才发请求；每人只能投一次，要重投得 `setup reset`（房主）。
- **`/worldbox setup go` 报「只有房主能改时间」**：房主 = 单机 op / 联机里第一个 op；普通玩家不能解除暂停。
- **城只铺了一半**：`CityBuilder` 每 tick 有 6000 格 / 8 ms 预算；`setup three` 内部会连跑到三座城都规划完，
  实跑时用 `/worldbox build status` 看排队。
- **自己 dump 存档**：`/worldbox save info` 打的是 `SimStateRecord.summary()`（`day=… speed=… cities=… armies=… version=…`）。
  同一条摘要也会被 `[worldbox] save info：…` 打进 `run/logs/latest.log`，`/worldbox setup status` 同理（`[worldbox] setup status：…`）——
  实跑门禁要比对两次输出的原文时 grep 日志，不用截图。
- **`./gradlew test` 全挂 `Could not execute test class`**：别给测试任务加 `JAVA_TOOL_OPTIONS=-Dfile.encoding=UTF-8`。
  本工作区路径带中文（`…\workspaces\小游戏mod\kelpfish`），Gradle 用 `@argfile` 传测试类路径、按 JVM 默认字符集解码，
  改成 UTF-8 就读成乱码 → `ClassNotFoundException: com.yumo233.worldbox.build.CityPlotsTest`。
  单测直接 `./gradlew cleanTest test`；只有 `runGameTestServer` 可以带 `-Dfile.encoding=UTF-8 -Dsun.stdout.encoding=UTF-8`。

## 8. 对局（第 N 局）推进与云端取证

> 「开局 / 选点 / 结束 / 下一局」由局次机制管，走 `game` 这一路指令；§7 的 `setup …` 是旧流程，
> 两者共用同一套模拟，但**只有 `game` 那一路会改阶段与回合数**（`setup go` 之后阶段仍是等待）。

**最短路径（单人把一局推到进行中）**

1. 设置页点「开始对局」，或控制台直接开——房主 / op 才允许，控制台权限够。此时阶段变「选点」、时间暂停、玩家被传送到棋盘中心。
2. 落子**必须借玩家执行**（`execute as @a at @s run` + 落子子指令）：落子指令的坐标参数不认相对坐标，要换地方得另起一条原版 `tp`。
3. 人全部落完自动开跑，阶段变「进行中」，时间恢复走。
4. 结束指令一发 → 阶段「已结束」、模拟速度归 0（时间暂停），玩家原地不动；之后才允许开下一局。

**坑**

- 指令回包只有 ok + 数量、不带文案：成败一律看日志 `[worldbox] 对局阶段 -> …`；落点被拒另有 `[worldbox] 投部落被拒：… —— <原因>`（水 / 陡坡 / 太近 / 出界）。
- 云端 `srv`/`mc.runCommand` 回 `{"ok":false,"error":"command timed out after 10s: …"}` **不等于指令没执行**：回调只在 `sendSuccess` 时触发，落到 `sendFailure`（如 `没有这座城：#N`）就永远等不到回调；反过来也有指令已生效但仍报超时的情形。判生效一律用状态回读（`/worldbox ui status` 的 `selected=…` 之类），别拿回包当结论。
- 棋盘中心那一格能不能落不确定（随世界大小与地形），被拒就相对挪几十格再试。
- 顶部状态条是 AUI 浮层，**只在没有界面挡着时才画**；屏幕还开着截图，拍到的是界面而不是状态条。
- 「下一局」按钮在设置页的高级折叠区里，默认收着，要先展开。
- 阶段读数以 `/worldbox game status` 那一行为准（同一行也会写进日志）。
- 选点时被切成旁观者的参与者，原游戏模式会记入对局存档。选点期间崩服重开后，只要这条记录已存下，进入「进行中」时就能恢复原模式，不是在登录时立刻切回。
- 视觉探针的「画了几个点 / 几块牌」读数只算这一帧真画出去、没被 NDC 裁掉的那些：机位没框住目标就是 0，不是没画。野兽色点的探针要先把镜头退后平视（`tp @s ~ ~ ~-40 0 0`），贴脸俯视会全被裁掉。详见 `docs/reports/item296-battle-log-legibility.md` §已知。

云端取证：场景与判据在 `ci/visual/scenario/worldbox/ui-shots.sh` / `ui-gate.sh`（设置页 → 结束态共 13 张）；
为什么这么拍、实测读数见 `docs/reports/game-setup-ui.md` §8。

**覆盖层视口档位（放营地确认框与事件日志）**：`#place` 左缘 = GUI 视口宽/2 − 110（`.wb-place left:50%; width:220px; margin-left:-110px`），
与贴左上角的事件日志不相交需 **vw ≥ 512**（事件日志走窄档预算 140 宽）/ **≥ 584**（紧凑或主档 176 宽）。
云端默认 `854×480` + `guiScale:0`(auto) 落在 **GUI 427×240**（最窄档），该档下两者几何上必然相交，不是回归；
观感档要带 `-f scenario_args=--wide`（1536×864 + guiScale 2 → 768×432，场景自己拷 options 并重启客户端）。
读数与门槛推导见 `docs/reports/item138-place-confirm-look-evidence.md`。

## 9. 瀑布环境音

沙盘里，瀑布声来自世界域（海洋外沿）四条边在海平面上的中点。音量按玩家到最近锚点的 3D 距离算（高度差也算）：16 格以内满音量，之后逐渐衰减，128 格及以外静音。走远时，原版雨声和水下环境音两层交叉淡出，近似低通；离开沙盘会停掉两层。

在客户端聊天栏执行，输出同时写入客户端日志：

- `/worldbox debug audio waterfall` —— 看玩家当前位置的读数：`active` / `reason`、最近锚点 `anchor`、距离 `dist`、总音量 `vol`、模型截止频率 `cutoff` 和混音读数 `mix` / `bright` / `dark`。
- `/worldbox debug audio waterfall anchors` —— 列出四个锚点的世界坐标。
- `/worldbox debug audio waterfall probe <x> <y> <z>` —— 用绝对世界坐标算衰减，不用移动玩家，也不会改变实际播放。以某个锚点为起点，只把 y 加 72，应读到 `dist=72.00 vol=0.707 cutoff=3162.3 mix=0.500`；加 128 应为 `reason=out-of-range`、`vol=0.000`。
- `/worldbox debug audio waterfall none` —— 验证无锚点时的模型读数（`active=false reason=no-waterfall`、`vol=0.000`），不会关掉当前瀑布声。

=== Item 525: 远景装饰层整图真读把服务端线程堵死（1024 档看门狗判死）

现象：1024 档 game-test job 唯一红，看门狗 dump 报 Server thread 已一条 tick 卡 180+ 秒（已走完 tick 142611、距上一条 200589 ms、CityBuilder 队列 0 格）。

真凶：m5_sculpt_resends_heightmap → SculptService.submit/finishForward/resend → SandboxHeightmapSender.map(readWorld=true) → decorate 一百万列，每条列 surfaceOverrideId 调 getBlockState；沙盘刚 resetTerrain（4096 区块全丢），getBlockState 在服务端线程同步等区块生成（ServerChunkCache.getChunk → managedBlock 等 worldgen 线程），一条 tick 卡死。512 档 64 区块同路径在阈值内跑完，故只有 1024 红。

修法（SandboxHeightmapSender.readOverrideId）：getBlockState 前先用 getChunkSource().getChunkNow(cx,cz) 判区块是否已生成，没生成就不读、不标记算过、返回旧值（没算过就是 NONE），等区块加载后下一次取图再补。与 SimHost.hazardAt / SandboxTreeIndex / SandboxBiomeTints 同一套非阻塞口径。已加载区块的读数与 512 档完全不变，所以 512 档不受影响。

证据：run 51006477486（main，1024 档 job 唯一红），看门狗 dump 行 76248 起，Server thread id=46 TIMED_WAITING 栈为 Unsafe.park → BlockableEventLoop.waitForTasks → ServerChunkCache$MainThreadExecutor.managedBlock → c2me_base instrumentAwaitChunk → ServerChunkCache.getChunk → Level.getChunk → getBlockState → SandboxHeightmapSender.surfaceOverrideId:424 → cachedOverrideId:457 → readOverrideId:462 → decorate:381 → SculptService.resend:399 → submit:135 → m5_sculpt_resends_heightmap:207。

=== Item 542: 1024 档 game-test tick 看门狗卡死复核（结论：523/524 已修，云端无复发）===

复核口径：在 main（4f080cdc0，含 Item 523 c5e36f420「重发压缩挪后台线程」与 Item 524 54b5cb355「readOverrideId 先 getChunkNow 再读方块」）上重跑全档 CI（scope=full），逐 job 看 1024 档是否还出「看门狗触发」。

云端取证（截至复核时）：最近 11 份 1024 档 job 日志（51448880394 / 51455965629 / 51459789204 / 51463027368 / 51475691659 / 51485463494 / 51491941047 / 51509479584 / 51514631584 / 51518933103 / 51544554453）里「看门狗触发」零命中，每份都跑满 230+ 条测试后以「N required tests failed」收尾；看门狗本身已挂上（每份日志都有「tick 看门狗已挂上：单条 tick 超过 180 秒没走完就判失败并退出」），只是没再咬人。唯一红点是 city_clears_trees_inside_and_restores_on_removal（Item 546 名下，542 不动它）。build.yml 里「8 分钟还没结束，抓线程栈」是 1024 档每次必发的 CI 侧诊断（1024 全量本来就超 8 分钟），不是看门狗；其线程 dump 里 Server thread 在 ChunkMap.save → PalettedContainer.pack 上 RUNNABLE（cpu 271s / elapsed 436s），是正在跑而不是卡死。

全档复核 run 51560049192（scope=full，分支 YuMo-233/542fix，基于 main 4f080cdc0）：读数见 docs/reports/item542-watchdog-recheck.md。

=== Item 705: 水渲染分层——近景原版水方块，只有远景 LOD 自绘水 ===

规则（ADR 0008 §一 修订版）：近景段（真方块可见、未俯瞰锁死）盘内湖一律是原版水方块——自绘 LOD 湖面在渲染距离之内按距离抖动挖掉（`LakeCarveStart/End`，`0.90R`→`1.25R`）。**盘外海洋环带现在是无条件真水方块**（郁酱 2026-12-25 拍板「B 改底线规矩，外海变真水方块」）：`SandboxChunkGenerator` 在环带区块无条件铺原版海水，`OceanInnerStart/End` 的挖除条件是 `IrisCompat.active() || !shouldHideRealBlocks()`（近景与光影下都挖，露出真方块海；俯瞰 / 沙盘档不挖，LOD 水照画）。周期清扫 `SandboxHygiene` 会跳过环带水面以下的水与基岩，只清真正漏出来的杂块。俯瞰段 / 沙盘档（真方块藏尽、世界锁死）自绘 LOD 水照画——water-fx 门禁的中远段读数（波纹/泡沫/深度/水花）走的就是这条路，判据没动。

调试口径：
- 近景拍湖面：应看到原版水材质（有方块纹理、能看清水下地形轮廓），不该出现 LOD 自绘水那种平涂色带 + 波纹/泡沫效果；LOD 水只在天际线外的远海出现。
- 俯瞰（看板视角）：整盘海面回到自绘 LOD 水，水花/泡沫效果按 ViewFx 开关正常出。
- 排障入口：`/worldbox debug sprite info` 看 far mesh 读数；近景水格屏幕外扩（water-pad）日志在 `[water-pad]` 行。
- 盘外海环已改成真实地形（郁酱 2026-12-25 拍板「B 改底线规矩，外海变真水方块」）：四条「棋盘外是虚空」门禁同步改成新口径「棋盘外 = 海洋环带（水）+ 外圈虚空」，只新增「环带内是水」的断言，泄漏类断言仍是「除环带海水之外 0 格」。取舍见 `docs/reports/item705-near-view-water.md` §六。

