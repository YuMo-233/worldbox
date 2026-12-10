# 对局设置卡标题带明细（Item 122）

分支：`YuMo-233/setup-card-details` → PR #71。本机**一个 JVM 都没起**：build 与全量单测走 PR CI，四张图与判据走云端 `visual.yml`。

## 一、改了什么

对局设置六张卡（世界大小 / 开局人口 / 这局打多久 / 游戏速度 / 野外部落 / 上帝工具）的卡头，标题后面多跟一段括号明细，跟着当前值实时变。例：

| 字段 | 明细 |
|---|---|
| 世界大小 | （1024 × 1024） |
| 开局人口 | （20 人） |
| 这局打多久 | （60 分钟）/ （不限时） |
| 游戏速度 | **不挂明细**（按钮本身就是 1x / 2x / 4x / 8x，标题后再贴一遍是重复） |
| 野外部落 | （3 个）/ （无） |
| 上帝工具 | （开）/ （关） |

**「0 分钟」不出现**：`maxGameMinutes` 的 0 档明细是「（不限时）/ (no limit)」，不是「0 分钟」。

明细是**注解**不是数值重点：颜色 `#a3adb8`（饱和度 21，与卡里说明文字同一灰系），字号比标题**矮一档**（9px 标题配 8px 明细、13px 标题配 12px 明细）—— 一眼看出是注解，也不撑卡头行高。排版钉的是**底边**（`.wb-card-head { align-items: flex-end }`）：明细盒子更矮，但底边与标题底边差 ≤ 1 逻辑 px。为什么要钉底边而不是基线：标题的文字住在自己的 `<translation>` 子元素里，ApricityUI 的 `Flex.baselineFromCrossStart` 对这类元素取不到 TextNode（`Text.resolveElementTextContent` 的 builder 是空的），基线退化成整个盒子高，跟自身带文字的明细正好错 2px —— 改用 `flex-end` 绕开这条。

状态行也改了：原来把 `已改 ` + `field.key` + ` = ` 直接糊给玩家（截图里是「已改 godToolsEnabled = true」），现在用字段的中文短名与开/关：「已改：上帝工具 = 开」。`GameRules.Field` 加第三参 `label`（世界大小 / 世界种子 / 开局人口 / 最短建城距离 / 行军速度 / 野外部落 / 这局打多久 / 游戏速度 / 上帝工具 / 备战天数），**不是协议字段**：协议与 `summary()` 仍走 `key` + `display`，新加的 `displayLabel` 只给状态行用。

**时长卡说明改成「到点自动暂停」**（2026-12-10 主人看过设置页提的文案修正）：原来写「到点自动结算，不限可以慢慢打」，玩家会以为到点这局就结束了；实际时长上限只把模拟速度压到 0（`GameService` 的时长上限分支 `broadcast("对局时长上限（N 分钟）已到，时间暂停；房主或上帝可以手动恢复。")`，G91 用例断的就是「只暂停一次、阶段仍 RUNNING」），可以接着打。中文键 `worldbox.hud.setup.note.max_game_minutes` 改成「到点自动暂停，不限可以慢慢打」，英文 `Pauses automatically when time is up; unlimited lets you play on`，`SetupPresets.CARDS` 里那份 Java 兜底文案同步；全仓 grep「自动结算」只剩下游报告 `docs/reports/setup-simple-mode.md` 的历史引用，不改（那是当时的快照），其余「结算」字样全在 `sim/` 的战斗/每日结算注释与代码里，与界面无关。单测新增 `time_limit_note_says_pause_not_settle_in_both_languages` 钉住这条（中英都不许再出现结算口径，且 Java 兜底与中文语言文件逐字一致），免得以后又写回去。这行说明没有元素 id、AUI 的 `<translation>` 又只回键名，判据读不到它的文本，所以文案由单测钉、四图只证设置页照常渲染：云端 visual run 48451877550（提交 fc7cd33，zh_cn）success 8m27s、判据 309 PASS / 0 FAIL、artifact `visual-worldbox-231`。

明细文案一个中文字都没写在 Java 里——全部来自语言文件的新键 `worldbox.hud.setup.detail.<fieldKey>.<value>`（15 档，游戏速度那 4 条已删）+ 一个格式串 `detail.fallback`。

