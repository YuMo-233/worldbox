# 沙盘 Ink 像素风（外观）交活报告

分支 `YuMo/sandbox-ink-look`，基于 master `5656085`（合并远景地形网格 v1 与 1024 尺寸）。

一句话：**只有沙盘远景层换了画法**——三层里的第①层地形色块和第②层树冠/房子体块先画进一张
`视口/3` 的低分辨率离屏缓冲，再按最近邻放回窗口，放大时顺手做调色板量化和 4×4 bayer 有序抖动。
渲染还是 Minecraft 自己的渲染器跑的（同一批四边形、同一个 `RenderType`、同一份顶点缓冲），
没有第二套管线、没有 WebView2、没有 iframe、没有新增一个运行期依赖。
近景真方块（第③层）一个像素都没动，交接处靠离屏缓冲自己的深度写 `gl_FragDepth` 让位。

---

## 一、改了哪些文件

### 新增

像素风四件套（`src/main/java/com/yumo233/worldbox/client/pixel/`）：

- `SandboxPaletteData.java`（158 行）— 读 `assets/worldbox/palette/sandbox.json`：`record Palette(name, luma, spread, colors)`、
  `palHex()`、`tone()`（cutoff / amount / pattern / bayer 矩阵）。bayer 矩阵读不到时用内置兜底数组。
- `SandboxPixelLook.java`（339 行）— 全部「规则」集中在这里：选哪套调色板、地形色号落到第几槽、
  每类地形允许抖动的槽位窗口、受光系数的归一化窗口、色阶 `LADDER`、以及 **CPU 版 `toneIndex`**
  （拿每个地形的原色跑一遍做自检，日志里打落点）。`applyUniforms` 把这一切灌进 uniform。
- `SandboxPixelShaders.java`（65 行）— 在 `RegisterShadersEvent` 里建 `ShaderInstance(provider, worldbox:sandbox_post,
  DefaultVertexFormat.POSITION)`；**编译失败只把 `shader` 留成 null，不往外抛**（资源重载抛异常会带崩客户端，
  而像素风只是外观）。
- `SandboxPixelRenderer.java`（225 行）— 离屏缓冲 + 合成。`TextureTarget(w, h, true)`、
  `setClearColor(0,0,0,0)`、`clear`、`bindWrite`，画远景，`main.bindWrite(true)`，再全屏 quad 合成回去。

资源：

- `src/main/resources/assets/worldbox/palette/sandbox.json`（52 行）— Ink Studio 的 `PAL_HEX` / `PALETTES` **原始数据**
  + `tone` 块。文件头 `_comment` 写明来源仓库、来源文件行号、commit hash、许可证 MIT、导出日期。
- `src/main/resources/assets/worldbox/shaders/core/sandbox_post.{json,vsh,fsh}` — 后处理着色器（json 28 行 / vsh 12 行 / fsh 145 行）。

工具（只在开发期跑，不进 jar）：

- `tools/shot_tool.py`（69 行）— 截图取色/计数/放大：`count`（只统计 alpha≥128）、`zoom --crop x,y,w,h --factor N`（PIL NEAREST）。
- `tools/palette_histogram.py`（63 行）— 颜色直方图。
- `tools/ink_shots.sh` — 拍 G20–G24 那批图的批处理。

### 修改

- `src/main/java/com/yumo233/worldbox/client/FarTerrainClient.java:111-159` — 原 `draw(event)` 里的绘制主体抽成
  `drawMeshes(Matrix4f modelView, Matrix4f projection)`，几何/剔除/绘制状态**一行没变**，只是把矩阵改成传参，
  好让像素路自己换帧缓冲。
