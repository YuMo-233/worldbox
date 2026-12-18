# worldbox AUI 界面盘点（Item 351 子任务 A）

> 本文件只记录**盘点时的现状**与**可复用资产**。不含设计判断、不含改版建议（那属于下一阶段）。
> 每一个结论都带 `file:line`；凡聚合数字（文件数、行数、颜色数）全部由 `scripts/ui-inventory/` 下的脚本生成，报告直接粘贴脚本输出。
>
> **HUD 盘点差异**：左侧 `#panel`（`selection.html` / `.wb-panel`）及其 `AuiHud` 生命周期已移除；选中城市或军队时只用右上 `#selpanel`（`panel.html`），`/worldbox ui panel on|off` 只控制这块。共享的 `.wb-row` / `.wb-title` / `.wb-key` / `.wb-val` 仍可复用。覆盖层预算只供 `#eventlog` 与 `#selpanel` 使用；事件日志不再避让左侧面板。见[左侧面板退役报告](item414-retire-left-panel.md)。下文的文件清单、行号、计数与布局约束均保留盘点时的口径。

## 0. 取证方式与脚本

| 脚本 | 作用 | 运行方式 |
| --- | --- | --- |
| `scripts/ui-inventory/file_inventory.py` | 枚举 AUI 页面资源、Java 实现类、页面路径常量，输出文件数与行数 | `python scripts/ui-inventory/file_inventory.py` |
| `scripts/ui-inventory/color_inventory.py` | 从 CSS/HTML/Java 里抓 HEX 与 rgb()/rgba() 引用，输出总数与前 30 | `python scripts/ui-inventory/color_inventory.py --top 30` |

分支：由 `origin/master` 最新头切出 `ui-overhaul-inventory`。本机不跑 JVM、不起客户端，全部为静态取证。

## 1. 界面清单（AUI 实现的 GUI / HUD）

先给盘点时的规模（`file_inventory.py` 原样输出）：

```
== AUI 页面资源（src/main/resources/worldbox/pages/hud）==
页面文件总数：15
  .css      2 个文件，合计 2068 行
  .html    12 个文件，合计 947 行
  .txt      1 个文件，合计 1 行

== 引用 ApricityUI 的 Java 实现类 ==
Java 实现类总数：17，合计 9916 行
```

`引用 ApricityUI 的 Java 实现类` 全表：

```
PlacementConfirmHud.java   559 | AchievementListPanel.java  319 | AchievementToast.java  332
AuiHud.java               1120 | DiplomacyScreen.java       1962 | EndingHud.java         267
EndingPanel.java           467 | EngineHintGuard.java       116 | EventLogPanel.java     888
GameSetupScreen.java       761 | GodPanel.java             1353 | GodPanelPauseOverlay.java 78
HudResources.java          210 | MapLayerHud.java           244 | Probe296.java          285
SelectionPanel.java        590 | SetupPresets.java          365
```

全部页面路径常量（`file_inventory.py` 抓出的 `*PATH*`）：

```
PlacementConfirmHud.java:50  PATH = worldbox/hud/place.html
AchievementListPanel.java:33 PATH = worldbox/hud/achievements.html
AchievementToast.java:39     PATH = worldbox/hud/ach-toast.html
AuiHud.java:45                STATUS_PATH = worldbox/hud/status.html
AuiHud.java:46                SELECTION_PATH = worldbox/hud/selection.html
AuiHud.java:459               EVENTLOG_PATH = worldbox/hud/eventlog.html
AuiHud.java:460               PANEL_PATH = worldbox/hud/panel.html
DiplomacyScreen.java:56       PATH = worldbox/hud/diplomacy.html
EndingPanel.java:45           PATH = worldbox/hud/ending.html
EventLogPanel.java:40         PATH = worldbox/hud/eventlog.html
EventLogPanel.java:81         SELECTION_PATH = worldbox/hud/selection.html
GameSetupScreen.java:44       PATH = worldbox/hud/setup.html
GodPanel.java:68              PATH = worldbox/hud/god.html
MapLayerHud.java:33           PATH = worldbox/hud/maplayer.html
SelectionPanel.java:31        PATH = worldbox/hud/panel.html
```

页面的解包清单与图标清单在 `HudResources.java:69-90`（`UI_FILES`）与 `HudResources.java:93-99`（`ICON_NAMES`）；
解包版本号是 `HudResources.java:72` 的 `UI_VERSION = "29"`。页面与样式的内容指纹会写进 `hud/version.txt`，内容变化后下次启动自动重拷；只有要强制所有客户端重新解包时才手工升版。

下面逐个界面。字段固定为：**名字 / 玩家怎么打开 / 源码 / 关联资源**。

### 1.1 顶部状态条（HUD 常驻）

- 名字：`status.html`，class `wb-status`，一行 chip（天数 / 速度 / 城市 / 军队 / 时钟 / 人口等）。
- 打开方式：进沙盘维度且快照 `hud=true` 即常驻，无按键；文档由 `AuiHud.tick()` 建，`AuiHud.java:156` `statusDoc = Document.create(STATUS_PATH)`。
- 源码：`AuiHud.java:45`（路径）、`AuiHud.java:156`（建）、`AuiHud.java:74` `updateStatus(snapshot)`；拆在 `AuiHud.java:132-135`。
- 交互 / 控制条：顶栏 `#chip-speed` 常显倍速读数，点一下循环下一档（`status.html:19-22`、`ControlBar.java:51-52`）；点「速度 ▾」展开 / 收起默认隐藏的 5 档菜单，按钮上带当前档（如「速度 4× ▾」）；「+1 年」与剩余时长仍在控制条上（`status.html:42-54`）。城市 / 军队 chip 默认只显示图标与数值，悬停或获得键盘焦点时展开标签；控制条旁的 `#ctl-hint` 默认挂 `wb-hidden` 不占位，鼠标压到控制条可点格或倍速芯片才显示，说明文字随 hover 或 `H` 焦点向右展开（`status.html:23-32`、`status.html:41-49`；动效见 `docs/ui/design-language.md` §8.1）。
- 资源：`pages/hud/status.html`（58 行）；样式 `.wb-status` `hud.css:66`、`.wb-chip` `hud.css:86`、`.wb-ico` `hud.css:54`。

### 1.2 左侧城市信息面板 `#panel`（文件是 selection.html）

注意命名是反的，容易踩：**`#panel` 这个 id 在 `selection.html` 里，`#selpanel` 这个 id 在 `panel.html` 里**（`selection.html:10` `<div id="panel" class="wb-panel">`；`panel.html:10` `<div id="selpanel" class="wb-sel">`；样式段的注释也这样写：`hud.css:112`「左 `#panel`（selection.html）/ 右 `#selpanel`（panel.html）」）。

- 名字：左侧城市信息面板，root id `#panel`，class `wb-panel`，内容为城市 / 政体 / 人口 / 粮 / 幸福 / 科技 / 等级 / 疆域等行。
- 打开方式：跟着 HUD 与快照走，无独立按键；归 `AuiHud` 所有，`AuiHud.java:76` `updateSelection(...)`。
- 源码：`AuiHud.java:46`（`SELECTION_PATH`）、`AuiHud.java:157` `selectionDoc = Document.create(SELECTION_PATH)`、`AuiHud.java:133-134`（拆）。
- 资源：`pages/hud/selection.html`（80 行）；样式 `#panel, #selpanel` `hud.css:837-845`、`.wb-panel, .wb-sel` `hud.css:118`（顶边 26px）、`.wb-panel` `hud.css:135`、`.wb-title` `hud.css:148`、`.wb-row` `hud.css:194`、`.wb-key` `hud.css:203`、`.wb-val` `hud.css:213`、`.wb-hint` `hud.css:159`。

### 1.3 右侧选中详情面板 `#selpanel`（文件是 panel.html）

