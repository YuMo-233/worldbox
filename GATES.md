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
  实测：见 `REPORT-ink-look.md` 的「G17」。`META-INF/jarjar/` 0 条、`neoforge.mods.toml` 第 24 行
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
  实测（2026-12-04 12:20）：8/8 PASSED，0.457 s（输出原文见 `REPORT-m2.md` §3）。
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
  两次列表原文见 `REPORT-m2.md` §2.4；截图 `docs/debug_shots/m2b_after_100.png` / `m2b_after_attack.png`。
  另发 `sim march`（回 4 格/天）→ `sim march 8` → `sim info`（回 行军8格/天），指令能查能设。
  上一版 2026-12-04 12:01 那次临时把 `settleMinDistance` 设成 20 的记录，保留在 `REPORT-m2.md` §2.1–§2.3。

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
    （512 那轮多出 380 格「让给别的城」：两块棋盘上城挨得近，地皮重叠时后规划的那座让出被先占的格子，说明见 `REPORT-m3.md` §7。）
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

`-Dsandbox.size=2048` 也跑了一遍（见 `REPORT-mesh.md`）：16384 个区块、64 个远端区域、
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
