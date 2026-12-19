# A3 居民行为层（ADR 0023 落地）

实现 ADR 0023「居民行为层」：让居民从「站桩的实体」变成「会在城里自己做点事」的角色。
一次决策只出一个行为；高优先级层压过低优先级层；同层按权重抽；每个行为各自带冷却。

## 改了什么

行为判定与选择全部落在 `sim/behaviour/`（纯 Java，不碰 Minecraft，单测直接跑），
实体侧只做一层薄执行器。

| 文件 | 作用 |
|---|---|
| `sim/behaviour/BehaviourLayer.java` | 四个优先层：LOW(0) / MID(1) / HIGH(2) / CRITICAL(3) |
| `sim/behaviour/ResidentBehaviour.java` | 五种行为的定义（所属层 / 权重 / 冷却） |
| `sim/behaviour/BehaviourRandom.java` | 确定性随机源（世界种子 + 居民 id + 决策序号 → SplitMix64） |
| `sim/behaviour/ResidentBehaviourBrain.java` | 决策核心：取最高层可用的那层，按权重抽一个 |
| `sim/behaviour/BehaviourCooldowns.java` | 每个行为各自的冷却记账（冷却中 = 不在候选集里） |
| `sim/behaviour/ResidentBehaviourSelector.java` | 加权抽取（饥饿时把「吃饭」权重乘 2） |
| `sim/behaviour/ResidentGates.java` | 四道闸：只过滤候选集，不做「抽完再取消」 |
| `sim/behaviour/ResidentBehaviourState.java` | 决策用的状态快照（10 个布尔 + 是否闲） |
| `sim/behaviour/ResidentAnchors.java` | 城级的家点 / 工作点 / 食物点（确定性，不加经济） |
| `sim/behaviour/IdleMotion.java` | 闲时的低频位移 + 随机转身（间隔可配） |
| `sim/behaviour/SimPathGrid.java` | 模拟层共用网格 A*（一张网格、一套搜索，同输入必得同一串路径点） |
| `sim/behaviour/SimPathFollower.java` | 沿路径按固定步长推进，每 tick 产出位置（纯几何，无随机） |
| `sim/behaviour/BehaviourPlan.java` | 行为意图（目的地 + 路径点 + 朝向），不含任何实体操作 |
| `entity/SimAgentTarget.java` | 共用基类的目标 setter 接口（行为层只写这里） |
| `entity/ResidentBehaviourGoal.java` | 实体侧执行器：每 4 tick 决策一次，把结果翻成「去哪、朝哪、走哪串点」 |
| `entity/AbstractResident.java` | `registerGoals()` 挂上这一个 goal；实现 `SimAgentTarget`；过渡版 `applySimTransform` |
| `Config.java` | 新增 `residentIdle.*` 五项配置 |

### 寻路与跟随：模拟层网格 A* + 基类只跟随

ADR 0025（共用实体抽象层与移动分层）把这条链路定死了，本实现照它写：

| 层 | 谁 | 做什么 |
|---|---|---|
| 模拟层（唯一权威） | `sim/behaviour/SimPathGrid` + `SimPathFollower` | 算路径点、每 tick 产出位置与朝向 |
| 实体层（表现跟随） | `AbstractResident.applySimTransform(tx, tz, targetYaw, partialTick)` | 只推进位置、喂走路动画、按位移方向转身 |

`SimPathGrid` 是一张网格 8 邻域 A*：出队按 `(f, h, x, z)` 四级决胜，展开次序只由坐标决定，
**同一起终点、棋盘与探针结果，路径点序列逐字相同**。`SimPathFollower` 沿这串点按固定步长推进，逐拍位置同样可重放。

`ResidentBrain.findPath` 有服务端世界探针时按 `SimHazardRules` 绕开岩浆 / 火 / 深水格及其安全边距（分别为 3 / 2 / 1 格），
也避开与四邻地表高差 ≥ 4 格的格子。起点或终点不可通行、或找不到路径时返回空列表；没有探针时只用棋盘边界。

**不调原版 `getNavigation()`**（ADR 0025 决定第 4 条，硬禁止）：原版每个实体一套搜索结构，
活跃集 256 人时是几百套并存，撑不住；而且它吃世界状态与随机源，重放对不上。
本仓库 `getNavigation()` **实际调用数为 0**（仅两处 Javadoc 提及）。

IDLE 微动不走寻路：`setSimDestination` 收到空路径时按两点直线走，碰墙滑、走不到就放弃
（ADR 0025 决定第 2 条 / ADR 0023 第 62 行）。

`SimAgentEntity` 尚未合入，本分支的 `AbstractResident` 带一份**过渡版** `applySimTransform`
（签名与语义照 ADR 0025 写死）。基类落地后删掉该方法、改为继承，行为层与模拟层都不用改。

