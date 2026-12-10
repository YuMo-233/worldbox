# 确认框提示按词换行（Item 138 断词）

- 工单：① 修「`Right-click` 被断成 `Right-c` / `lick`」；② 把「词有没有从中间断」变成可判读的门禁读数。
- 分支 `YuMo-233/fix-rightclick`（PR 见文末，base `master`，起点 `2bb483d`）。
- 本机零 JVM：所有读数来自云端 `visual.yml`，本机未起客户端、未占 mcgate。
- 范围：`hud.css` / `place.html` / `HudResources.UI_VERSION` / `PlacementConfirmHud`+`ViewCommands` 的读数 / 场景脚本断言。
  判据常量一个字未动；窄档（427×240）确认框压事件日志那条**本单不碰**（另案）。

## 结论（一句话）

`Right-click` 被切开不是「宽度不够」也不是「字号太大」，而是 AUI 1.3.2 的 `word-break: break-all` 把**每个非 CJK 字符**都当断点：
把 `.wb-place .wb-hint` 改回 `word-break: normal`、再用 place.html 的 `<meta name="aui-hyphen-break" content="none">` 关掉连字符断点，说明行就按词换行了；
两条改动都是 AUI 源码里的确定性行为，不是「写了 CSS 碰运气」——判据由新增的 `G-PCF-08` 逐行读 AUI 真正排出来的文字给出红/绿。

## 1. 根因：AUI 到底怎么断行（读的是 AUI 源码，不是我们自己的 CSS）

AUI 1.3.2（`com.sighs:ApricityUI-neoforge-1.21.1:1.3.2` 的 sources）里断行只有一条路径 `com/sighs/apricityui/style/Text.java` 的 `wrapHardLine`：
逐码点往一行里装，记录「最后一个可断点」`lastBreak`；装不下就断在 `lastBreak`（并吞掉断点字符），**一个断点都没有时按字符硬断**（`resolvedEnd = lineEnd`）。
断点只有两类来源：

| 判定 | 条件 | 对本页的影响 |
|---|---|---|
| `isPreferredBreakChar` | `white-space: normal/pre-line` 下的空格、CJK 码点，以及 `text.hyphenBreak` 为真时的 `-` / `‐` | `Right-click` 的连字符是首选断点 → 行尾刚好卡在这里就断成 `Right-` / `click` |
| `isBreakAllOpportunity` | **仅当** `word-break: break-all` 且该码点不是 CJK | 每个字母都是断点 → `Right-c` / `lick`（**本单的原始现象**） |

属性表这边（`com/sighs/apricityui/style/CssString.java`）：`word-break` 只认 `normal` / `break-all` / `keep-all`，其余（含 `break-word`）一律规范化成 `normal`；**没有 `overflow-wrap`**。
`hyphenBreak` 不是元素级 CSS，而是文档级开关：`Text.java:379` 赋值为 `element.document == null || element.document.allowsHyphenBreak()`，
文档值来自 `<meta name="aui-hyphen-break">`（`Document.java` 的 `parseHyphenBreak`，`none/off/false/no/0/disable/dismiss` → false）。

**所以只改 `word-break: normal` 还会剩半个 bug**：`... · Right-click / ESC = cancel` 在 208px 宽下第一行正好卡在连字符附近，会变成 `... · Right-` / `click / ESC = cancel`。
必须同时关文档级连字符断点。两处都改了才是「按词换行」；判据 `G-PCF-08a/08b` 分别盯这两种断法。

文案本身**已经是 lang 键**（Item 175 口径满足）：`en_us.json:86 worldbox.hud.place.tip_preview = "Left-click elsewhere = move preview · Right-click / ESC = cancel"`、
`zh_cn.json:86 worldbox.hud.place.tip_preview = "左键别处 = 挪预览 · 右键 / ESC = 取消"`；页面里是 `<translation>` 节点，由 `PlacementConfirmHud` 每 tick 按当前语言写进 `#place-tip`。

## 2. 修法

1. `src/main/resources/worldbox/pages/hud/hud.css`：`.wb-place .wb-hint` 的 `word-break: break-all` → `word-break: normal`（`white-space: normal`、`max-width: 208px` 保持原样）。
2. `src/main/resources/worldbox/pages/hud/place.html`：加 `<meta name="aui-hyphen-break" content="none">`（文档级，只影响这一页）。
3. `HudResources.UI_VERSION` `14` → `15`：页面与 css 变了必须升版本，否则老客户端不会重拷（`ensureExtracted()` 只比 `version.txt` 与版本号）。
4. `PlacementConfirmHud` / `PlacementHudLayout` 里描述「AUI 侧靠 break-all」的注释同步改成 `normal` + 关连字符断点。

