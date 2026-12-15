# Item 258：默认城市面板补「幸福 / 科技 / 等级 / 疆域」四行

## 结论

默认城市面板（`#selpanel`）补齐四项决策指标，每行行首挂一张现有 PNG 图标，数值只从服务端快照
`SimSnapshot.CityInfo` 取，取不到留占位 `-`，不编假数。面板预算高度装不下，四行追加在城行末尾
由面板滚动翻出，并补了一条玩家可达的滚轮路径。

## 指标 / 图标 / 取值

| 行 | 标签（zh / en） | 行首 PNG（`/worldbox/icons/…`） | 取值 | DOM 位置 |
| --- | --- | --- | --- | --- |
| 幸福 | 幸福 / Happiness | `happiness.png` | `CityInfo.happiness()` | `panel.html:53` |
| 科技 | 科技 / Tech | `tech.png` | `CityInfo.tech()` | `panel.html:58` |
| 等级 | 等级 / Tier | `tier.png` | `CityInfo.tier()` | `panel.html:63` |
| 疆域 | 疆域 / Territory | `territory.png` | `CityInfo.territoryRadius()` | `panel.html:68` |

取值写入：`SelectionPanel.java:231-234`（`Integer.toString(...)`，直取快照）；
占位清空：`SelectionPanel.java:263-266`；刷新键补 happiness/tech/territoryRadius（`SelectionPanel.update` 的 key 串）；
标签：`SelectionPanel.applyLabels` 补四个 `lb-*`；语言键 zh `zh_cn.json:31-34`、en `en_us.json` 对应四条。

## 放置取舍（为什么在末尾 + 为什么加滚轮）

面板高度是预算写死的（`hud.css` `#panel,#selpanel{max-height:var(--wb-ov-h)}`，`OverlayBudget` 每 tick 写）。
rail-full 只有 106 高；小视口放大档（`@media (min-height:300px)`，逻辑高 ≥ 300 命中）行高 20px，
内容区约 98，装得下 3 整行 + 第 4 行被切。城行本来就有 7 条。

为不动既有 7 条城行顺序（既有拍图基线），四行**追加在城行末尾**（同盟行之后），溢出交给面板滚动。
HUD 平面文档刻意不写 `aui-mouse-events`（写了世界里的左键点选就废），AUI 不会给这张页面派滚轮，
因此补了一条玩家可达路径：光标压在 `#selpanel` 包围盒内时滚轮翻面板、不动相机高度
（`SandboxCameraController.java:140` → `SelectionPanel.scrollWheel`，`SelectionPanel.java:356`）。

小视口折叠档（`@media (max-height:400px)`，逻辑高 ≤ 400 命中）把这四行折进角标，
`#sel-more-city` 从 `+3` 变 `+7`（`hud.css:1278` 起），不会溢出面板框。

## 改动文件

- `src/main/resources/worldbox/pages/hud/panel.html`（四行 + 角标 +3→+7）
- `src/main/resources/worldbox/pages/hud/hud.css`（折叠档补四行 id + 注释）
- `src/main/java/com/yumo233/worldbox/client/ui/SelectionPanel.java`（刷新键 / 标签 / 取值 / 清空 / 滚轮 / 探针）
- `src/main/java/com/yumo233/worldbox/client/ui/AuiHud.java`（`/worldbox ui panelscroll`）
- `src/main/java/com/yumo233/worldbox/client/ui/SandboxCameraController.java`（面板滚轮）
- `src/main/java/com/yumo233/worldbox/client/ui/HudResources.java`（`UI_VERSION` 21 → 22）
- `src/main/resources/assets/worldbox/lang/zh_cn.json` / `en_us.json`（各 4 条语言键）
- `src/test/java/com/yumo233/worldbox/client/ui/DecisionRowPanelTest.java`（静态契约，6 条）
- `ci/visual/scenario/worldbox/item258-panel.sh` / `item258-gate.sh` / `prep-item258-*.sh` / `options-1280x720-scale1.txt`（云端取证）

## 云端取证判据

`item258-gate.sh` 只读产品日志与 `RECT` 几何，不读像素：
- `PANEL-SCROLL available=yes`（面板能滚到底）
- 四行 `PANEL-ROW`：标签走语言键、值不是占位 `-`、行盒在面板可视区内
- 每行 `PANEL-ICON`：`src` 指到对应 `PNG`、`loaded=yes`、自然尺寸 > 0、在面板可视区内；失败即判红
- `RECT` 里四条 `wb-row:sel-row-*` 宽高 > 0（交叉验证）

判据自测（构造假日志 / 假 RECT）：正例 `verdict=PASS`；缺一行、图标 `loaded=no`、值为占位三种反例均 `verdict=FAIL`。

## 验证结果

云端单测 + GameTest（run 49454307865，`build` 与 `game-test` 两个 job 均 success）：

- 512 沙盘：`========= 137 GAME TESTS COMPLETE IN 2.157 min =========`、`All 137 required tests passed :)`
- 1024 沙盘：`========= 137 GAME TESTS COMPLETE IN 6.012 min =========`、`All 137 required tests passed :)`
- 日志共 4 处 `All 137 required tests passed`、6 处 `GAME TESTS COMPLETE`（含 build.yml 两步各自的回显）。

云端视觉（`--ref YuMo-233/gourami`）：

| 档 | run | verdict 原文 |
| --- | --- | --- |
| 854×480 @ guiScale 1 | [49457083200](https://github.com/YuMo-233/worldbox/actions/runs/49457083200) | `verdict=PASS` |
| 1280×720 @ guiScale 1 | [49457094493](https://github.com/YuMo-233/worldbox/actions/runs/49457094493) | `verdict=PASS` |

两次 run 日志开头都核到 `scene: worldbox/item258-panel` + 对应 `prep_script`；两档判据均 13 项 PASS，
四行标签（幸福 / 科技 / 等级 / 疆域）、数值（50 / 0 / 2 / 60）与四张行首 PNG（happiness / tech / tier /
territory.png，自然尺寸 72×72、加载成功）全部读到；三行可见 100%、最后一行可见 90%。

「最后一行可见 90%」的原因：AUI 的 `scrollHeight` 漏算 `.wb-sel` 的 `padding-bottom`（3px），滚到底时
最后一行底边被面板底内边距裁掉约 3px（行高 20 露出 17px），属既有滚动机制的固有行为，不影响该行文字与
行首图标可读。判据因此按「行盒可见高度 ≥ 60% 行高」判在不在可视区（用 `PANEL-SCROLL` 的面板包围盒自算
可见比），既卡住「真的滚出去看不见」，又不因这 3px 既有内边距裁切误判红。

本机 `./gradlew test` 全绿，含新增 `DecisionRowPanelTest` 6 条；判据脚本另用「缺一行 / 图标未加载 / 值为占位」
三种构造反例自测，均 `verdict=FAIL`。

