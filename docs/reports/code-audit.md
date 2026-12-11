# worldbox 代码审查

基线：a7f762f042f3bacb2c325c1d900c19269a1ead0e 2026-12-11 22:27:08 +0800
读取范围：src/main/java 全部 294 个文件 / 69430 行（口径 A：含空行，等价 `wc -l`；口径 B：非空行、注释计入，62340 行。下文未特别标注处一律用口径 A）

## 一档：会真出错，或已埋雷

### [1] `sim` 与 7 个包互为上下游，是整个仓库唯一改不动的地方

- 位置：`sim/SimHost.java:12-21`（sim→advisor/far/game/sandbox/worldgen）、`sim/SimSyncService.java:13-17`（sim→game/god/net/sandbox）、`far/WorldBoxNetwork.java:16`（far→sim）、`god/DisasterService.java`（god→sim=25 次）、`net` 包 sim 依赖 20 次、`advisor` 包 sim 依赖 20 次
- 为什么是问题：`sim → sandbox=5 / sandbox → sim=5`、`sim → game=4 / game → sim=6`、`sim → net=2 / net → sim=20`、`sim → advisor=2 / advisor → sim=20`、`sim → god=1 / god → sim=25`、`sim → far=1 / far → sim=1`、`sim → (root)=1 / (root) → sim=2`——七组双向边同时存在（`sim → worldgen=1` 是单向，不构成环），全仓 33 组双向环里有 7 组挂在 `sim` 上，而且 `sim` 被 14 个包 import（不计 `(root)` 根目录文件则为 13 个），是仅次于 `sandbox`（18）与 `(root)`（17）的第三大公共下游。任何一处想单独抽出来（比如把模拟核心做成独立模块、或给 `sim` 加单测替身）都必须先拆掉全部反向边。这不是"以后重构一下"的问题：它现在就让 `sim` 的每个公开方法都可能是别人的入口，改一个签名要全仓搜。
- 建议：先把 `sim` 对外暴露的接口收成一份显式契约（谁在反向调用它、调什么），再逐个把反向边换成事件或回调解耦；不要一次性动。 + 改动量 L

### [2] `advisor` 包同时住着服务端共用逻辑和唯一一个客户端类，而那个客户端类反向伸进 `client.ui`

- 位置：`advisor/AdvisorClient.java:19-21`（引 `client.ui.DiplomacyClientState` / `DiplomacyText` / `SimClientState`）、`advisor/AdvisorClient.java:38-39`（引 `net.minecraft.client.Minecraft` / `LocalPlayer`）、`sim/SimHost.java:12-13`（服务端从同包取 `AiActionService` / `PendingOrders`）、`advisor/AdvisorToolSync.java:23` 注释自证
- 为什么是问题：13 个文件里只有 `AdvisorClient.java`（616 行）是客户端专用（2 个 client 导入），另外 12 个是服务端也能用的纯逻辑；但包级的 `advisor → client.ui`（3 次）与 `client.ui → advisor`（3 次，`DiplomacyScreen.java:15-16`、`DiplomacyText.java:3`）构成双向环。`AdvisorToolSync.java:23` 已经写明「拆成独立类是因为 `AdvisorClient` 依赖 Minecraft 客户端类，单测源集里加载不了」——说明作者已被这个混放咬过一次，只能靠再拆一个类绕开，而不是把客户端类挪走。谁下次想在服务端复用 `advisor` 里的别的东西，就会踩到同一根线。
- 建议：把 `AdvisorClient` 移到 `client` 侧（它是唯一带 client 导入的文件），`advisor` 只留服务端可用逻辑；`client.ui → advisor` 那 3 处改指向移走后的位置。 + 改动量 M

### [3] `sim/SandboxSim.java` 2663 行装着一个模拟引擎的全部十类职责

- 位置：`sim/SandboxSim.java:36`（不可变配置）、`:42`（状态字段）、`:203`（构造）、`:231`（`SimView`）、`:360`（item 97/98 只读探针）、`:385`（`SimControl`）、`:406`（殖民落点选址）、`:630`（M6 存档三个入口）、`:923`（居民名册 ADR 0018）、`:1279`（契约外的小工具）、`:1506`（主循环）、`:1576`（城市日常）、`:1672`（军队）、`:1869`（自动分城）、`:2018`（AI 外交）、`:2106`（AI 出兵）、`:2174`（内部工具）、`:2271`（item 97/98/99 对外 API）、`:2350`（item 97/99 内部）、`:2510`（快照）
- 为什么是问题：一个文件里同时是「配置 + 状态容器 + 视图接口 + 控制接口 + 选址算法 + 存档 + 名册 + tick 主循环 + 战斗结算 + 外交 AI + 快照导出」。它的规模不是风格问题——结合 [1]，`sim` 是全仓第三大公共下游，而 `sim` 的公共下游又几乎全部落在这一个文件的公开方法上，所以这 2663 行就是全仓改动的必经之路，冲突与回归都集中在这里。
- 建议：按上面已分好的段落做纯搬移（先搬无状态工具 `SandboxSim.java:1279`/`:2174`、再搬 `:2271` 的 item API、再搬 `:630` 存档），每次搬移保持公开签名不变，`test/.../sim/SandboxSimTest.java`（632 行）可作回归网。 + 改动量 L

### [4] 客户端直接引用 yumoai 的 `ui` 内部实现类，跨工程焊在内部结构上

