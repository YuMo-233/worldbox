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
| 2 | timber |
| 3 | default |
| 4 | brick |
| 5 | azalea |

### 4.2 blockId → 调色板角色（`ArchigenxHouses.paletteState`）

几何照抄 ArchiGenX，材质归一到该 tier 的 `CityMaterial.Palette`（几何不变、材质归一）：

| 判据（按序） | 调色板角色 |
| --- | --- |
| `roof` 标记位为真 | `roofStair()` |
| blockId 含 `log` / `pillar` | `post()` |
| blockId 含 `leaf` | `roofFull()` |
| blockId 含 `door` | `door()` |
| blockId 含 `fence` | `fence()` |
| blockId 含 `trapdoor` / `bars` / `glass` / `pane` | `window()` |
| blockId 含 `stairs` / `slab` | `roofStair()` |
| blockId 含 `end_rod` / `lectern` | `light()` |
| 其余一律 | `wall()` |

### 4.3 新增/修改模板的门禁

1. 改打包模板或 index → `tools/check_archigenx_templates.py` 红（与锁件不一致）；
2. 锁件 jar 升版（独立工单）→ 重新复制模板 + 更新 NOTICE-archigenx.md 取证表；
3. 自定义模板（锁件里没有的 id）→ 允许，但必须过 `WorldboxTemplates.validate` 同款 schema，
   且 `ArchigenxTemplatePackGameTest` 要覆盖（真跑出块）。
