# 外交面板被裁：宽度自适应 + 框判据

## 一句话

外交面板从「固定 460 逻辑像素宽、居中后左右各出屏」改成「宽度 = min(460, 视口宽−16)、
高度 = min(320, 视口高−top−8)」，列宽与行内文字跟着可用宽度走；顺带修掉写信区
「换事项」按钮标签画到框外的毛病；`ui-gate.sh` 增加「面板框整个在视口内」判据，
读数取 AUI 外部调试协议的 `DOM.getBoxModel`，不看像素。

## 病因（两处，别混）

1. **面板出屏**。`.wb-diplo` 写死 `width: 460px; margin-left: -230px`。460 = 两列 220×2 +
   列间 8 + 左右 padding 6×2（`box-sizing: border-box`）。云端 854×480 + GUI 2 的逻辑视口是
   427×240，460 居中后左缘 `(427−460)/2 = −16.5`：左边「Diplomacy」只剩 `plomacy`，右边露出
   被切碎的第二列。竖直方向旧规则 `@media (max-height:400px)` 给 `top:8` + `max-height:260`，
   底边 268 > 240，写信区键位提示也出屏。
2. **按钮标签出框**。`.wb-btn { width:44px }` / `.wb-btn-mini { width:22px }` 写死，而 AUI
   的按钮文字默认换行、也没有 `overflow` 约束：en 标签「Next subject」在 22px 框里排成
   `Nex / t / subj / ect` 四行，后两行直接画到 14px 高的按钮框外面。**这个缺陷跟面板出屏
   无关**——面板缩回视口后它就露在马脚（修复前的证据里屏幕右边那些 `Ne` / `t` / `su` / `ec`
   就是它被屏幕边裁掉的样子）。

## 怎么改

### 面板尺寸（CSS 自适应 + Java 只下发高度）

`src/main/resources/worldbox/pages/hud/hud.css`：

| 选择器 | 改后 | 为什么 |
|---|---|---|
| `.wb-diplo` | `width: min(460px, calc(100vw - 16px))`；`margin-left: max(-230px, calc(8px - 50vw))`；`max-height: var(--wb-diplo-h, 320px)`；`top: var(--wb-diplo-top, 20px)` | 视口 ≥476 时仍是 460 居中（−230 生效），更窄时贴左边距 8 |
| `.wb-diplo-col` | `flex: 1 1 0; min-width: 0`（删 `width:220px`） | 两列均分内容区，滚动条宽度自动让开 |
| `.wb-diplo-text` | `flex: 1 1 auto; min-width: 0`（删 `width:118px`） | 行内文字跟可用宽度走（同 `.wb-val` 的既有写法） |
| `@media (max-width: 360px)` | `.wb-diplo-cols` 改 `flex-direction: column`，列 `flex: 0 0 auto` | 再窄就折单列 |

`width` 走 `CssLength.resolved`，`min()/calc()/vw` 都能算；`margin-left` 走
`Box.resolveMarginLength → Size.resolveLength → CssLength`，同样支持、也允许负值。

**高度不能写在 CSS 里**：`max-height` 走 `Style.numberValue()`（`layout/Flex.java:957
resolveMaxMainSize`、`layout/Size.java:578 clampContentExtent`），只吃裸 px / `var()`，
`calc()` 与 `min()` 会被静默跳过（hud.css 头部已有同样结论）。所以
`src/main/java/com/yumo233/worldbox/client/ui/DiplomacyScreen.java` 每帧（`init()` 与 `tick()`
里 `paint()` 之前）调 `applyViewportBudget()`：读 `document.getViewportSize()` 得 vw/vh，
按去抖键 `vw+"x"+vh` 变了才往 documentElement 写 `--wb-diplo-top` 与 `--wb-diplo-h`。
算式拔成纯函数 `DiplomacyPanelBudget.vertical(vh)`（`top = vh<=400 ? 8 : 20`、
`maxHeight = max(32, min(320, vh - top - 8))`），因为单测 classpath 没有 Minecraft，
`DiplomacyScreen` 在单测里编译不了（先例：`OverlayBudget`、`CameraDragMath`）。

验算：427×240 → 宽 411、左缘 8、top 8、高 224、底边 232；480×270（1080p + GUI 4）→ 宽 460、
左缘 10、高 254、底边 262。1080p/GUI4 的横向其实放得下 460（左缘 10），真正显眼的是上面第 2 条。

### 按钮标签

- `.wb-btn` 补 `white-space: nowrap; overflow: hidden`：字数放不下宁可截断，也不许画到框外。
- `.wb-btn-mini` 从写死 22px 改成按内容撑开：`width: auto; min-width: 22px; padding: 0 4px`，
  同 `.wb-setup .wb-preset` 的既有写法。en 的 `Accept` / `Reject` / `Counter` / `Next subject`
  全都超过 22px，这一改等于把外交面板 24 个行内小按钮一起救了。
  （`.wb-setup .wb-btn-mini` 的大档覆盖仍是 `width:44px`，媒体查询写在后面，照样胜出。）

### 设置页孤括号（另一条活）

`01-setup-scale2.png` 里「世界大小：1024（128~2048，开局后锁死）」在 50% 半宽列里差一个全角
`）` 放不下，括号孤零零落到第二行。AUI 的折行（`style/Text.java` `wrapHardLine` /
`isCjkBreakOpportunity`）只在空格、连字符、CJK 字符**之后**给断点，**没有句末标点禁则**，
所以只要 `）` 是溢出那个字符就必然单独成行——微调列宽治不了根。

