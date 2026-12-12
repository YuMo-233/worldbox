# 把两条分支的接缝合在一起验一遍（#100 + #104）

## 结论

**这批修复已经长在含 #100 的 master 上，PR #104 自己的 CI 两档全绿。**

- 基点 `58e848e7`（`Merge pull request #100`）已含 `entity/SimAgentEntity.java`，rebase 后不再有「基类不存在」的问题（§2.1）。
- PR #104 分支头 `6584026e`，GameTest run `49036318529`：512 / 1024 都是 `All 132 required tests passed :)`（§4.3）。
- 视觉 run `49037807256` @ 同一 head：7 条判据全 PASS（§5.4）。
- 与旧基点上的合并结果 `tmp/i204-combined` 等值：本轮 27 个文件里 26 个逐字节相同，唯一不同的是这份报告本身（§2.3）。
- 曾经卡住的两件事都按定下的口径落地了：位移目标归行为层、模拟层只兜底（§6.1），视觉 ② 连测 4 次取最大、阈值不动（§5.3）。

## 1. 分支与提交

| 项 | 值 |
|---|---|
| PR 分支 | `YuMo-233/resident-behaviour-a3`（PR #104） |
| 新基点 | `origin/master` @ `58e848e7`（`Merge pull request #100`，已含 `entity/SimAgentEntity.java`） |
| 旧基点 | `cf2f7bb6410c7890f60aba24e9c60bffdefa45b0`（rebase 前，master 尚无 #100） |
| rebase | #104 原有 29 笔整体重放到 `58e848e7`，撞 1 处冲突（§2.1） |
| 摘入提交 | `c41e78e0` 合并验收报告 · `406b3547` 目标归属归行为层 · `e1d70cac` 探针钉在区块内 · `6584026e` 探针摘掉目标 |
| 等值基准 | `tmp/i204-combined` @ `a54cbe3b`（旧基点上的合并结果，**只作对照**，不进 PR） |
| 反证分支 | `tmp/i204-negctl` @ `5413f085`（只摘让路判据），**仅供反证，永不合并，留着别删** |

`ci/visual/scenario/worldbox/creatures-bodies.sh`（PR #108）一行没碰。

rebase 必然改写历史，所以推送用的是 `--force-with-lease=YuMo-233/resident-behaviour-a3:0d6a4443`（lease 钉住旧头），
不是 `--force`，也没有动其他分支。

## 2. 冲突与解法

只有 `AbstractResident.java` 一处真冲突，分两趟各撞一次；`Config.java`、`WorldBoxMod*.java` 都是自动合并。

### 2.1 rebase 阶段：`8567b2fc` 的类声明

#104 的 `8567b2fc`（改寻路为模拟层网格A*）把类声明写成 `extends PathfinderMob implements SimAgentTarget`，
但新基点里 `AbstractResident` 已经是 `extends SimAgentEntity`（#100 把实体层提到了基类）。冲突只有这一行：

```java
<<<<<<< HEAD
public abstract class AbstractResident extends SimAgentEntity {
=======
public abstract class AbstractResident extends PathfinderMob implements SimAgentTarget {
>>>>>>> 8567b2fc (改寻路为模拟层网格A*)
```

解法：两边都要——`extends SimAgentEntity implements SimAgentTarget`。

- 基类 `SimAgentEntity` 唯一负责位置、朝向、走路动画。
- `SimAgentTarget` 这层门面保留：基类给的是 `setSimTarget`，跟门面那四个名字不同名，而
  `ResidentBehaviourGoal` 直接持有 `AbstractResident` 调这四个名字。删门面就得改行为层和用例，
  所以四个方法留成一行转发（`setSimDestination`→`setSimTarget`，`hasSimTask`→`hasSimTarget`，
  `clearSimDestination`→`setSimTarget(NaN, NaN)`）。
- 该提交的其余改动（删原版 `getNavigation()` / `moveTo`、加 `SimPathGrid` / `BehaviourPlan`）自动落位。

### 2.2 cherry-pick 阶段：`b2e01a4f` 的过渡实现

`b2e01a4f`（目标归属归行为层）要删掉 rebase 后仍留在 `AbstractResident` 里的过渡实现
（`BASE_BLOCKS_PER_TICK` / `follower` / `desiredYaw` / 自己的 `aiStep()` / 自己的 `applySimTransform()`），
改成基类唯一负责。三处冲突块全是这一件事。

解法：整份取 `b2e01a4f` 自己的文件版本——它在旧基点上已经把同样的冲突解过一次，取过来后与
`tmp/i204-combined` 的同名文件**逐行相同**。

