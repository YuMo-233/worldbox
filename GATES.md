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

- [x] G3: 数据生成器能跑通（改了注册表/方块/物品/配方后必跑）
  CHECK: ./gradlew runData --console=plain
  EXPECT: 包含 "BUILD SUCCESSFUL"
  CWD: .

- [x] G4: 模组元数据展开正确（防 ${mod_version} 之类占位符没替换）
  CHECK: unzip -p build/libs/worldbox-1.0.0.jar META-INF/neoforge.mods.toml
  EXPECT: 包含 "version=\"1.0.0\""，且包含 "modId=\"yumoai\""
  CWD: .

- [x] G5: yumoai 依赖能解析（防坐标写错 / 忘了 publishToMavenLocal）
  CHECK: ./gradlew dependencies --configuration runtimeClasspath --console=plain
  EXPECT: 包含 "com.yumo233:yumoai:1.0.2"
  CWD: .

- [x] G6: 沙盘维度存在且地形有起伏（防 dimension / noise_settings 写坏、地形压成一块平板）
  CHECK: ./gradlew runGameTestServer --console=plain > build/gametest.log 2>&1; grep -a "PASS sandbox_terrain_has_relief" build/gametest.log
  EXPECT: 含 "PASS sandbox_terrain_has_relief"，且同一次运行含 "All 4 required tests passed :)"
  CWD: .
  断言内容：`server.getLevel(worldbox:sandbox)` 非 null；中心区块能生成且中心地表高度在 60~100；
  棋盘内 8 个比例化采样点的地表高度极差 ≥3；每点 ≤95；全盘地面最高 ≤92 且 ≥90% 的列落在 y=60~91；
  有水列占比 1%~70%（水/平地/丘陵三种都在）。实测值见下「当前状态」。

- [x] G7: 棋盘边界外是虚空（防地形生成漏出边界）
  CHECK: ./gradlew runGameTestServer --console=plain > build/gametest.log 2>&1; grep -a "PASS sandbox_outside_board_is_void" build/gametest.log
  EXPECT: 含 "PASS sandbox_outside_board_is_void"
  CWD: .
  断言内容：棋盘外（x=-32、x=-1、z=-16 三个区块）在 y=64 处是空气；同时棋盘内 (0,0) 的地表确实高于维度底面。

- [x] G8: /worldbox 指令注册成功（防 RegisterCommandsEvent 没接上）
  CHECK: ./gradlew runGameTestServer --console=plain > build/gametest.log 2>&1; grep -a "PASS sandbox_commands_registered" build/gametest.log
  EXPECT: 含 "PASS sandbox_commands_registered"
  CWD: .
  断言内容：指令树根节点里有 `worldbox`，四个子指令 enter/leave/god/info 都在，
  且 `performPrefixedCommand(source, "/worldbox info")` 跑下来不抛异常。

- [x] G9: 棋盘边界镶边铺出来了（工单外的附加门禁，验 M1 §2.2 那圈石砖）
  CHECK: ./gradlew runGameTestServer --console=plain > build/gametest.log 2>&1; grep -a "PASS sandbox_border_rim_placed" build/gametest.log
  EXPECT: 含 "PASS sandbox_border_rim_placed"
  CWD: .
  断言内容：把西、东两条边的区块逐个加载后，x=0 与 x=size-1 两侧各抽 5 处纵向扫描，
  至少 4 处能扫到 `minecraft:stone_bricks`；棋盘正中间不许出现石砖。

> G6–G9 是同一次 `runGameTestServer` 里跑的 4 条测试，全部通过时的收尾两行是
> `========= 4 GAME TESTS COMPLETE IN <耗时> ======================` 和 `All 4 required tests passed :)`。
>
> **注意（别当成作弊）**：`GameTestServer` 自己建世界时不烘 `data/*/dimension/*.json`（它把
> `Registries.LEVEL_STEM` 塞成空表再拿 FLAT 预设 bake），所以测试里 `server.getLevel(worldbox:sandbox)`
> 天然是 null。因此 `SandboxLevelFixture` 会按数据包里的维度类型 + `worldbox:sandbox` 噪声配置
> **补建**这一层再断言（补建本身也就验证了这两个 JSON 合法、注册表里真存在）。正常 `runServer` /
> 客户端启动路径不吃这套，维度是数据包直接加载的，实测日志里有 `Saving chunks for level ... worldbox:sandbox`。

