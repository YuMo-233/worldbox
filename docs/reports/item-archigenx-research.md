# 调研报告：worldbox 接入 ArchiGenX 房屋生成 + 地形优化

- 调研人：worker（调研员，只调研，未改任何产品代码、未开 PR）
- 日期：2026-12-19
- 任务来源：郁酱原话（2026-12-19）：用 ArchiGenX 房屋生成替代现实现，硬依赖；房屋好看、丰富、每栋不同；区域材料因地制宜；表层与原版地形兼容（沙盘高度不变，只取沙盘那撮方块）；群系尺度缩到 ~1/5；优化河流/交错湖泊。
- 背景引用：视频脚本称 ArchiGenX 1.7.0 可给每套模板选双坡/四坡屋顶、屋面/屋檐/山墙分别选材料、构件可选不限厚度饰面层。

## 结论速览

1. **ArchiGenX 可以做硬依赖，但有条件。** 它有 NeoForge 1.21.1 官方构建（与 worldbox 完全匹配），许可证 MIT（可与 worldbox 的 BSL 1.1 并存），且其生成引擎 `com.archigenx.gen.*` 是公开、未混淆的类，可编译期调用。条件是：它不发 Maven、无公开源码仓库，234 MB 的 jar（内含 ONNX Runtime 本地模型）必须自己带入依赖渠道，且 API 无文档，需要先用 javap 核对签名。
2. **当前房屋生成是 worldbox 自己的像素级摆方块**（CityBuilder + CityMaterial 材质族），接入点是「换掉房屋摆方块的渲染器」，不是重写城市规划。Item 372（PR #224）已合并，其 CityLayout/CityPlanner 只做布局与规模，不生成建筑外观，二者衔接点清晰。
3. **沙盘地形现在是「原版噪声 + 固定群系 + 极简地表」**：高度用自配三噪声，群系 `FixedBiomeSource(plains)`，雕刻器被整体跳过——这既是「没有群系、河流湖泊少」的根因，也是改造抓手。1.21.1 有现成的群系源 codec（multi_noise/checkerboard/fixed）和数据包参数表，群系缩到 1/5 不需要写世界预设。
4. **主要风险**：无源码导致无法改内部行为（补丁需联系作者或依赖反射）；jar 体积 234 MB 需走 CI 下载而非入库；本地 ONNX 推理是每栋房屋的冷启动成本；作者账号极新（注册 2 天），版本迭代与支持需锁版本+哈希。

---

## A. ArchiGenX 本体

### A1. 发布页、版本、MC 版本与加载器

- CurseForge 页面：https://www.curseforge.com/minecraft/mc-mods/archigenx （页面本体被 Cloudflare 拦，改经 cfwidget 镜像 API 取到全量数据）
- 镜像 API：https://api.cfwidget.com/minecraft/mc-mods/archigenx ，id=1874966，标题 ArchigenX，作者 `user_4zlbio74vtcdd4e5`，上传时间 2026-12-17。
- **1.7.0 全部 21 个发布文件里包含 worldbox 需要的构建**：
  - `archigenx-1.7.0-release-mc1.21.1-neoforge.jar`（file id 10380578，234,198,780 字节，https://www.curseforge.com/minecraft/mc-mods/archigenx/files/10380578 ）；同版本另有 forge（10380418）与 fabric（10380235）构建。
  - 支持的 MC 版本：1.20.1 / 1.21.1 / 26.1 / 26.2 / 26.3，加载器覆盖 Fabric、Forge、NeoForge（来源：https://www.curseforge.com/minecraft/mc-mods/archigenx/relations/dependencies ）。
  - 1.21.1 要求 Java 21，与 worldbox（JDK 21，见 `gradle.properties`「固定使用 JDK 21」）一致。