这一取法顺带把 `89b3e36b`（补离地守卫）的 7 行一起带了过来（那是 `b2e01a4f` 之前就落在同一文件里的内容），
所以这一笔不再单独摘：

```java
if (this.isDeadOrDying()) { return; }
if (!this.onGround()) { return; }
super.applySimTransform(tx, tz, targetYaw, partialTick);
```

两件事都必要：

- **死亡守卫**拦「追模拟坐标」这一件事，不放行原版物理，尸体该掉就掉。反证记录（守卫撤掉 →
  `corpse drift` 0.5400）在 PR #104 的 run `48903120350`。
- **离地守卫**：基类 `applySimTransform` 每 tick 把 Y 贴到目标列的地形高度
  （`getHeight(MOTION_BLOCKING_NO_LEAVES)`），不管实体在空中还是地上。居民一旦在空中还有目标，
  就被每 tick 拽回地面、垂直运动被吃干净，`g211` 摔不下来也摔不死。

`g211` 两档读数与合并前逐字相同（见 §4.3），说明这条闸必要且无副作用。

> 顺带指出：#100 的野兽真身也在这条路径上，同样没有离地保护。目前没有用例覆盖「野兽带目标下落」，
> 所以不红。要不要在基类里统一处理，属于 #100 的范围，这里没动基类。

### 2.3 等值校验查出来的一笔漏提交

指令给的三笔（`8c31b32b` / `b2e01a4f` / `477944b4`）摘完，与 `tmp/i204-combined` 比还剩一处 `src/` 差异：
`gametest/SimAgentGameTest.java` 5 行。差异内容正是 `dd87f2d2`（探针摘掉目标）——
`SimAgentGameTest` 的探针自己做位移作者，合并后居民身上多了行为层 goal，它也会往同一个 sim 目标上写，
中途把探针的目标换掉（结果只挪 1 格、yaw 指向别处）。补摘这一笔后差异清零。

补完后逐文件核对（`git rev-parse` 比 blob）：

```
本轮相对 master 改动的文件数：27
与 tmp 内容不同的文件：
  docs/reports/item204-combined-merge.md
```

26 个代码 / 脚本文件与 `tmp/i204-combined` 逐字节相同，唯一不同的是这份报告本身（正在重写）。

为什么 `git diff tmp/i204-combined HEAD --stat` 本身不能直接当判据：两者基点不同（`cf2f7bb6` vs `58e848e7`），
master 在这期间又进了 item216 / item217 / item220 / item225 等几十个 PR，直接比会列出 86 个文件、
约 9800 行差异，全是 master 侧的新增，跟本轮无关。真正要比的是「本轮改了什么」这一层，即上表。
## 3. 合并后的语义差（都是从过渡实现换成基类带来的）

| 项 | 过渡实现（#104 单独） | 基类（#100） | 后果 |
|---|---|---|---|
| 每 tick 位移 | 0.06 格 | **0.3 格** | 走同样的路快 5 倍，读数跟着变（§4） |
| A* 路径 | 逐点跟随 | **`path` 参数被忽略**，走直线 | 绕障能力暂时没有；网格 A* 仍在，只是实体不消费它 |
| 垂直 | 离地不跟随、保持 Y | **按目标列地形高度贴 Y** | 走到高差处会被抬上去（`a3b1 moved` 里约 3 格的垂直分量就来自这里） |

`a3b2`（原地只给朝向）两档都是 `moved = 0.0000`、`yaw = 90.00`，说明贴 Y 不影响「原地不动」。

## 4. 验收：GameTest 两档

> §4 / §4.1 / §4.2 是旧基点上的过程记录（包含两次真红）；当前验收看 §4.3。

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

### 4.2 目标归属改完后连红四跑：探针走位跨出了被 tick 的区块

`b2e01a4f`（目标归属归行为层）之后连跑四次，四次都红，但红的用例每次都不同，
`a3b3` 还在 512 档绿过、在 1024 档红——先按「是回归」想会走偏。

| run | 监 | 红的是 | 关键读数 |
|---|---|---|---|
| `48993351086` | 512 | `a3b3` | `live moved = 0.600`、`corpse drift = 0.0000`、`removed = false` |
| `49023486072` | 1024 | `a3b1` | `moved = 0.600`、`walk speed = 0.640`、`walk speed tail = 0.640`、`yaw = -24.00` |
| `49025622677` | 512 | `a3b3` | `live moved = 0.600`、`dead at = 8463728.100, -14476886.500`、`corpse drift = 0.0000`、`removed = false` |
| `49027513253` | 1024 | `a3b3` | `live moved = 2.700`、`dead at = 1384816.200, -7713473.500`、`corpse drift = 0.0000`、`removed = false` |