**没选的两条路**（工单列了，这里记为什么没走）：
- 拆成两个独立文本行元素：现在一行排得下（`Right-click / ESC = cancel` 单独一行），拆元素会把面板撑高一行、且中文档同样得改版面；根因既然在断行规则，改规则比改结构小。
- 缩字号：工单明禁，且字号变小只是把断点推到别处，`break-all` 还在，换个语言或换个落点坐标又会切词。

**怎么知道 meta 真生效了（不是碰巧放得下）**：`G-PCF-08b`（没有一行以连字符结尾）就是给这个开关上的保险。旧的 `break-all` 产物第一行能塞到 `… · Right-c`，说明 `… · Right-` 一定放得下；如果连字符断点还开着，`normal` 下就会优先断在 `Right-`，08b 必红。新产物两档 08b 全 PASS 且第一行停在 `·`，说明 `aui-hyphen-break=none` 真被 Document 吃到了。

## 3. 新增门禁读数：AUI 真正排出来的行

AUI 1.3.2 没有可读的 DOM 文本端点（`ExternalDebugServer` 是 dev 用的 WebSocket JSON-RPC），所以读数由本 mod 自己打：

- `PlacementConfirmHud`：每 tick 在 `applyLayout()` 之后用 AUI 的 `Text.wrap(element).lines()` 取 `#place-hint` / `#place-tip` **与绘制同一份缓存**的换行结果，
  volatile 换引用存下（`hintWrapLines()` / `tipWrapLines()`）；本帧量不出宽度（`getBoundingClientRect().width <= 0`）时保留上一次读数，不倒空；
  `detach()` 与「强制兜底」分支清空，面板不在时不给出过期读数。
- `ViewCommands.placeInfo()`（`/worldbox view place info`）：逐行打印 `WRAP-place-tip n=<行数>` 与 `WRAP-place-tip i=<行号>/<n> text=<这一行的文字>`。
- 场景 `ci/visual/scenario/worldbox/place-confirm-look.sh` 新增 `G-PCF-08`，只认**刚出预览那一次**读数（确定之后说明行换成 `tip_idle`，本来就没有 `Right-click`，拿它判会假绿）：
  - `G-PCF-08a` 没有一行停在 `Right-c`（旧 `break-all` 的断法）
  - `G-PCF-08b` 没有一行以连字符结尾（只改 `word-break`、不关连字符断点会停在 `Right-`）
  - `G-PCF-08c` 至少一行含完整的 `Right-click`
  - 三条都对「读不到 `WRAP-` 行」判红（门禁断档不许当绿）

## 4. 云端读数：旧产物判红、新产物判绿

四份 run 都是 `gh workflow run visual.yml -R YuMo-233/worldbox --ref <分支> -f scene=worldbox/place-confirm-look -f seed=20261206 -f gate_script=ci/visual/scenario/worldbox/place-look-gate.sh`（宽档再加 `-f scenario_args=--wide`）。判据脚本只汇总不判红（`exit 0`），红绿看 `place-look-assertions.txt` 里的 `FAIL` / `PASS` 行。

### 4.1 旧实现（`word-break: break-all`，只加了读数）：判红

分支 `YuMo-233/item138-wrap-probe`，head `3dc0101`（只含读数与断言，**排版一个字没改**）：

