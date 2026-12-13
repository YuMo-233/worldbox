# Item 242 联盟图层入口：X 键循环 + HUD 常驻行 + 带联盟名的图例

## 1. 背景

Item 218 只交付了「图层本身怎么着色」，玩家切换入口只有命令行（`/worldbox view maplayer …`），
HUD 上没有当前图层的任何常驻提示，联盟图层下的色块也没有名字 —— 玩家看不出哪块色对应哪个联盟。
本条把**入口**补齐：X 键循环三档、HUD 常驻一行、联盟档才出现的带名图例。

## 2. 交付物

| 类型 | 路径 | 说明 |
| --- | --- | --- |
| 新增 | `src/main/java/com/yumo233/worldbox/client/MapLayerKeys.java` | X 键循环（`KeyMapping` + `ClientTickEvent.Post`） |
| 新增 | `src/main/java/com/yumo233/worldbox/client/ui/MapLayerHud.java` | HUD 常驻行 + 联盟图例的读写 |
| 新增 | `src/main/java/com/yumo233/worldbox/client/ui/MapLayerLegend.java` | 图例行的纯数据组装（色块 + 联盟名） |
| 新增 | `src/main/resources/worldbox/pages/hud/maplayer.html` | 新 HUD 页面（行 + 图例根） |
| 改动 | `src/main/java/com/yumo233/worldbox/client/ui/AuiHud.java` | 注册新页面、`rootIds`、`rowClasses`、HUD 开关时的 detach |
| 改动 | `src/main/java/com/yumo233/worldbox/client/ui/HudResources.java` | `UI_FILES` 加 `maplayer.html`，`UI_VERSION` 升 `21` |
| 改动 | `src/main/resources/worldbox/pages/hud/hud.css` | `.wb-maplayer*` / `.wb-layer-legend` / `.wb-legend-*` 样式（+60 行） |
| 改动 | `src/main/java/com/yumo233/worldbox/sim/SimView.java` | `AllianceColor(id, name, colorArgb)` + `default alliances()` |
| 改动 | `src/main/java/com/yumo233/worldbox/sim/SandboxSim.java` | 把联盟身份 + 名字 + 颜色灌进快照 |
| 改动 | `src/main/java/com/yumo233/worldbox/net/SimSnapshot.java` | `VERSION = 11`，`AllianceInfo` 对称读写 |
| 改动 | `src/main/resources/assets/worldbox/lang/{zh_cn,en_us}.json` | `worldbox.key.maplayer`、`worldbox.hud.maplayer.title` |
| 新增 | `src/test/java/com/yumo233/worldbox/client/ui/MapLayerLegendTest.java` | 图例单测（6 条） |
| 新增 | `src/test/java/com/yumo233/worldbox/sim/AllianceNameSnapshotTest.java` | 联盟名 ≠ 政体名 |
| 改动 | `src/test/java/com/yumo233/worldbox/net/SimSnapshotTest.java` | v11 往返 + 接受 11 / 拒绝 10 |
| 改动 | `src/test/java/com/yumo233/worldbox/client/ui/MapLayerColorsTest.java` | 图层取色回归 |
| 新增 | `ci/visual/scenario/worldbox/item218-layers.sh`（改） | 场景加 X 键按压、名册抓取、两张 HUD 帧 |
| 新增 | `ci/visual/scenario/worldbox/item218-layers-gate.sh`（改） | 判据薄壳（主门禁） |
| 新增 | `ci/visual/scenario/worldbox/item218-layers-gate-before.sh` | 改前形态对照（7 用例） |
| 改动 | `tools/item218_layers.py` | 判据 5（X 键）/ 6（HUD 行）/ 7（图例）+ 对照 |

分支 `YuMo-233/umibozu`，PR **#114**，4 个提交（`d3bf273e` 入口、`c70131da` 修判据接线、
`69f5e709` 补对照装包、`01bdf20a` 改图层行 id）。

