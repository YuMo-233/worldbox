# worldbox 代码审查

基线：c78768ae00659e7652154e057465ccbb7a315198 2026-12-11 22:01:57 +0800
读取范围：src/main/java 全部 283 个文件 / 59398 行

## 一档：会真出错，或已埋雷

### [1] `sim` 与 7 个包互为上下游，是整个仓库唯一改不动的地方

- 位置：`sim/SimHost.java:12-21`（sim→advisor/far/game/sandbox/worldgen）、`sim/SimSyncService.java:13-17`（sim→game/god/net/sandbox）、`far/WorldBoxNetwork.java:16`（far→sim）、`god/DisasterService.java`（god→sim=19 次）、`net` 包 sim 依赖 20 次、`advisor` 包 sim 依赖 20 次
- 为什么是问题：`sim → sandbox=5 / sandbox → sim=5`、`sim → game=3 / game → sim=6`、`sim → net=2 / net → sim=20`、`sim → advisor=2 / advisor → sim=20`、`sim → god=1 / god → sim=19`、`sim → far=1 / far → sim=1`、`sim → worldgen=1`——七组双向边同时存在，`sim` 是全仓 17 个包的公共下游，任何一处想单独抽出来（比如把模拟核心做成独立模块、或给 `sim` 加单测替身）都必须先拆掉全部反向边。这不是"以后重构一下"的问题：它现在就让 `sim` 的每个公开方法都可能是别人的入口，改一个签名要全仓搜。
- 建议：先把 `sim` 对外暴露的接口收成一份显式契约（谁在反向调用它、调什么），再逐个把反向边换成事件或回调解耦；不要一次性动。 + 改动量 L

### [2] `advisor` 包同时住着服务端共用逻辑和唯一一个客户端类，而那个客户端类反向伸进 `client.ui`

- 位置：`advisor/AdvisorClient.java:19-21`（引 `client.ui.DiplomacyClientState` / `DiplomacyText` / `SimClientState`）、`advisor/AdvisorClient.java:38-39`（引 `net.minecraft.client.Minecraft` / `LocalPlayer`）、`sim/SimHost.java:12-13`（服务端从同包取 `AiActionService` / `PendingOrders`）、`advisor/AdvisorToolSync.java:23` 注释自证
- 为什么是问题：13 个文件里只有 `AdvisorClient.java` 是客户端专用（2 个 client 导入），另外 12 个是服务端也能用的纯逻辑；但包级的 `advisor → client.ui`（3 次）与 `client.ui → advisor`（3 次，`DiplomacyScreen.java:15-16`、`DiplomacyText.java:3`）构成双向环。`AdvisorToolSync.java:23` 已经写明「拆成独立类是因为 `AdvisorClient` 依赖 Minecraft 客户端类，单测源集里加载不了」——说明作者已被这个混放咬过一次，只能靠再拆一个类绕开，而不是把客户端类挪走。谁下次想在服务端复用 `advisor` 里的别的东西，就会踩到同一根线。
- 建议：把 `AdvisorClient` 移到 `client` 侧（它是唯一带 client 导入的文件），`advisor` 只留服务端可用逻辑；`client.ui → advisor` 那 3 处改指向移走后的位置。 + 改动量 M

### [3] `sim/SandboxSim.java` 2394 行装着一个模拟引擎的全部十类职责

- 位置：`sim/SandboxSim.java:36`（配置读取）、`:42`（状态字段）、`:231`（`SimView`）、`:360`（只读探针）、`:385`（`SimControl`）、`:406`（殖民地选址）、`:629`（M6 存档三个入口）、`:920`（居民名册）、`:1276`（杂项工具）、`:1503`（主循环）、`:1572`（城市日结）、`:1668`（军队）、`:1865`（自动分城）、`:2014`（AI 外交）、`:2102`（AI 出兵）、`:2170`（内部工具）、`:2267`（item 97/98/99 API）、`:2506`（快照）
- 为什么是问题：一个文件里同时是「配置 + 状态容器 + 视图接口 + 控制接口 + 选址算法 + 存档 + 名册 + tick 主循环 + 战斗结算 + 外交 AI + 快照导出」。它的规模不是风格问题——结合 [1]，`sim` 是全仓公共下游，而 `sim` 的公共下游又几乎全部落在这一个文件的公开方法上，所以这 2394 行就是全仓改动的必经之路，冲突与回归都集中在这里。
- 建议：按上面已分好的段落做纯搬移（先搬无状态工具 `:1276`/`:2170`、再搬 `:2267` 的 item API、再搬 `:629` 存档），每次搬移保持公开签名不变，`sim/SandboxSimTest.java`（563 行）可作回归网。 + 改动量 L