- `src/main/java/com/yumo233/worldbox/client/FarTerrainClient.java:235-246` — 修了一个 master 上的既有剔除 bug（见第四节）。
- `src/main/java/com/yumo233/worldbox/client/FarTerrainRenderer.java:33` — 转调 `SandboxPixelRenderer.render(event)`。
- `src/main/java/com/yumo233/worldbox/Config.java` — 新增 CLIENT spec 与 `client.sandboxPixelScale`（默认 3，范围 2–6）。
- `src/main/java/com/yumo233/worldbox/WorldBoxMod.java` — `registerConfig(ModConfig.Type.CLIENT, Config.CLIENT_SPEC)`。
- `src/main/java/com/yumo233/worldbox/command/WorldBoxCommands.java` — 新增只影响画法的调试指令
  `/worldbox pixel on|off|debug <0..4>|shade <min> <max>`；`/worldbox enter` 在「已经在沙盘里」时也补发一次高度图。
- `GATES.md` — 新增 G17–G24。

**没碰**：`src/main/java/com/yumo233/worldbox/far/`（FarTerrainMap / FarRegionMesh / FarGeometry / 高度图打包 /
`SandboxHeightmapFactory`）、`src/main/java/com/yumo233/worldbox/sandbox/TerrainPalette.java`、任何测试文件、
`build.gradle`、`docs/adr/`、`CONTEXT.md`。

---

## 二、门禁（原文照抄）

### G17 不回退

```
$ ./gradlew build --console=plain
BUILD SUCCESSFUL in 1s
5 actionable tasks: 5 up-to-date
Configuration cache entry reused.

$ ./gradlew runData --console=plain
BUILD SUCCESSFUL in 18s
8 actionable tasks: 1 executed, 7 up-to-date
Configuration cache entry reused.

$ unzip -l build/libs/worldbox-1.0.0.jar | grep -c "META-INF/jarjar/"
0

$ unzip -p build/libs/worldbox-1.0.0.jar META-INF/neoforge.mods.toml | grep -n 'modId="worldbox"'
24:modId="worldbox" #mandatory
```

jar 里新多出来的资源**只有**自家四个文件：

```
     1985  1980-02-01 00:00   assets/worldbox/palette/sandbox.json
     6529  1980-02-01 00:00   assets/worldbox/shaders/core/sandbox_post.fsh
     1794  1980-02-01 00:00   assets/worldbox/shaders/core/sandbox_post.json
      289  1980-02-01 00:00   assets/worldbox/shaders/core/sandbox_post.vsh
```

`build.gradle` 没加任何 `implementation` / `implementation(files(...))` / `jarJar`。Ink Studio 的 JS 一个字节都没进 jar。

### G18 现有 8 条测试

```
$ ./gradlew runGameTestServer --console=plain
[13:51:45] [Server thread/INFO] [minecraft/GameTestServer]: ========= 8 GAME TESTS COMPLETE IN 50.01 s ======================
[13:51:45] [Server thread/INFO] [minecraft/GameTestServer]: All 8 required tests passed :)
BUILD SUCCESSFUL in 1m 15s
```

测试文件一行没改，断言一个没松。

### G19 艺术分辨率生效

```
[13:14:05] [Render thread/INFO] [co.yu.wo.cl.pi.SandboxPixelRenderer/]: [worldbox] sandbox art 285x160 from 854x480 scale 3
```

本机客户端窗口 854×480（GUI scale 2），`client.sandboxPixelScale=3` ⇒ 离屏缓冲 285×160。
（工单里举例的 `341x192 from 1024x576` 是 1024 宽窗口的数字，这里按实际窗口打。）

同一次启动的另外两行：

```
[13:09:07] [Render thread/INFO] [co.yu.wo.WorldBoxMod/]: [worldbox] 沙盘像素风着色器就绪：Moss，色阶 3 段，bayer 4x4，amount 0.62
[13:14:05] [Render thread/INFO] [co.yu.wo.cl.FarTerrainClient/]: [worldbox] 远景网格剔除更新：16 块区域换了索引，39 ms（网格构建次数 1）
```

### G20 最近邻放大

`docs/debug_shots/g20_nearest_zoom.png`：从 `g21_after.png` 裁 `120,9,180,81`（120×72 屏幕像素 = 40×24 艺术像素），
用 PIL `Image.NEAREST` 再放大 **6 倍**成 720×432。

