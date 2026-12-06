# Item 117：AUI HUD 跟随 MC 界面缩放（2026-12-06）

## 一句话

worldbox 的 4 个 AUI HUD 页面（`status` / `selection` / `eventlog` / `panel`）从「按像素写死、
在 `mode=browser` 下自带一套视口」改成「跟着 Minecraft 的界面缩放走」：文档用 AUI 的 `mode=gui`
对齐原版 GUI 坐标系，1 个 CSS px 就是 1 个 GUI px，所有尺寸按**原版控件**锚定（字体 9px 一行、
状态条 22px = 快捷栏、面板 176px = 背包、日志 240px），只对 AUI 1.3.2「GUI 档位封顶 5」这一处
做 N/5 运行时补偿。6 组「窗口 × 档位」的视口、越界、互压、截图与门禁读数见下。

## 为什么要改（根因）

AUI 的文档有一个自己的「视口」概念，`meta name="aui-viewport"` 决定它怎么算：

| mode | 文档 CSS 视口 | 和原版 GUI 的关系 |
|---|---|---|
| `browser`（AUI 1.3.2 的默认） | 屏幕像素 / 文档自己那套缩放 | 跟原版 GUI 缩放**无关**，`guiScale` 调到 2、3 时 HUD 还是按自己的尺度排版 |
| `gui` | `round(屏幕像素 / min(guiScale, 5))` | 正好等于原版的 GUI 视口（`getGuiScaledWidth/Height`） |

之前 4 个页面写死 `mode=browser`，于是：

- 界面缩放调大 → 原版 GUI 元素变大、HUD 不变，视觉上 HUD 越来越小；
- 高分辨率窗口下 HUD 又按屏幕像素排版，`position:fixed` + 固定 px 宽高的面板相对 GUI 坐标偏小/偏移；
- 4 个页面各自 `left:8px / top:44px / width:210px` 这套写死的坐标，在窄窗口（GUI 视口 427×240）里
  直接压在一起：日志面板 320px 宽 + 右上选中面板 200px 宽，一屏根本放不下。

切到 `mode=gui` 之后，尺寸本身也不能再拍脑袋：字号 12px 在 3 档下是 36 个物理像素，比原版字体的
27 明显大一圈，整块 HUD 看着「显大」。所以尺寸一律对着原版控件量：

| 参照物（原版） | 数值（GUI px） | 本 HUD 对应 |
|---|---|---|
| 字体一行 / 行距 | 9px / 约 11px | `body` 与所有文字 9px，行高 11px |
| 快捷栏 | 182×22 | 顶部状态条高 22px |
| 背包 GUI | 176×166 | 选中面板宽 176px |
| 聊天框 | 宽 320 | 事件日志宽 240px（主人 2026-12-06 定，位于 176 与 320 之间） |
| 物品栏图标 | 16×16 | 状态条图标 10×10（跟 9px 文字配平） |

### 尺寸与物理像素（显示器 1536×864 逻辑 / 物理 1920×1080 @125% DPI）

| 元素 | CSS = GUI px | 1 档（1536/1） | 2 档 | 3 档 |
|---|---|---|---|---|
| 一行字 | 9 | 9 px | 18 px | 27 px |
| 行高 | 11 | 11 px | 22 px | 33 px |
| 状态条高 | 22 | 22 px | 44 px | 66 px |
| 选中面板宽 | 176 | 176 px | 352 px | 528 px |
| 事件日志宽 | 240 | 240 px | 480 px | 720 px |
| 状态条图标 | 10 | 10 px | 20 px | 30 px |
| GUI 视口 | — | 1536×864 | 768×432 | 512×288 |

3 档下 27 个物理像素 == 原版字体高度，720 物理像素的日志 == 屏宽的 47%，这就是主人要的「跟原版控件一样大」。

另外 AUI 1.3.2 有个硬上限：`ApricityViewport.MAX_DOCUMENT_GUI_SCALE = 5`，
`gui()` 里 `documentGuiScale = min(actualGuiScale, 5)`。档位 N > 5 时，HUD 只有原版 GUI 的 `5/N` 大，
所以只剩这一处需要运行时 zoom：`compensatingZoom(N) = clamp(max(1, N/5), ≤ 4)`，
N ≤ 5 一律 1.0（不额外乘任何倍率）。

