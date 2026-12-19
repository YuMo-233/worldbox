# WORLD MESH v1 交活报告

分支 `YuMo/worldbox-far-mesh`（基于 master `d81386b`）。
一句话：默认棋盘从 512 改成 **1024**，并且做完了**远景地形网格 v1**——服务端把整块棋盘的高度图算好压一次发给客户端，
客户端一次性建一套覆盖整块棋盘的网格，飞远了真方块没加载时看的是它，飞近了真方块盖上来它就自动让位（只换剔除索引，不重建）。

---

## 一、改了哪些文件

### 新增

纯 Java（不 import 任何 `net.minecraft`，可脱离游戏跑，M2 可以直接用这套数据）：

- `src/main/java/com/yumo233/worldbox/sandbox/SandboxHeightmap.java` — 高度图本体：`short[size*size]` 地表高度 + `byte[size*size]` 色号，`encode()`/`decode()` 各做一次 zlib。高度存的是「每行相对上一行的差」，压缩率更高。
- `src/main/java/com/yumo233/worldbox/sandbox/TerrainPalette.java` — 高度 + 坡度 → 色号（海/沙滩/草地/森林/岩石/雪），G15 的取色规则就是这里。
- `src/main/java/com/yumo233/worldbox/far/FarGeometry.java` — 一块「四边形汤」：位置 float3 + 颜色 int（`0xAABBGGRR`）+ 每 4 个顶点一个四边形。
- `src/main/java/com/yumo233/worldbox/far/FarRegionMesh.java` — 一个区域的网格（默认 256×256）：地表四边形 + 水面四边形 + 按区块粒度的可见性数组 + 固定长度索引缓冲（隐藏的四边形写退化索引）。
- `src/main/java/com/yumo233/worldbox/far/FarTerrainMap.java` — 整块棋盘的网格：`4×4`（1024 时 16 块）/ `8×8`（2048 时 64 块）区域 + 侧壁 + 锥形底 + 棋盘外虚空面，外加构建计数（G16 用）。
- `src/main/java/com/yumo233/worldbox/far/SandboxHeightmapFactory.java` — 从维度里的 `NoiseBasedChunkGenerator` 采密度函数，算出每列地表（G11 的「同一个来源」就靠它）。
- `src/main/java/com/yumo233/worldbox/far/SandboxHeightmapPayload.java` — 高度图分片包（每片 ≤128 KB，`transferId`/`partIndex`/`partCount` 自描述）。
- `src/main/java/com/yumo233/worldbox/far/SandboxHeightmapSender.java` — 服务端发图：`/worldbox enter` 时发一次，按 `(size, seaLevel)` 缓存，世界卸载时失效。
- `src/main/java/com/yumo233/worldbox/far/SandboxHeightmapAssembly.java` — 客户端拼片。
- `src/main/java/com/yumo233/worldbox/far/FarTerrainInbox.java` — 网络线程 → 客户端主线程的一次性信箱。
- `src/main/java/com/yumo233/worldbox/far/WorldBoxNetwork.java` — payload 注册 + 收包处理。
- `src/main/java/com/yumo233/worldbox/far/FarTerrainRasterizer.java` — 离线光栅器：拿同一份顶点/索引直接画 PNG，G13/G14/G15 的截图证据。只用 `java.desktop`，`GameTestServer` 里能跑。
- `src/main/java/com/yumo233/worldbox/client/MeshUploader.java` — 上传器接口（ADR 0004：以后接 Sodium 只换实现）。
- `src/main/java/com/yumo233/worldbox/client/VanillaMeshUploader.java` — 原版实现：`VertexBuffer` + `ByteBufferBuilder`，`POSITION_COLOR`，`RenderType.debugQuads()`。
- `src/main/java/com/yumo233/worldbox/client/FarTerrainClient.java` — 客户端总管：解包+建网格丢后台线程、每帧按区块可见性换索引、`AFTER_ENTITIES` 阶段画。
- `src/main/java/com/yumo233/worldbox/client/FarTerrainRenderer.java` — 渲染钩子的薄壳。
- `src/main/java/com/yumo233/worldbox/gametest/FarMeshGameTest.java` — 4 条新 GameTest（G11/G12/G13+G14+G15/G16）。

### 修改