- 游戏内放大倍数 = `client.sandboxPixelScale` = **3**（一个艺术像素铺 3×3 屏幕像素）；
- 截图里再放 6 倍，所以最终看到的是 **18×18 的实心方块**；
- 每块四边是刀切直角，没有过渡渐变（整块只有 4 种 RGB，见 G21 明细）；
- 放大不是线性过滤的原因：`RenderTarget.createBuffers` 建颜色纹理时固定用 `9728`（即 `GL_NEAREST`）
  作为 `setFilterMode` 的参数（`com/mojang/blaze3d/pipeline/RenderTarget.createBuffers` 字节码里三处 `sipush 9728`），
  所以离屏缓冲天然是最近邻，不需要额外设置。

### G21 调色板生效

机位 `/tp @s 512.5 150 512.5 0 50`、渲染距离 12、F1 隐藏 HUD、`doDaylightCycle false` + `/time set 6000`、
`renderClouds:false`。同一块远景区域 `--crop 60,8,700,50`（700×50 = 35000 像素）：

```
$ python tools/shot_tool.py count docs/debug_shots/g21_before.png --crop 60,8,700,50
file      : docs/debug_shots/g21_before.png
region    : 700x50
pixels    : 35000
distinct  : 2102
  #345c2e     1919    5.48%
  #6ea752     1119    3.20%
  #335a2d      590    1.69%
  #2d5028      545    1.56%
  #32582c      528    1.51%
  #355e2f      511    1.46%
  #32592c      506    1.45%
  #345d2e      504    1.44%
  #31562b      485    1.39%
  #31572b      484    1.38%

$ python tools/shot_tool.py count docs/debug_shots/g21_after.png --crop 60,8,700,50
file      : docs/debug_shots/g21_after.png
region    : 700x50
pixels    : 35000
distinct  : 5
  #356b36    19559   55.88%
  #1c3626    11594   33.13%
  #82b552     3809   10.88%
  #b5d1ff       29    0.08%
  #dff0c4        9    0.03%
```

**2102 → 5 种**（≤ 32，达标）。5 种里 `#b5d1ff` 29 个像素是海天线上的天空、`#dff0c4` 9 个是雪/沙滩的米白，
真正的地形只剩 Moss 的 3 个绿阶：`#1c3626`（森林/海床）、`#356b36`（草地/岩石）、`#82b552`（亮绿抖动点）。

量化前后对比图：`docs/debug_shots/g21_before.png` / `docs/debug_shots/g21_after.png`（同机位、同一天气）。

### G22 抖动可见

`docs/debug_shots/g22_dither_zoom.png`：从 `g21_after.png` 裁 `60,9,180,57`（120×48 屏幕像素 = 40×16 艺术像素），
8 倍 NEAREST 放大成 960×384。

- 按艺术像素重采样（40×16 = 640 个艺术像素）后只有 4 种 RGB：
  `#356b36` 363 个 / `#1c3626` 221 个 / `#82b552` 55 个 / `#dff0c4` 1 个；
- 同色块内两色按阈值逐格交替，肉眼能数出周期 2 的棋盘（同一行里 `o.o.o.o` 与 `#.#.#.#`），不是纯色。

这不是噪声，是 `PixelLook.toneIndex` 的「比例混合」：`share` 落在色阶段中间时，
`share >= threshold` 按 4×4 bayer 阈值决定这一格落 `槽-1` 还是 `槽`，于是同一种地形出现两种调色板色交替。

### G23 近景不受影响

机位 `/tp @s 512.5 74 512.5 0 60`（第一人称低头看脚下真方块）、F1 隐藏 HUD，同一次启动里用
`/worldbox pixel off` / `on` 切换（不是比两个构建）：

```
$ md5sum docs/debug_shots/g23_off.png docs/debug_shots/g23_on.png
5dc53bf59e0e2e2eb7334ea2d702273c *docs/debug_shots/g23_off.png
5dc53bf59e0e2e2eb7334ea2d702273c *docs/debug_shots/g23_on.png
```

**两张图逐字节相同**，逐像素 diff `0 / 409920 = 0.00%`。

另外两组补充取证：

- 同机位不隐 HUD（`g23b_before.png` / `g23b_after.png`）：diff 5.05%，差异框 `(0,346)-(663,400)`，
  只在画面最底下那条远景带；
