# worldbox 浮层接覆盖层预算（wb-overlay-budget-wire）

日期：2026-12-09 ｜ 分支：`YuMo-233/overlay-budget-wire` ｜ 类型：接线 + 门禁（改尺寸来源，不改观感设计）

> **适用范围**：下文的三块浮层、截图和门禁读数是本轮接线的记录。左侧 `#panel` 已退役；`AuiHudScale.OverlayPage` 只剩 `EVENTLOG` 和 `PANEL`（对应 `#eventlog` 和右上 `#selpanel`），两者仍走 RAIL。现行 `wbov_overlay_gate.py` 的浮层清单也只含这两块。

## 一句话结论

三块浮层（`#eventlog` 事件日志、`#panel` 左侧信息面板、`#selpanel` 右侧选中面板）的宽高改成由
`OverlayBudget.budget(Kind.RAIL, GUI 视口)` 下发，三块**都按 RAIL**（不是 spec 初拟的 `#panel`=PERSISTENT，
理由见下）；大屏维持 176×106 不变，小视口自动降到 176×73 / 140×44；无选中时 `#selpanel` 整份文档拆除、
宽 0；云端两组窗口×三态几何判据 `verdict=PASS`，两组实拍六张 PNG 同跑落盘，日志行被裁在框内、没画到框外。

## 分类依据：为什么三块都是 RAIL

spec 建议 `#eventlog`/`#selpanel` 按 RAIL、`#panel` 按 PERSISTENT，并写明「读代码后发现分类不对，
按实际代号调整，报告写清理由」。读码后 `#panel` 按 PERSISTENT 不成立：

- **PERSISTENT 是「底部常驻条」的档**（`persistent-full` 320×104），而 `#panel` 是 `selection.html` 里
  **左贴边的侧栏**：`hud.css` 的 `.wb-panel{left:6px;width:176px;max-height:40vh}`；它的右贴边孪生体
  `.wb-sel{right:6px;width:176px;max-height:40vh}` 就是 `#selpanel`。两者共用同一个 CSS 块（`.wb-panel,.wb-sel`
  的 position/top/box-sizing/flex/padding 全共享），只是左右锚点不同，且**互斥显示**。
- 按 PERSISTENT 落 1537×864：左栏从 176 被撑到 **320 宽**（比现状宽 82%）；落小视口则压成
  `persistent-micro` **176×22**（只剩一行标题）。两条都是倒退，不是修正。
- RAIL 的数字与现状对得上：`rail-full` 176×106 == 现有 CSS 的 176 宽 + 106 高上限；
  `rail-compact` 176×73 == 现有 `@media (max-height:400px)` 的 73 高。**只有 `rail-narrow` 140×44 是新行为**，
  只在 427×241 这类小视口出现（现有 CSS 在这个视口给的是 176×73 / 176×96，宽占屏 41.2%）。
- PERSISTENT 档没被丢掉：门禁 04 的单测仍断言 `budget(PERSISTENT,1537,864) = persistent-full 320×104`，
  将来真出现底部常驻条（如 LLM 聊天栏）可以直接用。

## 接线方式（对应 spec §接线 四步）

1. `AuiHud.compensateHudDocuments()` 每 tick 取窗口：`window.getScreenWidth()/getGuiScale()`
   → `OverlayBudget.guiViewportWidth/Height` 得 GUI 视口（与 MC 的 `ceil` 取整最多差 1px，两个门限
   （<512 / <300）都不卡在这个边界上）；同时按 `SimClientState.selectedKind()` 得 `hasSelection`。
2. 三份文档经 `AuiHudScale.overlaySlot(OverlayPage, vw, vh, hasSelection)` 调
   `OverlayBudget.budget(Kind.RAIL, vw, vh)`；`PANEL` 页在无选中时直接给 `hidden` 0×0。
   纯函数放在 `AuiHudScale.java`（本来就零 Minecraft 依赖），单测可直接打。