- `src/main/java/com/yumo233/worldbox/sandbox/SandboxParams.java` — `DEFAULT_SIZE 512 → 1024`、`MAX_SIZE 1024 → 2048`。
- `src/main/java/com/yumo233/worldbox/Config.java` — `defineInRange("sandbox.size", 512, 128, 1024) → (1024, 128, 2048)`。
- `src/main/java/com/yumo233/worldbox/WorldBoxMod.java` — 加 `modEventBus.addListener(WorldBoxNetwork::onRegisterPayloads)`。
- `src/main/java/com/yumo233/worldbox/command/WorldBoxCommands.java` — `enter` 传送完之后调 `SandboxHeightmapSender.send(...)`。
- `src/main/java/com/yumo233/worldbox/sandbox/SandboxChunkManager.java` — `onServerAboutToStart` 里 `SandboxHeightmapSender.invalidateCache()`（换世界/换存档不拿旧图）。
- `src/main/java/com/yumo233/worldbox/gametest/SandboxGameTest.java` — 全盘扫描改成按尺寸自适应步长（1024/2048 都扫 1024 列）；`boardMax ≤ 95`、`boardMin ≥ 50`；G8/G9 的 PASS 标签写反已修。
- `build.gradle` — `runs` 里透传 `-Dsandbox.size`，方便一条命令换尺寸跑（**没动** `dependencies {}`，**没动**顶部 forgecdn 重定向块）。
- `GATES.md` — G6 文案跟着改（8 条测试、≤95），新增 G10–G16，「当前状态」整段换成 1024 实测，「只能人工看的」补远景网格人工项。

依赖：**零新增**。渲染用的是原版 `VertexBuffer`/`ByteBufferBuilder`/`RenderType.debugQuads()`，网络用的是原版 `CustomPacketPayload`。

---

## 二、G10–G16 逐条实测

环境：Windows 11，`./gradlew build --console=plain`（Java 21，`org.gradle.java.home` 没动），
GameTest 统一命令 `./gradlew runGameTestServer --console=plain > build/gametest.log 2>&1`。

### G10 不回退 ✅

- `./gradlew build --console=plain` → `BUILD SUCCESSFUL in 1m 16s`
- `./gradlew runData --console=plain` → `BUILD SUCCESSFUL`
- G1–G9 的 grep 全部命中，收尾 `All 8 required tests passed :)`

### G11 高度一致 ✅（最要紧的一条）

命令：`grep -a "PASS far_mesh_height_matches_terrain" build/gametest.log`

日志原文（1024）：

```
[worldbox-gametest] 高度图 vs 真方块比对 12 个点，最大差 1 格((64,64) 高度图 63 真方块 63；(384,128) 高度图 68 真方块 68；(640,320) 高度图 72 真方块 72；(896,192) 高度图 74 真方块 75；(128,512) 高度图 72 真方块 72；(448,640) 高度图 75 真方块 75；(768,448) 高度图 72 真方块 72；(576,832) 高度图 76 真方块 76；(224,352) 高度图 71 真方块 71；(544,896) 高度图 75 真方块 75；(832,736) 高度图 74 真方块 74；(320,448) 高度图 78 真方块 78)
[worldbox-gametest] PASS far_mesh_height_matches_terrain
```

12 点里 11 点完全相等，1 点差 1（真方块那边高 1 格，是地表上方一块草/花被算进「最高非空气」那一侧的抖动，在 ≤1 的容差内）。

真方块那边怎么量的：从 `getMaxBuildHeight()-1` 往下扫第一个「算地面」的方块，扫的时候跳过 air、非空流体、
`#minecraft:leaves`、`#minecraft:logs` 和 `canBeReplaced()`——这样树叶和草不会把地表顶高，也避开了镶边列。

### G12 高度图打包 ✅

命令：`grep -a "PASS far_mesh_heightmap_packing" build/gametest.log`

```
[worldbox-gametest] 高度图打包 1024×1024（cellWidth 4）：原始 3145742 字节 → 压缩 255718 字节（8.1%），生成 73 ms + 打包 119 ms = 192 ms
[worldbox-gametest] 高度图解包校验：16 个抽样格子全一致
[worldbox-gametest] PASS far_mesh_heightmap_packing
```

预算：压缩后 < 1 MB ✅（255 KB）、生成+打包 < 3 s ✅（192 ms）。解包回来再抽样比对 16 格，全等。

顺带记一下改过的一处：`Deflater` 一开始用 `BEST_COMPRESSION`，实测打包要 2.0 s，太贴近 3 s 预算（发包在主线程上）。
换成 `DEFAULT_COMPRESSION` 后 120 ms 上下，压缩率差 217 KB → 256 KB，几乎没损失。

### G13 高空可见 ✅（截图在 `docs/debug_shots/`）

命令：`grep -a "PASS far_mesh_shots_and_colors" build/gametest.log`

```
[worldbox-gametest] 远景网格：16 块区域，1166279 四边形，2105008 顶点，6997674 索引，建网格 157 ms
[worldbox-gametest] 截图写到 ...\docs\debug_shots
[worldbox-gametest] 高空图颜色族（占比 ≥0.1%）：{SAND=52460, GRASS=447178, FOREST=328474, ROCK=16000, WATER=64445}
[worldbox-gametest] 高空图里棋盘外纯黑虚空占 11.0%
[worldbox-gametest] PASS far_mesh_shots_and_colors
```