| 文件 | 改动 |
|---|---|
| `SetupPresets.java` | 新增 `Phrase` 函数式接口、`showsDetail`、`cardTitle`、`cardDetail`、`cardDetailFitted`、`cardHeadWidth`、`cardHeadWidthLimit`、`textWidth`；`cardDetail` 对不挂明细的卡返回空串；`valueText` 拆出可注入 `Phrase` 的重载 |
| `GameSetupScreen.java` | `paintCards` 按视口高选字号档（`<300` 用 9px，否则 13px，与 `hud.css` 的 `@media(min-height:300px)` 同一口径），写入 `detail-<fieldKey>`；删掉右侧黄色标签的写入 |
| `game/GameRules.java` | `Field` 加中文短名 `label`；`set()` 的状态行改成「已改：<短名> = <值>」，开关类写开/关（`displayLabel`）；`display()` 与协议不动 |
| `setup.html` | 每卡由「标题 + `.wb-card-val`」改成「标题（`title-<fieldKey>`）+ 明细（`detail-<fieldKey>`）」；游戏速度卡只有标题 |
| `hud.css` | `.wb-card-val` 整块换成 `.wb-card-detail`（灰色注解 `#a3adb8`、字号比标题矮一档 8px/12px、`nowrap` + 省略号兜底）；`.wb-card-head` 由 `align-items: baseline` 改成 `flex-end`；`.wb-card-name` 加 `flex:0 0 auto` |
| `zh_cn.json` / `en_us.json` | 各加 20 个键（19 档明细 + `detail.fallback`），括号直接写进译文（中文全角、英文半角）；随后删掉 `detail.globalSpeed.1/2/4/8` 四条 |
| `HudResources.java` | `UI_VERSION` **11 → 12 → 13 → 14**（v12 换卡头结构；v13 改底边对齐、去掉游戏速度的明细节点、颜色换灰；v14 明细字号矮一档） |
| 单测 | 新增 `SetupCardDetailTest`；`GameSetupPageTest` 的 id 清单改成 `title-*` / `detail-*`、断 `val-*` 与 `detail-globalSpeed` 都不存在、断兜底与灰字；`GameRulesTest` 断状态行写人话 |
| 云端工装 | 新增 `ci/visual/scenario/worldbox/setup-cards.sh`（场景）与 `setup-cards-gate.sh`（判据） |

明细是**纯函数算出来的**：`cardDetail(fieldKey, raw, phrase)` 先查 `detail.<fieldKey>.<value>`，值不在预设里（高级档手填）就取 `detail.fallback` 把 `valueText` 的原值包起来。查不到键时 `phrase.tr` 会把键名还回来，这条降级路径上再堵一道：单位句与格式串只要结果是空或含 `worldbox.`，一律换成原始值自己补半角括号——**卡头只许出现值，不许出现键名**（这条是云端 PR CI 首轮单测红掉之后补的，见第四节）。

## 二、宽度怎么量的

量宽不是字符数估算，是**复刻 ApricityUI 自己那把尺子**：AUI 的 `Text.measureLineUncached` 走 `Font.planFontRuns` + `Font.measureFontRuns`（`FontRenderContext(identity, true, true)`，分数度量 + 抗锯齿），基准字号 48px 再乘 `fontPx / 48`。所以 `SetupPresets.textWidth` 就是 `new Font("Microsoft YaHei", PLAIN, 48).getStringBounds(text, FRC).getWidth() * fontPx / 48.0`，跟渲染同一条口径，且是纯函数，单测离线可跑（单测里没有 `Minecraft`，所以翻译通过注入的 `Phrase` 提供）。

卡头可用宽按 CSS 算（`.wb-card` 是 `49%`，还要扣 padding、border 和 `.wb-card-head` 的 `gap:4px`）：

- 小档（视口高 < 300px，`.wb-setup` 400 宽 / padding `4px 6px`）：`(400 - 12 - 2) × 49% - 8 - 2 = **179.14px**`
- 大档（≥ 300px，720 宽 / padding `8px 12px`）：`(720 - 24 - 2) × 49% - 16 - 2 = **322.06px**`

## 三、两档实测余量（G459 的读数，来自云端 PR CI 上 `SetupCardDetailTest` 的 stdout）

量的是「标题 + 4px 间隔 + 括号明细」，单位 GUI px；余量 = 可用宽 − 实测宽。明细比标题**矮一档**，所以宽度按明细自己的字号算：9px 标题配 8px 明细（可用宽 **179.14px**）、13px 标题配 12px 明细（可用宽 **322.06px**）。

