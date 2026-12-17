# Item 363 上帝能力面板按视角换形态

## 设计

- 单一选中态：`GodSelection` 静态类持有唯一「当前选中能力 protocol id」，三处界面都读它、改它，不再各存索引。
- 俯瞰（`ViewState.Phase.OVERVIEW`）：`GodPanel` 显示完整详细面板（分类 + 12 格能力网格），鼠标点选走 `activate → selectKind(source=panel)`。
- 近景（`NEAR`）：只显示横向 9 格快捷栏（`GodRecents` 最近使用）；`SandboxInputHandler` 的数字键走 `selectSlot → selectKind(source=key)`，点格 `source=slot`；没有悬停/点击能力。
- 原版背包（E）：不再吞 E、不再有假详情面板。`GodPanelInventoryOverlay` 用 `ScreenEvent.Render.Post` 在 `InventoryScreen` 上画同一份 `GodPanel.document()`，`ScreenEvent.MouseButtonPressed.Pre` 把左键转 `GodPanel.tap`；摆放由 `GodPanelLayout.placeBeside` 把面板放到背包旁（右侧优先，其次左/下/上，最后夹在视口内）。
- 注入点击：`PlacementInjectHook.click` 在屏幕打开时先问 `GodPanel.tap`。原因：面板按钮若与原版按钮重叠，`Screen.mouseClicked` 会先被原版隐藏按钮吃掉（实测点「联盟」会点到暂停菜单底部的「断开连接」直接退世界）。
- 同步：`selectKind(id, source, slot)` 统一做 ①`GodSelection.select` ②必要时切 `activeGroup` ③`GodAim.arm(kind)` ④打 `[god-select] id=… group=… slot=… source=key|panel|slot`；三处界面下一次刷新都从 `GodSelection` 取选中项，因此任意一处切换另两处同步。
- 样式：`hud.css` 新增 `.wb-god-cell.wb-god-cell-on`，用 accent/token 配色，无字面色值。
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

## 验收读数

（待云端全绿后补）
