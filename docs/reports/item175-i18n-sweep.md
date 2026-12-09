# Item 175 阶段一：HUD 可见文案全走翻译键

**性质**：国际化改造（工单 Item 175 第一阶段 A/B/C）。
**分支/入口**：`YuMo-233/eventlog-i18n`，语言文件 `src/main/resources/assets/worldbox/lang/{zh_cn,en_us}.json`。
**日期**：2026-12-09。

## 一句话结论

**HUD 里所有给人看的文字都改成了 `Component.translatable(...)` / `<translation>` 键，中英两份语言文件的键集合完全一致（各 194 键），并加了 `LangKeysTest` 防漂移。** 静态 HTML 没有用 `data-i18n` + Java 扫描，而是用 ApricityUI 1.3.2 原生的 `<translation>key</translation>`（布局/测量期实时求值，换语言与资源重载自动生效，且 `diplomacy.html` 早已是这个写法）。

## 一、逐文件：改掉的硬编码 → 新键

### `src/main/java/com/yumo233/worldbox/client/ui/AuiHud.java`

| 原硬编码（位置） | 新键 |
|---|---|
| `"已暂停"`（`updateStatus`，速度 chip） | `worldbox.hud.status.paused` |
| `snapshot.speed() + " 倍"`（`updateStatus`） | `worldbox.hud.status.speed`（`%s 倍` / `%sx`） |
| `String.format(Locale.ROOT, "%.1f 秒换天", …)`（`updateStatus`） | `worldbox.hud.status.countdown`（`%s 秒换天`；小数仍由 `oneDecimal` 按 `Locale.ROOT` 格式化后当参数） |
| `cities + " 座"`（`updateStatus`） | `worldbox.hud.status.cities`（`%s 座`） |
| `armies + " 支"`（`updateStatus`） | `worldbox.hud.status.armies`（`%s 支`） |
| `"等待"`（`phaseChip`，两种情况） | `worldbox.hud.phase.waiting` |
| `"选点 " + placed + "/" + participants`（`phaseChip`） | `worldbox.hud.phase.placing`（`选点 %s/%s`） |
| `"暂停·剩 " + survivors + " 国"`（`phaseChip`） | `worldbox.hud.phase.paused` |
| `"进行·剩 " + survivors + " 国"`（`phaseChip`） | `worldbox.hud.phase.running` |
| `"结束·剩 " + survivors + " 国"`（`phaseChip`） | `worldbox.hud.phase.ended` |
| `"城市 #" + id + "（已不存在）"`（`updateSelection`） | `worldbox.hud.selection.city_gone`（`城市 #%s（已不存在）`） |
| `"城市 #" + city.id() + " " + city.name()`（`updateSelection`） | `worldbox.hud.selection.city_named`（`城市 #%s %s`） |
| `"军队 #" + id`（`updateSelection`） | `worldbox.hud.selection.army` |
| `"未选中"`（`updateSelection`） | `worldbox.hud.selection.none` |
| `army.marching() ? "是" : "否"`（`updateSelection`） | `worldbox.hud.yes` / `worldbox.hud.no` |
| `"无"`（target 空、`polityName()`、`cityName()` 的 `cityId==0` 分支） | `worldbox.hud.none` |
| `setText(...)` 的空值兜底 `"-"`、`clearRows` 的清行 `"-"` | `worldbox.hud.dash` |

另外：状态/选中的去抖键前面加了 `HudText.language()` —— 数字没变但语言换了时也会重写 DOM。

### `src/main/java/com/yumo233/worldbox/client/ui/GameSetupScreen.java`

