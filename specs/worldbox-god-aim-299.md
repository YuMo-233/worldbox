# 工单：上帝能力选中即进入瞄准态（Item 299）

## 范围

- 上帝面板 / 快捷栏选中一个能力后只进入瞄准态，不立刻执行；左键落点才执行，右键取消。
- 落点 = 光标射线命中的地面格（`ScreenRay`），执行与取消都汇到 `GodAim.tap(Minecraft, guiX, guiY, button)` 一个方法。
- 两条进路（真人鼠标手势 `SandboxInputHandler`、`/api/input/tap` → `PlacementInjectHook`）都走同一个 `GodAim.tap`。
- `GodActionPayload` 携带目标落点（`hasTarget/targetX/targetZ`），`GodActionService` 按落点复核（超距回退视线口径并打日志）。
- 调试入口：`/worldbox view force overview`、`/worldbox view aim status|cursor|tap [button] [x y]`、`/worldbox view info`（打印 `操控 视角段=…` 一行）。

## 门禁

- `ci/visual/scenario/worldbox/god-aim.sh` + `ci/visual/scenario/worldbox/god-aim-gate.sh`（G540–G544）：
  - G540 视角段强制 OVERVIEW（右键取消走真手势状态机，只认 OVERVIEW 才接管）；
  - G541 选中只进瞄准、不执行（有「瞄准 进入」，选中前后回执条数不变）；
  - G542 落点来自光标射线（光标读数与左键「已发」的落点、能力一致）；
  - G543 左键落点执行（客户端一条「已发」，服务端新增 `→ ok=true`，落点来源为光标，回执 +1）；
  - G544 右键取消不落地（有「瞄准 取消」，回执条数不增）。
- `ci/visual/scenario/worldbox/god-panel.sh` 既有断言一字不放宽，只补 `aim_land_if_armed`（选中后左键落点）。
- 编译：`./gradlew compileJava`。

## 不许做的事

- 不放宽 `god-panel.sh` 既有断言（像素 diff、`ok=` 回执计数等）。
- 不在面板点击回调里直接执行动作；执行只能发生在瞄准态左键落点路径。
- 不新建 `GATES.md`（本仓库无此文件；门禁号取仓内脚本已用的最大号 G539 之后）。