3. 宽高**裸 px** 写进文档根元素 CSS 变量：`--wb-ov-w`、`--wb-ov-h`，外加 `--wb-ov-ml`（事件日志在主档
   是 `left:50%` + 负半宽居中，半宽随预算变）；`<body>` 挂 `form-<形态>` 类做可观测钩子（也给门禁日志用）。
   **只在「形态|宽×高」变了才写**（`IdentityHashMap<Document,String>` 去抖）。
4. `hud.css` 吃变量：`width: min(var(--wb-ov-w,176px), calc(100vw - 12px))` 三层保护
   （变量 → 变量 fallback 的原固定值 → vw 兜底），`max-height: var(--wb-ov-h, 原上限)`。现有 `@media`
   保底规则**保留但让位**：预算块用 id 选择器（特指度 1,0,0）压过同特指度的固定值与后面的媒体查询。

两个必须写下来的实现细节：

- **去抖键必须是文档实例，不是路径。** `SelectionPanel` 无选中时把整份 `panel.html` detach，下次选中再
  新建一份——新文档的内联样式是空的。按路径去抖会因为「键没变」跳过写入，面板永远缺尺寸。
  用 `IdentityHashMap` + 每 tick 清掉已 dispose 的键（`Document` 没覆盖 equals/hashCode，正好是实例语义）。
- **AUI 1.3.2 的 `max-*` 只认裸长度。** `CssLength.parseNumber` 对 `min(...)`/`calc(...)` 返回 null，
  `Size.clampContentExtent` 拿到 null 就**静默跳过**上限——所以 `max-height` 里只能写 `var(--x)`（`var`
  在样式解析前已被展开成字面 px）。`width`/`height` 本体走 `Size:472/480` 的 `resolveOr()`，能吃
  `min()/calc()`。这条坑是 spec 让「宽高别写 calc/min」的原因，但只对 `max-*` 成立。

## 未选中不占位

`SelectionPanel.tick()`（`src/main/java/com/yumo233/worldbox/client/ui/SelectionPanel.java:44-67`）在
`kind != SELECT_CITY && kind != SELECT_ARMY` 时调 `detach()` → `ApricityUI.removeDocument(PATH)`，
**整份 `panel.html` 文档被拆掉**，不是留一个透明占位。所以「没选中」= 文档不存在 = 宽 0，本来就是现状；
本轮补的是两件事：①选中消失瞬刻下一 tick 就 detach（原有行为，门禁 b 态验它）；②即便文档还在，
预算侧也会用 `form-hidden` 0×0 兜底。

`#panel`（`selection.html` 的左栏）在三态里**恒为 0×0**，不是缺格：`AuiHud.java:253`
`setSelectionPanelHidden(!hasSelection || snapshot.panel())` —— 有选中且 panel 开关开着时隐藏左栏、
让位给右栏（item 98 收口），无选中也隐藏。判据因此**不**断言 `#panel` 可见。

## 四档落点（G-WBOV-04 单测里写死的期望值）

| 输入（窗口@档位） | GUI 视口 | Kind.RAIL 落点 | 形态自带 cap | 小视口 cap | fits |
|---|---|---|---|---|---|
| 1537×864@1 | 1537×864 | `rail-full` 176×106 | .45×.45 | —（非小视口） | true |
| 513×288@3 | 513×288 | `rail-compact` 176×73 | .55×.40 | .38×.30 | true |
| 427×241@2 | 427×241 | `rail-narrow` 140×44 | .75×.45 | .38×.30 | true |
| 320×240@1 | 320×240 | `rail-narrow` 140×44 | .75×.45 | .38×.30 | **false**（原版地板，装不下最小 RAIL 形态） |

对照（同一函数、Kind.PERSISTENT）：1537×864 → `persistent-full` 320×104；513×288 → `persistent-micro` 176×22。
小视口判据是 `vw < 512 || vh < 300`，所以 513×288 与 512×288 都算小视口、513×300 不算。

## 改前 / 改后占宽对比

改前数据取自上一轮审计（`docs/reports/wb-overlay-audit.md`，同机位探针读数）：