| 原硬编码 | 新键 |
|---|---|
| `"第 " + state.round() + " 局"` | `worldbox.hud.setup.round`（`第 %s 局`） |
| `"第 " + state.day() + " 天"` | `worldbox.hud.setup.day` |
| `state.speed() == 0 ? "已暂停" : state.speed() + " 倍"` | `worldbox.hud.setup.speed_paused` / `worldbox.hud.setup.speed` |
| `"你是房主/上帝：能改规则、能开局"` / `"只有房主或上帝能改，你只能看"` | `worldbox.hud.setup.role_host` / `worldbox.hud.setup.role_player` |
| `"选点中 " + placed + "/" + participants`（`phaseText`） | `worldbox.hud.setup.phase.placing` |
| `"进行中（暂停）"` / `"进行中"` / `"已结束"` / `"等待开局"`（`phaseText`） | `worldbox.hud.setup.phase.{paused,running,ended,waiting}` |
| `"还剩 " + n + " 人没选"` / `"剩 " + n + " 国"`（`survivorsText`） | `worldbox.hud.setup.unplaced` / `worldbox.hud.setup.survivors` |
| `"true".equalsIgnoreCase(value) ? "开" : "关"`（`paintInputs`） | `worldbox.hud.on` / `worldbox.hud.off` |
| `ui-msg` 空值 `"-"` | `worldbox.hud.dash` |

### `src/main/java/com/yumo233/worldbox/sandbox/SetupSites.java` + 新增 `client/setup/SetupHint.java`

`SetupSites.hint(Reason, int, int)` 原来直接拼中文。这个类在 `sandbox` 包、**客户端和服务端共用**，在里面调 `Component.translatable(...)` 在服务端会按服务端语言解析（服务端一般是 en_us），所以拆成「只给键」：

- `SetupSites.hintKey(Reason)` → `worldbox.setup.hint.{ok,out_of_bounds,water,too_steep,too_near}`
- `SetupSites.hintDistance(int distance, int settleMinDistance)` → `distance < 0` 时换成规则里的最小间距
- `SetupHint.of(...)` / `SetupHint.drop(...)`（新文件，客户端专用）负责把键 + 参数解析成整句

| 原硬编码 | 新键 |
|---|---|
| `"可建立部落"` | `worldbox.setup.hint.ok` |
| `"不可建立：超出沙盘"` | `worldbox.setup.hint.out_of_bounds` |
| `"不可建立：水里"` | `worldbox.setup.hint.water` |
| `"不可建立：坡太陡"` | `worldbox.setup.hint.too_steep` |
| `"不可建立：离城 N 格太近"` | `worldbox.setup.hint.too_near`（`%s`） |
| `"落点 (x, z)：" + …` | `worldbox.hud.place.hint_blocked`（`落点 (%s, %s)：%s`）/ `worldbox.hud.place.hint_drop` |

调用点全部跟着改：`client/setup/SetupClientState.java:87`（悬停提示）、`client/setup/PlacementConfirmHud.java`、`client/setup/PlacementOverlay.java`、`sandbox/SetupService.java`（服务端聊天回执单独解析一次，见「剩余硬编码」）。

### `src/main/java/com/yumo233/worldbox/client/setup/PlacementConfirmHud.java` / `PlacementOverlay.java`

| 原硬编码 | 新键 |
|---|---|
| `"移动鼠标选个地方"` | `worldbox.hud.place.hint_free` |
| `"点「确定」在这里建部落"`（并入落点句） | `worldbox.hud.place.hint_drop` |
| `"左键别处 = 挪预览 · 右键 / ESC = 取消"` | `worldbox.hud.place.tip_preview` |
| `"左键单击 = 只挪预览，不建城"` | `worldbox.hud.place.tip_idle` |
| `"右键 / ESC 取消 · 左键点别处挪预览"`（兜底渲染） | `worldbox.hud.place.tip_preview_fallback` |
| `"左键单击只挪预览（不建城），点「确定」才建部落"`（兜底渲染） | `worldbox.hud.place.tip_idle_fallback` |
| `"确定"` / `"取消"`（兜底按钮） | `worldbox.hud.place.confirm` / `worldbox.hud.place.cancel` |

### `src/main/java/com/yumo233/worldbox/client/ui/EventLogPanel.java`

无硬编码中文（`worldbox.log.*` 键早就是好的）。只补了一处：去抖键加 `HudText.language()`，否则换语言时事件序号没变、整块日志停在上一语言。

### 6 个 HUD 页面（`src/main/resources/worldbox/pages/hud/`）

