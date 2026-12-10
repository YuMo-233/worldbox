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

量的是「标题 + 4px 间隔 + 括号明细」，单位 GUI px；余量 = 可用宽 − 实测宽。

### 中文（zh_cn，四张验收图用的这一档）

| 字段 | 值 | 9px 宽 | 9px 余量 | 13px 宽 | 13px 余量 |
|---|---|---|---|---|---|
| 世界大小 | 256 / 512 | 84.0 | 95.1 | 119.6 | 202.5 |
| 世界大小 | 1024 | 95.5 | 83.7 | 136.1 | 185.9 |
| 开局人口 | 10 / 20 / 40 | 56.1 | 123.0 | 79.3 | 242.8 |
| 这局打多久 | 15 / 30 / 60 | 66.9 | 112.2 | 94.9 | 227.2 |
| 这局打多久 | 0（不限时） | 58.0 | 121.1 | 82.0 | 240.0 |
| 游戏速度 | 1 / 2 / 4 / 8 | 47.5 | 131.7 | 66.8 | 255.3 |
| 野外部落 | 0 / 3 / 6 | 41.8 / 50.4 | 137.3 / 128.7 | 58.6 / 71.0 | 263.5 / 251.0 |
| 上帝工具 | false / true | 41.8 | 137.3 | 58.6 | 263.5 |

### 英文（en_us）

| 字段 | 值 | 9px 宽 | 9px 余量 | 13px 宽 | 13px 余量 |
|---|---|---|---|---|---|
| 世界大小 | 256 / 512 / 1024 | 105.3 / 116.7 | 73.9 / 62.4 | 150.3 / 166.8 | 171.8 / 155.2 |
| 开局人口 | 10 / 20 / 40 | 128.6 | 50.6 | 183.9 | 138.1 |
| 这局打多久 | 15 / 30 / 60 / 0 | 101.3 / 103.9 | 77.8 / 75.2 | 144.6 / 148.3 | 177.5 / 173.8 |
| 游戏速度 | 1 / 2 / 4 / 8 | 78.9 | 100.2 | 112.2 | 209.8 |
| 野外部落 | 0 / 3 / 6 | 81.6 / 64.9 | 97.5 / 114.2 | 116.1 / 92.0 | 205.9 / 230.1 |
| 上帝工具 | false / true | 67.2 / 66.6 | 111.9 / 112.5 | 95.3 / 94.4 | 226.7 / 227.6 |

**结论：两档两语言，最窄余量 50.6px（en 开局人口 9px 档），没有任何一档退让**（退让链「去 `×` 两侧空格 → 括号换半角 → 交 CSS 省略号」正常数据不触发，只为异常值兜底；`nothing_needs_the_fallback_text_at_normal_values` 单测明确认两档都等于原始明细）。

注：这串数字跑在 CI 的 Ubuntu runner 上，那里没有 `Microsoft YaHei`，AWT 会用替代字体，所以数值与本机 Windows 的 PIL 预估略有出入（本机中文 9px 最大 111px、13px 最大 164px），两边都远小于可用宽，结论一致。

## 四、门禁（G456–G462）

门禁号原是 G453–G459，主检出 `GATES.md` 的 G453–G455 被别的工单占用，经 coordinator 改号为 G456–G462。worker 碰不到主检出 `GATES.md`，这段按「号 + 命令 + 读数 + 结论」写在这里，由 coordinator 贴回。

### G456 云端 PR CI build 绿

- CHECK：`.github/workflows/build.yml` 的 `build` job（PR 触发，ubuntu-latest，跑 `./gradlew build --console=plain`）
- EXPECT：job 成功
- 实测：最终提交 1d79c60 上的 run 48411462964，`build` **pass** 60s（21:38:48 → 21:39:48），日志 `BUILD SUCCESSFUL in 26s`；同 run 的 `game-test` 也 **pass**（5m35s，512 与 1024 两张沙盘都过）

### G457 云端 PR CI 全量单测绿

- CHECK：同一个 `build` job 的 `:test` 任务（G453 的同一条命令，含编译 + 全量单测）
- EXPECT：0 失败 / 0 错误 / 0 跳过，测试数与文件数报上来
- 实测：run 48411462964 里 `> Task :test` 成功、`BUILD SUCCESSFUL in 26s` 收尾，无任何失败行。用例总数以首轮（48404090172）报出的 **677 tests completed** 为准——那一轮的 1 个失败就是 `SetupCardDetailTest > unknown_value_falls_back_to_the_raw_value_without_blowing_up`，修掉之后同批 677 条全过（Gradle 成功时不打总数，所以总数取自同代码同批次的失败轮）。仓库里测试源文件 101 个、`@Test` 标注 679 处（差 2 处是注释里提到的名字）。

### G458 六卡明细纯函数单测