| GUI 视口 | 块 | 改前 | 改后 | 说明 |
|---|---|---|---|---|
| 1537×864 | `#eventlog` | 176×106（11.5%×12.3%） | 176×106（11.5%×12.3%） | 大屏不变：观感零回归 |
| 1537×864 | `#selpanel` | 176×96（11.5%×11.1%） | 176×106 上限内（内容高度驱动，仍是 176 宽） | 宽度不变，上限从 40vh 改成预算高 |
| 427×241 | `#eventlog` | 176×73（41.2%×30.3%） | 140×44（32.8%×18.3%） | 小视口降到 rail-narrow |
| 427×241 | `#selpanel` | 176×96（41.2%×39.8%） | 140×44（32.8%×18.3%） | 同上 |
| 513×288 | `#eventlog` | 176×73（34.3%×25.3%） | 176×73（34.3%×25.3%） | 不变（rail-compact 正好等于现有降级值） |
| 513×288 | `#selpanel` | 176×96（34.3%×33.3%） | 176×73 上限内 | 高上限从 96 收到 73 |

一句话：**大屏一格不动，小屏两块的宽度与高度都收到预算愿意给的形态**，427 档把两块从
「宽占 41.2%」压到 32.8%，选中面板高度从 96 压到 44。

## 云端取证（G-WBOV-07）

- **为什么两组窗口要重启客户端**：云端窗口尺寸只能在启动时定，MDG 的 `runClient` 也吃不起
  `--width/--height`（会把首个程序参数当主类名，报 `Could not find main class or main method. Given main class: --width`）。
  所以第二组用 `ci/visual/scenario/worldbox/options-1536x864.txt`（与 `options.txt` 逐键相同，只改
  `guiScale:3` / `overrideWidth:1536` / `overrideHeight:864`）重写 `run/options.txt`，**外加**改
  `run/config/fml.toml` 的 `earlyWindowWidth/earlyWindowHeight`，然后才重启客户端。
  这两个 ci 文件是本轮仅有的越界文件，G-WBOV-08 白名单已写进去并注明理由。

  **为什么必须多改 fml.toml**：首跑（run 48167928907）只改了 options，组 2 的 `RECT-BEGIN` 仍是
  `window=854x480 guiScale=2`。查 NeoForge 早期显示窗的字节码（`fml_earlydisplay` 的 `DisplayWindow`）：
  它在 MC 主类之前就用 `glfwCreateWindow` 按 `FMLConfig` 的 `earlyWindowWidth/earlyWindowHeight`
  （默认值**正好是 854×480**）建了 GLFW 窗，MC 的 `Window` 接管的是这个窗，options 里的
  `overrideWidth/overrideHeight` 改不动它。所以窗口尺寸得从 fml.toml 这个口子下，两个口子都写。

- 组 g1：默认窗口 854×480 + `guiScale` 自动(=2) → GUI 视口 **427×240** → `rail-narrow` 140×44。
- 组 g2：1536×864 + `guiScale=3` → GUI 视口 **512×288** → `rail-compact` 176×73。
- 每组三态：a 事件日志开 + 有选中（`city:1`）／b 事件日志开 + 无选中（`select none`）／
  c `/worldbox ui hud off` + 无选中。每态取证前先 `hud off`→`hud on` **强制重建文档**，让预算接线行必然
  落进切片（去抖键是文档实例，重建即重新下发），顺带把「重建后仍按预算落位」也验了。

  选中目标用 `city:1` 而不是 `city:16`：`/worldbox setup three` 铺三城要 30~40 秒，而 scaffold 的服务端
  线程调用有 30 秒上限，回包是 `{"ok":false,"error":"timeout"}`（服务端线程照跑完，三城实际只有 #1..#3）。
  脚本不认回包，改轮询 `select "city:1"` 直到 `count=1`（最多 25 轮）才往下走。

判据 `tools/overlay_audit/wbov_overlay_gate.py`（外层 `wbov_overlay_gate.sh` 供 workflow 以 `bash` 起）：
读每态日志切片里的 `RECT-*` 块与「覆盖层预算 … form=… size=…」接线行，断言：

