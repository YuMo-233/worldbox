# M3 城市建造器 · 施工报告

工单：`specs/worldbox-m3-city-builder.md`（定案，未改动）
分支：`YuMo/sanddab-m3-city`
日期：2026-12-04

## 1. 一句话

M2 算出人口/等级/粮食之后，这一版把这些数字真的落成方块：人口涨了城里多一间屋、等级升了城墙立起来、
房子 3–15 格见方且里面是满的能进人；建的时候分帧不卡、边界不越界、离开沙盘逐格还原。

## 2. 交付物

### 2.1 新包 `com.yumo233.worldbox.build`

| 文件 | 干什么 |
| --- | --- |
| `CityLayout.java` | 纯布局：给 `(seed, city.id, x, z, tier, pop, food)` 和一块地形高度，吐一份 `Plan`（坐标→方块 + 房屋/城墙/农田清单），一格都不碰世界 |
| `CityMaterial.java` | 四档调色板（`Palette` + `TIER1..TIER4`），M4 染色只改这一个文件 |
| `CityBuilder.java` | 每 tick 对账：城多/少/变等级就重规划，把差异排成队列，按预算分帧写进世界；`leave` / `清空` 走同一条还原路径 |
| `CityBuildSavedData.java` | `SavedData`，存每座城「建之前这里原来是什么」的账本，重启服务器也能还原 |

### 2.2 改到的已有文件

- `WorldBoxMod.java`：注册 `CityBuilder` 到 `NeoForge.EVENT_BUS`。
- `command/WorldBoxCommands.java`：
  - `sim city found <x> <z> [population]` 多一个可选人口参数（默认 20，1–100000）；
  - 新增 `build` 子树：`status` / `flush [轮数]` / `info <城号>` / `on` / `off` / `clear`；
  - `leave()` 在切回原维度后调 `CityBuilder.clearAll(server)`。
- `worldgen/SandboxChunkGenerator.java`：加 `applyBiomeDecoration` 覆盖，棋盘外直接 return。
  原因：紫水晶晶洞（`minecraft:geode`）走的是特征装饰路径，会在棋盘外三格扫描带里凭空长出来，
  M3-6 的「棋盘外全空」会被它打破（实测曾扫出 355 格非空）。
- 新增 `gametest/CityBuildGameTest.java`：七条 M3 门禁测试。

### 2.3 尺度（照工单 §1，一个数没改）

| 等级 | 房屋边长 | 房屋上限 | 建成区半径 | 广场半宽 |
| --- | --- | --- | --- | --- |
| 1 | 3–5 | 6 | 10 | 3 |
| 2 | 5–7 | 8 | 16 | 3 |
| 3 | 9–13 | 20 | 42 | 7 |
| 4 | 11–15 | 32 | 62 | 9 |

墙 = `SimRules.wallsForTier(tier)` 道，半径 = 建成区半径 + 1；农田从半径外 6 格起铺；房屋数 = `min(上限, max(3, 3 + pop/30))`。

## 3. 怎么保证工单要的那几条

- **一格 = 一个方块**：所有尺寸都是方块数，布局直接产出方块坐标；没有「米/比例」这层。
- **只动 `worldbox:sandbox`**：`CityBuilder` 拿到 `server.getLevel(SANDBOX)` 才干活，主世界一行不碰（M3-4 有 8 点采样实测）。
- **sim 包一行不改**：`git diff --stat` 里 `src/main/java/com/yumo233/worldbox/sim/` 零改动，
  M3 只读 `SandboxSim` 的公开接口（`cities()` / `seed()` / `size()`）和 `SimRules` 的等级表。
- **确定性**：布局是纯函数，输入只有 `(seed, city.id, x, z, tier, pop, food)` + 地形高度；
  随机数一律来自坐标哈希（`mix(...)`），全仓没有 `Math.random` 和 `new Random()`。同 seed 两遍逐格相同（M3-3）。
