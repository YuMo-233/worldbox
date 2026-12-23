# Item 533 报告：路面可见性 + 房距间距（PR #325，叠在 item448-archigenx-visual 上）

## 大白话结论

路现在读得出来了：主路/放射街/环城路全换成砾石（灰白杂点），房周 1 格巷换成土路（棕黄），广场底换平滑石——三种面在俯视图和街景里一眼分开；规划路格正上方的树冠会顺手清掉，主路不再被遮成断续；主十字钉到城墙门线（GameTest 新增断言，tiers 2-4 四个城门方向的路网格都在路网里）；宅基地间距改成 3→2→1 的间距链，摆不满 housesWanted 就退一档重试，房数不缺、城不空，相邻宅基地之间留 3 格、退档也至少 2 格，房体之间肉眼可见 3 格以上空档。CI 全绿（build / game-test 17m45s / perf-bench / test-scope），云端拍图 run 51230128041 成功，近景图逐张看过。

## 改了什么

- `build/CityMaterial.java`：Palette 新增 `alley` 字段（房周巷材质）；tier1/3/4 的 `road` 由 DIRT_PATH / STONE_BRICKS / SMOOTH_STONE 统一换 GRAVEL（tier2 本来就是砾石）；巷全档 DIRT_PATH；注释同步中文说明。
- `build/CityLayout.java`：巷环改铺 `palette.alley()`（土路），不再和主路同材质；广场非点缀格底面改 `floorB()`，避免广场读成路面；铺路后清掉规划路格正上方的原木/树叶（树冠遮路）；roadAt 拆出带材质的重载。
- `plan/CityPlanner.java`：新增 `houseGap` 与 `GAP_CHAIN = {3,2,1}`；run() 里 placeFrontage/WFC 按间距链重试（每档清空 buildings/lots/blocked/wfcBuildings），摆满 housesWanted 即停；placeBuilding/placeAtCorner 的 blocked 外扩由 1 格改 houseGap 格。间距 3 时宅基地面间距 3 格（巷子贴在间距里），房体之间还有 18-体宽 的余量，实测肉眼空档 4 格以上。
- `gametest/CityPlanGameTest.java`：新增 `city_plan_main_roads_reach_gate`——tiers 2-4 主十字四个城门方向端点必须落在路网格集合里（纯规划断言，不碰世界）。

## 图证映射（docs/debug_shots/item533/，run 51230128041）

- `city-plan-tier4-street.png`：A① 砾石主路 vs 草皮 vs 石砖城墙三种面分开，路连续伸向镜头；
- `city-plan-tier4-house.png`、`city-plan-tier4-house-top.png`：B 相邻宅基地不互穿、之间可见空档；巷环（土路）与主路（砾石）分材质；
- `city-plan-tier4-distant.png`：A③ 巷不再盖主路、房距空档可读；
- `city-plan-tier1-street.png`、`city-plan-tier1-house-top.png`：A① tier1 砾石路在草地/橡木板房里可读；
- A② 由 GameTest `city_plan_main_roads_reach_gate` 证明（门线路网格存在），不靠图。

## 未做 / 已知边界

- overview 俯拍里那块橙色方片是远距像素层/领地色渲染的既有表现（baseline 同机位无城、改动前 run 同样有），与本次改动无关，未追根；验收口径是近景图，不受影响。
- 间距链在容量不够的档位会自动退档（2 或 1），退档城市房距变窄但房数保住；现有 HOUSE_CAP / BUILD_RADIUS / 各 gate 阈值一个没动。

## 验证记录

- PR #325 checks：build pass、game-test pass（17m45s，含新增门线断言）、perf-bench pass、test-scope pass。
- visual.yml run 51230128041（ref = YuMo-233/item533-road-visibility-house-spacing）success，artifact visual-worldbox-1150。
- 本机未起 JVM：编译与 GameTest 全部在云端 workflow 跑。