- 位置：`client/ui/EngineHintGuard.java:10`（`import com.yumo233.yumoai.ui.YumoAiUi;`）、`client/ui/GodPanel.java:30`（同一 import）、`client/ui/AuiHud.java:409` 与 `:678`（全限定 `com.yumo233.yumoai.ui.YumoAiUi.HUD_PATH`）、`client/chat/WorldInfo.java:6` 与 `client/chat/WorldInfoSource.java:19`（`import com.yumo233.yumoai.PhotoAim;`）。共 2 个超出公开面的类型、6 处非注释引用。
- 为什么是问题：`YumoAiUi` / `PhotoAim` 住在另一个工程的 `ui` 实现包里，不是对外 API 面；本项目直接按类名引用，yumoai 一旦调整包结构或内部类名，这里立刻编译不过，而编译错误会出现在 worldbox 这一侧、看不出根因。它和 `test/java/com/yumo233/yumoai/ui/PlanCardBodyTest.java:1`、`PlanCardChainTest.java:1` 靠包名可见性直测内部类是同一个根因的两种表现（那两处已在三档记录）。`client/ui/OverlayBudgetMatrix.java:18-20` 只是 javadoc 里写了命令行示例，**不算依赖**，已排除。
- 建议：请 yumoai 侧把 `HUD_PATH` 这类常量与 `PhotoAim` 的入口提到公开 API 包（或改由配置/反射单点适配），本项目只依赖那一个点；改动落在 5 个文件、不动业务逻辑。 + 改动量 S

## 二档：绕远路但能跑，重构收益中等

### [1] 同一段 64 位哈希终混被抄成十份，另有 27 处同一常量硬编码

- 位置：`mix` / `mix64` 共 **10 份定义**——`client/pixel/TerritoryArtLayer.java:307`、`client/pixel/WarArtLayer.java:467`、`client/setup/PlacementOverlay.java:387`、`client/ui/TerritoryOverlayRenderer.java:220`、`god/GodRecents.java:132 mix(long value, long salt)`、`net/SimSnapshot.java:830 mix(long h, long v)` 六份是 boost 风格的 `combine(h, v)`；`client/sprite/SpriteMath.java:95 mix64(long value)`、`sim/ResidentNames.java:65 mix(long z)`、`sim/ResidentPlacement.java:57 mix(long value)`、`sim/SimRules.java:569 mix(long seed, long day, int x, int z)` 四份是各自写的终混。常量 `0x9E3779B97F4A7C15L` 出现在 **14 个文件 / 27 处**（清单见本节末脚本输出）。
- 为什么是问题：同一段 boost 组合函数抄六遍、同一套终混抄四遍，任何一处改常量（比如有人觉得分布不好想换盐值）其它九处不会跟着变，而它们本该产出同分布的哈希。十份并存也意味着没人能确认某两份到底是有意不同还是抄漏了。仓库里 `Mth.murmurHash3Mixer` 一次都没被用过（脚本计数 0），原版现成的没用上。
- 建议：收成一份 `mix64` + 一份 `combine(h, v)` 放公共工具，其余九处改为调用；已有 `client/sprite/SpriteMathTest.java`（285 行）与 `sim/EventLogDeterminismTest.java`（79 行）可验证哈希值不变。 + 改动量 S

### [2] `net/SimSnapshot.java` 用 1229 行手写字段级读写替代 `StreamCodec`

- 位置：`net/SimSnapshot.java:855-859` 起（`MAGIC` 在 `:48`、`VERSION` 在 `:61`，`encode()` 于 `:855`，`writeInt(MAGIC)` 于 `:858`、`writeVarInt(VERSION)` 于 `:859`，之后逐个字段手写）；全文件 1229 行、62 次 `writeVarInt`、58 次 `readVarInt`、0 次 `StreamCodec`、0 次 `CompoundTag`
- 为什么是问题：读写是两条独立的手工序列，靠人肉保证第 N 个写的和第 N 个读的类型一致；加一个字段要同时改两处、且编译器不会报错，错位只会在运行时变成“某个字段莫名变成别的值”。文件自己带了 `MAGIC`（`net/SimSnapshot.java:48`）和 `VERSION`（`:61`）外加三个历史版本常量（`VERSION_BEFORE_RECENTS=8` 于 `:67`、`VERSION_BEFORE_GOD=7` 于 `:70`、`VERSION_WITHOUT_WARS=6` 于 `:73`）说明作者清楚这条格式是脆的，且已经为此维护了三段兼容解码分支。`StreamCodec.composite(...)` 是原版给这个场景的现成工具，字段对不上就编译不过。仓库已为它写了 `test/.../net/SimSnapshotTest.java`（339 行）当护栏，但护栏是事后补的，不是类型保证。
- 建议：把每个 record（`PolityInfo:134`、`CityInfo:175`、`ArmyInfo:193`、`ResidentInfo:200`、`EventInfo:217`、`StanceInfo:231`、第七个于 `net/SimSnapshot.java:253`）各自配一个 `StreamCodec`，外层用 `composite` 拼；先只改一层（如 `StanceInfo`）验证 `SimSnapshotTest` 仍绿再推进。 + 改动量 M

### [3] 32 个 GameTest 类（10658 行）长在 `src/main/java` 里，且向 13 个包伸了 282 次导入

- 位置：`src/main/java/com/yumo233/worldbox/gametest/`（32 个文件 / 10658 行）；`build.gradle:221 sourceSet(sourceSets.main)`，`build.gradle:37-43` 只排除了 bbmodel 与 datagen 缓存、未排除 gametest 包；依赖计数（脚本矩阵 `gametest` 行合计 282）`gametest → sim=94, sandbox=44, (root)=30, build=25, game=21, god=16, net=15, far=14, entity=12, advisor=5, command=4, client=1, worldgen=1`
- 为什么是问题：NeoForge 的 GameTest 确实惯例放 main source set（要能被专用服务端加载），所以位置本身不算错；问题在体量与深度——10658 行测试对 69430 行产品码（占 15.3%），且 `gametest → sim=94` 意味着测试直接摸 `sim` 的内部结构，`sim` 一改签名就有 94 处编译错误，等于把 [一档 1] 的耦合又加了一层硬约束。另外 `gametest/M5GameTest.java` 766 行、`CityBuildGameTest.java` 699 行、`M6GameTest.java` 697 行、`GodDisasterGameTest.java` 697 行，四个文件已进超大清单。
- 建议：把断言里对 `sim` 内部结构的直接访问改走 `net/SimSnapshot` 这类已有 DTO，让测试依赖契约而不是实现；不必移动目录。 + 改动量 M

