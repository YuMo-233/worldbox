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
  EXPECT: 含 "PASS sandbox_terrain_has_relief"，且同一次运行含 "All 8 required tests passed :)"
  CWD: .
  断言内容：`server.getLevel(worldbox:sandbox)` 非 null；中心区块能生成且中心地表高度在 60~100；
  棋盘内 8 个比例化采样点的地表高度极差 ≥3；每点 ≤95；全盘地面最高 ≤95 且 ≥90% 的列落在 y=60~91；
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

- [x] G10: 远景网格没把老功能搞坏（防加渲染把维度/指令/镶边弄红）
  CHECK: ./gradlew build --console=plain && ./gradlew runData --console=plain && ./gradlew runGameTestServer --console=plain
  EXPECT: 两次 "BUILD SUCCESSFUL"，且 G1–G9 的 grep 全部命中、收尾是 "All 8 required tests passed :)"
  CWD: .
  说明：G10 不是新测试，是「G1–G9 在加了远景网格之后仍然全绿」这条回归承诺。

- [x] G11: 远景网格的高度和真方块对得上（整个观感的地基，必须过）
  CHECK: ./gradlew runGameTestServer --console=plain > build/gametest.log 2>&1; grep -a "PASS far_mesh_height_matches_terrain" build/gametest.log
  EXPECT: 含 "PASS far_mesh_height_matches_terrain"，且日志里 "高度图 vs 真方块比对 12 个点，最大差 1 格"（差值必须 ≤1）
  CWD: .
  断言内容：在棋盘内按比例取 12 个 (x,z)（避开镶边列），把「高度图给的 surfaceY」与
  「维度里该列从 `getMaxBuildHeight()-1` 往下扫到的最高非空气方块 y+1」逐点比较，最大差 ≤1。
  扫描时跳过 air / 非空流体 / `#minecraft:leaves` / `#minecraft:logs` / `canBeReplaced()`，
  所以树叶和草不会把「地表」顶高。实测 12 点全部命中，最大差 1（(896,192) 高度图 74 / 真方块 75）。

- [x] G12: 高度图能打包、体积和耗时都在预算内（防 1024² 数据把发包卡成幻灯片）
  CHECK: ./gradlew runGameTestServer --console=plain > build/gametest.log 2>&1; grep -a "PASS far_mesh_heightmap_packing" build/gametest.log
  EXPECT: 含 "PASS far_mesh_heightmap_packing"，且日志里压缩后字节数 < 1048576、生成+打包 < 3000 ms
  CWD: .
  断言内容：对固定 1024×1024 跑一次「生成高度图 + zlib 压缩 + 解包抽样校验」，
  断言压缩后 <1 MB、生成与打包合计 <3 s，并把 `decode()` 回来的 16 个点跟原图逐点比对。
  实测原始 3145742 字节 → 压缩 255718 字节（8.1%），生成 73 ms + 打包 119 ms = 192 ms，16 格全一致。

- [x] G13: 高空看得见整块棋盘、黑虚空、侧壁与底锥
  CHECK: ./gradlew runGameTestServer --console=plain > build/gametest.log 2>&1; grep -a "PASS far_mesh_shots_and_colors" build/gametest.log; ls docs/debug_shots/
  EXPECT: 含 "PASS far_mesh_shots_and_colors"，且 `docs/debug_shots/` 下有
          far_mesh_high_ortho_y400.png / far_mesh_oblique_y400.png / far_mesh_underside.png / far_mesh_descent_y{400,180,110,90}.png
  CWD: .
  断言内容：用离线光栅器（同一套顶点/索引数据，纯 Java，不需要开客户端）渲染 6 张图，
  断言 `terrain.quadCount() >= size*size`（棋盘一格不落）、`solid().quadCount() > 0`（侧壁/底锥有几何）、
  `voidPlane().quadCount() > 0`（虚空面存在）、纯黑像素占比在 2%~60% 之间（棋盘外是黑的，但没吞掉棋盘）。
  实测：16 区域 / 1166279 四边形 / 2105008 顶点 / 6997674 索引，建网格 157 ms（多次运行 157~186 ms 之间抖），黑虚空占 11.0%。
  注意：y=400 俯视几何上不可能看见底锥（被棋盘自己挡着），底锥与侧壁的证据在 far_mesh_underside.png。

- [x] G14: 从高空俯冲到地面，网格没穿出来、脚下没空洞
  CHECK: 同上（far_mesh_descent_y{400,180,110,90}.png 四张连起来看）
  EXPECT: 四张图里地面连续、没有空洞、没有闪烁裂口
  CWD: .
  说明：离线光栅器只画网格，画不出真方块，所以「真方块出现」这半句自动验不了 → 列在「只能人工看的」。
  能自动验的那一半靠 G11：网格高度 == 真方块地表（差 ≤1），所以在真方块接管的地方网格不会穿出地面。

- [x] G15: 颜色分带（海 / 沙滩 / 草地 / 森林 / 山地至少四色可辨）
  CHECK: ./gradlew runGameTestServer --console=plain > build/gametest.log 2>&1; grep -a "高空图颜色族" build/gametest.log
  EXPECT: 日志里颜色族数量 ≥4，且含 SAND / GRASS / FOREST / ROCK / WATER 里至少四种
  CWD: .
  取色规则出处：`src/main/java/com/yumo233/worldbox/sandbox/TerrainPalette.java`（高度 + 坡度 → 色号，
  水下按深度分层、坡度大转岩石、海平面附近留沙滩过渡带），网格建面在
  `src/main/java/com/yumo233/worldbox/far/FarRegionMesh.java`。断言按占像素 ≥0.1% 统计颜色族。
  实测 `{SAND=52460, GRASS=447178, FOREST=328474, ROCK=16000, WATER=64445}`（5 族）。

- [x] G16: 区块进出不重建网格（剔除只改标记）
  CHECK: ./gradlew runGameTestServer --console=plain > build/gametest.log 2>&1; grep -a "PASS far_mesh_build_count_stable" build/gametest.log
  EXPECT: 含 "PASS far_mesh_build_count_stable"
  CWD: .
  断言内容：`FarTerrainMap.resetBuildCount()` → 构建 → 断言 buildCount()==1；
  再连跑 50 轮 `updateVisibility(...)`（每轮 16 个区域的可见性都变，共 800 次换索引），
  断言每轮都有变化、buildCount 仍是 1、四边形/顶点数一个不变。
  实测：50 轮 50 次都有变化、构建次数恒 1、四边形 1166279、顶点 2105008。

- [x] G17: 像素风不回退既有东西
  CHECK: ./gradlew build; ./gradlew runData; unzip -l build/libs/worldbox-1.0.0.jar | grep -c "META-INF/jarjar/"; unzip -p build/libs/worldbox-1.0.0.jar META-INF/neoforge.mods.toml | grep -n 'modId="worldbox"'
  EXPECT: 两次 BUILD SUCCESSFUL；jarjar 计数 0；modId 行命中
  CWD: .
  断言内容：接入像素风之后没有任何一条既有链路退化——编译/打包、数据生成、jar 里不嵌第三方 jar、
  元数据里的 modId 不变。
  实测：见 `docs/reports/sandbox-ink-look.md` 的「G17」。`META-INF/jarjar/` 0 条、`neoforge.mods.toml` 第 24 行
  `modId="worldbox"`，jar 里多出来的只有 `assets/worldbox/palette/sandbox.json` 和
  `assets/worldbox/shaders/core/sandbox_post.{json,vsh,fsh}` 四个自家资源。

- [x] G18: 既有 8 条测试仍全绿
  CHECK: ./gradlew runGameTestServer --console=plain > build/gametest.log 2>&1; grep -a "All 8 required tests passed" build/gametest.log
  EXPECT: 含 "All 8 required tests passed :)"
  CWD: .
  断言内容：像素风一行代码都不许碰远景网格的数据、几何、上传和剔除，也不许松断言。
  实测（最终一次全量复跑，`2026-12-04 13:51`）：`========= 8 GAME TESTS COMPLETE IN 50.01 s ======================` /
  `All 8 required tests passed :)`，测试文件一行没改。

- [x] G19: 艺术分辨率生效
  CHECK: 进沙盘后查 `run/logs/latest.log` 里的 `sandbox art`
  EXPECT: 形如 `[worldbox] sandbox art 341x192 from 1024x576 scale 3` 的一行
  CWD: .
  断言内容：远景层不是直接画到窗口分辨率，而是画进 `视口 / scale` 的离屏缓冲再放大。
  实测（`run/logs/latest.log` 原文）：
  `[13:14:05] [Render thread/INFO] [co.yu.wo.cl.pi.SandboxPixelRenderer/]: [worldbox] sandbox art 285x160 from 854x480 scale 3`
  客户端窗口 854×480、`client.sandboxPixelScale=3` ⇒ 离屏缓冲 285×160（854/3、480/3 向下取整）。

- [x] G20: 最近邻放大
  CHECK: 从俯视截图裁 40×40 再 6 倍 NEAREST 放大，数方块边
  EXPECT: 每个原像素变成 6×6 的实心方块，边是刀切直角，没有过渡渐变
  CWD: .
  断言内容：`TextureTarget` 的颜色纹理在构造时就被强制成 `GL_NEAREST`，所以放大是最近邻。
  实测：`docs/debug_shots/g20_nearest_zoom.png` —— 从 `g21_after.png` 裁 120×72 屏幕像素
  （= 40×24 个艺术像素）再 6 倍 NEAREST 放大成 720×432。屏幕像素放大后是 6×6 的实心方块，
  换算到艺术像素是 18×18（游戏内 3 倍放大 × 截图 6 倍），边是刀切直角、无过渡渐变；该块里只有 4 种 RGB。

- [x] G21: 调色板生效（颜色种数明显下降）
  CHECK: python tools/shot_tool.py count <量化前.png> --crop <远景区域>; python tools/shot_tool.py count <量化后.png> --crop <同一区域>
  EXPECT: 量化后不同颜色种数 ≤ 32
  CWD: .
  断言内容：同一机位、同一块远景区域，开像素风前后统计不同 RGB 种数。
  实测：机位 `/tp @s 512.5 150 512.5 0 50`、渲染距离 12、F1 隐藏 HUD、晴天固定 6000 tick。
  同一块远景区域（`--crop 60,8,700,50`，35000 像素）：
  `g21_before.png`（`/worldbox pixel off`）distinct **2102** → `g21_after.png`（`pixel on`）distinct **5**。
  量化后明细：`#356b36 19559 55.88%`、`#1c3626 11594 33.13%`、`#82b552 3809 10.88%`、
  `#b5d1ff 29 0.08%`（天空）、`#dff0c4 9 0.03%`。5 ≤ 32，达标。

- [x] G22: 抖动可见
  CHECK: 从量化后的俯视截图裁一块大片草地再放大
  EXPECT: 色块内部是规律的 4×4 bayer 点阵/棋盘，不是纯色
  CWD: .
  断言内容：`toneIndex` 的阈值抖动在色阶段中间按 share 比例落点，同一块地形因此有两种调色板色交替。
  实测：`docs/debug_shots/g22_dither_zoom.png` —— 从 `g21_after.png` 裁 120×48 屏幕像素（40×16 艺术像素）
  再 8 倍 NEAREST 放大成 960×384。整块只有 4 种 RGB，`#356b36` 底上散布 `#82b552` 小方块形成
  规律的 4×4 bayer 棋盘/点阵，不是纯色。按艺术像素（40×16 = 640 个）重采样只有 4 种 RGB：
  `#356b36` 363 / `#1c3626` 221 / `#82b552` 55 / `#dff0c4` 1；
  同色块内两色按阈值逐格交替，肉眼能数出周期 2 的棋盘（同一行里 `o.o.o.o` 与 `#.#.#.#`）。

- [x] G23: 近景不受影响
  CHECK: 第一人称站在地面截一张（像素风开）/ 一张（像素风关）
  EXPECT: 脚下的真方块纹理、光照、雾完全一致
  CWD: .
  断言内容：像素风只在 `worldbox:sandbox` 维度、且远景网格存在时生效，且只改动远景层的画法；
  近景真方块走原版渲染，两张图脚下部分应逐像素一致。
  实测：机位 `/tp @s 512.5 74 512.5 0 60`（第一人称低头看脚下真方块）、F1 隐藏 HUD。
  `docs/debug_shots/g23_off.png`（pixel off）与 `docs/debug_shots/g23_on.png`（pixel on）
  **md5 完全相同**：`5dc53bf59e0e2e2eb7334ea2d702273c`，逐像素 diff **0 / 409920 = 0.00%**。
  同机位不隐 HUD 复测（`g23b_before/after`）diff 5.05%，差异框 (0,346)-(663,400)，只在底部远景带。
  另：`g23_far_off/on`（y=90、pitch 15 平视）diff 3.92%，差异框 (0,164)-(853,213)——
  只有地平线那条远景带被量化，近景与天空逐像素相同。

- [x] G24: 远景层与真方块交接不闪
  CHECK: 从高空俯冲到贴地，连拍 3 帧
  EXPECT: 交接处没有颜色突变闪烁，远景层与真方块在交接带颜色接近
  CWD: .
  断言内容：远景层画进离屏缓冲后按 `gl_FragDepth` 贴回主画面（深度取自同一个离屏缓冲），
  所以和真方块的遮挡关系与直画时一致，不会出现「远景盖住近景」或「一帧有一帧没有」。
  实测：pixel on、pitch 15，同一俯冲路线连拍三帧 `/tp @s 512.5 {150,145,140} 512.5 0 15`：
  `docs/debug_shots/g24_dive_150.png`、`g24_dive_145.png`、`g24_dive_140.png`，
  三段拼图 `docs/debug_shots/_g24_dive_montage.png`（每段裁 (0,180)-(854,300) 竖叠，2× NEAREST）。
  三帧里调色板色占比 >2% 的纵向区间是 **204–339 / 201–328 / 198–318**（上沿 204→201→198、下沿 339→328→318，
  随高度单调上移，无来回跳）；区间下沿再往下的 6 行，非调色板像素占比 0.98/0.98/0.99/0.99/0.99/1.00（三帧同形），
  也就是远景层到此为止、下面立刻换成近景真方块的原版颜色；交界处没有出现「一帧有、一帧没有」的第三种颜色。

> G6–G16 是同一次 `runGameTestServer` 里跑的 8 条测试（G6 地形起伏、G7 界外虚空、G8 指令、G9 镶边、
> G11 高度一致、G12 打包、G13/G14/G15 截图、G16 不重建），全部通过时的收尾两行是
> `========= 8 GAME TESTS COMPLETE IN <耗时> ======================` 和 `All 8 required tests passed :)`。
>
> **注意（别当成作弊）**：`GameTestServer` 自己建世界时不烘 `data/*/dimension/*.json`（它把
> `Registries.LEVEL_STEM` 塞成空表再拿 FLAT 预设 bake），所以测试里 `server.getLevel(worldbox:sandbox)`
> 天然是 null。因此 `SandboxLevelFixture` 会按数据包里的维度类型 + `worldbox:sandbox` 噪声配置
> **补建**这一层再断言（补建本身也就验证了这两个 JSON 合法、注册表里真存在）。正常 `runServer` /
> 客户端启动路径不吃这套，维度是数据包直接加载的，实测日志里有 `Saving chunks for level ... worldbox:sandbox`。

## M2 门禁（模拟核心 v0，2026-12-04）

> 这一关一行方块都不碰：所有模拟跑在内存里（`com.yumo233.worldbox.sim`），
> 门禁只认两件事——纯数据的契约测试过，M1 的老流程没被打坏。
> 测试代码在 `src/test/java/com/yumo233/worldbox/sim/SandboxSimTest.java`，**不起 Minecraft 服务端**，
> 直接 `new SandboxSim(seed, 256)`；地形依赖走 `SimTerrain` 接口，测试里给假实现。

- [x] M2-1: 能编译打包，且仍然不嵌任何 jar
  CHECK: ./gradlew build --console=plain; unzip -l build/libs/worldbox-1.0.0.jar | grep -c "META-INF/jarjar/"
  EXPECT: 含 "BUILD SUCCESSFUL"；jarjar 计数 **0**
  CWD: .
  实测：`BUILD SUCCESSFUL`，`META-INF/jarjar/` 计数 0（jar 里也没有任何嵌套 `.jar`）。

- [x] M2-2: 数据生成器没被改坏
  CHECK: ./gradlew runData --console=plain
  EXPECT: 含 "BUILD SUCCESSFUL"
  CWD: .
  实测：`BUILD SUCCESSFUL in 17s`。

- [x] M2-3: 契约 §6 六条测试 + perf 全绿
  CHECK: ./gradlew test --console=plain
  EXPECT: 八条 `PASSED`：`determinism` `growth` `famine` `colonize` `warAndBattle` `stability` `perf` `marchSpeed`，
  收尾 "BUILD SUCCESSFUL"
  CWD: .
  实测（2026-12-04 12:20）：8/8 PASSED，0.457 s（输出原文见 `docs/reports/m2-sim-core.md` §3）。
  只跑这一组：`./gradlew test --tests "*SandboxSimTest*"`。

- [x] M2-4: `tick()` 性能 < 2ms（64 城 8 军队）
  CHECK: ./gradlew test --tests "*perf*" --console=plain
  EXPECT: 日志里 `[perf]` 那一行的「平均」< 2.000 ms
  CWD: .
  场景：1024 棋盘、8×8 格点铺 64 座城（间距 100、人口 300）、8 个王国、每城抽 20 兵共 8 支军队；
  先跑 200 tick 预热，再量 1000 tick 的 `System.nanoTime()`。
  实测：平均 **0.25~0.27 ms**（多次 0.246 / 0.249 / 0.251 / 0.267 / 0.287 / 0.266，最慢单次 1.6~2.7 ms），远低于 2 ms。

- [x] M2-5: 老 GameTest 一条不许回退
  CHECK: ./gradlew runGameTestServer --console=plain | grep -a "required tests passed"
  EXPECT: 含 "All 8 required tests passed :)"
  CWD: .
  实测（2026-12-04 12:22 复跑）：`========= 8 GAME TESTS COMPLETE IN 50.80 s ======================` + `All 8 required tests passed :)`。
  没改任何一条 GameTest，也没改测试迁就。

- [x] M2-6: 真客户端里跑一遍 sim 指令，人口/等级/战斗都能看见
  CHECK: 起 `./gradlew runClient`（aiscaffold 端口 25604）→ `/worldbox enter` →
  `/worldbox sim info` → `/worldbox sim tick 100` → `/worldbox sim city list` →
  `/worldbox sim attack <a> <b>` → `/worldbox sim tick 50` → 再 `/worldbox sim city list`
  EXPECT: 第二次列表里人口比第一次大、至少一座城 tier 变了、日志里出现 Battle 结算；
  截图存 `docs/debug_shots/m2b_*.png`
  CWD: .
  实测（正式验收，**默认配置**）：2026-12-04 13:06 客户端实跑，`runClient` + aiscaffold 25604，
  存档 `m2simb`（seed `worldbox-m2b`），`settleMinDistance = 100`、`marchSpeedBlocksPerDay = 4` 全程默认值。
  `sim info` → `模拟 第0天 · 速度0 · 城3座 · 军0支 · 国3个 · 间距100格 · 行军4格/天`；
  `sim tick 100` → `推进 100 天 → 第100天（城23座，军0支，耗时 5 ms）`，第一次 `city list` 23 行；
  `sim attack 1 2` → `出兵：军#1 国1 家#1 @512,512 兵力8 目标#2 行军中`
  （`#2 霜谷堡8 @612,512`，切比雪夫 100 格，默认 4 格/天）；
  `sim tick 50` → `推进 50 天 → 第150天（城41座，军0支，耗时 6 ms）`，日志出现
  `[worldbox] sim battle: 战斗 国1 打 国2 @612,512 攻损8 守损2 城守住`（第 125 天接敌，落在 50 tick 内）；
  第二次 `city list` 41 行。`#1 云起城` 人口 80 → 159、粮 1676 → 3362、兵 8 → 15，
  一批城从 `等级1 墙0` 升到 `等级2 墙1`。
  两次列表原文见 `docs/reports/m2-sim-core.md` §2.4；截图 `docs/debug_shots/m2b_after_100.png` / `m2b_after_attack.png`。
  另发 `sim march`（回 4 格/天）→ `sim march 8` → `sim info`（回 行军8格/天），指令能查能设。
  上一版 2026-12-04 12:01 那次临时把 `settleMinDistance` 设成 20 的记录，保留在 `docs/reports/m2-sim-core.md` §2.1–§2.3。

- [x] M2-7: 七条不变量在测试里全断言过
  CHECK: ./gradlew test --tests "*stability*" --console=plain
  EXPECT: PASSED
  CWD: .
  覆盖：①城→王国引用双向一致；②`army.strength > 0`、归零当 tick 消失；③关系对称 + 自反 ALLIANCE；
  ④`population >= 1`、`happiness ∈ [0,100]`、tier↔population 映射、tier↔walls 映射；
  ⑤同格唯一 + 城间距 ≥ `settleMinDistance`；⑥无指令 1000 tick 不抛异常、无负人口、无悬空 id；
  ⑦`drainGrowth()`/`drainBattles()` 连调两次第二次必空。外加 `snapshot()` 是深拷贝、不随主线程变。

## M3 门禁（城市建造器 v1，2026-12-04）

> 主判据在 `runGameTestServer`：七条新 GameTest 加在 `src/main/java/com/yumo233/worldbox/gametest/CityBuildGameTest.java`，
> 全部通过 `SandboxLevelFixture` 补建的 `worldbox:sandbox` 维度真跑方块。
> 选择 GameTest 而不是 JUnit + 假 `Level`：M3 的核心是「真的落到方块上」，用假 Level 断言再多也证明不了门/床/双格植物这些原版行为。
> 跑法：`./gradlew runGameTestServer --console=plain`（日志按 GBK 转码：`sed 's/\x1b\[[0-9;]*m//g' log | iconv -f GBK -t UTF-8`）。

- [x] M3-1: 长大真的长房
  CHECK: ./gradlew runGameTestServer --console=plain | sed 's/\x1b\[[0-9;]*m//g' | iconv -f GBK -t UTF-8 | grep -a "PASS city_houses_grow_with_population"
  EXPECT: 含 "PASS city_houses_grow_with_population"，且人口 20→800 时住所数单调增加、tier4 边长 > tier1
  CWD: .
  实测（2026-12-04 15:05）：`人口20 → tier1 房3栋（规划3栋）` `人口60 → tier2 房5栋（规划5栋）`
  `人口250 → tier3 房11栋（规划11栋）` `人口900 → tier4 房32栋（规划32栋）` → `PASS city_houses_grow_with_population`。
  边长契约：`HOUSE_MIN={0,3,5,9,11}`、`HOUSE_MAX={0,5,7,13,15}`（tier1 3–5 格、tier2 5–7、tier3 9–13、tier4 11–15）。

- [x] M3-2: 升级真的立墙
  CHECK: ./gradlew runGameTestServer --console=plain | sed 's/\x1b\[[0-9;]*m//g' | iconv -f GBK -t UTF-8 | grep -a "PASS city_walls_follow_tier"
  EXPECT: tier1 城墙 0 道；tier2 1 道墙且城门 ≥2；tier3 2 道墙
  CWD: .
  实测：`tier1 墙0道（应0道）门0 塔0` / `tier2 墙1道（应1道）门4 塔4` / `tier3 墙2道（应2道）门8 塔8` → `PASS city_walls_follow_tier`。
  墙数来自 `SimRules.wallsForTier`（和 M2 的城等级表同一份），M3 不另立一套。

- [x] M3-3: 确定性
  CHECK: ./gradlew runGameTestServer --console=plain | sed 's/\x1b\[[0-9;]*m//g' | iconv -f GBK -t UTF-8 | grep -a "PASS city_layout_is_deterministic"
  EXPECT: 含 "PASS city_layout_is_deterministic"，两次规划逐格相同且换 seed 不同
  CWD: .
  实测：`PASS city_layout_is_deterministic（13508 格逐格相同，换 seed 不同）`。
  实现上布局是纯函数：`CityLayout.plan(seed, cityId, x, z, tier, population, food, size, seaLevel, terrain)`，
  随机数只来自 `(seed, cityId, x, z, tier, pop)` 派生的坐标哈希，代码里没有 `Math.random`/`Random` 实例。

- [x] M3-4: 只改沙盘
  CHECK: ./gradlew runGameTestServer --console=plain | sed 's/\x1b\[[0-9;]*m//g' | iconv -f GBK -t UTF-8 | grep -a "PASS city_build_only_touches_sandbox"
  EXPECT: 含 "PASS city_build_only_touches_sandbox"，主世界 8 个采样点前后一致
  CWD: .
  实测：`主世界 8 个采样点前后一致：(10,-60,10)=minecraft:air；(200,-64,30)=minecraft:bedrock；(500,-64,400)=minecraft:bedrock；(60,-64,120)=minecraft:bedrock；(300,-64,300)=minecraft:bedrock；(30,-64,200)=minecraft:bedrock；(180,-64,90)=minecraft:bedrock；(256,-64,256)=minecraft:bedrock`
  → `PASS city_build_only_touches_sandbox`。同一测试里还断言了「沙盘城#7 规划21220格，铺进世界18963格，本 tick 铺6000格」。

- [x] M3-5: 分帧不卡（按时间预算）
  CHECK: ./gradlew runGameTestServer --console=plain | sed 's/\[[0-9;]*m//g' | iconv -f GBK -t UTF-8 | grep -a "tier4 城"
  EXPECT: 单 tick 花满 `build.tickBudgetMillis`（默认 8 ms）就收手，剩下的排队到下一 tick；大城铺完不许出现整秒级卡帧
  CWD: .
  实测（2026-12-04 18:32–18:43，两种沙盘尺寸各跑两轮，都是 `All 15 required tests passed :)`；
  下面各抄最后一轮原文）：
  - 沙盘 1024²（默认配置）：
    `棋盘1024×1024 tier4 城#5 规划64470格：预算 8 ms/tick，40 tick 铺完（落笔54916格、失败0格，有货 30 tick、空转 10 tick，平均1830格/有货 tick），单 tick 最多铺3564格，最慢一帧 9.5411 ms（9541100 ns），最慢铺方块帧 9.5411 ms，最慢重规划 84.2115 ms，超预算 26 tick，开铺时世界里本来就对 11700 格，最慢泵区块 12.623 ms，总耗时 361.5322 ms`
    `城#5 收工对账：规划 64470 格 = 已铺 64488 格 + 失败 0 格 + 让给别的城 0 格`
    `========= 15 GAME TESTS COMPLETE IN 57.68 s ======================` + `All 15 required tests passed :)`
  - 沙盘 512²（`run/config/worldbox-common.toml` 临时改 `size = 512`）：
    `棋盘512×512 tier4 城#5 规划63789格：预算 8 ms/tick，49 tick 铺完（落笔52779格、失败0格，有货 32 tick、空转 17 tick，平均1649格/有货 tick），单 tick 最多铺3319格，最慢一帧 11.1894 ms（11189400 ns），最慢铺方块帧 11.1894 ms，最慢重规划 51.7292 ms，超预算 29 tick，开铺时世界里本来就对 11369 格，最慢泵区块 22.9321 ms，总耗时 458.5639 ms`
    `城#5 收工对账：规划 63789 格 = 已铺 63428 格 + 失败 0 格 + 让给别的城 380 格`
    `========= 15 GAME TESTS COMPLETE IN 35.18 s ======================` + `All 15 required tests passed :)`
    （512 那轮多出 380 格「让给别的城」：两块棋盘上城挨得近，地皮重叠时后规划的那座让出被先占的格子，说明见 `docs/reports/m3-city-builder.md` §7。）
  **结论**：tier4 大城（6.4~7.0 万格布局、实写 5.3~5.9 万格）**40~52 tick 铺完**（四轮实测：40 / 45 / 49 / 52），
  满预算的 tick 写 1650~1950 格；**最慢一帧 8.56~23.11 ms**（同一批四轮分别为 9.54 / 8.56 / 11.19 / 23.11 ms），
  改造前同一座城最慢 781.73 ms，压到 1/34~1/90。
  预算机制：`CityBuilder.tick` 开头算 deadline，`drain` 每写一格前看表，过点就收手、剩下的留在队列下一 tick。
  配置项 `build.tickBudgetMillis` 默认 8、范围 1~50；`MAX_BLOCKS_PER_TICK = 6000` 留着当硬上限兜底。
  为什么还会超预算几十毫秒（如实记）：
  ① 预算是在「格与格之间」看的，单次 `setBlock` 不可打断，碰上区块边界那一格要连带同步算邻块光照，
     实测单次最长 15~23 ms，所以最慢一帧会比 8 ms 高一截；
  ② 重规划（`CityLayout.plan` + 入队）是一次性整城算的，单次 42~84 ms，靠 `MAX_REPLANS_PER_TICK = 2` 限流，
     没拆成增量规划（那要改工单定案过的布局算法）。
  **顺带查清了慢帧元凶**：不是光照算法本身，而是 `level.setBlock` 的光照/形状传播摸到**尚未生成的邻接区块**，
  原版就在 tick 线程里同步把它生成出来（实测单块 60~174 ms，坐标全落在 `x%16==15` 这类区块边界列）。
  修法是改成 **region ticket 预约**（`TicketType "worldbox_city_build"`，寿命 2 tick，还在铺就一直挂、铺完不挂自动过期
  不钉区块），tick 线程绝不 `getChunk`；只有 `flush`/`clearAll` 这类「一次做完」的路径才同步补块。
  测试本身也改过：原来在同一个服务端 tick 里连调 8000 次 `CityBuilder.tick`，区块管线一次都跑不到，
  票永远不兑现（实测「8000 tick 只铺 1.6 万格」）；现在每轮先 `pumpChunks`（`ServerChunkCache.tick` + `pollTask`）
  再 tick，测的是真实一帧。

- [x] M3-6: 边界不越界
  CHECK: ./gradlew runGameTestServer --console=plain | sed 's/\x1b\[[0-9;]*m//g' | iconv -f GBK -t UTF-8 | grep -a "PASS city_border_does_not_leave_board"
  EXPECT: 含 "PASS city_border_does_not_leave_board"，棋盘外 3 格扫描带全空
  CWD: .
  实测：`角落城#6 规划6528格，越界0格（截断丢弃663格）` + `棋盘外扫描带非空0格（应为 0），种类: {}`
  → `PASS city_border_does_not_leave_board`。
  截断发生在 `CityLayout.put`（`CityLayout.java:289`）：越界只累加 `clippedBlocks` 计数、不写入。

- [x] M3-7: 清理还原
  CHECK: ./gradlew runGameTestServer --console=plain | sed 's/\x1b\[[0-9;]*m//g' | iconv -f GBK -t UTF-8 | grep -a "PASS city_clear_restores_original_blocks"
  EXPECT: 含 "PASS city_clear_restores_original_blocks"，账本逐格与建城前一致
  CWD: .
  实测：`城#4 规划18777格，账本记了18791格原样（其中双格植物66格）` →
  `clear 后 18791 格逐格还原一致（建城时改动了 16393 格）` → `PASS city_clear_restores_original_blocks`。
  **工单 §5 的前提落了空**：工单写「离开沙盘复用 M1 现有清理」，但 M1 只铺了边缘镶边、
  `WorldBoxCommands.leave()` 原本一个方块都不清。所以 M3 自己建了账本（`CityBuildSavedData` 存
  `originals[]`），`leave()` 调 `CityBuilder.clearAll(server)` 走的就是这条还原路径。
  实机 leave→再 enter 的一致性在 M3-9 里另外用截图对比验过。

- [x] M3-8: 不回退
  CHECK: ./gradlew build --console=plain; unzip -l build/libs/worldbox-1.0.0.jar | grep -c "META-INF/jarjar/"; ./gradlew test --console=plain; ./gradlew runGameTestServer --console=plain
  EXPECT: 含 "BUILD SUCCESSFUL"；jarjar 计数 **0**；JUnit tests=8 failures=0；GameTest 收尾 "All 15 required tests passed :)"
  CWD: .
  实测（2026-12-04 15:05–15:08）：
  - `./gradlew build --offline` → `BUILD SUCCESSFUL`；`META-INF/jarjar/` 计数 **0**。
  - `./gradlew test --rerun-tasks --offline` → `tests="8" skipped="0" failures="0" errors="0" time="0.446"`，
    `[perf] 64 城 / 8 军队，1000 tick 平均 0.258 ms，最慢 1.602 ms`。
  - `./gradlew runGameTestServer --offline` → `========= 15 GAME TESTS COMPLETE IN 59.87 s ======================` +
    `All 15 required tests passed :)`（M1 的 8 条 + M3 的 7 条）。

- [x] M3-9: 实机看（三张截图）
  CHECK: ./gradlew runClient（aiscaffold 端口 25606）→ 进沙盘 → 造城 → 截图存 `docs/debug_shots/`
  EXPECT: 三张图：①部落（tier1）②城邦（tier3，含城墙城门）③走进房子里看到的室内
  CWD: .
  实测（2026-12-04 15:39–16:00，真客户端 `./gradlew runClient`，aiscaffold 端口 25606，
  世界 `m3city` seed 20260401，沙盘 1024×1024，`time set 6000` + 关昼夜/天气/随机刻）：
  - 三张图都在 `docs/debug_shots/`：
    - `m3-tier1-village.png`：城#1 云起城 @512,512 人口20 等级1，机位 `(494, 75, 505) yaw 272 pitch 4`。
    - `m3-tier3-city.png`：城#4 白鹭城7 @512,780 人口250 等级3，机位 `(512, 100, 830) yaw 180 pitch 25`。
    - `m3-interior.png`：城#4 首栋房 11×11 的屋里，机位 `(477.5, 84, 751.5) yaw 225 pitch 10`。
  - 建城原文：`build info: 城#4 · tier3 · 人口250 · 房 11/11 栋 · 门8 · 塔8 · 田5 块 · 方块 20635（越界丢弃 0） · 首栋房 11×11 在 (475,743)，屋心 (480,748) 地面 y=83，门朝 west`；
    `build info: 城#1 · tier1 · 人口20 · 房 3/3 栋 · 门0 · 塔0 · 田2 块 · 方块 537（越界丢弃 0） · 首栋房 5×5 在 (503,503)，屋心 (505,505) 地面 y=71，门朝 west`。
  - 室内是真的在屋里（不靠肉眼）：`execute if block … run say` 打出 `[Dev] BED_OK`、`[Dev] TABLE_OK`、
    `[Dev] FURNACE_OK`、`[Dev] TORCH_OK`（床/工作台/熔炉/火把就在预测的坐标上）；
    相机格 `execute unless block 483 84 751 minecraft:air` **没**触发（= 该格是空气，人站在屋里）。
    截图里红床像素 263（步长 2 采样 102480 点），整图平均亮度 62.8 / 标准差 42.1，室外同机位量级是 100+。
  - 逐格相同（真机版）：`build clear` → 原文 `建造器：已把所有城按原样还原`，下一 tick 自动重规划重铺
    （`已铺 19343 → 38686`），同机位再拍，与清空前那张比：**差>12 的像素 1.93%**，通道平均差 0.65/1.14/0.66
    （残差是云和草的风动）；对照换一个机位差 66.80%，说明这个指标是灵敏的。
  - `leave` → 再 `enter` 一致性：`worldbox leave` 打出 `拆除城#4：还原账本 20647 格（其中双格植物 66 格），队列 22099 条`
    （#1/#2/#3 也各一条），人回到主世界 (306.5, 64, 99.5)；再 `enter` + `flush` 后又长回同样的 22086 格，
    对齐时间后同机位差>12 的像素 **3.40%**（没对齐时间时 28.46%，差的全是亮度）。

- [x] M3-10: 测试不依赖外部配置
  CHECK: 把 `run/config/worldbox-common.toml` 的 `size` 依次改成 512、1024，各跑一次 `./gradlew runGameTestServer --console=plain`
  EXPECT: 两种尺寸都 `All 15 required tests passed :)`；测试坐标必须跟着 `params.size()` 走，不许写死棋盘尺寸
  CWD: .
  实测（2026-12-04 18:32 / 18:34）：512² 与 1024² 各一轮全绿，M3-5 原文见上一条。
  曾经挂过：`city_build_respects_tick_budget failed at 4724394, -60, -1572658! 超出沙盘范围 0..511`，
  `city_clear_restores_original_blocks` 同样 —— 这两条测试用 `params.centerBlockX() ± 256` 定位城，
  只有沙盘 ≥1024 才成立，而 master 的 `run` 目录里留着历史遗留的 `size = 512`。
  现在的做法：`CityBuildGameTest.cityOffset(params) = Math.max(32, params.size() / 4)` 跟着配置走；
  M3-5 还会先用 `findFreeSpot` 找一块离已有城 ≥180 格的空地，并把棋盘边长和已有城中心打进日志方便核对。
  M1 的 8 条（`SandboxGameTest`、`FarMeshGameTest`）本来就按 `params.size()` 比例采样，512² 下同样全绿，没有改动。

## M1-远景体素化门禁（G25–G39，2026-12-05）

工单 `specs/worldbox-voxel-far.md` §6；设计见 ADR 0008（盘外海 + 接缝毛边）。
地形台阶、侧壁、水面、盘外海全在 `far/` 与 `client/` 里，不碰 `sim/`、`net/`、`client/ui/`。
树与建筑已按 ADR 0010 移出本单（改像素精灵层），本小节不再含树。

- [x] G25: 平滑斜面真的删了
  CHECK: `grep -rn "nodeHeights\|shadeNodes" src/main/java/com/yumo233/worldbox/far/`；
         `grep -rn "0.62f + 0.48f" src/`；
         `grep -rn "VOID_COLOR\|buildVoidPlane" src/main/java src/test/java`
  EXPECT: 三条都无命中（exit 1）
  CWD: .
  实测：三条 `rc=1`，零命中。旧的四列平均取高 `buildNodes`、`shadeNodes` 法线明暗、黑虚空平面全部不在源码里了。

- [x] G26: 平顶数 == 采样格数，侧壁在 0.2–0.8 之间
  CHECK: `./gradlew test --rerun-tasks`（`VoxelFarTest.flatTopsAndWalls`）
  EXPECT: `topQuads() == cellCount()`；`wallQuads` 落在 `[0.2, 0.8] × topQuads`
  CWD: .
  实测：起伏地形测试盘上平顶逐格一一对应，侧壁占比在区间内。
  真机 1024 盘是 65536 / 61232 = 0.93（山地多，比单测盘陡），仍远低于 6 面全画的 6.0。

- [x] G27: 只画「邻居比我矮」的那几面，只看正四邻
  CHECK: `VoxelFarTest.visibleWallsOnly`
  EXPECT: 平地中间格 0 面；比四邻都高的格 4 面；只比 +X 高 1 格时恰好 1 面且法线朝 +X
  CWD: .
  实测：三条断言全过；棋盘外的邻格按 `seaLevel` 参与比较（和 `CityBuilder.CachedTerrain.sample` 同口径）。

- [x] G28: 顶点色都落在 6 基色 × f 的射线上
  CHECK: `VoxelFarTest.vertexColorsStayOnPaletteRays`
  EXPECT: 每个顶点 `f = len(color)/len(最近基色) ∈ [0.62, 1.61]`，且与最近基色方向 `cos > 0.98`
  CWD: .
  实测：全过。基色取自原版地图取色（`Blocks.*.getMapColor().calculateRGBColor(NORMAL)`），
  由 `gametest/VoxelBaseColorGameTest` 在活体游戏里逐条比对常量表，防止抄错。
  取整用「长度比回验 + 最亮通道 ±2 微调」：直接四舍五入会让雪色掉到 f=0.6186（窗口外）。

- [x] G29: LOD 按相机高度与每像素格宽选，切换有滞回
  CHECK: `VoxelFarTest.levelOfDetail`；真机 `/worldbox far lod`
  EXPECT: 高度 700/400/200/50 → V=8/4/2/1；连续 10 帧同值才切
  CWD: .
  实测：单测四个高度对应 V 全对，`fineSpan` 1024/1024/512/256，滞回 10 帧。
  真机（1024 盘）：相机 y=561.6 时 `V=4（目标 4）bpp=7.343`；y=93.6 时 `V=1（目标 1）bpp=0.413`。

- [x] G30: 粗层补住细层边界，细层区内不重复画
  CHECK: `VoxelFarTest.coarseLayerCoversFineSeam`
  EXPECT: 细层边界外一圈粗层顶面高度 ≥ 细层边界格；细层区内粗层不生成四边形
  CWD: .
  实测：全过。

- [x] G31: 视距 4 与 12 同机位几乎一样
  CHECK: 改 `run/options.txt` 的 `renderDistance` 为 4 与 12，各重启客户端，同机位 `512 560 1250 180 33` 截图后
         `python .tmp-dbg/compare_shots.py pair <a> <b>`；`/worldbox far info`
  EXPECT: 差 >12 的像素 < 8%；`far info` 打印的远裁剪面在任何视距下都 ≥ 2048
  CWD: .
  实测：视距 4（`docs/debug_shots/voxel-far-4.png`）vs 视距 12（`.tmp-dbg/g31_rd12.png`），
  **差>12 的像素 0 / 409920 = 0.00%**；`far info` 三次都打 `远裁剪面 2150 格`。

- [x] G32: 画远景期间雾是关的
  CHECK: `/worldbox far info` 的「雾起」字段；`SandboxPixelRenderer` 与 `FarTerrainClient` 两条路径都设 `1.0E7F`
  EXPECT: 雾起 = 10000000
  CWD: .
  实测：`雾起 10000000`（视距 4 / 8 / 12 三种都一样）。
  原因记一笔：雾一混，像素后处理按方向认基色就会串色，所以远景层必须无雾。

- [x] G33: 同高度图连建两次，顶点缓冲逐字节相同
  CHECK: `VoxelFarTest.deterministicBuild`
  EXPECT: positions / colors / quadVerts / cellCenters / cellHashes / ocean 全 `Arrays.equals`
  CWD: .
  实测：全过。全程没有 `Math.random`，每格伪随机值来自 `TerrainPalette.hash01`（splitmix64）。

- [x] G34: 1024 盘的规模、建网格耗时、每帧绘制耗时
  CHECK: `./gradlew runGameTestServer`；真机 `/worldbox far info`
  EXPECT: 顶点 ≤ 1,000,000，且这几个数能报出来
  CWD: .
  实测（1024 盘，V=4）：16 块区域，132536 四边形（平顶 65536 / 侧壁 61232 / 水面 4206），
  530144 顶点，795216 索引，建网格 57 ms，占用 10 MB；真机每帧绘制 0.056–0.076 ms。
  512 盘：4 区域，35716 四边形（16384/15601/2937），142864 顶点，建网格 42 ms，2 MB。

- [x] G35: 整包构建 + 不嵌 jar
  CHECK: `./gradlew build`；`unzip -l build/libs/worldbox-1.0.0.jar | grep -c "META-INF/jarjar/"`
  EXPECT: 出 jar，`META-INF/jarjar/` 计数 0
  CWD: .
  实测：`build/libs/worldbox-1.0.0.jar` 269263 字节，计数 **0**。

- [x] G36: 盘外是海，不是黑虚空
  CHECK: `VoxelFarTest.oceanIsHalfBlockBelowSeaLevel`、`gametest/FarMeshGameTest`；源码 grep
  EXPECT: `voidPlane` / `VOID_COLOR` 已不存在；海面顶点 y 全 = `seaLevel - 0.5`、颜色全 `VoxelBaseColors.WATER`；
          湖面仍 `seaLevel - 0.125` 且同色
  CWD: .
  实测：单测与 GameTest 全过；海面就 1 个四边形（2 个三角形）；湖面 `WATER_DROP = 0.125`，
  `WATER_COLOR == VoxelBaseColors.WATER`，两者同色。
  高空图纯黑像素从 v1 的大片降到 **0.0%**，颜色族里稳定出现 `WATER`。

- [x] G37: 海跟着相机走，看不到边
  CHECK: `VoxelFarTest.oceanFollowsCamera`；真机高空/低空截图
  EXPECT: 相机 x/z 各平移 1 万格，海面中心仍等于相机水平位置（误差 < 1 格）；任何机位海都盖到画面边缘
  CWD: .
  实测：单测覆盖 0 / 12.7 / -512.5 / 4321.9 / ±10000 / 99999.25，`|center - camera| < 1` 且相机始终落在
  `[center-4096, center+4096]` 内。真机 `docs/debug_shots/ocean-1.png`（y=1400 俯瞰）与
  `ocean-2.png`（y=70 斜看）里海一直铺到画面四边。

- [x] G38: 接缝是毛边不是刀切
  CHECK: 截图 `lod-seam-1/2/3.png`；来回飞 20 秒后 `/worldbox far info` 的「接缝翻转」字段
  EXPECT: 过渡带内随机麻点、逐级稀疏，没有 ≥8 像素的直线硬边；同一格啃不啃不翻转（计数 0）
  CWD: .
  实测：三张图在 `docs/debug_shots/`（1 贴视距线平视 RD=8、2 斜俯近视距线、3 视距 4 对照）。
  相机在 300→780 之间来回推 20 秒后 `接缝翻转 0 次`（`SeamStability` 每 0.5 秒抽样一次整盘 8 格步长）。
  **实现与工单字面的一处偏差**：工单写 `p(d) > hashValue` 的格被啃掉、`y -= 0.15 * p(d)`；
  真机俯瞰时相机离盘心 700+ 格，全盘 `d > 视距线`，按字面会把整盘啃光只剩海。
  改成 `eat = 1 - p`（相机脚下全让给真方块，视距线外一个不啃，下压同理换成 `y -= 0.15 * eat`），
  这才对得上 ADR 0008 的「视距线外不漏风、相机脚下露真方块」。单测与探针按新方向判。

- [x] G39: 过渡带实心，不漏风
  CHECK: 视距 8，相机沿直线快速飞过过渡带，每 0.35 秒截一帧共 10 帧；统计画面下半 55% 里天空色占比
  EXPECT: 任何一帧都不透出天空的洞（天空色占比 0）
  CWD: .
  实测：10 帧（`.tmp-dbg/g39_0..9.png`，x 从 120 到 885，y=130，z=620）天空色占比
  0.00%–0.24%，全部来自画面顶部的真天空，过渡带区域没有洞。

- [x] G40: 两种沙盘尺寸的测试
  CHECK: `run/config/worldbox-common.toml` 的 `size` 依次 512、1024，各跑 `./gradlew runGameTestServer`
  EXPECT: 两种尺寸都 `All 16 required tests passed :)`
  CWD: .
  实测（2026-12-05 06:34 / 06:35）：1024² 跟 512² 各一轮全绿。测完已把 `size` 改回 1024。
## M3b 门禁（城市布局重做：固定宅基地 + 垫平地基 + 由下往上盖，2026-12-04）

> 依据 `docs/adr/0005-city-growth-and-foundation.md` 与 `specs/worldbox-m3b-city-rebuild.md`。
> 布局算法抽到纯 Java 的 `src/main/java/com/yumo233/worldbox/build/CityPlots.java`（零 MC import），
> 15 条 JUnit 在 `src/test/java/com/yumo233/worldbox/build/CityPlotsTest.java`；世界层仍靠 `runGameTestServer`。
> 跑法：`./gradlew test --tests 'com.yumo233.worldbox.build.CityPlotsTest'`、
> `./gradlew runGameTestServer --console=plain`（日志 GBK：`sed 's/\x1b\[[0-9;]*m//g' log | iconv -f GBK -t UTF-8`）。
> 夹具：seed 20260401、cityId 7、cx=cz=500、SEA=66；陡坡地形 `x >= cx+max(6,r/2) ? 140 : 100`，临水地形 `60 : 100`。
> 数字来自一次性探针 `GateNumbers`（照抄测试夹具，跑完删，不进仓库）。

- [x] M3b-1: 宅基地表与人口无关、人口只填前几个槽且单调不减
  CHECK: ./gradlew test --tests 'com.yumo233.worldbox.build.CityPlotsTest'
  EXPECT: `plotsAreStableAcrossPopulation`、`filledPlotsIsMonotonic` 全绿；pop 60 的槽集合是 pop 400 的真子集，字段逐项相同
  CWD: .
  实测（2026-12-04 23:40）：tier1 槽 6 个，pop60 填 5 / pop400 填 6；tier2 槽 8，填 5 / 8；
  tier3 槽 20，填 5 / 16；tier4 槽 32，填 5 / 16。四档 `prefix=是`（低人口集合是高人口集合的前缀，格子与门朝向一致）。
  `filledPlots = clamp(3 + pop/30, 3, HOUSE_CAP[tier])`，`HOUSE_CAP = {0,6,8,20,32}`。

- [x] M3b-2: 零重叠（含 1 格巷，不撞广场/王宫）
  CHECK: 同上，看 `plotsNeverOverlap`
  EXPECT: 四档任意两块宅基地在切比雪夫距离上不相交（含 1 格间隔），且不与广场/王宫相交
  CWD: .
  实测（2026-12-04 23:40）：tier1/2/3/4 宅基地 6/8/20/32 块，两两重叠对数 `0/0/0/0`，撞广场 `0`。
  世界层另用 `CityLayout.houseCells()` 硬碰撞交叉验证：撞了就整块放弃，不再挪位（`tryPlaceHouse` 的挪位循环已删）。

- [x] M3b-3: 拆除真的执行（不再被 drain 丢弃）
  CHECK: ./gradlew runGameTestServer --console=plain
  EXPECT: tier 变化重规划后旧 Plan 占的格子被真拆掉，`city_clear_restores_original_blocks` 逐格还原无残留
  CWD: .
  实测（2026-12-05 01:20）：`城#5 规划30447格，账本记了30453格原样（其中双格植物90格）` →
  `clear 后 30453 格逐格还原一致（建城时改动了 27251 格）` → `PASS city_clear_restores_original_blocks`。
  探针：tier2→tier3 槽位 8→20，旧槽原样保留 0 个（tier 变化整体重铺，旧 Plan 全进 removals），
  拆除任务 `dropFromQueue(addition=false, …)` 恒返回 false，即拆除永不丢弃；`rec` 缺失或 version 不符时用 `rec.original` 还原。
  修 bug 前这里会漏拆：`clear 后还有 41 格没还原`，全是 `tall_grass[half=upper]`（UPPER 先于 LOWER 落地被原版判成 AIR）。

- [x] M3b-4: 城邦（tier3/4）真有整片垫平的地基
  CHECK: 同上 + 探针 `cityPlatformLevelsToMedian` / `steepTerrainIsClampedAndRecorded`
  EXPECT: 城墙内采样列 `groundY` 全等于 `baseY`（= 原始地形中位数），外缘 1~2 格自然过渡
  CWD: .
  实测（2026-12-04 23:40）：tier3 平台 85×85（2r+1，r=42），baseY=100，
  平台内 5355/7225 列本来就平（其余填削到位），被 ±12 截断 1743 列，`maxAbs=12`，最外圈非零 delta `0`；
  tier4 平台 125×125（r=62），baseY=100，11625/15625 列本来就平，截断 3813 列，`maxAbs=12`，最外圈非零 `0`。
  标高取中位数而非均值（被一座山拉偏时不会把整城抬到山腰）；最外圈 delta 强制 0、次外圈减半，最外 1~2 格走 `Palette.foundation` + 碎石过渡。

- [x] M3b-5: 村落（tier1/2）不垫平
  CHECK: 同上，看 `villagesHaveNoPlatform`
  EXPECT: tier1/2 的 `platform == null`，采样列原始高度至少 3 种
  CWD: .
  实测（2026-12-04 23:40）：tier1 `platform=null`、tier2 `platform=null`；tier1/2 的房子仍按 `houseCells` 硬碰撞落在原地形上。
  世界层：`人口20 → tier1 房3栋` / `人口60 → tier2 房5栋`，地基方块数远小于 tier3/4（村 286 格 vs 城邦 32560 格）。

- [x] M3b-6: 自下而上盖、自上而下拆（确定性）
  CHECK: 同上，看 `additionsGoBottomUpAndRemovalsTopDown`
  EXPECT: additions 首格 floorY 最低、末格屋顶最高，y 单调不减；removals 反向；两遍顺序完全相同
  CWD: .
  实测（2026-12-04 23:40）：floorY=100 的首格在最前、roofY=105 的末格在最后，y 单调；换 `shuffle` 种子后排序结果逐项相同。
  实现：`CityPlots.sortBottomUp/sortTopDown` —— 256 桶计数排序（按打包 y 的高 8 位）+ 桶内 `Arrays.sort`，
  不再用 `Arrays.sort(long[])` 按 x 水平扫掠（那就是玩家说的「水平打印」）。`applyPlan` 与 `removeCity` 都走它。

- [x] M3b-7: 高差过大的宅基地改附属建筑（纯装饰）
  CHECK: 同上，看 `annexesAreMinesOnSlopesAndDocksByWater`、`annexesKeepTheirDistance`
  EXPECT: 高差 >12 格 → MINE；临水 → DOCK；附属不进模拟数值，`filledPlots` 前后不变
  CWD: .
  实测（2026-12-04 23:40）：tier3 陡坡 `{MINE=6}`、临水 `{DOCK=6}`；tier4 同样 `{MINE=6}`/`{DOCK=6}`；
  两档 `filledPlots` 前=后=16。附属中心彼此切比雪夫距离 ≥8。
  tier1/2 不生成附属（与不垫平一致）。DOCK=木板桥面 + 栅栏桩 + 船位，MINE=圆石拱洞 + 云杉柱梁 + 铁轨，只放方块不进 `SandboxSim`。

- [x] M3b-8: 农田固定槽只增不减，food 只决定种不种
  CHECK: 同上，看 `farmSlotsAreFixed`
  EXPECT: 田槽位置与数量只由 tier 决定，food 大幅波动时一格不变，只有作物/荒地状态变
  CWD: .
  实测（2026-12-04 23:40）：`FARM_SLOTS = {0,0,4,6,8}`，四档田槽 0/4/6/8 块；
  `planted(200,100)=false`、`planted(200,1000)=true` —— 同一批槽位，只在 `COARSE_DIRT + DEAD_BUSH`（荒）与作物之间切。
  实机 `build info`：tier3 `田6块`、tier4 `田8块`，tier1 `田0块`。

- [x] M3b-9: 确定性（同 seed 同城两遍逐格相同）
  CHECK: 同上，看 `layoutIsDeterministic`、`determinismOnSampledCells` + GameTest `city_layout_is_deterministic`
  EXPECT: 采样 500 格两遍相同，全量 hash 相同；换 seed 结果不同
  CWD: .
  实测（2026-12-04 23:40）：tier4 全量 hash 两遍都是 `-3612186261444940289`；换 seed 不同。
  GameTest：`PASS city_layout_is_deterministic（10488 格逐格相同，换 seed 不同）`。
  随机一律走 `SimRules.mix(seed, cityId, index, salt)`，全仓库无 `Math.random`。

- [x] M3b-10: 不掉帧（单 tick applyPlan + drain < 60 ms）
  CHECK: ./gradlew runGameTestServer --console=plain | grep -a "最慢一帧"
  EXPECT: tier4 最慢一 tick < 60 ms，并报出最慢毫秒数与最长几帧
  CWD: .
  实测（2026-12-05 01:20，默认性能模组档）：tier4 城#6 规划 107975 格，60 tick 铺完（落笔 97719、失败 0，
  有货 58 tick / 空转 2 tick，平均 1684 格/有货 tick），单 tick 最多 3560 格，
  **最慢一帧 20.2028 ms（20202800 ns）**，最慢铺方块帧 20.2028 ms，最慢重规划 97.4312 ms，最慢泵区块 6.8586 ms，
  总耗时 605.2096 ms，超 8 ms 预算 54 tick（超预算只是分更多 tick，不掉帧）。
  纯净档 `-PnoPerfMods`：城#5 规划 100743 格，**最慢一帧 15.142 ms**，最慢重规划 78.7472 ms，最慢泵区块 13.9672 ms，总 761.1826 ms。
  `Stats` 只记 `maxNanos` / `maxReplanNanos` / `maxApplied` 三个极值，没有「最长三帧」数组，故只报上列三项。
  `MAX_BLOCKS_PER_TICK=6000`、`DEFAULT_TICK_BUDGET_MILLIS=8` 未动。

- [x] M3b-11: 不回退
  CHECK: ./gradlew test；./gradlew runGameTestServer --console=plain（默认与 -PnoPerfMods 各一次）；./gradlew runData 两档；./gradlew build -x test
  EXPECT: JUnit 全绿、GameTest 两档 `All 15 required tests passed`、runData 两档 SUCCESSFUL、jar 里 jarjar 条目 0
  CWD: .
  实测（2026-12-05 01:20）：`TEST-…CityPlotsTest.xml` tests=15 failures=0 errors=0，
  `TEST-…SandboxSimTest.xml` tests=8 failures=0 errors=0（合计 23 条，SandboxSimTest 8/8 未回退）。
  GameTest 默认档 `15 GAME TESTS COMPLETE IN 30.65 s` + `All 15 required tests passed :)`；
  `-PnoPerfMods` 档 `15 GAME TESTS COMPLETE IN 40.16 s` + `All 15 required tests passed :)`。
  `runData` 与 `runData -PnoPerfMods` 两次 `BUILD SUCCESSFUL`。
  `build/libs/worldbox-1.0.0.jar` 里 `META-INF/jarjar/` 条目 **0**（共 124 个文件）。
  早期一轮曾偶发红 `far_mesh_height_matches_terrain`（远景包，非本次改动），重跑即绿，后续两档均一次全绿。

- [x] M3b-12: 实机三张截图
  CHECK: runClient 起 1024² 沙盘，aiscaffold HTTP 25606 抓图
  EXPECT: tier1 村落 / tier3 城邦 / tier4 俯视各一张，存 `docs/debug_shots/`
  CWD: .
  实测（2026-12-05 01:49，世界 m3bcity seed 20260401）：`docs/debug_shots/m3b-tier1-village.png`（城#4 @320,320 人口20 tier1）、
  `docs/debug_shots/m3b-tier3-city.png`（城#42 @960,80 人口267 tier3，方块 32560 格）、
  `docs/debug_shots/m3b-tier4-overhead.png`（城#6 @860,180 人口10480 tier4，方块 112769 格，俯视能看到成片地基+房屋网格+城内绿地+外圈田）。
  该目录被 `.gitignore` 忽略，只留路径不提交。机位 y 必须 <192，否则钻进云层糊白。

## M3b-look 门禁（城市外观重做：四级材质 + 整片台地 + 全量重算，2026-12-05）

> 依据 `docs/adr/0007-city-appearance-tiers.md` 与 `C:\Users\Administrator\.orca\bots\bot\specs\worldbox-m3b-look.md`
> （ADR 0007 取代 ADR 0005 第 3–5 条中关于材质与外缘的部分）。同一个分支 `YuMo/m3b-city-rebuild` 上续做。
> 改动范围：`build/CityMaterial.java`、`build/CityPlots.java`、`build/CityLayout.java`、`build/CityBuilder.java`、
> `command/WorldBoxCommands.java`（build status 一行）、`src/test/java/.../build/CityPlotsTest.java`。
> 夹具（探针 `.tmp-m3b/GateLook.java`，跑完删）：seed 20260401、cityId 7、cx=cz=500、SEA=66；
> 陡坡 `x >= cx+max(6,BUILD_RADIUS/2) ? 140 : 100`；断崖 `(x-cx) > 10 ? 200 : 60`；临水 `(x-cx) >= 40 ? 60 : 100`。

- [x] L1: 能构建
  CHECK: ./gradlew build --console=plain
  EXPECT: BUILD SUCCESSFUL，产出 `build/libs/worldbox-1.0.0.jar`
  CWD: .
  实测（2026-12-05 03:04）：**BUILD SUCCESSFUL in 942ms**，jar 385462 字节。
  编译只有 deprecation 注记（`BlockBehaviour` 旧签名，M3 之前就在）。

- [x] L2: 单测全绿 + 新增六项平台/人口断言
  CHECK: ./gradlew test --rerun-tasks --console=plain
  EXPECT: 8 个 testsuite 全绿；CityPlotsTest 新增「每列有顶面（含 d==0）」「平台盖住最远农田」
          「|delta| ≤ 20」「外缘三圈是斜坡且最外圈 delta==0」「同参数两遍平台逐格相同」「人口下降拆尾段槽位」
  CWD: .
  实测（2026-12-05 03:02）：**BUILD SUCCESSFUL in 8s**，共 72 条 0 失败 0 错误：
  CityPlotsTest **21**、TerritoryClaimTest 13、SculptPlanTest 10、SandboxSimTest 8（`[perf] 64 城 / 8 军队，
  1000 tick 平均 0.266 ms，最慢 1.782 ms`）、ScreenProjectorTest 6、SimSnapshotTest 6、SimClientStateTest 5、GodToolsTest 3。
  新增六条方法名：`everyPlatformColumnHasATop`、`platformCoversFurthestFarm`、`platformDeltaNeverExceedsCap`、
  `platformEdgeIsRamp`、`platformIsDeterministic`、`shrinkingPopulationFreesTailPlots`；
  被 ±20 与新半径打破的旧断言已同步（`cityPlatformLevelsToMedian` 改用 `platformRadius`，
  `steepTerrainIsClampedAndRecorded` 文案改 ±20）。
  探针实测：平台内「无顶面」列 **0**、「顶面偏离 baseY」列 **0**；tier3 d==0 列 12321、tier4 22801（全部都有顶面）。
  平台半径 tier2/3/4 = 29/55/75（= wallRadius + FARM_GAP 6 + PLATFORM_MARGIN 6），农田最远外缘 26/53/73，全部在平台内。
  断崖地形 maxAbsDelta = **20**（超 20 格 0 列），tier3 夹住 4410 列、tier4 夹住 8990 列。
  最外圈 tier3 440 列 / tier4 600 列，ramp 标记 **100%**、非零 delta **0**；斜坡带漏标 0、内圈误标 0。
  平台两遍 `delta/ramp/clamped` 全表比对 **相同**（tier3/4 都是 true）。
  人口 900→120：tier2 填 8→7、tier3 20→7、tier4 32→7，被拆的永远是尾段（保留的是前缀 true）。

- [x] L3: 全仓库没有深板岩
  CHECK: grep -rn "DEEPSLATE" src/main/java/
  EXPECT: 零命中
  CWD: .
  实测（2026-12-05 03:13）：**0 行**。`CityMaterial.TIER4` 整套换成石砖 + 石英/闪长岩；
  `CityLayout` 里 `DARK_STONE`/`RETAINING`/`TRANSITION` 与 5 个深板岩常量全删。
  四级材质：tier1 泥土/砂土/干草顶不动；tier2 橡木板墙 + 橡木原木角柱 + 橡木楼梯瓦顶 + 圆石地基 + 砾石路；
  tier3 石砖墙 + 錾制石砖点缀 + 平滑石头地面；tier4 石砖墙 + 石英壁柱/广场 + 平滑石头路 + 錾制石英宫殿。
  `Palette` 19 字段（原 14 + `groundTop`/`retaining`/`slope`/`palaceWall`/`palaceAccent`），TIER1 给泥土系占位。

- [x] L4: 世界门禁两档全绿
  CHECK: mcgate acquire --kind headless → ./gradlew runGameTestServer --console=plain（1024 与 512 各一次）
  EXPECT: 两档 `All 21 required tests passed`
  CWD: .
  实测（2026-12-05 02:50 / 02:52）：1024 档 `21 GAME TESTS COMPLETE IN 43.57 s` + `All 21 required tests passed :)`；
  512 档 `21 GAME TESTS COMPLETE IN 22.04 s` + `All 21 required tests passed :)`。
  7 条 `city_*` 全 PASS（含 `city_clear_restores_original_blocks`、`city_layout_is_deterministic`）。
  跑完 `run/config/worldbox-common.toml` 的 `sandbox.size` 已改回 **512**。

- [x] L5: 数据生成两档
  CHECK: ./gradlew runData；./gradlew runData -PnoPerfMods
  EXPECT: 两次 BUILD SUCCESSFUL
  CWD: .
  实测（2026-12-05 02:52 / 02:53）：`BUILD SUCCESSFUL in 17s` / `BUILD SUCCESSFUL in 16s`。

- [x] L6: 不重复嵌 jar
  CHECK: unzip -l build/libs/worldbox-1.0.0.jar | grep -c "META-INF/jarjar/"
  EXPECT: 0
  CWD: .
  实测（2026-12-05 03:04）：输出 **0**。

- [x] L7: tier4 不掉帧（最慢单 tick < 60 ms）
  CHECK: ./gradlew runGameTestServer --console=plain | grep -a "最慢一帧"
  EXPECT: tier4 最慢一 tick applyPlan + drain < 60 ms，报最慢毫秒数与最长三帧
  CWD: .
  实测：**1024 档最慢一帧 12.6343 ms / 512 档 8.7512 ms**，均远低于 60 ms。
  1024 档 tier4 城#8 规划 97208 格，68 tick 铺完（落笔 83122、失败 0，有货 54 / 空转 14，平均 1539 格/有货 tick），
  单 tick 最多 2801 格，最慢重规划 111.1608 ms，最慢泵区块 8.4234 ms，总 586.8478 ms；
  对账 `97208 = 已铺 97252 + 失败 0 + 让 0`。
  512 档城#8 规划 97222 格，55 tick 铺完（落笔 80917、失败 0，有货 41 / 空转 14，平均 1973 格/有货 tick），
  单 tick 最多 3392 格，最慢重规划 68.3301 ms，最慢泵区块 3.9705 ms，总 450.611 ms；
  对账 `97222 = 已铺 97091 + 失败 0 + 让 222`。
  `Stats` 补了 `secondTickNanos`/`thirdTickNanos` + `slowestThreeMillis()`，`/worldbox build status` 现在打「最长三帧 a/b/c ms」；
  M3b-10 那条「没有最长三帧」的欠账已清。`MAX_BLOCKS_PER_TICK=6000`、`DEFAULT_TICK_BUDGET_MILLIS=8` 未动。

- [x] L8: 实机三张截图
  CHECK: mcgate acquire --kind visual → runClient 1024² 沙盘 → aiscaffold HTTP 抓图
  EXPECT: tier4 俯视 / tier4 侧视 45° / tier2 俯视各一张，存 `docs/debug_shots/`
  CWD: .
  实测（2026-12-05 03:38–03:47）：**已做**。等 `yumoai-aui-inject` 的 visual 槽空出后才 acquire
  （`ACQUIRED slot=visual holder=m3b-look hold=20min`），拍完 `RELEASED slot=visual holder=m3b-look`。
  客户端 `./gradlew runClient -Dsandbox.size=1024`，世界 `look`（seed 20260401），
  `/worldbox enter` + `sim tick 400` → 112 座城（tier4 31 / tier3 69），HUD 用 `/worldbox ui hud|labels|territory|armies off` 关掉。
  注意：`-Daiscaffold.port` 覆盖不生效，实际端口是 `run/config/aiscaffold-common.toml` 里的 **25606**
  （**25602 是主人开发端，禁用**）；curl 带 `--ssl-no-revoke`。
  三张图（`docs/debug_shots/` 在 `.gitignore`，只留本地）：
  - `m3b-look-overhead.png`：tier4 云起城（城#1 @512,512）俯视 y=190
  - `m3b-look-street.png`：tier4 街景 45°（机位 640,100,440，yaw 135 / pitch 14）
  - `m3b-look-wall.png`：tier4 铜锣堡9（城#26 @507,307）俯视 y=165
  另存 `m3b-look-tier2-top.png` / `m3b-look-tier4-top.png` / `m3b-look-tier4-side45.png`。
  看图结论（文字，未附图）：地面是**草**不是整片石，石砖只走路网与房基；城墙下面是**实心石砖**填到地面；
  **没有黑白条纹**地基；平台外缘是**斜坡/挡土墙**逐级下沉不是断崖；tier2 村落无平台、地形自然起伏；
  tier4 内部大片草地 + 石砖路网。ADR 0007 的三条外观要求实机全部对上。

## 打包自检：worldbox 只当使用方，自己不嵌任何 jar

- CHECK: unzip -l build/libs/worldbox-1.0.0.jar | grep -c "META-INF/jarjar/"
  EXPECT: 输出 0（第三方库由 yumoai 的 jarJar 负责，worldbox 不重复嵌）

## 当前状态（2026-12-04，WorldBox M1 沙盘 + 上帝视角 + 远景地形网格 v1）

G1–G16 全绿，worldbox jar 里 `META-INF/jarjar/` 计数为 0。

**默认尺寸改成 1024×1024**（`SandboxParams.DEFAULT_SIZE=1024`、`MAX_SIZE=2048`、
`Config` 的 `sandbox.size` 默认 1024、范围 128~2048），所以下面这套数字都是 1024 下的实测。

M1 地形（`./gradlew runGameTestServer`，GameTestServer 固定种子、`sandbox.size=1024`）：

- 中心区块 32,32 地表 y=71
- 8 个采样点 `[65, 68, 73, 74, 71, 74, 71, 75]`（最低 65 最高 75，差 10）
- 全盘 1024 列地面 y∈[57, 93]，有水 85 列（8.30%）
- 地面高度直方图 `56-59:11 60-63:47 64-67:144 68-71:296 72-75:298 76-79:186 80-83:39 88-91:2 92-95:1`
- 镶边：西 5/5、东 5/5 命中，共 156 个区块铺完
- 收尾 `========= 8 GAME TESTS COMPLETE IN 46.74 s ======================` / `All 8 required tests passed :)`

远景网格（同一次运行）：

- 16 个区域、1166279 四边形、2105008 顶点、6997674 索引，建网格 157 ms
- 高度图 1024×1024：原始 3145742 字节 → 压缩 255718 字节（8.1%），生成 73 ms + 打包 119 ms
- 高度图 vs 真方块 12 点最大差 1 格
- 颜色族 `{SAND=52460, GRASS=447178, FOREST=328474, ROCK=16000, WATER=64445}`，黑虚空占 11.0%

`-Dsandbox.size=2048` 也跑了一遍（见 `docs/reports/far-mesh-v1.md`）：16384 个区块、64 个远端区域、
4461636 四边形，同样 8 条全绿；跑完配置仍是默认 1024。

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
  - `/worldbox enter` 进沙盘，能看到 1024×1024 的棋盘、边缘那圈石砖镶边清楚
  - 远景体素层（交付 A，2026-12-05 起）：
    - 飞到 y=560 往下看，整块棋盘是台阶状的立体沙盘（不是平滑斜面），棋盘外是海不是黑虚空
    - 从高空一路俯冲到地面，真方块出现时远景层退让、接缝是随机麻点不是一条直线，脚下不是空洞
    - 飞到棋盘边缘看侧壁与底锥插进海里，没有明显穿帮
    - 任意视距下远景都完整可见（远裁剪面固定 2150 格，不再被 768 格的默认远平面切掉）
    - 台阶像不像"积木沙盘"、麻点接缝好不好看、V 切换有没有突兀感 —— 只能人眼看
  - 旁观者模式能自由飞、能穿墙、能加速（滚轮调速）
  - `/worldbox leave` 回到进来的位置，游戏模式恢复成进去之前的
  - `/worldbox god off` 落在当前位置的地面上，不摔伤
  - 在非沙盘维度执行 `/worldbox leave` 或 `/worldbox god on` 只给人话提示，不报错

## 备注

- Java 21 固定写在 `gradle.properties` 的 `org.gradle.java.home`，别改
- 首次构建/换依赖会下载 Minecraft 工件，慢是正常的
- 版本号改了 `mod_version` 之后，G4 里的 jar 名和期望版本要一起改
- yumoai 是本地 Maven 坐标（`com.yumo233:yumoai`），先在 yumoai 工程跑 `./gradlew publishToMavenLocal`；解析不到就**停下来报告**，别换版本、别改 yumoai 迁就

## 开发性能模组档（P1–P5）

开发环境的 `run*` 任务默认加载性能模组；`-PnoPerfMods` 一键关掉，回到纯净环境。
门禁照常在**装模组的环境**下跑，每条给出两档结果并列；任一条出现「带模组红 / 纯净绿」必须两个结果并列照抄，
不许改测试迁就。

- Sodium `0.8.13+mc1.21.1`（`maven.modrinth:sodium`，**仅客户端**）
- FerriteCore `7.0.3`（`maven.modrinth:ferrite-core`，双端）
- C2ME `0.4.0-alpha.0.124+1.21.1`（`maven.modrinth:c2me-neoforge`，双端）

三条只进开发运行时（Sodium → `clientAdditionalRuntimeClasspath`，FerriteCore/C2ME → `localRuntime`），
禁 `implementation`、禁 `jarJar`：发布 jar 必须与开关无关、字节级一致
（本仓库不嵌 jar，`META-INF/jarjar/` 基线就是 0，改完仍是 0）。

| # | 命令 | 期望 | 结果 |
|---|---|---|---|
| P1 | `./gradlew clean build` 与 `./gradlew clean build -PnoPerfMods` | 两档 jar 逐字节相同；`META-INF/jarjar/` 计数与基线相同（**基线 0**）；jar 内无性能模组条目 | ✅ 改动前基线 `worldbox-1.0.0.jar` = 104,207 B / sha256 `0a7132d0…89dcde0ab9`；两档与基线三份 `cmp` 全 IDENTICAL，同 104,207 B 同 sha；`META-INF/jarjar/` = 0；`unzip -l \| grep -icE 'sodium\|ferrite\|c2me'` = 0 |
| P2 | `./gradlew runClient --console=plain` → 再 `./gradlew runClient -PnoPerfMods --console=plain` | 默认档 Mod List 读到三个模组；纯净档三个都 0 命中 | ✅ 默认档 Mod List **32** 条（Sodium 0.8.13+mc1.21.1 / Ferrite Core 7.0.3 / C2ME 0.4.0-alpha.0.124+1.21.1 + 20 个 c2me 子模块 + 4 个 Forgified Fabric API），`mc.mods` count=32，`grep -cE 'ferritecore\|c2me\|sodium'` = **1237**；纯净档 Mod List **6** 条（aiscaffold / ApricityUI / Minecraft / NeoForge / WorldBox / Yumo AI），`mc.mods` count=6，同一条 grep = **0** |
| P3 | `./gradlew runData` / `runData -PnoPerfMods` / `runGameTestServer` / `runGameTestServer -PnoPerfMods`（**8 条 GameTest 两档都跑**） | 四条都 `BUILD SUCCESSFUL`；8 条测试两档全绿，数字并列照抄 | ✅ runData：默认档 18s、Mod List 27 条、`grep -cE 'ferritecore\|c2me\|sodium'` = 694；纯净档 13s、Mod List 6 条、grep = 0。GameTest：默认档 **8/8 全绿 49.18s**（第二次 45.24s），纯净档 **8/8 全绿 49.76s**（第二、三次 47.81s / 47.28s），两档都打印 `All 8 required tests passed :)`。全部数字并列见下表 |
| P4 | 默认档 `runClient` 里经 aiscaffold 的 HTTP 造世界 + `/worldbox enter` 进沙盘 + 开视频设置，用 `/api/screen/shot` 取证 | 画面正常、沙盘远景网格与真方块都渲染出来、视频设置被 Sodium 接管；纯净档同场景同画面、视频设置是原版 | ✅ `docs/debug_shots/worldbox-perf-01-world.png`（出生点世界正常渲染，非黑非倒置）、`worldbox-perf-02-sandbox.png`（沙盘 y=40 看地形底面 + 进入提示「远景网格高度图：1024×1024，原始 3145742 字节 → 压缩 255973 字节」）、`worldbox-perf-03-sandbox-top.png`（y=220 俯视 1024 棋盘，远景网格彩色地形 + 棋盘外黑虚空 + 石砖镶边）；`worldbox-perf-04-sodium-video.png` 打开的是 `net.caffeinemc.mods.sodium.client.gui.VideoSettingsScreen`（侧栏 Sodium 0.8.13 / General / Quality / Performance / Advanced）；对照 `worldbox-pure-04-vanilla-video.png` 是原版 `net.minecraft.client.gui.screens.options.VideoSettingsScreen` |
| P5 | 默认档客户端跑着，`curl -s --ssl-no-revoke -o shot.png http://127.0.0.1:25606/api/screen/shot` | 返回非全黑 PNG | ✅ HTTP 200，298,189 B，854×480，平均 RGB `[111.1, 133.8, 141.0]`，非黑像素 405,494/409,920 = **99.0%**（`docs/debug_shots/worldbox-perf-01-world.png`）；同一次运行里沙盘俯视图 710,085 B、非黑 99.4% |

### P3 数字并列（8 条 GameTest，两档各跑，逐条对照）

| 用例 | 默认档（Sodium + FerriteCore + C2ME） | 纯净档 |
|---|---|---|
| `far_mesh_shots_and_colors` | PASS，16 块区域，1,166,279 四边形 / 2,105,008 顶点 / 6,997,674 索引，建网格 **214 ms** | PASS，同 16 块区域 / 同 1,166,279 四边形 / 2,105,008 顶点 / 6,997,674 索引，建网格 **189 ms** |
| `far_mesh_height_matches_terrain` | PASS，高度图生成 **63 ms**，12 点最大差 1 格 | PASS，高度图生成 **94 ms**，12 点最大差 1 格（12 点取值与默认档逐点相同） |
| `far_mesh_build_count_stable` | PASS，剔除演练 50 轮、800 块换索引，网格构建次数 **1** | PASS，同 50 轮 / 800 块 / 构建次数 **1** |
| `sandbox_border_rim_placed` | PASS，镶边 156 区块，西 5/5、东 5/5 抽样命中 | PASS，同 156 区块、同 5/5、5/5 |
| `sandbox_commands_registered` | PASS | PASS |
| `sandbox_terrain_has_relief` | PASS，中心 y=71；8 点 `[65,68,73,74,71,74,71,75]` 极差 10；全盘 **y∈[57,88]**（最高在 `712,88,776`），有水 85 列 8.30%；直方图 `56-59:11 60-63:47 64-67:144 68-71:296 72-75:298 76-79:188 80-83:39 88-91:1` | PASS，中心 y=71；8 点同 `[65,68,73,74,71,74,71,75]` 极差 10；全盘 **y∈[57,93]**（最高在 `128,93,768`），有水 85 列 8.30%；直方图 `56-59:11 60-63:49 64-67:142 68-71:296 72-75:298 76-79:186 80-83:39 88-91:2 92-95:1` |
| `far_mesh_heightmap_packing` | PASS，1024×1024 原始 3,145,742 B → 压缩 255,718 B（8.1%），生成 58 ms + 打包 139 ms = **197 ms** | PASS，同 3,145,742 B → 255,718 B（8.1%），生成 59 ms + 打包 120 ms = **179 ms** |
| `sandbox_outside_board_is_void` | PASS | PASS |

`All 8 required tests passed :)` 与耗时：默认档 49.18 s / 45.24 s；纯净档 49.76 s / 47.81 s / 47.28 s。

**这里有一条必须交代的差异，不是失败，也没改测试：** `sandbox_terrain_has_relief` 的全盘扫描极值在两档间稳定不同——
默认档最高 y=88，纯净档最高 y=93（都满足断言 `boardMax ≤ 95`；≥90% 列落在 y=60~91 也两档都满足）。
隔离实验：

- 默认档只去掉 C2ME（只用 FerriteCore）→ 结果与纯净档完全相同（y∈[57,93]，最高 `128,93,768`）；
- 默认档保留 C2ME、把 `run/config/c2me.toml` 的 `[vanillaWorldGenOptimizations] useDensityFunctionCompiler = "false"` → 也变成 y∈[57,93]、最高 `128,93,768`；
- 两次实验 8 条测试都仍然全绿。

结论：差异来自 C2ME 的密度函数编译器（DFC）改了原版噪声的极值细节，不是 FerriteCore，也不是世界生成坏了。
默认档内部是确定性的（两次跑数字完全一致），纯净档内部也确定（低桶 ±2 的抖动只在 60~67 这两档）。

### 客户端这道门禁怎么跑（本仓库没有自己的 HTTP 接口）

P4/P5 用的是 **aiscaffold** 的 HTTP 接口（worldbox 自己不提供）。做法和 yumoai 一样：
把 `aiscaffold-1.0.0.jar`（185,425 B，由 mc-ai-scaffold 构建产出）放进 `run/mods/`，两档客户端都带着它跑，
所以 P2 的 Mod List 两档都会多一个 `AI Scaffold 1.0.0`，对照只看性能模组那几行。

- 端口本档用 **25606**（`run/config/aiscaffold-common.toml` 里 `[http] port = 25606`；
  注意文件名是 `aiscaffold-common.toml`，写 `aiscaffold.toml` 不生效，会回退默认 25599）。
- 起客户端前先拿机器级槽位：`mcgate.cmd acquire --holder "<任务名>" --kind visual --hold 30`，跑完 `release`。
- 造世界：`POST /api/call`，体形状 `{"name":"client.createWorld","args":{"name":"perf-check","seed":"12345","gamemode":"creative","worldType":"default"}}`
  （实际生成的存档名是 `scaffold` / 第二次 `scaffold-2`，不是传进去的 `perf-check`）。
- 进沙盘：`{"name":"client.command","args":{"command":"/worldbox enter"}}`，玩家会被切旁观者并传送到中心上方 40 格。
- 开视频设置：`client.key ESC` → `client.tap 160,144`（Options...）→ `client.tap 134,121`（Video Settings...），
  GUI 坐标是 427×240 缩放空间。
- 截图：`curl -s --ssl-no-revoke -o shot.png http://127.0.0.1:25606/api/screen/shot`（854×480）。

复跑 P1–P3：

```bash
./gradlew clean build --console=plain && cp build/libs/worldbox-1.0.0.jar /tmp/perf.jar
./gradlew clean build -PnoPerfMods --console=plain && cmp /tmp/perf.jar build/libs/worldbox-1.0.0.jar && echo IDENTICAL
./gradlew runData --console=plain
./gradlew runData -PnoPerfMods --console=plain
./gradlew runGameTestServer --console=plain
./gradlew runGameTestServer -PnoPerfMods --console=plain
```

## M4 门禁（沙盘呈现与 HUD，2026-12-05）

分支 `YuMo/sanddab-m4-hud`，基线 `master` = `ebdc12c`。全部条目为本机实跑输出原文。

- [x] M4-1: 编译与 JUnit 全绿
  CHECK: ./gradlew build test --console=plain
  EXPECT: BUILD SUCCESSFUL，且 M4 新增单测全过
  CWD: .
  实测（2026-12-05 00:04）：
  ```
  > Task :check
  > Task :build
  BUILD SUCCESSFUL in 11s
  7 actionable tasks: 2 executed, 5 up-to-date
  Configuration cache entry reused.
  ```
  单测统计（同一轮 JUnit 输出）：`ScreenProjectorTest` 6、`SimClientStateTest` 5、
  `TerritoryClaimTest` 14、`SimSnapshotTest` 6、`SandboxSimTest` 8，`failures=0 errors=0`。

- [x] M4-2: 数据生成（runData）不报错
  CHECK: ./gradlew runData --console=plain
  EXPECT: BUILD SUCCESSFUL
  CWD: .
  实测（2026-12-05 00:05）：`BUILD SUCCESSFUL in 14s` / `8 actionable tasks: 1 executed, 7 up-to-date`。

- [x] M4-3: 纯逻辑单测覆盖编解码、投影、剔除、点选
  CHECK: ./gradlew test --tests '*SimSnapshotTest*' --tests '*ScreenProjectorTest*' --tests '*SimClientStateTest*'
  EXPECT: 编解码（含空列表 / 500 城）、投影方向与剔除、点选最近者胜全部通过
  CWD: .
  实测：见 M4-1 统计。用例清单 —
  `SimSnapshotTest`：roundTripEmptyLists / roundTripAllFields / roundTripFiveHundredCities /
  longNameGetsTruncatedNotBroken / rejectsBadMagicAndTruncatedData / signatureChangesWithState；
  `ScreenProjectorTest`：centerPointProjectsToScreenCenter / rightAndUpProjectInRightDirections /
  behindCameraIsNull / cullingRules / pickChoosesNearestWithinRadius / pickSkipsPointsBehindCamera；
  `SimClientStateTest`：clean / periodFollowsSpeed / interpFractionGrowsFromZeroToOne /
  armyPositionInterpolatesBetweenSnapshots / missingPreviousSnapshotUsesCurrentPosition /
  localSelectionOverridesUntilServerConfirms。

- [x] M4-4: GameTest 校验下发快照与模拟核心一致
  CHECK: ./gradlew runGameTestServer --console=plain
  EXPECT: 新增 `sim_sync_snapshot_matches_sim` 通过，其余 M1/M3 测试不回归
  CWD: .
  实测（2026-12-05 00:06，run/logs/latest.log 原文）：
  ```
  [worldbox-gametest] PASS sim_sync_snapshot_matches_sim day=0 speed=0 cities=7 armies=0 polities=3
  ========= 16 GAME TESTS COMPLETE IN 31.84 s ======================
  All 16 required tests passed :)
  ```

- [x] M4-5: 真客户端截图——疆域、名牌、顶栏同时在画面里
  CHECK: ./gradlew runClient（aiscaffold 端口 25608）→ 进世界 `m3city` →
        `execute as Dev at Dev run worldbox enter` → `worldbox sim speed 4` 跑到 day117 → `sim speed 0` →
        `execute in worldbox:sandbox run tp Dev 562 150 512 180 90` → 截图
  EXPECT: ≥2 片不同颜色疆域 + ≥2 个带人口的名牌 + 顶栏含「第 N 天」
  CWD: .
  实测（2026-12-05 00:08）：`docs/debug_shots/m45-final2.png`。
  - 顶栏原文：`第 117 天 · 已暂停 · 城 29 座 · 在外军队 1 支`。
  - 左上：`未选中（左键点城/军队，Tab 切城）`。
  - 名牌两块清晰可读：`云起城 · 97人 / 兵力 1`、`霜谷堡5 · 98人 / 兵力 9`（另有同屏 4 块被裁边）。
  - 疆域两片不同色：左半「云起城」一片青蓝色块，右半「霜谷堡5」一片橙褐色块，均贴着地形逐格铺开。

- [x] M4-5b: 疆域是按格宣称的拼图，不是圆圈，也不是一片死色
  CHECK: ./gradlew test --tests '*TerritoryClaimTest*'（gateM45bJitterAndVoronoi 用例直接打数字）
  EXPECT: (a) 一片陆地亮度级数 ≥3；(b) 相邻格对归属跳变与垂直平分线偏差中位数 ≤2 采样格
  CWD: .
  实测原文（CELL=2，1024 沙盘 = 512×512 采样格）：
  ```
  M4-5b(a) 陆地取样 400 格，亮度级数 = 18 种
  M4-5b(b) 25 个交界格对，偏差中位数 = 1.0 采样格（上限 2），最大 1
  M4-5b(c) 深浅两档：浅 205 格 / 深 819 格，浅色占比 20%
  ```
  说明：深浅两档已在提交 `5435ce6` 撤回（(c) 只作历史记录）；现役画法是单色 + ±4% 每格抖动。
  实机侧佐证：客户端日志 `[worldbox] 疆域宣称重建（逐格填充）：112 城 / 249119 采样格有主 /
  256500 四边形 / 1026000 顶点，232 ms`。

- [x] M4-6: 军队旗帜随时间移动（两次截图屏幕位置不同）
  CHECK: `worldbox sim attack 1 2` 出兵 → `worldbox sim speed 1` → 隔 5 秒连拍两张
  EXPECT: 旗帜在两张图里的屏幕位置不同
  CWD: .
  实测（2026-12-05 23:55，机位 `tp Dev 537 90 523 141 45`，军 #1 沿 x 轴行军）：
  - `docs/debug_shots/m46-a.png`：旗面（王国 1 蓝 `#4FA3FF`）像素质心 **(497.5, 260.0)**，
    像素数 1426，bbox=(475,245)-(520,275)。
  - `docs/debug_shots/m46-b.png`：质心 **(647.0, 380.0)**，像素数 1855，bbox=(621,363)-(673,397)。
  - 屏幕位移 **Δ=(+149.5, +120.0) px，直线 191.7 px**；同一窗口内军队世界坐标从 x≈532 走到 x≈544（+12 格）。
  - 两图整帧 `diff>8 = 7122` 像素（top 1531 / mid 2642 / bottom 2949）。
  - 放大件：`m46-a-z.png`、`m46-b-z.png`（×6 裁剪），可见黑色旗杆 + 3×2 蓝色旗面 + 脚下蓝色地面圈弧线。
  - 噪声基线：同一机位不做任何操作连拍两张 `diff>8 ≈ 234`，本组 7122 远高于基线。

- [x] M4-7: 点选 / 切换城，左上选中面板跟着变
  CHECK: aiscaffold `client.key {"key":"TAB"}` → `worldbox ui status` → 再 Tab → 再 status + 截图
  EXPECT: `selected` 从 none 变成 city:<id>，面板内容换成该城
  CWD: .
  实测（2026-12-05 23:59–00:00，日志原文）：
  ```
  [23:59:49] [worldbox] ui status day=117 speed=0 cities=29 armies=1 selected=city:1 hud=on labels=on territory=fill armiesOn=on
  [00:00:02] [worldbox] ui status day=117 speed=0 cities=29 armies=1 selected=city:2 hud=on labels=on territory=fill armiesOn=on
  ```
  `client.key {"key":"TAB"}` 返回 `{"ok":true,"key":"TAB","code":258,"mode":"keyboard"}`。
  截图 `m47-sel1.png` / `m47-sel2.png`，裁剪放大 `m47-sel1z.png` / `m47-sel2z.png`：
  面板从 `城市 #1 云起城 / 王国: 玩家部落 / 人口: 97 …` 换成 `城市 #2 霜谷堡5 / 王国: 银杉联盟 / 人口: 98 …`。
  **已知限制**：aiscaffold 的 `client.tap {"x":300,"y":235}` 返回 `{"ok":true,"x":300,"y":235,"button":0,"mode":"world"}`，
  之后 `selected` 仍是 none —— 它走 `InputInjector` 的 `worldClick` 分支，合成不出 NeoForge
  `InputEvent.MouseButton.Pre`，所以「鼠标左键 40 像素内点选最近城/军队」这条在本环境无法自动化验证，
  本轮只验到键盘 Tab 切城 + 命令 `ui select "city:N"` / `ui select "army:N"`（早前实测
  `ui select "army:5"` 后面板正确显示 `军队 #5 / 兵力 / 出发城 / 目标城 / 行军 / 坐标`）。
  鼠标路径的代码是 `SandboxInputHandler.onMouseButton`，40 像素阈值 + 最近者胜由
  `ScreenProjector.pickNearest` 单测覆盖（pickChoosesNearestWithinRadius）。

- [x] M4-8: HUD 开关前后画面有像素差
  CHECK: `worldbox ui hud on` → 截图 → `worldbox ui hud off` → 截图 → 比像素
  EXPECT: 差异 > 0 并给出 Diff 数字
  CWD: .
  实测（2026-12-05 00:00，机位 `tp Dev 537 90 523 141 45`，单变量、间隔 4 秒）：
  ```
  size=854x480 total=409920 diff>0=47734 diff>8=39096
  diff>8 bbox=(6, 8, 702, 467)
    top(0-160)=33470
    mid(160-320)=5352
    bottom(320-480)=274
  ```
  截图 `docs/debug_shots/m48-on.png` / `m48-off.png`；差异集中在顶栏（top 33470）与左上选中面板（mid 5352）。

## M5 门禁（世界盒子神级干预，2026-12-04）

> 三招落在新包 `src/main/java/com/yumo233/worldbox/god/`：
> `SculptPlan`（纯地形规划，不引用任何 `net.minecraft` 类型）+ `SculptService`（分帧落方块、改完立刻重发高度图、撤销栈深 8）
> + `SculptUndoStack` + `SettleService`（放移民立城，建完直接喂给 CityBuilder）+ `OrderService`（对城下令，只调 `SimControl`）
> + `GodTools` / `GodPermissions`（权限判定与状态文本）+ `SandboxGodCommands`（指令层）。
> 挂载只在 `WorldBoxCommands.onRegisterCommands` 那条链上加了 `.then(SandboxGodCommands.node())`、
> `.then(SandboxGodCommands.settleNode())`、`.then(SandboxGodCommands.orderNode())`、`.then(SandboxGodCommands.statusNode())`，
> pixel / sim / build / ui 四段一行没动；sim 包的数学也没动。
> 新增两项配置：`sandbox.minSurfaceY`（默认 40）、`sandbox.maxSurfaceY`（默认 95），捏地形夹在这个区间里。
> 纯逻辑断言走 JUnit（21 条），真方块 / 真行军走 `runGameTestServer`（`M5GameTest.java` 五条，并入原有 15 条共 20 条）。
> 日志先转码再 grep：`sed 's/\x1b\[[0-9;]*m//g' <log> | iconv -f GBK -t UTF-8`。

- [x] M5-1: 整体编译不碎
  CHECK: ./gradlew build --console=plain
  EXPECT: `BUILD SUCCESSFUL`，JUnit 全绿
  CWD: .
  实测（2026-12-04 21:11）：`BUILD SUCCESSFUL in 1s` / `7 actionable tasks: 1 executed, 6 up-to-date`。
  JUnit 明细见 M5-3 那一轮（`--rerun-tasks` 原文，21 条全 PASSED）。

- [x] M5-2: 数据生成不碎
  CHECK: ./gradlew runData --console=plain
  EXPECT: `BUILD SUCCESSFUL`
  CWD: .
  实测（2026-12-04 21:02）：`BUILD SUCCESSFUL in 22s` / `8 actionable tasks: 1 executed, 7 up-to-date`。
  过程记录：本机第一次跑这条卡了 28 分钟才 `BUILD FAILED`（`Process 'command ...java.exe' finished with non-zero exit value -1`）。
  `jcmd <pid> Thread.print` 抓到主线程停在 `oshi.driver.windows.wmi.Win32Processor.queryProcessorId`
  ← `com.ishland.c2me.base.ModuleEntryPoint.tryFetchCoreCount0`，日志原文：
  `[main/WARN] [os.ut.pl.wi.WmiQueryHandler/]: COM exception querying Win32_Processor, which might not be on your system. Will not attempt to query it again. Error was -2147217358: Failed to enumerate results.`
  —— 是 WMI 间歇性挂起，不是代码问题；WMI 恢复后同一条命令 22 秒过。同机另一个坑是内存不足时 JVM 直接崩：
  `Native memory allocation (mmap) failed to map 98566144 bytes for G1 virtual space` / `页面文件太小，无法完成操作`，
  所以本机跑 Gradle 一律带 `JAVA_TOOL_OPTIONS="-Xmx1g"`。

- [x] M5-3: 纯逻辑单测（SculptPlan / GodTools）
  CHECK: ./gradlew test --rerun-tasks --console=plain
  EXPECT: 21 条全 PASSED；SculptPlanTest 10 条覆盖半径形状、上下边界夹紧、flatten 取中心、undo 往返与栈深 8、盘外与禁改列跳过、非法参数；GodToolsTest 3 条覆盖 `allowed(int)` 权限判定、拒绝文本、状态行格式
  CWD: .
  实测（2026-12-04 21:02）：`BUILD SUCCESSFUL in 7s` / `6 actionable tasks: 6 executed`，21 条原文：
  ```
  GodToolsTest > statusLineMatchesGateFormat() PASSED
  GodToolsTest > onlyPermissionTwoAndAboveMayTouchTheWorld() PASSED
  GodToolsTest > denyMessageIsExact() PASSED
  SculptPlanTest > lowerIsClampedAtMin() PASSED
  SculptPlanTest > undoStackKeepsDepthEightAndDropsOldest() PASSED
  SculptPlanTest > raiseIsClampedAtMaxWithCorrectCount() PASSED
  SculptPlanTest > forbiddenColumnsAndOutsideBoardAreSkipped() PASSED
  SculptPlanTest > modeParseIsCaseInsensitive() PASSED
  SculptPlanTest > radiusShapeIsACircleWithinTenPercent() PASSED
  SculptPlanTest > flattenUsesCenterHeight() PASSED
  SculptPlanTest > undoStackPopOnEmptyReturnsNullAndClearWorks() PASSED
  SculptPlanTest > applyThenUndoRestoresEveryCell() PASSED
  SculptPlanTest > invalidArgumentsThrow() PASSED
  SandboxSimTest > marchSpeed() PASSED
  SandboxSimTest > famine() PASSED
  SandboxSimTest > growth() PASSED
  SandboxSimTest > colonize() PASSED
  SandboxSimTest > perf() PASSED
  SandboxSimTest > determinism() PASSED
  SandboxSimTest > warAndBattle() PASSED
  SandboxSimTest > stability() PASSED
  ```
  断言口径：半径形状那条，半径 8 的 raise 改的列数要在 π·r² 的 ±10% 内
  （`changed >= expected * 0.9 && changed <= expected * 1.1`），并逐列断言 `dx*dx + dz*dz <= 64`、`oldTop==70`、`newTop==74`；
  夹紧两条分别用中心高度 93 + raise 8、中心高度 41 + lower 8，逐列断言 `newTop==95` / `newTop==40` 且 `clamped == columns().size()`；
  flatten 那条断言圆内每列 `newTop` 都等于中心列原高度；undo 往返那条先 `SculptPlan.apply` 落到高度数组，再 `SculptPlan.undo`，
  用 `assertArrayEquals` 逐格比原数组；栈深那条连压 10 次只有 8 条留下、最老的被丢。
  权限那条：`GodTools.allowed(-1/0/1)` 全 false，`allowed(2/3/4)` 全 true。

- [x] M5-4: sculpt 抬地形，undo 逐格复原
  CHECK: ./gradlew runGameTestServer --console=plain （用例 `m5_sculpt_raise_and_undo`）
  EXPECT: 中心列抬高 8 格、半径外列方块不变、盘外不变；`worldbox sculpt undo` 后圆内每一格回到原方块状态
  CWD: .
  实测（2026-12-04 21:03）日志原文：
  ```
  M5-4 捏地形选址 x=512 z=64 top=65 cities={#1@(512,512)t1, #2@(612,512)t1, #3@(612,612)t1, #4@(256,768)t3, #5@(4,4)t3, #6@(256,256)t3}
  M5-4 抬高后中心=73 半径外=62 改了 197 列
  PASS m5_sculpt_raise_and_undo
  ```
  说明：工单写的是 `sculpt at 512 <中心z>`，但开局玩家城可能就压在 (512,512)，所以沿 x=512 找一块离所有城建筑足迹最远的空地再捏，
  日志里把当时六座城的坐标一起打出来，方便复现。断言细节：`plan.clamped()==0`（选的点不碰边界）、`pending()==0`（分帧全铺完）、
  重发序号 +1、撤销栈 1 → `undo` 后 0、半径外列 `x+12` 前后高度相同。undo 是逐格比 `BlockState`（不是只比高度），
  圆内每列录 `oldTop..oldTop+8` 共 9 格。
  这条第一次跑是红的：`M5-4 撤销后 (507,70,73) 没复原：原 Block{minecraft:short_grass}，现 Block{minecraft:air}`。
  根因是 `SculptService` 正着升高时「边读原方块边 setBlock」，flag=2 的邻接更新会把上方的小草提前弹掉，存进撤销表的是 air。
  改成两遍写：先把整列原方块读进 `BlockState[] removed`，再整列写入，之后就绿了。

- [x] M5-5: settle 放移民建城并铺第一版房屋
  CHECK: ./gradlew runGameTestServer --console=plain （用例 `m5_settle_founds_city`）
  EXPECT: 城市数 +1、归属玩家王国，CityBuilder 跑 tick 跑到铺完后，该城范围内非空气方块 ≥100 且都属于该城 tier 的材质族
  CWD: .
  实测（2026-12-04 21:03）日志原文：
  ```
  M5-5 建城选址 (464,96) 现有城 6 座，玩家王国 #1
  M5-5 城 #7「M5新城」@(464,96) 国#1 人口20
  M5-5 铺完 709 格，plan 键位非空气 657 格
  PASS m5_settle_founds_city
  ```
  统计口径：取 `CityLayout.Plan.blocks()` 的键位集合，逐格读世界里现在的方块，数非空气的（657 ≥ 100），
  并断言全部属于 `paletteBlocks(CityMaterial.of(city.tier))`；材质族里补进了 CityLayout 直接放的
  FARMLAND / WHEAT / WATER / CRAFTING_TABLE / FURNACE / TORCH / WALL_TORCH / RED_WOOL / RED_CARPET / RED_BED。
  归属断言：`city.polityId == sim.playerPolityId()` 且不为 0。

- [x] M5-6: order attack 出 marching 军队
  CHECK: ./gradlew runGameTestServer --console=plain （用例 `m5_order_attack_creates_marching_army`）
  EXPECT: 20 tick 内 `SimView#armies()` 出现 `marching == true` 且 `targetCityId` 正确的军队
  CWD: .
  实测（2026-12-04 21:03）日志原文：
  ```
  M5-6 攻方 #9 @(864,96) 兵30 → 守方 #2 @(612,512)
  M5-6 tick=0 军 #1 兵力30 目标#2 行军中
  PASS m5_order_attack_creates_marching_army
  ```
  断言：`army.homeCityId == attackerId && army.targetCityId == target.id && army.marching`，逐 tick 找，最多 21 次；
  回执里的兵力数字必须 > 0。下令走 `OrderService` → `SimControl`，sim 包的数学一行没改。

- [x] M5-7: sculpt 后立刻重发高度图且与真方块一致
  CHECK: ./gradlew runGameTestServer --console=plain （用例 `m5_sculpt_resends_heightmap`）
  EXPECT: 重发序号 +1，新高度图尺寸 = 沙盘尺寸，中心列高度 = 世界里真方块高度 = 改前 + 2
  CWD: .
  实测（2026-12-04 21:03）日志原文：
  ```
  M5-7 重发 seq=1 高度图中心=67 真方块=67
  PASS m5_sculpt_resends_heightmap
  ```
  用例用的是半径 4、抬高 2 的小改动，断言 `after == before + 1`、`sent.size() == params.size()`、
  `mapTop == realTop == oldTop + 2`。末尾补了一次 `SculptService.undo(...)` + flush，免得 +2 格地形残留影响后面的用例。

- [x] M5-8: 实跑客户端同机位前后截图
  CHECK: 起客户端（aiscaffold 端口 25609）→ `/worldbox enter` → F1 隐 HUD → 截图 → `/worldbox sculpt at 512 64 raise 16 12` → 截图
  EXPECT: `docs/debug_shots/m5-before.png` / `m5-after.png` 地形肉眼可见变化，附像素差数字
  CWD: .
  实测（2026-12-04 21:47~21:50，真客户端 + mcgate visual 槽 holder=m5-god，非读代码）：
  起客户端 `JAVA_TOOL_OPTIONS="-Xmx2g" ./gradlew runClient --console=plain`，
  `/api/health` 返回 `{"ok":true,"mod":"aiscaffold","version":"1.0.0","port":25609,"side":"client","world":false,"client":true,"instance":"Dev","functions":28}`；
  `client.createWorld`(seed 12345/creative/default) 返回 `{"ok":true,"world":"scaffold",...}`；
  `/worldbox enter` / `/worldbox info` / `/worldbox sim city list` 均 `{"ok":true,"executed":"server"}`；
  机位 `/tp @s 512 125 46.5 0 70`、`/time set noon`、`/weather clear`、F1 收 HUD。
  服务端日志原文（同一次 sculpt + undo + 再 sculpt）：
  ```
  [worldbox] sculpt queued: 地形排上队了：raise 圆心(512,64) 半径16 → 本 tick 改了 321 列，还剩 476 列，分帧继续
  [worldbox] 高度图发给 Dev：1024×1024，原始 3145742 字节 → 压缩 259996 字节（8.3%，2 片），传输号 2
  [worldbox] 重发高度图 seq=1（raise@512,64 r=16 cols=797 clamped=0 skipped=0），发给了 1 个玩家
  [worldbox] sculpt undo queued: 撤销排上队了：本 tick 还原 426 列，还剩 371 列，分帧继续
  [worldbox] 撤销后重发高度图 seq=2（raise@512,64 r=16 cols=797 clamped=0 skipped=0），发给了 1 个玩家
  [worldbox] sculpt queued: 地形排上队了：raise 圆心(512,64) 半径16 → 本 tick 改了 338 列，还剩 459 列，分帧继续
  [worldbox] 重发高度图 seq=3（raise@512,64 r=16 cols=797 clamped=0 skipped=0），发给了 1 个玩家
  ```
  `cols=797` = 半径 16 圆内列数；`本 tick 改了 321/338 列` = 时间预算分帧在跑；`clamped=0 skipped=0` = 没撞沙盘上下限、没跳过有城的列。
  两张图（854×480，同机位）落在 `docs/debug_shots/m5-before.png`(950,564 B) / `m5-after.png`(935,383 B)
  （该目录在 `.gitignore` 里，图不进库，只留本机）。
  像素差（PIL，`tools/shot_diff.py`）：
  ```
  总像素 409920 有差异 31664 占比 7.72%
  差异包围盒(阈值>8) (317, 148, 535, 344)   最大通道差 112
  ```
  包围盒 218×196 px 正好是圆心在画面正中、半径 16 格那个圆台；4×4 网格只有正中 4 格有差异（24.5% / 31.9% / 32.4% / 31.7%），
  其余 12 格 0% —— 说明改动只落在 sculpt 范围内，画面其余部分一像素没动。
  肉眼：before 是绿色苔原俯视，after 中央立起一块灰色石头阶梯圆台。
  另：sculpt 触发的重发高度图会让客户端重建远景网格，日志同步出现
  `远景网格建好：1024×1024，区域 16 块，四边形 1090967…建网格 61 ms` + `网格构建次数 3`（undo 后 `次数 4`），
  近处方块与远景网格同步更新。

- [x] M5-9: 非 op 动不了这个世界
  CHECK: ./gradlew runGameTestServer --console=plain （用例 `m5_non_op_cannot_touch_world`）
  EXPECT: `sculpt` / `settle` / `order expand` / `order attack` 四个入口都回「只有裁判能动这个世界」，且方块、城市数、军队数、撤销栈全不变
  CWD: .
  实测（2026-12-04 21:04）：`M5-9 四个入口都回了「只有裁判能动这个世界」，世界无变化` / `PASS m5_non_op_cannot_touch_world`。
  用的是 `server.createCommandSourceStack().withPermission(0)` 的假 source，直接打服务层四个入口，
  断言每个都是 `ok()==false` 且 `message()` 精确等于 `GodTools.DENY_MESSAGE`。

整轮 GameTest 汇总（2026-12-04 21:03–21:04，一条命令跑完 20 条）：
```
========= 20 GAME TESTS COMPLETE IN 1.565 min ======================
All 20 required tests passed :)
BUILD SUCCESSFUL in 1m 57s
```

### M5 两种沙盘尺寸复验（2026-12-04 23:52 / 23:55，回炉后重跑）

> 背景：`gametest/M5GameTest.java` 原来只按 1024 的棋盘写死落点（`x = size >= 1024 ? 512 : size / 2`、
> `findFreeSpot` 兜底 `(size/2 + size/4)`），在 `worldbox-common.toml` 的 `[sandbox] size = 512` 下
> M5-4 / M5-5 / M5-6 三条红（候选点全落进已有城的建筑足迹）。现在候选点一律从模拟层真实数据现算：
> 读 `sim.cities()` 每座城的 `(x, z)` 与 `territoryRadius()` / `CityLayout.wallRadius(tier)` 取大的再 +16 格余量，
> 圆内每列都要求地表实心且真实方块高度 == 高度图读数；整张棋盘扫完都没有完全干净的点时，退让到「离所有城最远」那一个
> （`rankSpots` 按余量降序，最多真正读方块验证前 48 个），不再有任何固定坐标兜底。
> settle 用例改成先 `CityBuilder.clearAll` + `resetTracking` 清场，再取 ≥3 个互距 ≥ `max(100, settleMinDistance)` 的候选位，
> 断言「新城数 +1 且新城的 pos 落在候选位集合里」而不比具体坐标；order attack 的目标城改成
> `nearestOtherCity(sim, ...)` 从 `sim.cities()` 里按距离挑最近的另一座。
> M5-4 额外在圆内先种一棵两格高的 `tall_grass`（`DoublePlantBlock.placeAt(..., flags = 2|16)`，带 16 跳过邻接形状更新，
> 否则下半会被上半的支撑检查弹掉），基线在种完之后录，用来证明撤销把 `tall_grass[half=lower]` 这种双半方块按
> `BlockState` 原样写回、不是只写 air。

- CHECK: sed -i 's/^\tsize = 512$/\tsize = 1024/' run/config/worldbox-common.toml ←（先 512 跑一遍，再改 1024 跑一遍；`run/` 在 `.gitignore` 里，不进库）
  CWD: .
  命令：`JAVA_TOOL_OPTIONS="-Xmx1g" ./gradlew runGameTestServer --console=plain`

  第一轮 `[sandbox] size = 512`（2026-12-04 23:52），日志原文：
  ```
  [worldbox] 模拟开局：seed 7327465613917847934，棋盘 512，玩家城 #1 @256,256（间距 100 格，AI 王国 2 个）
  M5-5 候选建城位 3 个，取 (40,16)；现有城 4 座，玩家王国 #1
  M5-5 城 #5「M5新城」@(40,16) 国#1 人口20
  M5-5 铺完 425 格，plan 键位非空气 395 格
  PASS m5_settle_founds_city
  PASS m5_sculpt_resends_heightmap
  M5-6 攻方 #9 @(496,8) 兵30 → 守方 #2 @(356,256)
  M5-6 tick=0 军 #1 兵力30 目标#2 行军中
  PASS m5_order_attack_creates_marching_army
  PASS m5_non_op_cannot_touch_world
  M5-4 在 (288,16) 种了 tall_grass 覆盖双半方块
  M5-4 捏地形选址 x=296 z=16 top=63 cities={#1@(256,256)t1, #2@(356,256)t1, #3@(356,356)t1, #4@(128,384)t3, #5@(40,16)t1, #6@(4,4)t3, #7@(128,128)t3, #8@(384,384)t4, #9@(496,8)t3}
  M5-4 抬高后中心=71 半径外=65 改了 197 列
  PASS m5_sculpt_raise_and_undo
  ========= 20 GAME TESTS COMPLETE IN 30.14 s ======================
  All 20 required tests passed :)
  BUILD SUCCESSFUL in 51s
  ```

  第二轮 `[sandbox] size = 1024`（2026-12-04 23:54~23:55），日志原文：
  ```
  [worldbox] 模拟开局：seed 7327465613917847934，棋盘 1024，玩家城 #1 @512,512（间距 100 格，AI 王国 2 个）
  PASS m5_sculpt_resends_heightmap
  M5-5 候选建城位 3 个，取 (1008,8)；现有城 6 座，玩家王国 #1
  M5-5 城 #7「M5新城」@(1008,8) 国#1 人口20
  M5-5 铺完 463 格，plan 键位非空气 412 格
  PASS m5_settle_founds_city
  M5-6 攻方 #9 @(1008,1008) 兵30 → 守方 #3 @(612,612)
  M5-6 tick=0 军 #1 兵力30 目标#3 行军中
  PASS m5_order_attack_creates_marching_army
  PASS m5_non_op_cannot_touch_world
  M5-4 在 (1000,400) 种了 tall_grass 覆盖双半方块
  M5-4 捏地形选址 x=1000 z=408 top=71 cities={#1@(512,512)t1, #2@(612,512)t1, #3@(612,612)t1, #4@(256,768)t3, #5@(4,4)t3, #6@(256,256)t3, #7@(1008,8)t1, #8@(448,96)t4, #9@(1008,1008)t3}
  M5-4 抬高后中心=79 半径外=74 改了 197 列
  PASS m5_sculpt_raise_and_undo
  ========= 20 GAME TESTS COMPLETE IN 1.532 min ======================
  All 20 required tests passed :)
  BUILD SUCCESSFUL in 1m 56s
  ```

  两轮结论：20 条用例在 512 与 1024 两种棋盘尺寸下都全绿；`m5_sculpt_raise_and_undo` 圆内 197 列、
  高度 +8 后逐格 `BlockState` 逐格复原（含那棵 `tall_grass[half=lower]`）。512 那轮更快（30.14 s vs 1.532 min），
  因为棋盘小、开局 AI 王国只有 2 个、`CityBuilder` 铺房量也小（425 格 vs 463 格）。

## 视角状态机门禁（Item 68 交付 B，2026-12-05，分支 YuMo/view-state）

工单 `specs/worldbox-view-state.md` §8；设计 `docs/adr/0009-view-state-machine.md`。
一句话：渲染档位不再各算各的，改成「俯瞰段 / 近景段」两个状态的锁存 + 400 ms 停留 + 300 ms 渐变，
所有子系统（像素 scale、量化、远景格宽 V、接缝 SeamStart/SinkDepth、真方块层显隐）全部从同一个 `progress` 派生。

### 逐条实测

| 编号 | CHECK | EXPECT | 实测 |
| --- | --- | --- | --- |
| G40 | 停留 400 ms 防抖、40 格缓冲带、反向从当前进度回走 | 单测全绿 | `./gradlew test` 120 tests / 0 failures；`src/test/java/com/yumo233/worldbox/client/ViewStateTest.java` 11 条，含 `overviewNeedsTheFullDwell`、`theBufferBandKeepsTheCurrentState`、`nearNeedsTheFullDwell`、`belowTheBufferIsANearCandidateNotABuffer`、`reversesFromTheCurrentProgress`、`forceSkipsTheDwell` |
| G41 | 一个 progress 驱动全部档位，且与调试打印对得上 | 派生值可由 progress 复算 | `ViewStateTest.oneProgressDrivesEverything` / `derivedValuesAtBothEnds`；游戏内 `ViewStateGameTest.everyDerivedValueFollowsOneProgress` 打 `近景 SeamStart=115.20 SinkDepth=0.150 V=1 scale=1 量化=0.0；俯瞰 SeamStart=-1000000.00 SinkDepth=0.000 V=4 scale=4 量化=1.0`，与真客户端 `/worldbox view info` 的这两行逐字一致 |
| G42 | 俯瞰段静止 1 秒 `renderSectionLayer` cancel 次数 > 0，近景段 == 0 | 真客户端计数 | `tools/view_shots.sh g42`：`overview: t0=230710 t1=232305 delta=1595`、`near: t0=233040 t1=233040 delta=0`（读数来自 `/worldbox view info` 的「本帧累计 cancel N 次」） |
| G43 | 近景段与交付 A `voxel-far-3.png` 同机位观感一致；真方块 / 实体 / 方块实体都在 | 图 + 服务端证据 | 图 `docs/debug_shots/view-near-1.png`（464948 B，机位 512.5 / 92 / 470，`/worldbox pixel off`）；服务端 `ViewStateGameTest.nearSegmentKeepsRealBlocksAndBlockEntities` 断言箱子 `ChestBlockEntity`、告示牌 `SignBlockEntity`、掉落物 `ItemEntity` 都在，且近景 `shouldHideRealBlocks()==false`（观感判读归监工） |
| G44 | `/worldbox far lod` 俯瞰 V=4 全盘、近景 V=1 窗口 512 原点 128 对齐；force 后 400 ms 内目标变化；源码无 `byCameraHeight`/`byBlocksPerPixel` | 日志两行 | `远景 LOD：V=4（状态 OVERVIEW 给的格宽，目标 4）相机高度=251.6；细层 1024×1024 @ (0,0)（原点 0 格对齐）；重建 N 次`；`远景 LOD：V=1（状态 NEAR 给的格宽，目标 1）… 细层 512×512 @ (256,256)（原点 128 格对齐）`；force 后只等 0.4 s 再读，`目标 4` / `目标 1` 已变；`grep -rn "byCameraHeight\|byBlocksPerPixel" src/` 零命中 |
| G45 | 俯瞰 `SeamStart <= -1e5` 且 `SinkDepth == 0`；近景 `SeamStart == 0.6R` 且 `SinkDepth == 0.15` | 调试打印 | 近景 `SeamStart=115.20 SinkDepth=0.150（半径 192.0）`（0.6×192=115.2）；俯瞰 `SeamStart=-1000000.00 SinkDepth=0.000（半径 192.0）` |
| G46 | 城地坪只进地形、不进屋顶；与雕塑有序组合；批量脏标；两次广播 ≥5 s；后台重建；单次 ≤10 ms；不整图重算 | GameTest 4 条 | `CityPlateGameTest`（batch `viewplateA/B/C`）全绿；日志 `城市地坪高度图重发 #1/#2/#3：1024×1024，间隔 7451 ms / 5411 ms，重算 0/2/5 ms`；`高度图 vs 真方块比对 12 个点，最大差 1 格` |
| G47 | 原红圈机位 before/after 各一张，城中地面无低分辨率绿色斑块 | 同机位两张 | `docs/debug_shots/view-redcircle-before.png`（88336 B，`/worldbox view mixin off`＝交付 A 行为）与 `view-redcircle-1.png`（94458 B，`view mixin on`），机位同为 512.5 / 240 / 512.5，俯仰 55°；观感判读归监工 |
| G48 | y=250→60→250 十秒序列，每帧远景占比 > 0 且不跳变 | 序列分析 | `.tmp-g48/` 32 帧，`python tools/g48_check.py .tmp-g48` → 最低远景占比 88.49%（阈值 2%）、最大帧间跳变 2.09× 中位数（阈值 3×）→ `G48 通过` |
| G49 | G1–G39 不回退；512 / 1024 两种沙盘尺寸全绿；`./gradlew build` 出 jar 且 `META-INF/jarjar/` 计数 0 | 两轮 + 构建 | 512：`32 GAME TESTS COMPLETE IN 22.89 s`、`All 32 required tests passed`；1024：`32 GAME TESTS COMPLETE IN 41.89 s`、`All 32 required tests passed`；`./gradlew test` 120 / 0；`./gradlew build` → `build/libs/worldbox-1.0.0.jar`（481523 B），`unzip -l | grep -c META-INF/jarjar/` = 0，jar 内含 `worldbox.mixins.json` 且无 refmap |

### 截图清单（只落盘，`docs/debug_shots/`，不进对话）

`view-overview-1.png`(91648) 高空俯瞰城市+海、`view-overview-2.png`(91631) 同机位真方块已藏（`view mixin off` 对照）、
`view-near-1.png`(464948) 贴地近景、`view-transition-down-1.png`(212438) 下飞渐变中、`view-transition-up-1.png`(218913) 上飞渐变中、
`view-seam-1.png`(455509) 近景接缝、`view-city-far-1.png`(102575) 俯瞰段城市位置、`view-redcircle-1.png`(94458) 红圈机位改后、
另有 `view-redcircle-before.png`(88336) 红圈机位改前。

### 这单踩到的两个坑（下一个人别再踩）

1. **`/tp` 必须走客户端指令**。用控制台（`mc.runCommand`）发 `/tp Dev x y z` 会把玩家踢出 `worldbox:sandbox`，沙盘随之拆除、`ViewStateClient` 调 `forget()`，现象是「状态机卡在 NEAR、force 不生效」。正确写法：`mcadb -s <id> call client.command '{"command":"/tp @s 512.5 250 512.5"}'`。
2. **沙盘里 `mc.getBlock`/`mc.setBlock` 一律 `chunk not loaded`**。它们读客户端区块缓存，而沙盘客户端不持有真区块；要查/改方块得用服务端指令（`mc.runCommand` 的 `/execute if block`、`/setblock`），或者干脆写 GameTest。

### 合并 master 后复跑（2026-12-05，HEAD bda3002）

master 追到 `2c1bdc7`（M6 三国开局）与 `aa3444a`（人口承载上限）后重跑，全部 `--rerun-tasks`，
不复用旧结果；两轮都在这台机器上串行跑、跑之前 `mcgate` 拿 headless 槽。

| 项 | 实测 |
| --- | --- |
| `./gradlew test --rerun-tasks` | 166 tests / 0 failures |
| `runGameTestServer` 512 | `36 GAME TESTS COMPLETE IN 23.56 s`、`All 36 required tests passed` |
| `runGameTestServer` 1024 | `36 GAME TESTS COMPLETE IN 44.79 s`、`All 36 required tests passed` |
| `./gradlew build` | `BUILD SUCCESSFUL`；`build/libs/worldbox-1.0.0.jar` 562739 B；`META-INF/jarjar/` 计数 0；jar 内含 `worldbox.mixins.json` |
| G42–G48 复跑 | 本轮只重跑机器可判的部分（GameTest / 单测 / 构建），实机截图未重拍；结论沿用上面 2026-12-05 那次真机取证 |

并发踩坑：这轮一度有两个 worker 共用同一个 worktree 的 `run/world` 与 gradle 守护进程，
`far_mesh_height_matches_terrain` 报过一次红（高度图 70 vs 真方块 66），停掉重复任务后串行复跑 36/36 全绿。
以后门禁必须独占 worktree 与 headless 槽，否则世界方块会被另一轮同时改写。

## 内存门禁（G-MEM-1，2026-12-05）

> 来历：item 72 第一件。`runs.client` 原来没写堆上限，JVM 默认 `MaxHeapSize = 物理内存/4`，
> 在这台 15.7 GB 的机器上约 4G；实测原样客户端私有提交 4744MB、工作集约 2G。开发只开一个客户端，
> 不需要给 JVM 预留这么多对虚，所以把客户端堆钉在 2G。
> 写法：`build.gradle` 的 `runs.client` 加 `jvmArguments = ['-Xmx2G', '-Xms512M']`。
> MDG 2.0.149 的 `RunModel` 没有 `memoryMaximumSize` / `memoryMinimumSize` 属性
> （`javap -p net/neoforged/moddevgradle/dsl/RunModel.class` 确认只有 `jvmArguments` / `jvmArgument`），
> 所以直接走 JVM 参数。`runData` / `runGameTestServer` / 单测不动，仍是默认堆。
>
> 2026-12-05 追加（item 72 后续）：M6-9 十分钟自跑在 2G 堆下出现 6 条
> `java.lang.OutOfMemoryError: Java heap space`（线程 `worldbox_sandbox - Light`），
> 堆上限从 2G 抬到 3G：`jvmArguments = ['-Xmx3G', '-Xms512M']`。G-MEM-1 的判据同步改成
> 「长跑期间日志 0 条 `OutOfMemoryError`」，不再写死 2G。

- [x] G-MEM-1: client run 的 JVM 参数带 -Xmx3G / -Xms512M（静态）
  CHECK: ./gradlew prepareClientRun --console=plain && sed -n '/User JVM Arguments/,/^$/p' build/moddev/clientRunVmArgs.txt
  EXPECT: 段内出现 "-Xmx3G" 与 "-Xms512M"，且没有别的 -Xmx
  CWD: .
  实测（2026-12-05）：`./gradlew prepareClientRun --console=plain` BUILD SUCCESSFUL；
  `build/moddev/clientRunVmArgs.txt` 的 `# User JVM Arguments` 段就是
  ```
  -Xmx3G
  -Xms512M
  ```

- [ ] G-MEM-1-live: 实机 MaxHeapSize = 3G，长跑期间日志 0 条 OutOfMemoryError
  CHECK: 起客户端 30 秒后，用客户端同版本 JDK 执行 `jcmd <pid> VM.flags | grep -o -- '-XX:MaxHeapSize=[0-9]*'`
  EXPECT: `-XX:MaxHeapSize=3221225472`（3G = 3×1024³，±4MB 内的换算差可接受），且长跑期间日志 `OutOfMemoryError` 0 条
  实机 CHECK（下一窗口由鲼鲼统一跑）：
  1) `jcmd <pid> VM.flags | grep MaxHeapSize` → 3221225472；
  2) `POST /api/call {"name":"client.createWorld","args":{...}}` → `/worldbox enter` →
     等 ≥3 秒（20 TPS × 3 s = 60 tick）→ `curl -o shot.png http://127.0.0.1:<端口>/api/screen/shot`；
  3) `run/logs/latest.log` 里没有 `OutOfMemoryError`，客户端进程仍存活。
  CWD: .
  备注：2026-12-05 这次验证被机器排队挡住（两个 visual 槽被别人占着，空闲内存不够 6GB），
  所以只交了静态部分；实机部分留给下一次有窗口时跑，不假装验过。
## M6 门禁（三国开局、选点流程与存档，2026-12-05）

> 三块全在新文件里，老包只许「加方法 / 加一行」：
> `sandbox/SetupSites`（纯逻辑选点，不引用任何 `net.minecraft` 类型：出界 / 水里 / 坡太陡 / 离城太近四种不可建原因，
> 正好等于 `settleMinDistance` 与正好等于 `SimRules.MAX_SLOPE_STEP` 都算合法；`planTriangle` 用最远点采样一次算出三座城，
> 落点只由 `(seed, 棋盘, 间距, 边距)` 决定，没有任何随机数）+ `sandbox/SetupService` + `sandbox/SetupSession`
> （`setup start|three [seed]|go|reset|status` 五个动作的服务端实现）。
> 客户端选点在 `client/setup/`：`SetupClientState` 收服务端一次性下发的栅格（每 8 格采样，1024 盘 = 128×128 的 `byte[]`），
> `ScreenRay` 把鼠标反投影到地面，`PlacementOverlay` 贴地画绿/红高亮 + 33×33 预览框 + 底部提示，`PlacementInput` 左键发
> `PlaceTribePayload` 让服务端复核后建城。服务端不 import 客户端包。
> 存档：`net/SimStateRecord`（`dataVersion = 1`，含 `nextCityId / nextArmyId / nextPolityId` 三个 id 计数器）+
> `sandbox/SimSavedData`（SavedData，挂 overworld，理由写在 `docs/debug_md/sandbox_debug.md`）+
> `SimHost` 载入时优先恢复 / 每 30 天自动存档 / 退出世界前落盘 + `/worldbox save info|now`。
> 契约只加方法：`SimControl.restoreState / resetToEmpty / currentState`；`SimView` 加三个只读 id 探针（`default` 返回 0，
> 别的实现不用跟着改）。sim 包的数学一行没动。
> 指令层只在 `WorldBoxCommands` 根链加一行 `.then(SandboxSetupCommands.node())`，并把 `sim speed` 补上房主判定。
> 顺带修掉两个真 bug（都是这次跑门禁逼出来的）：
> ① `CityBuilder.reconcile` 每 tick 最多重规划 2 座城，而重规划只在城被标脏时发生 —— 第三座城这一 tick 被跳过后
> 永远不会再被标脏，永远没有 plan、一个方块都不铺（改成持久轮转游标 `ReplanRotation`，`MAX_REPLANS_PER_TICK`、
> 6000 格预算、8ms 时间预算一个没动）；
> ② 同一处的 `alive` 集合原来只装「本 tick 真扫到的城」，时间预算耗尽 `break` 后剩下的城会被当成「城没了」整座拆掉
> 并往队列塞还原方块（改成按全量 `cities` 预填，注释写明「只是这帧没重规划，不是城没了」）。
> 棋盘封边也从「区块加载后补墙」挪进了区块生成期（`SandboxChunkGenerator.sealEdgeColumns`）：边界那一列的水/岩浆会把
> 棋盘外的空气当出口，贴边城一施工就顺着缝流出去，M3 的 `city_border_does_not_leave_board` 会红。
> `sandbox/SetupService` 铺完城再跑一次 `SandboxHygiene.clearOutsideBand` 兜底（清掉棋盘外贴边 4 格内漏出的方块）。
> 三个 GameTest 各自挂独立 `batch`（`m6a` / `m6b` / `m6c`）：GameTest 同批用例并行、批与批串行，而这三个用例都会换掉
> 整个模拟核心（清空王国与城），跟别的用例同批跑会把对方世界的城一起清掉 —— 实测过 M5-4 因此退让到角落里种着树、
> 装饰物高过高度图的落点，报「中心高度应为 83，实际 75」的假失败。
> 日志一律先转码再 grep：`sed 's/\x1b\[[0-9;]*m//g' <log> | iconv -f GBK -t UTF-8`（跑 GameTest 时带
> `-Dsun.stdout.encoding=UTF-8 -Dsun.stderr.encoding=UTF-8` 则日志本身就是 UTF-8）。

- [x] M6-1: 整体编译不碎
  CHECK: ./gradlew cleanTest build --console=plain --no-build-cache
  EXPECT: `BUILD SUCCESSFUL`，JUnit 全绿
  CWD: .
  实测（2026-12-05 08:09）：`BUILD SUCCESSFUL in 2s`。同轮 `build/test-results/test/*.xml` 汇总 **tests=112 failures=0**
  （M1~M5 原有 72 条 + M6 新增 40 条：`SetupSitesTest` 14、`SimStateRecordTest` 9、`RestoreStateTest` 7、
  `HostGateTest` 5、`ReplanRotationTest` 5）。

- [x] M6-2: 数据生成不碎
  CHECK: ./gradlew runData --console=plain
  EXPECT: `BUILD SUCCESSFUL`
  CWD: .
  实测（2026-12-05 07:53）：`BUILD SUCCESSFUL in 14s` / `8 actionable tasks: 1 executed, 7 up-to-date`。

- [x] M6-3: 纯逻辑单测（选点合法性 / 房主判定 / 存档字节流 / 恢复 / 重规划轮转）
  CHECK: ./gradlew cleanTest test --console=plain
  EXPECT: 112 条全 PASSED，其中 M6 新增 40 条
  CWD: .
  新增五类的用例名（`build/test-results/test/*.xml` 原文，2026-12-05 08:09）：
  ```
  SetupSitesTest > ok_on_flat_ground()
  SetupSitesTest > out_of_bounds()
  SetupSitesTest > water_is_below_sea_level()
  SetupSitesTest > too_steep_when_neighbour_delta_exceeds_step()
  SetupSitesTest > too_near_to_existing_city()
  SetupSitesTest > exactly_settle_min_distance_is_legal()
  SetupSitesTest > exactly_max_slope_step_is_legal()
  SetupSitesTest > edge_cell_does_not_become_steep_because_of_out_of_sandbox_neighbour()
  SetupSitesTest > grid_size_matches_sample_step()
  SetupSitesTest > grid_reason_at_round_trips_world_coordinates()
  SetupSitesTest > plan_triangle_is_deterministic_for_same_seed()
  SetupSitesTest > plan_triangle_spacing_and_legality_for_many_seeds()
  SetupSitesTest > plan_triangle_returns_null_when_board_too_small()
  SetupSitesTest > hints_cover_all_reasons()
  HostGateTest > first_op_at_op_level_is_host()
  HostGateTest > op_without_being_first_is_not_host()
  HostGateTest > non_op_is_never_host()
  HostGateTest > can_control_time_matches_host()
  HostGateTest > deny_message_is_fixed()
  SimStateRecordTest > round_trip_keeps_every_field()
  SimStateRecordTest > round_trip_with_empty_armies()
  SimStateRecordTest > round_trip_with_500_cities()
  SimStateRecordTest > unknown_data_version_is_rejected_without_crash()
  SimStateRecordTest > garbage_bytes_are_rejected_not_crashing()
  SimStateRecordTest > too_short_bytes_are_rejected()
  SimStateRecordTest > wrong_magic_is_rejected()
  SimStateRecordTest > summary_is_one_line()
  SimStateRecordTest > encoded_bytes_only_depend_on_values()
  RestoreStateTest > round_trip_keeps_everything()
  RestoreStateTest > next_city_id_comes_from_the_record()
  RestoreStateTest > duplicate_ids_in_record_are_not_fatal()
  RestoreStateTest > unknown_version_is_rejected()
  RestoreStateTest > null_state_resets_to_empty()
  RestoreStateTest > restore_replaces_previous_world_instead_of_merging()
  RestoreStateTest > restoration_does_not_need_builder_state()
  ReplanRotationTest > three_dirty_cities_all_planned_within_three_ticks()
  ReplanRotationTest > cursor_wraps_around_the_list()
  ReplanRotationTest > full_pass_when_budget_exceeds_cities()
  ReplanRotationTest > out_of_range_cursor_is_normalized()
  ReplanRotationTest > zero_budget_gives_empty_window()
  ```
  断言口径（挑要紧的说）：
  - 边界值站在「合法」这一侧：`exactly_settle_min_distance_is_legal` 距离正好 100 格判 OK、99 格判 `TOO_NEAR`；
    `exactly_max_slope_step_is_legal` 与邻格高差正好 3 判 OK（工单 M6-3 口径），4 才 `TOO_STEEP`。注意 sim 侧
    `SimHost.HeightmapTerrain.isSettleable` 用的是「差 ≥3 判陡」，两边口径不同 —— 按工单不改 sim（M5 门禁依赖它），
    所以服务端真落城时会再用 `sim.isSettleable` 复核一遍。
  - `plan_triangle_spacing_and_legality_for_many_seeds` 跑 7 个种子：三座城两两 `Math.hypot ≥ 100`、每座 `reasonAt == OK`，
    同种子两次调用结果逐坐标相同（`plan_triangle_is_deterministic_for_same_seed`）。
  - `RestoreStateTest.round_trip_keeps_everything` 逐字段比对，其中 `tier / walls / troops` 是「存档里写多少就是多少」，
    不许按人口重算（`City` 的构造函数会按人口重算这三样，`restoreState` 里构造完手动覆盖）；
    `next_city_id_comes_from_the_record` 先把 `nextCityId` 写成 900，恢复后 `foundCityForce` 拿到的城 id 必须是 900、计数器变 901。
  - `ReplanRotationTest.three_dirty_cities_all_planned_within_three_ticks`：`budget = 2`（与 `MAX_REPLANS_PER_TICK` 同值）
    跑 3 个 tick 后 `{0,1,2}` 三座城都被轮到 —— 这就是把「第三座城永远拿不到 plan」那个 bug 钉死的用例。

- [x] M6-4: `setup three 12345` 造出 3 个王国 3 座城、两两 ≥100 格、tier2 该有的方块都在、脚下没垫平台
  CHECK: `JAVA_TOOL_OPTIONS="-Xmx2g" ./gradlew runGameTestServer -Dsandbox.size=512 --console=plain`（512）
         与 `JAVA_TOOL_OPTIONS="-Xmx2g" ./gradlew runGameTestServer --console=plain`（1024，`run/config/worldbox-common.toml` 的 `size = 1024`）
  EXPECT: `PASS m6_setup_three_builds_three_kingdoms`，且同一次运行 `24 GAME TESTS COMPLETE`、无 `failed at`
  CWD: .
  实测 512（2026-12-05 08:08，`build/m6-b512-2.log`；08:07 与 08:08 连跑两轮都绿）：
  ```
  M6-4 计划落点：[[376, 288], [32, 32], [24, 488]]
  M6-4 高度图对照 (445,66) mapTop=63 groundTop=63 diff=0 方块=Sand
  M6-4 高度图对照 (488,24) mapTop=64 groundTop=70 diff=6 方块=Hay Bale
  M6-4 高度图对照汇总：完全一致 1，差 1 格 0，差更多 1
  M6-4 选址：3 城两两间隔 100 格以上，spacing=100（512 棋盘）
  M6-4 城 #1「铁炉城1」@376,288 城墙方块 124 个，城内非空气 121 格，城外抽查 8 列、地面被改 0 列
  M6-4 城 #2「黄沙堡2」@32,32 城墙方块 121 个，城内非空气 121 格，城外抽查 8 列、地面被改 0 列
  M6-4 城 #3「苍岭港3」@24,488 城墙方块 121 个，城内非空气 121 格，城外抽查 6 列、地面被改 0 列
  PASS m6_setup_three_builds_three_kingdoms
  ========= 24 GAME TESTS COMPLETE IN 23.05 s ======================
  ```
  实测 1024（2026-12-05 08:06，`build/m6-batch-2.log`；08:05 与 08:06 连跑两轮都绿）：
  ```
  M6-4 计划落点：[[760, 584], [32, 32], [24, 1000]]
  M6-4 高度图对照 (201,822) mapTop=73 groundTop=74 diff=1 方块=Gravel
  M6-4 高度图对照 (290,733) mapTop=76 groundTop=77 diff=1 方块=Grass Block
  M6-4 高度图对照 (378,645) mapTop=74 groundTop=74 diff=0 方块=Grass Block
  M6-4 高度图对照 (467,556) mapTop=75 groundTop=75 diff=0 方块=Grass Block
  M6-4 高度图对照 (556,467) mapTop=69 groundTop=69 diff=0 方块=Grass Block
  M6-4 高度图对照 (645,378) mapTop=71 groundTop=71 diff=0 方块=Grass Block
  M6-4 高度图对照 (733,290) mapTop=68 groundTop=68 diff=0 方块=Grass Block
  M6-4 高度图对照 (822,201) mapTop=69 groundTop=69 diff=0 方块=Grass Block
  M6-4 高度图对照 (911,112) mapTop=74 groundTop=74 diff=0 方块=Grass Block
  M6-4 高度图对照 (1000,24) mapTop=75 groundTop=72 diff=-3 方块=Stone Brick Stairs
  M6-4 高度图对照汇总：完全一致 7，差 1 格 2，差更多 1
  M6-4 选址：3 城两两间隔 100 格以上，spacing=100（1024 棋盘）
  M6-4 城 #1「铁炉城1」@760,584 城墙方块 121 个，城内非空气 121 格，城外抽查 8 列、地面被改 0 列
  M6-4 城 #2「黄沙堡2」@32,32 城墙方块 121 个，城内非空气 121 格，城外抽查 8 列、地面被改 0 列
  M6-4 城 #3「苍岭港3」@24,1000 城墙方块 124 个，城内非空气 121 格，城外抽查 6 列、地面被改 0 列
  PASS m6_setup_three_builds_three_kingdoms
  ========= 24 GAME TESTS COMPLETE IN 47.63 s ======================
  ```
  断言口径：
  - 落点全由 `SetupSites.planTriangle(12345, 棋盘, 3, 100, margin=18)` 现算，用例里没有任何写死坐标，512 / 1024 两种盘都能跑。
  - 「城外有城墙方块」：整列从 `getMaxBuildHeight()-1` 扫到 `getMinBuildHeight()`，命中 `CityMaterial.of(2).wall()` 或 `fence()`
    的方块各记一个（不按高度图开窗 —— 墙基取的是整圈地面最高点，山谷那侧墙基会比本地地面高几十格，开窗扫会漏）。
  - 「城内 ≥100 非空气」：城心 `buildRadius+4` 的方阵里每 4 格取一列，统计非空气格。
  - 「脚下没垫平台」：tier2 不垫台地（`CityPlots.platform(tier, ...)` 对 `tier < 3` 直接返回 null），所以在建城**前**先把
    城周围半径 24~28 的一圈（扣掉墙内与 4 块农田槽位）每列的地面高度抄下来，建完再逐列比，高了就是垫了平台。
    512 那轮 8/8/6 列、1024 那轮 8/8/6 列，**地面被改 0 列**（贴边城有 2 列落在棋盘外被过滤，`checked < 4` 才判失败）。
  - 「高度图对照」那 12 个点是给报告留的原始数据：从棋盘一角到对角按 `t = i/11` 撒点、跳过离城 <200 格的，
    逐点比 `topSolidAt` 与真实最高非空气方块。差 0 是常态；差正数说明那一列上站着装饰物（Hay Bale / Gravel 这种），
    差负数那格是台阶（`Stone Brick Stairs` —— 台阶不是完整方块，往下找实心会低几格）。这项**不参与断言**，只用来证明
    「静止地形上高度图与真实地表基本一致」，从而说明平台抽查必须用建城前后对照、不能拿高度图当基准。

- [x] M6-5: `setup start` 后是暂停的，只有房主能 `setup go`
  CHECK: 同上（`runGameTestServer`）
  EXPECT: `PASS m6_setup_start_pauses_and_only_host_can_go speed=1`
  CWD: .
  实测（512 08:08 / 1024 08:06 两档同一行原文）：
  ```
  PASS m6_setup_start_pauses_and_only_host_can_go speed=1
  ```
  断言口径：`SetupService.start(server)` 后 `sim.speed() == 0` 且城里 0 座；用 `withPermission(0)` 的非房主 source 跑
  `worldbox setup go` 之后 `speed()` 仍是 0（`HostCheck.requireHost` 拦下，回「只有房主能改时间」）；
  换成房主 source 再跑才 `speed() > 0`。

- [x] M6-6: 跑 40 tick → `save now` → 从存档恢复，day / speed / 城数 / 人口 / 军队数 / id 计数器全对得上
  CHECK: 同上（`runGameTestServer`）
  EXPECT: `PASS m6_save_now_then_restore_keeps_the_world`
  CWD: .
  实测（512 08:08 / 1024 08:06 两档同一行原文）：
  ```
  M6-6 存档往返：day 40 speed 1 城 9 军队 0 nextCityId 10
  PASS m6_save_now_then_restore_keeps_the_world
  ```
  断言口径：`setup three` 之后把速度调 1、硬跑 40 个 `sim.tick()`，记下 day / speed / 每座城的 `population` 与 `tier` /
  军队数 / `nextCityId`；`SimHost.saveNow(server)`（返回城数，-1 表示没有模拟核心）→ `SimHost.savedState(server)` 非 null →
  `SimHost.reset(server)` 把核心扔掉 → `SimHost.get(server)` 走「有存档就恢复」那条路 —— 上述每个值逐项相等；
  恢复后再 `foundPolity + foundCityForce` 造一座新城，拿到的 id 必须正好是存档里的 `nextCityId`（不和已有城撞）。
  补充断言（真存档实跑逼出来的，2026-12-05 09:4x 后加入）：恢复后开局会话不能还停在「手动选点」，
  `SetupService.status(server)` 必须 `phase=running mode=three`（`SetupSession.restoreFromSaved` 按「有没有城 / 模拟在不在跑」补会话状态），
  证据行 `M6-6 重进后的开局会话：phase=running mode=three players=0 cities=9 day=40`。

> **两档 hermetic 修了一处**（2026-12-05 11:54 收尾）：GameTest 的沙盘世界就在 `run/world`，跟手动开的世界共用一份存档，
> 上一轮测试收尾留下的自动开局会被下一轮当成玩家存档恢复 —— 实测 1024 那轮从盘上恢复出 512 盘留下的自动开局，
> `city_build_only_touches_sandbox` 在自己要建的位置撞上 `(256,256) 已经有城 #1`，`runGameTestServer -Dsandbox.size=1024`
> 报 1 条失败（`PASS 23 / failed at 1`）。修法：`SimHost.dropGameTestLeftovers` 在测试服务器**第一次**拿模拟核心时丢掉盘上存档
> （只清第一次，M6-6 自己 `save now` 后再 `reset` + `get` 仍走正常恢复路径，那条门禁测的就是恢复本身）。
> 修完两档都干净：`512 → PASS 24 / failed at 0`、`1024 → PASS 24 / failed at 0`，三档 M6 用例
> （`m6_setup_three_builds_three_kingdoms`、`m6_setup_start_pauses_and_only_host_can_go`、`m6_save_now_then_restore_keeps_the_world`）
> 与既有 `city_build_only_touches_sandbox` 全部 PASS，`run/config/worldbox-common.toml` 的 `sandbox.size` 保持 **1024**。

- [x] M6-7: 实跑截图（选点高亮 + 三国开局远景）
  CHECK: 进游戏 `/worldbox setup start` → 截图 `docs/debug_shots/m6-placement.png`；`/worldbox setup three` → 同机位截图
  EXPECT: 图里能看到绿/红合法区与底部提示；三国那几张能看到三片疆域与名牌
  CWD: .
  实测（2026-12-05 09:11，`mcgate --holder m6-setup` 抢到 visual-1，客户端 aiscaffold HTTP 25613，
  存档 `_debug_m6-2`，种子 12345，指令由 aiscaffold `/api/clientcommand` 发）：
  ```
  [09:11:14] [Server thread/INFO] [co.yu.wo.sa.SetupSyncService/]: [worldbox] 推送选点栅格：128×128 格（步长 8），合法 14949/16384
  [09:11:35] [Server thread/INFO] [co.yu.wo.sa.SetupService/]: [worldbox] setup three：王国 #1「苍岭联盟」城 #1「铁炉港5」@760,584 人口 60 tier 2
  [09:11:35] [Server thread/INFO] [co.yu.wo.sa.SetupService/]: [worldbox] setup three：王国 #2「青石部落」城 #2「黄沙城6」@24,24 人口 60 tier 2
  [09:11:35] [Server thread/INFO] [co.yu.wo.sa.SetupService/]: [worldbox] setup three：王国 #3「赤岩联盟」城 #3「苍岭堡7」@24,1000 人口 60 tier 2
  ```
  截图（`docs/debug_shots/m6-*.png`，10 张，只存不 Read，按纪律图归主人看）：
  ```
  m6-placement.png 677382 bytes        setup start 后俯视全盘（512 210 512 0 70）：128×128 绿/红采样格
  m6-placement-hover.png 351491 bytes  换近景（256 190 256 35 62）：悬停格 33×33 预览框 + 底部提示
  m6-three-wide.png 150210 bytes       setup three 后（512 270 512 0 50）三国全景
  m6-city1.png 438024 / m6-city2.png 313595 / m6-city3.png 30134 bytes   逐城近景
  m6-city-close.png 473269 bytes       再近一格
  ```
  说明：`m6-city3.png` 只有 30 KB，因为城 #3 落点贴棋盘边（24,1000），近景相机大多照到界外虚空；其余 7 张都在数十万字节。


- [x] M6-8: 真存档（退出世界再进）
  CHECK: 进游戏 `/worldbox setup three` → `/worldbox sim speed 1` → 跑 60 tick → 退出世界 → 重进 → `/worldbox save info` 与 `/worldbox setup status`
  EXPECT: 两次输出的 day / 城数 / 人口一致
  CWD: .
  实测（2026-12-05 11:13~11:16，真客户端 + aiscaffold HTTP 25613，存档 `_debug_m6-7`，种子 12345，
  `setup three` 后 speed 1 跑了约 20 秒 = 10 天，然后 speed 0 取快照 → `save now` → 退到标题界面 →
  重进同一存档 → 再取一次；下面是 `run/logs/latest.log` 的服务器日志原文，两段逐字比对）：
  ```
  —— 退出前 ——
  [worldbox] save info：还没有模拟存档（跑过一天或 /worldbox save now 就有了）
  [worldbox] setup status：phase=paused mode=three players=0 cities=6 day=10
  [worldbox] sim city: #1 铁炉港5 国1 @760,584 人口61 等级2 粮422 幸福60 科技21 兵6 墙1
  [worldbox] sim city: #2 黄沙城6 国2 @24,24 人口61 等级2 粮420 幸福60 科技21 兵6 墙1
  [worldbox] sim city: #3 苍岭堡7 国3 @24,1000 人口61 等级2 粮418 幸福60 科技21 兵6 墙1
  [worldbox] sim city: #4 黑松港8 国3 @124,1000 人口17 等级1 粮68 幸福58 科技16 兵1 墙0
  [worldbox] sim city: #5 霜谷城9 国2 @124,24 人口16 等级1 粮64 幸福57 科技14 兵1 墙0
  [worldbox] sim city: #6 绿野堡 国1 @860,584 人口15 等级1 粮61 幸福56 科技12 兵1 墙0
  —— 重进后 ——
  [worldbox] save info：day=10 speed=0 cities=6 armies=0 version=1
  [worldbox] setup status：phase=paused mode=three players=0 cities=6 day=10
  [worldbox] sim city: #1 铁炉港5 国1 @760,584 人口61 等级2 粮422 幸福60 科技21 兵6 墙1
  [worldbox] sim city: #2 黄沙城6 国2 @24,24 人口61 等级2 粮420 幸福60 科技21 兵6 墙1
  [worldbox] sim city: #3 苍岭堡7 国3 @24,1000 人口61 等级2 粮418 幸福60 科技21 兵6 墙1
  [worldbox] sim city: #4 黑松港8 国3 @124,1000 人口17 等级1 粮68 幸福58 科技16 兵1 墙0
  [worldbox] sim city: #5 霜谷城9 国2 @124,24 人口16 等级1 粮64 幸福57 科技14 兵1 墙0
  [worldbox] sim city: #6 绿野堡 国1 @860,584 人口15 等级1 粮61 幸福56 科技12 兵1 墙0
  ```
  结论：`day=10`、`cities=6`、六城人口 `61/61/61/17/16/15`（合计 231）、等级、粮、幸福、科技、兵、墙**逐城逐字相同**；
  `setup status` 也一致，而且重进后是 `phase=paused mode=three`（`SetupSession.restoreFromSaved` 补的会话状态，
  以前会退回 `mode=manual`）。退出前那句 `还没有模拟存档` 是正常的：自动存档每 30 天才落一次，这时才第 10 天。
  `save info` 这条指令本身修过一个 bug：原先 `saveNode()` 被挂在 `setup` 下面、实际路径是
  `/worldbox setup save info`，跑出来是 `Incorrect argument for command`；现在 `save` 与 `setup` 在 `/worldbox` 下平级，
  `/worldbox save info` 才通（`WorldBoxCommands` 根链那行写成 `.then(node()).then(saveNode())`）。

- [x] M6-9: 十分钟自跑不崩
  CHECK: `/worldbox setup three` + `/worldbox sim speed 4`，挂 10 分钟
  EXPECT: 不崩、无异常日志，城数与人口单调合理（允许战损），贴日志尾部
  CWD: .
  实测（2026-12-05 11:17:59 起，真客户端 `-Xmx3g`、aiscaffold HTTP 25613、存档 `_debug_m6-7`、
  `/worldbox setup three 12345` 后 `sim speed 4`；每分钟一次 `/worldbox sim info`，下面是 `run/logs/latest.log` 原文）：
  ```
  [worldbox] sim info: 模拟 第117天 · 速度4 · 城42座 · 军0支 · 国3个 · 间距100格 · 行军4格/天
  [worldbox] sim info: 模拟 第234天 · 速度4 · 城95座 · 军0支 · 国3个 · 间距100格 · 行军4格/天
  [worldbox] sim info: 模拟 第352天 · 速度4 · 城98座 · 军0支 · 国3个 · 间距100格 · 行军4格/天
  [worldbox] sim info: 模拟 第460天 · 速度4 · 城98座 · 军0支 · 国3个 · 间距100格 · 行军4格/天
  [worldbox] sim info: 模拟 第578天 · 速度4 · 城98座 · 军0支 · 国3个 · 间距100格 · 行军4格/天
  [worldbox] sim info: 模拟 第687天 · 速度4 · 城98座 · 军0支 · 国3个 · 间距100格 · 行军4格/天
  [worldbox] sim info: 模拟 第806天 · 速度4 · 城98座 · 军0支 · 国3个 · 间距100格 · 行军4格/天
  [worldbox] sim info: 模拟 第924天 · 速度4 · 城98座 · 军0支 · 国3个 · 间距100格 · 行军4格/天
  [worldbox] sim info: 模拟 第1034天 · 速度4 · 城98座 · 军0支 · 国3个 · 间距100格 · 行军4格/天
  [worldbox] sim info: 模拟 第1154天 · 速度4 · 城98座 · 军0支 · 国3个 · 间距100格 · 行军4格/天
  ```
  客户端日志（`.tmp/m6-client10.log`，UTF-8）里 `OutOfMemory` 0 次、`Exception in thread` 0 次、
  `Undeliverable` 0 次、`[com.yumo233` 的 ERROR 0 条；十分钟后进程仍活着（还继续应答 `/worldbox sim city list`）。
  城数：3 → 42 → 95 → 98（之后不动，1024 棋盘 + 间距 100 格能摆的点位就这些），单调不减。
  人口：单调增，但第 1154 天单城 `430562 ~ 7562068`、98 城合计 `198570061` —— 这是既有 sim 的粮-人正反馈
  （`SandboxSim.updateCityDaily`：`food > 0` 时 `population += ceil(population * GROWTH_RATE(0.01) * happiness/100)`，
  没有承载上限），`60 × 1.01^1154 ≈ 6.2M` 与实测吻合；M6 按约束不动 sim 数学，所以这条按「观测到的既有行为」记，
  修法留给后续工单（见 `docs/reports/m6-three-kingdoms.md` 的后续建议）。
  另：全程 `军0支` —— 这版 sim 从没触发过出兵，同样是既有行为，不是 M6 引入。
  踩过的坑：2G 堆跑同样十分钟，客户端**没崩但日志有 6 条 `OutOfMemoryError`**
  （`Exception in thread "worldbox_sandbox - Light" java.lang.OutOfMemoryError: Java heap space` @
  `SkyLightSectionStorage$SkyDataLayerStorageMap.copy`、`c2me-worker-2` 的 `UndeliverableException` @
  `PalettedContainer.pack`）：城数上百后领土填充顶点量太大。这一轮顺手做了渲染节流 + `FILL_MAX_CITIES=32`
  （城多只画描边），3G 下不再出现。自跑请给到 `-Xmx3g`。

## 人口承载门禁（G-POP-1 ~ G-POP-6，2026-12-05）

> 来历：M6-9 十分钟自跑把人口跑成单城 620 万、全图 1.98 亿。根因是
> `SandboxSim.updateCityDaily` 在 `food > 0` 时按 `population += ceil(population × GROWTH_RATE(0.01) × happiness/100)`
> 纯指数增长，粮产 1.0/人/天、耗 0.8/人/天且 `foodYield` 恒 1.0 → 净结余恒正、`city.food` 无上限，
> 人口也没有承载上限。
>
> 改法（决策见 `docs/adr/0019-population-capacity.md`）：
> `SimRules` 新增 `CAPACITY_BASE = 1200`、`CAPACITY_MIN = 200`、`FOOD_STORE_MAX_DAYS = 30`、
> `OVERCAPACITY_SHRINK = 0.02` 与 `capacityFor(double yield)`（`round(1200×yield)` 后夹在 200..2400，
> yield ≤ 0 / NaN 一律 200）；`updateCityDaily` 的增长乘 `room = 1 - population/capacity`（logistic），
> 超承载每天回落超载量的 2%，粮库按 `population × 30` 天封顶。口径没动 tier / 兵力 / 扩张 / 存档格式。
>
> 全部测试：`src/test/java/com/yumo233/worldbox/sim/PopulationCapTest.java`（G-POP-1/3/4/5）+
> `src/main/java/com/yumo233/worldbox/gametest/PopulationCapGameTest.java`（G-POP-2）。

- [x] G-POP-1: 承载上限生效，任何城不得超 `capacityFor(yield)`
  CHECK: ./gradlew test --tests "com.yumo233.worldbox.sim.PopulationCapTest" --console=plain
  EXPECT: capacityFor 按肥力缩放并夹紧；构造 population=5000（承载 1200）的城跑一天，人口必须下降且最终回到 ≤1200
  CWD: .
  实测（2026-12-05）：
  - `capacityFor`：yield 1.0→1200、0.5→600、0.8333→1000（四舍五入）、0.01→200、0.0→200、-3.0→200、
    NaN→200、3.0→2400、100.0→2400、+∞→2400，全部通过。
  - 超载城 5000 人第二天 `5000 - ceil(3800×0.02) = 4924`；持续超载第 600 天前回到 ≤1200。

- [x] G-POP-2: 长跑有界（1024 沙盘、3 城开局、跑 ≥1500 天）
  CHECK: ./gradlew runGameTestServer -Dsandbox.size=512 --console=plain；再用 1024 跑一遍，GameTest `population_cap_long_run`
  EXPECT: 所有城 `population <= capacityFor(yield)`；全图合计 < `maxCities × 1200 = 153600`；
          每城 `food <= population × 30`；城数 ≤ `maxCities`
  CWD: .
  实测（2026-12-05，两档各跑一次）：
  ```
  [worldbox-gametest] G-POP-2 1024 沙盘 1500 天：108 城（上限 128），总人口 129600（理论上限 153600），最大单城 1200，最大粮库 36000
  ```
  逐 250 天抽查（250/500/750/1000/1250/1500）全部满足；城数 108 未超 128；
  总人口 129,600 = 108 × 1200，最大单城正好压在承载线 1200，最大粮库 36,000 = 1200 × 30。

- [x] G-POP-3: 不丢曲线手感（新局 60 人长到 tier4=800）
  CHECK: ./gradlew test --tests "com.yumo233.worldbox.sim.PopulationCapTest" --console=plain
  EXPECT: 60 → 800 用 150–600 天；tier3(200) → tier4(800) 至少 100 天
  CWD: .
  实测（2026-12-05）：
  ```
  [pop-cap] 60 → 200：96 天；60 → 800：305 天（tier3→tier4 209 天）
  ```
  305 天落在 150–600 中间，209 天 ≥ 100，两项都过。

- [x] G-POP-4: 饥荒仍掉人
  CHECK: ./gradlew test --tests "com.yumo233.worldbox.sim.PopulationCapTest" --console=plain
  EXPECT: `food <= 0` 时人口下降量 ≥ `max(1, population / FAMINE_DIVISOR(50))`，且事后人口 ≥ 1，饥荒日绝不增长
  CWD: .
  实测（2026-12-05）：yield=0 的旱地建 500 人城，100 天内每遇 `food <= 0` 都满足上述判据，幸福最终跌到 0。
  其中一 tick 从 449 → 436 共掉 13 人：饥荒 8 人（449/50=8）+ 超承载回流 5 人
  （旱地 `capacityFor(0)=200`，441 人仍超载 241，`ceil(241×0.02)=5`）；断言按「总降幅 ≥ 饥荒那部分」写，
  不去卡死其它规则同时掉人。

- [x] G-POP-5: 确定性不变
  CHECK: ./gradlew test --tests "com.yumo233.worldbox.sim.PopulationCapTest" --console=plain
         && grep -rn "Math.random" src/main/java/com/yumo233/worldbox/sim/
  EXPECT: 同 seed 同指令跑两次 2000 tick，`SimSnapshot.encode()` 逐字相同；sim/ 包内 `Math.random` 0 条；
          `System.nanoTime` 不参与任何判定
  CWD: .
  实测（2026-12-05）：`determinismOver2000Ticks` 两次快照 `assertArrayEquals` 通过；
  `grep -rn "Math.random" src/main/java/com/yumo233/worldbox/sim/` 无输出（0 条）。
  `System.nanoTime` 只剩 `SimHost.java:393-395` 给高度图生成计时打日志，不进入任何模拟判定。

- [x] G-POP-6: 既有门禁不回退
  CHECK: ./gradlew build --console=plain && ./gradlew test --rerun-tasks --console=plain
         && ./gradlew runGameTestServer -Dsandbox.size=512 --console=plain
         && ./gradlew runGameTestServer -Dsandbox.size=1024 --console=plain
  EXPECT: build/test 绿；两档 GameTest 全绿且条数 ≥ 改动前 30 条；jar 正常产出且 `META-INF/jarjar/` 0 条
  CWD: .
  实测（2026-12-05）：
  - `./gradlew build`：BUILD SUCCESSFUL（7 tasks）。
  - `./gradlew test --rerun-tasks`：BUILD SUCCESSFUL（6 tasks，含新增 6 条 PopulationCapTest）。
  - `runGameTestServer -Dsandbox.size=512`：`All 31 required tests passed :)`（改动前 30，新增 `population_cap_long_run`）。
  - `runGameTestServer -Dsandbox.size=1024`：`All 31 required tests passed :)`。
  - 两档日志 `OutOfMemoryError` 均 0 条。
  - `build/libs/worldbox-1.0.0.jar` 产出行正常（522,195 字节）；`unzip -l` 里 `META-INF/jarjar/` 0 条。

## M6 门禁（远景建筑与树改像素精灵层，G50–G59，2026-12-05）

> 交付：ADR `docs/adr/0010-pixel-sprites-for-buildings-and-trees.md` + 工单 `specs/worldbox-pixel-sprites.md`。
> 地形高度图从此只画地形（生成器地形 + 城市地坪整平），建筑与树不再进方块/体素网格，
> 改成贴地的像素精灵层（`client/render/FarSpriteRenderer.java` + `assets/worldbox/shaders/core/sprite.*`
> + `assets/worldbox/textures/sprites/{castle,house,tree}.png`）。
> 城墙 v1 不做（工单 §4.4 明确延后，暂由城堡/房子图标代表），留待 v2。
>
> **合并交付 B（视角状态机，`f6525a2`）带进来的两处口径变化**：
> ① 城市地坪进高度图这块，master 已经有一套完整实现（`build/CityPlateOverlay` + `sandbox/HeightmapOverlay`
> + `build/CityPlateRefresher`，走 `SandboxHeightmapSender` 的 `ColumnPlate` 相对抬高链），本分支原来的
> `CityFloorOverlay` / `CityBuilder` 后台重发 / `SpriteHeightmapGameTest` 全部丢弃，不并存两套同一功能；
> G50/G51 的实现与门禁从此由 master 的 G46（`CityPlateGameTest`）承担。
> ② 精灵层不再自己判「是不是俯瞰段」：相位一律取 `client/ViewState`（`progress() >= 1` 才算俯瞰，真方块层
> 用的就是同一条线），`SpriteMath.isOverview` / `OVERVIEW_DEPTH` 与它的单测在合并时删掉。
> 城图标 / 撒房子那个 LOD 仍按工单 §4 的屏幕投影直径判：那是「这座城还看不看得清」，跟相机在哪个段无关。
>
> 下面 G52–G58 的实测数字是**合并前**（`94941e7`）在同一台机器上跑出来的；合并后重跑的读数记在 G59 的
> 「合并后复验」里，两边对不上以合并后为准。

- [x] G50: 建筑不进高度图（城占地内 topSolid == 城地坪，不是房顶）
  CHECK: ./gradlew runGameTestServer --console=plain （用例 `CityPlateGameTest.cityPlateEntersHeightmapAsGroundNotRoof`）
  EXPECT: 城占地内每列 `heightmap.topSolid` 都等于该城地坪高度、且不等于房顶高度；色号 = 地形调色板对该高度的色，不是建筑方块顶面的颜色
  CWD: .
  口径：`CityPlateOverlay.put(cityId, cx, cz, platform)` 把城的地坪抬高量表登记进 `HeightmapOverlay`，
  `SandboxHeightmapSender.decorate` / `refreshColumns` 按「先雕塑、后城市」合成
  `resolveTop(base.topSolidAt(x, z), sculptTop, plateDelta)`；非负就用
  `TerrainPalette.colorIndex(top + 1, seaLevel, TerrainPalette.patchNoise(x, z))` 上色，全程不读方块、不查 `MapColor`。
  合并前的实现（绝对高度覆盖层 + `Plan.plazaFloor()`）已删，不复述其读数；G46 的实测输出见 G59 的合并后复验。

- [x] G51: 城占地内地坪是平的（topSolid 全相等，±0）
  CHECK: ./gradlew runGameTestServer --console=plain （用例 `CityPlateGameTest.cityPlateEntersHeightmapAsGroundNotRoof`；
        另 `cityPlateRefreshStepStaysWithinBudget` 钉住增量刷新只重算变化的矩形、单次 ≤ 10 ms）
  EXPECT: 城占地内所有列 topSolid 相等且等于地坪高度，且同一片区域在原生成器地形里确实有起伏（防空跑）
  CWD: .
  口径差别备查：工单写「城占地内所有列 topSolid 相等」，master 的实现是「平台内每列加 `1 + columnDelta`」，
  收敛区是 `platformRadius - 3` 圈以内，最外 3 圈是平台斜坡（设计如此，不是 bug）。城门测试按斜坡口径判。

- [x] G52: 三张精灵贴图与贴图参数
  CHECK: ./gradlew test --tests "com.yumo233.worldbox.client.sprite.SpriteAssetTest"
  EXPECT: castle/house/tree 三张 PNG 都在 classpath 里、尺寸 32/16/16、有非透明像素；同名 `.png.mcmeta` 里 blur=false、clamp=true；城堡 20 格宽、房子 10 格宽
  CWD: .
  实测（2026-12-05）：`SpriteAssetTest` 3 tests、0 失败（`threePngsExistWithExpectedSizeAndAlpha` /
  `textureMetadataDisablesBlurAndMipmap` / `iconWorldWidthsMatchAdr`）。
  透明度统计（PIL）：castle 32×32 alpha>0 666 像素、house 16×16 156 像素、tree 16×16 162 像素。
  贴图取自 Twemoji 72×72（房子 U+1F3E0 / 城堡 U+1F3F0 / 树 U+1F333，CC-BY 4.0），用最近邻缩到 32/16/16，
  不引入任何新依赖（PIL 只在制作资产时用，运行期只读 PNG）。

- [x] G53: LOD 纯函数（48px 阈值 + ±10% 迟滞 + 首都/高等级用城堡）
  CHECK: ./gradlew test --tests "com.yumo233.worldbox.client.sprite.SpriteMathTest"
  EXPECT: 43px → 图标、53px → 散房、48px±10% 带内保持上一次；首都或 tier>=3 → 城堡、tier1 → 房子
  CWD: .
  实测（2026-12-05）：`SpriteMathTest` 9 tests、0 失败（合并删掉 `overviewSwitchesOnCameraHeight` 后从 10 条变 9 条），
  其中 `lodThresholdsMatchSpec`（43/53/48/带边沿）、`lodHysteresisHoldsPreviousInsideBand`（带内不翻、出带才翻）、
  `capitalAndHighTierUseCastle`（首都、tier3、tier1 三档）、
  `pixelsPerBlockMatchesPerspectiveProjection`（1080 高 / 70° → 10 格外 1 格 ≈ 77.1 px，距离反比）。

- [x] G54: 房子散布确定、有上限、都在半径内
  CHECK: ./gradlew test --tests "com.yumo233.worldbox.client.sprite.SpriteMathTest"
  EXPECT: 同 cityId 逐栋一致、不同 cityId 不同；栋数 = min(48, 4 + tier*8 + pop/120)；全部落在 max(8, territoryRadius*0.55) 内；边长 4–8 格
  CWD: .
  实测（2026-12-05）：`houseScatterIsDeterministicAndCitySpecific` / `houseCountCappedAndInsideRadius` /
  `houseCountGrowsWithTierAndPopulation` / `treeSizesStayInRange` 全过；`HOUSE_CAP = 48`，重摇 24 次仍重叠就兜底硬放。

- [x] G55: 树只在森林格上、密度 1/6、尺寸 4–6 格
  CHECK: ./gradlew test --tests "com.yumo233.worldbox.client.sprite.SpriteMathTest"
  EXPECT: 同 seed 同结果；只有 `colorAt == TerrainPalette.FOREST` 的格才可能出树；非森林格 0 棵；1/6 密度
  CWD: .
  实测（2026-12-05）：`treesOnlyOnForestAndDeterministic` 通过——14400 个森林格命中 2000–2800 棵（1/6 = 2400，容差 ±400），
  非森林色号一律 0 棵，同 seed 两次调用逐棵相同。

- [x] G56: 近景段精灵不抢真方块
  CHECK: 客户端同机位截图 `docs/debug_shots/sprites-city-1.png`、`sprites-seam-1.png`（`/worldbox sprite off|on` 对照 `sprites-compare-1.png`）
  EXPECT: 视距内的城是真方块、视距外才是精灵，两者交界处不重叠、精灵不糊在方块顶上
  CWD: .
  实测（2026-12-05 合并前，日志原文）：
  ```
  [worldbox] 像素精灵帧读数 ── 像素精灵：近景段（只画视距外）；四边形 79623（树 76341 / 城图标 0 / 散房 3282），城 111 座；每帧 CPU 0.023 ms（G58 上限 3 ms），每格 301.7 px，近景剔除 192 格；重建 9 次
  ```
  近景段剔除半径 = `SeamMask.fadeEnd(SeamMask.radiusInBlocks(renderDistance))`（视距 12 区块 → 192 格），
  与远景体素走的是同一套接缝口径；深度测试开、抬升 0.03 格，所以真方块（视距内）永远压着精灵。
  合并后「是不是近景段」改由 `ViewState.progress() >= 1` 判，截图与读数在 G59 的合并后复验里重拍。

- [x] G57: 贴图最近邻、放大后是硬边
  CHECK: 单测断言 `.png.mcmeta` 的 blur/clamp；截图裁一块精灵放大（`tools/shot_tool.py zoom`）看是否只有贴图原色
  EXPECT: `NativeImage.upload(..., blur=false, clamp=true, mipmap=false)`；放大的精灵只有贴图调色板里的颜色，没有过渡色
  CWD: .
  实测（2026-12-05 合并前）：`textureMetadataDisablesBlurAndMipmap` 通过（三张 `.png.mcmeta` 都是
  `{"texture":{"blur":false,"clamp":true}}`），片元里 `alpha < 0.5` 直接 discard + 关混合，所以边缘没有半透明过渡。
  首轮曾经出现「精灵采到别人的纹理」（`ShaderInstance.setDefaultUniforms` 把 `Sampler0` 改写成
  `RenderSystem.getShaderTexture(0)`），改成自定义采样器名 `SpriteMap` 后正常——合并后复验要重核这条。

- [x] G58: 1024 全盘俯瞰，精灵层每帧 CPU ≤ 3 ms，且不每帧重建静态树
  CHECK: 客户端 `/worldbox sprite info`（或 `-Dworldbox.sprites.log=true` 的帧读数日志），1024 棋盘、111 城
  EXPECT: 每帧 CPU < 3 ms；树网格只在高度图版本变时重建
  CWD: .
  实测（2026-12-05 合并前 09:27:53 / 09:27:58，1024 棋盘俯瞰段，日志原文）：
  ```
  [worldbox] 像素精灵帧读数 ── 像素精灵：俯瞰段（全画）；四边形 79623（树 76341 / 城图标 2 / 散房 3282），城 111 座；每帧 CPU 0.019 ms（G58 上限 3 ms），每格 301.7 px，近景剔除 -1；重建 7 次
  [worldbox] 像素精灵帧读数 ── 像素精灵：俯瞰段（全画）；四边形 79623（树 76341 / 城图标 2 / 散房 3282），城 111 座；每帧 CPU 0.019 ms（G58 上限 3 ms），每格 301.7 px，近景剔除 -1；重建 7 次
  ```
  7.9 万个精灵四边形一整帧的绘制块耗时 0.019 ms（远低于 3 ms 上限），两帧读数一模一样说明没有重建。
  重建只在两种时机发生，日志原文：
  ```
  [worldbox] 像素精灵：树网格重建（高度图第 11 版）75640 棵 / 15 ms
  [worldbox] 像素精灵：城网格重建 111 座城（图标 1 / 散房 3301）
  ```
  树网格按 `FarTerrainClient.heightmapStamp()` 缓存，城网格按「cityId + 位置 + 等级 + 人口 + 领地 + 本城 LOD」混出的 stamp 缓存，
  2px 最小可见与近景剔除全在顶点着色器里按相机算（`Anchor.w * PixelsPerBlock / dist < MinPixels` 就把顶点丢出裁剪体），
  所以相机怎么动都不重建。另注：那一帧如果读到几百 ms，是服务端在铺 300 万方块把整帧卡住（`Can't keep up!`），
  要等 `build status: 排队 0 城` 再读。合并后复验要在 `/worldbox view force overview` 下重读。

- [x] G59: 全量回归 + 打包自检
  CHECK: ./gradlew test --rerun-tasks --console=plain / ./gradlew runGameTestServer --console=plain（512 与 1024 各一遍）/ ./gradlew build --console=plain
  EXPECT: G1–G49 全绿；`build/libs/worldbox-1.0.0.jar` 生成；`META-INF/jarjar/` 计数 0
  CWD: .
  实测（2026-12-05 合并前）：
  ```
  ========= 29 GAME TESTS COMPLETE IN 24.41 s ======================   ← 512 棋盘
  ========= 29 GAME TESTS COMPLETE IN 44.80 s ======================   ← 1024 棋盘
  BUILD SUCCESSFUL in 24s
  ```
  `./gradlew test --rerun-tasks` 全绿：115 条 JUnit、0 失败 0 错误（精灵层新增 13 条：`SpriteMathTest` 10 + `SpriteAssetTest` 3）。
  合并交付 B 后 master 自己的门禁条数变了（G40–G47 视角状态机 + 人口上限），**合并后的条数与 jar 自检以
  本文件末尾「合并后复验」为准**；打包含精灵三件套（python `zipfile` 统计，本机没有 `unzip`）：
  ```
  build/libs/worldbox-1.0.0.jar 488483 entries 233 jarjar 0
  sprite entries: assets/worldbox/shaders/core/sprite.{json,vsh,fsh} + assets/worldbox/textures/sprites/{castle,house,tree}.png + 三个 .png.mcmeta
  ```

### 合并后复验（2026-12-05 14:48–14:52，`a63bbcf`，交付 B 已在树上）

- `./gradlew test --rerun-tasks --console=plain` → `BUILD SUCCESSFUL in 13s`，**178 条 JUnit、0 失败 0 错误**
  （合并前 115 条；master 的视角状态机 / 人口上限 / 地坪单测并进来后变 178 条）。
- `runGameTestServer`（512 棋盘，`run/config/worldbox-common.toml` 的 `[sandbox] size = 512`）：
  ```
  [worldbox-gametest] 城#10 地坪进高度图：取样 361 列，高度不符 0 列，颜色不符 0 列，地坪上方有建筑 196 列；城心 (456,456) 地坪高 74
  [worldbox-gametest] 地坪增量刷新：170×170，1 次处理，最慢 4 ms（预算 10 ms），城心 topSolid 78 → 81
  [worldbox-gametest] 地坪重发节流：广播 2 次，最近间隔 5000 ms
  ========= 36 GAME TESTS COMPLETE IN 23.97 s ======================
  All 36 required tests passed :)
  ```
- `runGameTestServer`（1024 棋盘）：
  ```
  [worldbox-gametest] 城#10 地坪进高度图：取样 441 列，高度不符 0 列，颜色不符 0 列，地坪上方有建筑 126 列；城心 (640,96) 地坪高 69
  [worldbox-gametest] 地坪增量刷新：300×300，2 次处理，最慢 10 ms（预算 10 ms），城心 topSolid 67 → 70
  [worldbox-gametest] 地坪重发节流：广播 2 次，最近间隔 5000 ms
  ========= 36 GAME TESTS COMPLETE IN 48.41 s ======================
  All 36 required tests passed :)
  ```
- `./gradlew build --console=plain` → `BUILD SUCCESSFUL in 1s`，`build/libs/worldbox-1.0.0.jar` **592488 字节 / 276 entries / META-INF/jarjar 0**
  （python `zipfile` 统计），三张 PNG + 三个 `.png.mcmeta` + `sprite.{json,vsh,fsh}` 都在 jar 里。
- 合计：两档棋盘的 36 条 GameTest（含 master 的 G40–G47 与我的 G50/G51 由 G46 承担）全过，
  G52–G55 的 13 条精灵单测并入 178 条 JUnit 全绿。
- G56/G57/G58 的实机复验（合并后重拍 6 张截图 + `ViewState.progress()>=1` 口径下的帧读数）见下一节补充。

### 零像素根因与修复（2026-12-05 16:40–16:55，`9147bb1`）

实机验证时发现「精灵层日志在报四边形几万，屏幕上却一个像素都不出」：冻结世界、等聊天栏淡出后，
同一机位 sprite on/off 两张截图的逐像素 diff = **0 / 409920**（854×480）。一路排掉顶点格式、
属性绑定、上传路径、采样器、贴图透明度、双平移矩阵之后，根因在**贴地高度取错了列**：

- 远景地形每格只铺一块平顶：细格 V×V 的高度在**格原点**那一列采一次
  （`VoxelTerrainMap.emitLayer`：`int h = fine ? surface.fineHeight(x, z) : surface.coarseHeight(x, z);`，
  而循环 `x += cell` 走的是格原点），粗格 8×8 取整格最高（贴细层时再外扩 2 格 margin）。
- 精灵原来用 `map.surfaceY(x, z)`（自己那一列）+ 3 cm 抬地 ⇒ 格内低处的精灵整棵埋在凸出的平顶里，
  深度测试全败：顶点全过、draw 在跑、CPU 有耗时，屏幕上零像素。
- 修复：`far/VoxelSurface.renderedTopY(x, z)` 按网格真正画出来的顶面取高度（细格取格原点那列、
  粗格取整格最高、窗口外/淹水退回海平面），`FarTerrainClient` 缓存这份 `VoxelSurface`
  （`renderedSurface()` / `renderedTopYAt(x, z)`，上传远景网格时刷新、释放时清空），
  `FarSpriteRenderer` 的树 / 城图标 / 散房三处贴地全部改用它。

离线回归（不开游戏，`./gradlew test --tests "com.yumo233.worldbox.far.VoxelSurfaceTopTest"`）：
```
VoxelSurfaceTopTest > fineGroundIsBuriedUnderRenderedTop() PASSED
VoxelSurfaceTopTest > coarseCellUsesFootprintMaximum() PASSED
VoxelSurfaceTopTest > fineCellUsesOriginColumn() PASSED
VoxelSurfaceTopTest > renderedTopMatchesMeshEverywhere() PASSED
BUILD SUCCESSFUL in 2s
```
口径：`renderedTopMatchesMeshEverywhere` 直接扫 `terrain.region(i)` 与 `terrain.solid()` 的顶点
（每块四边形 12 个 float、四顶点同高且覆盖 (x+0.5, z+0.5) 才算平顶），跟 `renderedTopY` 逐列对账；
`coarseCellUsesFootprintMaximum` 用 640 棋盘 + V=1（细层 512 窗口，外面一圈才是粗层）确认粗层路径也被走到；
`fineGroundIsBuriedUnderRenderedTop` 钉住「起伏地形上必须有一批格子按 `surfaceY` 贴地会被埋」这件事，
将来远景改成逐列平顶它就变 0，那时抬地逻辑该一起下线。

### 零像素的真根因：Sodium 让区块层阶段整段不派发（2026-12-05 18:10–18:50，`AFTER_PARTICLES`）

上面那一节的「贴地取错列」是个真 bug（61% 的树会被地皮埋住，已修、已回归），但**它不是零像素的原因**。
把探针挂进 `RenderLevelStageEvent`，把本 JVM 收到过的阶段各打一行，一整局只有六个（`-Dworldbox.sprites.log=true`）：

```
[18:28:27] [worldbox] 渲染阶段出现：minecraft:after_sky
[18:28:27] [worldbox] 渲染阶段出现：minecraft:after_entities
[18:28:27] [worldbox] 渲染阶段出现：minecraft:after_block_entities
[18:28:27] [worldbox] 渲染阶段出现：minecraft:after_particles
[18:28:27] [worldbox] 渲染阶段出现：minecraft:after_weather
[18:28:27] [worldbox] 渲染阶段出现：minecraft:after_level
```

`after_solid_blocks` / `after_cutout_mipped` / `after_cutout` / `after_translucent_blocks` **一个都不派发**：
这一局的区块各层由 Sodium（进程命令行里带 `net.caffeinemc.sodium`）自己画，NeoForge 靠原版
`LevelRenderer` 打点的这几个「区块层画完」阶段随之消失。精灵层挂在 `AFTER_TRANSLUCENT_BLOCKS`
⇒ `render()` 一帧都没被调用 ⇒ 实机零像素；同一帧里远景体素网格挂在 `AFTER_ENTITIES`
（`client/FarTerrainRenderer.java:28`）所以一直正常——这就是「地形有、精灵没有」的全部原因，
跟顶点格式、属性绑定、采样器、深度都没关系。

修复：`client/render/FarSpriteRenderer.java` 的阶段过滤改 `RenderLevelStageEvent.Stage.AFTER_PARTICLES`
（六个阶段里唯一稳定派发、又晚于 `AFTER_ENTITIES` 与远景合成的），类注释写清「为什么不能用
`AFTER_TRANSLUCENT_BLOCKS`」。修完首帧即出图：

```
[18:28:30] [worldbox] 像素精灵层已出图（首帧）
[18:28:30] [worldbox] 像素精灵帧读数 ── 像素精灵：俯瞰段（全画）；四边形 74151（树 74115 / 城图标 0 / 散房 36），
           城 3 座；每帧 CPU 122.476 ms（G58 上限 3 ms），每格 301.7 px，近景剔除 -1 格
[18:28:35] [worldbox] 像素精灵帧读数 ── 像素精灵：俯瞰段（全画）；四边形 74151（树 74115 / 城图标 0 / 散房 36），
           城 3 座；每帧 CPU 0.030 ms（G58 上限 3 ms），每格 301.7 px，近景剔除 -1 格；重建 7 次
```

（首帧 122 ms 是首帧上传 + 首次建网格，之后稳态 0.03–0.07 ms。）

出图之后用**贴图原色命中数**验收（判「屏幕上那坨是不是真从 PNG 里采的色」）：
同一机位 `sprite on` 数到 树绿 `(92,145,59)` 56598、树深绿 `(62,114,29)` 9215、树干 `(102,33,19)` 10098、
房米黄 `(255,232,182)` 46；切成 `sprite off` 同样统计**全 0**。逐像素 diff 在这套抖动/动画场景里
同状态两张也有 1–17% 噪声，只有原色命中数能当判据。

### 城 LOD 的距离口径（第二处真 bug，同日修）

`updateCities` 原来只用水平距离 `Math.sqrt(dx*dx + dz*dz)` 算投影直径，相机在几百格高空俯视时
dy 被整个丢掉 ⇒ 投影直径被高估好几倍 ⇒ 每座城都判「散房」，城堡/房子图标一次都出不来。
改成三维距离（`double dy = FarTerrainClient.renderedTopYAt(city.x(), city.z()) - cameraPos.y;`）后：

```
[18:50:59] [worldbox] 像素精灵：城网格重建 20 座城（图标 20 / 散房 17）
           ｜城#1 半径 40 格 距 830 格 → 投影 29.1 px → 图标；城#2 半径 40 格 距 836 格 → 投影 28.9 px → 图标；
             城#3 半径 40 格 距 842 格 → 投影 28.7 px → 图标
```

「半径 40 格」是 `territoryRadius`（工单 §4.1 的 `r` 就是它），不是城堡的 20 格。按工单口径这必然导致
**图标态下城堡精灵只有 ~7–13 px**（d 早已低于 48 px 阈值，而 castle 图只有 territory 直径的 1/4）——
观感偏小，是否要把城堡吹大/换判据属工单外的产品决定，这里先照口径做。

### G56 / G57：六张交付截图（`docs/debug_shots/`，854×480）

全部用 `curl -s --ssl-no-revoke -o docs/debug_shots/<名>.png http://127.0.0.1:25614/api/screen/shot` 存盘，
同帧用 PIL `Counter` 数贴图原色命中作为「精灵真在画」的凭据：

| 文件 | 机位（x y z yaw pitch） | 相位 / 内容 | 原色命中 |
| --- | --- | --- | --- |
| `sprites-overview-1.png` | 512.5 900 512.5 0 90 | 俯瞰段全盘：20 座城的城堡图标 + 成片树 | 城堡蓝 2 / 城堡石 6 / 房米黄 38 / 树绿 6655 / 树干 907 |
| `sprites-overview-2.png` | 456.5 260 456.5 0 90 | 俯瞰段、城拉到 130 px 投影：同城 LOD 翻成散房（米黄成片） | 房米黄 568 / 树绿 50714 / 树干 9830 |
| `sprites-city-1.png` | 456.5 96 668.5 180 10 | 近景段（nearCull 192）：城中心 192 格内是**真方块**、精灵只出现在视距外 | 房米黄 23 / 树绿 1220 / 树干 112 |
| `sprites-forest-1.png` | 600.5 190 400.5 0 90 | 俯瞰段俯视森林：树精灵铺满，树干清晰可辨 | 树绿 53980 / 树深绿 8510 / 树干 8759 |
| `sprites-seam-1.png` | 448.5 140 96.5 0 3 | 近景段贴地平视：远处林线与地形接缝处无穿模 | 树绿 2327 / 树干 344 |
| `sprites-compare-1.png` | 同 overview-1 | `run/config/worldbox-client.toml` 里 `farSprites = false` 重启后同机位（对照） | 树绿/城堡蓝/城堡石 **全 0** |

G56 口径（近景不许精灵穿进真方块）：近景段 `nearCull = SeamMask.fadeEnd(seamRadius) = 192` 格
（`radiusInBlocks(12) = max(2,12)*16`），192 格内的精灵整片剔除，所以 `sprites-city-1` 里真方块覆盖的
城中心一个精灵像素都没有；`sprites-seam-1` 在地面平视时同样只在 192 格外开始接上精灵。

### G58 复测：1024 盘面 + 20 座城 + 全部森林

`run/config/worldbox-common.toml` `size = 1024`，世界里用 `worldbox sim city found <x> <z>` 摆到 20 座城，
相机抬到 `y=900`（相对海平面 836 > `worldbox.view.overviewAbove=120`）自然进俯瞰段（`nearCull = -1`），
满屏 1024×1024 全画：

```
[18:56:33] [worldbox] 像素精灵帧读数 ── 像素精灵：俯瞰段（全画）；四边形 74333（树 74115 / 城图标 2 / 散房 218），
           城 20 座；每帧 CPU 0.056 ms（G58 上限 3 ms），每格 301.7 px，近景剔除 -1 格；重建 34 次
[18:51:03] [worldbox] 像素精灵帧读数 ── 像素精灵：俯瞰段（全画）；四边形 74135（树 74115 / 城图标 20 / 散房 17），
           城 20 座；每帧 CPU 0.066 ms（G58 上限 3 ms），每格 301.7 px，近景剔除 -1 格；重建 24 次
```

74k 四边形、每帧 CPU 0.05–0.07 ms（上限 3 ms）。「每格 301.7 px」是 `pixelsPerBlock(480, 70°)`
= 480 / (2·tan35°) 的**距离 1 格处**焦距，不是每格屏幕像素，别拿它跟「48 px 阈值」直接比。

两个操作口径的坑，记下来省下次：

- `/worldbox view force overview` 从 aiscaffold 的 `mc.runCommand` 发出去会
  `{"ok":false,"error":"command timed out after 10s: worldbox view force overview"}`，且**不生效**
  （聊天栏发同样的指令才行）。截图不要指望 force：相机 y 抬到「海平面 + 120」以上就自然进俯瞰段。
- 同一位置连拍第一张可能是未重绘的空帧（整屏灰白、原色命中 0）。tp 之后等 3–4 s 再截，
  或连截两张取第二张。

### 收工门禁复跑（2026-12-05 19:00–19:06，`f736ff9`）

`f736ff9` 之后（只动了客户端渲染阶段 + 文档）两档棋盘各跑一遍，`run/config/worldbox-common.toml`
第 19 行 `size` 分别设 512 / 1024：

```
$ ./gradlew test --rerun-tasks --console=plain
BUILD SUCCESSFUL in 14s          # JUnit 182 条 0 失败（178 + VoxelSurfaceTopTest 4）

# size = 512
$ ./gradlew runGameTestServer --console=plain --no-daemon
========= 36 GAME TESTS COMPLETE IN 26.01 s ======================
All 36 required tests passed :)
BUILD SUCCESSFUL in 52s

# size = 1024
$ ./gradlew runGameTestServer --console=plain --no-daemon
========= 36 GAME TESTS COMPLETE IN 45.75 s ======================
All 36 required tests passed :)
BUILD SUCCESSFUL in 1m 12s

$ ./gradlew build --console=plain
BUILD SUCCESSFUL in 896ms
build/libs/worldbox-1.0.0.jar  598346 字节 / 276 entries / META-INF/jarjar 0
```

`size` 那行在 `[sandbox]` 段里带一个制表符缩进（`\tsize = 512`），`sed 's/^size = .../'` 匹配不上，
必须写 `sed 's/^\(\s*\)size = 512/\1size = 1024/'`——期间有一次改完没生效，跑出来的批次条数不对，
按 36 条对上了才算数。改完记得改回 1024（世界尺寸只在建世界时用，但别把配置留给下一个人踩）。
## M6b 门禁（三国开局真的打起来，2026-12-05）

> 工单：item 42 / 答问 e541「两个都做：开局三城故意不等 + 门槛降到 1.4 倍」。
> 死锁根因（M6b 开工前已定位）：`SetupService.three` 三城都用 `SETUP_POPULATION = 60` → 驻军都是 6 →
> 兵力比恒 1.0，`AI_TENSION_TROOP_RATIO = 2.0` 永远过不去；`AI_ATTACK_MIN_TROOPS = 10` 也让 6 兵国出不了门。
> 改动范围：只碰 `sim/` 与点名的 `SetupService` / `M6GameTest` / 本文件 / 新增测试 / REPORT / ADR：
> - `SimRules.AI_TENSION_TROOP_RATIO` 2.0 → **1.4**；
> - `SimRules.setupThreePopulations(seed)`：58/124/191 三档各自 ±8 抖动，再按种子在「中强弱 / 强弱中」两种循环里挑一种
>   （全程只用 `mix`，同 seed 可复现；弱中强那种排列实测是死局，排除）；
> - `SetupService.three` 用这组人口；`setup start` / `placeTribe` / 玩家投落仍用 `SETUP_POPULATION = 60`，没动；
> - `SandboxSim.tick()` 末尾补一次粮库收口：战斗平民伤亡（③）和自动分城迁出（④）都在城市日结算之后改人口，
>   不补的话 `G-POP-2` 的 `food <= population × FOOD_STORE_MAX_DAYS` 会在开战当天瞬破。**判据一个字没改**，
>   修的是生产代码（把本来就在城市日结算末尾的 30 天上限，改成整 tick 结束后再按最终人口压一次）；
> - `M6GameTest` 的 M6-4 / M6-6 不再把 60/61 写死，改为先读 `SimRules.setupThreePopulations(THREE_SEED)` 得到的实际值再比对存档往返。

- [x] M6b-1: 300 天内至少一对国家从 PEACE 进过 TENSION
  CHECK: ./gradlew test --tests "com.yumo233.worldbox.sim.WarIgnitionTest" --console=plain
  EXPECT: `WarIgnitionTest.threeWaySetupIgnitesWarWithin300Days` 绿；`tensionDay > 0`
  CWD: .
  实测（2026-12-05）：seed 12345，人口 `[192, 62, 127]`、兵力 `[19, 6, 12]`；第 **210** 天王国 1 vs 2 进 TENSION。

- [x] M6b-2: 300 天内至少一对国家进到 WAR
  CHECK: 同上
  EXPECT: `warDay > 0`，且 ≥ `tensionDay`
  CWD: .
  实测（2026-12-05）：第 **215** 天王国 1 vs 3 进 WAR，当时全国 25 城。

- [x] M6b-3: 宣战后真正出过一次兵
  CHECK: 同上
  EXPECT: 宣战后存在 `Army.targetCityId != 0` 且目标国处于 WAR 的军队；`armyDay >= warDay`
  CWD: .
  实测（2026-12-05）：第 **245** 天王国 3 派出 64 兵打城 14（城 14 属王国 1，WAR 中）。

- [x] M6b-4: 同种子重跑，事件天数与参与国 id 逐字相同
  CHECK: 同上
  EXPECT: `ignitionIsDeterministicForSameSeed` 两次 `trace()` 相等
  CWD: .
  实测（2026-12-05）：两次都是 `210:1-2|215:1-3|245:3->14x64`。

- [x] M6b-5: 三城人口约束（互不相同、全 tier2、兵力比 ≥ 1.5、至少一国有 ≥ 10 兵）
  CHECK: 同上
  EXPECT: `setupThreePopulationsAreUnequalTier2AndDeterministic` 对 seed 0..999 全绿；`Math.random` / 时钟 0 处
  CWD: .
  实测（2026-12-05）：1000 个种子全绿；seed 12345 = `[192, 62, 127]` / 兵力 `[19, 6, 12]`。

- [x] M6b-6: 真世界（GameTest）里也打得起来，512 / 1024 两档都过
  CHECK: ./gradlew runGameTestServer -Dsandbox.size=512 --console=plain
         && ./gradlew runGameTestServer --console=plain
  EXPECT: 两档 `All 32 required tests passed :)`（改动前 31，新增 `m6b_war_breaks_out_in_real_world`），
          该用例直接调 `SetupService.three` 真铺城后手动驱动模拟，TENSION / WAR / 出兵三条断言都过
  CWD: .
  实测（2026-12-05）：
  - **512 档**：`All 32 required tests passed`；真实落点 `[[376,288],[32,32],[24,488]]`（三城两两距离 405 / 429 / 456），
    人口 `[192,62,127]`；TENSION 第 **100** 天（2 vs 3），WAR 第 **105** 天（2 vs 3），
    出兵 第 **150** 天（王国 2 → 城 17，28 兵），宣战时 23 城，跑完 24 城。
  - **1024 档**：`All 32 required tests passed`；真实落点 `[[760,584],[32,32],[24,1000]]`（两两距离 845 / 914 / 968），
    人口 `[192,62,127]`；TENSION 第 **185** 天（1 vs 3），WAR 第 **200** 天（1 vs 3），
    出兵 第 **230** 天（王国 1 → 城 62，54 兵），宣战时 89 城，跑完 91 城。

## M6 返工（俯瞰看不见城 → 城改画小房子堆，2026-12-05）

### 为什么返工

`sprites-overview-1.png`（512.5 900 512.5，1024 盘面 20 城）里城堡图标在屏幕上只有 **6 px**，
放大 8 倍就是几个蓝灰像素点，俯瞰全盘认不出是座城 ——「远景俯瞰能看见一座座城」不成立。

根因在 LOD 判据和绘制宽度用的不是同一个量：`cityLod` 判的是**疆域直径**（`territoryRadius * 2`
= 80 格）投影到 48 px，画的时候用的却是城堡自己 **20 格**宽 → 阈值边界处 `48 × 20 / 80 = 12 px`，
再远掉到 6~7 px。

中途方向变了（主人拍板，依据 `docs/reports/visuals-research.md` §1/§6/P0-1：
15 张官方截图 + 236 帧视频主画面**零次**出现城图标，原版城市拉远就是房子变小、更远整片不画）：
**不再画单一图标**，改成「一坨 3~5 栋现有房子精灵」。上一轮按「图标最小屏幕尺寸」写的
`iconWorldBlocks` 实现（`3bc746f`）整段被 `7ce8ee7` 取代，`castle.png` 留在 jar 里但不再绘制
（城墙 v1 未做，城垛贴图以后可能还要用）。

### 现在的做法

- `CityLod{ICON, SCATTER}` → `CityLod{PILE, SCATTER}`；删掉 `CityIcon` 枚举与 `cityIcon()`。
- 每座城先算一个**房子块数下限**，保证屏幕上不小于 24 px：

```java
// SpriteMath.minScreenBlocks(distance, pixelsPerBlock, minScreenPx, baseWorldBlocks[, previous])
wanted   = minScreenPx / pixelsPerBlock * distance;   // 屏幕上够 minScreenPx 要多宽
floor    = max(base, 向上取档(wanted, base * 1.15^k)); // 档位量化，跨档才重建
```

  实测调用：`minScreenBlocks(distance, ppb, SpriteMath.MIN_HOUSE_SCREEN_PX, SpriteMath.HOUSE_MIN_BLOCKS, 上次值)`，
  每栋画的时候 `blocks = max(house.blocks(), floor)`。base 用 `HOUSE_MIN_BLOCKS = 4` 而**不是** 10/20 格，
  否则贴近时房子会被撑到 20 格大。两个 LOD 分支都套同一个下限 ⇒ PILE↔SCATTER 切换时大小不跳。
- `pileHouseCount(cityId)` ∈ [3,5]（`mix64(cityId * 0x9E3779B97F4A7C15L + 0x51ED270BL) % 3 + 3`），
  `pileHouses(cityId, territoryRadius)` 撒点半径 `min(12, max(4, r * 0.3))` 格、两两间距 < 2 格重摇（最多 24 次），
  哈希基值与 `scatterHouses` 同源 → PILE↔SCATTER 切换位置不跳。
- 房子块数变大会互相盖住，撒点半径随之下限放大：
  `spread = min(min(3, floorBlocks / HOUSE_MIN_BLOCKS), max(1, r * 0.075))`，`wx = cx + h.dx() * spread`。
- 量化/迟滞保留：`ICON_TIER_RATIO = 1.15`、`ICON_STICKY_RATIO = 1.15 × 1.1 = 1.265`，
  上次档位兜住 `wanted ∈ (previous / 1.265, previous]`；档位值 `Float.floatToIntBits(...)` 进 `cityStamp`，
  静止时 stamp 不变、不重建顶点。
- 排查口：`-Dworldbox.sprites.housepx=<px>`（统一覆盖 24 px 下限；`<= 0` 或非数字退回默认）。

### 单测（`SpriteMathTest`，13 条全 PASSED）

```
$ ./gradlew test --tests "com.yumo233.worldbox.client.sprite.SpriteMathTest" --rerun-tasks --console=plain
SpriteMathTest > minScreenBlocksKeepsBaseSizeUpClose() PASSED
SpriteMathTest > minScreenBlocksGrowsWithDistanceToTheQuantizedTier() PASSED
SpriteMathTest > minScreenBlocksIsQuantizedSoDistanceJitterDoesNotRebuild() PASSED
SpriteMathTest > pileHouseCountIsThreeToFiveAndDeterministic() PASSED
SpriteMathTest > pileHousesClusterNearCentreAndNeverOverlap() PASSED
SpriteMathTest > lodThresholdsMatchSpec() PASSED
SpriteMathTest > lodHysteresisHoldsPreviousInsideBand() PASSED
SpriteMathTest > pixelsPerBlockMatchesPerspectiveProjection() PASSED
SpriteMathTest > houseCountGrowsWithTierAndPopulation() PASSED
SpriteMathTest > houseScatterIsDeterministicAndCitySpecific() PASSED
SpriteMathTest > houseCountCappedAndInsideRadius() PASSED
SpriteMathTest > treesOnlyOnForestAndDeterministic() PASSED
SpriteMathTest > treeSizesStayInRange() PASSED
BUILD SUCCESSFUL in 5s
```

| 用例 | 钉住什么 | 实测 |
| --- | --- | --- |
| `minScreenBlocksKeepsBaseSizeUpClose` | 1 格处返回基数 4 格（不被抬大）；50 格处房子投 120 px ≫ 24 px 兜底，同样不抬 | 4.0000 / 4.0000 |
| `minScreenBlocksGrowsWithDistanceToTheQuantizedTier` | 830 格：返回值 ≥ 连续解、是 `4 × 1.15^k` 档位、上一档吃不饱、屏幕 ≥ 24 px | 830 格 → wanted 9.687 格 → 档位 10.6433（k=7）→ 屏幕 26.37 px；上一档 9.2550 < 9.687 |
| `minScreenBlocksIsQuantizedSoDistanceJitterDoesNotRebuild` | 取 830 格档位后 ±5%（788.5 / 871.5）原样返回；距离翻倍必换档；从高檔位往回抖 5% 不掉档 | 830→10.6433；±5% 都返回 10.6433（差 0.0）；1660 格 → 21.4002（屏幕 26.51 px）；1660 的 −5% 仍 21.4002 |
| `pileHouseCountIsThreeToFiveAndDeterministic` | cityId 0..199 栋数都在 [3,5]、同一 id 两次一致、3/4/5 都出现过 | 3、4、5 三档均出现 |
| `pileHousesClusterNearCentreAndNeverOverlap` | 50 座城：栋数与 `pileHouseCount` 一致、两次撒点完全相同、离城心 ≤ 12 格、两两间距 ≥ 2 格 | 全过 |

`PPB = SpriteMath.pixelsPerBlock(480, 70°) = 342.7555`（480 高屏、垂直 70° 视场）；日志里的
「每格 301.7 px」是实机 480 高 + 另一档 FOV 下的读数，别拿它反推单测。

### 实机读数（2026-12-05 20:19–20:27，1024 盘面 20 城）

俯瞰机位 `execute in worldbox:sandbox run tp Dev 512.5 900 512.5 0 90` 的重建日志原文：

```
[worldbox] 像素精灵：城网格重建 20 座城（小房子堆 20 座 / 81 个四边形；散房 0 座 / 0 个四边形）｜城#1 半径 40 格 距 832 格 → 投影 29.0 px → 小房子堆（房子下限 75.3 格 → 屏幕 27.3 px）；城#2 半径 40 格 距 839 格 → 投影 28.8 px → 小房子堆（房子下限 75.3 格 → 屏幕 27.1 px）；城#3 半径 40 格 距 842 格 → 投影 28.7 px → 小房子堆（房子下限 75.3 格 → 屏幕 27.0 px）
[worldbox] 像素精灵帧读数 ── 像素精灵：俯瞰段（全画）；四边形 74196（树 74115 / 小房子堆 81 / 散房 0），城 20 座；每帧 CPU 0.047 ms（G58 上限 3 ms），每格 301.7 px，近景剔除 -1 格；重建 26 次
```

中距机位 `tp Dev 200.5 700 200.5 0 90`（正对城 #4 @200,200）：城投影 29~40 px 一档，
每栋房子 24~27 px 挤成一坨；`sprites-pile-40px.png` 里离屏幕中心最近的那块房子色块
bbox 22×22、对角 **31.1 px**（质心离屏幕中心 7.4 px，城心与机位差 0.5 格）。
近景 187~291 格：`散房（房子下限 14.1~24.6 格 → 屏幕 25.3~29.0 px）`，同样吃 24 px 兜底。

**G58 静止复测**：停在俯瞰机位不动，20:27:03 / 20:27:08 / 20:27:13 三条帧读数
`重建 26 次` 完全不变，`每帧 CPU 0.056 / 0.056 / 0.071 ms`（上限 3 ms）。

**截图量化**（PIL，`house.png` 六个主色 tol=8：`(255,232,182)(102,117,127)(159,160,148)(85,172,238)(193,105,79)(169,167,151)`，
故意不含绿屋顶 `(92,145,59)`——和树冠同色会糊成一片；只存盘未回看）：

| 截图 | 命中像素 | 连通块 | 对角 ≥ 16 px 的块 | 最大对角 |
| --- | --- | --- | --- | --- |
| `sprites-overview-1.png`（512.5 900 512.5） | 10269 | 142 | **26** | 54.5 px（bbox 40×34 @ (280,103)） |
| `sprites-overview-2.png`（456.5 260 456.5） | 13979 | 144 | **29** | 略 |
| `sprites-city-1.png`（456.5 96 668.5，俯角 10°） | 820 | 123 | 5 | 略 |
| `sprites-forest-1.png`（600.5 190 400.5） | 4746 | 100 | 12 | 略 |
| `sprites-seam-1.png`（448.5 140 96.5，俯角 3°） | 2190 | 172 | 30 | 略 |
| `sprites-pile-40px.png`（200.5 700 200.5） | 10715 | 150 | 30 | 31.1 px（城中心） |
| `sprites-compare-1.png`（= overview-1 机位，`worldbox sprite off`） | **32** | 25 | **0** | — |

对照那张是强证据：同机位关掉精灵后 16 px 以上的块从 26 个掉到 **0**，说明这些大块全是精灵、不是地形。

> 返工通知里「PIL 量城堡蓝 `(34,102,153)` + 城堡石 `(204,214,221)` 的最大连通块 ≥ 16 px」这条指标
> 已随「不画图标」作废：城堡精灵不再绘制（新图里城堡蓝命中 0 px），改用上面的房子色块口径。

### 收工门禁（2026-12-05 20:28–20:32）

```
$ ./gradlew test --rerun-tasks --console=plain
BUILD SUCCESSFUL in 12s
JUnit 共 197 条，失败 0，错误 0，跳过 0

$ ./gradlew runGameTestServer --console=plain --no-daemon      # size = 512
========= 37 GAME TESTS COMPLETE IN 27.67 s ======================
All 37 required tests passed :)

$ ./gradlew runGameTestServer --console=plain --no-daemon      # size = 1024
========= 37 GAME TESTS COMPLETE IN 55.01 s ======================
All 37 required tests passed :)

$ ./gradlew build --console=plain
BUILD SUCCESSFUL in 805ms
build/libs/worldbox-1.0.0.jar  646432 字节 / 315 entries / META-INF/jarjar 0
```

（37 条 GameTest = 上一轮 36 条 + master 合进来的 1 条。）

## 时间加速门禁（G-TIME-1 ~ G-TIME-5，2026-12-05）

推进口径：每收到一个服务端 tick，速度档往账本里攒同样多的「单位」；攒满
`SandboxSim.TICKS_PER_DAY_AT_1X = 40`（20 TPS × 2 秒）过一天。所以推进跟墙钟无关、掉 TPS 不追帧，
同样 N 个 tick 下 8× 正好是 1× 的 8 倍。

- [x] G-TIME-1: 1×/2×/4×/8× 与暂停 0× 都是合法档，非法档被拒
  CHECK: ./gradlew test --console=plain --tests "com.yumo233.worldbox.sim.SpeedAdvanceTest"
  EXPECT: `speedPeriodMillis` 对 0/1/2/4/8 返回 0/2000/1000/500/250；`setSpeed(3)` 抛 `IllegalArgumentException`
  CWD: .
  实测（2026-12-05）：`SpeedAdvanceTest` 全绿；8× 周期 250 ms，3 档抛异常且速度保持原值。

- [x] G-TIME-2: 同样 tick 数，8× 推进的模拟日正好是 1× 的 8 倍
  CHECK: 同上
  EXPECT: 400 tick 下 1× = 10 天、8× = 80 天；各档 `pollAdvance` 账本等于 `daysForTicks`
  CWD: .
  实测（2026-12-05）：1× 400 tick → **10** 天，8× → **80** 天；2× = 20、4× = 40；
  速度 0 跑 400 tick 仍是 0 天；换档会清掉攒了一半的进度。

- [x] G-TIME-3: `/worldbox time jump` 的 N / Nd / Ny / N天 / N年 解析
  CHECK: ./gradlew test --console=plain --tests "com.yumo233.worldbox.command.TimeJumpTest"
  EXPECT: `1y = 365`、`2年 = 730`、上限 3650；空串 / 0 / 负数 / 小数 / 非数字全部拒绝
  CWD: .
  实测（2026-12-05）：`TimeJumpTest` 全绿（`10y` 吃下、`11y` 报「最多 3650 天」）。

- [x] G-TIME-4: 真发指令：`speed 4` 读回 4、`jump 1d` 日 +1、暂停后 tick 不推进
  CHECK: ./gradlew runGameTestServer --console=plain > build/gametest.log 2>&1
  EXPECT: `TimeControlGameTest.speed_and_jump_commands_work` PASS；`All 38 required tests passed :)`
  CWD: .
  实测（2026-12-05）：`PASS speed_and_jump_commands_work pausedDay=373`；
  `speed 4`/`speed 8` 读回一致，非房主改不动速度；`jump 1d` 当场 +1；
  `jump 1y` 同步推 20 天、余下 345 天由服务端 tick 在 60 tick 内补完；
  暂停后等 40 个真实服务端 tick，模拟日停在 373 不动；全程 `All 38 required tests passed :)`。

- [x] G-TIME-5: 全量构建不回归
  CHECK: ./gradlew build --console=plain && ./gradlew test --console=plain
  EXPECT: 两条都 `BUILD SUCCESSFUL`，单测 0 failed
  CWD: .
  实测（2026-12-05）：`BUILD SUCCESSFUL`；单测全过（含新增 `SpeedAdvanceTest`、`TimeJumpTest`）。

## 对局框架门禁（G80 ~ G91，2026-12-06）

对局状态机、规则、指令、权限、存档的第一批验收。G82 ~ G88、G90、G91 都在
`GameFrameworkGameTest` 里，每个用例独占一个 batch（都会替换模拟核心，不能跟别的用例同批并行）；
G89 是纯 JUnit，G80/G81 是回归门禁。

- [x] G80: 构建通过且既有测试没红
  CHECK: ./gradlew build --console=plain && ./gradlew test --rerun-tasks --console=plain
  EXPECT: 两次都含 `BUILD SUCCESSFUL`，测试 0 failures / 0 errors
  CWD: .
  实测（2026-12-06）：两次 `BUILD SUCCESSFUL`；`build/test-results/test` 合计 **203 tests / 0 failures / 0 errors / 0 skipped**。

- [x] G81: 既有 GameTest 仍全绿
  CHECK: ./gradlew runGameTestServer --console=plain > build/gametest.log 2>&1; grep -a "All .* required tests passed" build/gametest.log
  EXPECT: 含 `All` 且 `required tests passed`
  CWD: .
  实测（2026-12-06）：`All 47 required tests passed :)`（改动前 38 个，新增 9 个 GameTest）。

- [x] G82: 非 op 用 `game start` 被拒
  CHECK: ./gradlew runGameTestServer --console=plain > build/gametest.log 2>&1; grep -a "All .* required tests passed" build/gametest.log
  EXPECT: `GameFrameworkGameTest.g82_non_op_cannot_start_and_god_can` PASS：permissionLevel=0、不带 god 的假玩家返回「只有房主或上帝能用这个」，阶段仍是 `IDLE`
  CWD: .
  实测（2026-12-06）：非 op 回 `只有房主或上帝能用这个`，阶段 `IDLE`；同一假玩家加上 `god` 标签后成功进 `PLACING`、速度 0。

- [x] G83: op 用 `game start` 能进 `PLACING`，且时间被暂停
  CHECK: ./gradlew runGameTestServer --console=plain > build/gametest.log 2>&1; grep -a "All .* required tests passed" build/gametest.log
  EXPECT: `GameFrameworkGameTest.g83_op_start_enters_placing_and_pauses` PASS：`GamePhase.PLACING`；`SandboxSim.speed() == 0`
  CWD: .
  实测（2026-12-06）：`g83_op_start_enters_placing_and_pauses` 过；阶段 `PLACING`，速度 0。

- [x] G84: `PLACING` 下时间确实不推进
  CHECK: ./gradlew runGameTestServer --console=plain > build/gametest.log 2>&1; grep -a "All .* required tests passed" build/gametest.log
  EXPECT: `GameFrameworkGameTest.g84_placing_does_not_advance_time` PASS：跑 100 tick 前后 `sim.day()` 不变
  CWD: .
  实测（2026-12-06）：`g84_placing_does_not_advance_time` 过；100 tick 后仍是第 0 天，速度 0。

- [x] G85: 地图规则开局后被拒，其他规则能改
  CHECK: ./gradlew runGameTestServer --console=plain > build/gametest.log 2>&1; grep -a "All .* required tests passed" build/gametest.log
  EXPECT: `GameFrameworkGameTest.g85_map_rule_locked_but_hot_rules_apply` PASS：`RUNNING` 下 `game rule worldSize 512` 回「地图已锁定，要改就重建世界」且值不变；`marchSpeedBlocksPerDay 8` 成功且规则值与 `sim.marchSpeed()` 都变成 8
  CWD: .
  实测（2026-12-06）：`g85_map_rule_locked_but_hot_rules_apply` 过；另测 `settleMinDistance 64` 让模拟层间距变 64、`globalSpeed 4` 让模拟速度变 4×。

- [x] G86: 规则越界被拒
  CHECK: ./gradlew runGameTestServer --console=plain > build/gametest.log 2>&1; grep -a "All .* required tests passed" build/gametest.log
  EXPECT: `GameFrameworkGameTest.g86_out_of_range_rules_are_rejected` PASS：`worldSize 99999` 回 `128~2048` 提示且值不变；`wildAiPolities 99` 回 `0~8` 提示且值不变
  CWD: .
  实测（2026-12-06）：`g86_out_of_range_rules_are_rejected` 过；两条越界都只回范围提示，旧值保持 1024 / 0。

- [x] G87: 状态持久化
  CHECK: ./gradlew runGameTestServer --console=plain > build/gametest.log 2>&1; grep -a "All .* required tests passed" build/gametest.log
  EXPECT: `GameFrameworkGameTest.g87_state_survives_saved_data_round_trip` PASS：切到 `RUNNING` 并存盘后，用新的 `GameSavedData` 实例读回仍是 `RUNNING`，9 个规则字段全部对得上
  CWD: .
  实测（2026-12-06）：`g87_state_survives_saved_data_round_trip` 过；`GameSavedData.load` 读回阶段 `RUNNING`，规则 `summary()` 与存盘前逐字相同。

- [x] G88: 状态流转正确
  CHECK: ./gradlew runGameTestServer --console=plain > build/gametest.log 2>&1; grep -a "All .* required tests passed" build/gametest.log
  EXPECT: `GameFrameworkGameTest.g88_phase_transitions_are_correct` PASS：`IDLE --start--> PLACING`；`PLACING --next(应被拒)--> PLACING`；`PLACING --end--> ENDED --next--> PLACING`；`IDLE` 下 `end` 被拒
  CWD: .
  实测（2026-12-06）：`g88_phase_transitions_are_correct` 过；每步回执与阶段都对，`next` 后第 0 天、王国清空；`ENDED --start--> PLACING` 也验证通过。

- [x] G89: 野生 AI 默认 0、上帝工具默认关
  CHECK: ./gradlew test --console=plain --tests "com.yumo233.worldbox.game.GameRulesTest"
  EXPECT: `GameRulesTest.wild_ai_and_god_tools_default_off` PASS：`wildAiPolities == 0 && godToolsEnabled == false`
  CWD: .
  实测（2026-12-06）：`GameRulesTest` 全绿；`wild_ai_and_god_tools_default_off` 断言 `wildAiPolities == 0 && godToolsEnabled == false`。

- [x] G90: 只剩一国发一次公告
  CHECK: ./gradlew runGameTestServer --console=plain > build/gametest.log 2>&1; grep -a "All .* required tests passed" build/gametest.log
  EXPECT: `GameFrameworkGameTest.g90_last_survivor_announced_once` PASS：构造 2 个王国后灭掉 1 个，连续触发两次存活检查，`GameService.survivorAnnouncementCount(server) == 1`
  CWD: .
  实测（2026-12-06）：`g90_last_survivor_announced_once` 过；两国时计数 0，灭掉乙国后连查两次计数恰好 1，阶段仍 `RUNNING`、速度仍 1×（不强制停局）。

- [x] G91: 时长上限到点只暂停一次
  CHECK: ./gradlew runGameTestServer --console=plain > build/gametest.log 2>&1; grep -a "All .* required tests passed" build/gametest.log
  EXPECT: `GameFrameworkGameTest.g91_time_limit_pauses_once` PASS：注入假墙钟把 1 分钟推到 61 分钟，连续两次 `GameService.tick` 后模拟暂停、`timeLimitPauseCount == 1`、`timeLimitAnnouncementCount == 1`，阶段仍是 `RUNNING`
  CWD: .
  实测（2026-12-06）：`g91_time_limit_pauses_once` 过；暂停计数 1、公告计数 1，阶段 `RUNNING`（未切 `ENDED`）。

- [x] G60: 像素格统一（俯瞰 pixelScale=4，最小方块边 == 4 设备像素）
  CHECK: 截图 `docs/debug_shots/sprites-overview-1.png`（856×480，art 214×120，pixelScale=4），按 4×4 网格切块统计精灵主色连通块
  EXPECT: 城点块正好 4×4 设备像素；非 4 倍网格对齐的块 0
  CWD: .
  实测（2026-12-06）：城米黄 320 px、20 个连通块全部 16 px = 4×4，非网格对齐 0 块；树绿 59552 px，21 块 16 px（4×4），其余为相邻树点连片（16/32/48/64/…全为 4 的倍数）。

- [x] G61: DOT 档生效
  CHECK: 同上截图，主色命中像素 ÷ 16 与城连通块数比
  EXPECT: 两数相等（每城 1 个 4×4 点）
  CWD: .
  实测（2026-12-06）：320 ÷ 16 = 20.0，正好 20 座城；帧读数「点 9594（树 9574 / 城 20），城 20 座」。

- [x] G62: 点与图标不入调色盘
  CHECK: 精灵层 composite 的 Quantize；截图统计贴图原色与中点混色
  EXPECT: 精灵层 Quantize = 0；点颜色等于贴图主色；中点混色 0 px
  CWD: .
  实测（2026-12-06）：`SandboxPixelRenderer:219` 精灵层 `composite(shader, spriteTarget, artWidth, artHeight, 0.0F)`；overview-1 米黄命中全是 (255,232,182)、树绿 (92,145,59)，`analyze.py` 的 mid_blend_px = 0。

- [x] G63: 森林不空
  CHECK: 截图 `sprites-overview-1.png` / `sprites-forest-1.png`，统计树精灵像素
  EXPECT: 森林里树精灵像素显著 > 0；远档由 DOT 点承接，不再「屏幕 < 2 px 不画」
  CWD: .
  实测（2026-12-06）：overview-1 树绿 59552 px；forest-1（500.5 220 250.5）树绿 22157 px；`sprite.vsh` 只剩按档位的 `MinPixels`（点批 12 px / 图标批 24 艺术 px），远档退化成 1 艺术像素的点。

- [x] G64: 精灵永远摆正
  CHECK: ./gradlew test --tests "com.yumo233.worldbox.client.sprite.*"；截图 `sprites-upright-1.png`（856×480，512.5 342 512.5）
  EXPECT: `SpriteUprightTest` 十条全 PASS（含 yaw=180 basis 与旧世界轴映射逐字段相等）；截图里精灵块边平行屏幕横竖轴，量不出斜边
  CWD: .
  实测（2026-12-06）：`SpriteUprightTest` tests="10" fail="0" 全 PASSED（yaw 0/90/180/270 期望、单位正交、连续旋转、yaw=180 与旧行为逐字段相等、shader 含 `YawCS`）；upright-1 房子色 36 个连通块 bbox 宽高全为 4 的倍数，树色 2296 块里仅 8 块非 4 倍数（被房子盖住的碎片，x≈217–223）。

- [x] G65: 精灵屏幕摆正（任意 yaw）
  CHECK: 机位在 4 个 yaw 各拍一张 `sprites-yaw-0.png` / `sprites-yaw-90.png` / `sprites-yaw-180.png` / `sprites-yaw-270.png`（同机位同俯瞰，仅 `/tp @s x y z yaw` 不同），python `tools/g65_sprites_yaw.py` 量图；树子项另在 `pixel off` 回退路拍 `sprites-tree-yaw-0.png` / `sprites-tree-yaw-90.png`，python `tools/g65_sprites_tree.py` 量图
  EXPECT: 每张图 ≥1 个房子块（房屋结构连通域 + 紧贴其下方的草地绿带，面积 ≥16 艺术像素²）；块内红烟囱 (160,4,30) 质心行在块高上 40%、草地绿 (92,145,59) 质心行在块高 65% 以下；交叉核对「墙直接压在草地上」的像素数 ≥100 且 ≥5×「墙在草下面」的像素数（整图聚合，倒立时两者互换）。四张图全过才算过；树子项：≥1 个单树块时树干棕质心 > 0.5、树冠绿 < 0.5，逐树干簇局部法无 below>above 的簇
  CWD: .
  实测（2026-12-06）：四张 856×480、机位 512.5 342 512.5、pitch 90、仅 yaw 不同 → `G65 PASS`
    yaw 0   ：house_blocks=4 house_ok=4  chimney_top40/grass_bot35 全 True；wall_above=789 wall_below=12
    yaw 90  ：house_blocks=2 house_ok=2  全 True；wall_above=648 wall_below=24
    yaw 180 ：house_blocks=5 house_ok=5  全 True；wall_above=732 wall_below=24
    yaw 270 ：house_blocks=1 house_ok=1  全 True；wall_above=573 wall_below=0
    负对照：返工 3 的旧图 `sprites-upright-1.png`（世界轴钉死、实为倒立）→ house_blocks=0、wall_above=12 / wall_below=432 → `G65 FAIL`，说明判据能抓住反转。
    树的子项（近景直画路径）：
      俯瞰机位里树永远 <12 艺术像素（DOT 档，一个艺术像素一个点），四张 yaw 图 `tree_blocks=0`，量不了朝向。补拍走 `/worldbox pixel off` 的回退路（pixelScale=1、同一条 `sprite.vsh`），机位 600.5 190 400.5、pitch 90，yaw 0 / 90 各拍一张 `sprites-tree-yaw-0.png` / `sprites-tree-yaw-90.png`；`tools/g65_sprites_tree.py` 按 tree.png 原色切块（树冠绿 (92,145,59)/(62,114,29)/(64,116,31)/(86,139,53)、树干棕 (102,33,19)，都不在地形调色盘里），块面积 ≥16 艺术像素、高 ≥6，逐块判树干棕质心行比 > 0.5（下半区）、树冠绿质心 < 0.5（上半区）；密林里相邻树在屏幕上挨得比贴图还近，8 连通块会把 2–4 棵树合成一块，这类「合并块」只判树干质心（每棵都正立时仍 > 0.5），单棵树朝向另用「逐树干簇局部法」核：树干簇正上方 3 行 vs 正下方 3 行的树冠绿像素，above > below 判正立。报每张的 单树块 块数 / 通过数 / 最大偏差 + 逐树干簇 通过数，两张全过才算树子项通过。
      量法自检（合成图）：直立树树干质心行比 0.842 → PASS；同一棵树垂直翻转 0.158 → FAIL，判据抓得住倒置。
      实测读数（2026-12-06 08:43，856×480）→ 树子项 PASS：
        yaw 0 ：逐树干簇 24（above>below=23、below>above=0、tie=1；树冠绿 上 355 px vs 下 109 px，3.26:1）；单树块 4/4 过（树干质心最小 0.800，max_dev=-0.300）；合并块 5/5 树干过（质心最小 0.623，max_dev=-0.123）
        yaw 90：逐树干簇 26（24 / 0 / tie=2；347 vs 80，4.34:1）；单树块 5/5（最小 0.833，max_dev=-0.333）；合并块 4/4（最小 0.711，max_dev=-0.211）
        负对照（同两张图整图垂直翻转）：逐树干簇 above>below 掉到 0、below>above 23/24，树冠绿对调成 上 109/80 vs 下 355/347，单树块 0/4、0/5 → FAIL，判据抓得住整图倒置。
## 外交系统第一批门禁（G92 ~ G99，2026-12-06）

信箱（`DiplomacyMail`）、宣战/求和/联盟/附庸的服务端数据与规则、以及 `/worldbox diplo`
指令的验收。七个用例都在 `DiplomacyGameTest`，每个独占一个 batch（都会重建沙盘维度，
不能跟别的用例同批并行）。G92 ~ G98 共用同一次 `runGameTestServer` 的运行结果，G99 是回归门禁。

- [x] G92: 信箱发信存盘读回一致
  CHECK: ./gradlew runGameTestServer --console=plain > build/gametest.log 2>&1; grep -a "PASS diplo_mailbox_persists" build/gametest.log
  EXPECT: 含 `PASS diplo_mailbox_persists`
  CWD: .
  实测（2026-12-06）：`[worldbox-gametest] PASS diplo_mailbox_persists`；断言 `type/status/createdDay/from/to` 五元组存盘后逐字相同。

- [x] G93: 宣战要有 50 声望
  CHECK: ./gradlew runGameTestServer --console=plain > build/gametest.log 2>&1; grep -a "PASS diplo_war_requires_renown" build/gametest.log
  EXPECT: 含 `PASS diplo_war_requires_renown`
  CWD: .
  实测（2026-12-06）：`[worldbox-gametest] PASS diplo_war_requires_renown`；声望 49 宣战被拒（原因含「声望」），调到 50 成功。

- [x] G94: 宣战有固定 5 天备战倒计时
  CHECK: ./gradlew runGameTestServer --console=plain > build/gametest.log 2>&1; grep -a "PASS diplo_war_prep_countdown" build/gametest.log
  EXPECT: 含 `PASS diplo_war_prep_countdown`
  CWD: .
  实测（2026-12-06）：`[worldbox-gametest] PASS diplo_war_prep_countdown`；宣战后 `TENSION`、第 4 天仍 `TENSION`、第 5 天变 `WAR`，公告计数恰为 1（只发一次）。

- [x] G95: 结盟要 60 声望且联盟随天数升级
  CHECK: ./gradlew runGameTestServer --console=plain > build/gametest.log 2>&1; grep -a "PASS diplo_alliance_renown_and_level" build/gametest.log
  EXPECT: 含 `PASS diplo_alliance_renown_and_level`
  CWD: .
  实测（2026-12-06）：`[worldbox-gametest] PASS diplo_alliance_renown_and_level`；声望 59 拒、60 过，`Alliance.level` 随天数到 1..5，`allianceBonuses()` 在 5 级读出全部五条加成。

- [x] G96: 附庸的收编与跟随之规则
  CHECK: ./gradlew runGameTestServer --console=plain > build/gametest.log 2>&1; grep -a "PASS diplo_vassal_rules" build/gametest.log
  EXPECT: 含 `PASS diplo_vassal_rules`
  CWD: .
  实测（2026-12-06）：`[worldbox-gametest] PASS diplo_vassal_rules`；兵力比不达标拒收编、达标接受后附庸宣战被拒（原因含「附庸」）、宗主宣战后附庸 stance 变 `TENSION`、缴纳日按比例转移、`rootPolityOf(附庸)` 返回宗主。

- [x] G97: 求和停战有冷却
  CHECK: ./gradlew runGameTestServer --console=plain > build/gametest.log 2>&1; grep -a "PASS diplo_peace_cooldown" build/gametest.log
  EXPECT: 含 `PASS diplo_peace_cooldown`
  CWD: .
  实测（2026-12-06）：`[worldbox-gametest] PASS diplo_peace_cooldown`；接受求和后 stance 回 `PEACE`，冷却期内再宣战被拒（原因含「冷却」），过了冷却期可以。

- [x] G98: `/worldbox diplo` 及其子节点都注册了
  CHECK: ./gradlew runGameTestServer --console=plain > build/gametest.log 2>&1; grep -a "PASS diplo_commands_registered" build/gametest.log
  EXPECT: 含 `PASS diplo_commands_registered`，且同一次运行含 `All N required tests passed :)`（N ≥ 45）
  CWD: .
  实测（2026-12-06）：`[worldbox-gametest] PASS diplo_commands_registered`；同一次运行 `All 54 required tests passed :)`（54 ≥ 45）。

- [x] G99: 构建与单测回归
  CHECK: ./gradlew build --console=plain && ./gradlew test --rerun-tasks --console=plain
  EXPECT: 两次都 `BUILD SUCCESSFUL`，单测 0 failures / 0 errors
  CWD: .
  实测（2026-12-06，合并 master 领土显示后复跑）：两次 `BUILD SUCCESSFUL in 10s`；`build/test-results/test` 合计 **271 tests / 0 failures / 0 errors / 0 skipped**（36 个结果文件，本分支合并前 243 + master 领土单测 28）。
  同日复跑细节：`./gradlew test --no-build-cache --rerun-tasks` 271 全绿；`--tests "com.yumo233.worldbox.client.sprite.*"` 3 个文件 29 tests 全绿（G50–G64 的 SpriteUprightTest 10 条在内）；`runGameTestServer` 1024 → `[09:14:52] All 55 required tests passed :)`（63s），512 → `[09:15:55] All 55 required tests passed :)`（42s），两档都 55/55。
## 领土显示门禁（G100 ~ G114，2026-12-06）

> 本单把领土填充 / 边界 / 城市竖直光束全部画进 `SandboxPixelRenderer` 的 art RT（ADR 0012），
> 并按报告 §7 P1-1 加宽加亮边界、按报告结论给远景加竖直光束。M4 那套（`TerritoryClaim` +
> `TerritoryOverlayRenderer`）的几何、采样格、宣称规则一条没动，只是换了个更宽的边界参数和一个
> 新的画法（art RT 优先，老路径降级）。分支 `YuMo-233/territory-display`。

- [x] G100: 构建与全量测试基线不回退
  CHECK: ./gradlew build --console=plain && ./gradlew test --rerun-tasks --console=plain
  EXPECT: 都含 `BUILD SUCCESSFUL`；`build/test-results/test/*.xml` 聚合 0 failures / 0 errors；`./gradlew runGameTestServer` 含 `All 47 required tests passed :)`
  CWD: .
  实测（2026-12-06）：`BUILD SUCCESSFUL in 14s`；聚合 **tests=222 failures=0 errors=0 skipped=0**（工单写的基线 188 是旧数，动手前实测基线 203；本单新增 19 个 = 222）；`[02:32:38] [Server thread/INFO] [minecraft/GameTestServer]: All 47 required tests passed :)`
  第二期复跑（2026-12-06 07:37，返工后）：`BUILD SUCCESSFUL in 10s`；聚合 **tests=228 failures=0 errors=0 skipped=0**（本期新增 6 个 = 228）；`[07:38:55] [Server thread/INFO] [minecraft/GameTestServer]: All 47 required tests passed :)`
- [x] G101: M4 领土测试一条没动
  CHECK: ./gradlew test --rerun-tasks --console=plain --tests "com.yumo233.worldbox.client.ui.TerritoryClaimTest"
  EXPECT: `TerritoryClaimTest` 全绿，采样格 2×2 / 声明格数 / Voronoi 分割判据等原断言一条不改
  CWD: .
  实测（2026-12-06）：该测试文件 `git status` 无改动（未出现在变更清单里）；13 个测试在 222 个总数内全绿。
- [x] G102: 光束几何存在性（三城快照）
  CHECK: ./gradlew test --rerun-tasks --console=plain --tests "com.yumo233.worldbox.client.ui.TerritoryBeamTest"
  EXPECT: 三城投影宽 40 / 96 / 200 px 时只有第一座产生光束四边形且 alpha > 0；=96 px 那座 alpha = 0 且 quad 数 0；三座都 ≥96 px 时 quad 数为 0
  CWD: .
  实测（2026-12-06）：`onlyTheSmallCityEmitsABeam`（1 座 quad，alpha 在 (0, 217]）、`exactlyNinetySixPixelsIsFullyFadedOut`、`allCitiesTooBigMeansNoQuads` 全绿。
- [x] G103: 光束高度与宽度是常量与具名计算
  CHECK: grep -n "BEAM_HEIGHT_BLOCKS\|WIDTH_SCREEN_RATIO\|MIN_WIDTH_PX\|widthPixels" src/main/java/com/yumo233/worldbox/client/ui/TerritoryBeam.java
  EXPECT: 高度为 `BEAM_HEIGHT_BLOCKS = 64`；宽度为 `Math.max(MIN_WIDTH_PX, Math.round(w * WIDTH_SCREEN_RATIO))`，三个具名常量 + 一个具名方法，不是散落魔法数字
  CWD: .
  实测（2026-12-06）：`:29 BEAM_HEIGHT_BLOCKS = 64`、`:31 FADE_OUT_SCREEN_WIDTH = 96.0`、`:33 MIN_WIDTH_PX = 2`、`:35 WIDTH_SCREEN_RATIO = 0.5F`、`:67 widthPixels(...)`，`:133 float top = bottom + BEAM_HEIGHT_BLOCKS;`。
- [x] G104: 正交相机下光束不画、领土照画
  CHECK: ./gradlew test --rerun-tasks --console=plain --tests "com.yumo233.worldbox.client.ui.TerritoryBeamTest"
  EXPECT: 喂正交标志 + 投影参数，断言光束 quad 数 = 0，且同一份 `SimSnapshot` 造出的领土填充 quad 数 > 0
  CWD: .
  实测（2026-12-06）：`orthographicCameraDrawsNoBeamButTerritoryFillStillDraws`（正交 `build(..., true).quadCount() == 0`，同快照 `countFillQuads(fill) > 0`）、`orthographicCameraUsesHalfHeightPerPixel`（正交下 `worldPerScreenPixel == 2 * orthoHalfHeight / H`）全绿。
- [x] G105: 边界加宽加亮但不许纯白
  CHECK: ./gradlew test --rerun-tasks --console=plain --tests "com.yumo233.worldbox.client.ui.TerritoryBorderColorTest"
  EXPECT: `BORDER_WIDTH == 1.4F`、`BORDER_ALPHA == 190`；四种王国色（含白与黑）下边界 `max(r,g,b) < 255` 且 `min(r,g,b) > 0`
  CWD: .
  实测（2026-12-06）：`borderWidthAndAlphaMatchTheWorkOrder`、`borderIsBrightButNeverPureWhite`（断言 `max<255` 且 `min>0`）、`borderIsBrighterThanTheBaseKingdomColor`、`jitterStillWorksOnTheBorder` 全绿。
- [x] G106: 领土只画 art RT 一条路径
  CHECK: grep -n "artPathActive\|drawTerritory\|debugQuads" src/main/java/com/yumo233/worldbox/client/ui/TerritoryOverlayRenderer.java src/main/java/com/yumo233/worldbox/client/pixel/SandboxPixelRenderer.java
  EXPECT: `TerritoryOverlayRenderer` 开头 `if (TerritoryArtLayer.artPathActive()) { release(); return; }` 老路径守门（并注释「两条路径绝不会同时画」），`SandboxPixelRenderer` 里有一处 `drawTerritory(...)` 调用 + 一个方法定义
  CWD: .
  实测（2026-12-06）：`TerritoryOverlayRenderer.java:42-45` 类注释写明「这是老路径」，`:96` 守门 return，`:128 debugQuads()` 只在守门不触发时执行；`SandboxPixelRenderer.java:171 drawTerritory(modelView, event.getProjectionMatrix());`、`:188 private static void drawTerritory(...)`。
- [x] G107: 领土不参与调色盘量化
  CHECK: grep -n "Quantize" src/main/java/com/yumo233/worldbox/client/pixel/TerritoryArtLayer.java src/main/java/com/yumo233/worldbox/client/pixel/SandboxPixelRenderer.java
  EXPECT: `TerritoryArtLayer` 一个 uniform 都不碰（本步只画颜色）；`SandboxPixelRenderer` 的 `Quantize` 仍是远景地形那一份，本单没改过它的值
  CWD: .
  实测（2026-12-06）：`TerritoryArtLayer` 里只有 `public static final float QUANTIZE = 0.0F;` 这个契约常量（注释：本步只往 art RT 里画颜色，一个 uniform 都不碰），全文无 `set(`；`SandboxPixelRenderer.java:198 shader.safeGetUniform("Quantize").set(quantize());` 未被本单改动。
- [x] G108: 城数过多时光束整体关闭（防 OOM）
  CHECK: ./gradlew test --rerun-tasks --console=plain --tests "com.yumo233.worldbox.client.ui.TerritoryBeamTest"
  EXPECT: `disabledByCityCount(64) == false`、`disabledByCityCount(65) == true`，65 城快照产出 quad 数 0（填充照常）
  CWD: .
  实测（2026-12-06）：`moreThanSixtyFourCitiesTurnsBeamsOffEntirely` 全绿；运行期侧 `TerritoryArtLayer.drawBeams` 在降级时只打一次 `[worldbox] 城数 {} 超过 {}，城市光束整体关闭（防 OOM）` 日志，不再每帧上传。
- [x] G109: 指令 `/worldbox ui territory beam on|off`
  CHECK: ./gradlew test --rerun-tasks --console=plain --tests "com.yumo233.worldbox.sim.SettingsBeamTest"
  EXPECT: 默认 `territoryBeam == true`、`beamText() == "on"`；`setTerritoryBeam(false)` 后读回 `"off"`，`flag("beam")` / `setFlag("beam", ...)` 与之一致
  CWD: .
  实测（2026-12-06）：`beamDefaultsToOnAndTextReadsBack`、`beamCanBeTurnedOffAndBackOn` 全绿；`SandboxUiCommands` 里 `beam on|off` 挂在 `territory` 节点下，回执「城市光束：on|off」并打日志，`status()` 多了 `beam=%s`。
- [x] G110: 正交 + 近景混合序列真机 10 张截图
  CHECK: ./gradlew runClient --console=plain（端口 25626 的 mcadb 客户端，见 `docs/reports/item86-territory-display.md` 的截图清单）
  EXPECT: 存 `docs/debug_shots/territory/` 十张图：正交俯瞰 / 正透视近景 / 正透视远景 / 城多 40 座 / 光束淡入边界 / beam off 对照 / 沙盘内 / 沙盘外 / 极端种子 / resize 窗口
  CWD: .
  实测（2026-12-06 第一期）：10 张已存盘，光束开/关对照帧差分 25924 px 集中在竖直列。
  第二期重拍（2026-12-06 07:22–07:36，`docs/debug_shots/territory/`）：`01-ortho-overview-fill.png`（1898×1024，y=300 正交俯瞰 25 城）、`01b-overview-off.png`（同机位 off 对照）、`02-near-perspective-fill.png`（y=92 透视近景）、`03-far-perspective-fill.png`（y=150 / z=760 yaw180 透视远眺）、`04-cities-25-overview.png`（25 城斜俯瞰）、`05-beam-on-far.png` + `05b-beam-on-repeat.png` + `06-beam-off-far.png`（光束对照，y=110 稳定近景段）、`07-in-sandbox-near.png`（沙盘内贴地）、`08-outside-sandbox.png`（沙盘外回望）、`09-edge-overview.png`（棋盘边缘高空）、`10-resize.png`（窗口 1280×720 后，1898×1024）。光束开/关差分 **5407 px (1.32%)**，同状态重复拍摄（on vs on）只有 **360 px (0.088%)**，信噪比 15×，差分集中在 x≈427~433 / 533~536 的竖直列（每列 40~50 px 高）。观感归监工判读，全部只存盘未 Read 回看。

## 领土显示返工（G111 ~ G114，2026-12-06 第二期）

> 监工看过第一期的图：光束合格，但领土填充与边界在俯瞰段完全看不见。本期先取证（同机位三连拍差分），
> 再按三条根因返工：① 画领土用的是 `RenderSystem.getShader()` 残留的着色器（几何没有 `CellHash`，被地形着色器
> 刷成平色）；② 30% 半透明色先混进 art RT 再走调色板量化 ≈ 没画，且 alpha 在透明缓冲里被二次衰减；
> ③ `FILL_MAX_CITIES=32` 把常态 42 城整天降级成 outline。现在领土画进独立 RT，在 `sandbox_post.fsh`
> 量化<b>之后</b>按预乘 alpha 合成。分支仍是 `YuMo-233/territory-display`。

- [x] G111: 同机位三连拍差分取证（领土真的到屏幕，且画面稳定）
  CHECK: 同一机位（`/tp @s 512.5 188 512.5 0 90` + `view force overview` + `pixel on`，云层 192 之下故无云噪声）依次 `/worldbox ui territory mode off|fill|outline|off`，每次等 9 秒后 `mcadb shot`
  EXPECT: 四张存 `docs/debug_shots/territory2/g1-off.png` … `g4-off.png`；首尾两张（同为 off）差分必须 ≈ 0，证明画面稳定；off→fill 与 off→outline 都应有可见差分
  CWD: .
  实测（2026-12-06 07:19，854×480）：`g1-off → g2-fill` **56312 px (13.74%)**、`g2-fill → g3-outline` 54508 px (13.30%)、`g3-outline → g4-off` 3332 px (0.81%)、**`g1-off → g4-off` 闭合 0 px (0.00%)** —— 场景逐像素稳定，三连拍差分可信（此前 3.4%~17% 的「噪声」是云层漂移 + 窗口 resize 造成的，已用 y=188 机位排除）。颜色方向复核：差分 top deltas `(38,-22,-2)`（粉 0xFFFF4FA3 叠亮地）、`(7,16,59)`/`(8,18,61)`（蓝 0xFF6B4AFF）、`(61,1,7)`（红 0xFFC35959），与 `0.30 × (王国色 − 量化基色)` 逐通道吻合。
- [x] G112: 俯瞰段 fill on/off 差分 ≥ 画面 5% 像素
  CHECK: 同一俯瞰机位、同一世界状态，只切 `/worldbox ui territory mode fill|off`，逐对差分
  EXPECT: `docs/debug_shots/territory/01-ortho-overview-fill.png` vs `01b-overview-off.png` 差分 ≥ 5%（阈值 8/通道）；同时断言叠的是「预乘 alpha」公式而不是被量化吞掉
  CWD: .
  实测（2026-12-06 07:36，1898×1024，`/tp @s 512.5 300 512.5 0 90` + `view force overview`，25 城）：差分 **13.72%（266687 px）**；另一机位（854×480，y=188，20 城）13.74%。预乘签名探测 `0.30×(王国色 − 基色)`：蓝 25317 px（tol 26）/ 8077 px（tol 20），红 31397 / 18082 px —— 30% 半透明王国色确实叠在量化之后（`sandbox_post.fsh` 末尾 `territory.rgb + base * (1.0 - territory.a)`）。
- [x] G113: 多城规模仍有填充（`FILL_MAX_CITIES` 重新评估 + 不 OOM 的证据）
  CHECK: 单测 `src/test/java/com/yumo233/worldbox/client/pixel/TerritoryPipelineTest.java`（`fortyTwoCitiesStillFill` / `moreThanSixtyFourCitiesDegrade` / `cellBudgetDegradesToOutline`）+ 真机 `04-cities-25-overview.png`
  EXPECT: 42 城不触发降级（仍走 fill）；>64 城才整体降级；降级另一道闸是采样格预算 `FILL_MAX_CELLS = 64_000`
  CWD: .
  实测（2026-12-06）：`FILL_MAX_CITIES` 由 **32 提到 64**（常态 42 城不再被降级），并新增第二道闸 `FILL_MAX_CELLS = 64_000`（`TerritoryClaim.cityBudgetExceeded / fillBudgetExceeded`，纯 Java 便于单测）；真机 25 城实测 **31217 采样格 / 34138 四边形 / 136552 顶点**，按线性外推 42 城 ≈ 5.2 万采样格 < 6.4 万闸值，仍走 fill；真机内存无异常（JVM 稳定 2.6 GB）。真机构造不出 42 城：建城要求彼此间距 ≥100 格且地形可建，本盘 64 个候选点绝大多数被「离别的城太近 / 水或坡太陡」拒绝，只能到 **25 城**（截图 04），故 42 城一档由单测覆盖。
- [x] G114: 俯瞰段王国边界差分可见（浅色窄带）
  CHECK: 同机位 `/worldbox ui territory mode outline` vs `off` 差分 + 32×18 粗网格密度图
  EXPECT: 差分 > 0 且呈「细窄、成条」分布（不是全屏噪声）；颜色是浅色（各通道相对基色上升）
  CWD: .
  实测（2026-12-06 07:19，854×480，y=188）：`g3-outline` vs `g4-off` = **3332 px (0.81%)**，密度图上是零散的细长条（王国边界线本身只占 1.4 格宽，2~3 条线跨屏即这个量级）；top deltas `(165,146,143)`、`(146,106,134)`、`(89,51,112)` 全是「整体变亮」方向，符合 `BORDER_WIDTH=1.4` / `BORDER_ALPHA=190` / 混白 0.55 的浅色窄带设定，不是纯白细线（`BORDER_CHANNEL_CEIL=250`，单测断言 `max(r,g,b) < 255` 且 `min(r,g,b) > 0`）。

## 领土显示浓度（G115，2026-12-06 第三期）

> 监工看过第二期的图：链路对了（领土确实到屏幕），但俯瞰段 0.30 的王国色浓度不够，整屏认不出哪片属于哪个王国。
> 本期只加浓度：art RT 路径改用新的 `TerritoryClaim.ART_ALPHA = 140`（0.55）填充几何 `artGeometry()`，
> 近景老路径继续用 `ALPHA = 77`（0.30）的 `geometry()`；边界参数、量化口径、精灵层一律不动。
> 分支仍是 `YuMo-233/territory-display`。

- [x] G115: 俯瞰段领土浓度一眼分得出王国，近景保持淡度
  CHECK: 同机位同世界状态只切 `mode off|fill` 各拍一张（`docs/debug_shots/territory2/01b3-overview-off.png` vs `01b2-overview-fill.png`，2825×1480），离线统计：① 画面稳定性（fill/fill 重复拍、off/off 重复拍的 mean|d| 与 share(|Δ|>20)）；② G112 差分占比（阈值 8/通道，≥5%）；③ 指标一：64×64 块 fill 与 off 均值欧氏色差 ≥40，且块内 |Δ|>10 像素占比 ≥0.9 才算「干净的领土内部」；④ 指标二：两个不同王国地块相邻（块心距 ≤120 px 且 off 基色差 ≤25，即同地形）时两王国 fill 平均色差 ≥25；⑤ 领土内部像素不糊成纯白/纯灰；⑥ 近景 `02b-near.png` vs `02b-near-off.png` 的块色差分布仍是淡度。
  EXPECT: ①② 噪声远小于信号、差分 ≥5%；③④ 远过线；⑤ 饱和度不塌、无近白；⑥ 近景与加浓前同量级
  CWD: .
  实测（2026-12-06 08:03–08:11，2825×1480，`/tp @s 512.5 300 512.5 0 90` + `/worldbox view force overview` + `pixel on`，25 城，存档 viewstate / 世界 psprites）：
  - ① 稳定性：fill vs fill-repeat `mean|d|=4.58`、`share>20=2.69%`；off vs off-repeat `4.90`、`2.75%` —— 信号（fill vs off 的 16.74）是噪声的 3.7 倍。
  - ② G112 差分：`mean|d|=16.74`、`share(|Δ|>20)=12.62%`（第二期 13.72%），两者都远超 5% 线；加浓后颜色更均匀、跨量化槽翻转的像素变少，占比略降，但单像素平均色偏从 9.80 升到 16.74。
  - ③ 指标一：最优 64×64 块（y=760 x=2352）fill (121,160,187) vs off (41,70,50) → **183.4**（第二期同机位最佳块 100.1，且该块只有 50% 像素变化，不是干净内部）。满足 share≥0.9 的干净领土内部块数：第二期 **0 / 15397**，第三期 **70**。
  - ④ 指标二：相邻同地形两块（块心距 23~51 px、off 基色差 8.8~20.2）fill 均值色差 **50.0 / 46.8 / 41.1**，全部 ≥25；另一机位（`05b-frontier-fill.png` vs `05c-frontier-off.png`，中心 340/480）为 **61.0 / 54.0 / 52.2**。第二期同严判据下 0 个可用块（领土内部测不出来），弱判据最好相邻异国对只有 26.6（勉强过 25）。
  - ⑤ 领土内部（净内部块并集）：饱和度均值 fill **74.8** vs off 46.6（不塌灰）；近白像素（min>240）占比 fill = off = **0.0000**，糊不成纯白纯灰。
  - ⑥ 近景：`02b-near.png` vs `02b-near-off.png` `mean|d|=9.80`、`share>20=13.23%`，1012 个 64×64 块 median 0.0 / p90 42.9 / p99 71.5 / max 146.7（max 是城市承载板等非地形像素），整体仍是淡染色；`ALPHA = 77` 未动（单测 `TerritoryAlphaTest` 钉死）。
  - 回归：`./gradlew build --console=plain` → `BUILD SUCCESSFUL`；`./gradlew test --rerun-tasks` → 聚合 **tests=231 failures=0 errors=0**（第二期 228 + `TerritoryAlphaTest` 3）；`./gradlew runGameTestServer` → `[08:21:55] ... All 47 required tests passed :)`。
  观感判读归监工。真机图全部只存盘，未 Read 回看。


## 城市名牌可读性门禁（G120 ~ G126，2026-12-06）

牌面放大（148×40、城名 1.5 倍、全文字带阴影）与屏幕空间重叠避让的验收。G120 ~ G122 是构建、
单测、GameTest 回归，G123 是名牌单测点名，G124 是源码自查，G125 是实机截图，G126 是术语表。

- [x] G120: 构建通过且 jar 里带 mixins
  CHECK: ./gradlew build --console=plain; ls -l build/libs/worldbox-1.0.0.jar && unzip -l build/libs/worldbox-1.0.0.jar | grep worldbox.mixins.json
  EXPECT: `BUILD SUCCESSFUL`，`build/libs/worldbox-1.0.0.jar` 存在且在，jar 内含 `worldbox.mixins.json`
  CWD: .
  实测（2026-12-06，合入 master 后）：`BUILD SUCCESSFUL`；jar 737936 字节，内含 `worldbox.mixins.json`。

- [x] G121: 单测全绿
  CHECK: ./gradlew test --rerun-tasks --console=plain; 汇总 build/test-results/test/*.xml
  EXPECT: 0 failures / 0 errors，测试数不低于 master 基线 238 + 5（避让 4 条 + 尺寸 1 条）
  CWD: .
  实测（2026-12-06，合入 master 后）：`BUILD SUCCESSFUL`；32 个 XML 合计
  **tests=243 failures=0 errors=0 skipped=0**（master `62b1e8b` 基线 238，净增 5 条，全在
  `NameplateLayoutTest`；合入前的旧基点 3df7747 上是 tests=215，基点 209 + 6）。

- [x] G122: GameTest 沙盘回归
  CHECK: ./gradlew runGameTestServer --console=plain > build/gametest.log 2>&1; grep -a "All .* required tests passed" build/gametest.log
  EXPECT: 含 `All 55 required tests passed :)`
  CWD: .
  实测（2026-12-06，合入 master 后）：`All 55 required tests passed :)`（`runGameTestServer`，`size = 1024`，从
  `run/config/worldbox-common.toml` 第 19 行读）；另用 `size = 512` 也跑过一遍，
  首跑有一条 `cityplaterefreshstepstayswithinbudget` 因 15ms > 10ms 的墙钟抖动失败，重跑通过，
  说明是机器抖动不是回归；跑完已把 `size` 还原成 1024。

- [x] G123: 名牌单测点名
  CHECK: ./gradlew test --tests '*NameplateLayoutTest*' --console=plain
  EXPECT: 13 条全 PASSED，含 `overlapAvoidanceKeepsSelectedAnchored`、`overlapAvoidanceDropsWhenNoRoom`、
        `overlapAvoidanceStaysInsideScreen`、`overlapAvoidanceMovesOnlyVertically`、`plateIsBigEnoughForReadableName`
  CWD: .
  实测（2026-12-06）：`NameplateLayoutTest` **13 tests / 0 failures / 0 errors / 0 skipped**，
  5 条新增避让/尺寸用例全在列，原 8 条（绘制顺序、滞回、标定、视角缩放、上限）没动过。

- [x] G124: 源码自查：改在渲染层、没动世界坐标
  CHECK: grep -n 常量与调用；看 `avoidOverlaps` 只返回 `Placement(box, offsetY)`，`transform()` 里
        `plate.x() - cameraPos.x()` 仍是世界锚点
  EXPECT: `PLATE_WIDTH_PIXELS = 148`、`PLATE_HEIGHT_PIXELS = 40`、`NAME_TEXT_SCALE = 1.5F`；
        调用方在 `choose()` 之后一次性调 `NameplateLayout.avoidOverlaps(screenBoxes, screenW, screenH)`；
        城名那次 `drawInBatch(..., dropShadow = true)`
  CWD: .
  实测（2026-12-06）：grep 全部命中；`localOffsetY = offset * PLATE_H / box.height()` 只作用在牌面局部 y，
  世界锚点 `plate.x() - cameraPos.x` 原样保留；牌面内部顺序 底色 → 头像 → 图标 → 文字，
  文字带阴影后不写深度（`RenderSystem.depthMask(false)`），三层的靠绘制顺序叠。

- [x] G125: 实机截图五张
  CHECK: 起客户端走 mcgate 排队，拍 `docs/debug_shots/nameplate/{01..05}*.png`，用 python 量差分与连通域
  EXPECT: 01/02 差分 > 0 且三块牌 bbox 宽高比 ≈ 148:40；05 三块牌 4 倍放大能读出城名
  CWD: .
  实测（2026-12-06，08:22~08:34 独占 visual-1，854×480）：逐阶段色带探针 + 01/02 差分都证明渲染链路正常
  （`GL错误=0 绑定FBO=1 主FBO=1`、六条色带全在、01↔02 差分 27568 像素、三块连通域 185×51/51/52、
  宽高比 3.63 ≈ 148:40），牌内城名亮像素行高 15~17 屏幕像素。
  拿到 5 张：01 三城名牌开、02 同机位名牌关（差分 27568 像素、三块 185×51/51/52、宽高比 3.63 ≈ 148:40、
  城名亮像素行高 15~17）、03 27 块牌挤一屏（日志「移动 7 块，丢弃 16 块」，屏幕上限 120 块落 11 块）、
  04 城边近景**透视**（日志 `投影 PERSPECTIVE weight=0.00 halfHeight=38.95 pitch=45.0`，
  `模式 PERSPECTIVE，牌子 3 块 → 候选 1 块 → 本帧画 1 块`，牌子实测 186×52、放大 1.26×1.30），
  05 裁切放大已生成（3 块牌各外扩 8px、4 倍最近邻、纵向拼接）。
  04 的补拍结论：`view force` 是客户端命令树，必须用 `mcadb call client.command` 发；
  用 `mc.runCommand`（服务端派发器）会报 `Incorrect argument for command`，状态机一次都收不到，
  这一点已写进 item 报告的第三节。
  04 的透视版本后来补拍成功（08:58）：`view force` 必须走客户端命令通道，改用 `mcadb call client.command` 后
  `模式 PERSPECTIVE`、牌子 186×52；04c/04d 关/开对照差分 5957 像素。

- [x] G126: 术语表一句话
  CHECK: grep -n "城市名牌" CONTEXT.md
  EXPECT: CONTEXT.md「城市名牌」条里写明：同屏挤在一起时按「选中 > 人口/兵力 > 距离」排优先级，只能上下错开，
        错不开就整块不画；城名比人口/兵力数字大一档，带阴影
  CWD: .
  实测（2026-12-06）：CONTEXT.md「城市名牌」条已改为上述表述（行为 + 尺寸 + 阴影都写进去了）。

## 合并 master 复跑（2026-12-06，YuMo/pixel-sprites 合 62b1e8b）

> 本单只消化冲突 + 复跑门禁，不改两边的功能。冲突两处：`SandboxPixelRenderer` 的
> `drawTerritory`/`ensureTerritoryTarget`（master 侧新增，与我们的精灵层合成共存）与 `reset()` 里的
> 缓冲释放（spriteArt / territory / transparentLayer 三个都放）；`GATES.md` 是两边都往清单里追加章节。
>
> **合成上的一处判断**：`sandbox_post.fsh` 最后一行是 `territory.rgb + base * (1 - territory.a)`，
> 地形那一遍合成会叠领土；如果精灵层那一遍也绑同一份领土缓冲，房子/树就会被再叠一次王国色，
> 贴图原色（红烟囱 (160,4,30)、树干棕 (102,33,19)）被破坏，G65 的量法直接失效。所以 `composite`
> 拆成两个重载，精灵层那一遍绑一张惰性创建的全透明 1×1 缓冲
> （`transparentColorTexture()`），采样到 (0,0,0,0) 时 shader 退化成恒等输出。`reset()` 一并释放。
  实测（2026-12-06）：两次 `BUILD SUCCESSFUL`；`build/test-results/test` 合计 **204 tests / 0 failures / 0 errors / 0 skipped**。

---

## 对局框架第二批门禁（G120 ~ G129，2026-12-06）

- [x] G120: 构建与单测回归
  CHECK: ./gradlew build --console=plain && ./gradlew test --rerun-tasks --console=plain
  EXPECT: 两处都 BUILD SUCCESSFUL，单测 0 failures / 0 errors（基线 210 tests，只许加）
  CWD: .
  实测（2026-12-06）：两次 `BUILD SUCCESSFUL`；`build/test-results/test` 合计 **212 tests / 0 failures / 0 errors / 0 skipped**（基线 210 + PlacementChannels 2 条）。

- [x] G121: 全量 GameTest 回归
  CHECK: ./gradlew runGameTestServer --console=plain > .tmp-run/gametest.log 2>&1; grep -aE "All [0-9]+ required tests passed" .tmp-run/gametest.log; grep -ac "failed at" .tmp-run/gametest.log
  EXPECT: `All 63 required tests passed :)`（基线 55 + 本批 8），无 FAILED，跑完能出总结行
  CWD: .
  实测（2026-12-06 09:21）：`All 63 required tests passed :)`（基线 55 + 本批 8），`failed at` 计数 0，`Running test batch` 37 批、`BUILD SUCCESSFUL in 1m 8s`、退出码 0；本轮修掉了 C2ME 关旧层的三处坑（丢弃式关层、每局换新存档目录、清 `SandboxChunkManager` 悬空层引用），见报告「遗留风险」第 6 条。

- [x] G122: game_start_enters_placing_and_teleports
  CHECK: ./gradlew runGameTestServer --console=plain > .tmp-run/gametest.log 2>&1; grep -a "PASS game_start_enters_placing_and_teleports" .tmp-run/gametest.log
  EXPECT: 含 `PASS game_start_enters_placing_and_teleports`
  CWD: .
  实测（2026-12-06）：两个假玩家在线，`game start` 后阶段 PLACING、两人 `dimension()==worldbox:sandbox`、y > 100、模拟速度 0、两人被送去俯瞰位。（全量日志有 `[worldbox-gametest] PASS game_start_enters_placing_and_teleports`，2026-12-06 09:20–09:21，`failed at` 0）

- [x] G123: game_place_two_players_starts_running
  CHECK: grep -a "PASS game_place_two_players_starts_running" .tmp-run/gametest.log
  EXPECT: 含该 PASS
  CWD: .
  实测（2026-12-06）：两人各领一个合法点 → 阶段自动 RUNNING、速度=globalSpeed、两人名下各有王国+城、王国数恰 2。（全量日志有 `[worldbox-gametest] PASS game_place_two_players_starts_running`，2026-12-06 09:20–09:21，`failed at` 0）

- [x] G124: game_place_rejects_bad_spot
  CHECK: grep -a "PASS game_place_rejects_bad_spot" .tmp-run/gametest.log
  EXPECT: 含该 PASS
  CWD: .
  实测（2026-12-06）：已有城上重投、水面/陡坡点都被拒，提示非空，阶段仍 PLACING，`placedCount` 仍为 1。（全量日志有 `[worldbox-gametest] PASS game_place_rejects_bad_spot`，2026-12-06 09:20–09:21，`failed at` 0）

- [x] G125: game_next_rebuilds_and_back_to_placing
  CHECK: grep -a "PASS game_next_rebuilds_and_back_to_placing" .tmp-run/gametest.log
  EXPECT: 含该 PASS
  CWD: .
  实测（2026-12-06）：`end`→`next` 后阶段 PLACING、`day==0`、王国清零、`roundSeed` 变化、规则写回同一种子、高度图 64 采样有差异；收尾按世界种子重建沙盘。（全量日志有 `[worldbox-gametest] PASS game_next_rebuilds_and_back_to_placing`，2026-12-06 09:20–09:21，`failed at` 0）

- [x] G126: game_next_rejects_while_running
  CHECK: grep -a "PASS game_next_rejects_while_running" .tmp-run/gametest.log
  EXPECT: 含该 PASS
  CWD: .
  实测（2026-12-06）：RUNNING 中 `next` 失败，文案含「只有已结束的对局才能开下一局」。（全量日志有 `[worldbox-gametest] PASS game_next_rejects_while_running`，2026-12-06 09:20–09:21，`failed at` 0）

- [x] G127: game_wild_ai_spawns_per_rule
  CHECK: grep -a "PASS game_wild_ai_spawns_per_rule" .tmp-run/gametest.log
  EXPECT: 含该 PASS
  CWD: .
  实测（2026-12-06）：`wildAiPolities=2` 开跑后多两个无 UUID 的野生王国；=0 时一个都不多。（全量日志有 `[worldbox-gametest] PASS game_wild_ai_spawns_per_rule`，2026-12-06 09:20–09:21，`failed at` 0）

- [x] G128: game_place_command_and_click_payload
  CHECK: grep -a "PASS game_place_command_and_click_payload" .tmp-run/gametest.log && ./gradlew test --tests com.yumo233.worldbox.game.PlacementChannelsTest --console=plain
  EXPECT: 两条都过；`status` 含「已选 1/2」与「种子」
  CWD: .
  实测（2026-12-06）：以真玩家身份跑 `/worldbox game place x z` 后 `placedCount==1`、`status` 含「已选 1/2」「种子」；点击包经 `GameService.placeFromClient` → `GameService.placePlayer` 同一入口；`PlacementChannelsTest` 2 条单测过。（全量日志有 `[worldbox-gametest] PASS game_place_command_and_click_payload`，2026-12-06 09:20–09:21，`failed at` 0）

- [x] G129: game_start_requires_op_or_god
  CHECK: grep -a "PASS game_start_requires_op_or_god" .tmp-run/gametest.log
  EXPECT: 含该 PASS
  CWD: .
  实测（2026-12-06）：非 op、无 `god` 标签的真玩家执行 `game start` 被拒，阶段仍 IDLE。（全量日志有 `[worldbox-gametest] PASS game_start_requires_op_or_god`，2026-12-06 09:20–09:21，`failed at` 0）

---


---

## 联盟等级加成进战斗门禁（G130 ~ G139，2026-12-06）

外交第二批：外交第一批算出来的联盟 3/4/5 级加成，本批真正乘进 `SandboxSim.resolveBattle`。
1 级兵力上限 / 2 级塔上限本模拟没有对应物，明确 N/A。全部数值门禁用固定 seed `20261206`、
day 1、守城 `(100,100)`、攻城 `(20,20)`、人口 `1000`、兵力 `100`，同 seed 同天同格 jitter 可复现。

- [x] G130: 构建与单测回归
  CHECK: ./gradlew build --console=plain && ./gradlew test --rerun-tasks --console=plain
  EXPECT: 两次都 BUILD SUCCESSFUL；解析 build/test-results/test/*.xml，failures=0 / errors=0
  CWD: .
  实测（2026-12-06）：`BUILD SUCCESSFUL in 9s`；聚合 **tests=284 failures=0 errors=0 skipped=0**（38 个 XML；基线 278 + 本批 `AllianceBonusCombatTest` 6 条）。

- [x] G131: 全量 GameTest 回归
  CHECK: ./gradlew runGameTestServer --console=plain > build/gametest.log 2>&1; grep -a "All .* required tests passed" build/gametest.log; grep -ac "failed at" build/gametest.log
  EXPECT: 含 `All N required tests passed :)` 且 N ≥ 63；`failed at` 计数 0
  CWD: .
  实测（2026-12-06 14:20）：`All 70 required tests passed :)`（基线 63 + 本批 7），`failed at` 0，`BUILD SUCCESSFUL in 51s`，退出码 0；本批 7 条 PASS 全在。

- [x] G132: alliance_armor_bonus_applied_to_defense
  CHECK: grep -a "PASS alliance_armor_bonus_applied_to_defense" build/gametest.log
  EXPECT: 同 seed / 同天 / 同格，守方联盟 3 级比无联盟守方损失严格更少
  CWD: .
  实测（2026-12-06）：无联盟 `defenderLosses=18`，守方 3 级 `defenderLosses=16`，严格更少；单测与 GameTest 同名用例都 PASS。

- [x] G133: alliance_damage_bonus_applied_to_attack
  CHECK: grep -a "PASS alliance_damage_bonus_applied_to_attack" build/gametest.log
  EXPECT: 攻方联盟 4 级比无联盟守方损失严格更多
  CWD: .
  实测（2026-12-06）：无联盟 `defenderLosses=18`，攻方 4 级 `defenderLosses=19`，严格更多；单测与 GameTest 同名用例都 PASS。

- [x] G134: alliance_bonus_absent_matches_baseline
  CHECK: grep -a "PASS alliance_bonus_absent_matches_baseline" build/gametest.log
  EXPECT: 双方无联盟时 Battle 的 attackerLosses / defenderLosses / cityCaptured 与改动前完全一致，固定 seed 钉期望值
  CWD: .
  实测（2026-12-06）：`attackerLosses=100`、`defenderLosses=18`、`cityCaptured=false`；`AllianceBonuses.NONE.attackMultiplier()==1.0`、`defenseMultiplier()==1.0`（精确相等）；单测与 GameTest 都 PASS，既有测试断言未改。

- [x] G135: alliance_unit_level_bonus_scales_both_sides
  CHECK: grep -a "PASS alliance_unit_level_bonus_scales_both_sides" build/gametest.log
  EXPECT: 5 级时攻守两侧都乘上 `ALLIANCE_UNIT_LEVEL_STRENGTH_BONUS`，常量被改就红
  CWD: .
  实测（2026-12-06）：断言常量 `==0.10`；`five.attackMultiplier()/four.attackMultiplier()==1.10`、`five.defenseMultiplier()/three.defenseMultiplier()==1.10`（误差<1e-12）；实战守方 5 级守损 15<18、攻方 5 级守损 20>18。

- [x] G136: alliance_bonus_uses_members_own_level
  CHECK: grep -a "PASS alliance_bonus_uses_members_own_level" build/gametest.log
  EXPECT: A 在 1 级联盟、B 在 4 级联盟，同一场仗里各按自己等级生效，不是同一等级套两边
  CWD: .
  实测（2026-12-06）：守方 1 级 + 攻方 4 级 `defenderLosses=19`，与「仅攻方 4 级」完全一致；两边同 4 级 `=18`（1.1 攻 × 1.1 守互相抵消），与 19 不同，证明没有拿同一个等级套两边。

- [x] G137: alliance_bonus_without_alliance_is_none
  CHECK: grep -a "PASS alliance_bonus_without_alliance_is_none" build/gametest.log
  EXPECT: 不在联盟里的王国 `allianceOf` 返回 null → `NONE`，战斗断言无 NPE
  CWD: .
  实测（2026-12-06）：两边 `allianceOf(...)==null`；双方无联盟、仅攻方有联盟两条路径都跑过，无 NPE；单测与 GameTest 都 PASS。

- [x] G138: sim 包不 import net.minecraft
  CHECK: grep -rn "import net.minecraft" src/main/java/com/yumo233/worldbox/sim/SimRules.java src/main/java/com/yumo233/worldbox/sim/AllianceBonuses.java src/main/java/com/yumo233/worldbox/sim/SandboxSim.java src/test/java/com/yumo233/worldbox/sim/AllianceBonusCombatTest.java
  EXPECT: 无命中（退出码 1）
  CWD: .
  实测（2026-12-06）：本批新增/修改文件 0 命中。**基线例外**：对整个 `src/main/java/com/yumo233/worldbox/sim/` 跑同一条 grep 有 4 条命中，全在 `SimHost.java:21-22` 与 `SimSyncService.java:17-18`；这两个类是外交第一批就存在的 Minecraft 桥接层（服务器生命周期/存档、发包），不是本批新增也不在本批范围，未改动。

- [x] G139: 改动范围
  CHECK: git status --short && git diff --stat
  EXPECT: 只含 `sim/`、`src/test/java/com/yumo233/worldbox/sim/`、`src/main/java/com/yumo233/worldbox/gametest/`、`GATES.md`、`docs/reports/`
  CWD: .
  实测（2026-12-06）：改动为 `sim/SimRules.java`、`sim/AllianceBonuses.java`、`sim/SandboxSim.java`、`src/test/java/com/yumo233/worldbox/sim/AllianceBonusCombatTest.java`（新增）、`gametest/AllianceBonusCombatGameTest.java`（新增）、`GATES.md`、`docs/reports/alliance-bonus-combat.md`；未碰 `client/`、`view/`、`far/`、`sandbox/`、`game/`。

---


## GameTest 用例隔离（G140，2026-12-06）

> 来历：`far_mesh_height_matches_terrain` 在 512 档时红时绿，红的那格恒是 `(112,176)`：
> `高度图 70，维度里最高固体方块上方是 66（差 4）`。旧记录把它归给并发抢世界（`GATES.md:1305` 附近），
> 串行复跑确实绿了，但真正的原因是用例之间的顺序依赖：`city_build_only_touches_sandbox` 在 512 档把城心
> 建在 `(128,128)`（`cityOffset = max(32, size/4) = 128`），`(112,176)` 落在它的地坪里；建城用例铺完不还原，
> 复原是 `city_clear_restores_original_blocks` 干的。batch 内顺序每次不同，建城用例排前 → 对拍用例踩雷。
>
> 改动：`gametest/CityBuildGameTest.java` 的 `city_build_only_touches_sandbox` 用 `try/finally` 自己收尾——
> `CityBuilder.clearAll(server)` 把账本里的方块逐格写回建城前，`sim.restoreState(simBefore)` 把模拟退回建城前
> （只清方块不行：城还挂在 `SandboxSim` 里，建造器会在两次用例之间的空闲 tick 把城重新铺回来）。
> 断言一行未改，没改读侧已有的 `clearAll` 兜底。

- [x] G140: 建城用例自收尾，与对拍用例的顺序无关
  CHECK: grep -a "收尾：账本里的" build/gametest.log && grep -a "PASS far_mesh_height_matches_terrain" build/gametest.log
  EXPECT: 每条 `city_build_only_touches_sandbox` 之后都有收尾日志；无论它在 defaultBatch 里排前还是排后，
          `far_mesh_height_matches_terrain` 都 PASS
  CWD: .
  实测（2026-12-06，分支 `YuMo-233/gametest-isolation` @ `fa1933a`）：
  512 档连跑 10 轮（9 轮完整、1 轮中断）。9 轮完整里 `far_mesh_height_matches_terrain` 全绿，
  其中 run5（`city_build` 第 1 个、`far_mesh` 第 26 个）与 run10（`city_build` 第 2 个、`far_mesh` 第 23 个）
  是建城用例排前的反序样本。收尾日志恒为
  `收尾：账本里的 5 座城已还原成建城前方块，模拟退回建城前（城 4 座）`。
  对照：`b0fe9ee` 原样（`FarMeshGameTest` 还没有读侧 `clearAll`）同参数下，建城用例排前 → 对拍用例报
  `格子 (112,176) 高度图 70，维度里最高固体方块上方是 66（差 4）`；排后 → 全绿；加上本补丁后**反序**也全绿。
  详见 `docs/reports/gametest-isolation.md`。

- [ ] G141: 512 档 `game_place` 三条既有红（与本单无关，未处理）
  CHECK: grep -a "failed at" build/gametest-logs/runN.log
  EXPECT: 把本补丁 stash 掉、`fa1933a` 原样跑 512 档，失败集合与本分支一致
  CWD: .
  实测（2026-12-06）：`game_place_rejects_bad_spot`、`game_place_two_players_starts_running`、
  `game_place_command_and_click_payload` 三条在 512 档恒红，未打补丁的基线同样这三条红，本单不碰；
  1024 档（默认尺寸）全绿，`All 70 required tests passed`。
  行末 `- [ ]` 是有意留的：这三条还没人认领，认领了再勾。

- [ ] G142: 云端 512 段在 `g88` 之后挂死（既有，与本单无关，未处理）
  CHECK: gh run view <id> --log | grep -a "Running test batch 'g88:0'" 之后是否还有输出
  EXPECT: 现在没有：`对局结束 → 拆沙盘 → C2ME 存储线程停` 之后进程静默到被取消
  CWD: .
  实测（2026-12-06）：本分支 workflow_dispatch 两次（run `47627514522` 静默 50 分钟、
  `47632282823` 静默 36 分钟）、`YuMo/sandbox-controls` 一次（run `47624557467`，07:50:07 → 08:30:13）
  都停在 `GameFrameworkGameTest.g88_phase_transitions_are_correct` 拆沙盘之后，1024 段因此都没跑到。
  本地 Windows 同代码 10 轮 512 未复现。三次同一位置，属于这一代基线在 Linux runner + 512 档的稳定挂死。

## 城市名牌正交修复（G120 ~ G126 复跑，2026-12-06，分支 YuMo/nameplate-ortho）

> 协调者复验发现：真正交投影（ProjectionMorph weight=1.00）下名牌一块不显示但日志报「画了」；
> 正交下 screenBox 用透视投影投四角不可信。根因是两把刀叠加（雾把整块牌混成雾色 +
> 像素风合成把整屏深度写成 0.5 挡住远处的牌），已分别用关雾与显式 disableDepthTest 修掉；
> 屏幕框改用正交公式 orthoProject。详见 docs/reports/item91-nameplate.md 第四节。

- [x] G120: 构建通过且 jar 里带 mixins
  CHECK: ./gradlew build --console=plain; ls -l build/libs/worldbox-1.0.0.jar && unzip -l build/libs/worldbox-1.0.0.jar | grep worldbox.mixins.json
  EXPECT: BUILD SUCCESSFUL，jar 内含 worldbox.mixins.json
  CWD: .
  实测（2026-12-06，nameplate-ortho）：BUILD SUCCESSFUL in 1s；jar 791522 字节，含 worldbox.mixins.json。

- [x] G121: 单测全绿
  CHECK: ./gradlew test --rerun-tasks --console=plain 并汇总 build/test-results/test/*.xml
  EXPECT: failures=0 errors=0 skipped=0
  CWD: .
  实测：36 个 XML，tests=278 failures=0 errors=0 skipped=0。

- [x] G122: GameTest 沙盘回归
  CHECK: run/config/worldbox-common.toml 的 size 分别设 512 与 1024，各跑 ./gradlew runGameTestServer --console=plain
  EXPECT: 两档都出现 "All 55 required tests passed :)"
  CWD: .
  实测：512 档 All 55 required tests passed（BUILD SUCCESSFUL in 45s）；
  1024 档 All 55 required tests passed（BUILD SUCCESSFUL in 1m 7s）。跑完已把 size 还原为 1024。

- [x] G123: 名牌单测点名
  CHECK: ./gradlew test --tests com.yumo233.worldbox.client.ui.NameplateLayoutTest --rerun-tasks
  EXPECT: 15 条全 PASSED（含新增 orthoPlateAtScreenEdgeIsNotDropped、orthoPlateBoxSizeStaysReasonable）
  CWD: .
  实测：15 tests failures=0 errors=0。

- [x] G124: 源码自查
  CHECK: grep PLATE_WIDTH_PIXELS / PLATE_HEIGHT_PIXELS / NAME_TEXT_SCALE src/main/java/com/yumo233/worldbox/client/ui/NameplateLayout.java;
         grep avoidOverlaps src/main/java/com/yumo233/worldbox/client/ui/NameplateRenderer.java;
         grep orthoProject / boxTouchesScreen 两个文件
  EXPECT: 148×40、1.5F、避让已接入渲染层、正交投影与屏幕判定同源
  CWD: .
  实测：NameplateLayout.java:42/43/46 为 148/40/1.5F；NameplateRenderer.java:319 调 avoidOverlaps；
        NameplateLayout.java:190/206 与 NameplateRenderer.java:281/749 是正交投影与屏幕判定。

- [x] G125: 实机截图五张（真正交）
  CHECK: mcgate acquire --holder nameplate-ortho --kind visual；客户端 y=900 下 /worldbox view info 或日志确认
         「投影 ORTHO weight=1.00」并等 ≥1s 后拍 01/02/03，透视近景拍 04，05 由 01/02 差分 bbox 外扩 8px 裁 4×
  EXPECT: 01/02 差分出三块约 185×50 的牌；03 多城日志报移动/丢弃数；04 透视模式一块牌
  CWD: .
  实测（16:36 那一窗口）：01/02 差分 27461 像素，三块 185×51/51/50；
  03 日志「模式 ORTHO，牌子 26 块 → 候选 26 块 → 本帧画 11 块…移动 7 块，丢弃 15 块」；
  04 日志「模式 PERSPECTIVE，牌子 3 块 → 候选 1 块 → 本帧画 1 块」；05 已生成（2012×1872）。
  拍完即 mcgate release --holder nameplate-ortho，槽位已释放。

- [x] G126: 术语表一句话
  CHECK: grep 城市名牌 CONTEXT.md
  EXPECT: 行为 + 尺寸 + 阴影表述仍在
  CWD: .
  实测：CONTEXT.md「城市名牌」条保持既有表述，本分支未改动。

## 城策三选一门禁（G140 ~ G149，2026-12-06）

### 一句话

每座城挂一个城策（征兵 `muster` / 扩张 `expand` / 守城 `defend`），互斥三选一；默认 `expand` 且三个系数全是 1.0，既有 70 条 GameTest 一条断言都没改。系数表：

| 城策 | 驻军 | 粮耗 | 人口 | 自动分城 | 自动出兵 | 城防 |
|---|---|---|---|---|---|---|
| `muster` 征兵 | ×1.5 | ×1.10 | ×0.90 | 冷却 ×2（40 天） | 照常 | ×1.0 |
| `expand` 扩张 | ×1.0 | ×1.0 | ×1.0 | 照常（20 天） | 照常 | ×1.0 |
| `defend` 守城 | ×1.2 | ×0.95 | ×0.95 | 关闭 | 跳过 | ×1.15 |

- [x] G140: 全量单测
  CHECK: ./gradlew build --console=plain && ./gradlew test --rerun-tasks --console=plain
  EXPECT: 两次 BUILD SUCCESSFUL；聚合 build/test-results/test/*.xml 的 failures=0 / errors=0
  CWD: .
  实测（2026-12-06 17:10–17:11）：`BUILD SUCCESSFUL in 10s`（build）、`BUILD SUCCESSFUL in 14s`（test --rerun-tasks）；聚合 **tests=302 skipped=0 failures=0 errors=0**（39 个 XML；基线 284 + 本批 `CityPolicyTest` 18 条）。

- [x] G141: 全量 GameTest 回归
  CHECK: ./gradlew runGameTestServer --console=plain > build/gametest.log 2>&1; grep -a "All .* required tests passed" build/gametest.log; grep -ac "failed at" build/gametest.log
  EXPECT: 含 `All N required tests passed :)` 且 N ≥ 70；`failed at` 计数 0
  CWD: .
  实测（2026-12-06 17:18，拿 headless 锁跑的，日志留在 `build/gametest.log`）：`All 75 required tests passed :)`（基线 70 + 本批 5），`failed at` 计数 0，`75 GAME TESTS COMPLETE IN 48.26 s`，`BUILD SUCCESSFUL in 1m 12s`，退出码 0；本批 5 条 PASS 全在。同日 17:13 另跑过一次，同样 75 条全过（`45.97 s` / `1m 5s`）。

- [x] G142: 基线不动
  CHECK: git status --short（既有 gametest 与 test 文件一条都不许出现在改动里）
  EXPECT: 默认城策是 `expand`，既有 70 条 GameTest 一条不改就全绿
  CWD: .
  实测（2026-12-06）：`CityPolicy.DEFAULT == EXPAND`；`git status --short` 里 `src/main/java/com/yumo233/worldbox/gametest/` 只多出新增的 `CityPolicyGameTest.java`，其余 16 个 GameTest 文件与全部既有单测文件均无改动；75 = 70 既有 + 5 新增，零断言返工。

- [x] G143: city_policy_muster_raises_garrison
  CHECK: grep -a "PASS city_policy_muster_raises_garrison" build/gametest.log
  EXPECT: 同人口下 `muster` 城驻军数 > `expand` 城，比例符合系数（±1）
  CWD: .
  实测（2026-12-06）：100 人城 `expand=10` / `muster=15` / `defend=12`；`|15 - 10×1.5| = 0 ≤ 1`；过一天 tick 重算后仍是 15 > 10，城策没被抹掉。单测 `muster_raises_garrison_and_defend_also_lifts_it_a_bit` 同结论。

- [x] G144: city_policy_defend_blocks_auto_attack
  CHECK: grep -a "PASS city_policy_defend_blocks_auto_attack" build/gametest.log
  EXPECT: `defend` 城在 WAR 中不会被 `updateAiArmies` 选为出兵源
  CWD: .
  实测（2026-12-06）：同一局面（300 人城 36 兵、与邻国 WAR、跑 3 天）`defend` 派出 **0** 支、`expand` 派出 **1** 支（对照）。玩家显式 `orderAttack` 不受影响（只关了 AI 的选源循环）。

- [x] G145: city_policy_expand_keeps_baseline
  CHECK: grep -a "PASS city_policy_expand_keeps_baseline" build/gametest.log
  EXPECT: `expand` 城与改造前逐位一致（既有测试兜住，不新写大回归）
  CWD: .
  实测（2026-12-06）：四个系数全 `== 1.0`（精确相等）；`expandCooldownDays(EXPAND) == EXPAND_COOLDOWN_DAYS`；人口 0..500 全区间 `garrisonForPopulation(pop, EXPAND) == garrisonForPopulation(pop)` 逐位相等；新建城默认 `EXPAND`。

- [x] G146: city_policy_survives_save_load
  CHECK: grep -a "PASS city_policy_survives_save_load" build/gametest.log
  EXPECT: 改政策后 `SimControl.currentState()` → `restoreState()` 政策原样；v2 存档恢复时每城都是 `expand`
  CWD: .
  实测（2026-12-06）：`DATA_VERSION=3`，存出去 `policyId()=="muster"`，encode→decode→restoreState 后政策仍是 `MUSTER`、驻军仍是 18（120 人 → 12 × 1.5）；把 `dataVersion` 改成 2 再 encode（城块不写政策词）后 decode 成功、`policyId()=="expand"`、restore 后全城 `EXPAND`，且老档里的驻军数字原样保留（14），过一天 tick 重算回 12；v1 仍按 `UnsupportedVersionException` 拒绝。

- [x] G147: city_policy_command_roundtrip
  CHECK: grep -a "PASS city_policy_command_roundtrip" build/gametest.log
  EXPECT: 指令改政策后再读回来是新的，权限不足被拒
  CWD: .
  实测（2026-12-06）：`/worldbox city policy <城号> muster` 回「城 #N「甲城」城策改成 征兵（兵 10 → 15）」，读回 `MUSTER`、驻军立即 15；再改 `expand` 读回 `EXPAND`；`999` 回「没有 999 号城」；`xyz` 回「城策只认 muster / expand / defend，收到「xyz」」且城策不变；非 op（permission 0）走 `CityPolicyCommands.apply` 回「只有裁判能动这个世界」且城策不变；`city.describe()` 尾巴带「策扩张」。

- [x] G148: sim 包不 import net.minecraft
  CHECK: grep -rn "import net.minecraft" src/main/java/com/yumo233/worldbox/sim/CityPolicy.java src/main/java/com/yumo233/worldbox/sim/City.java src/main/java/com/yumo233/worldbox/sim/SimRules.java src/main/java/com/yumo233/worldbox/sim/SandboxSim.java src/main/java/com/yumo233/worldbox/sim/SimControl.java src/main/java/com/yumo233/worldbox/net/SimStateRecord.java
  EXPECT: 无命中（退出码 1）
  CWD: .
  实测（2026-12-06）：退出码 1，0 命中。本批新增的 `sim/CityPolicy.java` 是纯枚举，一处 Minecraft 引用都没有。

- [x] G149: 改动范围
  CHECK: git diff --stat <基线>..HEAD（基线 `1d0a977`）
  EXPECT: 只含 `sim/`、`command/`、`net/SimStateRecord.java`、`src/test/`、`src/main/java/com/yumo233/worldbox/gametest/`、`GATES.md`、报告文件
  CWD: .
  实测（2026-12-06）：`sim/CityPolicy.java`（新增）、`sim/City.java`、`sim/SimRules.java`、`sim/SandboxSim.java`、`sim/SimControl.java`、`net/SimStateRecord.java`、`command/CityPolicyCommands.java`（新增）、`command/WorldBoxCommands.java`、`gametest/CityPolicyGameTest.java`（新增）、`src/test/java/com/yumo233/worldbox/sim/CityPolicyTest.java`（新增）、`GATES.md`、`docs/reports/city-policy.md`；未碰 `client/`、`sandbox/`、`game/`、`god/`、`view/`、`far/`、`diplomacy/`。

---

## 「能玩」第一批（item 97 / 98 / 99）：事件日志 + 信息面板 + 战争结束条件

- [x] G150: 全量构建
  CHECK: ./gradlew build --console=plain
  EXPECT: BUILD SUCCESSFUL
  CWD: .
  实测（2026-12-06）：`BUILD SUCCESSFUL in 13s`。

- [x] G151: 全量单测回归（≥ 284）
  CHECK: ./gradlew test --rerun-tasks --console=plain; 聚合 build/test-results/test/*.xml
  EXPECT: BUILD SUCCESSFUL；tests ≥ 284，failures=0 / errors=0
  CWD: .
  实测（2026-12-06）：`BUILD SUCCESSFUL in 22s`；41 个 XML 聚合 **tests=291 failures=0 errors=0 skipped=0**（master 基线 284 + 本批 7：EventLogCapacityTest 4、EventLogDeterminismTest 2、WarBaselineUnchangedTest 1）。

- [x] G152: 全量 GameTest 回归（≥ 70）
  CHECK: ./gradlew runGameTestServer --console=plain > build/gametest.log 2>&1; grep -a "All .* required tests passed" build/gametest.log; grep -ac "failed at" build/gametest.log
  EXPECT: 含 `All N required tests passed :)` 且 N ≥ 70；`failed at` 计数 0
  CWD: .
  实测（2026-12-06）：`All 75 required tests passed :)`（master 基线 70 + 本批 5），`failed at` 0，退出码 0。

- [x] G153: 事件确定性
  CHECK: ./gradlew test --tests "com.yumo233.worldbox.sim.EventLogDeterminismTest"
  EXPECT: 同 seed 跑 200 天两次，事件序列逐条相同；不同 seed 可以不同
  CWD: .
  实测（2026-12-06）：`sameSeedSameEventSequence`、`differentSeedCanDiffer` 均 PASS（trace 用 `SimEvent.stableKey() + "|" + kind.name()` 逐条比对）。

- [x] G154: 事件日志容量
  CHECK: ./gradlew test --tests "com.yumo233.worldbox.sim.EventLogCapacityTest"
  EXPECT: 加 500 条后只剩 200 条且顺序正确
  CWD: .
  实测（2026-12-06）：4 条用例 PASS —— 加 500 条后 size=200、首条 day=300、尾条 day=499、严格 +1 递增；`recent` 边界；`clear` 不清 `addedCount`；被挤掉的旧事件不再回来。

- [x] G155: event_log_records_war_and_capture
  CHECK: grep -a "PASS event_log_records_war_and_capture" build/gametest.log
  EXPECT: 触发一次宣战 + 攻城，日志里能找到 WAR_DECLARED 与 CITY_CAPTURED
  CWD: .
  实测（2026-12-06）：PASS；`CITY_CAPTURED.polityId=1`（攻方）、`otherPolityId=2`（守方）。

- [x] G156: war_truce_blocks_redeclare
  CHECK: grep -a "PASS war_truce_blocks_redeclare" build/gametest.log
  EXPECT: 攻城后双方进入 TRUCE，期间再宣战被拒
  CWD: .
  实测（2026-12-06）：PASS；`stance=TRUCE`、`isInTruce=true`、`canDeclareWar=false`、`orderAttack` 抛含「停战」、外交层 `declareWar` 失败且 message 含「停战」。

- [x] G157: war_truce_expires_to_peace
  CHECK: grep -a "PASS war_truce_expires_to_peace" build/gametest.log
  EXPECT: 跳 10 天后回 PEACE 且可再宣战
  CWD: .
  实测（2026-12-06）：PASS；`truceUntilDay = day + 10`，到期日当天仍 TRUCE，次日 `PEACE`，再宣战成功进 `WAR`。

- [x] G158: polity_destroyed_removes_entity_and_alliance
  CHECK: grep -a "PASS polity_destroyed_removes_entity_and_alliance" build/gametest.log
  EXPECT: 把某政体最后一座城占掉，政体消失、联盟里没有它、无 NPE
  CWD: .
  实测（2026-12-06）：PASS；`polity(victim)==null`、`cities/armies` 无残留、`allianceOf(victim)==null`、联盟整个消失、`snapshot()` 不 NPE、日志有 `POLITY_DESTROYED`。

- [x] G159: polity_destroyed_keeps_id_monotonic
  CHECK: grep -a "PASS polity_destroyed_keeps_id_monotonic" build/gametest.log
  EXPECT: 灭国后 nextPolityId / nextCityId 不回退
  CWD: .
  实测（2026-12-06）：PASS；两个计数器均 ≥ 灭国前且 > 被灭 id，新国/新城拿到更大的号。

- [x] G160: 无战争基线不变
  CHECK: ./gradlew test --tests "com.yumo233.worldbox.sim.WarBaselineUnchangedTest"
  EXPECT: 不打仗的世界跑 200 天，人口/城数与改动前基线一致（基线数字写死）
  CWD: .
  实测（2026-12-06）：PASS；seed=20261206、全陆地形、城距 100，200 天后 4 城 / 2 政体 / 0 军 / 0 战斗；赤 2 城 91 兵、蓝 2 城 92 兵；四城 pop/food/troops/hap/tech/tier/walls 与改动前逐项一致（575/17250/57/100/913/3/2 等），且无 WAR_DECLARED / WAR_ENDED / CITY_CAPTURED / POLITY_DESTROYED。

- [x] G161: 新 sim 文件不 import net.minecraft
  CHECK: grep -rn "import net.minecraft" src/main/java/com/yumo233/worldbox/sim/EventLog.java src/main/java/com/yumo233/worldbox/sim/SimEvent.java src/main/java/com/yumo233/worldbox/sim/SimEventKind.java
  EXPECT: 无命中（退出码 1）
  CWD: .
  实测（2026-12-06）：0 命中。

- [x] G162: 截图证据（只存盘，不 Read 回看）
  CHECK: ls docs/debug_shots/playability/01-eventlog.png docs/debug_shots/playability/02-select-city.png docs/debug_shots/playability/03-select-army.png docs/debug_shots/playability/04-deselect.png
  EXPECT: 四张真客户端截图：有事件的事件日志面板、选中一座城、选中一支军队、取消选中（旧面板恢复）
  CWD: .
  实测（2026-12-06，全部重拍）：四张真机截图落盘，`docs/debug_shots/` 被 .gitignore 第 57 行忽略，只存盘不入库。客户端 `mcadb -s Dev`（aiscaffold 25690）、世界 `p2`（seed 3600154337992885270，normal 地形 / creative / 玩家 `Dev`），`/execute as Dev at Dev run worldbox enter` 进沙盘后 `/worldbox setup three` → `/worldbox setup go` → `/worldbox sim tick 60`（day=60、19 城、19 条事件），再 `/worldbox speed 0` 冻结，`doDaylightCycle=false` + `time set noon` + `weather clear` + `doWeatherCycle=false` 固定光照，`tp Dev 416 150 272 0 90` 俯视 1 号城。
  - `01-eventlog.png` 787566 字节：无选中、`log on`，左侧中部事件日志面板在场（19 条事件）。
  - `02-select-city.png` 788155 字节：`/worldbox ui select 'city:1'` 选中黄沙集9（国1 白鹭联盟），右上信息面板显示城市数值。
  - `03-select-army.png` 788511 字节：`/worldbox sim attack 1 2` 出兵军#1（国1 家#1 @416,272 兵力 21 目标#2 行军中），`/worldbox ui select 'army:1'` 后截图。
  - `04-deselect.png` 788161 字节：`/worldbox ui select none` + `/worldbox log off`（取消选中、旧左上选中框恢复、日志关闭；同时充当 G164 的「关日志」参考图）。
  - 四张两两像素差（thr>20 计数，854×480）：01vs02=20858、01vs03=23497、01vs04=23451、02vs03=10671、02vs04=44309、03vs04=46946 —— 每张都是不同状态，不再是「两张几乎一样」。
  - 面板确实加载：客户端日志 `[AUI Open] ... path=worldbox/hud/panel.html ... stage=READY_PAINT ... status=ready resourceFailures=0`；`/worldbox ui status` 回读 `panel=on log=on`。人眼复核由主人做（按纪律会话里不 Read 图片）。
  - 收工：`mcadb.cmd stop` 停客户端（PID 4680），视觉槽已到期并被 `vision-mmproj` 占用，未续；GameTest 用 headless 槽。

- [x] G163: 选中态只有一套面板（旧左上选中框让位，新右上信息面板在场）
  CHECK: python tools/g163_panel_diff.py docs/debug_shots/playability/02-select-city.png docs/debug_shots/playability/04-deselect.png
  EXPECT: 输出 `G163 PASS`；差分集中在左上旧面板区与右上新面板区；选中态左上旧面板底色比例 <= 0.05、右上新面板 > 0.3；取消选中后左上恢复 >= 0.15、右上 < 0.05
  CWD: .
  实测（2026-12-06）：
  - 02 vs 04：`size=854x480 diff: changed=44309 bbox=(4, 24, 849, 282)`，`panel-dark ratio: select_left=0.005 select_right=0.553 deselect_left=0.249 deselect_right=0.000`，7 条 ok 全过 → `G163 PASS`。
  - 03 vs 04：`changed=46946 bbox=(4, 24, 849, 320)`，`select_left=0.005 select_right=0.423 deselect_left=0.249 deselect_right=0.000`，7 条 ok 全过 → `G163 PASS`。
  - 工具参数：`LEFT_BOX=(4,30,220,150)`（旧 AuiHud `#panel` 左上角）、`RIGHT_BOX=(700,24,854,140)`（新 `SelectionPanel` 右上角）、`DIFF_THRESHOLD=20`；「底色比例」= 区域内暗色像素（面板底）占该区面积比。

- [x] G164: 事件日志面板挪到左侧中部（不压聊天栏、不出屏）
  CHECK: python tools/g164_log_layout.py docs/debug_shots/playability/01-eventlog.png docs/debug_shots/playability/04-deselect.png
  EXPECT: 输出 `G164 PASS`；开/关日志的差分在左半屏（x1 < w/3）、宽 >= 150px、高 >= 80px、不出屏、顶边不低于 25% 高度、底边不压聊天栏
  CWD: .
  实测（2026-12-06）：`size=854x480 changed=23451`，`log panel bbox=(4, 157, 192, 282)`，宽 189px、高 126px；`x1=192 < 285`、`y0=157 >= 120`、`y1=282 <= 298`（聊天栏首行实测 y≈296/480），7 条 ok 全过 → `G164 PASS`。
  - 参考图：`.tmp-gate-logoff.png`（= 04 原图）、`.tmp-gate-paneloff.png`（选中 + `ui panel off`）、`.tmp-gate-hudoff.png`（`ui hud off`），均为同机位真机截图，未入库。

- [x] G165: build + 单测全绿
  CHECK: ./gradlew cleanTest test && ./gradlew build
  EXPECT: 两条都 exit=0（BUILD SUCCESSFUL），测试 failures=0
  CWD: .
  实测（2026-12-06）：`cleanTest test` exit=0，汇总 `build/test-results/test/*.xml` 共 42 个文件 → tests=317 failures=0 errors=0 skipped=0；`build` exit=0、BUILD SUCCESSFUL。基线核对：`git diff --stat master...HEAD -- src/test` 为空，即分支相对 master 没动测试，317 = 311（HEAD a591743 实测基线）+ 6（本次新增胶囊/矩形单测）；工单里写的 309 是更早读数。
  取证：`tools/g167_gates_run.sh`，日志 `docs/debug_shots/nameplate-shape/gates-run.log`（headless 槽 holder=nameplate-shape-gates，跑完已 release）。

- [x] G166: runGameTestServer 全过
  CHECK: ./gradlew runGameTestServer
  EXPECT: exit=0，日志有 `All 80 required tests passed`
  CWD: .
  实测（2026-12-06）：exit=0，`========= 80 GAME TESTS COMPLETE IN 1.082 min =====`、`All 80 required tests passed :)`、`BUILD SUCCESSFUL in 1m 30s`。

- [x] G167: 像素判形状（军牌=胶囊、城牌=矩形、文字没被裁）
  CHECK: python tools/g167_plate_shape.py docs/debug_shots/nameplate-shape/01-city-and-army-perspective.png --off docs/debug_shots/nameplate-shape/01-city-and-army-perspective-labels-off.png --json
  EXPECT: 退出码 0；恰好 1 块 CAPSULE + 至少 1 块 RECTANGLE，无 AMBIGUOUS，每块文字区亮像素 > 0
  CWD: .
  判据（`tools/g167_plate_shape.py`）：同一机位拍「名牌开 / 名牌关」两张（`/worldbox ui labels off`），掩膜 = 任一通道 |开-关| > 12；8 邻域连通块、面积 ≥ 400；认牌条件 w∈[100,420]、h∈[28,130]、宽高比∈[2.0,6.0]（滤掉右侧 AUI 面板等大块）。主判据 `top_ratio` = 首条真实行宽 / 最大行宽（跳过 <0.2×最大宽的抗锯齿假首行）：≤ 0.85 → CAPSULE，≥ 0.98 → RECTANGLE；辅判据顶角覆盖率（patch 边长 max(3, round(min(w,h)×0.10))、内缩 1px）：矩形 1.00、胶囊 0.00。文字区 = 牌框内缩 3px 后 x∈[+0.14w,+0.80w]、y∈[+0.10h,+0.58h]，三通道全 ≥ 200 的像素数，须 > 0。
  实测（2026-12-06，退出码 0）：透视机位（749,100,697）yaw135 pitch8 —— 城牌 bbox (102,203)-(327,248) 226×46、top_ratio=1.000、顶角(1.0,1.0)、文字 324 px；军牌 bbox (514,206)-(760,248) 247×43、top_ratio=0.757（首行宽 187 / 最大 247）、顶角(0.0,0.0)、文字 287 px。正交机位（650,400,598）—— 军牌 bbox (368,121)-(569,175) 202×55、top_ratio=0.802（162/202）、顶角(0.0,0.0)、文字 129 px；5 块城牌全部 185×50、top_ratio=1.000、顶角(1.0,1.0)。
  尺寸佐证：正交图里城 185×50 px = 148×40×1.25、军 202×55 px = 162×44×1.25，与改动后的版面像素尺寸逐项吻合（宽比 202/185=1.092 ≈ 162/148=1.095，高比 55/50=1.10 = 44/40）。
  透明度更正：透视两张图里军牌高度读 43 px 是差分掩膜吃掉了底部弱对比行（牌身 75% 不透明叠深色地面），不是牌变矮；高度以正交读数和像素尺寸公式为准。

- [x] G168: 透视 / 正交各一张截图落盘（只存盘，不 Read 回看）
  CHECK: ls -la docs/debug_shots/nameplate-shape/
  EXPECT: 01 透视同屏城+军、02 正交同屏城+军、03 军队选中、04 城市选中，各一张 854×480 PNG
  CWD: .
  实测（2026-12-06）：四张全部落盘（`docs/debug_shots/` 被 .gitignore 第 57 行忽略，只存盘不入库），另留两张 `*-labels-off.png` 作 G167 对照底图。
  - `01-city-and-army-perspective.png`：`client.createWorld shape seed 20261206` → `/worldbox setup three 20261206`（银杉堡4#1 480,768 / 白泉港5#2 1000,24 / 金沙城6#3 24,24）→ `/worldbox sim attack 1 2` + `sim tick 40` 推到第 60 天（18 城、军#1 在 720,82,528）；相机 tp `749 100 697 135 8` → 日志 `模式 PERSPECTIVE`。
  - `02-city-and-army-ortho.png`：同世界，相机 tp `650 400 598` 再补一次 pitch 89（OVERVIEW 阶段相机锁会把 pitch 钉成 90，所以要两次 tp）→ 日志 `模式 ORTHO`、`[worldbox] 投影过渡 weight=0.944 m33=0.9443`，牌面尺寸与纯正交一致。
  - `03-army-selected.png`：`/worldbox ui select "army:1"`（引号不能省，否则 mc.runCommand 报 command timed out）→ 金圈 2.2px + 内圈 0.8px。
  - `04-city-selected.png`：`/worldbox ui select "city:16"`，矩形牌的金圈未变。
  - 取证前置：`/gamerule doDaylightCycle false`、`doWeatherCycle false`、`/time set 6000`、`/weather clear`、`/gamemode spectator Dev`（不冻结时昼夜推进会整屏差分）。分辨率 854×480、FOV 默认（窗口截图另为 1782×966）。人眼复核由主人做（按纪律会话里不 Read 图片）。

---

---

## 512 档对局选点与 CI 失败码门禁（G107-1 ~ G107-2，2026-12-06）

Item 107：512 档三条选点用例按真实维度地形取点；CI 的 GameTest 步骤不许再被 `tee` 吞掉失败码。
（编号带连字符，和既有领土门禁的 `G107` 区分。）

- [x] G107-1: 512 / 1024 两档对局选点 GameTest 全绿
  CHECK: 把 `run/config/worldbox-common.toml` 第 19 行 `size` 依次改成 `512`、`1024`，各跑
         `./gradlew runGameTestServer --console=plain > build/gametest-<size>.log 2>&1`；
         再 `grep -a "PASS game_place_" build/gametest-<size>.log`
  EXPECT: 两档都含 `All 70 required tests passed :)` 与 `70 GAME TESTS COMPLETE`；512 档必须含
          `PASS game_place_rejects_bad_spot`、`PASS game_place_two_players_starts_running`、
          `PASS game_place_command_and_click_payload`
  CWD: .
  实测（2026-12-06）：512 → `All 70 required tests passed :)`（25.71 s），三条给定用例全 PASS；
  1024 → `All 70 required tests passed :)`（47.75 s），三条同样 PASS。512 档实际落点
  `@128,136`、`@384,384`，被拒点 `@4,4`（「不可建立：水里」）；1024 档落点 `@256,256`、`@768,768`。
  跑完已把 `size` 还原成 `1024`。

- [x] G107-2: CI 的 GameTest 步骤不再吞 gradle 失败码
  CHECK: `grep -n "set -o pipefail" .github/workflows/build.yml`；再本地模拟
         `bash -c 'set -o pipefail; false | tee /dev/null'; echo $?`
  EXPECT: workflow 的 512 与 1024 两个 GameTest 步骤各有一行 `set -o pipefail`（共 2 处），
          模拟命令输出 `1`；`tee` 仍照常写日志
  CWD: .
  实测（2026-12-06）：两处都在（`build.yml` 的 `GameTest sandbox.size=512` / `=1024` 步骤），
  模拟命令退出码 `1`；改动前同一模拟退出码为 `0`。反例 run 47626508452 就是 gradle 非零、
  步骤仍绿。其它 job 与命令风格未动。

## 居民名册门禁（G200-1 ~ G200-8，2026-12-06）

Item 110（分期 A1）：模拟里真的有了一群人——每座城一份名册，居民有编号/名字/职业/出生日；
人口是名册长度，`city.population` 降成缓存。存档升 v4，v3 老档读进来补齐名册。画面零变化
（渲染、走动、寻路、逐个体战斗留给 A2/A3）。跑 GameTest 前先拿了 `mcgate.cmd acquire
--holder residents-a1 --kind headless --hold 120`（`ACQUIRED slot=headless-1`），跑完已 `release`
（`RELEASED slot=headless-1 holder=residents-a1`）。

- [x] G200-1: 全量构建通过
  CHECK: `./gradlew build --console=plain`
  EXPECT: `BUILD SUCCESSFUL`，编译 + 检查全过
  CWD: .
  实测（2026-12-06）：`BUILD SUCCESSFUL in 1s`，`7 actionable tasks: 1 executed, 6 up-to-date`
  （紧接 G200-2 后跑，任务复用上一次结果；改动前首次构建为 `BUILD SUCCESSFUL in 11s`）。日志 `build/g200-1-build.log`。

- [x] G200-2: 单测全量重跑全绿
  CHECK: `./gradlew test --no-build-cache --rerun-tasks --console=plain`（不用 `cleanTest test`）
  EXPECT: `BUILD SUCCESSFUL`，`build/test-results/test/TEST-*.xml` 全 PASSED、0 FAILED
  CWD: .
  实测（2026-12-06）：`BUILD SUCCESSFUL in 15s`；319 个用例、319 PASSED、0 FAILED
  （含新增 `ResidentLedgerTest` 8 条）。日志 `build/g200-2-test.log`。

- [x] G200-3: 名册账本单测 ≥ 6 条
  CHECK: `./gradlew test --tests com.yumo233.worldbox.sim.ResidentLedgerTest --console=plain`
  EXPECT: 名字确定性、名字差异率、出生加人、饥荒减人、tick 后人口 == 名册长度、存盘往返（含
          `nextResidentId` 不撞）都有用例，且全 PASSED
  CWD: .
  实测（2026-12-06）：8 条全 PASSED——`name_is_deterministic_for_same_arguments`、
  `names_are_at_least_90_percent_distinct_across_city_and_serial`、
  `founding_a_city_spawns_one_resident_per_population`、
  `famine_removes_residents_and_never_reuses_ids`、
  `every_tick_keeps_population_equal_to_roster_size`、`save_round_trip_keeps_roster_and_next_id`、
  `v3_stream_is_read_and_roster_is_backfilled`、`residents_of_is_a_copy`。

- [x] G200-4: v3 字节流能读并补齐名册
  CHECK: `ResidentLedgerTest.v3_stream_is_read_and_roster_is_backfilled`
  EXPECT: 构造一份 v3 数据（正常跑出 v4 状态 → 把 `dataVersion` 改成 3 再 `encode()`，编码器按
          版本号跳过居民块，产出无居民块的 v3 流）→ `decode()` 后 `residents` 为空 →
          `restoreState` 后每城名册长度 == `CityRecord.population`、名字 ==
          `ResidentNames.name(seed, cityId, i)`、生日 == `max(0, day - (i % 20))`、
          `nextResidentId` == 总人数 + 1；再 tick 10 天不变量仍成立
  CWD: .
  实测（2026-12-06）：该用例 PASSED（8 条里的第 7 条），补齐后连续 tick 10 天每城
  `population == residentsOf(cityId).size()` 全成立。

- [x] G200-5: GameTest 1024 档全过
  CHECK: `./gradlew runGameTestServer --console=plain`（`run/config/worldbox-common.toml` 第 19 行
         `size = 1024`）
  EXPECT: `All N required tests passed :)`，无 FAIL
  CWD: .
  实测（2026-12-06）：`========= 81 GAME TESTS COMPLETE IN 1.189 min ======================` +
  `All 81 required tests passed :)`，含新增 `g200_resident_command_readings`。日志 `build/gametest-1024.log`。
  （G107 当时写的 70 是当时的用例总数，本期新增 GameTest 后为 81。）

- [x] G200-6: GameTest 512 档全过并还原配置
  CHECK: 把第 19 行 `size` 改成 `512`，跑同一条命令；跑完再改回 `1024`
  EXPECT: `All 81 required tests passed :)`；`grep -n "size" run/config/worldbox-common.toml` 第 19 行为 `1024`
  CWD: .
  实测（2026-12-06）：`========= 81 GAME TESTS COMPLETE IN 38.58 s ======================` +
  `All 81 required tests passed :)`。日志 `build/gametest-512.log`。跑完已还原，第 19 行复核为 `size = 1024`。

- [x] G200-7: 命令读数对账（总数 == 各城人口之和，tick 后仍相等）
  CHECK: 服务端里依次跑 `/worldbox sim residents`、`/worldbox sim city list`、`/worldbox sim tick 10`、
         再跑前两条；读数以 `ResidentCommandsGameTest` 抄进服务端日志的形式留存
  EXPECT: 每城人口之和 == 居民总数（tick 前、tick 10 天后各一次）；单城头部「人口N · 居民N人」
          与名册一致；前 10 行 `#id 名字 生于第N天` 与名册逐条一致
  CWD: .
  实测（2026-12-06，1024 档，服务端真实输出）：
          `[g200] sim residents: 第0天 · 居民60人 · 城3座 · 平均每城20.0人 · 最大编号#60`
          `[g200] sim city list: #1 云起城 国1 @512,512 人口20 ...`
          `[g200] sim city list: #2 黄沙堡2 国2 @612,512 人口20 ...`
          `[g200] sim city list: #3 苍岭港3 国3 @612,612 人口20 ...`
          tick 前 `20+20+20 = 60` == 总人数 60；`sim tick 10` 后
          `[g200] sim residents (after tick 10): 第10天 · 居民90人 · 城3座 · 平均每城30.0人 · 最大编号#90`，
          各城 `人口30`，`30+30+30 = 90` == 总人数 90。512 档读数相同（60 → 90）。
          完整输出见 `docs/reports/item110-residents-a1.md` §6。

- [x] G200-8: 不存在的城回一行中文拒绝、不抛异常
  CHECK: `/worldbox sim residents 9999`
  EXPECT: 恰好一行 `没有城 #9999，用 /worldbox sim city list 看现有城`，不抛异常
  CWD: .
  实测（2026-12-06）：`[g200] sim residents 9999: 没有城 #9999，用 /worldbox sim city list 看现有城`，
  恰好一行（用例断言行数与文案）。

---

## 文档归位门禁（G165 ~ G178，2026-12-06）

三仓（世界盒子、yumoai、mc-ai-scaffold）的报告统一搬进 `docs/reports/`、统一命名；本组门禁三仓各跑一遍，只按仓库前缀换编号。实测机位：win32 / Git Bash，三仓检出分别是 `C:/Users/Administrator/orca/workspaces/小游戏mod/porcupinefish`、`D:/app/yumoai-docs-tidy`、`D:/app/mc-ai-scaffold-docs-tidy`（后两个是 `git worktree add -b docs-tidy` 的临时检出，主检出没动）。

- [x] G165: 三仓都在 docs-tidy 分支、工作树干净、有提交
  CHECK: `for r in <三仓路径>; do git -C "$r" branch --show-current; git -C "$r" status --porcelain; git -C "$r" log -1 --oneline; done`
  EXPECT: 三行分支全是 `docs-tidy`；`status --porcelain` 全空；每仓最后一条提交就是本次文档归位
  CWD: .
  实测（2026-12-06）：worldbox → `docs-tidy` / 空 / `64418fc 接调试提醒`；yumoai → `docs-tidy` / 空 / `aa19172 文档归位`；scaffold → `docs-tidy` / 空 / `a7b2d57 文档归位`。

- [x] G166: 三仓根目录只剩允许的 md
  CHECK: `for r in <三仓路径>; do git -C "$r" ls-tree --name-only HEAD | grep -E '^[^/]+\.md$'; done`
  EXPECT: worldbox `CONTEXT.md GATES.md README.md CLAUDE.md`；yumoai `CONTEXT.md GATES.md README.md`；scaffold `GATES.md README.md`；三仓都不能再有 `REPORT*`
  CWD: .
  实测（2026-12-06）：worldbox `CLAUDE.md CONTEXT.md GATES.md README.md`；yumoai `CONTEXT.md GATES.md README.md`；scaffold `GATES.md README.md`。

- [x] G167: 报告都在新路径上、命名不再带 REPORT/worldbox- 前缀
  CHECK: 按各仓映射表逐条 `test -f <新路径>`；再 `ls docs/reports | grep -E '^(REPORT|worldbox-)'`；再 `find docs/reports -name '*report*'`
  EXPECT: 映射表每条都 OK；前缀检查无输出；`find` 无文件命中
  CWD: .
  实测（2026-12-06）：映射表逐条 `OK` —— worldbox 34 条、yumoai 15 条、scaffold 12 条（含原地不动的 `item64-ortho-camera.md` / `vision-mmproj.md` 等）。前缀检查三仓均「(无 REPORT/worldbox- 前缀)」。`find docs/reports -name '*report*'` 只回显目录自身 `docs/reports`（目录名里带 reports），没有任何文件命中。

- [x] G168: 全仓没有断链引用
  CHECK: 扫 `.md` / `.java` 里形如 `specs/*.md`、`docs/reports/*.md`、`docs/adr/*.md` 的相对路径与 `X:/…` 绝对路径，逐个 `test -e`
  EXPECT: 断链数不比改动前多；改动引入的 0 条
  CWD: .
  实测（2026-12-06）：worldbox `refs=75 broken=10`（master 基线 `refs=53 broken=10`，同样 10 条；多出的引用来自本单新增的 `docs/reports/docs-tidy.md` 清单，指向的都是新路径、全部存在）；yumoai `refs=12 broken=2`（main 基线 `refs=5 broken=2`，同样 2 条）；scaffold `refs=8 broken=1`（唯一一条是 `GATES.md:533` 那条 yumoai 侧 item57 报告的绝对路径，yumoai 主检出还停在 main 旧布局，合入 docs-tidy 后即通）。既有 10 条 = 5 份从未入库的工单（`specs/` 下 `dev-perf-sentinel`、`specs/` 下 `worldbox-m3b-look`、`specs/` 下 `aiscaffold-client-v1`、`specs/` 下 `worldbox-nameplate-readability`、`specs/` 下 `worldbox-sim-api`，工单在 `C:/Users/Administrator/.orca/bots/bot/specs/`）+ 5 份只存在于其它分支的报告（`item64-sandbox-controls`、`item104-war-visuals`、`item110-residents-a1`、`item114-sandbox-controls-v2`、`item115-transition-fade`（都在 `docs/reports/` 下，只是主干没有））。yumoai 的 2 条同理：`specs/` 下 `yumoai-node-failover`、`yumoai-ci-e2e-llama` 两份，主干的 `specs/` 里本来就没有。

- [x] G169: ADR 编号不重号
  CHECK: `ls docs/adr | cut -c1-4 | sort | uniq -d`；再 `grep -rn "0008-population-capacity\|0011-war-ignition"` 三仓
  EXPECT: 前一条无输出；后一条 0 命中（GATES.md 里这条规则自身、以及 `docs/reports/docs-tidy.md` 的改名清单会命中这两个串，那是记录不是旧引用，实测时用 `grep -vE 'GATES\.md:|docs/reports/docs-tidy\.md:'` 排掉）
  CWD: .
  实测（2026-12-06）：三仓重复项均空；排掉那两处记录后三仓 0 命中（两份 ADR 已顺延到 0019 / 0020，`docs/adr` 现为 0001–0020 连号）。

- [x] G170: 代码注释里的报告路径同步
  CHECK: `grep -rn "REPORT-" src`
  EXPECT: 三仓 0 命中
  CWD: .
  实测（2026-12-06）：三仓均 0 命中（worldbox 4 个 Java 注释、scaffold 1 个 Java 注释里的旧路径已改成 `docs/reports/…`）。

- [x] G171: 世界盒子仍能构建
  CHECK: `./gradlew build --console=plain`；`ls build/libs/*.jar`；`unzip -l build/libs/worldbox-1.0.0.jar | grep -c worldbox.mixins.json`
  EXPECT: `BUILD SUCCESSFUL`；jar 存在；计数 ≥1
  CWD: worldbox 检出根
  实测（2026-12-06）：`BUILD SUCCESSFUL in 55s`，7 tasks executed；`build/libs/worldbox-1.0.0.jar` 894925 字节；`worldbox.mixins.json` 计数 `1`。

- [x] G172: 调试提醒 hook 实测五条命令
  CHECK:
  ```bash
  SID=gt
  printf '{"session_id":"%s","tool_name":"Bash","tool_input":{"command":"mcadb devices"}}' "$SID" | bash .claude/hooks/debug-hint/remind.sh
  printf '{"session_id":"%s","tool_name":"Bash","tool_input":{"command":"mcgate.cmd status"}}' "$SID" | bash .claude/hooks/debug-hint/remind.sh
  printf '{"session_id":"%s","tool_name":"Bash","tool_input":{"command":"./gradlew build"}}' "$SID" | bash .claude/hooks/debug-hint/remind.sh
  printf '{"session_id":"%s"}' "$SID" | bash .claude/hooks/debug-hint/reset.sh
  printf '{"session_id":"%s","tool_name":"Bash","tool_input":{"command":"mcadb devices"}}' "$SID" | bash .claude/hooks/debug-hint/remind.sh
  ```
  EXPECT: 第 1 条输出含 `docs/debug_md/INDEX.md` 的完整提醒；第 2、3 条在 15 分钟内静默（无输出）；`reset.sh` 后第 5 条又是完整提醒
  CWD: worldbox 检出根
  实测（2026-12-06）：第 1 条 `{"hookSpecificOutput":{"hookEventName":"PreToolUse","additionalContext":"⚠ 这看起来是要操作 Minecraft 实例。动手前先读 \`docs/debug_md/INDEX.md\`（入口、受控边界、已知坑），再打开 \`common_debug.md\` / \`sandbox_debug.md\`；起客户端或 GameTest 前先取机器槽位（mcgate），完事释放。"}}`；第 2、3 条无输出；`reset.sh` 无输出；第 5 条与第 1 条逐字相同。

- [x] G173: hook 挂载与可执行位
  CHECK: `grep -c '"PreToolUse"\|"PostCompact"' .claude/settings.json`；`git ls-files -s .claude/hooks/debug-hint/remind.sh`
  EXPECT: 计数 `2`；索引模式 `100755`
  CWD: worldbox 检出根
  实测（2026-12-06）：计数 `2`；`100755 b80195c43313ad865090144819d5d2f47ddb0f35 0	.claude/hooks/debug-hint/remind.sh`（`reset.sh` 同为 100755）。

- [x] G174: 项目 CLAUDE.md 结构齐
  CHECK: `grep -c '^## ' CLAUDE.md`；`grep -c 'docs/debug_md/INDEX.md\|GATES.md\|docs/adr/\|docs/reports/\|docs/debug_shots/\|硬规则\|事实分级\|冲突' CLAUDE.md`；`wc -l < CLAUDE.md`
  EXPECT: 二级标题 ≥4；关键条目都在；行数 ≤110
  CWD: worldbox 检出根
  实测（2026-12-06）：二级标题 `4` 个（硬规则 / 知识入口 / 验证与调试入口 / 文档与记忆同步规则）；关键词命中 `docs/debug_md/INDEX.md=2 GATES.md=3 docs/adr/=3 docs/reports/=3 docs/debug_shots/=1 硬规则=1 事实分级=1 冲突=4`；`68` 行。

- [x] G175: 两仓 debug-map.md 是同一份（硬链接）
  CHECK: `stat -c '%i %n'` 分别作用于 yumoai 侧与 scaffold 侧的 debug-map.md；`diff -q` 比两边；`head -3` 看任一份
  EXPECT: inode 相同；diff 无输出；首 3 行带「硬链接」说明行与原标题
  CWD: .
  实测（2026-12-06）：`65302194596993898 D:/app/yumoai-docs-tidy/docs/reports/debug-map.md` 与 `65302194596993898 D:/app/mc-ai-scaffold-docs-tidy/docs/reports/debug-map.md`；`diff -q` 后打印 `SAME`；首行 `> 同一份报告，yumoai 与 mc-ai-scaffold 各存一份（硬链接）；改一边必须同步另一边，验收跑 diff 确认。`，第 3 行 `# 调试地图交付报告（yumoai / mc-ai-scaffold）`。注意：硬链接建在两个临时工作树之间，主检出的那份 debug-map.md（`D:/app/yumoai` 下）要等 `docs-tidy` 合入 `main` 后才出现，届时需在主检出里重建同一条硬链接（工单 §5 已写明）。

- [x] G176: README 只剩事实更正
  CHECK: `grep -n "光滑 3D 地形网格\|黑虚空\|开发中" README.md`；`grep -c '^- \[x\] M[456]' README.md`
  EXPECT: 前一条 0 命中；后一条 `3`
  CWD: .
  实测（2026-12-06）：worldbox 前一条 0 命中、后一条 `3`（M4 / M5 / M6 三行都已是 `[x]`）。远景句已改成体素地形 + 像素精灵、盘外改成回字形海；「神级干预（开发中）」去掉「（开发中）」。yumoai 只把 `yumoai-1.0.2.jar`、`com.yumo233:yumoai:1.0.2` 更正成 `1.1.1`（`gradle.properties` 的 `mod_version=1.1.1`），scaffold README 核对后无事实错误、未改。

- [x] G177: 改动只碰文档
  CHECK: `git diff --stat <主干>...docs-tidy`
  EXPECT: 只出现 `.md`、`.claude/`、`CLAUDE.md`，以及仅注释路径变化的 `src/**/*.java`；不动 `build.gradle`、CI workflow、`src` 代码逻辑
  CWD: 各仓
  实测（2026-12-06）：worldbox `48 files changed, 210 insertions(+), 60 deletions(-)`（搬移多数是改名零改动；4 个 Java 全是注释路径：`client/ui/TerritoryBeam.java`、`client/ui/TerritoryClaim.java`、`far/FarTerrainRasterizer.java`、`sim/AllianceBonuses.java`）；yumoai `18 files changed, 15 insertions(+), 13 deletions(-)`；scaffold `14 files changed, 16 insertions(+), 14 deletions(-)`（1 个 Java 注释 `builtin/DiscoveryFunctions.java`）。三仓都没有 `build.gradle`、`.github/` 变动。

- [x] G178: 三仓分支已推 origin
  CHECK: `git rev-parse docs-tidy origin/docs-tidy`
  EXPECT: 两个哈希相同
  CWD: 各仓
  实测（2026-12-06）：worldbox 两行 `64418fc4c1218fcbabcdd4c3ee6f9ca54e730521`；yumoai 两行 `aa191725d0309ce07b26c4bc7ca602c131d28084`；scaffold 两行 `a7b2d57e0b84ec7187a1954009b9f16d092cb4ab`。只推 `docs-tidy`，没合主干。记录时是本条门禁所在提交之前一次提交；门禁条文提交后哈希自然前进一条，命令重跑仍是两行相同。

---

## 进出沙盘与视角段的中心渐变（G115-1 ~ G115-8，2026-12-06）

Item 115 / ADR 0017：维度进出与俯瞰↔近景切换时，旧画面从**屏幕中心**圆形揭开、向外淡出，
新画面从中心露出来；过渡期吃输入、结束即释放贴图。触发点两处：`Minecraft.setLevel`（维度换的那一刻，
不是发指令那一刻）、`ViewState.transitionGeneration()` 变化（视角段真切换）。

- [x] G115-1: 能构建
  CHECK: ./gradlew build --console=plain
  EXPECT: 包含 "BUILD SUCCESSFUL"
  CWD: .
  实测（2026-12-07）：`BUILD SUCCESSFUL in 9s`（6 actionable tasks）。

- [x] G115-2: 单测全绿
  CHECK: ./gradlew test --no-build-cache --rerun-tasks --console=plain
  EXPECT: 0 failures 0 errors
  CWD: .
  实测（2026-12-07）：`BUILD SUCCESSFUL in 15s`；JUnit XML 汇总 `xml files=45 tests=333 failures=0 errors=0 skipped=0`
  （其中新增 `ViewFadeMathTest` 6 条、`ViewStateTransitionGenerationTest` 2 条）。

- [x] G115-3: GameTest 1024 / 512 两档全过
  CHECK: `run/config/worldbox-common.toml` 第 19 行 `size` 分别改 1024 / 512，各跑
         `./gradlew runGameTestServer --console=plain`，跑完还原成 1024
  EXPECT: 两档都含 "All 81 required tests passed :)"
  CWD: .
  实测（2026-12-07）：1024 → `========= 81 GAME TESTS COMPLETE IN 1.056 min ======================`、
  `All 81 required tests passed :)`（`BUILD SUCCESSFUL in 1m 28s`）；
  512 → `========= 81 GAME TESTS COMPLETE IN 42.93 s ======================`、
  `All 81 required tests passed :)`（`BUILD SUCCESSFUL in 1m 9s`）。跑完已把 `size` 还原成 `1024`。

- [x] G115-4: 维度进过渡（中心先露新画面）
  CHECK: 主世界 y=120 朝前站定，跑
         `python tools/g115_radial_burst.py --prefix enter --count 6 --inflight 1 --spacing-ms 120
         --delay-ms 60 --command "/worldbox enter"`
  EXPECT: 至少一帧「画面中心已是新画面、四角还是旧画面」
  CWD: .
  实测（2026-12-07 05:01）：6 张之间隔 124 / 319 / 377 / 510 / 619 / 722 ms。
  `enter-2.png` 内圈 0.00、外圈 0.55、拟合 p=0.45、rmse 0.001、孔边缘 1.00；
  `enter-3.png` 内圈 0.00、外圈 0.44、p=0.56、rmse 0.002、孔边缘 1.20，中心度 0.97 / 四角 0.56
  → 两帧都判「圆形扩散 中心新四角旧」，孔边缘 1.00→1.20 外推。`enter-4..6` 已整屏新。
  日志原文：`fade armed dim minecraft:overworld -> worldbox:sandbox，等新世界露出来再计时`、
  `fade start reason=DIMENSION duration=600ms texture=854x480`（05:01:04.868）、
  `fade end reason=DIMENSION cause=放完 duration=600ms 贴图 建/废=59/59`（05:01:05.515）。

- [x] G115-5: 维度出过渡（方向相反）
  CHECK: 沙盘里跑 `python tools/g115_radial_burst.py --prefix leave --count 6 --inflight 1
         --spacing-ms 120 --delay-ms 60 --command "/worldbox leave"`
  EXPECT: 同 G115-4，中心先回旧画面
  CWD: .
  实测（2026-12-07 05:01）：6 张之间隔 155 / 259 / 380 / 505 / 594 / 735 ms。
  `leave-1` 内 0.00 / 外 0.71、p=0.23、孔边缘 0.46；`leave-2` 0.00 / 0.60、p=0.42、边缘 0.86；
  `leave-3` 0.00 / 0.40、p=0.60、边缘 1.19 —— 三帧全判「圆形扩散 中心新四角旧」，
  孔边缘单调外推 0.46→0.86→1.19，中心度 0.91 / 0.96 / 1.00 对四角 0.36 / 0.45 / 0.59。`leave-4..6` 整屏新。
  日志原文：`fade armed dim worldbox:sandbox -> minecraft:overworld，等新世界露出来再计时`、
  `fade start reason=DIMENSION duration=600ms texture=854x480`（05:01:21.429）、
  `fade end reason=DIMENSION cause=放完 duration=600ms 贴图 建/废=60/60`（05:01:22.035）。

- [x] G115-6: 视角段过渡
  CHECK: 沙盘内 `/tp @s ~ 200 ~` 站到俯瞰，等 2 s（400 ms 停留 + 300 ms 形变走完），再跑
         `python tools/g115_radial_burst.py --prefix phase --count 5 --inflight 1 --spacing-ms 60
         --delay-ms 50 --command "/tp @s ~ 70 ~"`（高度降到近景，走的是同一条状态机；
         滚轮不控制相机高度，故用高度通路代替）
  EXPECT: 至少一帧中心新、四角旧
  CWD: .
  实测（2026-12-07 05:03）：5 张之间隔 95 / 155 / 221 / 285 / 352 ms。中心度/四角：phase-1 0.68/0.55、
  phase-2 0.74/0.56、phase-3 0.84/0.63、phase-4 0.94/0.75、phase-5 1.00/0.99
  —— phase-2 / 3 / 4 三帧「中心偏新 四角偏旧」，达标。
  这条不能用径向绝对差模型判：300 ms `ProjectionMorph` 与 fade 同源叠加，参考帧是过渡前的正交画面，
  整帧都在变（拟合 rmse 0.08~0.26），所以用 `--score` 的相对中心度。
  日志原文：`fade 贴图创建 854x480（建/废=69/68）`、
  `fade start reason=VIEW duration=300ms texture=854x480`（05:03:26.271）、
  `fade end reason=VIEW cause=放完 duration=300ms 贴图 建/废=69/69`（05:03:26.597）。

- [x] G115-7: 不该过渡时不过渡
  CHECK: 主世界 `/tick freeze`、F1 隐藏 HUD、脚下铺 13x13 石地板并朝下看，连拍 3 张
         （`docs/debug_shots/fade/idle-1..3.png`）
  EXPECT: 三张完全一样（像素差 0）
  CWD: .
  实测（2026-12-07 05:00）：两两比对 differing px=0、maxdiff=0、mae=0.000000。
  不铺地板时云/水这类按真实时间走的贴图动画会让约 0.07% 像素差 1~2 级，那是画面动画不是过渡，
  所以用纯石地板把变量去掉。

- [x] G115-8: 反复进出不泄显存
  CHECK: `python tools/g115_cycles.py --cycles 20 --start enter`
  EXPECT: 40 次翻转全过、贴图创建/释放配平、无 GL 报错
  CWD: .
  实测（2026-12-07 04:58–04:59）：20 轮 40 次翻转 failures=0，总耗时 58.4 s；
  贴图计数从 `18/18` 走到 `58/58`（+40 建 / +40 废，完全配对）；窗口内 `fade start reason=DIMENSION` 40 条、
  `fade end reason=DIMENSION` 40 条；`GL error|GL_INVALID|Exception|crash|FATAL` 0 条；
  收尾 `/worldbox view fade` → `过渡状态=IDLE progress=0.000 时长=0ms 原因=无 贴图=0x0 ｜ 贴图 建/废=58/58`。

---

## AUI HUD 跟随界面缩放的门禁（G173 ~ G181，2026-12-06）

Item 117：worldbox 的 4 个 AUI HUD 页面（`status` / `selection` / `eventlog` / `panel`）改成
`mode=gui` + vw/vh 自适应布局，并对 AUI 1.3.2 的「GUI 档位封顶 5」做运行时 zoom 补偿。
活体读数一律来自只读探针 `/worldbox ui rects`（客户端命令，打到 `run/logs/latest.log`，
行前缀 `[worldbox] RECT-*`），判读用 `tools/uiscale_check.py`。
（`run/logs/latest.log` 是 GBK，取行要 `iconv -f GBK -t UTF-8 -c`。）

- [x] G173: 整个工程能构建
  CHECK: ./gradlew build --console=plain
  EXPECT: 输出 `BUILD SUCCESSFUL`
  CWD: .
  实测（2026-12-07）：改完事件日志布局首次 `BUILD SUCCESSFUL in 14s`（`7 actionable tasks: 3 executed, 4 up-to-date`）；
  全部改动落地后收尾再跑 `BUILD SUCCESSFUL in 935ms`（`7 actionable tasks: 7 up-to-date`，configuration cache 复用）。

- [x] G174: 单测全绿且不少于 master 基线
  CHECK: ./gradlew test --rerun-tasks --console=plain；再数 build/test-results/test/TEST-*.xml 的 tests/failures/errors
  EXPECT: BUILD SUCCESSFUL，failures=0 errors=0，用例数 ≥ master 基线 311
  CWD: .
  实测（2026-12-07）：`BUILD SUCCESSFUL in 14s`（`6 actionable tasks: 6 executed`）；
  汇总 44 个 suite、`tests=329 failures=0 errors=0`。其中本 item 新增的
  `TEST-com.yumo233.worldbox.client.ui.AuiHudCompensatingZoomTest.xml`：`tests="4" failures="0" errors="0"`。
  329 比合并 master 前记录的 311 多，是因为合并 `origin/master` 时把别处新增的单测一起带进来了（不是本 item 加的）。

- [x] G175: 4 个 HUD 页面都切到 gui 模式
  CHECK: grep -n "aui-viewport" src/main/resources/worldbox/pages/hud/*.html
         grep -rn "mode=browser" src/main/resources src/main/java | wc -l
  EXPECT: 4 处都带 `mode=gui`（以及 `user-scalable=false`、`min-zoom=0.1`、`max-zoom=4`）；`mode=browser` 计数 0
  CWD: .
  实测（2026-12-06）：4 个文件都是第 5 行
  `content="mode=gui, user-scalable=false, min-zoom=0.1, max-zoom=4"`（eventlog / panel / selection / status）；
  `mode=browser` 计数 `0`。

- [x] G176: 6 组「窗口 × 档位」的文档视口 == 原版 GUI 视口
  CHECK: 每组跑 `bash tools/uiscale_matrix.sh <档> <宽>x<高> [...]` 取 `/worldbox ui rects` 日志，
         再 `PYTHONIOENCODING=utf-8 python tools/uiscale_check.py <rects.txt> --expect-vw <W> --expect-vh <H>`
  EXPECT: 每份读数里每个文档的 `RECT-VIEW vw×vh` == 同一份 `RECT-BEGIN` 的 `gui=WxH`（±1），
          且等于该组期望的 GUI 视口（±1）
  CWD: .
  实测（2026-12-06，显示器 1536×864 逻辑 / 物理 1920×1080 @125% DPI）：

  | 读数文件 | 窗口像素 | 档 | BEGIN gui | 文档 vw×vh | 期望 | 结果 |
  |---|---|---|---|---|---|---|
  | rects-s1-1536x864-hud.txt | 1537×864 | 1 | 1537×864 | 1537×864（3 个文档） | 1536×864 | OK |
  | rects-s2-1536x864-hud.txt | 1537×864 | 2 | 769×432 | 769×432（3 个文档） | 768×432 | OK |
  | rects-s2-854x480-hud.txt | 854×480 | 2 | 427×240 | 427×240（3 个文档） | 427×240 | OK |
  | rects-s2-1024x768-hud.txt | 1025×768 | 2 | 513×384 | 513×384（3 个文档） | 512×384 | OK |
  | rects-s2-1280x548-hud.txt | 1280×547 | 2 | 640×274 | 640×274（3 个文档） | 640×274 | OK |
  | rects-s3-1536x864-hud.txt | 1537×864 | 3 | 513×288 | 512×288（3 个文档） | 512×288 | OK |

  窗口像素那列有 ±1 偏差，是 Windows 边框 + 125% DPI 反算出来的（`tools/uiscale_window.ps1` 设完后
  GetWindowRect 回读的实测值），不是我们用写死值凑的；文档视口始终等于同一份日志里的 `gui=WxH`。
  `sel` 那批读数在 `panel.html` 文档打开后再多一行 `RECT-VIEW`，值同表。

- [x] G177: 6 组 × 2 状态都不越界、浮层互不压
  CHECK: 同一份 `tools/uiscale_check.py`（每份读数跑一次，`sel` 状态先 `/worldbox ui select "city:1"`）
  EXPECT: 每份读数 `PASS`：所有可见元素 0 ≤ x,y 且 x+w ≤ vw、y+h ≤ vh；`#status/#panel/#eventlog/#selpanel`
          两两不相交；日志底边给左下角 LLM 聊天面板留位（`vh ≥ 400` 时 ≤ `vh-110`，`vh < 400` 时 ≤ `vh-100`）
  CWD: .
  实测（2026-12-07）：12 份读数 12/12 `PASS`，越界 0 个元素，相交 0 对：

  | 读数 | 档 | GUI 视口 | 可见元素/越界 | `#status` | `#panel` | `#eventlog` | `#selpanel` | 日志底边 / 允许 |
  |---|---|---|---|---|---|---|---|---|
  | s1-1536x864-hud | 1 | 1537×864 | 19/0 | 0,0,1537,22 | 6,26,176,63 | 8,379,176,106 | —（未选中） | 485 / 754 |
  | s1-1536x864-sel | 1 | 1537×864 | 23/0 | 0,0,1537,22 | 隐藏 | 8,379,176,106 | 1355,26,176,96 | 485 / 754 |
  | s2-1536x864-hud | 2 | 769×432 | 19/0 | 0,0,769,22 | 6,26,176,63 | 8,163,176,106 | — | 269 / 322 |
  | s2-1536x864-sel | 2 | 769×432 | 23/0 | 0,0,769,22 | 隐藏 | 8,163,176,106 | 587,26,176,96 | 269 / 322 |
  | s2-1024x768-hud | 2 | 513×384 | 17/0 | 0,0,513,22 | 6,103,176,63 | 8,26,176,73 | — | 99 / 284 |
  | s2-1024x768-sel | 2 | 513×384 | 21/0 | 0,0,513,22 | 隐藏 | 8,26,176,73 | 331,26,176,96 | 99 / 284 |
  | s2-1280x548-hud | 2 | 640×274 | 17/0 | 0,0,640,22 | 6,103,176,63 | 8,26,176,73 | — | 99 / 174 |
  | s2-1280x548-sel | 2 | 640×274 | 21/0 | 0,0,640,22 | 隐藏 | 8,26,176,73 | 458,26,176,96 | 99 / 174 |
  | s2-854x480-hud | 2 | 427×240 | 17/0 | 0,0,427,22 | 6,103,176,63 | 8,26,176,73 | — | 99 / 140 |
  | s2-854x480-sel | 2 | 427×240 | 21/0 | 0,0,427,22 | 隐藏 | 8,26,176,73 | 245,26,176,96 | 99 / 140 |
  | s3-1536x864-hud | 3 | 513×288 | 17/0 | 0,0,512,22 | 6,103,176,63 | 8,26,176,73 | — | 99 / 188 |
  | s3-1536x864-sel | 3 | 513×288 | 21/0 | 0,0,512,22 | 隐藏 | 8,26,176,73 | 330,26,176,96 | 99 / 188 |

  第 4 条判据（2026-12-07 主人反馈后新增）：日志不能压住左下角的 LLM 聊天面板。
  `tools/uiscale_check.py` 里 `LLM-ROOM` 一段：`vh ≥ 400` 时日志底边必须 ≤ `vh - 110`
  （LLM 面板高 192 + 底边距 10，取整预留 110），`vh < 400` 时 ≤ `vh - 100`（yumoai 那边小视口会把
  LLM 面板收到 100 CSS px 高）。12 份读数全部 OK。

  几点读法：
  - `#panel` 是 `selection.html` 里的旧信息面板，选中单位后会被 `selection.html` 让位（`wb-hidden`），
    所以 `sel` 状态它不参与判定；`#selpanel` 是 `panel.html` 的单位详情面板，只有选中时才建文档。
  - 日志位置分两套（按视口高度切）：`vh ≥ 400` 居中 8 行（`top:calc(50% - 53px)`，高 106）；
    `vh < 400` 贴状态条下方 5 行（`top:26px`，高 73），左上信息面板顺延到 `top:103px`。
    所以 1024×768@2（vh 384）、1280×548@2（vh 274）现在走矮布局，不再是居中 8 行。
  - `#status` 高度恒为 22（= 原版快捷栏高度），日志宽恒 176（= 背包宽度），两个面板宽恒 176。
  - 相切不再出现：矮布局下日志在顶部（底边 99），选中面板在右侧 y 26 起，两者竖向错开。
  - 上限必须写裸长度：`max-height:calc(...)` 会被 AUI 1.3.2 静默忽略
    （`Size.clampContentExtent` 取 `CssLength.numberValue()`，KIND_CALC/KIND_MATH 返回 null），
    上一版就是因此让 `#selpanel` 长到 117px 压住日志（FAIL）。

- [x] G178: 6 组 × 2 状态都有截图（≥10 张）
  CHECK: ls docs/debug_shots/ui-scale/*.png
  EXPECT: ≥10 张，命名 `s<档>-<窗口宽>x<高>-<状态>.png`，覆盖 6 组 × {hud, sel}
  CWD: .
  实测（2026-12-07）：12 张，正好 6 组 × 2 状态：
  `s1-1536x864-hud.png` `s1-1536x864-sel.png` `s2-1536x864-hud.png` `s2-1536x864-sel.png`
  `s2-854x480-hud.png` `s2-854x480-sel.png` `s2-1024x768-hud.png` `s2-1024x768-sel.png`
  `s2-1280x548-hud.png` `s2-1280x548-sel.png` `s3-1536x864-hud.png` `s3-1536x864-sel.png`。
  同批还有 12 份 `rects-*.txt` 探针原文。目录在 `.gitignore` 里（`docs/debug_shots/`），截图不入库。

- [x] G179: 改动范围没越界
  CHECK: git status --short; git diff --stat
  EXPECT: 改动只落在 `src/main/resources/worldbox/pages/hud/*`、`GATES.md`、本报告、`AuiHud.java` /
          `AuiHudScale.java`（纯算术）、`WorldBoxModClient.java`（注册 1 行）、新单测、取证脚本
  CWD: .
  实测（2026-12-07）：`git diff --stat origin/master` 共 20 个文件、+1534 −62（统计时点是本条改写前一刻，
  本条自身收尾还会再加几行），逐文件：

  | 文件 | 改动 |
  |---|---|
  | `src/main/resources/worldbox/pages/hud/hud.css` | +229 −52 的大头，整份重写成原版锚点 + vw/vh 自适应 |
  | `src/main/resources/worldbox/pages/hud/{status,selection,eventlog,panel}.html` | 各 ±1 行（只改第 5 行 `aui-viewport` 的 meta） |
  | `src/main/java/com/yumo233/worldbox/client/ui/AuiHud.java` | +186（补偿 tick + `rects` 探针） |
  | `src/main/java/com/yumo233/worldbox/client/ui/AuiHudScale.java`（新） | +41（纯算术，零 MC 依赖，供单测） |
  | `src/main/java/com/yumo233/worldbox/WorldBoxModClient.java` | +2（注册 `AuiHud` 监听） |
  | `src/test/java/com/yumo233/worldbox/client/ui/AuiHudCompensatingZoomTest.java`（新） | +55（G181 单测） |
  | `GATES.md` | 本段 G173–G181（含 2026-12-07 事件日志布局这一次重跑读数） |
  | `docs/reports/item117-aui-gui-scale.md`（新） | 本报告 |
  | `tools/uiscale_{check,summary}.py`、`uiscale_{matrix,run_all,run_each,wait_and_run,ensure_slot,keepalive}.sh`、`uiscale_window.ps1`（新） | 只用于本报告复现的取证脚本 |

  没有改 `build.gradle`、没有升级 AUI。

- [x] G180: 启动日志里的「页面已就绪（视口 WxH）」和探针读数一致
  CHECK: `grep "页面已就绪" docs/debug_shots/ui-scale/ready-s*.txt`，和对应 `rects-s*.txt` 的 `RECT-BEGIN gui=WxH` 比
  EXPECT: 两者一致（差 ≤1 属 Windows 边框 + 125% DPI 反算，见 G176）
  CWD: .
  实测（2026-12-07，6 组都抓的是「入场那一刻」的日志）：

  | 组 | 窗口 × 档位 | 「页面已就绪」视口 | 探针 `RECT-BEGIN gui` | 结果 |
  |---|---|---|---|---|
  | s1-1536x864 | 1536×864 @1 | `1537.0x864.0` | 1537×864 | 一致 |
  | s2-1536x864 | 1536×864 @2 | `769.0x432.0` | 769×432 | 一致 |
  | s2-854x480 | 854×480 @2 | `427.0x240.0` | 427×240 | 一致 |
  | s2-1024x768 | 1024×768 @2 | `513.0x384.0` | 513×384 | 一致 |
  | s2-1280x548 | 1280×548 @2 | `640.0x274.0` | 640×274 | 一致 |
  | s3-1536x864 | 1536×864 @3 | `512.0x288.0` | 513×288 | 差 1（取整方向） |

  6/6 一致；`zoom=1.00`（本机最高档 3，见 G181）。窗口像素那列有 ±1 偏差是 DPI 反算出来的，
  不是写死值：目标 1536×864 实测窗口 1537×864、目标 854×480 实测窗口 854×480、
  目标 1024×768 实测 1025×768、目标 1280×548 实测 1280×547。

  这次 6 组 12 份探针里 `viewport=1x1` 出现 0 次，没有再复现第一遍那次窗口时序竞态
  （那次是入场瞬间 AUI 取到一次 0 尺寸、之后不重算；我们的补偿 tick 只是如实记录视口，不做兜底重算）。
  另外 `wait_no_client` 的判据已修：上一轮它等「`mc clients running: 0`」，结果把自己刚起的那组客户端也算了进去，
  每组白等 10 分钟；现在改成先认槽是我手上就直接进下一组（`SPECS_OVERRIDE` 还支持只跑子集）。

- [x] G181: >5 档补偿是纯函数 + 本机 1/2/3 档实机 zoom=1.0
  CHECK: ./gradlew test --rerun-tasks --tests "*AuiHudCompensatingZoomTest*"；再 grep 各档日志的 `AUI 视口` 行
  EXPECT: 单测覆盖 1/3/5→1.0、6→1.2、9→1.8、15→3.0、20/21→4.0；本机 1/2/3 档日志里每个文档
          `guiScale=<N> zoom=1.00`
  CWD: .
  实测（2026-12-07，和 G174 同一次 `./gradlew test --rerun-tasks`）：
  `AuiHudCompensatingZoomTest` 4 个用例全过（`tests="4" failures="0" errors="0"`），
  断言值就是上表那串。实机 6 组日志里每个文档都是 `zoom=1.00`：
  档 1 `guiScale=1 zoom=1.00 viewport=1537x864`、档 2 `guiScale=2 zoom=1.00 viewport=769x432/427x240/513x384/640x274`、
  档 3 `guiScale=3 zoom=1.00 viewport=512x288`。
  （3 档探针 `RECT-BEGIN` 报的 `gui=513x288` 和就绪日志的 `512x288` 差 1，是 `getGuiScaledWidth()` 取整方向不同，
  判定用 ±1 容差，见 G176。）
  4 档以上本机测不了（显示器 1536×864 只到 3 档），只有纯函数单测 + 公式推导，见报告「已知限制」。