- 无公开源码仓库：GitHub 仓库搜索 `archigenx` 返回 `total_count: 0`（https://api.github.com/search/repositories?q=archigenx ，2026-12-19 实测）。**没有 GitHub 页面，作者未开源。**
- 结论：**加载器与 MC 版本完全对得上**（NeoForge 1.21.1 有官方构建），不存在「只支持 Fabric」的问题；缺的是源码与 Maven 分发。

### A2. 许可证

- **MIT**。证据：下载 1.21.1 neoforge jar 实测，jar 内 `META-INF/neoforge.mods.toml` 第 3 行为 `license="MIT"`（文件：`D:/tmp/archigenx-1.21.1-neoforge.jar -> META-INF/neoforge.mods.toml`，解压核对件 `D:/tmp/axx/`）。
- 兼容性：MIT 允许编译期依赖与再分发，作为独立 jar 随 worldbox 发行不冲突。worldbox 自身是 Business Source License 1.1（`D:/app/小游戏mod/LICENSE` 首行），BSL 管的是 worldbox 自身的源码衍生，MIT 的第三方 jar 是独立作品，二者并存无许可冲突。
- 注意：CurseForge 上架方是匿名新账号，如需长期稳定引用，建议在引入时留存该 jar 的下载 URL + SHA-256 作为取证，并保留 MIT 原文（jar 内未附带 LICENSE 文本文件，仅 mods.toml 声明，建议向作者索取书面确认或存档页面）。

### A3. 可编程 API（能否在代码里调用生成，而非手动放结构）

- **能，且引擎类全部为 public、未混淆。** 实测 jar 包结构：生成引擎集中在 `com/archigenx/gen/`（56 个类），另有 `com/archigenx/server/`（PreviewManager、LibraryService、Activity）、`com/archigenx/net/`（PreviewPayload/LockPayload/RerollPayload/TemplatePayload 等网络包）、`com/archigenx/coldstart/`、`com/archigenx/platform/`；`ai/onnxruntime/` 内捆绑 ONNX Runtime（含各平台 native，这是 234 MB 体积的主因）。
- 逐类解析 class 头 access_flags（0x0001 位）核验，以下均为 **PUBLIC**：`Generator`、`Generator$Params/Plan/Result/Build`、`Assembly`、`BuildingTemplate(+Cell/SavedFile)`、`TemplateLibrary`、`TemplateFiles`、`ComponentData`、`FacadeLayout/FacadePlacement`、`Foundation`、`GableRoof`、`Roof(+Piece/RoofBlock)`、`SurfaceLayers(+Layers)`、`Interior`、`RoomOps`、`ThinRooms`、`Voxelizer`、`CaptureRules`、`PreviewAnchor`、`PlanRotation`、`RoomFaces`、`TemplateConnections`（核对脚本与产物见 `D:/tmp/cls/`、`D:/tmp/axx/`）。
- 关键 API 形态（从字节码字符串提取，签名需用 javap 在云端工作流复核，本机不起 JVM）：
  - `Generator$Params` 是 record，字段含 `facadeWidth`、`seed`（另有模板引用相关字段）——**生成可参数化：指定朝向宽度与种子，得到不同户型**（每栋不一样可用不同 seed 实现）。
  - `Generator` 中出现 `generate / plan / blueprint / place / build / previewState / ServerLevel / blockId / run`；`Generator$Build` 与 `Assembly` 含 `place/placed/cells/blocks/run`——存在**服务器侧直接生成并落块**的路径（不只是客户端预览）。
  - 模板是 **JSON 数据驱动**：jar 内 `data/archigenx/templates/{default,azalea,brick,sand,timber}.json` + `template-index.json`。模板 schema 含 `width/height/roof/eaves/gable/roofStyle/floor/ceiling/parts{pillar,wall,door,window}`，parts 为逐格 `[x,y,z,block,states]` 数组（实测 `azalea.json` 头部，`D:/tmp/` 解压件）。**材料/风格/颜色是模板数据参数，运行时可用 `TemplateLibrary`/`TemplateFiles` 加载自定义模板集，可按区域指定不同模板+材料集，实现「因地制宜」。**
  - `net` 包说明模板库/预览在客户端-服务器间同步（LibraryService 服务端管理模板库），硬依赖引入后该机制可复用。
