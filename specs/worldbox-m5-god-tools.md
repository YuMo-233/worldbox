# 工单：世界盒子 M5 —— 神级干预

基线：`master` = `ebdc12c`（M3 已合入）。分支从 master 开，命名 `YuMo/sanddab-m5-god`。
Done means（主人的原话）：能升降地形、放置移民建立新城、对城市下扩张/攻击指令，指令立刻反映到世界与后续模拟中。

## 一、硬约束

1. **不引任何新依赖**。
2 . 服务端逻辑为主；客户端专属类一律放 `client/ui`，纯数据放 `net`，服务端不许 import 客户端包。
3. 不改 `sim` 包的模拟数学（`SimRules` / `CityGrowth` / `Battle` 一个数都不许动），只通过 `SimControl` 下指令。地形改造是**世界层**的事（改方块 + 重发高度图），不放 sim。
4. 所有改动必须落在 `worldbox:sandbox` 维度内，越界截断、不许动主世界。
5. 测试 hermetic：不读 `run/config`；512 与 1024 两种沙盘尺寸都要绿。
6. 不改 M1/M2/M3 已过的门禁断言。

## 二、要做的三招

新建 `com.yumo233.worldbox.god` 包（世界层干预），和 `com.yumo233.worldbox.command.SandboxGodCommands`（指令层）。

### 1) 升降地形（神的手）
- `/worldbox sculpt raise|lower|flatten <radius> <amount>`：以**玩家视线落点**为中心（`player.pick(...)` 打到沙盘地表，取 x/z；打不到就用玩家脚下投影），半径 `radius`（1~256 格），按列改高度 `amount` 格（raise/lower 1~32；flatten 不用 amount，直接压到中心点当前高度）。
- 显式坐标版给测试用：`/worldbox sculpt at <x> <z> raise|lower|flatten <radius> <amount>`。
- 高度夹紧在 `worldbox-common.toml` 的 `sandbox.*` 允许区间内（现有边界：地面最高 ≤95，跟 M1 一致；最低不低于 40），超了夹住并在回话里说被夹了几列。
- **有城的列不改**（城的方块不能被埋/悬空）：被跳过的列数写进回话和日志。
- 改完立刻**重发高度图**（复用 `far/SandboxHeightmapSender`），并在回话里报 `重发高度图 seq=<N>`。客户端远景网格与地形贴图必须立刻跟上。
- 每格改动用 `level.setBlock(pos, state, 2)`（同 M3），分帧：单次指令最多改 `SculptPlan.MAX_BLOCKS_PER_CALL = 20000` 格，超了分批、每 tick 走一点，像 M3 的 `CityBuilder` 那样按时间预算（复用 `build.tickBudgetMillis`）。
- **撤销**：`/worldbox sculpt undo`，回滚上一次 sculpt 的每一列旧高度；栈深 8，超了丢最旧，写进日志。

### 2) 放置移民建城
- `/worldbox settle <name>`：视线落点建城，归属**玩家自己所属的王国**；玩家没有王国就顺手 `SimControl.foundPolity("<玩家名>的国", 调色板下一个颜色)`，然后建城。
- `/worldbox settle for <polityId> <name>`：指定王国建城（给裁判用）。
- 位置非法时（水 / 出界 / 离别的城太近）不崩：把 `IllegalArgumentException` 的原文翻成一行大白话回话（例如「这块地离城 #4 太近」）。
- 建城成功后**立刻触发一次 `CityBuilder` 铺第一版房屋**（不然要等下一次自动 tick），并在回话里报新城 id、坐标、人口、所属王国。铺完的方块数写日志。

### 3) 对城市下令
- `/worldbox order expand <cityId>` → `SimControl.orderExpand(cityId)`，回「城 #id 已下令扩张」。
- `/worldbox order attack <cityId> <targetCityId>` → `SimControl.orderAttack(cityId, targetCityId)`，回「城 #a 已出兵打城 #b（兵力 K）」。至少要断言出了一句带兵力数字的话。
- 城不存在 / target 不存在 / 出兵不足这类情况不崩：翻成一行大白话，并把原因（`IllegalArgumentException` 原文）写日志。

## 三、权限

- `/worldbox` 整根已经是 `hasPermission(2)`，本单不改权限层。
- 额外加一层**显式判定**并单测：`GodTools.allowed(CommandSourceStack)` → 只有 permission ≥ 2（管理员/裁判）返回 true；普通玩家 false，指令层回「只有裁判能动这个世界」，不抛异常、不崩。
- 写进 spec 的一句规矩：v1 里普通玩家**没有**上帝工具，只能跟 AI 对话干预自己的队伍；队伍系统等 M6 之后再接。