## 二档：绕远路但能跑，重构收益中等

### [1] 同一个 64 位哈希"先终混再组合"的小工具被手抄了五份，另有四份各自独立的终混

- 位置：`client/pixel/TerritoryArtLayer.java:295-296`、`client/pixel/WarArtLayer.java:467-468`、`client/setup/PlacementOverlay.java:387-388`、`client/ui/TerritoryOverlayRenderer.java:216-217`、`net/SimSnapshot.java:757-758` 五处 `private static long mix(long h, long value)` 的字节完全相同（`h ^= value + 0x9E3779B97F4A7C15L + (h << 6) + (h >>> 2)`）；另有 `client/sprite/SpriteMath.java:95 mix64`、`sim/ResidentNames.java:65 mix`、`sim/ResidentPlacement.java:57 mix`、`sim/SimRules.java:544 mix` 四份各自写的终混
- 为什么是问题：同一段 boost 组合函数抄五遍，任何一处改常量（比如有人觉得分布不好想换盐值）其它四处不会跟着变，而它们本该产出同分布的哈希。九份并存也意味着没人能确认某两份到底是有意不同还是抄漏了。仓库里 `Mth.murmurHash3Mixer` / `Mth.hashCode` 一次都没被用过，原版现成的没用上。
- 建议：收成一份 `mix64` + 一份 `combine(h, v)` 放公共工具，其余九处改为调用；已有 `client/sprite/SpriteMathTest.java`（257 行）与 `sim/EventLogDeterminismTest.java` 可验证哈希值不变。 + 改动量 S

### [2] `net/SimSnapshot.java` 用 1030 行手写字段级读写替代 `StreamCodec`

- 位置：`net/SimSnapshot.java:785-833` 起（`writeInt(MAGIC)`、`writeVarInt(VERSION)` 后逐个字段手写）；全文件 61 次 `writeVarInt`、0 次 `StreamCodec`、0 次 `CompoundTag`
- 为什么是问题：读写是两条独立的手工序列，靠人肉保证第 N 个写的和第 N 个读的类型一致；加一个字段要同时改两处、且编译器不会报错，错位只会在运行时变成"某个字段莫名变成别的值"。文件自己带了 `MAGIC` 和 `VERSION`（`net/SimSnapshot.java:785-786`）说明作者清楚这条格式是脆的。`StreamCodec.composite(...)` 是原版给这个场景的现成工具，字段对不上就编译不过。仓库已为它写了 `test/java/com/yumo233/worldbox/net/SimSnapshotTest.java`（299 行）当护栏，但护栏是事后补的，不是类型保证。
- 建议：把每个 record（`PolityInfo:127`、`CityInfo:168`、`ArmyInfo:186`、`ResidentInfo:210`、`EventInfo:224`、`StanceInfo:246`）各自配一个 `StreamCodec`，外层用 `composite` 拼；先只改一层（如 `StanceInfo`）验证 `SimSnapshotTest` 仍绿再推进。 + 改动量 M

### [3] 32 个 GameTest 类（9094 行）长在 `src/main/java` 里，且向 12 个包伸了 200+ 次导入

- 位置：`src/main/java/com/yumo233/worldbox/gametest/`（32 个文件 / 9094 行）；`build.gradle:221 sourceSet(sourceSets.main)`，`:37-43` 只排除了 bbmodel 与 datagen 缓存、未排除 gametest 包；依赖计数 `gametest → sim=94, sandbox=44, build=25, game=21, net=15, far=14, god=13, entity=12, advisor=5, command=4, client=1, worldgen=1`
- 为什么是问题：NeoForge 的 GameTest 确实惯例放 main source set（要能被专用服务端加载），所以位置本身不算错；问题在体量与深度——9094 行测试对 59398 行产品码，且 `gametest → sim=94` 意味着测试直接摸 `sim` 的内部结构，`sim` 一改签名就有 94 处编译错误，等于把 [一档 1] 的耦合又加了一层硬约束。另外 `gametest/M5GameTest.java:713`、`M6GameTest.java:646`、`CityBuildGameTest.java:650` 已经是单文件六七百行。
- 建议：把断言里对 `sim` 内部结构的直接访问改走 `net/SimSnapshot` 这类已有 DTO，让测试依赖契约而不是实现；不必移动目录。 + 改动量 M

