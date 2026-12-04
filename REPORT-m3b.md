# M3b 城市布局重做 · 施工报告

工单：`specs/worldbox-m3b-city-rebuild.md`、设计 `docs/adr/0005-city-growth-and-foundation.md`（均已定案，未改）
分支：`YuMo/m3b-city-rebuild`（基线 master 4e18843）
日期：2026-12-05
机器闸：visual 槽 `m3b-city` 持有至 2026-12-04T17:41:02Z；跑完已 release。

## 1. 一句话

布局只认 `(seed, cityId, tier)` 和地形，跟人口无关：人口只决定填前几个槽；城里人多了就往旁边加屋，
不再「撞了就挪」，城邦先把地整平再从下往上盖。

## 2. 六件必做，逐条落点

1. 固定宅基地表 + 硬碰撞。新增 `build/CityPlots.java`（纯 Java，零 MC import）：`plots(seed, cityId, tier, cx, cz)`
   返回 `List<PlotSpec>`，`HOUSE_CAP={0,6,8,20,32}`、`HOUSE_MIN/MAX={0,3,5,9,11}/{0,5,7,13,15}`、
   `filledPlots = min(CAP, max(3, 3+pop/30))`。槽位按「到中心切比雪夫距离升序 + 极角升序」取，
   先屏蔽广场与王宫，撒点用 `boolean[] used` 判重（切比雪夫环），放不下的整块放弃。
   删掉了 `CityLayout.buildQuadrant` 四象限行与 `tryPlaceHouse` 的挪位循环，
   改由 `buildHouses(int wanted)` + `placeHouse(PlotSpec)` 用 `houseCells()` 逐格硬碰撞，任一格命中就丢。
2. `CityBuilder.drain` 漏拆修复。旧逻辑是「`rec` 缺失或 version 不符就丢队列」，重规划时旧版本拆除全被吞。
   现在 `CityPlots.dropFromQueue(addition, recExists, recVersion, changeVersion)`：
   新增照旧（缺 rec 或版本不同才放），拆除恒放；另有 `rec.placed.get(pos) == rec.plan.at(px,py,pz)` 时跳过拆除的保护，
   重铺重叠部分不白挖。`rec.original` 仍存建前原状，`clear` / `leave` 走同一条还原路径。
   配套修了双格植物顺序：`orderRemovals`（`CityBuilder.java:465`）先 `CityPlots.sortTopDown` 再按 `pos.below()` 把
   `DoublePlantBlock` 的 LOWER 换到 UPPER 前，否则 UPPER 先落地被判成 AIR、下半格留空。
3. tier3/4 整片垫平。`CityPlots.platform(tier, cx, cz, Height, seaLevel)`：只 tier≥3 有，范围 = 半径 `BUILD_RADIUS[tier]`
   的方形（tier3 85×85 / tier4 125×125）。`baseY` 取**中位数**（不是均值，避免被山峰拉偏），
   `want = clamp(terrain - baseY, -12, +12)` 并记录 `clamped`，最外圈 delta 强制 0、次外圈减半 → 外缘 1~2 格自然过渡。
   `CityLayout.buildPlatform()` 用 `Palette.foundation` 填平层、顶部铺碎石、`TRANSITION(=GRAVEL)` 压外缘陡坎。
   tier1/2 `platform == null`，不垫。
4. 高差过大改附属建筑。`CityPlots.annexes(...)`：平台内 `groundY` 与 `baseY` 差 >12 → `MINE`，
   临水（六格内有 `WATER`）→ `DOCK`；彼此中心切比雪夫距离 ≥8，最多 `MAX_ANNEXES=6` 个。
   `CityLayout.buildAnnexes/buildDock/buildMine` 只做装饰：DOCK 用 `OAK_PLANKS` 伸 3–5 格 + `OAK_FENCE` 桩 +
   两格 `OAK_SLAB` 船位；MINE 用 `COBBLESTONE` 拱形洞 + `SPRUCE_LOG` 柱 + `SPRUCE_PLANKS` 梁 + 两格 `RAIL`。
   不进模拟数值，`filledPlots` 前后一致。