| 文件 | 改动 |
|---|---|
| `status.html` | `<title>` → `worldbox.hud.status.title`；`#phase` 初值 → `worldbox.hud.phase.waiting`；天数 chip 拆成 `<translation>worldbox.hud.day.prefix</translation> <span id="day" class="wb-num">0</span> <translation>worldbox.hud.day.suffix</translation>`；`#cities`/`#armies` 的 "0 座"/"0 支" 改成纯 `0`（Java 每 tick 写整句） |
| `selection.html` | `<title>` → `worldbox.hud.selection.title`；`#title` → `worldbox.hud.selection.none`；`#hint` → `worldbox.hud.selection.hint`；13 个 `.wb-key` 标签 → `worldbox.hud.row.{polity,population,food,troops,happiness,tech,tier,walls,territory,home,target,marching,position}` |
| `panel.html` | `<title>` 与 `#sel-title` → `worldbox.panel.title`；12 个 `lb-*` 标签 → `worldbox.panel.{city,polity,population,troops,walls,food,alliance,strength,home,target,march}`（`lb-apolity` 复用 `polity`） |
| `place.html` | `<title>` → `worldbox.hud.place.title`；`#place-hint` → `worldbox.hud.place.hint_free`；`#place-tip` → `worldbox.hud.place.tip_idle`；`#place-confirm` / `#place-cancel` → `worldbox.hud.place.confirm` / `cancel`（按钮文字 Java 不写，纯靠 `<translation>` 实时翻译） |
| `setup.html` | `<title>` 与 `#ui-title` → `worldbox.hud.setup.title`；`#ui-phase` → `worldbox.hud.setup.phase.waiting`；`#ui-round`/`#ui-day`/`#ui-survivors`/`#ui-speed` 初值 → `worldbox.hud.dash`（这些节点 Java 每帧带参数写，静态解析不了）；5 个按钮 → `worldbox.hud.setup.{start,next,end,pause,resume}`；两个 `.wb-title` → `worldbox.hud.setup.rules` / `rules_edit`；6 个规则标签 → `worldbox.hud.setup.rule.*`；`#input-godToolsEnabled` → `worldbox.hud.off`；6 个 `apply-*` 按钮 → `worldbox.hud.setup.change` / `toggle`；`#ui-rule-hint` → `worldbox.hud.setup.rule_hint` |
| `eventlog.html` | `<title>` 与 `#log-title` → `worldbox.log.title`（复用已有键） |

`hud.css` 一行没动；`<html lang="zh-CN">` 保留（元数据，不是可见文案）。

### 语言文件

`zh_cn.json` / `en_us.json` 各新增 83 条 `worldbox.hud.*` / `worldbox.setup.hint.*` 键，删掉 1 条没人用的 `worldbox.hud.selection.city`；两份各 194 键、键集合完全一致。

## 二、静态 HTML 的机制选型：为什么用 `<translation>` 而不是 `data-i18n` + Java 扫描

工单 B 节给的方案是「元素加 `data-i18n`，Document 就绪和资源重载后各扫一遍 `setTextContent`」。实际选了 AUI 原生标签，理由：

1. **AUI 1.3.2 原生支持，且是布局/测量期实时求值。** `com.sighs.apricityui.element.Translation extends Span`（`@ElementRegister("TRANSLATION")`），`getTranslatedText() = Component.translatable(getTextContent()).getString()`；`layout/NormalFlow.java:428-430` 在 `layoutInlineContent()` 里直接取译文排版，`style/Text.java:615` 的 `resolveElementTextContent()` 同样处理。**换语言、资源重载都不需要 Java 侧任何刷新动作**。
2. **本仓已有约定。** `diplomacy.html` 全文件都用 `<translation>worldbox.diplomacy.*</translation>`，文件头注释就写着「所有给人看的静态文案都用 `<translation>` 包语言键，页面里不写死中文」。沿用同一套写法，后来人只学一种。
3. **少两处钩子。** data-i18n 方案要求「Document 建好之后」和「资源重载重建之后」各扫一遍，还得把扫描逻辑塞进 `AuiHud` 的生命周期方法里；`<translation>` 把这件事交给 AUI 的布局管线，天然覆盖这两个时机。
4. **可单测的部分换了个位置。** `<translation>` 方案下「key → 写入的字符串」由 AUI 负责，我们这边可单测的是 `HudText.tr(...)` / `SetupHint.of(...)`（键 + 参数 → 译文）与新增的 `LangKeysTest`（键存在性、两语言一致性、模板可解析）——不依赖客户端也能跑。

