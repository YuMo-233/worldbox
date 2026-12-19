# 开发者性能模组档（REPORT-perfmods）

> 分支：`YuMo/perf-mods-worldbox`（基于 `master` / `34751d4`，收工前 rebase 到 `5f87bfe`）
> 日期：2026-12-04
> 环境：Windows 11 + Git Bash + JDK 21（`C:/Program Files/Java/jdk-21.0.11`）+ Gradle 9.2.1
> Minecraft 1.21.1 / NeoForge 21.1.268 / ModDevGradle 2.0.149
> 本仓库没有远程（`git remote -v` 为空），分支只留在本地。

## 一句话

`./gradlew runClient` 现在默认带 **Sodium + FerriteCore + C2ME** 启动，加 `-PnoPerfMods` 一键回到纯净环境；
发布 jar 在两档下**逐字节相同**（104,207 B / sha256 `0a7132d0…89dcde0ab9`，`META-INF/jarjar/` 仍是 0，
jar 内性能模组条目 0）。8 条 GameTest 在性能档下**全绿**，1024×1024 沙盘（4096 区块）在 C2ME 并行生成下没出问题。

## 怎么用

两档都需要 ArchiGenX。先在仓库根目录运行 `bash scripts/fetch-archigenx.sh`，将校验过的 jar 下载到 `libs/`；`-PnoPerfMods` 只关下面三个性能模组，不会关掉 ArchiGenX。下文实测读数对应报告开头记录的检出版本。

```bash
./gradlew runClient                  # 客户端：Sodium + FerriteCore + C2ME
./gradlew runData                    # 数据生成：FerriteCore + C2ME（无 Sodium）
./gradlew runGameTestServer          # 游戏测试服：FerriteCore + C2ME（无 Sodium）
./gradlew runServer                  # 专用服务器：FerriteCore + C2ME（无 Sodium）

./gradlew runClient -PnoPerfMods     # 逃生开关：三个模组全部不加载，回到纯净环境
```

`-PnoPerfMods` 只影响 `run*` 任务，对 `build` / `publishToMavenLocal` 没有任何影响
（P1 已实测两档产物逐字节相同）。它存在的唯一目的是：门禁红了的时候用来归因——
「是我们的 bug，还是优化模组的锅」。**不是**用来长期停留在纯净档的。

一个副作用要说清楚：`-PnoPerfMods` 是 Gradle 属性，IDE（IntelliJ 的 ModDevGradle 运行配置）
直接点绿色三角跑客户端时拿不到这个参数，所以 IDE 里默认也是性能档。要在 IDE 里关，
得在 IDE 的 Gradle 运行配置里加 `-PnoPerfMods`，或者临时往 `gradle.properties` 里加一行
`noPerfMods=true`（记得删）。

另外，worldbox 是 **yumoai 的使用方**：`implementation "com.yumo233:yumoai:1.0.2"` 走 mavenLocal，
跑之前先在 yumoai 工程执行过 `./gradlew publishToMavenLocal`（本机 1.0.0 / 1.0.1 / 1.0.2 都在）。
这一行本次**一个字没动**。

## 技术路线

### 硬约束与落点

| 约束 | 落法 |
|---|---|
| 不许 `implementation` | 三个模组都不在 `compileClasspath` 上，业务代码碰不到它们（编译通过即证明） |
| 不许进 `jarJar` | 本仓库本来就没有 `jarJar` / `aiLibs` 段；改完 `META-INF/jarjar/` 仍是 **0** |
| 不许出现在发布 jar | `unzip -l build/libs/worldbox-1.0.0.jar \| grep -icE 'sodium\|ferrite\|c2me'` = 0 |
| Sodium 仅客户端 | 只挂 `clientAdditionalRuntimeClasspath`，server / gameTestServer / data 的 classpath 里没有它 |
| 两档 jar 完全一样 | 两档 clean build 出的 jar 与改动前基线三份 `cmp` = IDENTICAL |
| 不动 yumoai 那几行 | `implementation "com.yumo233:yumoai:1.0.2"` 原样保留 |
| 不动顶部 forgecdn 重定向块 | `build.gradle` 14–23 行一个字节没动 |