5. 自下而上 / 自上而下 + 确定性。`CityPlots.sortBottomUp / sortTopDown(long[] positions, int count)`：
   `long` 按 MC 打包（x:26 高位 | z:26 中 | y:12 最低位，`packedY` 已核），先 256 桶计数排序（按 y 高 8 位）
   再桶内 `Arrays.sort`，稳定且不写死。`applyPlan` 的 additions 走 `sortBottomUp`、removals 走 `sortTopDown`，
   `removeCity` 同样。原来 `Arrays.sort(long[])` 是按 x 水平扫掠，就是玩家说的「水平打印」。
6. 农田固定槽。`CityPlots.farmSlots(tier, cx, cz)`，`FARM_SLOTS={0,0,4,6,8}`，
   位置只由 tier 决定（`radius = wallRadius + 6 + (i/8)*9`，宽 `t≥3?9:7`，深 `t≥2?5:4`）。
   `CityLayout.buildFarms()` 按槽建，`planted = food >= max(1,pop)*2` 只切作物 / 荒地（`COARSE_DIRT + DEAD_BUSH`），
   田槽本身只增不减。

## 3. 契约与兼容

`CityLayout.Plan` 加了 `platform / annexes / farmSlots` 三字段，并保留 `housesRequested() = filledEver`、
`housesPlaced() = houses.size()` 两个兼容方法，所以 `WorldBoxCommands.buildInfo` 输出格式、
`CityBuildGameTest` 7 条、`CityBuildSavedData` 一行都没改。`WorldBoxCommands.java` 本次未改动。
常量委托 `CityPlots`（`houseCount→filledPlots`、删 `farmCount`，`fingerprint` 里换成 `FARM_SLOTS[t]<<8 | planted?1:0`）。
随机全部走 `SimRules.mix(seed, cityId, index, salt)`，全仓库没有 `Math.random`。
`CityPlots` 只依赖 `SimRules`，零 MC import，所以能直接进 JUnit。

## 4. 门禁实测（M3b-1~12，详见 GATES.md `## M3b`）

- JUnit：CityPlotsTest 15/15、SandboxSimTest 8/8（23 条全绿）。
- GameTest：默认档 15 条 `All 15 required tests passed :)`（30.65 s），`-PnoPerfMods` 档 15 条全绿（40.16 s）。
- M3b-10：tier4 城#6 规划 107975 格，**最慢一帧 20.2028 ms**（默认档）/ 15.142 ms（纯净档），
  最慢重规划 97.4312 / 78.7472 ms，最慢泵区块 6.8586 / 13.9672 ms，`MAX_BLOCKS_PER_TICK=6000` 未动。
- M3b-4：tier3 平台 85²、baseY=100、截断 1743 列 `maxAbs=12`、最外圈非零 delta 0；
  tier4 125²、截断 3813 列、`maxAbs=12`、最外圈 0。
- M3b-9：tier4 全量 hash 两遍 `-3612186261444940289`；GameTest 10488 格逐格相同。
- M3b-3：`clear 后 30453 格逐格还原一致（建城时改动 27251 格）`。
- runData 两档 `BUILD SUCCESSFUL`；jar 里 `META-INF/jarjar/` 条目 **0**。
- 截图：`docs/debug_shots/` 下 m3b-tier1-village.png / m3b-tier3-city.png / m3b-tier4-overhead.png
  （该目录被 `.gitignore` 忽略，只留路径）。
- 实机 build info：tier1 城#4 `房 3/3 田 0 方块 286`；tier3 城#42 `房 11/11 门 8 塔 8 田 6 方块 32560`；
  tier4 城#6 `房 32/32 门 12 塔 12 田 8 方块 112769`，三档「越界丢弃 0」。

## 5. 没做完 / 注意

- M3b-10 的「最长三帧」：`CityBuilder.Stats` 只有 `maxNanos / maxReplanNanos / maxApplied` 三个极值字段，
  没有三帧数组（要加得动 `Stats` record 与 GameTest 打印），所以报的是最慢一帧 + 最慢铺方块帧 + 最慢重规划。
- M3b-6 的单测是顺序断言（floorY=100 首格、roofY=105 末格、y 单调、换 shuffle 种子不变），
  世界层没单独加「自下而上」GameTest，靠 `applyPlan` 队列顺序 + `city_clear_restores_original_blocks` 覆盖。
- 实机世界已推进到 560 天，94 座城全部 tier4（人口上万）。相邻城会互相压盖（`压在别的城头上` 127 条日志），
  那是先铺的城优先，不是 bug。
- 没动 `sim/ client/ net/ god/ far/`，`SandboxSimTest` 与 `FarMeshGameTest` 全绿即为证据。
