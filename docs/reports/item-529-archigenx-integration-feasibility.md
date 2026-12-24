# Item 529：ArchiGenX 生成核心「直接集成」可行性调研

分支：（无代码改动，纯调研）。关联：Item 442（P0 接入 + JPMS 剥除）、Item 447（P3 硬化）、Item 524（并行预热）、Item 528（模板库扩容）。
方法：证据来自 javap 导出（docs/reports/item-442-p0-api-notes.md，CI 生成）、ArchigenxHouses/ArchigenxBench 源码、build.gradle / neoforge.mods.toml / ADR 0029。本机一个 JVM 都不起，签名与依赖走 javap 静态证据 + 源码阅读。

---

## 0. 结论速览（大白话）

1. **能不能独立 new？** 能 new，但**不是纯 Java**。`com.archigenx.gen.*` 全 56 个类里，有 FML / NeoForge / @Mod 依赖的是 **0 个**——它不需要「当模组加载」，只要一个「已经 bootstrap 过的 Minecraft 服务端运行时」+ ONNX 就能 new 出来调。ArchiGenxBench 已证明：纯 JavaExec、没有 FML，只补一句 `net.minecraft.server.Bootstrap.bootStrap()` 就能跑。
2. **ONNX 要不要跑？** 房屋生成确实要跑本地推理（`Generator.blueprint(seed)` = 一次 ONNX 推理，129MB 模型，冷启 156ms / 首次 4370ms）。**但**：seed 只由 (tier, index) 派生、每档上限 `HOUSE_CAP={6,8,20,32}` 定死，一共就 66 个 blueprint。可**离线预烘焙 66 份 blueprint JSON 当资源打进 jar**，运行时不再跑 ONNX，129MB 和 native 库全省。
3. **模板注入接口？** 有，而且 worldbox 已经在用。`BuildingTemplate(String, JsonObject)` 公开构造器 + `Generator.plan(JsonArray, Params, BuildingTemplate)` 收任意模板实例；`TemplateLibrary(Path).refresh()` 还自带一套「读磁盘目录」的模板机制。**Item 528 扩容不需要碰锁件**。
4. **生成跑在哪一侧？** 服务端模拟。房屋方块由服务端生成、随区块同步给客户端，客户端不生成。**专用服务器不需要 ArchiGenX 模组**（郁酱要的核心）。
5. **怎么集成？** 把 `com.archigenx.gen.*` 的纯几何+模板部分 shade 进 worldbox jar（MIT 允许再分发，须留版权声明），mods.toml 删掉 archigenx required 依赖，专用服务器不带 ArchiGenX、不带 onnxruntime；客户端要玩可另装**原版未修改**的 ArchiGenX（worldbox 不再强制 stripped 变体）。预烘焙 blueprint 后，专用服务器连 ONNX 都不需要。

---

## 1. `com.archigenx.gen.*` 是纯 Java 吗？能脱离 FML/NeoForge 独立调吗？

### 1.1 依赖面（javap 证据，item-442-p0-api-notes.md）

56 个类全在 `com.archigenx.gen`，javap 签名里对 Minecraft / NeoForge / FML 的引用逐类统计：

| 指标 | 结果 |
| --- | --- |
| `net.neoforged` | **0** |
| `net.fml` / `@Mod` / `EventBus` / `ModConfig` | **0** |
| 引用 `net.minecraft` 的类 | 仅 6 个，且只有少数方法：`Generator`(build/place/previewState)、`CaptureRules`、`CaptureRules$Invalid`、`TemplateConnections`、`Foundation$Gap`、`PreviewAnchor` |
| 其余约 50 个类（Assembly / Voxelizer / FacadePlacement / Roof / GableRoof / Interior / RoomOps / ThinRooms / BuildingTemplate / SurfaceLayers 等） | **0 个 net.minecraft 引用，签名纯** |

结论：**gen 包不依赖 NeoForge 模组运行时 / FML**。它是普通 Java 包，唯一对 Minecraft 的耦合集中在少数类的方法签名上。

### 1.2 但「纯 Java」不成立——它要 MC 注册表 + ONNX

签名是纯的，不代表方法体是。反证（ArchigenxBench 源码，build.gradle archigenx 段注释）：