### 为什么分成两种配置（这是本次最费劲的地方）

直觉写法是把三个模组全塞进 ModDevGradle 的 per-run 配置：

```groovy
clientAdditionalRuntimeClasspath          "maven.modrinth:sodium:…"
clientAdditionalRuntimeClasspath          "maven.modrinth:ferrite-core:…"
clientAdditionalRuntimeClasspath          "maven.modrinth:c2me-neoforge:…"
```

**这样写，只有 Sodium 能加载，FerriteCore 和 C2ME 根本不出现。**
ModDevGradle 的 `<runName>AdditionalRuntimeClasspath` 最终只写进 `-DlegacyClassPath.file`，
那批 jar 不在游戏 JVM 的 `-cp` 上，FML 的 `UserdevLocator` 扫不到它们
（`DevEnvUtils.findFileSystemRootsOfFileOnClasspath` 只看上下文类加载器）。

唯一例外是**自带 `IModFileCandidateLocator` 的模组**——Sodium 正是如此
（`net.caffeinemc.mods.sodium.service.SodiumServiceModLocator`，ServiceLoader 注册），
它能在 legacy classpath 里自己把自己捞出来。FerriteCore / C2ME 没有自带 locator，必须走 `localRuntime`：

```
localRuntime -> sourceSet.runtimeClasspath（本仓库 build.gradle 里本来就有
                configurations { runtimeClasspath.extendsFrom localRuntime }）
             -> JavaExec 的真实 -cp -> UserdevLocator 可见
```

所以最终分发是：

```groovy
if (perfModsEnabled) {
    clientAdditionalRuntimeClasspath "maven.modrinth:sodium:${perf_sodium_version}"
    localRuntime "maven.modrinth:ferrite-core:${perf_ferritecore_version}"
    localRuntime "maven.modrinth:c2me-neoforge:${perf_c2me_version}"
}
```

Sodium 是 client-only（`mods.toml` 里 `side = "CLIENT"`），进专用服务器会崩，所以只有 client run 带它；
server / gameTestServer / data 只带 FerriteCore + C2ME。

一条实测教训：**第一次跑 perf 档客户端时，日志尾部出现 `Gradle build daemon has been stopped: stop command received`，
整个 `runClient` 被别人的 `gradlew --stop` 带走了**（这台机器同时有别的 Gradle 构建在跑，daemon 是共享的）。
后面统一用 `--no-daemon` 跑客户端，就没再被牵连。

### 发布 jar 为什么不会变

三条模组只加在 `clientAdditionalRuntimeClasspath` / `localRuntime` 两个配置里，这两个配置都不参与
`jar` / `jarJar` / `publish`。所以两档 `build` 出来的 jar 逐字节相同，玩家拿到的永远是纯净 jar
（P1 实测，连改动前的基线都一起比了）。

## 三个模组的精确版本

| 模组 | 坐标 | 版本（Modrinth `version_number`） | 端 |
|---|---|---|---|
| Sodium | `maven.modrinth:sodium` | `mc1.21.1-0.8.13-neoforge`（Mod List 显示 `0.8.13+mc1.21.1`） | 仅客户端 |
| FerriteCore | `maven.modrinth:ferrite-core` | `7.0.3-neoforge`（`7.0.3`） | 双端 |
| C2ME | `maven.modrinth:c2me-neoforge` | `0.4.0-alpha.0.124+1.21.1` | 双端（客户端一起测） |

版本号写在 `gradle.properties` 的 `perf_sodium_version` / `perf_ferritecore_version` / `perf_c2me_version`，
旁边附了 Modrinth 取版本接口：

