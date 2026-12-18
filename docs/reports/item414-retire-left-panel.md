# Item 414：退役左侧重复选择面板 `#panel`

**结论**：左侧旧选择面板（`selection.html` / `#panel` / `.wb-panel`）整套删除；全屏只保留右上角更完整的 `#selpanel`（`panel.html`）。`/worldbox ui panel on|off` 开关保留，但语义收窄为**只控制右上 `#selpanel`**。事件日志 `#eventlog` 改为左上固定锚点 `top: 50px`（控制条底边）。

## 改动清单

- `src/main/resources/worldbox/pages/hud/selection.html`：删除。
- `src/main/resources/worldbox/pages/hud/hud.css`：删除 `.wb-panel` 选择器与规则（含皮肤段、小视口段、`body.form-hidden #panel`、预算选择器 `#panel`）；`#eventlog` `top` 改为固定 `50px`；共享的 `.wb-row/.wb-title/.wb-key/.wb-val` 保留（`panel.html` 仍用）。
- `src/main/java/com/yumo233/worldbox/client/ui/AuiHud.java`：删除左侧面板的文档加载、tick 更新、行填充、显示/隐藏与宽度/预算分支；`HUD_PATHS`、`rootIds`、`rowClasses` 不再含左侧页面。
- `src/main/java/com/yumo233/worldbox/client/ui/HudResources.java`：`UI_FILES` 去掉 `selection.html`；`UI_VERSION` 28 → 29（v29 变更说明）。
- `src/main/java/com/yumo233/worldbox/client/ui/AuiHudScale.java`：删除 `OverlayPage.SELECTION`，预算浮层枚举只剩 `EVENTLOG` / `PANEL`。
- `src/main/java/com/yumo233/worldbox/client/ui/EventLogPanel.java`：删除对旧面板底边的依赖，日志顶部间距固定。
- `src/main/java/com/yumo233/worldbox/client/ui/EngineHintGuard.java`：注释同步。
- 测试：`OverlayBudgetMappingTest` 去掉 `SELECTION` 断言、标题改为两块浮层；新增 `PanelRetirementTest`（资源清单无 `selection.html`、classpath 无该页、`hud.css` 无 `#panel`/`.wb-panel`、`OverlayPage` 只有两个值、`panel.html` 仍有 `#selpanel`）。
- 云端可视化门禁：新增 `ci/visual/scenario/worldbox/item414-hud.sh` + `item414-hud/scenario.sh` + `item414-gate.sh`；旧锚点判据 `eventlog_anchor_gate.py` 改为「日志顶边=50、旧面板不得在场」，`wbov_overlay_gate.py`、`uiscale_check.py`、`uiscale_summary.py`、`OverlayAuditProbe.java`、`place-confirm-look.sh`、`item372-hud/scenario.sh` 等活跃门禁/工具里的旧面板期望同步移除。

## `/worldbox ui panel` 语义（变更后）

- `panel on`（默认）：选中城市/军队时右上 `#selpanel` 显示。
- `panel off`：`SelectionPanel.tick()` 收到 `snapshot.panel() == false` 直接 `detach()`，右上整块不画。
- 左侧 `#panel` 不再存在，开关对它无效。

## 验证口径

- 单元测试由 GitHub Actions `build.yml` 跑（本机不起 JVM）。
- 可视化验收：`visual.yml` 场景 `worldbox/item414-hud`，门禁 `item414-gate.sh` 断言语义：右上 `#selpanel` 在选城/选军两种状态有非零框（宽=本档位 176）、有背景色读数、文本非空且随对象切换；旧 `#panel` 在四种状态全部「没量到」；`ui panel off` 藏掉右上、`on` 恢复；`#eventlog` 顶边=50、贴左、宽=176。
- 实拍：`docs/debug_shots/item414-hud/01-city.png`（选城，右上信息面板 + 左上日志）、`02-army.png`（选军，内容切换）、`03-panel-off.png`（开关关掉右上）、`04-panel-on.png`（恢复）。

## 读数

（CI 完成后回填：PR 链接、head SHA、build.yml 三档、visual gate verdict。）
