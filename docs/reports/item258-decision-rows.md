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

（见下，云端结果回填）