### [4] `build` 与 `sandbox` 也互为上下游，`command` 与 `game`/`god`/`net` 同理

- 位置：`build → sandbox=5 / sandbox → build=1`（`sandbox` 侧见 `sandbox/SandboxLevels.java` 与 `build` 的互相引用）、`command → sim=30, god=7, net=3, game=2 / game → command=4`、`god → command=3`、`net → command=1`
- 为什么是问题：这是 [一档 1] 之外的第二、第三组环。`command` 本应只是入口层（被谁都不依赖），实际被 `game`/`god`/`net` 反向引用 8 次，所以命令树的叶子逻辑和业务逻辑已经缠在一起，想给 `game` 加单测就得连 `command` 一起加载。`build ↔ sandbox` 同理。全仓 33 组双向环中，`command` 参与 3 组、`build` 1 组。
- 建议：把 `command` 里被 `game`/`god`/`net` 反向用到的具体逻辑下沉到对应业务包，`command` 只留 Brigadier 骨架。 + 改动量 M

### [5] 34 处手写 `Math.sqrt`（其中 8 处是二维平方和）而原版有现成距离函数

- 位置：二维 `x*x + y*y` 形状 8 处——`god/DisasterService.java:595`、`:830`、`far/SeamStability.java:37`、`client/ui/TerritoryClaim.java:463`、`command/SandboxTravelCommands.java:130`、`far/FarTerrainRasterizer.java:264`、`client/pixel/WarArtGeometry.java:359`、`gametest/TravelGameTest.java:95`；另有三维距离 6 处（`client/render/FarSpriteRenderer.java:523`、`client/ui/ScreenProjector.java:134`、`client/setup/ScreenRay.java:160`、`client/ui/ScreenProjector.java:66,82,94`）、二维屏幕空间 2 处（`client/render/ViewFadeMath.java:69`、`:77`）、`sq()` 辅助写的二维 1 处（`client/ui/NameplateRenderer.java:860`）。全文件 `Math.sqrt` 调用点共 34 处，完整清单见本节末脚本输出。
- 为什么是问题：平方和开方本身没错，但原版 `Vec3.distanceTo` / `BlockPos.distSqr` / `Mth.sqrt` 已经覆盖同一语义。八处二维各写一遍、三处写成 `(double) x * (double) x` 强转形式、一处用自造 `sq()` 辅助，现实后果是精度与短路策略不一致（有的先比平方、有的直接开方），排查"为什么这两处判定半径差一点"时要读十几份实现。
- 建议：二维场景统一走 `Mth.sqrt`，有 `Vec3`/`BlockPos` 的地方直接用 `distanceTo`/`distSqr`；纯平方比较的地方明确写成 `distSqr` 语义。 + 改动量 S

### [6] MDK 模板残留仍在生产路径上运行

- 位置：`Config.java:15-16`（注释「An example config class. This is not required...」）、`Config.java:20-35`（`LOG_DIRT_BLOCK`、`MAGIC_NUMBER`、`MAGIC_NUMBER_INTRODUCTION`、`ITEM_STRINGS` 四个模板项），配套 `WorldBoxMod.java:116-138` 在 common setup 里真的读它们并打日志
- 为什么是问题：`magicNumber`（`Config.java:24-26`，默认 42）会作为一个真实配置项出现在玩家的 config 文件里，`logDirtBlock`（`:20-22`）每次启动都往日志写一行与产品无关的内容。这不是"注释过时"，是可观测的用户界面污染与日志噪音，且它和 `Config.java:37` 之后真正的沙盘配置挨在一起，读代码的人分不清哪些是产品的。
- 建议：删掉四个模板键与 `WorldBoxMod.java:116-138` 的对应日志，`Config.java:15-16` 的模板注释一并去掉。 + 改动量 S

## 三档：风格 / 重复小工具 / 已经做对的

### 已经做对的（带证据）