- **没有 Maven/库形态**：Modrinth API `query=archigenx`/`archigen` 均 0 结果；GitHub 无仓库；CurseForge 只发运行 jar。所以「当库用」只能：把 jar 放进 `libs/` + flatDir/mavenLocal 或 CI 下载脚本（见方案 P0），不能写 `implementation 'com.archigenx:xxx'`。
- 硬依赖含义确认：jar 的 `neoforge.mods.toml` 声明 `modLoader=javafml`、`modId=archigenx`，依赖仅 minecraft 1.21.1 + neoforge，**无额外第三方依赖**（Fabric 才需要 Fabric API）。worldbox 可在自身 `neoforge.mods.toml` 声明 `archigenx` 为 required 依赖，实现「硬依赖」语义；同时代码里 import `com.archigenx.gen.*` 编译期调用。

### A4. 1.7.0 屋顶/材料/饰面层功能原文佐证

- CurseForge 描述原文（cfwidget API 返回的 description，与页面一致）：「**Gable and hip roofs.** Hover over a template's roof slot to choose its shape and set separate materials for the roof, trim and gable walls. Existing templates keep their hip roofs.」——即双坡（gable）/四坡（hip）屋顶，屋面、屋檐（trim）、山墙（gable）各自独立选材料。
- 同段：「**Clearer front selection.** Move the mouse slightly to highlight the front of a component. Stop there to keep the bare structure, or drag farther to capture **up to five layers of exterior detail**.」——即构件可选不限厚度/多层饰面层。
- 模板 JSON 实测佐证：`azalea.json` 中 `"roof": "mangrove", "eaves": "stone_brick", "gable": "white_concrete", "roofStyle": "hip"`，与描述一一对应。郁酱引用的脚本功能描述与 1.7.0 实际发布相符。
- 另注意：生成依赖**本地 ONNX 模型离线推理户型**（描述：「A local AI model generates single-story floor plans… Generation works offline and needs no API key」），这是运行时成本，见风险 R3。

---

## B. worldbox 现状（主检出 `D:/app/小游戏mod`，只读）

### B1. 现在房屋/城市建筑是谁生成的；Item 372 衔接

- 城市建造执行器：`src/main/java/com/yumo233/worldbox/build/CityBuilder.java`（1100 行）。职责：每 tick 读模拟核心的城市，把目标布局与已铺方块做 diff，分帧铺/拆；硬上限 6000 格/tick + `tickBudgetMillis`（默认 8ms）时间预算；只动 `worldbox:sandbox` 维度；自带改动账本（CityBuildSavedData）可还原（类注释 L28-43、L60-69）。
- 纯几何内核：`build/CityPlots.java`（宅基地表、垫平平台、附属建筑、农田槽、施工排序）；`build/CityLayout.java`；`build/CityPlateOverlay.java`/`CityPlateRefresher.java`（城市地坪经 `SandboxHeightmapSender` 抬高）。
- **外观层：`build/CityMaterial.java`——每个 tier 一套 `Palette`（record，20 个 BlockState 字段：foundation/floor/wall/wallAccent/post/roofFull/roofStair/door/window/… 含宫殿字段）。** tier1 泥土茅草 → tier2 橡木 → tier3 石砖玻璃 → tier4 石砖+石英（类注释 L13-16）。布局代码只从 CityMaterial 取方块，「M4 换皮染色时集中改」——**这是接 ArchiGenX 最自然的替换点：把 Palette 取方块的调用换成 ArchiGenX 模板渲染，或让 Palette 仅保留区域级材料集，交给 ArchiGenX 生成。**
- Item 372「城市自适应规模规划」（PR #224，分支 `item372-wall-plan`）：**gh 实测状态已是 MERGED**（任务描述说「在飞」，以仓库为准）。改动：`plan/CityPlan.java`+`CityPlanner.java`（按城市规模规划生活区/农田/城墙随路网），`build/CityLayout.java`、`CityMaterial.java +14`、`CityPlots.java +2`，新增 `gametest/CityPlanGameTest.java`/`CityBuildGameTest.java` 与云端视觉门禁 `ci/visual/scenario/worldbox/city-plan-gate.py`。交付报告：`docs/reports/item-372-wall-farm-plan.md`（git show 读取，含验收读数：tier1 985/985、tier4 88752/88752 铺满，房屋显示率 ≥0.99，视觉 0 条失败）。
- **衔接结论**：PR #224 的规划层（CityPlanner→CityLayout→CityPlots）决定「在哪、多大、几栋」，**不决定房屋外观**（外观仍由 CityBuilder 按 CityMaterial Palette 摆方块）。接入 ArchiGenX 时只需在 CityPlots/CityLayout 产出「宅基地/建筑位」后，把该位的房屋渲染从 CityBuilder 的方块 diff 换成 ArchiGenX 模板生成，布局、规模、路网、城墙体系全部保留、不打架。区域差异（材料集）可按城市/群系在调用 ArchiGenX 前指定模板+材料参数，正好落在 CityMaterial 的 tier 语义上。

