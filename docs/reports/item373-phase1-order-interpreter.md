# Item 373 Phase 1 活 A：OrderInterpreter 纯 Java 编排层

结论：新增 `com.yumo233.worldbox.order` 包（纯 Java，零模型库 import、零 Minecraft import），把「一句模糊指令 → 意图解析 → 目标定位 → 行动规划 → 执行 → 如实回报」五段管线落成可单测的编排层；执行全部落到现成 8 工具（`AdvisorTools.Backend`）与 `PendingOrders` 条件尾巴，大动作（宣战/背叛）只挂 `PlanGate` 计划卡、不当场生效。本机不跑 gradle，验收看云端 build + game-test 512/1024。

## 落点（文件指针）

- `order/OrderInterpreter.java`：五段管线入口 `handle(snapshot, selfPolityId, text, Aim)`；`whoAt(snapshot, x, z)` 只认疆域内（dist² ≤ radius²，平手取小 id），不相交返回 null、不兜底。
- `order/Intent.java` / `order/LlmPort.java`：模型侧唯一端口 `parseOrder(text, ctx)` + `polish(text)`；生产实现在 advisor 侧接模型，本包不感知。
- `order/Target.java` / `order/Order.java` / `order/EmperorCommand.java` / `order/OrderOutcome.java` / `order/Aim.java` / `order/PlanGate.java`：纯 record 与端口。
- `src/test/java/com/yumo233/worldbox/order/OrderInterpreterTest.java`：假 `LlmPort` + 假 `AdvisorTools.Backend` + 假 `PlanGate`，不加载 Minecraft / 模型库。

## 口径（代码读不到的设计取舍）

- 定位优先级写死：拍照/圈框 aim > 当前选中 > 文字（#id → 城名 → 方位）。圈框多城时若选中的城在框内选它，否则反问；aim 指到自己城/敌城直接如实拒绝，不让文字方位覆盖。
- target 只取快照里真实存在的 id：`#999` 或未知名不造 id，改成一句话反问（`NEED_CLARIFY`，带 2–3 个真实候选目标，零后端调用，不是审批）。
- 兵不够：`set_city_policy(cityIds, muster)` + `order_army(armyId, targetCityId, whenDay, whenTroops)` 挂条件待办（60 天过期由 `PendingOrders` 管）；回报只说「已把 X 改成征兵」与「还差 N」，不说「征了 N 兵」。
- 宣战/背叛：只调一次 `send_mail(..., confirmed=false)` 并提交计划卡，状态 `NEED_CONFIRM`，回报明说还没发出去。

## 门禁（静态）

```
$ grep -rn 'com.yumo233.yumoai' src/main/java/com/yumo233/worldbox/sim src/main/java/com/yumo233/worldbox/god | wc -l
0
$ grep -rn 'com.yumo233.yumoai' src/main/java/com/yumo233/worldbox/order src/test/java/com/yumo233/worldbox/order | wc -l
0
```

## 验收

- 云端 `.github/workflows/build.yml`：build（编译 + 单测）与 game-test（512 / 1024）全绿；日志以 PR 的 checks 为准。
- 本层未改 sim 数值、未碰门面迁移与终局弹窗文件；`SimSnapshot` 字段未改动。
- 生产 `LlmPort` 实现（advisor 侧接模型）与端到端演示留作 Phase 1 的活 (b)/(c)，本 PR 不动 advisor 包。