```
https://api.modrinth.com/v2/project/<slug>/version?game_versions=%5B%221.21.1%22%5D&loaders=%5B%22neoforge%22%5D
```

仓库来自 `https://api.modrinth.com/maven`，在 `build.gradle` 的 repositories 里只对 `maven.modrinth` 组生效
（`content { includeGroup 'maven.modrinth' }`），不影响其他依赖的解析顺序。
注意 FerriteCore 的 artifact 是 `ferrite-core`，不是 `ferritecore`。

## P1 — 纯净档与性能档打的 jar 逐字节相同

```bash
./gradlew clean build --console=plain                          # 性能档
cp build/libs/worldbox-1.0.0.jar .tmp-perf/perf.jar
./gradlew clean build -PnoPerfMods --console=plain             # 纯净档
cp build/libs/worldbox-1.0.0.jar .tmp-perf/pure.jar
```

| 文件 | 字节数 | sha256 | `META-INF/jarjar/` | `sodium\|ferrite\|c2me` |
|---|---|---|---|---|
| 改动前基线（`master` 直接 build） | 104,207 | `0a7132d05d7fe7cf6b9f4d47e1500c1cb2369ec2a3d5924e2e5db589dcde0ab9` | 0 | 0 |
| 性能档 | 104,207 | 同上 | 0 | 0 |
| 纯净档 | 104,207 | 同上 | 0 | 0 |

`cmp .tmp-perf/{baseline,perf,pure}.jar` 三对全部 `IDENTICAL`。

依赖解析（`./gradlew dependencies --configuration runtimeClasspath`）：

- 性能档：`maven.modrinth:ferrite-core:7.0.3-neoforge`、`maven.modrinth:c2me-neoforge:0.4.0-alpha.0.124+1.21.1`
- 纯净档：同一条命令 0 命中
- `clientAdditionalRuntimeClasspath`：`maven.modrinth:sodium:mc1.21.1-0.8.13-neoforge (n)`（未解析标记属正常）

`src/generated/resources/.cache` 这个坑本仓库不存在：`build.gradle` 的 sourceSets 已经
`exclude("src/generated/**/.cache")`，所以 runData 之后的空目录不会被打进 jar，P1 前后不需要额外 `rm -rf`。

## P2 — 默认档读到三个模组版本；关掉后三个都没有

### 默认档：`./gradlew runClient --no-daemon --console=plain`

日志 2,324 行，Mod List **32** 条，`mc.mods` count=32，`grep -cE 'ferritecore|c2me|sodium'` = **1237**：

```
Sodium 0.8.13+mc1.21.1 (sodium)
Ferrite Core 7.0.3 (ferritecore)
Concurrent Chunk Management Engine 0.4.0-alpha.0.124+1.21.1 (c2me)
  … 另外 20 个 c2me 子模块（base / client_uncapvd / notickvd / opts_dfc / opts_worldgen_vanilla /
     rewrites_chunk_system / threading_lighting …）
Forgified Fabric API 4 条（Sodium/C2ME 的运行依赖）
Minecraft 1.21.1 / NeoForge 21.1.268 / WorldBox 1.0.0 / Yumo AI 1.0.2 / ApricityUI 1.3.2 / AI Scaffold 1.0.0
```

`Found valid mod file …-sodium-0.8.13+mc1.21.1-mod.jar`、`ferrite-core-7.0.3-neoforge.jar`、
`c2me-neoforge-0.4.0-alpha.0.124+1.21.1.jar` 三条都出现在 `ModFileInfo/LOADING` 里。

### 纯净档：`./gradlew runClient -PnoPerfMods --no-daemon --console=plain`

日志 767 行，Mod List **6** 条，`mc.mods` count=6，同一条 grep = **0**：

```
AI Scaffold 1.0.0 (aiscaffold)   ← P4/P5 用的工具，两档都装
ApricityUI 1.3.2 / Minecraft 1.21.1 / NeoForge 21.1.268 / WorldBox 1.0.0 / Yumo AI 1.0.2
```

