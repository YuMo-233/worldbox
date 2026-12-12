# 把两条分支的接缝合在一起验一遍（#100 + #104）

## 结论

**能合，代码层面全绿，但有两件事必须先拍板再合。** 临时分支 `tmp/i204-combined` 上两档
GameTest 都是 `All 131 required tests passed :)`（512 / 1024，比原来的 124 多出 7 条新用例），
`a3b1` / `a3b2` / `a3b3` / `g211_fall_kills_resident` 全在通过名单里。

卡在两件不是「代码写错」而是「谁说了算」的事上：

1. **位移目标有两个作者**，真机上会互相覆盖（见 §6.1）。合并后 GameTest 里就红过一条，
   原因是行为层 goal 抢了探针的目标。
2. **视觉 ② 这条判据本身是单次抽样**，同一份代码两跑给出 129.9° 与 3.4°（阈值 15°），
   一绿一红（见 §5.2）。这不是合并引入的，但拿它当准入会随机红。

## 1. 分支与提交

| 项 | 值 |
|---|---|
| 临时分支 | `tmp/i204-combined`（已推到 origin，**保留着**） |
| 起点 | `origin/YuMo-233/resident-behaviour-a3` @ `0d6a4443`（PR #104） |
| 并入 | `origin/YuMo-233/creatures-c1` @ `d460e976`（PR #100） |
| merge-base | `cf2f7bb6410c7890f60aba24e9c60bffdefa45b0` |
| 合并提交 | `6cf76389` 合并两条分支的接缝 |
| 追加提交 | `89b3e36b` 补离地守卫 · `dd87f2d2` 探针摘掉目标 · 报告 |

PR #100 / #104 **都没合、没改 base、没 force-push**，`ci/visual/scenario/worldbox/creatures-bodies.sh`
（PR #108）一行没碰。

## 2. 冲突与解法

只有 `AbstractResident.java` 一处真冲突（`UU`），`Config.java`、`WorldBoxMod*.java` 都是自动合并。

### 2.1 `AbstractResident.java`

- 原来是 `extends PathfinderMob implements SimAgentTarget`，自带一段过渡实现（`BASE_BLOCKS_PER_TICK`、
  `follower`、`desiredYaw`、自己的 `aiStep()`、自己的 `applySimTransform()`）。
- 改成 `extends SimAgentEntity implements SimAgentTarget`，整段过渡实现删掉——位置、朝向、走路动画
  全归基类唯一负责。
- `SimAgentTarget` 这层门面**保留**：基类给的是 `setSimTarget`，跟门面那四个名字不同名，
  而 `ResidentBehaviourGoal` 直接持有 `AbstractResident` 调这四个名字。删门面就得改行为层和用例，
  所以四个方法留成一行转发（`setSimDestination`→`setSimTarget`，`hasSimTask`→`hasSimTarget`，
  `clearSimDestination`→`setSimTarget(NaN, NaN)`）。
- **死亡守卫没丢**，跟着搬到 `applySimTransform` 的覆写里（拦「追模拟坐标」这一件事，不放行原版物理）。
  反证记录（守卫撤掉 → `corpse drift` 0.5400）在 PR #104 的 run `48903120350`。

### 2.2 补回来的离地守卫（`89b3e36b`）

基类 `SimAgentEntity.applySimTransform` 每 tick 把 Y 贴到目标列的地形高度
（`getHeight(MOTION_BLOCKING_NO_LEAVES)`），**不管实体在空中还是地上**。居民一旦在空中还有目标，
就被每 tick 拽回地面、垂直运动被吃干净，`g211` 摔不下来也摔不死。所以在覆写里加回离地不跟随：

```java
if (this.isDeadOrDying()) { return; }
if (!this.onGround()) { return; }
super.applySimTransform(tx, tz, targetYaw, partialTick);
```

`g211` 在两档都复现了和合并前逐字相同的读数（见 §4），说明这条闸是必要的、且没别的副作用。

> 顺带指出：#100 的野兽真身也在这条路径上，同样没有离地保护。目前没有用例覆盖「野兽带目标下落」，
> 所以不红。要不要在基类里统一处理，属于 #100 的范围，这里没动基类。

## 3. 合并后的语义差（都是从过渡实现换成基类带来的）

