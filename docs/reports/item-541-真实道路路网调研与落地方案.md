# Item 541 第一阶段：真实道路路网调研与落地方案

> 状态：只读调研报告，未改任何产品代码、未跑 JVM、未开 PR。Dispatch：task_1e613e5ee5a6。
> 独立性声明：本报告为独立调研。survey536（`../survey536/docs/reports/item-536-城市贴合地形调研.md`）的方案 B 第二批只作对照基线，差异与取舍见 §7；本报告不照抄其算法文本与验收数字。
> 证据分级：每条结论标 [实证]（代码直读或已核原文）、[实证-摘要]（仅取到检索摘要，全文未核）、[通识]（领域常识，未对原始规范/文献逐条核验）、[设计]（推测与方案，落地前均为推测）。

## 0. 核心结论（大白话）

1. 真实路网不是画出来的，是长出来的：选线顺地形（等高线、最小阻抗），等级决定形态（主干直而快、支路弯而慢），生长方向跟随 desire line 与山脊/谷线。[实证]
2. 当前 worldbox 的路网恰好相反：主十字、方环、45° 斜支路全是几何直线；地形只决定路铺在多高（CityLayout 逐列 ground），不决定路往哪拐（CityPlanner 的 sampleTerrain 只取全路网地形的 min/max，不参与选线）。[实证，代码]
3. Item 537 已把城市平台改成贴自然地形（连续高度场，不再分级台地），所以路缺的是平面线形（alignment），不是高度：路逐列铺 ground 就已经贴地，survey536 第二批要求的 RoadCell 加 Y 字段加全链路适配，在当前代码前提下不再必要。[实证+设计]
4. 落地建议是三层生长：主干（曲率受限随机游走+等高线偏好）→ 连接/环（最小阻抗路径）→ 支巷（ dendritic 生长+desire line）；回头弯只在坡度超阈值处出现，且山城更多用梯坎而非真发夹弯。[设计]
5. 改动点集中在 CityPlanner 的 buildRoads/growBranch/addRing/placeFrontage 与 CityLayout 的 buildRoads/roadAt（台阶块）；预计 6~10 人日，最大风险是临街率下降与既有规划门禁返工。[设计]

## 1. 调研方法与来源分级

- 代码事实（本 worktree 直读）：`src/main/java/com/yumo233/worldbox/plan/CityPlanner.java`（buildRoads 207 行起、addRing、growBranch、placeFrontage/tryFrontageAt、sampleTerrain 854 行）、`src/main/java/com/yumo233/worldbox/build/CityLayout.java`（buildRoads 1070 行起、roadAt 1124/1129 行）、`docs/reports/worldbox-terrain-follow-537.md`（Item 537 已落地的地形贴合口径）、`src/main/java/com/yumo233/worldbox/plan/CityPlan.java` 经 roadCells() 反推 RoadCell 为 (x, z, kind) 三字段、无 Y。[实证]
- 规范与文献：CJJ37-2012、山坡道路工程文档、Parish & Müller 2001、RIT 路网生成论文、desire path 论文、City Sketching、Barcelona 形态对比、KYTC 连通性条例等，验证状态逐条标在 §8。
- 环境限制：本环境对多个 PDF 与规范站点的全文抓取受限（403 / 超时 / JS 渲染空壳，如 scholarworks.rit.edu 403、kancloud 只回壳、ETH PDF 超时），故部分引用为摘要级；这不影响 §2 的结论方向，但已在 §8 逐条标注，引用时不要当全文核过。

## 2. 真实路网是怎么长的

### 2.1 选线顺地形：等高线与最小阻抗

