# ArchiGenX 模板库：schema 与 worldbox 材料集约定

本文是 `src/main/resources/data/worldbox/archigenx-templates/`（打包模板库）的人读版事实来源。
机器侧事实来源：`tools/check_archigenx_templates.py`（静态门禁）与
`WorldboxTemplates.validate`（装载时校验）。三者不一致时，以锁件 jar 实测为准并改文档。

## 1. 来源与锁定

- 模板全部复制自锁件 jar `archigenx-1.7.0-release-mc1.21.1-neoforge.jar`（SHA-256 锁死，
  见 NOTICE-archigenx.md）的 `data/archigenx/templates/*.json`，**逐字节一致**。
- `template-index.json` 原样：`["azalea","brick","default","sand","timber"]`（字母序）。
- 尺寸实测：default 3×4、timber 4×5、brick 5×11、azalea 5×7、sand 4×7（宽×高，facade 宽度即模板 width）。

## 2. 顶层 schema（实测 5 份全齐的键）

| 键 | 类型 | 说明 |
| --- | --- | --- |
| `formatVersion` | int | 模板格式版本 |
| `name` | string | 模板名 |
| `translations` | object | 多语言名（可选，上游 default 有） |
| `order` | int | 上游内部排序（可选） |
| `width` | int ≥ 1 | facade 宽度（格） |
| `height` | int ≥ 1 | 高度（格） |
| `roof` / `eaves` / `gable` | string | 屋顶/檐口/山墙风格参数 |
| `roofStyle` | string | 必须是 `BuildingTemplate.validRoofStyle` 认可的合法值（实测全 hip） |
| `floor` / `ceiling` | string | 地板/天花方块 id |
| `parts` | object | 构件角色 → 格子数组（见 §3） |
| `assemblyRoles` / `facadeVariants` | object | 仅 default 有；**不要求** |

## 3. parts 与格子五元组

`parts` 四个角色（实测 5 份全齐）：`pillar`、`wall`、`door`、`facade`。
每个角色的值是非空数组，每格是五元组 `[x, y, z, blockId, states]`：

- `x` / `y` / `z`：int，模板局部坐标；
- `blockId`：string，非空，方块 id（如 `minecraft:oak_planks`）；
- `states`：object，方块状态表（可空对象）。

注意：上游研究文档里写的是 `parts{pillar,wall,door,window}`，实测键是 `facade` 不是 `window`——
以实测为准（docs/reports/item-archigenx-research.md 已记录）。

## 4. worldbox 侧约定

### 4.1 tier → 模板映射

`ArchigenxHouses.TEMPLATE_BY_TIER`（下标即 tier，0 占位）：

| tier | 模板 |
| --- | --- |
| 1 | timber |
| 2 | default |
| 3 | brick |
| 4 | azalea |

（下标 0 是占位；tier 会先夹到 1..4，所以实际只用到 1..4 四行。）

### 4.2 材质口径（Item 448 返工：原生材质，不再归一）

房屋体的几何与材质都照抄 ArchiGenX 原生输出：每格直接用 `Generator.previewState`
的 `BlockState`（砖石/原木/玻璃等模板自身材质），**不再**逐格折算回
`CityMaterial.Palette`——那套 paletteState 归一会把模板的材质语汇抹平，
交付图退化成「自己造的毛坯房」（郁酱 2026-12-22 否决 448 证据图的原因）。

`CityMaterial` 只做**区域材料参数**：地坪/地基/道路/围墙/王宫等平台方块仍走
该 tier 的调色板；tier 间的房屋差异由模板选择（§4.1）体现。

配套判据改动：
- `M5GameTest.m5_settle_founds_city`：宅基地以外的城地块仍必须落在 tier 调色板内；
  宅基地内的房屋格允许 ArchiGenX 原生材质。
- `ArchigenxHouses.place`：整栋按原生尺寸落在宅基地内（不再 ceilDiv 等比缩放），
  宅基地尺寸由 `CityPlots.HOUSE_MIN/HOUSE_MAX` 按原生足迹定。

实测原生足迹（`./gradlew archigenxBench` 的 BENCH bbox 行，32 种 seed × 5 模板）：
**9~18 宽 × 9~17 深 × 9~18 高**，与 `facadeWidth` 基本无关（facade 4/5 输出逐块相同；
facade 3 只有 default 模板提供）。故宅基地统一 `18×18`（`HOUSE_MIN = HOUSE_MAX = 18`），
`BUILD_RADIUS = {0,36,41,66,82}` 按 `HOUSE_CAP` 容量重算（用 ringCell/fit 算法离线模拟
5 种种子全部排满 6/8/20/32 槽，`CityPlotsTest` 断言排满，改半径必红重跑），
保证整栋 1:1 落房、零缩尺。

### 4.3 新增/修改模板的门禁

1. 改打包模板或 index → `tools/check_archigenx_templates.py` 红（与锁件不一致）；
2. 锁件 jar 升版（独立工单）→ 重新复制模板 + 更新 NOTICE-archigenx.md 取证表；
3. 自定义模板（锁件里没有的 id）→ 允许，但必须过 `WorldboxTemplates.validate` 同款 schema，
   且 `ArchigenxTemplatePackGameTest` 要覆盖（真跑出块）。