`ERROR|Exception` 计数：性能档 19 条、纯净档 13 条。差的 6 条全是 Sodium 兼容 mixin 的
`Error loading class`（WARN 级 ClassNotFoundException）：starlight 的 `SchedulingUtil`、
`ChunkSystemHooks`、`me.jellysquid…SodiumGameOptionPages`、`net.caffeinemc…SodiumGameOptionPages`、
`UserConfigCategories`、vulkanmod `Options`。纯净档 0 条。两档都有的是既有噪音：
ApricityUI 的 `SKILL.md` invalid path 10 条、worldbox 缺 `example_block` / `example_item` 模型 3 条。

## P3 — `runData` 与 `runGameTestServer` 两档各跑一次，输出并列

### `runData`

| | 默认档 | 纯净档 |
|---|---|---|
| 结果 | `BUILD SUCCESSFUL`，EXIT=0，18s | `BUILD SUCCESSFUL`，EXIT=0，13s |
| Mod List 条数 | 27（无 Sodium） | 6 |
| `grep -cE 'ferritecore\|c2me\|sodium'` | **694** | **0** |

### `runGameTestServer`（8 条用例，两档都跑）

| | 默认档 | 纯净档 |
|---|---|---|
| 结果 | `All 8 required tests passed :)`，EXIT=0 | `All 8 required tests passed :)`，EXIT=0 |
| 耗时 | 49.18 s（第二次 45.24 s） | 49.76 s（第二、三次 47.81 s / 47.28 s） |
| Mod List 条数 | 27 | 6 |
| `grep -cE 'ferritecore\|c2me\|sodium'` | **900** | 第一次 21（全是 `c2me (… -> MISSING)` 的版本差异 WARN，见下）、第二次 **0** |
| 日志行数 | 1,615 | 526（第二次 496） |

纯净档第一次那 21 条命中是 `version differences that were not resolved` 的 WARN
（`c2me (... -> MISSING)` / `ferritecore (version 7.0.3 -> MISSING)`），原因是 `run/config` 里还留着
性能档上一次写的配置引用；紧接着重跑一次就 0 命中，说明是配置残留，不是模组被加载了。
**没有为此改任何测试或配置。**

### 8 条用例逐条并列（数字照抄，不改测试）

| 用例 | 默认档（Sodium + FerriteCore + C2ME） | 纯净档 |
|---|---|---|
| `far_mesh_shots_and_colors` | PASS，16 块区域，1,166,279 四边形 / 2,105,008 顶点 / 6,997,674 索引，建网格 **214 ms** | PASS，同 16 块区域 / 同 1,166,279 四边形 / 2,105,008 顶点 / 6,997,674 索引，建网格 **189 ms** |
| `far_mesh_height_matches_terrain` | PASS，高度图生成 **63 ms**，12 点最大差 1 格 | PASS，高度图生成 **94 ms**，12 点最大差 1 格，12 点取值逐点相同 |
| `far_mesh_build_count_stable` | PASS，剔除演练 50 轮 / 800 块换索引，网格构建次数 **1** | PASS，同 50 轮 / 800 块 / 构建次数 **1** |
| `sandbox_border_rim_placed` | PASS，镶边 156 个区块，西 5/5、东 5/5 抽样命中 | PASS，同 156 区块、同 5/5、5/5 |
| `sandbox_commands_registered` | PASS | PASS |
| `sandbox_terrain_has_relief` | PASS，中心 y=71；8 点 `[65,68,73,74,71,74,71,75]` 极差 10；全盘 **y∈[57,88]**，最高在 `712,88,776`；有水 85 列 = 8.30%；直方图 `56-59:11 60-63:47 64-67:144 68-71:296 72-75:298 76-79:188 80-83:39 88-91:1` | PASS，中心 y=71；8 点同上；全盘 **y∈[57,93]**，最高在 `128,93,768`；有水 85 列 = 8.30%；直方图 `56-59:11 60-63:49 64-67:142 68-71:296 72-75:298 76-79:186 80-83:39 88-91:2 92-95:1` |
| `far_mesh_heightmap_packing` | PASS，1024×1024 原始 3,145,742 B → 压缩 255,718 B（8.1%），生成 58 ms + 打包 139 ms = **197 ms** | PASS，同 3,145,742 B → 255,718 B（8.1%），生成 59 ms + 打包 120 ms = **179 ms** |
| `sandbox_outside_board_is_void` | PASS | PASS |