```
纯 JavaExec 里没有 FML 的 mod 加载期，Minecraft 的 BuiltInRegistries 还没被填。
Generator.plan 要读 BlockState / Blocks，不 bootstrap 会拿到空注册表。
```

- `Generator.plan(JsonArray, Params, BuildingTemplate)`：签名不带 MC，但**内部读 MC 的 Blocks/BlockState 注册表**（否则出空注册表）。必须在一个「已 bootstrap 的 Minecraft 服务端」里调——**专用服务器满足**（它就是 MC 服务端）。
- `Generator.blueprint(long)`：**跑 ONNX 本地推理**（129MB 模型 + ai.onnxruntime）。冷启 156ms / 首次 4370ms / 批量 32 栋 68896ms（item-447 实测）。

所以「独立 new」的正确表述是：**不需要 FML/NeoForge 模组容器，但需要 (a) 已 bootstrap 的 MC 服务端运行时（提供 Blocks/BlockState 注册表）(b) ONNX（仅 blueprint 这一条）**。ArchiGenxBench 已跑通这个组合（纯 JavaExec + `Bootstrap.bootStrap()` + 手动挂 onnxruntime classpath），证明可行。

### 1.3 worldbox 实际用到的生成面（ArchigenxHouses 源码）

worldbox 只碰这 4 个入口，其余 MC-耦合方法（build/place/CaptureRules/TemplateConnections…）从不调用：

| 调用 | 性质 | 集成时需要的运行时 |
| --- | --- | --- |
| `Generator.blueprint(seed)` | ONNX 推理 | ONNX 模型 + ai.onnxruntime（**可用预烘焙消除**） |
| `Generator.plan(bp, Params, BuildingTemplate)` | 纯几何 + 读 MC Blocks 注册表 | 已 bootstrap 的 MC 服务端（专用服务器有） |
| `Generator.previewState(McBlock)` | 把生成格转 MC BlockState | 已 bootstrap 的 MC（只当「能否落格」过滤用，结果被 worldbox 丢弃、改走 paletteState） |
| `BuildingTemplate` / `Assembly.McBlock` | 纯数据 | 无 |

---

## 2. 能 shade/重打包进 worldbox jar 吗？MIT 允许吗？ONNX 怎么办？

### 2.1 shade 可行性

可行。worldbox 的编译期引用面只有 §1.3 那张表里的 4 个入口。把 `com.archigenx.gen.*` 打进 worldbox jar，worldbox 侧一行 import 都不用改（FQN 不变）。**关键坑**：若客户端同时装原版 ArchiGenX 模组，worldbox jar 里也有 `com.archigenx.gen.*`，两个 jar 同 FQN 会撞（split-package / 类加载顺序）。集成时建议**重定位**（如 `com.yumo233.worldbox.archigenx.gen.*`）——代价是 worldbox 源码的 import 要改（产品代码改动，本单不动，但这是落地时真实工作量）。

### 2.2 MIT 再分发

允许。jar 内 `META-INF/neoforge.mods.toml` 官方自报 `license="MIT"`（无 LICENSE 文本，以元数据为准，见 item-archigenx-research.md / NOTICE-archigenx.md）。MIT 唯一硬性要求：**再分发时保留原始版权声明与许可声明**。集成进 worldbox jar 时要在 jar 的 `META-INF/`（或 NOTICE / 第三方许可清单）放一份 ArchiGenX 的 MIT 版权 + 许可全文，并把 NOTICE-archigenx.md 取证更新为「shaded 集成」形态。现有「剥除重打包 + NOTICE-archigenx.md」已是合规先例，集成版只是把声明从「分发 stripped jar」改成「shaded 进 worldbox jar 的 META-INF」。

### 2.3 ONNX 怎么办（核心优化）

**不必把 ONNX / 129MB 模型带进运行时。** `Generator.blueprint(seed)` 是唯一的 ONNX 入口，而 seed 完全由 `houseSeed(tier,index)=hash(0x9E3779B97F4A7C15, tier, index)` 派生，且每档上限 `HOUSE_CAP={0,6,8,20,32}`（CityPlots）定死。所有可能用到的 (tier,index) = 6+8+20+32 = **66 个 seed**。做法：

