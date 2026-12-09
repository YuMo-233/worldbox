# 带条件的待办（AI 参谋）交付报告

## 顶部

> 范围：Item 103 第 ⑥ 条「条件待办（第 N 天 / 兵力≥X / 城还在）」。
> 只做两种条件：**不早于第 N 天**、**城里兵 ≥ X**；条件走现有工具的可选参数，不改 `AiPlan`、
> 不改存档版本、不新增 `SimEventKind`。门禁 G426 ~ G432。
> 分支：`YuMo-233/conditional-orders`。

玩家说「等第 30 天再出兵」「兵攒够 60 再打」时，参谋把命令记在服务端队列里，日结后检查一次，
条件满足才执行；执行/作废/过期都会在聊天里说一句。

## 改动清单

| 文件 | 改动 |
|---|---|
| `src/main/java/com/yumo233/worldbox/advisor/PendingOrders.java`（新增） | 条件队列本体：`Condition` / `Order` / `Notice` / `Executor`，`schedule` 登记，`tickDay` 每日求值，`clear` 清空；按玩家 UUID 分组，只在内存 |
| `src/main/java/com/yumo233/worldbox/advisor/AiActionService.java:119` | `apply` 新增带 `UUID playerId` 的重载；`KIND_SET_CITY_POLICY` / `KIND_ORDER_ARMY` 先认条件尾巴，有条件下走 `scheduleCityPolicy` / `scheduleOrderArmy`，否则照原路立刻执行 |
| `src/main/java/com/yumo233/worldbox/advisor/AiActionService.java:163` | `executePending`：日结到点后由队列回调，复用普通动作的校验与执行 |
| `src/main/java/com/yumo233/worldbox/advisor/AiActionService.java:171,189` | 条件命令的登记：先按原规则校验城/军队归属，再把「人话动作」写进队列 |
| `src/main/java/com/yumo233/worldbox/advisor/AdvisorTools.java:45` | 两个工具的描述与 JSON schema 增加可选 `when_day` / `when_troops`；`Backend` 两个方法加同名形参 |
| `src/main/java/com/yumo233/worldbox/advisor/AdvisorClient.java:325,337` | 客户端按需在参数末尾补 `when:<天>:<兵>` 尾巴，两个条件都 0 时不补 |
| `src/main/java/com/yumo233/worldbox/sim/SimHost.java:327,392` | 每次 `sim.tick()` 之后调 `tickConditions`：写日志 + 给在线玩家发聊天 |
| `src/main/java/com/yumo233/worldbox/sim/SimHost.java:338` | `tickConditions`：取 `PendingOrders.tickDay` 的通知，在线发 `sendSystemMessage`，离线只留日志 |
| `src/main/java/com/yumo233/worldbox/net/AiActionPayload.java:34` | `MAX_ARGS` 8 → 66。旧值让「7 座城以上」的批量改城策在服务端解码就被判非法，与工具自己 64 座的上限对不上；条件尾巴再占一格 |
| `src/test/java/com/yumo233/worldbox/advisor/PendingOrdersTest.java`（新增） | G428 ~ G430 的单测，加条件参数编解码与两句人话文案 |
| `src/test/java/com/yumo233/worldbox/advisor/AdvisorToolsTest.java` / `ToolRegistryTest.java` | 跟上 `Backend` 新签名，新增参数透传、负数拒绝、schema 里条件不进 `required` |

## 参数语义

- `order_army(armyId, targetCityId?, when_day?, when_troops?)`
  - `when_day`：绝对天数，`0` / 省略 = 不限日期；`when_troops`：老家城的驻军下限，`0` / 省略 = 不限。
  - 兵力看的是**这支军队老家的城**（`army.homeCityId`），不含军队自身 strength。
- `set_city_policy(cityIds, policy, when_day?, when_troops?)`
  - 兵力条件是「**每一座**点名的城都 ≥ X」；只点一座时文案说「城里」，两座以上才说「每座城」。
- 两个都给 = 同时满足才动。
- 条件不进 `required`，`minimum: 0`；负数由 `AdvisorToolArgs.optionalId` 拒绝，模型能看到报错。
- 两个条件都 `0`（或客户端不发尾巴）= 和原来完全一样，立刻执行。
- 工具返回人话，例如：
  - `已记下：第 30 天且城里兵≥60 时出兵打「北岭堡」。早于条件不会动。`
  - `已记下：城里兵≥60 时把 #1 改成征兵。早于条件不会动。`
  模型会把这句转述给玩家，客户端不需要为新功能改界面。

线上表示：动作参数末尾追加一项 `when:<绝对天>:<最少兵>`，只由这两个工具产生；邮件类动作不解析尾巴
（`AiActionService` 先看 `kind` 再决定认不认条件），正文以 `when:` 开头也不会被误读。

## 求值顺序