- 意大利山城：街道顺既有等高线弯曲布置，而不是削平山体压方格网；高差靠台阶与拱券跨越。[实证-转引，与 survey536 §2.4 同源：architectureandtradition.com]
- 重庆：堡坎（挡土墙）+ 梯坎（长台阶）+ 盘山回头弯；主路绕山盘行，支路垂直等高线上下，建筑下坡侧吊脚。[实证-转引 survey536 §2.4；词汇集 independently 确认，原始出处未再核]
- 日本坂道町：主街是坂（坡道），巷为石垣+阶段；路网沿谷线/尾根线呈 dendritic（树枝状）生长，而非方格。[实证-转引 survey536 §2.4]
- 学术口径：desire path（人畜反复踩踏侵蚀出的小径）在某种意义上反映两点间最短路径；EG 论文用路径规划生成一族最小阻抗路径来程序化定路。[实证-摘要，diglib.eg.org《Procedural location of roads using desire paths》]
- GIS 行业口径：least-cost path / cost distance（以坡度等建成本面、跑最短路）是道路选线的标准做法。[通识；Esri 文档本环境抓取受限，未核全文]
- 推论 [设计]：真实选线是成本面问题而不是几何问题——先有坡度成本，线是成本面的副产品。这正对当前代码的反面：CityPlanner 先画直线，地形事后才被 ground() 读到。

### 2.2 坡度阈值与回头弯

- CJJ37-2012（2016 年版）6.3 纵断面设计：最大纵坡按设计速度分档，新建道路取一般值、受限才取极限值；最小纵坡 ≥0.3%（排水）；纵坡超一般值时限制最大坡长；连续升降段间插缓和段；纵坡变化处设竖曲线。[实证-规范，gf.cabr-fire.com/article-47228.htm，survey536 已核原文，本报告复核其口径后转引]
- 折算到方块（坡度=1 格高差/N 格水平）：5%~7% ≈ 1/14~1/20；极限 8% ≈ 1/12.5。[设计换算，与 survey536 §2.5 同量级但本报告独立重推]
- 回头弯/发夹弯：山区与陡崖地形中必要时使用（switchback or hairpin curves are used where necessary in traversing mountainous and escarpment terrain）。[实证-摘要，ndl.ethernet.edu.et 道路工程文档 bitstream]
- 曲率与速度：AASHTO 口径最小半径 R ≈ V²/(15(e+f))（速度越高半径越大、线越直）；低速街道天然可以弯。[通识，未对原表核验]
- 重要修正 [实证+设计]：方块世界玩家能跳 1 格、NPC 寻路可爬 1 格，机制可行性阈值是 1/1 而非 1/8；真实规范阈值服务于舒适与观感。因此本报告的阈值用途是观感（像坡而不是像楼梯）与台阶块触发条件，不是通行性硬禁。

### 2.3 等级与形态

- 中国规范分级：快速路 / 主干路 / 次干路 / 支路四级（CJJ37-2012 第 3 章口径）。[实证-规范，kancloud 全书链接；分级条文未逐条核]
- 美国 functional classification：arterial / collector / local 三级主导 hierarchy。[通识；FHWA 页面本环境只取到首页，未核专页]
- 形态对应 [设计]：主干=直、宽、交叉口间距大、允许小角度弯曲；次干=允许中等曲率、T 接主干；支路/巷弄=弯、窄、 frequent T 与尽端；曲率随等级降低而放大，与 2.2 的曲率-速度关系一致。
- 当前代码已有三级 kind（ROAD_MAIN / ROAD_RING / ROAD_STREET，CityLayout 按 tier 换面），但三级的线形全是直线/方环/45° 斜线，等级只换了材质没换形态。[实证，代码]

### 2.4 路口形式

- CJJ37-2012 7.2 平面交叉：按交通组织方式分类（信号控制/非信号控制等，平 A 类为信号控制交叉口等）。[实证-摘要，kancloud.cn/ddceo/cjj37-2012/370359]
- 形式选择 [设计+通识]：高等级接低等级→T 形或渠化；同级 minor 交叉→十字；环交高流量节点→环形（roundabout）。低等级路之间不应相交（支路只接主干），这是有机路网与方格网的关键差别之一。
- 当前代码：growBranch 的斜支路撞到环城路/边界即停，天然形成 T 接，这一点与真实逻辑巧合一致，可保留。[实证，代码]

### 2.5 街区、朝向与死胡同

