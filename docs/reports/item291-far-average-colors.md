# Item 291 报告：远景体素改为「方块贴图平均色 × tint」

## 结论

远景基色不再写死色表：客户端首次需要上色时，取各方块**顶面贴图的 alpha 加权平均色**，再乘**原版 tint**（草地/树叶走原版默认色图，水走原版水体色；无 tint 的方块保留贴图本色），装进一份运行时活动调色板。远景网格顶点色、俯瞰图颜色族识别、海面/像素查色、后处理的量化基色全部读这份活动调色板；默认色表 = 原 `VoxelBaseColors`，服务端/GameTest 无客户端资源时行为与改动前完全一致。

## 改动

| 文件 | 改了什么 |
| --- | --- |
| `far/VoxelFarColors.java`（新增） | 运行时活动调色板：默认 = `VoxelBaseColors` 六色 + 水色；`packed/rgb` 互转 0xRRGGBB ⇄ 0xAABBGGRR；`install/reset/snapshot` |
| `client/far/BlockAverageColors.java`（新增） | 主线程读方块贴图集，按 `TOP_BLOCKS` 取顶面 sprite 做 alpha 加权平均 → `tintOf`（原版 `BlockColors`；取不到 tint 时草/叶用 `GrassColor/FoliageColor` 默认色）→ 装进活动调色板；失败重试至多 5 次 |
| `client/far/VoxelFarColorLoader.java`（新增） | 资源重载（F3+T）把平均色置脏重算 |
| `far/VoxelStyle.of`、`far/OceanPlane`、`far/VoxelTerrainMap`（水面深度分层）、`far/FarTerrainRasterizer`（颜色族） | 全部改读 `VoxelFarColors` 活动调色板 |
| `client/FarTerrainClient.frame`、`client/pixel/SandboxPixelLook.applyUniforms` | 每帧/每次查色前 `ensure()`（脏才真算），保证先有平均色再上色 |
| `assets/worldbox/shaders/core/sandbox_post.fsh` | 俯瞰段（q=1）落在「贴图平均色 × 抖动明暗」上，不再映射到写死调色板槽；海面保留按深度分层的真实水色 |
| `gametest/FarMeshGameTest.far_colors_follow_runtime_palette` | 装一组远离默认色的自定色板后建网格出俯视图，颜色族命中率须 ≥0.90 |
| `test/VoxelFarColorsTest`（新增） | 默认色、通道序、install/reset、长度校验 |
| `ci/visual/scenario/worldbox/item291-far{,-gate}.sh`、`tools/item291_far.py` | 云端场景/判据：读 `[far-color]` 日志行比对原版参考色 |

## 新平均色链路（一句话）

贴图平均色 → 乘原版 tint（`tint × avg / meanLuma` 归一，保住平均色量级）→ `VoxelFarColors.install` → 网格/海面/俯瞰量化/像素查色统一读它。

## 验证

1. **本地构建**：`./gradlew build` → `BUILD SUCCESSFUL`（919 个单测全过）。
2. **云端 GameTest**（`gh workflow run build.yml --ref YuMo-233/rasbora`）：sandbox.size=512 `All 138 required tests passed :)`；1024 同样 `All 138 required tests passed :)`；新增的 `far_colors_follow_runtime_palette` 两次都 PASS。
3. **云端视觉**（`gh workflow run visual.yml -f scene=worldbox/item291-far -f prep_script=ci/visual/scenario/worldbox/prep-yumoai.sh -f gate_script=ci/visual/scenario/worldbox/item291-far-gate.sh`，run 49455239560）：第一行日志 `scene: worldbox/item291-far`；`[far-view] mode=ortho` 命中（远景正交帧）；`verdict=PASS`。

云端 `[far-color]` 实测读数：

```
grass_block  avg=(147,147,147) tint=#7CBD6B -> (124,189,107)
oak_leaves   avg=(144,144,144) tint=#48B518 -> ( 72,181, 24)
WATER        avg=(177,177,177) tint=#3F76E4 -> ( 63,118,228)
sand         avg=(219,207,163) tint=none     -> (219,207,163)
stone        avg=(126,126,126) tint=none     -> (126,126,126)
clay         avg=(161,166,179) tint=none     -> (161,166,179)
snow_block   avg=(249,254,254) tint=none     -> (249,254,254)
```

判据对照（`tools/item291_far.py`）：染色三类（草/叶/水）final == 原版参考色（差 0.0，容差 8）；无染色四类 final == 贴图平均色（差 0.0，容差 2）；草/叶/水 avg == 原版贴图平均（差 0.0，容差 6）；草 final 距旧手写色表 (48,153,109) 欧氏距离 84.1 > 20 → 新链路确实生效。

截图：`overview.png` / `warmup-a.png`（仅落盘未读回）。

## 门禁登记

`GATES.md` 已被 `.gitignore`（第 73 行），本工作树与主检出目录都没有该文件，条目正文记在这里，由持有该文件的机器追加到末尾（编号取现有最大号 +1，按 CLAUDE.md 为 G179）：

```
G179 远景基色走贴图平均色（item291）
命令：gh workflow run visual.yml --ref YuMo-233/rasbora \
        -f scene=worldbox/item291-far \
        -f prep_script=ci/visual/scenario/worldbox/prep-yumoai.sh \
        -f gate_script=ci/visual/scenario/worldbox/item291-far-gate.sh
判决：verdict=GREEN（run 49455239560）
读数：草 final (124,189,107) / 叶 (72,181,24) / 水 (63,118,228) 均等于原版参考色；
      沙石泥雪块 final == 贴图平均色；草/叶/水 avg == 原版贴图平均色；草距旧色 84.1
证据：artifact 内 item291-far-gate.txt、far-color.txt、overview.png
```

## 没覆盖 / 注意

- 贴图平均色在客户端首次需要时才算（`ensure()` 只脏时重算），资源重载会置脏。服务端/GameTest 用默认色板，行为不变。
- `VoxelTerrainMap.WATER_COLOR` 常量仍指旧 `VoxelBaseColors.WATER`，被 `FarMeshGameTest` 断言用，未动；水面深度分层用的是运行时水色。
- `tintOf` 的哨兵只认恰好 -1：`GrassColor/FoliageColor.getDefaultColor()` 是带 alpha 0xFF 的负数，不能按符号判（本轮第一版判据写错过一次，已被云端判据抓出并修掉）。

## 追记（12-18）：SNOW 档代表方块 ice -> snow_block

`BlockAverageColors.TOP_BLOCKS` 的 SNOW 档原本是 `Blocks.ICE`（沿用 `VoxelBaseColors.SNOW` 取冰块地图色的老理由：地图色方向把雪和石头分开）。换成贴图平均色后，远景雪顶整片画成冰蓝 `(146,184,254)`（蓝减绿 +59，日志 `[far-color] minecraft:ice avg=(146,184,254)`），和水的 `(60,117,222)` 同色系 —— `pixel-bands` 判据第 3 节的固定水色线（蓝减绿 25）把整片雪顶判成了水（run 50385375507 三档全红）。

雪块贴图 `snow.png` 是近白 `(249,254,254)`（16×16 逐像素平均，只有 3 个近白值），蓝减绿 = 0，与水面拉开。因此把 SNOW 档改回 `Blocks.SNOW_BLOCK`；`tools/item291_far.py` 的 UNTINTED 名单同步把 `minecraft:ice` 换成 `minecraft:snow_block`（判据语义与阈值不变，只是跟随产品改名的方块行）。手写基色表 `VoxelBaseColors.SNOW` 仍是冰块地图色 —— 那是给「地图色方向」用的，没有贴图资源时的兜底路径不变。