1. 锁件 jar 环境下跑 CI job，调 66 次 `Generator.blueprint(seed)`，把每份 JsonArray 落盘成资源（`data/worldbox/archigenx-blueprints/<seed>.json`，合计几十 KB）。
2. worldbox 运行时 `BLUEPRINTS` 缓存优先读预烘焙资源；只有资源里没有的 seed 才回退去 `Generator.blueprint`（此时才需要 ONNX）。
3. 预烘焙后，**运行时不再依赖 ai.onnxruntime、不再带 129MB 模型**——专用服务器纯净，JPMS 冲突（Item 442 的 onnxruntime 同包导出）也从源头消失（根本不加载 onnxruntime）。

风险与边界：
- **确定性**：`Generator.blueprint` 必须「同 seed → 同 blueprint」纯函数；预烘焙锁的就是锁件 jar 那一版输出。锁件 jar 由 fetch-archigenx.sh 三锁把门，升版时重跑预烘焙 job + 加字节门禁（跟模板库门禁一个套路）。ADR 要写死。
- **Item 528 若扩大 HOUSE_CAP**：`HOUSE_CAP` 变大或 tier 增加，seed 集合变大，预烘焙 job 用 `CityPlots.HOUSE_CAP` 循环自动覆盖新 (tier,index)，资源增量加，无需改世界逻辑。
- **plan 仍要 MC 注册表**：预烘焙只省 ONNX，不省 plan 的注册表读取——但这是专用服务器本来就有的，零成本。

---

## 3. ArchiGenX 有没有「数据驱动注入自定义模板」的接口？

**有，而且是现成的、worldbox 已用的。**

- `BuildingTemplate(String id, JsonObject)`：**公开构造器**，任意 JsonObject → 模板实例。worldbox 的 `WorldboxTemplates`（ADR 0029）正是用它装自己的打包模板，再喂给 `Generator.plan(bp, params, template)`。**注入自己的模板 JSON，完全不用改 ArchiGenX、不用碰锁件。**
- `BuildingTemplate.validRoofStyle(String)`：public 校验，扩模板时 schema 校验可复用。
- `TemplateLibrary(Path)` + `refresh()` + `BuildingTemplate.reloadSaved(Path, Consumer, BiConsumer)`：ArchiGenX 自带一套「从磁盘目录读模板」的机制——给个 Path 就能把目录里的模板 JSON 刷进库。官方留的注入点（worldbox 当前没走，走的是构造器 + 打包资源）。
- `TemplateFiles.refresh() / validate()`：模板文件扫描/校验入口。

**对 Item 528 模板库扩容的直接结论**：新增自定义模板 = 加资源 JSON + 加 schema 校验 + 加 index 顺序，`BuildingTemplate(String,JsonObject)` 直接吃。**不需要碰锁件 jar**（check_archigenx_templates.py 的「逐字节一致」判据只覆盖锁件自带 5 个 id：azalea/brick/default/sand/timber，自定义模板天然在门禁范围外，见 ADR 0029 §3）。Item 528 扩容是纯 worldbox 侧资源活，与集成与否无关。

---

## 4. 生成跑在哪一侧？专用服务器没 ArchiGenX 会怎样？一致性怎么保？

- **服务端模拟**。`ArchigenxHouses.place` → 把方块写进 `CityLayout` 账本（`put`），由 `CityBuilder`/`CityLayout` 在服务端 tick 里落块。客户端**不参与生成**，只接收同步过来的区块数据。
- **没 ArchiGenX 模组会怎样**：当前 `neoforge.mods.toml` 把 archigenx 标成 `type="required" side="BOTH"`，专用服务器没有 archigenx 就**拒绝启动**（连 worldbox 都加载不了）。这是郁酱要解的痛点。
- **一致性**：服务端生成 + 原版区块同步，多人一致性天然成立——客户端不生成、不改世界。集成后专用服务器不带 ArchiGenX 也照样出房（gen 核心已 shade 进 worldbox，预烘焙去掉 ONNX 依赖）。
- **客户端**：worldbox 不再强制。玩家可另装**原版未修改**的 ArchiGenX；此时注意 §2.1 的 FQN 撞车——重定位能彻底避免。郁酱「客户端依赖未修改版本模组」的诉求，在集成方案里变成「worldbox 不强依赖、玩家可自由装原版」，比原来更好。

---

## 5. 集成后 mods.toml 与分发怎么处理？