- CHECK：`src/test/java/com/yumo233/worldbox/client/ui/SetupCardDetailTest.java`
- EXPECT：六卡 19 档明细非空、带数值；`maxGameMinutes=0` 读成「不限/不限时」而不是「0 分钟」；未知值回退不炸、不把键名糊上画面；英文明细无汉字
- 实测：云端 PR CI `SetupCardDetailTest` 六个用例全 PASSED（`every_preset_value_gets_a_bracketed_detail_in_both_languages`、`numeric_cards_repeat_their_value_in_the_detail`、`zero_minutes_reads_as_unlimited_not_as_zero_minutes`、`unknown_value_falls_back_to_the_raw_value_without_blowing_up`、`english_detail_has_no_chinese_characters`、`card_head_fits_the_card_at_both_font_tiers`）

### G459 两档字号宽度预算单测

- CHECK：同上 `card_head_fits_the_card_at_both_font_tiers` + `overlong_detail_degrades_in_the_order_the_ticket_asks_for`
- EXPECT：两语言 × 19 档 × 9px/13px，`cardHeadWidth ≤ cardHeadWidthLimit`；退让顺序对
- 实测：PASSED，读数就是第三节那两张表（9px 可用宽 179.14、13px 可用宽 322.06，最小余量 50.6px，零退让）

### G460 云端四张图 + 判据

- CHECK：`gh workflow run visual.yml -f scene=worldbox/setup-cards -f gate_script=ci/visual/scenario/worldbox/setup-cards-gate.sh -f lang=zh_cn`
- EXPECT：四张图 + 判据 `exit 0`
- 实测：run **48414673479**（https://github.com/YuMo-233/worldbox/actions/runs/48414673479）**success**，`shot / visual-shot` 8m15s。判据 **261 条 PASS、0 条 FAIL、0 条 SKIP，exit 0**（`visual-worldbox-205/worldbox/setup-cards/setup-cards-gate-assertions.txt`）。四张图、视口与面板读数、差分比见第五节。

### G461 中英键集合一致

- CHECK：`src/test/java/com/yumo233/worldbox/LangKeysTest.java` 的 `languageFilesShareTheSameKeySet`
- EXPECT：两语言键集合相等
- 实测：PR CI 上 PASSED，新增的 20 个 `worldbox.hud.setup.detail.*` 键中英两边都有，集合相等

### G462 diff 白名单

- CHECK：`git diff --stat origin/master...YuMo-233/setup-card-details`
- EXPECT：只碰白名单（`SetupPresets.java` / `GameSetupScreen.java` / `setup.html` / `hud.css` / 两语言文件 / 单测 / `ci/visual/scenario/worldbox/` / `docs/`），不碰 `game/`、`sandbox/`、`sim/`、`net/`
- 实测：`git diff --stat origin/master...HEAD` = **11 个文件、1148 增 28 删**，全部落在白名单内；`git diff --name-only origin/master...HEAD | grep -E '^(src/main/java/com/yumo233/worldbox/(game|sandbox|sim|net)/)'` **无命中**。逐文件见第五节。

## 五、云端四张图与判据读数

run：**48414673479** / https://github.com/YuMo-233/worldbox/actions/runs/48414673479 / `success` / `shot / visual-shot` 21:56:17 → 22:04:32（8m15s）/ 分支 `YuMo-233/setup-card-details` / 提交 1d79c60 / 语言 `zh_cn` / 种子 20261206。
判据：`ci/visual/scenario/worldbox/setup-cards-gate.sh` → **261 PASS、0 FAIL、0 SKIP，exit 0**。
artifact：`visual-worldbox-205`（`worldbox/setup-cards/` 下有 `setup-cards-readings.txt`、`setup-cards-gate-assertions.txt`、`setup-cards-gate-summary.md`、`png-stats.txt`、`shots/`）。

### 5.1 四张图（路径即云端 artifact 里的相对位置，本地落 `docs/debug_shots/game-setup-cards/`）

| 图 | 窗口 | 逻辑视口 | 档位 | unique | nonblack | 读数来源 |
|---|---|---|---|---|---|---|
| `shots/01-setup-cards-427x240-default.png` | 854×480 | 427×240 | 9px 小档 | 6246 | 0.9995 | `png-stats.txt` |
| `shots/02-setup-cards-427x240-changed.png` | 854×480 | 427×240 | 9px 小档 | 6412 | 0.9995 | 同上 |
| `shots/03-setup-cards-1536x864-default.png` | 1536×864 | 768×432 | 13px 大档 | 7799 | 0.9996 | 同上 |
| `shots/04-setup-cards-1536x864-changed.png` | 1536×864 | 768×432 | 13px 大档 | 7900 | 0.9996 | 同上 |

「default」= 进设置页就拍；「changed」= 点 `#preset-startPopulation-10`、`#preset-maxGameMinutes-0`、`#preset-wildAiPolities-6`、`#preset-godToolsEnabled-true` 四张非地图锁卡之后重拍（`worldSize` 是地图锁字段，`/worldbox setup start` 之后点不动，所以不点它）。

### 5.2 实测几何（DOM 框，单位 GUI 逻辑 px）