`SimHost` 在**每次 `sim.tick()` 完整跑完之后**调 `PendingOrders.tickDay`，所以看到的是当天日结后的
人口、驻军、城归属与战果。单条命令的判定顺序固定：

1. **身份**：`order_army` 查军队还在、属主没变、老家城还在且属主没变、目标城还在且不是自己的了；
   `set_city_policy` 查每座城还在且属主没变。不合格 → 出队 + 聊天「这条命令作废（…）：原因。」
2. **下单当天跳过**：`sim.day() <= orderDay` 不动。要求「从下单后的下一个日结起」，同一个日结重复调用也不会提前动手。
3. **日期**：`day < whenDay` 不动。
4. **兵力**：`whenTroops > 0` 且当前兵数不足 → 继续等；若 `day >= expireDay` → 出队 + 聊天「等了 60 天，…，这条命令作废。」
5. **执行**：出队，交给 `AiActionService.executePending`，和立刻命令走同一套参数校验与 `sim` 调用。
   成功 → 聊天「条件到了，已执行：…」；失败 → 聊天「这条命令没执行成（…）：原因。」

同一个玩家的多条命令按登记顺序逐条独立判定；执行失败不重试、不回到队列。

## 过期规则

- `expireDay = (when_day > 0 ? when_day : 下单日) + 60`。
- 只在**兵数条件**没满足时检查过期：到了 `expireDay` 还不够就丢弃并说明，例如
  「等了 60 天，城里的兵还不到 60（现在 59），这条命令作废（…）。」
- 只给 `when_day`、不给 `when_troops` 的命令没有过期时间：要么那天执行，要么城丢了/军队没了作废。
- 只给 `when_troops` 的命令从**下单日**起算 60 天。

## 已知限制

- **只在内存**：不写存档；退出重进、重开对局、停服都会清空（`SimHost` 在 `startEmpty` / `onServerStopped` / `reset` 显式 `clear`，换 `SandboxSim` 实例时 `tickDay` 也会自清）。这是工单定的。
- **只有两种条件**，不能表达「兵力到全国的百分之几」「敌国宣战了」「城数 ≥ N」等；要加得扩参数或换结构。
- **没有撤单入口**：玩家/AI 目前无法主动取消已记下的命令，只能等它执行、过期，或把城/军队弄丢。
- **兵力口径**：`order_army` 看老家城驻军，`set_city_policy` 看每座城的最小值；都不是「全国总兵力」。
- **通知只发在线玩家**：离线时通知只进服务端日志，不补发；离线期间条件满足仍会照常执行。
- **执行不看对局阶段外的额外闸门**：`executePending` 复用 `apply`，不会重复查 `GamePhase` / 玩家在线；
  但 `SimHost` 只在模拟推进时调 `tickDay`，对局不推进就不会执行。
- 单测 classpath 没有 Minecraft，`PendingOrdersTest` 用等价小执行器代替 `AiActionService::executePending`；
  动作参数到执行口的接线由 GameTest 覆盖。

## 门禁读数

见 `GATES.md` G426 ~ G432（主检出追加）。下面只记关键命令与实测：

- **G426** `./gradlew build --console=plain` → `BUILD SUCCESSFUL`，exit 0。
- **G427** `./gradlew test --rerun-tasks --console=plain` → exit 0；`build/test-results/test/*.xml` 汇总
  91 个 suite / 624 tests / 0 failures / 0 errors / 0 skipped。
- **G428** `./gradlew test --tests "com.yumo233.worldbox.advisor.PendingOrdersTest"`：
  `dayConditionWaitsUntilDay30` 通过——第 1~29 天 `army.targetCityId` 恒为 0 且队列仍有 1 条，
  第 30 天日结后 `targetCityId` 等于目标城且队列清零。
- **G429** 同一次运行：
  - `troopConditionWaitsForSixtyThenFires`：兵 59 时城策仍为 `EXPAND`、队列 1 条；人口抬到 700
    （驻军 60）的那天日结后城策变 `MUSTER`、队列清零。
  - `troopConditionExpiresAfterSixtyDays`：60 天都只有 59 兵 → 第 60 天出队，城策未变，
    通知含「等了 60 天」「作废」。
- **G430** 同一次运行：`capturedCityDropsTheOrderWithoutExecuting`（城改属敌国 → 通知含「不是你的了」、
  城策未变、队列清零）、`destroyedCityDropsTheOrderWithoutExecuting`（`resetToEmpty` → 通知含「不在了」、队列清零）。
- **G431** 改动文件里不含 `AiPlan.java`（本仓库没有该文件，`build.gradle` 里 yumoai 版本未改）；
  `SimEventKind.java` 不在 `git diff` 里，枚举仍是 10 项；
  `grep -i 'save\|DataVersion\|SimStateRecord' advisor/PendingOrders.java` 零命中。
- **G432** 本报告。