## 改了什么

### 1. 4 个页面切到 gui 模式

`src/main/resources/worldbox/pages/hud/{status,selection,eventlog,panel}.html` 第 5 行统一：

```html
<meta name="aui-viewport" content="mode=gui, user-scalable=false, min-zoom=0.1, max-zoom=4">
```

- `mode=gui`：文档 CSS 视口 = 原版 GUI 视口，`vw/vh` 因此就是「GUI 宽/高」。
- `user-scalable=false`：不让滚轮把 HUD 缩放掉（HUD 是只读信息层）。
- `max-zoom=4`：AUI 的 `State.setZoom` 会把 zoom 夹到 `spec.maxZoom()`，默认只有 3，
  不抬到 4 的话 20 档以上的 N/5 补偿会被夹回 3。
- `min-zoom=0.1`：AUI 对 zoom 的下限 `sanitizeZoom` 兜底是 0.1，这里显式写出来（不放宽就没法在
  以后需要缩小时生效；本方案 N ≤ 5 恒为 1，不影响现状）。

### 2. hud.css 按原版控件锚定 + 两条竖带

改之前是 4 块 `position:fixed` + 写死 px（字号 12px、面板 210/200px、日志 320px）。改之后：

| 元素 | 位置 | 尺寸 |
|---|---|---|
| `.wb-status`（顶部状态条） | `top:0; left:0; right:0; height:22px`，`display:flex; justify-content:center` | 高 22px = 快捷栏；`pointer-events:none` |
| `.wb-panel`（左上选中信息） | `top:26px; left:6px` | `width:176px`、`max-height:40vh`、`overflow-y:auto` |
| `.wb-sel`（右上选中信息） | `top:26px; right:6px` | `width:176px`、`max-height:40vh`、同上 |
| `.wb-log`（事件日志） | `left:6px; bottom:4px` | `width:240px`、`max-height:46vh`、`overflow-y:auto` |

- 纵向只有两条带：状态条 `[0, 22px]`，侧栏 `[26px, 26px + 40vh)`，日志 `[100vh - 4px - 46vh, 100vh - 4px)`。
  最矮的 GUI 视口（240 高）里：侧栏底 122px、日志顶 126px，中间留 4px，上下永不互压。
- 面板默认收两行标题/提示 + 11px 行高，内容超了就内部滚动（`overflow-y:auto`）。
- **高度上限只能用单个 `vh`，不能写 `calc()`**：AUI 1.3.2 的 `Size.clampContentExtent()`
  （`com/sighs/apricityui/layout/Size.java:578-588`）先取 `maxValue.numberValue()`，而
  `calc()/min()/clamp()` 构造出来的 `CssLength` 那个字段是 `null`（`CssLength.java:180-216`
  对 KIND_CALC/KIND_MATH 直接把 `number` 留空），于是整段夹紧被**静默跳过**。
  实测：`max-height:calc(50vh - 4vh - 24px)` 在 427×240 下选中面板照样长到 117px、压住日志；
  换成 `max-height:40vh` 后立刻夹住并出现内部滚动。`top/width/left` 走的是 `resolve()` 那条路，
  `calc()`/`min()` 正常，所以只有「夹紧」这一处要避开 calc。
- `@media` 只做两件事：超窄视口（≤400px）把状态条内边距收紧、侧栏收到 44vw，保证 320 宽也不碰；
  矮视口按高度减日志行（`.wb-log-row:nth-child(n+k)`，标题算第 1 个孩子，留 k 行就从第 k+2 个孩子起隐藏）：
  视口 ≤326 留 11 行、≤302 留 10 行、≤278 留 9 行、≤254 留 8 行、≤230 留 7 行。
- 行文字 `min-width:0; flex:1 1 auto; text-overflow:ellipsis; white-space:nowrap; overflow:hidden`，
  长政体名/长事件文本不会把行撑出面板。