- **单 tick ≤ 6000**：`MAX_BLOCKS_PER_TICK = 6000`，队列按坐标排序后逐条消费；
  一 tick 最多重规划 2 座城（`MAX_REPLANS_PER_TICK`），规划只排队不写世界。
- **边界截断**：`CityLayout.put(...)` 双重拦截（y 出 `[1, 250]` 或 x/z 出棋盘都只记 `clippedBlocks`），
  写世界前再兜一次。
- **leave 清理**：见 §5「前提落空」。
- **不加依赖、不动性能模组档**：`build.gradle` 零改动，jar 里 `META-INF/jarjar/` 仍是 0 条。

## 4. 门禁结果（原文抄在 `GATES.md` 的 M3 段）

| 条目 | 结果 | 关键数字 |
| --- | --- | --- |
| M3-1 长大长房 | PASS | 人口 20/60/250/900 → 房 3/5/11/32 栋 |
| M3-2 升级立墙 | PASS | tier1 墙0门0塔0；tier2 墙1门4塔4；tier3 墙2门8塔8 |
| M3-3 确定性 | PASS | 13508 格两遍逐格相同，换 seed 不同 |
| M3-4 只改沙盘 | PASS | 主世界 8 采样点前后一致 |
| M3-5 分帧 | PASS | tier4 规划 63380 格，单 tick 最多 6000 格，**最慢 tick 781.73 ms** |
| M3-6 边界 | PASS | 角落城规划 6528 格，越界 0 格（截断丢弃 663 格），棋盘外扫描带非空 0 格 |
| M3-7 清理还原 | PASS | 账本 18791 格（含双格植物 66 格），clear 后逐格一致 |
| M3-8 不回退 | PASS | `build` SUCCESSFUL、jarjar 0、JUnit 8/8（perf 平均 0.258 ms）、GameTest 15/15（59.87 s） |
| M3-9 实机 | 见 §6 | 三张截图 |

最慢 tick 为什么是 780 ms 而不是几十毫秒（如实说）：插桩量过，一个满预算的 tick 里
查区块 0–2 ms、读原方块 20–370 ms、写 6000 次 270–570 ms（**每次 `level.setBlock` 约 50 µs**），
慢在逐格写触发原版光照/高度图维护；布局规划本身一座 tier4 城只要 0–68 ms。
工单 §4 定案的是「`setBlock(pos, state, 2)` 逐格写、靠 flag 刷新客户端」，
再往下压要走「整段区块批量写 + 末尾统一重算光照」，属于改方案，没做。

## 5. 和工单不一致的地方（只报告，不改）

- **工单 §5 的前提落空**：写的是「leave 清理复用 M1 现有机制」，但 M1 只铺了边缘镶砖，
  `WorldBoxCommands.leave()` 原本一个方块都不清，没有可复用的清理器。
  M3 因此自建账本（`CityBuildSavedData`），`leave` / `build clear` / 城消失 / 人口回落走同一条还原路径。
- **tier4 一座城的方块量比工单估的高**：工单 §4 估「tier4 约 1.5–2.5 万方块」，实测规划 63380 格。
  多出来的是「里面是满的」那部分：地板、家具、火把、屋顶、街道、广场、三道墙都算进去。
  分帧仍是 11 tick 铺完，和工单「约 10 tick 铺完，可接受」对得上。

## 6. M3-9 实机截图

三张图都在 `docs/debug_shots/`（dev 客户端 `./gradlew runClient`，aiscaffold HTTP 25606，世界 `m3city` seed 20260401，
沙盘 1024×1024，`time set 6000` 并关掉昼夜/天气/随机刻，方便同一机位反复比）。