### [4] `build` 与 `sandbox` 也互为上下游，`command` 与 `game`/`god`/`net` 同理

- 位置：`build → sandbox=5 / sandbox → build=1`（`sandbox` 侧见 `sandbox/SandboxLevels.java` 与 `build` 的互相引用）、`command → sim=30, game=2 / game → command=4`、`god → command=2`、`net → command=1`
- 为什么是问题：这是 [一档 1] 之外的第二、第三组环。`command` 本应只是入口层（被谁都不依赖），实际被 `game`/`god`/`net` 反向引用 7 次，所以命令树的叶子逻辑和业务逻辑已经缠在一起，想给 `game` 加单测就得连 `command` 一起加载。`build ↔ sandbox` 同理。
- 建议：把 `command` 里被 `game`/`god`/`net` 反向用到的具体逻辑下沉到对应业务包，`command` 只留 Brigadier 骨架。 + 改动量 M

### [5] 十处手写 `Math.sqrt(dx*dx+dz*dz)` 而原版有现成距离函数

- 位置：`god/DisasterService.java:595`、`:830`、`far/SeamStability.java:37`、`client/ui/TerritoryClaim.java:446`、`client/ui/ScreenProjector.java:134`、`client/render/FarSpriteRenderer.java:523`、`client/ui/NameplateRenderer.java:860`、`command/SandboxTravelCommands.java:130`、`client/render/ViewFadeMath.java:69`、`:77`、`client/pixel/WarArtGeometry.java:359`、`client/setup/ScreenRay.java:160`
- 为什么是问题：二维平方和开方本身没错，但原版 `Vec3.distanceTo` / `BlockPos.distSqr` / `Mth.sqrt` 已经覆盖同一语义。十处各写一遍的现实后果是精度与短路策略不一致（有的先比平方、有的直接开方），排查"为什么这两处判定半径差一点"时要读十份实现。
- 建议：二维场景统一走 `Mth.sqrt`，有 `Vec3`/`BlockPos` 的地方直接用 `distanceTo`/`distSqr`；纯平方比较的地方明确写成 `distSqr` 语义。 + 改动量 S

### [6] MDK 模板残留仍在生产路径上运行

- 位置：`Config.java:15-16`（注释「An example config class. This is not required...」）、`Config.java:20-35`（`LOG_DIRT_BLOCK`、`MAGIC_NUMBER`、`MAGIC_NUMBER_INTRODUCTION`、`ITEM_STRINGS` 四个模板项），配套 `WorldBoxMod.java:151-157` 在 common setup 里真的读它们并打日志
- 为什么是问题：`magicNumber`（`Config.java:24-26`，默认 42）会作为一个真实配置项出现在玩家的 config 文件里，`logDirtBlock`（`:20-22`）每次启动都往日志写一行与产品无关的内容。这不是"注释过时"，是可观测的用户界面污染与日志噪音，且它和 `Config.java:37` 之后真正的沙盘配置挨在一起，读代码的人分不清哪些是产品的。
- 建议：删掉四个模板键与 `WorldBoxMod.java:151-157` 的对应日志，`Config.java:15-16` 的模板注释一并去掉。 + 改动量 S

## 三档：风格 / 重复小工具 / 已经做对的

### 已经做对的（带证据）