## 打包自检：worldbox 只当使用方，自己不嵌任何 jar

- CHECK: unzip -l build/libs/worldbox-1.0.0.jar | grep -c "META-INF/jarjar/"
  EXPECT: 输出 0（第三方库由 yumoai 的 jarJar 负责，worldbox 不重复嵌）

## 当前状态（2026-12-04，WorldBox M1 沙盘 + 上帝视角）

G1–G9 全绿，worldbox jar 里 `META-INF/jarjar/` 计数为 0。

M1 实测（`./gradlew runGameTestServer`，GameTestServer 固定种子、`sandbox.size=512`）：

- 中心区块 16,16 地表 y=68
- 8 个采样点 `[66, 66, 67, 66, 68, 70, 71, 75]`（最低 66 最高 75，差 9）
- 全盘 1024 列地面 y∈[57, 82]，有水 196 列（19.14%）
- 地面高度直方图 `56-59:20 60-63:119 64-67:211 68-71:283 72-75:252 76-79:128 80-83:11`
- 镶边：西 5/5、东 5/5 命中
- 收尾 `========= 4 GAME TESTS COMPLETE IN 25.23 s ======================` / `All 4 required tests passed :)`

同一套测试把 `run/config/worldbox-common.toml` 的 `size` 改成 256 再跑一遍也全绿：256 个区块、
中心地表 y=65、8 采样点极差 3、全盘地面 y∈[57, 77]、有水 98 列（38.28%）、镶边 60 个区块铺完。
跑完已把 `size` 改回 512。

「整块强制加载」已按 ADR 0002 取消：沙盘区块按需加载，代码里不碰 `setChunkForced`、不预热。
镶边因此改成「哪个区块被加载就给哪条边画」，`ChunkEvent.Load` 里只登记，主线程 tick 里每 tick
最多画 4 个区块。

曾经红过的 G3（runData 在 ModLauncher 建模块层时
`java.lang.module.ResolutionException`，jarJar 内嵌库与游戏自带模块撞名）已由 yumoai
一侧排除（1.0.0 撞 `org.slf4j`、1.0.1 撞 `com.google.errorprone.annotations`，1.0.2 两条都排掉，
jarjar 26 条）。worldbox 只改坐标，没做任何 dev 绕过。

## 只能人工看的

- `./gradlew runClient` 真能进游戏、模组列表里能看到 WorldBox —— 要人开客户端看一眼
- 方块/物品在游戏里的手感、贴图、音效 —— 没有命令能判
- M1 沙盘的人工验收（脚手架里验，命令判不了）：
  - `/worldbox enter` 进沙盘，能看到 512×512 的棋盘、边缘那圈石砖镶边清楚
  - 旁观者模式能自由飞、能穿墙、能加速（滚轮调速）
  - `/worldbox leave` 回到进来的位置，游戏模式恢复成进去之前的
  - `/worldbox god off` 落在当前位置的地面上，不摔伤
  - 在非沙盘维度执行 `/worldbox leave` 或 `/worldbox god on` 只给人话提示，不报错

## 备注

- Java 21 固定写在 `gradle.properties` 的 `org.gradle.java.home`，别改
- 首次构建/换依赖会下载 Minecraft 工件，慢是正常的
- 版本号改了 `mod_version` 之后，G4 里的 jar 名和期望版本要一起改
- yumoai 是本地 Maven 坐标（`com.yumo233:yumoai`），先在 yumoai 工程跑 `./gradlew publishToMavenLocal`；解析不到就**停下来报告**，别换版本、别改 yumoai 迁就
