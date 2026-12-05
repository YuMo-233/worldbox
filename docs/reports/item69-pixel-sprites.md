# Item 69 交付报告：远景建筑与树改像素精灵层

分支 `YuMo/pixel-sprites`（基线 master，含 87e7f3b 远景体素交付 A）。收尾提交 `11120d5`（三档进管线）、`e9b9d6a`（合并 master）、`87161e8 精灵永远摆正`。实机 API 端口用 **25620**（25614 被 sandbox-controls 工区占着）。

## 一、做了什么

- 客户端渲染层 `client/render/FarSpriteRenderer`：贴地四边形像素精灵，挂 `RenderLevelStageEvent.Stage.AFTER_PARTICLES`，吃主帧缓冲深度。
- `client/sprite/`：`SpriteAssets`（城堡 32×32/20 格、房子 16×16/10 格、树 16×16/4–6 格，`blur=false/mipmap=false`）、`SpriteMath`。
- 着色器 `assets/worldbox/shaders/core/sprite.{json,vsh,fsh}` + 三张 PNG 与 `.mcmeta`。
- 配置 `worldbox-client.toml` 的 `farSprites`；调试 `/worldbox sprite on|off|info|debug|lift|minpx|nodepth`，读数进 `FarDebugStats`。
- 贴地高度改用 `far/VoxelSurface.renderedTopY`（按远景网格真正画出的顶面），不是逐列地面高度。
- 精灵画进 `SandboxPixelRenderer` 的第二张 RenderTarget（art 分辨率），再和地形合成到屏幕：`SandboxPixelRenderer:219` 精灵层 `composite(..., 0.0F)` 不量化。

## 二、返工 2：精灵进像素管线，三档 DOT / PILE / SCATTER（2026-12-06）

`msg_5be0462d7c29`：精灵必须跟地形同分辨率进管线；城市按屏幕直径 `d` 分三档，每档最小屏幕尺寸兜底。

- `CityLod`：`DOT`（`d < 12 px`）/ `PILE`（`12 ≤ d < 48`）/ `SCATTER`（`d ≥ 48`），两个边界各 ±10% 迟滞。
- **DOT**：1 座城 = 1 个 4×4 艺术像素的点，颜色 = 房子主色 (255,232,182)；树同样退化成树冠主色 (92,145,59) 的点。点批 `MinPixels` 传 12 px，`sprite.vsh` 按档位剔除，量化档位并进批次指纹（否则 G58 每帧重建）。
- **PILE**：3~5 栋 `house.png`（`pileHouses` 用正 n 边形摆位：间距 ≥ `pileMinGap(houseBlocks)*1.1`、半径 `pileRadius(terr, floorBlocks)`、摇 64 次摇不出就少放一栋），每栋 ≥ 24 艺术 px。
- **SCATTER**：`min(48, 4+tier*8+pop/120)` 栋，半径 `max(8, terr*0.55)`，每栋 4–8 格。
- **树不进城里**：`treeExclusionRadius(terr, houseBlocks) = max(houseRadius(terr), pileRadius(terr, houseBlocks) + houseBlocks/2) + TREE_MAX/2`（terr 40、floorBlocks 28.3~86.6 格时 = 27.0~46.4 格），逐格平方距离跳过，不进每帧；城指纹（`id`/`territoryRadius`/`floorBlocks`）并进树批次指纹，静止时重建次数不涨。

实测（1024 盘 20 城，窗口 856×480，pixelScale=4，art 214×120）：

- 俯瞰 `512.5 900 512.5`：`点 9594（树 9574 / 城 20）`，`四边形 70928（树 70928 / 小房子堆 0 / 散房 0）`；每帧 CPU 0.085~0.246 ms（G58 上限 3 ms），静止 10 s `重建 4 次` 不动。
- 树数守恒：`70928 + 3187（城禁区砍掉）= 74115`，等于无禁区时的 G58 旧基线 74115。中距 `67883 + 6232 = 74115`。
- G60/G61（`g60.py` 按 4×4 网格切块）：城米黄 320 px ÷ 16 = **20.0** 块，20 个连通块全 16 px（4×4），非网格对齐 0；树绿 59552 px、21 块 4×4。G62：`analyze.py` 的 mid_blend_px = **0**（最近邻、不入调色盘）。G63：forest-1（500.5 220 250.5）树绿 **22157 px**，森林不空。
- 逐城（`512.5 342 512.5`，PILE 档，`worldbox.sprites.allcities=true`）：#1 距 274 → 17.5 px → 堆 5 栋（房子 28.3 格 → 6.2 屏幕 px，堆半径 22.0）；#2 292 → 3 栋；#4 距 627 → 7.7 px → **点**（房子 65.5 格）；#10 395 → 43.0 格；#14 332 → 37.4 格 / 堆半径 24.7 / 5 栋；#19 330 → 4 栋。堆半径 22.0~24.7 格，每堆 3~5 栋。