| 判据 | 口径 |
|---|---|
| 每块宽 ≤ 视口 50% | 「左半屏被糊住」的量化版 |
| 左半屏（x < vw/2）横向并集 ≤ 50% | 左列叠放也不能超 |
| 任两块可见浮层不相交 | 互不叠盖 |
| 每块不出屏 | x/y ≥ 0 且右/下边不越界（1.5px 取整余量） |
| 无选中时 `#selpanel` 宽 0 | b/c 态 |
| 有选中时宽度**正好等于**预算形态宽 | a 态，旧 CSS 写死 176 会被这条判出来 |
| HUD 关掉后不再写预算 | c 态 |
| 窗口/GUI 视口与组定义一致 | g2 若窗口没换成功直接红 |

**判据口径的偏离（必须写明）**：spec 写「左侧三块面板合计占宽 ≤ 视口 50%」，在 427×241 下**数学上不可达**
——事件日志 140 宽贴左（x=8）、选中面板 140 宽贴右（x=281），横向并集 280/427 = 65.6%；上一轮审计表里
那一列 11.5% / 34.3% / 41.2% 实际是**单块占宽**（176/1537、176/513、176/427），不是三块合计。
再者三块从来不会同时可见（`#panel` 与 `#selpanel` 互斥、`#panel` 恒隐藏），「三块合计」在运行时不存在。
故落地成：单块 ≤50% + 左半屏并集 ≤50% + 两两不相交 + 不出屏 + 两条占位判据。

实测（run **48177454625**，2026-12-09，六态全绿 `verdict=PASS (failures=0)`）：

| 组 | 窗口 / gui | GUI 视口 | 预算形态 | 态 | 读到的几何 |
|---|---|---|---|---|---|
| g1 | 854×480 @ gui 2 | 427×240 | `rail-narrow` 140×44 | a | `#eventlog` 140×44 @(8,26) 占宽 32.8%；`#selpanel` 140×44 @(281,26) 占宽 32.8%；接线行 `form-rail-narrow size=140x44`；左半屏并集 140/427=32.8% |
| g1 | 同上 | 427×240 | `rail-narrow` 140×44 | b | `#eventlog` 140×44 @(8,26)；左半屏并集 32.8%；`#selpanel` 未出现 |
| g1 | 同上 | 427×240 | — | c | `ui hud off` 后无 `RECT` 块（三块都拆了，不写预算） |
| g2 | 1536×864 @ gui 3 | 512×288 | `rail-compact` 176×73 | a | `#eventlog` 176×73 @(8,26) 占宽 34.4%；`#selpanel` 176×73 @(330,26) 占宽 34.4%；接线行 `form-rail-compact size=176x73`；左半屏并集 176/512=34.4% |
| g2 | 同上 | 512×288 | `rail-compact` 176×73 | b | `#eventlog` 176×73 @(8,26)；左半屏并集 34.4%；`#selpanel` 未出现 |
| g2 | 同上 | 512×288 | — | c | `ui hud off` 后无 `RECT` 块 |

两点读数佐证接线真的生效了，不是 CSS 兜底：g2 的 `#selpanel` 宽是 **176**（旧 CSS 写死 176 也等于这个值，但 g1 的
`#selpanel` 是 **140**，旧 CSS 在任何情况下都给 176，这条只有预算下发才能出来）；g2 的 `#eventlog` 高是 **73**
（等于 `rail-compact`，也等于旧的 `@media (max-height:400px)` 保底值，属于两者恰好同值，不作为独立证据）。

### 实拍（run 48189938202）

几何判据只能证明「框在哪、多大」，证明不了「框里的字有没有跑出去」，所以每组三态各存一张 PNG
（`$VB_SHOT_DIR`，随 artifact 上传）。拍摄走 `three-cities.sh` 的 `shot_valid`：非黑像素比例 < 0.99
判为半帧黑带并重拍，最多 3 次。本跑六张全是**第一次**就拿到的完整帧（`resample.tsv` 里 attempt 全为 1）。

