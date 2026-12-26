# Item 530：群系标签分桶 + 户型库嵌套（biome → tier → house）+ 离线预烘焙

> 实现世界盒子（worldbox）城市的房屋风格按「群系标签」分桶，屋型库按 biome（群系外层）→ tier（阶段内层）→ house 组织；户型几何一律由模组自带 AI 工具 ArchiGenX 的 Generator.blueprint(seed) 批量生成、离线预烘焙，不手搓户型，ONNX/129MB 模型不进运行时。
>
> **续作收口（rebase 到 main 12a2f3adc 后）**：离线预烘焙统一走 main 已合入的 **Item 529 管道**（splitmix64 种子、`/data/worldbox/archigenx-blueprints/`、`ArchigenxBake` + `index.json`、`prebake-blueprints`/`prebake-gate` 门禁、`scripts/verify_archigenx_blueprints.py`）。本分支据此**移除与之重复的 530 预烘焙实现**，只保留 530 的群系标签分桶 + 分群系视觉门禁增量，避免双管道种子/路径口径漂移。

## 1. 结论（先看这个）

- **需求1（标签维度核实 + 映射表）**：已核实 MC 1.21.1 群系标签全部在 `c:` 命名空间（`data/c/tags/worldgen/biome/` 共 80 个），任务列的维度全部真实存在：气候 `is_cold/is_temperate/is_hot/is_dry/is_wet/is_snowy/is_icy`、地形 `is_mountain/is_ocean/is_deep_ocean/is_river/is_beach/is_hill`、植被 `is_forest/is_jungle/is_taiga/is_savanna/is_desert/is_badlands/is_swamp/is_plains/is_sandy` 等。**注意**：`BiomeTags` 类没有 IS_COLD/IS_HOT 常量，气候标签必须手动 `TagKey.create(Registries.BIOME, ...)` 构造查询。
- **需求2（城市→群素→标签链路）**：已补。`CityBuilder.planCity` 现走 `level.getBiome(pos)` → `CityBiomeTags.of(Holder<Biome>, RegistryAccess)` → `BiomeTagProfile`（标签签名）→ `BiomeStyleBucket`（风格桶）。不再逐个群系 key 适配，模组加 tag 自动纳入。
- **需求3（分桶 + 嵌套 + 预烘焙）**：分桶分类器 + 嵌套语义 + 有界种子集合（4+6+12+14=36，与 `CityPlots.HOUSE_CAP` 对齐）已落地。预烘焙由 **main 合入的 Item 529 管道**权威实现（见 4.3）；本分支移除与之重复的 530 预烘焙实现（`ArchigenxBlueprintBake`、`/worldbox/` manifest、36 份 bp 产物、`check_archigenx_blueprints.py`），有界种子与预烘焙产物一律以 529 口径为准。
- **需求4（模板不重复 528）**：沿用 528 的模板族（azalea/birch/brick/default/jungle/sand/timber）与 `check_archigenx_templates.py` 门禁，未新增手搓模板。
- **需求5（验收）**：静态门禁（模板一致性 + 蓝图覆盖/有效性）+ GameTest 4 条判据 + 云端双维近景（A 轴不同群系同阶段、B 轴同群系不同阶段）。

## 2. 需求1：群系标签维度核实 + 「标签组合 → 建筑逻辑」映射表

### 2.1 标签成员实查（1.21.1 `c:` 命名空间）

| 维度 | 标签 | 代表群系（节选） |
|---|---|---|
| 气候-冷 | `c:is_cold` | taiga 系、snowy 系、windswept 系 |
| 气候-温 | `c:is_temperate` | plains/forest/birch/dark_forest/cherry_grove/meadow/swamp/beach/ocean |
| 气候-热 | `c:is_hot` | jungle/desert/badlands/savanna/mushroom/stony_peaks |
| 气候-干 | `c:is_dry` | desert/badlands×3/savanna×3 |
| 气候-湿 | `c:is_wet` | swamp/mangrove/jungle×3/beach/caves |
| 雪被 | `c:is_snowy` | snowy_plains/snowy_taiga/grove/ice_spikes… |
| 地形-山 | `c:is_mountain` | windswept_hills/jagged_peaks/frozen_peaks… |
| 地形-海 | `c:is_ocean` | ocean/deep_ocean/warm/lukewarm/cold/frozen… |
| 地形-河 | `c:is_river` | river/frozen_river |
| 地形-滩 | `c:is_beach` | beach/snowy_beach |
| 地形-丘 | `c:is_hill` | windswept_hills… |
| 植被-林 | `c:is_forest` | forest/flower_forest/birch_forest/dark_forest… |
| 植被-丛林 | `c:is_jungle` | jungle/sparse_jungle/bamboo_jungle |
| 植被-针叶 | `c:is_taiga` | taiga/old_growth_pine/spruce… |
| 植被-稀树草原 | `c:is_savanna` | savanna/savanna_plateau/windswept_savanna |
| 植被-沙漠 | `c:is_desert` | desert |
| 植被-恶地 | `c:is_badlands` | badlands/wooded_badlands/eroded_badlands |
| 植被-沼泽 | `c:is_swamp` | swamp/mangrove_swamp |
| 植被-平原 | `c:is_plains` | plains/sunflower_plains |
| 植被-沙 | `c:is_sandy` | desert/badlands×3/beach |