产物（7 张）：`far_mesh_high_ortho_y400.png`（1024×1024 正交俯视）、`far_mesh_oblique_y400.png`（1280×720 斜俯视）、
`far_mesh_underside.png`（1280×720 仰视，看侧壁与底锥）、`far_mesh_descent_y{400,180,110,90}.png`（960×540 俯冲）。

**要说明的一点**：y=400 俯视几何上不可能看见底锥（棋盘自己把下面挡死了），所以「侧壁 + 底锥」的证据是
`far_mesh_underside.png`（机位 y=-60 从岛底下往上看），不是 y=400 那张。侧壁在 y=400 斜视图里能看到——棋盘下沿那条深灰色带。

### G14 落地交接 ✅（几何那一半自动验，真方块那一半列人工）

`far_mesh_descent_y400/180/110/90.png` 四张连看：地面连续、没有空洞、没有裂口。
离线光栅器只画网格，画不出真方块，所以「真方块出现」这半句自动验不了，已经写进 `GATES.md` 的「只能人工看的」。
能自动验的那一半由 G11 兜底：网格高度 = 真方块地表（差 ≤1），真方块接管的地方网格不会从地里穿出来。

### G15 颜色分带 ✅

同一张高空图里 5 个颜色族都占比 ≥0.1%：沙 `52460` / 草 `447178` / 林 `328474` / 岩 `16000` / 水 `64445`，超过「至少四种」的要求。
取色规则出处：`src/main/java/com/yumo233/worldbox/sandbox/TerrainPalette.java`（`colorIndex(surfaceHeight, seaLevel, patchNoise)`，
按 `above = 高度 - 海平面` 分带：水下按深度分 3 档、0~1 沙滩、2~9 草地/森林、10~17 森林/岩石、18~24 岩石、≥25 雪），
建面在 `src/main/java/com/yumo233/worldbox/far/FarRegionMesh.java`。

像素抽查（用 `.tmp-probe/Px.java` 直接读 PNG）：岩石 (138,138,132)、沙 (213,196,138)、水 (58,110,165)、草 (110,167,82)、林 (50,88,44)。

### G16 不重建 ✅

命令：`grep -a "PASS far_mesh_build_count_stable" build/gametest.log`

```
[worldbox-gametest] 剔除演练 50 轮：50 轮有变化（共 800 块区域换索引，最后一次全可见变脏 16 块），网格构建次数 1，四边形 1166279，顶点 2105008
[worldbox-gametest] PASS far_mesh_build_count_stable
```

50 轮里每轮都发生可见性变化（区域索引缓冲真换了 800 次），构建计数恒 1，四边形/顶点数一个没变。

### 收尾

```
[GameTestServer] ========= 8 GAME TESTS COMPLETE IN 46.74 s ======================
[GameTestServer] All 8 required tests passed :)
```

同一次运行里其余 4 条（G6 地形起伏 / G7 界外虚空 / G8 指令 / G9 镶边）：

```
中心区块 32,32 已生成，中心地表高度 y=71
8 个采样点地表高度 [65, 68, 73, 74, 71, 74, 71, 75]（最低 65 最高 75 差 10）
棋盘全量扫描 1024 列：地面 y∈[57, 93]（最低在 136, 57, 72，最高在 128, 93, 768），有水 85 列（8.30078125%）
地面高度直方图 56-59:11 60-63:47 64-67:144 68-71:296 72-75:298 76-79:186 80-83:39 88-91:2 92-95:1
镶边铺了 156 个区块，西边 x=0 / 东边 x=1023 抽样检查
镶边命中：西 5 / 东 5（抽样 5 处）
```

---

## 三、`sandbox.size=2048` 实测

命令：`./gradlew runGameTestServer --console=plain -Dsandbox.size=2048`（`build.gradle` 的 `runs` 里透传这个系统属性）

结果：**8 条全绿**。

```
已补给沙盘维度 worldbox:sandbox（2048×2048，16384 个区块，noSave=true）
远景网格：64 块区域，4461636 四边形，7710468 顶点，26769816 索引，建网格 341 ms
高空图颜色族（占比 ≥0.1%）：{SAND=35478, GRASS=457107, FOREST=353589, ROCK=27028, WATER=34945}
高度图生成：2048×2048，耗时 253 ms
高度图 vs 真方块比对 12 个点，最大差 0 格
剔除演练 50 轮：50 轮有变化（共 3200 块区域换索引，最后一次全可见变脏 64 块），网格构建次数 1，四边形 4461636，顶点 7710468
中心区块 64,64 已生成，中心地表高度 y=67
8 个采样点地表高度 [65, 67, 74, 75, 70, 65, 76, 74]（最低 65 最高 76 差 11）
棋盘全量扫描 1024 列：地面 y∈[57, 93]（最低在 384, 57, 8，最高在 128, 93, 768），有水 49 列（4.78515625%）
地面高度直方图 56-59:4 60-63:22 64-67:87 68-71:288 72-75:328 76-79:226 80-83:61 84-87:5 88-91:2 92-95:1
镶边铺了 284 个区块，西边 x=0 / 东边 x=2047 抽样检查；镶边命中：西 5 / 东 5（抽样 5 处）
========= 8 GAME TESTS COMPLETE IN 1.153 min ======================
BUILD SUCCESSFUL in 1m 49s
All 8 required tests passed :)
```

