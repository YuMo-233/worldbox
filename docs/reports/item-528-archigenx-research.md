# Item 528 研究报告：ArchiGenX 模板库扩容（建筑分析师）

> 结论先行：**新增模板可被生成器消费，不需要改锁件 jar**；模板只是几何/结构描述，木料由 worldbox 侧调色板决定，
> 所以「白桦林用白桦木、丛林用丛林木」必须靠「群系 → 模板 id + 木料族调色板」两件事一起做，只加模板不做木料映射，
> 视觉上仍会被洗成橡木/云杉，第 7 条验收不可能过。

## 1. 硬前置：新增模板能不能被 ArchiGenX 消费（已查清）

| 问题 | 结论 | 依据 |
| --- | --- | --- |
| `ArchigenxHouses` 怎么把模板喂给生成器 | 先 `WorldboxTemplates.byId(templateId)` 取 `BuildingTemplate`，再 `Generator.plan(bp, params, template)` | `src/main/java/com/yumo233/worldbox/build/ArchigenxHouses.java`（`tryGenerate`） |
| 生成器是否只认锁件 jar 那 5 份 | **不是。** 生成器消费的是 `BuildingTemplate` 对象，不认来源路径 | 同上；`docs/reports/item-442-p0-api-notes.md` 的 javap 签名 `BuildingTemplate(String, JsonObject)`、`Generator.plan(BuildingPlan, Params, BuildingTemplate)` |
| worldbox 自己的模板目录能否注入 | **能。** `WorldboxTemplates` 读 `data/worldbox/archigenx-templates/template-index.json` 逐 id 装载并校验，运行时构造 `BuildingTemplate` | `WorldboxTemplates.java`、ADR 0029 |
| 是否需要 jar 侧配合 | **不需要。** 只需在打包目录加 JSON + 更新 index；jar 侧 5 份保持逐字节不动 | 本 PR 实测（门禁 + GameTest） |

因此扩容方案保持「worldbox 侧包装」，无需改成自己拼 blockId。

## 2. 模板语义速查（设计时按这个写）

- 五元组：`[x, y, z, blockId, states]`；x ∈ [0, width-1]、y ∈ [0, height-1]、z ≤ 0（z=0 墙面、z=-1 招牌/外凸装饰、z=-2 更外层）。
- parts 四角色：`pillar`（角柱/承重柱）、`wall`（墙体）、`door`（门）、`facade`（外立面分层，含腰线/窗/招牌/檐口）。
- `roof`/`eaves`/`gable` 是「材质名」不是方块 id（生成器自己按 roofStyle 拼屋顶）；现有 5 份 **全部 `roofStyle="hip"`**，本 PR 新增两份同样用 `hip`（见 §5 取舍）。
- schema 硬要求（`WorldboxTemplates#validate`）：11 个必填键、width/height ≥ 1、`validRoofStyle(roofStyle)`、四角色齐全且每格五元组、blockId 非空字符串。

## 3. 真实建筑研究（设计依据）

### 3.1 白桦林 / 北欧木屋（birch）

真实形态（来源见文末）：

1. **水平原木叠砌、角部搭接**：北欧/波罗的海传统木屋由水平云杉或白桦原木层叠，角部用凹槽互相咬合（corner notch），
   每加一层就锁住下一层，「墙是一层层长高的」。→ 方块化：角柱用竖直原木（`birch_log{axis:y}`），墙体用木板，
   外角另放一根横放原木（`{axis:z}`）做「出头」的搭接头，正好对应 `[0,4,-1]` 那一格。
2. **双坡/四坡屋顶 + 山墙**：山墙桁架本身也是水平原木销接。→ 取 `roofStyle="hip"`（四坡），gable 用浅色（`white_concrete`）
   表现北欧常见的浅色山墙/抹灰面。
3. **外廊与木栅栏**：北欧夏季屋常见前廊、木栏杆、门边挂牌。→ `facade` 的 `z=-1` 层放 `birch_fence`（廊栏）与
   `birch_wall_sign`（门牌），`z=-2` 不放东西（保持轻）。
