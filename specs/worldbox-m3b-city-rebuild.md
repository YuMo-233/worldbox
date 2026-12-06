# M3b 城市生长重做 · 工单（固定宅基地 + 整片垫平 + 自下而上）

> 依据 `docs/adr/0005-city-growth-and-foundation.md`（已定案，不要再自己拍）。
> 一句话：**房子再也不挪、不再叠；城邦有一整片垫平的地基；方块从下往上长。**
> 交付判据见看板 #63。
> 现状基线：master `5d2f5d3`，M3 已合（`ebdc12c`），M2 模拟核心 `ee5970e`。

---

## 0. 硬前提

- 一格 = 一个方块，不要引入换算系数。
- 只在 `worldbox:sandbox` 维度动方块，别的维度一行不碰。
- **`com.yumo233.worldbox.sim` 包一行都不改**。M3b 是模拟核心的消费者。
- 不写 `Math.random()`。布局只由 `(seed, cityId, tier)` 决定；同 seed 同指令跑两遍，方块逐格相同。
  随机一律走 `SimRules.mix`。
- 起游戏前拿机器闸：`C:\Users\Administrator\.orca\bots\bot\bin\mcgate.cmd acquire --holder <你的名字> --kind visual|headless --hold <分钟>`，收工 `release`。规则见 `C:\Users\Administrator\.orca\bots\bot\specs\machine-mc-gate.md`。
  拿不到就等，别硬开；10 分钟拿不到就在报告里标「未做，卡在机器窗口槽位」。
- **不许改别人正在改的文件**。M4 工人在改 `client/` 与 `net/`，M5 在改 `god/`，体素远景在改 `far/` + `client/FarTerrainClient.java` + `client/pixel/`。
  你只动 `build/` 包（可新增类）、`WorldBoxCommands.java` 的 `build` 子树、`GATES.md` 的 M3 一节、你自己的 `docs/reports/m3b-city-rebuild.md`。

## 1. 要修的四件事（逐条对着 ADR 0005）

### 1.1 固定宅基地表（`CityLayout`）

新增 `record Plot(int index, int minX, int minZ, int size, Direction door)` 与
`List<Plot> plots(int seed, int cityId, int tier, int centerX, int centerZ, TerrainHeight terrain)`：

- 表的形状只由 `(seed, cityId, tier)` 决定，**与 population、food 无关**。
- 生成方式：以城中心为原点，按 `BUILD_RADIUS[tier]` 划圈，用极坐标撒点 → 转成轴对齐矩形，
  碰撞检测用**已有的 `houseCells` 集合**（`LongOpenHashSet` 或 `Set<Long>`），
  与广场（`PLAZA_HALF`）、王宫、已有宅基地都不许交叠才算成功。
- 槽位顺序固定：按「到中心的距离升序，再按极角升序」排序后编号 0..N-1，N = `HOUSE_CAP[tier]`。
- `houseCount` 不再参与布局：改名为 `filledPlots(tier, population)` =
  `clamp(3 + population/30, 3, HOUSE_CAP[tier])`，只决定「用前几个槽」。
- **单调不减**：`Plan` 记录已填过的槽数（`filledEver`），新的 `filledPlots` 小于它时仍用旧值。
  人口跌不拆房。
- 道路/巷在宅基地表定下时就一起算（房与房之间的空隙成路），不再事后挤。

**必须删掉** `buildQuadrant(...)` 那套「四象限各自从外角行式排 + `placed` 计数参与随机」的实现
和 `tryPlaceHouse` 里「撞了就往下一格挪」的循环 —— 宅基地表生成时有硬碰撞检查，铺的时候一格不让。

### 1.2 修 `drain` 丢拆除任务（`CityBuilder`）

`CityBuilder.drain(...)` 现在的
```java
boolean stale = change.addition ? (rec == null || rec.version != change.version)
                               : (rec != null && rec.version != change.version);
```
拆除分支在 `rec == null` 时不 stale、`rec.version != change.version` 时 stale 并被丢弃 —— 这就是旧房子永远拆不掉的原因。

改成：**拆除任务只在「这座城已经彻底没了」（`rec == null` 且该 cityId 已从模拟里消失）时才丢弃**；
`rec` 存在但版本不符时**仍然执行拆除**（旧版本留下的方块也是方块，必须清掉），
但要用 `rec.original` 里记的原始方块恢复，不能恢复成空气。