共性是「**推整数个 0.3 格后突然不动**」，而 `yaw` 停在 `MAX_TURN_PER_TICK` 12° 的整数倍上（-24.00），
`walkAnimation.speed()` 在第 4 tick 和第 20 tick 读到同一个值，`deathTime` 不走（40 tick 后仍 `removed = false`）。
位移、朝向、动画、死亡计时四项同时冻住，只能是**实体不再被 tick**，不可能是目标被谁改写。

按 spawn 的 x 对着 16 的倍数一查就对上了：

| run | 监 | 用例 | spawn x | 走几格 | 跨 16 的倍数？ | 结果 |
|---|---|---|---|---|---|---|
| `49023486072` | 512 | a3b1 | -5313859.5 | +3 | 否 | 绿 |
| `49023486072` | 512 | a3b3 | -5313847.5 | +4 | 否 | 绿（`removed = true`） |
| `49023486072` | 1024 | a3b1 | 1790271.5 | +3 | **是**（1790272 = 16×111892） | 红，停在 1790272.1 |
| `49025622677` | 512 | a3b3 | 8463727.5 | +4 | **是**（8463728 = 16×528983） | 红，停在 8463728.100 |
| `49027513253` | 512 | a3b1 | -1636152.5 | +3 | 否 | 绿 |
| `49027513253` | 512 | a3b3 | -1636140.5 | +4 | 否 | 绿（`removed = true`） |
| `49027513253` | 1024 | a3b1 | 1384801.5 | +3 | 否 | 绿 |
| `49027513253` | 1024 | a3b3 | 1384813.5 | +4 | **是**（1384816 = 16×86551） | 红，停在 1384816.200 |
| `48993351086` | 512 | a3b3 | 11234831.5 | +4 | **是**（11234832 = 16×702177） | 红，停在 11234832.100 |

九行里红的是四行，且就是跳了 16 倍数的那四行；五行走位没跨过 16 倍数的全部绿。
红的停点也都恰好落在 `16k + 0.1 ~ 0.2`，差的只是「最后一步踏出区块」。

根因：GameTest 只给用例结构**所在的那一个区块**挂 tick 票。探针从结构原点 +0.5 起往 +X 走，
原点在区块内的偏移一大，走位就跨出区块，实体此后不再被 tick。
这不是目标归属的回归——`a3b1` / `a3b3` 两条用例根本不碰 `setFallbackTargetIfIdle`。

修法（`477944b4`）：`spawn()` 按区块内余量决定起点——余量够（`localX + 4 <= 15`）就留在结构原位，
不够才把起点挪到 `区块起点 + 1`，让整段走位留在同一区块里。**位置断言与阈值一条没动。**

### 4.3 rebase 到新 master 后复跑：两档全绿

run **`49036318529`**，PR #104 的 `pull_request` 事件自动触发，head `6584026e`，job `game-test` = **success**，
两档都是 132 条全过：

```
[22:52:58] ========= 132 GAME TESTS COMPLETE IN 3.340 min ======================
[22:52:58] All 132 required tests passed :)
[23:03:10] ========= 132 GAME TESTS COMPLETE IN 9.783 min ======================
[23:03:10] All 132 required tests passed :)
```

512 档（22:52）逐条：

```
[a3seam] spawned = (1.25996225E7, -57.0, 1.36128785E7)        ← a3b1
[a3seam] a3b1 moved = 4.243
[a3seam] a3b1 walk speed = 0.870
[a3seam] a3b1 walk speed tail = 0.006
[a3seam] a3b1 yaw = -90.00
[a3seam] spawned = (1.25996175E7, -57.0, 1.36128785E7)        ← a3b2（起点被挑回区块内侧）
[a3seam] a3b2 moved = 0.0000
[a3seam] a3b2 yaw = 90.00
[a3seam] spawned = (1.25996345E7, -57.0, 1.36128785E7)        ← a3b3
[a3seam] a3b3 live moved = 3.000
[a3seam] a3b3 dead at = 12599637.500, 13612878.500
[a3seam] a3b3 corpse drift = 0.0000
[a3seam] a3b3 removed = true
[a3own] placement = 48.746,56.114
[a3own] after scan (behaviour driving) = 12599652.500,13612882.500
[a3own] after scan (behaviour idle) = 48.746,56.114
[g211] fall tick: t=20 y=-30.251164162868896 fallDistance=13.251163 onGround=false health=20.0 removed=false
[g211] fall tick: t=40 y=-57.0 fallDistance=0.0 onGround=true health=0.0 removed=false
[g211] fall tick: t=60 y=-57.0 fallDistance=0.0 onGround=true health=0.0 removed=true
```

