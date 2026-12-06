# 工单：世界盒子 M6 —— 三国开局、选点流程与存档

基线：`master` = `e063f20`（M4 `067ddcb` + M5 `2a37662` + M3b 城市生长/外观重做 `d65a76d`/`e063f20` 都已合入）。
**开工前先 `git log --oneline -5` 核对**，缺 M3b（`build/CityPlots.java`、`CityMaterial.PLATFORM_DELTA_CAP = 20`）就先停下问我，别照旧 `CityLayout` 行为写。
分支：`YuMo/sanddab-m6-setup`。
Done means（主人的原话）：一张三国小大陆开局，跑一段时间能自己打起来；玩家能干预；退出重进后世界状态不丢；G1–G4 全过。
设计依据：`docs/adr/0003-setup-flow-and-roles.md`（开局流程、选点规则、权限、时间控制）、`docs/adr/0005-city-growth-and-foundation.md`（固定宅基地表 + 整片垫平）、`docs/adr/0007-city-appearance-tiers.md`（分级材质）、`docs/adr/0002-one-world-two-look.md`。

> **v2（2026-12-05）**：M3b 合并后城市布局整包换掉了（`CityLayout.fingerprint` 随机序 → `CityPlots` 固定宅基地表，tier3/4 整片垫平，tier 分级材质）。本版把凡是引用「初始部落 15–25 格见方 / 一座小屋 + 一圈矮墙 + 一小块农田」这类旧描述的地方全部改成按 `CityPlots` 的表驱动表达，并补了 `SimControl` 存档恢复入口与「自动开局要清掉」两条。

## 一、硬约束

1. 不引新依赖。
2. 服务端权威：所有「投部落/暂停/调速」都是**意图 → 服务端校验 → 生效**，客户端不许直接改世界或 sim。客户端只发请求、收结果。
3. 不改 `sim` 包已经定下的数学（`SimRules`/成长/战斗），只通过 `SimControl` 下指令。存档是**包装层**，不改 sim 内部算法。
   **允许**给 `SimControl`/`SimView` 加入口方法（见 §四.1），不许改它们的算法。
4. 测试 hermetic：不读 `run/config` 的临时值，512 与 1024 两种尺寸都绿。
5. 不改 M1–M5、M3b 已过的门禁断言。
6. 客户端专属类放 `client/*`，纯数据放 `net`，服务端不许 import 客户端包。
7. **不许用 `Math.random`/`Random`**：一切随机必须来自 `(seed, ...)` 派生，同 seed 同结果。

## 二、三件事

### 1) 选点模式与开局（ADR 0003 §开局 / §选点规则）

- `/worldbox setup start`：把沙盘时间**暂停**（`SimControl.setSpeed(0)`），所有在沙盘里的玩家进入**选点模式**。
  - 注意 `SimHost.create()` 默认会自动开局（玩家部落 + `sim.aiPolities` 个 AI 王国，见 `Config.SIM_AI_POLITIES` 默认 2）。进选点模式前必须先把这套自动开局**清掉**：`CityBuilder.clearAll(server)` + 让 sim 回到「零王国零城、速度 0」的空局（复用 §四.1 的入口）。否则世界里会同时存在自动开局那几座城和你投的部落。
- 选点模式下的客户端表现（`client/setup/PlacementOverlay`）：
  - 远景网格上把**合法落点区域**高亮（绿）/非法区压暗（红），合法判定走服务端算好的一次性合法性栅格（每 8 格采样一份，随快照下发），别让客户端自己猜规则；
    - 1024 沙盘 = 128×128 格，用 `byte[]` 位掩码（0=合法 / 1=水 / 2=太陡 / 3=太近 / 4=出界）下发，别发对象列表。
  - 鼠标指向哪里就在那一格上画预览框，**尺寸 = 初始城的建成区边长**（见 §八：tier2 = `CityPlots.BUILD_RADIUS[2]=16` → 33×33 格），不是拍脑袋的 15–25。
  - 屏幕下方一行提示：`可建立部落` / `不可建立：水里` / `不可建立：坡太陡` / `不可建立：离城 X 太近` / `不可建立：超出沙盘`（原因码由服务端给，客户端只显示文案）。
- 点击落点 → 客户端发 `PlaceTribePayload{x,z,name}` → 服务端校验（`SimTerrain.isSettleable` / 坡度 > `SimRules.MAX_SLOPE_STEP`(=3) / 离任何城 < `sim.settleMinDistance` / 出界）→ 合法才 `SimControl.foundPolity` + `SimControl.foundCity`，**然后立刻让 `CityBuilder` 按新表的初始城铺一遍**（见 §八：tier2 一座，半径 16 格，1 圈圆石基座+木栅栏城墙，4 块固定农田槽，不垫平）。
  - 合法性判定的纯逻辑抽成 `sandbox/SetupSites.java`（可单测、不碰 MC），`SimHost.findSite`/`tooClose` 那套逻辑挪过去或复用，别在指令里重写第二遍。
- 每个玩家只能投一次（投过就不能再投，除非 `/worldbox setup reset`，裁判可用）。
- 所有人投完，房主执行 `/worldbox setup go` 解除暂停，世界开跑。

