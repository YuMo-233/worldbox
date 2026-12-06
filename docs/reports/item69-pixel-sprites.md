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

## 四、返工 4：精灵按相机 yaw 摆正，不钉死世界轴（2026-12-06）

`msg_b5f8f1a0b546`：主人实机截图里房子上下颠倒（180° 转反）。根因在 `sprite.vsh` 的映射：

```glsl
// 返工 3 的旧写法
vec3 world = vec3(Anchor.x + local.x, Anchor.y, Anchor.z - local.y);
```

它把「图内右 → 世界 +X、图内上 → 世界 -Z」钉死，**只在相机 yaw = 180° 时恰好等于屏幕坐标系**。ADR 0014 的前提「沙盒已禁止转头」是错的：代码只锁了 pitch（`client/OverviewCameraLock.java:27 LOCKED_X_ROT = 90.0F`，注释原文「横向 yaw 照常转地图」），yaw 是自由的；实机机位（`512.5 900 512.5 0 90`）都是 yaw = 0，于是整张图上下、左右各翻一次 = 180° 旋转。

- **改法**：`sprite.vsh` 新增 `uniform vec2 YawCS;   // (cos yaw, sin yaw)`（GLSL 里不做三角函数），映射改成
  `世界右 = (-cos yaw, -sin yaw)`、`世界上 = (-sin yaw, cos yaw)`，`world.x = Anchor.x + local.x*(-YawCS.x) + local.y*(-YawCS.y)`、`world.z = Anchor.z + local.x*(-YawCS.y) + local.y*(YawCS.x)`。yaw = 180° 时逐字段退化成旧映射，yaw = 0° 时 180° 翻转被抵消。
- **uniform 默认值** `[-1.0, 0.0]`（等价 yaw = 180°，保持旧默认行为）写进 `sprite.json` 与 `sprite_dot.json`。
- **纯函数** `SpriteMath.uprightBasis(float yawDegrees, float[] out4)`：输出 `right = (-cos, -sin)`、`up = (-sin, cos)`；90° 整数倍直接写精确 0/±1（`Math.sin(Math.PI)` 是 1.22e-16 不是 0），其余角度连续三角函数，-0.0 归一成 +0.0。`FarSpriteRenderer.frame` 用 `camera.getYRot()`（度）算，主 shader 与 `dotShader` 两处 `safeGetUniform("YawCS")` 都在 `draw(...)` 里设；**不从 Matrix4f 反解**。
- **不做 snapping**：非 90° 整倍时精灵允许连续旋转（真机正常行为）；相机转头本身归 Item 64 那单管。
- `SpriteUprightTest` 重写为 10 条：yaw 0/90/180/270 各一条（期望值写死：yaw 0 上=(0,+1)、右=(-1,0)；yaw 90 上=(-1,0)；yaw 180 上=(0,-1)；yaw 270 上=(+1,0)）；任意 yaw 单位正交；45° 连续值；yaw=180 的 basis 与旧行为逐字段相等；vsh/json 含 `YawCS`；vsh 用 yaw 映射且不再含旧的世界轴式子。
- 文档：`docs/adr/0014-sprites-always-upright.md` 加「2026-12-06 修订」整节（世界轴钉死只在 yaw=180 成立；被否掉的「保留随相机旋转」理由作废；真正让画面歪的是 hash 四向旋转；原「删 `sprite.vsh` 相机朝向 uniform」的结论被取代）；`CONTEXT.md`「像素精灵」词条改成「图内『上』永远对屏幕上方（每帧跟随相机 yaw，不是世界轴钉死、也不是 billboard、也不按 hash 转向）」。
- **提交**：`7ae132d`（精灵按相机 yaw 摆正；随后 `git merge master` 合入外交第一批，合并提交 `f785721`）。
- **G65 实拍**（机位 512.5 342 512.5、pitch 90、只换 yaw，四张 856×480）：

| 截图 | 房子块（过/总） | 烟囱质心在上 40% | 草地质心在下 35% | 墙压在草上 / 墙在草下 | 判定 |
| --- | --- | --- | --- | --- | --- |
| `sprites-yaw-0.png` | 4/4 | 全 True | 全 True | 789 / 12 | PASS |
| `sprites-yaw-90.png` | 2/2 | 全 True | 全 True | 648 / 24 | PASS |
| `sprites-yaw-180.png` | 5/5 | 全 True | 全 True | 732 / 24 | PASS |
| `sprites-yaw-270.png` | 1/1 | 全 True | 全 True | 573 / 0 | PASS |

  负对照：返工 3 的旧截图 `sprites-upright-1.png`（世界轴钉死 = 倒立）同一个脚本量出 `house_blocks=0`、墙在草上 12 / 墙在草下 432 ⇒ `G65 FAIL`，判据抓得住反转。
  树的子项：正常俯瞰机位里树永远 <12 艺术像素、走 DOT 档（一个艺术像素的点），贴图里树干棕 (102,33,19) 根本不进画面（四张 yaw 图 `tree_blocks=0`），量不了朝向；要让树进图标档得改 LOD 阈值，那是本单禁改的东西。补拍走 `/worldbox pixel off` 的回退直画路径（`SandboxPixelRenderer.java:147-157`，pixelScale=1、同一条 `sprite.vsh`），机位 `600.5 190 400.5`（pitch 90），yaw 0 / 90 各拍一张 `sprites-tree-yaw-0.png` / `sprites-tree-yaw-90.png`（856×480），量法 `tools/g65_sprites_tree.py`。
  读数（2026-12-06 08:43，两张全过）：

