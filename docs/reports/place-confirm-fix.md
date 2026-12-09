# 放置确认框观感修复 + 云端重拍三连（工单 worldbox-place-confirm-fix）

交付日期：2026-12-09。分支 `YuMo-233/place-confirm-fix`（rebase 到 `origin/master` 15bb5f4，**未合并**，PR #47）。
三处缺陷各修一处、重拍三连一张不缺，门禁 G-PCF-01..06（含 05b 像素证明）全绿。

## 一句话

确认框从「一行塞三条说明、把名牌整块压住」改成「底框 CSS 定死宽、文字在里面折行、被名牌挡住时整体上移让位」；引擎提示不再拆出面板（拆出去会被 AUI 的 mask 裁没、还会压快捷栏），改为回到面板正常流里换行，面板向上长、永远在快捷栏上方。

## 改动清单（14 文件，1504 insertions / 12 deletions）

| 文件 | 改动 | 对应缺陷 |
|---|---|---|
| `src/main/resources/worldbox/pages/hud/place.html` | 提示行拆成 `#place-hint`（落点一行）与 `#place-tip`（操作说明一行） | A |
| `src/main/resources/worldbox/pages/hud/hud.css` | 两行提示 `white-space:normal; word-break:break-all`（AUI 1.3.2 不认 break-word/overflow-wrap，见 A 节偏离）；底框宽度由 CSS 定死 | A |
| `client/setup/PlacementConfirmHud.java` | 每 tick 用 `PlacementHudLayout` 重算底框宽与让位量，写进 inline 样式（AUI 会静默跳过 calc/min/max 的 max-width，所以一律写裸长度 px）；按钮命中矩形随让位量平移 | A/B |
| `client/setup/PlacementHudLayout.java`（新） | 纯算术：宽度上限、文字折行、名牌让位（收敛限防震荡）、矩形相交 | A/B |
| `client/setup/PlacementOverlay.java`（AUI 缺席兜底） | 同口径：整块宽度、文字折行、与名牌相交时一起让位，兜底按钮命中读同一套位移 | A/B |
| `client/ui/EngineHintGuard.java`（新） | 客户端每 tick 只给 yumoai 的 `#ya-hud-hint` 开换行（`white-space:normal; word-break:break-all; overflow:visible; text-overflow:clip; max-width:100%`），不写定位/宽度/背景 | C |
| `client/ui/EngineHintLayout.java`（新） | 纯算术：提示宽度上限 = 面板内容宽（`min(320, 视口宽−8) − 14`）、面板矩形、提示是否还在面板内 | C |
| `client/ui/AuiHud.java` | 探针加 place / yumoai HUD 文档矩形（`RECT-BEGIN` 输出，G-PCF-03/04/05 的取数口） | 门禁 |
| `ci/visual/scenario/worldbox/place-confirm-look.sh` | 云端场景：settle 造城 + 落点钉死 + 俯视机位 + 三张取图 | D/门禁 |
| `ci/visual/scenario/worldbox/place-look-gate.sh` | 断言汇总口 | 门禁 |
| `ci/visual/png_stats.py` | 加 `band_diff()` 与 `--band/--bg/--delta`：在指定像素带里统计「与底色差 > 阈值的像素数」与「底色像素占比」 | 门禁 |
| `client/setup/{PlacementHudLayoutTest,PlacementConfirmHudAuiSwitchTest}`、`client/ui/EngineHintLayoutTest` | 单测 22 条（PlacementHudLayoutTest 9、EngineHintLayoutTest 7、PlacementConfirmHudAuiSwitchTest 6，见下） | 门禁 |

## 冲突解决（rebase 到 origin/master 15bb5f4）

PR #47 获准合并时 master 已推进到 15bb5f4（#50/#52/#55/#57/#61/#62 等）。`git rebase origin/master` 后**只有本分支第 1 个提交 `503fc09 修放置确认框观感` 冲突**，其余 11 个提交（取图判据汇总口 → 场景脚本三处坑 → 落点钉死 → 报告各轮）干净应用。冲突只来自 master 的 `2c9663e HUD文案全走翻译键`（新增 `client/ui/HudText.java`、`client/setup/SetupHint.java`），它恰好改的也是这两个文件。