| 项 | 过渡实现（#104 单独） | 基类（#100） | 后果 |
|---|---|---|---|
| 每 tick 位移 | 0.06 格 | **0.3 格** | 走同样的路快 5 倍，读数跟着变（§4） |
| A* 路径 | 逐点跟随 | **`path` 参数被忽略**，走直线 | 绕障能力暂时没有；网格 A* 仍在，只是实体不消费它 |
| 垂直 | 离地不跟随、保持 Y | **按目标列地形高度贴 Y** | 走到高差处会被抬上去（`a3b1 moved` 里约 3 格的垂直分量就来自这里） |

`a3b2`（原地只给朝向）两档都是 `moved = 0.0000`、`yaw = 90.00`，说明贴 Y 不影响「原地不动」。

## 4. 验收：GameTest 两档

run **`48988573844`** @ `dd87f2d2`，job `game-test` = **success**。

```
[15:02:56] [Server thread/INFO] [minecraft/GameTestServer]: ========= 131 GAME TESTS COMPLETE IN 2.015 min ======================
[15:02:56] [Server thread/INFO] [minecraft/GameTestServer]: All 131 required tests passed :)
[15:08:16] [Server thread/INFO] [minecraft/GameTestServer]: ========= 131 GAME TESTS COMPLETE IN 4.995 min ======================
[15:08:16] [Server thread/INFO] [minecraft/GameTestServer]: All 131 required tests passed :)
```

关键读数（两档完全一致，512 在 15:02、1024 在 15:07）：

```
[a3seam] a3b1 moved = 4.243
[a3seam] a3b1 walk speed = 0.006
[a3seam] a3b1 yaw = -90.00
[a3seam] a3b2 moved = 0.0000
[a3seam] a3b2 yaw = 90.00
[a3seam] a3b3 live moved = 3.000
[a3seam] a3b3 corpse drift = 0.0000
[a3seam] a3b3 removed = true
[g211] fall tick: t=20 y=-30.251164162868896 fallDistance=13.251163 onGround=false health=20.0 removed=false
[g211] fall tick: t=60 y=-57.0 fallDistance=0.0 onGround=true health=0.0 removed=true
```

两处读数要交代清楚：

- `a3b1 moved = 4.243` 不是「走了 4.243 格水平距离」。判据量的是三维 `distanceToSqr`，水平到位是
  3.000，剩下 `sqrt(4.243² − 3²) ≈ 3.0` 是垂直分量，来源是基类按目标列地形高度贴 Y（§3）。
  A3 单独跑时这个读数是 1.200（纯水平，20 tick × 0.06）。
- `a3b1 walk speed = 0.006` 是同一次改动带来的副作用：基类 0.3 格/tick，3 格的目标 10 tick 就走完了，
  判据在第 20 tick 才读，读到的是走路动画衰减的尾巴。`> 0.0f` 这条仍然成立，但**这条判据在合并后已经
  基本量不到「腿在摆」**（只是还没到能判红的地步）。真要保住它的分辨力，得把读取时刻挪到还在路上的时候。

`g211` 的读数与合并前（PR #104 的 run `48900865871` / `48903831183`）逐字相同，两档也一样。

### 4.1 中途红过一次，如实记下

run **`48986255911`** @ `89b3e36b`，job `game-test` = **failure**：

```
[14:40:18] [Server thread/ERROR] [minecraft/LogTestReporter]: resident_walks_and_turns failed at -4530505, -60, 13769069! resident：没走到目标就停了（x=-4530505.6621988015，目标 -4530497.5）
[14:40:46] [Server thread/INFO] [minecraft/GameTestServer]: 1 required tests failed :(
```

`a3b1` / `a3b2` / `a3b3` / `g211` 在这一轮里都是绿的，红的是 #100 自己的 `SimAgentGameTest`
（`g211sim` 批次，`resident_walks_and_turns`）。同一批的 `creature_walks_and_turns` 正常到位：

```
[g211] creature_legs: 站定 20 tick：yRot -90.00 → -90.00 · 位置=(-4530539.50,13769076.50) 目标 x=-4530539.50
[g211] resident_legs: 站定 20 tick：yRot -157.93 → -157.93 · 位置=(-4530505.66,13769067.92) 目标 x=-4530497.50
```

原因：探针自己把目标设到 7 格外，但合并后居民身上多了行为层 goal，它也在往同一个 sim 目标上写，
中途把探针的目标换掉（yaw 指到 -157.93°，不是 +X 的 -90°）。野兽身上没有行为层，所以精确到位。

**处理**（`dd87f2d2`）：探针开始前清空 `goalSelector`，跟 `ResidentBehaviourSeamGameTest` 同一个做法
（那边的用例注释本来就写了这条理由）。阈值、断言一条没动。改完就是 §4 的两档全绿。