| 截图 | 逐树干簇 above>below / below>above / tie | 树冠绿 上 vs 下（px） | 单树块（过/总） | 单树块 max_dev | 合并块（过/总，只判树干） | 合并块 max_dev |
| --- | --- | --- | --- | --- | --- | --- |
| `sprites-tree-yaw-0.png` | 23 / 0 / 1（24 簇） | 355 vs 109（3.26:1） | 4/4 | -0.300 | 5/5 | -0.123 |
| `sprites-tree-yaw-90.png` | 24 / 0 / 2（26 簇） | 347 vs 80（4.34:1） | 5/5 | -0.333 | 4/4 | -0.211 |

  `max_dev = 0.5 - 最小树干质心行比`，负值 = 全部在下半区、离中线还有余量。单树块逐块两个条件都判（树干棕质心 > 0.5、树冠绿质心 < 0.5）；密林里 8 连通块会把 2–4 棵相邻树合成一块（块高 17–44 px，贴图单树只有 ~10–16 px），合并块的树冠质心被多棵树拉偏，所以只判树干质心，单棵树朝向由「逐树干簇局部法」逐棵核：正立时树干簇正上方 3 行是树冠、正下方 3 行不是（tree.png 里树干在第 13–15 行、树冠在第 0–12 行），两张图 24 / 26 个树干簇里 23 / 24 个 above>below，0 个 below>above，其余是上下相等（15=15、14=14、12=12，邻树树冠正好接上）。
  负对照：把同两张图整图垂直翻转再量，逐树干簇 above>below 掉到 0、below>above 23 / 24，树冠绿变成 上 109/80 vs 下 355/347（完全对调），单树块 0/4、0/5 全 FAIL —— 判据抓得住整图倒置。合成图自检同样：直立树干质心 0.842 PASS、垂直翻转 0.158 FAIL。
  （07:05Z 那一轮曾因内存只有 1.0–2.0GB 没起客户端；08:42Z 协调者把内存线放宽到 2GB 并在 4.8GB 窗口放行，一次拍成，拍完 08:44Z release。）

## 五、门禁读数

```
$ ./gradlew build --console=plain                                  → BUILD SUCCESSFUL in 26s（merge master 之后复跑）
$ ./gradlew test --no-build-cache --rerun-tasks --console=plain    → BUILD SUCCESSFUL in 27s（tests 243 / fail 0 / err 0 / skip 0；SpriteUprightTest 10 条全绿）
$ ./gradlew runGameTestServer --console=plain   # size=512          → 55 GAME TESTS COMPLETE IN 29.27 s / All 55 required tests passed :)
$ ./gradlew runGameTestServer --console=plain   # size=1024         → 55 GAME TESTS COMPLETE IN 57.46 s / All 55 required tests passed :)
```

G65（四张 yaw 截图）：`python tools/g65_sprites_yaw.py docs/debug_shots/sprites-yaw-{0,90,180,270}.png` → 四张全 PASS，末行 `G65 PASS`（读数见上一节表格）。

返工 4 这次两档 GameTest 都是首跑全绿（55/55），没有再撞 `docs/GATES.md:1308` 记的那个并发 flake；数从 48 变 55 是 `git merge master` 合进来的外交第一批用例。我的改动全在客户端渲染与 `SpriteMath`，没碰服务端、没碰高度图。G60~G65 六条新条目已追加进 `GATES.md`。

## 六、截图清单（`docs/debug_shots/`，只存盘未回看）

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
| `sprites-yaw-0/90/180/270.png` | 512.5 342 512.5，yaw 分别 0/90/180/270，pitch 90 | G65：四张房子块 4/4、2/2、5/5、1/1 全过；墙压在草上 789/648/732/573 px vs 墙在草下 12/24/24/0 px |
| `sprites-tree-yaw-0/90.png` | 600.5 190 400.5，yaw 0 / 90，pitch 90，`/worldbox pixel off` | G65 树子项：yaw 0 单树块 4/4、逐树干簇 23/24 正立（0 倒置）；yaw 90 单树块 5/5、24/26 正立（0 倒置） |
| `sprites-compare-1.png` | overview-1 机位 + `farSprites=false` | 三主色全 0 |

## 七、没做到 / 需要人定

- **城堡贴图从此不进画面**（`castle.png` 留 jar 不画），城墙（工单 §4.4 v1 不做）空着；「一堆小房子」读不读得出「城」要人看截图。
- **G56 不是机器判定**：靠截图 + 原色命中数，没有自动化断言。`sprites-city-1.png` 与 `sprites-seam-1.png` 因为近景点批剔除半径 192 格大于该高度可视半径，画面里一个精灵像素都没有，这两张只能当「近景没被精灵污染」的负证据。
- **G65 树子项的机位是补拍的**：俯瞰机位下树 <12 艺术像素（走点批，树干棕根本不进画面），所以树子项在 `/worldbox pixel off` 的回退直画路上单独拍了两张（600.5 190 400.5，yaw 0/90），读数见第四节表格，两张全过；房子块（4/2/5/1 个）仍是四张俯瞰 yaw 图的实测内容。密林里 8 连通块会合并相邻树，合并块只判树干质心，单棵树朝向靠逐树干簇局部法（23/24、24/26 正立，0 倒置；整图翻转负对照 0/24、0/26）。
- 实机两个坑（记在 `GATES.md` 排查小节）：`/worldbox view force` 从 aiscaffold 的 `mc.runCommand` 发出去会超时且不生效，聊天栏发才行；相机要 `/gamemode spectator` 再 `/tp`，creative 飞行照样会掉、相机会往下飘、城全退化成 DOT。
