# GATES — 小游戏mod（WorldBox · NeoForge 1.21.1）

> 验收合同。每条 = 跑什么命令 + 期望什么。派活时原样抄进 spec，交活后自己复跑一遍。
> 自动验不了的（画面、手感、游戏内效果）必须明说，不许假装验过。
> AI 对话相关的验收（V 面板、流式中文、HUD、llama-server 回收、`/v1/messages` 等）已随核心模组迁到 yumoai 的 GATES.md；worldbox 这边只留构建 / 打包 / 元数据 / 依赖解析。

- [x] G1: 能编译打包（防改坏构建）
  CHECK: ./gradlew build --console=plain
  EXPECT: 包含 "BUILD SUCCESSFUL"
  CWD: .

- [x] G2: 产物 jar 确实生成（防只编译不出包）
  CHECK: ls build/libs/worldbox-*.jar
  EXPECT: 存在
  CWD: .

- [ ] G3: 数据生成器能跑通（改了注册表/方块/物品/配方后必跑）
  CHECK: ./gradlew runData --console=plain
  EXPECT: 包含 "BUILD SUCCESSFUL"
  CWD: .

- [x] G4: 模组元数据展开正确（防 ${mod_version} 之类占位符没替换）
  CHECK: unzip -p build/libs/worldbox-1.0.0.jar META-INF/neoforge.mods.toml
  EXPECT: 包含 "version=\"1.0.0\""，且包含 "modId=\"yumoai\""
  CWD: .

- [x] G5: yumoai 依赖能解析（防坐标写错 / 忘了 publishToMavenLocal）
  CHECK: ./gradlew dependencies --configuration runtimeClasspath --console=plain
  EXPECT: 包含 "com.yumo233:yumoai:1.0.0"
  CWD: .

## 打包自检：worldbox 只当使用方，自己不嵌任何 jar

- CHECK: unzip -l build/libs/worldbox-1.0.0.jar | grep -c "META-INF/jarjar/"
  EXPECT: 输出 0（第三方库由 yumoai 的 jarJar 负责，worldbox 不重复嵌）

## 当前状态（2026-12-04，接入 yumoai 之后）

- G1 / G2 / G4 / G5 全绿；G3 红。红的原因不在 worldbox：yumoai 的 jarJar 里嵌的库
  和游戏自带的模块撞名，`./gradlew runData` 在 ModLauncher 建模块层时就抛
  `java.lang.module.ResolutionException`，挂在 `cpw.mods.modlauncher.ModuleLayerHandler.buildLayer`，
  一个 mod 的类都还没加载。两轮的情况：
  - yumoai 1.0.0：内嵌 `META-INF/jarjar/slf4j-api-2.0.16.jar`（anthropic-java 的传递依赖），
    NeoForge 自带 `slf4j-api-2.0.9`，模块名都叫 `org.slf4j`，报
    `Module io.opentelemetry.api reads more than one module named org.slf4j`。
  - yumoai 1.0.1 已排除 slf4j（jarjar 条目 28→27，jar 里不再有 slf4j-api），但撞上下一个：
    内嵌 `error_prone_annotations-2.50.0.jar`（模块名 `com.google.errorprone.annotations`）
    对 NeoForge 自带的 `error_prone_annotations-2.18.0.jar`（同名模块），报
    `Module okio reads more than one module named com.google.errorprone.annotations`。
  - 用 `ModuleFinder` 把游戏 classpath（`build/moddev/dataLegacyClasspath.txt`，107 个 jar）
    与 yumoai 1.0.1 内嵌的 25 个 jar 的模块名求交集，**只剩 `com.google.errorprone.annotations` 这一个**；
    yumoai 的 `aiLibs` 再加一条 `exclude group: 'com.google.errorprone', module: 'error_prone_annotations'`
    应该就能通。
  - 已核实 baseline：master（不接 yumoai）的 runData 是绿的（15s BUILD SUCCESSFUL）。
  - 正式游戏大概率同样会崩（同一个 ModuleLayerHandler），只是没实机验过。
  - worldbox 侧不许自己补丁绕（dev 绕过是假绿）；等 yumoai 发修复版再改坐标复跑。

## 只能人工看的

- `./gradlew runClient` 真能进游戏、模组列表里能看到 WorldBox —— 要人开客户端看一眼
- 方块/物品在游戏里的手感、贴图、音效 —— 没有命令能判

## 备注

- Java 21 固定写在 `gradle.properties` 的 `org.gradle.java.home`，别改
- 首次构建/换依赖会下载 Minecraft 工件，慢是正常的
- 版本号改了 `mod_version` 之后，G4 里的 jar 名和期望版本要一起改
- yumoai 是本地 Maven 坐标（`com.yumo233:yumoai`），先在 yumoai 工程跑 `./gradlew publishToMavenLocal`；解析不到就**停下来报告**，别换版本、别改 yumoai 迁就