### B2. 沙盘地表现在怎么铺的；改成「原版风格表层」要动哪里

- 生成器：`worldgen/SandboxChunkGenerator.java`，**继承 `NoiseBasedChunkGenerator`**，地形算法「100% 是原版噪声」（类注释 L38-39），只做一件事：**棋盘外不出地形**（`fillFromNoise`/`buildSurface`/`applyBiomeDecoration` 对棋盘外区块直接跳过；`applyCarvers` 被整体跳过，注释明说沙盘不开洞穴）。
- 数据包配置：
  - `src/main/resources/data/worldbox/dimension/sandbox.json`：`biome_source = {type: minecraft:fixed, biome: minecraft:plains}`，`settings: worldbox:sandbox`。
  - `data/worldbox/worldgen/noise_settings/sandbox.json`：自配三噪声 `worldbox:sandbox_height_low/mid/detail`（xz_scale 1.0）合成 final_density；`sea_level 66`；`aquifers_enabled=false`、`ore_veins_enabled=false`；surface_rule 是极简序列（水下沙、水上 grass_block、下埋 dirt）；**无任何水/河/湖噪声，fluid_level_floodedness/spread 恒 0**。
  - 维度层 `dimension_type/sandbox.json`：坐标/高度 1:1，逻辑高度 256，效果为 overworld。
- 高度图链路：`far/SandboxHeightmapSender.java`——雕塑列（绝对高度）优先，城市地坪（ColumnPlate）在生成器高度上加减，顺序固定「先雕塑后城市」（L80-83、L427-430），有纯逻辑层 `HeightmapOverlay.resolveTop` 和 GameTest 锚定。
- **改成「原版风格表层」的动点**：不需要动高度链路。「表层与原版一个方块都不差」的关键是 `noise_settings.surface_rule` + 噪声/雕刻配置——把沙盘的 `noise_settings/sandbox.json` 换成原版地表规则（原版 overworld 的 material_rule/surface_rule 与流体规则），`fillFromNoise`/`buildSurface` 本就是原版实现，直接继承生效；若要保留沙盘自己的高度形状，只换「地表那一层」（surface_rule + 表面装饰）即可做到「高度不变、表层像原版」。**验收要按区块逐方块比对沙盘表层与同种子原版表层（GameTest/云端 GameTest 差异断言），这是唯一硬判据。**

### B3. 世界生成参数在哪配；NeoForge 1.21.1 现成抓手