### 中文（zh_cn，四张验收图用的这一档）

| 字段 | 值 | 9px 档宽 | 余量 | 13px 档宽 | 余量 |
|---|---|---|---|---|---|
| 世界大小 | 256 / 512 | 77.5 | 101.6 | 113.1 | 209.0 |
| 世界大小 | 1024 | 87.7 | 91.4 | 128.4 | 193.7 |
| 开局人口 | 10 / 20 / 40 | 52.7 | 126.4 | 75.9 | 246.2 |
| 这局打多久 | 15 / 30 / 60 | 62.9 | 116.2 | 90.9 | 231.2 |
| 这局打多久 | 0（不限时） | 55.0 | 124.1 | 79.0 | 243.0 |
| 游戏速度 | 1 / 2 / 4 / 8 | 25.6 | 153.5 | 35.2 | 286.9 |
| 野外部落 | 0 | 40.0 | 139.1 | 56.8 | 265.3 |
| 野外部落 | 3 / 6 | 47.6 | 131.5 | 68.3 | 253.8 |
| 上帝工具 | false / true | 40.0 | 139.1 | 56.8 | 265.3 |

### 英文（en_us）

| 字段 | 值 | 9px 档宽 | 余量 | 13px 档宽 | 余量 |
|---|---|---|---|---|---|
| 世界大小 | 256 / 512 | 99.2 | 79.9 | 144.2 | 177.8 |
| 世界大小 | 1024 | 109.4 | 69.8 | 159.5 | 162.6 |
| 开局人口 | 10 / 20 / 40 | 122.8 | 56.3 | 178.2 | 143.9 |
| 这局打多久 | 15 / 30 / 60 | 97.1 | 82.1 | 140.3 | 181.7 |
| 这局打多久 | 0（不限时） | 99.4 | 79.8 | 143.8 | 178.3 |
| 游戏速度 | 1 / 2 / 4 / 8 | 60.8 | 118.3 | 86.1 | 236.0 |
| 野外部落 | 0 | 78.3 | 100.8 | 112.8 | 209.2 |
| 野外部落 | 3 / 6 | 63.5 | 115.7 | 90.5 | 231.5 |
| 上帝工具 | false | 65.0 | 114.2 | 93.1 | 229.0 |
| 上帝工具 | true | 64.4 | 114.7 | 92.2 | 229.8 |

**结论：两档两语言，最窄余量 56.3px（en 开局人口 9px 档），没有任何一档退让**（退让链「去 `×` 两侧空格 → 括号换半角 → 交 CSS 省略号」正常数据不触发，只为异常值兜底；`nothing_needs_the_fallback_text_at_normal_values` 单测明确认两档都等于原始明细）。明细字号降一档后，同一档位的卡头比旧版（明细与标题同为 9/13px）窄 2~6px，余量只会更宽。

注：这串数字跑在 CI 的 Ubuntu runner 上，那里没有 `Microsoft YaHei`，AWT 会用替代字体，所以数值与本机 Windows 的 PIL 预估略有出入（本机中文 9px 最大 111px、13px 最大 164px），两边都远小于可用宽，结论一致。

## 四、门禁（G456–G462）

门禁号原是 G453–G459，主检出 `GATES.md` 的 G453–G455 被别的工单占用，经 coordinator 改号为 G456–G462。worker 碰不到主检出 `GATES.md`，这段按「号 + 命令 + 读数 + 结论」写在这里，由 coordinator 贴回。

### G456 云端 PR CI build 绿

- CHECK：`.github/workflows/build.yml` 的 `build` job（PR 触发，ubuntu-latest，跑 `./gradlew build --console=plain`）
- EXPECT：job 成功
- 实测：提交 ad1957d 上的 run **48439133081**，`build` **success**，00:22:27 → 00:23:47（1m20s），日志 `BUILD SUCCESSFUL in 36s`；同 run 的 `game-test` 也 **success**（00:23:50 → 00:29:25，5m35s；`GameTest sandbox.size=512` 与 `sandbox.size=1024` 两段各 `BUILD SUCCESSFUL`）

### G457 云端 PR CI 全量单测绿

- CHECK：同一个 `build` job 的 `:test` 任务（含编译 + 全量单测）
- EXPECT：0 失败 / 0 错误 / 0 跳过，测试数报上来
- 实测：run 48439133081 的 build 日志里 `grep -c " PASSED$"` = **683**、` FAILED$` = **0**、` SKIPPED$` = **0**；仓库测试源文件 101 个、`@Test` 标注 683 处，两边对上