- 名字：右上选中详情面板，root id `#selpanel`，class `wb-sel`；标题右端的「+N」按钮是 `sel-more-city` / `sel-more-army`，N 为当前选中类型折掉的行数（含折算三行，`panel.html:15-21`、`panel.html:102-116`）。
- 行的显隐：默认收起，常态只留核心 5 行（城：城市 / 政体 / 人口 / 驻军 / 粮食；军：所属政体 / 兵力 / 来源城 / 目标城 / 每步格数）。点「+N」展开当前选中类型的其余行和折算三行，点「收起」恢复；换选中目标仍保留展开态，只记在会话内，不写存档。小视口档即使展开也只保留前 4 条城行 / 前 3 条军行，展开时另显示折算三行（`SelectionFold.java:14-22`、`SelectionFold.java:67-86`、`SelectionPanel.java:863-884`）。
- 打开方式：随快照，无按键；归 `SelectionPanel` 所有，`SelectionPanel.java:47` `tick()`、`SelectionPanel.java:142` `update(...)`。
- 源码：`SelectionPanel.java:31`（`PATH = worldbox/hud/panel.html`）、`SelectionPanel.java:124` `Document.create(PATH)`、`SelectionPanel.java:104`（detach）。
- 资源：`pages/hud/panel.html`（119 行）；样式 `#selpanel` `hud.css:838-845`、`.wb-sel` `hud.css:118`、`.wb-sel-more` `hud.css:1780-1799`、`.wb-folded` `hud.css:1823-1825`。
- 探针：`/worldbox ui panelfold` 在日志 `panel fold` 行输出收起态、折叠行数和按钮尺寸；`/worldbox ui panelfold click` 按按钮包围盒中心走同一条命中路径（`SelectionPanel.java:888-932`）。
- 注意：`EventLogPanel.java:81` 也声明了一份 `SELECTION_PATH`（= selection.html），并在 `EventLogPanel.java:193` 一带拆文档（Item 144 的教训：面板被拆后要能重建）。

### 1.4 事件日志面板 `#eventlog`

- 名字：`eventlog.html`，class `wb-log`，标题行 + 12 个日志槽位 + `chip-war` / `chip-mine` 两个过滤 chip（`eventlog.html:11`）。有隐藏条目时，标题右侧显示独立的 `#log-more` 展开按钮（`eventlog.html:12-13`）。
- 打开方式：随快照，无按键；`EventLogPanel.tick()` `EventLogPanel.java:129`，文档 `EventLogPanel.java:228` `Document.create(PATH)`。
- 源码：`EventLogPanel.java:40`（路径）、`EventLogPanel.java:129`（tick / 显隐）、`EventLogPanel.java:187`（detach）、`EventLogPanel.java:218`（ensureDocument）。另 `AuiHud.java:459` 也留了一份 `EVENTLOG_PATH`。
- 资源：`pages/hud/eventlog.html`（63 行）；样式 `.wb-log` `hud.css:242`、`.wb-log-title` `hud.css:261`、`.wb-log-title-text` `hud.css:276`、`.wb-log-more` `hud.css:286`、`.wb-log-row` `hud.css:301`、`.wb-log-day` `hud.css:317`、`.wb-log-text` `hud.css:324`、`#eventlog` `hud.css:843`。

### 1.5 上帝面板 `#god`（含显示设置栏与能力格）

- 名字：`god.html`，class `wb-god`。结构：显示设置栏（`god-settings`，含三个图层按钮 `god-layer-kingdom/-alliance/-war`、`god-layer-legend` 图例、`god-toggle-hud` / `god-toggle-labels` 开关、折叠按钮 `god-collapse`，`god.html:33-45`）、分类 tab（`god-cats`，`god.html:47-52`）、能力格 `god-grid`（`god.html:53` 起，每格 `<img class="wb-god-ico">`）。
- 打开方式：**不是按键开关**。`GodPanel.tick()` 的显隐判据在 `GodPanel.java:161-175`：在沙盘 + `snapshot.hud()` 为真就显示；`godAllowed()` 只决定上帝段显不显示（Item 249 分两档）。文档 `GodPanel.java:552`。
- 俯瞰段停靠：有上帝权限时默认只露 `#god-strip`（128×24）；悬停底部感应区或快速向下接近小条时展开，点 `#god-pin` 固定后移开指针也保持展开，再点解除。无上帝权限、近景快捷栏和背包详情覆盖层不走停靠（`GodPanel.java:1404` 起、`god.html:37-38` / `:128-132`、`hud.css:482-514`）。
- 近景段的详情面板：按 `E` 键，`GodPanel.java:1232` `if (key != GLFW.GLFW_KEY_E)`；`GodDetailMode` 声明在 `GodPanel.java:134`。
- 源码：`GodPanel.java:68`（路径）、`GodPanel.java:161`（tick）、`GodPanel.java:508`（detach）、`GodPanel.java:543-552`（ensureDocument）、`GodPanelPauseOverlay.java:60`（覆盖层画法）。
- 资源：`pages/hud/god.html`（90 行）；图标 `/worldbox/icons/god-*.png` 共 12 个（`god.html:54-66`，文件名清单见 `HudResources.java:93-99`）；样式 `.wb-god` `hud.css:1048`、`.wb-god-settings` `hud.css:1067`。

### 1.6 地图图层常驻行 + 联盟图例

- 名字：`maplayer.html`，一行当前图层 + 图例。
- 打开方式：`X` 键循环图层，`MapLayerKeys.java:44` `DEFAULT_KEY = GLFW.GLFW_KEY_X`、`MapLayerKeys.java:53` 注册；行本身的显隐由 `MapLayerHud.update(snapshot)` `MapLayerHud.java:57` 每 tick 对账。
- 源码：`MapLayerHud.java:33`（路径）、`MapLayerHud.java:105` `Document.create(PATH)`、`MapLayerHud.java:85`（detach）。图层配色常量在 `MapLayerColors.java`（371 行）。
- 资源：`pages/hud/maplayer.html`（17 行）；样式在 `hud.css:1580-1621` 一带（`rgba(9,12,20,0.62/0.55)` 三处）。

### 1.7 沙盒放置确认框（place confirm）

- 名字：`place.html`，class `wb-place`：一行提示 + `place-hint` / `place-tip` + `place-actions`（`place-confirm` / `place-cancel` 两个按钮），`place.html:13-18`。
- 打开方式：进入放置（放营地）流程时显示，见 `PlacementConfirm.java:65`（`click(x, z, legal)`）与 `PlacementInput.java:121`。
- 源码：`PlacementConfirmHud.java:50`（路径）、`PlacementConfirmHud.java:96`（tick 前置）、`PlacementConfirmHud.java:248-256`（ensureDocument）、`PlacementConfirmHud.java:147`（detach）。
- 资源：`pages/hud/place.html`（22 行）；样式 `.wb-place` `hud.css:338`、`.wb-place .wb-hint` `hud.css:368`、`.wb-place-actions` `hud.css:382`、`.wb-btn` `hud.css:389`。

### 1.8 对局设置（全屏）

- 名字：`setup.html`，class `wb-setup`：标题 `ui-title`、状态 `ui-status`、开始按钮 `ui-start`、卡片区 `ui-cards`（每张卡 `wb-card` 带 `wb-card-name` / `wb-card-detail` 与一排 `wb-preset` 按钮）、高级区含「清空重来」`ui-reset` 与二次确认 `ui-reset-confirm`。
- 打开方式：`J` 键，`GameSetupKeys.java:40` `new KeyMapping(NAME, ..., GLFW.GLFW_KEY_J, ...)`；注册在 `GameSetupKeys.java:39`。
- 源码：`GameSetupScreen.java:44`（路径）、`GameSetupScreen.java:39`（`extends ApricityScreen`）、`GameSetupScreen.java:125`（body click 监听）、`GameSetupScreen.java:127`（body keydown 监听）、`GameSetupScreen.java:132`（`onClick`）、`GameSetupScreen.java:156`（`onKeyDown`）、`GameSetupScreen.java:254`（`mouseClicked` 转发到 `handleClick`）。预设数据在 `SetupPresets.java`（365 行）。
- 资源：`pages/hud/setup.html`（205 行）；样式 `.wb-setup` `hud.css:423`、`.wb-setup-stats` `hud.css:481`、`.wb-setup-stat` `hud.css:489`、`.wb-setup-divider` `hud.css:495`、`.wb-setup-actions` `hud.css:502`、`.wb-setup-head` `hud.css:648`、`.wb-setup-status` `hud.css:656`、`.wb-card` `hud.css:684`、`.wb-setup .wb-preset` `hud.css:732`、`.wb-setup .wb-adv-toggle` `hud.css:759`。