- **渲染全局状态一律 `try/finally` 还原，PR #73 的修复仍然守着**：`client/render/FarSpriteRenderer.java:888-945`（`enableDepthTest`/`depthFunc`/`disableCull`/`disableBlend`/`setShaderColor` 全部设完后 `try {` 于 `:899`，`finally` 于 `:935` 逐一还原并回收 `glGetError`）、`client/ui/TerritoryOverlayRenderer.java:145-172`（`try` 于 `:150`、`:155` 设非白 `opacity`、`finally` 于 `:162`、`:167-171` 还原，且 `:163-166` 注释写明为什么必须放 finally）、`client/ui/NameplateRenderer.java:1031-1054`（`finally` 于 `:1047`）、`client/render/ViewTransition.java:315-335`（`finally` 于 `:323`，`depthMask` 存原值再还原）、`client/pixel/WarArtLayer.java:284-307`（`finally` 于 `:301`）、`client/pixel/TerritoryArtLayer.java:226-241`、`client/setup/PlacementOverlay.java:133-144`、`client/render/ResidentRenderer.java:327-340`。全仓 `setShaderColor` 的非平凡调用只有 1 处（`TerritoryOverlayRenderer.java:155`），且有专门的 `test/.../TerritoryShaderColorRestoreTest.java`（331 行）盯着。没有发现新的泄漏点。
- **服务端静态缓存全部用 `IdentityHashMap<MinecraftServer,...>` 并按 server 生命周期清理**：`sim/SimHost.java:50`（`:444` 清理、`:446` 重置 `lastAutosaveDay`）、`sim/SimSyncService.java:52`（`onServerStopped` 于 `:342`、`SETTINGS.remove` 于 `:343`）、`sandbox/SetupSession.java:31`（`:49` remove）、`sandbox/SandboxLevels.java:58-71`（五个 map 在 `:494-508` 全部 remove）、`sandbox/HeightmapOverlay.java:28-30`（`clearAll` 于 `:110-112`）、`build/CityBuilder.java:91`（`onServerStopped` 于 `:114`）、`game/GameService.java:76`（`:125/:619/:986` 三处清理）。跨存档串味的经典坑被系统性堵住了。
- **mixin 按客户端/服务端正确分流**：`src/main/resources/worldbox.mixins.json` 里 6 个 mixin（`LevelRendererMixin`、`GameRendererMixin`、`MinecraftMixin`、`MouseHandlerMixin`、`KeyboardHandlerMixin`、`GuiMixin`）全部列在 `"client"` 数组、`"mixins"` 与 `"server"` 均为空，没有一个用客户端类改的 mixin 落到专用服务端。配 `Dist.CLIENT` 注解的注册点共 24 处（`WorldBoxModClient.java:20,22`、`client/DiplomacyKeys.java:26` 等）。
- **序列化没有自己造协议**：存档走 `CompoundTag` + `SavedData`（`sandbox/SimSavedData.java:64,84`、`build/CityBuildSavedData.java:39,60`、`god/DisasterState.java:170-171`），JSON 走 Gson（`advisor/AdvisorToolArgs.java:39-43`、`client/pixel/SandboxPaletteData.java:62-96`），**全仓 0 处 socket / HTTP / URL 手搓**，配置走 `ModConfigSpec`（`Config.java:18` 起）而不是自己解析 properties。
- **寻路与随机没有重复造轮子**：`entity/AbstractResident.java:34` 直接 `extends PathfinderMob` 用原版 AI，全仓无手写 A\*；随机全部是 `new Random(SimRules.mix(seed, day, x, z))` 的确定性派生（`sim/SimRules.java:569` 的 `mix(long seed, long day, int x, int z)`；`sim/SandboxSim.java:25-26` 的类注释明确写了"不用无种子的全局随机源"），这是可复现设计，不是偷懒。
- **测试覆盖远超预期**：`src/test/java` 有 107 个单元测试文件，其中 `sim` 单独 16 个（`sim/SandboxSimTest.java` 632 行、`sim/ColonySiteTest.java` 304 行、`sim/CityPolicyTest.java` 300 行、`sim/ResidentLedgerTest.java` 296 行等），`client/ui` 33 个（`NameplateLayoutTest` 786 行、`NameplateTextLayoutTest` 768 行）。`sim` 层"只有 GameTest 起步"的说法与事实不符。
- **只有一个 DTO 层，没有平行数据结构**：`net/SimSnapshot.java:134/175/193/200/217/231/253` 七个 record 是全仓唯一定义点，`sim` 侧没有另造一套镜像类型（已核对 `CityInfo`/`ArmyInfo`/`ResidentInfo`/`PolityInfo`/`EventInfo` 只在此处声明）。
- **`NameplateTextLayout` 是纯函数**：`client/ui/NameplateTextLayout.java`（721 行）不含任何 Minecraft 状态，配 768 行同名单测，超大文件里少见的可测设计。

### 风格 / 重复

- **事件总线没有第二套**：全仓只用 NeoForge `IEventBus`（`WorldBoxMod.java:31-141`），未发现自造的 listener 注册表，这点是干净的。但 `client/ui/SandboxInputHandler.java:70` 的 `private static boolean simulated` 是个可写的裸静态标志（`:124` 读、`:279-283` 读并比较、`:301` 与 `:430` 写），跨帧状态没有归属对象，属于该收进实例字段的遗留。
- **`test/java/com/yumo233/yumoai/ui/PlanCardBodyTest.java:1`、`PlanCardChainTest.java:1`** 两个测试声明在 `com.yumo233.yumoai` 命名空间下（另一个工程的包名）却放在 worldbox 的测试源集里，靠包名可见性直接测 yumoai 内部类；这解释了为什么它们必须放在这里，但也意味着 yumoai 一改内部结构，这里会静默失效（与一档 [4] 同源）。
- **`client/setup/PlacementHudLayout.java:153 wrap(String, int, ToIntFunction<String>)`** 是手写换行，而同一功能的 `client/setup/PlacementConfirmHud.java:210` 用的是 AUI 的 `Text.wrap`——两条路径并存，前者是 fallback。注：全仓换行实现只有这 2 处（`NameplateTextLayout` 是单行度量，不含换行），不是最初以为的 3~4 份。
- **`client/ui/NameplateRenderer.java` 1805 行 + `NameplateLayout.java` 782 行 + `NameplateTextLayout.java` 721 行** 三个文件共 3308 行都服务"名牌"，其中 `NameplateRenderer` 同时管布局决策、文本拼装与绘制提交，是三档里最值得拆的一处（但它在 client 侧、不在 [一档 1] 的耦合核心上，收益低于 `SandboxSim`）。

## 包间依赖矩阵

> 本节由 `python tools/audit/package_deps.py` 生成，可复跑；以下为脚本输出原文。行数口径：口径 A = 含空行（等价 `wc -l`），口径 B = 非空行（注释计入）。

**每个包的文件数与总行数（行数口径 A）**