**混合节点「第 X 天」的处理：拆前缀/后缀两个 `<translation>`，不改成整句 `%s`。** 原因：`#day` 带 `.wb-num` 类（`hud.css:95` 的 `color:#ffd24a` 金色数字），整句 `%s` 要么丢掉金色段，要么得给数字单独再包一层 span（等于把 DOM 结构重排一遍）；拆前后缀只是把两个纯文本节点换成两个 `<translation>`，`#day` 原样保留，`hud.css` 一行不用动。`worldbox.hud.day.suffix` 的英文值是空串，空格由 HTML 里的文本节点提供（AUI `NormalFlow.layoutTextChild` 会把纯空白节点塌成单空格，后面有行内内容时保留），所以中文是「第 0 天」、英文是「Day 0 」。

## 三、`LangKeysTest`（`src/test/java/com/yumo233/worldbox/LangKeysTest.java`）

三个用例：

1. `languageFilesShareTheSameKeySet()` —— 读 `assets/worldbox/lang/zh_cn.json` 与 `en_us.json`，两个键集合双向求差，任何一个键只在一边存在就失败并打印键名。另有 `size() > 100` 兜底，防止文件读坏后「空集 == 空集」假绿。
2. `everyKeyUsedInCodeOrPagesExistsInBothLanguages()` —— 扫 `src/main/java/**/*.java` 与 `src/main/resources/worldbox/pages/**/*.html` 里的所有 `worldbox.*` 键引用（`<translation>`、`<title>worldbox.…`、`data-i18n="worldbox.…"` 都覆盖），并集里的每个键必须在两份语言文件里都存在。
3. `unusedKeysAreOnlyWarned()` —— 反向扫（语言文件里有、代码里没人用）只 `System.out.println` 警告，不失败。

Java 侧只认「翻译器上下文」里的字面量（`Component.translatable(`、`HudText.tr(`、`DiplomacyText.phrase(`、`tr(`，以及 switch 分支 `case X -> "键"`），**刻意不扫** `System.getProperty(...)` 那批系统属性名（`worldbox.sprites.off`、`worldbox.view.fadeMillis`、`worldbox.shots.dir` 等 21 个），否则会把属性名误报成缺键。以 `.` 结尾的拼接前缀（动态拼键）跳过。

## 四、还剩哪些硬编码（以及为什么不改）

