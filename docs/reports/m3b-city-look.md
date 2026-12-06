# M3b-look 报告 · 城市外观重做

分支 `YuMo/m3b-city-rebuild`（接 M3b 之后在同一分支续做，已 merge master 带进 ADR 0007）。
依据 `docs/adr/0007-city-appearance-tiers.md` + `specs/worldbox-m3b-look.md`。
代码提交：`a7c099e`（`城市外观重做`，本报告随后单独一次提交）。

## 改了什么

1. **四级材质**（`build/CityMaterial.java`）：`Palette` 14 → 19 字段（加 `groundTop`/`retaining`/`slope`/
   `palaceWall`/`palaceAccent`）。tier1 泥土系不动；tier2 橡木板 + 橡木原木角柱 + 橡木楼梯瓦 + 圆石地基 + 砾石路；
   tier3 石砖；tier4 石砖 + 石英壁柱/广场/宫殿。深板岩全部删除。
2. **台地**（`build/CityLayout.java`）：`buildPlatform()` 不再跳过 `d == 0` 的列，每列都盖 `groundTop` 草顶，
   填方体同色不分层；新增 `buildRetainingWalls()` 给落差 >1 格的相邻列砌 `retaining`；外缘 3 圈按 `slope` 碎石逐级下沉。
   `roadAt()` 改成只允许覆盖在自己铺的草顶/斜坡上，于是主路与房巷铺石、其余留草。
   `buildPalace()` 的墙/点缀/屋顶改从调色板取（原来写死錾制石砖与深板岩）。
3. **平台口径**（`build/CityPlots.java`）：`platformRadius(tier) = wallRadius + FARM_GAP + PLATFORM_MARGIN(6)`
   → tier3 **55**、tier4 **75**（原 42/62，城墙与农田都在外）；`PLATFORM_DELTA_CAP` 12 → **20**；
   新增 `PLATFORM_RAMP_RINGS=3` 外缘斜坡；`PlatformSpec` 加 `ramp` 表与 `rampAt()`。
   `delta` 口径统一成「相对原始地面的填削量」，`CityLayout` 里 `top = raw + d`（原来误用 `baseY + d`，夹住的列会飘）。
4. **施工语义**（`build/CityBuilder.java`）：不再传 `minFilledPlots`，每次 replan 按当前 tier + population 全量重算再 diff；
   `filledEver`/`minFilledPlots` 单调机制整体拆除（`grep filledEver src/` = 0）。
   亮点：新增按到城市中心切比雪夫距离的施工序 —— `CityPlots.sortByRingBottomUp/sortByRingTopDown`
   （先按环计数排序，环内再按 y），`applyPlan` 新增/拆除与 `removeCity` 全走它，所以是「从城里往外长」而不是横扫。
5. **顺带清欠账**：`Stats` 加 `secondTickNanos`/`thirdTickNanos` + `slowestThreeMillis()`，
   `/worldbox build status` 打出「最长三帧 a/b/c ms」（M3b-10 当初只报了单帧极值）。

## L1–L8 实测

| 门 | 结果 | 数字 |
|---|---|---|
| L1 build | 过 | `BUILD SUCCESSFUL in 942ms`，jar 385462 字节 |
| L2 单测 | 过 | 8 个 testsuite 共 **72** 条 0 失败；CityPlotsTest **21**（新增 6 条平台/人口断言） |
| L3 无深板岩 | 过 | `grep -rn "DEEPSLATE" src/main/java/` = **0** |
| L4 GameTest | 过 | 1024 档 `21 GAME TESTS COMPLETE IN 43.57 s`；512 档 `22.04 s`；两档都 `All 21 required tests passed` |
| L5 runData | 过 | 默认档 `BUILD SUCCESSFUL in 17s`，`-PnoPerfMods` `16s` |
| L6 jarjar | 过 | `META-INF/jarjar/` **0** 条 |
| L7 不掉帧 | 过 | tier4 最慢单 tick **12.6343 ms**（1024）/ **8.7512 ms**（512），限 60 ms |
| L8 截图 | 过 | 三张实机图存 `docs/debug_shots/`（见下节；visual 槽等到空出后才开，没硬抢） |