### 五种行为（层 / 权重 / 冷却）

| 行为 | 层 | 权重 | 冷却(tick) |
|---|---|---|---|
| 随机移动 WANDER | LOW | 10 | 40 |
| 回家 GO_HOME | MID | 6 | 200 |
| 求职 SEEK_WORK | MID | 5 | 400 |
| 吃饭 EAT | HIGH | 8 | 300 |
| 逃跑 FLEE | CRITICAL | 20 | 60 |

## 配置项

全在 `residentIdle` 下（`Config.java`），单位 tick / 格：

| 键 | 默认 | 范围 | 含义 |
|---|---|---|---|
| `moveIntervalMinTicks` | 60（3s） | 1-12000 | 闲时随机位移的最短间隔 |
| `moveIntervalMaxTicks` | 160（8s） | 1-12000 | 闲时随机位移的最长间隔（实际在 [min,max] 内按居民确定性取） |
| `moveMaxDistance` | 4 | 1-32 | 一次位移的最大距离；不做寻路，走不到就放弃 |
| `turnIntervalMinTicks` | 80（4s） | 1-12000 | 闲时随机转身的最短间隔 |
| `turnIntervalMaxTicks` | 200（10s） | 1-12000 | 闲时随机转身的最长间隔 |

调法：**调大更静止、调小更躁动**。把两个位移间隔都拉到极大 = 只起身不挪窝（转身照样生效）；
关掉位移那条判据就是靠这个验的（单测 `idle_turn_works_when_move_disabled`）。

## 四道闸（过滤候选集，不是抽完再取消）

| 触发 | 被挡掉的行为 |
|---|---|
| 正在打架（有活着的攻击目标） | 吃饭 / 回家 / 求职 |
| 手上有收不了的任务 | 一切「会换目标」的行为 |
| 正在睡觉 | 除逃跑外全挡 |
| 被惊到（刚挨打） | 除逃跑外全挡 |

逃跑对「睡觉 / 惊到 / 有任务」三行都豁免——生存反射该压过这些，和 ADR 表里这两行的口径一致。

## 用了哪些近似

实体层拿不到 ADR 描述的理想信号，`snapshot()` 里用最近的可得量顶替，这里写清楚：

| ADR 概念 | 近似用的量 |
|---|---|
| 正在打架 | `getTarget()` 还活着（有攻击目标） |
| 有收不了的任务 | 模拟层目标还没走完（`hasSimTask()`），不读原版导航 |
| 在睡觉 | `isSleeping()` |
| 被惊到 | `hurtTime > 0`（刚挨打的短窗口） |
| 饿了 | 每个居民自己的计时器 `hungerTicks` ≥ 1200 tick |
| 有工作 | `duty != CITIZEN` |
| 城里有空位 | 所属城 `sim.city(cityId) != null` |
| 附近有威胁 | 12 格内有敌对生物（`Enemy`，含凋零）、末影龙或别城居民 |

家点 / 工作点 / 食物点原先 sim 里没有，新增 `ResidentAnchors`：按城中心 + 确定性偏移算出来，
不引入任何经济或新玩法，重放同种子得到同一套锚点。

## 怎么验的

- 单测 `src/test/java/com/yumo233/worldbox/sim/behaviour/ResidentBehaviourTest.java`，20 条：
  四道闸各一条「挡得住」，优先级压权重，CRITICAL 压全层，加权分布比例，同种子同结果（确定性），
  冷却生效 / 到期解冻，冷却把行为移出候选集，关位移仍转身，位移不超最大距离；
  网格寻路四条：同输入同路径点、重放序列化逐字相同、首末点连上起终点、终点被挡返回空；
  路径跟随三条：走到终点、直线微动单拍位移不超步长、逐拍位置重放一致。
- 游戏内 GameTest `src/main/java/com/yumo233/worldbox/gametest/ResidentBehaviourSeamGameTest.java`，2 条：
  `a3b1` 给目的地后位置推进、走路动画有速度（腿真在摆）、朝向跟着位移方向；
  `a3b2` 只给朝向不给目的地时 yaw 推得出去且原地不动（「转身独立于位移」在实体层成立）。
  两条都先清空 `goalSelector`，断言的是「模拟层给什么，实体就照做」。
- 云端 `build.yml`：`./gradlew build` + `runGameTestServer -Dsandbox.size=512` +
  `-Dsandbox.size=1024`（尺寸自己钉死，不读 run 配置），三档全绿。