（`g211` t=80 / 100 / 120 三行全是 `removed=true`，不再逐行抄。）

1024 档（23:03）逐条：

```
[a3seam] spawned = (1.36228105E7, -57.0, 1.02965445E7)        ← a3b1
[a3seam] a3b1 moved = 4.243
[a3seam] a3b1 walk speed = 0.870
[a3seam] a3b1 walk speed tail = 0.006
[a3seam] a3b1 yaw = -90.00
[a3seam] spawned = (1.36228165E7, -57.0, 1.02965445E7)        ← a3b2
[a3seam] a3b2 moved = 0.0000
[a3seam] a3b2 yaw = 90.00
[a3seam] spawned = (1.36228225E7, -57.0, 1.02965445E7)        ← a3b3
[a3seam] a3b3 live moved = 3.000
[a3seam] a3b3 dead at = 13622825.500, 10296544.500
[a3seam] a3b3 corpse drift = 0.0000
[a3seam] a3b3 removed = true
[a3own] placement = 48.746,56.114
[a3own] after scan (behaviour driving) = 13622840.500,10296548.500
[a3own] after scan (behaviour idle) = 48.746,56.114
[g211] fall tick: t=20 y=-30.251164162868896 fallDistance=13.251163 onGround=false health=20.0 removed=false
[g211] fall tick: t=40 y=-57.0 fallDistance=0.0 onGround=true health=0.0 removed=false
[g211] fall tick: t=60 y=-57.0 fallDistance=0.0 onGround=true health=0.0 removed=true
```

两档的位移、朝向、漂移、回收、坠落到死这五类读数**逐字相同**。
起点世界坐标两档不同是正常的（用例量的是相对量，不受原点影响）。
锚位仍只在必要时生效：512 档的 `a3b2` 被挑回区块内侧，其余五个探针留在结构原位。

#### 4.3.1 这条用例能判红（反证）

目标归属用例本身的反证在 §6.1（`48993471226`，摘掉让路判据后 `a3own` 红）。
这里补一句：`a3b1` / `a3b3` 两次真红过的读数就写在 §4.2 的表里，说明「跨区块就冻」不是存疑推断——
同一份代码下，跨了就红、没跨就绿。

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

### 5.3 第三跑：② 改成连测 4 次取最大，全绿

单次抽样不稳：同一份代码，§5.1 读到 129.9°、§5.2 读到 3.4°。② 改成同一只居民连测 4 次、取两两最大变化量，
阈值不动（仍 ≥ 15°）。run **`48993360423`** @ `b2e01a4f`，`shot / visual-shot` = **success**，判据正文：

```
PASS S0 建城成功，城 id=1
PASS S1 相机坐标可读
PASS ① 活居民前后位移 4.05 格 ≥ 1.0（位置真在变）
PASS ① 冻居民前后位移 0.000 格 ≤ 0.05（对照成立）
PASS ② IDLE 4 次采样 [108.8 / 32.5 / -56.1 / 9.3]，最大变化 164.8° ≥ 15.0（真在转身）
PASS ③ 求职轨迹总位移 2.23 格 ≥ 1.0（求职不是摆设）
PASS 7 张图齐全
结论：全部成立
```

四次原始读数（同一只居民，间隔 4 秒）：`108.76549` / `32.50992` / `-56.055687` / `9.296425`（度）。
结论：② 的敏感性全在抽样时刻上，不在行为上——单次抽样会把「在转身」判成「没转身」，4 次取最大才稳。

### 5.4 第四跑：落在 PR 分支最终提交上

rebase 到新 master 之后，在 PR 分支上又跑了一次。run **`49037807256`** @ `6584026e`（`workflow_dispatch`，
`shot / visual-shot` = **success**），判据正文：

```
PASS S0 建城成功，城 id=1
PASS S1 相机坐标可读
PASS ① 活居民前后位移 9.08 格 ≥ 1.0（位置真在变）
PASS ① 冻居民前后位移 0.000 格 ≤ 0.05（对照成立）
PASS ② IDLE 4 次采样 [-17.8 / -17.8 / 21.7 / 72.7]，最大变化 90.5° ≥ 15.0（真在转身）
PASS ③ 求职轨迹总位移 3.08 格 ≥ 1.0（求职不是摆设）
PASS 7 张图齐全
结论：全部成立
```