### 1.9 外交面板（全屏）

- 名字：`diplomacy.html`，class `wb-diplo`：标题 `label-title`、三个状态 `wb-setup-stat`（`ui-day` / `ui-pending` / `ui-role`）、收件箱行（`inbox-accept-N` / `inbox-reject-N` / `inbox-counter-N`，N=0..6）、附庸行 `vassal-request` / `vassal-free-0..2`、目标选择 `wb-diplo-targets`、事项格 `wb-diplo-kinds`、发送 `#ui-send`。
- 打开方式：`B` 键，`DiplomacyKeys.java:39` `DEFAULT_KEY = GLFW.GLFW_KEY_B`、`DiplomacyKeys.java:48` 注册；关闭走 `Esc`（`DiplomacyKeys.java:62` 注释）。
- 源码：`DiplomacyScreen.java:56`（路径）、`DiplomacyScreen.java:51`（`extends ApricityScreen`）、`DiplomacyScreen.java:296`（body click 监听）、`DiplomacyScreen.java:301`（`onClick`）、`DiplomacyScreen.java:358`（id → 动作表，人点与注入 tap 同一条路）、`DiplomacyScreen.java:201/222`（`getLinkedDocument`）。
- 资源：`pages/hud/diplomacy.html`（186 行）；样式 `.wb-diplo` `hud.css:903`、`.wb-diplo-cols` `hud.css:929`、`.wb-diplo-col` `hud.css:938`、`.wb-diplo-row` `hud.css:948`、`.wb-diplo-text` `hud.css:965`、`.wb-diplo-targets` `hud.css:976`、`.wb-diplo-kinds` `hud.css:986`、`.wb-diplo #ui-send` `hud.css:1011`。视口预算由 `DiplomacyScreen.applyViewportBudget()` 每 tick 写 `--wb-diplo-top` / `--wb-diplo-h`（`hud.css:900-910`）。

### 1.10 终局结算 / 成就（全屏 + 弹层）

- 名字：`ending.html` + `ending.css`（393 行，**独立样式表，不并进 hud.css**）、`achievements.html`（成就清单）、`ach-toast.html`（3 行 toast，`ach-toast.html:13-16`）。
- 打开方式：`EndingPanel.tick()` 按 `ui.phase() == PHASE_ENDED` 显示，`EndingPanel.java:82`；文档 `EndingPanel.java:160`。成就是 `AchievementListPanel.tick()` `AchievementListPanel.java:78`、`AchievementToast.pushOnce(...)` `AchievementToast.java:74`。
- 源码：`EndingPanel.java:45`（路径）、`EndingPanel.java:82`（阶段判据）、`EndingPanel.java:397`（`show(id, visible)`）、`AchievementListPanel.java:33`（路径）、`AchievementListPanel.java:192`（建文档）、`AchievementToast.java:39`（路径）、`AchievementToast.java:157`（建文档）；`EndingHud.java`（267 行）是它在世界层的配套画法。
- 资源：`pages/hud/{ending.html, ending.css, achievements.html, ach-toast.html}`；样式 `.wb-ach*` 与 `.wb-end*` 在 `hud.css` 与 `ending.css` 两处（`ending.css:51/276/372` 是三处 `.wb-*` 面板底）。

### 1.11 其余帧驱动 HUD 与桥接件（不建 AUI 文档，但同属界面层）

| 名字 | 作用 | file:line |
| --- | --- | --- |
| `SandboxHud` | 沙盘里把原版 HUD 24 层包成「什么都不画」，AUI 没建出来时兜底画一行纯文字 | `WorldBoxModClient.java:32` 注册、`SandboxHud.java:30-38` 说明、`SandboxHud.java:58` `VANILLA_LAYERS` |
| `NameplateOverlay` / `NameplateRenderer` | 名牌（世界空间自绘，不是 AUI） | `NameplateOverlay.java:177`、`NameplateRenderer.java:127` |
| `TerritoryOverlayRenderer` / `TerritoryBeam` | 领土与城市光束 | `TerritoryBeam.java:101` |
| `AiscaffoldBridge` | 控制条点击注入桥（云端 `/api/input/tap` 走这条） | `AiscaffoldBridge.java:44/73` |
| `EngineHintGuard` | yumoai 引擎提示，挂 `AuiPaths.HUD_PATH` | `EngineHintGuard.java:105` |
| `Probe296` | 存档探针（`/worldbox probe click`），测量用 | `Probe296.java:57/178` |

配置文件侧的界面资源：`assets/worldbox/lang/{zh_cn,en_us}.json`（所有 `<translation>` 文案，`eventlog.html:11` 等页面直接引用）、`assets/worldbox/palette/sandbox.json`（Ink 调色板数据）、`worldbox/races/*.json`（4 个种族，`HudResources.java:97`、`RaceProfiles.java:19`）。

## 2. 样式与 token

### 2.1 样式文件总览

| 文件 | 行数 | 覆盖范围 |
| --- | --- | --- |
| `src/main/resources/worldbox/pages/hud/hud.css` | 1675 | 除终局/成就外的**全部**页面：状态条、panel、selpanel、eventlog、place、setup、diplomacy、god、maplayer |
| `src/main/resources/worldbox/pages/hud/ending.css` | 393 | 终局结算与成就三页（Item 304 起独立，理由见 `HudResources.java:55-58`：避免与改 hud.css 的人撞车） |

`.wb-` 前缀类定义：`hud.css` 里 **135 条规则 / 97 个不同类名**（`grep -c '^\.wb-'` 与 `grep -o '^\.wb-[a-z0-9-]*' | sort -u | wc -l`），`ending.css` 里 43 条。

### 2.2 自定义属性（CSS 变量）：全部由 Java 每 tick 下发

下面是盘点时记录的 Java 内联布局变量：Java 写到文档根元素，CSS 用 `var(--x, 默认值)` 读。样式表里也有样式 token，例如固定钮焦点环用的 `--wb-focus-ring`（`hud.css:144` / `:1375`）。

| 变量 | 谁写 | CSS 读点 | 语义 |
| --- | --- | --- | --- |
| `--wb-hud-font` | `AuiHud` 每 tick 按真实 GUI 视口下发 | `hud.css:50`、`hud.css:101`、`hud.css:1206` | HUD 字号（高 ≥300 给 13px，小视口 12px，注释在 `hud.css:48-50`） |
| `--wb-ov-w` / `--wb-ov-h` | `AuiHud.applyOverlayBudget` 每 tick | `hud.css:839-845`、`hud.css:885`、`hud.css:245` | 覆盖层预算（宽 / 高），左 `#panel`、左 `#eventlog`、右 `#selpanel` 三块共用 |
| `--wb-diplo-top` / `--wb-diplo-h` | `DiplomacyScreen.applyViewportBudget` 每 tick | `hud.css:907-910` | 外交面板的顶边与最大高 |

上表这 5 个都是「布局尺寸」。固定钮的焦点环通过 `--wb-focus-ring` / `--wb-color-accent-primary` 描边，不改底色（`hud.css:1372-1378`）。

### 2.3 字号 / 间距 / 圆角

- 字号：`hud.css` 里 `font-size` 共 49 处；按值统计 `9px` 出现 **24 次**、`13px` 8 次、`12px` 4 次、`11px` 3 次、`8px` 2 次、`15px` 2 次、`14px` 2 次、`16px` 1 次。也就是「一屏之内 8 档字号」，其中 `9px` 是最大宗且是硬编码（`hud.css:399` 是其中之一，`rgba(46,54,70,0.90)` 那个 chip）。字号兜底写法只有 `body.wb-body` 一处吃变量（`hud.css:50`）。
- 圆角：`hud.css` 里 `border-radius` 出现 **0 次**（`grep -c` 结果为 0）。整个 HUD 是直角矩形风格，圆角一个都没有。
- 间距：没有间距 token，全部是各条规则里写死的 `padding` / `gap`。例如状态条 `hud.css:66-80` 里 `gap: 3px; padding: 2px 4px 0 4px;`，chip `.wb-chip` `hud.css:86` 起，`#panel` 一族 `hud.css:837-845`。