- 云端 `visual.yml` 场景 `worldbox/residents-behaviour`：同机位、同世界时间连拍三组，
  判据只认真实命令回执里的 Pos / Rotation 差分：
  ① 静止 vs 活着（活的位置变、冻的 NoAI 一格不动，证明位移不是渲染抖动）；
  ② IDLE 前后朝向（yaw 变了，证明朝向链路通）；
  ③ 城内持续位移（有职责的平民位置一路在挪，证明「决策 → 路径 → 跟随」整条链路通）。

  画面只能证明**链路通**，证明不了「这一拍选的是哪个行为」——行为选择本身由单测钉死
  （优先级压权重、CRITICAL 压全层、加权分布、四道闸）。「转身不挪窝」同理：跟随器直接摆位、
  不吃碰撞，把居民关进坑里也拦不住它，所以不靠坑取证，改由 GameTest `a3b2` 在实体层钉死。

## 模拟层有单测、实体层没人管的洞

模拟层是纯 Java、不碰 Minecraft，单测盖得密；但它的盲区**全落在接缝上**——模拟层只管「该给什么」，
实体层管「给出去之后真发生什么」，这一层在补 GameTest 之前没有任何仪器。本轮踩到的洞都长这个形状，
一律记在这里，不埋进正文：

**朝向推不出去**：`aiStep` 在 `follower == null` 时整段 return，于是 IDLE 关掉位移、只给朝向时，
实体层永远不接这个朝向。模拟层单测 `idle_turn_works_when_move_disabled` 能过——它测的是模拟层
产不产朝向，产了；实体层有没有真的写进 `yRot`，没人管。修：`aiStep` 把「位移」和「朝向」拆成两条路，
只给朝向时走静止分支。钉死：`a3b2`（只给朝向时 yaw 误差 < 1° 且位置不动）。

**yaw 没归一**：`atan2(dz, dx) * 180 / π - 90` 的输出落在 `[-270, 90]`，实测从实体回执读到 `-256.77f`。
模拟层不碰实体 yaw（它只给一个角度值），单测无从发现，只有实体回执的 Rotation 能暴露。
修：移动与静止两侧都过 `Mth.wrapDegrees` 归一到 `[-180, 180)`。钉死：视觉判据 ②（差分读数）。

**跟随吃掉垂直下落**：过渡实现每 tick 用 `setPos` 硬摆位置，把重力与下落累积一起抹掉——跟随中的居民
被抬到空中后只掉 4.84 格就冻住、血量不掉，摔落致死用例假红。模拟层不建模重力，单测不可能覆盖。
修：离地时不跟随、不推进路径，落地再续，空中只保留朝向（限制记在下面「过渡实现收尾」一节）。
钉死：`g211_fall_kills_resident`——本分支没写它，但它是现成的回归网，恰好接住。

**死亡与实体 tick 的耦合**：原版移除尸体只有一条链——`baseTick()` 里 `deathTime++`，到 20 就
`remove(KILLED)`；`Level.shouldTickDeath()` 恒为 `true`，没有任何否决点。而 `ServerLevel.tick()` 遍历
`entityTickList` 时，是**按实体当前区块是否在 `inEntityTickingRange` 内、每 tick 实时判定**要不要 tick 的：
不在范围就整段跳过，`deathTime` 于是冻住、`remove` 永不发生，现象正是 `health=0.0` 却 `isRemoved()` 恒 false。
也就是说，接缝只要能在实体死后继续挪它，就能把「死亡」整个冻掉。

这条在**本分支就是活的**：死亡时 `LivingEntity.isImmobile()` 返回的就是 `isDeadOrDying()`，
`LivingEntity.aiStep()` 因此走 `isImmobile()` 那一支、**根本不调 `serverAiStep()`**，`goalSelector` 不 tick——
行为层 goal 的 `canContinueToUse()`（`isAlive()`）不会被问、`stop()` 不会被调，`clearSimDestination()` 也就不跑，
`follower` 一直留着。于是 `AbstractResident.aiStep()` 里 `walking` 恒为真，尸体顺着剩余路径每 tick 被
`setPos` 挪一段、`walkAnimation` 也继续被喂。修：`aiStep` 在 `isDeadOrDying()` 时整段 return，
不 setPos、不推进路径、不喂走路动画、不转朝向。
但它**挪不出 `inEntityTickingRange`**：那是按区块算的范围（由模拟距离决定，量级是几十格以上），
而跟随位移受剩余路径长度封顶（WANDER 一次 ≤ 4 格），差两个数量级。所以这修的是「尸体被跟随器驱动」，不是
`g211_fall_kills_resident` 那次假红的原因——那次是同一 head（`c0816fc`）下 attempt 1 红、attempt 2 两档全绿，
属于断言时序 flake（六个 `runAfterDelay` 采样在毫秒级内被成批刷出，`deathTime` 尚未到 20 就断了）。
两件事分开记，不要混成「修了一个回归」。