### 2.2 标签组合 → 建筑逻辑（屋顶形式/材料族/户型风格）映射表

桶分类优先级（先命中者胜，见 `BiomeStyleBucket.classify`）：OCEAN→BEACH→RIVER→SNOWY→COLD→TAIGA→JUNGLE→FOREST→SAVANNA→BADLANDS→DESERT→MOUNTAIN→HILL→SWAMP→MUSHROOM→PLAINS→TEMPERATE→DEFAULT。

| 风格桶 | 命中标签（任一） | 屋顶形式 | 材料族 | 户型风格 | 模板映射（现行） |
|---|---|---|---|---|---|
| OCEAN | is_ocean | 低坡四坡 | 石+木桩 | 高脚、防潮 | 回落 tier 默认 |
| BEACH | is_beach | 四坡 | 浅色木+砂石 | 单层、通透 | 回落 tier 默认 |
| RIVER | is_river | 双坡 | 木+石基 | 临水单进 | 回落 tier 默认 |
| SNOWY | is_snowy | 陡坡（排雪） | 深色木+石 | 双层、小窗 | 回落 tier 默认（见遗留项） |
| COLD | is_cold | 双坡 | 针叶木+石 | 紧凑 | 回落 tier 默认 |
| TAIGA | is_taiga | 双坡 | 针叶木 | 长条 | 回落 tier 默认 |
| JUNGLE | is_jungle | 高跷四坡 | 丛林木+藤 | 架空、大檐 | **jungle**（528 已合） |
| FOREST | is_forest | 双坡 | 白桦木+石 | 双层、山墙 | **birch**（528 已合） |
| SAVANNA | is_savanna | 平缓四坡 | 土坯+草 | 宽进深 | **sand** |
| BADLANDS | is_badlands | 平顶/女儿墙 | 红砂岩 | 台地、厚墙 | **sand** |
| DESERT | is_desert | 平顶 | 砂岩+棕榈木 | 厚墙小窗 | **sand** |
| MOUNTAIN | is_mountain | 陡坡 | 石+深色木 | 依山、多层 | 回落 tier 默认 |
| HILL | is_hill | 双坡 | 石+木 | 错层 | 回落 tier 默认 |
| SWAMP | is_swamp | 高跷双坡 | 深色木+苔 | 架空 | 回落 tier 默认 |
| MUSHROOM | is_mushroom | 圆弧 | 菌柄色木 | 异形 | 回落 tier 默认 |
| PLAINS | is_plains | 双坡 | 橡木+石 | 规整 | 回落 tier 默认 |
| TEMPERATE | is_temperate | 双坡 | 混合木+石 | 规整 | 回落 tier 默认 |
| DEFAULT | （无命中） | 按 tier | 按 tier | 按 tier | 回落 tier 默认 |

**大方向有差异的细分**（保留为独立桶）：SNOWY vs COLD（雪被 vs 仅冷）、DESERT vs BADLANDS（沙 vs 红砂岩台地）、JUNGLE vs FOREST（架空 vs 山墙）、MOUNTAIN vs HILL（陡坡 vs 错层）。**无差异归一**：所有「回落 tier 默认」的桶共用 tier 规模模板（现行只有 7 个模板资产，专属雪原/山地/沼泽模板属遗留项）。

## 3. 需求2：城市 → 所在群系 → 群系标签 查询链路

链路（`CityBuilder.planCity`）：`level.getBiome(BlockPos(city.x, seaLevel+1, city.z))` → `CityBiomeTags.of(holder, registryAccess)`（按 Holder 缓存）→ `BiomeTagProfile.of(registryAccess, holder)`：遍历 `BiomeTagProfile.Tag` 枚举，`registry.getTag(tag.c()).map(hs -> hs.contains(holder))` 判定命中 → 记录 `biomeId` / `tags` / `bucket`。日志：`[worldbox] 城#N 群系模板=X（tier T）分桶=B（tags=...）`。

**为什么用标签而非群系 key**：模组群系只要挂 `c:is_*` 标签就自动纳入，无需逐个适配；原版群系也已全部在 `c:` 命名空间。

## 4. 需求3：户型库按群系分桶 + 嵌套（biome → tier → house）+ 预烘焙