## 三、返工 3：精灵永远摆正（ADR 0014，`msg_c210b6c33991`）

- `sprite.vsh` 删 `uniform float YawCos/YawSin`，世界映射改 `vec3 world = vec3(Anchor.x + local.x, Anchor.y, Anchor.z - local.y);`（图内右 = 世界 +X，图内上 = 世界 -Z），不吃相机朝向。
- `SpriteMath.HousePlacement(float dx, float dz, int blocks)` 删 `quarterTurns`；`Builder` 的 `icon/centered/quad/vertex` 少一参，UV 固定不轮换。
- `OverviewCameraLock` 同时写 `player.setXRot` 与 `xRotO`（ADR 0013 二次修订：沙盒禁转头）。
- `SpriteUprightTest` 3 条（record 无朝向字段 / vsh+json 无相机朝向 uniform / vsh 把图像轴映射到世界轴）。
- 实机 `sprites-upright-1.png`（856×480，`512.5 342 512.5`）：房子色 36 个连通块 bbox 宽高**全为 4 的倍数**，树色 2296 块仅 8 块非 4 倍数（被房子盖住的碎片，x≈217–223），量不出斜边。
- **取舍**：这张没按「和 overview-1 同机位」拍——overview-1 机位 20 座城全在 DOT 档，只有点没有边，量不出摆正。故改在 PILE 档量边，报告里写明。

## 四、门禁读数

```
$ ./gradlew build --console=plain                                  → BUILD SUCCESSFUL in 8s
$ ./gradlew test --no-build-cache --rerun-tasks --console=plain    → BUILD SUCCESSFUL in 29s（30 suites / tests 229 / fail 0 / err 0 / skip 0）
$ ./gradlew runGameTestServer --console=plain   # size=1024        → 47 GAME TESTS COMPLETE IN 51.66 s / All 47 required tests passed :)
$ ./gradlew runGameTestServer --console=plain   # size=512          → 首次红：far_mesh_height_matches_terrain（高度图 70 vs 真方块 66，差 4）
$ ./gradlew runGameTestServer --console=plain   # size=512（串行复跑）→ 47 GAME TESTS COMPLETE IN 27.47 s / All 47 required tests passed :)
```

512 首跑那一条是 `docs/GATES.md:1308` 已记的并发 flake（停掉重复任务后串行复跑 36/36 绿过）；我的改动全在客户端渲染与 `SpriteMath`，没碰服务端、没碰高度图。G60~G64 五条新条目已追加进 `GATES.md`。

## 五、截图清单（`docs/debug_shots/`，只存盘未回看）

| 文件 | 机位 (x y z yaw pitch) | 档位 / 读数 |
| --- | --- | --- |
| `sprites-overview-1.png` | 512.5 900 512.5 0 90 | DOT 全盘：城点 20、树点 9574；米黄 320 px、树绿 59552 px、城堡色 0 |
| `sprites-overview-1-off.png` | 同上，`/worldbox sprite off` | 三主色命中全 0（全是精灵层画的） |
| `sprites-dot-mid-1.png` | 512.5 342 512.5 0 90 | PILE：15 城点 + 5 堆 20 栋；米黄 6104 px、树绿 37514 px |
| `sprites-overview-2.png` | 512.5 200 512.5 0 90 | SCATTER：20 城散房 240 四边形；#1 距 67 格 → 748.1 px |
| `sprites-city-1.png` | 512.5 70 512.5 0 90 | 近景段（只画视距外，剔除 192 格）：主色命中 0，画面是近处真方块 |
| `sprites-forest-1.png` | 500.5 220 250.5 0 90 | 森林：树绿 22157 px、米黄 6058 px |
| `sprites-seam-1.png` | 512.5 400 512.5 0 90 | 缓冲带（force near）：外圈精灵（树绿 6818 / 米黄 9909），中心真方块 |
| `sprites-upright-1.png` | 512.5 342 512.5 0 90 | PILE 档对照：精灵边全平行屏幕横竖轴（见第三节） |
| `sprites-compare-1.png` | overview-1 机位 + `farSprites=false` | 三主色全 0 |

## 六、没做到 / 需要人定

- **城堡贴图从此不进画面**（`castle.png` 留 jar 不画），城墙（工单 §4.4 v1 不做）空着；「一堆小房子」读不读得出「城」要人看截图。
- **G56 不是机器判定**：靠截图 + 原色命中数，没有自动化断言。`sprites-city-1.png` 与 `sprites-seam-1.png` 因为近景点批剔除半径 192 格大于该高度可视半径，画面里一个精灵像素都没有，这两张只能当「近景没被精灵污染」的负证据。
- 实机两个坑（记在 `GATES.md` 排查小节）：`/worldbox view force` 从 aiscaffold 的 `mc.runCommand` 发出去会超时且不生效，聊天栏发才行；相机要 `/gamemode spectator` 再 `/tp`，creative 飞行照样会掉、相机会往下飘、城全退化成 DOT。