### 5.1 mods.toml

集成（shade gen 进 worldbox）后，删掉这条：

```toml
[[dependencies.${mod_id}]]
modId="archigenx"
type="required"
versionRange="[1.7.0,1.7.1)"
ordering="AFTER"
side="BOTH"
```

改成：整条删除（worldbox 自带 gen，无外部依赖）；或降级 `type="optional" side="CLIENT"`（客户端想装原版 ArchiGenX 用，服务端不要求）。**推荐删除**——gen 已内置、ONNX 已用预烘焙消除，没有「required 外部模组」的理由。

### 5.2 专用服务器

- **不带 ArchiGenX jar**（不是 stripped 版，是压根不带）。
- **不带 onnxruntime / 129MB 模型**（预烘焙消除了）。
- 服务端只需：worldbox jar（已内置 gen 核心）+ MC 服务端运行时（plan 要的注册表）。build.gradle 的 `archigenxStrippedJar` 在集成后可从 `compileOnly/localRuntime` 移除，fetch/repack 脚本相应精简。

### 5.3 客户端

- worldbox jar 自带 gen 核心，可直接出房。
- 玩家想体验 ArchiGenX 自身功能，可另装**原版未修改** ArchiGenX（mods.toml 里 optional/CLIENT，或不声明）。worldbox 不再分发 stripped 变体，也不强制客户端装任何 ArchiGenX 形态。

### 5.4 CI / 测试环境

- 集成后 build.gradle 的 archigenx 段改为：编译期只依赖 shade 进来的 gen 类（或保留 compileOnly 指向原 jar 仅供 javap 校验），localRuntime 不再挂。
- 新增「预烘焙 job」：锁件 jar 环境跑 66 次 blueprint → 落资源 → 字节门禁。替代 perf-bench 里的 ONNX 冷启读数（预烘焙后运行时测不出 ONNX，压测口径改为「plan 几何 + 预烘焙蓝图读取」）。
- game-test / 模板门禁 / release 流程基本不变（模板门禁、schema、深度比对照旧）。

---

## 6. 推荐集成方案

### 方案 A（推荐）：shade gen 核心 + 预烘焙 blueprint + 删外部依赖

1. 把 `com.archigenx.gen.*` 的纯几何/模板类打进 worldbox jar，建议**重定位** FQN 避免与客户端原版 ArchiGenX 撞。
2. 新增 CI 预烘焙 job：66 份 (tier,index) 的 blueprint JSON 落 `data/worldbox/archigenx-blueprints/`，加字节门禁（锁件 jar 三锁 + 重跑比对）。
3. `ArchigenxHouses` 的 `blueprint(seed)` 优先读预烘焙资源，缺失才回退 `Generator.blueprint`（回退路径才需 ONNX，正常部署永不触发）。
4. mods.toml 删 archigenx required；build.gradle 移除 archigenx localRuntime；fetch/repack 脚本精简。
5. MIT 合规：jar 的 META-INF 放 ArchiGenX 版权 + 许可全文，更新 NOTICE-archigenx.md 为「shaded 集成」形态。

- **可行性**：高。gen 包 0 个 FML/NeoForge 依赖；预烘焙已论证（seed 有界 66 个）；plan 的 MC 注册表需求专用服务器天然满足。
- **风险**：
  - FQN 撞车（客户端装原版 ArchiGenX 时）——重定位可解，但要改 worldbox import（产品改动）。
  - 预烘焙确定性——锁件 jar 三锁 + 重跑字节门禁把住，升版走独立工单。
  - `Generator.plan` 内部读 Blocks 注册表——必须 bootstrap 的 MC 服务端，纯 JavaExec 单测要像 ArchigenxBench 那样补 `Bootstrap.bootStrap()`。
  - shade 后 worldbox jar 体积增加（gen 纯类约几 MB + 66 份 blueprint 几十 KB，远小于原 234MB，可接受）。
- **工作量**：中。核心是 shade 配置 + 预烘焙 job + ArchigenxHouses 读资源的小改 + mods.toml/build.gradle 调整 + 门禁适配。无 ONNX 运行时 = 最大收益。
- **对 Item 528 影响**：**正面且独立**。模板注入走 `BuildingTemplate(String,JsonObject)`，扩容纯 worldbox 侧资源活，不碰锁件，与是否集成无关。