## 3. 设计

### 3.1 X 键循环（`MapLayerKeys.java`）

- `KeyMapping` 名 `worldbox.key.maplayer`（分类 `worldbox.key.category`），默认键
  `GLFW.GLFW_KEY_X`（= 88），注册写法与 `DiplomacyKeys` 同一套。
- `ClientTickEvent.Post` 里 `while (cycleLayer.consumeClick())`：`minecraft.screen != null` 时
  `continue`（界面开着不换图层，跟原版把键盘先给 Screen 的口径一致）。每次按下走
  `MapLayerMode.cycle()`，并打一行 `[map-layer] key=X -> mode=<小写 id>`。
- **单值枚举，不是多层叠加**：当前图层只有一档，X 是「换下一档」，不是把新图层叠在旧图层上。

### 3.2 HUD 常驻一行（`MapLayerHud.java` + `maplayer.html`）

- 新页面 `worldbox/hud/maplayer.html` 注册进 `AuiHud.HUD_PATHS` / `rootIds`
  （`maplayer` / `wb-maplayer-line` / `wb-layer-legend`）/ `rowClasses`（`wb-legend-row`），
  并进 `HudResources.UI_FILES` + `UI_VERSION = "21"`。
- 行元素 `#wb-maplayer-line`，内容**逐字等于** `MapLayerMode.label()`
  （`王国色（默认）` / `联盟` / `战争`）。`label()` 硬编码在 Java，不在语言文件里，
  所以页面**不套 `<translation>`** —— 套了门禁的逐字比对就对不上。
- 位置右下（右 6 / 下 6，`pointer-events: none`）。右下是当时唯一空角，其余角位都已被占，
  只做位移不做其它设计判断。
- 每 tick 从快照重写；日志读的是**真写进 DOM 的文本**（`getTextContent()`）再打
  `[map-layer] hud=<label 原文>`，不是从键位处理函数里打。这样「HUD 行跟图层走」这条门禁
  读的是落进画面的字，不是自说自话。

### 3.3 联盟图例（`MapLayerLegend.java`）

- 只在 `mode == ALLIANCE` 出现；切走时根元素加回 `wb-hidden` **并且清空子节点**
  （不清空会留上一档的残影）。
- 每行 = **色块 + 联盟名**，名字一律取自快照里的联盟真名，不许拿政体名冒充、不许拼 `?`、不许留空。
- 色块色取 `MapLayerColors.colorOf(该联盟第一个成员政体)`，与疆域填充**同一条**取色链路，
  所以「图例色块 == 该联盟成员疆域的填充色」是构造上成立的，门禁再独立验一遍。
- 日志两种形态都打，任一种都能被 grep 到：
  - 汇总 `[map-layer] legend=<name>:<#RRGGBB>,…`（无条目时 `legend=` 后面为空）；
  - 每行 `[map-layer] legend name=<DOM 里的名字> id=<联盟 id> color=<#RRGGBB> swatch=<yes|no>`。

### 3.4 快照承载（`SimSnapshot` v11）

联盟的身份、名字、颜色是**一条** `AllianceInfo(int allianceId, String name, int colorArgb)`
记录，名字和颜色走同一条链路。241 整整两轮红的根因就是「颜色从一条链路来、名字/身份从另一条来」，
所以这里不做两条链路的拼接。

链路：`SimView.alliances()` → `SandboxSim.alliances()` → `snapshot.alliances()`。
版本号升到 **11**，解码严格相等才接受；同一次提交里所有 encode/decode 单测同步更新。

### 3.5 边界

- 不碰 `DiplomacyViewPayload` / `AllianceView` / `DiplomacyScreen.java`（243 在改）、
  `NameplateLayout.java`（188 已交付）。
- **不改 `MapLayerMode` 既有枚举顺序**（会动存档）。
- 不改任何判据阈值。

## 4. 验收