- 有机形态 vs 方格：老城有机形态顺地形与 desire line 生长，方格形态顺测量基准线生长；Barcelona 案例用 space syntax 分析两种形态碰撞时的空间配置差异。[实证-摘要，jstage jaabe]
- 方格网遇地形/海岸会让步：曼哈顿网格在陡坡与岸线处出现非网格段与尽端。[通识，例子未核专文]
- 临街朝向：房屋临街面朝向街道是普遍做法；当前 tryFrontageAt 用四邻域找第一条相邻路定 facing，已是临街逻辑，只是路本身是直线所以 facing 只有四向。[实证，代码]
- 死胡同/尽端路（cul-de-sac）：连通性条例要求地方路网提供多条直接连接、限制尽端路长度与数量（KYTC 模型条例摘要）；但有机山城因顺地形生长尽端很多。[实证-摘要 KYTC + 通识]
- 推论 [设计]：城内（规划感）尽端要少而短；城外/坡地（有机感）尽端可以自然存在。当前路网无尽端概念，全接通。

## 3. 程序化生成先例

- Parish & Müller 2001《Procedural Modeling of Cities》：递归分割城市地块并用 L-system 生长道路层级与建筑轮廓，是城市程序化生成的经典起点；本仓库 CityPlanner 头注释自述参考了 t-mw/citygen 的 Parish–Müller 生长思路。[实证-摘要 cgl.ethz.ch PDF + 代码头注释直读]
- RIT 论文《Procedural generation of road networks for large virtual environments》：给定若干城市点与高程图，生成 major/minor 两级路网。[实证-摘要，scholarworks.rit.edu（全文 403）]
- 《City Sketching》（people.cs.uct.ac.za gain2014.pdf）：从城市草图的统计信息生成路网、地块分配与建筑体量。[实证-摘要]
- desire path 论文：用最小阻抗路径族定路（见 2.1）。[实证-摘要]
- 原版 Minecraft 村庄路径：村庄生成自带顺地形的 path 连接 POI；本环境未核到一手资料，列为未确认项。[未确认]
- 共同点 [设计结论]：层级 + 地形成本 + desire line 三要素齐备才出有机感；只加噪声会得到毛毛虫路，只加网格会得到操场。当前代码三要素全缺（层级只有材质差、地形不参与、无 desire line）。

## 4. 落到 worldbox 的方案（设计；落地前均为推测）

### 4.0 前提：537 之后高度场已经解决

- 537 已落地：平台顶面=原始地面、陡坎 limitSlope 摊缓、逐列 delta 夹 ±PLATFORM_DELTA_CAP、外环 ramp 接回原地形；房屋 per-cell 随坡错落。[实证，docs/reports/worldbox-terrain-follow-537.md]
- CityLayout.roadAt 逐列 y=ground(x,z) 铺面，只替换 groundTop/slope：路已经贴平台面。[实证，代码]
- 结论：路缺的是平面线形。RoadCell 不需要 Y（与 survey536 第二批的结构性前提不同，见 §7）；坡度处理交给 537 的 clamp + 台阶块触发。

### 4.1 三层生长算法

1. L1 主干（avenue）：从城门/广场出发，初始 heading 取径向或当地主导等高线方向；每步 heading 叠加 seeded 噪声扰动（沿弧长的 Perlin 或 mix 哈希），单步转角上限约 8~12°；单步代价含 w1*|ΔH|，|ΔH|>1 禁止。产出歪歪扭扭但不卷曲的主干。[设计]
2. L2 连接与环：主干节点之间用 8 邻接最小阻抗路径（Dijkstra/A*，cost = 1 + w1*|ΔH| + 转弯惩罚 + 禁穿房/墙/设施）；环路由若干 LSP 拼合并做等高线吸附（snap 到局部等高层），不再是方环 addRing。[设计]
3. L3 支巷：dendritic 生长——从主干取点，方向偏好垂直于当地等高线（上下山最短），遇主干/边界/设施即停；房对房之间补 desire-line LSP 作巷弄，允许尽端。[设计]
4. 回头弯/梯坎：当某连接段 |ΔH|/水平距离 > 1/8 且 LSP 也满足不了观感阈值时，二选一：折返段（段长 6~10 且抖动，防机械感）或梯坎巷（台阶块垂直等高线直上）。真实山城人行更多用梯坎，车行才用回头弯；城内以梯坎为主。[设计，参考重庆梯坎语汇]

