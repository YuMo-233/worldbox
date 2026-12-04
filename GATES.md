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
  - 远景网格（v1）：
    - 飞到 y=400 往下看，整块棋盘是一张彩色立体地图，棋盘外是黑的
    - 从 y=400 一路俯冲到地面，真方块出现时网格让位、没有网格从地面里穿出来、脚下不是空洞
    - 飞出海面 / 飞到棋盘边缘看侧壁与底锥，没有明显穿帮
    - 记一次日志里网格构建次数（应当一直是 1，飞出去再飞回来不重建）
  - 12 区块视距下远景网格会被远平面（768 格）切掉一截：这是 v1 已知限制，不是 bug；
    要看得远就调大视距
  - 旁观者模式能自由飞、能穿墙、能加速（滚轮调速）
  - `/worldbox leave` 回到进来的位置，游戏模式恢复成进去之前的
  - `/worldbox god off` 落在当前位置的地面上，不摔伤
  - 在非沙盘维度执行 `/worldbox leave` 或 `/worldbox god on` 只给人话提示，不报错

## 备注

- Java 21 固定写在 `gradle.properties` 的 `org.gradle.java.home`，别改
- 首次构建/换依赖会下载 Minecraft 工件，慢是正常的
- 版本号改了 `mod_version` 之后，G4 里的 jar 名和期望版本要一起改
- yumoai 是本地 Maven 坐标（`com.yumo233:yumoai`），先在 yumoai 工程跑 `./gradlew publishToMavenLocal`；解析不到就**停下来报告**，别换版本、别改 yumoai 迁就
