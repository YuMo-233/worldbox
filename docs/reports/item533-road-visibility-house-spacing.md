# Item 533：路面可读性 + 房距 3~5 格（子任务 A/B 合并单）

## 结论（大白话）

- 路看不见的主因是材质撞色：tier1 土路色和泥土/草地糊在一起、tier3/4 石砖路和石砖墙一个色；现在主路/环城路/支路统一改砾石（GRAVEL），房周 1 格巷改土路色（DIRT_PATH，新 palette 字段 alley），俯视图里主路读得成连续线。
- 主十字本来就画到城墙半径（outer = max(inner+2, wallRadius)），之前「停在城墙」的观感来自路被树冠和同色材质盖住；现在补了一条 GameTest 把「主十字四端点必须落在城墙半径」钉死（city_plan_main_roads_reach_gate）。
- 规划路格正上方的原木/树叶铺路后清掉，树冠不再遮路。
- 房距：CityPlanner 宅基地外扩从 1 格改成间距链 3→2→1（houseGap），哪一档能摆满 housesWanted 就停在哪档；最窄档等于改动前行为，房数不缺、城不空。巷子（plot+1）贴在这段间距里，主路不再被巷块打断观感。
- 广场铺面底从 road 改 floorB，避免广场和砾石路连成一片。

## 改了什么

| 文件 | 改动 |
| --- | --- |
| CityMaterial | Palette 新增 alley 字段；tier1/3/4 road 改 GRAVEL（tier2 原本就是）；alley 全 tier DIRT_PATH |
| CityLayout | 房巷走 alley；广场底改 floorB；铺路后清规划路格上方原木/树叶；roadAt 加铺面重载 |
| CityPlanner | houseGap + GAP_CHAIN{3,2,1}；placeBuilding/placeAtCorner 外扩按 houseGap；run() 间距退档重试 |
| CityPlanGameTest | 新增 city_plan_main_roads_reach_gate（tier2~4 主十字端点=城墙半径） |

## 判据对照（不放宽）

- city_plan_lots_do_not_overlap / city_plan_farms_follow_tier：间距链最窄档=原行为，摆满 HOUSE_CAP 的保证不变。
- 视觉门槛 growth_final house/road/wall ≥0.99：房数由间距链兜底，road 计数按规划路格、与材质无关。
- 新增判据只有加（主十字通城墙），没有删改旧判据。

## 图证映射（待云端跑完后回填）

- city-plan-tier4-overview / tier1-overview：砾石主路十字 + 环城路在俯视图连续可读（A①）。
- city-plan-tier4-street / tier1-street：主路直通城门洞、材质与墙/房错开（A②①）。
- city-plan-tier4-house*：相邻房之间可见间距、巷块不压主路（A③/B）。
- city-plan-tier4-distant：全城尺度路网友好、树冠不遮路（A③）。