四次原始读数（同一只居民，间隔 4 秒）：`-17.751648` / `-17.751648` / `21.7159` / `72.72282`（度）。

注意 ① 的 9.08 与 ③ 的 3.08 跟前几跑（① 2.16 / 4.05 / 5.74，③ 3.50 / 2.23 / 4.38）都不一样：这两条量的是
实时客户端里的采样值，本来就带离散度（帧率、tick 推进、居民自己的路线）。都远在 1.0 之上，结论不受影响，
但意味着这两条只能当粗筛，不能当刻度。
## 6. 待定项的处理

### 6.1 位移目标归行为层，模拟层只兜底（已定，已修）

定的是：**位移目标归行为层**。行为层这一轮给过点或路径，模拟层每 20 tick 的扫描就不许再写这个字段；
行为层没给（搬城、掉队、这轮没决策），放置点照写、把人收回城里。兜底不删，只让路。

落点三处（细节读代码，不在这里抄）：

- `AbstractResident` 记一个「行为层握着目标」的标记，`setSimDestination` 置位、`clearSimDestination` 清零。
  `setSimFacing` 只是转向、不动标记——否则一次转向就把兜底永久关掉了。让路判据只有 `setFallbackTargetIfIdle` 一处。
- `ResidentEntityService.syncPresent` 拆出 `syncPresentFrom`（圆心由调用方给，真机路径仍取真实玩家位置），
  下发改走 `setFallbackTargetIfIdle`。`SandboxSim` 未动。
- 用例 `a3own_scan_keeps_behaviour_target`：真身在场、在名册里、行为层驱动中扫一轮，目标不许被换；
  `clearSimDestination` 之后再扫一轮，目标必须落回放置点。

**反证**（摘掉让路判据，只差这三行，分支 `tmp/i204-negctl`，run **`48993471226`**，`game-test` = failure）：

```
[a3own] placement = 48.746,56.114
[a3own] after scan (behaviour driving) = 48.746,56.114
a3own_scan_keeps_behaviour_target failed at -14116897, -60, 1984887! 模拟层抢了行为层的目标：期望 (-1.41168845E7,1984891.5)，实际 (48.74628829956055,56.11391067504883)，放置点是 (48.74628829956055,56.11391067504883)
```

**正向**（run **`49023486072`**，512 档 `All 132 required tests passed`）：

```
[a3own] placement = 48.746,56.114
[a3own] after scan (behaviour driving) = -5313829.500,7111867.500
[a3own] after scan (behaviour idle) = 48.746,56.114
```

### 6.2 `a3b1` 的「腿在摆」判据读到衰减尾巴（已修）

读数点从「走到位之后」挪到「还在路上」（第 4 tick），第 20 tick 的残留降级成诊断输出，判据仍是 `speed > 0`，
阈值不动。注意这里量的是 `walkAnimation.speed()`——0..1 的肢体标量，不是「0.3 格/tick」那个速度；
它答的是「腿在不在摆」，位移由 `a3b1 moved` 单独量。

新读数（run **`49023486072`**）：512 档 `a3b1 walk speed = 0.870`，兜底诊断 `a3b1 walk speed tail = 0.006`。

## 7. 复跑命令

```bash
# GameTest 两档：推到 PR 分支后 pull_request 事件自动触发
# （手动触发：gh workflow run build.yml --ref YuMo-233/resident-behaviour-a3）

# 视觉三组
gh workflow run visual.yml --ref YuMo-233/resident-behaviour-a3 \
  -f scene=worldbox/residents-behaviour -f seed=20261206 \
  -f gate_script=ci/visual/scenario/worldbox/a3-behaviour-gate.sh
```

判据正文在 run 日志里搜 `### A3 居民行为层判据`；`gh run view --json` 取不到判据文本，
`--log` 取得到。

## 8. rebase 后还差什么

- 本地编译门打不开：rebase 后 `build.gradle` 跟着 master 升到 `com.yumo233:yumoai:1.1.12`，
  本地 `~/.m2` 只缓存到 `1.1.10`（yumoai 工程不在本机），`./gradlew compileJava --offline` 直接失败。
  本轮没有本地编译，构建与用例一律以云端 CI 为准。
- 云端视觉跑在软件渲染（Xvfb + Mesa llvmpipe），不代表最终画面（见 `GATES.md` G258）。