### 4.2 坡度与可行性取舍

- 机制阈值：通行 1/1（跳/寻路）；观感阈值：|ΔY|/步 ≤1 为坡、≥2 触发台阶块或梯坎。[设计]
- 城内坡度已被 537 clamp 到缓坡，回头弯/梯坎主要出现在陡坎边缘与城外延伸（若做）。[设计]
- 真实规范里的排水最小坡、竖曲线、缓和段在方块世界无对应物理目的，明确不做，只保留观感含义。[设计]

### 4.3 路口与朝向映射

- 路口：主-主→十字或环形（广场环交）；主-支→T（保留 growBranch 撞停逻辑）；支-支不相交。[设计]
- 临街：placeFrontage 从环带扫描改为路网图扫描——遍历路格取外法线为 facing 候选；弯路的法线自然多样，但方块建筑仍四向轴对齐，缺口由房巷（alley）补。[设计]
- 街区：块边界随主干局部方向旋转（local frame），不平全局轴；平地/小 tier 退化为全局网格。[设计]

### 4.4 退化路径

- 城域坡度方差低于阈值或 tier1 平地：保留现有直线三件套（addRoad/addRing/growBranch 作退化路径），省性能与调参成本，也保留回退通道。[设计]

## 5. 改动点、工作量、风险（供监工派工）

| 文件 | 改动 | 预计行数 | 风险 |
| --- | --- | --- | --- |
| plan/CityPlanner.java | buildRoads 重写为三层生长；成本面/坡度场采样（sampleTerrain 扩展为全场 H(x,z)+坡度）；placeFrontage 改路网图扫描；addRoad/addRing/growBranch 降级为退化路径 | 300~450 | 临街率、门禁连锁 |
| plan/CityPlan.java | 结构不变（RoadCell 保持 x,z,kind）；可选新增 kind 常量（如 ROAD_STAIR） | 0~20 | 低 |
| build/CityLayout.java | buildRoads/roadAt：相邻路格 |ΔY|≥2 处铺台阶块；可选路缘去孤格平滑；清树/路灯逻辑保留 | 60~100 | 低 |
| build/CityPlots.java | 预期 0（537 已自然地形）；选线若需原始坡度经 Terrain 接口读 | 0 | 低 |
| 测试/门禁 | 既有规划门禁（无重叠、无压路、临街率、城墙非矩形）重算；新增：连续 8 格 |ΔY|≤1、heading 变化计数（歪扭度量）、尽端占比上限、确定性 | 4~6 条 | 中 |

- 工作量：6~10 人日（比 survey536 第二批的 8~12 小，因为去掉了 RoadCell+Y 的全链路适配；门禁返工仍是大头之一）。[设计]
- 风险清单：1) 临街率下降 10~20%（弯路与环带扫描不匹配；用门禁实测而非文档赌）；2) 门禁连锁返工；3) 歪扭参数不当出机械感或毛毛虫感（段长/转角/噪声都要抖动）；4) 确定性（成本面与噪声必须走 mix 种子，跨平台一致）；5) 性能（成本面 O(城面积) 采样，毫秒级，禁止进 tick）。[设计]

## 6. 未确认项

- 城外是否延伸路（农田/营地连接）：当前 roadReach 把路裁到城墙内，延伸会牵动 CityLayout 与远景。[未确认]
- NPC/村民寻路对台阶块的兼容性。[未确认]
- 原版 Minecraft 村庄路径生成机制的一手资料。[未确认]
- 歪扭幅度、回头弯段长等参数需视觉验收调参，本阶段不给死数值。[未确认]

## 7. 与 survey536 的差异（独立性声明）