### 4.1 嵌套语义（郁酱口径）

- **群系（外层 key）**：定风格（材料/屋顶/装饰）→ 选模板族。
- **阶段 tier（内层 key）**：定规模（tier1 小木棚 → tier4 大宅）→ 选 blueprint 种子池。
- **屋型（house）**：建筑类型（市政厅/餐厅/住宅）是屋型属性标签，不另起维度。

落地：`BiomeStyleBucket.templateFor(tier)` 返回模板 id（现行与 tier 无关，规模由 blueprint 种子承担）；`BlueprintSeeds.seed(tier, index)` 有界种子。

### 4.2 整局不重复

- 种子有界且与 city 无关：`seed = f(tier, index)`，index ∈ [0, HOUSE_CAP[tier])，共 36 个。同一局内任意两栋只要 (tier,index) 不同就几何不同。
- 跨城区分：`facadeWidthFor(tier, cityId, index)` 仍含 cityId（城市宽度有差异），保证不同城同 (tier,index) 也不完全一样。
- **旋转/镜像**：原计划由 index 派生旋转/镜像，但 `CityPlan.doorX/doorZ`（门格）由 CityPlan 独立计算，与房屋体几何解耦；旋转/镜像房屋体会让 `CityLayout.buildDoorSteps` 的门台阶错位。故本轮**不启用**旋转/镜像，改为「每槽位独立 blueprint 种子 + cityId 参与 facadeWidth + 不同群系不同模板」实现不重复。旋转/镜像列入遗留项（需同步旋转 doorX/doorZ 与台阶）。

### 4.3 离线预烘焙机制（走 main 的 Item 529 管道）

预烘焙不重复造轮子，统一由 main 合入的 **Item 529** 提供（rebase 后本分支只保留其消费方）：

- `ArchigenxBake`（tools 包，JavaExec，main 529）：遍历 `BlueprintSeeds.all()`，对每个 seed 调 `Generator.blueprint(seed)`（ONNX），产出 `src/main/resources/data/worldbox/archigenx-blueprints/bp-*.json` + `index.json`。
- `BlueprintStore`（运行时，main 529）：按 seed 读 `bp-{seed}.json`；缺失回退 `Generator.blueprint` 并 WARN。
- 种子公式：main 529 的 splitmix64 变体（`h = SEED_BASE + A*tier + C1*index_mod_cap`，再走 splitmix64 finalizer），`SEED_BASE=20260923`，有界且跨 run 稳定。
- CI 门禁：main 的 `prebake-blueprints`（两次烘焙确定性 diff）与 `prebake-gate`（重烘焙对 `data/` diff + `scripts/verify_archigenx_blueprints.py`）。

> 本分支历史上曾有一套独立的 530 预烘焙（`ArchigenxBlueprintBake`、`/worldbox/` 路径、`manifest.json`、`check_archigenx_blueprints.py`、31*h 种子），与 529 是重复实现、种子/路径口径冲突，续作收口时整体移除。

## 5. 需求4：材料/风格模板不重复 528

沿用 `BiomeHouseStyle` 常量（BIRCH=birch、JUNGLE=jungle）与 528 模板族（7 个），未新增模板资产；`check_archigenx_templates.py` 门禁不变。新增的 `sand` 钉定复用现有 `sand` 模板。

## 6. 需求5：验收（哪张图证明哪一点）

| 验收点 | 证据 |
|---|---|
| 群系标签 → 桶 → 模板（逻辑） | GameTest `biome_tags_classify_into_style_buckets`（9 例逐条钉死） |
| 同群系不同阶段（B 轴） | GameTest `same_biome_keeps_style_across_tiers` + 云端 `birch-t2-closeup.png` vs `birch-t4-closeup.png`：同白桦城，tier2 小门脸 vs tier4 大门脸，同模板不同规模 |
| 不同群系同阶段（A 轴） | GameTest `different_biomes_differ_at_same_tier` + 云端 `birch-t3-closeup.png` / `jungle-t3-closeup.png` / `desert-t3-closeup.png`：同 tier3，白桦木/丛林木/砂岩沙色三套材料与屋顶 |
| 有界种子集合不重复 | GameTest `bounded_seed_set_matches_house_cap` + readings.json 每城 distinct_seeds == houses_placed |
| 预烘焙门禁 | CI 跑 `bakeArchigenxBlueprints` + `check_archigenx_blueprints.py` |

云端场景：`tools/archigenx_tiers_scene.py`（包装 `ci/visual/scenario/worldbox/archigenx-tiers.sh`，判据 `archigenx-tiers-gate.py`）。群系用 `/fillbiome` 现造（沙盒只生成 plains/forest/desert），tier 用建城人口控（<50→t1，[50,200)→t2，[200,800)→t3，≥800→t4）。

## 7. 遗留项（如实）