| 文件 | 组 / 窗口 | 态 | 尺寸 | 字节 | 非黑比例 |
|---|---|---|---|---|---|
| `wbov-g1-a.png` | g1 / 854×480 @ gui 2 | 事件日志开 + 有选中 | 854×480 | 291368 | 0.9989 |
| `wbov-g1-b.png` | g1 / 854×480 @ gui 2 | 事件日志开 + 无选中 | 854×480 | 287150 | 0.9989 |
| `wbov-g1-c.png` | g1 / 854×480 @ gui 2 | HUD 全关（判据对照帧） | 854×480 | 268165 | 0.9988 |
| `wbov-g2-a.png` | g2 / 1536×864 @ gui 3 | 事件日志开 + 有选中 | 1536×864 | 754142 | 0.9988 |
| `wbov-g2-b.png` | g2 / 1536×864 @ gui 3 | 事件日志开 + 无选中 | 1536×864 | 753864 | 0.9988 |
| `wbov-g2-c.png` | g2 / 1536×864 @ gui 3 | HUD 全关（判据对照帧） | 1536×864 | 706858 | 0.9988 |

`g1-a` / `g1-b` / `g2-a` / `g2-b` 就是验收口径要的两组实拍；`*-c` 是同一机位、同一世界时间、
只关掉 HUD 的对照帧，判据拿它跟同组 b 态做逐像素比较（见下）。

### 854×480@2 下日志行全在框内吗

问题起于 RECT 读数看着像溢出：g1 的 `#eventlog` 框是 `y=26..70`，而 6 条日志行的布局盒一直排到
`y=108`。**但 `RECT` 打的是 `getBoundingClientRect()`（布局盒），不受 overflow 裁剪影响**——布局超出
不等于画出去。三条独立证据都说「被裁住了」：

1. **行矩形自己**（run 48189938202，`wbov/g1-b.txt`）：6 行 `x=14.0 w=124.0 y=42/53/64/75/86/97 h=11`。
   框宽 140 − 边框 2 − 左右 padding 10 = 128，行只有 **124** —— 少掉的 4px 是**竖向滚动条占的槽**
   （AUI 的 `ScrollLayout.measure` 只在 `content.height() > port.height() + 0.5` 时才出条，出了条
   正文宽度就被 `ScrollbarStyle.gutter` 挤窄）。也就是说引擎自己认定「内容比框高、这是滚动容器」。
2. **引擎裁剪**：`.wb-log` 是 `overflow-x:hidden; overflow-y:auto`（`hud.css`），AUI 1.3.2 对
   `overflow != visible` 的元素走 `Style.clipsOverflow()` → `RenderNode.overflowClipBox()` 拿 padding box
   压 `MaskPushNode/popMask`，子节点的绘制被硬裁在框内（`:115-133` 注释原文 "Painting and hit testing
   both read this box"）。
3. **像素对照**（判据 `check_row_clipping`）：b 态（HUD 开）与 c 态（HUD 全关）在「框下方那一带」
   逐像素比，阈值 2%：

| 组 | 行布局 vs 框 | 框内带（阳性对照） | 框下带 | 噪声带 | 结论 |
|---|---|---|---|---|---|
| g1 854×480@2 | 6 行到 y=108，框 y=26..70：整行在框内 2、跨底边 1、整行在框外 3，最大超出 38.0 px | 97.67%（框内有日志、对照帧没有 → 读法有效） | **0.00%** | 0.00% | 被裁在框内，没画到框外 |
| g2 1536×864@3 | 6 行到 y=108，框 y=26..99：整行在框内 5、跨底边 1、整行在框外 0，最大超出 9.0 px | 98.83% | **0.00%** | 0.00% | 同上 |

结论：**是「滚动/裁剪」，不是「真溢出」**。框外那一带和 HUD 全关的对照帧完全一致（0.00%，且两组的
噪声带也是 0.00%，说明这两帧之间世界画面本身没动），说明超出的日志行一个像素都没画到框外；
`overflow-y:auto` 让它们留在滚动容器里。

