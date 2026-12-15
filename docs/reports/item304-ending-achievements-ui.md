# Item 304 终局结算与成就 UI

## 结论

沙盘里的终局结算与成就提示做出来了：对局到「结束」或截图夹具在跑时，三块 AUI 页面上屏 —— 结算面板（居中一栏）、成就列表（右栏）、成就提示（屏幕中线偏下）。没有结算数据时走空态（面板解释「数据待接入」，不是报错）；结算字段本身归机制侧 Item 302，本 Item 只做界面与渲染路径。

## 交付物

- 界面：`EndingPanel` / `AchievementListPanel` / `AchievementToast`（AUI 页 `worldbox/pages/hud/ending.html` / `achievements.html` / `ach-toast.html`，样式自建 `ending.css`，不并进 hud.css）。
- 数据契约：`EndingData`（字段照契约原样，一个不改）、`AchievementInfo` / `AchievementCatalog`（5 项固定名册，名册外的 id 不显示）。
- 状态存取：`EndingClientState`（结算数据的唯一读取点，也是 302 接入的唯一注入缝 `accept`）。
- 纯逻辑（单测覆盖）：`EndingRows`（积分榜按 rank 稳定排序、8 行上限；年表按天升序、50 条上限）。
- 命令：`EndingCommands`（`/worldbox ending ...` 与 `/worldbox achievements ...`，客户端命令，见下）。
- 总闸：`EndingHud.tick()`，在 `SandboxHud.onClientTick` 末尾加一行驱动三个页面；成就提示的出队也在这里（新解锁押一条，首帧只建基线不弹）。

## 命令（客户端，沙盘内）

```
/worldbox ending status|probe      # 打三块读数 + 结算数据（日志搜「终局结算探针」）
/worldbox ending empty             # 清数据回空态
/worldbox ending preview last_polity|time_up|empty|clear   # 截图夹具（302 接入后删）
/worldbox achievements status|on|off|toggle|auto
/worldbox achievements demo|demo off   # 塞 2 项已达成的夹具（302 接入后删）
/worldbox achievements toast <id>      # 强制弹一条提示（寿命 / 淡出验证）
```

## 读数口径（门禁只认这些）

`/worldbox ending probe` 在客户端日志打 5 行，每行都是「从 DOM 回读」的真值：

- `终局结算 来源=AUI 根rect=(x,y,w,h) 视口=WxH 模式=LAST_POLITY|TIME_UP|- 预览=是|否 空态=是|否 胜者=[..] 对手=[..] 天数=[..] 积分行=N 年表行=N 文案=[..] 成就=[id=已达成|未达成...]`
- `成就列表 来源=AUI 根rect=(..) 视口=.. 已达成=N/M 行=[名/状态/置灰|...]`（5 行，未达成挂 `wb-ach-locked`）
- `成就提示 来源=AUI 根rect=(..) 条数=N 文字=[..]`
- `结算数据={无|kind} 预览=.. 成就=[...]`（夹具进的是同一条渲染路径，不是特判）

云端门禁 `ci/visual/scenario/worldbox/item304-ending-gate.sh` 调 `tools/item304_ending_gate.py`，只认读数里的 `verdict=`：三块的显隐、五种形态（无数据不画 / 末国 / 时限 / 空态 / 成就列表 / 提示弹出）、两档逻辑视口（854×480、640×360）下装不装得下、居中栏与右栏不重叠、提示 6 秒后消失。截图只按「文件在且非空」核，图不回看。

## 验证

- 单测：`Item304EndingTest`（排序截断、名册、淡出配色端点值、状态存取、preview 不吞真数据）。本机不跑 JVM，走 `./gradlew test`。
- 云端：`gh workflow run visual.yml -f scene=worldbox/item304-ending -f gate_script=ci/visual/scenario/worldbox/item304-ending-gate.sh`（prep_script 用默认 `prep-yumoai.sh`）。两档各拍 7 帧（clear / last / time / empty / ach / toast / expired），`expired` 只校验读数不存图。

### 云端实测（run 49471203897，commit 010cdbf2）

```
结论：56 条通过、0 条失败（verdict=GREEN）
verdict=GREEN
```

两档逻辑视口全绿：01 档 854×480（物理同尺寸，guiScale 1），02 档 1280×720 物理 + guiScale 2 → 逻辑 640×360。读数原文节选：

```
[有] 01：提示没压在结算面板上（提示 y=435.0 >= 面板底 304.0）
[有] 02：提示没压在结算面板上（提示 y=315.0 >= 面板底 304.0）
成就提示 来源=AUI 根rect=(210.0,315.0,220.0,19.0) 条数=1 文字=[成就达成：大城]
```

截图落在云端 artifact 里（`ci-visual-out/worldbox/item304-ending/shots/`，12 张：`01-|02-` × `clear/last/time/empty/ach/toast`）。

修门禁前有两处真缺陷，记在这里省得下次重犯：

- **空行占高度**：`.wb-hidden` 和 `.wb-ach-toast-row` 的 `display:flex` 同特异性，谁在后面谁赢，靠样式表排序不可靠（把 `.wb-hidden` 挪到文件末尾也没用）。正解是 Java 给空行写内联 `display:none`——AUI 的内联样式优先级稳定。症状：提示框凭空高出 2~3 行（854×480 下根高 60.9px）。
- **底部没给提示留带子**：`.wb-end` 的 `max-height` 收到 256（`48+256=304`）、`.wb-ach-toast` 的 `bottom` 收到 26，提示（一行 19px）落在面板下方、热键条上方，640×360 档不再压面板。

## 已知缺口

- 结算字段未接入：真实数据要等 Item 302 从服务端推，注入缝是 `EndingClientState.accept(EndingData, List<AchievementInfo>)`。接入后删 `EndingFixture` 与 `preview` / `demo` / `toast` 三个调试子命令。
- `GATES.md` 在本仓库不存在（项目 CLAUDE.md 的「GATES.md 为准」一条过时）；本 Item 的门禁以场景脚本 + `tools/item304_ending_gate.py` 为准，未登记新编号。
- `ending.css` 的字体栈与字号按 AUI 1.3.2 可用项写的，本机观感（居中 / 配色 / 字号）未过目，只有云端结构判据。
- 提示叠到 2~3 条时（`CommandReceiptLines.MAX_VISIBLE = 3`）只剩 20px 余量：640×360 档 3 条 57px 会同结算面板重叠。门禁只验单条，属已知小屏限制。