- 字号一律 px 且等于 GUI px，不跟 vw 走（跟原版字体的做法一致）。

### 3. 运行时 zoom 补偿（仅 N > 5 档）

新文件 `src/main/java/com/yumo233/worldbox/client/ui/AuiHudScale.java`（纯算术，零 MC/AUI 依赖，可单测）：

```java
public static final int AUI_MAX_DOCUMENT_GUI_SCALE = 5;
public static final double MAX_COMPENSATING_ZOOM = 4.0d;

public static double compensatingZoom(int guiScale) {
    int scale = Math.max(1, guiScale);
    double wanted = Math.max(1.0d, scale / (double) AUI_MAX_DOCUMENT_GUI_SCALE);
    return Math.min(MAX_COMPENSATING_ZOOM, wanted);
}
```

`AuiHud` 里把它接到 4 个文档上：

- `ensureDocuments()` 建完文档立刻补一次（保证「页面已就绪」那行日志打出来的视口已经是补偿后的）；
- `onClientTickLate`（`ClientTickEvent.Post`，`EventPriority.LOWEST`）每 tick 扫一遍
  `Document.getAll()`，按 4 个 HUD 路径白名单对齐 zoom。放在 LOWEST 是因为事件日志 / 选中面板的文档
  是在 `SandboxHud` 的 tick 里才建的，早了会漏。
- `Document.setViewportZoom(zoom)` 内部「值没变就直接返回」，所以每 tick 调一次不触发重排。
- **≤5 档时显式设回 1.0**：AUI 的 `ApricityViewport.State` 会把 zoom 落盘（properties），
  上次在大屏跑过会留残留值，不设回去就会一直放大。

补偿后的数学（AUI 源码 `ApricityViewport`）：

```
documentGuiScale = min(N, 5)
base.layout      = round(screen / documentGuiScale)
applyZoom(zoom)  → layout = base.layout / zoom, renderScale = base.renderScale * zoom
zoom = max(1, N/5)
⇒ N ≤ 5: layout = screen / N,          renderScale = 1
⇒ N > 5: layout = round(screen/5)/(N/5) ≈ screen / N, renderScale = 1
```

即补偿后文档视口 == `round(窗口像素 / guiScale)` == 原版 `getGuiScaledWidth/Height`，渲染缩放回 1。
N ≤ 5 时 zoom 就是 1.0，1 CSS px 仍然是 1 GUI px，大小全由 CSS 里的原版锚点决定。

### 4. 只读探针 `/worldbox ui rects`

挂着已有 `worldbox` 根上（`RegisterClientCommandsEvent`，`worldbox` 根那时可能还没合并进来，
按 `ViewCommands` 的写法先注册一棵同名树等它合），执行后打印：

```
[worldbox] RECT-BEGIN guiScale=2 window=854x480 gui=427x240
[worldbox] RECT-VIEW doc=worldbox/hud/status.html vw=427 vh=240
[worldbox] RECT doc=worldbox/hud/status.html el=#status x=0.0 y=0.0 w=427.0 h=24.0
[worldbox] RECT doc=worldbox/hud/status.html el=wb-chip:chip-day x=… 
[worldbox] RECT-END
```

每个已打开的 HUD 文档打：`getViewportSize()`、`body`、该页面的浮层根
（`#status` / `#panel` / `#eventlog` / `#selpanel`）、以及每一行的 `getBoundingClientRect()`。
只读：不碰文档内容、不改状态。

### 5. 改动清单

| 文件 | 改动 |
|---|---|
| `src/main/resources/worldbox/pages/hud/*.html`（4 个） | meta 改 `mode=gui, user-scalable=false, min-zoom=0.1, max-zoom=4` |
| `src/main/resources/worldbox/pages/hud/hud.css` | 整份改成原版控件锚定 + 两条竖带 + media 分级 |
| `src/main/java/com/yumo233/worldbox/client/ui/AuiHudScale.java`（新） | `compensatingZoom` 纯函数 |
| `src/main/java/com/yumo233/worldbox/client/ui/AuiHud.java` | 补偿接入 + `/worldbox ui rects` 探针 |
| `src/main/java/com/yumo233/worldbox/WorldBoxModClient.java` | 注册 `AuiHud` 的事件监听（1 行） |
| `src/test/java/com/yumo233/worldbox/client/ui/AuiHudCompensatingZoomTest.java`（新） | G181 单测 |
| `GATES.md` | 追加 G173–G181 |
| `docs/reports/item117-aui-gui-scale.md` | 本报告 |