- **渲染全局状态一律 `try/finally` 还原，PR #73 的修复仍然守着**：`client/render/FarSpriteRenderer.java:888-945`（`enableDepthTest`/`depthFunc`/`disableCull`/`disableBlend`/`setShaderColor` 全部设完后 `try {` 于 :899，`finally` 于 :935 逐一还原并回收 `glGetError`）、`client/ui/TerritoryOverlayRenderer.java:152-168`（`:153` 设非白 `opacity`、`:160 finally`、`:165-168` 还原，且 `:163` 注释写明为什么必须放 finally）、`client/ui/NameplateRenderer.java:1012-1054`、`client/render/ViewTransition.java:310-335`（`depthMask` 存原值再还原）、`client/pixel/WarArtLayer.java:286-307`、`client/pixel/TerritoryArtLayer.java:226-239`、`client/setup/PlacementOverlay.java:134-147`、`client/render/ResidentRenderer.java:322-376`。全仓 `setShaderColor` 的非平凡调用只有 1 处（`TerritoryOverlayRenderer.java:153`），且有专门的 `test/.../TerritoryShaderColorRestoreTest.java`（302 行）盯着。没有发现新的泄漏点。
- **服务端静态缓存全部用 `IdentityHashMap<MinecraftServer,...>` 并按 server 生命周期清理**：`sim/SimHost.java:50`（`:444` 清理、`:446` 重置 `lastAutosaveDay`）、`sim/SimSyncService.java:51`（`:335` 清理）、`sandbox/SetupSession.java:31`（`:49` remove）、`sandbox/SandboxLevels.java:58-71`（五个 map 在 `:494-508` 全部 remove）、`sandbox/HeightmapOverlay.java:28-30`（`clearAll` 于 `:110-112`）、`build/CityBuilder.java:91`（`onServerStopped` 于 `:114`）、`game/GameService.java:76`（`:125/:619/:986` 三处清理）。跨存档串味的经典坑被系统性堵住了。
- **mixin 按客户端/服务端正确分流**：`src/main/resources/worldbox.mixins.json` 里 6 个 mixin 全部列在 `"client"` 数组、`"mixins"` 为空，没有一个用客户端类改的 mixin 落到专用服务端。配 `Dist.CLIENT` 注解的注册点也齐（`WorldBoxModClient.java:20,22`、`client/DiplomacyKeys.java:26` 等 30 余处）。
- **序列化没有自己造协议**：存档走 `CompoundTag` + `SavedData`（`sandbox/SimSavedData.java:64,84`、`build/CityBuildSavedData.java:39,60`、`god/DisasterState.java:170-171`），JSON 走 Gson（`advisor/AdvisorToolArgs.java:39-43`、`client/pixel/SandboxPaletteData.java:62-96`），**全仓 0 处 socket / HTTP / URL 手搓**，配置走 `ModConfigSpec`（`Config.java:18` 起）而不是自己解析 properties。
- **寻路与随机没有重复造轮子**：`entity/AbstractResident.java:34` 直接 `extends PathfinderMob` 用原版 AI，全仓无手写 A\*；随机全部是 `new Random(SimRules.mix(seed, day, x, z))` 的确定性派生（`sim/SandboxSim.java:1754`、`:25-26` 的类注释明确写了"不用无种子的全局随机源"），这是可复现设计，不是偷懒。
- **测试覆盖远超预期**：`src/test/java` 有 102 个单元测试文件，其中 `sim` 单独 15 个（`sim/SandboxSimTest.java` 563 行、`sim/ResidentLedgerTest.java` 253 行、`sim/CityPolicyTest.java` 256 行、`sim/ColonySiteTest.java` 252 行等），`client/ui` 25 个（`NameplateLayoutTest` 711 行、`NameplateTextLayoutTest` 688 行）。`sim` 层"只有 GameTest 起步"的说法与事实不符。
- **只有一个 DTO 层，没有平行数据结构**：`net/SimSnapshot.java:127/168/186/193/210/224/246` 七个 record 是全仓唯一定义点，`sim` 侧没有另造一套镜像类型（已核对 `CityInfo`/`ArmyInfo`/`ResidentInfo`/`PolityInfo`/`EventInfo` 只在此处声明）。
- **`NameplateTextLayout` 是纯函数**：`client/ui/NameplateTextLayout.java`（634 行）不含任何 Minecraft 状态，配 688 行同名单测，超大文件里少见的可测设计。

### 风格 / 重复

- **事件总线没有第二套**：全仓只用 NeoForge `IEventBus`（`WorldBoxMod.java:31-139`），未发现自造的 listener 注册表，这点是干净的。但 `client/ui/SandboxInputHandler.java:70` 的 `private static boolean simulated` 是个可写的裸静态标志（`:115`/`:218-240`/`:369` 读写），跨帧状态没有归属对象，属于该收进实例字段的遗留。
- **`test/java/com/yumo233/yumoai/ui/PlanCardBodyTest.java:1`、`PlanCardChainTest.java:1`** 两个测试声明在 `com.yumo233.yumoai` 命名空间下（另一个工程的包名）却放在 worldbox 的测试源集里，靠包名可见性直接测 yumoai 内部类；这解释了为什么它们必须放在这里，但也意味着 yumoai 一改内部结构，这里会静默失效。
- **`client/setup/PlacementHudLayout.java:153 wrap(String, int, ToIntFunction<String>)`** 是手写换行，而同一功能的 `client/setup/PlacementConfirmHud.java:210` 用的是 AUI 的 `Text.wrap`——两条路径并存，前者是 fallback。注：全仓换行实现只有这 2 处（`NameplateTextLayout` 是单行度量，不含换行），不是最初以为的 3~4 份。
- **`client/ui/NameplateRenderer.java` 1691 行 + `NameplateLayout.java` 692 行 + `NameplateTextLayout.java` 634 行** 三个文件共 3017 行都服务"名牌"，其中 `NameplateRenderer` 同时管布局决策、文本拼装与绘制提交，是三档里最值得拆的一处（但它在 client 侧、不在 [一档 1] 的耦合核心上，收益低于 `SandboxSim`）。