## 5. 验收：视觉（居民三组）

场景 `worldbox/residents-behaviour`，判据 `ci/visual/scenario/worldbox/a3-behaviour-gate.sh`。

### 5.1 第一跑：全部成立

run **`48986269954`** @ `89b3e36b`（`shot / visual-shot` = success）：

```
PASS S0 建城成功，城 id=1
PASS S1 相机坐标可读
PASS ① 活居民前后位移 2.16 格 ≥ 1.0（位置真在变）
PASS ① 冻居民前后位移 0.000 格 ≤ 0.05（对照成立）
PASS ② IDLE 前后 yaw 变化 129.9° ≥ 15.0（真在转身）
PASS ③ 求职轨迹总位移 3.50 格 ≥ 1.0（求职不是摆设）
PASS 7 张图齐全

结论：全部成立
```

### 5.2 第二跑：② 红

run **`48988587690`** @ `dd87f2d2`（`shot / visual-shot` = success —— 注意判据壳子恒 `exit 0`，
「run 绿」不等于「判据绿」，要看判据正文）：

```
PASS S0 建城成功，城 id=1
PASS S1 相机坐标可读
PASS ① 活居民前后位移 2.16 格 ≥ 1.0（位置真在变）
PASS ① 冻居民前后位移 0.000 格 ≤ 0.05（对照成立）
PASS ③ 求职轨迹总位移 7.79 格 ≥ 1.0（求职不是摆设）
PASS 7 张图齐全
FAIL ② IDLE 前后 yaw 变化 3.4° ≥ 15.0（真在转身）

结论：1 条不成立
```

两跑的差别只有 `dd87f2d2` 顺带改了 `gametest/SimAgentGameTest.java`，那个文件不进客户端、
不影响产品行为。**同一份行为代码给出 129.9° 和 3.4°**，所以：

- ① 与 ③ 稳定成立（两跑都是 2.16 / 0.000；③ 3.50 与 7.79 幅度不同但都远超 1.0）。
- ② 是**单次抽样**：判据量的是「窗口前后 yaw 之差」，IDLE 每次挑的转向角度本身就是随机的。
  A3 单独跑时记录过 24.5°，离 15° 的阈值本来就近。这条判据不能拿单次结果定红绿。

**没有为了让它变绿而重跑到绿**——上面两次都记下来了。要 ② 能当准入，得改判据的取样方式
（多次抽样或累计角度），这属于改判据，得走决策，不在这里私下动。

## 6. 两件要先拍板的事

### 6.1 位移目标有两个作者（真机才暴露，现有没有用例覆盖）

- 模拟层：`ResidentEntityService.syncPresent` 每 `SCAN_INTERVAL_TICKS = 20` tick，把在场名册里
  每个居民的目标重设成 `ResidentPlacement.x/.z(...)` 算出来的**固定放置点**。
- 行为层：`ResidentBehaviourGoal` 每 `DECISION_INTERVAL_TICKS = 4` tick，按决策往同一个目标上写。

两边写的是同一个 `SimAgentEntity` 目标字段，谁也说不清谁赢。净效果是名册里的居民每 20 tick 被拉回
放置点，走路最多撑 20 tick，永远走不远。

**视觉判据看不见这个**：场景里的居民是直接 `summon` 的，从来没进过模拟层名册，
`syncPresent` 的 `byId.get(residentId)` 取不到人，于是不覆盖。所以视觉三组全绿也不能说明这两层不打架。

要合，得先定「位移目标归谁」：要么行为层接管并让 `syncPresent` 只负责生成/回收、不再写目标；
要么行为层只在没有模拟层目标时才动手。这是设计决定，不在合并里替它选。

### 6.2 `a3b1` 的「腿在摆」判据已经退化

见 §4 第二条。合并后这条判据读到的是衰减尾巴（0.006），形式上还成立，实际上量不到东西。

## 7. 复跑命令

```bash
# GameTest 两档（临时分支、手动触发，不会取消别人的 run）
gh workflow run build.yml --ref tmp/i204-combined

# 视觉三组
gh workflow run visual.yml --ref tmp/i204-combined \
  -f scene=worldbox/residents-behaviour -f seed=20261206 \
  -f gate_script=ci/visual/scenario/worldbox/a3-behaviour-gate.sh
```

判据正文在 run 日志里搜 `### A3 居民行为层判据`；`gh run view --json` 取不到判据文本，
`--log` 取得到。