### 2.4 全局共享 vs 各界面各写一套

**共享的部分（跨界面复用，改一处全动）：**

| 类 | file:line | 用在哪 |
| --- | --- | --- |
| `.wb-panel` | `hud.css:117`（合并选择器）、`hud.css:135`（本体） | `#panel`、`#selpanel`、diplomacy、god、eventlog 的底 |
| `.wb-title` | `hud.css:148` | 所有面板标题 |
| `.wb-hint` | `hud.css:159` | 所有提示行 |
| `.wb-row` / `.wb-key` / `.wb-val` | `hud.css:194` / `203` / `213` | panel、selection、diplomacy 的「键—值」行 |
| `.wb-btn` + `.wb-btn-ok` / `.wb-btn-mini` / `.wb-btn-on` / `.wb-btn-off` | `hud.css:389`（`.wb-btn` 本体）、`hud.css:666`、`hud.css:746`、`hud.css:996` | setup、diplomacy、place、god 的所有按钮 |
| `.wb-card` / `.wb-card-name` / `.wb-card-detail` | `hud.css:684` | setup 卡片 |
| `.wb-chip` | `hud.css:86` | 状态条 chip |
| `.wb-ico` | `hud.css:54` | 所有 10px 图标（注释说明不能开 `image-rendering: pixelated`） |
| `.wb-hidden` | 全文件 | 所有页面的显隐开关 |

**各界面各写一套的部分（同名语义、各自铺一遍）：**

- 面板底色：`rgba(9, 12, 20, α)` 这一族在 `hud.css` 里出现 12 处、`ending.css` 里 3 处，α 从 0.55 到 0.94 各不相同（详见 §5 的近黑家族）。也就是说**底色是「同一个色相 + 十几种透明度」逐处硬写**，没有共享变量。
- 边框 / 内阴影：`border: 1px solid rgba(255, 255, 255, 0.14~0.30)` 与 `box-shadow: inset 0 0 0 1px rgba(0, 0, 0, 0.40~0.55)` 也是逐条重复（`hud.css:128-129`、`:256-257`、`:352-353`、`:399-400`、`:441-442`、`:917-918`、`:1059-1060`、`:1160-1161`、`:1256`、`:1324`、`:1377`、`:1411`）。
- 字号：见 2.3，同一层级的面板各自写 `9px` / `11px` / `12px`，没有共享档位。

### 2.5 「清一色黑」具体来自哪几行

由 `color_inventory.py` 的「近黑深底家族」小节（RGB 合计 ≤ 96、alpha 合并）实测：**54 次引用 / 8 个基色**。三个主要来源：

1. **`rgba(9, 12, 20, α)` —— 15 处，是面板底色的唯一来源。**
   `hud.css:93`(0.72)、`hud.css:126`(0.80)、`hud.css:254`(0.74)、`hud.css:350`(0.80)、`hud.css:439`(0.92)、`hud.css:915`(0.92)、`hud.css:1057`(0.80)、`hud.css:1375`(0.92)、`hud.css:1409`(0.94)、`hud.css:1580`(0.62)、`hud.css:1606`(0.62)、`hud.css:1621`(0.55)；`ending.css:51`(0.86)、`ending.css:276`(0.80)、`ending.css:372`(0.86)。
   典型写法的完整四行（`hud.css:126-129`）：`background: rgba(9, 12, 20, 0.80); border: 1px solid rgba(255, 255, 255, 0.18); box-shadow: inset 0 0 0 1px rgba(0, 0, 0, 0.45);`——`hud.css:350-353`、`hud.css:1057-1060` 是完全相同的四行，一次性复制给不同面板。
2. **`rgba(0, 0, 0, α)` —— 29 处，全部当内阴影 / 压边用**，α 0.4~0.565。落在 `hud.css:128/256/352/399/441/917/1059/1160/1256/1324/1377/1411` 与 `ending.css:53/278/374`；Java 侧另有 6 处 `rgba(0,0,0,1.0)` 与 4 处 `rgba(0,0,0,0.565)`（`PlacementOverlay.java:349/375`、`GodAim.java:190`、`NameplateOverlay.java:177/331`、`NameplateRenderer.java:1532/1545/1547`、`NameplateTextLayout.java:726`、`TerritoryBeam.java:101`、`SandboxHud.java:195/216/262`、`CommandReceipts.java:24`），当描边 / 阴影。
3. **其余近黑面板底**：`rgba(24,30,42,0.9)` 3 处（`hud.css:1090/1131/1270`）、`rgba(10,12,16,0.55)` 2 处（`hud.css:1291/1301`）、`rgba(4,8,14,0.95)` 1 处（`hud.css:518`）、`rgba(10,13,18,1.0)` 2 处（`NameplateOverlay.java:65`、`NameplateRenderer.java:127`）。

一句话：**「黑」不是一条规则，是「`rgba(9,12,20,·)` 底色 + `rgba(0,0,0,·)` 内阴影」这两族字面量在 12+ 处逐条硬写出来的观感**，没有任何 token 收口。

## 3. 项目已有的视觉调研与规范（本次改版要参考的既有资产）

判定口径：「仍然成立」= 读源码后确认当前实现仍与文档结论一致，并给出对得上的 `file:line`；「已部分被覆盖」= 结论方向仍在，但具体尺寸/数值被后续 Item 改过。

### 3.1 ADR

| 路径 | 一句话结论 | 是否仍然成立 |
| --- | --- | --- |
| `docs/adr/0006-nameplate-and-aui-hud.md` | 城市名牌自绘（世界空间），AUI 只负责屏幕 HUD | **成立**：名牌在 `NameplateRenderer.java`（世界层），AUI 页面只在 `pages/hud/`，创建点全是 `Document.create(...)` 平面文档（`AuiHud.java:156`） |
| `docs/adr/0010-pixel-sprites-for-buildings-and-trees.md` | 远景建筑和树用像素精灵，不进地图取色 | **成立**：`assets/worldbox/textures/sprites/{castle,house,tree}.png` 三个贴图仍在 |
| `docs/adr/0012-pixel-grid-and-sprite-tiers.md` | 远景只有一个像素单位，精灵按档位降级 | **成立**：`.wb-ico` 注释明确区分「像素化只属于地图上的精灵层」（`hud.css:54-62`） |
| `docs/adr/0013-sandbox-pointer-controls.md` | 沙盒把鼠标还给玩家 | **成立**：`SandboxInputHandler.java:68` `dragging`、`:290` `dragTo(...)` |
| `docs/adr/0016-sandbox-controls-by-viewphase.md` | 操控按视角段分开，天上只有左键拖画面，落地交还原版 | **成立**：`SandboxHud.java:34-38` 明确写准星按视角段开关、归 `GuiMixin` 管（ADR 0016 §3） |
| `docs/adr/0017-transition-fades.md` | 进出沙盘与视角段切换都加淡出淡入 | **成立**（渲染层，未在本次改版范围） |
| `docs/adr/0021-right-drag-pan-place-confirm.md` | 右键拖动平移、左键选择/放置、放营地二次确认 | **成立**：`SandboxDragButtons.panButton(...)` `SandboxInputHandler.java:512`；二次确认页 `place.html` + `PlacementConfirmHud.java:248` |
| `docs/adr/0022-sandbox-pixel-bands.md` | 沙盒像素画布按正交视野分三档（240/400） | **成立**：`OverlayBudget.java`（446 行）与 `hud.css:828-845` 的预算注释一致 |
| `docs/adr/0026-nameplate-always-on-top.md` | 名牌永远画最上层，遮挡判定改距离剔除 | **成立**：`NameplateOverlay.java` 独立于 AUI 文档绘制 |