- `/tp @s 512.5 90 512.5 0 15` 平视（`g23_far_off.png` / `g23_far_on.png`）：diff 3.92%，
  差异框 `(0,164)-(853,213)`——只有地平线那条远景带被量化，近景真方块和天空逐像素相同。

### G24 交接不闪

pixel on、pitch 15，同一条俯冲路线连拍三帧 `/tp @s 512.5 {150,145,140} 512.5 0 15`：

- `docs/debug_shots/g24_dive_150.png`
- `docs/debug_shots/g24_dive_145.png`
- `docs/debug_shots/g24_dive_140.png`
- 三段拼图 `docs/debug_shots/_g24_dive_montage.png`（每段裁 `(0,180)-(854,300)` 竖着叠，2× NEAREST）

量化数字：三帧里调色板色占比 >2% 的纵向区间是 **204–339 / 201–328 / 198–318**——上沿 204→201→198、
下沿 339→328→318，随高度单调上移，没有来回跳；区间下沿再往下的 6 行，非调色板像素占比
`0.98 / 0.98 / 0.99 / 0.99 / 0.99 / 1.00`（三帧同形），也就是远景层到此为止、下面立刻换成近景真方块的原版颜色，
交界处没有出现「一帧有、一帧没有」的第三种颜色。

早前另一组（`g24_frame_140/120/100.png` + `_g24_band_montage.png`）结论一致。

---

## 三、算法怎么搬的（对应 Ink Studio 的哪个函数）

### 3.1 低分辨率画

`SandboxPixelRenderer.render`：远景网格按 `视口 / N` 的尺寸画进 `TextureTarget`，
再全屏 quad 贴回主画面，一个艺术像素对应屏幕 N×N 个点。这是 Ink Studio
「按艺术分辨率画 + `image-rendering: pixelated` 放大」的直接等价物。

### 3.2 量化 + 抖动

`src/main/resources/assets/worldbox/shaders/core/sandbox_post.fsh`，逐行对应
`src/pixel-look.js` 的 `PixelLook.toneIndex(prepared, r, g, b, x, y)`（commit `8e4b878`，行 255–272）：

| Ink Studio `toneIndex` | 我们的 fsh |
|---|---|
| `luma = 0.30r + 0.55g + 0.15b`，`luma <= cutoff` → 槽 0 | 先按方向归类到 6 个地形基色，再用 `len / length(base)` 还原受光系数（见 3.3）当 `value` 的输入 |
| `value = (luma - cutoff) / (1 - cutoff)` | `value = (shade - ToneCutoff) / (1 - ToneCutoff)` |
| `while (low < stops.length-2 && value > stops[low+1][0]) low++` | `while (low < StopCount - 2 && value > stopAt(low + 1)) low++` |
| `share = (value - stops[low][0]) / (stops[low+1][0] - stops[low][0])` | 同名同式 |
| `rank = thresholds[(y%h)*w + (x%w)]` | `rank = (BAYER[bayerIndex] + 0.5) * 0.0625`，`bayerIndex = (pix.x & 3) + ((flipY & 3) << 2)` |
| `threshold = 0.5 + (rank - 0.5) * amount` | 同名同式 |
| `return low + Number(share >= threshold)` | `step = low + (share >= threshold ? 1 : 0)` |

4×4 bayer 矩阵原样照抄：`0,8,2,10,12,4,14,6,3,11,1,9,15,7,13,5`（在 JSON 的 `tone.bayer` 里，也写死在 fsh 的常量数组里）。
`cutoff = 0.18`、`amount = 0.62`、色阶 `stops = {0, 0.5, 1}` 都是 Ink 原值。

### 3.3 唯一的改造：色阶的输入

Ink 的 `luma` 是绝对亮度（它自己有灯）。我们这边远景网格的顶点色是
`FarTerrainMap.shadeNodes` 烘好的「基色 × 受光系数」，光已经乘进去了，拿绝对亮度当输入会把
「深色地形」和「背光面」混成一回事。