### G458 六卡明细纯函数单测

- CHECK：`src/test/java/com/yumo233/worldbox/client/ui/SetupCardDetailTest.java`
- EXPECT：六卡 19 档明细非空、带数值；`maxGameMinutes=0` 读成「不限/不限时」而不是「0 分钟」；未知值回退不炸、不把键名糊上画面；英文明细无汉字；明细字号必须比标题小
- 实测：云端 PR CI 上 10 个用例全 PASSED——`every_preset_value_gets_a_bracketed_detail_in_both_languages`、`numeric_cards_repeat_their_value_in_the_detail`、`zero_minutes_reads_as_unlimited_not_as_zero_minutes`、`unknown_value_falls_back_to_the_raw_value_without_blowing_up`、`english_detail_has_no_chinese_characters`、`card_head_fits_the_card_at_both_font_tiers`、`nothing_needs_the_fallback_text_at_normal_values`、`overlong_detail_degrades_in_the_order_the_ticket_asks_for`、`detail_font_is_one_tier_smaller_than_the_title`、`global_speed_shows_no_detail_but_the_other_cards_do`

### G459 两档字号宽度预算单测

- CHECK：`card_head_fits_the_card_at_both_font_tiers` + `overlong_detail_degrades_in_the_order_the_ticket_asks_for` + `detail_font_is_one_tier_smaller_than_the_title`
- EXPECT：两语言 × 19 档 × 两档字号，`cardHeadWidth ≤ cardHeadWidthLimit`；退让顺序对；明细字号**严格小于**标题
- 实测：PASSED，读数就是第三节那两张表（9px 档可用宽 179.14、13px 档 322.06，最小余量 56.3px，零退让）；`detailFontPx(9)=8`、`detailFontPx(13)=12`，且 `cardHeadWidth` 与「标题 + 4 + 明细(8/12px)」逐项相等

### G460 云端四张图 + 判据

- CHECK：`gh workflow run visual.yml --ref YuMo-233/setup-card-details -f scene=worldbox/setup-cards -f gate_script=ci/visual/scenario/worldbox/setup-cards-gate.sh -f lang=zh_cn`
- EXPECT：四张图 + 判据 `exit 0`
- 实测：run **48439178090**（https://github.com/YuMo-233/worldbox/actions/runs/48439178090）**success**，`shot / visual-shot` 00:22:46 → 00:31:00（8m14s）。判据 **309 条 PASS、0 条 FAIL、0 条 SKIP，exit 0**（artifact `visual-worldbox-220` 的 `setup-cards-gate-assertions.txt`）。四张图、视口与面板读数、差分比见第五节。

### G461 中英键集合一致

- CHECK：`src/test/java/com/yumo233/worldbox/LangKeysTest.java` 的 `languageFilesShareTheSameKeySet`
- EXPECT：两语言键集合相等
- 实测：PR CI 上 PASSED，新增的 20 个 `worldbox.hud.setup.detail.*` 键中英两边各有 20 个，集合相等

### G462 diff 白名单

- CHECK：`git diff --stat origin/master...YuMo-233/setup-card-details`
- EXPECT：只碰白名单（`SetupPresets.java` / `GameSetupScreen.java` / `setup.html` / `hud.css` / 两语言文件 / 单测 / `ci/visual/scenario/worldbox/` / `docs/`），不碰 `sandbox/`、`sim/`、`net/`
- 实测：`git diff --stat origin/master...HEAD` = **15 个文件、1740 增 46 删**，逐文件见 5.5。`git diff --name-only origin/master...HEAD | grep -E '^(src/main/java/com/yumo233/worldbox/(sandbox|sim|net)/)'` **无命中**。
- 白名单外的两处都是后续要求带出来的，贴回时须一并说明：`game/GameRules.java`（状态行写人话，owner 要求「已改：上帝工具 = 开」而不是 `已改 godToolsEnabled = true`）、`gametest/GameFrameworkGameTest.java`（游戏内测试断的就是那句状态行，状态行一改必须跟着改，否则 game-test 假红）。

## 五、云端四张图与判据读数