- 配置点全部在数据包 JSON：`dimension/sandbox.json`（biome_source、generator、settings）+ `worldgen/noise_settings/sandbox.json` + 3 个 noise JSON。**`Config.java` 无任何群系/河流/湖泊配置项**（grep `biome|Biome` 零命中），现有参数都在代码里硬编码：`sandbox/SandboxLevels.java` `stem()`（L371-385）取 `worldbox:sandbox` 的 dimension_type 与 noise_settings，并用 `new FixedBiomeSource(plains)` 建生成器。
- **1.21.1 现成抓手**（数据包层，无需写世界预设）：
  - 群系源 codec：`minecraft:fixed` / `minecraft:checkerboard`（含 scale 0-62，默认 2）/ `minecraft:multi_noise`（`preset` 引用 `multi_noise_biome_source_parameter_list`，或 `biomes` 列表）/ `minecraft:the_end`。证据：https://jsprismarine.dev/research/data-driven-dimensions （对照 1.21.1 原版类）、https://datapack.wiki/wiki/worldgen/custom-worldgen 。参数表数据包路径：`data/<ns>/worldgen/multi_noise_biome_source_parameter_list/<name>.json`（内含 scale 等参数点，原版 overworld 参数表即此结构）。
  - **「群系尺寸缩到 ~1/5」的可行做法**：① 数据包：自定义一份 `multi_noise_biome_source_parameter_list`，scale 调到 0.2 量级（相对原版 1.0 缩小 5 倍），biome_source 指过去即可；② Java：写一个包装 `BiomeSource`（如 `ScaledBiomeSource`，x/z 乘 5 后委托原版 Overworld 风格 provider），在 `SandboxLevels.stem()` 替换 `FixedBiomeSource(plains)`。两种都不做世界预设，直接作用在沙盘维度。
  - 河流/湖泊：1.21.1 雕刻器（carver）走数据包声明（`minecraft:cave`、`minecraft:canyon`、`minecraft:water_lake` 等 configured carver 按空气/液体两阶段配置；沙盘现在 `applyCarvers` 直接跳过，是「河流湖泊少」的直接原因——不是没有水，是**连雕刻都没跑**）。优化手段：① 在 `SandboxChunkGenerator` 恢复调用 `super.applyCarvers` 并启用水面湖雕刻；② 或在 noise_settings 里给 `fluid_level_floodedness/spread` 接噪声（现在是常数 0），配合 surface_rule 生成交错水面。具体 carver codec 名以项目在云端编译时对照 1.21.1 mappings 为准（本机无 MC jar，未做字节码级核对）。
  - 其他：`NoiseGeneratorSettings` 的 `sea_level/aquifers_enabled/spawn_target` 均可数据包改；维度效果字段（ultrawarm 等）已在 `dimension_type/sandbox.json`。

---

## C. 结论与分阶段方案

### C1. ArchiGenX 能否做硬依赖

**结论：能，有条件。** 证据链：
1. 构建匹配：NeoForge 1.21.1 官方构建存在（A1，file id 10380578）。
2. 许可允许：MIT（A2），可作为编译期依赖与再分发，不与 BSL 1.1 冲突。
3. API 存在：`com.archigenx.gen.*` 全 public 未混淆，Params 含 seed/facadeWidth，有 server 侧 place/build 路径，模板 JSON 数据驱动（A3）。
4. 条件/缺口：无 Maven、无源码、无文档——jar 需自带（234 MB），签名需 javap 核对，未来行为变更只能跟版本或反射兜底。

### C2. 分阶段建议（每阶段验收）

约定：**编译/测试全部走 GitHub Actions（`.github/workflows/build.yml` 的 `build` + `game-test` 两个 job），本机不起 JVM；视觉走 `visual.yml` 云端 visual 门禁**（与现有 Item 372 的 city-plan-gate 同套机制）。

