# item184 城市 / 军队名牌照原作重做 交付报告

## 顶部

- 工单：Item 184「城市 / 军队名牌按 WorldBox 原作重做『长什么样』」
- 分支：`YuMo/nameplate-original`（基线 `7bc3e59`）
- 提交：`cc22310 名牌照原作重做`、`441c198 名牌门禁量尺就位`、`55c9f88 量尺修文字区与选城`
- 最终云端 run：[48285210394](https://github.com/YuMo-233/worldbox/actions/runs/48285210394)（job 148237935787），artifact `visual-worldbox-167`（id 16275255050）
- 基线云端 run：[48278361866](https://github.com/YuMo-233/worldbox/actions/runs/48278361866)（分支 `YuMo/nameplate-before` = `7bc3e59` + 仅场景脚本输出目录修复）
- 结论：A 城市牌、C 军队牌均已完成；B 兵力本就在选中面板里显示，无需改代码。

## 改动清单

| 文件 | 改动 | 为什么 |
|---|---|---|
| `src/main/java/com/yumo233/worldbox/client/ui/NameplateLayout.java` | 删除固定 `PLATE_WIDTH_PIXELS=148 / PLATE_HEIGHT_PIXELS=40 / ARMY_PLATE_* / PlateShape / capsuleHalfWidth / NAME_TEXT_SCALE`；新增 `PLATE_HEIGHT_PIXELS=20`（:50）、`BANNER_MIN_WIDTH_PIXELS=64`（:53）、`CREST_RADIUS_PIXELS=11`（:56）、`bannerLeftEdge`（:71，左端半圆）、`bannerRightEdge`（:86，右端收尖）。`choose / avoidOverlaps / worldPerPixel / baseWorldPerPixel / basisMatrix / nextMode / orthoProject / boxTouchesScreen` 原样保留。 | 牌面由「固定大底板 + 两行内容」改成「高度固定、宽度随文字走的细飘带」；形状几何必须是纯函数才能单测。 |
| `src/main/java/com/yumo233/worldbox/client/ui/NameplateTextLayout.java` | 重写为单行版面：`TEXT_FONT_PX=1.6F`（:25）、`TEXT_START=24`、`GAP=4`、`TIP=8`、`RIGHT_PAD=4`、`CREST_ICON=12`；`bannerWidth(FontMetrics,int kind)`（:159）按文字宽度算牌宽；`textColor(int polityArgb)`（:187）返回 `0xFF000000 | (argb & 0xFFFFFF)`；`layout(...)`（:219）只排一行；`Entry` 新增 `color` 与 `plateWidthPixels` 字段（:90）。 | 单行「城名 人口」/「军队 N →目的地」需要按字宽自适应；牌宽随文字变化后，旧的固定 148 判宽门槛会把短名牌误剔，故 `MIN_PLATE_W_DEVICE_PIXELS` 从 160 降到 40。 |
| `src/main/java/com/yumo233/worldbox/client/ui/NameplateOverlay.java` | 绘制顺序改为「左侧圆形纹章图标（城：首都 crown / 普通城 city；军：army）→ 城名（王国色）→ 人口（王国色）」/「军队名（王国色）→ `→` + 目的地（王国色）」；不再画人口图标、兵力图标和兵力数字。`registerAboveAll(LAYER_ID, new NameplateOverlay())`（:66）与 `LAYER_ID` 未动。 | 原作牌面只有一行字 + 左侧纹章；文字在 GUI 层按整数设备像素画，保证点阵字清晰（世界层 1 字体像素 = 非整数屏幕像素会糊，G240）。层级属于并行工人的改动范围，本任务不碰。 |
| `src/main/java/com/yumo233/worldbox/client/ui/NameplateRenderer.java` | 世界层底板由「矩形 / 胶囊大底板」改为「飘带」：`drawBackdrop`（:470）先画外描边带（`bannerBand` hw+rim、hh+rim、tip+rim）再画牌身带，下沿两档黑渐变 + 顶边 2px 王国色亮条，最后 `discFill`（:520）画左端纹章（深色环 + 王国色盘）；`collect`（:536）用 `font` + `NameplateTextLayout.bannerWidth` 给每块牌算 `plateWidth`（:558 城 / :574 军）；删除头像 `drawAvatar`、同盟拼图 `drawAllyMosaic` 及全部皮肤纹理代码。诊断 `announce()` 字符串未改（`three-cities.sh` 靠它等牌稳定）。 | 原作背板就是「深色半透明细飘带、左圆右尖」；单行后没有第二行，头像与同盟拼图无处安放，原作也没有，故整块删除。billboard 朝向 / 整数设备像素 / 距离剔除 / 层级 / 诊断格式全部沿用旧实现。 |
| `src/test/java/com/yumo233/worldbox/client/ui/NameplateTextLayoutTest.java` | 6 条单测：`cityPlateIsOneLineAndKingdomColored`（:56，3 汉字 + 285）、`longNameStillFitsOneLine`（:68，6 汉字）、`shortNameAndFourDigitPopulationStillFit`（:80，「城」+1234）、`armyPlateDrawsArrowAndTarget`（:90）、`readableFloorFollowsPlateWidthAndHeight`、`lowGuiScaleRejectsBeforeDrawing`。 | 验收①：给定城名 / 人口下恰好一行、样式带王国色，覆盖长城名 / 短城名 / 人口三位 / 四位数。 |
| `src/test/java/com/yumo233/worldbox/client/ui/NameplateLayoutTest.java` | 16 条单测：保留 `modeNeedsHysteresis`、`perspectiveGrowsWithDistanceUntilCapped`、`orthoKeepsScreenShareConstant`、`orthoPlateAtScreenEdgeIsNotDropped`、`baseWorldPerPixelFollowsResolutionAndFov`、`perspectiveDropsFarPlates`、`offScreenAndSelectionAndCap`、`drawOrderIsFarToNear`、`basisMatrixPutsAxisVectorsInColumns` 及 4 条 `overlapAvoidance*`；新增 `bannerWidthGrowsWithText`（:78）、`bannerLeftEdgeIsRoundAndRightEdgeIsPointed`（:90）、`plateScaleConstantsAreStable`（:260）。 | 纯函数布局 / 形状 / 选牌 / 避让全部可回归；删除已不存在的 PlateShape / 胶囊测试。 |
| `tools/item184_plate_readings.py` | 新工具：吃「名牌开 / 名牌关」同机位两张 PNG，差分 → 8 连通 → 认牌，输出 `w/h/line_bands/dominant_rgb/text_is_kingdom_color/crest_ink_px` 等；`--require` 时退出码 1=读图失败、3=没认到牌、4=非单行、5=非王国色，全过为 0。 | 客观读数必须自己跑：牌高、行数、文字色、纹章像素不能靠肉眼口述。 |
| `ci/visual/scenario/worldbox/item184-gate.sh` | 新门禁：对 01 / 05 / 06 三张透视干净帧调 `item184_plate_readings.py --require` 判红绿；02-ortho、09-groundlevel 只出读数；写 `${VB_OUT_DIR}/item184-gate.txt` 与 step summary，`exit $code`。 | 旧 `g167_plate_shape.py` 只认「矩形 / 胶囊 + 白色文字」，飘带牌高只有 31~36 设备像素、文字是王国色，实测 exit=4 判不出，故 Item 184 另立判据（见下「门禁口径」）。 |
| `ci/visual/scenario/worldbox/three-cities.sh` | 修两处：① `$1` 原先被当输出目录，而 `visual.yml` 把语言 `en_us` 作为 `$1` 传入 → 图落到 `<repo>/en_us/`、artifact 无 PNG；改为只认 `en_us|zh_cn` 记日志，输出一律走 `VB_SHOT_DIR`。② 选中城市从 `city:16` 改为 `city:1`（`SetupService.three` 只造 #1~#3，旧 id 是早期手摆世界残留），并在选中后 `cli '/worldbox ui rects'` + sleep 2 再截图。 | 云端拍图链路可用性 + B 项截图取证。 |

## 关键决策（为什么这么做）

1. **牌高固定 20 牌面像素、牌宽按文字算**。`PLATE_HEIGHT_PIXELS=20`（世界层）× GUI 2 档 = 约 25 设备像素，加上选中描边在透视下 31~36 设备像素；旧牌高 53~63 设备像素，正好是原作细飘带与旧大底板的区别。宽度完全由 `bannerWidth` 从 `font.width` 算出，短名不拉长、长名不截断。
2. **形状用「左半圆 + 右尖角」**：`bannerLeftEdge` 让左端以牌高一半为半径收圆，圆形纹章（`CREST_RADIUS_PIXELS=11`）正好扣在这个圆上；`bannerRightEdge` 在垂直中心最宽、上下边缘各收 `TIP=8`，形成原作旗带尾。两者都是纯函数，单测直接断言 `-40 / -30` 与 `40 / 32 / 36`。
3. **文字留在 GUI overlay、牌身在世界层**。世界空间里字体像素经过投影会变成非整数屏幕像素，汉字必糊（G240 的结论）；所以世界层只画纯色飘带，`NameplateOverlay` 按 `guiScale` 把字号对齐到整数设备像素再 `drawString`。这条分工没变，本次只改「画什么」。
4. **牌面不再有兵力**。旧版第二行 `兵力图标 + 数字` 已从 `NameplateOverlay.draw()` 删掉；城市牌只画「城名 + 人口」，军队牌只画「军队 N」与（有目的地时）`→ 目的地`。兵力数字仍在选中面板显示（B 项，见下）。
5. **删除头像与同盟拼图**。原作牌面没有头像；它们原本占第二行，单行飘带没有位置。相关皮肤纹理代码、`PlayerInfo / PlayerSkin / NativeImage` 等 import 全部删除，减少 500 余行。
6. **不动层级与注册顺序**。`NameplateOverlay.java:66` 仍是 `event.registerAboveAll(LAYER_ID, new NameplateOverlay())`，`LAYER_ID` 仍是 `worldbox:nameplate_text`；并行工人把名牌层压到 AUI 面板之下的改动不受本分支影响。
7. **旧 `g167` 形状门禁不再适用**。`tools/g167_plate_shape.py` 的基线是「RECTANGLE 226×46 / CAPSULE 247×43」，只认白色文字亮像素；在飘带牌上实测 `exit=4`、`文字亮像素=0`、`形状=[('CAPSULE',0),('AMBIGUOUS',0),('AMBIGUOUS',0)]`。Item 184 的验收改用 `item184-gate.sh`，它按「行段数 = 1 + 文字主色是王国色」判，不依赖矩形/胶囊分类。

## 验收读数

### ① 单测（真实命令与输出）

```text
$ ./gradlew build test --no-build-cache --rerun-tasks
BUILD SUCCESSFUL in 36s
7 actionable tasks: 7 executed
files=88 tests=597 failures=0 errors=0 skipped=0
NameplateLayoutTest tests=16 failures=0
NameplateTextLayoutTest tests=6 failures=0
```

关键用例：

- `cityPlateIsOneLineAndKingdomColored`：3 汉字「铜锣城」+ 人口 285 → `layout(...) != null`、`drawTarget()==false`、`textColor()==0xFF00FF00`、`nameMaxFontPx>=1`、`rowBottom()<=bottom()`。
- `longNameStillFitsOneLine`：6 汉字「长望坡青石关隘」仍恰好一行。
- `shortNameAndFourDigitPopulationStillFit`：「城」+ 1234 仍恰好一行。
- `armyPlateDrawsArrowAndTarget`：`军队 3` + 目标「白泉港」→ `drawTarget()` 为真、`0 < arrowX < targetX`。
- `bannerWidthGrowsWithText`：名字越长牌越宽。
- `bannerLeftEdgeIsRoundAndRightEdgeIsPointed`：左端半圆、右端对称收尖。

### ② 云端截图（同机位 before / after）

- 场景：`worldbox/three-cities`，种子 `20261206`，854×480，GUI×2，机位 `PERSP=("749" "100" "697" "100" "8")`（01 透视）、`ORTHO=("650" "400" "598" "135" "89")`（02 正交）。
- after：run [48285210394](https://github.com/YuMo-233/worldbox/actions/runs/48285210394)，门禁 `ci/visual/scenario/worldbox/item184-gate.sh`，`completed success`，job log 末尾 `item184 退出码=0`。
- before：run [48278361866](https://github.com/YuMo-233/worldbox/actions/runs/48278361866)，分支 `YuMo/nameplate-before`，同一场景同一机位。
- 肉眼（01 帧 5 倍裁剪）：after 四块牌分别是 `军队 1 →白泉港5`（军牌，左侧红旗纹章）、`铜锣城9 57`、`雾港城2 45`、`银杉堡4 197`（首都牌，左侧皇冠纹章）；深色半透明飘带、左端圆形纹章、右端尖角、单行红橙色文字、无兵力行。before 是矩形/胶囊大底板、白字、两到三行内容。

### ③ 结构读数（`item184-gate.txt`，after）

| 帧 | 牌数 | 尺寸（设备像素） | 行段数 | 文字主色 RGB | 王国色文字 | 纹章像素 |
|---|---|---|---|---|---|---|
| 01 透视 | 4 | 221×35 / 171×36 / 157×33 / 157×31 | 1 / 1 / 1 / 1 | [240,112,80] | True | 1275 / 1015 / 872 / 958 |
| 05 透视重拍 | 4 | 同上 | 1 / 1 / 1 / 1 | [240,112,80] | True | 同上 |
| 06 透视关像素风 | 4 | 同上（第 4 块面积 4319 vs 4318） | 1 / 1 / 1 / 1 | [240,112,80] | True | 同上 |
| 02 正交（只读数） | 5 | 193×30 / 155×30 / 144×31 / 144×30 / 145×31 | 全 1 | [240,112,80] | True | 969 / 880 / 770 / 671 / 762 |
| 09 贴地（只读数） | 3 | 151×32 / 151×30 / 115×24 | 全 1 | [240,112,80] | True | 746 / 883 / 497 |

对照 before（同一读数工具，01/05/06 三帧）：

| 帧 | 牌数 | 尺寸 | 行段数 | 文字主色 RGB | 王国色文字 | verdict |
|---|---|---|---|---|---|---|
| 01 | 4 | 231×63 / 220×59 / 202×54 / 187×53 | 2 / 3 / 1 / 3 | [208,208,240] / [240,240,240] | False | False |
| 05 | 4 | 同上 | 2 / 3 / 1 / 2 | 同上 | False | False |
| 06 | 4 | 同上 | 2 / 3 / 1 / 2 | 同上 | False | False |

读数解释：

- **行数 = 1**：`line_bands == 1`（饱和像素的连续行段只有一段）。before 多为 2~3 段，对应旧版两行内容 + 图标。
- **文字色 = 王国色**：`[240,112,80]` 是量化到 16 级后的读数，对应实际 `0xFF6B4A`（255,107,74，`SetupService.THREE_COLORS` 的绿野汗国红）；`text_is_kingdom_color=True` 的判据是主色 RGB 极差 ≥ 50。before 主色是 `[240,240,240]`（白）/ `[208,208,240]`（淡紫），不是王国色。
- **牌高**：after 31~36 设备像素，before 53~63 设备像素。
- **无「兵力」字样**：四块牌裁剪后只有「城名 + 人口」或「军队 N → 目的地」一行；`NameplateOverlay.draw()` 里也不再有任何兵力数字绘制路径（`NameplateOverlay.java` 中 `troops` 仅作为 `FontMetrics` 的宽度输入，不参与绘制）。`line_bands==1` 从结构上排除第二行。

### ④ B 项：选中面板里的兵力

代码证据（无需改动，原本就有）：

- `src/main/resources/worldbox/pages/hud/panel.html:25-27`：`<div class="wb-row wb-selcity" id="sel-row-troops">` + `lb-troops` / `sel-troops`。
- `src/main/java/com/yumo233/worldbox/client/ui/SelectionPanel.java:185`：`setText(doc, "sel-troops", Integer.toString(city.troops()));`
- `src/main/resources/assets/worldbox/lang/zh_cn.json:31`：`"worldbox.panel.troops": "驻军"`；`en_us.json:31`：`"Garrison"`。

云端取证（run 48285210394 的 `client.log`，10:54:48）：

```text
RECT doc=worldbox/hud/panel.html el=#selpanel x=281.0 y=26.0 w=140.0 h=44.0
RECT doc=worldbox/hud/panel.html el=wb-row:sel-row-troops x=287.0 y=74.0 w=124.0 h=11.0
```

说明：`04-city-selected.png` 截图面板只显示到 `Population 197 / 1200` 行，兵力行在 `y=74` 但面板总高只有 44px（`AuiHud.java` 把 `OverlayBudget` 的 `rail-narrow 140×44` 写进 `--wb-ov-h`，`hud.css` 的 `#selpanel { max-height: var(--wb-ov-h) }` 裁掉下方行）。这是既有 AUI HUD 的高度预算问题，任务约束不许改 AUI HUD，故只在报告记录：**兵力行存在且已赋值，截图受 44px 预算裁剪**。

## 门禁口径说明

- 旧 `tools/g167_plate_shape.py` 在飘带牌上实测 `exit=4`：

```text
图: 854x480，覆盖像素 25669
  bbox=(148,250)-(318,285) 171x36 面积=5312 形状=CAPSULE 顶行宽比=0.848 (首行 5 / 最大 171) 顶角=(0.0,0.0) 文字亮像素=0
  bbox=(72,169)-(228,201) 157x33 面积=4585 形状=AMBIGUOUS 顶行宽比=0.854 (首行 5 / 最大 157) 顶角=(0.0,0.0) 文字亮像素=0
  bbox=(209,202)-(365,232) 157x31 面积=4318 形状=AMBIGUOUS 顶行宽比=0.86 (首行 2 / 最大 157) 顶角=(0.0,0.0) 文字亮像素=0
结论：FAIL，读数 = [('CAPSULE', 0), ('AMBIGUOUS', 0), ('AMBIGUOUS', 0)]
```

它判的是「矩形/胶囊轮廓 + 白色文字」，飘带牌高只有 31~36 设备像素、文字是王国色，故必然判不出。Item 184 的正式门禁是 `ci/visual/scenario/worldbox/item184-gate.sh`，判据为「每块牌 `line_bands == 1` 且 `text_is_kingdom_color == True`」，01/05/06 三帧 `--require` 全部 exit=0。`g167-gate.sh` 本身 `exit 0` 不判红，历史用途保留，不改写。

## 场景脚本修复与临时基线分支

- `ci/visual/scenario/worldbox/three-cities.sh`：`visual.yml` 把 `inputs.lang` 作为 `$1` 传给场景脚本，原脚本把 `$1` 当输出目录 → 图落到 `<repo>/en_us/`，artifact 只有 txt 没有 PNG。已改为 `case "${1:-}" in en_us|zh_cn) LANG_CODE="$1";; *) OUT_ARG="$1";; esac`，`OUT` 一律走 `${VB_SHOT_DIR}`。
- 临时基线分支 `YuMo/nameplate-before` = `7bc3e59` + 仅带 `three-cities.sh` 输出目录修复的提交 `e5c9e01`。仅用于拍 before 图，不属于 Item 184 交付内容，收尾可删。
- `three-cities.sh` 选城 `city:16 → city:1`：`SetupService.three` 只创建城 #1「银杉堡4」、#2「白泉港5」、#3「金沙城6」，旧 `city:16` 是早期手摆世界残留，选中失败会让 04 拍到军牌面板。

## 已知限制

- 04 / 03 选中面板截图受既有 AUI 面板高度预算（44px）裁剪，兵力 / From 等下方行在截图里看不到；`ui rects` 已证明行存在（见 B 项）。
- 云端只跑软件渲染（Xvfb + Mesa llvmpipe），最终画面观感仍需本机人眼确认；本次云端读数只用于结构判据。