改法不是挪宽度，而是让这一行不再贴着临界值：`src/main/java/com/yumo233/worldbox/game/GameRules.java`
把世界大小那行的 note 去掉（`appendLine(builder, "世界大小", worldSize, WORLD_SIZE_MIN + "~" + WORLD_SIZE_MAX)`），
行文本变成 `世界大小：1024（128~2048）`。信息不丢：`src/main/resources/worldbox/pages/hud/setup.html`
底部的 `ui-rule-hint` 本来就写着「世界大小 / 种子开局后锁死；开下一局会按种子重建整张沙盘…」。
种子那行仍保留「0 为随机，开局后锁死」，实测单行放得下。

**证据换位**：设置页现在默认只露六张预设卡（规则行收进 `#ui-advanced`），01 看不到规则行，
所以场景另拍一张 01b（427×240 窄档下点开高级设置）。

## 门禁怎么判

- 场景侧抓读数：`ci/visual/aui_dom.py borderbox <选择器>` 走 ApricityUI 外部调试协议
  （`Target.list → Target.attach → DOM.query → DOM.getBoxModel`）取 **border 框**（不是 content 框，
  溢出要看真正画出来的边）。单位是 GUI 逻辑 px：`diplomacy.html` / `setup.html` 都是
  `<meta name="aui-viewport" content="mode=gui">` 文档，`renderScale` 恒 1，和 `NN 视图` 里的
  `width/height` 同一坐标系。
- **为什么必须在场景里抓**：视觉工作流先停客户端、再跑判据脚本，判据跑起来时 DOM 已经没了。
  所以读数由 `ui-shots.sh`（`panel_box` / `dom_box`）当场写进 `ui-shots-readings.txt`，判据只解析文本。
- 判据侧 `ci/visual/scenario/worldbox/ui-gate.sh` 的 `assert_box` 四种判法：
  `viewport`（框整个在视口内）、`within`（子框在父面板框内）、`minw`（框宽 ≥ 门限）、
  `maxh`（框高 ≤ 门限）。读数「没抓到」、缺行、解析失败一律算 FAIL，不许静默跳过。
- 新增/扩的断言：01b 设置面板在视口内、01b `#rule-line-0` 框高 ≤ 20（一行 13、折行 26）、
  10/11 外交面板在视口内、10 `#type-prev` 宽 ≥ 30 且没被挤出面板、11 `#ui-send` 宽 ≥ 60
  且没被挤出面板（确认态标签是整句，写死 44px 会截成 `onfirm de`）。
- 门禁条目落在根 `GATES.md` 的「外交面板自适应（item177，G386 ~ G391…）」小节。

## 云端读数（run 48222336796，head ee87fdb）

产物 artifact `visual-worldbox-123`（`worldbox/ui-shots/{shots/,ui-shots-readings.txt,ui-gate-assertions.txt,ui-shots-session1.log}`），
判据 **61 PASS / 0 FAIL**。视口都是 427×240（854×480 设备像素 + GUI 缩放 2）：

| 视图 | DOM.getBoxModel 的 border 框 | 判据 |
|---|---|---|
| 10 面板 | `8 8 411 224` | 在 427×240 内（右缘 419、底边 232） |
| 10 换事项按钮 `#type-prev` | `341 173 66 14` | 宽 66 ≥ 30；右缘 407 ≤ 面板右缘 419 |
| 11 面板 | `8 8 411 224` | 在视口内 |
| 11 确认按钮 `#ui-send` | `15 209 200 14` | 宽 200 ≥ 60；右缘 215 ≤ 419 |
| 01b 设置面板 `#setup` | `13 4 400 211` | 在视口内 |
| 01b 世界大小行 `#rule-line-0` | `20 49 193 13` | 框高 13 = 一行（折行会是 26） |

修复前同一场景（run 48194226461）：面板左缘 −16.5、底边 268 > 240，左右两边各切掉约 16 逻辑 px。

截图（`docs/debug_shots/` 已 gitignore，路径供本机看）：

- `docs/debug_shots/ui-cloud/10-diplomacy-panel.png` —— 面板完整，两栏标题都在界内
- `docs/debug_shots/ui-cloud/11-diplomacy-confirm.png` —— 确认按钮整句「Click again to confirm declaration of war」装在按钮里
- `docs/debug_shots/ui-cloud/01-setup-scale2.png` —— 默认简单档（六张预设卡）
- `docs/debug_shots/ui-cloud/01b-setup-advanced-scale2.png` —— 427 窄档下展开高级设置，`世界大小：1024（128~2048）` 单行

## 坑

- `max-height` / `max-width` 只认裸长度：写 `calc()` / `min()` 会被**静默忽略**，不报错。
  要自适应就用 `var()` + Java 下发裸 px（或用 `width`，那条走 CssLength 全支持）。
- 视觉工作流里判据脚本晚于客户端退出，凡是要读 DOM 的东西都得在场景里落地成文本。
- 云端 runner 没有 `websocket-client`，所以 `ci/visual/aui_dom.py` 是纯标准库搓的 WS 客户端。
- Windows 本地跑判据脚本核对中文时 `tee` 出来的是控制台码页，断言文件里中文会变非法 UTF-8；
  云端 UTF-8 正常，本地核对按字节读、别用直接 print。
- 单测 classpath 没有 Minecraft：碰 `DiplomacyScreen` 的算式要拔成纯函数再加单测。