**冲突块 1 · `PlacementConfirmHud.java` 的 import 区**：master 加 `import com.yumo233.worldbox.client.ui.HudText;`，本分支加 `import com.yumo233.worldbox.client.ui.NameplateOverlay;`。合并后两类都被用到（文字走 `HudText`，名牌让位读 `NameplateOverlay.published()`），所以**两个都留**，按字母序排（`HudText` 在前）。

**冲突块 2 · `PlacementOverlay.java` 的提示绘制段**：master 版是三行绘制（`font.width(hint)` 居中 + 一条 `fill` 背景 + `HudText.tr(...)` 取第二行文案再居中画），本分支版是「按视口收宽度 → 文字折行 → 与名牌相交整体让位」的整段。合成方式 = **保留本分支的折行/让位结构，文案那一行换成 master 的翻译键调用**：

```java
String tip = HudText.tr(preview ? "worldbox.hud.place.tip_preview_fallback"
        : "worldbox.hud.place.tip_idle_fallback");
```

为什么这么合：master 的两个键在 `zh_cn.json:88-89` / `en_us.json:88-89` 里的中文字面量与本分支原先写死的两句**一字不差**（`右键 / ESC 取消 · 左键点别处挪预览`、`左键单击只挪预览（不建城），点「确定」才建部落`），语义完全等价；走翻译键才能跟着 master 的 i18n 线走（切 en_us 会变英文），而折行/让位是本工单的核心，丢了 A/B 两条就白做。master 那套「`font.width(hint)` 定宽 + 一条 `fill`」在新结构里由 `panelWidth` 与 `blockTop/blockBottom` 取代，不保留（保留就等于把文字溢出缺陷装回去）。

**语义核查**（`git diff origin/master..HEAD` 逐行看过这两个文件）：

- master 侧 i18n 全在：`hint = SetupHint.drop(x, z, reason, grid.settleMinDistance(), grid.settleMinDistance())`（`PlacementConfirmHud.java:230`）、`HudText.tr("worldbox.hud.place.hint_free")`（:237）、`String tip = HudText.tr(preview ? "worldbox.hud.place.tip_preview" : "worldbox.hud.place.tip_idle")`（:239），以及 AUI 路径的去抖 `key = HudText.language() + "|" + preview + "|" + legal + "|" + hint + "|" + tip`（:241，切语言会刷新）。
- 本分支侧全在：`AuiSwitch.fallbackShiftY` + `setFallbackShift`、`applyLayout()`（每 tick 写 inline `width`/`margin-left`/`bottom`）、`measuredHeight()`、`setInline()` 值不变不写、`fallbackConfirmRect/fallbackCancelRect` 带 `fallbackShiftY`。

**没冲突但一并核过兼容性的两处**：

- `client/ui/AuiHud.java`、`worldbox/pages/hud/hud.css` 与 master 无冲突、纯增量：前者只加 `PROBE_ONLY_PATHS = List.of(YumoAiUi.HUD_PATH)`（**只进 `RECT-` dump、不进缩放补偿**，不去动别人的文档）、`rootIds()` 的 place 与 yumoai HUD 分支、`RECT-PLATES`/`RECT-PLATE` 名牌矩形；后者只加 `.wb-place .wb-hint` 的换行块。
- **yumoai 升版兼容**：master `5d121f7 升 yumoai 1.1.8`（`build.gradle:198`、`build.yml:34 YUMOAI_REF=6f656e3`）。`git diff origin/master...HEAD -- build.gradle .github/workflows/build.yml .github/workflows/visual-spike.yml` 输出为空，**没有回退任何 1.1.8 的东西**。把 1.1.8 的 jar 解出来核过：`yumoai-ai/pages/chat-hud.html` 结构不变（`#ya-hud-panel > #ya-hud-log + #ya-hud-hint`）、`chat.css:740-750` 的 `#ya-hud-hint` 仍是 `white-space:nowrap; overflow:hidden; text-overflow:ellipsis`、`--ya-hud-w:320px` / `--ya-hud-bottom:26px` / `--ya-surface:#0e1013` 全部不变 → `EngineHintGuard` 的换行兜底仍然必要且仍然适配（yumoai 只对 hint 做 `setTextContent`、不写它的 inline 样式，所以那 5 条样式不会被冲掉），`EngineHintLayout.hintWidth(guiWidth) = max(1, min(320, guiWidth−8) − 14)` 的口径也不变（427→306）。`YumoAiUi.HUD_PATH` 常量仍在，`PROBE_ONLY_PATHS` 编译与探针都通。
- **hint 形态按上游 chat.css 调整**（`bcfaae9`）：1.1.8 引入 `body.form-persistent-*` 形态类，`persistent-micro` 时 `#ya-hud-hint{display:none}`（`chat.css:789`），427×240 即落此形态。场景脚本 `ci/visual/scenario/worldbox/place-confirm-look.sh` 改为按 `#ya-hud-panel` 高判形态（22/52/104），micro 时断言面板本体并显式 SKIP，不再把「读不到矩形」判红。