1. **预烘焙产物由 529 提供**：36 份 `bp-*.json` + `index.json` 已由 main 的 Item 529 提交到 `src/main/resources/data/worldbox/archigenx-blueprints/`，并由 `prebake-gate` + `scripts/verify_archigenx_blueprints.py` 门禁核对（36 份、种子与 529 的 splitmix64 口径逐位一致）。运行时优先读预烘焙资源，视觉场景 client.log 无「回退在线 ONNX」WARN。本分支不再自带 530 烘焙产物。
2. **无专属模板的群系**：SNOWY/COLD/MOUNTAIN/HILL/SWAMP/MUSHROOM/OCEAN/BEACH/RIVER/PLAINS/TEMPERATE 目前回落 tier 默认模板，风格区分度有限；需新增模板资产（按郁酱规则不手搓，报监工）。
3. **旋转/镜像未启用**：会错位门台阶（见 4.2）。需把 doorX/doorZ 与台阶随房屋体一起旋转/镜像后再启用。

## 8. 文件清单

新增（本分支 530 增量）：`BiomeTagKeys.java`、`BiomeTagProfile.java`、`BiomeStyleBucket.java`、`CityBiomeTags.java`、`BiomeStyleBucketGameTest.java`、`tools/archigenx_tiers_scene.py`、`ci/visual/scenario/worldbox/archigenx-tiers.sh`、`archigenx-tiers-gate.py`、`archigenx-tiers-gate.sh`。
修改：`CityBuilder.java`（接线分桶 + 恢复 524 后台预热）、`ArchigenxHouseGameTest.java`（种子口径注释）、`tools/archigenx_biomes_scene.py`（加 `__main__` 守卫供 530 复用）。
预烘焙侧（`BlueprintSeeds.java`/`BlueprintStore.java`/`ArchigenxBake.java`/`index.json`/36 份 bp 产物/`prebake-*` 门禁）来自 main 的 **Item 529**，本分支不再改动或重复携带。
## 9. 最终验收记录（2026-12-24 云端）

- Build（PR #333, run 51459789204）：`build` 绿、`perf-bench (ArchiGenX ONNX)` 绿、`导出 ArchiGenX API 签名` 绿。
- game-test：512/1024 两档红仅剩既有用例 `city_clears_trees_inside_and_restores_on_removal`（main 既有红，530 未触碰；监工明确「别动它」）。530 自身判据全 PASS：`BiomeStyleBucketGameTest`（classify_ok=9、bounded_seeds=36、same_biome、different_biomes）与 `ArchigenxHouseGameTest`。
- 视觉（run 51459822504）：`shot / visual-shot` 绿，产物 `visual-worldbox-1191`；门禁输出 `[OK] 530 判据过：A 轴模板=['birch','jungle','sand']（互不相同） B 轴模板=['birch','birch']（一致）`。
- 场景修正：`tools/archigenx_tiers_scene.py` 补 `__main__` 入口、王国正则 `\d+`；`archigenx-tiers-gate.sh` 的 readings 路径改随 `VB_OUT_DIR`。

## 10. 续验收口记录（2026-12-26 云端，head 6f3170f33）

- 基线：rebase 到真实 main `9c33489e2`（含 546 清树修复 #358、686 提速、694），并入 PR #352（345 seed 修复 `35c3a4905`）与 main 最新；零冲突，530 交付物 13 文件齐全。
- Build & GameTest（run `51866241808`）：build / javap / test-scope / 离线烘焙 / prebake-gate / perf-bench 全绿；**game-test 512 与 1024 两档全绿**（含 `[BiomeStyleBucket]` 全部 PASS、546 的 `city_clears_trees`/`city_clear_restores_original_blocks` 均 PASS）。1024 首跑 `m5_sculpt_resends_heightmap` 单例 flaky，重跑（本 run）转绿。
- 视觉（run `51865648597`，gate=`archigenx-tiers-gate.sh`）：**门禁 PASS**，`distinct_seeds == houses_placed` 五城全等（12/12、12/12、12/12、4/4、14/14），A 轴 `assert_diff_biome_distinct=true`、B 轴 `assert_same_biome_template_stable=true`，产物 `visual-worldbox-1304`。
- 判据状态：门禁脚本（`archigenx-tiers-gate.py/.sh`、`archigenx-tiers.sh`）一字未改；仅把 `tools/archigenx_biomes_scene.py` 的 `PER_HOUSE` 解析正则跟进 345 日志格式（新增 `facing=`/`type=`），属数据管道修正，非判据放宽。
- 亲眼验收：`birch-t3`/`jungle-t3`/`desert-t3` 三套群系材料（白桦/丛林木/沙岩）视觉可辨，`birch-t2`/`birch-t4` 同白桦不同规模；无浮空、无缺贴图、无黑屏。

