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
- 云端：`gh workflow run visual.yml -f scene=worldbox/item304-ending -f gate_script=ci/visual/scenario/worldbox/item304-ending-gate.sh`（prep_script 用默认 `prep-yumoai.sh`）。两档各拍 7 帧（clear / last / time / empty / ach / toast / expired）。

## 已知缺口

- 结算字段未接入：真实数据要等 Item 302 从服务端推，注入缝是 `EndingClientState.accept(EndingData, List<AchievementInfo>)`。接入后删 `EndingFixture` 与 `preview` / `demo` / `toast` 三个调试子命令。
- `GATES.md` 在本仓库不存在（项目 CLAUDE.md 的「GATES.md 为准」一条过时）；本 Item 的门禁以场景脚本 + `tools/item304_ending_gate.py` 为准，未登记新编号。
- `ending.css` 的字体栈与字号按 AUI 1.3.2 可用项写的，本机观感（居中 / 配色 / 字号）未过目，只有云端结构判据。