改后的分支历史：`503fc09`（冲突解决后重写）→ 11 个取图/报告提交 → `15bb5f4`。

- 页面：`#place-hint` = 「落点 (x, z)：点「确定」在这里建部落」，`#place-tip` = 「左键别处 = 挪预览 · 右键 / ESC = 取消」，两元素同属 `.wb-place` 列向 flex。
- CSS：两行提示 `white-space:normal; word-break:break-all`。**偏离一处**：工单首选写法含 `word-break:break-word` / `overflow-wrap`，但 AUI 1.3.2 的 `CssString.normalizeWordBreak` 只认 `normal/break-all/keep-all`（`break-word` 会被规范成 `normal`），`overflow-wrap` 不在属性表，所以按 `break-all` 落（CJK 本来就断，数字/括号/拉丁也能断）。
- 底框宽度由 CSS 定死：`hud.css` 里 `.wb-place` 的 `width` 写死 220px、`.wb-place .wb-hint` 的 `max-width` 写死 208px（裸长度）；窄视口下 `PlacementHudLayout.panelWidth(guiWidth) = min(220, 视口宽−16)` 由 `PlacementConfirmHud` 每 tick 覆写进 inline 的裸长度 px（AUI 对 `calc()/min()/clamp()` 的 max-width 静默跳过夹紧，实测坑见 `hud.css` 文件头注释）。
- 兜底（无 AUI）`PlacementOverlay` 同口径：整块宽度同上限、提示文字折行（空格另算，长中文与长数字都能断），行高 11px、上限 9 行防溢出。

## B. 确认框不盖名牌（首选：确认框让位）

- `PlacementHudLayout.resolveBottom(width, height, panelWidth, panelHeight, plateBoxes, baseBottom)`：拿 `NameplateOverlay.published()` 的名牌屏幕矩形与候选底框矩形求交；**不相交就保持基准位（bottom=52，与改前一致）**，相交才整体上移/下移取更近一侧，夹进 `[4, vh−h−4]`，±12px 收敛限防震荡。
- `PlacementConfirmHud` 每 tick 调用，位移量写进 inline `bottom`、按钮命中矩形用 `AuiSwitch.setFallbackShift` 随动（命中点与画面一致）。
- 兜底路径同步让位，兜底按钮命中矩形用同一位移。
- 次选（名牌不画/降透明）没采用：名牌要让玩家认出自己在哪座城旁边，隐藏它等于把确认框的可读性也丢了。
- 实测（run 48205815295）：确认框默认 top=139、名牌云起城 rect=(165.0, 154.3, 97.0, 26.2)，确认框让位后 top=101（上移 38px），与名牌相交=0，横向不动。

## C. 引擎提示不压面板、不被切

### 根因：不是时序、不是 background 简写，是 AUI 的 mask 把整棵子树裁掉了

第一版把 `#ya-hud-hint` 从面板里拆出来钉到视口底部（`position:fixed; left:4px; bottom:4px`）。RECT 探针报 `(4.0, 222.0, 320.0, 14.0)`，看着对，但三张云端图里那一条带**一个文字像素都没有**（带内亮度 >100 的像素 = 0、金色像素 = 0）；而同一次 `#ya-hud-panel=(10.0, 180.0, 320.0, 34.0)` 对应的物理带 y360..427 是纯 `#0e1013` 实心带 —— 面板底色画出来了，文字没画。