run：**48439178090** / https://github.com/YuMo-233/worldbox/actions/runs/48439178090 / `success` / `shot / visual-shot` 00:22:46 → 00:31:00（8m14s）/ 分支 `YuMo-233/setup-card-details` / 提交 ad1957d / 语言 `zh_cn` / 种子 20261206。
判据：`ci/visual/scenario/worldbox/setup-cards-gate.sh` → **309 PASS、0 FAIL、0 SKIP，exit 0**。
artifact：`visual-worldbox-220`（`worldbox/setup-cards/` 下有 `setup-cards-readings.txt`、`setup-cards-gate-assertions.txt`、`setup-cards-gate-summary.md`、`png-stats.txt`、`shots/`）。

### 5.1 四张图（路径即云端 artifact 里的相对位置，本地已拷到 `docs/debug_shots/game-setup-cards/`，该目录不入库）

| 图 | 窗口 | 逻辑视口 | 档位 | unique | nonblack |
|---|---|---|---|---|---|
| `shots/01-setup-cards-427x240-default.png` | 854×480 | 427×240 | 标题 9px / 明细 8px | 6262 | 0.9995 |
| `shots/02-setup-cards-427x240-changed.png` | 854×480 | 427×240 | 标题 9px / 明细 8px | 6224 | 0.9995 |
| `shots/03-setup-cards-1536x864-default.png` | 1536×864 | 768×432 | 标题 13px / 明细 12px | 7805 | 0.9996 |
| `shots/04-setup-cards-1536x864-changed.png` | 1536×864 | 768×432 | 标题 13px / 明细 12px | 7710 | 0.9996 |

「default」= 进设置页就拍；「changed」= 点 `#preset-startPopulation-10`、`#preset-maxGameMinutes-0`、`#preset-wildAiPolities-6`、`#preset-godToolsEnabled-true` 四张非地图锁卡之后重拍（`worldSize` 是地图锁字段，`/worldbox setup start` 之后点不动，所以不点它）。

### 5.2 实测几何（DOM 框，单位 GUI 逻辑 px）

| 视图 | 视口 | 面板 `#setup` | 卡片区 `#ui-cards` | 一张卡可用宽 | 最宽卡头 | 明细字高 vs 标题字高 |
|---|---|---|---|---|---|---|
| 01 默认 | vw=427 vh=240 | 13 4 400 189 | 20 24 386 149 | 179.14 | worldSize 108.00 | 9 < 10 |
| 02 改动 | vw=427 vh=240 | 13 4 400 201 | 20 35 386 149 | 179.14 | worldSize 108.00 | 9 < 10 |
| 03 默认 | vw=768 vh=432 | 24 4 720 319 | 37 43 694 245 | 322.06 | worldSize 158.00 | 14 < 15 |
| 04 改动 | vw=768 vh=432 | 24 4 720 337 | 37 60 694 245 | 322.06 | worldSize 158.00 | 14 < 15 |

可用宽由实测面板宽反算（`0.49 × (面板宽 − 2×面板padding − 2) − 卡padding − 2`），与 `SetupPresets.SMALL_HEAD_WIDTH` / `LARGE_HEAD_WIDTH` 的 179.14 / 322.06 逐位对上。两档余量分别 **71.14px**、**164.06px**，**零退让**（没有卡走到「去空格 → 半角括号 → 省略号」任何一档；⑥ 段的「明细完整未截断」20 条也逐卡读到了完整文案，没有 `…`）。

明细与标题底边：24 张卡的底边差最大 **1.0px**（多数 0.0），明细框高度两档都**严格小于**标题框（9 < 10、14 < 15），没有一张卡撑高卡头行高。

### 5.3 判据在判什么（309 条断言的分节）