高空图颜色族两档完全一致：`{SAND=52460, GRASS=447178, FOREST=328474, ROCK=16000, WATER=64445}`，
棋盘外纯黑虚空占 11.0%。也就是说**远景网格的几何量与配色在性能档下没有变化**，变的只有耗时。

### 唯一一条真实差异：C2ME 的密度函数编译器改了地形极值

`sandbox_terrain_has_relief` 的全盘扫描结果在两档之间**稳定不同**：

| | 默认档 | 纯净档 |
|---|---|---|
| 地面范围 | `y∈[57, 88]` | `y∈[57, 93]` |
| 最高点 | `712, 88, 776` | `128, 93, 768` |
| 88–91 桶 | 1 列 | 2 列 |
| 92–95 桶 | 无 | 1 列 |

两次默认档跑出来数字完全一致（确定性），纯净档内部也确定（只在 56–67 的低桶有 ±2 的抖动）。
**两档都满足断言**：`boardMax ≤ 95`、`boardMin ≥ 50`、极差 ≥3、≥90% 的列落在 y=60~91、有水比例 8.30% 在 1%~70% 内。
所以两档都是 PASS，**没有为了变绿去改测试**。

隔离实验（都是默认档，依次去掉一个变量）：

1. **只用 FerriteCore、去掉 C2ME** → 结果与纯净档完全相同（`y∈[57,93]`，最高 `128,93,768`，88–91:2、92–95:1）；
2. **保留 C2ME，但把 `run/config/c2me.toml` 的 `[vanillaWorldGenOptimizations] useDensityFunctionCompiler = "false"`** → 也变成 `y∈[57,93]`、最高 `128,93,768`；
3. 两次实验 8 条测试都仍然全绿。

结论：差异来自 **C2ME 的 DFC（Density Function Compiler）**，它把原版噪声函数编译成并行友好的形式，
极值细节随之改变；不是 FerriteCore，也不是世界生成坏了。这条正是本仓库 P3 要看的点：
**1024 沙盘（4096 区块）在 C2ME 并行生成下没有区块空洞、没有异常、8 条测试全过**，
但「生成结果与纯净档逐格一致」这个更强的性质**不成立**——如果以后有逐格对拍的测试，性能档会红，
到时候要么接受差异、要么在测试里钉 `useDensityFunctionCompiler=false`，别直接改断言。

### `runServer` 的 classpath

没有真的起一个专用服务器；只从依赖解析确认 `localRuntime`（FerriteCore + C2ME）会进 `runtimeClasspath`，
而 Sodium 不在里面（它只在 `clientAdditionalRuntimeClasspath`）。真起服务器属于「没验」，见下节。

## P4 — 性能档下客户端画面、沙盘远景网格、视频设置

**验了。** 截图都在 `docs/debug_shots/`（`docs/debug_shots/` 在 `.gitignore` 里，不进版本库）。
本仓库自己不提供 HTTP 接口，所以和 yumoai 一样往 `run/mods/` 放了
`aiscaffold-1.0.0.jar`（185,425 B，mc-ai-scaffold 的构建产物，端口 **25606**，配置在
`run/config/aiscaffold-common.toml`；注意文件名是 `aiscaffold-common.toml`，写成 `aiscaffold.toml` 不生效，会回退默认 25599）。