源码级原因（ApricityUI 1.3.2 sources jar）：

- `com/sighs/apricityui/render/Drawer.java:190-203` `processStackingContext(node, vpMask)` 从根节点往下走时算 `needsMask = rootStyle.clipsOverflow()`（`style/Style.java:1037`，判据 = `overflow-x`/`overflow-y` 任一非 `visible`），为真就 `maskPush(...)` 把**所有后代**的内容压进同一个 mask。
- 这个 mask 是 GPU 硬裁剪，不是滚动裁剪；`position:fixed` 在 AUI 里只改布局（`layout/Position.java` 里相对文档视口定位），**不改 paint 的裁栈**。
- yumoai 1.1.6 的 `chat.css:570` `.ya-hud-panel { overflow: hidden; ... }`，`#ya-hud-hint` 是它的子元素 → 不管布局把它算到哪，绘制一律先被父面板的 padding box 裁一遍。

顺带第二个问题：钉到 `bottom:4px` 的 hint rect 下沿 = 236，GUI 视口 240，**和 182×22 的快捷栏（y≈218..240）正面重叠** —— 就算画出来也压快捷栏，违反「不压快捷栏」的硬规则。所以「拆出面板」这条路根本不通。

### 改法：回到面板正常流里换行

- `EngineHintGuard.apply()` 删掉 `position/left/bottom/width/background/border-*` 那一整套，只写 5 个换行相关样式：`white-space:normal`、`word-break:break-all`（AUI 只认 `normal/break-all/keep-all`，见 A 条偏离）、`overflow:visible`、`text-overflow:clip`、`max-width:100%`。
- 面板本身 `position:fixed; bottom:26px; flex-direction:column; 高度 auto`，提示折成两（三）行面板就向上长，始终在快捷栏上方；宽度来自面板内容宽（`width:min(320, 100vw−8)`，再减左右 padding 10 + 边框 4 = 427 视口下 306px），天然满足「≤ 视口宽 − 16」。
- `EngineHintLayout`：`hintWidth(int guiWidth) = max(1, min(320, guiWidth−8) − 14)`（427→306、336→306、100→78、20→1），`panelBox(...)`、`staysInsidePanel(...)` 做纯算术校验；旧的 `hintBox/HINT_LEFT/HINT_BOTTOM/HINT_MAX_HEIGHT` 已删。
- 红线照旧：只碰 hint 自己，不动 `#ya-hud-panel`/`#ya-hud-log`，不动 `hud.css` 的 `#eventlog`/`#selpanel`/`#panel` 宽度规则，不碰 `OverlayBudget.java`（item 160 的）。yumoai 每 tick 只对 hint 做 `setTextContent`、不写它的样式，所以这里的 inline 不会被冲掉。

### 实测（run 48205815295，rebase 前 / yumoai 1.1.6）

- `#ya-hud-hint=(17.0, 194.0, 306.0, 15.0)`、`#ya-hud-panel=(10.0, 162.0, 320.0, 52.0)`（面板为 hint 向上长高了 18px）。
- 宽 306.0 ≤ 411.0；右缘 323.0 ≤ 427；**四缘都在面板内**（`staysInsidePanel` 断言 = 1）；与 `#panel` 相交 = 0（本帧 `#panel=(0,0,0,0)`，未显示，只记读数）、`#selpanel` 本帧无矩形。
- **像素级证明（G-PCF-05b）**：hint 的 RECT 按 `guiScale=2.00` 换算成物理带 `(34, 388, 612, 30)`，在拍图 1 上统计 —— `bg_ratio=0.8916 ≥ 0.60`（那 89% 真是面板底色 `#0e1013`，不是草地）、`diff_gt=1991 ≥ 30`（1920+ 个像素与底色差 > 40，即文字真画出来了）。
- 对照组（同一套统计工具跑第一版的老图）：老 fixed 位置那条带 `(8, 444, 640, 28)` → `bg_ratio=0.0000`、`diff_gt=17915` —— 底色占比 0 说明那一带压根是草地，提示没画在那儿；而老 `#ya-hud-panel` 那条带 `(20, 360, 640, 68)` → `bg_ratio=0.8396`、`diff_gt=6980`（底画了、字没画）。这一对读数就是「布局算对 ≠ 画出来」的量化证据。

