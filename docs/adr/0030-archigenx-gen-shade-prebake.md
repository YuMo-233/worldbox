# ADR 0030：ArchiGenX gen 核心 shade 进 worldbox + 离线预烘焙（Item 529）

## 背景

Item 442 起，worldbox 房屋经 `com.archigenx.gen.Generator` 在运行期实时跑 ONNX 推理生成
户型（每栋约 4.4s，prewarm 时后台并行消化）。Item 529 调研（docs/reports/
item-529-archigenx-integration-feasibility.md）确认方案 A：把 gen 核心打进 worldbox 发布包，
并把户型离线预烘焙成资源，运行时零推理。

## 决策

1. **Shade，不 relocate**。build.gradle 的 `tasks.named('jar')` 从剥壳 jar
   （`libs/archigenx-*-stripped.jar`）只抽 `com/archigenx/gen/**` 打进发布 jar。
   - 不整包 jarJar：会带上原 mod 的 `META-INF/neoforge.mods.toml`，modId 重复直接起不来。
   - 不引 shadow 插件：与 MDG 2.0 的 jar 任务组合风险高。
   - **明确不重定位 FQN**：gen 包 56 类、0 处 FML 依赖、纯 Java，ASM 重写全部引用的收益
     不值当；客户端同时装原版 ArchiGenX 时的 FQN 撞包风险如实记录在
     `NOTICE-archigenx.md`，不做隐藏。

2. **离线预烘焙，运行时只读**。
   - `BlueprintSeeds` 由 (tier, index) 派生有界 seed（splitmix64，与调研报告一致），
     烘焙集合容量直接取 `CityPlots.HOUSE_CAP`（单一事实源；当前 tier1=4/tier2=6/
     tier3=12/tier4=14，共 36 个户型——**任务书「66（{6,8,20,32}）」是 Item 448 前的旧值，
     已被生产实测校准作废，见 CityPlots 注释**，如监工坚持 66 属改 CityPlots 的别项工作）。
   - `tools/ArchigenxBake.java`（`bakeArchigenxBlueprints` JavaExec，云端专用）逐户型
     `Generator.blueprint(seed)`，Gson 确定性序列化写 `bp-<seed>.json` + `index.json`
     清单（含 sha256/buildingType 标签，对齐 534 类型目录：AI 屋型一律 residential，
     市政/餐饮/生活类是分区层语义不进烘焙库）。
   - `BlueprintStore` 运行时按 seed 只读资源；缺失回退在线 ONNX（WARN，正常发行包不应走到）。
   - 确定性门禁：CI `prebake-blueprints` 跑两遍字节 diff；`prebake-gate` 重烘焙后与仓库
     内提交产物字节 diff + `scripts/verify_archigenx_blueprints.py` 清单校验。
   - 建筑类型（市政厅/餐厅/住宅）按 534 语义：不作为屋型库的产出维度，AI 引擎只按
     (tier,index) 产屋型；换皮/风格由 528 群系模板承担，规模由 tier 决定。

3. **seed 改回 (tier, index)，cityId 进运行时变体**。Item 448 的 seed 含 cityId 使
   预烘焙库无法按 (tier,index) 索引；cityId 改在 `place()` 里经
   `variantHash(cityId, index)` 派生确定性旋转/镜像（8 个二面体变体），实现整局不重复：
   同栋同城 replay 一致（GameTest 判据4）、同栋跨城不同（判据5）、变体落位仍在 18×18
   宅基地内（判据6）。

4. **删 mods.toml 的 archigenx 依赖**。专用服务器免前置；开发/GameTest 运行期经
   `localRuntime` 仍带剥壳 jar（`ArchigenxOnnxProbeGameTest` 需要），发行包零推理、
   零 onnxruntime。

## 后果

- 发行 jar 内含 `com/archigenx/gen/**`（MIT，许可声明见 NOTICE-archigenx.md）。
- 改 `HOUSE_CAP` 后必须重烘焙并过两道门禁，否则 `prebake-gate` 红。
- 新增 GameTest `ArchigenxPrebakeGameTest`：规模=sum(HOUSE_CAP)、36 个 seed 资源齐全、
  seed 有界、变体确定性与跨城区分、旋转落位不越界。
- 528 群系模板（default/timber/brick/azalea/sand/birch/jungle）在烘焙屋型上继续按
  biome→tier→house 嵌套生效；视觉新增 `archigenx-529` 场景（同群系不同阶段 +
  不同群系同阶段两组对比图）与门禁。

## 状态

已落地（2026-12），PR 待监工看图后合并。