**P0 依赖与可行性验证（不接产品逻辑）**
- 内容：CI 脚本下载 `archigenx-1.7.0-release-mc1.21.1-neoforge.jar`（锁版本+SHA-256，放 mavenLocal 或 libs+flatDir），在 worldbox 加 compileOnly+runtime 依赖并在 `neoforge.mods.toml` 声明 required `archigenx`；云端工作流用 javap 导出 `com.archigenx.gen.*` 签名清单，写一份内部 API 备忘录；最小原型：GameTest 里用一个种子调 Generator 生成一栋房、断言落块。
- 验收：`build.yml` build+game-test 全绿；jar 哈希存档进报告；API 备忘录有每个关键类的完整签名。

**P1 沙盘地形层改造（群系 + 河流湖泊，先做地形再接房子）**
- 内容：沙盘 biome_source 从 `FixedBiomeSource(plains)` 换成 1/5 尺度的多噪声源（数据包参数表或 ScaledBiomeSource 包装，B3 方案）；`SandboxChunkGenerator` 恢复 carvers 并加水面湖雕刻 + 水噪声，优化河流/交错湖泊；如需「表层像原版」，替换 surface_rule/流体规则。
- 验收：`build.yml` game-test 通过（新增 GameTest：群系分布抽样断言——沙盘内群系种类数 ≥ 阈值、单群系半径 ~1/5 量级；河流/湖泊计数对比改前基线；若做表层兼容：同种子区块逐方块比对原版表层 0 差异）；`visual.yml` 跑一张俯瞰图门禁确认视觉无回归。

**P2 房屋生成接入（替换外观层）**
- 内容：CityPlots/CityLayout 产出建筑位后，房屋外观从 CityBuilder 的 Palette 摆方块改为调 ArchiGenX：按城市 tier/所在群系选模板与材料集（因地制宜），用随机/派生 seed 保证每栋不同；CityMaterial 的 Palette 降级为「区域材料参数」而非逐方块清单；保留 CityBuilder 的 diff 账本、分帧预算机制（生成结果仍以分帧方式落块）。
- 验收：`build.yml` build+game-test 全绿（新 GameTest：同 tier 两栋房布局不同、区域材料集生效）；`visual.yml` 门禁：俯瞰/近景截图，人工方块可识别、房屋显示率 ≥ 现有 0.99 基线、无整栋缺失；性能：铺方块预算不超时。

**P3 硬化与发布**
- 内容：硬依赖固化（版本锁、哈希、mods.toml required 声明）；模板库打包进 worldbox 资源或运行时加载；性能压测（ONNX 冷启动 + 批量生成时间）；文档（模板 schema 与材料集约定）。
- 验收：`build.yml` + `visual.yml` 全绿；发布物带 MIT 声明与取证链接；性能读数记录在报告。

### C3. 风险清单

- **R1 无源码、无文档（高）**：无 GitHub、无 Maven，任何内部行为改动都做不了。退路（**是退路，不是默认**）：运行时反射调用，或封装「ArchiGenX 适配层」接口，若上游不可用整体降级到现有 CityMaterial 实现；另可尝试联系作者获取授权/源码（作者为 CurseForge 匿名新账号，沟通路径不确定）。
- **R2 jar 体积 234 MB（中）**：ONNX Runtime + 本地模型打包所致。**不要提交 jar 进仓库**；CI 用带哈希校验的下载脚本，发布包按需随包分发，并保留 MIT 声明与取证。
- **R3 本地 ONNX 推理成本（中）**：每栋房生成要本地推理户型，冷启动与批量生成耗时未知。P0 必须实测单栋生成耗时，超预算则考虑缓存户型/预生成/降并发，或换用固定模板渲染模式。
- **R4 版本与作者风险（中）**：作者 2026-12-17 才上传首批文件（成员页显示注册 2 天），迭代快、支持不确定。锁版本+SHA-256，升级走独立验证。
- **R5 许可细节（低）**：MIT 由 mods.toml 声明，jar 内未附 LICENSE 文本；引入前向作者书面确认，并留存页面/下载取证。
- **R6 与现有机制冲突（低）**：ArchiGenX 自带「放置会替换现有方块」行为，与 worldbox 的雕塑/城市地坪优先级链（SandboxHeightmapSender：雕塑先答、城市后答）需约定：房屋落块只允许在城市地坪之上，不得越过雕塑列——在 P2 接入时用 CityBuilder 现有账本/地基逻辑约束。
- **R7 生态风险（低）**：该模组极新、无社区验证；视觉/结构质量需视觉门禁与 GameTest 双重把关后再替换默认实现。