### 1.3 城邦整片垫平（tier3 / tier4）

新增 `CityLayout.Platform`：

```java
public record Platform(int baseY, int[][] columnDelta)   // columnDelta[dx][dz]，相对 baseY 的填(+)/削(-)，0 = 不动
```

- 只在 `tier >= 3` 生成。范围 = 城墙最外圈以内**整个建成区**（半径 `BUILD_RADIUS[tier]` 的方形，不是圆）。
- `baseY` = 该范围内 `terrain.groundY` 的**中位数**。
- `columnDelta` 每列 = `baseY - groundY(x,z)`，**clamp 到 [-12, +12]**；被 clamp 到边界的列记为「不可垫平列」。
- 平台外缘做 1~2 格自然过渡：`baseY` 那一圈外面接碎石 + 土坡，不做刀切断面。
- tier1/tier2 **不生成 Platform**（`platform == null`），保持原始地形 + 逐点补柱 + 台阶。
- 平台上的方块用 `Palette.foundation` 作为最上层，向下用 `Palette.foundation` 与深色石交替填。

### 1.4 高差超 12 格 → 附属建筑

新增 `CityLayout.Annex`：

```java
public enum AnnexKind { DOCK, MINE }
public record Annex(AnnexKind kind, int index, int minX, int minZ, int size, int floorY)
```

- 只在 `tier >= 3` 且某块宅基地有列被 clamp 到 ±12 边界（即垫不平）时生成。
- 判类：该宅基地**相邻列有水面**（`groundY <= 66`）→ `DOCK`；否则坡度大 → `MINE`。
- `DOCK`：木栈桥（`OAK_PLANKS` 桥面伸到水面外 3~5 格）+ 木桩（`OAK_FENCE` 立到水面以下）+ 两格小船位（`OAK_SLAB`）。
- `MINE`：石砌洞口（`COBBLESTONE` 拱形 3 宽 3 高）+ 木支架（`SPRUCE_LOG` 两根立柱 + `SPRUCE_PLANKS` 横梁）+ 矿车轨道两格（`RAIL`）。
- **不进模拟数值**、不占宅基地编号、不计入 `filledPlots`。
- tier1/tier2 不生成。

### 1.5 自下而上 / 自上而下（`CityBuilder.applyPlan`）

现状 `CityBuilder.java:414` 与 `:439` 是
```java
java.util.Arrays.sort(removals, 0, removalCount);      // long pos，按 x→z→y 水平扫掠
java.util.Arrays.sort(additions, 0, additionCount);
```
`BlockPos.asLong` 把 x 放高位、y 放最低 12 位，所以现在的顺序是「一层一层按 x 扫」，这就是玩家说的「水平打印」。

改成：

- `additions`：**按 `BlockPos.getY` 升序**（地基先落 → 墙 → 屋顶），同 y 退回 `Long.compare` 做二级键。
- `removals`：**按 `BlockPos.getY` 降序**（屋顶先走 → 墙 → 地基），同 y 同样二级键。
- `removeCity(...)` 里对 `positions` 的排序同样改成 y 降序。
- 排序用 `long[]` + 自定义比较器不方便，可以换成 `long[]` 但先做**计数排序**（y 只有 0..255，建 256 个桶）
  再按桶内 `Arrays.sort` —— 这样既省内存又确定。
- 三处都要保证**确定性**：同一份 diff 跑两遍顺序完全一致。

### 1.6 农田固定槽

- 农田槽位在 `plots(...)` 生成时一起定下，数量上限 `FARM_SLOTS = {0,0,4,6,8}`（tier1 无田）。
- `farmCount` 不再由 `food` 决定数量，`food` 只决定**种不种**：
  `planted = food >= population * 2`（与现有 `SimRules` 的分城阈值同量级，可调），
  不种时该田槽铺 `COARSE_DIRT` / 枯黄作物（`DEAD_BUSH` 或 `WHEAT[age=7]` 变体），**不拆**。
- 田永远在城墙外、不垫平。

## 2. 不改什么

