# 放置确认框观感修复 + 云端重拍三连（工单 worldbox-place-confirm-fix）

交付日期：2026-12-09。分支 `YuMo-233/place-confirm-fix`（基于 `origin/master` 9b25738，**未合并**）。
三处缺陷各修一处、重拍三连一张不缺，门禁 G-PCF-01..06 全绿，云端 run 48184814407 全 PASS。

## 一句话

确认框从「一行塞三条说明、把名牌整块压住、把引擎提示压没」改成「底框 CSS 定死宽、文字在里面折行、被名牌挡住时整体上移让位」，引擎提示被钉到左下角空带并带不透明底。

## 改动清单（12 文件，1198 insertions / 10 deletions）

| 文件 | 改动 | 对应缺陷 |
|---|---|---|
| `src/main/resources/worldbox/pages/hud/place.html` | 提示行拆成 `#place-hint`（落点一行）与 `#place-tip`（操作说明一行） | A |
| `src/main/resources/worldbox/pages/hud/hud.css` | 两行提示 `white-space:normal; word-break:break-all; overflow-wrap:break-word`（换行）；底框宽度由 CSS 定死 | A |
| `client/setup/PlacementConfirmHud.java` | 每 tick 用 `PlacementHudLayout` 重算底框宽与让位量，写进 inline 样式（AUI 会静默跳过 calc/min/max 的 max-width，所以一律写裸长度 px）；按钮命中矩形随让位量平移 | A/B |
| `client/setup/PlacementHudLayout.java`（新） | 纯算术：宽度上限、文字折行、名牌让位（收敛限防震荡）、矩形相交 | A/B |
| `client/setup/PlacementOverlay.java`（AUI 缺席兜底） | 同口径：整块宽度、文字折行、与名牌相交时一起让位，兜底按钮命中读同一套位移 | A/B |
| `client/ui/EngineHintGuard.java`（新） | 客户端每 tick 把 yumoai 的 `#ya-hud-hint` 钉进 inline 样式（fixed 左下、宽 min(320,视口宽−16)、不透明底、两行） | C |
| `client/ui/EngineHintLayout.java`（新） | 纯算术：提示框矩形随 GUI 视口/面板矩形收 | C |
| `client/ui/AuiHud.java` | 探针加 place / yumoai HUD 文档矩形（`RECT-BEGIN` 输出，G-PCF-03/04/05 的取数口） | 门禁 |
| `client/ui/{AuiHudScale,OverlayBudget,OverlayBudgetMatrix}.java` | 仅随 rebase 带入 master 的 overlay-budget 线，本工单一行未改 | — |
| `ci/visual/scenario/worldbox/place-confirm-look.sh` | 云端场景：settle 造城 + 落点钉死 + 俯视机位 + 三张取图 | D/门禁 |
| `ci/visual/scenario/worldbox/place-look-gate.sh` | 断言汇总口 | 门禁 |
| `client/setup/{PlacementHudLayoutTest,PlacementConfirmHudAuiSwitchTest}`、`client/ui/EngineHintLayoutTest` | 单测 20 条（见下） | 门禁 |

## A. 确认框文字不溢出（首选：拆行 + 换行）

- 页面：`#place-hint` = 「落点 (x, z)：点「确定」在这里建部落」，`#place-tip` = 「左键别处 = 挪预览 · 右键 / ESC = 取消」，两元素同属 `.wb-place` 列向 flex。
- CSS：两行提示 `white-space:normal; word-break:break-all; overflow-wrap:break-word`。**偏离一处**：AUI 1.3.2 的 `CssString.normalizeWordBreak` 只认 `normal/break-all/keep-any` 之外的实际枚举，`break-word` 会被规范成 `normal`、`overflow-wrap` 不在属性表，所以按 `break-all` 落（CJK/数字/拉丁都能断），同时写 `overflow-wrap` 兼容其它引擎；报告里记这处偏离。
- 底框宽度由 CSS 定死：`hud.css` 里 `.wb-place` 的 `width` 写死 220px、`.wb-place .wb-hint` 的 `max-width` 写死 208px（裸长度）；窄视口下 `PlacementHudLayout.panelWidth(guiWidth) = min(220, 视口宽−16)` 由 `PlacementConfirmHud` 每 tick 覆写进 inline 的裸长度 px（AUI 对 `calc()/min()/clamp()` 的 max-width 静默跳过夹紧，实测坑见 `hud.css` 文件头注释）。
- 兜底（无 AUI）`PlacementOverlay` 同口径：整块宽度同上限、提示文字折行（空格另算，长中文与长数字都能断），行高 11px、上限 9 行防溢出。

## B. 确认框不盖名牌（首选：确认框让位）

- `PlacementHudLayout.resolveBottom(width, height, panelWidth, panelHeight, plateBoxes, baseBottom)`：拿 `NameplateOverlay.published()` 的名牌屏幕矩形与候选底框矩形求交；**不相交就保持基准位（bottom=52，与改前一致）**，相交才整体上移/下移取更近一侧，夹进 `[4, vh−h−4]`，±12px 收敛限防震荡。
- `PlacementConfirmHud` 每 tick 调用，位移量写进 inline `bottom`、按钮命中矩形用 `AuiSwitch.setFallbackShift` 随动（命中点与画面一致）。
- 兜底路径同步让位，兜底按钮命中矩形用同一位移。
- 次选（名牌不画/降透明）没采用：名牌要让玩家认出自己在哪座城旁边，隐藏它等于把确认框的可读性也丢了。
- 实测（run 48184814407）：确认框默认 top=139、名牌云起城 rect=(165.0, 154.3, 97.0, 26.2)，确认框让位后 top=101（上移 38px），与名牌相交=0，横向不动。