4. **装饰节制**：北欧木屋装饰少而实——门框、窗（百叶/格栅）、挂牌、门边小台阶。→ 窗用 `birch_trapdoor{half:top,open:true}`
   表达外开百叶，檐口用 `birch_stairs{half:top}`。

### 3.2 丛林 / 东南亚高脚屋（jungle）

真实形态：

1. **底层架空（stilts）**：马来/东南亚传统屋整栋架在柱上，抬离地面以防潮、防洪、防野兽，底层通风/储物/养畜。
   → 模板 y=0、1 两层只放 `jungle_log{axis:y}` 柱与地梁，**门开在 y=2**（架空层之上），入户靠外部木梯。
2. **外廊（veranda/serambi）**：架空层上方一圈外廊，带木栏杆，是主要活动面。→ `facade` 的 y=1 一圈 `jungle_fence` 栏杆，
   y=2 起是墙体。
3. **陡坡屋顶 + 出檐**：热带多雨，屋顶坡度大、出檐深。→ `roofStyle="hip"`、`eaves` 用石砖（重檐意象）、
   `gable` 用 `jungle_planks`（木板山墙）。
4. **装饰**：木雕栏杆、门楣、通风格栅。→ `jungle_trapdoor`（通风格栅/窗）、`jungle_stairs`（檐口/台阶）、
   `jungle_wall_sign`（门楣牌）。

### 3.3 为什么必须同时改调色板（Item 448 卡点）

`ArchigenxHouses#paletteState` 会把每格按结构角色**折算**到 `CityMaterial.Palette`：`log`→`post`、`wall`→`wall`、
`door`→`door`、`fence`→`fence`、`roof`→`roofStair`……也就是说**模板里写什么木种都会被洗掉**，最终颜色只由调色板决定。
所以「白桦林用白桦木」= `paletteForHouse("birch", tier)` 把 `wall/floorA/floorB/post/wallAccent/door/fence/roofStair/roofFull`
覆盖成白桦族；丛林同理。这是本 Item 与 448「材料和群系挂钩」的接缝，也是第 7 条视觉验收能成立的前提。

## 4. 两份新模板（已落盘）

| id | 尺寸 | roofStyle | 结构要点 | 木料族 |
| --- | --- | --- | --- | --- |
| `birch` | 4×5 | hip | 角柱 5 层白桦原木 + 横放搭接头；门 2 格；立面含百叶窗、檐口、门牌、廊栏 | 白桦（浅色）+ 石砖檐 |
| `jungle` | 5×6 | hip | y0–1 高脚柱/地梁、y1 外廊栏杆、y2–3 门（架空入户）、立面含通风格栅与檐口 | 丛林木（红棕）+ 石砖檐 |

两份都按现有模板的网格约定写（每角色 x∈[0,width-1]、y∈[0,height-1]、z∈[-2,0]），并已过本地 schema 自检
（11 必填键、四角色非空、五元组合法、坐标在网格内）。

## 5. 取舍与未确认项

- **roofStyle 只敢用 `hip`**：锁件模板 5 份全是 hip；`gable` 在 API 里存在（`BuildingTemplate.validRoofStyle`、jar 内有
  `GableRoof`），但没有锁件模板实测过。为保证 CI 不被「新风格装载失败」打红，本 PR 两份新模板都用 hip；
  想上 gable 需要单独一轮验证（未做）。
- **沙盒世界还没有 birch_forest/jungle**：`SandboxBiomeSources` 的 KEEP 只有 plains/forest/desert。本 PR **不动**它
  （避免撞 Item 446 的地形群系门禁），视觉验收用 `/fillbiome` 现造群系；正式游玩要看到群系木料，需后续把
  birch_forest/jungle 纳入沙盒群系（依赖项，已在此记录）。
- **未验证**：gable 风格装载、真实群系分布下城建位置是否常落在 birch/jungle（沙盒面积/群系生成未改）。

## 6. 门禁判据改动（不改不放宽已有判据）

`tools/check_archigenx_templates.py` 原来只有一条：`packaged_index == jar_index`（5 份逐一相等）。新增模板必然打破这条
等式，按任务第 5 条改判据：