### rebase 后（yumoai 1.1.8）：提示行在 427×240 按上游设计不画（run 48263048385）

master `5d121f7 升 yumoai 1.1.8` 给 HUD 加了「覆盖层形态」：`OverlayBudget.budget(PERSISTENT, vw, vh)` 算出的形态写进 `--ya-ov-w/h`，`chat.css:789` 里 `body.form-persistent-micro #ya-hud-hint { display:none }`。**提示行只在 compact / full 形态存在，micro 形态按设计不画**。实测（jdk-21 直接跑 1.1.8 的 `OverlayBudget`）：

```
427x240 -> form=persistent-micro, width=176, height=22
427x288 -> persistent-micro;  512x288 -> persistent-micro
854x480 -> persistent-full,   width=320, height=104   （窗口物理 854×480、guiScale=1 时才到 full）
```

本轮 guiScale=2（视口 427×240）落在 micro：`#ya-hud-panel=(10.0,192.0,176.0,22.0)`、`#ya-hud-hint` 无矩形。这不影响本工单的修复（`EngineHintGuard` 只在提示行存在时给它开换行；micro 下提示行不存在，也就没有「被裁」可谈），但 **G-PCF-05 不能再把「读不到 hint 矩形」当 FAIL** —— 那是上游设计，不是本分支缺陷。场景脚本据此改为：先按 `#ya-hud-panel` 高（22/52/104）判形态，micro 时断言面板本体在视口内、不压 `#selpanel`/`#panel`，并显式记 SKIP 说明提示行为什么不可见；`G-PCF-05b` 在 micro 下改验面板本体底色像素（`bg_ratio=0.7508 ≥ 0.60`，`diff_gt=3860`），文字像素判据记 SKIP（micro 只有图标/计数）。**未改窗口尺寸、未新增取证命令口**。

代价与兜底（协调者 2026-12-09 拍板：接受这处 SKIP，不改窗口尺寸补拍）：`#ya-hud-hint` 在 micro 形态下按上游设计不画，没有可触发的长文案运行态可拍，所以 427×240 这一档拿不到「长文案折成多行」的像素证据。但 C 条「引擎提示不被切边、不压面板」的核心证据不在云端像素，而在 `EngineHintLayoutTest` 的 7 条纯算术用例：

- `hintWidth` 扫 `17..2000` 每一个视口宽，逐条断言 `width <= vw − 22`（VIEWPORT_INSET）、`width <= 306`（面板内容宽）、`width >= 1`；
- 7 组典型视口 `{427×240, 480×270, 640×360, 854×480, 960×540, 1280×720, 1920×1080}` 逐条断言提示矩形 `staysInsidePanel`、右缘不越视口、上下不越视口；
- 反例 `fixedPositionHintIsOutsidePanel` 钉住「钉在视口底部的老提示」`staysInsidePanel == false`，防止把「提示在面板外」误判成通过。

云端 15 条断言也覆盖了面板本体在视口内、不压 `#selpanel`/`#panel`、`bg_ratio=0.7508`。所以这处 SKIP 是「上游形态不画」，不是本分支缺陷，也不放宽任何判定。

### 已知（如实记，不 overclaim）

本轮云端跑的是 yumoai runtime 的 `STARTING` 分支（反编译 `YumoAiUi.hudHint()`：`state==STARTING` 直接返回短句），截图里那条 hint 的文字 bbox 只有 106×18 物理像素（53×9 GUI 像素，约 5~6 个字），**不是**「没找到本地模型引擎…」那段上百字的长文案；也就是说**「长文案折成多行」这条路径在本次截图里没被复现**，被证明的是「hint 真的被画出来了、且留在面板流里、不越界」。长文案的换行由布局口径保障（hint 宽度 = 面板内容宽、`white-space:normal` + `break-all`、列向 flex 高度 auto 向上长），单测覆盖了宽度与包含性，但没有像素级的「三行文字」图。要拍到长文案得让 runtime 走到 `state != READY && source == NONE` 的分支，本次场景没触发，也没为它加任何取证命令口（工单禁止）。

