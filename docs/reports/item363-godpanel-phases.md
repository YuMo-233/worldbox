# Item 363 上帝能力面板按视角换形态

## 设计

- 单一选中态：`GodSelection` 静态类持有唯一「当前选中能力 protocol id」，三处界面都读它、改它，不再各存索引。
- 俯瞰（`ViewState.Phase.OVERVIEW`）：有上帝权限时，`GodPanel` 默认只露底部收纳条；悬停感应区或快速向下接近小条会展开完整详细面板（分类 + 12 格能力网格）。点固定钮可在指针移开后保持展开，再点解除；`P` 展开并聚焦固定钮（再按失焦），聚焦时用 `Enter` / 小键盘 `Enter` / 空格切换固定。鼠标点选能力仍走 `activate → selectKind(source=panel)`。
- 近景（`NEAR`）：只显示横向 9 格快捷栏（`GodRecents` 最近使用）；`SandboxInputHandler` 的数字键走 `selectSlot → selectKind(source=key)`，点格 `source=slot`；没有悬停/点击能力。
- 原版背包（E）：不再吞 E、不再有假详情面板。`GodPanelInventoryOverlay` 用 `ScreenEvent.Render.Post` 在 `InventoryScreen` 上画同一份 `GodPanel.document()`，`ScreenEvent.MouseButtonPressed.Pre` 把左键转 `GodPanel.tap`；摆放由 `GodPanelLayout.placeBeside` 把面板放到背包旁（右侧优先，其次左/下/上，最后夹在视口内）。背包旁的详情面板不走底部停靠。
- 注入点击：`PlacementInjectHook.click` 在屏幕打开时先问 `GodPanel.tap`。原因：面板按钮若与原版按钮重叠，`Screen.mouseClicked` 会先被原版隐藏按钮吃掉（实测点「联盟」会点到暂停菜单底部的「断开连接」直接退世界）。
- 同步：`selectKind(id, source, slot)` 统一做 ①`GodSelection.select` ②必要时切 `activeGroup` ③`GodAim.arm(kind)` ④打 `[god-select] id=… group=… slot=… source=key|panel|slot`；三处界面下一次刷新都从 `GodSelection` 取选中项，因此任意一处切换另两处同步。
- 选中读数：`GodPanel.rectDebug()` 的「选中格」在 `NEAR` 是快捷栏槽位号，在 `OVERVIEW` 是 `god.html` 静态能力行池的 1 基下标（`disaster.fire` 为 8）。`selectKind` 在选中态变化或切分类时清 `boxesDump`，同分类内点选也会刷新读数。
- 样式：`hud.css` 新增 `.wb-god-cell.wb-god-cell-on`，用 accent/token 配色，无字面色值。
- 俯瞰布局：展开的详情面板宽 196px，能力格与工具钮同一行，根矩形高 34px。24px 高的 `#god-cats`（4 个分类 tab + 固定钮）绝对定位在根矩形上方，不计入根高；回话行再往上让一档，避免盖住 tab。
- 删掉 `GodDetailMode`（旧假详情面板）及它的测试。

## 改动文件

- `src/main/java/com/yumo233/worldbox/client/ui/GodSelection.java`（新增）
- `src/main/java/com/yumo233/worldbox/client/ui/GodPanelInventoryOverlay.java`（新增）
- `src/main/java/com/yumo233/worldbox/client/ui/GodPanel.java`
- `src/main/java/com/yumo233/worldbox/client/ui/GodPanelLayout.java`
- `src/main/java/com/yumo233/worldbox/client/ui/GodDetailMode.java`（删除）
- `src/main/java/com/yumo233/worldbox/WorldBoxModClient.java`
- `src/main/java/com/yumo233/worldbox/client/setup/PlacementInjectHook.java`
- `src/main/java/com/yumo233/worldbox/mixin/KeyboardHandlerMixin.java`
- `src/main/java/com/yumo233/worldbox/mixin/MouseHandlerMixin.java`
- `src/main/resources/worldbox/pages/hud/hud.css`
- `src/test/java/com/yumo233/worldbox/client/ui/GodSelectionTest.java`（新增）
- `src/test/java/com/yumo233/worldbox/client/ui/GodPanelLayoutTest.java`
- `src/test/java/com/yumo233/worldbox/client/ui/GodDetailModeTest.java`（删除）
- `ci/visual/scenario/worldbox/god-panel.sh`、`ci/visual/scenario/worldbox/god-panel-gate.sh`

## 验收读数（云端 run 50011632424，head 638d488a，51 条断言全 PASS）

- 面板宽度：`根rect=(115.5,22.5,196.0,215.5)`，G509e `196.0 ≤ 200`；G515a 底边 `238.0 ≤ 240`。
- 视角分段：G516a/b/c/d 近景只画 9 格快捷栏（`n=9 slots=9`，tab/按钮命中框 0 条）；G517 数字键只选中不执行；G523 `slot=2 name=进攻` 改名条 2006ms 淡出。
- 快捷栏执行：G518a `disaster.fire → ok=true 点着 61 格 地表焦黑 63 格`；G518b/G519 走 Item 261 固定槽位契约（用完顺序不变，fire 仍在第 1 格）。
- 背包面板：G524 `open source=inventory screen=true paused=false / mouse=graboff grabbed=false`；`god_info` 读数 `选中能力=disaster.fire`、`背包面板=开`；G525 点格回执 `disaster.fire → ok=true 点着 62 格`；G526 `close / mouse=regrab grabbed=true`、`背包面板=关`；G527 四张证据图非黑帧。
- 三处同步：`[god-select]` 日志 `id=disaster.fire group=DISASTER slot=1 source=key|slot|panel changed=…`。
- 火痕：G530/G531 火改过 11533 像素、火信号 73.3650、烧后vs重进 17.4457 ≤ 烧前vs重进 63.7642 的一半。

## 门禁调整说明

- G519 原判据「刚用过的排第一 / LRU 挤出」与 Item 261 之后的固定槽位契约冲突（`GodRecents` 槽位固定、服务端 `touchGodRecent` 打 `变化=false`），改为断言「顺序不变、所用能力仍在原格」；G518b 相应改为「回执 ok=true 且执行的就是所选格自报的能力」。
- 场景三处执行回执改取 `god panel … → ok=` 那一行：服务端先打 `→ ok=…`、后打 `落点=…`，原 `tail -1` 取到了后一行导致假红。
- `aim_land_if_armed` 在未见「已发」时会读 `确认 待确认 … 确认rect=` 并点确认条，再等「已发」——确认条是 Item 261 之后的正常流程。
- 上述验收中，`hud.css` `.wb-god-detail` 收窄到 196px（内容 178）并收紧按钮/分类间距，避免 layers 行折行把面板顶到视口外（高度 215.5 ≤ 238）。
