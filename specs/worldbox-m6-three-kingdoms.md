# 工单：世界盒子 M6 —— 三国开局、选点流程与存档

基线：`master` = M4、M5 合并之后的 HEAD（开工前先 `git log --oneline -5` 确认，M4/M5 没合进来就别开工，先问我）。
分支：`YuMo/sanddab-m6-setup`。
Done means（主人的原话）：一张三国小大陆开局，跑一段时间能自己打起来；玩家能干预；退出重进后世界状态不丢；G1–G4 全过。
设计依据：`docs/adr/0003-setup-flow-and-roles.md`（开局流程、初始部落尺寸、选点规则、权限、时间控制）与 `docs/adr/0002-one-world-two-look.md`。

## 一、硬约束

1. 不引新依赖。
2. 服务端权威：所有「投部落/暂停/调速」都是**意图 → 服务端校验 → 生效**，客户端不许直接改世界或 sim。客户端只发请求、收结果。
3. 不改 `sim` 包已经定下的数学（`SimRules`/成长/战斗），只通过 `SimControl` 下指令。存档是**包装层**，不改 sim 内部算法。
4. 测试 hermetic：不读 `run/config` 的临时值，512 与 1024 两种尺寸都绿。
5. 不改 M1–M5 已过的门禁断言。
6. 客户端专属类放 `client/*`，纯数据放 `net`，服务端不许 import 客户端包。

## 二、三件事

### 1) 选点模式与开局（ADR 0003 §开局 / §选点规则）

- `/worldbox setup start`：把沙盘时间**暂停**（`SimControl.setSpeed(0)`），所有在沙盘里的玩家进入**选点模式**。
- 选点模式下的客户端表现（`client/setup/PlacementOverlay`）：
  - 远景网格上把**合法落点区域**高亮（绿）/非法区压暗（红），合法判定走服务端算好的一次性合法性栅格（每 8 格采样一份，随快照下发），别让客户端自己猜规则；
  - 鼠标指向哪里就在那一格上画一个「初始部落 15–25 格见方」的预览框；
  - 屏幕下方一行提示：`可建立部落` / `不可建立：水里` / `不可建立：坡太陡` / `不可建立：离城 X 太近`（原因由服务端给，客户端只显示）。
- 点击落点 → 客户端发 `PlaceTribePayload{x,z,name}` → 服务端校验（水里 / 坡度 > `MAX_SLOPE_STEP` / 离任何城 < `sim.settleMinDistance` / 出界）→ 合法才 `SimControl.foundPolity` + `SimControl.foundCity`，然后**立刻**让 `CityBuilder` 铺出这座初始部落：一座小屋 + 一圈矮墙 + 一小块农田，占地 15–25 格见方。
- 每个玩家只能投一次（投过就不能再投，除非 `/worldbox setup reset`，裁判可用）。
- 所有人投完，房主执行 `/worldbox setup go` 解除暂停，世界开跑。

### 2) 三国小大陆开局

- `/worldbox setup three [seed]`：不给玩家投落，直接给你一张**现成的三国局面**——
  - 3 个 AI 王国，每个 1 座初始城，城间距 ≥ `settleMinDistance`；
  - 位置由 seed 决定（同 seed 同局面，确定性，禁 `Math.random`），三座城尽量分布在三角上、都在合法地面；
  - 每座城初始人口/粮食按 ADR 0003 的「人口几个，粮食刚好够」；
  - 铺完方块后 `setup go` 自动解除暂停。
- 这是 v1 主推的开局（单机一个人也能直接看三国打起来）。

### 3) 存档（退出重进不丢）

- 新增 `sandbox/SimSavedData`（`SavedData`，挂在 `worldbox:sandbox` 维度或 overworld，选一个并写清理由进 `docs/debug_md/sandbox_debug.md`），存：
  - `seed`、`day`、`speed`、`settleMinDistance`、`marchSpeedBlocksPerDay`；
  - `polities[]`（id/name/color/capital/cityIds）、`cities[]`（全字段，含 polishId/tier/walls/pop/food/troops/happiness/tech/foundedDay）、`armies[]`（全字段）；
  - 版本号字段 `dataVersion = 1`，读的时候不认识就丢弃并记日志，不崩。
- `SimHost` 载入时优先从存档恢复，没有再新建；恢复后 `SimControl` 的下一个 id 要接着往下发（不许 id 撞车）。
- 存档必须**不依赖** CityBuilder 的中间态：退出时正在铺的城，重进后重新从头铺（幂等布局是 M3 就保证过的）。
- `/worldbox save info`（一行：day/speed/城数/军队数/存档版本）与 `/worldbox save now`（立刻落盘）给验收和排障用。