| 包 | 文件数 | 行数 |
|---|---:|---:|
| `client.ui` | 44 | 13450 |
| `gametest` | 32 | 10658 |
| `sim` | 29 | 6930 |
| `net` | 25 | 3833 |
| `build` | 8 | 3641 |
| `god` | 17 | 3225 |
| `client.render` | 12 | 3210 |
| `advisor` | 13 | 3148 |
| `far` | 21 | 3140 |
| `command` | 11 | 2968 |
| `client.pixel` | 9 | 2786 |
| `sandbox` | 15 | 2641 |
| `client` | 14 | 2443 |
| `game` | 8 | 2097 |
| `client.setup` | 9 | 2041 |
| `entity` | 10 | 1049 |
| `client.sprite` | 2 | 591 |
| `client.chat` | 4 | 562 |
| `(root)` | 3 | 445 |
| `mixin` | 6 | 298 |
| `worldgen` | 2 | 274 |

**包间导入次数矩阵**

行 = 出发包，列 = 目标包，格内为该包 import 目标包的次数。0 显示为空格。

| 出发 \ 目标 | `(root)` | `advisor` | `build` | `client` | `client.chat` | `client.pixel` | `client.render` | `client.setup` | `client.sprite` | `client.ui` | `command` | `entity` | `far` | `game` | `gametest` | `god` | `mixin` | `net` | `sandbox` | `sim` | `worldgen` |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| `(root)` |   |   | 1 | 2 |   |   |   |   |   | 2 | 1 |   | 1 | 1 |   |   |   |   | 2 | 2 | 1 |
| `advisor` |   |   |   |   |   |   |   |   |   | 3 |   |   |   | 2 |   |   |   | 18 |   | 20 |   |
| `build` | 2 |   |   |   |   |   |   |   |   |   |   |   | 4 |   |   |   |   |   | 5 | 5 |   |
| `client` | 5 |   |   |   |   | 3 | 2 |   |   | 2 |   |   | 14 |   |   |   |   |   | 7 |   |   |
| `client.chat` | 1 | 1 |   | 3 |   |   |   | 1 |   | 3 |   |   |   |   |   |   |   | 7 | 1 |   |   |
| `client.pixel` | 5 |   | 1 | 10 |   |   | 2 |   |   | 12 |   |   | 4 |   |   |   |   | 4 | 3 | 2 |   |
| `client.render` | 7 |   |   | 4 |   |   |   |   | 5 | 2 |   | 8 | 3 |   |   |   |   | 2 | 4 | 2 |   |
| `client.setup` | 3 |   | 1 | 3 |   |   | 1 |   |   | 13 |   |   | 1 |   |   |   |   | 8 | 8 |   |   |
| `client.sprite` |   |   |   |   |   |   |   |   |   |   |   |   |   |   |   |   |   |   | 1 |   |   |
| `client.ui` | 14 | 3 |   | 24 |   | 1 | 1 | 3 |   |   |   |   | 2 |   |   | 2 |   | 25 | 12 | 6 |   |
| `command` | 8 |   | 3 |   |   |   |   |   |   |   |   | 3 | 2 | 2 |   | 7 |   | 3 | 8 | 30 |   |
| `entity` | 4 |   |   |   |   |   |   |   |   |   |   |   |   |   |   |   |   |   | 1 | 10 |   |
| `far` | 3 | 1 |   |   |   |   |   |   |   |   |   |   |   | 1 |   |   |   | 9 | 14 | 1 |   |
| `game` | 1 |   |   |   |   |   |   |   |   |   | 4 |   |   |   |   | 2 |   | 1 | 5 | 6 |   |
| `gametest` | 30 | 5 | 25 | 1 |   |   |   |   |   |   | 4 | 12 | 14 | 21 |   | 16 |   | 15 | 44 | 94 | 1 |
| `god` | 3 |   | 4 |   |   |   |   |   |   |   | 3 | 3 | 2 | 3 |   |   |   | 1 | 8 | 25 |   |
| `mixin` |   |   |   | 6 |   |   | 3 |   |   |   |   |   |   |   |   |   |   |   | 2 |   |   |
| `net` | 13 | 1 |   |   |   |   |   |   |   |   | 1 |   |   | 8 |   | 1 |   |   |   | 20 |   |
| `sandbox` | 3 |   | 1 |   |   |   |   |   |   |   |   |   | 2 |   |   | 1 |   | 2 |   | 5 | 1 |
| `sim` | 1 | 2 |   |   |   |   |   |   |   |   |   |   | 1 | 4 |   | 1 |   | 2 | 5 |   | 1 |
| `worldgen` | 1 |   |   |   |   |   |   |   |   |   |   |   |   |   |   |   |   |   | 1 |   |   |

**双向环（判据：矩阵里 A→B 与 B→A 同时非零，由脚本自算）**

双向环组数：**33**

| A | B | A→B | B→A |
|---|---|---:|---:|
| `(root)` | `build` | 1 | 2 |
| `(root)` | `client` | 2 | 5 |
| `(root)` | `client.ui` | 2 | 14 |
| `(root)` | `command` | 1 | 8 |
| `(root)` | `far` | 1 | 3 |
| `(root)` | `game` | 1 | 1 |
| `(root)` | `sandbox` | 2 | 3 |
| `(root)` | `sim` | 2 | 1 |
| `(root)` | `worldgen` | 1 | 1 |
| `advisor` | `client.ui` | 3 | 3 |
| `advisor` | `net` | 18 | 1 |
| `advisor` | `sim` | 20 | 2 |
| `build` | `sandbox` | 5 | 1 |
| `client` | `client.pixel` | 3 | 10 |
| `client` | `client.render` | 2 | 4 |
| `client` | `client.ui` | 2 | 24 |
| `client.pixel` | `client.ui` | 12 | 1 |
| `client.render` | `client.ui` | 2 | 1 |
| `client.setup` | `client.ui` | 13 | 3 |
| `command` | `game` | 2 | 4 |
| `command` | `god` | 7 | 3 |
| `command` | `net` | 3 | 1 |
| `far` | `sandbox` | 14 | 2 |
| `far` | `sim` | 1 | 1 |
| `game` | `god` | 2 | 3 |
| `game` | `net` | 1 | 8 |
| `game` | `sim` | 6 | 4 |
| `god` | `net` | 1 | 1 |
| `god` | `sandbox` | 8 | 1 |
| `god` | `sim` | 25 | 1 |
| `net` | `sim` | 20 | 2 |
| `sandbox` | `sim` | 5 | 5 |
| `sandbox` | `worldgen` | 1 | 1 |