| 文件 / 位置 | 内容 | 为什么不改 |
|---|---|---|
| `src/main/java/com/yumo233/worldbox/sandbox/SetupService.java:62/66/74/83/88/95/101/132-133/142/151/181/185/189/192/196/216-217/225/241` | `fail("沙盘维度没加载…")`、`ok("开局已重置：…")`、`fail("这儿建不了城：" + e.getMessage())`、`String.format("城 #%d「%s」立起来了…")` 等聊天回执 | `Outcome` 是 `record(boolean ok, String message)`，被 `command/SandboxSetupCommands.java:146`（`Component.literal`）、`game/GameService.java`、`GameSetupNetwork`、`GameSetupUiGameTest`（断言中文原文）共同依赖；把它换成 `Component` 会动网络 payload 与 gametest，属第二阶段。**当前行为**：这些回执只在服务端解析一次，跟服务端语言（通常 en_us）。 |
| `src/main/java/com/yumo233/worldbox/game/GameService.java:253/256/286-287/293-294/301/304/312-313/316/326/329/355-356/361/370/395-396/400/413/417/421/425/441-442/575-576/627/630` | 同上，服务端指令回执与广播 | 同上。 |
| `src/main/java/com/yumo233/worldbox/game/GameRules.java:295-313` `describeLines()` | 「当前规则」区那 10 行中文（世界大小/种子/开局人口/…） | 经 `GameUiSyncService.java:116` → `GameUiStatePayload.ruleLines` → `GameSetupScreen.paintRuleLines()` 写 `#rule-line-0..9`。改键要动网络 payload 与 `GameSetupUiGameTest.java:268-269`（断言 `ruleLines().size() == 10` 与中文内容），属第二阶段。 |
| `src/main/java/com/yumo233/worldbox/client/ui/AuiHud.java:570` | `Component.literal("HUD 元素矩形已写进日志（搜 RECT-）")` | `/worldbox ui rects` 的命令回执，不是 HUD 画面文案；工单明令「`/worldbox` 命令的读数不许动（门禁脚本要解析）」。 |
| 各 `LOGGER.*`、`remove("不在沙盘维度")` 等 | 日志/诊断 | 不进画面。 |
| `src/main/java/com/yumo233/worldbox/client/setup/PlacementConfirmHud.java:138` | `" gui=未知 物理=未知 guiScale=未知"` | 调试读数（命令输出），不进画面。 |
| `src/main/resources/worldbox/pages/hud/*.html` 的 `<html lang="zh-CN">`、`#speed`=`x1`、`#countdown`=`0.0s`、`.wb-val`=`-` | ASCII 初值/元数据 | 首 tick 就被 Java 覆盖，语言中立。 |
| `hud.css` 里的中文 | 注释 | 工单明令不动。 |

## 五、门禁读数

```
$ ./gradlew build test --no-build-cache --rerun-tasks
BUILD SUCCESSFUL in 31s
7 actionable tasks: 7 executed
（解析 build/test-results/test/*.xml：80 个 xml，tests 545，failures 0，errors 0，skipped 0）

$ ./gradlew test --tests '*LangKeys*' --no-build-cache --rerun-tasks
BUILD SUCCESSFUL in 22s
LangKeysTest: tests 3, failures 0, errors 0
  everyKeyUsedInCodeOrPagesExistsInBothLanguages() PASSED
  languageFilesShareTheSameKeySet() PASSED
  unusedKeysAreOnlyWarned() PASSED
```

控制台是 GBK，中文读数统一从 `build/test-results/test/*.xml`（UTF-8）取。未加任何墙钟硬断言。

---

# 阶段二：事件日志换行、金色动作、左锚点

阶段一只做「文案走键」，日志行还是单行、超长被省略号截断。阶段二把事件日志本身做成可读的成品：长句整条换行、关键动作金色、任何窗口尺寸下位置不动。

## 六、颜色码解析（`client/ui/LogText.java`）

`§` 颜色码解析成「文字 + 颜色名 + 是否加粗」的段落，纯函数、不碰 MC/AUI，桌面单测直接跑：

| 输入 | 输出 |
|---|---|
| `%s \u00a76宣战\u00a7r %s`（替换后 `A 宣战 B`） | `[("A ",null,false), ("宣战","gold",false), (" B",null,false)]` |
| `\u00a7l\u00a76粗金\u00a7r` | `[("粗金","gold",true)]` |
| 未知颜色码（如 `§z`） | 丢弃码本身，文字保留 |
| 结尾孤 `§` | 丢弃，不产生空段 |
| 无码文本 | 单段 `(text,null,false)` |

`cssColor(null)` 返回空串（不是 `"null"`），`#ffd24a` 是金色，与 `.wb-num` 同色。13 条单测在 `src/test/java/com/yumo233/worldbox/client/ui/LogTextTest.java`。

语言文件的 10 条 `worldbox.log.*` 模板把动词包成 `\u00a76…\u00a7r`，例如：

```json
"worldbox.log.war_declared": "%s 向 %s \u00a76宣战\u00a7r",
"worldbox.log.city_founded": "%s \u00a76建起了城\u00a7r，归 %s 所有",
"worldbox.log.battle": "一场战斗：\u00a76攻方损失 %s，守方损失 %s\u00a7r"
```