所以量化前先做一次归类：把像素颜色归一化成方向向量，和 6 个地形基色的方向比点积取最大 → 得到「这是哪类地形」，
再用 `length(color) / length(base)` 还原受光系数 → 归一化到 0..1 当 `value`。之后的阶梯查找、抖动完全按 Ink 的写法。

`TerrainPalette` 的 6 个色号 → 调色板槽位的对应关系**只有一处**：
`SandboxPixelLook.TERRAIN_SLOTS`（`{1, 4, 3, 2, 3, 4}`），外加允许抖动的窗口 `TERRAIN_SLOT_LO` / `TERRAIN_SLOT_HI`。

### 3.4 调色板选型

`PALETTES` 里四套都跑了一遍打分（地形六色到调色板的 RGB 欧氏距离和，日志原文）：

```
[worldbox] 调色板 Moss 共 8 色，地形配色距离和 283.4
[worldbox] 调色板 Bone 共 5 色，地形配色距离和 242.5
[worldbox] 调色板 Ember 共 5 色，地形配色距离和 566.3
[worldbox] 调色板 One bit 共 2 色，地形配色距离和 629.7
[worldbox] 选中调色板 Moss：#0B1114 #1C3626 #356B36 #82B552 #DFF0C4 #4A0D1A #AD1F36 #FF6474
```

Bone 分数更低，但它是纯灰阶板，用了就分不出海/草/林，所以最终按**色相覆盖**选 Moss（唯一有绿色阶的板）。
打分只打日志，不参与选择。

槽位（日志原文）：

```
[worldbox] 地形槽位 {SEABED=1, SAND=4, GRASS=3, FOREST=2, ROCK=3, SNOW=4}
[worldbox] 槽位窗口 {SEABED=0..1, SAND=4..4, GRASS=2..3, FOREST=1..2, ROCK=2..3, SNOW=4..4}
[worldbox] 地形 SEABED #2E455C -> 槽 1（最近槽 2）← 手调的，不是最近色
[worldbox] 地形 SAND #D8C78C -> 槽 4（最近槽 4）
[worldbox] 地形 GRASS #6EA652 -> 槽 3（最近槽 3）
[worldbox] 地形 FOREST #345C2E -> 槽 2（最近槽 2）
[worldbox] 地形 ROCK #8A8A84 -> 槽 3（最近槽 3）
[worldbox] 地形 SNOW #F0F2F4 -> 槽 4（最近槽 4）
```

海床是唯一一处手调：最近色是 2，压到 1（几乎黑）——海水该是全图最深的一层，
和森林同色会让海和陆地糊成一片。Moss 的 0..4 是绿阶，5..7 是红色点缀，`RAMP_MAX = 4` 把它们挡在外面。

### 3.5 为什么后处理走自写 shader 而不是 `PostChain`

试过 `PostChain`：它要求 `post/<name>.json` + `targets` 声明，且 `PostChain.process` 会自己管帧缓冲绑定与
`RenderTarget` 的切换，而我们需要**在同一个 pass 里同时采样颜色和深度、并把深度写回主帧缓冲**
（`gl_FragDepth` 来自离屏缓冲的深度纹理）。`PostChain` 的默认 pass 不允许写深度，绕开它反而要改它的内部类。

所以选了「自写 `ShaderInstance` + `RenderSystem` 状态 + 全屏 quad」：`ShaderInstance` 用 MC 自己的
uniform/sampler 体系（跟着资源重载走），全屏 quad 用 `Tesselator` + `DefaultVertexFormat.POSITION` 两个三角形，
状态手管（`disableBlend` / `enableDepthTest` / `depthMask(true)` / `depthFunc(LEQUAL)`），退出时逐项还原。

### 3.6 遮挡怎么解决

远景层画进离屏缓冲时自带一份深度。合成时写 `gl_FragDepth = texture(ArtDepth, vUv).r`，
交给主帧缓冲**已经填好的**深度缓冲做比较——所以近景真方块天然挡住远景，不用去采样正在写入的主深度纹理
（那会形成采样-写入反馈环）。这也是 G23 能拿到「逐字节相同」的原因：真方块比远景近，合成片元直接被深度测试丢掉。