**各包被多少个包 import**

| 包 | 被依赖包数 | 依赖它的包 |
|---|---:|---|
| `sandbox` | 18 | `(root)`, `build`, `client`, `client.chat`, `client.pixel`, `client.render`, `client.setup`, `client.sprite`, `client.ui`, `command`, `entity`, `far`, `game`, `gametest`, `god`, `mixin`, `sim`, `worldgen` |
| `(root)` | 17 | `build`, `client`, `client.chat`, `client.pixel`, `client.render`, `client.setup`, `client.ui`, `command`, `entity`, `far`, `game`, `gametest`, `god`, `net`, `sandbox`, `sim`, `worldgen` |
| `sim` | 14 | `(root)`, `advisor`, `build`, `client.pixel`, `client.render`, `client.ui`, `command`, `entity`, `far`, `game`, `gametest`, `god`, `net`, `sandbox` |
| `net` | 13 | `advisor`, `client.chat`, `client.pixel`, `client.render`, `client.setup`, `client.ui`, `command`, `far`, `game`, `gametest`, `god`, `sandbox`, `sim` |
| `far` | 12 | `(root)`, `build`, `client`, `client.pixel`, `client.render`, `client.setup`, `client.ui`, `command`, `gametest`, `god`, `sandbox`, `sim` |
| `client` | 8 | `(root)`, `client.chat`, `client.pixel`, `client.render`, `client.setup`, `client.ui`, `gametest`, `mixin` |
| `game` | 8 | `(root)`, `advisor`, `command`, `far`, `gametest`, `god`, `net`, `sim` |
| `build` | 7 | `(root)`, `client.pixel`, `client.setup`, `command`, `gametest`, `god`, `sandbox` |
| `client.ui` | 7 | `(root)`, `advisor`, `client`, `client.chat`, `client.pixel`, `client.render`, `client.setup` |
| `god` | 7 | `client.ui`, `command`, `game`, `gametest`, `net`, `sandbox`, `sim` |
| `advisor` | 6 | `client.chat`, `client.ui`, `far`, `gametest`, `net`, `sim` |
| `client.render` | 5 | `client`, `client.pixel`, `client.setup`, `client.ui`, `mixin` |
| `command` | 5 | `(root)`, `game`, `gametest`, `god`, `net` |
| `entity` | 4 | `client.render`, `command`, `gametest`, `god` |
| `worldgen` | 4 | `(root)`, `gametest`, `sandbox`, `sim` |
| `client.pixel` | 2 | `client`, `client.ui` |
| `client.setup` | 2 | `client.chat`, `client.ui` |
| `client.sprite` | 1 | `client.render` |

`sim` 被 **14** 个包 import（若不计 `(root)` 根目录文件则为 **13** 个）。没有包只被 `sim` 单独依赖，也没有出度为 0 的叶子包——21 个包全部参与至少一条边。

## 超大文件清单

> 本节由 `python tools/audit/package_deps.py` 生成，可复跑；以下为脚本输出原文。行数口径：口径 A = 含空行（等价 `wc -l`），口径 B = 非空行（注释计入）。

口径 A（含空行 > 600）：**29** 个文件。

| 行数（含空行） | 非空行 | 文件 |
|---:|---:|---|
| 2663 | 2398 | `com/yumo233/worldbox/sim/SandboxSim.java` |
| 1805 | 1705 | `com/yumo233/worldbox/client/ui/NameplateRenderer.java` |
| 1330 | 1221 | `com/yumo233/worldbox/build/CityLayout.java` |
| 1315 | 1219 | `com/yumo233/worldbox/client/render/FarSpriteRenderer.java` |
| 1304 | 1220 | `com/yumo233/worldbox/command/WorldBoxCommands.java` |
| 1229 | 1113 | `com/yumo233/worldbox/net/SimSnapshot.java` |
| 1102 | 1022 | `com/yumo233/worldbox/client/ui/TerritoryClaim.java` |
| 1100 | 1026 | `com/yumo233/worldbox/build/CityBuilder.java` |
| 1023 | 931 | `com/yumo233/worldbox/sim/DiplomacyOffice.java` |
| 989 | 898 | `com/yumo233/worldbox/game/GameService.java` |
| 862 | 777 | `com/yumo233/worldbox/client/render/ResidentRenderer.java` |
| 851 | 787 | `com/yumo233/worldbox/god/DisasterService.java` |
| 784 | 713 | `com/yumo233/worldbox/client/ui/DiplomacyScreen.java` |
| 782 | 692 | `com/yumo233/worldbox/client/ui/NameplateLayout.java` |
| 766 | 713 | `com/yumo233/worldbox/gametest/M5GameTest.java` |
| 759 | 673 | `com/yumo233/worldbox/gametest/DiplomacyGameTest.java` |
| 721 | 634 | `com/yumo233/worldbox/client/ui/NameplateTextLayout.java` |
| 718 | 660 | `com/yumo233/worldbox/client/FarTerrainClient.java` |
| 699 | 650 | `com/yumo233/worldbox/gametest/CityBuildGameTest.java` |
| 697 | 617 | `com/yumo233/worldbox/gametest/GodDisasterGameTest.java` |
| 697 | 646 | `com/yumo233/worldbox/gametest/M6GameTest.java` |
| 696 | 648 | `com/yumo233/worldbox/client/ui/AuiHud.java` |
| 681 | 619 | `com/yumo233/worldbox/sim/SimHost.java` |
| 665 | 621 | `com/yumo233/worldbox/client/ui/GodPanel.java` |
| 641 | 574 | `com/yumo233/worldbox/build/CityPlots.java` |
| 636 | 548 | `com/yumo233/worldbox/gametest/GameFramework2GameTest.java` |
| 625 | 572 | `com/yumo233/worldbox/net/SimStateRecord.java` |
| 622 | 509 | `com/yumo233/worldbox/sim/SimRules.java` |
| 616 | 558 | `com/yumo233/worldbox/advisor/AdvisorClient.java` |