工单的四条门禁：**①X 键真在轮、②HUD 行跟图层走、③图例带联盟名（关键）、④改前对照必须判红**。
下面 ① ② ③ 对应判据 5 / 6 / 7，④ 是 4.3 的对照。判据 0~4 / 3b 是 Item 218 继承下来的着色判据，
这一轮用它证明「入口补齐没有把图层着色本身改坏」，同时给两张 HUD 帧提供合法帧兜底。

### 4.1 Build & GameTest（单测）

- run **733**（`gh run view 49056887147`，PR #114，head `01bdf20a`）：`build` job **success**、
  `game-test` job **success**。
- game-test 原文：
  ```
  [Server thread/INFO] [minecraft/GameTestServer]: All 132 required tests passed :)
  BUILD SUCCESSFUL in 6m 53s
  ```
  真 `] FAIL ` 命中 **0**（日志里唯一一处 `] FAIL ` 是判据脚本自己那条 `grep` 命令的回显，不是测试输出）。

新增/改动的单测：

| 测试 | 断言 |
| --- | --- |
| `MapLayerLegendTest`（6 条） | 联盟档才出图例；切走后不残留；每行色块 + 名字；名字取快照真名；空快照 / 无联盟时安全；色块色与成员填充色同源 |
| `AllianceNameSnapshotTest` | retitle 政体后，快照里的联盟名**不等于**政体名 |
| `SimSnapshotTest` | `AllianceInfo` 对称往返；版本 11 被接受、10 被拒绝 |
| `MapLayerColorsTest` | 三档取色口径与诊断行格式回归 |

### 4.2 云端画面（主门禁）

- run **49056897863**（artifact `visual-worldbox-422`），
  `gh workflow run visual.yml -R YuMo-233/worldbox --ref YuMo-233/umibozu -f scene=worldbox/item218-layers
  -f seed=20261206 -f gate_script=ci/visual/scenario/worldbox/item218-layers-gate.sh`，
  head `01bdf20a`，job `shot / visual-shot` **success**，判据 **`verdict=GREEN`**，工具退出码 0。

判据输出原文（`item218-gate.txt`）：

```
== 判据 0：图层诊断行（读客户端日志，不读像素） ==
  联盟分组 #1,#2,#3 的颜色：#00A693, #00A693, #00A693
  交战对 #2-#4 的颜色：#FF2000 / #7000FF
  默认档逐政体颜色：{1: '#FF6B4A', 2: '#00A693', 3: '#B06BFF', 4: '#FFC94A'}
  诊断行判据全过

== 判据 5/6/7：X 键循环 + HUD 常驻行 + 联盟图例（读客户端日志，不读像素） ==
  X 键三次按下依次得到 alliance -> war -> kingdom，三个枚举全覆盖
  按 X 之前（复位到 kingdom）最后一次 HUD 行读数：王国色（默认）
  mode=alliance 的 HUD 行读数：['联盟']
  mode=war 的 HUD 行读数：['战争']
  mode=kingdom 的 HUD 行读数：['王国色（默认）']
  图例汇总：铁炉王国:#00A693
  图例 DOM 行：[(1, '铁炉王国', '#00A693')]
  X 键 / HUD 行 / 图例判据全过

== 判据 1：两套图层都重涂了成片的疆域 ==
  联盟那一对的重涂掩膜 34967 像素 / 交战那一对的重涂掩膜 26655 像素（下限 2000）
  联盟掩膜连通块 4 个（最大 [17182, 14968, 398, 336]），战争掩膜连通块 9 个（最大 [11757, 4121, 3178, 1431]）
  联盟掩膜左 18683 / 右 16284 像素；战争掩膜左 15491 / 右 11164 像素

== 判据 2：联盟帧里那两块地同色（联盟色把它们涂成一家） ==
  联盟块间色差：色差   34.0（≤ 40）PASS
== 判据 3：联盟帧里两块地都真的被重涂了（各自相对默认帧的位移 ≥ 55） ==
  左侧位移  177.5 / 右侧位移  197.1 PASS
== 判据 4：战争帧里交战两块地不同色 ==
  交战块间色差：色差  225.8（≥ 55）PASS
== 判据 3b：战争帧里交战两块地各自相对默认帧的位移 ≥ 55 ==
  左侧位移  277.8 / 右侧位移  285.9 PASS

== 对照（改前产物）：把默认帧当联盟帧喂判据 2，必须判红 ==
  默认帧上这两块地的色差  141.6（同色需 ≤ 40）FAIL
  对照判红（符合预期：改前只有王国色，这两块地本来就不同色）
== 对照（改前产物）：把默认帧当战争帧喂判据 3b，必须判红（位移应为 0） ==
  左    0.0 / 右    0.0（需 ≥ 55）FAIL
  对照判红（符合预期：改前没有图层，位移只能是 0）

verdict=GREEN
  工具退出码 0
```