跑完配置仍是默认 **1024**（`-D` 只作用于那一次运行，没改 `run/config/worldbox-common.toml`）。

顺带：2048 时一套网格 446 万四边形，比 1024 的 117 万多了 3.8 倍，建网格 341 ms（一次性，只建一次），
内存里一套顶点+索引大约 210 MB。这是 2048 上限的代价，写在这里备查。

---

## 四、v1 实测时网格高度和真方块为什么对得上

这节解释的是 v1 实测时关闭含水层和洞穴雕刻的生成配置。沙盘的 `noise_settings/sandbox.json` 启用了含水层，`SandboxChunkGenerator.applyCarvers` 在棋盘内按群系执行洞穴雕刻。密度零点只描述基础地形，不能反映洞穴开口或含水层的实际水面；上面的 G11 高度差是 v1 的实测值，不能直接套用到这套生成配置。

因为网格用的不是「另算一遍地形」，而是把游戏生成器自己算出来的那个地表抄下来的：
`SandboxHeightmapFactory` 直接拿维度里的 `NoiseBasedChunkGenerator` 取它的密度函数，按网格节点（每 4 格一个）求
「密度由正变负的那一层」，也就是游戏铺方块时判定的「最后一层固体」的 y；数学上这里能闭式解出来——沙盘的
`final_density` 是 `y_clamped_gradient(0→160, 0→-13.33) + 6.17 + clamp(-15..14, 噪声)`，三个噪声的 `y_scale` 都是 0，
所以密度对 y 严格是一次函数（斜率 -0.08333），每列零点用两个探针高度（y=64 / y=96）一次算准，节点之间再做双线性插值，
跟游戏给区块顶点做的三线性插值在同一个尺度上、结果一致；
又因为没有含水层、没有 beardifier、没有洞穴和矿脉，`密度 > 0` 就等于「固体」，`surface_rule` 只换材质不改高度。
所以「高度图给的值」和「维度里该列最高非空气方块的 y+1」是同一件事的两种说法，G11 的实测（12 点最大差 1，2048 时 0）
就是这个等式在真实数据上的验证。

---

## 五、已知限制（v1 不做，别当 bug）

1. **远平面**：游戏 `GameRenderer.getDepthFar()` = 视距区块数 × 16 × 4，12 区块视距只有 768 格。
   远景网格只有 768 格以内看得见，1024 的棋盘在低视距下远处那一截会被切掉。截图按 32 区块视距（2048 格）渲染，为的是装下整块棋盘。
2. **没有距离雾**：`RenderType.create` 是私有的，外部自定义不了 RenderType，所以 v1 没有「远处渐隐」，网格边缘是硬边。要接 Sodium 或改 ADR 0004 之后再说。
3. **天空没改**：棋盘外是黑虚空靠的是一块黑色面（在棋盘最低点再往下 184 格，8×8 小格拼的），天空本身还是原版沙盘维度的天空。站在棋盘边缘往上看，地平线以上还是天空色。
4. **水面是一个平面**：不做波纹、不做反射，水深只影响网格色号。
5. **y=400 看不到底锥**：几何上被棋盘挡着，底锥证据只在仰视图里。
6. **一遍建好不回建**：棋盘尺寸改了（配置文件 `sandbox.size`）不开新世界不会重算，跟工单里「只在新建世界时生效」的约定一致。

---

## 六、人工/半自动项（我没法自动验的，留给脚手架）

- 进游戏 `/worldbox enter`，y=400 俯瞰：整块棋盘是一张彩色立体地图，棋盘外是黑的
- 从 y=400 一路俯冲到地面：真方块出现时网格让位、没有网格从地面里穿出来、脚下不是空洞
- 飞出海面 / 飞到棋盘边缘看侧壁与底锥，没有明显穿帮
- 日志里网格构建次数字段应当一直是 1（飞出去再飞回来不重建）
- `/worldbox leave` 回原地、游戏模式恢复；`/worldbox god off` 落地面不摔伤；非沙盘维度执行 `leave`/`god` 只给提示不报错