## 三、权限与时间控制

- 房主 = 单机时的 op / 联机时的首个 op。只有房主能 `setup go`、`setup reset`、`sim speed 0|1|2|4`；其他人执行回「只有房主能改时间」。
- 普通玩家能进选点模式、能投自己那一个部落；不能 reset、不能改速度。
- 判定抽成纯函数 `HostGate.isHost(permissionLevel, isFirstOp)` 之类并单测，别散落在指令里。

## 四、指令（只加一行到 `WorldBoxCommands`）

新建 `command/SandboxSetupCommands`，提供 `node()`，在 `WorldBoxCommands.onRegisterCommands` 链上只加一行 `.then(SandboxSetupCommands.node())`。不要改 `sim`/`pixel`/`build`/`ui`/`sculpt|settle|order` 这些段。

```
/worldbox setup start          # 进选点模式，暂停时间
/worldbox setup three [seed]   # 三国开局
/worldbox setup go             # 房主解除暂停
/worldbox setup reset          # 房主清空玩家部落，重新选点
/worldbox setup status         # 一行：phase=paused|running mode=manual|three players=K cities=C day=N
/worldbox save info
/worldbox save now
```

## 五、门禁（做完追加到 GATES.md 末尾新的 `## M6` 一节，不改已有段落）

- **M6-1** `./gradlew build --console=plain` → `BUILD SUCCESSFUL`，JUnit 全绿。
- **M6-2** `./gradlew runData --console=plain` → `BUILD SUCCESSFUL`。
- **M6-3** 纯逻辑单测：
  - 落点合法性判定：水里/陡坡/太近/出界/合法 五种各一条断言，边界值（正好 `settleMinDistance`）算合法；
  - `setup three` 的选址纯函数：同 seed 两次跑出完全相同的三个坐标；三个坐标两两距离 ≥ `settleMinDistance`；都在合法地面；
  - `HostGate` 权限判定；
  - `SimSavedData` 的编解码往返（含空军队、含 500 座城）。
- **M6-4** GameTest：`setup three 12345` → 3 个王国、3 座城、两两距离 ≥ 100，各自 `CityBuilder` 铺完后城外有城墙方块、城内至少有 100 个非空气方块。
- **M6-5** GameTest：`setup start` 之后 `SimView#speed()==0`，`setup go` 之后 `speed()>0`；非房主 source 调 `setup go` 失败且 `speed()` 不变。
- **M6-6** GameTest 存档往返：跑 40 tick → `save now` → 从 `SimSavedData` 读回并重建 → `day`/`speed`/城数/每座城人口/军队数全部相等，且新城的 id 不撞已有的。
- **M6-7** 实跑截图：`setup start` 后远景网格上有绿/红合法区高亮 + 鼠标悬停提示（`docs/debug_shots/m6-placement.png`）；`setup three` 后同一机位截图能看到三座城的疆域与名牌（M4 的能力）。
- **M6-8** 真存档验证（一定要做）：进游戏 `setup three` → 跑 60 tick → 退出世界 → 重进 → `/worldbox save info` 与 `/worldbox setup status` 里的 day/城数/人口和退出前一致（贴两次输出的原文）。
- **M6-9** 自跑十分钟：`setup three` + `sim speed 4` 跑 10 分钟（或等价 tick 数），不崩、无异常日志、城池数量与人口单调合理（允许有战损），贴日志尾部。

门禁格式照抄 GATES.md 现有写法（`CHECK:` / `EXPECT:` / `CWD: .`），实测输出原文粘在条目下面，不许编。

## 六、实跑环境

- 全机只允许一个 MC 窗口：`C:\Users\Administrator\.orca\bots\bot\bin\mcgate.cmd acquire --holder "m6-setup" --kind visual --hold 50`，跑完 `release --holder m6-setup --kind visual`。
- 端口 **25610**：`run/config/aiscaffold-common.toml` 的 `[http] port = 25610`。
- aiscaffold jar：`D:/app/mc-ai-scaffold/build/libs/aiscaffold-1.0.0.jar` 拷进 `run/mods/`（只放运行目录，不写 `build.gradle`）。
- 截图存 `docs/debug_shots/`（已 gitignore），前缀 `m6-`。

## 七、交付

- 分支 `YuMo/sanddab-m6-setup` 自己提交，**不开 PR**（无远程），不合 master，我合并。
- 写 `REPORT-m6.md`：做了什么、门禁实测原文、没做到的（如实写）、下一步建议。
- 交活时报「门禁命令 + 实测输出 + commit id」。