（`docs/adr/0002`、`0004`、`0009`、`0011`、`0014`、`0015`、`0024` 也命中 UI 关键词，但内容是「一世界两画法」「Sodium 软依赖」「视角状态机」「正交相机」「精灵永远摆正」「战争可视化」「生物层」，属渲染/模拟范畴，不是界面样式规范，此处只登记路径。）

### 3.2 报告（按主题分组，全部读过源码后再判）

**AUI / HUD 总体**

| 路径 | 一句话结论 | 是否仍然成立 |
| --- | --- | --- |
| `docs/reports/item65-aui-hud-nameplate.md` | 沙盘 HUD 换 AUI、城市名牌改世界空间立体牌 | **成立**：`AuiHud.java` 与 `NameplateRenderer.java` 的分工就是这篇定的 |
| `docs/reports/item117-aui-gui-scale.md` | AUI HUD 要跟随 MC 界面缩放 | **成立**：`AuiHudScale.java:21` 仍在，`hud.css:48-50` 的 `--wb-hud-font` 就是这套的产物 |
| `docs/reports/m4-render-hud.md` | M4 阶段沙盘呈现与 HUD 的初版划分 | **已部分被覆盖**：分层仍在，具体 HUD 已全部换成 AUI 页面 |
| `docs/reports/item262-ui-nits.md` | HUD 细节杂项清单 | **已部分被覆盖**：字号问题被 Item 295 接管（`hud.css:48-50`） |
| `docs/reports/item257-small-viewport.md` | 小视口：城市面板按行定形、事件日志只画整行 | **成立**：`hud.css:295-336` 的日志行规则（明确不用 flex：flex 子项量自然尺寸会拿到 0 折行宽度）与 `EventLogPanel` 的整行绘制 |
| `docs/reports/item258-decision-rows.md` | 默认城市面板补「幸福/科技/等级/疆域」四行 | **字段保留**：四行在 `panel.html` / `selection.html` 的 `row-happiness` / `row-tech` / `row-tier` / `row-territory`；右侧 `#selpanel` 默认折起这些行（见 §1.3） |
| `docs/reports/item298-command-entry-copy.md` | 指挥入口与文案定稿 | **成立**：文案在 `assets/worldbox/lang/*.json` |
| `docs/reports/item296-battle-log-legibility.md` | 战斗与日志可读性（画面侧） | **成立**：`eventlog.html:11` 的两个过滤 chip 与 `.wb-log-*` 系列 |

**上帝面板**

| 路径 | 一句话结论 | 是否仍然成立 |
| --- | --- | --- |
| `docs/reports/worldbox-god-panel-research.md` | 原版「上帝面板」调研（结构与能力分组） | **成立**：`god.html:47-52` 四个分类 tab 与 `GodActionKind` 对得上 |
| `docs/reports/worldbox-god-panel-ui.md` | 上帝面板本体交付（Item 200） | **成立**：`GodPanel.java:552` 建 `god.html` 文档 |
| `docs/reports/worldbox-god-emoji-245.md` | 能力格换高清图标 + 三处显名 + `E` 键详情面板 | **成立**：`god.html:54-66` 的 `<img class="wb-god-ico">` 与 `GodPanel.java:1232` 的 `E` 键 |
| `docs/reports/worldbox-god-aim-299.md` | 上帝能力选中即进入瞄准态 | **成立**：`GodAim.java` |
| `docs/reports/m5-god-tools.md` | M5 神级干预施工 | **已部分被覆盖**：能力集合后来被 Item 245/249 重排 |
| `docs/reports/item249-settings-panel.md` | 上帝面板拆两档：显示设置栏对全员开、上帝段收权限 | **成立**：`GodPanel.java:161-175` 的 `visible` / `godActions` 两个判据 |
| `docs/reports/item295-god-panel-hud-visual-gate.md` | 视觉门禁 V1 修复（上帝面板 + HUD） | **成立**：门禁条目留在 `GATES.md` |
| `docs/reports/worldbox-setup-reset-328.md` | 「清空重来」二次确认 | **成立**：`setup.html` 的 `ui-reset` / `ui-reset-confirm`，`UI_VERSION` 升到 26（`HudResources.java:61`） |

**名牌 / 盟友纹章**

| 路径 | 一句话结论 | 是否仍然成立 |
| --- | --- | --- |
| `docs/reports/item91-nameplate.md` | 城市名牌可读性：牌面放大 + 屏幕空间避让 | **已部分被覆盖**：改用世界空间挂载后由 `NameplateLayout.java` 接管 |
| `docs/reports/nameplate-hd.md` | 名牌文字与图标改高清 | **成立**：`hud.css:54-62` 明确「高清 Twemoji 大图缩着画，不能 pixelated」 |
| `docs/reports/nameplate-shape.md` | 军队牌改胶囊、城市牌保持矩形 | **成立**：`NameplateTextLayout.java` 的牌形分支 |
| `docs/reports/item184-nameplate-original.md` | 城市/军队名牌照原作重做 | **成立**：`NameplateRenderer.java` 现行画法 |
| `docs/reports/resident-nameplate.md` | 居民名牌只给 KING/LEADER 挂，且挂中文名 | **成立**：`NameplateRenderer.java` 的名字取源 |
| `docs/reports/item188-ally-block.md` / `item188-ally-mosaic.md` / `item188-ally-plain.md` | 盟友头像块的三种方案（v3 头像块 / 拼图 / 只留王国色） | **成立（并存）**：三份是同一能力的不同分支证据，现行是「只留王国色」那条（`item188-ally-plain`） |
| `docs/reports/item188-nameplate-avatar-fade.md` | 名牌头像 + 距离淡出 | **成立**：`NameplateRenderer.java:1545/1547` 的 0.227 / 0.4 alpha 就是淡出参数 |
| `docs/reports/item224-ally-crest.md` | 结盟纹章的画面验收 | **成立**：`assets/worldbox/textures/gui/icons/ally.png` |
| `docs/reports/item220-allylist.md` | 名牌上的 `+N` 要能展开看名单 | **成立**：`NameplateRenderer.java` + 展开面板 |
| `docs/reports/alliance-visual-review.md` | 城市联盟图标审查 + 原版联盟表现调研（Item 236） | **成立** |
| `docs/reports/item175-layer-order.md` | 名牌层压到 AUI 面板之下 | **成立**：这决定了名牌与 AUI 的绘制顺序 |

**领土 / 图层 / 像素网格 / 画面风格**

| 路径 | 一句话结论 | 是否仍然成立 |
| --- | --- | --- |
| `docs/reports/item86-territory-display.md` | 领土色 + 边界 + 城市光束，进像素网格 | **成立**：`TerritoryOverlayRenderer.java` / `TerritoryBeam.java` |
| `docs/reports/item166-territory-blocks.md` | 疆域改色块 / 青绿 / 双层边界 / 近景只画线 | **成立** |
| `docs/reports/item166-territory-display-style.md` | 国土显示样式调研（原版对照 + 改法建议） | **成立（作为调研参考）** |
| `docs/reports/item218-map-layers.md` | 地图图层：联盟与战争的独立着色 | **成立**：`MapLayerColors.java`（371 行） |
| `docs/reports/item242-map-layer-entry.md` | 联盟图层入口：`X` 键循环 + HUD 常驻行 + 带联盟名的图例 | **成立**：`MapLayerKeys.java:44`、`MapLayerHud.java:57` |
| `docs/reports/item167-sandbox-pixel-bands.md` | 沙盒像素三档（正交视野 240/400） | **成立**：`MapLayerHud` / `OverlayBudget` 三档 |
| `docs/reports/item297-scale-pixel-consistency.md` | 像素一致性与 FAR 居民点 | **成立** |
| `docs/reports/sandbox-ink-look.md` | 沙盘 Ink 像素风外观 | **成立**：`assets/worldbox/palette/sandbox.json` 是它的调色板数据 |
| `docs/reports/visuals-research.md` | 原版 WorldBox 画面表达调研（2026-12-05） | **成立（对照基准）** |
| `docs/reports/worldbox-original-alignment.md` | 与原版逐项对齐：联盟/附庸/殖民地/野兽/自然灾害 | **成立（对齐清单）** |
| `docs/reports/wb-overlay-audit.md` | HUD 覆盖层尺寸复核 | **成立**：`OverlayBudget.java` + `hud.css:828-845` |
| `docs/reports/wb-overlay-budget-wire.md` | 浮层接覆盖层预算 | **成立**：`--wb-ov-w` / `--wb-ov-h`（`hud.css:839-845`） |
| `docs/reports/item308-colorblind.md` | 色盲辅助线型 | **成立**：符号/线型区分仍在渲染层 |