### 2) 三国小大陆开局

- `/worldbox setup three [seed]`：不给玩家投落，直接给你一张**现成的三国局面**：
  - 3 个 AI 王国，每个 1 座初始城，城间距 ≥ `settleMinDistance`（默认 100）；
  - 位置由 seed 决定（同 seed 同局面，确定性，禁 `Math.random`），三座城尽量分布在三角上、都在合法地面；
  - 每座城初始人口 **60**（→ tier 2：`SimRules.TIER2_POPULATION=50 ≤ 60 < TIER3_POPULATION=200`），粮食按 ADR 0003「人口几个，粮食刚好够」；
  - **铺完方块 + 清掉 `SimHost.create()` 的自动开局**（同 §二.1 那条），`setup go` 自动解除暂停。
- 这是 v1 主推的开局（单机一个人也能直接看三国打起来）。

### 3) 存档（退出重进不丢）

- 新增 `net/SimStateRecord.java`（Gson 友好的纯数据，含 `dataVersion = 1`）：
  - `seed`、`day`、`speed`、`settleMinDistance`、`marchSpeedBlocksPerDay`、`techFoodThreshold`、`playerPolityId`；
  - `nextCityId`、`nextArmyId`、`nextPolityId`（**恢复后 id 接着往下发，不许撞车**）；
  - `polities[]`（id/name/colorArgb/capitalCityId）、`cities[]`（id/polityId/x/z/name/population/food/troops/happiness/tech/tier/walls/foundedDay）、`armies[]`（id/polityId/homeCityId/x/z/strength/targetCityId/marching）。
  - 读档时 `dataVersion` 不认识就丢弃整份并记日志，不崩。
- 新增 `sandbox/SimSavedData`（`SavedData`）只负责 `SimStateRecord` 的落盘/读盘；**挂哪个世界由你定并写清理由进 `docs/debug_md/sandbox_debug.md`**（沙盘维度还是 overworld，一条理由）。
- `SimControl` 加恢复入口（§四.1），`SimHost` 载入时优先从存档恢复，没有再走 `create()` 新建；恢复后 sim 的 `next*Id` 必须用存档里的值。
- 存档必须**不依赖** CityBuilder 的中间态：退出时正在铺的城，重进后重新从头铺（M3 的幂等布局 + M3b 的 `(seed, cityId, tier)` 固定宅基地表共同保证）。
- `/worldbox save info`（一行：day/speed/城数/军队数/存档版本）与 `/worldbox save now`（立刻落盘）给验收和排障用。

## 三、权限与时间控制

- 房主 = 单机时的 op / 联机时的首个 op。只有房主能 `setup go`、`setup reset`、`sim speed 0|1|2|4`；其他人执行回「只有房主能改时间」。
- 普通玩家能进选点模式、能投自己那一个部落；不能 reset、不能改速度。
- 判定抽成纯函数 `HostGate.isHost(permissionLevel, isFirstOp)` 之类并单测，别散落在指令里。

## 四、契约入口（只加方法，不改算法）

### 4.1 `SimControl` 新增（M6 需要，实现方在 `SandboxSim` 里补）

```java
/** 从存档整份恢复：覆盖 polities/cities/armies、day/speed、settle 等配置，并把 next*Id 设成给定值。 */
void restoreState(SimStateRecord state);

/** 清空成空局（零王国零城，速度 0，next*Id 归 1）。setup start / setup three 先调它。 */
void resetToEmpty();

/** 读回当前状态，给 SimSavedData 落盘用。 */
SimStateRecord currentState();
```

`SimView` 若需要暴露 `nextCityId()` 之类可以加，但存档读走 `currentState()` 就够。

### 4.2 指令树（`WorldBoxCommands` 只加一行）

新建 `command/SandboxSetupCommands`，提供 `node()`，在 `onRegisterCommands` 链上只加一行 `.then(SandboxSetupCommands.node())`。不要改 `sim`/`pixel`/`build`/`ui`/`sculpt`/`settle`/`order` 这些段。