## C. 引擎提示不压面板、不被切

- `EngineHintGuard`（客户端每 tick）只对 `SandboxDimension.isSandbox` 生效，取 `Document.get(YumoAiUi.HUD_PATH)` 的 `#ya-hud-hint`，写 inline：`position:fixed; left:4px; bottom:4px; width=hintWidth(guiWidth)px; box-sizing:border-box; white-space:normal; word-break:break-all; overflow:hidden; text-overflow:clip; background:#0e1013; border-top:1px solid #2a3340; padding:1px 3px`。
- `EngineHintLayout.hintBox(guiWidth, guiHeight)`：宽 = min(320, 视口宽−16)、高 = min(24, 视口高−8)，落左下角空带（沙盘里原版快捷栏隐藏，底角是空的）。
- yumoai 每 tick 只 `setTextContent`、不写 hint 样式，inline 不会被冲；**只碰 hint 自己**，不动 `#ya-hud-panel`/`#ya-hud-log`，不动 `hud.css` 的 `#eventlog`/`#selpanel`/`#panel`，不碰 `OverlayBudget.java`（item 160 的）。
- 实测：`#ya-hud-hint=(4.0,222.0,320.0,14.0)`，宽 320 ≤ 411、右缘 324 ≤ 427、与 `#panel`/`#selpanel` 不相交，不透明底不再半透明压字。

## D. 重拍放置三连（云端，run 48184814407）

场景 `ci/visual/scenario/worldbox/place-confirm-look.sh`：进沙盘 → 手动开局暂停 → 点候选格挑地形后 `settle` 造「云起城」→ 落点钉死（离中心 50 格、离城 130 格）→ 俯视机位（城的牌投到确认框那条横带）→ 出确认框取数拍图 → tap 确定 → 拍确认后 → 新城近景拍图。

- 云端 artifact 三张（854×480，nonblack=1.0000）：
  1. 确认框：`shots/place-look-confirm.png`（unique=10934, brightness=78.58）
  2. 点确定后：`shots/place-look-confirmed.png`（unique=8327, brightness=74.08，城数 1→2、部落数 1→2）
  3. 近景新部落：`shots/place-look-house.png`（unique=20177, brightness=77.85）
- 本机回看拷贝（gitignore、不入仓）：`docs/debug_shots/place-confirm-fix-20261209/{place-look-confirm.png, place-look-confirmed.png, place-look-house.png}`。

## 门禁复跑

| 门禁 | 命令 | 结果 |
|---|---|---|
| G-PCF-01 | `./gradlew build` | `BUILD SUCCESSFUL in 29s` |
| G-PCF-02 | `./gradlew test --rerun-tasks` | 80 个 XML、tests=545 failures=0 errors=0 skipped=0（改动前基线 505） |
| G-PCF-03 | 云端 `#place`/`#place-hint` 矩形 + `PlacementHudLayoutTest`（9 条） | 底框 220.0 ≤ 411.0；提示 208.0 ≤ 216.0；左右下缘均在框内 |
| G-PCF-04 | 云端名牌矩形 + `PlacementHudLayoutTest` 让位 4 条 | 2 块名牌与确认框相交=0；确认框因让位 top=139→101 |
| G-PCF-05 | 云端 `#ya-hud-hint` + `EngineHintLayoutTest`（5 条） | 320.0 ≤ 411.0；右缘 324 ≤ 427；与 `#panel`/`#selpanel` 不相交 |
| G-PCF-06 | 云端 run 48184814407 | 三张图 artifact + run id + 路径（见上） |

云端断言原文（run 48184814407）关键读数：

```
视口：vw=427 vh=240
确认框 #place=(103.5,101.0,220.0,49.0)
提示   #place-hint=(109.5,105.0,208.0,11.0)
说明   #place-tip=(109.5,118.0,208.0,11.0)
名牌块数=2  云起城 矩形=(165.0,154.3,97.0,26.2) 与确认框相交=0
引擎提示 #ya-hud-hint=(4.0,222.0,320.0,14.0)  #ya-hud-panel=(10.0,180.0,320.0,34.0)
tap 确定 rect=(163.5,132.0,44.0,14.0) 中心(186,139) 返回 {"ok":true,...,"mode":"hook"}
确定后 城数=2 部落数=2 选点=否 预览=否
```

## 场景脚本的三处坑（都是脚本问题，不是产品 bug）

1. 漏发 `/worldbox ui rects` → `place-look-rects.txt` 0 字节。修：场景里先发命令再取数。
2. tap 确定后服务端关掉选点，确认框消失；确认框那张只能靠 `/worldbox settle` 造城（settle 不置 hasPlaced → 选点态保留、城与确认框同屏）。
3. `/worldbox travel nearest` 控制台发被拒 → 改 `/execute as @a at @s run …`，且 tp 走两次（俯瞰段把 pitch 钉回 90 吃掉第一次）。

### 最后一坑：客户端栅格不在 settle 后重推

第三跑 48183191976 里「确定后城数+1」红，服务端日志实锤：`[worldbox] 投部落被拒：Dev @516,516 —— 不可建立：离城 100 格太近`（`SetupSites.classify` 的 TOO_NEAR，判据 `Config.sim.settleMinDistance=100`）。客户端「建议落点」在 settle 后仍是旧栅格、判 `合法=是`，服务端按自己的栅格判 TOO_NEAR。修法（产品代码不动）：落点自己钉成离中心 50 格、离城 130 格的坐标，城候选位先点一次读栅格挑地形再 settle。第四跑城数 1→2、部落数 1→2。

## 遗留

- 无产品遗留。`GATES.md` 的验收条目按协调者指示写 G341–G346（本地维护、gitignore 不入库），与报告里 G-PCF-01..06 一一对应。
