# Item 403 Phase 5：圈选区域与长线多步计划

## 结论

地图上圈定的区域（纯数学 `ScreenArea`）可以一句话拆成 2–4 步的长线计划：每天自动办一步，建出的新城会被后续步骤用 `$city` 接着发展；过程中可叫停，事后可撤销已完成步骤的城策改动。

- 分支：`item403-phase5`，PR [#250](https://github.com/YuMo-233/worldbox/pull/250)（保持打开，未自行合并）。
- 代码提交：`f6320a11`（含编译修复与单测执行器修复）。
- CI（GitHub Actions run `50288418184`，head `f6320a11`）：`build` 通过 1m30s；`game-test (sandbox=512)` 通过 10m8s；`game-test (sandbox=1024)` 通过 23m11s。单测 1210 条全过。

## 做了什么

- `client/setup/ScreenArea.java`：把屏幕圈选采样点换算成世界坐标外接盒（`ScreenRay.pick` 取样），不依赖渲染 UI。
- `PlayerOrderCommand`：新增 `area` 子命令，接圈选结果与区域上下文。
- `WorldInfoSource`：区域上下文进入提示词，顾问能围绕“这片地”落子。
- `advisor/Plans.java`：长线多步状态机（2–4 步、每天一步、`$city` 占位符取上一步建城结果、叫停 `interrupt`、撤销 `undo` 回滚已做步骤的城策）。
- `AiActionService`：新增 `settle` / `plan` 动作，并加上帝权限校验（`GodPermissions`）。
- `AdvisorTools`：新增 `settle` 工具，工具数 8→9；配套 `AdvisorClient`、`AdvisorOrderLlm`、`OrderInterpreter`（`develop` 拆步编排）、`AdvisorEventSink`（按日推进 `Plans`）、`SettleService.settleSim`。
- `OrderInterpreter` 的 `develop` 对圈地生成计划命令，待办动作行显示 `plan <步数>`；`AdvisorClient.SnapshotBackend` 补齐 `settle` / `startPlan`。
- 测试：`ScreenAreaTest`、`PlansTest`、`PlanFlowGameTest`（建城跨天推进 + 叫停/撤销），并同步 8→9 工具数断言（`AdvisorToolSyncTest`、`AdvisorToolsTest`、`ToolRegistryTest`）。

## 诚实缺口 / 未做

- 未做拖拽框渲染 UI：本期只有纯数学 `ScreenArea` 圈选与 `area` 命令入口，没有新增 HUD/渲染层改动，因此未跑 visual workflow。
- 未新增史官模式或成就 id：沿用既有 item302 的事件流→史官实录与 5 条成就（`COUNT=5` 未动）；本期新增的建城/计划事件走既有事件流，但没有新增成就定义。
- `PlanFlowGameTest` 直接走 `AiActionService.apply` 路径，不经过 `handle` 的权限入口；上帝权限校验只在正式服务端入口校验，GameTest 未覆盖拒绝路径。
- `Plans` 为进程内静态状态，换存档/换 `SandboxSim` 需靠 `Plans.clear()`（测试每个用例已清）；跨重启持久化不在本期范围。