**设置 / 外交 / 日志 / 终局**

| 路径 | 一句话结论 | 是否仍然成立 |
| --- | --- | --- |
| `docs/reports/game-setup-ui.md` | 对局设置界面本体 | **成立**：`GameSetupScreen.java` + `setup.html` |
| `docs/reports/item122-setup-card-details.md` | 设置卡标题带明细 | **成立**：`wb-card-name` / `wb-card-detail`（`setup.html:24-25`） |
| `docs/reports/item260-setup-screen.md` | 设置界面三修 | **成立（含 `UI_VERSION` 升版的约定）** |
| `docs/reports/setup-simple-mode.md` | 设置界面简易模式 | **成立** |
| `docs/reports/item123-diplomacy-panel.md` | 外交面板 + AI 参谋读信箱代笔 | **成立**：`DiplomacyScreen.java` + `diplomacy.html` |
| `docs/reports/item174-diplomacy-key.md` | 外交面板 `B` 键 | **成立**：`DiplomacyKeys.java:39` |
| `docs/reports/item177-diplomacy-panel-fit.md` | 外交面板被裁：宽度自适应 + 框判据 | **成立**：`--wb-diplo-top` / `--wb-diplo-h`（`hud.css:900-910`） |
| `docs/reports/item246-diplo-wrap.md` | 联盟行折行：折宽改成布局算一次的稳定基准 | **成立**：`.wb-diplo-row` / `.wb-diplo-text`（`hud.css:948/965`） |
| `docs/reports/item259-diplo-picker.md` | 目标选编号、事项格点选、反提案带附言、威胁信三键语义 | **成立**：`diplomacy.html` 的 `wb-diplo-targets` / `wb-diplo-kinds` |
| `docs/reports/diplomacy-research.md` | 原版外交面板调研 | **成立（对照基准）** |
| `docs/reports/item137-log-center.md` | 事件日志面板水平居中 | **已部分被覆盖**：改锚到左上 `#panel` 下面（`hud.css:235-245`） |
| `docs/reports/eventlog-anchor.md` | 事件日志换到城市信息下面 | **成立**：`hud.css:235-245` 注释与 `top: calc(54px + var(--wb-ov-h, 106px))` |
| `docs/reports/item144-eventlog-rebuild.md` | hud 关掉后事件日志每 tick 重建 | **成立**：`EventLogPanel.java:124-150` |
| `docs/reports/item138-word-break.md` | 确认框提示按词换行 | **成立**：`place.html` + `.wb-place .wb-hint`（`hud.css:368`） |
| `docs/reports/item304-ending-achievements-ui.md` | 终局结算与成就 UI | **成立**：`ending.html` + `ending.css` + `AchievementToast` |

**云截图/验收方法（改版时直接复用）**

| 路径 | 一句话结论 | 是否仍然成立 |
| --- | --- | --- |
| `docs/reports/ui-cloud-shots.md` | 云端界面截图跑通记录 | **成立**：`.github/workflows/visual.yml` 仍在 |
| `docs/reports/visual-spike-cloud-runner.md` | 云端跑分与判据常量来源 | **成立**：`GATES.md` G258 引用它 |
| `docs/debug_md/sandbox_debug.md` | 沙盘视图与控制的调试手册 | **成立**：报告里 `mcadb` / `/api/input/tap` / `/api/screen/ui` 的入口都可复现 |

## 4. 可复用资产

### 4.1 字体

- 项目**不带任何字体文件**（`find` 无 `.ttf` / `.otf`）。全部走系统字体：`hud.css:47-48` `font-family: "Microsoft YaHei", "PingFang SC", sans-serif;`。
- 唯一字号入口是 `--wb-hud-font`（§2.2）；`body.wb-body` 的 `font-size` 在 `hud.css:50`，`line-height: 1.22` 在 `hud.css:51`。
- 世界层（名牌）不用 CSS 字体，走 MC 的 `Font` 与自绘布局（`NameplateTextLayout.java`，979 行）。

### 4.2 图标 / 精灵

| 资产 | 位置 | 用途 |
| --- | --- | --- |
| 28 个图标 PNG + 各自 `.mcmeta`（共 56 个文件） | `assets/worldbox/textures/gui/icons/` | 状态条 chip 与上帝面板能力格。名字清单在 `HudResources.java:93-99`：`day, speed, city, army, clock, population, food, happiness, tech, tier, walls, territory, troops, target, crown, ally` + 12 个 `god-*` |
| 3 个精灵 PNG + `.mcmeta` | `assets/worldbox/textures/sprites/{castle,house,tree}.png` | 远景建筑与树（ADR 0010） |
| 图标在页面里的引用方式 | `god.html:54-66` `<img class="wb-god-ico" src="/worldbox/icons/god-*.png">` | 直接写 URL 路径，由 AUI 资源根解析 |
| 图标渲染尺寸 | `.wb-ico` `hud.css:54`（`width/height: 10px`）、`.wb-god-ico` `hud.css:1067` 一带 | 10px 是状态条行高基准 |

### 4.3 贴图 / 调色板数据

| 资产 | 位置 | 用途 |
| --- | --- | --- |
| Ink 调色板 | `assets/worldbox/palette/sandbox.json` | 沙盘像素风的色阶与 tone 参数（来源、许可、字节序说明都在 `_comment` 里） |
| 种族档案 | `worldbox/races/{human,zombie,skeleton,pillager}.json` | `RaceProfiles.java:19` 运行时读；解包清单 `HudResources.java:97` |
| 文案 | `assets/worldbox/lang/{zh_cn,en_us}.json` | 页面里 `<translation>worldbox.*</translation>` 直接取（`achievements.html:17` 等） |

### 4.4 AUI 组件与页面生命周期约定（可直接复用的骨架）

| 组件 / 约定 | file:line | 用途 |
| --- | --- | --- |
| 平面文档创建 | `Document.create(PATH)`：`AuiHud.java:156`、`SelectionPanel.java:124`、`EventLogPanel.java:228`、`GodPanel.java:552`、`MapLayerHud.java:105`、`EndingPanel.java:160`、`AchievementListPanel.java:192`、`AchievementToast.java:157`、`PlacementConfirmHud.java:256` | 全部 HUD 页面统一的建文档方式（非 persistent） |
| 拆文档 | `ApricityUI.removeDocument(PATH)`：`AuiHud.java:133-134`、`GodPanel.java:520`、`SelectionPanel.java:106`、`EventLogPanel.java:193`、`MapLayerHud.java:87`、`EndingPanel.java:126`、`AchievementListPanel.java:171`、`AchievementToast.java:124`、`PlacementConfirmHud.java:149` | 离开沙盘 / 关 HUD 时统一拆 |
| `isActive()` 复查 | `GodPanel.java:149-152` 注释 + `attached` 字段 | item 144 的教训：文档被拆后引用仍可能非 null，只认 `isActive` 会拿裸文档继续排版 |
| 全屏界面基类 | `DiplomacyScreen.java:51`、`GameSetupScreen.java:39` 都是 `extends ApricityScreen`，文档走 `getLinkedDocument()`（`DiplomacyScreen.java:201`、`GameSetupScreen.java:94`） | 全屏两页与 HUD 页面对文档的所有权不同 |
| 事件委托 | `doc.body.addEventListener("click", this::onClick)`：`DiplomacyScreen.java:296`、`GameSetupScreen.java:125`；`keydown`：`GameSetupScreen.java:127` | 面板只有 body 一层监听，靠 id 分派 |
| id → 动作表 | `DiplomacyScreen.java:358` | 「人点」与「注入 tap」走同一条路，可测试性入口 |
| 点击注入桥 | `AiscaffoldBridge.java:44`（`click(guiX, guiY, button)` 接口）、`AiscaffoldBridge.java:73` | 云端 `/api/input/tap` 从这里进 |
| 覆盖层预算 | `OverlayBudget.java`（446 行）、写变量 `AuiHud.applyOverlayBudget`（`hud.css:237` 注释指向） | 三块浮层的宽高统一预算 |
| 屏幕类桥 | `PlacementInjectHook.java:79-105` | 放置确认的注入入口 |