四条门禁的落点：**①** `X 键三次按下依次得到 alliance -> war -> kingdom，三个枚举全覆盖`
（断言**顺序 + 三枚举全覆盖**，不是「按 X 有反应」）；**②** 三档 HUD 行读数分别等于
`label()` 原文（`联盟` / `战争` / `王国色（默认）`）；**③** 图例汇总与 DOM 行都带真名
`铁炉王国`，色块 `#00A693` 与该联盟成员疆域填充色同源。

### 4.2b 为什么判据 5/6/7 读日志语义，不读像素几何

216 与 246 都是**只断言几何、没断言语义**才翻车的：色块存在、文字区域非空这种读法，
在「名字是错的」「名字是空的」「HUD 行没跟着走」时照样绿。所以这三条判据只读**日志里的语义读数**：

- 判据 5：按键读数必须**按顺序**是 `alliance -> war -> kingdom`，且三个枚举全覆盖；
- 判据 6：每条 `hud=` 必须**等于**当前档 `label()` 的原文，逐字比对；
- 判据 7：`legend=` 非空、条目数 == 快照联盟数、每个名字非空且非 `?` 且不短于 2 字、
  每行必须**色块 + 名字**都在、图例色块色 == 该联盟成员疆域的填充色、
  且与服务端名册里的联盟名逐条对齐。

### 4.3 改前形态对照（必须判红）

- run **49056904774**（artifact `visual-worldbox-423`），同场景同种子，只换
  `gate_script=ci/visual/scenario/worldbox/item218-layers-gate-before.sh`，head `01bdf20a`，
  job `shot / visual-shot` **success**，脚本自身最终 `verdict=GREEN`、退出码 0
  （`GREEN` 在这里表示「**对照成立**」：7 个用例的行为全部符合预期）。

前置条件（两项都满足，对照才不是废的）：

- `ModuleNotFoundError` 命中 **0**；
- `verdict=空` 命中 **0**（日志里也没有 `Traceback`）。

每条例外红都是**具体判据缺失**，不是异常：