---

## 四、踩到并修掉的坑

### 4.1 `ToneStops[3]` 这个小数组 uniform 传不到 GPU（花了最久）

`PixelLook` 的 `stops` 是个 3 元素数组。第一版按 `float ToneStops[3]` 传，`count: 3`。
现象：全屏没有抖动，每类地形固定一个调色板色（`g21_after.png` 那版是纯色平涂），G22 直接不过。

量出来的原因：MC 1.21.1 的 `Uniform` 对 `float` + `count 2..4` 会升级成 `vec2/3/4` 走 `glUniformN`，
但这条路径上值**实际没到 GPU**（用 `DebugMode=4` 类似的探针把 GPU 侧的值打出来，量到恒为 0）。
于是 `stopAt(1) = stopAt(2) = 0` → `low` 打到 1、`lo = hi = 0` → `share` 除零爆成 1.0 → 恒 `step = 1` → 每类固定一槽。

修法：拆成三个标量 uniform `Stop0 / Stop1 / Stop2`（各 `count: 1`），fsh 里加
`float stopAt(int i) { if (i <= 0) return Stop0; return i == 1 ? Stop1 : Stop2; }`。
之后 `g22_dither_zoom.png` 里肉眼就能看到棋盘格。

教训写在 fsh 的注释里：**MC 1.21.1 里 count 2–4 的 float 数组 uniform 别用，标量最稳**。
（`count 6`、`count 18`、`count 24` 这些大数组反而正常，走的是 `glUniformNfv`。）

### 4.2 雾把远景层洗成灰蓝，量化认错基色

`RenderType.debugQuads()` 用的是 `position_color` 着色器，里面有 `linear_fog`。
远景层动辄两三百格远，混完雾色后 `length(color) / length(base)` 掉到 0.55 倍基色以下，
全部卡在色阶最低一档，整屏一片暗绿。

修法：画离屏缓冲前后把 `RenderSystem.setShaderFogStart(1.0E7F)` / `setShaderFogEnd(1.0E7F + 1.0F)`，
`finally` 里恢复原值。像素风本来就是平色块，不需要大气透视。

### 4.3 「平地面全被压到最暗一档」——受光窗口要标定，不能照抄 `shadeNodes`

`FarTerrainMap.shadeNodes`（`src/main/java/com/yumo233/worldbox/far/FarTerrainMap.java:234-261`）的光是
`(0.45, 0.80, 0.40)`，`factor = 0.62f + 0.48f * diff`。沙盘远景网格是方块化高度场，绝大多数面朝上的平顶，
`diff ≈ 0.797` ⇒ **factor ≈ 1.0026**（不是 1.10）。

第一版拿 `SHADE_MIN=0.62 / SHADE_MAX=1.10` 归一化：`1.0026` → `shade ≈ 0.80` → `value ≈ 0.75`，
落在色阶中段和上段的分界上，平地面在「亮绿 / 米白」之间乱抖，整屏发白，坡度信息全丢。

修法：把上限改成标定出来的 **1.61**。同一个 `1.0026` 变成 `value ≈ 0.2518`、`share ≈ 0.5036`，
正好落在下段**中点**：4×4 bayer 里 8 格落 `槽-1`、8 格落 `槽`——既得到 G22 要的棋盘格，又不越界到相邻地形色。
背光到 0.62 的面 `value = 0`（纯暗档），受光最强的 1.10 面 `value ≈ 0.38`，坡度仍旧分得开。

标定过程是靠 `/worldbox pixel shade <min> <max>` 在运行期改的，不用每改一个数重启客户端。

### 4.4 master 上的既有 bug：远景网格剔除谓词方向写反了（G23 的真凶）

`src/main/java/com/yumo233/worldbox/client/FarTerrainClient.java` 的 `updateCulling` 原来写的是：

```java
if (Math.abs(chunkX - cameraChunkX) > radius || Math.abs(chunkZ - cameraChunkZ) > radius) {
    return false;   // 渲染距离外 → 不画（远处没网格）
}
return level.getChunkSource().hasChunk(chunkX, chunkZ);  // 距离内且已加载 → 画（网格盖住脚下真方块）
```