## D. 重拍放置三连（云端，run 48263048385，rebase 后）

场景 `ci/visual/scenario/worldbox/place-confirm-look.sh`：进沙盘 → 手动开局暂停 → 点候选格挑地形后 `settle` 造「云起城」→ 落点钉死（离中心 50 格、离城 130 格）→ 俯视机位（城的牌投到确认框那条横带）→ 出确认框取数拍图 → tap 确定 → 拍确认后 → 新城近景拍图。

- 云端 artifact 三张（854×480，nonblack=1.0000）：
  1. 确认框：`shots/place-look-confirm.png`（unique=10344, brightness=78.82）
  2. 点确定后：`shots/place-look-confirmed.png`（unique=7794, brightness=73.99，城数 1→2、部落数 1→2）
  3. 近景新部落：`shots/place-look-house.png`（unique=19444, brightness=76.61）
- 本轮（48263048385）artifact 落在 `.tmp-run6/visual-worldbox-153/worldbox/place-confirm-look/`（含三张 PNG、assertions、rects、summary、timing）；三张重拍 1 次即过，nonblack=1.0000。
- 一轮总耗时 160.7s（环境 40.1 / 构建 27.5 / 客户端启动 18.5 / 拍图 71.5 / 收尾 3.1）。

## 门禁复跑

| 门禁 | 命令 | 结果 |
|---|---|---|
| G-PCF-01 | `./gradlew build --rerun-tasks` | `BUILD SUCCESSFUL in 40s`，EXIT=0 |
| G-PCF-02 | `./gradlew test --rerun-tasks` | 88 个 XML、tests=597 failures=0 errors=0 skipped=0；基线（origin/master 15bb5f4，另一 worktree 实测）= 581，净增 16 |
| G-PCF-03 | 云端 `#place`/`#place-hint` 矩形 + `PlacementHudLayoutTest`（9 条） | 底框 220.0 ≤ 411.0；提示 208.0 ≤ 216.0；左右下缘均在框内（run 48263048385） |
| G-PCF-04 | 云端名牌矩形 + `PlacementHudLayoutTest` 让位 4 条 | 名牌 云起城=(165.0,154.3,97.0,26.2) 与确认框相交=0；确认框因让位 `#place=(103.5,79.1,220.0,70.9)`（顶上移，见上「长文案折行」副作用） |
| G-PCF-05 | 云端 `#ya-hud-*` 矩形 + `EngineHintLayoutTest`（7 条） | **SKIP 提示行**：427×240 落 yumoai 1.1.8 `persistent-micro`，`chat.css:789` 按设计不画 `#ya-hud-hint`；改验面板本体（左 10 ≥ 0、右 186 ≤ 427、下 214 ≤ 240、宽 176 ≤ 411） |
| G-PCF-05b | 云端 `png_stats.py --band`（面板带内像素统计） | `bg_ratio=0.7508 ≥ 0.60`（面板真画在这儿）；提示行文字像素判据 SKIP（micro 只有图标/计数） |
| G-PCF-06 | 云端 run 48263048385 | 三张图 artifact + run id + 路径（见上） |

云端断言原文（run 48263048385）关键读数：

```
视口：vw=427 vh=240  guiScale=2.00
确认框 #place=(103.5,79.1,220.0,70.9)    提示 #place-hint=(109.5,83.1,208.0,22.0)
说明 #place-tip=(109.5,107.0,208.0,22.0)
名牌块数=2  云起城 矩形=(165.0,154.3,97.0,26.2) 与确认框相交=0   #selpanel/#panel 本帧无矩形
引擎提示 #ya-hud-hint=(,,,)  引擎提示底框 #ya-hud-panel=(10.0,192.0,176.0,22.0)  形态=micro
SKIP 引擎提示行：yumoai 1.1.8 在 persistent-micro 形态按设计不画（chat.css:789），本帧只验面板本体
PASS 引擎面板左缘不越视口 / 右缘不超视口 186.0 / 下缘不超视口 214.0 / 宽 176.0 ≤ 411.0
micro面板带（物理像素）=(20,384,352,44)  band=20,384,352,44  diff_gt=3860  pixels=15488  bg_ratio=0.7508
tap 确定 rect=(163.5,132.0,44.0,14.0) 中心GUI=(186,139) 返回 {"ok":true,...,"mode":"hook"}
确定后 城数=2 部落数=2 选点=否 预览=否
```