| 用例 | 期望 | 实际读数 | 命中的红 |
| --- | --- | --- | --- |
| ⓪ 改后形态（正对照） | GREEN | 退出码 0，`verdict=GREEN` | （正对照，本该绿） |
| ① 改前产物（无 X 键 / 无 HUD 行 / 无图例） | RED | 退出码 1，`verdict=RED` | `X 键循环不对：期望依次 alliance -> war -> kingdom，实际 （没有按键读数）`；`有图层没打出 HUD 行：alliance、kingdom、war`；`日志里没有 mode=alliance 的图例段` |
| ② HUD 行不跟图层走 | RED | 复位到 kingdom 后打出 `hud=联盟`，`mode=kingdom` 时打出 `hud=联盟` | `HUD 行与图层不符：复位到 kingdom 之后打出 `hud=联盟`，应为 `王国色（默认）`` |
| ③ 图例名是 `?` 且那行没色块 | RED | 图例汇总 `?:#2A6BFF`，DOM 行 `[(7, '?', '#2A6BFF')]`，`swatch=no` | `图例里的联盟名 '?' 不合法`；`图例第 1 行没有色块（swatch=no）`；`'?' 与服务端名册里联盟 #7 的 '甲乙同盟' 不一致` |
| ④ 图例色块与成员填充色不一致 | RED | 图例色块 `#FF00FF`，成员疆域填充色 `#2A6BFF` | `图例里 甲乙同盟 的色块 #FF00FF 与联盟成员疆域的填充色 #2A6BFF 不一致` |
| ⑤ 联盟档图例整段没有 | RED | `[map-layer] legend=` 为空 | `联盟档的 `[map-layer] legend=` 是空的：图例没带联盟名` |
| ⑥ 图例名拿政体名冒充 | RED | 图例名 `甲国`，名册里联盟 #7 是 `甲乙同盟` | `图例第 1 行的名字 '甲国' 与服务端名册里联盟 #7 的 '甲乙同盟' 不一致：不是服务端快照里的真名` |

### 4.4 截图存盘路径

云端 artifact 解包后（**图只存盘，未在本机 Read 回看**，人眼核图由主人做）：

```
visual-worldbox-422/worldbox/item218-layers/shots/05-alliance-layer-hud.png   联盟档：图例 + HUD 常驻行
visual-worldbox-422/worldbox/item218-layers/shots/06-war-layer-hud.png       战争档：HUD 行文字已变
visual-worldbox-422/worldbox/item218-layers/shots/01-alliance-kingdom.png   联盟那一对，默认图层
visual-worldbox-422/worldbox/item218-layers/shots/02-alliance-layer.png     联盟那一对，联盟图层
visual-worldbox-422/worldbox/item218-layers/shots/03-war-kingdom.png        交战那一对，默认图层
visual-worldbox-422/worldbox/item218-layers/shots/04-war-layer.png          交战那一对，战争图层
visual-worldbox-422/worldbox/item218-layers/item218-gate.txt               主门禁判据全文
visual-worldbox-422/worldbox/item218-layers/item218-readings.json          主门禁读数 JSON
visual-worldbox-423/worldbox/item218-layers/item218-layers-gate-before.txt 改前对照判据全文
```

## 5. 云端踩过的坑（给下一个人）

1. **云端镜像不预装 `numpy` / `pillow`，判据工具顶层就 `import numpy`，`--overlay-only` 也躲不开。**
   改前对照的门禁漏了装包段，7 个用例全部 `ModuleNotFoundError: No module named 'numpy'`，
   读数为空、`verdict=空`，每个用例都打出「判据恒红 / 判据放水」的**假红** —— 对照等于没做。
   主门禁本来就有这段，照抄到对照门禁即可。**判据门禁一律先装包，别赌镜像。**
2. **对照门禁每例的 verdict 必须读**该例自己那份**输出**。`tail -1` 会继承上一例的绿，
   出现「上一例红了、这一例照样报绿」的假绿，整轮对照看起来全对、其实一例没验。
3. **`gh run list --json number` 给的是短号，`gh run view <短号>` 可能 404。**
   取判据 run 用 `--json databaseId`（或直接记完整 run id）。
4. **`gh workflow run` 的 `--ref` 不能省**；换判据脚本不用改 workflow，
   `visual.yml` 本来就收 `-f gate_script=…`。

## 6. 不做

- 不做多层叠加图层：X 键是单值枚举的**换档**，不是勾选多层。
- 不改 `MapLayerMode` 既有枚举顺序（会动存档）。
- 不碰 Item 243 的外交界面与 Item 188 已交付的名牌排版。
- 不改任何判据阈值；改前对照的红必须是判据读数，不能靠异常。