| 判据 | 原 | 现 |
| --- | --- | --- |
| index 组成 | 打包 index 必须**恰好等于** jar index | 打包 index 必须**包含** jar 的全部 id 且**相对顺序不变**（把打包 id 过滤出 jar id 后逐位相等）；多出的 id 记为 extras；整体按字母序 |
| 逐字节 | 5 份全部与 jar 逐字节一致 | **不变**：jar 的 5 份仍逐字节一致（少一份/顺序乱/字节差都红） |
| extras | （无） | extras 必须**不在 jar 列表里**（证明确实是 worldbox 侧新增），且单独做 schema 校验（必填键、四角色、五元组、roofStyle）；**不**与 jar 比对（锁件里没有对应物） |
| 装载 | GameTest 逐份装载 | 不变；extras 同样必须能 `WorldboxTemplates.byId` 装载并真跑出块 |

即：**锁件口径一点没松**（少 id、顺序变、字节变仍旧红），新增部分走独立校验分支。GameTest
（`ArchigenxTemplatePackGameTest`）同步改成同一套判据，并新增群系映射断言（判据5）。

### 6.1 云端视觉门禁判据（`archigenx-biomes-gate.py`）

视觉门禁原计划要求「同城 facadeWidth >= 2 种」。落地时查实 `ArchigenxHouses.place` 恒用
`primaryFacadeWidth(templateId)`（= 模板自身宽度：birch=4、jungle=5），同城所有房屋的 facadeWidth
是**单一值**，物理上不可能出现 >=2 种（只有 `default` 模板带 `facadeVariants`）。按实际情况改判据：

| 判据 | 原 | 现 |
| --- | --- | --- |
| 同城样式随机区分 | 每城 facadeWidth >= 2 种 | 每城 distinct seed >= 2 **且** distinct 落块数 >= 2 |

理由：同城每栋的随机区分由 `houseSeed(tier, index)` 驱动（不同 index → 不同 seed → 不同生成几何），
不是 facadeWidth；`ArchigenxHouseGameTest` 已断言该语义。为让门禁能按城归属解析 seed 与落块数，
`ArchigenxHouses.place` 新增按城归属日志 `[archigenx] 城#{} 栋#{} 模板={} seed={} facadeWidth={} → {} 块`。
**未放宽**其他判据：模板=birch/jungle、落块 > 0、六图非黑 >= 0.35 / 色桶 >= 40、白桦城浅木占比 >
丛林城、丛林城红棕木占比 > 白桦城，全部保留。

## 7. 引用来源

- Scandinavian log cabin design principles（芬兰原木屋工业协会材料）/ corner joints：<https://www.scandinavianlogcabins.co.uk/design-principles>
- 北欧传统角部搭接与水平原木层叠：<https://www.skandinavisktommerhus.no/uploads/2023/08/skandinavisk-t%C3%B8mmerhus-eng.pdf>
- 斯堪的纳维亚/波罗的海原木建筑（银白桦与挪威云杉用材）：<https://www.woodlandheritage.org/library-archive/2018/4/19/log-building-in-scandinavia-and-the-baltic-states>
- 原木屋山墙桁架为水平原木销接（JAAH 2011, Ekblom）：<https://journals.uu.se/jaah/article/download/129/116>
- 东南亚干栏/高脚屋的防潮、防兽、通风与架空做法：<https://www.koreascience.kr/article/CFKO200935738821734.page?lang=en>
- 马来 kampung house 架空、外廊与外梯（ICOMOS APT Malaysia 专著）：<https://publ.icomos.org/publicomos/jlbSai?base=technica&file=1895.pdf&html=Bur&path=APR+21_CIAV+MALAYSIA+MONOGRAPH+1.pdf>
- 传统马来住居的「台基 + 木构」形态（TU Wien 比较研究）：<https://repositum.tuwien.at/bitstream/20.500.12708/8831/2/Zain%20Zairin%20-%202012%20-%20The%20anatomy%20of%20traditional%20dwellings%20comparative%20study...pdf>
- 东南亚高脚屋综述（Thai PBS World）：<https://www.thaipbsworld.com/culture/rooms-with-a-view:-southeast-asia%E2%80%99s-traditional-stilt-houses>