### 4.5 可复用 CSS class 与工具类

| 类 | file:line | 用途 |
| --- | --- | --- |
| `.wb-panel` | `hud.css:117` / `hud.css:135` | 面板底（合并选择器写了两处） |
| `.wb-title` | `hud.css:148` | 标题 |
| `.wb-hint` | `hud.css:159` | 提示行 |
| `.wb-row` / `.wb-key` / `.wb-val` | `hud.css:194` / `203` / `213` | 键值行 |
| `.wb-btn` / `.wb-btn-ok` / `.wb-btn-mini` / `.wb-btn-on` / `.wb-btn-off` | `hud.css:389` / `666` / `526` / `996` / `746` | 按钮四态（mini 22px 的折行说明在 `hud.css:401`） |
| `.wb-card` / `.wb-card-name` / `.wb-card-detail` | `hud.css:684` | 设置卡片 |
| `.wb-chip` | `hud.css:86` | 状态条 chip |
| `.wb-ico` | `hud.css:54` | 10px 图标 |
| `.wb-hidden` | 全文件 | 显隐开关 |
| `.wb-log-*` | `hud.css:242-337` | 日志面板整套（title / title-text / more / row / day / text / new） |
| `.wb-setup-*` | `hud.css:423-780` | 设置页整套（stats / stat / divider / actions / head / status / preset / adv-toggle） |
| `.wb-diplo-*` | `hud.css:903-1046` | 外交页整套（cols / col / row / text / targets / kinds / #ui-send） |
| `.wb-god-*` | `hud.css:1048-1340` | 上帝面板整套（settings / cats / grid / cell / ico / legend / btn） |
| `.wb-place-*` | `hud.css:338-422` | 放置确认框 |
| `.wb-ach*` / `.wb-end*` | `hud.css` 尾段 + `ending.css` | 成就与终局 |

## 5. 盘点时的配色实测（脚本输出）

脚本：`python scripts/ui-inventory/color_inventory.py --top 30`
扫描范围：`src/main/resources/worldbox/pages/hud`（CSS/HTML）+ `src/main/java/com/yumo233/worldbox/client` + `src/main/java/com/yumo233/worldbox/god`。

```
==============================================================================
worldbox AUI 取色统计（脚本输出，勿手改）
==============================================================================
扫描范围：
  CSS/HTML : src/main/resources/worldbox/pages/hud
  Java     : src/main/java/com/yumo233/worldbox/client
  Java     : src/main/java/com/yumo233/worldbox/god

颜色引用总次数          : 307
不同颜色值（去重后）    : 113

-- 出现次数前 30 名（全量合并） --
#    颜色值                        次数  分类
1    white                      54  其它
2    #ffd24a                    23  其它,文字,背景,边框/强调
3    #9fb0c4                    21  文字
4    rgba(255,255,255,1.0)      16  Java 绘制
5    rgba(255,255,255,0.0)       9  Java 绘制
6    rgba(0,0,0,0.45)            8  阴影/强调
7    #e8eef7                     7  文字
8    rgba(255,255,255,0.14)      6  背景,边框/强调
9    rgba(0,0,0,1.0)             6  Java 绘制
10   #eef3fa                     5  文字
11   rgba(9,12,20,0.8)           4  背景
12   rgba(255,255,255,0.18)      4  边框/强调
13   rgba(255,255,255,0.3)       4  文字,边框/强调
14   rgba(0,0,0,0.55)            4  边框/强调,阴影/强调
15   #ffffff                     4  文字
16   rgba(0,0,0,0.565)           4  Java 绘制
17   #ff7777                     3  文字
18   rgba(70,70,70,0.9)          3  背景
19   rgba(9,12,20,0.92)          3  背景
20   rgba(24,30,42,0.9)          3  背景
21   rgba(31,111,235,1.0)        3  Java 绘制
22   transparent                 2  背景
23   rgba(9,12,20,0.86)          2  背景
24   rgba(255,210,74,0.45)       2  边框/强调
25   rgba(0,0,0,0.5)             2  阴影/强调
26   #0a0f18                     2  文字
27   #6b7785                     2  文字
28   rgba(0,0,0,0.4)             2  Java 绘制,阴影/强调
29   rgba(255,210,74,0.18)       2  背景
30   rgba(0,140,60,0.9)          2  背景
```

各分类汇总（同一次运行输出）：

```
-- 分类「背景」：共 45 次引用 / 28 个不同颜色 --
-- 分类「文字」：共 90 次引用 / 32 个不同颜色 --
-- 分类「边框/强调」：共 26 次引用 / 14 个不同颜色 --
-- 分类「阴影/强调」：共 14 次引用 / 4 个不同颜色 --
-- 分类「Java 绘制」：共 77 次引用 / 42 个不同颜色 --
-- 分类「其它」：共 55 次引用 / 2 个不同颜色 --
-- 近黑深底家族（RGB 合计 <= 96，alpha 合并后按引用次数排）：54 次 / 8 个基色 --
```

### 5.1 背景用的颜色

实测前几名：`rgba(9,12,20,0.8)` 4 次、`rgba(70,70,70,0.9)` 3 次、`rgba(9,12,20,0.92)` 3 次、`rgba(24,30,42,0.9)` 3 次、`transparent` 2 次、`rgba(9,12,20,0.86)` 2 次、`rgba(255,210,74,0.18)` 2 次、`rgba(0,140,60,0.9)` 2 次。合计 **45 次引用 / 28 个不同值**——即背景色 45 处写法里只有 28 个能对上号，其余是各自微调的 alpha。

### 5.2 文字用的颜色

`white` 54 次（占全部引用的六分之一，是最大宗）、`#9fb0c4` 21 次（次要信息灰蓝）、`#e8eef7` 7 次（`body.wb-body` 主色，`hud.css:47`）、`#eef3fa` 5 次、`#ffffff` 4 次、`#ff7777` 3 次（失败/警告）、`#0a0f18` 2 次（深色字）、`#6b7785` 2 次。合计 **90 次引用 / 32 个不同值**。

### 5.3 强调 / 边框 / 阴影

`#ffd24a` 23 次（金色强调，同时出现在文字、背景、边框三类）、`rgba(255,255,255,0.14/0.18/0.3)` 分别 6/4/4 次（白色描边三档）、`rgba(0,0,0,0.45/0.55/0.5/0.4)` 共 16 次（内阴影四档）、`rgba(255,210,74,0.45)` 2 次。边框/强调合计 26 次/14 值，阴影 14 次/4 值。

### 5.4 字面色统计与样式 token

上面的 113 个不同颜色值是盘点时的字面量统计，不代表当前样式只用字面色。收纳条引用 surface / text token，固定钮焦点环引用 `--wb-focus-ring`（`hud.css:482-505`、`:1374-1378`；见 §2.2）。

## 6. 可操作性底线清单（改版不能丢、不能变小、不能被遮挡）

### 6.1 全局热键（改版必须保留同样的键与同样的触发条件）