| 截图 | 内容 |
|---|---|
| `worldbox-perf-01-world.png` | 出生点世界正常渲染：天空在上、快捷栏在下、十字准星、云、树、红蘑菇块；854×480，非黑 99.0% |
| `worldbox-perf-02-sandbox.png` | `/worldbox enter` 后沙盘 y=40 视角，屏幕上有「远景网格高度图：1024×1024，原始 3145742 字节 → 压缩 255973 字节（8 片）」和「已进入世界盒子沙盘 1024×1024（上帝视角）」 |
| `worldbox-perf-03-sandbox-top.png` | 传送到 y=220 俯视整块 1024 棋盘：远景网格彩色地形、棋盘外黑虚空、石砖镶边都在；710,085 B |
| `worldbox-perf-04-sodium-video.png` | 视频设置打开的是 `net.caffeinemc.mods.sodium.client.gui.VideoSettingsScreen`：侧栏 Sodium 0.8.13 / General / Quality / Performance / Advanced，右侧 Render Distance 12 chunks 等 Sodium 自己的选项 |

纯净档同场景对照：

| 截图 | 内容 |
|---|---|
| `worldbox-pure-01-world.png` | 世界正常渲染（同 seed 不同出生点，属正常） |
| `worldbox-pure-02-sandbox.png` | 沙盘 y=40 视角，同样的进入提示 |
| `worldbox-pure-03-sandbox-top.png` | y=220 俯视 1024 棋盘；740,727 B |
| `worldbox-pure-04-vanilla-video.png` | 视频设置是原版 `net.minecraft.client.gui.screens.options.VideoSettingsScreen`（FOV / Difficulty / …），没有 Sodium 条目 |

两档俯视图的构图一致（同一块棋盘、同样的颜色族、同样的黑虚空比例），但**没有做像素级比对**：
远景网格是自定义渲染，截图时的视角 yaw/pitch 与云的随机相位都会让像素不同，报告只说「都渲染出来了」。

进沙盘的链路是：`POST /api/call {"name":"client.command","args":{"command":"/worldbox enter"}}`
→ 服务端把玩家切旁观者、传送到中心上方 40 格、发整块高度图
→ 客户端建远景网格。也就是说 **C2ME 并行生成 + Sodium 渲染 + worldbox 自己的网格渲染这三条同时在跑**，
画面正常、没有崩溃、没有区块空洞（截图里地形连续）。

## P5 — `/api/screen/shot` 返回非全黑 PNG

**验了。** 性能档客户端跑着的时候：

```
$ curl --ssl-no-revoke -s -o docs/debug_shots/worldbox-perf-01-world.png http://127.0.0.1:25606/api/screen/shot
HTTP 200
```

| 指标 | 值 |
|---|---|
| 字节数 | **298,189** |
| 尺寸 | **854 × 480** |
| 平均 RGB | `[111.1, 133.8, 141.0]` |
| 非黑像素（不是 `(0,0,0)`） | **405,494 / 409,920 = 99.0%** |

同一次运行里的沙盘俯视图 710,085 B、非黑 99.4%；纯净档世界 263,685 B、非黑 99.0%。
图都是白天世界 + HUD + 准星，**非全黑、非倒置**。这也说明 Sodium 换了渲染后端之后，
读主渲染目标颜色附件这条路仍然拿得到正确画面。

## 这个档测不出来的东西

老实列，别把「没验」写成「应该没问题」：

1. **真实整合包环境**。本档只装 3 个模组（外加 yumoai / ApricityUI / aiscaffold）。
   玩家实际环境是几十上百个模组、可能还叠 Iris/光影、别的优化模组（Embeddium、ModernFix、BadOptimizations…）。
   Sodium 的 `mods.toml` 明确写着与 embeddium 不兼容，这类冲突本档一律测不出来。
