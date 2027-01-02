# M1 上帝面板与地图指令验收

## 能从这次实机确认的结果

本地独立单人河湖调试局，种子 `-3494143369340598645`，地图 1024 × 1024。三种 GUI 缩放均已看过游戏画面。以下截图位于主检出的 `docs/debug_shots/realm-tool-dock/`，仅作本机核对，不随提交分发。

- 374 × 480 窗口显示三列，向右移动两次可选采矿，收起后面板顶边为 482。560 × 480 显示四列。1024 × 600、GUI 2 显示五列，逐格选中十项未产生执行请求。图见 `realm-narrow-end.png`、`narrow-fold-final.png`、`four-final.png`、`kingdom-2x.png`。极窄窗口顶部原有状态栏仍较拥挤。
- 旁观时仅保留一行控制，点落地后回到创造模式，近景恢复九格。图见 `observer-2x.png`、`land-2x.png`。城卡与指定来源见 `military-town.png`、`source-2x.png`。
- 找粮、科研均收到服务端执行成功回执。框选矿区通过 `view aim area 200 224 194 399` 复现两角拾取，服务端预览范围 (474,484) 至 (540,544)，再用 `/api/input/tap` 点 (181,250) 确认。工单 254 指定煤矿 (518,519)，居民 161 取货回城，日志为 `民生实际入库 工单=254 城=1 国=1 居民=161 物资=COAL 本次=1 库存前=1 库存后=2`。登记回执见 `ore-order-final.png`。
- 每次采集确认只锁定一处资源。指定工单排在普通自动采集之前，保留回程交货和农务优先级。手工开田的落点要跨存档保留，因此扩展施工账本，旧档缺少该记录仍可读取。
- 第 71 天点黑松镇所属的白鹭联盟，`option=declare` 返回 `readOnly=false outcome=accepted`，回执第 76 天开战。第 77 天从霜谷寨 9 指定兵源，驻军不足，点击敌城仍是 `option=preview:attack mode=point city=3 target=2`、`readOnly=true outcome=refused`，未改派别城。成功指定出兵、易主和兵力变化由模拟测试核验。拒绝说明最后又作了缩短和分因，未重拍这条文字。

## 可复核的专项结果

```sh
./gradlew.bat --offline --console=plain test --tests "*GodStrokeTest" --tests "*ToolBeltTest" --tests "*ToolGridScrollTest" --tests "*GodPanelLayoutTest" --tests "*WarCounselTest" --tests "*PolityAttackPreviewTest" --tests "*EmperorOrdersTest" --tests "*MapGatherTest" --tests "*PlayerToolServiceTest" --tests "*PlayerToolsTest" --tests "*SandboxInputGestureTest" --tests "*MapToolAccessTest" --tests "*SelectedFarmTest" --tests "*HudResourcesVersionTest" --tests "*GodSelectionTest" --tests "*GodDockTest" --tests "*GodIconAssetTest" --tests "*GodHoverTest" --tests "*SelectionFoldTest" --tests "*TerritoryClaimTest" --tests "*CameraDragMathTest" jar
./gradlew.bat --offline --console=plain -Dworldbox.gameTestNamespace=trial_mine runGameTestServer
python tools/test_worldbox_icons.py --jar build/libs/worldbox-1.0.0.jar
bash -n ci/visual/scenario/worldbox/god-panel-gate.sh && bash -n ci/visual/scenario/worldbox/god-panel.sh && bash -n ci/visual/scenario/worldbox/god-tabs-gate.sh && bash -n ci/visual/scenario/worldbox/god-tabs.sh && bash -n ci/visual/scenario/worldbox/item261-god-undo.sh && bash -n ci/visual/scenario/worldbox/realm-tools.sh
```

- 定向测试和打包退出码 0。测试 XML 合计 21 组 166 项，失败、错误、跳过均为 0。
- 采矿 GameTest 输出 `All 5 required tests passed :)`，保留原始返程距离。
- 图标检查输出 `已匹配 90 份资源和公告字体标识`、`Ran 4 tests`、`OK`。六份场景脚本语法检查退出码 0。

## 覆盖边界

开田和伐木实机核验了不合条件时的拒绝。没有在这局完成新田施工、砍树交付或成功发兵。框选使用调试指令调用游戏拾取与松手逻辑，未做实体鼠标连续拖刷和滚轮手感验收。未实测 Iris。

[云端三城基线](https://github.com/YuMo-233/worldbox/actions/runs/53283422250) 只覆盖远端 `bdf20e57`。本地提交未上云，未跑完整场景脚本。旧场景 G509e 和 G534 的宽高约束与双行布局不一致，保留原阈值，未计为通过。