这和 `src/main/java/com/yumo233/worldbox/far/FarRegionMesh.java:10-13` 的类注释
「真方块（已加载的区块）盖住的地方，远景网格不再画，免得两层打架」正好相反。

后果：**pixel off 的原路径下，远景网格本来就铺到脚下**（`docs/debug_shots/probe_off.png` 能看到大片平色草地盖在真方块上）。
像素风只是把这件事变得刺眼——平色块被量化后跟真方块的草纹理差得远，一眼就看出来。

修法（`FarTerrainClient.java:235-246`）：

```java
// 渲染距离外的区块一定没加载，远景网格必须画；距离内已加载的区块由真方块负责，网格让位。
if (Math.abs(chunkX - cameraChunkX) > radius || Math.abs(chunkZ - cameraChunkZ) > radius) {
    return true;
}
return !level.getChunkSource().hasChunk(chunkX, chunkZ);
```

只改谓词的返回值，没碰 `FarRegionMesh` / `FarTerrainMap` / 几何 / 上传——`updateVisibility` 依旧只换索引不重建，
G16 那 50 轮「每轮都有变化、构建次数恒 1、四边形/顶点数不变」照旧全绿。

这条改动在「G23 近景不受影响」之外还有独立价值：修之前远景网格会盖住脚下一整片真方块，
修之后近景终于是真的近景。

### 4.5 `/worldbox enter` 在「已经在沙盘里」时提前 return，不给高度图

重进存档时玩家本来就站在沙盘里，`/worldbox enter` 走 `if (SandboxDimension.isSandbox(player.level()))` 分支直接
`return 0`，而这条指令是玩家唯一能主动要高度图的入口——于是客户端刚重启时远景层永远不出现。

修法：那个分支里也调一次 `SandboxHeightmapSender.send(...)` 再把返回值从 0 改成 1。

### 4.6 其他零碎

- **`RenderTarget` 在 1.21.1 是抽象类**，不能 `new RenderTarget(...)`；用 `TextureTarget(w, h, true, Minecraft.ON_OSX)`。
- **`Uniform.setSafe` 只 markDirty，不上传值**；要真上传得等 `ShaderInstance.apply()`。
- **`RenderTarget.createBuffers` 建颜色纹理时固定 `GL_NEAREST`**，NEAREST 要求天然满足，不用额外设过滤。
- **日志 GBK**：`runclient.log` 里中文是 GBK，`iconv -f GBK -t UTF-8` 之后才能 grep 中文；grep ASCII 关键字不用转。
- **mcadb 的实例名**：重启客户端后实例 id 会变成 `Dev-31232` 这种带端口后缀的，
  `-s Dev` 会连到别人占着的 25599 实例上报 `world_not_found`。
- **Git Bash 会把指令里的 `/` 转成路径**：`export MSYS_NO_PATHCONV=1` 之后 `"/worldbox enter"` 才不被改写。
- **`client.enterWorld` 的参数名是 `world` 不是 `worldName`**。

---

## 五、这条路的边界

「Ink Studio 的效果」里，这次**拿到了**的和**拿不到**的，分开写清楚。

### 拿到的

- **低分辨率画 + 最近邻放大**：像素网格的来源，完整搬到 MC 里了（`TextureTarget` + 全屏 quad）。
- **调色板量化**：完整，`PALETTES` 原始数据进了我们的资源文件，选板/槽位/窗口都可配。
- **4×4 有序抖动（bayer）**：完整，语义逐行对得上 `PixelLook.toneIndex`。

### 拿不到的，以及为什么

1. **splat 光照（高斯泼溅的软阴影/自发光）**
   Ink Studio 的输入是 SDF 烘出来的 splat 云，它那套光照是在 splat 空间里算的。我们这边根本没有 splat：
   远景层是方块化高度场的实体四边形，光已经在 `shadeNodes` 里烘进顶点色了。
   想在 MC 里得到类似的软阴影，得改成「逐像素按高度场算法线 + 自己做一遍光照」，
   那是另一个量级的活（并且会动 `far/` 那套不许动的代码）。**判断：不做。**