英文同理（`%s \u00a76declared war on\u00a7r %s`）。**键集合没变**，只是值里多了码；`LangKeysTest` 新增 `styledLogTemplatesParseToNonEmptySegments()`：至少 10 条带码模板、解析后拼起来非空、段落里不留 `§`、至少一段有颜色或加粗。

`EventLogPanel` 的行文本从 `setTextContent` 改成 `setRichText`：按段建 `<span>`，颜色走 `color:`、加粗走 `font-weight:bold`。`Segment.colorName()` 对无码段是 `null`，`cssColor` 已负责兜底。

## 七、换行与左锚点

`.wb-log` 从「主档居中 + 矮档媒体查询」两套锚点改成**一套**：

```css
.wb-log {
    position: fixed;
    left: 6px;
    top: 50%;
    margin-top: -53px;   /* 高 106 的一半 */
    width: 176px;
    height: 106px;
    overflow-y: hidden;
}
```

- 删掉 `@media (max-height:400px)` 整套变体与 `#eventlog` 的预算接线：日志不再吃 `OverlayBudget`，`AuiHud.applyOverlayBudget` 只映射选中/信息两块面板。
- `.wb-log-text` 用 `white-space: normal`（AUI 1.3.2 只对 `normal|pre-wrap|pre-line|break-spaces` 走软换行，**不能用 `word-break: break-word`**），行高不写死；`.wb-log-row` 的 `align-items: flex-start` 让多行文字从行首排。
- 装不下怎么办：`EventLogPanel.fitToPanel(doc)` 每 tick 读 `#eventlog` 与 `#log-title` 的包围盒、以及选中面板文档里 `#panel` 的底边，把 `padding-top` 顶到「面板底 + 4px」，再按剩余高度自上而下放行，放不下的旧事件 `display:none`（不是省略号），最少保留 3 行（`MIN_ROWS`）。内容重画时 `rowHeightsDirty` 触发下一 tick 重新量高度，避免拿到旧行高。`clearLocal()` / `detach()` / `ensureDocument()` 都会 `resetRowFit()`。
- 为什么不用「整句 `%s` 由 Java 拼好再 set」做静态 HTML：阶段一已经选了 AUI 原生 `<translation>`（AUI 在布局/测量时解析翻译），日志行是 Java 每帧写 `text-i` 的富文本，本来就不走静态 HTML 的扫描路径；两套机制并存只会多一份要维护的扫描器。这里保持单一机制。

## 八、云端取证场景与判据

- `ci/visual/scenario/worldbox/eventlog-i18n.sh`：两组窗口（854×480@gui2、1536×864@gui3），每组重建世界、铺三城、连续 `sim attack` + `sim tick` 把日志喂满，再取 `/worldbox ui rects` 切片并拍 `eventlog-g1.png` / `eventlog-g2.png`。语言由场景参数 `$1` 决定：改 `run/options.txt` 的 `lang:` 后重启客户端（MC 只在启动时读一次）。**不在 `state_probe` 里 `hud off/on` 重建文档**——`EventLogPanel.detach()` 会清空日志，重建后就没有内容可拍。
- `tools/overlay_audit/eventlog_gate.py` + 薄壳 `eventlog-i18n-gate.sh`：读 RECT 切片与 PNG，断言
  1. `#eventlog` x=6±2、176±2 × 106±2，且两组窗口下 x/宽/高一致（任意尺寸同一位置）；
  2. `RECT-BEGIN` 的 `lang=` 与本轮 `options.txt` 一致（证明真跑在目标语言）；
  3. 至少一行 `wb-log-row` 高 ≥ 13（两行文字 = 换行生效，不是裁成单行）；
  4. 所有可见行落在日志框内（没有画到框外）；
  5. 日志框裁片里出现 ≥8 个金色像素（≈#ffd24a）——§6/§r 真渲染成金色。