## 四、指令节点（只加一行到 `WorldBoxCommands`）

`SandboxGodCommands.node()` 返回 `LiteralArgumentBuilder<CommandSourceStack>`，在 `WorldBoxCommands.onRegisterCommands` 的链上**只加一行** `.then(SandboxGodCommands.node())`（放在 `build` 那段之后）。不要改 `pixel` / `sim` / `build` / `ui` 四段，不要动别人的方法。

子命令一览：

```
/worldbox sculpt raise|lower|flatten <radius> <amount>
/worldbox sculpt at <x> <z> raise|lower|flatten <radius> <amount>
/worldbox sculpt undo
/worldbox settle <name>                 # 归属玩家自己的王国（没有就新开）
/worldbox settle for <polityId> <name>
/worldbox order expand <cityId>
/worldbox order attack <cityId> <targetCityId>
/worldbox god status                    # 给无头验收用的一行：allowed=..  undoDepth=..  lastSculpt=raise@x,z r=N cols=K clamped=C skipped=S
```

## 五、门禁（做完追加到 GATES.md 末尾新的一节 `## M5`，不要改已有段落）

- **M5-1** `./gradlew build --console=plain` → `BUILD SUCCESSFUL`，JUnit 全绿。
- **M5-2** `./gradlew runData --console=plain` → `BUILD SUCCESSFUL`。
- **M5-3** 纯逻辑单测（JUnit，不进 MC）：把地形规划抽成纯函数 `SculptPlan`（给定中心、半径、模式、量、允许区间、禁改列集合 → 返回 `List<ColumnChange>`），断言：
  - 半径 8 的 raise 改的列数在 π·r² ±10% 内、全部在半径内；
  - 夹紧边界：中心高度 93、raise 8 → 每列都 ≤95，`clamped` 计数正确；
  - `SculptPlan.Undo` 压栈/回滚往返一致，栈深 8 之后丢最旧；
  - `GodTools.allowed` 的权限判定（用假 source 或把判定抽成 `allowed(int permissionLevel)`）。
- **M5-4** GameTest：`sculpt at 512 <中心z> raise 8 8` → 断言中心列抬高 8 格、边缘列（半径外）方块不变、盘外不变；再 `undo` → 全部复原到原方块（逐格对比原状态）。
- **M5-5** GameTest：`settle` 建城 → `sim` 城市数 +1，跑 tick 直到 CityBuilder 铺完，断言该城范围内至少有 100 个非空气方块且都是城的材质族。
- **M5-6** GameTest：`order attack` → 20 tick 内 `SimView#armies()` 出现 `marching == true` 的军队，且 `targetCityId` 正确。
- **M5-7** GameTest：sculpt 之后 `SandboxHeightmapSender` 的重发序号递增（或重发被调用一次），且新高度图里中心列的高度与世界里真实方块一致。
- **M5-8** 实跑截图：同一机位改地形前后各一张（`docs/debug_shots/m5-before.png` / `m5-after.png`），EXPECT 地形肉眼可见变化（工人自报不算，另附像素差数字）。
- **M5-9** 权限：非 op 玩家执行 `sculpt` / `settle` / `order` 一律回「只有裁判能动这个世界」，世界里不产生任何方块变化（GameTest 里用 permission 低的假 source 断言）。

门禁格式照抄 GATES.md 现有写法（`CHECK:` / `EXPECT:` / `CWD: .`），实测输出原文粘在条目下面，不许编。

## 六、实跑环境

- 全机只允许一个 MC 窗口：起客户端前 `C:\Users\Administrator\.orca\bots\bot\bin\mcgate.cmd acquire --holder "m5-god" --kind visual --hold 40`，跑完 `release --holder m5-god --kind visual`。
- 端口用 **25609**：`run/config/aiscaffold-common.toml` 里 `[http] port = 25609`。
- aiscaffold jar：`D:/app/mc-ai-scaffold/build/libs/aiscaffold-1.0.0.jar` 拷进 `run/mods/`（只放运行目录，不写 `build.gradle`）。
- 截图存 `docs/debug_shots/`（已 gitignore），文件名带 `m5-` 前缀。
- 调试方法见 `docs/debug_md/sandbox_debug.md` 和 `docs/debug_md/common_debug.md`。

## 七、交付

- 分支 `YuMo/sanddab-m5-god` 自己提交，**不要开 PR**（无远程），不合 master，我合并。
- 写 `docs/reports/m5-god-tools.md`：做了什么、门禁实测原文、没做到的（如实写）、下一步建议。
- 交活时把「门禁命令 + 实测输出 + commit id」一起报。
