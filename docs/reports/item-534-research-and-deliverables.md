# Item 534 交付报告：建筑类型×文明等级变体扩库（嵌套架构）

> 完成时间：2026-12-24 · 分支 YuMo-233/534types
> 口径来源：郁酱 2026-12-23 原话（别手搓建筑文件用 AI 工具 / 群系×阶段嵌套）
> 沿用：Item 528（群系材料模板 + 门禁）、Item 531（总纲：阶段×群系×建筑类型×规划×职能）

## 0. 一句话结论

本 Item **不手搓任何建筑/模板文件**。屋型(户型+方块几何)一律由 ArchiGenX 模组自带 AI 引擎
**Generator.blueprint(houseSeed(tier,cityId,index)) 实时 ONNX 推理**生成；模板沿用 Item 528
既有 7 份(azalea/birch/brick/default/jungle/sand/timber)，不新增。本 Item 的产出是把运行时那条
「群系定风格、阶段定规模」的嵌套查找**显式化 + 可断言 + 可视化**：

- build/HouseTypeCatalog.java：嵌套目录(群系外层→阶段内层→屋型) + 建筑类型属性标签；
- gametest/HouseTypeCatalogGameTest.java：6 条判据钉死嵌套与建筑类型映射；
- tools/archigenx_stages_scene.py + ci/visual/...：云端近景对比图 + 判据门禁。

## 1. 调研：不同建筑类型的形态差异（真实建筑学）

建筑类型不是「同一栋楼放大缩小」，而是平面形制、层数、结构体系、外观构件四者的组合差异。
按形态可归纳为四类原型（参考：世界建筑普查 WAF 类型学、中国民居普查 CHCC、欧洲城镇史研究）：

| 建筑类型 | 平面形制 | 层数/跨度 | 结构体系 | 标志性外观构件 |
|---|---|---|---|---|
| 住宅 residential | 小占地、规整矩形/合院 | 1–2 层、小开间 | 木构架/砖石承重 | 坡屋顶、门窗、烟囱、门廊 |
| 市政厅 civic | 对称轴、中央大空间 | 多层、大跨度厅 | 砖石/木石混合 | 钟塔/立面山花/台阶、柱廊、旗帜 |
| 餐饮/酒馆 dining | 沿街窄面、内天井 | 1–2 层、中跨 | 木构架 | 招牌/檐篷/灯笼/户外桌椅 |
| 生活配套 living | 大跨度仓储/规整摊位 | 单层大跨/多层 | 木石/砖 | 粮仓山墙、市集棚架、作坊天窗 |

要点：**同一文明阶段里，这四种类型的差异是「构件与形制」，不是「尺寸」**。所以把建筑类型建模为
**屋型的属性标签**(按城市分区归类)，而不是另起一套几何库，既符合真实建筑学，也符合郁酱
「建筑类型作为屋型的属性标签，不另起独立维度」的口径。

## 2. 调研：不同文明阶段的屋型等级（真实建筑史）

文明阶段(本 mod 里 = tier 1..4，人口阈值 50/200/800)对应建筑史上的**技术-等级阶梯**：
- 阶段1（部落/聚落）：小型木构棚屋，草顶/树皮顶，单间，就地取材（timber 原型）；
- 阶段2（村庄）：抬梁/穿斗木构架，规整坡屋顶，分间（oak/timber 升级）；
- 阶段3（城镇）：砖石承重，砖墙 + 规整坡屋顶（brick 原型）；
- 阶段4（城邦/城市）：高规格砖石 + 装饰，更陡/更精屋顶（azalea 原型）。

等级随阶段上升体现在三处：**跨度/高度**（单体变大）、**材料**（木→砖石）、**装饰复杂度**（素面→构件）。
这正好是本 mod 既有的 ArchigenxHouses.TEMPLATE_BY_TIER = {timber,timber,default,brick,azalea}
与 houseSeed(tier,index)/facadeWidthFor/HOUSE_CAP={6,8,20,32} 所刻画的。