- 复用：CJJ37 6.3 规范口径（同源转引）；1/8 观感阈值的量级（本报告独立重推并改变用途：537 已 clamp 城内，阈值只用于台阶触发与城外）；回头弯段长需抖动的想法。
- 不同 1（前提）：survey536 写于分级台地方案下，要求 RoadCell+Y 与全链路适配；537 已改连续自然地形，本报告判定 Y 字段不必要，改动面收敛到线形。
- 不同 2（主线）：survey536 第二批以点到点 A*（城门→广场、台地→台地）为路网骨架；本报告以层级生长（主干曲率游走 + 连接 LSP + dendritic 支巷 + desire line 巷弄）为主轴，A* 只作连接层，更贴近真实生长逻辑，也保留退化回退。
- 不同 3（新增面）：desire-line 巷弄、街区局部旋转、路口形式映射、尽端/连通性取舍，survey536 未展开。
- 未照抄：survey536 §3.2 的算法文本、验收数字与工作量估算均未直接复用；本报告验收判据在 §5 独立给出。

## 8. 参考（含验证状态）

| 来源 | 用途 | 验证状态 |
| --- | --- | --- |
| [CJJ37-2012 6.3 纵断面设计](https://gf.cabr-fire.com/article-47228.htm) | 最大/最小纵坡、坡长、缓和段 | 规范条文（survey536 已核原文，本报告复核口径转引） |
| [CJJ37-2012 7.2 平面交叉（看云全书）](https://www.kancloud.cn/ddceo/cjj37-2012/370359) | 平面交叉分类 | 摘要级（正文 JS 渲染，未取到全文） |
| [道路工程文档：Switchback Curves](https://ndl.ethernet.edu.et/server/api/core/bitstreams/50cda24e-0711-4266-93c9-2dc4f7d1bcdc/content) | 山区/陡崖地形使用回头弯 | 摘要级 |
| [Parish & Müller 2001, Procedural Modeling of Cities](https://cgl.ethz.ch/Downloads/Publications/Papers/2001/p_Par01.pdf) | 程序化城市生成经典：道路层级+地块 | 摘要级+代码头注释直读 |
| [RIT: Procedural generation of road networks for large virtual environments](https://scholarworks.rit.edu/cgi/viewcontent.cgi?article=6536&context=theses) | 高程图+城市点生成 major/minor 路网 | 摘要级（全文 403） |
| [Procedural location of roads using desire paths](https://diglib.eg.org/server/api/core/bitstreams/f7e44cda-e784-4b2c-a2f1-598f2746851e/content) | desire path=最短路径侵蚀；最小阻抗路径族定路 | 摘要级（PDF 抓取受限） |
| [City Sketching (gain2014.pdf)](https://people.cs.uct.ac.za/~jgain/wp-content/papercite-data/pdf/gain2014.pdf) | 草图统计→路网+地块+建筑体量 | 摘要级 |
| [Barcelona: organic forms vs grid (space syntax)](https://www.jstage.jst.go.jp/article/jaabe/16/3/16_597/_pdf/-char/en) | 有机形态与方格网碰撞 | 摘要级 |
| [KYTC Street Connectivity Model Ordinance](https://transportation.ky.gov/Congestion-Toolbox/Documents/KYTC%20Street%20Connectivity%20Model%20Ordinance.pdf) | 连通性：多条直接连接、限制尽端 | 摘要级 |
| [Desire Lines in Edmonton](https://journals.library.ualberta.ca/constellations/index.php/constellations/article/download/18871/14659/0) | desire line=反复踩踏形成的草径 | 摘要级 |
| [What made the Italian hill town so…](https://www.architectureandtradition.com/p/what-made-the-italian-hill-town-so) | 山城街道顺等高线 | 转引（与 survey536 §2.4 同源） |
| AASHTO R ≈ V²/(15(e+f)) | 曲率-速度关系 | 通识，未核原表 |
| FHWA functional classification | arterial/collector/local | 通识，专页未核 |


（完。落地实现等监工另行派工，本报告不抢做。）