没有动 `client/pixel/**`、`client/ui/Nameplate* / Territory*`、`far/**`、`client/input/**`、`sim/**`、`game/**`；
没有升级 AUI、没有加依赖；4 个页面的 id/class 名一个没改；「哪些面板在什么状态显示」也没改。

## 实测

实测环境：显示器 1536×864 逻辑（物理 1920×1080，125% DPI），MC 1.21.1 + NeoForge 21.1.x，
AUI 1.3.2；客户端用 `mcadb.cmd launch --project <工作区>` 起（aiscaffold 串口 `Dev`，端口 25630），
世界 `uiscale_s*`（种子 3600154337992885270），`/worldbox setup three` + `setup go` 建好沙盘，
`/worldbox sim tick 60` + `/worldbox speed 0` 冻住，`gamemode spectator` + `tp` 到城池上方俯视。

**原版锚点的物理像素换算**（窗口 1536×864；CSS 像素 = 原版 GUI 像素，物理像素 = CSS 像素 × 档位）：

| 元素 | 1 档 | 2 档 | 3 档 | 原版参照 |
|---|---|---|---|---|
| 一行字 | 9px | 18px | 27px | 原版字体 9px |
| 行高 | 11px | 22px | 33px | 原版行高 11 |
| 状态条高 | 22px | 44px | 66px | 快捷栏 182×22 |
| 面板宽 | 176px | 352px | 528px | 背包 176×166 |
| 日志宽 | 240px | 480px | 720px（= 屏宽 47%） | 聊天框 320 |
| 状态图标 | 10px | 20px | 30px | 物品图标 16 |
| 文档视口 | 1536×864 | 768×432 | 512×288 | `guiScale` 后的原版视口 |

2 档时我们的 9px 字会变成 18 个物理像素——和原版物品栏里的字一样大，这正是「锚定原版控件」的意思：
不是自定一个倍率去骗，而是让文档视口跟着原版 GUI 视口走，然后所有尺寸照原版控件写。

**视口与不越界**：6 组「窗口 × 档位」（1536×864@1/@2/@3、854×480@2、1024×768@2、1280×548@2）
各跑两次只读探针（`hud`：无选中 + 日志开；`sel`：选中一座城），12 份读数 12/12 `PASS`：
每份里所有文档的 `vw×vh` 都等于同一份日志 `RECT-BEGIN` 的 `gui=WxH`（±1），
所有可见元素 `0 ≤ x,y` 且 `x+w ≤ vw`、`y+h ≤ vh`，四个浮层根（`#status` / `#panel` / `#eventlog` / `#selpanel`）
两两不相交。逐组矩形见 `GATES.md` 的 G176 / G177 表。

最挤的一组是 854×480@2（GUI 视口 428×241）：日志面板右沿 246，选中面板左沿 246，刚好相切；
日志在 241 高的视口里按 media 减到 7 行，状态条 5 个 chip 全在 22px 高、428px 宽内。

## 门禁

2026-12-07 在分支 `YuMo-233/aui-gui-scale` 上全跑过一遍（实机 6 组由 `tools/uiscale_run_each.sh` 驱动，
其余在构建里跑）。逐条原文在 `GATES.md` 的「AUI HUD 跟随界面缩放的门禁」一节，这里抄结论：