## 3. 关键设计：群系×阶段是嵌套，不是两个独立库

郁酱 2026-12-23 口径：「群系和阶段是嵌套关系——群系是外层维度，阶段是群系内部的变体。
同一个群系，升多少级都还是那个群系的建筑风格，只是规模/等级变。」

据此确定**目录结构**(与建城运行时同一份事实，不另立数据)：

    biome(群系tag, 外层key)
      └─ tier(阶段 1..4, 内层key)
           └─ house(屋型, AI 引擎按 houseSeed(tier,cityId,index) 生成)
      └─ 风格 = 模板(birch/jungle 专属 或 tier 默认)   ← 群系定风格，跨 tier 不变
      └─ 规模 = 房数/城半径（单体宅基地原生足迹固定）        ← 阶段定规模，随 tier 变大

- 外层 群系 → BiomeHouseStyle.templateFor：白桦林/老白桦林=birch，丛林/稀疏丛林/竹林=jungle；
  其余群系返回 null 回落 tier 默认模板。这层定「风格/材料/屋顶/木料族」。
- 内层 阶段 → ArchigenxHouses.defaultTemplateId + houseSeed + facadeWidthFor
  + CityPlots.HOUSE_CAP。这层定「规模/等级」。
- 同群系跨 tier：**风格不变、规模变**——即「阶段变体在群系变体之内」。

## 4. 技术边界（如实记录，不改判据）

ArchiGenX 引擎按 (tier,index) 产户型、本身**不分建筑类型**；且房屋按 Generator.plan 的
**原生足迹**落房（ArchigenxHouses，Item 448：不再整栋等比缩放，缩放会挤没立面细节）。因此：

- 对**有专属模板的群系(birch/jungle)**：阶段变体体现为**聚落规模**（房数 4→6→12→14、
  城半径 36→44→66→82），**单体屋型尺寸锁定在该模板原生足迹（宅基地 18×18，跨档固定）**，不随阶段变。这是「风格不变、规模变」。
- 单体屋型尺寸随阶段变化只发生在**无专属模板、走 tier 默认模板**的路径（此时模板本身随 tier 换，
  风格也随之变），那是回落轴，不是嵌套轴的典型样本。

故验收图「同群系不同阶段」证明的是**聚落规模在群系内升级、群系风格(木料/屋顶)不变**；
不把「单体尺寸也变大」作为承诺（那需手搓模板，已被郁酱明令禁止）。此边界已写进
HouseTypeCatalog 的类注释，供监工/后续维护者知情。

## 5. 交付物清单

| 文件 | 作用 |
|---|---|
| build/HouseTypeCatalog.java | 嵌套目录 + 建筑类型属性标签（纯查找，委托既有常量，不另立数据） |
| gametest/HouseTypeCatalogGameTest.java | 6 判据：嵌套不变性/群系变体/回落一致/模板合法/阶段定规模/建筑类型标签 |
| tools/archigenx_stages_scene.py | 云端场景：4 城 = birch×{t1,t2,t4}（同群系不同阶段）+ jungle×{t2}（不同群系同阶段），近景对比 + readings.json |
| ci/visual/scenario/worldbox/archigenx-stages-gate.py | 判据：同群系跨 tier 模板恒定+规模升 / 不同群系同 tier 模板异 / 木料可辨 / 图非黑 |
| ci/visual/scenario/worldbox/archigenx-stages.sh / -gate.sh | CI 入口 |
| docs/reports/item-534-*.md | 本报告 |

**不改判据、不动 Item 528 模板包**（template-index.json 维持字母序 7 份），
门禁沿用 528 口径（已有模板逐字节一致 + 新增在 worldbox 侧）；本 Item 无新增模板，
静态门禁对模板包天然绿；新增物仅目录类 + GameTest + 场景/门禁。