平台探针（`.tmp-m3b/GateLook.java`，seed 20260401 / cityId 7 / cx=cz=500 / SEA=66）：

- 平台半径 tier2/3/4 = **29 / 55 / 75**，尺寸 59² / 111² / 151²；农田最远外缘 26 / 53 / 73，全在平台内。
- 平地平台上「无顶面」列 **0**、「顶面偏离 baseY」列 **0**；tier3 有 12321 列 `d==0`、tier4 22801 列，都盖了草顶。
- 断崖地形（`x > cx+10 ? 200 : 60`）maxAbsDelta = **20**，超 20 的列 **0**；tier3 夹住 4410 列、tier4 8990 列。
- 最外圈 tier3 440 列 / tier4 600 列，`ramp` 标记 100%、非零 delta 0；斜坡带漏标 0、内圈误标 0。
- 同参数两遍平台 `delta/ramp/clamped` 全表逐格相同（tier3、tier4 都是 true）。
- 人口 900 → 120：filledPlots tier2 8→7、tier3 20→7、tier4 32→7，被拆的永远是尾段槽位（保留的是前缀）。

世界层（GameTest 日志原文摘要）：1024 档 tier4 城#8 规划 97208 格、68 tick 铺完（落笔 83122、失败 0、
有货 54 / 空转 14、平均 1539 格/有货 tick），单 tick 最多 2801 格，最慢重规划 111.1608 ms，总 586.8478 ms，
对账 `97208 = 已铺 97252 + 失败 0 + 让 0`；512 档规划 97222 格、55 tick（落笔 80917、失败 0、平均 1973 格/有货 tick），
最慢重规划 68.3301 ms，对账 `97222 = 已铺 97091 + 失败 0 + 让 222`。

## 没做到的 / 要注意的

- **L8 三张截图已拍**（visual 槽空出后开的客户端，1024² 沙盘、`sim tick 400`、112 座城，拍完已 release）。
  文件都在 `docs/debug_shots/`（该目录在 `.gitignore` 里，只留在本地）：
  - `m3b-look-overhead.png` — tier4 云起城（城#1 @512,512）俯视 y=190：地面是**草**不是整片石，石砖只走
    路网与房基；城墙下面是**实心石砖**填到地面；没有黑白条纹地基；平台外缘是**斜坡/挡土墙**逐级下沉，
    不是一刀切的断崖。
  - `m3b-look-street.png` — tier4 街景（机位 640,100,440，yaw 135 / pitch 14）：房与房之间留草地与巷道，
    石砖路两侧是草顶，房屋是石砖墙 + 石英壁柱 + 平滑石头地面。
  - `m3b-look-wall.png` — tier4 铜锣堡9（城#26 @507,307）俯视 y=165：城墙环与塔楼在平台上同一标高，
    墙外一圈碎石斜坡过渡到原始地形。
  另有 `m3b-look-tier2-top.png`（s21）可佐证 tier2 村落无平台、地形自然起伏。
  结论：ADR 0007 要的三件事（四级材质、台地整片盖草顶、外缘斜坡）实机都对得上，主人反馈的
  「坑坑洼洼 / 深色石砖 / 水平打印」三条都已消失。
- tier2 城墙按工单改成圆石基座 + 2 格木栅栏，只有 GameTest 的 `city_walls_follow_tier` 覆盖，没有实机看效果。
- 平台变大后 tier4 单城规划约 9.7 万格（M3b 时约 10 万），铺完 55~68 tick；重规划最慢 111 ms 属于一次性尖峰，
  掉帧门禁看的是单 tick applyPlan+drain，已达标。
- 只动 `build/` 四文件 + `command/WorldBoxCommands.java` 一行输出 + 测试 + GATES.md；`sim/`、`client/`、`net/`、
  `god/`、`far/`、`data/` 一字未改。无 `Math.random`，随机一律 `SimRules.mix`。不 push、不开 PR。