| 门禁 | 命令 | 实测 |
|---|---|---|
| G173 | `./gradlew build --console=plain` | `BUILD SUCCESSFUL in 795ms`（`7 actionable tasks: 7 up-to-date`）；改动刚落地那次是 `BUILD SUCCESSFUL in 13s`（`6 actionable tasks: 6 executed`） |
| G174 | `./gradlew test --rerun-tasks --console=plain` | `BUILD SUCCESSFUL in 13s`；44 个 suite、`tests=329 failures=0 errors=0`；其中本 item 新增的 `AuiHudCompensatingZoomTest` 4 个用例全过 |
| G175 | `grep -n "aui-viewport" src/main/resources/worldbox/pages/hud/*.html` | 4 处（status / selection / eventlog / panel 各一处）都是 `content="mode=gui, user-scalable=false, min-zoom=0.1, max-zoom=4"`；`grep -rn "mode=browser" src/main/resources src/main/java` 命中 0 |
| G176 | `tools/uiscale_check.py --expect-vw/--expect-vh` | 6/6 通过：探针里四个文档的 `vw×vh` 都等于同一份 `RECT-BEGIN` 的 `gui=WxH`（±1） |
| G177 | 同上（12 份读数各跑一次） | 12/12 `PASS`：可见元素越界 0 个，浮层相交 0 对 |
| G178 | `adbc shot -o docs/debug_shots/ui-scale/*.png` | 12 张，6 组 × {hud, sel}，命名 `s<档>-<窗口宽>x<高>-<状态>.png`（截图目录被 `.gitignore` 忽略） |
| G179 | `git diff --stat origin/master` | 只落在 `pages/hud/*`、两个 HUD 类、`WorldBoxModClient`、单测、`GATES.md`、本报告和 `tools/uiscale_*` 取证脚本；未碰 `client/pixel/**`、`far/**`、`sim/**`、`game/**`，没加依赖 |
| G180 | 6 份 `ready-s*.txt` 的「页面已就绪」行 vs `RECT-BEGIN gui` | 6/6 一致（只有 1536×864@3 差 1，属取整方向） |
| G181 | `./gradlew test --tests "*AuiHudCompensatingZoomTest"` + 实机日志 | 单测 4 个断言点全过（1,3,5 → 1.00；6 → 1.2；9 → 1.8；20 → 4.0）；实机 6 组日志 `zoom=1.00`（本机最高档 3，所以 1/2/3 档都是 1.00） |

实机那 6 组（窗口 × 档位）的探针矩形（`tools/uiscale_summary.py` 汇总，和 `GATES.md` G177 同一张表）：

| 组 | 档 | MC 报的窗口 | GUI 视口 | `#status` | `#panel` | `#eventlog` | `#selpanel` | 元素/越界 | 结果 |
|---|---|---|---|---|---|---|---|---|---|
| s1-1536x864 | 1 | 1537×864 | 1537×864 | 0,0,1537×22 | 6,26,176×63 | 6,708,240×152 | 1355,26,176×96 | 23/0、27/0 | PASS×2 |
| s2-854x480 | 2 | 855×481 | 428×241 | 0,0,428×22 | 6,26,176×63 | 6,129,240×108 | 246,26,176×96 | 19/0、23/0 | PASS×2 |
| s2-1024x768 | 2 | 1025×768 | 513×384 | 0,0,513×22 | 6,26,176×63 | 6,228,240×152 | 331,26,176×96 | 23/0、27/0 | PASS×2 |
| s2-1280x548 | 2 | 1281×548 | 641×274 | 0,0,641×22 | 6,26,176×63 | 6,151,240×119 | 459,26,176×96 | 20/0、24/0 | PASS×2 |
| s2-1536x864 | 2 | 1537×864 | 769×432 | 0,0,769×22 | 6,26,176×63 | 6,276,240×152 | 587,26,176×96 | 23/0、27/0 | PASS×2 |
| s3-1536x864 | 3 | 1537×864 | 513×288 | 0,0,512×22 | 6,26,176×63 | 6,154,240×130 | 330,26,176×96 | 21/0、25/0 | PASS×2 |

共 12 份探针、FAIL 0 份。复现：`bash tools/uiscale_run_each.sh`（它内部起 6 次客户端、跑探针和截图、
最后调 `uiscale_summary.py` 出这张表）；单看某一组：`SKIP_LAUNCH=1 bash tools/uiscale_matrix.sh <档> <宽x高>`。