| 档位 | run | artifact | 读数 |
|---|---|---|---|
| 窄 GUI 427×240（`vw=427 vh=240`） | [48470171832](https://github.com/YuMo-233/worldbox/actions/runs/48470171832) | `visual-worldbox-242` | 见下 |
| 宽 GUI 768×432（`vw=768 vh=432`） | [48470188036](https://github.com/YuMo-233/worldbox/actions/runs/48470188036) | `visual-worldbox-243` | 见下 |

两档逐字同款（`place-look-assertions.txt` 原文）：

```
  读数 #place-tip 行数=2
    | Left-click elsewhere = move preview · Right-c
    | lick / ESC = cancel
FAIL （G-PCF-08a）没有一行停在 Right-c（词中间不许断） 实得=1 = 0
PASS （G-PCF-08b）没有一行以连字符结尾（停在 Right- 也算断词） 实得=0 = 0
FAIL （G-PCF-08c）至少一行含完整的 Right-click 实得=0 >= 1
```

读数与主人图上看到的一模一样：`Right-c` / `lick`。这是**旧排版自己的读数**，不是靠人眼看图推的 —— 断词从此可判。

### 4.2 修完：判绿

分支 `YuMo-233/fix-rightclick`，head `c815c59`（`word-break: normal` + `aui-hyphen-break=none` + `UI_VERSION 15`）：

| 档位 | run | artifact | 读数 |
|---|---|---|---|
| 窄 GUI 427×240（`vw=427 vh=240`） | [48470879284](https://github.com/YuMo-233/worldbox/actions/runs/48470879284) | `visual-worldbox-245` | 见下 |
| 宽 GUI 768×432（`vw=768 vh=432`） | [48470903623](https://github.com/YuMo-233/worldbox/actions/runs/48470903623) | `visual-worldbox-246` | 见下 |

两档逐字同款：

```
  读数 #place-tip 行数=2
    | Left-click elsewhere = move preview ·
    | Right-click / ESC = cancel
PASS （G-PCF-08a）没有一行停在 Right-c（词中间不许断） 实得=0 = 0
PASS （G-PCF-08b）没有一行以连字符结尾（停在 Right- 也算断词） 实得=0 = 0
PASS （G-PCF-08c）至少一行含完整的 Right-click 实得=1 >= 1
```

**排版只换了断点，框没动**（与修复前逐位同值）：

| 元素 | 宽档 | 窄档 |
|---|---|---|
| `#place` | `(274.0,309.1,220.0,70.9)` | `(103.5,86.1,220.0,70.9)` |
| `#place-hint` | `(280.0,313.1,208.0,22.0)` | `(109.5,90.1,208.0,22.0)` |
| `#place-tip` | `(280.0,337.0,208.0,22.0)` | `(109.5,114.0,208.0,22.0)` |

其它门禁不回归：宽档 `结论：已执行的断言全 PASS`（无 FAIL、无 SKIP）；窄档唯一的 FAIL 仍是 `FAIL 确认框与 #eventlog 无交叠（不被压住） 实得=1 = 0` —— 那是 427 宽下 `#eventlog` 与 220 宽居中框的几何必然（见 `GATES.md` G481），本单按工单要求不碰。

产物落盘（图只存盘未回看）：

- 断言与日志：`C:\Users\Administrator\orca\workspaces\小游戏mod\dragonfish\.tmp-item138\artifacts\<run-名>\visual-worldbox-<号>\worldbox\place-confirm-look\`
- PNG（`place-look-confirm.png` 就是确认框那张）：`C:\Users\Administrator\orca\workspaces\小游戏mod\dragonfish\docs\debug_shots\item138-word-break\<run-名>\`


## 5. 没动的东西

- 判据常量一个没改：`G-PCF-03/04/05/07` 全部沿用。
- 窄档「确认框压事件日志」（`FAIL 确认框与 #eventlog 无交叠`）是**视口档位的几何必然**（推导见 `docs/reports/item138-place-confirm-look-evidence.md` §2 与 `GATES.md` G481），本单不碰，主人在单独决定。
- 文案没改字：还是 lang 键里的原句，只改排版。

## 6. 交付

- 分支 `YuMo-233/fix-rightclick`，head `c815c59`（读数与断言 `3dc0101`、修复 `c815c59`、报告补充），PR [#83](https://github.com/YuMo-233/worldbox/pull/83)「确认框提示按词换行」，base `master`，**未自合**。
- 旧实现对照分支 `YuMo-233/item138-wrap-probe`（head `3dc0101`，只含读数与断言，排版未改）。
- 云端 run：窄 48470171832（探针，判红）/ 48470879284（修复，判绿）；宽 48470188036（探针，判红）/ 48470903623（修复，判绿）。
- artifact 绝对路径（图只存盘未回看，`place-look-confirm.png` 即确认框那张）：
  - `C:\Users\Administrator\orca\workspaces\小游戏mod\dragonfish\.tmp-item138\artifacts\probe-narrow-48470171832\visual-worldbox-242\worldbox\place-confirm-look\`
  - `C:\Users\Administrator\orca\workspaces\小游戏mod\dragonfish\.tmp-item138\artifacts\probe-wide-48470188036\visual-worldbox-243\worldbox\place-confirm-look\`
  - `C:\Users\Administrator\orca\workspaces\小游戏mod\dragonfish\.tmp-item138\artifacts\fix-narrow-48470879284\visual-worldbox-245\worldbox\place-confirm-look\`
  - `C:\Users\Administrator\orca\workspaces\小游戏mod\dragonfish\.tmp-item138\artifacts\fix-wide-48470903623\visual-worldbox-246\worldbox\place-confirm-look\`
  - PNG 副本：`C:\Users\Administrator\orca\workspaces\小游戏mod\dragonfish\docs\debug_shots\item138-word-break\<run-名>\`
- 门禁：主检出 `D:\app\小游戏mod\GATES.md` 末尾追加 **G490 / G491 / G492**（本单开工时文件末尾是 G482，写条目时已有别的工单把 G483–G489 占掉，故编号顺延到最大号 +1）。

