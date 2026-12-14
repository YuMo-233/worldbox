# 工单 260：设置界面（AUI）三修

分支 `YuMo-233/item260-setup-screen`，PR #127。三条缺陷、各自的判据与云端实测读数如下。
本机不跑 gradle / JVM：编译、单测、截图全部在 GitHub Actions 上跑，下文所有数字取自云端日志原文。

## 1. 输入框里按回车提交当前聚焦字段

- 焦点元素 id → 规则字段键的映射、取值口径、提交条件全部收在 `SetupEnter`（纯数据类，可单测）。
- 认不出字段（焦点在按钮或页面上）不提交；值为 `null`/空白不提交；只认 Enter，其它键一概不管。
- `GameSetupScreen` 在 bind 时给 body 挂 keydown：命中 Enter 先 `preventDefault`，再按 `SetupEnter.submitFor(...)` 发 `GameSetupActionPayload.ofRule(...)`，
  与点「改」走同一条服务端校验，客户端不自己判数值。焦点取 `KeyEvent` 的 target，不猜「最后输入过的框」，十行输入挨在一起也不会写错行。

## 2. 高级区十行文案改走语言键

- `SetupRuleLines`：按 `SetupButtons.RULES` 的行序把服务端下发的 `key|value` 拼成十行，标签、行内注释、连接符全走 `assets/worldbox/lang`；
  布尔翻成「开 / 关」，带单位的补单位，缺项补空串，恒十行。
- `GameRules.describeLines()` 里写死的中文原样保留，只当调试读数，不再进界面。
- `zh_cn.json` / `en_us.json` 补齐缺失键，两套键集合一致（有 `LangKeysTest` 兜底）。

## 3. 面板在 GUI 缩放 1 与 2 下都不超出逻辑屏幕

`hud.css` 在 `min-height:300px` 档之后追加分层 `@media`，全部用**裸 px**（`max-height` / `max-width` 只吃裸长度或 `var()`，`calc()`/`min()` 会被静默忽略）：

- `(min-height:300px) and (max-height:411px)`：宽 460、高 320 —— 覆盖 1280x720@2（逻辑 640x360）、1024x768@2、800x600@2 等矮视口；
- `(min-height:300px) and (max-height:459px)`：宽 620、高 404 —— 覆盖 1536x864@2（逻辑 768x432）；
- 窄宽档 `(max-width:635px)` / `(max-width:475px)` / `(max-width:735px)`：面板收到 620 / 460 / 400，防横向溢出。

新档全部排在基础档之后，同优先级按文档顺序覆盖；逻辑 854x480 这一档不命中任何新档，保持基础尺寸。

## 验证（云端原文）

### 构建与单测