| 段 | 条数 | 断言 |
|---|---|---|
| 读数文件 | 1 | 读数存在 |
| ⓪ 中文客户端 | 2 | 01/03 读到的 `lang:` 是 `zh_cn` |
| ① 四张图 | 12 | 文件在、非黑帧（`unique ≥ 800`）、尺寸 854×480 / 1536×864 |
| ② 六卡头 × 四视图 | 18×4 | 标题文本非空、明细非空（`globalSpeed` 允许没有明细框）、明细以括号包住 |
| ③ 明细来自语言文件 | 20 | 五字段 × 四视图，明细必须等于两语言 `worldbox.hud.setup.detail.<field>.<value>` 的译文（并记下命中的档位值） |
| ③ 改动档点了哪档 | 8 | 02/04 的（10 人）（不限时）（6 个）（开） |
| ③ 默认 ≠ 改动 | 8 | 点过的四字段两档必须不同 |
| ④ 没点的卡 | 4 | `worldSize`（1024 × 1024）两档一致、`globalSpeed` 两档都不挂明细 |
| ⑤ 差分 | 2 | 01↔02 `145296/409920 ratio=0.3544`；03↔04 `391611/1327104 ratio=0.2951` |
| ⑥ 不溢出 | 152 | 视口口径、面板在视口内、每卡「标题宽 + 4 + 明细宽 ≤ 可用宽」、标题右缘 ≤ 明细左缘、明细右缘 ≤ 面板右缘、**明细与标题底边差 ≤ 1**、**明细字高严格小于标题**、明细框单行、明细文本不带省略号 |
| ⑦ 灰色像素（取 PNG） | 20 | 四图 × 五字段：裁明细框内的字形像素，饱和度 p90 ≤ 24、黄像素 = 0（实测 p90 = 20~21、max = 22、黄像素 0，字形像素 89~764 个） |
| ⑧ 状态行 | 8 | 02/04 的 `#ui-msg` 非空、含「上帝工具」、不含驼峰字段名、不含 `true`/`false`（实测 `已改：上帝工具 = 开`） |

⑥/⑦ 是这一轮加的硬口径：字高必须**严格小于**（旧版「不超过」放过了同字号，主人反馈「明细不够矮」），灰色不再只信 CSS 值，而是从截图里取字形像素算饱和度；⑧ 把「状态行写人话」也钉成判据，免得下次改回机器写法。

⑥ 里的「明细文本不带省略号」是文字级硬判据：CSS 的 `text-overflow: ellipsis` 一旦触发，DOM 文本里就会出现 `…`，比几何宽度更直接。

### 5.4 修过的三处判据自身问题（都不是产品问题，记下来免得下次踩）

1. `field_values` 解析 `VALUES` 时直接在整行上 `awk -F:`，只有第一个字段能命中（其余字段返回空 → 五字段全红）。改成先 `tr ' ' '\n'` 再 awk。
2. 卡宽反算写死 `−8−2`，那是 9px 小档的卡 padding（`padding:3px 4px`）；13px 大档是 `padding:6px 8px`，共用会把可用宽多算 8px（算出 330.06 而产品常量是 322.06）。改成按档给 `CARD_PAD`（8 / 16）。
3. 场景原本只在默认档 dump `#setup` / `#ui-cards` 面板框，改动档没有读数就没法反算可用宽 → 02/04 段各补两条 `dom_box`。

另有两处是**本机调试**才有的干扰，已顺手钉死：Windows 的 python 会把 `\n` 翻成 `\r\n`（两处 python 片段加 `sys.stdout.reconfigure(newline="\n")`）、按控制台代码页 GBK 重编码输出（脚本头 `export PYTHONIOENCODING=utf-8`）。云端 Linux 上两者都是空操作。

### 5.5 diff stat（G462）

```
 ci/visual/scenario/worldbox/setup-cards-gate.sh    | 496 +++++++++++++++++++++
 ci/visual/scenario/worldbox/setup-cards.sh         | 318 +++++++++++++
 docs/reports/item122-setup-card-details.md         | 213 ++++++++
 .../worldbox/client/ui/GameSetupScreen.java        |  15 +-
 .../yumo233/worldbox/client/ui/HudResources.java   |   6 +-
 .../yumo233/worldbox/client/ui/SetupPresets.java   | 209 ++++++++-
 .../java/com/yumo233/worldbox/game/GameRules.java  |  47 +-
 .../worldbox/gametest/GameFrameworkGameTest.java    |   8 +-
 src/main/resources/assets/worldbox/lang/en_us.json |  16 +
 src/main/resources/assets/worldbox/lang/zh_cn.json |  16 +
 src/main/resources/worldbox/pages/hud/hud.css      |  21 +-
 src/main/resources/worldbox/pages/hud/setup.html   |  23 +-
 .../worldbox/client/ui/GameSetupPageTest.java      |  97 +++-
 .../worldbox/client/ui/SetupCardDetailTest.java    | 275 ++++++++++++
 .../com/yumo233/worldbox/game/GameRulesTest.java   |  26 ++
 15 files changed, 1740 insertions(+), 46 deletions(-)
```

`HudResources.java` 只改了 `UI_VERSION`（"11" → 12 → 13 → 14）与类注释，工单允许「需要就升」，每升一次的理由都是那一轮改了 `setup.html` / `hud.css`，要触发客户端重新解包页面资源。