口径 B（非空行 > 600）：**24** 个文件；与口径 A 的差集是下列 5 个（非空行未过 600，表内容与口径 A 一致，仅排序键不同）：`build/CityPlots.java`（574）、`gametest/GameFramework2GameTest.java`（548）、`net/SimStateRecord.java`（572）、`sim/SimRules.java`（509）、`advisor/AdvisorClient.java`（558）。

按包分布（口径 A）：`client.ui` 6、`gametest` 4、`sim` 4、`build` 3、`client.render` 2、`command` 1、`net` 1、`game` 1、`god` 1、`client` 1、`advisor` 1，其余 10 个包没有超大文件。

**`0x9E3779B97F4A7C15L` 分布（供二档 [1] 复核）**

| 文件 | 行号 |
|---|---|
| `com/yumo233/worldbox/client/pixel/TerritoryArtLayer.java` | 308 |
| `com/yumo233/worldbox/client/pixel/WarArtGeometry.java` | 263, 295 |
| `com/yumo233/worldbox/client/pixel/WarArtLayer.java` | 468 |
| `com/yumo233/worldbox/client/render/FarSpriteRenderer.java` | 706, 761, 844 |
| `com/yumo233/worldbox/client/setup/PlacementOverlay.java` | 388 |
| `com/yumo233/worldbox/client/sprite/SpriteMath.java` | 96, 104, 247, 315, 326, 333, 456, 458, 507, 533 |
| `com/yumo233/worldbox/client/ui/TerritoryClaim.java` | 605 |
| `com/yumo233/worldbox/client/ui/TerritoryOverlayRenderer.java` | 221 |
| `com/yumo233/worldbox/god/DisasterService.java` | 835 |
| `com/yumo233/worldbox/net/SimSnapshot.java` | 831 |
| `com/yumo233/worldbox/sandbox/TerrainPalette.java` | 131 |
| `com/yumo233/worldbox/sim/ResidentNames.java` | 51 |
| `com/yumo233/worldbox/sim/ResidentPlacement.java` | 50 |
| `com/yumo233/worldbox/sim/SimRules.java` | 553, 570 |

合计 **14 个文件 / 27 处**。

**`mix` / `mix64` 定义（供二档 [1] 复核，共 10 份）**

| 文件 | 签名 |
|---|---|
| `client/pixel/TerritoryArtLayer.java:307` | `mix(long h, long value)` |
| `client/pixel/WarArtLayer.java:467` | `mix(long h, long value)` |
| `client/setup/PlacementOverlay.java:387` | `mix(long h, long value)` |
| `client/ui/TerritoryOverlayRenderer.java:220` | `mix(long h, long value)` |
| `god/GodRecents.java:132` | `mix(long value, long salt)` |
| `net/SimSnapshot.java:830` | `mix(long h, long v)` |
| `client/sprite/SpriteMath.java:95` | `mix64(long value)` |
| `sim/ResidentNames.java:65` | `mix(long z)` |
| `sim/ResidentPlacement.java:57` | `mix(long value)` |
| `sim/SimRules.java:569` | `mix(long seed, long day, int x, int z)` |

`Mth.murmurHash3Mixer` 全仓 **0** 处。

**`Math.sqrt` 调用点（供二档 [5] 复核，共 34 处）**