| 键 | 作用 | file:line |
| --- | --- | --- |
| `B` | 开/关外交面板（关闭走 `Esc`） | `DiplomacyKeys.java:39`、`DiplomacyKeys.java:48`、`DiplomacyKeys.java:62` |
| `J` | 开对局设置 | `GameSetupKeys.java:40` |
| `X` | 循环地图图层 | `MapLayerKeys.java:44`、`MapLayerKeys.java:53`、`MapLayerKeys.java:67`（界面开着时行为不同） |
| `E` | 近景段开/关上帝能力详情面板 | `GodPanel.java:1232` |
| `G` | 上帝面板 / 快捷栏相关 | `SandboxInputHandler.java:184`、`SandboxInputHandler.java:193` |
| `1`–`8` | 上帝快捷栏选格 | `SandboxInputHandler.java:233`、`SandboxInputHandler.java:578` |
| `P` | 有上帝权限、未开其他界面且处于完整面板时，展开并聚焦固定钮；再按一次移除焦点 | `SandboxInputHandler.java:241-244` |
| `Enter` / 小键盘 `Enter` / 空格 | 固定钮有焦点时切换固定 | `SandboxInputHandler.java:245-248` |
| `Esc` | 关闭全屏界面（`ApricityScreen` 体系） | `DiplomacyKeys.java:62` 注释 |
| `H` | 顶栏焦点轮转：城市 → 军队 → 提示 → 清焦点；有打开的界面或其他 AUI 文档持有焦点时不触发 | `AuiHud.java:1156-1186` |

### 6.2 点击目标（每个都是被玩家/脚本点到的 id）

| 界面 | 可点 id | file:line |
| --- | --- | --- |
| 上帝面板 显示设置 | `god-layer-kingdom` / `god-layer-alliance` / `god-layer-war` / `god-toggle-hud` / `god-toggle-labels` / `god-collapse` | `god.html:35-44` |
| 上帝面板 固定 | `god-pin`（`god-strip` 是悬停目标，不接收点击） | `god.html:37-38` / `:128-132`、`hud.css:482-505` |
| 上帝面板 分类 | `god-cat-terrain` / `god-cat-civ` / `god-cat-disaster` / `god-cat-view` | `god.html:48-51` |
| 上帝面板 能力格 | `god-cell-*`（每格含 `god-cell-*-ico` 图标） | `god.html:54-66` |
| 设置 | `ui-start`、`preset-<key>-<value>`、`ui-reset`、`ui-reset-confirm`、`ui-adv-toggle` | `setup.html:17`、`:28-30`、`:40-42`、`:52-55`、`:64-67` |
| 外交 | `inbox-accept-N` / `inbox-reject-N` / `inbox-counter-N`（N=0..6）、`vassal-request`、`vassal-free-0..2`、`#ui-send`、目标项、事项格 | `diplomacy.html:57-99`、`:32`、`:36-44`、`hud.css:1011` |
| HUD 控制条 / 倍速芯片 | `chip-speed`（循环下一档）、`ctl-speed-toggle`（展开 / 收起）、`ctl-speed-0/1/2/4/8`（展开后直选）、`ctl-year` | `status.html:19`、`:43-51` |
| 事件日志 过滤 | `chip-war`、`chip-mine`（点一下只留这一类，状态挂 `wb-on`） | `eventlog.html:11` |
| 事件日志「+N」展开 | `log-more`（至少 24×24，不在 `log-handle` 拖动把手内） | `eventlog.html:12-13`、`hud.css:412-422` |
| 放置确认 | `place-confirm`、`place-cancel` | `place.html:17-18` |
| 右侧详情「+N」展开 / 「收起」（命中区 ≥24×24，先于拖动把手判定） | `sel-more-city` / `sel-more-army` | `panel.html:20-21`、`hud.css:1780-1799`、`SandboxInputHandler.java:105-106` |
| 选中文档监听 | body 一级 `click` 分派 | `DiplomacyScreen.java:296/301/358`、`GameSetupScreen.java:125/132` |

### 6.3 滚轮

- 城市面板（`#panel` / `#selpanel`）滚轮：`SelectionPanel.scrollWheel(guiX, guiY, delta)` `SelectionPanel.java:487`；调用点在相机控制器 `SandboxCameraController.java:140`——**滚轮先给面板，面板不吃才给相机**，改版时这个顺序不能破。
- 外交面板滚动由视口预算 `--wb-diplo-h` 限高（`hud.css:910`），超出的内容靠面板内滚动，改版要保留可滚区域。

### 6.4 拖拽

| 拖拽 | 作用 | file:line |
| --- | --- | --- |
| 左键拖画面（俯瞰段） | 平移视角 | `SandboxInputHandler.java:68`（`dragging`）、`:290-298`（`dragTo`）、`:331-373`（按下/松开） |
| 右键拖动平移 | ADR 0021 定的第二套平移 | `SandboxInputHandler.java:512` `SandboxDragButtons.panButton(pressed)` |
| 脚本模拟拖拽 | `/worldbox view drag gesture` | `SandboxInputHandler.java:484-512` |
| 鼠标交接 | 俯瞰段脱离鼠标 / 近景段交还原版 | `docs/reports/item146-mouse-handoff.md`（行为在 `SandboxInputHandler` 与 `GuiMixin`） |

### 6.5 翻页 / 分页

- 事件日志：固定 12 个槽位 `row-0..11`，默认最多显示 4 条；点 `log-more`（`+N`）按实测行高向下加高面板，位置不动，最多显示 12 条。候选不足或视口高度不够时仍只画装得下的整行（`EventLogFold.java:13-25`、`EventLogPanel.java:906-939`）。展开时把 `rows=12` 和高度写入 `eventlog-pos.txt`；重开客户端时，只要保存的高度仍适合视口，就直接恢复，不按 11px 行高重新吸附（`EventLogPanel.java:1120-1127`、`:1248-1282`）。
- 事件日志新事件高亮 1.5 秒：`.wb-log-new` `hud.css:312`（Java 每 tick 挂/摘这个类，不靠 CSS 动画）。
- 外交收件箱：固定 7 行（`inbox-*-0..6`，`diplomacy.html:57-99`）。
- 上帝快捷栏：9 格（`GodPanel.java:127` 的 `slotIds` 注释「快捷栏 9 格上各是哪一种能力」），数字键选格。

### 6.6 输入框 / 文本输入

- 现状：AUI 页面里**没有 `<input>` 文本输入元素**，顶栏也通过 body 级 `keydown` 处理 `H` 键焦点轮转（`AuiHud.java:1139-1149`），不接收文本输入；外交面板的「反提案附言」「威胁信」走的是按钮点选 + 服务器回话，不是输入框（`DiplomacyScreen.java:358` 的动作表）。
- 改版若新增输入框，注意 `ApricityUI` 的既有坑收录在 `docs/debug_md/`：清空输入框要把光标归零、回车要在页面里挂 `keydown`（见 `docs/debug_md/INDEX.md` 的界面坑条目）。

### 6.7 遮挡与命中框（改了就会点不到）

| 约束 | file:line |
| --- | --- |
| 状态条宽 22px、`pointer-events: none`，只有内部 chip 可点 | `hud.css:66-80` |
| 三块浮层共用覆盖层预算，宽高由 `--wb-ov-w` / `--wb-ov-h` 下发，改硬尺寸会互相压 | `hud.css:837-845`、`hud.css:828` 注释 |
| `#panel` 顶边 26px、底边 = 26 + 档位高，专门留给事件日志，两者不能重叠 | `hud.css:112-117`、`hud.css:245` |
| 命中框与注入桥跟文档同生命周期：文档拆了必须清 `CONTROL_BOXES`，否则关 HUD 后原位还吃世界点击 | `AuiHud.java:121-122` |
| 名牌层压在 AUI 面板之下（不可盖住面板的点击区） | `docs/reports/item175-layer-order.md` |
| 小视口：状态条 6 chip 一行放不下时各自收窄，不许挤出视口 | `hud.css:70-80` |

## 7. 本次未覆盖的部分（明确留白）

- 未起客户端、未拍图：所有观感结论只到「代码里写了什么」，没有像素级证据。
- `NameplateRenderer`（2359 行）、`NameplateTextLayout`（979 行）只登记了配色与牌形入口，没有逐函数盘点。
- `docs/reports/` 共 164 份 md，本节只收了与 UI / 配色 / HUD / 名牌 / 像素网格 / 设计判定相关的那批；纯模拟、AI、性能类报告未列。