**路径起点不是实体当前位置**：网格 A* 的 `path[0]` 是起点**格子中心**，直接交给跟随器会让实体第一拍被
拽回格子中心（约 0.7 格瞬移），破坏 ADR 0025「连续推进位置、不瞬移」。跟随器单测以 `path[0]` 为起点，
所以全绿。修：交给跟随器前先把实体当前精确位置补进序列头。钉死：`follower_straight_line_micro_step`
（单拍位移不超步长）+ `a3b1`（连续推进）。

判据：**模拟层单测通过，不算接缝上的过关证据**。接缝上的行为必须由 GameTest 或真实命令回执钉住。

## 判据对账

| 判据 | 落在哪 | 怎么算过 |
|---|---|---|
| 同存档重放 → 路径点序列逐字相同 | 单测 `path_replay_byte_identical` / `follower_replay_identical` | 同一输入跑两遍，序列化后字符串相等 |
| 全仓库 `getNavigation()` 调用数为 0 | 源码扫描 | `grep -rn 'getNavigation()' src/main/java` 只命中 Javadoc 说明，无调用 |
| 走路动画被喂（腿摆） | GameTest `a3b1` | 位移后 `walkAnimation.speed() > 0` |
| 转身时 yRot 变化 | 视觉判据 ② + GameTest `a3b2` | Rotation 差分 ≥ 15°；只给朝向时 yaw 误差 < 1° 且位置不动 |
| 死亡后尸体不被跟随器驱动 | GameTest `a3b3` | 带未完成路径死亡，先证跟随器在推进，再量后续 30 tick 水平位移 < 0.05 格；且 40 tick 后 `isRemoved()` 为真 |
| 死亡守卫本身是否承重（不是空写） | 反证对照：只回退守卫那 8 行、其余不动 | 512 档同一用例变红，`corpse drift = 0.5400`；加回守卫两档均为 `0.0000` |

`GATES.md` 不在本工区（分支从 master 切出时就没有这个文件），所以这几条没追加成 GATES 条目，
只落在上表与对应单测 / GameTest / 视觉判据里；合入时按 `GATES.md` 现有最大号 +1 补条目。

## 过渡实现收尾（等 `SimAgentEntity` 落地后删）

`src/main/java/com/yumo233/worldbox/entity/AbstractResident.java` 里从第 252 行注释
`// ---- 目标 setter 与跟随（ADR 0025；...）----` 起、到文件末尾 `applySimTransform` 方法结束的整段，就是
「`SimAgentEntity` 落地前的过渡实现」，段首注释已标明。等 `SimAgentEntity` 合进 master 后：

- 删掉这一整段：`BASE_BLOCKS_PER_TICK`、`follower` / `desiredYaw` 字段、
  `setSimDestination` / `setSimFacing` / `hasSimTask` / `clearSimDestination`、`aiStep`、`applySimTransform`；
- `AbstractResident` 改 `extends SimAgentEntity`，位置 / 朝向 / 走路动画由基类唯一负责；
- `entity/SimAgentTarget.java` 是行为层唯一依赖的门面；基类提供同名 setter 就一并删掉，行为层改指基类；
- `sim/behaviour/SimPathFollower.java` 是模拟层产点（纯 Java、不碰 MC），**保留**：
  它把路径点序列摊成每 tick 的位置，正是 ADR 0025「模拟层唯一权威」的那一半。

过渡实现有一个已知限制：它用 `setPos` 硬摆位置，会把垂直下落一起吃掉（跟随中的居民被抬到空中后
每 tick 被摆回原 Y，掉几格就冻住）。所以 `aiStep` 在离地时不跟随、不推进路径，落地再续，空中只保留朝向。
真正的 `SimAgentEntity` 按位移推进、不瞬移，不存在这个问题——这段随过渡实现一起删。

另一条同类限制是死亡：`aiStep` 不能驱动尸体（理由见上面「死亡与实体 tick 的耦合」）。

## 没做的

按 ADR 边界：A3 行为层不做完整朝向系统（只做随机转身）、不做 NPC 真自治、不动名册/人口/战斗结算（日结环境危害不归行为层处理）、
不铺整套原版行为表。赶路/战斗等行为留给后续。

`SimAgentEntity` 本身（居民与野兽共用的父类、扫描与摆位合并）不在本分支，见 ADR 0025。

**已知例外**：`ResidentEntityService` 复活摆位用 `level.getRandom()` 取初始朝向（`entity.moveTo` 的 yaw 参数）。
那是实体生成摆放、不是行为决策，属于实体同步范围，本分支不动；若将来要求整局重放逐字一致，
这一行要改成按居民 id 派生的确定性朝向。