- `sim` 包一行不动。
- `MAX_BLOCKS_PER_TICK = 6000`、`DEFAULT_TICK_BUDGET_MILLIS = 8`、`MAX_QUEUE`、`MAX_CHUNK_REQUESTS_PER_TICK`、`MAX_REPLANS_PER_TICK` **一律不改**。
- `CityMaterial.Palette` 的 14 个字段名不改（M4 按城邦染色要靠它），可以加字段但必须给默认值。
- 命令树只在 `build` 子树下加，不动 `pixel` / `sim` / `god` / 根。
- `TerrainHeight` 缓存语义不变：**必须是建城前的原始地形**，同一座城后续重规划一直用同一份缓存
  （`CityLayout.java:220-223` 契约原文）。

## 3. 门禁（GATES.md 追加 `## M3b` 一节）

机器可跑，不看图也能判：

- **M3b-1 宅基地稳定**：同 seed 同 cityId，`population = 60` 与 `population = 400`（同 tier）各规划一次，
  前者填的槽位集合必须是后者的子集，且**交集里每块宅基地的 `minX/minZ/size` 逐字段相同**。
  报告里给出两个集合的大小。
- **M3b-2 零重叠**：tier4 城的宅基地两两不相交（含 1 格巷），且都不与广场、王宫相撞。
  用 `houseCells` 交叉验证：任何格只被一栋房占。断言 `overlapped == 0`。
- **M3b-3 拆除真的执行**：造一座城 → 强制 tier 从 2 升到 3（重规划）→ 等队列排空 →
  断言世界里**没有** tier2 时代的旧房屋方块残留（按旧 `Plan` 的方块位置采样 30 处，全部等于 target 或原始地形）。
- **M3b-4 城邦有平台**：tier3 城，取城墙内 200 个采样列，断言 `groundY` 全部等于 `Platform.baseY`（±0），
  且平台外缘 1~2 格内有非平台高度的过渡列（不是刀切）。
- **M3b-5 村落没平台**：tier1/tier2 城，断言 `platform == null`，采样列高度至少 3 种（保留起伏）。
- **M3b-6 自下而上顺序**：单测（不需要开世界）—— 造一份 `additions` 数组，取出一栋房的方块集合，
  断言队列里第一格是该房 `floorY` 最低的格，最后一格是屋顶最高处；`removals` 反过来（最高先出）。
  同一份 diff 跑两遍顺序完全相同。
- **M3b-7 附属建筑**：构造一个高差 30 格的宅基地，断言生成 `MINE`；构造一个临水宅基地，断言生成 `DOCK`；
  断言两者都不影响 `filledPlots` 计数。
- **M3b-8 农田固定**：人口与粮食大幅波动后（`food` 从 2× 以上掉到以下再回来），
  断言田槽位置一格不变、只变作物方块。
- **M3b-9 确定性**：同 seed 同 tick 序列跑两遍，全城方块逐格相同（采样 500 格 + 全量 hash）。
- **M3b-10 不掉帧**：tier4 城从空到铺满的整个过程中，**最慢一个 tick 的 `applyPlan` + `drain` 耗时 < 60 ms**；
  报告里给出最慢一 tick 的毫秒数与耗时最长的三帧。
- **M3b-11 不回退**：JUnit 8/8 全过；`runGameTestServer` 两档（默认 512、纯净）全绿；`runData` 两档 SUCCESSFUL；
  jar 里 `META-INF/jarjar/` 条数不变（0）。
- **M3b-12 实机三张截图**（走 aiscaffold HTTP，端口 25606，见 `GATES.md` 末尾那段）：
  ① tier1 村落：仍起伏地形、茅屋、无平台；② tier3 城邦：整片平地基 + 街道连通 + 城墙；③ tier4 城邦俯视：
  房屋不重叠、田在城外。三张图存 `docs/debug_shots/`，报告里给路径。

## 4. 交付物

- 代码（`build/` 包 + `WorldBoxCommands` 的 `build` 子树）。
- `GATES.md` 追加 `## M3b` 一节，逐条打勾并写实测数字（M3b-1 两个集合大小、M3b-10 最慢帧毫秒数、
  M3b-4 采样列数）。
- `docs/reports/m3b-city-rebuild.md`：改了什么、每个门禁的实测值、三张截图路径、遗留问题。
- 一个 commit，标题 ≤ 10 字，正文写详细。

## 5. 报告纪律

- 报告正文控制在 **80 行以内**，别贴大段日志、别贴截图（只给路径）。
- 工具输出自己压到 50 行内再看。
- 做完立刻 `worker_done`，不要停在「等你回复」。