## 包间依赖矩阵

行 = 出发包，格内为该包 `import` 目标包的次数（`import com.yumo233.worldbox.<pkg>.*` 计数）。

| 出发 \ 目标 | adv | bld | cli | cli.chat | cli.pix | cli.ren | cli.set | cli.spr | cli.ui | cmd | ent | far | game | gtest | god | mixin | net | sbox | sim | wgen |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| advisor | – | | | | | | | | 3 | | | | 2 | | | | 9 | | 20 | |
| build | | – | | | | | | | | | | 4 | | | | | | 5 | 5 | |
| client | | | – | | 3 | 2 | | | 2 | | | 14 | | | | | | 7 | | |
| client.chat | 1 | | 3 | – | | | 1 | | 3 | | | | | | | | 7 | 1 | | |
| client.pixel | | 1 | 10 | | – | 2 | | | 10 | | | 4 | | | | | 4 | 3 | 2 | |
| client.render | | | 4 | | | – | | 5 | 2 | | 8 | 3 | | | | | 2 | 4 | 2 | |
| client.setup | | 1 | 3 | | | 1 | – | | 12 | | | 1 | | | | | 8 | 8 | | |
| client.sprite | | | | | | | | – | | | | | | | | | | 1 | | |
| client.ui | 3 | | 22 | | 1 | 1 | 3 | | – | | | 2 | | | | | 21 | 11 | 5 | |
| command | | 3 | | | | | | | | – | 3 | 2 | 2 | | 7 | | 3 | 8 | 30 | |
| entity | | | | | | | | | | | – | | | | | | | 1 | 10 | |
| far | 1 | | | | | | | | | | | – | 1 | | | | 9 | 14 | 1 | |
| game | | | | | | | | | | 4 | | | – | | 1 | | 1 | 5 | 6 | |
| gametest | 5 | 25 | 1 | | | | | | | 4 | 12 | 14 | 21 | – | 13 | | 15 | 44 | 94 | 1 |
| god | | 4 | | | | | | | | 2 | 3 | 2 | 2 | | – | | | 8 | 19 | |
| mixin | | | 6 | | | 3 | | | | | | | | | | – | | 2 | | |
| net | 1 | | | | | | | | | 1 | | | 8 | | | | – | | 20 | |
| sandbox | | 1 | | | | | | | | | | 2 | | | 1 | | 2 | – | 5 | 1 |
| sim | 2 | | | | | | | | | | | 1 | 3 | | 1 | | 2 | 5 | – | 1 |
| worldgen | | | | | | | | | | | | | | | | | | 1 | | – |

确认存在的双向环（A→B 且 B→A）：`advisor ↔ client.ui`、`advisor ↔ sim`、`build ↔ sandbox`、`build ↔ sim`、`client ↔ sandbox`、`client.chat ↔ client.ui`、`client ↔ client.pixel`、`client ↔ client.render`、`client ↔ client.ui`、`client.pixel ↔ client.ui`、`client.pixel ↔ client.render`、`client.render ↔ sandbox`、`client.setup ↔ client.ui`、`command ↔ game`、`command ↔ god`、`command ↔ net`、`command ↔ sim`、`far ↔ sandbox`、`far ↔ sim`、`game ↔ sandbox`、`game ↔ sim`、`god ↔ sandbox`、`god ↔ sim`、`net ↔ sim`、`sandbox ↔ sim`、`sim ↔ worldgen`。

`sim` 出现在 17 个包的导入目标里，是唯一被全仓依赖的包。