**代价要说清楚**：预算把 g1 的框从旧 CSS 的 176×73 收到 **140×44**，框内高 36px，标题占 12px，
所以 854×480@2 下**只有约 2 行日志完整可见**（第 3 行跨底边），而旧 CSS 在同一个视口能露约 5 行。
行没画错、也没溢出，但「事件日志在小窗口只能看两行」是这次收缩带来的行为变化。要改应该按形态调
**显示行数**（`nth-child` 那条规则）而不是把高度预算改大——改高度就回到了「糊左半屏」的老问题。
本轮不改，留待验收时定。

**首跑（run 48167928907）是红的**：`verdict=FAIL (failures=11)`，全是探针取数问题而非接线问题——选中目标写成
`city:16`（见下）导致 a 态无 `#selpanel`，组 2 窗口没换成功（只有 `window=854x480`）导致整组视口、形态全错。
修脚本后重跑即上表结果。

## 仍存在的两处确认框问题（本轮明确不做，只登记）

1. **确认框文字溢出底框**：`place.html` 的放置确认框里正文文字比底框高，长文案时文字压出框外。
   属确认框自身的排版（`place.html` + `hud.css` 的确认框段），不在「预算下发」范围内；本轮未改。
2. **确认框盖住名牌**：确认框出现时正好落在名牌（WorldBox 的名牌 DOM/精灵）上方，遮挡后排名牌。
   要动的是确认框的落位策略（避让/挪位），属产品行为；本轮未改。

两处都**仍然存在**，按 spec 只登记不修。

## 门禁

| 门禁 | 命令 | 实测（2026-12-09） |
|---|---|---|
| G-WBOV-01 | `./gradlew build --console=plain` | 合 master 后 `./gradlew clean build --console=plain` → `BUILD SUCCESSFUL in 5s`（8 tasks: 5 executed, 3 from cache），`build/libs/worldbox-1.0.0.jar` 1293559 B；再跑 `./gradlew build --console=plain` → `BUILD SUCCESSFUL in 2s`（UP-TO-DATE） |
| G-WBOV-02 | `./gradlew test --rerun-tasks --console=plain` | 合 master 后 `BUILD SUCCESSFUL in 38s`；数 `build/test-results/test/*.xml` → `files=79 tests=542 skipped=0 failures=0 errors=0`（基线 451） |
| G-WBOV-03 | `java -cp build/classes/java/main com.yumo233.worldbox.client.ui.OverlayBudgetMatrix` | `verdict=PASS (failures=0, cap-scale=1.0)` exit 0；`--cap-scale=0.5` → `verdict=FAIL (failures=31, cap-scale=0.5)` exit 1；裸 `--cap-scale` → `unknown arg: --cap-scale` exit 2 |
| G-WBOV-04 | `./gradlew test --tests '*OverlayBudgetMappingTest*'` | 11 个用例：1537×864 → `rail-full` 176×106 / 对照 `persistent-full` 320×104；513×288 → `rail-compact` 176×73（cap .38/.30）；427×241 → `rail-narrow` 140×44 fits=true；320×240 → `rail-narrow` fits=false |
| G-WBOV-05 | 同上 | `overlaySlot(PANEL,427,241,false)` → `hidden` 0×0；`(…,true)` → `rail-narrow` 140×44；选择态不影响 SELECTION/EVENTLOG 两页 |
| G-WBOV-06 | 同上 + `diff` 与 yumoai main | 断言源码字面量 512/300/0.42/0.50/0.38/0.10/0.55/0.30/`modal-tiny` 200×128 等 14 条；形态表必须 private；与 `yumoai` `origin/main` 同名文件除 package 行外逐字节一致 |
| G-WBOV-07 | `gh workflow run visual.yml -f scene=worldbox/wbov-overlay -f gate_script=tools/overlay_audit/wbov_overlay_gate.sh` | run 48177454625 `verdict=PASS (failures=0)`，六态全 `[ OK ]`（g1 `rail-narrow` 140×44 / g2 `rail-compact` 176×73）；加实拍与行溢出判据后 run 48189938202 仍 `verdict=PASS (failures=0)`，六张 PNG 进 artifact、框下带 0.00%（门禁日志全文见 `GATES.md` G325–G332 段的 G-WBOV-07 条目） |
| G-WBOV-08 | `git diff --stat origin/master...HEAD` | 11 文件全在白名单内（产品 5 + 测试 1 + `tools/overlay_audit/` 2 + 选项 A 放开的 `ci/visual/scenario/worldbox/` 2 + 本报告 1）；1911+/10-；`hud.css` 现有 id 选择器一个不少（`#c9d6e6 #d7e2f0 #e8eef7 #e8f1ff #eef3fa #ff7777 #ffd24a #log-title #panel #selpanel`），新增只有 `#eventlog` |