2. **收益的量化**。没测 FPS、1% low、内存峰值、区块加载耗时。原因有两个：一是本机同时还有别的
   Minecraft 客户端/沙盘工作流在跑，抢 GPU 和内存，测出来不准；二是这类数字要在固定场景、固定视距、
   固定存档下对比才有意义，不是「装上去看一眼」能得出的。本报告只证明「装上去不崩、跑得过 8 条 GameTest」，
   **不证明变快**。
3. **C2ME 长时间跑图的边界**。C2ME 主要是并发世界生成/区块 IO 重写，它的问题（区块空洞、
   `ConcurrentModificationException`、长时间后线程池退化）要在长时间、大范围跑图后才暴露。
   本次只跑了 8 条 GameTest（含一次 1024 棋盘全量扫描）和一次进沙盘看画面，没做几十分钟的连续跑图、
   没做存档兼容性回归。
4. **专用服务器真跑**。没有真的起一个 dedi 服务器让多人连进去。server 端 classpath 只从依赖解析推断
   （FerriteCore + C2ME 在、Sodium 不在）。多人、玩家加入/离开、跨维度传送、`/worldbox enter` 在多人下
   的旁观者切换都没测。
5. **C2ME 的 `notickvd` / `uncapvd` 分支**。这两个子模块加载了（Mod List 里有），但 ADR 0002 已经取消
   「整块沙盘强制加载」，沙盘区块是按需加载的，所以这两条分支在本次测试里**基本没被触发**。
   要验得手动改 `run/config/c2me.toml` 再跑，本报告没做。
6. **Sodium 与光影（Iris/ShaderPack）**。没装 Iris，没测光影开启后 Sodium 的渲染路径。
7. **远景网格与 Sodium 的像素级一致性**。两档俯视图构图一致，但没做逐像素比对；
   Sodium 的顶点压缩/剔除策略理论上会和原版渲染有细微差异，没量化。
   同样，网格在极端视距（>12 区块）、棋盘边缘侧壁、贴图接缝处的表现没逐个看。
8. **Sodium 下 ApricityUI（AUI）的深度交互**。只验了「打开 ESC 菜单 / 选项 / 视频设置 / 进沙盘画面」。
   没验：AUI 面板的鼠标滚动、拖拽、面板内点击按钮、GUI scale 换值（本次固定 scale 2.0）、
   窗口拉伸/全屏切换、多显示器。
9. **性能档下的 AI 流式回复**。本机没有 `llama-server.exe` 和模型文件，没有触发 yumoai 的对话链路。
   Sodium 下流式逐字渲染、字数多时的重排，**没验**。
10. **CI**。本报告的两档对照是本机实测，不是 CI 结果。`.github/workflows/build.yml` 的 `build` 和 `game-test` 作业都先下载 ArchiGenX；`game-test` 会起游戏测试服，但不能替代 `runClient` 的客户端验收。
11. **macOS / Linux 客户端**。Sodium 的渲染后端、C2ME 的线程调度在不同平台行为不同，
    本次只在 Windows 11 的机器上跑过。
12. **C2ME 是 alpha 通道**。1.21.1 上它没有 release 版本，钉的是 `0.4.0-alpha.0.124`。
    alpha 意味着上游自己都不承诺稳定，哪天它出问题，不该记到 worldbox 头上——这也是 `-PnoPerfMods` 存在的意义。
13. **C2ME 与世界生成结果逐格一致**。P3 已经证明 DFC 会改地形极值（88 vs 93）。
    也就是说「装了性能档，世界还是原来那个世界」这句话**不成立**。存档跨档互读、
    同一 seed 下两档地形逐格对拍，都没做。
14. **退出重进 / 反复启动**。没做「装模组情况下连开连关 10 次」的稳定性回归。
    中途还遇到一次 Gradle daemon 被别人的 `--stop` 干掉，说明这类共享资源问题不在模组本身，但也没系统测。