对 `com.yumo233.yumoai` 的依赖共 9 个类型，其中 2 个超出公开面：`com.yumo233.yumoai.PhotoAim`（`client/chat/WorldInfo.java:6`、`client/chat/WorldInfoSource.java:19`）与 `com.yumo233.yumoai.ui.YumoAiUi`（`client/ui/AuiHud.java:404`、`:657`、`client/ui/EngineHintGuard.java:10`）——后者是 ui 内部实现类，直接引用等于把 yumoai 的界面内部结构焊进本项目。

## 超大文件清单

21 个文件超过 600 行（行数 / 路径）：

| 行数 | 文件 |
|---|---|
| 2394 | `sim/SandboxSim.java` |
| 1691 | `client/ui/NameplateRenderer.java` |
| 1221 | `build/CityLayout.java` |
| 1219 | `client/render/FarSpriteRenderer.java` |
| 1128 | `command/WorldBoxCommands.java` |
| 1030 | `net/SimSnapshot.java` |
| 1026 | `build/CityBuilder.java` |
| 1006 | `client/ui/TerritoryClaim.java` |
| 898 | `game/GameService.java` |
| 805 | `sim/DiplomacyOffice.java` |
| 787 | `god/DisasterService.java` |
| 777 | `client/render/ResidentRenderer.java` |
| 713 | `gametest/M5GameTest.java` |
| 692 | `client/ui/NameplateLayout.java` |
| 660 | `client/FarTerrainClient.java` |
| 650 | `gametest/CityBuildGameTest.java` |
| 646 | `gametest/M6GameTest.java` |
| 634 | `client/ui/NameplateTextLayout.java` |
| 627 | `client/ui/DiplomacyScreen.java` |
| 624 | `client/ui/AuiHud.java` |
| 619 | `sim/SimHost.java` |

按包分布：`client.ui` 6 个、`sim` 3 个、`gametest` 3 个、`build` 2 个、`client.render` 2 个，`command` / `net` / `game` / `god` / `client` 各 1 个。

## 没查到的 / 不确定的

- **未执行任何构建或测试**：按任务要求一条 gradle 命令都没跑，`gradlew build` / `test` / `runClient` / `runData` / GameTest 全部未执行。因此本报告全部结论只来自静态阅读，**没有任何一条经过编译或运行时验证**；`src/test` 里那 102 个测试是否真的全绿、`worldbox.mixins.json` 在专用服务端是否真的干净启动，都未实测。
- **未读图片、未解压 jar、未反编译**：所有 sprite / 贴图 / 图标相关判断只基于代码中的资源路径与常量，画面效果完全没有验证。`docs/debug_shots/` 下的截图也没看。
- **客户端静态缓存断开连接后是否清理，未查清**：`advisor/AdvisorClient.java:81-95`（`WAITING`/`DETACHED`/`OUTBOUND`/`selfPolityId`）、`advisor/PendingOrders.java:38-41`、`client/render/FarSpriteRenderer.java:132,135`（`LOD_BY_CITY`/`HOUSE_BLOCKS_BY_CITY`）、`client/render/ResidentRenderer.java:227`、`client/FarTerrainClient.java:75-113` 都是非 final 静态，我没能定位到明确的客户端断开清理钩子，但也没能证明它们一定泄漏（可能由后续赋值自然覆盖）。**这条不下结论。**
- **`sim → net` 与 `net → sim` 的方向是否有意**：`net/SimSnapshot` 是 DTO 却住在一个反向依赖 `sim` 20 次的包里，看起来应该是 `sim` 依赖 `net`（事实也是 2 次）而 `net` 不该反向 20 次，但我没读到具体那 20 处是哪种用法，无法判断是 DTO 组装还是别的原因，**只记录现象**。
- **没有量化复杂度**：未统计圈复杂度、方法长度分布、重复代码块（工具只做了符号级搜索），所以「二档 [1] 五份重复」是按函数名与函数体肉眼比对得出的，不排除还有更多未识别的重复。
- **`sandbox/SandboxHeightmap.java:95-162` 的自造二进制格式**（`MAGIC` / `size` / `seaLevel` 手写 `putInt`）我只看到读写两侧，没确认是否有版本号与尺寸校验，未列为问题也未列为已做对。
- 未检查 `src/main/resources` 下的数据包、语言文件与 `assets` 结构；`Command` 树的实际注册与权限判定只核到 Brigadier 构造处（`client/ViewCommands.java:35` 起、`command/WorldBoxCommands.java`），未逐个验证叶子节点的 `requires`。