2. **调色板 remap 的 live 切换（换板即时生效、带过渡）**
   Ink Studio 是 WebGL 程序，换板就是换一个 JS 对象。我们这套参数是在 `RegisterShadersEvent` 里
   一次性灌进 uniform 的，换板要重跑 `loadAndVerify` + `applyUniforms`。
   技术上能做（`/reload` 时重灌，或者加一条指令重跑），这次没做——工单只要求挑一套。
   **以后想要**：在 `SandboxPixelShaders` 上挂一个「重灌 uniform」的公开方法，
   由 `/worldbox pixel palette <name>` 调，不需要重新编译 shader。

3. **blue-noise tone / blue-noise dither**
   Ink Studio 的 `prepareTone` 支持 `pattern: 'bayer' | 'blue-noise'`，blue-noise 是
   **运行期调一个 noise 函数**（`materials.blueNoise({seed})`）生成的 tile，不是静态数据。
   我们的 shader 里只有写死的 4×4 bayer。
   **以后想要**：把 `blueNoise` 生成的那张 tile 烘成一张 64×64 的 PNG 放进 `assets/`，
   shader 里改成 `texture(BlueNoise, (pix & 63) / 64.0).r` 取阈值。**成本不高，纯加法**，
   这次没做是因为工单点的是 4×4 bayer。

4. **调色板的「角色映射」（roles）**
   Ink Studio 的 `preparePalette` 支持给调色板色分配语义角色（天空/地面/高光…），按角色取色。
   我们是把 `TerrainPalette` 的 6 个色号硬映射到槽位。语义上等价，但不如它灵活。
   **以后想要**：给 `TerrainPalette` 加角色枚举，`TERRAIN_SLOTS` 改成按角色查表。

5. **沙滩和雪在 Moss 里同色**（都是槽 4 的米白）
   这是选 Moss 的代价：Moss 只有 5 个可用绿阶 + 1 个米白，塞不下 6 类地形。
   **以后想要**：自建一套 6–8 色的沙盘专用板（从 Moss 派生，加一档暖沙、一档冷灰），
   放进 `palette/sandbox.json` 当第五套，`PALETTE_NAME` 指过去即可，算法一行不用改。

6. **艺术分辨率的自适应**
   现在 `scale` 是固定 3（配置项 2–6）。Ink Studio 那边是把艺术分辨率绑到「目标像素数」上，
   窗口变大时像素格保持视觉大小一致。**以后想要**：把 `scale` 改成按
   `sqrt(视口面积 / 目标艺术像素数)` 算出来再 clamp 到 2–6。

7. **像素级的「描边/边缘强调」**
   Ink Studio 有一部分观感来自 splat 边界的高光。方块化高度场没有这个概念，
   要做得按深度/法线做边缘检测，属于额外的后处理 pass。**判断：这次不做。**

---

## 六、跑起来怎么自己看

进游戏后在沙盘里：

```
/worldbox pixel off            # 退回改动前的直画（同一份构建，不用重启）
/worldbox pixel on             # 开回来
/worldbox pixel debug 1        # 原样输出艺术缓冲（确认远景层画了什么）
/worldbox pixel debug 2        # 分类结果：R=基色槽 G=最终槽 B=value
/worldbox pixel debug 3        # R=bayerIndex/16 G=threshold B=share
/worldbox pixel debug 4        # R=ArtSize.x/1024 G=ArtSize.y/512（确认 uniform 真到了 GPU）
/worldbox pixel shade 0.62 1.61  # 标定受光窗口
```

像素缩放改 `run/config/worldbox-client.toml` 的 `client.sandboxPixelScale`（2–6，默认 3），
改完重启客户端；日志里会打一行 `[worldbox] sandbox art WxH from SWxSH scale N`。

截图与统计工具：

```
python tools/shot_tool.py count <png> --crop x,y,w,h
python tools/shot_tool.py zoom <png> --crop x,y,w,h --factor N --out out.png
```

截图全在 `docs/debug_shots/`（该目录已在 `.gitignore` 里，图片不进仓库）。