| 图 | 拍的是什么 | 机位 |
| --- | --- | --- |
| `docs/debug_shots/m3-tier1-village.png` | 城#1 云起城 @512,512，人口 20 等级 1：3 栋泥土墙 + 干草顶的小屋、2 块田，方块 537 | `(494, 75, 505)` yaw 272 pitch 4，站在西侧冲着门朝东看 |
| `docs/debug_shots/m3-tier3-city.png` | 城#4 白鹭城7 @512,780，人口 250 等级 3：11 栋石砖房、8 道门、8 座塔、2 圈城墙、5 块田，方块 20635 | `(512, 100, 830)` yaw 180 pitch 25，从城南斜上方看全城 |
| `docs/debug_shots/m3-interior.png` | 城#4 首栋房 11×11 的**屋里**：红床、工作台+椅子、熔炉、地毯、火把 | `(477.5, 84, 751.5)` yaw 225 pitch 10，站在屋内西南角朝东北看 |

`build info 4` 的原文：`城#4 · tier3 · 人口250 · 房 11/11 栋 · 门8 · 塔8 · 田5 块 · 方块 20635（越界丢弃 0） · 首栋房 11×11 在 (475,743)，屋心 (480,748) 地面 y=83，门朝 west`。

### 6.1 室内那张不是我嘴上说在里面

肉眼认图不可靠，所以用指令在同一个坐标上对账（`execute if block … run say`）：

- `[Dev] BED_OK`（`476 84 744` 是 `minecraft:red_bed`）、`[Dev] TABLE_OK`（`480 84 748` 是 `minecraft:crafting_table`）、
  `[Dev] FURNACE_OK`（`484 84 745`）、`[Dev] TORCH_OK`（`476 84 752`）——家具确实摆在布局算出来的位置上。
- 相机格 `execute unless block 483 84 751 minecraft:air` **没有**触发，说明那一格是空气，人确实站在屋里而不是穿在墙里。
- 图像本身也对得上：红床在画面里占 263 个采样像素（步长 2，共 102480 点），整图平均亮度 62.8、标准差 42.1
  （室外那张平均 104.6），就是火把照明的室内该有的样子。

### 6.2 真机上再验一遍「同 seed 两遍逐格相同」

1. 拍完 `m3-tier3-city.png` → `worldbox build clear`（原文 `建造器：已把所有城按原样还原`）。
2. 建造器下一 tick 自己重规划重铺（累计铺的格子 `19343 → 38686`），同机位再拍一张。
3. 两张逐像素比：**差 >12 的像素只占 1.93%**，通道平均差 0.65 / 1.14 / 0.66（残差是云和草的风动动画）。
   对照：换一个机位拍的两张差 66.80%，说明这个指标不糊。

### 6.3 `leave` → 再 `enter` 也长回同一个城

`worldbox leave` 打出四条 `拆除城#N：还原账本 … 格（其中双格植物 … 格），队列 … 条`（#4 是 20647 格 / 双格植物 66 格），
人回到主世界 `(306.5, 64, 99.5)`；`worldbox enter` + `build flush` 之后又长回同样的 22086 格，
同机位截图差 >12 的像素 **3.40%**，通道平均差约 3.0。

> 坑：沙盘维度重进一次时间会重算，比之前得先 `time set 6000` 对齐光照；不对齐时同一张图能差 28.46%，差的全是亮度，不是布局。

## 7. 已知限制

- 最慢 tick 781.73 ms 是 GameTestServer（开发环境、无渲染）里量到的满预算一帧；真客户端没单独量单 tick 耗时，只按「铺完不卡死」目测过（见 §6）。
- 城市只按模拟给的 tier/pop 长，玩家手动拆一面墙，下一 tick 会被补回来（没做「玩家改动优先」）。
- 城墙是实心一圈，没有楼梯上墙，也没有城墙上的走道。

## 8. 下一步（M4 的输入）

- 调色板集中在 `CityMaterial`，染色/主题换皮只动这一个文件。
- 布局产物 `Plan` 带 `blocks()`（坐标→方块）和 `houses`/`rings`/`farms` 清单，NPC 寻路、门牌、人口分布可以直接吃。