## 附：证据索引

- CurseForge 主页/文件：https://www.curseforge.com/minecraft/mc-mods/archigenx 、…/files/10380578（1.21.1 neoforge，234,198,780 B）、…/relations/dependencies
- cfwidget 镜像（全量文件与描述）：https://api.cfwidget.com/minecraft/mc-mods/archigenx
- Modrinth 搜索 0 结果：https://api.modrinth.com/v2/search?query=archigenx
- GitHub 仓库搜索 0 结果：https://api.github.com/search/repositories?q=archigenx
- jar 实测件：`D:/tmp/archigenx-1.21.1-neoforge.jar`（下载自 forgecdn `mediafilez.forgecdn.net/files/10380/578/`，大小与 cfwidget 一致），元数据见 `D:/tmp/axx/`，类访问标志核对脚本与结果见 `D:/tmp/cls/`
- 1.21.1 群系源 codec：https://jsprismarine.dev/research/data-driven-dimensions 、https://datapack.wiki/wiki/worldgen/custom-worldgen
- worldbox：`D:/app/小游戏mod`（build/CityBuilder.java、CityMaterial.java、CityPlots.java、plan/CityPlanner.java；far/SandboxHeightmapSender.java；worldgen/SandboxChunkGenerator.java、WorldBoxWorldgen.java；sandbox/SandboxLevels.java L371-385；resources/data/worldbox/**；gradle.properties；.github/workflows/build.yml、visual.yml；docs/reports/item-372-wall-farm-plan.md 经 `git show item372-wall-plan:` 读取；PR #224 状态经 `gh pr view 224` 实测为 MERGED）
## P0 可行性验证结论（CI 实测，2026-12-19，PR #282）

依赖接线已完成：`build` 绿、`archigenx-api` job 产出完整 javap 备忘录。但 `game-test`（专用服务器）**起不来**——
这是硬性不可行结论，不是接线 bug，也不是版本号 / required 声明能绕开的。

### 现象

`runGameTestServer` 在 ModLauncher 构建 JPMS 模块层时直接抛错，服务器进程在加载任何模组前就退出：

    java.lang.module.ResolutionException: Modules archigenx and onnxruntime
        export package ai.onnxruntime.providers to module minecraft

### 根因

- ArchiGenX 的 fat jar 把 ONNX Runtime 直接打进了自己：`ai/onnxruntime/**` 共 77 个 class（含 `providers`），
  无 `module-info`、无嵌套 jar。作为 NeoForge 模组它就是一个自动模块 `archigenx`，会把 `ai.onnxruntime.*` 全部 export。
- yumoai 为语音识别（SenseVoice）单独依赖真的 `com.microsoft.onnxruntime:onnxruntime:1.22.0`
  （见 yumoai `build.gradle` 的 `asrLibs`），在服务器 classpath 上是独立模块 `onnxruntime`，同样 export `ai.onnxruntime.*`。
- 两个模块同时向 `minecraft` export 同一个包 → JPMS 模块解析失败。

### 结论

只要 worldbox 服务器上同时存在「yumoai（带 onnxruntime）」与「ArchiGenX（自带 onnxruntime）」，专用服务器就起不来。
这是包归属冲突，P0 判为**不可行**，需要产品级拍板才能继续（见派单回报里的选项）。