15. **沙盘尺寸 2048 及其他 `-Dsandbox.size` 值**。本次只在默认 1024 下跑了两档。
    2048 在纯净档有历史记录（`docs/reports/far-mesh-v1.md`），**性能档下的 2048 没跑过**。

## 复现命令

```bash
bash scripts/fetch-archigenx.sh
# P1：两档 jar 逐字节对比
./gradlew clean build --console=plain
cp build/libs/worldbox-1.0.0.jar /tmp/perf.jar
./gradlew clean build -PnoPerfMods --console=plain
cp build/libs/worldbox-1.0.0.jar /tmp/pure.jar
cmp /tmp/perf.jar /tmp/pure.jar && echo IDENTICAL
unzip -l /tmp/perf.jar | grep -c "META-INF/jarjar/"          # 0
unzip -l /tmp/perf.jar | grep -icE 'sodium|ferrite|c2me'      # 0

# P2：客户端两档（--no-daemon 免被别人的 gradlew --stop 牵连）
./gradlew runClient --no-daemon --console=plain                     # 日志 Mod List 应含三个模组
./gradlew runClient -PnoPerfMods --no-daemon --console=plain        # 三个模组 0 命中

# P3：数据生成 / 游戏测试服两档
./gradlew runData --console=plain
./gradlew runData -PnoPerfMods --console=plain
./gradlew runGameTestServer --console=plain
./gradlew runGameTestServer -PnoPerfMods --console=plain

# P4 / P5 需要客户端真的跑起来：
#   1. 往 run/mods/ 放 aiscaffold-1.0.0.jar
#   2. run/config/aiscaffold-common.toml 里 [http] port = 25606
#   3. ./gradlew runClient --no-daemon --console=plain
#   4. 造世界 + 进沙盘 + 截图：
printf '{"name":"client.createWorld","args":{"seed":"12345","gamemode":"creative"}}' > /tmp/w.json
curl -s --ssl-no-revoke -X POST --data-binary @/tmp/w.json http://127.0.0.1:25606/api/call
curl -s --ssl-no-revoke -X POST --data-binary '{"name":"client.command","args":{"command":"/worldbox enter"}}' http://127.0.0.1:25606/api/call
curl -s --ssl-no-revoke -o shot.png http://127.0.0.1:25606/api/screen/shot
```

所有原始日志留在 `.tmp-perf/logs/`（未提交，`.tmp-perf/` 已在 `.gitignore`）：
两档 build / runData / runGameTestServer / runClient 日志、两条隔离实验日志、jar 三份副本。

## 改动清单

| 文件 | 改了什么 |
|---|---|
| `build.gradle` | repositories 里 Aliyun 之后、mavenCentral 之前加 Modrinth 镜像（`content { includeGroup 'maven.modrinth' }`）；dependencies 之前加 `def perfModsEnabled = !project.hasProperty('noPerfMods')` 和说明注释；dependencies 里 yumoai 那行之后加 `if (perfModsEnabled) { … }` 三条（Sodium → `clientAdditionalRuntimeClasspath`，FerriteCore/C2ME → `localRuntime`） |
| `gradle.properties` | 末尾三条版本号 `perf_sodium_version` / `perf_ferritecore_version` / `perf_c2me_version`，附 Modrinth 取版本接口注释 |
| `.gitignore` | 加 `.tmp-perf/`（`docs/debug_shots/` 本来就有） |
| `GATES.md` | 新增「开发性能模组档（P1–P5）」一节：三道模组版本、P1–P5 表格与实测数字、8 条 GameTest 并列表、DFC 差异与隔离实验、客户端门禁怎么跑、复跑命令 |
| `docs/reports/perf-mods.md` | 本文件 |

没动：`src/`、`docs/adr/`、`CONTEXT.md`、`docs/debug_md/`、`build.gradle` 顶部 forgecdn 重定向块、
`implementation "com.yumo233:yumoai:1.0.2"` 那一行。

`docs/debug_shots/*.png` 是 P4 截图，按 `.gitignore` 不进版本库。