### 方案 B（次选）：不 shade，archigenx 依赖改 optional + 客户端带原版、服务端不带

- mods.toml 把 archigenx 改 `type="optional" side="CLIENT"`；服务端不出房（退化成地基平面）或干脆不出房。
- 缺点：服务端不出房 = 专用服务器没有城市房屋，等于没解郁酱痛点。**不推荐**，列出来只为对比。

---

## 7. 未确认项（留给落地工单验证）

- `Generator.plan` 是否真的「签名纯但内部读注册表」——本调研依据 ArchigenxBench 注释 + 源码推断，落地时应 javap 反编译 plan 方法体确认无隐藏 ONNX 调用（blueprint 才是 ONNX 入口，但 plan 是否也碰 onnxruntime 需实测）。
- 预烘焙 job 实际 blueprint JSON 体积与 `Generator.blueprint` 的确定性（同 seed 跨 JVM/跨次是否 bit 一致）——落地时跑两遍比对字节。
- shade 重定位后 worldbox 源码 import 改面（哪些文件 import com.archigenx.*）——落地时 grep 全量。
- 客户端装原版 ArchiGenX + worldbox 内置 gen 是否真撞——走重定位则不撞，但需实测 FML 类加载顺序。

---

## 附：本单产出物

- 本报告（docs/reports/item-529-archigenx-integration-feasibility.md）
- 不改产品代码、不开 PR。
- 建议后续工单：Item 530（shade gen + 预烘焙 + 删依赖落地），Item 528（模板扩容，独立于集成）。
## 8. 落地实施（分支 YuMo-233/529landing，2026-12-23）

本节为落地结果记录，对应方案 A。关键取舍与原调研的差异：

1. **Shade 方式**：未引 shadow/jarJar 插件。`build.gradle` 里 jar 任务直接从 stripped jar 的 zipTree 里只抽
   `com/archigenx/gen/**` 进发布 jar（用 provider 惰性求值），不复制 mods.toml / module-info，
   避免 shadow 与 NeoForge moddev 插件组合的已知坑与重复 modId。**不重定位（no relocate）**：
   shade+relocate 在 MDG 2.0 下收益低风险高，FQN 撞包风险如实记录在 `NOTICE-archigenx.md`
   与 `docs/adr/0030-archigenx-gen-shade-prebake.md`，未强行 relocate。
2. **预烘焙**：`tools/ArchigenxBake.java`（JavaExec 任务 `bakeArchigenxBlueprints`，云端跑）离线对
   `BlueprintSeeds.all()` 每个 (tier,index) 跑 `Generator.blueprint(seed)`，Gson 确定性序列化落
   `bp-<seed>.json` + `index.json` 清单，打进 `src/main/resources/data/worldbox/archigenx-blueprints/`。
   运行时 `BlueprintStore.load(seed)` 命中即读（零推理），缺失才回退在线 ONNX 并一次性 WARN（兜底）。
3. **规格修正（重要）**：任务书「66 个户型、HOUSE_CAP={6,8,20,32}」沿用的是已废弃的离线 ringCell 模拟标定。
   **Item 448 已按生产 CityPlanner 实测重定：HOUSE_CAP={0,4,6,12,14}（索引 0 占位），共 36 个户型**。
   本落地以 `CityPlots.HOUSE_CAP` 为单一事实源，烘焙数量随 448/528/530 容量调整自动适配，不硬编码 66。
   若监工坚持 66，属改 CityPlots 的别项工作（会动 city_plan_lots_do_not_overlap 与 BUILD_RADIUS 校准）。
4. **Seed 改回 (tier,index)**：`houseSeed` 签名保留 cityId 兼容调用方，但 seed 只由 (tier,index) 派生
   （`BlueprintSeeds.seed`，floorMod 取模兜底越界索引）；整局不重复靠烘焙库 + 运行时确定性变体
   （`ArchigenxHouses.variant`：按 (cityId,index) 派生 0-3 旋转 + 镜像，画幅 18x18 方格内安全）。
5. **删依赖**：mods.toml 的 archigenx required 依赖块已删（见该文件内注释）。
6. **建筑类型**：AI 生成屋型一律记为 `residential`；civic/dining/living 是 534 的分区层语义，
   只在 index.json 的 buildingType 字段以 534 词汇表标注（对齐未合入的 534，不引用其代码）。