```
/worldbox setup start          # 清掉自动开局 → 空局 → 暂停时间，进选点模式
/worldbox setup three [seed]   # 三国开局（seed 省略就用 SimHost.deriveSeed 的同一个值）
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
  - 落点合法性判定：水里/陡坡/太近/出界/合法 五种各一条断言，边界值（正好 `settleMinDistance`、正好 `MAX_SLOPE_STEP`）算合法；
  - `setup three` 的选址纯函数：同 seed 两次跑出完全相同的三个坐标；三个坐标两两距离 ≥ `settleMinDistance`；都在合法地面；
  - `HostGate` 权限判定；
  - `SimStateRecord` 编解码往返（含空军队、含 500 座城、`dataVersion` 乱码不崩）；
  - `SimControl.restoreState` 之后 `nextCityId` 等于存档里的值（用假实现或 `SandboxSim` 直接跑）。
- **M6-4** GameTest：`setup three 12345` → 3 个王国、3 座城（tier 都是 2）、两两距离 ≥ 100，各自 `CityBuilder` 铺完后**城外有城墙方块**（tier2 有 1 圈墙）、**城内 ≥100 个非空气方块**、**脚下没有平台**（tier2 不垫平，抽查一两列原始地形高度仍在）。
- **M6-5** GameTest：`setup start` 之后 `SimView#speed()==0`，`setup go` 之后 `speed()>0`；非房主 source 调 `setup go` 失败且 `speed()` 不变。
- **M6-6** GameTest 存档往返：跑 40 tick → `save now` → `SimHost` 从 `SimSavedData` 恢复 → `day`/`speed`/城数/每座城人口/军队数全部相等，且恢复后再 `foundCity` 出来的 id 不与已有城撞。
- **M6-7** 实跑截图：`setup start` 后远景网格上有绿/红合法区高亮 + 鼠标悬停提示（`docs/debug_shots/m6-placement.png`）；`setup three` 后同一机位截图能看到三座城的疆域与名牌（M4 的能力）。
- **M6-8** 真存档验证（一定要做）：进游戏 `setup three` → 跑 60 tick → 退出世界 → 重进 → `/worldbox save info` 与 `/worldbox setup status` 里的 day/城数/人口和退出前一致（贴两次输出的原文）。
- **M6-9** 自跑十分钟：`setup three` + `sim speed 4` 跑 10 分钟（或等价 tick 数），不崩、无异常日志、城池数量与人口单调合理（允许有战损），贴日志尾部。

门禁格式照抄 GATES.md 现有写法（`CHECK:` / `EXPECT:` / `CWD: .`），实测输出原文粘在条目下面，不许编。

## 六、实跑环境

- 全机只允许一个 MC 窗口：`C:\Users\Administrator\.orca\bots\bot\bin\mcgate.cmd acquire --holder "m6-setup" --kind visual --hold 50`，跑完 `release --holder m6-setup --kind visual`（**release 必须带 `--kind`**）。抢不到槽就等，不许硬起第二个。
- 端口 **25610**：`run/config/aiscaffold-common.toml` 的 `[http] port = 25610`。
- aiscaffold jar：`D:/app/mc-ai-scaffold/build/libs/aiscaffold-1.0.0.jar` 拷进 `run/mods/`（只放运行目录，不写 `build.gradle`）。
- 截图存 `docs/debug_shots/`（已 gitignore），前缀 `m6-`。
- 跑完 GameTest 两档之后**把 `run/config/worldbox-common.toml` 的 `sandbox.size` 改回默认值 1024**（`Config.java:44` 就是 `.defineInRange("sandbox.size", 1024, 128, 2048)`，别留在 512）。

## 七、交付

- 分支 `YuMo/sanddab-m6-setup` 自己提交，**不开 PR**（无远程），不合 master，我合并。
- 写 `docs/reports/m6-three-kingdoms.md`：做了什么、契约加了哪几个方法、门禁实测原文、没做到的（如实写）、下一步建议。
- 交活时报「门禁命令 + 实测输出 + commit id」。
- **别再把几十张截图 Read 回看**（会话上下文 32MB 会被撑爆）：截图存盘，看图归我。最终回复只许纯文字。

## 八、M3b 之后的初始城怎么表达（替换掉旧工单的「一座小屋 + 一圈矮墙 + 一小块农田」）

初始城一律 **tier 2**，靠 `CityPlots` 表铺，不再手写「小屋/矮墙/农田」：

| 项 | 值 | 出处 |
| --- | --- | --- |
| 建成区半径 | `CityPlots.BUILD_RADIUS[2] = 16` → 33×33 格 | `CityPlots.java:29` |
| 城墙 | `wallRingCount(2) = SimRules.wallsForTier(2) = 1` 圈，圆石基座 1 格 + 木栅栏 2 格 | `CityPlots.java:67` |
| 城内可建半径 | `innerRadius(2) = wallRadius(2) - 2 = 15` | `CityPlots.java:76` |
| 宅基地 | `plots(seed, cityId, tier=2, cx, cz)`，人口 60 → `filledPlots(2, 60) = clamp(3+2, 3, HOUSE_CAP[2]=8) = 5` 栋 | `CityPlots.java:24,57` |
| 农田 | 固定槽 `FARM_SLOTS[2] = 4`，只增不减 | `CityPlots.java:33` |
| 广场 | `plazaHalf(2) = 3` | `CityPlots.java:31` |
| 平台 | **没有**（tier2 不垫平，保留原始起伏） | ADR 0005 §3 / ADR 0007 |
| 王宫 | 没有（`palaceHalfWidth(2) = 0`） | `CityPlots.java:90` |

- 人口必须落在 `[50, 200)` 才是 tier 2；想再小可以降到 tier 1（`BUILD_RADIUS[1]=10` → 21×21，`wallsForTier(1)=0` **没有城墙**，M6-4 的「城外有城墙」就不成立），所以**默认 60**。
- tier3/4 的初始城会触发整片垫平（半径 `platformRadius(3)=55` / `(4)=75`，即 111²/151² 列），一座城就是几万格的方块量，开局会卡很久 —— v1 别用。
- `CityBuilder.applyPlan` 已经按 y 排序（additions 升序、removals 降序），你不用管自下而上的问题。