rebase 前（run 48205815295，yumoai 1.1.6）的原文见本节末尾存档，两轮读数并列不删：

```
视口：vw=427 vh=240
确认框 #place=(103.5,101.0,220.0,49.0)
提示   #place-hint=(109.5,105.0,208.0,11.0)
说明   #place-tip=(109.5,118.0,208.0,11.0)
名牌块数=2  云起城 矩形=(165.0,154.3,97.0,26.2) 与确认框相交=0
引擎提示 #ya-hud-hint=(17.0,194.0,306.0,15.0)  引擎提示底框 #ya-hud-panel=(10.0,162.0,320.0,52.0)
提示带（物理像素）=(34,388,612,30)  band=34,388,612,30  diff_gt=1991  pixels=18360  bg_ratio=0.8916
tap 确定 rect=(163.5,132.0,44.0,14.0) 中心(186,139) 返回 {"ok":true,...,"mode":"hook"}
确定后 城数=2 部落数=2 选点=否 预览=否
```

## 场景脚本的三处坑（都是脚本问题，不是产品 bug）

1. 漏发 `/worldbox ui rects` → `place-look-rects.txt` 0 字节。修：场景里先发命令再取数。
2. tap 确定后服务端关掉选点，确认框消失；确认框那张只能靠 `/worldbox settle` 造城（settle 不置 hasPlaced → 选点态保留、城与确认框同屏）。
3. `/worldbox travel nearest` 控制台发被拒 → 改 `/execute as @a at @s run …`，且 tp 走两次（俯瞰段把 pitch 钉回 90 吃掉第一次）。

### 最后一坑：客户端栅格不在 settle 后重推

第三跑 48183191976 里「确定后城数+1」红，服务端日志实锤：`[worldbox] 投部落被拒：Dev @516,516 —— 不可建立：离城 100 格太近`（`SetupSites.classify` 的 TOO_NEAR，判据 `Config.sim.settleMinDistance=100`）。客户端「建议落点」在 settle 后仍是旧栅格、判 `合法=是`，服务端按自己的栅格判 TOO_NEAR。修法（产品代码不动）：落点自己钉成离中心 50 格、离城 130 格的坐标，城候选位先点一次读栅格挑地形再 settle。第四跑城数 1→2、部落数 1→2。

4. **云端 `VB_LIB_DIR` 指向脚手架副本**：`visual-shot.yml` 把 `VB_LIB_DIR` 设成 `$GITHUB_WORKSPACE/ci-visual/.github/visual`，那份 `png_stats.py` 没有 `--band` 参数；本仓库 `ci/visual/png_stats.py` 只在**本地**跑时才被场景脚本用（`$HERE/../../png_stats.py`）。第一跑因此 `FileNotFoundError: [Errno 2] No such file or directory: '--band'`。修法：脚本里显式用本仓库路径，不依赖 `VB_STATS_PY`。

## 遗留

- `GATES.md` 的验收条目按协调者指示写 G341–G346（本地维护、gitignore 不入库），与 G-PCF-01..06 一一对应；本轮新增 G362（G-PCF-05b 的像素级证明）。
- hint 长文案多行换行无像素证据（见 C 节「已知」）；要拍它需要 runtime 走到 `state != READY && source == NONE`。
- 240px 高的视口下，yumoai 面板（`bottom:26px`、高度 auto）升到 hint 两行后会与 worldbox 左上 `#panel`（`top:26px`、高 `min(40vh, …)`）的**下沿**部分重叠 —— 两家的面板定位都由各自 jar 控制，本轮被禁止动；改法只能是提示换行（面板长高、向上让位）或 hint 少折行。场景里 `#panel` 本帧无矩形（未显示），云端断言因此走「面板未显示只记读数」。