- `.github/workflows/visual.yml` 增加 `lang` 输入，当 `scenario_args` 传给场景脚本；`RECT-BEGIN` 行末尾加 `lang=`（前缀正则兼容既有 `uiscale_check.py` / `wbov_overlay_gate.py` / `OverlayAuditProbe.java`）。
- `tools/uiscale_check.py` 改为主张「事件日志左锚点 x≈6、两组窗口 x 相同」，并豁免 `#eventlog` 与 `#panel` 的矩形重叠（日志固定在左中，面板从左上下压是设计内）；`wbov_overlay_gate.py` 只对 `#selpanel` 做预算判据。

## 九、门禁读数

```
$ ./gradlew build test --no-build-cache --rerun-tasks
BUILD SUCCESSFUL in 30s
7 actionable tasks: 7 executed
（build/test-results/test/*.xml：84 个 xml，tests 570，failures 0，errors 0，skipped 0）

$ ./gradlew test --tests '*LangKeys*' --no-build-cache --rerun-tasks
BUILD SUCCESSFUL
LangKeysTest: tests 4, failures 0, errors 0
  everyKeyUsedInCodeOrPagesExistsInBothLanguages() PASSED
  languageFilesShareTheSameKeySet() PASSED
  styledLogTemplatesParseToNonEmptySegments() PASSED
  unusedKeysAreOnlyWarned() PASSED

$ ./gradlew test --tests '*LangKeys*' --tests '*LogText*' --no-build-cache --rerun-tasks
BUILD SUCCESSFUL
LangKeysTest: tests 4, skipped 0, failures 0, errors 0
LogTextTest: tests 13, skipped 0, failures 0, errors 0
```

未加任何墙钟硬断言。云端中英两组实拍与 `eventlog_gate.py` 读数见下节。

## 十、云端实测读数（阶段二定稿）

两语言各跑一轮 `scene=worldbox/eventlog-i18n`（同 seed 20261206、同世界脚本：建世界 → 沙盘冻结 → 布三城 → 开战若干回合），判据脚本 `eventlog-i18n-gate.sh` 两语言均 `verdict=True`。

| 轮次 | 语言 | 窗口/guiScale | #eventlog | 可见行数 | 最高行 | 金色像素 |
|---|---|---|---|---|---|---|
| run 48230858475 | en_us | 854×480 / 427×240 / 2 | x=6.0 y=67.0 w=176.0 h=106.0 | 3 | 23.4 | 1821 |
| run 48230858475 | en_us | 1536×864 / 512×288 / 3 | x=6.0 y=91.0 w=176.0 h=106.0 | 3 | 23.4 | 4543 |
| run 48230873558 | zh_cn | 854×480 / 427×240 / 2 | x=6.0 y=67.0 w=176.0 h=106.0 | 4 | 23.4 | 1656 |
| run 48230873558 | zh_cn | 1536×864 / 512×288 / 3 | x=6.0 y=91.0 w=176.0 h=106.0 | 4 | 23.4 | 4431 |

- 两组窗口下 `#eventlog` 的 x/宽/高完全相同（6.0 / 176.0 / 106.0）→ 单锚点成立；窗口变高只是整块下移（y 67→91），没有改 x。
- 最高行 23.4px（9px 字号单行 11.0px）→ 长句确实折成两行，不再裁单行。
- 中英文可见行数不同（3 vs 4）：同一可用高度里英文长句占两行、中文一行排得下更多条，属正常。
- 金色像素两语言、两窗口都远超阈值 8 → §6/§r 渲染成金色动词成立。
- 实拍截图（gitignore，仅留路径）：`docs/debug_shots/item175/eventlog-en-854x480.png`、`eventlog-en-1536x864.png`、`eventlog-zh-854x480.png`、`eventlog-zh-1536x864.png`。
- 定稿前踩过的坑（都已修）：隐藏行 probe 仍打出旧坐标（`AuiHud` 对 `display:none` 先跳过）；`getBoundingClientRect` 同 tick 只能拿到上一帧几何（收行分两阶段：先放行、下一 tick 再量）；AUI 对 flex 子项的自然测量在 `.wb-log-text` 是 span 时拿不到折行宽（改成行内流 + `white-space:normal`）；收行计数遇放不下就 `break`，不能跳过去数后面的短行（否则显示序号断开的行）。