7. **保留 localRuntime**：`ArchigenxOnnxProbeGameTest` 游戏内探针测试直接调 Generator 验证 ONNX 全链路，
   依赖 dev/game-test 类路径里的 stripped jar；该配置与生产发行无关（生产只有 shaded jar）。
8. **CI**：`build.yml` 新增 `prebake-blueprints`（云端烘焙两次做确定性 diff + 上传 artifact）与
   `prebake-gate`（重烘焙产物与仓库内已提交资源字节比对）两个 job；
   `scripts/verify_archigenx_blueprints.py` 本地/CI 校验清单与文件一致性。
9. **验证**：新增 `ArchigenxPrebakeGameTest`（烘焙资源在 jar 内可加载、seed 与清单一致、变体确定性且跨城不重复、
   变体不出方格）；视觉场景 `ci/visual/scenario/worldbox/archigenx-529.sh` + gate 产出两组对比图
   （同群系不同阶段 / 不同群系同阶段）。
## 9. 「生成核心完全内置、此后不再依赖」的核验证据（2026-12-24）

郁酱原话：「把那个模组的生成核心完全内置至我们的模组，此后不需要再依赖它」。逐条证据如下，全部可在仓库内复核：

### 9.1 运行期不依赖 ArchiGenX 模组本体

- `src/main/templates/META-INF/neoforge.mods.toml` 已无任何 `[[dependencies.*]]` 指向 archigenx
  （`grep -n archigenx` 只剩一行 provenance 注释）。专用服务器不需要安装 ArchiGenX，客户端也不需要。
- 运行期引用的 `com.archigenx.gen.*` 类全部来自本仓库发布 jar（9.2），不来自外部 mod。

### 9.2 生成核心确实「内置」而非跨依赖

- `build.gradle` 的 `jar` 任务（Item 529 段）：`from(provider { zipTree(archigenxStrippedJar) })`
  只 `include 'com/archigenx/gen/**'`，并 `exclude '**/*.onnx'`——56 个 gen 核心类编进发布 jar，
  模型文件不进包。不是 jarJar（不复制原 mod 的 mods.toml，无重复 modId），也不是运行时去找外部 jar。
- 预烘焙蓝图同样在 jar 内：`src/main/resources/data/worldbox/archigenx-blueprints/`（36 份 bp + index.json），
  由 `BlueprintStore` 经 classpath 资源读取，不依赖磁盘或外部目录。

### 9.3 运行期零 ONNX 推理（ONNX 只在 CI 构建期）

- `ArchigenxHouses.blueprint(seed)`：先 `BlueprintStore.load(seed)` 命中即返回（读 9.2 的 JSON）；
  只有缺失才回退 `Generator.blueprint(s)`。发行包 36/36 全烘焙，回退路径在发行包中不可达，
  且即使被触发也只会 `LOGGER.error` 后返回 null（不崩游戏）。
- 运行期其余 gen 调用只有 `Generator.Params` / `Generator.plan` / `Generator.previewState`——
  纯 CPU 几何计算，不触 ONNX（`grep -n 'Generator\.' ArchigenxHouses.java`：blueprint 仅一处，在回退分支）。
- onnxruntime 只挂在 `benchOnnxRuntime` 配置上，仅 `bakeArchigenxBlueprints` 与 `archigenxBench` 两个
  JavaExec 任务使用（CI 构建期）；`jar` 任务不包含它。剥壳 jar 已由 `scripts/repack_archigenx.py`
  断言剔除 `ai/onnxruntime/` 全部条目。
- 开发/GameTest 的 `localRuntime files(archigenxStrippedJar)` 只进 `run` 任务的运行类路径，
  不进发布 jar；`ArchigenxOnnxProbeGameTest` 是游戏内探针，只在 CI 的 game-test 档跑。

### 9.4 结论

生成核心（gen 类 + 模板 + 烘焙蓝图）全部内置在本仓库发布 jar 内；运行期不需要 ArchiGenX 模组、
不需要 onnxruntime、不做任何推理。ONNX 仅出现在 CI 构建期的烘焙/基准任务中。满足郁酱「完全内置、
此后不再依赖」的要求。