| 文件:行 | 代码 |
|---|---|
| `client/pixel/SandboxPixelLook.java:220` | `Math.sqrt(r * r + g * g + b * b)` |
| `client/pixel/SandboxPixelLook.java:230` | `Math.sqrt(br * br + bg * bg + bb * bb)` |
| `client/pixel/SandboxPixelLook.java:290` | `Math.sqrt(best)` |
| `client/pixel/WarArtGeometry.java:359` | `Math.sqrt(dx * dx + dz * dz)` |
| `client/render/FarSpriteRenderer.java:523` | `Math.sqrt(dx * dx + dy * dy + dz * dz)` |
| `client/render/FarSpriteRenderer.java:722` | `Math.sqrt(zone.radiusSquared())` |
| `client/render/FarSpriteRenderer.java:731` | `Math.sqrt(zone.radiusSquared())` |
| `client/render/ResidentRenderer.java:278` | `Math.sqrt(distSq)` |
| `client/render/ViewFadeMath.java:53` | `Math.sqrt((double) a * (double) a + 1.0)` |
| `client/render/ViewFadeMath.java:69` | `Math.sqrt((double) x * (double) x + (double) y * (double) y)` |
| `client/render/ViewFadeMath.java:77` | `Math.sqrt((double) x * (double) x + (double) y * (double) y)` |
| `client/setup/ScreenRay.java:160` | `Math.sqrt(x * x + y * y + z * z)` |
| `client/sprite/SpriteMath.java:465` | `Math.sqrt(radial)` |
| `client/sprite/SpriteMath.java:488` | `Math.sqrt(((h >>> 40) & 0xFFFFFFL) / (double) 0x1000000L)` |
| `client/ui/NameplateLayout.java:367` | `Math.sqrt(m)` |
| `client/ui/NameplateLayout.java:409` | `Math.sqrt(Math.max(0.0, halfHeight * halfHeight - dy * dy))` |
| `client/ui/NameplateRenderer.java:860` | `Math.sqrt(sq(...) + sq(...))` |
| `client/ui/NameplateRenderer.java:1432` | `Math.sqrt(Math.max(0F, radius * radius - ya * ya))` |
| `client/ui/NameplateRenderer.java:1433` | `Math.sqrt(Math.max(0F, radius * radius - yb * yb))` |
| `client/ui/ScreenProjector.java:66` | `Math.sqrt(fx * fx + fy * fy + fz * fz)` |
| `client/ui/ScreenProjector.java:82` | `Math.sqrt(rx * rx + ry * ry + rz * rz)` |
| `client/ui/ScreenProjector.java:94` | `Math.sqrt(upx * upx + upy * upy + upz * upz)` |
| `client/ui/ScreenProjector.java:134` | `Math.sqrt(dx * dx + dy * dy + dz * dz)` |
| `client/ui/TerritoryClaim.java:463` | `Math.sqrt(dx * dx + dz * dz)` |
| `command/SandboxTravelCommands.java:130` | `Math.sqrt(dx * dx + dz * dz)` |
| `far/FarTerrainRasterizer.java:145` | `Math.sqrt(r * r + g * g + b * b)` |
| `far/FarTerrainRasterizer.java:256` | `Math.sqrt(fx * fx + fy * fy + fz * fz)` |
| `far/FarTerrainRasterizer.java:264` | `Math.sqrt(rx * rx + rz * rz)` |
| `far/SeamStability.java:37` | `Math.sqrt(dx * dx + dz * dz)` |
| `far/VoxelStyle.java:111` | `Math.sqrt((double) r * r + (double) g * g + (double) b * b)` |
| `gametest/TravelGameTest.java:95` | `Math.sqrt(dx * dx + dz * dz)` |
| `god/DisasterService.java:595` | `Math.sqrt(dx * dx + dz * dz)` |
| `god/DisasterService.java:830` | `Math.sqrt(dx * dx + dz * dz)` |
| `sim/ResidentPlacement.java:45` | `Math.sqrt(unit(cityId, residentId, 1))` |

其中课本式二维 `x*x + y*y` 形状：**8** 处（`WarArtGeometry:359`、`TerritoryClaim:463`、`SandboxTravelCommands:130`、`FarTerrainRasterizer:264`、`SeamStability:37`、`TravelGameTest:95`、`DisasterService:595`、`DisasterService:830`）。其余 26 处是三维距离、单参开方、颜色向量长度或圆截面几何，不属于本项。

## 没查到的 / 不确定的

- **未执行任何构建或测试**：按任务要求一条 gradle 命令都没跑，`gradlew build` / `test` / `runClient` / `runData` / GameTest 全部未执行。因此本报告全部结论只来自静态阅读，**没有任何一条经过编译或运行时验证**；`src/test` 里那 107 个测试是否真的全绿、`worldbox.mixins.json` 在专用服务端是否真的干净启动，都未实测。
- **未读图片、未解压 jar、未反编译**：所有 sprite / 贴图 / 图标相关判断只基于代码中的资源路径与常量，画面效果完全没有验证。`docs/debug_shots/` 下的截图也没看。
- **客户端静态缓存断开连接后是否清理，未查清**：`advisor/AdvisorClient.java:81-95`（`WAITING`/`DETACHED`/`OUTBOUND`/`selfPolityId`）、`advisor/PendingOrders.java:38-41`、`client/render/FarSpriteRenderer.java:132,135`（`LOD_BY_CITY`/`HOUSE_BLOCKS_BY_CITY`）、`client/render/ResidentRenderer.java:227`、`client/FarTerrainClient.java:75-113` 都是非 final 静态，我没能定位到明确的客户端断开清理钩子，但也没能证明它们一定泄漏（可能由后续赋值自然覆盖）。**这条不下结论。**
- **`sim → net` 与 `net → sim` 的方向是否有意**：`net/SimSnapshot` 是 DTO 却住在一个反向依赖 `sim` 20 次的包里，看起来应该是 `sim` 依赖 `net`（事实也是 2 次）而 `net` 不该反向 20 次，但我没读到具体那 20 处是哪种用法，无法判断是 DTO 组装还是别的原因，**只记录现象**。
- **没有量化复杂度**：未统计圈复杂度、方法长度分布、重复代码块。二档 [1] 的十份重复、二档 [5] 的 34 处 `Math.sqrt` 都是脚本按函数名 / 调用点文本机械匹配得出的，函数体是否逐字相同只做了人工抽查，不排除还有未识别的重复。
- **`sandbox/SandboxHeightmap.java:95-162` 的自造二进制格式**（`MAGIC` / `size` / `seaLevel` 手写 `putInt`）我只看到读写两侧，没确认是否有版本号与尺寸校验，未列为问题也未列为已做对。
- 未检查 `src/main/resources` 下的数据包、语言文件与 `assets` 结构；`Command` 树的实际注册与权限判定只核到 Brigadier 构造处（`client/ViewCommands.java:35` 起、`command/WorldBoxCommands.java`），未逐个验证叶子节点的 `requires`。
- **本轮的聚合数字与全部 `path:line` 引用都来自 `tools/audit/package_deps.py`、`tools/audit/facts.py`、`tools/audit/check_citations.py` 三个脚本的机械输出**（前两个的输出已全文粘在上面对应小节，可 `python tools/audit/package_deps.py` 复跑）；这三个脚本本身没有经过第三方评审，脚本里的口径定义（尤其"包"的划分、`import` 计数是否去重、行数口径 A/B）可能与别的统计工具不同，引用这些数字时请以脚本原文为准，不要凭记忆。