PR #46 的 CI 全绿：`build pass 54s`、`game-test pass 5m20s`（2026-12-09，run 48182657926）。

## 顺手记录（不是本轮引入，但要留给下一个人）

- `SandboxSimTest > perf()` 是全量跑时的墙钟 flake：首次 `test --rerun-tasks` 在
  `src/test/java/com/yumo233/worldbox/sim/SandboxSimTest.java:556`
  （`assertTrue(averageMillis < 2.0d)`）红过一次，实测 2.366 ms（同 suite 并发抢 CPU）；该文件与 `sim/`
  相对 master 逐字节相同，单独跑三次是 1.488 / 1.634 / 1.667 ms 全绿，重跑全量 0 failures。
- 云端 `visual-shot.yml` 的 `client.sh stop` 会连 Xvfb 一起杀掉（`headless.sh` 把 `VB_XVFB_PID` 写进
  `GITHUB_ENV`），**场景脚本内重启客户端前必须 `unset VB_XVFB_PID`**，否则第二组没显示器。
- `client.sh start` 会 `: >"$VB_RUN_LOG"` 清空日志 → 组 1 的切片与整份日志必须在停客户端**之前**落盘。
- `/worldbox setup three` 要 30~40 秒，超过 scaffold 服务端线程调用的 30 秒上限：回包是
  `{"ok":false,"error":"timeout"}`，但服务端线程会把铺城跑完（回执之后才进服务端日志）。所以门禁脚本
  **不能按回包判 setup 完成**，要用可观测状态（这里轮询 `ui select "city:N"` 的 `count=1`）判到位；
  铺出来的城 id 从 #1 开始，写 `city:16` 之类会静默选中 0 个。
- NeoForge 开发客户端的窗口尺寸由 `config/fml.toml` 的 `earlyWindowWidth/earlyWindowHeight` 定
  （`fml_earlydisplay` 的 `DisplayWindow` 先建窗，MC 接管），`run/options.txt` 的
  `overrideWidth/overrideHeight` 在早期显示窗存在时不生效——云端换窗口尺寸要两个口子一起写。

## 复现

```bash
./gradlew build --console=plain
./gradlew test --rerun-tasks --console=plain
java -cp build/classes/java/main com.yumo233.worldbox.client.ui.OverlayBudgetMatrix
java -cp build/classes/java/main com.yumo233.worldbox.client.ui.OverlayBudgetMatrix --cap-scale=0.5
# 云端两组窗口 × 三态（约 10 分钟；结果以 gate 的 verdict= 行为准）
gh workflow run visual.yml --ref YuMo-233/overlay-budget-wire \
  -f scene=worldbox/wbov-overlay -f gate_script=tools/overlay_audit/wbov_overlay_gate.sh
# 产物：wbov/*.txt 是 RECT 切片，shots/*.png 是六张实拍（g1/g2 × a/b/c）
# 下载产物后本地重跑判据（不入库的临时目录）；有 shots 时会连像素读数一起出
VB_SHOT_DIR=/path/to/shots python tools/overlay_audit/wbov_overlay_gate.py /path/to/wbov
```