## 已知限制

1. **4 档以上没有真机读数**。显示器是 1536×864 逻辑（物理 1920×1080，125% DPI），MC 只给到 3 档
   （GUI 视口不得小于 320×240），所以 6 / 9 / 15 / 20 / 21 档的补偿只有 `AuiHudScale` 的纯函数单测
   和公式推导，没有实机截图。推导：AUI 的 `documentGuiScale = min(guiScale, 5)`、
   `layout = round(screenWidth / documentGuiScale) / zoom`、`renderScale = (documentGuiScale / guiScale) * zoom`；
   取 `zoom = min(4, max(1, guiScale / 5))` 后，>5 档时 `layout = round(screenWidth / guiScale)`、
   `renderScale = 1`，和 ≤5 档的几何一致。上限夹 4 是因为 20 档（D4 档在 4K 上）就到 4，再往上局部放大没意义。
2. **小视口下 @media 的判定基准偏大**（只影响 >5 档）。AUI 1.3.2 在 CSS 解析期就用文档视口求值 `@media`，
   而 >5 档时解析时的视口是补偿前的 `round(screen / 5)`，比补偿后的真实视口大，所以「按高度减日志行数」
   这类分级会偏宽松（该减的没减够）。不会越界，因为有 `max-height: 46vh` / `40vh` 兜底，最坏是面板内部滚动。
3. **窗口像素有 0~1 px 偏差**。`run/options.txt` 里的 `overrideWidth` / `overrideHeight` 在本项目不生效，
   窗口尺寸只能用 `tools/uiscale_window.ps1` 按 125% DPI 反算客户区再设，MC 报出来的窗口比目标大 0~1 px
   （目标 1536×864 实测 1537×864，目标 854×480 实测 855×481，目标 1024×768 实测 1023×768，
   目标 1280×548 实测 1281×548）。这就是视口出现 769×432 / 513×384 这种差 1 读数的原因。
4. **小视口要裁内容**。428×241（854×480@2）里面板只有 63px 高，一屏显示标题 + 4 行左右；日志按 media
   减到 7 行（12 行放不下）。超出的部分靠 `overflow-y: auto` 滚动看，信息不会丢，但要滚。
5. **428×241 里选中面板和日志是相切关系**：日志右沿 246、选中面板左沿 246，没有正余量。以后谁再给日志
   或面板加 1px 宽就会压上。
6. **只覆盖两个状态**：无选中（日志开）和选中一座城。军队详情、同时开原版背包 / 聊天栏时的遮挡关系没测。
7. **只在 1.21.1 + AUI 1.3.2 上验证**。AUI 以后如果改了 `MAX_DOCUMENT_GUI_SCALE`，或改了 `max-height`
   的解析（现在 `calc()` 写上限会被静默忽略，必须写裸长度），补偿和 CSS 都要跟着调。

## 怎么复现

```bash
# 起客户端（先拿窗口槽）
C:/Users/Administrator/.orca/bots/bot/bin/mcgate.cmd acquire --holder aui-scale-wb --kind visual --hold 30 \
  --run-dir "$PWD/run"
D:/app/mc-ai-scaffold/bin/mcadb.cmd launch --project "$PWD" --no-gate --gate-holder aui-scale-wb

# 一组「窗口 × 档位」取证（会改 run/options.txt 并重启客户端；SKIP_LAUNCH=1 可复用当前客户端）
bash tools/uiscale_matrix.sh 2 854x480

# 三档一次跑完 6 组（1 档一次启动、2 档四个窗口一次启动、3 档一次启动）
bash tools/uiscale_run_all.sh

# 判读探针输出
PYTHONIOENCODING=utf-8 python tools/uiscale_check.py docs/debug_shots/ui-scale/rects-s2-854x480-hud.txt \
  --expect-vw 427 --expect-vh 240

# 收工
D:/app/mc-ai-scaffold/bin/mcadb.cmd stop
C:/Users/Administrator/.orca/bots/bot/bin/mcgate.cmd release --holder aui-scale-wb --kind visual
```
