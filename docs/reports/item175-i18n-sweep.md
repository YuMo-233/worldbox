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