`build` / `game-test` 两个 job 全绿，run [49211145784](https://github.com/YuMo-233/worldbox/actions/runs/49211145784)（commit `6aeef3b8`）：

```
BUILD SUCCESSFUL in 18s
LangKeysTest > everyKeyUsedInCodeOrPagesExistsInBothLanguages() PASSED
LangKeysTest > languageFilesShareTheSameKeySet() PASSED
SetupEnterTest > inputIdMapsToFieldKey() PASSED
SetupEnterTest > submitsFocusedFieldWithTrimmedValue() PASSED
SetupEnterTest > onlyEnterKeyCounts() PASSED
SetupEnterTest > blankValueDoesNotSubmit() PASSED
SetupEnterTest > missingValueDoesNotSubmit() PASSED
SetupEnterTest > nullValueDoesNotSubmit() PASSED
SetupEnterTest > nullLookupDoesNotSubmit() PASSED
SetupEnterTest > unrecognizedFocusDoesNotSubmit() PASSED
SetupEnterTest > nonRuleElementsDoNotResolve() PASSED
SetupEnterTest > everyRuleInputHasAnEntry() PASSED
SetupRuleLinesTest > rendersTenLinesInRuleOrder() PASSED
SetupRuleLinesTest > booleanValueRendersOnOff() PASSED
SetupRuleLinesTest > unitKeysAreApplied() PASSED
SetupRuleLinesTest > noteIsAppendedWhenTheKeyExists() PASSED
SetupRuleLinesTest > missingNoteFallsBackToThePlainFormat() PASSED
SetupRuleLinesTest > missingUnitKeyKeepsRawValue() PASSED
SetupRuleLinesTest > missingFieldsYieldEmptyValue() PASSED
SetupRuleLinesTest > extraFieldEntriesAreIgnored() PASSED
SetupRuleLinesTest > keyWithoutPipeIsIgnored() PASSED
SetupRuleLinesTest > nullFieldsStillYieldTenLines() PASSED
```

整个 run 的 JUnit 行里 `PASSED` 共 878 条、`FAILED` 0 条（`grep -cE ' PASSED$'` / `' FAILED$'`，对同一份日志）。

### 面板贴合（`setup-panel-fit-gate.sh`）

run [49211141724](https://github.com/YuMo-233/worldbox/actions/runs/49211141724)：`success`，判据结尾原文

```
== 汇总 ==
PASS=37 FAIL=0 SKIP=0
```

三档读数原文（三张图都在、非黑帧、尺寸正确，下面只摘面板部分）：

```
PASS 01 物理窗口行（window=854x480 gui=854x480）
PASS 01 设置页视口口径（vw=854 vh=480）
PASS 01 面板框（67 4 720 319）
PASS 01 面板四边都在视口内（67 4 720 319 viewport=854x480）
PASS 01 面板居中（左边界）（实得 67.00 期望 67.00）
PASS 01 面板宽度命中档位（720）
PASS 01 高级档按钮读数（80 290 84 24）
PASS 01 面板没裁掉内容（按钮底 314.0 面板底 323.0 视口高 480）
PASS 02 物理窗口行（window=1280x720 gui=640x360）
PASS 02 设置页视口口径（vw=640 vh=360）
PASS 02 面板框（90 4 460 319）
PASS 02 面板四边都在视口内（90 4 460 319 viewport=640x360）
PASS 02 面板居中（左边界）（实得 90.00 期望 90.00）
PASS 02 面板宽度命中档位（460）
PASS 02 高级档按钮读数（103 290 84 24）
PASS 02 面板没裁掉内容（按钮底 314.0 面板底 323.0 视口高 360）
PASS 03 物理窗口行（window=1536x864 gui=768x432）
PASS 03 设置页视口口径（vw=768 vh=432）
PASS 03 面板框（74 4 620 319）
PASS 03 面板四边都在视口内（74 4 620 319 viewport=768x432）
PASS 03 面板居中（左边界）（实得 74.00 期望 74.00）
PASS 03 面板宽度命中档位（620）
PASS 03 高级档按钮读数（87 290 84 24）
PASS 03 面板没裁掉内容（按钮底 314.0 面板底 323.0 视口高 432）
```

三档命中宽度分别是 720 / 460 / 620，正好对上 854x480（基础档 720）、640x360（460 矮档）、768x432（620 矮档）；
面板底 323 都小于视口高，高级档按钮底 314 都在面板底之内，没有裁内容。

### 卡头与状态行（`setup-cards-gate.sh`）

run [49211162246](https://github.com/YuMo-233/worldbox/actions/runs/49211162246)：`success`，结尾原文

```
== 汇总 ==
结论：PASS 333 条、FAIL 0 条、SKIP 0 条（实得/期望都在断言行里）
```

明细来自语言键、跟值实时变（四张视图，此处摘两条对照）：

```
PASS 03 godToolsEnabled 明细来自语言文件（（开）（档位值 true））
PASS 04 godToolsEnabled 明细来自语言文件（（关）（档位值 false））
PASS 02 maxGameMinutes 明细来自语言文件（（不限时）（档位值 0））
PASS 02 状态行文本（已改：上帝工具 = 关）
PASS 02 状态行没有驼峰字段名（已改：上帝工具 = 关）
PASS 02 状态行没有 true/false（已改：上帝工具 = 关）
```

卡头塞得下 + 明细是灰色注解（两档字号各摘一条）：

```
PASS 01 worldSize 卡头塞得下（标题 36 + 4 + 明细 68 = 108.00 ≤ 179.14）
PASS 03 worldSize 卡头塞得下（标题 52 + 4 + 明细 102 = 158.00 ≤ 273.06）
PASS 01 worldSize 明细单行（高 9 ≤ 16）
PASS 03 worldSize 明细单行（高 14 ≤ 22）
PASS 01 worldSize 明细与标题底边对齐（标题底 38.0 / 明细底 38.0 差 0.0 ≤ 1）
PASS 01 worldSize 明细字高严格小于标题（明细 9 < 标题 10）
PASS 03 worldSize 明细字高严格小于标题（明细 14 < 标题 15）
PASS 01 427x240 worldSize 明细是灰的（字形像素 349 个，饱和度 p90=21 max=22 黄像素=0）
PASS 03 1536x864 worldSize 明细是灰的（字形像素 752 个，饱和度 p90=21 max=22 黄像素=0）
```

改动前后确有差异（点过的四条卡头都变了）：

```
PASS 01-setup-cards-427x240-default.png 与 02-setup-cards-427x240-changed.png 画面有差异（明细变了）（145382/409920 像素不同 ratio=0.3547）
PASS 03-setup-cards-1536x864-default.png 与 04-setup-cards-1536x864-changed.png 画面有差异（明细变了）（356503/1327104 像素不同 ratio=0.2686）
```

### 现行头复核（commit `54459602`）

三条缺陷的判据在新头上重跑，两单全绿：

- `setup-panel-fit`：run [49246849850](https://github.com/YuMo-233/worldbox/actions/runs/49246849850) `success`，`PASS=37 FAIL=0 SKIP=0`；
- `setup-cards`：run [49247477898](https://github.com/YuMo-233/worldbox/actions/runs/49247477898) `success`，`结论：PASS 333 条、FAIL 0 条、SKIP 0 条`；
- `build` / `game-test`：run [49214806079](https://github.com/YuMo-233/worldbox/actions/runs/49214806079) 两个 job 均 `success`（`build` 04:49:20Z、`game-test` 04:58:31Z 结束），日志末尾 `BUILD SUCCESSFUL in 6m 5s`。

摘原文：

```
PASS 02 面板框（90 4 460 319）
PASS 02 面板没裁掉内容（按钮底 314.0 面板底 323.0 视口高 360）
PASS 02 面板宽度命中档位（460）
PASS 03 面板宽度命中档位（620）
PASS 427x240 godToolsEnabled 明细 默认档(01) vs 改动档(02)（（开） ≠ （关））
PASS 1536x864 godToolsEnabled 明细 默认档(03) vs 改动档(04)（（开） ≠ （关））
PASS 01 worldSize 明细来自语言文件（（1024 × 1024）（档位值 1024））
PASS 427x240 worldSize 明细两档一致（（1024 × 1024））
```

`worldSize` 四张视图都是 `1024 × 1024` 是对的：它是地图锁字段，开局后服务端拒改，场景不点它，判据要求的正是两档一致（`assert_eq`）；跟着值变的是点过的另外四条卡。

### master 基线对照（这些红是既有缺陷，不是本分支引入）

master 上没有 `setup-panel-fit.*`（本分支新增），所以面板贴合用「master 产品代码 + 本分支场景与判据」的对照分支 `probe/item260-master-panel-fit`（从 `origin/master` 起，只放 4 个视觉文件）跑：

run [49246856866](https://github.com/YuMo-233/worldbox/actions/runs/49246856866) `failure`，`PASS=32 FAIL=5 SKIP=0`，FAIL 原文

```
FAIL 02 面板出视口 -40 4 720 319 viewport=640x360
FAIL 02 面板没居中 实得左边界 -40.00 期望 90.00
FAIL 02 面板宽度命中档位 实得=[720] 期望=[460]
FAIL 03 面板没居中 实得左边界 24.00 期望 74.00
FAIL 03 面板宽度命中档位 实得=[720] 期望=[620]
```

即 master 的面板恒 720 宽，在 640x360 逻辑视口里左边界被挤到 -40、右边出屏 —— 正是本单第 3 条要修的东西；同一份判据在本分支上跑出 `PASS=37 FAIL=0`。

`setup-cards` 在 `master` 上直接跑（`--ref master`，场景与判据都是 master 自己的）：run [49252926886](https://github.com/YuMo-233/worldbox/actions/runs/49252926886) `failure`，`结论：PASS 307 条、FAIL 2 条、SKIP 0 条`，FAIL 原文（日志里同样两行出现两遍，来自两段录制）：

```
FAIL 427x240 godToolsEnabled 明细 默认档(01) vs 改动档(02) 两档都是 [（开）]，明细没跟着值变
FAIL 1536x864 godToolsEnabled 明细 默认档(03) vs 改动档(04) 两档都是 [（开）]，明细没跟着值变
```

根因在**场景脚本**：master 点的是 `#preset-godToolsEnabled-true`，而上帝工具默认就是「开」，点一个已经选中的档等于没改，两档读数于是都是 `（开）`，`assert_ne` 判红。产品代码没问题——把本分支的场景与判据放到 master 产品上跑（run [49251093358](https://github.com/YuMo-233/worldbox/actions/runs/49251093358)）就是 `结论：PASS 333 条、FAIL 0 条、SKIP 0 条`，其中有 `PASS 02 godToolsEnabled 明细来自语言文件（（关）（档位值 false））`。本分支把场景改成点 `#preset-godToolsEnabled-false`（默认开 → 点关才会真变），产品侧一行不用改。

## 判据为什么这么写

- `setup-panel-fit.sh` 只认产品自己打的 `RECT-BEGIN` 行取物理窗口与缩放档，先把 `guiScale=` 前缀和 `lang=` 后缀剥掉，再整行比 `window=… gui=…`；
  面板四边入屏用产品打的面板框与视口读数比，不看 CSS 声明。
- 裁内容那条断言用**按钮自身**的 y + h 算底边再比面板底与视口高（早前把高度字段当 y，恒过），现在 314 vs 323 才真正有约束力。
- `setup-cards-gate.sh` 的明细文案一律与语言文件里的译文比（中英任一语言命中即可），因此「文案来自语言文件而不是 Java 写死」是可判的；
  状态行额外禁驼峰字段名与 `true/false` 字面量。
- 这两条判据脚本本身也进版本库，改判据要和改实现同一个提交，避免期望与产品不同步。

## 没验的部分

- 云端只有软件渲染（Xvfb + Mesa llvmpipe），配色与字重的观感仍需真机人眼终验；
- 面板在 800x600@2 / 1024x768@2 这类更矮视口只做了 CSS 档位推导，未单独出图。