| 视图 | 设置页视口 | 面板 `#setup` | 卡片区 `#ui-cards` | 一张卡可用宽 | 最宽卡头 |
|---|---|---|---|---|---|
| 01 默认 | vw=427 vh=240 | 13 4 400 198 | 20 24 386 158 | 179.14 | worldSize 117.00 |
| 02 改动 | vw=427 vh=240 | 13 4 400 210 | 20 35 386 158 | 179.14 | worldSize 117.00 |
| 03 默认 | vw=768 vh=432 | 24 4 720 331 | 37 43 694 257 | 322.06 | worldSize 167.00 |
| 04 改动 | vw=768 vh=432 | 24 4 720 349 | 37 60 694 257 | 322.06 | worldSize 167.00 |

可用宽由实测面板宽反算（`0.49 × (面板宽 − 2×面板padding − 2) − 卡padding − 2`），与 `SetupPresets.SMALL_HEAD_WIDTH` / `LARGE_HEAD_WIDTH` 的 179.14 / 322.06 逐位对上。两档余量分别 62.14px、155.06px，**零退让**（没有卡走到「去空格 → 半角括号 → 省略号」任何一档）。

### 5.3 判据在判什么（261 条断言的分节）

| 段 | 条数 | 断言 |
|---|---|---|
| 读数文件 | 1 | 读数存在 |
| ⓪ 中文客户端 | 2 | 01/03 读到的 `lang:` 是 `zh_cn` |
| ① 四张图 | 12 | 文件在、非黑帧（`unique ≥ 800`）、尺寸 854×480 / 1536×864 |
| ② 六卡头 × 四视图 | 18×4 | 标题文本非空、明细非空、明细以括号包住 |
| ③ 明细来自语言文件 | 24 | 四视图 × 六字段，明细必须等于两语言 `worldbox.hud.setup.detail.<field>.<value>` 的译文（并记下命中的档位值） |
| ③ 改动档点了哪档 | 8 | 02/04 的（10 人）（不限时）（6 个）（开） |
| ③ 默认 ≠ 改动 | 8 | 点过的四字段两档必须不同 |
| ④ 没点的卡 | 4 | `worldSize`（1024 × 1024）、`globalSpeed`（1x）两档一致 |
| ⑤ 差分 | 2 | 01↔02 `147240/409920 ratio=0.3592`；03↔04 `395977/1327104 ratio=0.2984` |
| ⑥ 不溢出 | 128 | 视口口径、面板在视口内、每卡「标题宽 + 4 + 明细宽 ≤ 可用宽」、标题右缘 ≤ 明细左缘、明细右缘 ≤ 面板右缘、明细框单行、明细文本不带省略号 |

⑥ 里的「明细文本不带省略号」是文字级硬判据：CSS 的 `text-overflow: ellipsis` 一旦触发，DOM 文本里就会出现 `…`，比几何宽度更直接。

### 5.4 修过的两处判据自身问题（都不是产品问题，记下来免得下次踩）

1. `field_values` 解析 `VALUES` 时直接在整行上 `awk -F:`，只有第一个字段能命中（其余字段返回空 → 五字段全红）。改成先 `tr ' ' '\n'` 再 awk。
2. 卡宽反算写死 `−8−2`，那是 9px 小档的卡 padding（`padding:3px 4px`）；13px 大档是 `padding:6px 8px`，共用会把可用宽多算 8px（算出 330.06 而产品常量是 322.06）。改成按档给 `CARD_PAD`（8 / 16）。

另有两处是**本机调试**才有的干扰，已顺手钉死：Windows 的 python 会把 `\n` 翻成 `\r\n`（两处 python 片段加 `sys.stdout.reconfigure(newline="\n")`）、按控制台代码页 GBK 重编码输出（脚本头 `export PYTHONIOENCODING=utf-8`）。云端 Linux 上两者都是空操作。

### 5.5 diff stat（G462）

```
 ci/visual/scenario/worldbox/setup-cards-gate.sh    | 343 +++++++++++++++++++++
 ci/visual/scenario/worldbox/setup-cards.sh         | 314 +++++++++++++++++++
 .../worldbox/client/ui/GameSetupScreen.java        |  15 +-
 .../yumo233/worldbox/client/ui/HudResources.java   |   4 +-
 .../yumo233/worldbox/client/ui/SetupPresets.java   | 183 ++++++++++-
 src/main/resources/assets/worldbox/lang/en_us.json |  20 ++
 src/main/resources/assets/worldbox/lang/zh_cn.json |  20 ++
 src/main/resources/worldbox/pages/hud/hud.css      |  12 +-
 src/main/resources/worldbox/pages/hud/setup.html   |  24 +-
 .../worldbox/client/ui/GameSetupPageTest.java      |  21 +-
 .../worldbox/client/ui/SetupCardDetailTest.java    | 220 +++++++++++++
 11 files changed, 1148 insertions(+), 28 deletions(-)
```

`HudResources.java` 只改了 `UI_VERSION`（"11" → "12"）与类注释，工单允许「需要就升」，升的理由是 `setup.html` + `hud.css` 的改动要触发客户端重新解包页面资源。

